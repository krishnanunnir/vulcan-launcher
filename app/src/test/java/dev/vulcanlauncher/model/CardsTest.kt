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
        assertEquals("", sanitizeCardAction("media:delete"))
        assertEquals("", sanitizeCardAction("app:com.example"))
        assertEquals("vulcan:search", sanitizeCardAction("vulcan:search"))
        assertEquals("counter:water:+1", sanitizeCardAction("counter:water:+1"))
        assertEquals("timer:focus:toggle:25", sanitizeCardAction("timer:focus:toggle:25"))
        assertEquals("timer:focus:reset", sanitizeCardAction("timer:focus:reset"))
        assertEquals("media:toggle", sanitizeCardAction("media:toggle"))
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

    @Test
    fun tier1AndTier2TokensTimersStreaksAndCustomColorsWork() {
        val cal =
            Calendar.getInstance().apply {
                set(2026, Calendar.DECEMBER, 7, 14, 30, 0)
                set(Calendar.MILLISECOND, 0)
            }
        val nowMs = cal.timeInMillis
        val daily = mapOf("2026-12-07" to 6, "2026-12-06" to 4, "2026-12-05" to 1)
        val (streak, week) = computeCounterHistory(daily, nowMs)
        assertEquals(3, streak)
        assertEquals(listOf(0, 0, 0, 0, 1, 3, 3), week)

        val env =
            LocalCardEnv(
                nowMs = nowMs,
                batteryHistory = listOf(92f, 88f, 84f),
                counters = mapOf("water" to 6),
                counterStreaks = mapOf("water" to streak),
                counterWeeks = mapOf("water" to week),
                timers =
                    mapOf(
                        "focus" to
                            CardTimerState(targetMs = nowMs + 15 * 60_000L, remainingMs = 15 * 60_000L, running = true),
                    ),
                nextAlarmMs = nowMs + 8 * 3_600_000L + 30 * 60_000L,
                mediaTitle = "Midnight City",
                mediaArtist = "M83",
                mediaPlaying = true,
                nextEventTitle = "Design Review",
                nextEventBeginMs = nowMs + 25 * 60_000L,
                eventsTodayCount = 3,
                notifCount = 4,
            )
        val params = mapOf("goal" to "8", "start" to "2026-11-30", "accent" to "#E8721C")

        // Tier 1: calendar, greeting, alarm, since, counters, timers
        assertEquals("December", resolveCardTokens("{date.month_name}", env, params))
        assertEquals("Monday", resolveCardTokens("{date.weekday}", env, params))
        assertEquals("2026-12-07", resolveCardTokens("{date.iso}", env, params))
        assertEquals("Good afternoon", resolveCardTokens("{time.greeting}", env, params))
        assertEquals("sun", resolveCardTokens("{time.symbol}", env, params))
        assertEquals("24", resolveCardTokens("{month.days_left}", env, params))
        assertEquals("9", resolveCardTokens("{day.hours_left}", env, params))
        assertEquals("true", resolveCardTokens("{alarm.set}", env, params))
        assertEquals("23:00", resolveCardTokens("{alarm.time}", env, params))
        assertEquals("8h 30m", resolveCardTokens("{alarm.in}", env, params))
        assertEquals("7", resolveCardTokens("{since.@start.days}", env, params))
        assertEquals("1", resolveCardTokens("{since.@start.weeks}", env, params))
        assertEquals("75", resolveCardTokens("{counter.water.pct:@goal}", env, params))
        assertEquals("3", resolveCardTokens("{counter.water.streak}", env, params))
        assertEquals("true", resolveCardTokens("{timer.focus.running}", env, params))
        assertEquals("RUNNING", resolveCardTokens("{timer.focus.state}", env, params))
        assertEquals("15:00", resolveCardTokens("{timer.focus.remaining}", env, params))

        // Tier 2: calendar, media, notifications
        assertEquals("true", resolveCardTokens("{next_event.has}", env, params))
        assertEquals("Design Review", resolveCardTokens("{next_event.title}", env, params))
        assertEquals("in 25m", resolveCardTokens("{next_event.in}", env, params))
        assertEquals("3", resolveCardTokens("{events.today_count}", env, params))
        assertEquals("true", resolveCardTokens("{media.playing}", env, params))
        assertEquals("Midnight City", resolveCardTokens("{media.title}", env, params))
        assertEquals("M83", resolveCardTokens("{media.artist}", env, params))
        assertEquals("PLAYING", resolveCardTokens("{media.state}", env, params))
        assertEquals("4", resolveCardTokens("{notif.count}", env, params))

        // Custom colors + new dots & sparkline sources
        val json =
            """{
                "v":1,"id":"colors-card","name":"Custom","size":"4x2",
                "params":{"accent":{"type":"text","label":"Accent","default":"#E8721C"}},
                "colors":{"bg":"#1C1B1A","text":"#F5F2EB","accent":"{param.accent}"},
                "blocks":[
                    {"type":"dots","source":"week.days"},
                    {"type":"dots","source":"counter.water.week"},
                    {"type":"sparkline","source":"battery.history","style":"line"}
                ]
            }"""
        val tpl = (parseCardTemplate(json) as DecodeResult.Ok).value
        val payload = evaluateDslCard(tpl, env)!!
        assertNotNull(payload.colors)
        assertEquals(0xFF1C1B1A.toInt(), payload.colors!!.bg)
        assertEquals(0xFFF5F2EB.toInt(), payload.colors!!.text)
        assertEquals(0xFFE8721C.toInt(), payload.colors!!.accent)
        assertNull(sanitizeHexColor("not-a-color"))
        assertNull(sanitizeHexColor("#12345678"))
        assertEquals(7, (payload.blocks[0] as CardBlock.Dots).values.size)
        assertEquals(week, (payload.blocks[1] as CardBlock.Dots).values)
        assertEquals(listOf(92f, 88f, 84f), (payload.blocks[2] as CardBlock.Sparkline).values)

        // State sanitization preserves counterDays and timers cleanly
        val savedState =
            sanitizeCardStateJson(
                """{"counters":{"water":6},"counterDays":{"water":{"2026-12-07":6,"bad":9}},"timers":{"focus":{"targetMs":12345,"remainingMs":60000,"running":true}}}""",
            )!!
        val stateJson = JSONObject(savedState)
        assertEquals(6, stateJson.getJSONObject("counterDays").getJSONObject("water").getInt("2026-12-07"))
        assertFalse(stateJson.getJSONObject("counterDays").getJSONObject("water").has("bad"))
        assertEquals(true, stateJson.getJSONObject("timers").getJSONObject("focus").getBoolean("running"))
    }

    @Test
    fun customSvgSymbolsParseSafelyForButtonsAndBlocks() {
        val outlined = "svg:M12 2L15 9L22 10L17 15L18 22L12 18.5L6 22L7 15L2 10L9 9Z"
        val filled = "svgf:M12 3a9 9 0 1 0 9 9h-9z"
        assertEquals(outlined, sanitizeSymbol(outlined))
        assertEquals(filled, sanitizeSymbol(filled))
        assertTrue(parseSvgPathOps("M12 3a9 9 0 1 0 9 9h-9z")!!.isNotEmpty())
        assertTrue(parseSvgPathOps("M0 0 A1e38 1e38 0 1 1 20 20")!!.isNotEmpty())

        // Reject malformed, empty, HTML/script, and oversized paths.
        assertNull(sanitizeSymbol("svg:"))
        assertNull(sanitizeSymbol("svg:<script>alert(1)</script>"))
        assertNull(sanitizeSymbol("svg:M0 0 " + "L1 1 ".repeat(100)))
        assertNull(sanitizeSymbol("svg:M1 1 X2 2"))

        // Works end-to-end inside a card chip button.
        val json =
            """{"v":1,"id":"svg-btn","name":"SVG","blocks":[{"type":"chips","items":[{"label":"Custom","symbol":"$outlined","actionId":"vulcan:search"}]}]}"""
        val tpl = (parseCardTemplate(json) as DecodeResult.Ok).value
        val payload = evaluateDslCard(tpl, LocalCardEnv())!!
        val chip = (payload.blocks.single() as CardBlock.Chips).items.single()
        assertEquals(outlined, chip.symbol)
    }
}
