package dev.vulcanlauncher.model

import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

const val CARD_DATA_KEY = "cards"
const val CARD_PARAMS_KEY = "cardParams"
const val CARD_STATE_KEY = "cardState"

const val CARD_MAX_HTML_BYTES = 32 * 1024
const val CARD_MAX_DSL_BYTES = 8 * 1024
const val CARD_MAX_LINK_BYTES = 24 * 1024
const val CARD_MAX_SAVED = 32
const val CARD_MAX_PARAMS = 8
const val CARD_MAX_TOKENS_PER_CARD = 64
const val CARD_MAX_PLACED_TOTAL = 12

private const val CARD_LINK_PREFIX = "https://vulcanlauncher.dev/design/#c="
private val CARD_LINK_REGEX = Regex("https://vulcanlauncher\\.dev/design/?#c=([A-Za-z0-9_-]+)")
private val META_SCRIPT_REGEX =
    Regex(
        """<script\b[^>]*\bid\s*=\s*["']vulcan["'][^>]*>([\s\S]*?)</script>""",
        setOf(RegexOption.IGNORE_CASE),
    )

enum class CardKind {
    /** Offline HTML/CSS/SVG/JS rendered via offscreen Snapshot Mode WebView into a cached bitmap. */
    HTML,
    /** Declarative JSON DSL rendered natively using Vulcan's 6 Appliance Blocks. */
    DSL,
}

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
    val kind: CardKind,
    val defaultW: Int,
    val defaultH: Int,
    val refresh: CardRefresh,
    val params: List<CardParam>,
    val tapAction: String,
    val rawSource: String,
    val builtIn: Boolean = false,
)

/** Local offline snapshot of device/calendar/telemetry values fed into cards (zero INTERNET / zero extra perms). */
data class LocalCardEnv(
    val nowMs: Long = System.currentTimeMillis(),
    val batteryPct: Int = 100,
    val batteryCharging: Boolean = false,
    val batteryFull: Boolean = false,
    val batteryTempC: Float = 25.0f,
    val batteryVolts: Float = 4.20f,
    val ramUsedGb: Float = 2.0f,
    val ramTotalGb: Float = 4.0f,
    val ramPct: Int = 50,
    val ramHistory: List<Float> = listOf(46f, 48f, 51f, 49f, 53f, 52f, 50f, 54f, 51f, 50f),
    val storageFreeGb: Float = 8.0f,
    val storageTotalGb: Float = 16.0f,
    val storagePct: Int = 50,
    val uptimeShort: String = "1h 12m",
    val deviceModel: String = "Android",
    val androidRelease: String = "15",
    val counters: Map<String, Int> = emptyMap(),
)

/** Theme tokens injected into HTML Snapshot cards as CSS custom properties (`--v-*`) and `window.VULCAN.theme`. */
data class CardThemeVars(
    val dark: Boolean,
    val surfaceHex: String,
    val inkHex: String,
    val mutedHex: String,
    val accentHex: String,
    val trackHex: String,
    val floating: Boolean,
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

/** Parses either a single-file `.html` card (with `<script id="vulcan">`) or a `vulcan-card-1` JSON DSL card. */
fun parseCardTemplate(rawInput: String?, builtIn: Boolean = false): DecodeResult<CardTemplate> {
    if (rawInput.isNullOrBlank()) return DecodeResult.Invalid("empty_card")
    val trimmed = rawInput.trim()
    // Allow pasting a #c= share link directly into the parser.
    val linkDecoded = decodeCardLink(trimmed)
    val source = linkDecoded ?: trimmed
    val bytes = source.toByteArray(Charsets.UTF_8).size
    val isJson = source.startsWith("{")
    if (isJson && bytes > CARD_MAX_DSL_BYTES) return DecodeResult.Invalid("dsl_too_large")
    if (!isJson && bytes > CARD_MAX_HTML_BYTES) return DecodeResult.Invalid("html_too_large")

    return if (isJson) parseDslTemplate(source, builtIn) else parseHtmlTemplate(source, builtIn)
}

private fun parseDslTemplate(source: String, builtIn: Boolean): DecodeResult<CardTemplate> {
    val root = runCatching { JSONObject(source) }.getOrNull() ?: return DecodeResult.Invalid("malformed_json")
    if (root.optInt("v", 1) != 1) return DecodeResult.Invalid("unsupported_version")
    val blocks = root.optJSONArray("blocks")
    if (blocks == null || blocks.length() == 0) return DecodeResult.Invalid("missing_blocks")
    val meta = parseCommonMeta(root) ?: return DecodeResult.Invalid("invalid_card_id")
    return DecodeResult.Ok(meta.copy(kind = CardKind.DSL, rawSource = source, builtIn = builtIn))
}

private fun parseHtmlTemplate(source: String, builtIn: Boolean): DecodeResult<CardTemplate> {
    val match = META_SCRIPT_REGEX.find(source) ?: return DecodeResult.Invalid("missing_vulcan_metadata")
    val metaJson = match.groupValues.getOrNull(1)?.trim().orEmpty()
    val root =
        runCatching { JSONObject(metaJson) }.getOrNull() ?: return DecodeResult.Invalid("malformed_metadata_json")
    if (root.optInt("v", 1) != 1) return DecodeResult.Invalid("unsupported_version")
    val meta = parseCommonMeta(root) ?: return DecodeResult.Invalid("invalid_card_id")
    return DecodeResult.Ok(meta.copy(kind = CardKind.HTML, rawSource = source, builtIn = builtIn))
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
        kind = CardKind.DSL,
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

/** Validates an allow-listed local card tap action (`counter:`, `timer:`, `copy:`, `vulcan:`, `app:`). */
fun sanitizeCardAction(raw: String?): String {
    val s = sanitizeText(raw, EXT_MAX_COPY_CHARS)
    if (s.isEmpty()) return ""
    return when {
        s.startsWith("counter:") -> s
        s.startsWith("timer:") -> s
        s.startsWith("copy:") -> s
        s.startsWith("vulcan:") -> s
        s.startsWith("app:") -> s
        else -> ""
    }
}

/** Encodes a card source (`.html` or `.json`) as a portable `#c=` Base64URL link, or null if too large. */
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
    if (bytes.size > CARD_MAX_HTML_BYTES) return null
    return String(bytes, Charsets.UTF_8)
}

/** Resolves effective param values (user overrides falling back to template defaults). */
fun effectiveCardParams(template: CardTemplate, overrides: Map<String, String>): Map<String, String> {
    val norm = overrides.entries.associate { (k, v) -> sanitizeCardId(k) to v }
    return template.params.associate { p -> p.key to (norm[p.key] ?: overrides[p.key] ?: p.defaultValue) }
}

/** Single-pass O(n) non-Turing-complete token expander (max 64 expansions, zero recursion). */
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
            val end = input.indexOf('}', i + 1)
            if (end > i + 1 && end - i <= 64) {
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
    val minsToday = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    val dayFraction = minsToday / 1440.0
    val exactYearPct = (((dayOfYear - 1 + dayFraction) / daysInYear) * 100.0).coerceIn(0.0, 100.0)
    val use24h = params["use24h"]?.lowercase(Locale.US) != "false"
    val useF = params["fahrenheit"]?.lowercase(Locale.US) == "true"

    return when {
        expr == "date.year" -> year.toString()
        expr == "date.quarter" -> ((monthIdx / 3) + 1).toString()
        expr == "date.month" -> (monthIdx + 1).toString()
        expr == "date.month_short" -> SimpleDateFormat("MMM", Locale.US).format(Date(env.nowMs)).uppercase(Locale.US)
        expr == "date.day" -> dayOfMonth.toString()
        expr == "date.weekday_short" -> SimpleDateFormat("EEE", Locale.US).format(Date(env.nowMs)).uppercase(Locale.US)
        expr == "date.week" -> cal.get(Calendar.WEEK_OF_YEAR).toString()
        expr == "date.weeks_in_year" -> cal.getActualMaximum(Calendar.WEEK_OF_YEAR).coerceAtLeast(52).toString()
        expr == "time.24h" -> SimpleDateFormat("HH:mm", Locale.US).format(Date(env.nowMs))
        expr == "time.12h" -> SimpleDateFormat("h:mm", Locale.US).format(Date(env.nowMs))
        expr == "time.ampm" -> SimpleDateFormat("a", Locale.US).format(Date(env.nowMs)).uppercase(Locale.US)
        expr == "year.day" -> dayOfYear.toString()
        expr == "year.days" -> daysInYear.toString()
        expr == "year.days_left" -> (daysInYear - dayOfYear).coerceAtLeast(0).toString()
        expr == "year.pct" -> exactYearPct.roundToInt().coerceIn(0, 100).toString()
        expr == "year.pct1" -> String.format(Locale.US, "%.1f", exactYearPct)
        expr == "month.pct" ->
            (((dayOfMonth - 1 + dayFraction) / daysInMonth) * 100.0).roundToInt().coerceIn(0, 100).toString()
        expr == "day.pct" -> (dayFraction * 100.0).roundToInt().coerceIn(0, 100).toString()
        expr == "battery.pct" -> env.batteryPct.toString()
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
        expr.startsWith("tz.") -> evalTzToken(expr.removePrefix("tz."), env.nowMs, use24h, params)
        expr.startsWith("countdown.") ->
            evalCountdownToken(expr.removePrefix("countdown."), env.nowMs, daysInYear, params)
        expr.startsWith("counter.") -> evalCounterToken(expr.removePrefix("counter."), env.counters)
        else -> ""
    }
}

private fun evalTzToken(rest: String, nowMs: Long, use24h: Boolean, params: Map<String, String>): String {
    val lastDot = rest.lastIndexOf('.')
    if (lastDot <= 0) return ""
    val zoneRaw = rest.substring(0, lastDot).trim()
    val field = rest.substring(lastDot + 1).trim().lowercase(Locale.US)
    val zoneSpec = if (zoneRaw.startsWith("@")) params[zoneRaw.removePrefix("@")].orEmpty() else zoneRaw
    val preset = TZ_BY_CODE[zoneSpec.uppercase(Locale.US)] ?: TZ_BY_ID[zoneSpec]
    val tz = TimeZone.getTimeZone(preset?.tzId ?: zoneSpec.ifEmpty { "UTC" })
    val zCal = Calendar.getInstance(tz).apply { timeInMillis = nowMs }
    val hour = zCal.get(Calendar.HOUR_OF_DAY)
    return when (field) {
        "code" -> preset?.code ?: tz.id.substringAfterLast('/').take(3).uppercase(Locale.US)
        "24h" -> SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = tz }.format(Date(nowMs))
        "12h" -> SimpleDateFormat("h:mm a", Locale.US).apply { timeZone = tz }.format(Date(nowMs))
        "time" ->
            SimpleDateFormat(if (use24h) "HH:mm" else "h:mm", Locale.US).apply { timeZone = tz }.format(Date(nowMs))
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
    val dateStr = if (dateRaw.startsWith("@")) params[dateRaw.removePrefix("@")].orEmpty() else dateRaw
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
        "date" -> SimpleDateFormat("MMM d, yyyy", Locale.US).format(target.time)
        "epoch_ms" -> target.timeInMillis.toString()
        else -> ""
    }
}

private fun evalCounterToken(rest: String, counters: Map<String, Int>): String {
    val lastDot = rest.lastIndexOf('.')
    if (lastDot <= 0) return ""
    val key = sanitizeCardId(rest.substring(0, lastDot))
    val field = rest.substring(lastDot + 1).trim().lowercase(Locale.US)
    val value = counters[key] ?: 0
    return when (field) {
        "value" -> value.toString()
        else -> ""
    }
}

/** Evaluates a `CardKind.DSL` template into a standard [CardPayload] rendered by Vulcan's 6 Appliance Blocks. */
fun evaluateDslCard(
    template: CardTemplate,
    env: LocalCardEnv,
    overrides: Map<String, String> = emptyMap(),
): CardPayload? {
    if (template.kind != CardKind.DSL) return null
    val root = runCatching { JSONObject(template.rawSource) }.getOrNull() ?: return null
    val params = effectiveCardParams(template, overrides)
    val cal = Calendar.getInstance().apply { timeInMillis = env.nowMs }
    val rawBlocks = root.optJSONArray("blocks") ?: return null
    val outBlocks = JSONArray()
    for (i in 0 until minOf(rawBlocks.length(), EXT_MAX_BLOCKS)) {
        val src = rawBlocks.optJSONObject(i) ?: continue
        val whenExpr = src.optString("when").trim()
        if (whenExpr.isNotEmpty()) {
            val evaluated = resolveCardTokens(whenExpr, env, params).trim().lowercase(Locale.US)
            if (evaluated.isEmpty() || evaluated == "false" || evaluated == "0") continue
        }
        val b = JSONObject()
        val type = src.optString("type").trim().lowercase(Locale.US)
        b.put("type", type)
        when (type) {
            "hero" -> {
                for (k in listOf("label", "value", "detail", "badge", "tone", "symbol")) {
                    if (src.has(k)) b.put(k, resolveCardTokens(src.optString(k), env, params))
                }
                if (src.has("progress")) {
                    val p = resolveCardTokens(src.opt("progress")?.toString().orEmpty(), env, params).toIntOrNull()
                    if (p != null) b.put("progress", p.coerceIn(0, 100))
                }
            }
            "columns" -> {
                val items = JSONArray()
                src.optJSONArray("items")?.let { arr ->
                    for (j in 0 until minOf(arr.length(), EXT_MAX_COLUMNS)) {
                        val c = arr.optJSONObject(j) ?: continue
                        val oc = JSONObject()
                        for (k in listOf("label", "value", "symbol")) {
                            if (c.has(k)) oc.put(k, resolveCardTokens(c.optString(k), env, params))
                        }
                        items.put(oc)
                    }
                }
                b.put("items", items)
            }
            "dots" -> {
                val source = src.optString("source").trim().lowercase(Locale.US)
                val vals = JSONArray()
                if (source == "year.months") {
                    val mIdx = cal.get(Calendar.MONTH)
                    for (m in 0 until 12) vals.put(if (m < mIdx) 3 else if (m == mIdx) 2 else 0)
                } else {
                    src.optJSONArray("values")?.let { arr ->
                        for (j in 0 until minOf(arr.length(), EXT_MAX_DOTS)) vals.put(arr.optInt(j, 0))
                    }
                }
                b.put("values", vals)
                src.optJSONArray("labels")?.let { b.put("labels", it) }
                if (src.has("altText")) b.put("altText", resolveCardTokens(src.optString("altText"), env, params))
            }
            "sparkline" -> {
                val source = src.optString("source").trim().lowercase(Locale.US)
                val vals = JSONArray()
                if (source == "ram.history") {
                    for (v in env.ramHistory) vals.put(v)
                } else {
                    src.optJSONArray("values")?.let { arr ->
                        for (j in 0 until minOf(arr.length(), EXT_MAX_SPARKLINE_POINTS)) vals.put(arr.optDouble(j, 0.0))
                    }
                }
                b.put("values", vals)
                for (k in listOf("style", "minLabel", "maxLabel", "altText")) {
                    if (src.has(k)) b.put(k, resolveCardTokens(src.optString(k), env, params))
                }
            }
            "rows" -> {
                val items = JSONArray()
                src.optJSONArray("items")?.let { arr ->
                    for (j in 0 until minOf(arr.length(), EXT_MAX_ROWS)) {
                        val r = arr.optJSONObject(j) ?: continue
                        val orow = JSONObject()
                        for (k in listOf("title", "subtitle", "value", "symbol", "copyText", "actionId")) {
                            if (r.has(k)) orow.put(k, resolveCardTokens(r.optString(k), env, params))
                        }
                        if (r.has("progress")) {
                            resolveCardTokens(r.opt("progress").toString(), env, params).toIntOrNull()?.let {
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
                        for (k in listOf("label", "copyText", "actionId")) {
                            if (c.has(k)) oc.put(k, resolveCardTokens(c.optString(k), env, params))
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
            .put("title", resolveCardTokens(root.optString("name", template.name), env, params))
            .put("blocks", outBlocks)
            .apply {
                if (root.has("footer")) put("footer", resolveCardTokens(root.optString("footer"), env, params))
            }
    return (decodeCardJson(cardJson.toString(), template.name, env.nowMs) as? DecodeResult.Ok)?.value
}

/** Builds the `window.VULCAN` JSON object injected into HTML Snapshot cards (offline, 0 network). */
fun buildVulcanJsState(
    env: LocalCardEnv,
    params: Map<String, String>,
    theme: CardThemeVars,
): JSONObject {
    val cal = Calendar.getInstance().apply { timeInMillis = env.nowMs }
    val year = cal.get(Calendar.YEAR)
    val dayOfYear = cal.get(Calendar.DAY_OF_YEAR)
    val daysInYear = cal.getActualMaximum(Calendar.DAY_OF_YEAR).coerceAtLeast(365)
    val monthIdx = cal.get(Calendar.MONTH)
    val minsToday = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    val exactYearPct = (((dayOfYear - 1 + minsToday / 1440.0) / daysInYear) * 100.0).coerceIn(0.0, 100.0)

    return JSONObject()
        .put(
            "time",
            JSONObject()
                .put("hour24", cal.get(Calendar.HOUR_OF_DAY))
                .put("hour12", cal.get(Calendar.HOUR).let { if (it == 0) 12 else it })
                .put("minute", cal.get(Calendar.MINUTE))
                .put("text24", SimpleDateFormat("HH:mm", Locale.US).format(Date(env.nowMs)))
                .put("text12", SimpleDateFormat("h:mm", Locale.US).format(Date(env.nowMs)))
                .put("day", cal.get(Calendar.DAY_OF_MONTH))
                .put("weekday", SimpleDateFormat("EEE", Locale.US).format(Date(env.nowMs)).uppercase(Locale.US))
                .put("monthShort", SimpleDateFormat("MMM", Locale.US).format(Date(env.nowMs)).uppercase(Locale.US))
                .put("year", year),
        )
        .put(
            "year",
            JSONObject()
                .put("day", dayOfYear)
                .put("days", daysInYear)
                .put("daysLeft", (daysInYear - dayOfYear).coerceAtLeast(0))
                .put("pct", exactYearPct.roundToInt())
                .put("pct1", String.format(Locale.US, "%.1f", exactYearPct))
                .put("monthIndex", monthIdx),
        )
        .put(
            "battery",
            JSONObject()
                .put("pct", env.batteryPct)
                .put("charging", env.batteryCharging)
                .put("full", env.batteryFull)
                .put("tempC", String.format(Locale.US, "%.1f", env.batteryTempC))
                .put("tempF", String.format(Locale.US, "%.1f", env.batteryTempC * 9f / 5f + 32f))
                .put("volts", String.format(Locale.US, "%.2f", env.batteryVolts)),
        )
        .put(
            "ram",
            JSONObject()
                .put("pct", env.ramPct)
                .put("usedGb", String.format(Locale.US, "%.1f", env.ramUsedGb))
                .put("totalGb", String.format(Locale.US, "%.1f", env.ramTotalGb)),
        )
        .put(
            "storage",
            JSONObject()
                .put("pct", env.storagePct)
                .put("freeGb", String.format(Locale.US, "%.1f", env.storageFreeGb))
                .put("totalGb", String.format(Locale.US, "%.0f", env.storageTotalGb)),
        )
        .put("device", JSONObject().put("uptime", env.uptimeShort).put("model", env.deviceModel))
        .put("params", JSONObject(params))
        .put(
            "theme",
            JSONObject()
                .put("dark", theme.dark)
                .put("floating", theme.floating)
                .put("surface", theme.surfaceHex)
                .put("ink", theme.inkHex)
                .put("muted", theme.mutedHex)
                .put("accent", theme.accentHex)
                .put("track", theme.trackHex),
        )
}

/**
 * Wraps a user `.html` card in a strict offline CSP shell with Vulcan's `--v-*` CSS variables and `window.VULCAN`
 * injected before any user scripts execute. Strips `<meta http-equiv="Content-Security-Policy">` overrides.
 */
fun prepareHtmlCardDocument(
    template: CardTemplate,
    env: LocalCardEnv,
    overrides: Map<String, String>,
    theme: CardThemeVars,
): String {
    val params = effectiveCardParams(template, overrides)
    val stateJson = buildVulcanJsState(env, params, theme).toString().replace("</", "<\\/")
    val bodyHtml = META_SCRIPT_REGEX.replace(template.rawSource, "")
    return """<!doctype html>
<html>
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:;">
<style>
:root {
  --v-surface: ${theme.surfaceHex};
  --v-ink: ${theme.inkHex};
  --v-muted: ${theme.mutedHex};
  --v-accent: ${theme.accentHex};
  --v-track: ${theme.trackHex};
  --v-dark: ${if (theme.dark) "1" else "0"};
}
* { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
html, body {
  margin: 0; padding: 0; width: 100%; height: 100%;
  overflow: hidden; background: transparent;
  color: var(--v-ink);
  font-family: system-ui, -apple-system, sans-serif;
}
</style>
<script>window.VULCAN = $stateJson;</script>
</head>
<body>
$bodyHtml
</body>
</html>"""
}

/**
 * Computes a short deterministic cache hash for Snapshot Mode PNG caching so identical state skips re-rendering
 * Chromium completely (0 ms cold start).
 */
fun htmlCardStateHash(
    template: CardTemplate,
    env: LocalCardEnv,
    overrides: Map<String, String>,
    theme: CardThemeVars,
): String {
    val cal = Calendar.getInstance().apply { timeInMillis = env.nowMs }
    val minuteBucket =
        if (template.refresh == CardRefresh.MINUTE)
            "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.DAY_OF_YEAR)}-${cal.get(Calendar.HOUR_OF_DAY)}-${cal.get(Calendar.MINUTE)}"
        else "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.DAY_OF_YEAR)}"
    val key =
        listOf(
                template.id,
                template.rawSource.hashCode().toString(),
                minuteBucket,
                env.batteryPct.toString(),
                env.batteryCharging.toString(),
                String.format(Locale.US, "%.1f", env.batteryTempC),
                env.ramPct.toString(),
                theme.dark.toString(),
                theme.floating.toString(),
                theme.inkHex,
                theme.accentHex,
                overrides.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" },
            )
            .joinToString("|")
    return Integer.toHexString(key.hashCode())
}

/** Four curated built-in starter cards (2 HTML/SVG Snapshot cards + 2 Native 6-Block JSON DSL cards — 0 APKs!). */
val BUILTIN_CARDS: List<CardTemplate> by lazy {
    listOf(
            BUILTIN_BATTERY_RING_HTML,
            BUILTIN_ANALOG_CLOCK_HTML,
            BUILTIN_YEAR_PROGRESS_DSL,
            BUILTIN_WORLD_CLOCKS_DSL,
        )
        .mapNotNull { (parseCardTemplate(it, builtIn = true) as? DecodeResult.Ok)?.value }
}

private const val BUILTIN_BATTERY_RING_HTML =
    """<script type="application/json" id="vulcan">
{
  "v": 1,
  "id": "battery-ring",
  "name": "Battery Ring",
  "size": "2x2",
  "refresh": "battery",
  "params": {
    "label": { "type": "text", "label": "Label", "default": "POWER" },
    "fahrenheit": { "type": "toggle", "label": "Temperature in °F", "default": false }
  }
}
</script>
<style>
  .wrap { width:100%; height:100%; display:flex; flex-direction:column; align-items:center; justify-content:center; padding:8px; }
  svg { width:100%; height:100%; max-width:140px; max-height:140px; overflow:visible; }
  .lbl { font-size:10px; font-weight:600; letter-spacing:1.6px; fill:var(--v-muted); text-transform:uppercase; }
  .pct { font-size:29px; font-weight:300; fill:var(--v-ink); letter-spacing:-0.8px; }
  .sub { font-size:10px; font-weight:500; fill:var(--v-muted); }
</style>
<div class="wrap">
  <svg viewBox="0 0 120 120">
    <circle cx="60" cy="60" r="48" fill="none" stroke="var(--v-track)" stroke-width="8" />
    <circle id="arc" cx="60" cy="60" r="48" fill="none" stroke="var(--v-accent)" stroke-width="8"
            stroke-linecap="round" transform="rotate(-90 60 60)" stroke-dasharray="301.6" stroke-dashoffset="60" />
    <text id="lbl" x="60" y="42" text-anchor="middle" class="lbl">POWER</text>
    <text id="pct" x="60" y="71" text-anchor="middle" class="pct">84%</text>
    <text id="sub" x="60" y="88" text-anchor="middle" class="sub">25.0°C</text>
  </svg>
</div>
<script>
  const V = window.VULCAN || { battery:{pct:84,charging:true,tempC:"25.0",tempF:"77.0"}, params:{label:"POWER",fahrenheit:"false"} };
  const pct = Math.max(0, Math.min(100, Number(V.battery.pct || 0)));
  const C = 2 * Math.PI * 48;
  const arc = document.getElementById("arc");
  arc.setAttribute("stroke-dasharray", C.toFixed(1));
  arc.setAttribute("stroke-dashoffset", (C * (1 - pct / 100)).toFixed(1));
  document.getElementById("lbl").textContent = (V.params.label || "POWER").slice(0, 12);
  document.getElementById("pct").textContent = pct + "%";
  const useF = String(V.params.fahrenheit) === "true";
  const temp = useF ? (V.battery.tempF + "°F") : (V.battery.tempC + "°C");
  document.getElementById("sub").textContent = (V.battery.charging ? "⚡ " : "") + temp;
</script>"""

private const val BUILTIN_ANALOG_CLOCK_HTML =
    """<script type="application/json" id="vulcan">
{
  "v": 1,
  "id": "analog-clock",
  "name": "Braun Clock",
  "size": "2x2",
  "refresh": "minute",
  "params": {
    "brand": { "type": "text", "label": "Dial label", "default": "VULCAN" },
    "showDate": { "type": "toggle", "label": "Show date window", "default": true }
  }
}
</script>
<style>
  .wrap { width:100%; height:100%; display:flex; align-items:center; justify-content:center; padding:6px; }
  svg { width:100%; height:100%; max-width:144px; max-height:144px; }
  .brand { font-size:7.5px; font-weight:600; letter-spacing:1.8px; fill:var(--v-muted); text-transform:uppercase; }
  .date-txt { font-size:9px; font-weight:700; fill:var(--v-ink); }
</style>
<div class="wrap">
  <svg id="dial" viewBox="0 0 120 120">
    <circle cx="60" cy="60" r="54" fill="none" stroke="var(--v-track)" stroke-width="1.5" />
    <g id="ticks"></g>
    <text id="brand" x="60" y="38" text-anchor="middle" class="brand">VULCAN</text>
    <g id="dateBox">
      <rect x="76" y="53" width="18" height="14" rx="3" fill="var(--v-track)" />
      <text id="dayNum" x="85" y="63.3" text-anchor="middle" class="date-txt">7</text>
    </g>
    <line id="hr" x1="60" y1="60" x2="60" y2="30" stroke="var(--v-ink)" stroke-width="3.6" stroke-linecap="round" />
    <line id="mn" x1="60" y1="60" x2="60" y2="18" stroke="var(--v-ink)" stroke-width="2.2" stroke-linecap="round" />
    <circle cx="60" cy="60" r="4" fill="var(--v-accent)" />
  </svg>
</div>
<script>
  const V = window.VULCAN || { time:{hour12:10,minute:10,day:7}, params:{brand:"VULCAN",showDate:"true"} };
  const ticks = document.getElementById("ticks");
  for (let i = 0; i < 60; i++) {
    const major = i % 5 === 0;
    const a = (i * 6 - 90) * Math.PI / 180;
    const r1 = major ? 44 : 48, r2 = 51;
    const l = document.createElementNS("http://www.w3.org/2000/svg", "line");
    l.setAttribute("x1", (60 + Math.cos(a) * r1).toFixed(1));
    l.setAttribute("y1", (60 + Math.sin(a) * r1).toFixed(1));
    l.setAttribute("x2", (60 + Math.cos(a) * r2).toFixed(1));
    l.setAttribute("y2", (60 + Math.sin(a) * r2).toFixed(1));
    l.setAttribute("stroke", major ? "var(--v-ink)" : "var(--v-muted)");
    l.setAttribute("stroke-width", major ? "1.8" : "0.9");
    l.setAttribute("stroke-opacity", major ? "0.9" : "0.45");
    l.setAttribute("stroke-linecap", "round");
    ticks.appendChild(l);
  }
  const h = Number(V.time.hour12 || 0), m = Number(V.time.minute || 0);
  const hDeg = (h % 12) * 30 + m * 0.5;
  const mDeg = m * 6;
  document.getElementById("hr").setAttribute("transform", "rotate(" + hDeg + " 60 60)");
  document.getElementById("mn").setAttribute("transform", "rotate(" + mDeg + " 60 60)");
  document.getElementById("brand").textContent = (V.params.brand || "VULCAN").slice(0, 12);
  document.getElementById("dayNum").textContent = String(V.time.day || 1);
  if (String(V.params.showDate) === "false") document.getElementById("dateBox").style.display = "none";
</script>"""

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
