package dev.vulcanlauncher.model

import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

// ---- Tier 1 Super Search configuration, engines, aliases, nicknames, bookmarks, notes, and history. ----

/** What a search query can be scoped to via an alias or the search bar's filter menu. */
enum class SearchScope(val key: String) {
    ALL("all"),
    APPS("apps"),
    CONTACTS("contacts"),
    SETTINGS("settings"),
    CALENDAR("calendar"),
    BOOKMARKS("bookmarks"),
    NOTES("notes"),
    SHORTCUTS("shortcuts"),
    WORLD_CLOCK("clock");

    companion object {
        fun of(key: String?): SearchScope = entries.firstOrNull { it.key == key } ?: ALL
    }
}

/** One search engine or app-handoff target shown in the compact bar or invoked by an alias. Zero INTERNET needed. */
data class SearchEngineDef(
    val id: String,
    val name: String,
    val urlTemplate: String,
    val defaultAliases: List<String>,
    val symbol: String,
    val badge: String,
    val defaultEnabled: Boolean = false,
    val appPackages: List<String> = emptyList(),
    val custom: Boolean = false,
    val browserPkg: String = "",
)

/** A user-defined custom search engine (multiple allowed; supports both `%s` and `{{query}}`). */
data class CustomSearchEngine(
    val id: String,
    val name: String,
    val urlTemplate: String,
    val aliases: List<String> = emptyList(),
    val browserPkg: String = "",
)

/**
 * Built-in offline-intent search engines and app targets. Every search opens via Android Intent in a browser or app.
 */
val BUILTIN_SEARCH_ENGINES: List<SearchEngineDef> =
    listOf(
        SearchEngineDef(
            id = "google",
            name = "Google",
            urlTemplate = "https://www.google.com/search?q=%s",
            defaultAliases = listOf("g", "ggl"),
            symbol = "globe",
            badge = "G",
            defaultEnabled = false,
        ),
        SearchEngineDef(
            id = "duckduckgo",
            name = "DuckDuckGo",
            urlTemplate = "https://duckduckgo.com/?q=%s",
            defaultAliases = listOf("ddg"),
            symbol = "globe",
            badge = "D",
            defaultEnabled = false,
        ),
        SearchEngineDef(
            id = "brave",
            name = "Brave Search",
            urlTemplate = "https://search.brave.com/search?q=%s",
            defaultAliases = listOf("br"),
            symbol = "globe",
            badge = "B",
            defaultEnabled = false,
        ),
        SearchEngineDef(
            id = "startpage",
            name = "Startpage",
            urlTemplate = "https://www.startpage.com/do/search?q=%s",
            defaultAliases = listOf("spg"),
            symbol = "globe",
            badge = "S",
            defaultEnabled = false,
        ),
        SearchEngineDef(
            id = "ecosia",
            name = "Ecosia",
            urlTemplate = "https://www.ecosia.org/search?q=%s",
            defaultAliases = listOf("eco"),
            symbol = "globe",
            badge = "E",
            defaultEnabled = false,
        ),
        SearchEngineDef(
            id = "bing",
            name = "Bing",
            urlTemplate = "https://www.bing.com/search?q=%s",
            defaultAliases = listOf("bg"),
            symbol = "globe",
            badge = "Bi",
            defaultEnabled = false,
        ),
        SearchEngineDef(
            id = "kagi",
            name = "Kagi",
            urlTemplate = "https://kagi.com/search?q=%s",
            defaultAliases = listOf("kg"),
            symbol = "globe",
            badge = "K",
            defaultEnabled = false,
        ),
        SearchEngineDef(
            id = "youtube",
            name = "YouTube",
            urlTemplate = "https://www.youtube.com/results?search_query=%s",
            defaultAliases = listOf("yt"),
            symbol = "play",
            badge = "YT",
            defaultEnabled = false,
            appPackages =
                listOf(
                    "com.google.android.youtube",
                    "app.revanced.android.youtube",
                    "com.github.libretube",
                    "org.schabi.newpipe",
                ),
        ),
        SearchEngineDef(
            id = "maps",
            name = "Maps",
            urlTemplate = "geo:0,0?q=%s",
            defaultAliases = listOf("m", "map"),
            symbol = "pin",
            badge = "M",
            defaultEnabled = false,
        ),
        SearchEngineDef(
            id = "wikipedia",
            name = "Wikipedia",
            urlTemplate = "https://en.wikipedia.org/wiki/Special:Search?search=%s",
            defaultAliases = listOf("w", "wiki"),
            symbol = "bookmark",
            badge = "W",
            defaultEnabled = false,
        ),
        SearchEngineDef(
            id = "reddit",
            name = "Reddit",
            urlTemplate = "https://www.reddit.com/search/?q=%s",
            defaultAliases = listOf("r", "rd"),
            symbol = "globe",
            badge = "R",
            defaultEnabled = false,
        ),
        SearchEngineDef(
            id = "play",
            name = "App Store",
            urlTemplate = "market://search?q=%s",
            defaultAliases = listOf("play", "store"),
            symbol = "download",
            badge = "St",
            defaultEnabled = false,
        ),
        SearchEngineDef(
            id = "fdroid",
            name = "F-Droid",
            urlTemplate = "https://search.f-droid.org/?q=%s",
            defaultAliases = listOf("fd"),
            symbol = "download",
            badge = "FD",
            defaultEnabled = false,
            appPackages = listOf("org.fdroid.fdroid", "org.fdroid.basic"),
        ),
        SearchEngineDef(
            id = "spotify",
            name = "Spotify",
            urlTemplate = "https://open.spotify.com/search/%s",
            defaultAliases = listOf("sp"),
            symbol = "play",
            badge = "Sp",
            defaultEnabled = false,
            appPackages = listOf("com.spotify.music"),
        ),
        SearchEngineDef(
            id = "translate",
            name = "Translate",
            urlTemplate = "https://translate.google.com/?sl=auto&tl=en&text=%s",
            defaultAliases = listOf("tr"),
            symbol = "globe",
            badge = "Tr",
            defaultEnabled = false,
        ),
        SearchEngineDef(
            id = "amazon",
            name = "Amazon",
            urlTemplate = "https://www.amazon.com/s?k=%s",
            defaultAliases = listOf("amz"),
            symbol = "globe",
            badge = "Az",
            defaultEnabled = false,
        ),
        SearchEngineDef(
            id = "chatgpt",
            name = "ChatGPT",
            urlTemplate = "https://chatgpt.com/?q=%s",
            defaultAliases = listOf("gpt"),
            symbol = "sparkle",
            badge = "AI",
            defaultEnabled = false,
        ),
        SearchEngineDef(
            id = "claude",
            name = "Claude",
            urlTemplate = "https://claude.ai/new?q=%s",
            defaultAliases = listOf("cl"),
            symbol = "sparkle",
            badge = "Cl",
            defaultEnabled = false,
        ),
        SearchEngineDef(
            id = "perplexity",
            name = "Perplexity",
            urlTemplate = "https://www.perplexity.ai/search?q=%s",
            defaultAliases = listOf("px"),
            symbol = "sparkle",
            badge = "Px",
            defaultEnabled = false,
        ),
    )

val BUILTIN_ENGINES_BY_ID: Map<String, SearchEngineDef> = BUILTIN_SEARCH_ENGINES.associateBy { it.id }

val DEFAULT_SECTION_ALIASES: Map<SearchScope, List<String>> =
    mapOf(
        SearchScope.APPS to listOf("a", "app"),
        SearchScope.CONTACTS to listOf("c", "con"),
        SearchScope.SETTINGS to listOf("s", "set"),
        SearchScope.CALENDAR to listOf("cal", "ev"),
        SearchScope.BOOKMARKS to listOf("b", "bm"),
        SearchScope.NOTES to listOf("n", "note"),
        SearchScope.SHORTCUTS to listOf("sh"),
        SearchScope.WORLD_CLOCK to listOf("tz", "clock"),
    )

/**
 * Normalizes a custom search engine URL template (accepting either `%s` or `{{query}}`), validating `http://` or
 * `https://`. Returns normalized template using `%s`, or null if invalid.
 */
fun normalizeEngineTemplate(raw: String): String? {
    val replaced = raw.trim().replace("{{query}}", "%s", ignoreCase = true)
    val normalized = normalizeUrlInput(replaced) ?: return null
    return normalized.takeIf { "%s" in it }
}

/** Builds the launch URL for [engine] and query [q]. Supports both web templates and `geo:` / `market:` URIs. */
fun engineSearchUrl(engine: SearchEngineDef, q: String): String {
    val encoded =
        if (engine.urlTemplate.startsWith("https://open.spotify.com/search/")) {
            java.net.URLEncoder.encode(q, "UTF-8").replace("+", "%20")
        } else {
            java.net.URLEncoder.encode(q, "UTF-8")
        }
    return engine.urlTemplate.replace("%s", encoded)
}

/**
 * User configuration for Super Search stored in `Store.data["searchConfig"]`. Keeps `LOOKS` clean while supporting
 * multi-engine customization, custom engines, section/engine aliases, suffix aliases, usage ranking, and local history.
 */
data class SearchConfig(
    val engineOrder: List<String> = emptyList(),
    val enabledOverrides: Map<String, Boolean> = emptyMap(),
    val engineAliases: Map<String, List<String>> = emptyMap(),
    val customEngines: List<CustomSearchEngine> = emptyList(),
    val sectionAliases: Map<SearchScope, List<String>> = emptyMap(),
    val suffixAliases: Boolean = false,
    val usageRanking: Boolean = false,
    val saveHistory: Boolean = false,
    val searchBookmarks: Boolean = false,
    val searchNotes: Boolean = false,
    /** The strip offering to open or copy a link, number or colour just copied, when search opens. */
    val clipboardSuggest: Boolean = false,
    /** Learn `(query → chosen app)` habits locally in `usage` prefs and promote habits with 2+ picks cross-tier. */
    val learnHabits: Boolean = false,
    /** Show a horizontal shortcut + quick-action pill strip beneath the #1 matched app in search. */
    val appQuickActions: Boolean = true,
    /** Automatically launch the single matched app when typing forward into an exact label or nickname match. */
    val autoLaunchExact: Boolean = false,
) {
    /** All known engines (built-in + custom), in user's preferred order. */
    fun allEngines(): List<SearchEngineDef> {
        val customs = customEngines.map { c ->
            SearchEngineDef(
                id = c.id,
                name = c.name,
                urlTemplate = c.urlTemplate,
                defaultAliases = c.aliases,
                symbol = "globe",
                badge = c.name.take(2).uppercase(),
                defaultEnabled = false,
                custom = true,
                browserPkg = c.browserPkg,
            )
        }
        val byId = (BUILTIN_SEARCH_ENGINES + customs).associateBy { it.id }
        val ordered = ArrayList<SearchEngineDef>(byId.size)
        val seen = HashSet<String>(byId.size)
        for (id in engineOrder) {
            val e = byId[id] ?: continue
            if (seen.add(id)) ordered += e
        }
        for (e in BUILTIN_SEARCH_ENGINES) if (seen.add(e.id)) ordered += e
        for (e in customs) if (seen.add(e.id)) ordered += e
        return ordered
    }

    /** Whether [engine] appears in the compact search engine bar; [primaryId] is enabled by default too. */
    fun isEnabled(engine: SearchEngineDef, primaryId: String = ""): Boolean {
        enabledOverrides[engine.id]?.let {
            return it
        }
        if (engine.custom) return true
        if (engine.id == primaryId) return true
        return engine.defaultEnabled
    }

    /** Enabled engines in display order, with [primaryId] promoted first if no custom order places it elsewhere. */
    fun activeEngines(primaryId: String = ""): List<SearchEngineDef> {
        val enabled = allEngines().filter { isEnabled(it, primaryId) }
        if (engineOrder.isNotEmpty() || primaryId.isEmpty()) return enabled
        val primary = enabled.firstOrNull { it.id == primaryId } ?: return enabled
        return listOf(primary) + enabled.filterNot { it.id == primaryId }
    }

    /** Effective aliases for [engine] (user override if present, else defaults). */
    fun aliasesOf(engine: SearchEngineDef): List<String> =
        (engineAliases[engine.id] ?: engine.defaultAliases).map { it.lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }

    /** Effective aliases for [scope] (user override if present, else defaults). */
    fun aliasesOf(scope: SearchScope): List<String> =
        (sectionAliases[scope] ?: DEFAULT_SECTION_ALIASES[scope].orEmpty())
            .map { it.lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
}

private fun cleanAliasList(raw: Iterable<String>): List<String> =
    raw.map { it.trim().lowercase(Locale.ROOT).filter { c -> c.isLetterOrDigit() || c == '_' || c == '-' } }
        .filter { it.isNotEmpty() && it.length <= 16 }
        .distinct()
        .take(8)

fun searchConfigFromJson(raw: String?): SearchConfig {
    if (raw.isNullOrBlank()) return SearchConfig()
    val o = runCatching { JSONObject(raw) }.getOrNull() ?: return SearchConfig()
    val order =
        o.optJSONArray("engineOrder")?.let { a ->
            (0 until a.length()).mapNotNull { (a.opt(it) as? String)?.takeIf(String::isNotBlank) }.distinct()
        } ?: emptyList()
    val enabled =
        o.optJSONObject("enabled")?.let { m ->
            m.keys().asSequence().mapNotNull { k -> (m.opt(k) as? Boolean)?.let { k to it } }.toMap()
        } ?: emptyMap()
    val eAliases =
        o.optJSONObject("engineAliases")?.let { m ->
            m.keys()
                .asSequence()
                .mapNotNull { k ->
                    val arr = m.optJSONArray(k) ?: return@mapNotNull null
                    val list = (0 until arr.length()).mapNotNull { arr.opt(it) as? String }
                    k to cleanAliasList(list)
                }
                .toMap()
        } ?: emptyMap()
    val customs =
        o.optJSONArray("customEngines")?.let { a ->
            (0 until a.length())
                .mapNotNull { i ->
                    val c = a.optJSONObject(i) ?: return@mapNotNull null
                    val id =
                        c.optString("id").trim().takeIf { it.startsWith("custom:") && it.length > 7 }
                            ?: return@mapNotNull null
                    val name =
                        c.optString("name").trim().take(40).ifEmpty {
                            return@mapNotNull null
                        }
                    val url = normalizeEngineTemplate(c.optString("url")) ?: return@mapNotNull null
                    val aliases =
                        c.optJSONArray("aliases")?.let { arr ->
                            cleanAliasList((0 until arr.length()).mapNotNull { arr.opt(it) as? String })
                        } ?: emptyList()
                    val pkg = c.optString("browserPkg").trim().take(120)
                    CustomSearchEngine(id, name, url, aliases, pkg)
                }
                .distinctBy { it.id }
                .take(24)
        } ?: emptyList()
    val sAliases =
        o.optJSONObject("sectionAliases")?.let { m ->
            m.keys()
                .asSequence()
                .mapNotNull { k ->
                    val scope = SearchScope.of(k).takeIf { it != SearchScope.ALL } ?: return@mapNotNull null
                    val arr = m.optJSONArray(k) ?: return@mapNotNull null
                    val list = (0 until arr.length()).mapNotNull { arr.opt(it) as? String }
                    scope to cleanAliasList(list)
                }
                .toMap()
        } ?: emptyMap()
    return SearchConfig(
        engineOrder = order,
        enabledOverrides = enabled,
        engineAliases = eAliases,
        customEngines = customs,
        sectionAliases = sAliases,
        suffixAliases = o.optBoolean("suffixAliases", false),
        usageRanking = o.optBoolean("usageRanking", false),
        saveHistory = o.optBoolean("saveHistory", false),
        searchBookmarks = o.optBoolean("searchBookmarks", false),
        searchNotes = o.optBoolean("searchNotes", false),
        clipboardSuggest = o.optBoolean("clipboardSuggest", false),
        learnHabits = o.optBoolean("learnHabits", false),
        appQuickActions = o.optBoolean("appQuickActions", true),
        autoLaunchExact = o.optBoolean("autoLaunchExact", false),
    )
}

fun searchConfigToJson(c: SearchConfig): String =
    JSONObject()
        .apply {
            if (c.engineOrder.isNotEmpty()) put("engineOrder", JSONArray(c.engineOrder))
            if (c.enabledOverrides.isNotEmpty())
                put("enabled", JSONObject().apply { c.enabledOverrides.forEach { (k, v) -> put(k, v) } })
            if (c.engineAliases.isNotEmpty())
                put(
                    "engineAliases",
                    JSONObject().apply { c.engineAliases.forEach { (k, v) -> put(k, JSONArray(cleanAliasList(v))) } },
                )
            if (c.customEngines.isNotEmpty())
                put(
                    "customEngines",
                    JSONArray(
                        c.customEngines.map { e ->
                            JSONObject()
                                .put("id", e.id)
                                .put("name", e.name)
                                .put("url", e.urlTemplate)
                                .put("aliases", JSONArray(cleanAliasList(e.aliases)))
                                .apply { if (e.browserPkg.isNotEmpty()) put("browserPkg", e.browserPkg) }
                        },
                    ),
                )
            if (c.sectionAliases.isNotEmpty())
                put(
                    "sectionAliases",
                    JSONObject().apply {
                        c.sectionAliases.forEach { (k, v) -> put(k.key, JSONArray(cleanAliasList(v))) }
                    },
                )
            put("suffixAliases", c.suffixAliases)
            put("usageRanking", c.usageRanking)
            put("saveHistory", c.saveHistory)
            put("searchBookmarks", c.searchBookmarks)
            put("searchNotes", c.searchNotes)
            put("clipboardSuggest", c.clipboardSuggest)
            put("learnHabits", c.learnHabits)
            put("appQuickActions", c.appQuickActions)
            put("autoLaunchExact", c.autoLaunchExact)
        }
        .toString()

// ---- Query alias & scope parser ----

/** Result of parsing a raw user query against section and engine aliases plus any manual filter chip. */
data class ParsedQuery(
    val raw: String,
    val query: String,
    val scope: SearchScope = SearchScope.ALL,
    val engine: SearchEngineDef? = null,
    val aliasUsed: String? = null,
    val browseSection: Boolean = false,
)

/**
 * Parses prefix aliases (`c mom`, `c:mom`, `yt lo-fi`, `s `) and optional suffix aliases (`lo-fi yt`, `mom c`). Guards
 * math, unit conversions, date math, durations, phone numbers, URLs, and colors so suffix aliases never hijack them
 * (e.g. `5 km in m` or `30 s`).
 */
fun parseSearchQuery(
    raw: String,
    config: SearchConfig,
    explicitScope: SearchScope = SearchScope.ALL,
    primaryEngineId: String = "",
    isAppName: (String) -> Boolean = { false },
    explicitEngine: SearchEngineDef? = null,
    sectionOn: (SearchScope) -> Boolean = { true },
): ParsedQuery {
    val trimmed = raw.trim()
    if (explicitEngine != null) return ParsedQuery(raw, trimmed, SearchScope.ALL, engine = explicitEngine)
    // A filter picked with nothing typed browses its section, as "c " does.
    if (trimmed.isEmpty()) return ParsedQuery(raw, "", explicitScope, browseSection = explicitScope != SearchScope.ALL)
    if (explicitScope != SearchScope.ALL) {
        return ParsedQuery(raw, trimmed, scope = explicitScope, browseSection = trimmed.isEmpty())
    }

    // Only engines that are on: a turned-off engine's alias is a plain word again.
    val engines = config.activeEngines(primaryEngineId)
    val sectionMap = HashMap<String, SearchScope>()
    for (scope in SearchScope.entries) {
        // Only sections that are on, as engines: with contact search off, "c mom" is a plain search again.
        if (scope == SearchScope.ALL || !sectionOn(scope)) continue
        for (a in config.aliasesOf(scope)) sectionMap.putIfAbsent(a, scope)
    }
    val engineMap = HashMap<String, SearchEngineDef>()
    for (e in engines) {
        for (a in config.aliasesOf(e)) engineMap.putIfAbsent(a, e)
    }

    // 1. Prefix with colon: "c:mom", "yt:lo-fi", "s:"
    val colon = trimmed.indexOf(':')
    if (colon in 1..16 && !trimmed.substring(0, colon).any(Char::isWhitespace)) {
        val tok = trimmed.substring(0, colon).lowercase(Locale.ROOT)
        // Never intercept http:/https: web URLs or HH:MM times.
        if (tok != "http" && tok != "https" && !tok.all(Char::isDigit)) {
            val rest = trimmed.substring(colon + 1).trim()
            sectionMap[tok]?.let { scope ->
                return ParsedQuery(raw, rest, scope = scope, aliasUsed = tok, browseSection = rest.isEmpty())
            }
            engineMap[tok]?.let { eng ->
                return ParsedQuery(raw, rest, scope = SearchScope.ALL, engine = eng, aliasUsed = tok)
            }
        }
    }

    // A spaced alias never takes an app's name: "play store", "map my run" and "sticky note" stay app searches. The
    // colon form ("play:store") still forces the alias.
    val firstSpace = trimmed.indexOfFirst(Char::isWhitespace)
    if (firstSpace > 0 && isAppName(trimmed)) return ParsedQuery(raw, trimmed, SearchScope.ALL)

    // 2. Prefix with space: "c mom", "yt lo-fi", or trailing space alone ("c ", "s ") to browse a section.
    if (firstSpace in 1..16) {
        val tok = trimmed.substring(0, firstSpace).lowercase(Locale.ROOT)
        val rest = trimmed.substring(firstSpace + 1).trim()
        sectionMap[tok]?.let { scope ->
            return ParsedQuery(raw, rest, scope = scope, aliasUsed = tok, browseSection = rest.isEmpty())
        }
        engineMap[tok]?.let { eng ->
            return ParsedQuery(raw, rest, scope = SearchScope.ALL, engine = eng, aliasUsed = tok)
        }
    } else if (raw.endsWith(' ') && trimmed.length <= 16) {
        val tok = trimmed.lowercase(Locale.ROOT)
        sectionMap[tok]?.let { scope ->
            return ParsedQuery(raw, "", scope = scope, aliasUsed = tok, browseSection = true)
        }
        engineMap[tok]?.let { eng ->
            return ParsedQuery(raw, "", scope = SearchScope.ALL, engine = eng, aliasUsed = tok)
        }
    }

    // 3. Suffix with space: "lo-fi yt", "mom c" (when enabled and query is not a tool expression).
    if (config.suffixAliases && firstSpace > 0) {
        val lastSpace = trimmed.indexOfLast(Char::isWhitespace)
        if (lastSpace > 0 && lastSpace < trimmed.lastIndex) {
            val tail = trimmed.substring(lastSpace + 1).lowercase(Locale.ROOT)
            val head = trimmed.substring(0, lastSpace).trim()
            val isToolExpr =
                head.isEmpty() ||
                    convert(trimmed) != null ||
                    calc(trimmed) != null ||
                    command(trimmed) != null ||
                    bareCommand(trimmed) != null ||
                    dateCalc(trimmed) != null ||
                    worldClock(trimmed) != null ||
                    colorQuery(trimmed) != null ||
                    phoneNumber(trimmed) != null ||
                    webLink(trimmed) != null
            if (!isToolExpr) {
                engineMap[tail]?.let { eng ->
                    return ParsedQuery(raw, head, scope = SearchScope.ALL, engine = eng, aliasUsed = tail)
                }
                sectionMap[tail]?.let { scope ->
                    return ParsedQuery(raw, head, scope = scope, aliasUsed = tail)
                }
            }
        }
    }

    return ParsedQuery(raw, trimmed, SearchScope.ALL)
}

// ---- Nicknames & Instant Triggers ----

/** Custom search nicknames and optional instant-launch trigger attached to an app, setting, shortcut, or bookmark. */
data class NicknameEntry(
    val target: String,
    val kind: String, // "app", "setting", "bookmark", "shortcut"
    val label: String,
    val nicknames: List<String> = emptyList(),
    val trigger: String = "",
)

fun nicknamesFromJson(raw: String?): List<NicknameEntry> {
    if (raw.isNullOrBlank()) return emptyList()
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    val out = ArrayList<NicknameEntry>()
    val seen = HashSet<String>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val target = o.optString("target").trim().takeIf { it.isNotEmpty() } ?: continue
        val kind = o.optString("kind").trim().takeIf { it in listOf("app", "setting", "bookmark", "shortcut") } ?: "app"
        if (!seen.add("$kind:$target")) continue
        val label = o.optString("label").trim().take(120)
        val nicks =
            o.optJSONArray("nicknames")?.let { a ->
                (0 until a.length())
                    .mapNotNull { (a.opt(it) as? String)?.trim()?.takeIf(String::isNotEmpty) }
                    .distinct()
            } ?: emptyList()
        val trigger = o.optString("trigger").trim().lowercase(Locale.ROOT).filter { !it.isWhitespace() }.take(24)
        if (nicks.isEmpty() && trigger.isEmpty()) continue
        out += NicknameEntry(target, kind, label, nicks.take(8), trigger)
        if (out.size >= 200) break
    }
    return out
}

fun nicknamesToJson(entries: List<NicknameEntry>): String =
    JSONArray(
            entries
                .filter { it.nicknames.isNotEmpty() || it.trigger.isNotEmpty() }
                .take(200)
                .map { e ->
                    JSONObject()
                        .put("target", e.target)
                        .put("kind", e.kind)
                        .put("label", e.label)
                        .put("nicknames", JSONArray(e.nicknames))
                        .put("trigger", e.trigger)
                },
        )
        .toString()

/**
 * Checks whether [raw] (typed forward, ending with a single space) matches an instant-launch trigger word. Example:
 * trigger `"gm"` fires when user types `"gm "`.
 */
fun matchTrigger(raw: String, entries: List<NicknameEntry>): NicknameEntry? {
    if (raw.length < 2 || !raw.endsWith(' ')) return null
    val token = raw.dropLast(1)
    if (token.isEmpty() || token.any(Char::isWhitespace)) return null
    val lower = token.lowercase(Locale.ROOT)
    return entries.firstOrNull { it.trigger.isNotEmpty() && it.trigger.equals(lower, ignoreCase = true) }
}

// ---- Local Bookmarks & Chrome HTML Import ----

data class BookmarkItem(
    val id: String,
    val title: String,
    val url: String,
    val folder: String = "",
    val createdAt: Long = 0L,
)

fun bookmarksFromJson(raw: String?): List<BookmarkItem> {
    if (raw.isNullOrBlank()) return emptyList()
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    val out = ArrayList<BookmarkItem>()
    val seen = HashSet<String>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val url = urlAction("url:" + o.optString("url").trim()) ?: continue
        val id = o.optString("id").trim().ifEmpty { "bm_$i" }
        if (!seen.add(url.lowercase(Locale.ROOT))) continue
        val title = o.optString("title").trim().ifEmpty { urlLabel(url) }.take(140)
        val folder = o.optString("folder").trim().take(80)
        val created = o.optLong("createdAt", 0L).coerceAtLeast(0L)
        out += BookmarkItem(id, title, url, folder, created)
        if (out.size >= 1000) break
    }
    return out
}

fun bookmarksToJson(items: List<BookmarkItem>): String =
    JSONArray(
            items.take(1000).map { b ->
                JSONObject().put("id", b.id).put("title", b.title).put("url", b.url).apply {
                    if (b.folder.isNotEmpty()) put("folder", b.folder)
                    if (b.createdAt > 0L) put("createdAt", b.createdAt)
                }
            },
        )
        .toString()

/** Searches [bookmarks] by title, URL, and folder name, best match first. */
fun searchBookmarks(bookmarks: List<BookmarkItem>, q: String): List<BookmarkItem> {
    if (bookmarks.isEmpty()) return emptyList()
    val s = searchForm(q)
    if (s.isEmpty()) return bookmarks
    val hasSpace = s.any(Char::isWhitespace)
    return bookmarks
        .mapNotNull { b ->
            val score =
                maxOf(
                    matchNormalized(searchForm(b.title), s, hasSpace),
                    matchNormalized(searchForm(urlLabel(b.url)), s, hasSpace),
                    if (b.folder.isNotEmpty()) minOf(3, matchNormalized(searchForm(b.folder), s, hasSpace)) else 0,
                )
            if (score > 0) b to score else null
        }
        .sortedByDescending { it.second }
        .map { it.first }
}

private val HREF_ATTR_RE = Regex("""\bhref\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)

private fun stripHtmlTags(s: String): String {
    if ('<' !in s) return s
    val sb = StringBuilder(s.length)
    var inTag = false
    for (c in s) {
        if (c == '<') inTag = true else if (c == '>' && inTag) inTag = false else if (!inTag) sb.append(c)
    }
    return sb.toString()
}

private fun decodeHtmlEntities(s: String): String =
    s.replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&#x27;", "'")
        .replace("&nbsp;", " ")

/**
 * Parses a standard Chrome / Firefox / Netscape exported `bookmarks.html` file cleanly without external dependencies.
 * Only accepts `http://` and `https://` URLs via [urlAction], deduplicates by URL, and caps at 1000 entries. Uses a
 * single-pass linear scan so malformed or unclosed tags cannot cause quadratic backtracking.
 */
fun parseChromeBookmarksHtml(html: String, now: Long = System.currentTimeMillis()): List<BookmarkItem> {
    if (html.isBlank()) return emptyList()
    val out = ArrayList<BookmarkItem>()
    val seen = HashSet<String>()
    val folders = ArrayDeque<String>()
    var idx = 0
    var pos = 0
    var nextCloseH3 = -2
    var nextOpenH3 = -2
    var nextCloseA = -2
    var nextOpenA = -2
    val len = html.length
    fun findTagStart(tag: String, from: Int): Int {
        var i = from
        while (i < len) {
            val idx = html.indexOf(tag, i, ignoreCase = true)
            if (idx < 0) return -1
            val after = idx + tag.length
            if (after < len && (html[after] == '>' || html[after].isWhitespace())) return idx
            i = after
        }
        return -1
    }
    while (pos < len) {
        val lt = html.indexOf('<', pos)
        if (lt < 0 || lt + 2 >= len) break
        when {
            html.regionMatches(lt, "</dl", 0, 4, ignoreCase = true) -> {
                val after = lt + 4
                val gt = html.indexOf('>', after)
                if (gt < 0) break
                if (after == gt || html[after].isWhitespace()) {
                    if (folders.isNotEmpty()) folders.removeLast()
                    pos = gt + 1
                } else {
                    pos = lt + 1
                }
            }
            html.regionMatches(lt, "<h3", 0, 3, ignoreCase = true) &&
                lt + 3 < len &&
                (html[lt + 3] == '>' || html[lt + 3].isWhitespace()) -> {
                val gt = html.indexOf('>', lt + 3)
                if (gt < 0) break
                if (nextCloseH3 == -2 || (nextCloseH3 >= 0 && nextCloseH3 <= gt)) {
                    nextCloseH3 = html.indexOf("</h3>", gt + 1, ignoreCase = true)
                }
                if (nextOpenH3 == -2 || (nextOpenH3 >= 0 && nextOpenH3 <= gt)) {
                    nextOpenH3 = findTagStart("<h3", gt + 1)
                }
                val close = nextCloseH3
                if (close < 0 || (nextOpenH3 in 0 until close)) {
                    pos = gt + 1
                    continue
                }
                val name = decodeHtmlEntities(stripHtmlTags(html.substring(gt + 1, close))).trim().take(80)
                if (name.isNotEmpty()) folders.addLast(name)
                pos = close + 5
            }
            html.regionMatches(lt, "<a", 0, 2, ignoreCase = true) && html[lt + 2].isWhitespace() -> {
                val gt = html.indexOf('>', lt + 2)
                if (gt < 0) break
                val attrs = html.substring(lt + 2, gt)
                val hrefMatch = HREF_ATTR_RE.find(attrs)
                if (hrefMatch == null) {
                    pos = gt + 1
                    continue
                }
                if (nextCloseA == -2 || (nextCloseA >= 0 && nextCloseA <= gt)) {
                    nextCloseA = html.indexOf("</a>", gt + 1, ignoreCase = true)
                }
                if (nextOpenA == -2 || (nextOpenA >= 0 && nextOpenA <= gt)) {
                    nextOpenA = findTagStart("<a", gt + 1)
                }
                val close = nextCloseA
                if (close < 0 || (nextOpenA in 0 until close)) {
                    pos = gt + 1
                    continue
                }
                val rawHref = hrefMatch.groupValues[1].ifEmpty { hrefMatch.groupValues[2] }
                val rawUrl = decodeHtmlEntities(rawHref).trim()
                val validUrl = urlAction("url:$rawUrl")
                if (validUrl != null && seen.add(validUrl.lowercase(Locale.ROOT))) {
                    val rawTitle = decodeHtmlEntities(stripHtmlTags(html.substring(gt + 1, close))).trim()
                    val title = rawTitle.ifEmpty { urlLabel(validUrl) }.take(140)
                    val folder = folders.lastOrNull().orEmpty()
                    out += BookmarkItem("bm_${now}_${idx++}", title, validUrl, folder, now)
                    if (out.size >= 1000) break
                }
                pos = close + 4
            }
            else -> pos = lt + 1
        }
    }
    return out
}

/** Merges imported bookmarks into [existing], skipping duplicate URLs. Returns `(merged, addedCount)`. */
fun mergeBookmarks(existing: List<BookmarkItem>, imported: List<BookmarkItem>): Pair<List<BookmarkItem>, Int> {
    val seen = existing.mapTo(HashSet()) { it.url.lowercase(Locale.ROOT) }
    val out = ArrayList<BookmarkItem>(existing.size + imported.size)
    out.addAll(existing)
    var added = 0
    for (b in imported) {
        if (out.size >= 1000) break
        if (seen.add(b.url.lowercase(Locale.ROOT))) {
            out += b
            added++
        }
    }
    return out to added
}

// ---- Local Quick Notes ----

data class NoteItem(val id: String, val title: String, val body: String, val updatedAt: Long = 0L) {
    /** Display headline: explicit title, or first non-blank line of body. */
    val headline: String
        get() = title.ifBlank { body.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty() }

    /** Supporting preview text when both title and body exist (or multi-line body). */
    val preview: String
        get() = if (title.isNotBlank()) body.trim() else body.lineSequence().drop(1).joinToString(" ").trim()
}

fun notesFromJson(raw: String?): List<NoteItem> {
    if (raw.isNullOrBlank()) return emptyList()
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    val out = ArrayList<NoteItem>()
    val seen = HashSet<String>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val id = o.optString("id").trim().ifEmpty { "note_$i" }
        if (!seen.add(id)) continue
        val title = o.optString("title").trim().take(120)
        val body = o.optString("body").trim().take(4000)
        if (title.isEmpty() && body.isEmpty()) continue
        val updated = o.optLong("updatedAt", 0L).coerceAtLeast(0L)
        out += NoteItem(id, title, body, updated)
        if (out.size >= 500) break
    }
    return out.sortedByDescending { it.updatedAt }
}

fun notesToJson(items: List<NoteItem>): String =
    JSONArray(
            items.take(500).map { n ->
                JSONObject().put("id", n.id).put("title", n.title).put("body", n.body).put("updatedAt", n.updatedAt)
            },
        )
        .toString()

/** Searches [notes] by title and body, best match then most recent. */
fun searchNotes(notes: List<NoteItem>, q: String): List<NoteItem> {
    if (notes.isEmpty()) return emptyList()
    val s = searchForm(q)
    if (s.isEmpty()) return notes
    val hasSpace = s.any(Char::isWhitespace)
    return notes
        .mapNotNull { n ->
            val score =
                maxOf(
                    if (n.title.isNotEmpty()) matchNormalized(searchForm(n.title), s, hasSpace) else 0,
                    if (n.body.isNotEmpty()) minOf(4, matchNormalized(searchForm(n.body), s, hasSpace)) else 0,
                )
            if (score > 0) n to score else null
        }
        .sortedWith(compareByDescending<Pair<NoteItem, Int>> { it.second }.thenByDescending { it.first.updatedAt })
        .map { it.first }
}

// ---- Local Search History (stored in `usage` prefs, strictly opt-in) ----

data class SearchHistoryEntry(
    val kind: String, // "query", "app", "setting", "bookmark", "note", "contact", "command"
    val value: String,
    val label: String,
    val timestamp: Long = 0L,
)

const val MAX_HISTORY_PER_KIND = 15

fun historyFromJson(raw: String?): List<SearchHistoryEntry> {
    if (raw.isNullOrBlank()) return emptyList()
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    val out = ArrayList<SearchHistoryEntry>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val kind =
            o.optString("kind").trim().takeIf {
                it in listOf("query", "app", "setting", "bookmark", "note", "contact", "command")
            } ?: continue
        val value = o.optString("value").trim().take(200)
        if (value.isEmpty()) continue
        val label = o.optString("label").trim().take(120).ifEmpty { value }
        val ts = o.optLong("ts", 0L).coerceAtLeast(0L)
        out += SearchHistoryEntry(kind, value, label, ts)
    }
    return out.sortedByDescending { it.timestamp }
}

fun historyToJson(entries: List<SearchHistoryEntry>): String =
    JSONArray(
            entries.map { e ->
                JSONObject().put("kind", e.kind).put("value", e.value).put("label", e.label).put("ts", e.timestamp)
            },
        )
        .toString()

/**
 * Adds [entry] to [existing], deduplicating by `(kind, value)` and capping queries and items at [MAX_HISTORY_PER_KIND]
 * each.
 */
fun recordHistory(existing: List<SearchHistoryEntry>, entry: SearchHistoryEntry): List<SearchHistoryEntry> {
    val clean = existing.filterNot { it.kind == entry.kind && it.value.equals(entry.value, ignoreCase = true) }
    val all = listOf(entry) + clean
    val queries = all.filter { it.kind == "query" }.take(MAX_HISTORY_PER_KIND)
    val items = all.filter { it.kind != "query" }.take(MAX_HISTORY_PER_KIND)
    return (queries + items).sortedByDescending { it.timestamp }
}
