package dev.vulcanlauncher.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * Vulcan Extensions protocol v1 (hardened): pure data types, strict decoders, text sanitization, allow-list trust
 * reconciliation, signing-cert pinning helpers, search prefix matching and per-(package, capability) circuit-breaker
 * state. Zero Android Views or Binder IPC here so every hostile-input case is unit-tested on the JVM.
 */
const val EXT_ACTION = "dev.vulcanlauncher.EXTENSION"
const val EXT_ACTIVATE = "dev.vulcanlauncher.EXTENSION_ACTIVATE"
const val EXT_PROTOCOL = 1

const val EXT_METHOD_GLANCE = "glance"
const val EXT_METHOD_CARD = "card"
const val EXT_METHOD_NOW_CARD = "now_card"
const val EXT_METHOD_SEARCH = "search"
const val EXT_METHOD_ACTION = "action"

const val EXT_KEY_JSON = "json"
const val EXT_KEY_TAP = "tap"
const val EXT_KEY_ROW_TAPS = "row_taps"
const val EXT_KEY_CHIP_TAPS = "chip_taps"
const val EXT_KEY_ITEM_TAPS = "item_taps"
const val EXT_EXTRA_PROTOCOL = "protocol"
const val EXT_EXTRA_DARK = "dark"
const val EXT_EXTRA_PREFIXED = "prefixed"
const val EXT_EXTRA_WIDTH_DP = "widthDp"
const val EXT_EXTRA_HEIGHT_DP = "heightDp"
const val EXT_EXTRA_SURFACE = "surface"

const val EXT_META_PROTOCOL = "vulcan.protocol"
const val EXT_META_AUTHORITY = "vulcan.authority"
const val EXT_META_CAPABILITIES = "vulcan.capabilities"
const val EXT_META_SUMMARY = "vulcan.summary"
const val EXT_META_SEARCH_PREFIX = "vulcan.search_prefix"
const val EXT_META_HAS_SETTINGS = "vulcan.has_settings"
const val EXT_META_CARDS = "vulcan.cards"

const val EXT_DATA_KEY = "extensions"
const val EXT_NOTIFY_PATH = "vulcan"
const val EXT_PUSH_MIN_INTERVAL_MS = 30_000L

const val EXT_REVOKE_NETWORK = "network_added"
const val EXT_REVOKE_CERT = "cert_changed"

// Strict payload caps enforced before any decoded object reaches UI code.
const val EXT_MAX_JSON_BYTES = 32 * 1024
const val EXT_MAX_SUMMARY_CHARS = 100
const val EXT_MAX_PREFIX_CHARS = 12
const val EXT_MAX_GLANCE_CHARS = 48
const val EXT_MAX_TITLE_CHARS = 40
const val EXT_MAX_SUBTITLE_CHARS = 120
const val EXT_MAX_FOOTER_CHARS = 40
const val EXT_MAX_ROW_TITLE_CHARS = 80
const val EXT_MAX_ROW_VALUE_CHARS = 20
const val EXT_MAX_HERO_VALUE_CHARS = 20
const val EXT_MAX_HERO_LABEL_CHARS = 32
const val EXT_MAX_BLOCKS = 6
const val EXT_MAX_ROWS = 6
const val EXT_MAX_COLUMNS = 4
const val EXT_MAX_SPARKLINE_POINTS = 24
const val EXT_MAX_DOTS = 14
const val EXT_MAX_CHIPS = 3
const val EXT_MAX_CHIP_CHARS = 20
const val EXT_MAX_SEARCH_RESULTS = 5
const val EXT_MAX_TOTAL_SEARCH_RESULTS = 12
const val EXT_MAX_ACTION_ID_CHARS = 128
const val EXT_MAX_COPY_CHARS = 256
const val EXT_MAX_QUERY_CHARS = 128
const val EXT_MAX_PLACED_CARDS_PER_EXT = 4
const val EXT_MAX_PLACED_CARDS_TOTAL = 12
const val EXT_MAX_SVG_PATH_CHARS = 512
const val EXT_MAX_SVG_PATH_OPS = 64

// Per-hook IPC wall-clock timeouts.
const val EXT_TIMEOUT_GLANCE_MS = 500L
const val EXT_TIMEOUT_CARD_MS = 600L
const val EXT_TIMEOUT_SEARCH_MS = 450L
/** Longer budget when the user explicitly triggers a search prefix (e.g. "w tokyo") for live network lookups. */
const val EXT_TIMEOUT_SEARCH_PREFIXED_MS = 2_500L

const val EXT_FAILURES_TO_PAUSE = 5

/** Built-in Vulcan Symbol names that extensions may request. Anything outside this set is ignored. */
val EXT_SYMBOLS =
    setOf(
        "sun",
        "cloud",
        "partly_cloudy",
        "rain",
        "storm",
        "snow",
        "moon",
        "wind",
        "droplet",
        "flame",
        "clock",
        "search",
        "star",
        "bolt",
        "globe",
        "link",
        "info",
        "folder",
        "apps",
        "notifications",
        "home",
        "person",
        "sparkle",
        "settings",
        "download",
        "check",
        "lock",
        "refresh",
        "edit",
        "play",
        "pause",
        "prev",
        "next",
    )

enum class ExtCap(val key: String) {
    GLANCE("glance"),
    CARD("card"),
    SEARCH("search");

    companion object {
        fun of(key: String): ExtCap? =
            when (key) {
                "glance" -> GLANCE
                "card",
                "now_card" -> CARD
                "search" -> SEARCH
                else -> null
            }
    }
}

/** Semantic tone roles mapped to Vulcan's own Palette (never raw hex colors). */
enum class ExtTone(val key: String) {
    NEUTRAL("neutral"),
    ACCENT("accent"),
    OK("ok"),
    WARN("warn");

    companion object {
        fun of(raw: String?): ExtTone = entries.firstOrNull { it.key == raw?.trim()?.lowercase() } ?: NEUTRAL
    }
}

/** One static card offered by an extension (declared in `vulcan.cards` metadata so the picker opens in 0 ms). */
data class ExtCardSpec(val id: String, val label: String, val defaultW: Int = 4, val defaultH: Int = 2)

/** Discovered manifest metadata for one installed extension APK. */
data class ExtMeta(
    val pkg: String,
    val activity: String,
    val label: String,
    val summary: String,
    val authority: String,
    val caps: Set<ExtCap>,
    val defaultPrefix: String,
    val hasSettings: Boolean,
    val hasInternet: Boolean,
    val certSha256: String = "",
    val cards: List<ExtCardSpec> = emptyList(),
)

/**
 * Per-extension user grants persisted in `store.data["extensions"]`. Never exported in backups (`PASSING_STATE`),
 * preserved across full restores, and allow-list based (`grantedCaps`) so an update declaring a new hook stays off
 * until explicitly approved.
 */
data class ExtPref(
    val enabled: Boolean = false,
    /** Explicit allow-list of capabilities the user approved. */
    val grantedCaps: Set<ExtCap> = emptySet(),
    /** Whether the extension effectively held INTERNET permission when enabled. */
    val trustedInternet: Boolean = false,
    /** Sorted SHA-256 hex digest of the APK's signing certificate(s) when enabled. */
    val certSha256: String = "",
    /** Non-empty when Vulcan auto-disabled this extension due to a trust change (persisted across recreates). */
    val revokedReason: String = "",
    /** Explicit opt-in for all-queries search. Ignored (always prefix-only) if the extension holds INTERNET. */
    val allowAllQueries: Boolean = false,
    /** Custom search trigger prefix; empty falls back to [ExtMeta.defaultPrefix]. */
    val searchPrefix: String = "",
)

/** Decoded `glance` payload. */
data class GlancePayload(val text: String, val expiresAt: Long = 0L)

/** One mini-column inside a `columns` block. */
data class StatCol(val label: String, val value: String, val symbol: String? = null)

/** One row inside a `rows` block. */
data class CardRow(
    val title: String,
    val subtitle: String = "",
    val value: String = "",
    val symbol: String? = null,
    val lines: Int = 1,
    val progress: Int? = null,
    val actionId: String = "",
    val inlineAction: Boolean = false,
    val copyText: String = "",
    val sourceIndex: Int = 0,
)

/** One action button chip inside a `chips` block (max [EXT_MAX_CHIPS]). */
data class CardChip(
    val label: String,
    val symbol: String? = null,
    val actionId: String = "",
    val inlineAction: Boolean = false,
    val copyText: String = "",
    val sourceIndex: Int = 0,
)

/** Composable native appliance blocks rendered identically on Home cards and Now page cards. */
sealed class CardBlock {
    data class Hero(
        val value: String,
        val label: String = "",
        val detail: String = "",
        val badge: String = "",
        val tone: ExtTone = ExtTone.NEUTRAL,
        val symbol: String? = null,
        val progress: Int? = null,
        /** Optional epoch ms target for a native platform Chronometer (ticks at 1 Hz in-process with zero IPC). */
        val chronometerTargetMs: Long = 0L,
        val countDown: Boolean = true,
    ) : CardBlock()

    data class Columns(val items: List<StatCol>) : CardBlock()

    data class Sparkline(
        val values: List<Float>,
        val bars: Boolean = false,
        val minLabel: String = "",
        val maxLabel: String = "",
        val altText: String = "",
    ) : CardBlock()

    data class Dots(
        val values: List<Int>,
        val labels: List<String> = emptyList(),
        val altText: String = "",
    ) : CardBlock()

    data class Rows(val items: List<CardRow>) : CardBlock()

    data class Chips(val items: List<CardChip>) : CardBlock()

    /** Native Canvas radial progress ring (zero WebView). */
    data class Ring(
        val value: Int,
        val label: String = "",
        val text: String = "",
        val subtext: String = "",
        val tone: ExtTone = ExtTone.ACCENT,
    ) : CardBlock()

    /** Native Canvas Braun/Dieter Rams analog clock dial (zero WebView). */
    data class Clock(
        val hour: Int,
        val minute: Int,
        val label: String = "",
        val day: Int = 0,
        val showDate: Boolean = true,
    ) : CardBlock()
}

/** Optional custom `#RRGGBB` color overrides declared on a card (`"colors": {"bg", "text", "accent"}`). */
data class CardColors(val bg: Int? = null, val text: Int? = null, val accent: Int? = null)

/** Decoded card payload for Home and Now page. */
data class CardPayload(
    val title: String,
    val subtitle: String = "",
    val blocks: List<CardBlock> = emptyList(),
    val footer: String = "",
    val expiresAt: Long = 0L,
    val colors: CardColors? = null,
) {
    /** All row indices referenced in this card (for pairing `"row_taps"` PendingIntents). */
    fun rowSourceIndices(): List<Int> =
        blocks.filterIsInstance<CardBlock.Rows>().flatMap { b -> b.items.map { it.sourceIndex } }

    /** All chip indices referenced in this card (for pairing `"chip_taps"` PendingIntents). */
    fun chipSourceIndices(): List<Int> =
        blocks.filterIsInstance<CardBlock.Chips>().flatMap { b -> b.items.map { it.sourceIndex } }
}

/** One item inside a decoded `search` payload. */
data class SearchPayload(
    val title: String,
    val subtitle: String = "",
    val value: String = "",
    val symbol: String? = null,
    val actionId: String = "",
    val copyText: String = "",
    val sourceIndex: Int = 0,
)

/** Result of matching a drawer query against a search extension's prefix rules. */
data class SearchMatch(val query: String, val viaPrefix: Boolean)

/** Outcome of decoding an untrusted JSON payload: distinguishes valid-but-empty from malformed/oversized. */
sealed class DecodeResult<out T> {
    data class Ok<T>(val value: T) : DecodeResult<T>()

    data class Invalid(val reason: String) : DecodeResult<Nothing>()
}

/**
 * Strips ISO control characters, Unicode BiDi override/isolate marks, invisible filler glyphs (U+2800, U+3164, etc.)
 * and zero-width spoofing characters while preserving Persian/Arabic ZWNJ (U+200C), caps consecutive combining marks to
 * 2 (anti-Zalgo), collapses whitespace to single spaces, trims, and truncates safely without splitting surrogate pairs.
 */
fun sanitizeText(raw: String?, maxChars: Int): String {
    if (raw.isNullOrEmpty() || maxChars <= 0) return ""
    val sb = StringBuilder(minOf(raw.length, maxChars))
    var prevSpace = true
    var combiningRun = 0
    var zwnjRun = 0
    var hasVisible = false
    var i = 0
    while (i < raw.length && sb.length < maxChars) {
        val ch = raw[i]
        // Drop BiDi overrides/isolates and invisible spoofing/filler marks (preserve U+200C ZWNJ for Persian/Arabic).
        val drop =
            ch == '\u061C' ||
                ch == '\u200B' ||
                ch == '\u200E' ||
                ch == '\u200F' ||
                ch == '\uFEFF' ||
                ch == '\u2800' ||
                ch == '\u3164' ||
                ch == '\uFFA0' ||
                ch == '\u115F' ||
                ch == '\u1160' ||
                ch in '\u202A'..'\u202E' ||
                ch in '\u2066'..'\u2069'
        if (drop) {
            i++
            continue
        }
        if (ch == '\u200C' || ch == '\u200D') {
            if (zwnjRun == 0 && !prevSpace && sb.length < maxChars) {
                sb.append(ch)
                zwnjRun = 1
            }
            i++
            continue
        }
        val type = Character.getType(ch)
        if (ch == '\r' || ch == '\n' || ch == '\t' || ch.isWhitespace()) {
            if (!prevSpace && sb.length < maxChars) {
                sb.append(' ')
                prevSpace = true
            }
            combiningRun = 0
            zwnjRun = 0
            i++
            continue
        }
        if (
            type == Character.CONTROL.toInt() ||
                type == Character.LINE_SEPARATOR.toInt() ||
                type == Character.PARAGRAPH_SEPARATOR.toInt()
        ) {
            i++
            continue
        }
        // Cap combining marks to 2 per base character to prevent Zalgo overflow.
        if (
            type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt()
        ) {
            if (!prevSpace && combiningRun < 2 && sb.length < maxChars) {
                sb.append(ch)
                combiningRun++
            }
            i++
            continue
        }
        if (Character.isHighSurrogate(ch)) {
            if (i + 1 < raw.length && Character.isLowSurrogate(raw[i + 1])) {
                if (sb.length + 2 > maxChars) break
                sb.append(ch)
                sb.append(raw[i + 1])
                prevSpace = false
                combiningRun = 0
                zwnjRun = 0
                hasVisible = true
                i += 2
                continue
            } else {
                i++
                continue
            }
        }
        if (Character.isLowSurrogate(ch)) {
            i++
            continue
        }
        sb.append(ch)
        prevSpace = false
        combiningRun = 0
        zwnjRun = 0
        hasVisible = true
        i++
    }
    if (!hasVisible) return ""
    var end = sb.length
    while (end > 0 && (sb[end - 1] == ' ' || sb[end - 1] == '\u200C' || sb[end - 1] == '\u200D')) end--
    return if (end == sb.length) sb.toString() else sb.substring(0, end)
}

/**
 * Sanitizes a search trigger prefix to 0..12 lowercase ASCII alphanumerics that MUST start with an ASCII letter
 * (`^[a-z][a-z0-9]{0,11}$`) so numeric prefixes can never hijack calculator/unit quick answers ("5 km in mi").
 */
fun sanitizePrefix(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    val sb = StringBuilder(EXT_MAX_PREFIX_CHARS)
    for (ch in raw.lowercase()) {
        if (sb.isEmpty()) {
            if (ch in 'a'..'z') sb.append(ch)
        } else if (ch in 'a'..'z' || ch in '0'..'9') {
            sb.append(ch)
            if (sb.length == EXT_MAX_PREFIX_CHARS) break
        }
    }
    return sb.toString()
}

/** Derives a safe letter-initial fallback prefix from an extension label. */
fun fallbackPrefix(label: String): String =
    sanitizePrefix(label.trim().substringBefore(' ').ifEmpty { label }).ifEmpty { "ext" }

/** Pure JVM representation of one normalized drawing op inside a `24×24` custom SVG symbol path. */
sealed class SvgOp {
    data class Move(val x: Float, val y: Float) : SvgOp()

    data class Line(val x: Float, val y: Float) : SvgOp()

    data class Cubic(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val x: Float, val y: Float) : SvgOp()

    data class Quad(val x1: Float, val y1: Float, val x: Float, val y: Float) : SvgOp()

    data object Close : SvgOp()
}

/**
 * Parses a bounded SVG path `d` string (`M/L/H/V/C/S/Q/T/A/Z`, absolute or relative) on a `24×24` viewBox into absolute
 * [SvgOp]s. Returns null if malformed, empty, or over [EXT_MAX_SVG_PATH_CHARS] / [EXT_MAX_SVG_PATH_OPS].
 */
fun parseSvgPathOps(raw: String?): List<SvgOp>? {
    val d = raw?.trim() ?: return null
    if (d.isEmpty() || d.length > EXT_MAX_SVG_PATH_CHARS) return null
    val ops = ArrayList<SvgOp>(16)
    var i = 0
    val n = d.length
    var cmd = '\u0000'
    var cx = 0f
    var cy = 0f
    var sx = 0f
    var sy = 0f
    var lastCtrlX = 0f
    var lastCtrlY = 0f
    var lastCmd = '\u0000'

    fun skipSep() {
        while (i < n && (d[i] == ' ' || d[i] == ',' || d[i] == '\t' || d[i] == '\n' || d[i] == '\r')) i++
    }
    fun clamp(v: Float): Float = v.coerceIn(-48f, 72f)
    fun hasNumber(): Boolean {
        skipSep()
        if (i >= n) return false
        val ch = d[i]
        return ch in '0'..'9' || ch == '-' || ch == '+' || ch == '.'
    }
    fun nextFloat(): Float? {
        skipSep()
        val start = i
        if (i < n && (d[i] == '-' || d[i] == '+')) i++
        var digits = false
        while (i < n && d[i] in '0'..'9') {
            digits = true
            i++
        }
        if (i < n && d[i] == '.') {
            i++
            while (i < n && d[i] in '0'..'9') {
                digits = true
                i++
            }
        }
        if (!digits) return null
        if (i < n && (d[i] == 'e' || d[i] == 'E')) {
            val expPos = i
            i++
            if (i < n && (d[i] == '-' || d[i] == '+')) i++
            val dStart = i
            while (i < n && d[i] in '0'..'9') i++
            if (i == dStart) i = expPos
        }
        val v = d.substring(start, i).toFloatOrNull() ?: return null
        return if (v.isFinite()) v else null
    }
    fun nextFlag(): Int? {
        skipSep()
        if (i >= n) return null
        val ch = d[i]
        if (ch != '0' && ch != '1') return null
        i++
        return ch - '0'
    }
    fun addOp(op: SvgOp): Boolean {
        if (ops.size >= EXT_MAX_SVG_PATH_OPS) return false
        ops += op
        return true
    }

    while (true) {
        skipSep()
        if (i >= n) break
        val ch = d[i]
        if (ch in 'A'..'Z' || ch in 'a'..'z') {
            cmd = ch
            i++
        } else if (cmd == '\u0000') {
            return null
        }
        when (cmd) {
            'Z',
            'z' -> {
                if (!addOp(SvgOp.Close)) return null
                cx = sx
                cy = sy
                lastCmd = cmd
                cmd = '\u0000'
            }
            'M',
            'm' -> {
                val x = nextFloat() ?: return null
                val y = nextFloat() ?: return null
                cx = clamp(if (cmd == 'm') cx + x else x)
                cy = clamp(if (cmd == 'm') cy + y else y)
                sx = cx
                sy = cy
                if (!addOp(SvgOp.Move(cx, cy))) return null
                lastCmd = cmd
                // Subsequent coordinate pairs after M/m are implicit L/l.
                cmd = if (cmd == 'm') 'l' else 'L'
            }
            'L',
            'l' -> {
                val x = nextFloat() ?: return null
                val y = nextFloat() ?: return null
                cx = clamp(if (cmd == 'l') cx + x else x)
                cy = clamp(if (cmd == 'l') cy + y else y)
                if (!addOp(SvgOp.Line(cx, cy))) return null
                lastCmd = cmd
            }
            'H',
            'h' -> {
                val x = nextFloat() ?: return null
                cx = clamp(if (cmd == 'h') cx + x else x)
                if (!addOp(SvgOp.Line(cx, cy))) return null
                lastCmd = cmd
            }
            'V',
            'v' -> {
                val y = nextFloat() ?: return null
                cy = clamp(if (cmd == 'v') cy + y else y)
                if (!addOp(SvgOp.Line(cx, cy))) return null
                lastCmd = cmd
            }
            'C',
            'c' -> {
                val x1 = nextFloat() ?: return null
                val y1 = nextFloat() ?: return null
                val x2 = nextFloat() ?: return null
                val y2 = nextFloat() ?: return null
                val x = nextFloat() ?: return null
                val y = nextFloat() ?: return null
                val rel = cmd == 'c'
                val ax1 = clamp(if (rel) cx + x1 else x1)
                val ay1 = clamp(if (rel) cy + y1 else y1)
                val ax2 = clamp(if (rel) cx + x2 else x2)
                val ay2 = clamp(if (rel) cy + y2 else y2)
                val ax = clamp(if (rel) cx + x else x)
                val ay = clamp(if (rel) cy + y else y)
                if (!addOp(SvgOp.Cubic(ax1, ay1, ax2, ay2, ax, ay))) return null
                lastCtrlX = ax2
                lastCtrlY = ay2
                cx = ax
                cy = ay
                lastCmd = cmd
            }
            'S',
            's' -> {
                val x2 = nextFloat() ?: return null
                val y2 = nextFloat() ?: return null
                val x = nextFloat() ?: return null
                val y = nextFloat() ?: return null
                val rel = cmd == 's'
                val hasPrev = lastCmd == 'C' || lastCmd == 'c' || lastCmd == 'S' || lastCmd == 's'
                val ax1 = if (hasPrev) clamp(2f * cx - lastCtrlX) else cx
                val ay1 = if (hasPrev) clamp(2f * cy - lastCtrlY) else cy
                val ax2 = clamp(if (rel) cx + x2 else x2)
                val ay2 = clamp(if (rel) cy + y2 else y2)
                val ax = clamp(if (rel) cx + x else x)
                val ay = clamp(if (rel) cy + y else y)
                if (!addOp(SvgOp.Cubic(ax1, ay1, ax2, ay2, ax, ay))) return null
                lastCtrlX = ax2
                lastCtrlY = ay2
                cx = ax
                cy = ay
                lastCmd = cmd
            }
            'Q',
            'q' -> {
                val x1 = nextFloat() ?: return null
                val y1 = nextFloat() ?: return null
                val x = nextFloat() ?: return null
                val y = nextFloat() ?: return null
                val rel = cmd == 'q'
                val ax1 = clamp(if (rel) cx + x1 else x1)
                val ay1 = clamp(if (rel) cy + y1 else y1)
                val ax = clamp(if (rel) cx + x else x)
                val ay = clamp(if (rel) cy + y else y)
                if (!addOp(SvgOp.Quad(ax1, ay1, ax, ay))) return null
                lastCtrlX = ax1
                lastCtrlY = ay1
                cx = ax
                cy = ay
                lastCmd = cmd
            }
            'T',
            't' -> {
                val x = nextFloat() ?: return null
                val y = nextFloat() ?: return null
                val rel = cmd == 't'
                val hasPrev = lastCmd == 'Q' || lastCmd == 'q' || lastCmd == 'T' || lastCmd == 't'
                val ax1 = if (hasPrev) clamp(2f * cx - lastCtrlX) else cx
                val ay1 = if (hasPrev) clamp(2f * cy - lastCtrlY) else cy
                val ax = clamp(if (rel) cx + x else x)
                val ay = clamp(if (rel) cy + y else y)
                if (!addOp(SvgOp.Quad(ax1, ay1, ax, ay))) return null
                lastCtrlX = ax1
                lastCtrlY = ay1
                cx = ax
                cy = ay
                lastCmd = cmd
            }
            'A',
            'a' -> {
                val rxIn = nextFloat() ?: return null
                val ryIn = nextFloat() ?: return null
                val rotDeg = nextFloat() ?: return null
                val largeArc = nextFlag() ?: return null
                val sweep = nextFlag() ?: return null
                val x = nextFloat() ?: return null
                val y = nextFloat() ?: return null
                val ax = clamp(if (cmd == 'a') cx + x else x)
                val ay = clamp(if (cmd == 'a') cy + y else y)
                if (!appendSvgArc(ops, cx, cy, ax, ay, rxIn, ryIn, rotDeg, largeArc == 1, sweep == 1)) return null
                cx = ax
                cy = ay
                lastCmd = cmd
            }
            else -> return null
        }
        if (cmd != '\u0000' && !hasNumber()) cmd = '\u0000'
    }
    return ops.takeIf { it.isNotEmpty() }
}

private fun appendSvgArc(
    ops: MutableList<SvgOp>,
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    rxIn: Float,
    ryIn: Float,
    rotDeg: Float,
    largeArc: Boolean,
    sweep: Boolean,
): Boolean {
    var rx = kotlin.math.abs(rxIn.toDouble()).coerceAtMost(1000.0)
    var ry = kotlin.math.abs(ryIn.toDouble()).coerceAtMost(1000.0)
    if (!rx.isFinite() || !ry.isFinite() || !rotDeg.isFinite()) return false
    if (rx < 1e-4 || ry < 1e-4 || (kotlin.math.abs(x1 - x0) < 1e-4f && kotlin.math.abs(y1 - y0) < 1e-4f)) {
        if (ops.size >= EXT_MAX_SVG_PATH_OPS) return false
        ops += SvgOp.Line(x1, y1)
        return true
    }
    val phi = Math.toRadians(rotDeg.toDouble())
    val cosP = kotlin.math.cos(phi)
    val sinP = kotlin.math.sin(phi)
    val dx2 = (x0 - x1) / 2.0
    val dy2 = (y0 - y1) / 2.0
    val x1p = cosP * dx2 + sinP * dy2
    val y1p = -sinP * dx2 + cosP * dy2
    val lam = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry)
    if (lam > 1.0) {
        val s = kotlin.math.sqrt(lam)
        rx *= s
        ry *= s
    }
    val rx2 = rx * rx
    val ry2 = ry * ry
    val num = (rx2 * ry2 - rx2 * y1p * y1p - ry2 * x1p * x1p).coerceAtLeast(0.0)
    val den = (rx2 * y1p * y1p + ry2 * x1p * x1p).coerceAtLeast(1e-9)
    val coef = (if (largeArc == sweep) -1.0 else 1.0) * kotlin.math.sqrt(num / den)
    val cxp = coef * (rx * y1p / ry)
    val cyp = coef * (-ry * x1p / rx)
    val cx = cosP * cxp - sinP * cyp + (x0 + x1) / 2.0
    val cy = sinP * cxp + cosP * cyp + (y0 + y1) / 2.0

    fun angle(ux: Double, uy: Double, vx: Double, vy: Double): Double {
        val dot = ux * vx + uy * vy
        val len = kotlin.math.sqrt((ux * ux + uy * uy) * (vx * vx + vy * vy)).coerceAtLeast(1e-9)
        val a = kotlin.math.acos((dot / len).coerceIn(-1.0, 1.0))
        return if (ux * vy - uy * vx < 0.0) -a else a
    }
    val ux = (x1p - cxp) / rx
    val uy = (y1p - cyp) / ry
    val vx = (-x1p - cxp) / rx
    val vy = (-y1p - cyp) / ry
    val theta1 = angle(1.0, 0.0, ux, uy)
    var dTheta = angle(ux, uy, vx, vy)
    if (!sweep && dTheta > 0.0) dTheta -= 2.0 * Math.PI
    if (sweep && dTheta < 0.0) dTheta += 2.0 * Math.PI
    val segs = kotlin.math.ceil(kotlin.math.abs(dTheta) / (Math.PI / 2.0)).toInt().coerceIn(1, 4)
    val step = dTheta / segs
    val alpha = (4.0 / 3.0) * kotlin.math.tan(step / 4.0)
    var t1 = theta1
    for (s in 0 until segs) {
        if (ops.size >= EXT_MAX_SVG_PATH_OPS) return false
        val t2 = t1 + step
        val c1 = kotlin.math.cos(t1)
        val s1 = kotlin.math.sin(t1)
        val c2 = kotlin.math.cos(t2)
        val s2 = kotlin.math.sin(t2)
        val ep1x = c1 - alpha * s1
        val ep1y = s1 + alpha * c1
        val ep2x = c2 + alpha * s2
        val ep2y = s2 - alpha * c2
        fun mapX(ex: Double, ey: Double) = (cx + rx * cosP * ex - ry * sinP * ey).toFloat().coerceIn(-48f, 72f)
        fun mapY(ex: Double, ey: Double) = (cy + rx * sinP * ex + ry * cosP * ey).toFloat().coerceIn(-48f, 72f)
        val cx1 = mapX(ep1x, ep1y)
        val cy1 = mapY(ep1x, ep1y)
        val cx2 = mapX(ep2x, ep2y)
        val cy2 = mapY(ep2x, ep2y)
        val ex = mapX(c2, s2)
        val ey = mapY(c2, s2)
        if (
            !cx1.isFinite() || !cy1.isFinite() || !cx2.isFinite() || !cy2.isFinite() || !ex.isFinite() || !ey.isFinite()
        )
            return false
        ops += SvgOp.Cubic(cx1, cy1, cx2, cy2, ex, ey)
        t1 = t2
    }
    return true
}

fun sanitizeSymbol(raw: String?): String? {
    val s = raw?.trim() ?: return null
    if (s in EXT_SYMBOLS) return s
    if (s.startsWith("svg:")) {
        val body = s.removePrefix("svg:").trim()
        return if (parseSvgPathOps(body) != null) "svg:$body" else null
    }
    if (s.startsWith("svgf:")) {
        val body = s.removePrefix("svgf:").trim()
        return if (parseSvgPathOps(body) != null) "svgf:$body" else null
    }
    return null
}

/** Parses an opaque `#RRGGBB` color into ARGB Int, or null if invalid. */
fun sanitizeHexColor(raw: String?): Int? {
    val s = raw?.trim() ?: return null
    if (s.length != 7 || s[0] != '#') return null
    val rgb = s.substring(1).toIntOrNull(16) ?: return null
    return (0xFF shl 24) or (rgb and 0x00FFFFFF)
}

fun parseCapabilities(raw: String?): Set<ExtCap> {
    if (raw.isNullOrBlank()) return emptySet()
    val out = LinkedHashSet<ExtCap>()
    for (part in raw.split(',')) {
        ExtCap.of(part.trim().lowercase())?.let(out::add)
    }
    return out
}

/**
 * Parses static `vulcan.cards` metadata: `"id:Label:WxH,id2:Label 2:2x1"`. Returns a default single card spec when
 * omitted so extensions don't have to declare it for a single card.
 */
fun parseCardSpecs(raw: String?, defaultLabel: String): List<ExtCardSpec> {
    val fallback = listOf(ExtCardSpec("default", sanitizeText(defaultLabel, EXT_MAX_TITLE_CHARS).ifEmpty { "Card" }))
    if (raw.isNullOrBlank()) return fallback
    val out = ArrayList<ExtCardSpec>(4)
    val seen = HashSet<String>()
    for (entry in raw.split(',')) {
        if (out.size >= EXT_MAX_PLACED_CARDS_PER_EXT) break
        val parts = entry.trim().split(':')
        val id = sanitizePrefix(parts.getOrNull(0))
        if (id.isEmpty() || !seen.add(id)) continue
        val label = sanitizeText(parts.getOrNull(1), EXT_MAX_TITLE_CHARS).ifEmpty { id }
        val sizeParts = parts.getOrNull(2)?.lowercase()?.split('x')
        val w = sizeParts?.getOrNull(0)?.toIntOrNull()?.coerceIn(2, 6) ?: 4
        val h = sizeParts?.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 6) ?: 2
        out += ExtCardSpec(id, label, w, h)
    }
    return out.ifEmpty { fallback }
}

private fun parseJsonObject(json: String?): DecodeResult<JSONObject> {
    if (json == null) return DecodeResult.Invalid("missing_json")
    if (json.length > EXT_MAX_JSON_BYTES || json.toByteArray(Charsets.UTF_8).size > EXT_MAX_JSON_BYTES)
        return DecodeResult.Invalid("payload_too_large")
    return runCatching { JSONObject(json) }
        .fold(onSuccess = { DecodeResult.Ok(it) }, onFailure = { DecodeResult.Invalid("malformed_json") })
}

private fun JSONObject.safeString(key: String, maxChars: Int): String =
    if (isNull(key)) "" else sanitizeText(opt(key) as? String, maxChars)

private fun JSONObject.safeLong(key: String): Long = if (isNull(key)) 0L else (opt(key) as? Number)?.toLong() ?: 0L

/** Decodes a `glance` response. Valid empty or expired payloads return `Ok(null)` (not a failure). */
fun decodeGlanceJson(json: String?, nowMs: Long): DecodeResult<GlancePayload?> {
    val obj =
        when (val parsed = parseJsonObject(json)) {
            is DecodeResult.Ok -> parsed.value
            is DecodeResult.Invalid -> return parsed
        }
    val expiresAt = obj.safeLong("expiresAt").coerceAtLeast(0L)
    if (expiresAt > 0L && expiresAt <= nowMs) return DecodeResult.Ok(null)
    val text = obj.safeString("text", EXT_MAX_GLANCE_CHARS)
    if (text.isEmpty()) return DecodeResult.Ok(null)
    return DecodeResult.Ok(GlancePayload(text = text, expiresAt = expiresAt))
}

private fun decodeRowsArray(arr: JSONArray?): List<CardRow> {
    if (arr == null) return emptyList()
    val rows = ArrayList<CardRow>(minOf(arr.length(), EXT_MAX_ROWS))
    val scanLimit = minOf(arr.length(), EXT_MAX_ROWS * 4)
    for (i in 0 until scanLimit) {
        if (rows.size >= EXT_MAX_ROWS) break
        val r = arr.optJSONObject(i) ?: continue
        val rowTitle = r.safeString("title", EXT_MAX_ROW_TITLE_CHARS)
        if (rowTitle.isEmpty()) continue
        val prog = if (!r.isNull("progress")) (r.opt("progress") as? Number)?.toInt()?.coerceIn(0, 100) else null
        val lines = ((r.opt("lines") as? Number)?.toInt() ?: 1).coerceIn(1, 3)
        rows +=
            CardRow(
                title = rowTitle,
                subtitle = r.safeString("subtitle", EXT_MAX_SUBTITLE_CHARS),
                value = r.safeString("value", EXT_MAX_ROW_VALUE_CHARS),
                symbol = sanitizeSymbol(r.opt("symbol") as? String),
                lines = lines,
                progress = prog,
                actionId = r.safeString("actionId", EXT_MAX_ACTION_ID_CHARS),
                inlineAction = r.optBoolean("inline", false),
                copyText = r.safeString("copyText", EXT_MAX_COPY_CHARS),
                sourceIndex = i,
            )
    }
    return rows
}

private fun decodeChipsArray(arr: JSONArray?): List<CardChip> {
    if (arr == null) return emptyList()
    val chips = ArrayList<CardChip>(minOf(arr.length(), EXT_MAX_CHIPS))
    val scanLimit = minOf(arr.length(), EXT_MAX_CHIPS * 4)
    for (i in 0 until scanLimit) {
        if (chips.size >= EXT_MAX_CHIPS) break
        val c = arr.optJSONObject(i) ?: continue
        val label = c.safeString("label", EXT_MAX_CHIP_CHARS)
        if (label.isEmpty()) continue
        chips +=
            CardChip(
                label = label,
                symbol = sanitizeSymbol(c.opt("symbol") as? String),
                actionId = c.safeString("actionId", EXT_MAX_ACTION_ID_CHARS),
                inlineAction = c.optBoolean("inline", false),
                copyText = c.safeString("copyText", EXT_MAX_COPY_CHARS),
                sourceIndex = i,
            )
    }
    return chips
}

private fun decodeBlock(o: JSONObject): CardBlock? =
    when (o.optString("type").trim().lowercase()) {
        "hero" -> {
            val value = o.safeString("value", EXT_MAX_HERO_VALUE_CHARS)
            val targetMs = o.safeLong("chronometerTargetMs").coerceAtLeast(0L)
            if (value.isEmpty() && targetMs == 0L) null
            else {
                val prog =
                    if (!o.isNull("progress")) (o.opt("progress") as? Number)?.toInt()?.coerceIn(0, 100) else null
                CardBlock.Hero(
                    value = value,
                    label = o.safeString("label", EXT_MAX_HERO_LABEL_CHARS),
                    detail = o.safeString("detail", EXT_MAX_SUBTITLE_CHARS),
                    badge = o.safeString("badge", EXT_MAX_ROW_VALUE_CHARS),
                    tone = ExtTone.of(o.opt("tone") as? String),
                    symbol = sanitizeSymbol(o.opt("symbol") as? String),
                    progress = prog,
                    chronometerTargetMs = targetMs,
                    countDown = o.optBoolean("countDown", true),
                )
            }
        }
        "columns" -> {
            val arr = o.optJSONArray("items") ?: return null
            val cols = ArrayList<StatCol>(minOf(arr.length(), EXT_MAX_COLUMNS))
            for (i in 0 until minOf(arr.length(), EXT_MAX_COLUMNS * 2)) {
                if (cols.size >= EXT_MAX_COLUMNS) break
                val c = arr.optJSONObject(i) ?: continue
                val label = c.safeString("label", 16)
                val value = c.safeString("value", 16)
                if (label.isEmpty() && value.isEmpty()) continue
                cols += StatCol(label = label, value = value, symbol = sanitizeSymbol(c.opt("symbol") as? String))
            }
            if (cols.size >= 2) CardBlock.Columns(cols) else null
        }
        "sparkline" -> {
            val arr = o.optJSONArray("values") ?: return null
            val pts = ArrayList<Float>(minOf(arr.length(), EXT_MAX_SPARKLINE_POINTS))
            for (i in 0 until minOf(arr.length(), EXT_MAX_SPARKLINE_POINTS)) {
                val n = (arr.opt(i) as? Number)?.toFloat() ?: continue
                if (n.isFinite()) pts += n
            }
            if (pts.size >= 2) {
                CardBlock.Sparkline(
                    values = pts,
                    bars = o.optString("style").trim().lowercase() == "bars",
                    minLabel = o.safeString("minLabel", 16),
                    maxLabel = o.safeString("maxLabel", 16),
                    altText = o.safeString("altText", EXT_MAX_SUBTITLE_CHARS),
                )
            } else null
        }
        "dots" -> {
            val arr = o.optJSONArray("values") ?: return null
            val vals = ArrayList<Int>(minOf(arr.length(), EXT_MAX_DOTS))
            for (i in 0 until minOf(arr.length(), EXT_MAX_DOTS)) {
                val v =
                    when (val raw = arr.opt(i)) {
                        is Boolean -> if (raw) 1 else 0
                        is Number -> raw.toInt().coerceIn(0, 3)
                        else -> continue
                    }
                vals += v
            }
            val labelsArr = o.optJSONArray("labels")
            val labels =
                if (labelsArr != null)
                    List(minOf(labelsArr.length(), vals.size)) { sanitizeText(labelsArr.opt(it) as? String, 4) }
                else emptyList()
            if (vals.isNotEmpty()) CardBlock.Dots(vals, labels, o.safeString("altText", EXT_MAX_SUBTITLE_CHARS))
            else null
        }
        "rows" -> decodeRowsArray(o.optJSONArray("items")).takeIf { it.isNotEmpty() }?.let(CardBlock::Rows)
        "chips" -> decodeChipsArray(o.optJSONArray("items")).takeIf { it.isNotEmpty() }?.let(CardBlock::Chips)
        "ring" -> {
            val v = (o.opt("value") as? Number)?.toInt()?.coerceIn(0, 100) ?: return null
            CardBlock.Ring(
                value = v,
                label = o.safeString("label", 16),
                text = o.safeString("text", 12).ifEmpty { "$v%" },
                subtext = o.safeString("subtext", 24),
                tone = ExtTone.of(o.opt("tone") as? String),
            )
        }
        "clock" -> {
            val h = ((o.opt("hour") as? Number)?.toInt() ?: 0).mod(24)
            val m = ((o.opt("minute") as? Number)?.toInt() ?: 0).mod(60)
            val day = ((o.opt("day") as? Number)?.toInt() ?: 0).coerceIn(0, 31)
            CardBlock.Clock(
                hour = h,
                minute = m,
                label = o.safeString("label", 16),
                day = day,
                showDate = o.optBoolean("showDate", day > 0),
            )
        }
        else -> null
    }

/**
 * Decodes a `card` / `now_card` response. Supports both the rich 6-block `"blocks": [...]` schema and simple top-level
 * `"rows"` / `"chips"`. If [allowExpired] is true (used for placed Home cards so offline/airplane mode doesn't blank
 * out a placed card), expired cards are still returned for dimmed stale display.
 */
fun decodeCardJson(
    json: String?,
    fallbackTitle: String,
    nowMs: Long,
    allowExpired: Boolean = false,
): DecodeResult<CardPayload?> {
    val obj =
        when (val parsed = parseJsonObject(json)) {
            is DecodeResult.Ok -> parsed.value
            is DecodeResult.Invalid -> return parsed
        }
    val expiresAt = obj.safeLong("expiresAt").coerceAtLeast(0L)
    if (!allowExpired && expiresAt > 0L && expiresAt <= nowMs) return DecodeResult.Ok(null)
    val title =
        obj.safeString("title", EXT_MAX_TITLE_CHARS).ifEmpty { sanitizeText(fallbackTitle, EXT_MAX_TITLE_CHARS) }
    val subtitle = obj.safeString("subtitle", EXT_MAX_SUBTITLE_CHARS)
    val footer = obj.safeString("footer", EXT_MAX_FOOTER_CHARS)
    val blocks = ArrayList<CardBlock>(EXT_MAX_BLOCKS)
    val blocksArr = obj.optJSONArray("blocks")
    if (blocksArr != null) {
        for (i in 0 until minOf(blocksArr.length(), EXT_MAX_BLOCKS * 2)) {
            if (blocks.size >= EXT_MAX_BLOCKS) break
            val b = blocksArr.optJSONObject(i)?.let(::decodeBlock) ?: continue
            blocks += b
        }
    } else {
        decodeRowsArray(obj.optJSONArray("rows")).takeIf { it.isNotEmpty() }?.let { blocks += CardBlock.Rows(it) }
        decodeChipsArray(obj.optJSONArray("chips")).takeIf { it.isNotEmpty() }?.let { blocks += CardBlock.Chips(it) }
    }
    if (subtitle.isEmpty() && blocks.isEmpty()) return DecodeResult.Ok(null)
    val colors =
        obj.optJSONObject("colors")?.let { cObj ->
            val bg = sanitizeHexColor(cObj.opt("bg") as? String)
            val text = sanitizeHexColor(cObj.opt("text") as? String)
            val accent = sanitizeHexColor(cObj.opt("accent") as? String)
            if (bg != null || text != null || accent != null) CardColors(bg, text, accent) else null
        }
    return DecodeResult.Ok(
        CardPayload(
            title = title,
            subtitle = subtitle,
            blocks = blocks,
            footer = footer,
            expiresAt = expiresAt,
            colors = colors,
        ),
    )
}

/** Decodes a `search` response. Returns at most [EXT_MAX_SEARCH_RESULTS] sanitized items. */
fun decodeSearchJson(json: String?): DecodeResult<List<SearchPayload>> {
    val obj =
        when (val parsed = parseJsonObject(json)) {
            is DecodeResult.Ok -> parsed.value
            is DecodeResult.Invalid -> return parsed
        }
    val arr = obj.optJSONArray("results") ?: return DecodeResult.Ok(emptyList())
    val out = ArrayList<SearchPayload>(minOf(arr.length(), EXT_MAX_SEARCH_RESULTS))
    val scanLimit = minOf(arr.length(), EXT_MAX_SEARCH_RESULTS * 4)
    for (i in 0 until scanLimit) {
        if (out.size >= EXT_MAX_SEARCH_RESULTS) break
        val item = arr.optJSONObject(i) ?: continue
        val title = item.safeString("title", EXT_MAX_ROW_TITLE_CHARS)
        if (title.isEmpty()) continue
        out +=
            SearchPayload(
                title = title,
                subtitle = item.safeString("subtitle", EXT_MAX_SUBTITLE_CHARS),
                value = item.safeString("value", EXT_MAX_ROW_VALUE_CHARS),
                symbol = sanitizeSymbol(item.opt("symbol") as? String),
                actionId = item.safeString("actionId", EXT_MAX_ACTION_ID_CHARS),
                copyText = item.safeString("copyText", EXT_MAX_COPY_CHARS),
                sourceIndex = i,
            )
    }
    return DecodeResult.Ok(out)
}

/**
 * Decides whether a drawer query [rawQuery] should be sent to a search extension with [prefix] and [prefixOnly].
 * Returns [SearchMatch] with the cleaned query and whether it matched via explicit prefix, or null if skipped.
 */
fun matchSearchQueryDetailed(rawQuery: String, prefix: String, prefixOnly: Boolean): SearchMatch? {
    val q = sanitizeText(rawQuery, EXT_MAX_QUERY_CHARS)
    if (q.isEmpty()) return null
    val p = sanitizePrefix(prefix)
    if (p.isNotEmpty()) {
        val lower = q.lowercase()
        if (lower.startsWith("$p ")) {
            val rest = q.substring(p.length + 1).trim()
            return rest.takeIf { it.isNotEmpty() }?.let { SearchMatch(it, viaPrefix = true) }
        }
    }
    if (prefixOnly) return null
    return q.takeIf { it.length >= 2 }?.let { SearchMatch(it, viaPrefix = false) }
}

fun matchSearchQuery(rawQuery: String, prefix: String, prefixOnly: Boolean): String? =
    matchSearchQueryDetailed(rawQuery, prefix, prefixOnly)?.query

/**
 * Prefix-only is the default for EVERY search extension. Extensions holding INTERNET can never opt into all-queries
 * streaming; no-internet extensions require explicit opt-in via [ExtPref.allowAllQueries].
 */
fun effectivePrefixOnly(meta: ExtMeta, pref: ExtPref): Boolean = meta.hasInternet || !pref.allowAllQueries

/** Effective search trigger prefix: custom override, else declared default, else letter-initial fallback. */
fun effectiveSearchPrefix(meta: ExtMeta, pref: ExtPref): String =
    sanitizePrefix(pref.searchPrefix).ifEmpty { meta.defaultPrefix }.ifEmpty { fallbackPrefix(meta.label) }

/** Whether [cap] is currently active for [ext] given allow-list [pref], cert pin, and network trust state. */
fun isCapEnabled(ext: ExtMeta, pref: ExtPref, cap: ExtCap): Boolean =
    pref.enabled &&
        cap in ext.caps &&
        cap in pref.grantedCaps &&
        (pref.trustedInternet || !ext.hasInternet) &&
        (pref.certSha256.isEmpty() || ext.certSha256 == pref.certSha256)

/**
 * Combines one or more 64-char SHA-256 certificate hex digests into a single deterministic 64-char pin. Single-signer
 * APKs keep their direct digest; multi-signer / APK Signature Scheme v3 rotated APKs hash the sorted comma-joined list
 * so the pin never exceeds 64 chars or trips truncation in [extPrefsFromJson].
 */
fun combineCertDigests(digests: List<String>): String {
    val clean = digests.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.sorted()
    if (clean.isEmpty()) return ""
    if (clean.size == 1) return clean[0]
    val md = java.security.MessageDigest.getInstance("SHA-256")
    return md.digest(clean.joinToString(",").toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}

/**
 * Trust-on-first-enable check: auto-disables an enabled extension if:
 * 1. Its signing certificate changed (e.g. uninstalled and replaced with a differently signed APK), OR
 * 2. It previously had no internet permission and a later update added INTERNET. Persists [ExtPref.revokedReason] so
 *    the warning survives activity recreation.
 */
fun reconcileTrust(meta: ExtMeta, pref: ExtPref): Pair<ExtPref, String?> {
    if (!pref.enabled) return pref to null
    if (pref.certSha256.isNotEmpty() && meta.certSha256 != pref.certSha256) {
        return pref.copy(enabled = false, revokedReason = EXT_REVOKE_CERT) to EXT_REVOKE_CERT
    }
    if (!pref.trustedInternet && meta.hasInternet) {
        return pref.copy(enabled = false, revokedReason = EXT_REVOKE_NETWORK) to EXT_REVOKE_NETWORK
    }
    return pref to null
}

/** Persists per-extension grants as a JSON object keyed by package name. */
fun extPrefsToJson(prefs: Map<String, ExtPref>): String {
    val root = JSONObject()
    for ((pkg, p) in prefs) {
        if (pkg.isBlank()) continue
        root.put(
            pkg,
            JSONObject().apply {
                put("enabled", p.enabled)
                put("grantedCaps", JSONArray().apply { p.grantedCaps.forEach { put(it.key) } })
                put("trustedInternet", p.trustedInternet)
                if (p.certSha256.isNotEmpty()) put("certSha256", p.certSha256)
                if (p.revokedReason.isNotEmpty()) put("revokedReason", p.revokedReason)
                if (p.allowAllQueries) put("allowAllQueries", true)
                if (p.searchPrefix.isNotEmpty()) put("searchPrefix", sanitizePrefix(p.searchPrefix))
            },
        )
    }
    return root.toString()
}

/** Decodes per-extension grants, dropping any corrupted entries cleanly. */
fun extPrefsFromJson(raw: String?): Map<String, ExtPref> {
    if (raw.isNullOrBlank()) return emptyMap()
    val root = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
    val out = LinkedHashMap<String, ExtPref>()
    val keys = root.keys()
    while (keys.hasNext()) {
        val pkg = keys.next()
        if (pkg.isBlank()) continue
        val obj = root.optJSONObject(pkg) ?: continue
        val granted = LinkedHashSet<ExtCap>()
        obj.optJSONArray("grantedCaps")?.let { arr ->
            for (i in 0 until arr.length()) ExtCap.of(arr.optString(i))?.let(granted::add)
        }
        out[pkg] =
            ExtPref(
                enabled = obj.optBoolean("enabled", false),
                grantedCaps = granted,
                trustedInternet = obj.optBoolean("trustedInternet", false),
                certSha256 = sanitizeText(obj.opt("certSha256") as? String, 128),
                revokedReason = sanitizeText(obj.opt("revokedReason") as? String, 32),
                allowAllQueries = obj.optBoolean("allowAllQueries", false),
                searchPrefix = sanitizePrefix(obj.opt("searchPrefix") as? String),
            )
    }
    return out
}

/** Snapshot of one `(pkg, cap)` slot's circuit-breaker health. */
data class BreakerStatus(
    val failures: Int = 0,
    val cooldownUntilMs: Long = 0L,
    val autoPaused: Boolean = false,
    val lastReason: String = "",
) {
    fun inCooldown(nowMs: Long) = !autoPaused && cooldownUntilMs > nowMs
}

/**
 * Per-`(package, capability)` circuit breaker with exponential backoff and automatic pause after
 * [EXT_FAILURES_TO_PAUSE] consecutive failures. Isolates failures per hook so a slow Search never trips Glance or Home
 * cards. Thread-safe and deterministic (takes [nowMs] explicitly for unit testing).
 */
class CircuitBreaker {
    private val states = HashMap<String, BreakerStatus>()

    private fun key(pkg: String, cap: ExtCap) = "$pkg:${cap.key}"

    @Synchronized
    fun allow(pkg: String, cap: ExtCap, nowMs: Long): Boolean {
        val s = states[key(pkg, cap)] ?: return true
        if (s.autoPaused) return false
        return nowMs >= s.cooldownUntilMs
    }

    @Synchronized
    fun recordSuccess(pkg: String, cap: ExtCap) {
        states.remove(key(pkg, cap))
    }

    @Synchronized
    fun recordFailure(pkg: String, cap: ExtCap, reason: String, nowMs: Long): BreakerStatus {
        val k = key(pkg, cap)
        val prev = states[k] ?: BreakerStatus()
        val count = prev.failures + 1
        val paused = count >= EXT_FAILURES_TO_PAUSE
        val cooldownMs =
            when (count) {
                1 -> 5_000L
                2 -> 30_000L
                3 -> 120_000L
                4 -> 600_000L
                else -> 0L
            }
        val next =
            BreakerStatus(
                failures = count,
                cooldownUntilMs = if (paused) Long.MAX_VALUE else nowMs + cooldownMs,
                autoPaused = paused,
                lastReason = sanitizeText(reason, 40),
            )
        states[k] = next
        return next
    }

    @Synchronized
    fun reset(pkg: String) {
        for (c in ExtCap.entries) states.remove(key(pkg, c))
    }

    @Synchronized fun status(pkg: String, cap: ExtCap): BreakerStatus = states[key(pkg, cap)] ?: BreakerStatus()

    /** Worst health status across all capabilities of [pkg], for Settings → Extensions display. */
    @Synchronized
    fun worstStatus(pkg: String): BreakerStatus {
        var worst = BreakerStatus()
        for (c in ExtCap.entries) {
            val s = states[key(pkg, c)] ?: continue
            if (s.autoPaused && !worst.autoPaused || s.failures > worst.failures) worst = s
        }
        return worst
    }
}
