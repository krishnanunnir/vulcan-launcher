package dev.vulcanlauncher.model

import java.text.Normalizer
import kotlin.math.pow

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
    val norm = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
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

/**
 * How well pre-normalized [l] ([searchForm] of a label) matches pre-normalized query [s] ([searchForm] of a query).
 * Callers scanning many labels against one query avoid re-normalizing the query (and cached labels) per item.
 */
internal fun matchNormalized(l: String, s: String, sHasSpace: Boolean = s.any(::isSpace)): Int {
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
            if (i > start && nearPrefixRange(l, start, i, s, max)) return 1
        }
    }
    return 0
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
    fun search(wIdx: Int, qIdx: Int, used: Int): Boolean {
        if (qIdx == sLen) return used >= 2
        if (wIdx >= words) return false
        val st = starts[wIdx]
        val wLen = ends[wIdx] - st
        val maxTake = minOf(wLen, sLen - qIdx)
        // Consume 1..maxTake matching prefix characters of this word and advance to the next word.
        var k = 0
        while (k < maxTake && l[st + k] == s[qIdx + k]) {
            k++
            if (search(wIdx + 1, qIdx + k, used + 1)) return true
        }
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
    val hasSpace = s.any(::isSpace)
    val b5 = ArrayList<T>()
    val b4 = ArrayList<T>()
    val b3 = ArrayList<T>()
    val b2 = ArrayList<T>()
    val b1 = ArrayList<T>()
    for (item in ordered) {
        when (matchNormalized(normalizedLabel(item), s, hasSpace)) {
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

/**
 * Whether some prefix of `src[start until end]` of length in `s.length - max .. s.length + max` is within [max] OSA
 * edits of [s]. Computes all prefix lengths in one 3-row DP pass with early pruning.
 */
private fun nearPrefixRange(src: String, start: Int, end: Int, s: String, max: Int): Boolean {
    val wLen = end - start
    val m = s.length
    val minN = maxOf(1, m - max)
    if (wLen < minN) return false
    val maxN = minOf(wLen, m + max)
    var prev2 = IntArray(m + 1)
    var prev1 = IntArray(m + 1) { it }
    var curr = IntArray(m + 1)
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
 * The value of [q] when it's a sum: numbers, + − × ÷ ^ %, and brackets. Null for anything else, a bare number included
 * (that's a search for an app with a number in its name).
 */
fun calc(q: String): Double? {
    val raw = q.replace(" ", "").replace('×', '*').replace('÷', '/').replace('−', '-')
    if (
        raw.isEmpty() ||
            raw.any { it !in "0123456789.,+-*/^%()" } ||
            raw.none { it in "+-*/^%" } ||
            raw.none { it.isDigit() }
    )
        return null
    val s = NUMBER_TOKEN_RE.replace(raw) { normalizeNumberToken(it.value) }.replace(',', '.')
    if (s.any { it !in "0123456789.+-*/^%()" }) return null
    var i = 0
    fun peek() = s.getOrNull(i)
    lateinit var sum: () -> Double
    fun atom(): Double {
        var v =
            if (peek() == '(') {
                i++
                val inner = sum()
                if (peek() != ')') throw IllegalArgumentException("unclosed")
                i++
                inner
            } else {
                val start = i
                while (peek()?.let { it.isDigit() || it == '.' } == true) i++
                s.substring(start, i).toDouble()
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
        while (true) when (peek()) {
            '*' -> {
                i++
                v *= power()
            }
            '/' -> {
                i++
                v /= power()
            }
            '%' -> {
                i++
                v %= power()
            }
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
    val s = q.trim().lowercase()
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

/** One unit [convert] knows: its kind, and what one of it is in the kind's base (metre, gram, litre, m/s). */
private class Unit(val kind: String, val size: Double)

private val UNITS: Map<String, Unit> = buildMap {
    fun add(kind: String, size: Double, vararg names: String) = names.forEach { put(it, Unit(kind, size)) }
    add("length", 0.001, "mm", "millimetre", "millimetres", "millimeter", "millimeters")
    add("length", 0.01, "cm", "centimetre", "centimetres", "centimeter", "centimeters")
    add("length", 1.0, "m", "metre", "metres", "meter", "meters")
    add("length", 1000.0, "km", "kilometre", "kilometres", "kilometer", "kilometers")
    add("length", 0.0254, "in", "inch", "inches")
    add("length", 0.3048, "ft", "foot", "feet")
    add("length", 0.9144, "yd", "yard", "yards")
    add("length", 1609.344, "mi", "mile", "miles")
    add("mass", 0.001, "mg", "milligram", "milligrams")
    add("mass", 1.0, "g", "gram", "grams")
    add("mass", 1000.0, "kg", "kilo", "kilos", "kilogram", "kilograms")
    add("mass", 1_000_000.0, "t", "ton", "tons", "tonne", "tonnes")
    add("mass", 28.349523125, "oz", "ounce", "ounces")
    add("mass", 453.59237, "lb", "lbs", "pound", "pounds")
    add("volume", 0.001, "ml", "millilitre", "millilitres", "milliliter", "milliliters")
    add("volume", 1.0, "l", "litre", "litres", "liter", "liters")
    add("volume", 0.00492892159375, "tsp", "teaspoon", "teaspoons")
    add("volume", 0.01478676478125, "tbsp", "tablespoon", "tablespoons")
    add("volume", 0.2365882365, "cup", "cups")
    add("volume", 3.785411784, "gal", "gallon", "gallons")
    add("speed", 1 / 3.6, "kmh", "km/h", "kph")
    add("speed", 0.44704, "mph")
    add("speed", 1.0, "m/s")
    // Data sizes (decimal/SI: 1000-based, matching Android storage UI and quick mental estimates).
    add("data", 1.0, "b", "byte", "bytes")
    add("data", 1_000.0, "kb", "kilobyte", "kilobytes")
    add("data", 1_000_000.0, "mb", "megabyte", "megabytes")
    add("data", 1_000_000_000.0, "gb", "gigabyte", "gigabytes")
    add("data", 1_000_000_000_000.0, "tb", "terabyte", "terabytes")
    // Time durations (base: second).
    add("time", 0.001, "ms", "millisecond", "milliseconds")
    add("time", 1.0, "s", "sec", "secs", "second", "seconds")
    add("time", 60.0, "min", "mins", "minute", "minutes")
    add("time", 3600.0, "h", "hr", "hrs", "hour", "hours")
    add("time", 86_400.0, "d", "day", "days")
    add("time", 604_800.0, "wk", "wks", "week", "weeks")
    // Temperatures aren't a scale: size names which one (0 Celsius, 1 Fahrenheit, 2 Kelvin).
    add("temp", 0.0, "c", "°c", "celsius")
    add("temp", 1.0, "f", "°f", "fahrenheit")
    add("temp", 2.0, "k", "kelvin")
}
private val CONVERT = Regex("^(-?\\d+(?:[.,]\\d+)*)\\s*([a-z°/]+)\\s+(?:in|to|as)\\s+([a-z°/]+)$")

/**
 * "5 km in mi" → "5 km = 3.107 mi": lengths, weights, volumes, speeds and temperatures. Null for anything else.
 * ponytail: English unit names only; add translated ones if non-English users ask.
 */
fun convert(q: String): String? {
    val trimmed = q.trim()
    if (trimmed.length < 5) return null
    val c0 = trimmed[0]
    if (c0 !in '0'..'9' && c0 != '-') return null
    val m = CONVERT.find(trimmed.lowercase()) ?: return null
    val (num, fromName, toName) = m.destructured
    val from = UNITS[fromName] ?: return null
    val to = UNITS[toName] ?: return null
    if (from.kind != to.kind || from.size == to.size) return null
    val sign = if (num.startsWith('-')) "-" else ""
    val v = (sign + normalizeNumberToken(num.removePrefix("-"))).toDoubleOrNull() ?: return null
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
