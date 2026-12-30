package dev.vulcanlauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchConfigTest {
    @Test
    fun whatIsNewStartsOff() {
        val c = SearchConfig()
        assertTrue(c.activeEngines().isEmpty())
        assertFalse(
            c.usageRanking ||
                c.searchBookmarks ||
                c.searchNotes ||
                c.clipboardSuggest ||
                c.saveHistory ||
                c.learnHabits ||
                c.autoLaunchExact,
        )
        assertTrue(c.appQuickActions)
        assertEquals(c, searchConfigFromJson(searchConfigToJson(c)))
        val toggled = c.copy(learnHabits = true, appQuickActions = false, autoLaunchExact = true)
        assertEquals(toggled, searchConfigFromJson(searchConfigToJson(toggled)))
        // A turned-off engine's alias, or a turned-off section's, is a plain word.
        assertNull(parseSearchQuery("yt lo-fi", c).engine)
        val p = parseSearchQuery("c mom", c, sectionOn = { it != SearchScope.CONTACTS })
        assertEquals(SearchScope.ALL, p.scope)
        assertEquals("c mom", p.query)
        assertEquals(SearchScope.NOTES, parseSearchQuery("n eggs", c, sectionOn = { true }).scope)
    }

    @Test
    fun prefixAndSuffixAliases() {
        val cfg = SearchConfig(enabledOverrides = mapOf("youtube" to true, "play" to true))
        // Prefix section alias
        val p1 = parseSearchQuery("c mom", cfg)
        assertEquals(SearchScope.CONTACTS, p1.scope)
        assertEquals("mom", p1.query)
        assertNull(p1.engine)

        // Colon prefix section alias
        val p2 = parseSearchQuery("s:wifi", cfg)
        assertEquals(SearchScope.SETTINGS, p2.scope)
        assertEquals("wifi", p2.query)

        // Browse section with trailing space
        val p3 = parseSearchQuery("n ", cfg)
        assertEquals(SearchScope.NOTES, p3.scope)
        assertEquals("", p3.query)
        assertTrue(p3.browseSection)

        // Prefix engine alias
        val p4 = parseSearchQuery("yt lo-fi beats", cfg)
        assertEquals("youtube", p4.engine?.id)
        assertEquals("lo-fi beats", p4.query)

        // Engine alias with trailing space pins the chip cleanly before the query is typed
        val p4b = parseSearchQuery("yt ", cfg)
        assertEquals("youtube", p4b.engine?.id)
        assertEquals("", p4b.query)
        assertEquals("yt", p4b.aliasUsed)

        // Suffix aliases are opt-in: a word typed last stays a word by default.
        assertFalse(cfg.suffixAliases)
        val sfx = cfg.copy(suffixAliases = true)

        // Suffix engine alias
        val p5 = parseSearchQuery("lo-fi beats yt", sfx)
        assertEquals("youtube", p5.engine?.id)
        assertEquals("lo-fi beats", p5.query)

        // Suffix section alias
        val p6 = parseSearchQuery("mom c", sfx)
        assertEquals(SearchScope.CONTACTS, p6.scope)
        assertEquals("mom", p6.query)

        // Suffix aliases disabled
        val p7 = parseSearchQuery("lo-fi beats yt", cfg)
        assertNull(p7.engine)
        assertEquals("lo-fi beats yt", p7.query)

        // Tool expressions must NEVER be hijacked by suffix aliases (e.g. "m" maps or "s" settings).
        val conv = parseSearchQuery("5 km in m", sfx)
        assertNull(conv.engine)
        assertEquals(SearchScope.ALL, conv.scope)
        val dur = parseSearchQuery("30 s", sfx)
        assertEquals(SearchScope.ALL, dur.scope)
        val url = parseSearchQuery("https://example.com", sfx)
        assertEquals(SearchScope.ALL, url.scope)
        assertNull(url.engine)
    }

    @Test
    fun customEnginesRoundTripAndNormalization() {
        assertEquals("https://github.com/search?q=%s", normalizeEngineTemplate("github.com/search?q={{query}}"))
        assertEquals("https://kagi.com/search?q=%s", normalizeEngineTemplate("https://kagi.com/search?q=%s"))
        assertNull(normalizeEngineTemplate("javascript:alert(%s)"))
        assertNull(normalizeEngineTemplate("https://example.com/no-placeholder"))

        val cfg =
            SearchConfig(
                engineOrder = listOf("youtube", "google", "custom:gh"),
                enabledOverrides = mapOf("duckduckgo" to true, "reddit" to false),
                engineAliases = mapOf("google" to listOf("gg")),
                customEngines =
                    listOf(
                        CustomSearchEngine(
                            id = "custom:gh",
                            name = "GitHub",
                            urlTemplate = "https://github.com/search?q=%s",
                            aliases = listOf("gh"),
                            browserPkg = "org.mozilla.firefox",
                        ),
                    ),
                sectionAliases = mapOf(SearchScope.NOTES to listOf("memo")),
                suffixAliases = false,
                usageRanking = true,
                saveHistory = true,
                searchBookmarks = true,
                searchNotes = false,
            )
        val decoded = searchConfigFromJson(searchConfigToJson(cfg))
        assertEquals(cfg, decoded)
        assertEquals("custom:gh", parseSearchQuery("gh vulcan", decoded).engine?.id)
        assertEquals(SearchScope.NOTES, parseSearchQuery("memo groceries", decoded).scope)
        assertTrue(decoded.isEnabled(BUILTIN_ENGINES_BY_ID.getValue("duckduckgo")))
        assertFalse(decoded.isEnabled(BUILTIN_ENGINES_BY_ID.getValue("reddit")))
    }

    @Test
    fun nicknamesTriggersAndRoundTrip() {
        val entries =
            listOf(
                NicknameEntry("com.bank/.Main/0", "app", "MyBank", listOf("pay", "wallet"), trigger = "bk"),
                NicknameEntry("android.settings.WIFI_SETTINGS", "setting", "Wi-Fi", listOf("wlan"), trigger = ""),
            )
        val decoded = nicknamesFromJson(nicknamesToJson(entries))
        assertEquals(entries, decoded)
        assertEquals("com.bank/.Main/0", matchTrigger("bk ", decoded)?.target)
        assertEquals("com.bank/.Main/0", matchTrigger("BK ", decoded)?.target)
        assertNull(matchTrigger("bk", decoded))
        assertNull(matchTrigger("bk more ", decoded))
    }

    @Test
    fun chromeBookmarksHtmlImportAndMerge() {
        val html =
            """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <DL><p>
              <DT><H3>Dev &amp; Tools</H3>
              <DL><p>
                <DT><A HREF="https://kotlinlang.org/docs/">Kotlin &amp; Docs</A>
                <DT><A HREF="javascript:void(0)">Bad Script</A>
                <DT><A HREF="https://vulcanlauncher.dev/">Vulcan</A>
              </DL><p>
              <DT><A HREF="https://vulcanlauncher.dev/">Duplicate Vulcan</A>
            </DL><p>
            """
                .trimIndent()
        val parsed = parseChromeBookmarksHtml(html, now = 1000L)
        assertEquals(2, parsed.size)
        assertEquals("Kotlin & Docs", parsed[0].title)
        assertEquals("Dev & Tools", parsed[0].folder)
        assertEquals("https://kotlinlang.org/docs/", parsed[0].url)
        assertEquals("Vulcan", parsed[1].title)

        val existing = listOf(BookmarkItem("bm_0", "Existing", "https://vulcanlauncher.dev/"))
        val (merged, added) = mergeBookmarks(existing, parsed)
        assertEquals(1, added)
        assertEquals(2, merged.size)
        assertEquals(merged, bookmarksFromJson(bookmarksToJson(merged)))
        assertEquals(listOf("Kotlin & Docs"), searchBookmarks(merged, "kotlin").map { it.title })
    }

    @Test
    fun notesAndHistoryRoundTripAndCaps() {
        val notes =
            listOf(
                NoteItem("n1", "Grocery", "Milk and eggs", 200L),
                NoteItem("n2", "", "Call plumber tomorrow\nAsk about kitchen sink", 300L),
            )
        val decodedNotes = notesFromJson(notesToJson(notes))
        assertEquals("Call plumber tomorrow", decodedNotes[0].headline)
        assertEquals("Ask about kitchen sink", decodedNotes[0].preview)
        assertEquals(listOf("n1"), searchNotes(decodedNotes, "eggs").map { it.id })

        var history = emptyList<SearchHistoryEntry>()
        for (i in 1..20) {
            history = recordHistory(history, SearchHistoryEntry("query", "q$i", "q$i", i.toLong()))
        }
        assertEquals(MAX_HISTORY_PER_KIND, history.count { it.kind == "query" })
        // Duplicate moves to top instead of duplicating.
        history = recordHistory(history, SearchHistoryEntry("query", "q10", "q10", 999L))
        assertEquals("q10", history.first().value)
        assertEquals(MAX_HISTORY_PER_KIND, history.count { it.kind == "query" })
        assertEquals(history, historyFromJson(historyToJson(history)))
    }

    @Test
    fun malformedJsonDecodesSafely() {
        assertNotNull(searchConfigFromJson("{bad json"))
        assertEquals(emptyList<NicknameEntry>(), nicknamesFromJson("not-json"))
        assertEquals(emptyList<BookmarkItem>(), bookmarksFromJson("""[{"url":"javascript:x"}]"""))
        assertEquals(emptyList<NoteItem>(), notesFromJson("""[{"title":"","body":""}]"""))
        assertEquals(emptyList<SearchHistoryEntry>(), historyFromJson("[]"))
    }

    @Test
    fun spacedAliasesLeaveAppNamesAlone() {
        val cfg = SearchConfig(enabledOverrides = mapOf("youtube" to true, "play" to true))
        val apps = listOf("playstore", "mapmyrun", "stickynotes")
        val isApp = { t: String -> apps.any { it.startsWith(t.lowercase().replace(" ", "")) } }
        for (q in listOf("play store", "map my run", "sticky note")) {
            val p = parseSearchQuery(q, cfg, isAppName = isApp)
            assertEquals(q, null, p.engine)
            assertEquals(q, SearchScope.ALL, p.scope)
            assertEquals(q, q, p.query)
        }
        // Not an app: the alias still works, and the colon form always does.
        assertEquals("yt", parseSearchQuery("yt lo-fi", cfg, isAppName = isApp).aliasUsed)
        assertEquals("play", parseSearchQuery("play:store", cfg, isAppName = isApp).aliasUsed)
    }

    @Test
    fun aTurnedOffEnginesAliasIsAPlainWord() {
        val brave = SearchConfig().allEngines().first { it.id == "brave" }
        val off = SearchConfig(enabledOverrides = mapOf(brave.id to false))
        assertEquals(null, parseSearchQuery("br radio", off).engine)
        val on = SearchConfig(enabledOverrides = mapOf(brave.id to true))
        assertEquals("brave", parseSearchQuery("br radio", on).engine?.id)
    }

    @Test
    fun bookmarksHtmlHandlesMalformedUnclosedTagsLinearly() {
        val malformed =
            "<h3>Unclosed".repeat(5_000) +
                """<a href="https://unclosed.example">Nope""".repeat(5_000) +
                """<DL><DT><H3>Work</H3><DL><DT><A HREF="https://example.com">Ex</A></DL></DL>"""
        val items = parseChromeBookmarksHtml(malformed, now = 100L)
        assertEquals(listOf("https://example.com"), items.map { it.url })
        assertEquals("Work", items.single().folder)

        val unclosedThenValid = """<H3>Open<DT><A HREF="https://keep.example">Keep</A>"""
        assertEquals(
            listOf("https://keep.example"),
            parseChromeBookmarksHtml(unclosedThenValid, now = 100L).map { it.url },
        )
    }

    @Test
    fun bookmarksHtmlHandlesTruncatedTagTails() {
        for (tail in listOf("<", "<h", "<h3", "<h3 ", "<a", "<a ", "</d", "</dl", "</dl ")) {
            assertEquals("tail=$tail", emptyList<BookmarkItem>(), parseChromeBookmarksHtml(tail, now = 100L))
            val withValid = """<A HREF="https://ok.example">Ok</A>$tail"""
            assertEquals(
                "withValid tail=$tail",
                listOf("https://ok.example"),
                parseChromeBookmarksHtml(withValid, now = 100L).map { it.url },
            )
        }
    }

    @Test
    fun suffixAliasesDoNotInterceptWorldClockQueries() {
        val cfg =
            SearchConfig(
                suffixAliases = true,
                enabledOverrides = mapOf("google" to true),
                engineAliases = mapOf("google" to listOf("time")),
            )
        val parsed = parseSearchQuery("london time", cfg)
        assertEquals(null, parsed.engine)
        assertEquals(SearchScope.ALL, parsed.scope)
        assertEquals("london time", parsed.query)
    }

    @Test
    fun turkishLocalePreservesAliasesTriggersAndBookmarkDedup() {
        val prev = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"))
            val cfg = SearchConfig(engineAliases = mapOf("duckduckgo" to listOf("IG")))
            assertEquals(listOf("ig"), cfg.aliasesOf(BUILTIN_ENGINES_BY_ID.getValue("duckduckgo")))
            val entries = listOf(NicknameEntry("pkg/cls/0", "app", "Insta", trigger = "ig"))
            assertNotNull(matchTrigger("IG ", entries))
            val bms =
                bookmarksFromJson(
                    """[{"url":"https://INSTAGRAM.com/a","title":"A"},{"url":"https://instagram.com/a","title":"B"}]""",
                )
            assertEquals(1, bms.size)
            val (merged, added) = mergeBookmarks(bms, listOf(BookmarkItem("2", "C", "https://Instagram.com/a")))
            assertEquals(1, merged.size)
            assertEquals(0, added)
        } finally {
            java.util.Locale.setDefault(prev)
        }
    }
}
