package dev.vulcanlauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionsTest {
    @Test
    fun sanitizeTextStripsControlBidiZalgoAndInvisibleFillersWhileKeepingZwnj() {
        val evil = "  Hello\u202E\u200B\u0007\n\n\tWorld\u2066!\uFEFF  "
        assertEquals("Hello World!", sanitizeText(evil, 48))
        assertEquals("Line one Line two", sanitizeText("Line one\r\nLine two", 48))
        assertEquals("", sanitizeText("\u0000\u202E\n\t   ", 48))
        // Invisible filler characters alone produce empty string (no invisible clickable cards)
        assertEquals("", sanitizeText("\u2800\u3164\uFFA0", 48))
        // Persian ZWNJ (U+200C) is preserved between characters (and collapsed if repeated)
        assertEquals("می\u200Cخواهم", sanitizeText("می\u200C\u200Cخواهم", 48))
        // Anti-Zalgo: cap consecutive combining marks to 2 per base character
        val zalgo = "A" + "\u0301".repeat(20) + "B"
        assertEquals("A\u0301\u0301B", sanitizeText(zalgo, 48))
    }

    @Test
    fun sanitizeTextDoesNotSplitSurrogatePairs() {
        assertEquals("ab", sanitizeText("ab\uD83C\uDF08", 3))
        assertEquals("ab\uD83C\uDF08", sanitizeText("ab\uD83C\uDF08", 4))
        assertEquals("ok", sanitizeText("o\uD83Ck", 10))
        assertEquals("ok", sanitizeText("o\uDF08k", 10))
    }

    @Test
    fun sanitizePrefixRequiresLeadingAsciiLetter() {
        assertEquals("w", sanitizePrefix("W"))
        assertEquals("w2", sanitizePrefix("5w2!"))
        assertEquals("", sanitizePrefix("55"))
        assertEquals("notes", sanitizePrefix("..NOTES!!"))
    }

    @Test
    fun oversizedAndMalformedPayloadsAreRejected() {
        assertTrue(decodeGlanceJson(null, 1_000L) is DecodeResult.Invalid)
        assertTrue(decodeGlanceJson("not json{{{", 1_000L) is DecodeResult.Invalid)
        assertTrue(decodeGlanceJson("[]", 1_000L) is DecodeResult.Invalid)

        val hugeAscii = """{"text":"${"a".repeat(EXT_MAX_JSON_BYTES)}"}"""
        assertEquals(DecodeResult.Invalid("payload_too_large"), decodeGlanceJson(hugeAscii, 1_000L))

        val hugeUtf8 = """{"text":"${"日".repeat(12_000)}"}"""
        assertTrue(hugeUtf8.length < EXT_MAX_JSON_BYTES)
        assertTrue(hugeUtf8.toByteArray(Charsets.UTF_8).size > EXT_MAX_JSON_BYTES)
        assertEquals(DecodeResult.Invalid("payload_too_large"), decodeGlanceJson(hugeUtf8, 1_000L))
    }

    @Test
    fun decodeGlanceRespectsLengthAndExpiry() {
        val now = 1_700_000_000_000L
        val ok = decodeGlanceJson("""{"text":"  24°\nClear  ","expiresAt":${now + 60_000}}""", now)
        assertEquals(DecodeResult.Ok(GlancePayload("24° Clear", now + 60_000)), ok)
        assertEquals(DecodeResult.Ok(null), decodeGlanceJson("""{"text":"Stale","expiresAt":${now - 1}}""", now))
        assertEquals(DecodeResult.Ok(null), decodeGlanceJson("""{"text":"   "}""", now))
        val longRes = decodeGlanceJson("""{"text":"${"x".repeat(200)}"}""", now) as DecodeResult.Ok
        assertEquals(EXT_MAX_GLANCE_CHARS, longRes.value!!.text.length)
    }

    @Test
    fun decodeCardSupportsAllSixApplianceBlocksAndBounds() {
        val now = 1_700_000_000_000L
        val json =
            """{
                "title":"Weather",
                "subtitle":"Bengaluru",
                "blocks":[
                    {"type":"hero","value":"27°","label":"BENGALURU","detail":"Partly cloudy","badge":"LIVE","tone":"accent","symbol":"partly_cloudy","progress":120},
                    {"type":"columns","items":[{"label":"1P","value":"28°","symbol":"sun"},{"label":"3P","value":"29°","symbol":"cloud"},{"label":"5P","value":"26°","symbol":"rain"},{"label":"7P","value":"23°","symbol":"moon"},{"label":"EXTRA","value":"20°"}]},
                    {"type":"sparkline","values":[22,25,27,29,28,26,23],"minLabel":"22°","maxLabel":"29°","altText":"Hourly temp"},
                    {"type":"dots","values":[1,3,0,2,1,3,3],"labels":["M","T","W","T","F","S","S"],"altText":"7-day streak"},
                    {"type":"rows","items":[{"title":"Rain chance","value":"10%","symbol":"droplet","lines":9,"progress":-10,"actionId":"open","inline":true}]},
                    {"type":"chips","items":[{"label":"Refresh","symbol":"refresh","actionId":"r","inline":true},{"label":"A"},{"label":"B"},{"label":"DROPPED"}]}
                ],
                "footer":"Updated now"
            }"""
        val card = (decodeCardJson(json, "Fallback", now) as DecodeResult.Ok).value!!
        assertEquals(6, card.blocks.size)
        val hero = card.blocks[0] as CardBlock.Hero
        assertEquals("27°", hero.value)
        assertEquals("partly_cloudy", hero.symbol)
        assertEquals(ExtTone.ACCENT, hero.tone)
        assertEquals(100, hero.progress)
        val cols = card.blocks[1] as CardBlock.Columns
        assertEquals(EXT_MAX_COLUMNS, cols.items.size)
        val spark = card.blocks[2] as CardBlock.Sparkline
        assertEquals(7, spark.values.size)
        val dots = card.blocks[3] as CardBlock.Dots
        assertEquals(listOf(1, 3, 0, 2, 1, 3, 3), dots.values)
        val rows = card.blocks[4] as CardBlock.Rows
        assertEquals(3, rows.items[0].lines)
        assertEquals(0, rows.items[0].progress)
        val chips = card.blocks[5] as CardBlock.Chips
        assertEquals(EXT_MAX_CHIPS, chips.items.size)

        // AllowExpired returns expired Home cards for dimmed stale display; Now hides them
        val expJson = """{"title":"Old","subtitle":"Hi","expiresAt":${now - 10}}"""
        assertEquals(DecodeResult.Ok(null), decodeCardJson(expJson, "X", now, allowExpired = false))
        assertTrue((decodeCardJson(expJson, "X", now, allowExpired = true) as DecodeResult.Ok).value != null)
    }

    @Test
    fun decodeSearchCapsResultsAndPrefixRulesEnforcePrivacy() {
        val items =
            (0 until 20).joinToString(",") { i ->
                """{"title":"Hit $i","subtitle":"Sub $i","value":"$i°C","symbol":"sun","copyText":"c$i"}"""
            }
        val res = decodeSearchJson("""{"results":[$items]}""") as DecodeResult.Ok
        assertEquals(EXT_MAX_SEARCH_RESULTS, res.value.size)
        assertEquals("0°C", res.value[0].value)

        // ALL search extensions default to prefix-only (even without INTERNET!)
        val noNet = ExtMeta("p.off", ".A", "Notes", "", "p.off.v", setOf(ExtCap.SEARCH), "n", true, hasInternet = false)
        val hasNet =
            ExtMeta("p.net", ".A", "Weather", "", "p.net.v", setOf(ExtCap.SEARCH), "w", true, hasInternet = true)
        assertTrue(effectivePrefixOnly(noNet, ExtPref()))
        assertFalse(effectivePrefixOnly(noNet, ExtPref(allowAllQueries = true)))
        // Extensions holding INTERNET can NEVER bypass prefix-only
        assertTrue(effectivePrefixOnly(hasNet, ExtPref(allowAllQueries = true)))

        assertNull(matchSearchQuery("tokyo", prefix = "w", prefixOnly = true))
        assertEquals(
            SearchMatch("tokyo", viaPrefix = true),
            matchSearchQueryDetailed("w tokyo", "w", prefixOnly = true),
        )
        assertEquals(
            SearchMatch("notes", viaPrefix = false),
            matchSearchQueryDetailed("notes", "n", prefixOnly = false),
        )
    }

    @Test
    fun allowListGrantsAndTrustRevocationWorkForNetworkAndCertChange() {
        val meta =
            ExtMeta(
                "p.ext",
                ".A",
                "Ext",
                "",
                "p.ext.v",
                setOf(ExtCap.GLANCE, ExtCap.SEARCH),
                "e",
                true,
                hasInternet = false,
                certSha256 = "aaa111",
            )
        // Update added SEARCH, but user only granted GLANCE -> SEARCH stays OFF!
        val grantedOnlyGlance = ExtPref(enabled = true, grantedCaps = setOf(ExtCap.GLANCE), certSha256 = "aaa111")
        assertTrue(isCapEnabled(meta, grantedOnlyGlance, ExtCap.GLANCE))
        assertFalse(isCapEnabled(meta, grantedOnlyGlance, ExtCap.SEARCH))

        // Signing certificate changed -> auto-disabled with EXT_REVOKE_CERT
        val resigned = meta.copy(certSha256 = "bbb222")
        val (pCert, rCert) = reconcileTrust(resigned, grantedOnlyGlance)
        assertEquals(EXT_REVOKE_CERT, rCert)
        assertFalse(pCert.enabled)
        assertEquals(EXT_REVOKE_CERT, pCert.revokedReason)

        // Gained INTERNET after enablement -> auto-disabled with EXT_REVOKE_NETWORK
        val gainedNet = meta.copy(hasInternet = true)
        val (pNet, rNet) = reconcileTrust(gainedNet, grantedOnlyGlance)
        assertEquals(EXT_REVOKE_NETWORK, rNet)
        assertFalse(pNet.enabled)
        assertEquals(EXT_REVOKE_NETWORK, pNet.revokedReason)
    }

    @Test
    fun circuitBreakerIsolatesPerCapability() {
        val cb = CircuitBreaker()
        val pkg = "com.bad.ext"
        // 5 failures on SEARCH pause SEARCH only — GLANCE and CARD stay allowed!
        repeat(EXT_FAILURES_TO_PAUSE) { i -> cb.recordFailure(pkg, ExtCap.SEARCH, "timeout", 1_000L * (i + 1)) }
        assertFalse(cb.allow(pkg, ExtCap.SEARCH, 999_999_999L))
        assertTrue(cb.allow(pkg, ExtCap.GLANCE, 10_000L))
        assertTrue(cb.allow(pkg, ExtCap.CARD, 10_000L))
        assertTrue(cb.worstStatus(pkg).autoPaused)

        cb.reset(pkg)
        assertTrue(cb.allow(pkg, ExtCap.SEARCH, 10_001L))
    }

    @Test
    fun prefsRoundTripBackupExclusionAndItemSurfaceValidation() {
        assertTrue(EXT_DATA_KEY in PASSING_STATE)
        val input =
            mapOf(
                "com.a" to
                    ExtPref(
                        enabled = true,
                        grantedCaps = setOf(ExtCap.GLANCE, ExtCap.CARD),
                        trustedInternet = false,
                        certSha256 = "deadbeef",
                        revokedReason = "",
                        allowAllQueries = true,
                        searchPrefix = "n",
                    ),
            )
        assertEquals(input, extPrefsFromJson(extPrefsToJson(input)))

        val extItem =
            Item(0, 0, 0, w = 4, h = 2, pkg = "com.a", cls = "forecast", action = EXT_CARD_ACTION, surface = "floating")
        assertTrue(extItem.isExtCard)
        assertTrue(extItem.isBlock)
        assertFalse(extItem.isAction)
        assertEquals("floating", wellFormed(extItem)!!.surface)
        assertEquals("", wellFormed(extItem.copy(surface = "evil"))!!.surface)
    }

    @Test
    fun parseCardSpecsAndCapabilities() {
        val specs = parseCardSpecs("forecast:Forecast:4x2,compact:Compact:2x1,999:Skip:2x1", "Weather")
        assertEquals(2, specs.size)
        assertEquals(ExtCardSpec("forecast", "Forecast", 4, 2), specs[0])
        assertEquals(ExtCardSpec("compact", "Compact", 2, 1), specs[1])
        assertEquals(setOf(ExtCap.GLANCE, ExtCap.CARD, ExtCap.SEARCH), parseCapabilities("glance, now_card, search"))
    }

    @Test
    fun multiSignerCertPinningAlwaysFitsSingle64CharDigest() {
        val c1 = "a".repeat(64)
        val c2 = "b".repeat(64)
        val c3 = "c".repeat(64)
        // Single signer keeps direct 64-char digest.
        assertEquals(c1, combineCertDigests(listOf(c1)))
        // Multi-signer / v3 key rotation hashes sorted digests into a single 64-char digest (order-independent).
        val combined1 = combineCertDigests(listOf(c2, c1, c3))
        val combined2 = combineCertDigests(listOf(c3, c2, c1))
        assertEquals(64, combined1.length)
        assertEquals(combined1, combined2)
        // Round-trips cleanly through extPrefsFromJson without truncation.
        val prefs = mapOf("com.multi" to ExtPref(enabled = true, certSha256 = combined1))
        assertEquals(combined1, extPrefsFromJson(extPrefsToJson(prefs))["com.multi"]?.certSha256)
        assertTrue(EXT_PUSH_MIN_INTERVAL_MS >= 30_000L)
    }

    @Test
    fun decodeCardSupportsRingAndClockNativeCanvasBlocks() {
        val now = 1_700_000_000_000L
        val json =
            """{
                "title":"Dials",
                "blocks":[
                    {"type":"ring","value":120,"label":"POWER","text":"100%","subtext":"25°C","tone":"ok"},
                    {"type":"clock","hour":26,"minute":65,"label":"VULCAN","day":40,"showDate":true}
                ]
            }"""
        val card = (decodeCardJson(json, "Fallback", now) as DecodeResult.Ok).value!!
        assertEquals(2, card.blocks.size)
        val ring = card.blocks[0] as CardBlock.Ring
        assertEquals(100, ring.value)
        assertEquals(ExtTone.OK, ring.tone)
        val clock = card.blocks[1] as CardBlock.Clock
        assertEquals(2, clock.hour)
        assertEquals(5, clock.minute)
        assertEquals(31, clock.day)
        assertTrue(clock.showDate)
    }

    @Test
    fun removeAppsAndMissingAppsPreservePlacedExtensionCards() {
        val extCard =
            Item(
                page = 0,
                x = 0,
                y = 0,
                w = 4,
                h = 2,
                pkg = "com.example.weather",
                cls = "forecast",
                action = EXT_CARD_ACTION,
                label = "Weather",
            )
        val normalApp = Item(page = 0, x = 0, y = 2, pkg = "com.example.gone", cls = "Main")
        assertEquals(1, missingApps(listOf(extCard, normalApp)) { true })
        val kept = removeApps(listOf(extCard, normalApp)) { true }
        assertEquals(1, kept.size)
        assertEquals(extCard, kept.first())
    }
}
