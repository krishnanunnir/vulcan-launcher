package dev.vulcanlauncher.model

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

/** Store.data key holding the radial pie menu configuration as JSON. */
const val PIE_CONFIG_KEY = "pieConfig"

/** Supported radial slot counts for the one-handed Pie quick-launch menu. */
val PIE_SLOT_COUNTS = listOf(4, 6, 8)

/**
 * Configuration for the radial Pie quick-launch menu: [slotCount] (4, 6, or 8) and [slots] holding launcher action
 * codes (`"app:pkg/cls/user"`, `"shortcut:..."`, `"url:..."`, or a built-in action code; `""` means auto-fill).
 */
data class PieConfig(val slotCount: Int = 6, val slots: List<String> = emptyList())

/** Snaps [n] to the nearest supported count in [PIE_SLOT_COUNTS]. */
fun normalizePieSlotCount(n: Int): Int =
    when {
        n <= 4 -> 4
        n >= 8 -> 8
        n == 6 -> 6
        n < 6 -> 4
        else -> 8
    }

/** Encodes [config] into compact JSON for [PIE_CONFIG_KEY]. */
fun encodePieConfig(config: PieConfig): String {
    val count = normalizePieSlotCount(config.slotCount)
    val arr = JSONArray()
    for (i in 0 until count) {
        arr.put(config.slots.getOrNull(i).orEmpty().trim())
    }
    return JSONObject().put("slots", count).put("items", arr).toString()
}

/** Decodes [raw] JSON into a bounded [PieConfig]; returns defaults on null or corrupt input. */
fun decodePieConfig(raw: String?): PieConfig {
    if (raw.isNullOrBlank()) return PieConfig()
    return runCatching {
            val o = JSONObject(raw)
            val count = normalizePieSlotCount(o.optInt("slots", 6))
            val arr = o.optJSONArray("items")
            val items =
                List(count) { idx ->
                    val v = arr?.opt(idx)
                    if (v is String) v.trim().take(256) else ""
                }
            PieConfig(count, items)
        }
        .getOrDefault(PieConfig())
}

/**
 * Produces exactly [PieConfig.slotCount] action codes: keeps each user-assigned slot in place, and fills any blank
 * slots with top [frequentAppKeys] not already present in the pie.
 */
fun resolvePieSlots(config: PieConfig, frequentAppKeys: List<String>): List<String> {
    val count = normalizePieSlotCount(config.slotCount)
    val base = List(count) { i -> config.slots.getOrNull(i).orEmpty() }.toMutableList()
    val used = base.filter { it.isNotEmpty() }.toMutableSet()
    val fallback = frequentAppKeys.asSequence().map { "app:$it" }.filter { it !in used }.iterator()
    for (i in base.indices) {
        if (base[i].isEmpty() && fallback.hasNext()) {
            val next = fallback.next()
            base[i] = next
            used.add(next)
        }
    }
    return base
}

/**
 * Clamps a pie menu's center ([touchX], [touchY]) inside the viewport ([width] × [height]) with [outerRadius] and
 * [margin] so no icon or rim clips past the screen edges or system bars.
 */
fun pieCenter(
    touchX: Float,
    touchY: Float,
    width: Float,
    height: Float,
    outerRadius: Float,
    margin: Float,
    topInset: Float,
    bottomInset: Float,
): Pair<Float, Float> {
    val minX = outerRadius + margin
    val maxX = width - outerRadius - margin
    val cx = if (minX <= maxX) touchX.coerceIn(minX, maxX) else width / 2f
    val minY = topInset + outerRadius + margin
    val maxY = height - bottomInset - outerRadius - margin
    val cy = if (minY <= maxY) touchY.coerceIn(minY, maxY) else (topInset + height - bottomInset) / 2f
    return cx to cy
}

/** Center coordinates of slot [index] (`0` at 12 o'clock, proceeding clockwise) on a ring of [ringRadius]. */
fun pieSlotCenter(cx: Float, cy: Float, ringRadius: Float, index: Int, count: Int): Pair<Float, Float> {
    val n = maxOf(1, count)
    val angle = -PI / 2.0 + (2.0 * PI * index / n)
    return (cx + ringRadius * cos(angle).toFloat()) to (cy + ringRadius * sin(angle).toFloat())
}

/**
 * Hit-tests pointer offset ([dx], [dy]) from the pie center against [count] clockwise sectors starting at 12 o'clock.
 * Returns `-1` inside [deadzoneRadius] or past [maxRadius].
 */
fun pieHitSlot(dx: Float, dy: Float, deadzoneRadius: Float, maxRadius: Float, count: Int): Int {
    if (count <= 0) return -1
    val dist = hypot(dx, dy)
    if (dist < deadzoneRadius || dist > maxRadius) return -1
    val sector = (2.0 * PI) / count
    // Shift angle so 12 o'clock (-PI/2) is the center of sector 0.
    var shifted = atan2(dy.toDouble(), dx.toDouble()) + PI / 2.0 + sector / 2.0
    shifted = ((shifted % (2.0 * PI)) + (2.0 * PI)) % (2.0 * PI)
    return (shifted / sector).toInt().coerceIn(0, count - 1)
}
