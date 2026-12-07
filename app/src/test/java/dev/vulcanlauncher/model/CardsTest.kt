package dev.vulcanlauncher.model

import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardsTest {

    @Test
    fun builtInStarterCardsAllParseCleanly() {
        assertEquals(4, BUILTIN_CARDS.size)
        val byId = BUILTIN_CARDS.associateBy { it.id }
        assertEquals(CardKind.HTML, byId["battery-ring"]?.kind)
        assertEquals(CardKind.HTML, byId["analog-clock"]?.kind)
        assertEquals(CardKind.DSL, byId["year-progress"]?.kind)
        assertEquals(CardKind.DSL, byId["world-clocks"]?.kind)
    }

    @Test
    fun parseHtmlCardAndRejectInvalidMetadataOrOversized() {
        val html =
            """<script type="application/json" id="vulcan">
            {"v":1,"id":"my-card","name":"Custom Ring","size":"3x2","refresh":"battery","tap":"copy:hello","params":{"lbl":{"type":"text","label":"Label","default":"HI"}}}
            </script><div>hi</div>"""
        val res = parseCardTemplate(html) as DecodeResult.Ok
        assertEquals("my-card", res.value.id)
        assertEquals("Custom Ring", res.value.name)
        assertEquals(CardKind.HTML, res.value.kind)
        assertEquals(3, res.value.defaultW)
        assertEquals(2, res.value.defaultH)
        assertEquals(CardRefresh.BATTERY, res.value.refresh)
        assertEquals("copy:hello", res.value.tapAction)
        assertEquals(1, res.value.params.size)

        assertTrue(parseCardTemplate("<div>no metadata</div>") is DecodeResult.Invalid)
        assertTrue(parseCardTemplate("a".repeat(CARD_MAX_HTML_BYTES + 10)) is DecodeResult.Invalid)
        assertEquals("", sanitizeCardAction("intent://evil"))
        assertEquals("", sanitizeCardAction("https://phish.example"))
        assertEquals("vulcan:search", sanitizeCardAction("vulcan:search"))
    }

    @Test
    fun cardLinkRoundTripWorksForHtmlAndDsl() {
        val starter = BUILTIN_CARDS.first { it.id == "battery-ring" }
        val link = encodeCardLink(starter.rawSource)
        assertNotNull(link)
        assertTrue(link!!.startsWith("https://vulcanlauncher.dev/design/#c="))

        val parsed = parseCardTemplate(link) as DecodeResult.Ok
        assertEquals(starter.id, parsed.value.id)
        assertEquals(CardKind.HTML, parsed.value.kind)
        assertNull(decodeCardLink("https://evil.example/#c=abc"))
    }

    @Test
    fun resolveCardTokensEvaluatesOfflineTelemetryDatesAndWorldClocks() {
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
            )
        val params = mapOf("c1" to "Europe/London", "use24h" to "true", "fahrenheit" to "true")

        assertEquals("2026", resolveCardTokens("{date.year}", env, params))
        assertEquals("4", resolveCardTokens("{date.quarter}", env, params))
        assertEquals("82%", resolveCardTokens("{battery.pct}%", env, params))
        assertEquals("CHARGING", resolveCardTokens("{battery.state}", env, params))
        assertEquals("78.8°F", resolveCardTokens("{battery.temp}", env, params))
        assertEquals("LON", resolveCardTokens("{tz.@c1.code}", env, params))
        assertTrue(resolveCardTokens("{tz.@c1.symbol}", env, params) in setOf("sun", "moon"))
        assertEquals("2.4/4.0G", resolveCardTokens("{ram.used_gb}/{ram.total_gb}G", env, params))
        assertEquals("3h 15m", resolveCardTokens("{device.uptime}", env, params))
        assertEquals("", resolveCardTokens("{unknown.token}", env, params))
    }

    @Test
    fun evaluateBuiltInDslCardsProducesValidSixBlockPayloads() {
        val yearCard = BUILTIN_CARDS.first { it.id == "year-progress" }
        val env = LocalCardEnv(batteryPct = 90)
        val withStats = evaluateDslCard(yearCard, env, mapOf("showSubStats" to "true"))
        assertNotNull(withStats)
        assertEquals(3, withStats!!.blocks.size)
        assertTrue(withStats.blocks[0] is CardBlock.Hero)
        assertTrue(withStats.blocks[1] is CardBlock.Dots)
        assertTrue(withStats.blocks[2] is CardBlock.Columns)

        // Parameter toggle hides optional block cleanly.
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
    fun prepareHtmlCardDocumentInjectsCspThemeAndVulcanState() {
        val batteryCard = BUILTIN_CARDS.first { it.id == "battery-ring" }
        val theme = CardThemeVars(true, "#1E1E1E", "#FFFFFF", "#AAAAAA", "#E85D04", "#333333", false)
        val doc = prepareHtmlCardDocument(batteryCard, LocalCardEnv(batteryPct = 77), mapOf("label" to "CELL"), theme)
        assertTrue(doc.contains("Content-Security-Policy"))
        assertTrue(doc.contains("default-src 'none'"))
        assertTrue(doc.contains("--v-accent: #E85D04;"))
        assertTrue(doc.contains("window.VULCAN ="))
        assertTrue(doc.contains("\"pct\":77"))
        assertTrue(doc.contains("\"label\":\"CELL\""))
        assertFalse(doc.contains("id=\"vulcan\""))
    }

    @Test
    fun htmlCardStateHashChangesWhenParamOrBatteryChanges() {
        val batteryCard = BUILTIN_CARDS.first { it.id == "battery-ring" }
        val theme = CardThemeVars(false, "#EEEEEE", "#111111", "#666666", "#E85D04", "#DDDDDD", false)
        val h1 = htmlCardStateHash(batteryCard, LocalCardEnv(batteryPct = 77), mapOf("label" to "A"), theme)
        val h2 = htmlCardStateHash(batteryCard, LocalCardEnv(batteryPct = 78), mapOf("label" to "A"), theme)
        val h3 = htmlCardStateHash(batteryCard, LocalCardEnv(batteryPct = 77), mapOf("label" to "B"), theme)
        assertFalse(h1 == h2)
        assertFalse(h1 == h3)
    }
}
