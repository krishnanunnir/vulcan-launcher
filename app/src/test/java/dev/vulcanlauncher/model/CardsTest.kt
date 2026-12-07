package dev.vulcanlauncher.model

import java.util.Calendar
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardsTest {

    @Test
    fun builtInStarterCardsAllParseCleanlyAsNativeDsl() {
        assertEquals(4, BUILTIN_CARDS.size)
        val byId = BUILTIN_CARDS.associateBy { it.id }
        assertNotNull(byId["battery-ring"])
        assertNotNull(byId["analog-clock"])
        assertNotNull(byId["year-progress"])
        assertNotNull(byId["world-clocks"])

        val cal =
            Calendar.getInstance().apply {
                set(2026, Calendar.DECEMBER, 7, 14, 30, 0)
                set(Calendar.MILLISECOND, 0)
            }
        val env = LocalCardEnv(nowMs = cal.timeInMillis, batteryPct = 82, batteryCharging = true, batteryTempC = 26.0f)

        val ringPayload = evaluateDslCard(byId["battery-ring"]!!, env, mapOf("label" to "CELL"))!!
        val ring = ringPayload.blocks.single() as CardBlock.Ring
        assertEquals(82, ring.value)
        assertEquals("CELL", ring.label)
        assertEquals("82%", ring.text)
        assertEquals("⚡ 26.0°C", ring.subtext)
        assertEquals(ExtTone.OK, ring.tone)

        val clockPayload =
            evaluateDslCard(byId["analog-clock"]!!, env, mapOf("brand" to "BRAUN", "showDate" to "true"))!!
        val clock = clockPayload.blocks.single() as CardBlock.Clock
        assertEquals(14, clock.hour)
        assertEquals(30, clock.minute)
        assertEquals("BRAUN", clock.label)
        assertEquals(7, clock.day)
        assertTrue(clock.showDate)
    }

    @Test
    fun parseDslCardRejectsHtmlOversizedAndUnimplementedActions() {
        val dsl =
            """{"v":1,"id":"my-card","name":"Custom Counter","size":"3x2","refresh":"static","tap":"copy:hello","params":{"lbl":{"type":"text","label":"Label","default":"HI"}},"blocks":[{"type":"hero","value":"{counter.water.value}"},{"type":"chips","items":[{"label":"+1","actionId":"counter:water:+1","inline":true}]}]}"""
        val res = parseCardTemplate(dsl) as DecodeResult.Ok
        assertEquals("my-card", res.value.id)
        assertEquals("Custom Counter", res.value.name)
        assertEquals(3, res.value.defaultW)
        assertEquals(2, res.value.defaultH)
        assertEquals(CardRefresh.STATIC, res.value.refresh)
        assertEquals("copy:hello", res.value.tapAction)
        assertEquals(1, res.value.params.size)
        assertEquals(listOf("copy:hello", "counter:water:+1"), cardDeclaredActions(res.value))

        // HTML / WebView payloads are rejected cleanly in native-only mode.
        assertTrue(parseCardTemplate("<div>not json</div>") is DecodeResult.Invalid)
        assertTrue(parseCardTemplate("<script id=\"vulcan\">{\"v\":1,\"id\":\"x\"}</script>") is DecodeResult.Invalid)
        assertTrue(parseCardTemplate("{${"a".repeat(CARD_MAX_DSL_BYTES + 10)}}") is DecodeResult.Invalid)

        assertEquals("", sanitizeCardAction("intent://evil"))
        assertEquals("", sanitizeCardAction("https://phish.example"))
        assertEquals("", sanitizeCardAction("timer:pomodoro:start"))
        assertEquals("", sanitizeCardAction("app:com.example"))
        assertEquals("vulcan:search", sanitizeCardAction("vulcan:search"))
        assertEquals("counter:water:+1", sanitizeCardAction("counter:water:+1"))
    }

    @Test
    fun cardLinkRoundTripWorksForNativeDsl() {
        val starter = BUILTIN_CARDS.first { it.id == "battery-ring" }
        val link = encodeCardLink(starter.rawSource)
        assertNotNull(link)
        assertTrue(link!!.startsWith("https://vulcanlauncher.dev/design/#c="))

        val parsed = parseCardTemplate(link) as DecodeResult.Ok
        assertEquals(starter.id, parsed.value.id)
        assertNull(decodeCardLink("https://evil.example/#c=abc"))
    }

    @Test
    fun resolveCardTokensEvaluatesTelemetryAndHandlesUnclosedBraces() {
        val cal =
            Calendar.getInstance().apply {
                set(2026, Calendar.DECEMBER, 7, 14, 30, 0)
                set(Calendar.MILLISECOND, 0)
            }
        val env =
            LocalCardEnv(
                nowMs = cal.timeInMillis,
                batteryPct = 82,
                batteryCharging = true,
                batteryTempC = 26.0f,
                batteryVolts = 4.25f,
                ramUsedGb = 2.4f,
                ramTotalGb = 4.0f,
                ramPct = 60,
                storageFreeGb = 9.5f,
                storageTotalGb = 16.0f,
                storagePct = 41,
                uptimeShort = "3h 15m",
                counters = mapOf("water" to 5),
            )
        val params = mapOf("c1" to "Europe/London", "use24h" to "true", "fahrenheit" to "true")

        assertEquals("2026", resolveCardTokens("{date.year}", env, params))
        assertEquals("4", resolveCardTokens("{date.quarter}", env, params))
        assertEquals("DEC", resolveCardTokens("{date.month_short}", env, params))
        assertEquals("MON", resolveCardTokens("{date.weekday_short}", env, params))
        assertEquals("14:30", resolveCardTokens("{time.24h}", env, params))
        assertEquals("2:30", resolveCardTokens("{time.12h}", env, params))
        assertEquals("PM", resolveCardTokens("{time.ampm}", env, params))
        assertEquals("82%", resolveCardTokens("{battery.pct}%", env, params))
        assertEquals("CHARGING", resolveCardTokens("{battery.state}", env, params))
        assertEquals("78.8°F", resolveCardTokens("{battery.temp}", env, params))
        assertEquals("LON", resolveCardTokens("{tz.@c1.code}", env, params))
        assertTrue(resolveCardTokens("{tz.@c1.symbol}", env, params) in setOf("sun", "moon"))
        assertEquals("2.4/4.0G", resolveCardTokens("{ram.used_gb}/{ram.total_gb}G", env, params))
        assertEquals("3h 15m", resolveCardTokens("{device.uptime}", env, params))
        assertEquals("5", resolveCardTokens("{counter.water.value}", env, params))
        assertEquals("", resolveCardTokens("{unknown.token}", env, params))
        // Unclosed leading `{` must not swallow the subsequent valid token.
        assertEquals("{foo 2026", resolveCardTokens("{foo {date.year}", env, params))
    }

    @Test
    fun evaluateBuiltInDslCardsProducesValidPayloads() {
        val yearCard = BUILTIN_CARDS.first { it.id == "year-progress" }
        val env = LocalCardEnv(batteryPct = 90)
        val withStats = evaluateDslCard(yearCard, env, mapOf("showSubStats" to "true"))
        assertNotNull(withStats)
        assertEquals(3, withStats!!.blocks.size)
        assertTrue(withStats.blocks[0] is CardBlock.Hero)
        assertTrue(withStats.blocks[1] is CardBlock.Dots)
        assertTrue(withStats.blocks[2] is CardBlock.Columns)

        val withoutStats = evaluateDslCard(yearCard, env, mapOf("showSubStats" to "false"))
        assertNotNull(withoutStats)
        assertEquals(2, withoutStats!!.blocks.size)

        val worldCard = BUILTIN_CARDS.first { it.id == "world-clocks" }
        val worldPayload = evaluateDslCard(worldCard, env, mapOf("c1" to "America/Los_Angeles"))
        assertNotNull(worldPayload)
        val cols = worldPayload!!.blocks.first() as CardBlock.Columns
        assertEquals("SF", cols.items.first().label)
    }

    @Test
    fun backupSanitizationAndShortcutGuardWork() {
        // Hand-edited backup item with action="card", cls="", shortcutId="foo" must not flip to isShortcut.
        val malformedCardItem = Item(0, 0, 0, action = LOCAL_CARD_ACTION, cls = "", shortcutId = "foo")
        assertFalse(malformedCardItem.isLocalCard)
        assertFalse(malformedCardItem.isShortcut)

        // sanitizeCardsJson drops invalid/HTML entries and enforces CARD_MAX_SAVED cap.
        val validCard = BUILTIN_CARDS.first().rawSource
        val rawArr = JSONArray().put("<html>bad</html>").put(validCard).put(validCard)
        val sanitized = JSONArray(sanitizeCardsJson(rawArr.toString())!!)
        assertEquals(1, sanitized.length())

        // sanitizeCardStateJson clamps counters and keeps CARD_STATE_KEY restorable in backups.
        assertFalse(CARD_STATE_KEY in PASSING_STATE)
        val state = sanitizeCardStateJson("""{"counters":{"water":999999,"bad!!":2}}""")!!
        val counters = JSONObject(state).getJSONObject("counters")
        assertEquals(99_999, counters.getInt("water"))
        assertEquals(2, counters.getInt("bad"))
    }

    @Test
    fun actionPreviewCannotBeBypassedByTokensAndEmbeddedLinksDoNotHijackJson() {
        // Token-constructed action prefix (`{param.a}`) must be rejected during evaluation and never smuggled past
        // preview.
        val sneaky =
            """{
                "v":1,"id":"sneaky","name":"Sneaky",
                "params":{"a":{"type":"text","label":"A","default":"vulcan:settings"}},
                "blocks":[{"type":"rows","items":[{"title":"Tap","actionId":"{param.a}"}]}]
            }"""
        val parsed = (parseCardTemplate(sneaky) as DecodeResult.Ok).value
        assertEquals(emptyList<String>(), cardDeclaredActions(parsed))
        val evaluated = evaluateDslCard(parsed, LocalCardEnv())!!
        val row = (evaluated.blocks.first() as CardBlock.Rows).items.first()
        assertEquals("", row.actionId)

        // Embedded #c= link inside JSON copyText must NOT hijack outer card parsing.
        val innerLink = encodeCardLink(BUILTIN_CARDS.first().rawSource)!!
        val outerJson =
            """{"v":1,"id":"outer-card","name":"Outer","blocks":[{"type":"chips","items":[{"label":"Share","copyText":"$innerLink"}]}]}"""
        val outerParsed = (parseCardTemplate(outerJson) as DecodeResult.Ok).value
        assertEquals("outer-card", outerParsed.id)
    }

    @Test
    fun evaluatorHandlesCamelCaseParamsChronometerBooleanDotsAndNullFields() {
        val json =
            """{
                "v":1,"id":"rich-card","name":"Rich","subtitle":null,"footer":null,
                "params":{
                    "homeCity":{"type":"tz","label":"City","default":"Europe/London"},
                    "targetDate":{"type":"date","label":"Date","default":"2027-01-01"}
                },
                "blocks":[
                    {"type":"hero","label":"Countdown","value":"{tz.@homeCity.code}","detail":null,"chronometerTargetMs":"{countdown.@targetDate.epoch_ms}","countDown":true},
                    {"type":"dots","values":[true,false,true]},
                    {"type":"rows","items":[{"title":"Note","subtitle":null,"lines":2}]},
                    {"type":"chips","items":[{"label":"Copy","symbol":"link","copyText":"hi"}]}
                ]
            }"""
        val parsed = (parseCardTemplate(json) as DecodeResult.Ok).value
        val evaluated = evaluateDslCard(parsed, LocalCardEnv(nowMs = 1_780_000_000_000L))!!
        assertEquals("", evaluated.subtitle)
        assertEquals("", evaluated.footer)
        val hero = evaluated.blocks[0] as CardBlock.Hero
        assertEquals("LON", hero.value)
        assertEquals("", hero.detail)
        assertTrue(hero.chronometerTargetMs > 0L)
        assertTrue(hero.countDown)
        val dots = evaluated.blocks[1] as CardBlock.Dots
        assertEquals(listOf(1, 0, 1), dots.values)
        val row = (evaluated.blocks[2] as CardBlock.Rows).items.first()
        assertEquals("", row.subtitle)
        assertEquals(2, row.lines)
        val chip = (evaluated.blocks[3] as CardBlock.Chips).items.first()
        assertEquals("link", chip.symbol)
    }
}
