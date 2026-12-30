package dev.vulcanlauncher.model

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// ---- Drawer search: matching, the calculator and quick commands. Pure logic, tested in SearchTest. ----

/** Lowercase, without accents or punctuation: "Wi-Fi" and "wifi", "Café" and "cafe" are the same word. */
fun searchForm(s: String): String {
    val len = s.length
    if (len == 0) return ""
    var ascii = true
    var clean = true
    for (i in 0 until len) {
        val c = s[i]
        if (c.code >= 128) {
            ascii = false
            break
        }
        if (clean) {
            if (c in 'a'..'z' || c in '0'..'9') continue
            if (c == ' ' && i > 0 && i < len - 1 && s[i - 1] != ' ') continue
            clean = false
        }
    }
    if (ascii) {
        if (clean) return s
        val sb = StringBuilder(len)
        for (i in 0 until len) {
            val c = s[i]
            when {
                c in 'a'..'z' || c in '0'..'9' -> sb.append(c)
                c in 'A'..'Z' -> sb.append((c.code + 32).toChar())
                c == ' ' || c in '\t'..'\r' -> if (sb.isNotEmpty() && sb[sb.length - 1] != ' ') sb.append(' ')
            }
        }
        return trimWhitespace(sb)
    }
    val norm = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
    val sb = StringBuilder(norm.length)
    var i = 0
    while (i < norm.length) {
        val cp = Character.codePointAt(norm, i)
        val n = Character.charCount(cp)
        val type = Character.getType(cp)
        if (type != Character.NON_SPACING_MARK.toInt()) {
            when {
                Character.isLetterOrDigit(cp) ||
                    type == Character.LETTER_NUMBER.toInt() ||
                    type == Character.OTHER_NUMBER.toInt() -> sb.appendCodePoint(cp)
                cp == ' '.code ||
                    cp in '\t'.code..'\r'.code ||
                    type == Character.SPACE_SEPARATOR.toInt() ||
                    Character.isWhitespace(cp) -> if (sb.isNotEmpty() && sb[sb.length - 1] != ' ') sb.append(' ')
            }
        }
        i += n
    }
    return trimWhitespace(sb)
}

private fun trimWhitespace(sb: StringBuilder): String {
    var start = 0
    var end = sb.length
    while (start < end && sb[start].isWhitespace()) start++
    while (end > start && sb[end - 1].isWhitespace()) end--
    return if (start == 0 && end == sb.length) sb.toString() else sb.substring(start, end)
}

private fun isSpace(c: Char) = c == ' ' || c in '\t'..'\r' || c.isWhitespace()

private const val SCORE_PREFIX = 5
private const val SCORE_WORD_PREFIX = 4
private const val SCORE_SUBSTRING = 3
private const val SCORE_ACRONYM = 2
private const val SCORE_FUZZY = 1
private const val MIN_ACRONYM_LEN = 2
private const val MIN_PKG_QUERY_LEN = 3
private const val MIN_FUZZY_LEN = 4
private const val TWO_EDIT_FUZZY_LEN = 7
private const val MAX_FUZZY_EDITS_SHORT = 1
private const val MAX_FUZZY_EDITS_LONG = 2
private const val MAX_SEARCH_WORDS = 16
private const val MAX_TOKEN_SEARCH_STEPS = 256

private enum class CharKind {
    OTHER,
    LOWER,
    UPPER,
    DIGIT,
}

private fun charKind(cp: Int): CharKind =
    when {
        !Character.isLetterOrDigit(cp) -> CharKind.OTHER
        Character.isLowerCase(cp) -> CharKind.LOWER
        Character.isUpperCase(cp) -> CharKind.UPPER
        else -> CharKind.DIGIT
    }

private fun isCamelBoundary(prev: CharKind, label: String, nextIdx: Int): Boolean {
    if (prev == CharKind.LOWER || prev == CharKind.DIGIT) return true
    return prev == CharKind.UPPER &&
        nextIdx < label.length &&
        Character.isLowerCase(Character.codePointAt(label, nextIdx))
}

/**
 * Lowercase initials of [label] capturing CamelCase boundaries ("YouTube" → "yt", "YouTube Music" → "ytm", "GitHub" →
 * "gh", "PDFReader" → "pr"). Returns empty when the label has no internal CamelCase transition (plain multi-word names
 * like "Google Maps" are already handled by [matchWordAcronym]) or fewer than two characters.
 */
internal fun camelAcronym(label: String): String {
    val len = label.length
    if (len < MIN_ACRONYM_LEN) return ""
    val sb = StringBuilder(8)
    var hasInternal = false
    var prev = CharKind.OTHER
    var i = 0
    while (i < len) {
        val cp = Character.codePointAt(label, i)
        val nextIdx = i + Character.charCount(cp)
        val kind = charKind(cp)
        when {
            kind == CharKind.OTHER -> Unit
            prev == CharKind.OTHER -> sb.appendCodePoint(Character.toLowerCase(cp))
            kind == CharKind.UPPER && isCamelBoundary(prev, label, nextIdx) -> {
                sb.appendCodePoint(Character.toLowerCase(cp))
                hasInternal = true
            }
        }
        prev = kind
        i = nextIdx
    }
    return if (hasInternal && sb.length >= MIN_ACRONYM_LEN) sb.toString() else ""
}

private val PKG_BOILERPLATE =
    hashSetOf("com", "org", "net", "io", "app", "android", "www", "co", "me", "dev", "uk", "de", "fr", "in")

private fun isPkgSeparator(c: Char) = c == '.' || c == '_'

/**
 * Searchable tokens from an Android package name, stripping common boilerplate segments so queries like "com" or
 * "android" produce no false positives ("com.google.android.gm" → "google gm", "org.fossify.phone" → "fossify phone").
 */
internal fun packageSearchForm(pkg: String): String {
    val len = pkg.length
    if (len == 0) return ""
    val sb = StringBuilder(len)
    var i = 0
    while (i < len) {
        while (i < len && isPkgSeparator(pkg[i])) i++
        val start = i
        while (i < len && !isPkgSeparator(pkg[i])) i++
        if (i > start) {
            val seg = pkg.substring(start, i).lowercase(Locale.ROOT)
            if (seg !in PKG_BOILERPLATE) {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(seg)
            }
        }
    }
    return sb.toString()
}

private fun collectWordSpans(text: String, starts: IntArray, ends: IntArray): Int {
    val len = text.length
    val cap = minOf(starts.size, ends.size)
    var words = 0
    var i = 0
    while (i < len && words < cap) {
        while (i < len && isSpace(text[i])) i++
        if (i >= len) break
        val st = i
        while (i < len && !isSpace(text[i])) i++
        starts[words] = st
        ends[words] = i
        words++
    }
    return words
}

private fun matchWordPrefix(text: String, q: String): Boolean {
    val tLen = text.length
    val qLen = q.length
    if (tLen == 0 || qLen == 0) return false
    var i = 0
    while (i < tLen) {
        while (i < tLen && isSpace(text[i])) i++
        if (i >= tLen) break
        if (i + qLen <= tLen && text.regionMatches(i, q, 0, qLen)) return true
        while (i < tLen && !isSpace(text[i])) i++
    }
    return false
}

/**
 * How well pre-normalized [l] ([searchForm] of a label) matches pre-normalized query [s] ([searchForm] of a query).
 * Callers scanning many labels against one query avoid re-normalizing the query (and cached labels) per item.
 */
internal fun matchNormalized(
    l: String,
    s: String,
    sHasSpace: Boolean = s.any(::isSpace),
    camel: String = "",
): Int = QueryMatcher(s, sHasSpace).score(l, camel)

// One scan owns its scratch rows and tokenized query. Allocate them only when needed.
private class QueryMatcher(private val s: String, val hasSpace: Boolean = s.any(::isSpace)) {
    private var rows: Array<IntArray>? = null
    private var queryTokens: Array<String>? = null

    fun score(l: String, camel: String = ""): Int {
        if (s.isEmpty() || l.isEmpty()) return 0
        if (l.startsWith(s)) return SCORE_PREFIX
        if (!hasSpace && matchWordPrefix(l, s)) return SCORE_WORD_PREFIX
        if (l.contains(s)) return SCORE_SUBSTRING
        if (matchesAcronym(l, camel)) return SCORE_ACRONYM
        if (hasSpace && matchAllTokens(l)) return SCORE_ACRONYM
        if (matchesNearPrefix(l)) return SCORE_FUZZY
        return 0
    }

    private fun matchesAcronym(l: String, camel: String): Boolean {
        if (hasSpace || s.length < MIN_ACRONYM_LEN) return false
        return matchWordAcronym(l, s) || (camel.isNotEmpty() && camel.startsWith(s))
    }

    private fun matchesNearPrefix(l: String): Boolean {
        val sLen = s.length
        if (sLen < MIN_FUZZY_LEN) return false
        val maxEdits = if (sLen >= TWO_EDIT_FUZZY_LEN) MAX_FUZZY_EDITS_LONG else MAX_FUZZY_EDITS_SHORT
        val lLen = l.length
        var i = 0
        while (i < lLen) {
            while (i < lLen && isSpace(l[i])) i++
            val start = i
            while (i < lLen && !isSpace(l[i])) i++
            if (i > start && nearPrefixRange(l, start, i, maxEdits)) return true
        }
        return false
    }

    private fun buildQueryTokens(): Array<String> {
        val parts = s.split(' ').filter { it.isNotEmpty() }
        val eligible = parts.size in MIN_ACRONYM_LEN..MAX_SEARCH_WORDS && parts.any { it.length >= MIN_ACRONYM_LEN }
        return if (eligible) parts.sortedByDescending { it.length }.toTypedArray() else emptyArray()
    }

    /**
     * Order-independent multi-word token prefix match: each query token must match a distinct word prefix in [l].
     * Requires at least two tokens with at least one token of length >= 2 so "g m" stays 0 while "g map", "cal g",
     * "mus play", and "map goo" match.
     */
    private fun matchAllTokens(l: String): Boolean {
        val tokens = queryTokens ?: buildQueryTokens().also { queryTokens = it }
        if (tokens.isEmpty()) return false
        val starts = IntArray(MAX_SEARCH_WORDS)
        val ends = IntArray(MAX_SEARCH_WORDS)
        val words = collectWordSpans(l, starts, ends)
        if (words < tokens.size) return false
        return TokenMatcher(l, tokens, starts, ends, words).match(tIdx = 0, usedMask = 0)
    }

    private class TokenMatcher(
        private val label: String,
        private val tokens: Array<String>,
        private val starts: IntArray,
        private val ends: IntArray,
        private val words: Int,
    ) {
        private var remainingSteps = MAX_TOKEN_SEARCH_STEPS

        fun match(tIdx: Int, usedMask: Int): Boolean {
            if (tIdx == tokens.size) return true
            if (--remainingSteps < 0) return false
            val tok = tokens[tIdx]
            val tLen = tok.length
            for (w in 0 until words) {
                val bit = 1 shl w
                val st = starts[w]
                if (
                    (usedMask and bit) == 0 &&
                        ends[w] - st >= tLen &&
                        label.regionMatches(st, tok, 0, tLen) &&
                        match(tIdx + 1, usedMask or bit)
                ) {
                    return true
                }
            }
            return false
        }
    }

    /**
     * Whether some prefix of `src[start until end]` of length in `s.length - max .. s.length + max` is within [max] OSA
     * edits of [s]. Computes all prefix lengths in one 3-row DP pass with early pruning.
     */
    private fun nearPrefixRange(src: String, start: Int, end: Int, max: Int): Boolean {
        val wLen = end - start
        val m = s.length
        val minN = maxOf(1, m - max)
        if (wLen < minN) return false
        val maxN = minOf(wLen, m + max)
        val scratch = rows ?: Array(3) { IntArray(m + 1) }.also { rows = it }
        var prev2 = scratch[0]
        var prev1 = scratch[1]
        var curr = scratch[2]
        // Only row zero needs resetting. Transpositions first read it after row one has rotated into place.
        for (j in 0..m) prev1[j] = j
        var prev1Min = 0
        for (i in 1..maxN) {
            curr[0] = i
            var rowMin = i
            val ai = src[start + i - 1]
            val aiPrev = if (i > 1) src[start + i - 2] else '\u0000'
            for (j in 1..m) {
                val bj = s[j - 1]
                val cost = if (ai == bj) 0 else 1
                var v = minOf(prev1[j] + 1, curr[j - 1] + 1, prev1[j - 1] + cost)
                if (i > 1 && j > 1 && ai == s[j - 2] && aiPrev == bj) {
                    val t = prev2[j - 2] + 1
                    if (t < v) v = t
                }
                curr[j] = v
                if (v < rowMin) rowMin = v
            }
            if (i >= minN && curr[m] <= max) return true
            if (prev1Min > max && rowMin > max) return false
            prev1Min = rowMin
            val tmp = prev2
            prev2 = prev1
            prev1 = curr
            curr = tmp
        }
        return false
    }
}

/**
 * How well [label] matches the query [q], higher is better, 0 none: the label starts with it (5), a word does (4), it's
 * inside (3), the words' or CamelCase initials start with it ("gm", Google Maps; "yt", YouTube: 2) or all space-separated
 * query tokens match distinct word prefixes in any order ("map goo", Google Maps: 2), or a word starts with it but for
 * one slip of the finger (two in a query of 7 or more letters: 1).
 */
fun matchScore(label: String, q: String): Int {
    val s = searchForm(q)
    if (s.isEmpty()) return 0
    return matchNormalized(searchForm(label), s, camel = camelAcronym(label))
}

/**
 * Matches multi-word acronym runs from the first word: each consecutive word contributes one or more prefix characters
 * ("gm" → "google maps", "pla" → "pro launcher", "gma" → "google maps"), requiring at least two words to participate.
 */
private fun matchWordAcronym(l: String, s: String): Boolean {
    val sLen = s.length
    val starts = IntArray(MAX_SEARCH_WORDS)
    val ends = IntArray(MAX_SEARCH_WORDS)
    val words = collectWordSpans(l, starts, ends)
    if (words < MIN_ACRONYM_LEN) return false
    var totalChars = 0
    for (w in 0 until words) totalChars += ends[w] - starts[w]
    if (sLen > totalChars) return false
    // `used` only matters as 0, 1, or 2+ (acceptance requires at least two words participating).
    val failed = BooleanArray(words * sLen * 3)
    fun search(wIdx: Int, qIdx: Int, used: Int): Boolean {
        if (qIdx == sLen) return used >= 2
        if (wIdx >= words) return false
        val u = if (used >= 2) 2 else used
        val key = (wIdx * sLen + qIdx) * 3 + u
        if (failed[key]) return false
        val st = starts[wIdx]
        val wLen = ends[wIdx] - st
        val maxTake = minOf(wLen, sLen - qIdx)
        // Consume 1..maxTake matching prefix characters of this word and advance to the next word.
        var k = 0
        while (k < maxTake && l[st + k] == s[qIdx + k]) {
            k++
            if (search(wIdx + 1, qIdx + k, used + 1)) return true
        }
        failed[key] = true
        return false
    }
    return search(0, 0, 0)
}

/**
 * Search's own order, the one deliberate exception to the drawer's (DrawerOrder.kt): the entries of [ordered] (the
 * drawer's order) whose [normalizedLabel] matches [s] (both in [searchForm]), best match first; within each tier,
 * higher [tieBreak] (e.g. launch count) comes first when provided, otherwise keeping the drawer's order.
 */
internal fun <T> searchOrderNormalized(
    ordered: List<T>,
    normalizedLabel: (T) -> String,
    s: String,
    tieBreak: ((T) -> Int)? = null,
): List<T> {
    if (s.isEmpty()) return emptyList()
    val matcher = QueryMatcher(s)
    val b5 = ArrayList<T>()
    val b4 = ArrayList<T>()
    val b3 = ArrayList<T>()
    val b2 = ArrayList<T>()
    val b1 = ArrayList<T>()
    for (item in ordered) {
        when (matcher.score(normalizedLabel(item))) {
            5 -> b5.add(item)
            4 -> b4.add(item)
            3 -> b3.add(item)
            2 -> b2.add(item)
            1 -> b1.add(item)
        }
    }
    val total = b5.size + b4.size + b3.size + b2.size + b1.size
    if (total == 0) return emptyList()
    if (tieBreak != null) {
        val cmp = compareByDescending(tieBreak)
        if (b5.size > 1) b5.sortWith(cmp)
        if (b4.size > 1) b4.sortWith(cmp)
        if (b3.size > 1) b3.sortWith(cmp)
        if (b2.size > 1) b2.sortWith(cmp)
        if (b1.size > 1) b1.sortWith(cmp)
    }
    return ArrayList<T>(total).apply {
        addAll(b5)
        addAll(b4)
        addAll(b3)
        addAll(b2)
        addAll(b1)
    }
}

/**
 * Optional usage, frecency, and per-query habit callbacks for [searchOrderRanked] (grouped for Sonar S107).
 */
internal class RankingSignals<T>(
    val launches: (T) -> Int = { 0 },
    val lastOpenedMs: (T) -> Long = { 0L },
    val recencyRank: (T) -> Int = { 0 },
    val habitCount: (T) -> Int = { 0 },
    val nowMs: Long = 0L,
    val halfLifeDays: Double = FRECENCY_HALF_LIFE_DAYS,
)

/**
 * Field extractors for [searchOrderRanked], grouped so callers avoid long parameter lists (Sonar S107).
 */
internal class SearchRanker<T>(
    val normalizedLabel: (T) -> String,
    val nicknames: (T) -> List<String> = { emptyList() },
    val camelForm: (T) -> String = { "" },
    val pkgForm: (T) -> String = { "" },
    val signals: RankingSignals<T> = RankingSignals(),
)

private fun <T> scoreRankedItem(
    matcher: QueryMatcher,
    ranker: SearchRanker<T>,
    item: T,
    query: String,
    checkPkg: Boolean,
): Int {
    var best = matcher.score(ranker.normalizedLabel(item), ranker.camelForm(item))
    if (best < SCORE_PREFIX) {
        for (nickname in ranker.nicknames(item)) {
            val sc = matcher.score(nickname)
            if (sc > best) best = sc
            if (best == SCORE_PREFIX) break
        }
    }
    if (best == 0 && checkPkg && matchWordPrefix(ranker.pkgForm(item), query)) {
        return SCORE_FUZZY
    }
    return best
}

private class RankedHit<T>(val item: T, val habit: Int, val recent: Int, val frecency: Double)

private fun <T> buildRankedHit(
    item: T,
    signals: RankingSignals<T>,
    habit: Int,
    boostUsage: Boolean,
): RankedHit<T> {
    if (!boostUsage) return RankedHit(item, habit, 0, 0.0)
    val recent = signals.recencyRank(item)
    val frecency = frecencyScore(signals.launches(item), signals.lastOpenedMs(item), signals.nowMs, signals.halfLifeDays)
    return RankedHit(item, habit, recent, frecency)
}

private fun <T> appendRankedBucket(out: MutableList<T>, bucket: ArrayList<RankedHit<T>>, shouldSort: Boolean) {
    if (bucket.isEmpty()) return
    if (shouldSort && bucket.size > 1) {
        // Stable sort keeps drawer order on ties. Read signals once per hit, outside the comparator.
        bucket.sortWith { first, second ->
            val byHabit = second.habit.compareTo(first.habit)
            if (byHabit != 0) return@sortWith byHabit
            val byRecent = second.recent.compareTo(first.recent)
            if (byRecent != 0) return@sortWith byRecent
            second.frecency.compareTo(first.frecency)
        }
    }
    for (hit in bucket) out.add(hit.item)
}

/**
 * Usage-boosted, habit-aware, and nickname-aware search ordering: matches the app's label (with optional precomputed
 * CamelCase initials) or custom nicknames, falling back at score 1 to a word-prefix match on boilerplate-stripped
 * package tokens when no label or nickname matches and the single-token query is at least 3 characters. When
 * [boostHabits] is true, learned habits meeting [HABIT_MIN_COUNT] promote cross-tier into the top bucket. Within equal
 * buckets, learned habit count leads, followed by search-history recency rank and time-decayed frecency when
 * [boostUsage] is true. Remaining ties keep [ordered]'s original drawer order.
 */
internal fun <T> searchOrderRanked(
    ordered: List<T>,
    ranker: SearchRanker<T>,
    s: String,
    boostUsage: Boolean = true,
    boostHabits: Boolean = false,
): List<T> {
    if (s.isEmpty()) return emptyList()
    val matcher = QueryMatcher(s)
    val checkPkg = s.length >= MIN_PKG_QUERY_LEN && !matcher.hasSpace
    val buckets = Array(SCORE_PREFIX + 1) { ArrayList<RankedHit<T>>() }
    var total = 0
    for (item in ordered) {
        val baseScore = scoreRankedItem(matcher, ranker, item, s, checkPkg)
        if (baseScore == 0) continue
        val rawHabit = if (boostHabits) ranker.signals.habitCount(item) else 0
        val habit = if (rawHabit >= HABIT_MIN_COUNT) rawHabit else 0
        val bucket = if (habit > 0) SCORE_PREFIX else baseScore
        buckets[bucket].add(buildRankedHit(item, ranker.signals, habit, boostUsage))
        total++
    }
    if (total == 0) return emptyList()
    val out = ArrayList<T>(total)
    val shouldSort = boostUsage || boostHabits
    for (bucket in SCORE_PREFIX downTo SCORE_FUZZY) {
        appendRankedBucket(out, buckets[bucket], shouldSort)
    }
    return out
}

/**
 * The drawer's folders, then its tabs, named like [q] (a word starting with it at least), each in the drawer's order.
 */
fun searchGroups(groups: List<Group>, q: String): List<Group> {
    val s = searchForm(q)
    if (s.isEmpty()) return emptyList()
    val hasSpace = s.any(::isSpace)
    val folders = ArrayList<Group>()
    val tabs = ArrayList<Group>()
    for (g in groups) {
        if (matchNormalized(searchForm(g.name), s, hasSpace) >= 4) {
            if (g.type == GroupType.FOLDER) folders.add(g) else tabs.add(g)
        }
    }
    if (tabs.isEmpty()) return folders
    folders.addAll(tabs)
    return folders
}

/** Home's and the dock's folders named like [q], as [searchGroups] matches: home's in page order, then the dock's. */
fun searchHomeFolders(items: List<Item>, q: String): List<Item> {
    val s = searchForm(q)
    if (s.isEmpty()) return emptyList()
    val hasSpace = s.any(::isSpace)
    return items
        .filter { it.folder && matchNormalized(searchForm(it.label), s, hasSpace) >= 4 }
        .sortedWith(compareBy({ isDock(it.page) }, { it.page }, { it.y }, { it.x }))
}

private val THOUSANDS_RE = Regex("\\b\\d{1,3}(,\\d{3})+(\\.\\d+)?\\b")

/** The device's digit-grouping character: `,` in English, `.` or a space in much of Europe. */
fun localGrouping(): Char = java.text.DecimalFormatSymbols.getInstance().groupingSeparator

private val NUMBER_TOKEN_RE = Regex("\\d+(?:[.,]\\d+)*")

/**
 * Normalizes a numeric token's decimal/thousands separators for [calc] and [convert]: supports US (`1,000`, `1,234.5`),
 * Indian (`1,00,000`) and European (`1,5`, `1.234,5`) formats while keeping `1,5` as `1.5`.
 */
internal fun normalizeNumberToken(token: String): String {
    val lastComma = token.lastIndexOf(',')
    val lastDot = token.lastIndexOf('.')
    return when {
        lastComma >= 0 && lastDot >= 0 ->
            if (lastComma > lastDot) token.replace(".", "").replace(',', '.') else token.replace(",", "")
        lastComma >= 0 -> {
            val commaCount = token.count { it == ',' }
            if (commaCount > 1) token.replace(",", "")
            else {
                val before = token.substring(0, lastComma)
                val after = token.substring(lastComma + 1)
                if (after.length == 3 && before.length in 1..3 && before != "0") before + after else "$before.$after"
            }
        }
        lastDot >= 0 && token.count { it == '.' } > 1 -> token.replace(".", "")
        else -> token
    }
}

/**
 * Drops thousands commas ("1,000 + 2,500") only where a comma groups digits ([grouping]); elsewhere "1,500" is a
 * decimal comma (1.5) and is left for the caller. A leading 0 ("0,125") is never a thousands group.
 */
fun stripThousands(s: String, grouping: Char): String =
    if (grouping != ',') s
    else THOUSANDS_RE.replace(s) { if (it.value.startsWith("0")) it.value else it.value.replace(",", "") }

/**
 * The value of [q] when it's a math expression: numbers, `+ − × ÷ ^ % ()`, implicit multiplication (`2(3+4)`, `2pi`),
 * constants (`pi`, `π`, `e`), and functions (`sqrt`, `abs`, `sin`, `cos`, `tan` in degrees, `ln`, `log`, `round`,
 * `floor`, `ceil`). Null for anything else, bare numbers or bare words (`e`, `pi`) included so app searches stay clean.
 */
fun calc(q: String, grouping: Char = localGrouping()): Double? {
    val raw = q.trim()
    if (raw.isEmpty()) return null
    val normalized =
        NUMBER_TOKEN_RE.replace(raw) { m ->
            val tok = m.value
            if (grouping != ',' && '.' !in tok && tok.count { it == ',' } == 1) tok.replace(',', '.')
            else normalizeNumberToken(tok)
        }
    val s =
        normalized
            .replace(" ", "")
            .replace('×', '*')
            .replace('÷', '/')
            .replace('−', '-')
            .replace('π', '\u03c0')
            .replace(',', '.')
            .lowercase(Locale.ROOT)
    if (s.isEmpty()) return null
    val hasOpOrFn = s.any { it in "+-*/^%()" }
    val hasDigit = s.any { it.isDigit() }
    // Bare single words ("e", "pi", "sin") or bare numbers ("2048") must search apps, not evaluate.
    if (!hasOpOrFn && !(hasDigit && (s.contains("pi") || s.contains('\u03c0')))) return null
    if (!hasDigit && !s.contains("pi") && !s.contains('\u03c0')) return null
    var i = 0
    fun peek() = s.getOrNull(i)
    lateinit var sum: () -> Double
    fun startsImplicitFactor(c: Char?): Boolean = c != null && (c == '(' || c == '\u03c0' || c in 'a'..'z')

    fun readIdent(): String {
        val start = i
        while (peek()?.let { it in 'a'..'z' || it == '\u03c0' } == true) i++
        return s.substring(start, i)
    }

    fun atom(): Double {
        var v =
            when {
                peek() == '(' -> {
                    i++
                    val inner = sum()
                    if (peek() != ')') throw IllegalArgumentException("unclosed")
                    i++
                    inner
                }
                peek()?.let { it.isDigit() || it == '.' } == true -> {
                    val start = i
                    while (peek()?.let { it.isDigit() || it == '.' } == true) i++
                    s.substring(start, i).toDouble()
                }
                peek()?.let { it in 'a'..'z' || it == '\u03c0' } == true -> {
                    val name = readIdent()
                    when (name) {
                        "pi",
                        "\u03c0" -> PI
                        "e" -> Math.E
                        else -> {
                            if (peek() != '(') throw IllegalArgumentException("fn")
                            i++
                            val arg = sum()
                            if (peek() != ')') throw IllegalArgumentException("unclosed")
                            i++
                            when (name) {
                                "sqrt" -> sqrt(arg)
                                "abs" -> abs(arg)
                                "sin" -> sin(Math.toRadians(arg))
                                "cos" -> cos(Math.toRadians(arg))
                                "tan" -> {
                                    val mod = ((arg % 180.0) + 180.0) % 180.0
                                    if (abs(mod - 90.0) < 1e-9) Double.NaN else tan(Math.toRadians(arg))
                                }
                                "ln" -> ln(arg)
                                "log" -> log10(arg)
                                "round" -> round(arg)
                                "floor" -> floor(arg)
                                "ceil" -> ceil(arg)
                                else -> throw IllegalArgumentException("unknown fn")
                            }
                        }
                    }
                }
                else -> throw IllegalArgumentException("atom")
            }
        // A trailing % is a percentage (50% is 0.5, (50+50)% is 1), unless a number follows (10%3 is modulo). Not a
        // sign: 50%+50% is 1 and 100-20%-5 is 94.8, as on a calculator.
        while (peek() == '%' && s.getOrNull(i + 1)?.let { it.isDigit() || it == '(' || it == '.' } != true) {
            i++
            v /= 100
        }
        return v
    }
    // A leading minus/plus binds looser than ^, as on a calculator: -2^2 is -4.
    fun power(): Double {
        if (peek() == '-') {
            i++
            return -power()
        }
        if (peek() == '+') {
            i++
            return power()
        }
        val b = atom()
        return if (peek() == '^') {
            i++
            b.pow(power())
        } else b
    }
    fun product(): Double {
        var v = power()
        while (true) when {
            peek() == '*' -> {
                i++
                v *= power()
            }
            peek() == '/' -> {
                i++
                v /= power()
            }
            peek() == '%' -> {
                i++
                v %= power()
            }
            startsImplicitFactor(peek()) -> v *= power()
            else -> return v
        }
    }
    sum = {
        var v = product()
        while (peek() == '+' || peek() == '-') {
            if (s[i++] == '+') v += product() else v -= product()
        }
        v
    }
    return runCatching { sum().takeIf { i == s.length && it.isFinite() } }.getOrNull()
}

/** [v] as a calculator shows it: up to 10 significant digits, no trailing zeros. */
fun calcText(v: Double): String =
    java.math.BigDecimal(v).round(java.math.MathContext(10)).stripTrailingZeros().toPlainString().let {
        if (it == "-0") "0" else it
    }

/** A timer of [seconds], or an alarm at [hour]:[minute]. */
sealed class Command {
    data class Timer(val seconds: Int) : Command()

    data class Alarm(val hour: Int, val minute: Int) : Command()
}

private val TIMER_RE = Regex("^timer\\s+(.+)$")
private val TIMER_PART_RE = Regex("(\\d+)\\s*(hours?|hrs|hr|h|minutes?|mins|min|m|seconds?|secs|sec|s)?\\s*")
private val ALARM_RE = Regex("^alarm\\s+(\\d{1,2})(?:[:.](\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.)?$")
private val PHONE_RE = Regex("^\\+?[0-9 ()\\-]+$")
private val WEB_LINK_RE = Regex("^(https?://)?([a-z0-9-]+\\.)+([a-z]{2,24})(:\\d+)?(/\\S*)?$", RegexOption.IGNORE_CASE)

/**
 * "timer 5m", "timer 1h 30m", "timer 90 sec"; "alarm 7", "alarm 7:30 pm", "alarm 19.30". Null for anything else.
 * ponytail: English keywords only; add translated ones if non-English users ask.
 */
fun command(q: String): Command? {
    val s = q.trim().lowercase(Locale.ROOT)
    if (s.startsWith("timer")) {
        TIMER_RE.find(s)?.let { m ->
            val parts = TIMER_PART_RE.findAll(m.groupValues[1]).toList()
            if (parts.isEmpty() || parts.joinToString("") { it.value } != m.groupValues[1]) return null
            val secs = parts.sumOf { p ->
                // No part can pass a day, which also keeps a pasted phone number from overflowing.
                val n = p.groupValues[1].toLongOrNull()?.takeIf { it <= 86_399 } ?: return null
                when (p.groupValues[2].firstOrNull()) {
                    'h' -> n * 3600
                    's' -> n
                    else -> n * 60
                } // a bare number is minutes
            }
            return if (secs in 1..86_399) Command.Timer(secs.toInt()) else null
        }
        return null
    }
    if (s.startsWith("alarm")) {
        ALARM_RE.find(s)?.let { m ->
            var h = m.groupValues[1].toInt()
            val min = m.groupValues[2].ifEmpty { "0" }.toInt()
            val half = m.groupValues[3].firstOrNull()
            if (half != null) {
                if (h !in 1..12) return null
                h = h % 12 + if (half == 'p') 12 else 0
            }
            return if (h in 0..23 && min in 0..59) Command.Alarm(h, min) else null
        }
    }
    return null
}

private val BARE_DURATION_PART_RE = Regex("(\\d+)\\s*(hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s)\\s*")
private val BARE_TIME_COLON_RE = Regex("^(\\d{1,2}):(\\d{2})\\s*(am|pm|a\\.m\\.|p\\.m\\.)?$")
private val BARE_TIME_MERIDIEM_RE = Regex("^(\\d{1,2})\\s*(am|pm|a\\.m\\.|p\\.m\\.)$")

/**
 * Bare durations (`15 min`, `1h 30m`, `90 sec`) and bare clock times (`2:45pm`, `7am`, `14:30`) without requiring a
 * leading `timer` or `alarm` keyword. Bare numbers (`15`, `2048`) return null.
 */
fun bareCommand(q: String): Command? {
    val s = q.trim().lowercase(Locale.ROOT)
    if (s.length < 2 || !s[0].isDigit()) return null
    BARE_TIME_COLON_RE.find(s)?.let { m ->
        var h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: return null
        val half = m.groupValues[3].firstOrNull()
        if (half != null) {
            if (h !in 1..12) return null
            h = h % 12 + if (half == 'p') 12 else 0
        }
        return if (h in 0..23 && min in 0..59) Command.Alarm(h, min) else null
    }
    BARE_TIME_MERIDIEM_RE.find(s)?.let { m ->
        var h = m.groupValues[1].toIntOrNull() ?: return null
        if (h !in 1..12) return null
        val half = m.groupValues[2].first()
        h = h % 12 + if (half == 'p') 12 else 0
        return Command.Alarm(h, 0)
    }
    val parts = BARE_DURATION_PART_RE.findAll(s).toList()
    if (parts.isNotEmpty() && parts.joinToString("") { it.value } == s) {
        val secs = parts.sumOf { p ->
            val n = p.groupValues[1].toLongOrNull()?.takeIf { it <= 86_399 } ?: return null
            when (p.groupValues[2].first()) {
                'h' -> n * 3600
                's' -> n
                else -> n * 60
            }
        }
        return if (secs in 1..86_399) Command.Timer(secs.toInt()) else null
    }
    return null
}

/** One unit [convert] knows: its kind, and what one of it is in the kind's base unit. */
private class Unit(val kind: String, val size: Double)

private val UNITS: Map<String, Unit> = buildMap {
    fun add(kind: String, size: Double, vararg names: String) = names.forEach { put(it, Unit(kind, size)) }
    // Length (base: metre)
    add("length", 0.001, "mm", "millimetre", "millimetres", "millimeter", "millimeters")
    add("length", 0.01, "cm", "centimetre", "centimetres", "centimeter", "centimeters")
    add("length", 1.0, "m", "metre", "metres", "meter", "meters")
    add("length", 1000.0, "km", "kilometre", "kilometres", "kilometer", "kilometers")
    add("length", 0.0254, "in", "inch", "inches")
    add("length", 0.3048, "ft", "foot", "feet")
    add("length", 0.9144, "yd", "yard", "yards")
    add("length", 1609.344, "mi", "mile", "miles")
    add("length", 1852.0, "nmi")
    // Mass (base: gram)
    add("mass", 0.001, "mg", "milligram", "milligrams")
    add("mass", 1.0, "g", "gram", "grams")
    add("mass", 1000.0, "kg", "kgs", "kilo", "kilos", "kilogram", "kilograms")
    add("mass", 1_000_000.0, "t", "tonne", "tonnes")
    // A plain "ton" means the US short ton to most who type it; "tonne" is the metric one.
    add("mass", 907_184.74, "ton", "tons")
    add("mass", 28.349523125, "oz", "ounce", "ounces")
    add("mass", 453.59237, "lb", "lbs", "pound", "pounds")
    add("mass", 6350.29318, "st", "stone", "stones")
    // Volume (base: litre)
    add("volume", 0.001, "ml", "millilitre", "millilitres", "milliliter", "milliliters")
    add("volume", 0.01, "cl")
    add("volume", 0.1, "dl")
    add("volume", 1.0, "l", "litre", "litres", "liter", "liters")
    add("volume", 0.00492892159375, "tsp", "teaspoon", "teaspoons")
    add("volume", 0.01478676478125, "tbsp", "tablespoon", "tablespoons")
    add("volume", 0.0295735295625, "floz")
    add("volume", 0.2365882365, "cup", "cups")
    add("volume", 0.473176473, "pt", "pint", "pints")
    add("volume", 0.946352946, "qt", "quart", "quarts")
    add("volume", 3.785411784, "gal", "gallon", "gallons")
    // Speed (base: m/s)
    add("speed", 1 / 3.6, "kmh", "km/h", "kph")
    add("speed", 0.44704, "mph")
    add("speed", 1.0, "m/s")
    add("speed", 0.3048, "fps", "ft/s")
    add("speed", 0.5144444444444445, "kn", "knot", "knots")
    // Temperature (special: 0 Celsius, 1 Fahrenheit, 2 Kelvin)
    add("temp", 0.0, "c", "°c", "celsius")
    add("temp", 1.0, "f", "°f", "fahrenheit")
    add("temp", 2.0, "k", "kelvin")
    // Area (base: m²)
    add("area", 1e-6, "mm2", "mm²")
    add("area", 1e-4, "cm2", "cm²")
    add("area", 1.0, "m2", "m²", "sqm")
    add("area", 1_000_000.0, "km2", "km²", "sqkm")
    add("area", 10_000.0, "ha", "hectare", "hectares")
    add("area", 4046.8564224, "acre", "acres")
    add("area", 0.00064516, "in2", "in²", "sqin")
    add("area", 0.09290304, "ft2", "ft²", "sqft")
    add("area", 0.83612736, "yd2", "yd²", "sqyd")
    add("area", 2_589_988.110336, "mi2", "mi²", "sqmi")
    // Time (base: second)
    add("time", 0.001, "ms", "millisecond", "milliseconds")
    add("time", 1.0, "s", "sec", "secs", "second", "seconds")
    add("time", 60.0, "min", "mins", "minute", "minutes")
    add("time", 3600.0, "h", "hr", "hrs", "hour", "hours")
    add("time", 86_400.0, "d", "day", "days")
    add("time", 604_800.0, "wk", "week", "weeks")
    add("time", 2_629_746.0, "mo", "month", "months")
    add("time", 31_556_952.0, "yr", "year", "years")
    // Data (base: byte; SI decimal + IEC binary)
    add("data", 0.125, "bit", "bits")
    add("data", 125.0, "kbit", "kb/s")
    add("data", 125_000.0, "mbit", "mbps")
    add("data", 125_000_000.0, "gbit", "gbps")
    add("data", 1.0, "b", "byte", "bytes")
    add("data", 1000.0, "kb", "kilobyte", "kilobytes")
    add("data", 1_000_000.0, "mb", "megabyte", "megabytes")
    add("data", 1_000_000_000.0, "gb", "gigabyte", "gigabytes")
    add("data", 1_000_000_000_000.0, "tb", "terabyte", "terabytes")
    add("data", 1024.0, "kib")
    add("data", 1_048_576.0, "mib")
    add("data", 1_073_741_824.0, "gib")
    add("data", 1_099_511_627_776.0, "tib")
    // Energy (base: joule)
    add("energy", 1.0, "j", "joule", "joules")
    add("energy", 1000.0, "kj", "kilojoule", "kilojoules")
    add("energy", 4.184, "cal", "calorie", "calories")
    add("energy", 4184.0, "kcal", "kilocalorie", "kilocalories")
    add("energy", 3600.0, "wh")
    add("energy", 3_600_000.0, "kwh")
    add("energy", 1055.05585262, "btu")
    // Power (base: watt)
    add("power", 1.0, "w", "watt", "watts")
    add("power", 1000.0, "kw", "kilowatt", "kilowatts")
    add("power", 1_000_000.0, "mw", "megawatt", "megawatts")
    add("power", 745.6998715822702, "hp", "horsepower")
    // Pressure (base: pascal)
    add("pressure", 1.0, "pa", "pascal")
    add("pressure", 1000.0, "kpa")
    add("pressure", 100_000.0, "bar")
    add("pressure", 100.0, "mbar")
    add("pressure", 6894.757293168, "psi")
    add("pressure", 101_325.0, "atm")
    add("pressure", 133.322387415, "mmhg")
    // Angle (base: degree)
    add("angle", 1.0, "deg", "degree", "degrees", "°")
    add("angle", 180.0 / PI, "rad", "radian", "radians")
    add("angle", 0.9, "grad", "gradian")
    add("angle", 360.0, "turn", "turns")
    // Frequency (base: hertz)
    add("frequency", 1.0, "hz", "hertz")
    add("frequency", 1000.0, "khz")
    add("frequency", 1_000_000.0, "mhz")
    add("frequency", 1_000_000_000.0, "ghz")
}
private val CONVERT = Regex("^(-?\\d+(?:[.,]\\d+)*)\\s*([a-z°²0-9/]+)\\s+(?:in|to|as|->)\\s+([a-z°²0-9/]+)$")

/**
 * "5 km in mi" → "5 km = 3.107 mi": lengths, weights, volumes, speeds and temperatures. Null for anything else.
 * ponytail: English unit names only; add translated ones if non-English users ask.
 */
fun convert(q: String, grouping: Char = localGrouping()): String? {
    val trimmed = stripThousands(q.trim(), grouping)
    if (trimmed.length < 5) return null
    val c0 = trimmed[0]
    if (c0 !in '0'..'9' && c0 != '-') return null
    val m = CONVERT.find(trimmed.lowercase(Locale.ROOT)) ?: return null
    val (num, fromName, toName) = m.destructured
    val from = UNITS[fromName] ?: return null
    val to = UNITS[toName] ?: return null
    if (from.kind != to.kind || from.size == to.size) return null
    val sign = if (num.startsWith('-')) "-" else ""
    val rawNum = num.removePrefix("-")
    val normNum =
        if (grouping != ',' && '.' !in rawNum && rawNum.count { it == ',' } == 1) rawNum.replace(',', '.')
        else normalizeNumberToken(rawNum)
    val v = (sign + normNum).toDoubleOrNull() ?: return null
    if (!v.isFinite()) return null
    val out =
        if (from.kind == "temp") {
            val c =
                when (from.size) {
                    1.0 -> (v - 32) * 5 / 9
                    2.0 -> v - 273.15
                    else -> v
                }
            when (to.size) {
                1.0 -> c * 9 / 5 + 32
                2.0 -> c + 273.15
                else -> c
            }
        } else v * from.size / to.size
    if (!out.isFinite()) return null
    val formatted =
        if (kotlin.math.abs(out) >= 10_000.0 && kotlin.math.abs(out) < 1e15 && out == Math.rint(out))
            java.math.BigDecimal.valueOf(out.toLong()).toPlainString()
        else java.math.BigDecimal.valueOf(out).round(java.math.MathContext(4)).stripTrailingZeros().toPlainString()
    return "${calcText(v)} $fromName = $formatted $toName"
}

/** [q] when it's a phone number to call (7 to 15 digits, maybe a leading +, spaces, dashes or brackets), else null. */
fun phoneNumber(q: String): String? {
    val s = q.trim()
    if (s.length < 7 || !PHONE_RE.matches(s)) return null
    // Reject obvious arithmetic subtraction like "1000000 - 500000", repeated/edge hyphens, and nested/unbalanced
    // parens.
    if (" - " in s || "--" in s || s.startsWith('-') || s.endsWith('-')) return null
    var depth = 0
    for (ch in s) {
        if (ch == '(') {
            if (++depth > 1) return null
        } else if (ch == ')') {
            if (--depth < 0) return null
        }
    }
    if (depth != 0) return null
    return s.takeIf { it.count(Char::isDigit) in 7..15 }
}

/** The web address [q] names ("example.com", "https://x.org/a"), ready to open, or null. */
fun webLink(q: String): String? {
    val s = q.trim()
    if ('.' !in s || s.any { it.isWhitespace() }) return null
    val m = WEB_LINK_RE.find(s) ?: return null
    return if (m.groupValues[1].isEmpty()) "https://$s" else s
}

// ---- Offline Date & Time Calculator, World Clock, and Color Visualizer ----

/** Result of an offline date or time calculation (e.g. `in 3 months`, `March 5 to March 20`, `9am to 5pm`). */
data class DateCalcResult(val headline: String, val detail: String, val copyValue: String)

private val RELATIVE_IN_RE =
    Regex("^in\\s+(\\d+)\\s+(minutes?|mins?|m|hours?|hrs?|h|days?|d|weeks?|wks?|w|months?|mos?|years?|yrs?|y)$")
private val RELATIVE_AGO_RE =
    Regex("^(\\d+)\\s+(minutes?|mins?|m|hours?|hrs?|h|days?|d|weeks?|wks?|w|months?|mos?|years?|yrs?|y)\\s+ago$")
private val TIME_OFFSET_RE =
    Regex(
        "^(\\d+)\\s*(hours?|hrs?|h|minutes?|mins?|m)\\s+(after|before|from)\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?$",
    )
private val TIME_RANGE_RE =
    Regex("^(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?\\s+(?:to|until|-)\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?$")
private val DAYS_UNTIL_SINCE_RE = Regex("^days?\\s+(until|to|since)\\s+(.+)$")
private val DATE_RANGE_RE = Regex("^(.+?)\\s+(?:to|until)\\s+(.+)$")
private val ISO_DATE_RE = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$")
private val MONTH_DAY_RE = Regex("^([a-z]+)\\s+(\\d{1,2})(?:,?\\s+(\\d{4}))?$")
private val DAY_MONTH_RE = Regex("^(\\d{1,2})\\s+([a-z]+)(?:,?\\s+(\\d{4}))?$")

private val MONTHS_BY_NAME: Map<String, Month> =
    mapOf(
        "jan" to Month.JANUARY,
        "january" to Month.JANUARY,
        "feb" to Month.FEBRUARY,
        "february" to Month.FEBRUARY,
        "mar" to Month.MARCH,
        "march" to Month.MARCH,
        "apr" to Month.APRIL,
        "april" to Month.APRIL,
        "may" to Month.MAY,
        "jun" to Month.JUNE,
        "june" to Month.JUNE,
        "jul" to Month.JULY,
        "july" to Month.JULY,
        "aug" to Month.AUGUST,
        "august" to Month.AUGUST,
        "sep" to Month.SEPTEMBER,
        "sept" to Month.SEPTEMBER,
        "september" to Month.SEPTEMBER,
        "oct" to Month.OCTOBER,
        "october" to Month.OCTOBER,
        "nov" to Month.NOVEMBER,
        "november" to Month.NOVEMBER,
        "dec" to Month.DECEMBER,
        "december" to Month.DECEMBER,
    )

private fun parseLocalTimePart(hourStr: String, minStr: String, meridiem: String): LocalTime? {
    var h = hourStr.toIntOrNull() ?: return null
    val min = if (minStr.isEmpty()) 0 else (minStr.toIntOrNull() ?: return null)
    if (min !in 0..59) return null
    if (meridiem.isNotEmpty()) {
        if (h !in 1..12) return null
        h = h % 12 + if (meridiem == "pm") 12 else 0
    } else if (minStr.isEmpty()) {
        // Require either minutes or am/pm so "5 to 10" doesn't collide unexpectedly unless both look like times.
        return null
    }
    if (h !in 0..23) return null
    return LocalTime.of(h, min)
}

private fun parseNaturalDate(raw: String, ref: LocalDate, preferFuture: Boolean = false): LocalDate? {
    val s = raw.trim().lowercase(Locale.ROOT)
    if (s == "today") return ref
    if (s == "tomorrow") return ref.plusDays(1)
    if (s == "yesterday") return ref.minusDays(1)
    ISO_DATE_RE.find(s)?.let { m ->
        return runCatching {
            LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }
            .getOrNull()
    }
    MONTH_DAY_RE.find(s)?.let { m ->
        val month = MONTHS_BY_NAME[m.groupValues[1]] ?: return null
        val day = m.groupValues[2].toIntOrNull() ?: return null
        val explicitYear = m.groupValues[3].toIntOrNull()
        val year = explicitYear ?: ref.year
        val base = runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: return null
        return if (explicitYear == null && preferFuture && base.isBefore(ref)) base.plusYears(1) else base
    }
    DAY_MONTH_RE.find(s)?.let { m ->
        val day = m.groupValues[1].toIntOrNull() ?: return null
        val month = MONTHS_BY_NAME[m.groupValues[2]] ?: return null
        val explicitYear = m.groupValues[3].toIntOrNull()
        val year = explicitYear ?: ref.year
        val base = runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: return null
        return if (explicitYear == null && preferFuture && base.isBefore(ref)) base.plusYears(1) else base
    }
    return null
}

private fun formatDurationMinutes(totalMinutes: Long): String {
    val absMin = abs(totalMinutes)
    val h = absMin / 60
    val m = absMin % 60
    return when {
        h > 0 && m > 0 -> "${h}h ${m}m"
        h > 0 -> if (h == 1L) "1 hour" else "$h hours"
        else -> if (m == 1L) "1 min" else "$m mins"
    }
}

/**
 * Offline date & time calculator: `in 3 months`, `10 days ago`, `3 hours after 5pm`, `9am to 5pm`, `March 5 to March
 * 20`, `days until Dec 25`, `days since Jan 1`.
 */
fun dateCalc(q: String, now: ZonedDateTime = ZonedDateTime.now()): DateCalcResult? {
    val s = q.trim().lowercase(Locale.ROOT)
    if (s.length < 5) return null
    val dateFmt = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US)
    val timeFmt = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

    fun relative(amount: Long, unit: String, sign: Long): DateCalcResult? {
        if (amount !in 1..10_000) return null
        val delta = amount * sign
        val target =
            when {
                unit.startsWith("min") || unit == "m" -> now.plusMinutes(delta)
                unit.startsWith("h") -> now.plusHours(delta)
                unit.startsWith("d") -> now.plusDays(delta)
                unit.startsWith("w") -> now.plusWeeks(delta)
                unit.startsWith("mo") -> now.plusMonths(delta)
                unit.startsWith("y") -> now.plusYears(delta)
                else -> return null
            }
        val isTimeUnit = unit.startsWith("min") || unit == "m" || unit.startsWith("h")
        return if (isTimeUnit) {
            val head = target.format(timeFmt)
            val detail = target.format(dateFmt)
            DateCalcResult(head, detail, head)
        } else {
            val head = target.format(dateFmt)
            val days = ChronoUnit.DAYS.between(now.toLocalDate(), target.toLocalDate())
            val detail =
                when {
                    days == 0L -> "Today"
                    days > 0L -> "$days days from today"
                    else -> "${abs(days)} days ago"
                }
            DateCalcResult(head, detail, head)
        }
    }

    RELATIVE_IN_RE.find(s)?.let { m ->
        return relative(m.groupValues[1].toLongOrNull() ?: return null, m.groupValues[2], 1L)
    }
    RELATIVE_AGO_RE.find(s)?.let { m ->
        return relative(m.groupValues[1].toLongOrNull() ?: return null, m.groupValues[2], -1L)
    }
    TIME_OFFSET_RE.find(s)?.let { m ->
        val amount = m.groupValues[1].toLongOrNull()?.takeIf { it in 1..1000 } ?: return null
        val unit = m.groupValues[2]
        val dir = if (m.groupValues[3] == "before") -1L else 1L
        val base = parseLocalTimePart(m.groupValues[4], m.groupValues[5], m.groupValues[6]) ?: return null
        val res = if (unit.startsWith("h")) base.plusHours(amount * dir) else base.plusMinutes(amount * dir)
        val head = res.format(timeFmt)
        return DateCalcResult(head, q.trim(), head)
    }
    TIME_RANGE_RE.find(s)?.let { m ->
        val t1 = parseLocalTimePart(m.groupValues[1], m.groupValues[2], m.groupValues[3]) ?: return null
        val t2 = parseLocalTimePart(m.groupValues[4], m.groupValues[5], m.groupValues[6]) ?: return null
        var mins = ChronoUnit.MINUTES.between(t1, t2)
        if (mins <= 0) mins += 24 * 60
        val head = formatDurationMinutes(mins)
        return DateCalcResult(head, "${t1.format(timeFmt)} → ${t2.format(timeFmt)}", head)
    }
    DAYS_UNTIL_SINCE_RE.find(s)?.let { m ->
        val mode = m.groupValues[1]
        val target =
            parseNaturalDate(m.groupValues[2], now.toLocalDate(), preferFuture = mode != "since") ?: return null
        val diff = ChronoUnit.DAYS.between(now.toLocalDate(), target)
        val days = if (mode == "since") -diff else diff
        val head = if (abs(days) == 1L) "${abs(days)} day" else "${abs(days)} days"
        val weeks = abs(days) / 7
        val rem = abs(days) % 7
        val detail = buildString {
            append(target.format(dateFmt))
            if (weeks > 0) append(" · ${weeks}w ${rem}d")
        }
        return DateCalcResult(head, detail, head)
    }
    DATE_RANGE_RE.find(s)?.let { m ->
        val d1 = parseNaturalDate(m.groupValues[1], now.toLocalDate()) ?: return null
        val d2 = parseNaturalDate(m.groupValues[2], now.toLocalDate()) ?: return null
        val days = abs(ChronoUnit.DAYS.between(d1, d2))
        val head = if (days == 1L) "1 day" else "$days days"
        val weeks = days / 7
        val rem = days % 7
        val detail = buildString {
            append("${d1.format(dateFmt)} → ${d2.format(dateFmt)}")
            if (weeks > 0) append(" (${weeks}w ${rem}d)")
        }
        return DateCalcResult(head, detail, head)
    }
    return null
}

// ---- Offline World Clock (curated city/zone catalog backed by Android's built-in tzdata) ----

data class WorldClockResult(val city: String, val timeText: String, val detail: String, val zoneId: String)

private val WORLD_ZONES: List<Triple<String, String, List<String>>> =
    listOf(
        Triple("UTC", "UTC", listOf("utc", "gmt", "zulu")),
        Triple(
            "New York",
            "America/New_York",
            listOf(
                "new york",
                "nyc",
                "manhattan",
                "est",
                "edt",
                "boston",
                "miami",
                "atlanta",
                "washington",
                "dc",
                "philadelphia",
            ),
        ),
        Triple("Chicago", "America/Chicago", listOf("chicago", "dallas", "houston", "austin", "cst", "cdt")),
        Triple("Denver", "America/Denver", listOf("denver", "salt lake", "mst", "mdt")),
        Triple("Phoenix", "America/Phoenix", listOf("phoenix")),
        Triple(
            "Los Angeles",
            "America/Los_Angeles",
            listOf(
                "los angeles",
                "la",
                "san francisco",
                "sf",
                "seattle",
                "san diego",
                "las vegas",
                "portland",
                "pst",
                "pdt",
            ),
        ),
        Triple("Anchorage", "America/Anchorage", listOf("anchorage", "alaska")),
        Triple("Honolulu", "Pacific/Honolulu", listOf("honolulu", "hawaii")),
        Triple("Toronto", "America/Toronto", listOf("toronto", "montreal", "ottawa")),
        Triple("Vancouver", "America/Vancouver", listOf("vancouver")),
        Triple("Mexico City", "America/Mexico_City", listOf("mexico city", "cdmx")),
        Triple("São Paulo", "America/Sao_Paulo", listOf("sao paulo", "rio", "brazil", "brt")),
        Triple("Buenos Aires", "America/Argentina/Buenos_Aires", listOf("buenos aires", "argentina")),
        Triple("Santiago", "America/Santiago", listOf("santiago", "chile")),
        Triple("Bogotá", "America/Bogota", listOf("bogota", "colombia")),
        Triple("Lima", "America/Lima", listOf("lima", "peru")),
        Triple("London", "Europe/London", listOf("london", "uk", "britain", "manchester", "edinburgh", "bst")),
        Triple("Dublin", "Europe/Dublin", listOf("dublin", "ireland")),
        Triple("Lisbon", "Europe/Lisbon", listOf("lisbon", "portugal")),
        Triple("Madrid", "Europe/Madrid", listOf("madrid", "barcelona", "spain")),
        Triple("Paris", "Europe/Paris", listOf("paris", "france", "lyon", "cet", "cest")),
        Triple("Berlin", "Europe/Berlin", listOf("berlin", "munich", "frankfurt", "hamburg", "germany")),
        Triple("Amsterdam", "Europe/Amsterdam", listOf("amsterdam", "netherlands")),
        Triple("Brussels", "Europe/Brussels", listOf("brussels", "belgium")),
        Triple("Zurich", "Europe/Zurich", listOf("zurich", "geneva", "switzerland")),
        Triple("Rome", "Europe/Rome", listOf("rome", "milan", "italy")),
        Triple("Vienna", "Europe/Vienna", listOf("vienna", "austria")),
        Triple("Prague", "Europe/Prague", listOf("prague", "czech")),
        Triple("Warsaw", "Europe/Warsaw", listOf("warsaw", "poland")),
        Triple("Stockholm", "Europe/Stockholm", listOf("stockholm", "sweden")),
        Triple("Oslo", "Europe/Oslo", listOf("oslo", "norway")),
        Triple("Copenhagen", "Europe/Copenhagen", listOf("copenhagen", "denmark")),
        Triple("Helsinki", "Europe/Helsinki", listOf("helsinki", "finland")),
        Triple("Athens", "Europe/Athens", listOf("athens", "greece")),
        Triple("Istanbul", "Europe/Istanbul", listOf("istanbul", "turkey", "ankara")),
        Triple("Kyiv", "Europe/Kyiv", listOf("kyiv", "kiev", "ukraine")),
        Triple("Moscow", "Europe/Moscow", listOf("moscow", "msk", "russia")),
        Triple("Cairo", "Africa/Cairo", listOf("cairo", "egypt")),
        Triple("Lagos", "Africa/Lagos", listOf("lagos", "nigeria")),
        Triple("Nairobi", "Africa/Nairobi", listOf("nairobi", "kenya")),
        Triple("Johannesburg", "Africa/Johannesburg", listOf("johannesburg", "cape town", "south africa")),
        Triple("Casablanca", "Africa/Casablanca", listOf("casablanca", "morocco")),
        Triple("Riyadh", "Asia/Riyadh", listOf("riyadh", "saudi")),
        Triple("Dubai", "Asia/Dubai", listOf("dubai", "abu dhabi", "uae", "gst")),
        Triple("Doha", "Asia/Qatar", listOf("doha", "qatar")),
        Triple("Tehran", "Asia/Tehran", listOf("tehran", "iran")),
        Triple("Karachi", "Asia/Karachi", listOf("karachi", "lahore", "islamabad", "pakistan")),
        Triple(
            "Bengaluru",
            "Asia/Kolkata",
            listOf(
                "bengaluru",
                "bangalore",
                "mumbai",
                "delhi",
                "new delhi",
                "chennai",
                "hyderabad",
                "kolkata",
                "kochi",
                "pune",
                "india",
                "ist",
            ),
        ),
        Triple("Colombo", "Asia/Colombo", listOf("colombo", "sri lanka")),
        Triple("Kathmandu", "Asia/Kathmandu", listOf("kathmandu", "nepal")),
        Triple("Dhaka", "Asia/Dhaka", listOf("dhaka", "bangladesh")),
        Triple("Bangkok", "Asia/Bangkok", listOf("bangkok", "thailand")),
        Triple("Ho Chi Minh City", "Asia/Ho_Chi_Minh", listOf("ho chi minh", "saigon", "hanoi", "vietnam")),
        Triple("Jakarta", "Asia/Jakarta", listOf("jakarta", "indonesia")),
        Triple("Singapore", "Asia/Singapore", listOf("singapore", "sg", "sgt")),
        Triple("Kuala Lumpur", "Asia/Kuala_Lumpur", listOf("kuala lumpur", "kl", "malaysia")),
        Triple("Manila", "Asia/Manila", listOf("manila", "philippines")),
        Triple("Hong Kong", "Asia/Hong_Kong", listOf("hong kong", "hk", "hkt")),
        Triple("Taipei", "Asia/Taipei", listOf("taipei", "taiwan")),
        Triple("Shanghai", "Asia/Shanghai", listOf("shanghai", "beijing", "shenzhen", "china")),
        Triple("Seoul", "Asia/Seoul", listOf("seoul", "korea", "kst")),
        Triple("Tokyo", "Asia/Tokyo", listOf("tokyo", "osaka", "kyoto", "japan", "jst")),
        Triple("Perth", "Australia/Perth", listOf("perth")),
        Triple("Adelaide", "Australia/Adelaide", listOf("adelaide")),
        Triple("Brisbane", "Australia/Brisbane", listOf("brisbane")),
        Triple("Sydney", "Australia/Sydney", listOf("sydney", "melbourne", "canberra", "aest", "aedt")),
        Triple("Auckland", "Pacific/Auckland", listOf("auckland", "wellington", "new zealand", "nzst")),
    )

private val TIME_IN_RE = Regex("^(?:time\\s+in|clock|time)\\s+(.+)$")
private val CITY_TIME_RE = Regex("^(.+?)\\s+time$")

/**
 * Offline world clock lookup for `time in tokyo`, `london time`, or any city when [force] is true (via the `tz` tool
 * alias). Uses Android's local `ZoneId` database for accurate DST with zero network access.
 */
fun worldClock(
    q: String,
    now: Instant = Instant.now(),
    localZone: ZoneId = ZoneId.systemDefault(),
    force: Boolean = false,
): WorldClockResult? {
    val trimmed = q.trim()
    if (trimmed.isEmpty()) return null
    val lower = trimmed.lowercase(Locale.ROOT)
    val cityQuery =
        when {
            TIME_IN_RE.matches(lower) -> TIME_IN_RE.find(lower)!!.groupValues[1].trim()
            CITY_TIME_RE.matches(lower) -> CITY_TIME_RE.find(lower)!!.groupValues[1].trim()
            force -> lower
            else -> return null
        }
    val norm = searchForm(cityQuery)
    if (norm.length < 2) return null
    val matched =
        WORLD_ZONES.firstOrNull { (_, _, keys) -> keys.any { searchForm(it) == norm } }
            ?: if (norm.length >= 3) {
                WORLD_ZONES.firstOrNull { (name, _, keys) ->
                    searchForm(name).startsWith(norm) || keys.any { it.length >= 3 && searchForm(it).startsWith(norm) }
                }
            } else null
    val (displayName, zoneId) =
        if (matched != null) {
            val matchedKey =
                matched.third
                    .firstOrNull { searchForm(it) == norm && it.length > 3 }
                    ?.replaceFirstChar {
                        it.titlecase(Locale.US)
                    }
            (matchedKey ?: matched.first) to matched.second
        } else return null
    // Older tzdata (before 2022b) knows Kyiv only by its old id.
    val zone =
        runCatching { ZoneId.of(zoneId) }.getOrNull()
            ?: runCatching { ZoneId.of(zoneId.replace("Kyiv", "Kiev")) }.getOrNull()
            ?: return null
    val zoned = now.atZone(zone)
    val localZoned = now.atZone(localZone)
    val timeText = zoned.format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))
    val dayText = zoned.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US))
    val offsetDiffMin = (zoned.offset.totalSeconds - localZoned.offset.totalSeconds) / 60
    val diffText =
        when {
            offsetDiffMin == 0 -> "Same time"
            offsetDiffMin % 60 == 0 -> {
                val h = offsetDiffMin / 60
                if (h > 0) "+${h}h ahead" else "${h}h behind"
            }
            else -> {
                val sign = if (offsetDiffMin > 0) "+" else "-"
                val a = abs(offsetDiffMin)
                "$sign${a / 60}h ${a % 60}m"
            }
        }
    return WorldClockResult(
        displayName,
        timeText,
        "$dayText · $diffText · UTC${zoned.offset.id.replace("Z", "")}",
        zoneId,
    )
}

// ---- Offline Color Visualizer ----

data class ColorPreview(val argb: Int, val hex: String, val rgbText: String, val hslText: String)

private val HEX_COLOR_RE = Regex("^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
private val RGB_COLOR_RE =
    Regex(
        "^rgba?\\(\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})(?:\\s*,\\s*([0-9]+(?:\\.[0-9]+)?|\\.[0-9]+))?\\s*\\)$",
        RegexOption.IGNORE_CASE,
    )
private val HSL_COLOR_RE =
    Regex("^hsl\\(\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})%?\\s*,\\s*(\\d{1,3})%?\\s*\\)$", RegexOption.IGNORE_CASE)

/**
 * Parses `#RGB`, `#RRGGBB`, `#AARRGGBB`, `rgb(r,g,b)`, `rgba(r,g,b,a)`, or `hsl(h,s%,l%)` into a live color preview.
 */
fun colorQuery(q: String): ColorPreview? {
    val s = q.trim()
    if (s.length < 4) return null
    val argb: Int =
        HEX_COLOR_RE.find(s)?.let { m ->
            val h = m.groupValues[1]
            when (h.length) {
                3 -> {
                    val r = "${h[0]}${h[0]}".toInt(16)
                    val g = "${h[1]}${h[1]}".toInt(16)
                    val b = "${h[2]}${h[2]}".toInt(16)
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                6 -> (0xFF shl 24) or h.toInt(16)
                8 -> h.toLong(16).toInt()
                else -> return null
            }
        }
            ?: RGB_COLOR_RE.find(s)?.let { m ->
                val r = m.groupValues[1].toIntOrNull()?.takeIf { it in 0..255 } ?: return null
                val g = m.groupValues[2].toIntOrNull()?.takeIf { it in 0..255 } ?: return null
                val b = m.groupValues[3].toIntOrNull()?.takeIf { it in 0..255 } ?: return null
                val aStr = m.groupValues[4]
                val a =
                    if (aStr.isEmpty()) 255
                    else {
                        val aRaw = aStr.toDoubleOrNull()?.takeIf { it in 0.0..1.0 } ?: return null
                        (aRaw * 255.0).roundToInt().coerceIn(0, 255)
                    }
                (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            ?: HSL_COLOR_RE.find(s)?.let { m ->
                val h = m.groupValues[1].toIntOrNull()?.takeIf { it in 0..360 } ?: return null
                val sat = m.groupValues[2].toIntOrNull()?.takeIf { it in 0..100 } ?: return null
                val lit = m.groupValues[3].toIntOrNull()?.takeIf { it in 0..100 } ?: return null
                hslToArgb(h.toDouble(), sat / 100.0, lit / 100.0)
            }
            ?: return null

    val a = (argb ushr 24) and 0xFF
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    val hex =
        if (a == 255) String.format(Locale.US, "#%02X%02X%02X", r, g, b)
        else String.format(Locale.US, "#%02X%02X%02X%02X", a, r, g, b)
    val rgbText = if (a == 255) "rgb($r, $g, $b)" else String.format(Locale.US, "rgba($r, $g, $b, %.2f)", a / 255.0)
    val (hh, ss, ll) = rgbToHsl(r, g, b)
    val hslText = "hsl($hh, $ss%, $ll%)"
    return ColorPreview(argb, hex, rgbText, hslText)
}

private fun hslToArgb(h: Double, s: Double, l: Double): Int {
    val c = (1.0 - abs(2.0 * l - 1.0)) * s
    val x = c * (1.0 - abs((h / 60.0) % 2.0 - 1.0))
    val m = l - c / 2.0
    val (r1, g1, b1) =
        when {
            h < 60 -> Triple(c, x, 0.0)
            h < 120 -> Triple(x, c, 0.0)
            h < 180 -> Triple(0.0, c, x)
            h < 240 -> Triple(0.0, x, c)
            h < 300 -> Triple(x, 0.0, c)
            else -> Triple(c, 0.0, x)
        }
    val r = ((r1 + m) * 255.0).roundToInt().coerceIn(0, 255)
    val g = ((g1 + m) * 255.0).roundToInt().coerceIn(0, 255)
    val b = ((b1 + m) * 255.0).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

private fun rgbToHsl(r: Int, g: Int, b: Int): Triple<Int, Int, Int> {
    val rf = r / 255.0
    val gf = g / 255.0
    val bf = b / 255.0
    val max = maxOf(rf, gf, bf)
    val min = minOf(rf, gf, bf)
    val d = max - min
    val l = (max + min) / 2.0
    val s = if (d == 0.0) 0.0 else d / (1.0 - abs(2.0 * l - 1.0))
    val h =
        when {
            d == 0.0 -> 0.0
            max == rf -> 60.0 * (((gf - bf) / d) % 6.0)
            max == gf -> 60.0 * (((bf - rf) / d) + 2.0)
            else -> 60.0 * (((rf - gf) / d) + 4.0)
        }.let { if (it < 0) it + 360.0 else it }
    return Triple(h.roundToInt() % 360, (s * 100.0).roundToInt(), (l * 100.0).roundToInt())
}
