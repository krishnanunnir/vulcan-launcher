package dev.vulcanlauncher.model

import java.util.Base64
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

const val CARD_DATA_KEY = "cards"
const val CARD_PARAMS_KEY = "cardParams"
const val CARD_STATE_KEY = "cardState"
const val CARDS_FILE_NAME = "vulcan-cards.json"

const val CARD_MAX_DSL_BYTES = 8 * 1024
const val CARD_MAX_LINK_BYTES = 8 * 1024
const val CARD_MAX_SAVED = 32
const val CARD_MAX_PARAMS = 8
const val CARD_MAX_TOKENS_PER_CARD = 64
const val CARD_MAX_PLACED_TOTAL = 12

private const val CARD_LINK_PREFIX = "https://vulcanlauncher.dev/design/#c="
private val CARD_LINK_REGEX = Regex("https://vulcanlauncher\\.dev/(?:design|cards)/?#c=([A-Za-z0-9_-]+)")
private val MONTH_SHORTS = arrayOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")
private val MONTH_NAMES = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
private val MONTH_FULL_NAMES =
    arrayOf(
        "January",
        "February",
        "March",
        "April",
        "May",
        "June",
        "July",
        "August",
        "September",
        "October",
        "November",
        "December",
    )
private val WEEKDAY_SHORTS = arrayOf("", "SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT")
private val WEEKDAY_NAMES = arrayOf("", "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
private val ISO_DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")

enum class CardRefresh(val wire: String) {
    STATIC("static"),
    MINUTE("minute"),
    BATTERY("battery");

    companion object {
        fun parse(raw: String?): CardRefresh = entries.firstOrNull { it.wire == raw?.trim()?.lowercase() } ?: MINUTE
    }
}

enum class CardParamType(val wire: String) {
    TEXT("text"),
    DATE("date"),
    INT("int"),
    TOGGLE("toggle"),
    CHOICE("choice"),
    TZ("tz");

    companion object {
        fun parse(raw: String?): CardParamType = entries.firstOrNull { it.wire == raw?.trim()?.lowercase() } ?: TEXT
    }
}

data class CardParam(
    val key: String,
    val type: CardParamType,
    val label: String,
    val defaultValue: String,
    val options: List<String> = emptyList(),
    val min: Int = 0,
    val max: Int = 1000,
)

data class CardTemplate(
    val id: String,
    val name: String,
    val defaultW: Int,
    val defaultH: Int,
    val refresh: CardRefresh,
    val params: List<CardParam>,
    val tapAction: String,
    val rawSource: String,
    val builtIn: Boolean = false,
)

/** Persisted state for one local countdown / Pomodoro timer driven natively by `Hero.chronometerTargetMs`. */
data class CardTimerState(val targetMs: Long = 0L, val remainingMs: Long = 0L, val running: Boolean = false)

/** Local offline snapshot of device/calendar/telemetry values fed into cards (zero INTERNET / zero extra perms). */
data class LocalCardEnv(
    val nowMs: Long = System.currentTimeMillis(),
    val batteryPct: Int = 100,
    val batteryCharging: Boolean = false,
    val batteryFull: Boolean = false,
    val batteryTempC: Float = 25.0f,
    val batteryVolts: Float = 4.20f,
    val batteryHistory: List<Float> = emptyList(),
    val ramUsedGb: Float = 2.0f,
    val ramTotalGb: Float = 4.0f,
    val ramPct: Int = 50,
    val ramHistory: List<Float> = emptyList(),
    val storageFreeGb: Float = 8.0f,
    val storageTotalGb: Float = 16.0f,
    val storagePct: Int = 50,
    val uptimeShort: String = "1h 12m",
    val deviceModel: String = "Android",
    val androidRelease: String = "15",
    val counters: Map<String, Int> = emptyMap(),
    val counterStreaks: Map<String, Int> = emptyMap(),
    val counterWeeks: Map<String, List<Int>> = emptyMap(),
    val timers: Map<String, CardTimerState> = emptyMap(),
    val nextAlarmMs: Long = 0L,
    val mediaTitle: String = "",
    val mediaArtist: String = "",
    val mediaPlaying: Boolean = false,
    val nextEventTitle: String = "",
    val nextEventBeginMs: Long = 0L,
    val eventsTodayCount: Int = 0,
    val notifCount: Int = 0,
)

data class WorldTzPreset(val code: String, val label: String, val tzId: String)

val WORLD_TZ_PRESETS =
    listOf(
        WorldTzPreset("BLR", "Bengaluru (IST)", "Asia/Kolkata"),
        WorldTzPreset("TYO", "Tokyo (JST)", "Asia/Tokyo"),
        WorldTzPreset("LON", "London (GMT/BST)", "Europe/London"),
        WorldTzPreset("NYC", "New York (ET)", "America/New_York"),
        WorldTzPreset("SF", "San Francisco (PT)", "America/Los_Angeles"),
        WorldTzPreset("BER", "Berlin (CET)", "Europe/Berlin"),
        WorldTzPreset("DXB", "Dubai (GST)", "Asia/Dubai"),
        WorldTzPreset("SIN", "Singapore (SGT)", "Asia/Singapore"),
        WorldTzPreset("SYD", "Sydney (AEST)", "Australia/Sydney"),
        WorldTzPreset("PAR", "Paris (CET)", "Europe/Paris"),
        WorldTzPreset("TOR", "Toronto (ET)", "America/Toronto"),
        WorldTzPreset("SEL", "Seoul (KST)", "Asia/Seoul"),
    )

private val TZ_BY_CODE = WORLD_TZ_PRESETS.associateBy { it.code.uppercase(Locale.US) }
private val TZ_BY_ID = WORLD_TZ_PRESETS.associateBy { it.tzId }

fun sanitizeCardId(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    val cleaned = raw.trim().lowercase(Locale.US).filter { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }
    val trimmed = cleaned.dropWhile { it !in 'a'..'z' }
    return trimmed.take(32)
}

/** Parses a pure declarative `vulcan-card-1` JSON DSL card (or `#c=` Base64URL share link). Zero WebViews/JS. */
fun parseCardTemplate(rawInput: String?, builtIn: Boolean = false): DecodeResult<CardTemplate> {
    if (rawInput.isNullOrBlank()) return DecodeResult.Invalid("empty_card")
    val trimmed = rawInput.trim()
    // Only decode a #c= share link when input is not already JSON, so a link inside a JSON field (e.g. copyText)
    // can never hijack or replace the outer card on import or load.
    val source = if (trimmed.startsWith("{")) trimmed else (decodeCardLink(trimmed) ?: trimmed)
    val bytes = source.toByteArray(Charsets.UTF_8).size
    if (bytes > CARD_MAX_DSL_BYTES) return DecodeResult.Invalid("dsl_too_large")
    if (!source.startsWith("{")) return DecodeResult.Invalid("malformed_json")

    val root = runCatching { JSONObject(source) }.getOrNull() ?: return DecodeResult.Invalid("malformed_json")
    if (root.optInt("v", 1) != 1) return DecodeResult.Invalid("unsupported_version")
    val blocks = root.optJSONArray("blocks")
    if (blocks == null || blocks.length() == 0) return DecodeResult.Invalid("missing_blocks")
    val meta = parseCommonMeta(root) ?: return DecodeResult.Invalid("invalid_card_id")
    return DecodeResult.Ok(meta.copy(rawSource = source, builtIn = builtIn))
}

private fun parseCommonMeta(root: JSONObject): CardTemplate? {
    val id = sanitizeCardId(root.optString("id"))
    if (id.isEmpty()) return null
    val name = sanitizeText(root.optString("name"), EXT_MAX_TITLE_CHARS).ifEmpty { id }
    val sizeParts = root.optString("size", "5x2").trim().lowercase(Locale.US).split('x')
    val w = sizeParts.getOrNull(0)?.toIntOrNull()?.coerceIn(2, 6) ?: 5
    val h = sizeParts.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 6) ?: 2
    val refresh = CardRefresh.parse(root.optString("refresh"))
    val tap = sanitizeCardAction(root.optString("tap"))
    val params = parseCardParams(root.optJSONObject("params"))
    return CardTemplate(
        id = id,
        name = name,
        defaultW = w,
        defaultH = h,
        refresh = refresh,
        params = params,
        tapAction = tap,
        rawSource = "",
    )
}

private fun parseCardParams(obj: JSONObject?): List<CardParam> {
    if (obj == null) return emptyList()
    val out = ArrayList<CardParam>(CARD_MAX_PARAMS)
    val keys = obj.keys()
    while (keys.hasNext() && out.size < CARD_MAX_PARAMS) {
        val rawKey = keys.next()
        val key = sanitizeCardId(rawKey)
        if (key.isEmpty()) continue
        val def = obj.optJSONObject(rawKey) ?: continue
        val type = CardParamType.parse(def.optString("type"))
        val label = sanitizeText(def.optString("label"), 32).ifEmpty { key }
        val defaultVal = sanitizeText(def.opt("default")?.toString().orEmpty(), 64)
        val opts = ArrayList<String>()
        def.optJSONArray("options")?.let { arr ->
            for (i in 0 until minOf(arr.length(), 12)) {
                val opt = sanitizeText(arr.optString(i), 32)
                if (opt.isNotEmpty()) opts += opt
            }
        }
        val min = def.optInt("min", 0)
        val max = def.optInt("max", 1000).coerceAtLeast(min)
        out += CardParam(key, type, label, defaultVal, opts, min, max)
    }
    return out
}

/** Validates an allow-listed local card tap action (`counter:`, `timer:`, `media:`, `copy:`, `vulcan:`). */
fun sanitizeCardAction(raw: String?): String {
    val s = sanitizeText(raw, EXT_MAX_COPY_CHARS)
    if (s.isEmpty()) return ""
    return when {
        s.startsWith("counter:") -> s
        s.startsWith("copy:") -> s
        s.startsWith("vulcan:") -> s
        s.startsWith("timer:") -> {
            val parts = s.removePrefix("timer:").split(':')
            val key = sanitizeCardId(parts.getOrNull(0))
            val op = parts.getOrNull(1).orEmpty()
            if (key.isNotEmpty() && (op == "toggle" || op == "reset")) s else ""
        }
        s == "media:toggle" || s == "media:next" || s == "media:prev" -> s
        else -> ""
    }
}

/**
 * Summarizes all declared tap/row/chip actions in [template] (including default param expansion) for import previews.
 */
fun cardDeclaredActions(template: CardTemplate): List<String> {
    val out = LinkedHashSet<String>()
    val defaultParams = effectiveCardParams(template, emptyMap())
    val previewEnv = LocalCardEnv()
    if (template.tapAction.isNotEmpty()) {
        val resolved = sanitizeCardAction(resolveCardTokens(template.tapAction, previewEnv, defaultParams))
        out += resolved.ifEmpty { template.tapAction }
    }
    val root = runCatching { JSONObject(template.rawSource) }.getOrNull() ?: return out.toList()
    val blocks = root.optJSONArray("blocks") ?: return out.toList()
    for (i in 0 until minOf(blocks.length(), EXT_MAX_BLOCKS)) {
        val b = blocks.optJSONObject(i) ?: continue
        val items = b.optJSONArray("items") ?: continue
        for (j in 0 until minOf(items.length(), EXT_MAX_ROWS)) {
            val it = items.optJSONObject(j) ?: continue
            val rawAct = it.optNonNullString("actionId")
            val validAct = sanitizeCardAction(rawAct)
            if (validAct.isNotEmpty()) {
                val resolved = sanitizeCardAction(resolveCardTokens(validAct, previewEnv, defaultParams))
                out += resolved.ifEmpty { validAct }
            }
            val rawCopy = it.optNonNullString("copyText")
            val copy = sanitizeText(resolveCardTokens(rawCopy, previewEnv, defaultParams), 48)
            if (copy.isNotEmpty()) out += "copy:$copy"
        }
    }
    return out.toList()
}

/** Encodes a JSON DSL card source as a portable `#c=` Base64URL link, or null if empty/oversized. */
fun encodeCardLink(rawSource: String): String? {
    val bytes = rawSource.trim().toByteArray(Charsets.UTF_8)
    if (bytes.isEmpty() || bytes.size > CARD_MAX_LINK_BYTES) return null
    val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    return CARD_LINK_PREFIX + encoded
}

/** Extracts and decodes a `#c=` link back to raw UTF-8 source, or null if not a `#c=` link or invalid. */
fun decodeCardLink(input: String): String? {
    val match = CARD_LINK_REGEX.find(input.trim()) ?: return null
    val b64 = match.groupValues.getOrNull(1) ?: return null
    if (b64.length > CARD_MAX_LINK_BYTES * 2) return null
    val bytes = runCatching { Base64.getUrlDecoder().decode(b64) }.getOrNull() ?: return null
    if (bytes.size > CARD_MAX_DSL_BYTES) return null
    return String(bytes, Charsets.UTF_8)
}

/** Validates and caps a JSON array of saved card templates (used on backup restore & disk load). */
fun sanitizeCardsJson(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return null
    val out = JSONArray()
    val seen = HashSet<String>()
    for (i in 0 until arr.length()) {
        if (out.length() >= CARD_MAX_SAVED) break
        val src = arr.optString(i)
        val parsed = parseCardTemplate(src, builtIn = false)
        if (parsed is DecodeResult.Ok && seen.add(parsed.value.id)) {
            out.put(parsed.value.rawSource)
        }
    }
    return if (out.length() > 0) out.toString() else null
}

/** Validates and caps persisted `cardParams` JSON (used on backup restore). */
fun sanitizeCardParamsJson(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    val out = JSONObject()
    val keys = root.keys()
    var count = 0
    while (keys.hasNext() && count < CARD_MAX_PLACED_TOTAL * 2) {
        val instKey = sanitizeText(keys.next(), 64)
        if (instKey.isEmpty()) continue
        val obj = root.optJSONObject(instKey) ?: continue
        val cleanObj = JSONObject()
        val pKeys = obj.keys()
        var pCount = 0
        while (pKeys.hasNext() && pCount < CARD_MAX_PARAMS) {
            val rawPk = pKeys.next()
            val pk = sanitizeCardId(rawPk)
            if (pk.isEmpty()) continue
            val pv = sanitizeText(obj.opt(rawPk)?.toString().orEmpty(), 64)
            cleanObj.put(pk, pv)
            pCount++
        }
        if (cleanObj.length() > 0) {
            out.put(instKey, cleanObj)
            count++
        }
    }
    return if (out.length() > 0) out.toString() else null
}

/** Validates and caps persisted `cardState` JSON (local counters, daily streaks & timers, used on backup restore). */
fun sanitizeCardStateJson(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    val out = JSONObject()
    root.optJSONObject("counters")?.let { counters ->
        val cleanCounters = JSONObject()
        val keys = counters.keys()
        var count = 0
        while (keys.hasNext() && count < 32) {
            val rawK = keys.next()
            val k = sanitizeCardId(rawK)
            if (k.isEmpty()) continue
            cleanCounters.put(k, counters.optInt(rawK, 0).coerceIn(0, 99_999))
            count++
        }
        if (cleanCounters.length() > 0) out.put("counters", cleanCounters)
    }
    root.optJSONObject("counterDays")?.let { daysMap ->
        val cleanDays = JSONObject()
        val keys = daysMap.keys()
        var count = 0
        while (keys.hasNext() && count < 32) {
            val rawK = keys.next()
            val k = sanitizeCardId(rawK)
            if (k.isEmpty()) continue
            val dayObj = daysMap.optJSONObject(rawK) ?: continue
            val cleanDayObj = JSONObject()
            val dates = ArrayList<String>()
            val dKeys = dayObj.keys()
            while (dKeys.hasNext()) {
                val dk = dKeys.next()
                if (ISO_DATE_REGEX.matches(dk)) dates += dk
            }
            dates.sortDescending()
            for (dk in dates.take(14)) {
                cleanDayObj.put(dk, dayObj.optInt(dk, 0).coerceIn(0, 99_999))
            }
            if (cleanDayObj.length() > 0) {
                cleanDays.put(k, cleanDayObj)
                count++
            }
        }
        if (cleanDays.length() > 0) out.put("counterDays", cleanDays)
    }
    root.optJSONObject("timers")?.let { timers ->
        val cleanTimers = JSONObject()
        val keys = timers.keys()
        var count = 0
        while (keys.hasNext() && count < 16) {
            val rawK = keys.next()
            val k = sanitizeCardId(rawK)
            if (k.isEmpty()) continue
            val tObj = timers.optJSONObject(rawK) ?: continue
            cleanTimers.put(
                k,
                JSONObject()
                    .put("targetMs", tObj.optLong("targetMs", 0L).coerceAtLeast(0L))
                    .put("remainingMs", tObj.optLong("remainingMs", 0L).coerceIn(0L, 24 * 3_600_000L))
                    .put("running", tObj.optBoolean("running", false)),
            )
            count++
        }
        if (cleanTimers.length() > 0) out.put("timers", cleanTimers)
    }
    return if (out.length() > 0) out.toString() else null
}

/** Computes a counter's consecutive-day streak and 7-day dot levels (`0..3`, oldest to today) from ISO date counts. */
fun computeCounterHistory(dailyCounts: Map<String, Int>, nowMs: Long): Pair<Int, List<Int>> {
    val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
    fun isoOf(c: Calendar): String =
        String.format(
            Locale.US,
            "%04d-%02d-%02d",
            c.get(Calendar.YEAR),
            c.get(Calendar.MONTH) + 1,
            c.get(Calendar.DAY_OF_MONTH),
        )
    // 7-day dot strip (6 days ago .. today).
    val week = ArrayList<Int>(7)
    for (offset in 6 downTo 0) {
        val c = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -offset) }
        val v = dailyCounts[isoOf(c)] ?: 0
        week +=
            when {
                v <= 0 -> 0
                v == 1 -> 1
                v <= 3 -> 2
                else -> 3
            }
    }
    // Consecutive-day streak ending today (or yesterday if today hasn't been logged yet).
    var streak = 0
    val cursor = cal.clone() as Calendar
    if ((dailyCounts[isoOf(cursor)] ?: 0) <= 0) {
        cursor.add(Calendar.DAY_OF_YEAR, -1)
    }
    for (i in 0 until 365) {
        if ((dailyCounts[isoOf(cursor)] ?: 0) > 0) {
            streak++
            cursor.add(Calendar.DAY_OF_YEAR, -1)
        } else break
    }
    return streak to week
}

/** Resolves effective param values (user overrides falling back to template defaults). */
fun effectiveCardParams(template: CardTemplate, overrides: Map<String, String>): Map<String, String> {
    val norm = overrides.entries.associate { (k, v) -> sanitizeCardId(k) to v }
    return template.params.associate { p -> p.key to (norm[p.key] ?: overrides[p.key] ?: p.defaultValue) }
}

/**
 * Single-pass O(n) non-Turing-complete token expander (max 64 expansions, zero recursion). An unclosed `{` before
 * another `{` is emitted literally so `{foo {date.year}` resolves to `{foo 2026`.
 */
fun resolveCardTokens(
    input: String,
    env: LocalCardEnv,
    params: Map<String, String>,
): String {
    if (!input.contains('{')) return input
    val cal = Calendar.getInstance().apply { timeInMillis = env.nowMs }
    val sb = StringBuilder(input.length + 16)
    var i = 0
    var count = 0
    while (i < input.length) {
        if (input[i] == '{' && count < CARD_MAX_TOKENS_PER_CARD) {
            val limit = minOf(input.length - 1, i + 64)
            var end = -1
            var nestedOpen = false
            for (j in (i + 1)..limit) {
                val ch = input[j]
                if (ch == '{') {
                    nestedOpen = true
                    break
                }
                if (ch == '}') {
                    end = j
                    break
                }
            }
            if (!nestedOpen && end > i + 1) {
                val expr = input.substring(i + 1, end).trim()
                val resolved = evalToken(expr, cal, env, params)
                sb.append(resolved)
                count++
                i = end + 1
                continue
            }
        }
        sb.append(input[i])
        i++
    }
    return sb.toString()
}

private fun format24h(cal: Calendar): String =
    String.format(Locale.US, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))

private fun format12h(cal: Calendar): String {
    val h = cal.get(Calendar.HOUR).let { if (it == 0) 12 else it }
    return String.format(Locale.US, "%d:%02d", h, cal.get(Calendar.MINUTE))
}

private fun formatAmPm(cal: Calendar): String = if (cal.get(Calendar.AM_PM) == Calendar.AM) "AM" else "PM"

private fun evalToken(
    expr: String,
    cal: Calendar,
    env: LocalCardEnv,
    params: Map<String, String>,
): String {
    if (expr.startsWith("param.")) {
        val key = expr.removePrefix("param.")
        val raw = params[key] ?: params[sanitizeCardId(key)].orEmpty()
        // Allow one level of built-in date/year tokens inside param defaults (e.g. "Q{date.quarter}").
        return if (raw.contains('{') && !raw.contains("{param.")) resolveCardTokens(raw, env, emptyMap()) else raw
    }
    val year = cal.get(Calendar.YEAR)
    val dayOfYear = cal.get(Calendar.DAY_OF_YEAR)
    val daysInYear = cal.getActualMaximum(Calendar.DAY_OF_YEAR).coerceAtLeast(365)
    val monthIdx = cal.get(Calendar.MONTH)
    val dayOfMonth = cal.get(Calendar.DAY_OF_MONTH)
    val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH).coerceAtLeast(28)
    val hour24 = cal.get(Calendar.HOUR_OF_DAY)
    val minute = cal.get(Calendar.MINUTE)
    val minsToday = hour24 * 60 + minute
    val dayFraction = minsToday / 1440.0
    val exactYearPct = (((dayOfYear - 1 + dayFraction) / daysInYear) * 100.0).coerceIn(0.0, 100.0)
    val use24h = params["use24h"]?.lowercase(Locale.US) != "false"
    val useF = params["fahrenheit"]?.lowercase(Locale.US) == "true"

    val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
    // Monday-first index (0 = Mon .. 6 = Sun) for consistent week progress and week.days dots.
    val monIdx = (dayOfWeek + 5) % 7
    val exactWeekPct = (((monIdx + dayFraction) / 7.0) * 100.0).coerceIn(0.0, 100.0)

    return when {
        expr == "date.year" -> year.toString()
        expr == "date.quarter" -> ((monthIdx / 3) + 1).toString()
        expr == "date.month" -> (monthIdx + 1).toString()
        expr == "date.month_short" -> MONTH_SHORTS.getOrElse(monthIdx) { "JAN" }
        expr == "date.month_name" -> MONTH_FULL_NAMES.getOrElse(monthIdx) { "January" }
        expr == "date.day" -> dayOfMonth.toString()
        expr == "date.weekday_short" -> WEEKDAY_SHORTS.getOrElse(dayOfWeek) { "" }
        expr == "date.weekday" -> WEEKDAY_NAMES.getOrElse(dayOfWeek) { "" }
        expr == "date.iso" -> String.format(Locale.US, "%04d-%02d-%02d", year, monthIdx + 1, dayOfMonth)
        expr == "date.week" -> cal.get(Calendar.WEEK_OF_YEAR).toString()
        expr == "date.weeks_in_year" -> cal.getActualMaximum(Calendar.WEEK_OF_YEAR).coerceAtLeast(52).toString()
        expr == "time.hour24" -> hour24.toString()
        expr == "time.minute" -> minute.toString()
        expr == "time.24h" -> format24h(cal)
        expr == "time.12h" -> format12h(cal)
        expr == "time.ampm" -> formatAmPm(cal)
        expr == "time.greeting" ->
            when (hour24) {
                in 5..11 -> "Good morning"
                in 12..16 -> "Good afternoon"
                in 17..21 -> "Good evening"
                else -> "Good night"
            }
        expr == "time.symbol" -> if (hour24 in 6..18) "sun" else "moon"
        expr == "year.day" -> dayOfYear.toString()
        expr == "year.days" -> daysInYear.toString()
        expr == "year.days_left" -> (daysInYear - dayOfYear).coerceAtLeast(0).toString()
        expr == "year.pct" -> exactYearPct.roundToInt().coerceIn(0, 100).toString()
        expr == "year.pct1" -> String.format(Locale.US, "%.1f", exactYearPct)
        expr == "week.pct" -> exactWeekPct.roundToInt().coerceIn(0, 100).toString()
        expr == "month.pct" ->
            (((dayOfMonth - 1 + dayFraction) / daysInMonth) * 100.0).roundToInt().coerceIn(0, 100).toString()
        expr == "month.days_left" -> (daysInMonth - dayOfMonth).coerceAtLeast(0).toString()
        expr == "day.pct" -> (dayFraction * 100.0).roundToInt().coerceIn(0, 100).toString()
        expr == "day.hours_left" -> (23 - hour24).coerceAtLeast(0).toString()
        expr == "battery.pct" -> env.batteryPct.toString()
        expr == "battery.charging_bolt" -> if (env.batteryCharging) "⚡ " else ""
        expr == "battery.state" ->
            when {
                env.batteryFull -> "FULL"
                env.batteryCharging -> "CHARGING"
                env.batteryPct <= 20 -> "LOW"
                else -> "HEALTHY"
            }
        expr == "battery.state_label" ->
            when {
                env.batteryFull -> "Full"
                env.batteryCharging -> "Charging"
                else -> "On battery"
            }
        expr == "battery.tone" ->
            when {
                env.batteryPct <= 20 && !env.batteryCharging -> "warn"
                env.batteryCharging || env.batteryFull -> "ok"
                else -> "accent"
            }
        expr == "battery.temp_c" -> String.format(Locale.US, "%.1f°C", env.batteryTempC)
        expr == "battery.temp_f" -> String.format(Locale.US, "%.1f°F", env.batteryTempC * 9f / 5f + 32f)
        expr == "battery.temp" ->
            if (useF) String.format(Locale.US, "%.1f°F", env.batteryTempC * 9f / 5f + 32f)
            else String.format(Locale.US, "%.1f°C", env.batteryTempC)
        expr == "battery.volts" -> String.format(Locale.US, "%.2f", env.batteryVolts)
        expr == "ram.pct" -> env.ramPct.toString()
        expr == "ram.used_gb" -> String.format(Locale.US, "%.1f", env.ramUsedGb)
        expr == "ram.total_gb" -> String.format(Locale.US, "%.1f", env.ramTotalGb)
        expr == "ram.free_gb" -> String.format(Locale.US, "%.1f", (env.ramTotalGb - env.ramUsedGb).coerceAtLeast(0f))
        expr == "storage.pct" -> env.storagePct.toString()
        expr == "storage.free_gb" -> String.format(Locale.US, "%.1f", env.storageFreeGb)
        expr == "storage.total_gb" -> String.format(Locale.US, "%.0f", env.storageTotalGb)
        expr == "device.uptime" -> env.uptimeShort
        expr == "device.model" -> env.deviceModel
        expr == "device.android" -> env.androidRelease
        expr == "alarm.set" -> (env.nextAlarmMs > env.nowMs).toString()
        expr == "alarm.time" -> evalTimeAt(env.nextAlarmMs, env.nowMs, use24h)
        expr == "alarm.day" ->
            if (env.nextAlarmMs > env.nowMs) {
                val aCal = Calendar.getInstance().apply { timeInMillis = env.nextAlarmMs }
                WEEKDAY_SHORTS.getOrElse(aCal.get(Calendar.DAY_OF_WEEK)) { "" }
            } else ""
        expr == "alarm.in" ->
            if (env.nextAlarmMs > env.nowMs) formatRelativeDuration(env.nextAlarmMs - env.nowMs) else ""
        expr == "next_event.has" -> env.nextEventTitle.isNotEmpty().toString()
        expr == "next_event.title" -> env.nextEventTitle
        expr == "next_event.time" ->
            if (env.nextEventTitle.isNotEmpty() && env.nextEventBeginMs > 0L)
                evalTimeAt(env.nextEventBeginMs, 0L, use24h)
            else ""
        expr == "next_event.in" ->
            if (env.nextEventTitle.isNotEmpty() && env.nextEventBeginMs > 0L) {
                val delta = env.nextEventBeginMs - env.nowMs
                if (delta <= 60_000L) "Now" else "in ${formatRelativeDuration(delta)}"
            } else ""
        expr == "events.today_count" -> env.eventsTodayCount.coerceAtLeast(0).toString()
        expr == "media.playing" -> env.mediaPlaying.toString()
        expr == "media.title" -> env.mediaTitle
        expr == "media.artist" -> env.mediaArtist
        expr == "media.state" ->
            when {
                env.mediaTitle.isEmpty() && !env.mediaPlaying -> ""
                env.mediaPlaying -> "PLAYING"
                else -> "PAUSED"
            }
        expr == "notif.count" -> env.notifCount.coerceAtLeast(0).toString()
        expr.startsWith("tz.") -> evalTzToken(expr.removePrefix("tz."), env.nowMs, use24h, params)
        expr.startsWith("countdown.") ->
            evalCountdownToken(expr.removePrefix("countdown."), env.nowMs, daysInYear, params)
        expr.startsWith("since.") -> evalSinceToken(expr.removePrefix("since."), env.nowMs, params)
        expr.startsWith("counter.") -> evalCounterToken(expr.removePrefix("counter."), env, params)
        expr.startsWith("timer.") -> evalTimerToken(expr.removePrefix("timer."), env)
        else -> ""
    }
}

private fun evalTimeAt(targetMs: Long, minMs: Long, use24h: Boolean): String {
    if (targetMs <= minMs) return ""
    val tCal = Calendar.getInstance().apply { timeInMillis = targetMs }
    return if (use24h) format24h(tCal) else "${format12h(tCal)} ${formatAmPm(tCal)}"
}

private fun formatRelativeDuration(deltaMs: Long): String {
    val totalMin = ((deltaMs + 59_999L) / 60_000L).coerceAtLeast(1L)
    val days = totalMin / 1440L
    val hours = (totalMin % 1440L) / 60L
    val mins = totalMin % 60L
    return when {
        days > 0 -> "${days}d ${hours}h"
        hours > 0 && mins > 0 -> "${hours}h ${mins}m"
        hours > 0 -> "${hours}h"
        else -> "${mins}m"
    }
}

private fun JSONObject.optNonNullString(key: String): String = if (has(key) && !isNull(key)) optString(key, "") else ""

private fun evalTzToken(rest: String, nowMs: Long, use24h: Boolean, params: Map<String, String>): String {
    val lastDot = rest.lastIndexOf('.')
    if (lastDot <= 0) return ""
    val zoneRaw = rest.substring(0, lastDot).trim()
    val field = rest.substring(lastDot + 1).trim().lowercase(Locale.US)
    val zoneSpec =
        if (zoneRaw.startsWith("@")) {
            val pk = zoneRaw.removePrefix("@")
            params[pk] ?: params[sanitizeCardId(pk)].orEmpty()
        } else zoneRaw
    val preset = TZ_BY_CODE[zoneSpec.uppercase(Locale.US)] ?: TZ_BY_ID[zoneSpec]
    val tz = TimeZone.getTimeZone(preset?.tzId ?: zoneSpec.ifEmpty { "UTC" })
    val zCal = Calendar.getInstance(tz).apply { timeInMillis = nowMs }
    val hour = zCal.get(Calendar.HOUR_OF_DAY)
    return when (field) {
        "code" -> preset?.code ?: tz.id.substringAfterLast('/').take(3).uppercase(Locale.US)
        "24h" -> format24h(zCal)
        "12h" -> "${format12h(zCal)} ${formatAmPm(zCal)}"
        "time" -> if (use24h) format24h(zCal) else format12h(zCal)
        "symbol" -> if (hour in 6..18) "sun" else "moon"
        "offset" -> {
            val hrs = tz.getOffset(nowMs) / 3_600_000f
            if (hrs % 1f == 0f) String.format(Locale.US, "UTC%+.0f", hrs) else String.format(Locale.US, "UTC%+.1f", hrs)
        }
        else -> ""
    }
}

private fun evalCountdownToken(rest: String, nowMs: Long, daysInYear: Int, params: Map<String, String>): String {
    val lastDot = rest.lastIndexOf('.')
    if (lastDot <= 0) return ""
    val dateRaw = rest.substring(0, lastDot).trim()
    val field = rest.substring(lastDot + 1).trim().lowercase(Locale.US)
    val dateStr =
        if (dateRaw.startsWith("@")) {
            val pk = dateRaw.removePrefix("@")
            params[pk] ?: params[sanitizeCardId(pk)].orEmpty()
        } else dateRaw
    val parts = dateStr.split('-')
    if (parts.size != 3) return ""
    val y = parts[0].toIntOrNull() ?: return ""
    val m = (parts[1].toIntOrNull() ?: return "") - 1
    val d = parts[2].toIntOrNull() ?: return ""
    val target =
        Calendar.getInstance().apply {
            set(y, m, d, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
    val remMs = (target.timeInMillis - nowMs).coerceAtLeast(0L)
    val days = ceil(remMs / 86_400_000.0).toInt().coerceAtLeast(0)
    return when (field) {
        "days" -> days.toString()
        "pct" -> (100 - (days * 100 / daysInYear.coerceAtLeast(1))).coerceIn(0, 100).toString()
        "date" ->
            "${MONTH_NAMES.getOrElse(target.get(Calendar.MONTH)) { "Jan" }} ${target.get(Calendar.DAY_OF_MONTH)}, ${target.get(Calendar.YEAR)}"
        "epoch_ms" -> target.timeInMillis.toString()
        else -> ""
    }
}

private fun evalSinceToken(rest: String, nowMs: Long, params: Map<String, String>): String {
    val lastDot = rest.lastIndexOf('.')
    if (lastDot <= 0) return ""
    val dateRaw = rest.substring(0, lastDot).trim()
    val field = rest.substring(lastDot + 1).trim().lowercase(Locale.US)
    val dateStr =
        if (dateRaw.startsWith("@")) {
            val pk = dateRaw.removePrefix("@")
            params[pk] ?: params[sanitizeCardId(pk)].orEmpty()
        } else dateRaw
    val parts = dateStr.split('-')
    if (parts.size != 3) return ""
    val y = parts[0].toIntOrNull() ?: return ""
    val m = (parts[1].toIntOrNull() ?: return "") - 1
    val d = parts[2].toIntOrNull() ?: return ""
    val start =
        Calendar.getInstance().apply {
            set(y, m, d, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
    val elapsedMs = (nowMs - start.timeInMillis).coerceAtLeast(0L)
    val days = (elapsedMs / 86_400_000L).toInt()
    return when (field) {
        "days" -> days.toString()
        "weeks" -> (days / 7).toString()
        "date" ->
            "${MONTH_NAMES.getOrElse(start.get(Calendar.MONTH)) { "Jan" }} ${start.get(Calendar.DAY_OF_MONTH)}, ${start.get(Calendar.YEAR)}"
        else -> ""
    }
}

private fun evalCounterToken(rest: String, env: LocalCardEnv, params: Map<String, String>): String {
    val lastDot = rest.lastIndexOf('.')
    if (lastDot <= 0) return ""
    val key = sanitizeCardId(rest.substring(0, lastDot))
    val fieldRaw = rest.substring(lastDot + 1).trim()
    val field = fieldRaw.lowercase(Locale.US)
    val value = env.counters[key] ?: 0
    return when {
        field == "value" -> value.toString()
        field == "streak" -> (env.counterStreaks[key] ?: 0).coerceAtLeast(0).toString()
        field.startsWith("pct:") -> {
            val goalSpec = fieldRaw.substringAfter(':').trim()
            val goalStr =
                if (goalSpec.startsWith("@")) {
                    val pk = goalSpec.removePrefix("@")
                    params[pk] ?: params[sanitizeCardId(pk)].orEmpty()
                } else goalSpec
            val goal = goalStr.toIntOrNull()?.takeIf { it > 0 } ?: return "0"
            ((value * 100.0) / goal).roundToInt().coerceIn(0, 100).toString()
        }
        else -> ""
    }
}

private fun evalTimerToken(rest: String, env: LocalCardEnv): String {
    val lastDot = rest.lastIndexOf('.')
    if (lastDot <= 0) return ""
    val key = sanitizeCardId(rest.substring(0, lastDot))
    val field = rest.substring(lastDot + 1).trim().lowercase(Locale.US)
    val t = env.timers[key]
    val active = t != null && t.running && t.targetMs > env.nowMs
    val remMs =
        when {
            active -> (t!!.targetMs - env.nowMs).coerceAtLeast(0L)
            t != null && !t.running && t.remainingMs > 0L -> t.remainingMs
            else -> 0L
        }
    return when (field) {
        "target_ms" -> if (active) t!!.targetMs.toString() else "0"
        "running" -> active.toString()
        "state" ->
            when {
                active -> "RUNNING"
                t != null && !t.running && t.remainingMs > 0L -> "PAUSED"
                else -> "IDLE"
            }
        "remaining" -> {
            if (remMs <= 0L) "00:00"
            else {
                val totalSec = (remMs + 999L) / 1000L
                val hrs = totalSec / 3600L
                val mins = (totalSec % 3600L) / 60L
                val secs = totalSec % 60L
                if (hrs > 0L) String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
                else String.format(Locale.US, "%02d:%02d", mins, secs)
            }
        }
        else -> ""
    }
}

/** Evaluates a pure JSON DSL [CardTemplate] into a standard [CardPayload] rendered natively by Vulcan's blocks. */
fun evaluateDslCard(
    template: CardTemplate,
    env: LocalCardEnv,
    overrides: Map<String, String> = emptyMap(),
): CardPayload? {
    val root = runCatching { JSONObject(template.rawSource) }.getOrNull() ?: return null
    val params = effectiveCardParams(template, overrides)
    val cal = Calendar.getInstance().apply { timeInMillis = env.nowMs }
    val rawBlocks = root.optJSONArray("blocks") ?: return null
    val outBlocks = JSONArray()
    for (i in 0 until minOf(rawBlocks.length(), EXT_MAX_BLOCKS)) {
        val src = rawBlocks.optJSONObject(i) ?: continue
        val whenExpr = src.optNonNullString("when").trim()
        if (whenExpr.isNotEmpty()) {
            val evaluated = resolveCardTokens(whenExpr, env, params).trim().lowercase(Locale.US)
            if (evaluated.isEmpty() || evaluated == "false" || evaluated == "0") continue
        }
        val b = JSONObject()
        val type = src.optNonNullString("type").trim().lowercase(Locale.US)
        b.put("type", type)
        when (type) {
            "hero" -> {
                for (k in listOf("label", "value", "detail", "badge", "tone", "symbol")) {
                    val v = src.optNonNullString(k)
                    if (v.isNotEmpty()) b.put(k, resolveCardTokens(v, env, params))
                }
                if (src.has("progress") && !src.isNull("progress")) {
                    val p = resolveCardTokens(src.opt("progress")?.toString().orEmpty(), env, params).toIntOrNull()
                    if (p != null) b.put("progress", p.coerceIn(0, 100))
                }
                if (src.has("chronometerTargetMs") && !src.isNull("chronometerTargetMs")) {
                    val targetMs =
                        resolveCardTokens(src.opt("chronometerTargetMs")?.toString().orEmpty(), env, params)
                            .toLongOrNull()
                    if (targetMs != null && targetMs > 0L) b.put("chronometerTargetMs", targetMs)
                }
                if (src.has("countDown") && !src.isNull("countDown")) {
                    val cd =
                        resolveCardTokens(src.opt("countDown")?.toString().orEmpty(), env, params)
                            .trim()
                            .lowercase(Locale.US)
                    b.put("countDown", cd != "false" && cd != "0" && cd.isNotEmpty())
                }
            }
            "ring" -> {
                val v = resolveCardTokens(src.opt("value")?.toString().orEmpty(), env, params).toIntOrNull() ?: 0
                b.put("value", v.coerceIn(0, 100))
                for (k in listOf("label", "text", "subtext", "tone")) {
                    val s = src.optNonNullString(k)
                    if (s.isNotEmpty()) b.put(k, resolveCardTokens(s, env, params))
                }
            }
            "clock" -> {
                val h = resolveCardTokens(src.opt("hour")?.toString().orEmpty(), env, params).toIntOrNull() ?: 0
                val m = resolveCardTokens(src.opt("minute")?.toString().orEmpty(), env, params).toIntOrNull() ?: 0
                b.put("hour", h.mod(24))
                b.put("minute", m.mod(60))
                val lbl = src.optNonNullString("label")
                if (lbl.isNotEmpty()) b.put("label", resolveCardTokens(lbl, env, params))
                if (src.has("day") && !src.isNull("day")) {
                    val d = resolveCardTokens(src.opt("day")?.toString().orEmpty(), env, params).toIntOrNull() ?: 0
                    b.put("day", d.coerceIn(0, 31))
                }
                if (src.has("showDate") && !src.isNull("showDate")) {
                    val sd =
                        resolveCardTokens(src.opt("showDate")?.toString().orEmpty(), env, params)
                            .trim()
                            .lowercase(Locale.US)
                    b.put("showDate", sd != "false" && sd != "0" && sd.isNotEmpty())
                }
            }
            "columns" -> {
                val items = JSONArray()
                src.optJSONArray("items")?.let { arr ->
                    for (j in 0 until minOf(arr.length(), EXT_MAX_COLUMNS)) {
                        val c = arr.optJSONObject(j) ?: continue
                        val oc = JSONObject()
                        for (k in listOf("label", "value", "symbol")) {
                            val s = c.optNonNullString(k)
                            if (s.isNotEmpty()) oc.put(k, resolveCardTokens(s, env, params))
                        }
                        items.put(oc)
                    }
                }
                b.put("items", items)
            }
            "dots" -> {
                val source = src.optNonNullString("source").trim().lowercase(Locale.US)
                val vals = JSONArray()
                when {
                    source == "year.months" -> {
                        val mIdx = cal.get(Calendar.MONTH)
                        for (m in 0 until 12) vals.put(if (m < mIdx) 3 else if (m == mIdx) 2 else 0)
                    }
                    source == "week.days" -> {
                        val monIdx = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7
                        for (dIdx in 0 until 7) vals.put(if (dIdx < monIdx) 3 else if (dIdx == monIdx) 2 else 0)
                    }
                    source.startsWith("counter.") && source.endsWith(".week") -> {
                        val key = sanitizeCardId(source.removePrefix("counter.").removeSuffix(".week"))
                        val week = env.counterWeeks[key] ?: List(7) { 0 }
                        for (v in week.take(7)) vals.put(v.coerceIn(0, 3))
                    }
                    else -> {
                        src.optJSONArray("values")?.let { arr ->
                            for (j in 0 until minOf(arr.length(), EXT_MAX_DOTS)) {
                                val raw = arr.opt(j)
                                vals.put(
                                    when (raw) {
                                        is Boolean -> if (raw) 1 else 0
                                        is Number -> raw.toInt()
                                        else -> arr.optInt(j, 0)
                                    },
                                )
                            }
                        }
                    }
                }
                b.put("values", vals)
                src.optJSONArray("labels")?.let { b.put("labels", it) }
                val alt = src.optNonNullString("altText")
                if (alt.isNotEmpty()) b.put("altText", resolveCardTokens(alt, env, params))
            }
            "sparkline" -> {
                val source = src.optNonNullString("source").trim().lowercase(Locale.US)
                val vals = JSONArray()
                when (source) {
                    "ram.history" -> for (v in env.ramHistory) vals.put(v)
                    "battery.history" -> for (v in env.batteryHistory) vals.put(v)
                    else -> {
                        src.optJSONArray("values")?.let { arr ->
                            for (j in 0 until minOf(arr.length(), EXT_MAX_SPARKLINE_POINTS)) {
                                vals.put(arr.optDouble(j, 0.0))
                            }
                        }
                    }
                }
                b.put("values", vals)
                for (k in listOf("style", "minLabel", "maxLabel", "altText")) {
                    val s = src.optNonNullString(k)
                    if (s.isNotEmpty()) b.put(k, resolveCardTokens(s, env, params))
                }
            }
            "rows" -> {
                val items = JSONArray()
                src.optJSONArray("items")?.let { arr ->
                    for (j in 0 until minOf(arr.length(), EXT_MAX_ROWS)) {
                        val r = arr.optJSONObject(j) ?: continue
                        val orow = JSONObject()
                        for (k in listOf("title", "subtitle", "value", "symbol", "copyText")) {
                            val s = r.optNonNullString(k)
                            if (s.isNotEmpty()) orow.put(k, resolveCardTokens(s, env, params))
                        }
                        // Require allow-listed action prefix BEFORE token expansion so tokens cannot smuggle actions
                        // past cardDeclaredActions().
                        val rawAct = sanitizeCardAction(r.optNonNullString("actionId"))
                        if (rawAct.isNotEmpty()) {
                            val resolvedAct = sanitizeCardAction(resolveCardTokens(rawAct, env, params))
                            if (resolvedAct.isNotEmpty()) orow.put("actionId", resolvedAct)
                        }
                        if (r.optBoolean("inline", false)) orow.put("inline", true)
                        if (r.has("lines") && !r.isNull("lines")) {
                            orow.put("lines", r.optInt("lines", 1).coerceIn(1, 2))
                        }
                        if (r.has("progress") && !r.isNull("progress")) {
                            resolveCardTokens(r.opt("progress")?.toString().orEmpty(), env, params).toIntOrNull()?.let {
                                orow.put("progress", it.coerceIn(0, 100))
                            }
                        }
                        items.put(orow)
                    }
                }
                b.put("items", items)
            }
            "chips" -> {
                val items = JSONArray()
                src.optJSONArray("items")?.let { arr ->
                    for (j in 0 until minOf(arr.length(), EXT_MAX_CHIPS)) {
                        val c = arr.optJSONObject(j) ?: continue
                        val oc = JSONObject()
                        for (k in listOf("label", "symbol", "copyText")) {
                            val s = c.optNonNullString(k)
                            if (s.isNotEmpty()) oc.put(k, resolveCardTokens(s, env, params))
                        }
                        val rawAct = sanitizeCardAction(c.optNonNullString("actionId"))
                        if (rawAct.isNotEmpty()) {
                            val resolvedAct = sanitizeCardAction(resolveCardTokens(rawAct, env, params))
                            if (resolvedAct.isNotEmpty()) oc.put("actionId", resolvedAct)
                        }
                        if (c.optBoolean("inline", false)) oc.put("inline", true)
                        items.put(oc)
                    }
                }
                b.put("items", items)
            }
        }
        outBlocks.put(b)
    }
    val cardJson =
        JSONObject()
            .put("title", resolveCardTokens(root.optNonNullString("name").ifEmpty { template.name }, env, params))
            .put("blocks", outBlocks)
            .apply {
                val sub = root.optNonNullString("subtitle")
                if (sub.isNotEmpty()) put("subtitle", resolveCardTokens(sub, env, params))
                val footer = root.optNonNullString("footer")
                if (footer.isNotEmpty()) put("footer", resolveCardTokens(footer, env, params))
                root.optJSONObject("colors")?.let { cObj ->
                    val resolved = JSONObject()
                    for (k in listOf("bg", "text", "accent")) {
                        val raw = cObj.optNonNullString(k)
                        if (raw.isNotEmpty()) resolved.put(k, resolveCardTokens(raw, env, params))
                    }
                    if (resolved.length() > 0) put("colors", resolved)
                }
            }
    return (decodeCardJson(cardJson.toString(), template.name, env.nowMs) as? DecodeResult.Ok)?.value
}

/** Four curated built-in native starter cards (0 WebViews, 0 APKs, 0 network). */
val BUILTIN_CARDS: List<CardTemplate> by lazy {
    listOf(
            BUILTIN_BATTERY_RING_DSL,
            BUILTIN_ANALOG_CLOCK_DSL,
            BUILTIN_YEAR_PROGRESS_DSL,
            BUILTIN_WORLD_CLOCKS_DSL,
        )
        .mapNotNull { (parseCardTemplate(it, builtIn = true) as? DecodeResult.Ok)?.value }
}

private const val BUILTIN_BATTERY_RING_DSL =
    """{
  "v": 1,
  "id": "battery-ring",
  "name": "Battery Ring",
  "size": "2x2",
  "refresh": "battery",
  "params": {
    "label": { "type": "text", "label": "Label", "default": "POWER" },
    "fahrenheit": { "type": "toggle", "label": "Temperature in °F", "default": false }
  },
  "blocks": [
    {
      "type": "ring",
      "value": "{battery.pct}",
      "label": "{param.label}",
      "text": "{battery.pct}%",
      "subtext": "{battery.charging_bolt}{battery.temp}",
      "tone": "{battery.tone}"
    }
  ]
}"""

private const val BUILTIN_ANALOG_CLOCK_DSL =
    """{
  "v": 1,
  "id": "analog-clock",
  "name": "Braun Clock",
  "size": "2x2",
  "refresh": "minute",
  "params": {
    "brand": { "type": "text", "label": "Dial label", "default": "VULCAN" },
    "showDate": { "type": "toggle", "label": "Show date window", "default": true }
  },
  "blocks": [
    {
      "type": "clock",
      "hour": "{time.hour24}",
      "minute": "{time.minute}",
      "label": "{param.brand}",
      "day": "{date.day}",
      "showDate": "{param.showDate}"
    }
  ]
}"""

private const val BUILTIN_YEAR_PROGRESS_DSL =
    """{
  "v": 1,
  "id": "year-progress",
  "name": "Year Progress",
  "size": "5x2",
  "refresh": "minute",
  "params": {
    "badge": { "type": "text", "label": "Badge", "default": "Q{date.quarter} · {date.month_short}" },
    "showSubStats": { "type": "toggle", "label": "Show week / month / today", "default": true }
  },
  "blocks": [
    {
      "type": "hero",
      "label": "{date.year} PROGRESS",
      "value": "{year.pct1}%",
      "detail": "Day {year.day} of {year.days} · {year.days_left} days left",
      "badge": "{param.badge}",
      "tone": "accent",
      "progress": "{year.pct}"
    },
    {
      "type": "dots",
      "source": "year.months",
      "labels": ["J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D"],
      "altText": "Month {date.month} of 12"
    },
    {
      "type": "columns",
      "when": "{param.showSubStats}",
      "items": [
        { "label": "WEEK", "value": "{date.week}/{date.weeks_in_year}" },
        { "label": "MONTH", "value": "{month.pct}%" },
        { "label": "TODAY", "value": "{day.pct}%" }
      ]
    }
  ]
}"""

private const val BUILTIN_WORLD_CLOCKS_DSL =
    """{
  "v": 1,
  "id": "world-clocks",
  "name": "World Clocks",
  "size": "5x1",
  "refresh": "minute",
  "params": {
    "c1": { "type": "tz", "label": "City 1", "default": "Asia/Kolkata" },
    "c2": { "type": "tz", "label": "City 2", "default": "Asia/Tokyo" },
    "c3": { "type": "tz", "label": "City 3", "default": "Europe/London" },
    "c4": { "type": "tz", "label": "City 4", "default": "America/New_York" },
    "use24h": { "type": "toggle", "label": "24-hour time", "default": true }
  },
  "blocks": [
    {
      "type": "columns",
      "items": [
        { "label": "{tz.@c1.code}", "symbol": "{tz.@c1.symbol}", "value": "{tz.@c1.time}" },
        { "label": "{tz.@c2.code}", "symbol": "{tz.@c2.symbol}", "value": "{tz.@c2.time}" },
        { "label": "{tz.@c3.code}", "symbol": "{tz.@c3.symbol}", "value": "{tz.@c3.time}" },
        { "label": "{tz.@c4.code}", "symbol": "{tz.@c4.symbol}", "value": "{tz.@c4.time}" }
      ]
    }
  ]
}"""
