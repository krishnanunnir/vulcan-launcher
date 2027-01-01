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
        val mark = type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt()
        val strip =
            mark && (cp in 0x0300..0x036F || cp in 0x1AB0..0x1AFF || cp in 0x1DC0..0x1DFF || cp in 0xFE20..0xFE2F)
        if (!strip) {
            when {
                Character.isLetterOrDigit(cp) ||
                    type == Character.LETTER_NUMBER.toInt() ||
                    type == Character.OTHER_NUMBER.toInt() ||
                    mark -> sb.appendCodePoint(cp)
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

/**
 * How well pre-normalized [l] ([searchForm] of a label) matches pre-normalized query [s] ([searchForm] of a query).
 * Callers scanning many labels against one query avoid re-normalizing the query (and cached labels) per item.
 */
internal fun matchNormalized(l: String, s: String, sHasSpace: Boolean = s.any(::isSpace)): Int =
    QueryMatcher(s, sHasSpace).score(l)

// One scan owns its scratch rows. Allocate them only when a word is long enough for fuzzy matching.
private class QueryMatcher(private val s: String, private val sHasSpace: Boolean = s.any(::isSpace)) {
    private var rows: Array<IntArray>? = null

    fun score(l: String): Int {
        val sLen = s.length
        if (sLen == 0 || l.isEmpty()) return 0
        if (l.startsWith(s)) return 5
        val lLen = l.length
        // Word prefix match: a single word contains no spaces, so multi-word queries cannot match a word prefix.
        if (!sHasSpace) {
            var i = 0
            while (i < lLen) {
                while (i < lLen && isSpace(l[i])) i++
                if (i >= lLen) break
                if (i + sLen <= lLen && l.regionMatches(i, s, 0, sLen)) return 4
                while (i < lLen && !isSpace(l[i])) i++
            }
        }
        if (l.contains(s)) return 3
        if (sLen >= 2 && !sHasSpace && matchWordAcronym(l, s)) return 2
        if (sLen >= 4) {
            val max = if (sLen >= 7) 2 else 1
            var i = 0
            while (i < lLen) {
                while (i < lLen && isSpace(l[i])) i++
                val start = i
                while (i < lLen && !isSpace(l[i])) i++
                if (i > start && nearPrefixRange(l, start, i, max)) return 1
            }
        }
        return 0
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
 * inside (3), the words' initials start with it ("gm", Google Maps: 2), or a word starts with it but for one slip of
 * the finger (two in a query of 7 or more letters: 1).
 */
fun matchScore(label: String, q: String): Int {
    val s = searchForm(q)
    if (s.isEmpty()) return 0
    return matchNormalized(searchForm(label), s)
}

/**
 * Matches multi-word acronym runs from the first word: each consecutive word contributes one or more prefix characters
 * ("gm" → "google maps", "pla" → "pro launcher", "gma" → "google maps"), requiring at least two words to participate.
 */
private fun matchWordAcronym(l: String, s: String): Boolean {
    val lLen = l.length
    val sLen = s.length
    // Collect word start/end spans (at most 16 words to stay allocation-minimal and bounded).
    val starts = IntArray(16)
    val ends = IntArray(16)
    var words = 0
    var i = 0
    while (i < lLen && words < 16) {
        while (i < lLen && isSpace(l[i])) i++
        if (i >= lLen) break
        val st = i
        while (i < lLen && !isSpace(l[i])) i++
        starts[words] = st
        ends[words] = i
        words++
    }
    if (words < 2) return false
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
 * Usage-boosted and nickname-aware search ordering: matches either the app's [normalizedLabel] or any of its custom
 * [nicknames] (pre-normalized), keeps higher match scores first, and within equal scores promotes apps with higher
 * [recencyRank] (recently picked in search) and higher local [launches] when [boostUsage] is true. Remaining ties keep
 * [ordered]'s original drawer order.
 */
internal fun <T> searchOrderRanked(
    ordered: List<T>,
    normalizedLabel: (T) -> String,
    nicknames: (T) -> List<String>,
    launches: (T) -> Int,
    recencyRank: (T) -> Int,
    s: String,
    boostUsage: Boolean = true,
): List<T> {
    if (s.isEmpty()) return emptyList()
    val matcher = QueryMatcher(s)
    class Hit(val item: T, val recent: Int, val count: Int)
    val buckets = Array(6) { ArrayList<Hit>() }
    for (item in ordered) {
        var best = matcher.score(normalizedLabel(item))
        if (best < 5) {
            for (n in nicknames(item)) {
                val sc = matcher.score(n)
                if (sc > best) best = sc
                if (best == 5) break
            }
        }
        if (best > 0) {
            buckets[best].add(if (boostUsage) Hit(item, recencyRank(item), launches(item)) else Hit(item, 0, 0))
        }
    }
    var total = 0
    for (b in 1..5) total += buckets[b].size
    if (total == 0) return emptyList()
    val out = ArrayList<T>(total)
    for (b in 5 downTo 1) {
        val list = buckets[b]
        if (list.isEmpty()) continue
        if (boostUsage && list.size > 1) {
            // Stable sort keeps drawer order on ties. Read usage once per hit, outside the comparator.
            list.sortWith { a, b ->
                val recent = b.recent.compareTo(a.recent)
                if (recent != 0) recent else b.count.compareTo(a.count)
            }
        }
        for (hit in list) out.add(hit.item)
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
private val DURATION_PART_PAT =
    java.util.regex.Pattern.compile("(\\d+)\\s*(hours?|hrs?|h|minutes?|mins?|min|m|seconds?|secs?|sec|s)?\\s*")
private val ALARM_RE = Regex("^alarm\\s+(\\d{1,2})(?:[:.](\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.)?$")
private val PHONE_RE = Regex("^\\+?[0-9 ()\\-]+$")
private val WEB_LINK_RE = Regex("^(https?://)?([a-z0-9-]+\\.)+([a-z]{2,24})(:\\d+)?(/\\S*)?$", RegexOption.IGNORE_CASE)

private fun parseDurationSeconds(raw: String, allowUnitless: Boolean): Int? {
    val m = DURATION_PART_PAT.matcher(raw)
    var pos = 0
    var secs = 0L
    var count = 0
    while (m.find()) {
        if (m.start() != pos) return null
        pos = m.end()
        val n = m.group(1)?.toLongOrNull()?.takeIf { it <= 86_399 } ?: return null
        val unit = m.group(2).orEmpty()
        if (unit.isEmpty() && !allowUnitless) return null
        secs +=
            when (unit.firstOrNull()) {
                'h' -> n * 3600
                's' -> n
                else -> n * 60
            }
        count++
    }
    return if (count > 0 && pos == raw.length && secs in 1..86_399) secs.toInt() else null
}

private fun alarmAt(hour: Int, minute: Int, meridiem: Char?): Command.Alarm? {
    var h = hour
    if (meridiem != null) {
        if (h !in 1..12) return null
        h = h % 12 + if (meridiem == 'p') 12 else 0
    }
    return if (h in 0..23 && minute in 0..59) Command.Alarm(h, minute) else null
}

/**
 * "timer 5m", "timer 1h 30m", "timer 90 sec"; "alarm 7", "alarm 7:30 pm", "alarm 19.30". Null for anything else.
 * ponytail: English keywords only; add translated ones if non-English users ask.
 */
fun command(q: String): Command? {
    val s = q.trim().lowercase(Locale.ROOT)
    if (s.startsWith("timer")) {
        TIMER_RE.find(s)?.let { m ->
            return parseDurationSeconds(m.groupValues[1], allowUnitless = true)?.let(Command::Timer)
        }
        return null
    }
    if (s.startsWith("alarm")) {
        ALARM_RE.find(s)?.let { m ->
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].ifEmpty { "0" }.toInt()
            return alarmAt(h, min, m.groupValues[3].firstOrNull())
        }
    }
    return null
}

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
        val h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: return null
        return alarmAt(h, min, m.groupValues[3].firstOrNull())
    }
    BARE_TIME_MERIDIEM_RE.find(s)?.let { m ->
        val h = m.groupValues[1].toIntOrNull() ?: return null
        return alarmAt(h, 0, m.groupValues[2].first())
    }
    return parseDurationSeconds(s, allowUnitless = false)?.let(Command::Timer)
}

/** One unit [convert] knows: its kind, and what one of it is in the kind's base unit. */
private class Unit(val kind: String, val size: Double)

private const val UNIT_TABLE =
    "length 0.001 mm millimetre millimetres millimeter millimeters\n" +
        "length 0.01 cm centimetre centimetres centimeter centimeters\n" +
        "length 1.0 m metre metres meter meters\n" +
        "length 1000.0 km kilometre kilometres kilometer kilometers\n" +
        "length 0.0254 in inch inches\n" +
        "length 0.3048 ft foot feet\n" +
        "length 0.9144 yd yard yards\n" +
        "length 1609.344 mi mile miles\n" +
        "length 1852.0 nmi\n" +
        "mass 0.001 mg milligram milligrams\n" +
        "mass 1.0 g gram grams\n" +
        "mass 1000.0 kg kgs kilo kilos kilogram kilograms\n" +
        "mass 1000000.0 t tonne tonnes\n" +
        "mass 907184.74 ton tons\n" +
        "mass 28.349523125 oz ounce ounces\n" +
        "mass 453.59237 lb lbs pound pounds\n" +
        "mass 6350.29318 st stone stones\n" +
        "volume 0.001 ml millilitre millilitres milliliter milliliters\n" +
        "volume 0.01 cl\n" +
        "volume 0.1 dl\n" +
        "volume 1.0 l litre litres liter liters\n" +
        "volume 0.00492892159375 tsp teaspoon teaspoons\n" +
        "volume 0.01478676478125 tbsp tablespoon tablespoons\n" +
        "volume 0.0295735295625 floz\n" +
        "volume 0.2365882365 cup cups\n" +
        "volume 0.473176473 pt pint pints\n" +
        "volume 0.946352946 qt quart quarts\n" +
        "volume 3.785411784 gal gallon gallons\n" +
        "speed 0.2777777777777778 kmh km/h kph\n" +
        "speed 0.44704 mph\n" +
        "speed 1.0 m/s\n" +
        "speed 0.3048 fps ft/s\n" +
        "speed 0.5144444444444445 kn knot knots\n" +
        "temp 0.0 c °c celsius\n" +
        "temp 1.0 f °f fahrenheit\n" +
        "temp 2.0 k kelvin\n" +
        "area 1e-6 mm2 mm²\n" +
        "area 1e-4 cm2 cm²\n" +
        "area 1.0 m2 m² sqm\n" +
        "area 1000000.0 km2 km² sqkm\n" +
        "area 10000.0 ha hectare hectares\n" +
        "area 4046.8564224 acre acres\n" +
        "area 0.00064516 in2 in² sqin\n" +
        "area 0.09290304 ft2 ft² sqft\n" +
        "area 0.83612736 yd2 yd² sqyd\n" +
        "area 2589988.110336 mi2 mi² sqmi\n" +
        "time 0.001 ms millisecond milliseconds\n" +
        "time 1.0 s sec secs second seconds\n" +
        "time 60.0 min mins minute minutes\n" +
        "time 3600.0 h hr hrs hour hours\n" +
        "time 86400.0 d day days\n" +
        "time 604800.0 wk week weeks\n" +
        "time 2629746.0 mo month months\n" +
        "time 31556952.0 yr year years\n" +
        "data 0.125 bit bits\n" +
        "data 125.0 kbit kb/s\n" +
        "data 125000.0 mbit mbps\n" +
        "data 125000000.0 gbit gbps\n" +
        "data 1.0 b byte bytes\n" +
        "data 1000.0 kb kilobyte kilobytes\n" +
        "data 1000000.0 mb megabyte megabytes\n" +
        "data 1000000000.0 gb gigabyte gigabytes\n" +
        "data 1000000000000.0 tb terabyte terabytes\n" +
        "data 1024.0 kib\n" +
        "data 1048576.0 mib\n" +
        "data 1073741824.0 gib\n" +
        "data 1099511627776.0 tib\n" +
        "energy 1.0 j joule joules\n" +
        "energy 1000.0 kj kilojoule kilojoules\n" +
        "energy 4.184 cal calorie calories\n" +
        "energy 4184.0 kcal kilocalorie kilocalories\n" +
        "energy 3600.0 wh\n" +
        "energy 3600000.0 kwh\n" +
        "energy 1055.05585262 btu\n" +
        "power 1.0 w watt watts\n" +
        "power 1000.0 kw kilowatt kilowatts\n" +
        "power 1000000.0 mw megawatt megawatts\n" +
        "power 745.6998715822702 hp horsepower\n" +
        "pressure 1.0 pa pascal\n" +
        "pressure 1000.0 kpa\n" +
        "pressure 100000.0 bar\n" +
        "pressure 100.0 mbar\n" +
        "pressure 6894.757293168 psi\n" +
        "pressure 101325.0 atm\n" +
        "pressure 133.322387415 mmhg\n" +
        "angle 1.0 deg degree degrees °\n" +
        "angle 57.29577951308232 rad radian radians\n" +
        "angle 0.9 grad gradian\n" +
        "angle 360.0 turn turns\n" +
        "frequency 1.0 hz hertz\n" +
        "frequency 1000.0 khz\n" +
        "frequency 1000000.0 mhz\n" +
        "frequency 1000000000.0 ghz"

private fun parseUnits(): Map<String, Unit> =
    LinkedHashMap<String, Unit>(256).apply {
        for (line in UNIT_TABLE.split('\n')) {
            val p = line.split(' ')
            val u = Unit(p[0], p[1].toDouble())
            for (i in 2 until p.size) put(p[i], u)
        }
    }

private val UNITS: Map<String, Unit> by lazy(LazyThreadSafetyMode.NONE) { parseUnits() }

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
class DateCalcResult(val headline: String, val detail: String, val copyValue: String)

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

class WorldClockResult(val city: String, val timeText: String, val detail: String, val zoneId: String)

private const val WORLD_ZONE_TABLE =
    "UTC|UTC|utc,gmt,zulu\n" +
        "New York|America/New_York|new york,nyc,manhattan,est,edt,boston,miami,atlanta,washington,dc,philadelphia\n" +
        "Chicago|America/Chicago|chicago,dallas,houston,austin,cst,cdt\n" +
        "Denver|America/Denver|denver,salt lake,mst,mdt\n" +
        "Phoenix|America/Phoenix|phoenix\n" +
        "Los Angeles|America/Los_Angeles|los angeles,la,san francisco,sf,seattle,san diego,las vegas,portland,pst,pdt\n" +
        "Anchorage|America/Anchorage|anchorage,alaska\n" +
        "Honolulu|Pacific/Honolulu|honolulu,hawaii\n" +
        "Toronto|America/Toronto|toronto,montreal,ottawa\n" +
        "Vancouver|America/Vancouver|vancouver\n" +
        "Mexico City|America/Mexico_City|mexico city,cdmx\n" +
        "São Paulo|America/Sao_Paulo|sao paulo,rio,brazil,brt\n" +
        "Buenos Aires|America/Argentina/Buenos_Aires|buenos aires,argentina\n" +
        "Santiago|America/Santiago|santiago,chile\n" +
        "Bogotá|America/Bogota|bogota,colombia\n" +
        "Lima|America/Lima|lima,peru\n" +
        "London|Europe/London|london,uk,britain,manchester,edinburgh,bst\n" +
        "Dublin|Europe/Dublin|dublin,ireland\n" +
        "Lisbon|Europe/Lisbon|lisbon,portugal\n" +
        "Madrid|Europe/Madrid|madrid,barcelona,spain\n" +
        "Paris|Europe/Paris|paris,france,lyon,cet,cest\n" +
        "Berlin|Europe/Berlin|berlin,munich,frankfurt,hamburg,germany\n" +
        "Amsterdam|Europe/Amsterdam|amsterdam,netherlands\n" +
        "Brussels|Europe/Brussels|brussels,belgium\n" +
        "Zurich|Europe/Zurich|zurich,geneva,switzerland\n" +
        "Rome|Europe/Rome|rome,milan,italy\n" +
        "Vienna|Europe/Vienna|vienna,austria\n" +
        "Prague|Europe/Prague|prague,czech\n" +
        "Warsaw|Europe/Warsaw|warsaw,poland\n" +
        "Stockholm|Europe/Stockholm|stockholm,sweden\n" +
        "Oslo|Europe/Oslo|oslo,norway\n" +
        "Copenhagen|Europe/Copenhagen|copenhagen,denmark\n" +
        "Helsinki|Europe/Helsinki|helsinki,finland\n" +
        "Athens|Europe/Athens|athens,greece\n" +
        "Istanbul|Europe/Istanbul|istanbul,turkey,ankara\n" +
        "Kyiv|Europe/Kyiv|kyiv,kiev,ukraine\n" +
        "Moscow|Europe/Moscow|moscow,msk,russia\n" +
        "Cairo|Africa/Cairo|cairo,egypt\n" +
        "Lagos|Africa/Lagos|lagos,nigeria\n" +
        "Nairobi|Africa/Nairobi|nairobi,kenya\n" +
        "Johannesburg|Africa/Johannesburg|johannesburg,cape town,south africa\n" +
        "Casablanca|Africa/Casablanca|casablanca,morocco\n" +
        "Riyadh|Asia/Riyadh|riyadh,saudi\n" +
        "Dubai|Asia/Dubai|dubai,abu dhabi,uae,gst\n" +
        "Doha|Asia/Qatar|doha,qatar\n" +
        "Tehran|Asia/Tehran|tehran,iran\n" +
        "Karachi|Asia/Karachi|karachi,lahore,islamabad,pakistan\n" +
        "Bengaluru|Asia/Kolkata|bengaluru,bangalore,mumbai,delhi,new delhi,chennai,hyderabad,kolkata,kochi,pune,india,ist\n" +
        "Colombo|Asia/Colombo|colombo,sri lanka\n" +
        "Kathmandu|Asia/Kathmandu|kathmandu,nepal\n" +
        "Dhaka|Asia/Dhaka|dhaka,bangladesh\n" +
        "Bangkok|Asia/Bangkok|bangkok,thailand\n" +
        "Ho Chi Minh City|Asia/Ho_Chi_Minh|ho chi minh,saigon,hanoi,vietnam\n" +
        "Jakarta|Asia/Jakarta|jakarta,indonesia\n" +
        "Singapore|Asia/Singapore|singapore,sg,sgt\n" +
        "Kuala Lumpur|Asia/Kuala_Lumpur|kuala lumpur,kl,malaysia\n" +
        "Manila|Asia/Manila|manila,philippines\n" +
        "Hong Kong|Asia/Hong_Kong|hong kong,hk,hkt\n" +
        "Taipei|Asia/Taipei|taipei,taiwan\n" +
        "Shanghai|Asia/Shanghai|shanghai,beijing,shenzhen,china\n" +
        "Seoul|Asia/Seoul|seoul,korea,kst\n" +
        "Tokyo|Asia/Tokyo|tokyo,osaka,kyoto,japan,jst\n" +
        "Perth|Australia/Perth|perth\n" +
        "Adelaide|Australia/Adelaide|adelaide\n" +
        "Brisbane|Australia/Brisbane|brisbane\n" +
        "Sydney|Australia/Sydney|sydney,melbourne,canberra,aest,aedt\n" +
        "Auckland|Pacific/Auckland|auckland,wellington,new zealand,nzst"

private val WORLD_ZONES: List<Triple<String, String, List<String>>> by
    lazy(LazyThreadSafetyMode.NONE) {
        WORLD_ZONE_TABLE.split('\n').map { line ->
            val p = line.split('|')
            Triple(p[0], p[1], p[2].split(','))
        }
    }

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
        TIME_IN_RE.matchEntire(lower)?.groupValues?.get(1)?.trim()
            ?: CITY_TIME_RE.matchEntire(lower)?.groupValues?.get(1)?.trim()
            ?: if (force) lower else return null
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

class ColorPreview(val argb: Int, val hex: String, val rgbText: String, val hslText: String)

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
