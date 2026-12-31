package dev.vulcanlauncher.icons

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.media.ExifInterface
import android.net.Uri
import android.provider.Settings
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.Looks
import dev.vulcanlauncher.model.NightMode
import dev.vulcanlauncher.model.isNight
import dev.vulcanlauncher.model.isNightSun
import dev.vulcanlauncher.model.labelOrder
import dev.vulcanlauncher.model.nightMode
import dev.vulcanlauncher.model.sunTimes
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

val SHAPES =
    listOf(
        "system",
        "circle",
        "square",
        "rounded",
        "squircle",
        "teardrop",
        "pebble",
        "flower",
        "vessel",
        "tapered",
        "crop",
        "pentagon",
        "hexagon",
        "heptagon",
        "octagon",
    )
val SHAPE_NAMES =
    listOf(
        R.string.shape_system,
        R.string.shape_circle,
        R.string.shape_square,
        R.string.shape_rounded,
        R.string.shape_squircle,
        R.string.shape_teardrop,
        R.string.shape_pebble,
        R.string.shape_flower,
        R.string.shape_vessel,
        R.string.shape_tapered,
        R.string.shape_crop,
        R.string.shape_pentagon,
        R.string.shape_hexagon,
        R.string.shape_heptagon,
        R.string.shape_octagon,
    )

private val shapeOutlines = java.util.concurrent.ConcurrentHashMap<String, List<Pair<Float, Float>>>()

/** Outline of [shape] as points in the unit square, or null for "system" (keep the OS mask). */
fun shapeOutline(shape: String): List<Pair<Float, Float>>? {
    if (shape == "system") return null
    shapeOutlines[shape]?.let {
        return it
    }
    val out =
        when (shape) {
            "circle" -> roundedSquare(0.5f, 0.5f, 0.5f, 0.5f)
            "square" -> roundedSquare(0f, 0f, 0f, 0f)
            "rounded" -> roundedSquare(0.2f, 0.2f, 0.2f, 0.2f)
            "teardrop" -> roundedSquare(0.5f, 0.5f, 0f, 0.5f)
            "tapered" -> roundedSquare(0.12f, 0.12f, 0.4f, 0.4f)
            "crop" -> listOf(0f to 0f, 0.75f to 0f, 1f to 0.25f, 1f to 1f, 0f to 1f)
            "squircle" -> superellipse(4.0, 4.0)
            "vessel" -> superellipse(2.0, 5.0)
            "pebble" -> polar { 0.92f + 0.08f * cos(2 * it - 0.7f) }
            "flower" -> polar { 0.92f + 0.08f * cos(8 * it) }
            "pentagon" -> polygon(5)
            "hexagon" -> polygon(6)
            "heptagon" -> polygon(7)
            "octagon" -> polygon(8)
            else -> cornered(customCorners(shape)?.map { (style, n) -> style to n / 100f } ?: return null)
        }
    shapeOutlines[shape] = out
    return out
}

/** Corner radii clockwise from top-left, as a fraction of the side. */
private fun roundedSquare(tl: Float, tr: Float, br: Float, bl: Float) =
    cornered(listOf('r' to tl, 'r' to tr, 'r' to br, 'r' to bl))

/**
 * A square whose corners, clockwise from top-left, are each round ('r'), squircle ('s': a superellipse quarter, as
 * "squircle") or cut ('c') over a fraction of the side.
 */
private fun cornered(corners: List<Pair<Char, Float>>): List<Pair<Float, Float>> =
    corners.flatMapIndexed { i, (style, r) ->
        val (cx, cy) = listOf(r to r, 1 - r to r, 1 - r to 1 - r, r to 1 - r)[i]
        if (r == 0f) listOf(listOf(0f to 0f, 1f to 0f, 1f to 1f, 0f to 1f)[i])
        else
            (0..16 step if (style == 'c') 16 else 1).map { s ->
                val a = PI + i * PI / 2 + s * PI / 2 / 16 // top-left arc starts pointing left
                val e = if (style == 's') 0.5 else 1.0
                (cx + r * sign(cos(a)) * abs(cos(a)).pow(e)).toFloat() to
                    (cy + r * sign(sin(a)) * abs(sin(a)).pow(e)).toFloat()
            }
    }

/** Corner styles of a custom shape: round, squircle, cut. */
const val CORNER_STYLES = "rsc"

private val CORNER = Regex("([rsc])(\\d{1,2})")

/**
 * The corners of a custom shape value, clockwise from top-left: style ([CORNER_STYLES]) and size in percent of the side
 * (0–50), as in "custom:r30,r30,s20,c0". Null when [shape] isn't one.
 */
fun customCorners(shape: String): List<Pair<Char, Int>>? {
    if (!shape.startsWith("custom:")) return null
    val corners =
        shape.removePrefix("custom:").split(",").map {
            val m = CORNER.matchEntire(it) ?: return null
            m.groupValues[1][0] to m.groupValues[2].toInt()
        }
    return corners.takeIf { it.size == 4 && it.all { (_, n) -> n <= 50 } }
}

/** The shape value of [corners] (see [customCorners]). */
fun customShape(corners: List<Pair<Char, Int>>) = "custom:" + corners.joinToString(",") { (style, n) -> "$style$n" }

/** Superellipse with exponent [top] for the upper half and [bottom] for the lower half. */
private fun superellipse(top: Double, bottom: Double) =
    (0 until 64).map { s ->
        val a = 2 * PI * s / 64
        val c = cos(a)
        val si = sin(a)
        val n = if (si < 0) top else bottom
        (0.5 + 0.5 * sign(c) * abs(c).pow(2 / n)).toFloat() to (0.5 + 0.5 * sign(si) * abs(si).pow(2 / n)).toFloat()
    }

/** Shape from a radius function (1 = touches the edge) of the angle. */
private fun polar(r: (Float) -> Float) =
    (0 until 96).map { s ->
        val a = (2 * PI * s / 96).toFloat()
        0.5f + 0.5f * r(a) * cos(a) to 0.5f + 0.5f * r(a) * sin(a)
    }

private fun polygon(n: Int) =
    (0 until n).map { k ->
        val a = -PI / 2 + 2 * PI * k / n
        (0.5 + 0.5 * cos(a)).toFloat() to (0.5 + 0.5 * sin(a)).toFloat()
    }

fun outlinePath(outline: List<Pair<Float, Float>>, b: Rect) =
    Path().apply {
        outline.forEachIndexed { i, (x, y) ->
            val px = b.left + x * b.width()
            val py = b.top + y * b.height()
            if (i == 0) moveTo(px, py) else lineTo(px, py)
        }
        close()
    }

/** [shape] as a path filling [b]; "system" is the device's own icon mask. */
fun shapePath(shape: String, b: Rect): Path =
    shapeOutline(shape)?.let { outlinePath(it, b) }
        ?: Path(AdaptiveIconDrawable(ColorDrawable(0), ColorDrawable(0)).apply { bounds = b }.iconMask)

/**
 * The inset that scales a legacy or pack icon whose visible part is [iconExtent] of its box to [shapeExtent], the
 * visible extent of the shape adaptive icons are clipped to, so both show at one size (#322). Clamped so a tiny icon
 * isn't blown up past 1.5× or a full one shrunk away.
 */
fun normalInset(iconExtent: Float, shapeExtent: Float) = ((1 - shapeExtent / iconExtent) / 2).coerceIn(-0.25f, 0.4f)

/**
 * Size of the visible content of an [n]×[n] alpha map (row-major) as a fraction of the box: the larger of its width and
 * height. Null when the icon is fully transparent.
 */
fun visibleExtent(alpha: List<Int>, n: Int): Float? {
    var l = n
    var t = n
    var r = -1
    var b = -1
    for (y in 0 until n) for (x in 0 until n) if (alpha[y * n + x] > 24) {
        if (x < l) l = x
        if (x > r) r = x
        if (y < t) t = y
        if (y > b) b = y
    }
    if (r < 0) return null
    return maxOf(r - l + 1, b - t + 1) / n.toFloat()
}

/** Zero-boxing [visibleExtent] directly on ARGB pixels. */
private fun visibleExtentPx(px: IntArray, n: Int): Float? {
    var l = n
    var t = n
    var r = -1
    var b = -1
    for (y in 0 until n) {
        val row = y * n
        for (x in 0 until n) if (px[row + x] ushr 24 > 24) {
            if (x < l) l = x
            if (x > r) r = x
            if (y < t) t = y
            if (y > b) b = y
        }
    }
    if (r < 0) return null
    return maxOf(r - l + 1, b - t + 1) / n.toFloat()
}

/**
 * How a legacy icon fills its shape: scaled so its visible part ([extent] of its box) just covers the shape, its edge
 * stretched out over whatever the shape shows past it ([extendEdge]), on [color]; [peel] clears a system plate off it
 * first.
 */
data class LegacyFill(val color: Int, val extent: Float, val peel: Boolean = false)

/** The circle as an [n]×[n] mask: [legacyFill]'s default shape, the one that crops an icon the most. */
fun circleMask(n: Int) =
    BooleanArray(n * n) { i -> Math.hypot(i % n - (n - 1) / 2.0, i / n - (n - 1) / 2.0) <= n / 2.0 }

/**
 * How to reshape a legacy icon, from its [n]×[n] ARGB pixels (row-major), to fill [shape] (an [n]×[n] mask of the
 * shape's visible area). It fills when the icon is itself an icon shape (a square, squircle or circle) that, scaled to
 * cover [shape], loses only background: nothing of its art (a letter, a figure) reaches what the shape cuts off. Null
 * for any other icon (a mascot, a cut-out logo, art to its edge, a wide banner): it goes on a plate instead. As Nova
 * 8.9.4 reshapes them, measured on 324 F-Droid icons (#92).
 */
fun legacyFill(px: IntArray, n: Int, shape: BooleanArray = circleMask(n)): LegacyFill? {
    val outer = solidEdge(px, n)?.let { (fill, extent) -> LegacyFill(fill, extent) }
    val fills = { a: IntArray, f: LegacyFill, solid: (Int) -> Boolean ->
        iconBody(a, n, solid) && keepsArt(a, n, f.extent, shape)
    }
    // A white plate with a solid icon inside: the system's (EMUI puts every unthemed icon on one, #92). Peel it, and
    // fill the shape on the inner icon's own edge colour, if that icon is an icon shape, not a mark on the plate.
    // Don't peel a normal white icon with transparent margins (extent < 0.85), or a monochrome black-on-white emblem
    // (Food You, #259): filling the shape black erases its silhouette and leaves only its white cutouts.
    if (
        outer == null ||
            (outer.color shr 16 and 0xFF >= 230 && outer.color shr 8 and 0xFF >= 230 && outer.color and 0xFF >= 230)
    ) {
        val extent = visibleExtentPx(px, n)
        if (extent != null && extent >= 0.85f) {
            val inner = px.copyOf().also { peelPlate(it, n) }
            fun opaque(a: IntArray): Int {
                var count = 0
                for (p in a) if (p ushr 24 > 200) count++
                return count
            }
            fun hasColor(a: IntArray): Boolean {
                var total = 0
                var colored = 0
                for (p in a) {
                    if (p ushr 24 <= 200) continue
                    total++
                    val r = p shr 16 and 0xFF
                    val g = p shr 8 and 0xFF
                    val b = p and 0xFF
                    if (maxOf(r, g, b) - minOf(r, g, b) >= 24) colored++
                }
                return total > 0 && colored * 50 >= total
            }
            fun plateOpaque(a: IntArray): Int {
                var count = 0
                for (p in a) {
                    if (p ushr 24 <= 200) continue
                    val r = p shr 16 and 0xFF
                    val g = p shr 8 and 0xFF
                    val b = p and 0xFF
                    val mn = minOf(r, g, b)
                    if (mn >= 0xD8 && maxOf(r, g, b) - mn <= 16) count++
                }
                return count
            }
            val innerOpaque = opaque(inner)
            val peeled =
                solidEdge(inner, n, n / 32)
                    ?.takeIf {
                        it.second < extent * 0.9f &&
                            opaque(px) - innerOpaque >= n * n / 4 &&
                            hasColor(inner) &&
                            // A hollow coloured outline around a white interior is a mark on the plate, not a solid
                            // icon.
                            plateOpaque(inner) * 8 <= innerOpaque
                    }
                    ?.let { (fill, e) -> LegacyFill(fill, e, peel = true) }
            if (peeled != null && iconBody(inner, n) { it != 0 }) {
                // Judged as drawn, without the rim the plate blended into it (reshaped() peels with a grow too).
                val drawn = px.copyOf().also { peelPlate(it, n, grow = maxOf(1, n / 48)) }
                if (keepsArt(drawn, n, peeled.extent, shape)) return peeled
            }
        }
    }
    if (outer != null) return outer.takeIf { fills(px, it) { p -> p ushr 24 >= 250 } }
    // (An icon shape is opaque: a see-through one would show through its stretched edge, so it goes on a plate.)
    // No one edge colour (a gradient, a two-tone split, a photo to its edge): on the mean of its edge.
    val ring = edgeRing(px, n) ?: return null
    var sr = 0
    var sg = 0
    var sb = 0
    for (c in ring) {
        sr += c shr 16 and 0xFF
        sg += c shr 8 and 0xFF
        sb += c and 0xFF
    }
    val fill =
        LegacyFill(
            0xFF shl 24 or ((sr / ring.size) shl 16) or ((sg / ring.size) shl 8) or (sb / ring.size),
            visibleExtentPx(px, n) ?: return null,
        )
    return fill.takeIf { fills(px, it) { p -> p ushr 24 >= 250 } }
}

/**
 * The plate for a legacy icon that can't fill its shape: a pale tint of its main colour (the middle of its most common
 * hue, 46% into white), or white when it has little colour or a warm one (red, orange, brown), as Nova's plates are.
 */
fun plateTint(px: IntArray, n: Int): Int {
    var opaqueCount = 0
    var colouredCount = 0
    val chromaSum = IntArray(12)
    val bucketCount = IntArray(12)
    val firstSeen = IntArray(12) { Int.MAX_VALUE }
    var seenOrder = 0
    for (c in px) {
        if (c ushr 24 <= 200) continue
        opaqueCount++
        val r = c shr 16 and 0xFF
        val g = c shr 8 and 0xFF
        val b = c and 0xFF
        val chroma = maxOf(r, g, b) - minOf(r, g, b)
        if (chroma < 48) continue
        colouredCount++
        val bucket = ((hue(c) + 15) % 360) / 30
        if (firstSeen[bucket] == Int.MAX_VALUE) firstSeen[bucket] = seenOrder++
        chromaSum[bucket] += chroma
        bucketCount[bucket]++
    }
    if (colouredCount < maxOf(opaqueCount / 5, 1)) return android.graphics.Color.WHITE
    var best = 0
    var bestSum = -1
    for (b in 0 until 12) {
        if (bucketCount[b] == 0) continue
        if (chromaSum[b] > bestSum || (chromaSum[b] == bestSum && firstSeen[b] < firstSeen[best])) {
            bestSum = chromaSum[b]
            best = b
        }
    }
    val cnt = bucketCount[best]
    val rs = IntArray(cnt)
    val gs = IntArray(cnt)
    val bs = IntArray(cnt)
    var k = 0
    for (c in px) {
        if (c ushr 24 <= 200) continue
        val r = c shr 16 and 0xFF
        val g = c shr 8 and 0xFF
        val b = c and 0xFF
        if (maxOf(r, g, b) - minOf(r, g, b) < 48) continue
        if (((hue(c) + 15) % 360) / 30 == best) {
            rs[k] = r
            gs[k] = g
            bs[k] = b
            k++
        }
    }
    java.util.Arrays.sort(rs)
    java.util.Arrays.sort(gs)
    java.util.Arrays.sort(bs)
    val mid = cnt / 2
    val c = 0xFF shl 24 or (rs[mid] shl 16) or (gs[mid] shl 8) or bs[mid]
    if (hue(c) < 45 || hue(c) >= 345) return android.graphics.Color.WHITE
    fun tint(v: Int) = 255 - (255 - v) * 46 / 100
    return 0xFF shl 24 or (tint(rs[mid]) shl 16) or (tint(gs[mid]) shl 8) or tint(bs[mid])
}

/** Hue of an RGB colour in degrees, 0 until 360. */
fun hue(c: Int): Int {
    val r = c shr 16 and 0xFF
    val g = c shr 8 and 0xFF
    val b = c and 0xFF
    val max = maxOf(r, g, b)
    val d = (max - minOf(r, g, b)).toFloat()
    if (d == 0f) return 0
    val h =
        when (max) {
            r -> (g - b) / d
            g -> 2 + (b - r) / d
            else -> 4 + (r - g) / d
        } * 60
    return ((h + 360) % 360).toInt()
}

/** Visible size of a plated legacy icon, as a part of the shape: Nova's plates measure 0.62 to 0.66. */
const val PLATE_FILL = 0.64f

private fun powFast(x: Double, e: Double): Double =
    when (e) {
        2.0 -> x * x
        3.0 -> x * x * x
        4.0 -> {
            val x2 = x * x
            x2 * x2
        }
        6.0 -> {
            val x3 = x * x * x
            x3 * x3
        }
        12.0 -> {
            val x3 = x * x * x
            val x6 = x3 * x3
            x6 * x6
        }
        else -> x.pow(e)
    }

private val BODY_EXPONENTS = doubleArrayOf(2.0, 2.5, 3.0, 4.0, 6.0, 12.0)

/**
 * Whether [solid] pixels make an icon shape: about as wide as tall, and close to a superellipse in their box (one of a
 * circle, squircle, rounded or plain square). Not a figure, letters, a shield, a speech bubble or a banner.
 */
private fun iconBody(px: IntArray, n: Int, solid: (Int) -> Boolean): Boolean {
    var t = n
    var b = -1
    var l = n
    var r = -1
    for (i in px.indices) if (solid(px[i])) {
        val x = i % n
        val y = i / n
        if (y < t) t = y
        b = y
        if (x < l) l = x
        if (x > r) r = x
    }
    if (b < 0) return false
    val bw = r - l + 1
    val bh = b - t + 1
    val w = bw.toFloat()
    val h = bh.toFloat()
    if (w / h !in 0.88f..1.14f) return false
    val us = DoubleArray(bw) { abs((it + 0.5f) / w * 2 - 1).toDouble() }
    val vs = DoubleArray(bh) { abs((it + 0.5f) / h * 2 - 1).toDouble() }
    val uPow = DoubleArray(bw)
    val vPow = DoubleArray(bh)
    val onGrid = BooleanArray(bw * bh)
    for (dy in 0 until bh) {
        val srcRow = (t + dy) * n + l
        val dstRow = dy * bw
        for (dx in 0 until bw) onGrid[dstRow + dx] = solid(px[srcRow + dx])
    }
    for (e in BODY_EXPONENTS) {
        for (dx in 0 until bw) uPow[dx] = powFast(us[dx], e)
        for (dy in 0 until bh) vPow[dy] = powFast(vs[dy], e)
        var both = 0
        var either = 0
        for (dy in 0 until bh) {
            val vp = vPow[dy]
            val row = dy * bw
            for (dx in 0 until bw) {
                val inShape = uPow[dx] + vp <= 1.0
                val on = onGrid[row + dx]
                if (inShape && on) both++
                if (inShape || on) either++
            }
        }
        if (both >= ICON_BODY * either) return true
    }
    return false
}

/** How close (intersection over union) an icon's outline must be to a superellipse to be an icon shape. */
const val ICON_BODY = 0.92f

private val RING_DX = FloatArray(96) { cos(it * PI / 48).toFloat() }
private val RING_DY = FloatArray(96) { sin(it * PI / 48).toFloat() }

/**
 * The edge colour at 96 angles round an [n]×[n] icon: in from the box's corner to the first solid pixel, then past its
 * anti-aliasing. Null when a ray finds none.
 */
private fun edgeRing(px: IntArray, n: Int): IntArray? {
    val c = (n - 1) / 2f
    val skip = n / 32
    val rMax = n * 3 / 4
    val out = IntArray(96)
    for (k in 0 until 96) {
        val dx = RING_DX[k]
        val dy = RING_DY[k]
        var hit = -1
        for (r in rMax downTo 0) {
            val x = Math.round(c + dx * r)
            val y = Math.round(c + dy * r)
            if (x in 0 until n && y in 0 until n && px[y * n + x] ushr 24 > 200) {
                hit = r
                break
            }
        }
        if (hit < 0) return null
        val r2 = maxOf(hit - skip, 0)
        out[k] = px[Math.round(c + dy * r2) * n + Math.round(c + dx * r2)]
    }
    return out
}

private fun diff(a: Int, b: Int) =
    abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF)) +
        abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)) +
        abs((a and 0xFF) - (b and 0xFF))

/**
 * Whether an icon of visible [extent], scaled to just cover [shape] (1.04 of it), loses only background: of its solid
 * pixels the shape cuts off, almost none (a thousandth of the icon, a stray shadow pixel) differ from its edge colour
 * at their angle. Any letter, figure or line that reaches the cut puts the icon on a plate: that strict a bound matched
 * Nova best on the #92 corpus (267 of 324 icons, against 244 with no art check).
 */
private fun keepsArt(px: IntArray, n: Int, extent: Float, shape: BooleanArray): Boolean {
    val ring = edgeRing(px, n) ?: return false
    val c = (n - 1) / 2f
    val s = 1.04f / extent
    val limit = n * n / 1000
    var art = 0
    var holes = 0
    val invStep = 48.0 / PI
    for (y in 0 until n) {
        val row = y * n
        val dy = (y - c).toDouble()
        val v = Math.round(c + (y - c) * s)
        val vIn = v in 0 until n
        val vRow = v * n
        for (x in 0 until n) {
            val p = px[row + x]
            val u = Math.round(c + (x - c) * s)
            val inside = vIn && u in 0 until n && shape[vRow + u]
            if (p ushr 24 < 250) {
                // A transparent/semi-transparent cutout inside the shape would be erased by extendEdge(). Ignore one
                // boundary pixel for anti-aliasing and a peeled rim that rounds past the shape edge.
                val inner =
                    inside &&
                        u in 1 until n - 1 &&
                        v in 1 until n - 1 &&
                        shape[vRow + u - 1] &&
                        shape[vRow + u + 1] &&
                        shape[vRow - n + u] &&
                        shape[vRow + n + u]
                if (inner && ++holes > limit) return false
                continue
            }
            if (inside) continue
            val k = Math.floorMod(Math.round(Math.atan2(dy, (x - c).toDouble()) * invStep).toInt(), 96)
            if (diff(p, ring[k]) > 120 && ++art > limit) return false
        }
    }
    return true
}

/**
 * Fills, in place, every pixel of an [n]×[n] icon layer that isn't fully solid with the icon's colour just inside its
 * edge, toward the middle: the edge stretched outward, so a gradient carries on to the shape's edge. Its anti-aliasing
 * and drop shadow go with it.
 */
fun extendEdge(px: IntArray, n: Int) {
    val src = px.copyOf()
    val c = (n - 1) / 2f
    val skip = maxOf(n / 32, 1)
    for (y in 0 until n) {
        val row = y * n
        val dy = c - y
        val dy2 = dy * dy
        for (x in 0 until n) {
            if (src[row + x] ushr 24 >= 250) continue
            val dx = c - x
            val len = kotlin.math.sqrt(dx * dx + dy2).coerceAtLeast(1f)
            val ux = dx / len
            val uy = dy / len
            val steps = len.toInt()
            var hit = -1
            var hitPx = 0
            var fx = x + 0.5f
            var fy = y + 0.5f
            for (s in 0..steps) {
                val p = fy.toInt() * n + fx.toInt()
                val cur = src[p]
                if (cur ushr 24 >= 250) {
                    hit = s
                    hitPx = cur
                    break
                }
                fx += ux
                fy += uy
            }
            if (hit < 0) continue // no solid pixel toward the middle: an empty layer
            val s = minOf(hit + skip, steps)
            val q = src[(y + uy * s + 0.5f).toInt() * n + (x + ux * s + 0.5f).toInt()]
            px[row + x] = if (q ushr 24 >= 250) q else hitPx
        }
    }
}

/**
 * Clears an icon's white plate in place: the light grey, white and see-through pixels reachable from its border, so
 * white marks inside the icon on it stay. [grow] more pixels go inward from there: the icon's edge blended into the
 * plate, opaque and tinted, which showed as a light seam once the shape is filled in the icon's own colour.
 */
fun peelPlate(px: IntArray, n: Int, grow: Int = 0) {
    val total = n * n
    val seen = BooleanArray(total)
    val todo = IntArray(total)
    var head = 0
    var tail = 0
    fun enqueue(p: Int) {
        if (!seen[p]) {
            seen[p] = true
            todo[tail++] = p
        }
    }
    for (i in 0 until n) {
        enqueue(i)
        enqueue((n - 1) * n + i)
        enqueue(i * n)
        enqueue(i * n + n - 1)
    }
    val edge = if (grow > 0) IntArray(total) else null
    var edgeLen = 0
    while (head < tail) {
        val p = todo[head++]
        val c = px[p]
        val isPlate =
            if (c ushr 24 <= 200) true
            else {
                val r = c shr 16 and 0xFF
                val g = c shr 8 and 0xFF
                val b = c and 0xFF
                val mn = minOf(r, g, b)
                mn >= 0xD8 && maxOf(r, g, b) - mn <= 16
            }
        if (!isPlate) {
            if (edge != null) edge[edgeLen++] = p
            continue
        }
        px[p] = 0
        val x = p % n
        if (x > 0) enqueue(p - 1)
        if (x < n - 1) enqueue(p + 1)
        if (p >= n) enqueue(p - n)
        if (p + n < total) enqueue(p + n)
    }
    if (grow > 0 && edge != null) {
        var cur: IntArray = edge
        var curLen = edgeLen
        var next = IntArray(total)
        repeat(grow) {
            var nextLen = 0
            for (idx in 0 until curLen) {
                val p = cur[idx]
                px[p] = 0
                val x = p % n
                if (x > 0 && !seen[p - 1]) {
                    seen[p - 1] = true
                    next[nextLen++] = p - 1
                }
                if (x < n - 1 && !seen[p + 1]) {
                    seen[p + 1] = true
                    next[nextLen++] = p + 1
                }
                if (p >= n && !seen[p - n]) {
                    seen[p - n] = true
                    next[nextLen++] = p - n
                }
                if (p + n < total && !seen[p + n]) {
                    seen[p + n] = true
                    next[nextLen++] = p + n
                }
            }
            val tmp = cur
            cur = next
            next = tmp
            curLen = nextLen
        }
    }
}

/** [legacyFill] without the plate peeling: the one colour of the icon's outer edge, and its visible extent. */
private fun solidEdge(px: IntArray, n: Int, skip: Int = 0): Pair<Int, Float>? {
    val edge = IntArray(n * 4)
    var count = 0
    // The first and last solid pixel of each row and column: the icon's outer edge, whatever its outline. [skip]
    // pixels further in, past an opaque blend into a peeled plate.
    for (y in 0 until n) {
        val row = y * n
        for (x in 0 until n) if (px[row + x] ushr 24 > 200) {
            edge[count++] = px[row + minOf(x + skip, n - 1)]
            break
        }
        for (x in n - 1 downTo 0) if (px[row + x] ushr 24 > 200) {
            edge[count++] = px[row + maxOf(x - skip, 0)]
            break
        }
    }
    for (x in 0 until n) {
        for (y in 0 until n) if (px[y * n + x] ushr 24 > 200) {
            edge[count++] = px[minOf(y + skip, n - 1) * n + x]
            break
        }
        for (y in n - 1 downTo 0) if (px[y * n + x] ushr 24 > 200) {
            edge[count++] = px[maxOf(y - skip, 0) * n + x]
            break
        }
    }
    if (count < n) return null
    // Each channel's median: anti-aliasing and a stray highlight don't pull it off the plate's colour.
    val ch = IntArray(count)
    fun median(shift: Int): Int {
        for (i in 0 until count) ch[i] = edge[i] shr shift and 0xFF
        java.util.Arrays.sort(ch)
        return ch[count / 2]
    }
    val r = median(16)
    val g = median(8)
    val b = median(0)
    var close = 0
    for (i in 0 until count) {
        val p = edge[i]
        if (abs((p shr 16 and 0xFF) - r) + abs((p shr 8 and 0xFF) - g) + abs((p and 0xFF) - b) < 60) close++
    }
    if (close < count * 0.85f) return null
    val extent = visibleExtentPx(px, n) ?: return null
    return (0xFF shl 24 or (r shl 16) or (g shl 8) or b) to extent
}

/** "ComponentInfo{pkg/cls}" or "pkg/cls" from an icon pack's appfilter.xml → "pkg/cls", expanding a relative ".cls". */
fun parseComponent(s: String): String? {
    val inner = (if ("{" in s) s.substringAfter("{").substringBefore("}") else s).trim()
    val pkg = inner.substringBefore("/").trim()
    val cls = inner.substringAfter("/", "").trim()
    if (pkg.isEmpty() || cls.isEmpty() || cls == ".") return null
    return "$pkg/" + if (cls.startsWith(".")) pkg + cls else cls
}

/** Draws an adaptive icon's layers clipped to [outline] instead of the system mask. */
class ShapedIcon(private val icon: AdaptiveIconDrawable, private val outline: List<Pair<Float, Float>>) : Drawable() {
    private var path = Path()

    override fun onBoundsChange(b: Rect) {
        path = outlinePath(outline, b)
        // Adaptive layers are 108dp with a 72dp visible window, so they extend 25% past each edge.
        val layer = Rect(b).apply { inset(-b.width() / 4, -b.height() / 4) }
        icon.background?.bounds = layer
        icon.foreground?.bounds = layer
    }

    override fun draw(canvas: Canvas) {
        canvas.save()
        canvas.clipPath(path)
        icon.background?.draw(canvas)
        icon.foreground?.draw(canvas)
        canvas.restore()
    }

    override fun getIntrinsicWidth() = icon.intrinsicWidth

    override fun getIntrinsicHeight() = icon.intrinsicHeight

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(filter: ColorFilter?) {}

    @Deprecated("Required override") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** [Icons.calendars] on disk, beside the icons [AppCache.keepOnly] prunes. */
private const val PACK_CALENDARS = "pack-calendars.bin"

/** Today's day of the month, the one a date icon shows. */
fun today() = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_MONTH)

const val ALLOY_PKG = "dev.vulcanlauncher.alloy"
const val ALLOY_ICONS_AUTHORITY = "dev.vulcanlauncher.alloy.icons"

fun alloyIconsInfoUri(): Uri = Uri.parse("content://$ALLOY_ICONS_AUTHORITY/info")

/** Alloy's live icon pack revision and display label, or null when Alloy isn't installed or doesn't expose it. */
fun alloyIconInfo(context: Context): Pair<String, String>? = runCatching {
    if (context.packageManager.resolveContentProvider(ALLOY_ICONS_AUTHORITY, 0) == null) return null
    context.contentResolver.query(alloyIconsInfoUri(), null, null, null, null)?.use { c ->
        if (!c.moveToFirst()) return null
        val rev = c.getString(0)?.takeIf { it.isNotEmpty() } ?: return null
        val name = c.getString(1)?.takeIf { it.isNotEmpty() } ?: "Alloy"
        rev to name
    }
}
    .getOrNull()

/** Parses Alloy's `mappings.json` into `(components, calendars)` maps. */
fun readAlloyMappings(json: String): Pair<Map<String, String>, Map<String, String>> {
    val root = org.json.JSONObject(json)
    val map = HashMap<String, String>()
    root.optJSONObject("components")?.let { comps ->
        val keys = comps.keys()
        while (keys.hasNext()) {
            val comp = keys.next()
            val arr = comps.optJSONArray(comp) ?: continue
            val glyph = arr.optString(0).takeIf { it.isNotEmpty() } ?: continue
            map.putIfAbsent(comp, glyph)
        }
    }
    val calendars = HashMap<String, String>()
    root.optJSONObject("calendars")?.let { cals ->
        val keys = cals.keys()
        while (keys.hasNext()) {
            val comp = keys.next()
            val prefix = cals.optString(comp).takeIf { it.isNotEmpty() } ?: continue
            calendars.putIfAbsent(comp, prefix)
        }
    }
    return map to calendars
}

/**
 * Resolves an app's default drawable name inside a pack: dynamic calendar (if [exists]), exact component, or package.
 */
internal fun matchPackDrawable(
    map: Map<String, String>,
    calendars: Map<String, String>,
    fallback: Map<String, String>,
    pkg: String,
    cls: String,
    dayOfMonth: Int,
    exists: (String) -> Boolean = { true },
): String? {
    val key = "$pkg/$cls"
    calendars[key]?.let { prefix ->
        val dated = "$prefix$dayOfMonth"
        if (exists(dated)) return dated
    }
    return map[key] ?: fallback[pkg]
}

/**
 * Installed icon packs (ADW, Nova, GO and Apex theme intent actions, plus Alloy's live provider) as package → label.
 */
fun iconPacks(context: Context): List<Pair<String, String>> {
    val pm = context.packageManager
    val intents =
        listOf(
            Intent("org.adw.launcher.THEMES"),
            Intent("com.novalauncher.THEME"),
            Intent("com.gau.go.launcherex.theme"),
            Intent(Intent.ACTION_MAIN).addCategory("com.anddoes.launcher.THEME"),
        )
    val installed =
        intents
            .flatMap { pm.queryIntentActivities(it, 0) }
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
    val alloy = listOfNotNull(alloyIconInfo(context)?.let { ALLOY_PKG to it.second })
    return (alloy + installed).distinctBy { it.first }.sortedWith(compareBy(labelOrder()) { it.second })
}

/**
 * An icon pack's appfilter: component → drawable name, plus the images it uses to theme apps it doesn't list.
 * [calendars]: component → the prefix of 31 drawables, one a day ("calendar_" + 16 on the 16th).
 */
class IconPack(
    val pkg: String,
    val res: Resources,
    val map: Map<String, String>,
    val calendars: Map<String, String>,
    val back: List<String>,
    val masks: List<String>,
    val upons: List<String>,
    val scale: Float,
    private val loader: ((String) -> Drawable?)? = null,
) {
    val mask: String?
        get() = masks.firstOrNull()

    val upon: String?
        get() = upons.firstOrNull()

    /** Fallback from package name → first mapped drawable, so apps that rename their launcher activity stay themed. */
    val packageFallback: Map<String, String> by lazy {
        HashMap<String, String>().also { out ->
            for ((comp, name) in map) out.putIfAbsent(comp.substringBefore('/'), name)
        }
    }

    private fun resourceId(name: String): Int =
        res.getIdentifier(name, "drawable", pkg).takeIf { it != 0 } ?: res.getIdentifier(name, "mipmap", pkg)

    /** The pack's default mapped drawable name for [pkg]/[cls], or null when this pack has no entry for it (#275). */
    fun matchDrawable(
        pkg: String,
        cls: String,
        dayOfMonth: Int = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_MONTH),
    ): String? =
        matchPackDrawable(map, calendars, packageFallback, pkg, cls, dayOfMonth) { name ->
            loader != null || resourceId(name) != 0
        }

    fun drawable(name: String): Drawable? {
        if (loader != null) return loader.invoke(name)
        val id = resourceId(name)
        return if (id == 0) null else runCatching { res.getDrawable(id, null) }.getOrNull()
    }

    /**
     * Every icon for the "choose icon" picker: the pack's drawable.xml (or drawables.xml) catalogue, all its
     * categories, plus whatever appfilter maps. Icons the pack offers but maps to no app are only in the catalogue.
     */
    val names by lazy {
        val listed = ArrayList<String>()
        for (catalog in if (loader == null) listOf("drawable", "drawables") else emptyList()) {
            val read = runCatching {
                readPackXml(res, pkg, catalog) { p ->
                    while (p.next() != XmlPullParser.END_DOCUMENT) if (
                        p.eventType == XmlPullParser.START_TAG && p.name == "item"
                    )
                        p.getAttributeValue(null, "drawable")?.let(listed::add)
                }
            }
            if (read.isSuccess && listed.isNotEmpty()) break
        }
        (map.values + listed).distinct().sorted()
    }
}

/** What an icon pack's appfilter.xml says: component → drawable name, and how to theme the apps it doesn't list. */
class Appfilter(
    val map: MutableMap<String, String> = HashMap(),
    val calendars: MutableMap<String, String> = HashMap(),
    val back: MutableList<String> = ArrayList(),
    val masks: MutableList<String> = ArrayList(),
    val upons: MutableList<String> = ArrayList(),
    var scale: Float = 1f,
) {
    val mask: String?
        get() = masks.firstOrNull()

    val upon: String?
        get() = upons.firstOrNull()
}

/**
 * Reads appfilter.xml from [p] into [into], the one decoder for it: a pack is someone else's file. An entry without a
 * readable component or a drawable is skipped, the first entry for a component wins, and a scale that isn't a positive
 * number is 1 (positive scales are clamped to 0.3..1 so a factor > 1 can't invert padding). A malformed tag throws,
 * with what was read before it kept in [into]: [readPackXml] stops there.
 */
fun readAppfilter(p: XmlPullParser, into: Appfilter = Appfilter()): Appfilter = into.apply {
    while (p.next() != XmlPullParser.END_DOCUMENT) {
        if (p.eventType != XmlPullParser.START_TAG) continue
        fun attrs() =
            (0 until p.attributeCount)
                .filter { p.getAttributeName(it)?.startsWith("img") == true }
                .map { p.getAttributeValue(it) }
                .filter { it.isNotEmpty() }
        when (p.name) {
            "item" -> {
                val c = parseComponent(p.getAttributeValue(null, "component") ?: continue) ?: continue
                val drawable = p.getAttributeValue(null, "drawable")?.takeIf { it.isNotEmpty() } ?: continue
                map.putIfAbsent(c, drawable)
            }
            // A date icon: the pack's <item> for it shows one fixed day, for launchers that can't do this.
            "calendar" -> {
                val c = parseComponent(p.getAttributeValue(null, "component") ?: continue) ?: continue
                val prefix = p.getAttributeValue(null, "prefix")?.takeIf { it.isNotEmpty() } ?: continue
                calendars.putIfAbsent(c, prefix)
            }
            "iconback" -> back += attrs()
            "iconmask" -> masks += attrs()
            "iconupon" -> upons += attrs()
            // NaN, 0 or less turned the theming pad inside out; factors > 1 would produce negative padding.
            "scale" ->
                scale =
                    p.getAttributeValue(null, "factor")
                        ?.toFloatOrNull()
                        ?.takeIf { it > 0f && it.isFinite() }
                        ?.coerceIn(0.3f, 1f) ?: 1f
        }
    }
}

/**
 * Runs [read] over an icon pack's res/xml/[name].xml, res/raw/[name].xml, or assets/[name].xml for packs that ship it
 * there, and closes it. A malformed tag ends the read but keeps what [read] took before it: one bad entry mustn't drop
 * a whole pack. Throws only when the file isn't there.
 */
private fun readPackXml(res: Resources, pkg: String, name: String, read: (XmlPullParser) -> Unit) {
    fun safely(build: () -> XmlPullParser) {
        try {
            val p = build()
            try {
                read(p)
            } finally {
                runCatching { (p as? AutoCloseable)?.close() }
            }
        } catch (e: Exception) {
            android.util.Log.w("Vulcan", "icon pack $pkg: $name.xml stops early", e)
        }
    }
    val xmlId = res.getIdentifier(name, "xml", pkg)
    if (xmlId != 0) {
        safely { res.getXml(xmlId) }
        return
    }
    val rawId = res.getIdentifier(name, "raw", pkg)
    if (rawId != 0) {
        res.openRawResource(rawId).use { s ->
            safely { XmlPullParserFactory.newInstance().newPullParser().apply { setInput(s, null) } }
        }
        return
    }
    res.assets.open("$name.xml").use { s ->
        safely { XmlPullParserFactory.newInstance().newPullParser().apply { setInput(s, null) } }
    }
}

/**
 * Packs already parsed, by package, install version, configuration, and system theme, so picking an icon from a pack
 * that isn't the active one costs no XML parse (#100). Concurrent: icons are also made on the prefetch thread. And by
 * the system colours: a pack's resources keep the ones they were loaded with, and its icons can be drawn in them
 * (#133).
 */
private val parsedPacks = object : android.util.LruCache<String, Pair<String, IconPack>>(4) {}

/** Drops parsed icon packs for [pkgs] (or all when [pkgs] is null) after an update or theme change. */
internal fun clearParsedPacks(pkgs: Set<String>? = null) {
    if (pkgs == null) parsedPacks.evictAll() else for (pkg in pkgs) parsedPacks.remove(pkg)
}

/** [pkg]'s install version (`lastUpdateTime/versionCode`), or null when not installed. */
internal fun packageVersion(pm: android.content.pm.PackageManager, pkg: String): String? = runCatching {
    val p = pm.getPackageInfo(pkg, 0)
    @Suppress("DEPRECATION")
    val code = if (android.os.Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()
    // A reinstall of another build can keep the update time; the version code tells them apart.
    "${p.lastUpdateTime}/$code"
}
    .getOrNull()

/** Active icon pack package for day/night (#285): falls back to [dayPack] when [nightPack] is unset or missing. */
fun effectiveIconPack(
    dayPack: String,
    nightPack: String,
    isNight: Boolean,
    installed: (String) -> Boolean = { true },
): String = if (isNight && nightPack.isNotEmpty() && installed(nightPack)) nightPack else dayPack

fun loadIconPack(context: Context, pkg: String, cache: Boolean = true, nightMode: Boolean? = null): IconPack? =
    runCatching {
        if (pkg == ALLOY_PKG) {
            val rev = alloyIconInfo(context)?.first ?: return null
            val version = "alloy|$rev"
            parsedPacks
                .get(pkg)
                ?.takeIf { it.first == version }
                ?.let {
                    return it.second
                }
            val json =
                context.contentResolver
                    .openInputStream(Uri.parse("content://$ALLOY_ICONS_AUTHORITY/mappings"))
                    ?.bufferedReader()
                    ?.use { it.readText() } ?: return null
            val (map, calendars) = readAlloyMappings(json)
            val appCtx = context.applicationContext ?: context
            return IconPack(pkg, appCtx.resources, map, calendars, emptyList(), emptyList(), emptyList(), 1f) { name ->
                    runCatching {
                        val uri = Uri.parse("content://$ALLOY_ICONS_AUTHORITY/icon/$name?size=192")
                        appCtx.contentResolver.openInputStream(uri)?.use { stream ->
                            android.graphics.BitmapFactory.decodeStream(stream)?.let { bmp ->
                                BitmapDrawable(appCtx.resources, bmp)
                            }
                        }
                    }
                        .getOrNull()
                }
                .also { if (cache) parsedPacks.put(pkg, version to it) }
        }
        val cfg =
            Configuration(context.resources.configuration).apply {
                if (nightMode != null) {
                    uiMode =
                        (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                            if (nightMode) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                }
            }
        val night = cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val pkgVer = packageVersion(context.packageManager, pkg) ?: return null
        val version = "$pkgVer|$night|${cfg.densityDpi}|${systemIconTheme(context)}"
        parsedPacks
            .get(pkg)
            ?.takeIf { it.first == version }
            ?.let {
                return it.second
            }
        // Match Vulcan's chosen day/night configuration rather than the phone's system night mode.
        val res =
            runCatching { context.createPackageContext(pkg, 0).createConfigurationContext(cfg).resources }.getOrNull()
                ?: context.packageManager.getResourcesForApplication(pkg)
        val filter = Appfilter()
        readPackXml(res, pkg, "appfilter") { readAppfilter(it, filter) }
        IconPack(pkg, res, filter.map, filter.calendars, filter.back, filter.masks, filter.upons, filter.scale).also {
            if (cache) parsedPacks.put(pkg, version to it)
        }
    }
    .getOrNull()

/**
 * [icon] drawn once into one [px]-square bitmap. A system adaptive icon keeps its 108 dp layers plus copies cached at
 * draw size (~600 kB at 420 dpi), a pack icon its full 192–512 px image; this is ~110 kB at 64 dp.
 */
fun flatIcon(context: Context, icon: Drawable, px: Int): Drawable =
    BitmapDrawable(
        context.resources,
        Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also {
            icon.setBounds(0, 0, px, px)
            icon.draw(Canvas(it))
        },
    )

/**
 * Whether cached app icons are hardware bitmaps (AppRepo.hardware). From Android 15, the oldest version checked: on
 * Android 11 the system draws a drag's shadow into a software canvas, which refuses hardware bitmaps, so no icon,
 * folder or page could be dragged. shortcut: Android 12 to 14 are untested and so left out; lower this once drags are
 * checked there.
 */
val HARDWARE_ICONS = android.os.Build.VERSION.SDK_INT >= 35

/**
 * What [draw] paints, as a [w]×[h] bitmap. A bitmap's own canvas refuses hardware bitmaps too, so with [HARDWARE_ICONS]
 * the drawing is recorded and rendered by the GPU, and the result is a hardware bitmap.
 */
fun rendered(w: Int, h: Int, draw: (Canvas) -> Unit): Bitmap =
    if (HARDWARE_ICONS)
        Bitmap.createBitmap(
            android.graphics.Picture().apply {
                draw(beginRecording(w, h))
                endRecording()
            },
        )
    else Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }

/**
 * A picture of views ([draw] is a View.draw), as a [w]×[h] bitmap: page thumbnails and a held page's drag shadow. With
 * [HARDWARE_ICONS] it goes through the same renderer a window uses. [rendered]'s recording lost every hardware bitmap
 * on Android 17 (a Galaxy S23): widgets drew, app icons and folder contents did not.
 */
fun snapshot(w: Int, h: Int, draw: (Canvas) -> Unit): Bitmap {
    if (android.os.Build.VERSION.SDK_INT < 35) return rendered(w, h, draw) // as HARDWARE_ICONS, spelled out for lint
    return runCatching {
        val node = android.graphics.RenderNode("snapshot").apply { setPosition(0, 0, w, h) }
        var reader: android.media.ImageReader? = null
        var renderer: android.graphics.HardwareRenderer? = null
        try {
            val r =
                android.media.ImageReader.newInstance(
                    w,
                    h,
                    android.graphics.PixelFormat.RGBA_8888,
                    1,
                    android.hardware.HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or
                        android.hardware.HardwareBuffer.USAGE_GPU_COLOR_OUTPUT,
                )
            reader = r
            val hr = android.graphics.HardwareRenderer()
            renderer = hr
            draw(node.beginRecording())
            node.endRecording()
            hr.isOpaque = false
            hr.setSurface(r.surface)
            hr.setContentRoot(node)
            hr.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            // The bitmap keeps the buffer alive after the image and the reader close.
            val bmp =
                r.acquireNextImage()?.use { img ->
                    img.hardwareBuffer?.use { Bitmap.wrapHardwareBuffer(it, null) }
                }
            bmp ?: rendered(w, h, draw)
        } finally {
            renderer?.destroy()
            reader?.close()
            node.discardDisplayList()
        }
    }
        .getOrElse { rendered(w, h, draw) }
}

/**
 * Bump only when icon rendering changes in a way that invalidates cached PNGs on disk. Using a constant instead of
 * Vulcan's APK mtime keeps the disk cache warm across ordinary app updates, avoiding a 15–30 MB `.apk mmap` burst from
 * re-opening every installed app's APK on the first launch after an update.
 */
private const val ICON_CACHE_VERSION = 7

/** Samsung One UI icon theme constants matching Android framework's `SemAppIconSolution` / `SamsungThemeConstants`. */
internal const val SAMSUNG_APPICON_THEME_KEY = "current_sec_appicon_theme_package"
internal const val SAMSUNG_ACTIVE_THEME_KEY = "current_sec_active_themepackage"
internal const val SAMSUNG_COLORTHEME_APP_ICON_KEY = "colortheme_app_icon"
internal const val SAMSUNG_THEMEPARK_PREFIX = "com.samsung.android.themedesigner"
internal const val SAMSUNG_THEMEPARK_ICONS_DIR = "/data/overlays/themepark/icons/"
internal const val SAMSUNG_THEMEPARK_STATE_FILE = "/data/overlays/themepark/state_applied.txt"
internal const val SAMSUNG_MAIN_PACKAGES_DIR = "/data/overlays/main_packages/"
internal const val AOSP_THEME_CUSTOMIZATION_KEY = "theme_customization_overlay_packages"

/** Broadcast sent by Android's `OverlayManagerService` whenever an RRO overlay changes (`package:<target>` URI). */
const val ACTION_OVERLAY_CHANGED = "android.intent.action.OVERLAY_CHANGED"

/** Broadcast sent by Samsung ThemeCenter whenever a Galaxy Theme or Theme Park icon pack is applied or edited. */
const val ACTION_SAMSUNG_THEME_APPLY = "com.samsung.android.theme.themecenter.THEME_APPLY"

/** Opaque OEM theme-change broadcasts whose icon storage can't be stat'd directly from an unprivileged launcher. */
internal val OPAQUE_OEM_THEME_ACTIONS =
    listOf(
        "miui.intent.action.ACTION_THEME_CHANGED",
        "com.huawei.android.ACTION_THEME_CHANGED",
        "oplus.intent.action.SKIN_CHANGED",
        "oppo.intent.action.SKIN_CHANGED",
    )

/**
 * Whether [action] is a genuine opaque OEM theme broadcast for a device built by [manufacturer] (guards against a
 * spoofed broadcast from an untrusted app on another vendor's device wiping the disk cache).
 */
internal fun isOpaqueOemThemeBroadcast(action: String?, manufacturer: String): Boolean {
    val m = manufacturer.lowercase(java.util.Locale.US)
    return when (action) {
        "miui.intent.action.ACTION_THEME_CHANGED" -> "xiaomi" in m || "redmi" in m || "poco" in m
        "com.huawei.android.ACTION_THEME_CHANGED" -> "huawei" in m || "honor" in m
        "oplus.intent.action.SKIN_CHANGED",
        "oppo.intent.action.SKIN_CHANGED" -> "oppo" in m || "oneplus" in m || "realme" in m || "oplus" in m
        else -> false
    }
}

/**
 * Each app's finished icon and label on disk, as Launcher3's IconCache keeps them. Asking the app itself opens its APK,
 * and its resource table stays mapped until a GC (Gmail's is 10 MB): with this, a start opens only apps that changed.
 * An entry holds while its [iconStamp] matches: the app's APK, its resource overlays (with file stamps) and any per-app
 * OEM icon override (Samsung Theme Park PNGs), day or night, [ICON_CACHE_VERSION], the system build and [looks]
 * ([Icons.signature]); a label, while the APK, build and locale do.
 */
/**
 * Resolves an app's APK path for cache stamping; archived or cross-profile apps can report a null [sourceDir] (#167).
 */
internal fun apkSourcePath(sourceDir: String?, publicSourceDir: String?): String =
    sourceDir?.takeIf { it.isNotEmpty() } ?: publicSourceDir?.takeIf { it.isNotEmpty() }.orEmpty()

/**
 * The stamp an app's cached icon must match: everything the icon is drawn from. Its APK and the system build, the
 * runtime resource overlays and OEM per-app icon files applied to it ([overlays]: a theme or Samsung Theme Park pack
 * can recolour or replace an app's icon without updating its APK, #270), day or night (an app's resources can differ),
 * and [looks] ([Icons.signature], OEM theme file stamps, and the app's custom icon).
 */
internal fun iconStamp(apk: String, mtime: Long, build: String, overlays: String, night: Boolean, looks: String) =
    "$apk|$mtime|$build|v$ICON_CACHE_VERSION|$overlays|${if (night) "night" else "day"}|$looks"

/** The package whose icon a custom icon shows ("app:pkg/cls"), or null: that app is one of its inputs. */
fun appIconTarget(custom: String): String? =
    custom.takeIf { it.startsWith("app:") }?.removePrefix("app:")?.substringBefore('/')?.takeIf { it.isNotEmpty() }

/** The icon pack package a custom icon comes from ("pack:pkg:name"), or null. */
fun packIconTarget(custom: String): String? =
    custom.takeIf { it.startsWith("pack:") }?.removePrefix("pack:")?.substringBefore(':')?.takeIf { it.isNotEmpty() }

/** The install version stamp for a custom `"pack:pkg:name"` icon, including Alloy's live style revision. */
internal fun packCustomVersion(pkg: String, packageVer: String, alloyRev: String?): String =
    if (pkg == ALLOY_PKG) "$packageVer/${alloyRev.orEmpty()}" else packageVer

/** The package an "app:" or "pack:" custom icon depends on, or null. */
fun customIconTarget(custom: String): String? = appIconTarget(custom) ?: packIconTarget(custom)

/** Whether [pkg] names a Samsung Good Lock Theme Park icon pack (`SemAppIconSolution.isThemeParkIconPack`). */
internal fun isSamsungThemePark(pkg: String?): Boolean =
    !pkg.isNullOrEmpty() && pkg.startsWith(SAMSUNG_THEMEPARK_PREFIX)

/**
 * The PNG paths Samsung's `SemAppIconSolution.getThemeParkAppIcon` checks for [pkg]/[cls], in lookup order. Theme Park
 * writes icons as loose PNGs under `/data/overlays/themepark/icons/` instead of per-app RRO overlays (#270).
 */
internal fun themeParkIconPaths(pkg: String, cls: String): List<String> =
    if (cls.isNotEmpty()) {
        val hash = Integer.toHexString(cls.hashCode()).lowercase(java.util.Locale.US)
        listOf("$SAMSUNG_THEMEPARK_ICONS_DIR$pkg-$hash.png", "$SAMSUNG_THEMEPARK_ICONS_DIR$pkg.png")
    } else listOf("$SAMSUNG_THEMEPARK_ICONS_DIR$pkg.png")

/** Stamp for whichever Theme Park PNG file exists for [pkg]/[cls], or empty when none does. */
internal fun themeParkIconStamp(pkg: String, cls: String, stat: (String) -> String): String {
    for (p in themeParkIconPaths(pkg, cls)) {
        val st = stat(p)
        if (st.isNotEmpty()) return "$p@$st"
    }
    return ""
}

/** Extracts overlay/resource file paths from `overlayPaths=[...]` and `resourceDirs=[...]` dump output. */
internal fun parseOverlayDumpPaths(dump: String): List<String> {
    if (dump.isEmpty()) return emptyList()
    val out = ArrayList<String>()
    var i = 0
    while (i < dump.length) {
        val open = dump.indexOf('[', i)
        if (open < 0) break
        val close = dump.indexOf(']', open + 1)
        if (close < 0) break
        for (part in dump.substring(open + 1, close).split(',')) {
            val p = part.trim()
            if (p.isNotEmpty()) out += p
        }
        i = close + 1
    }
    return out
}

/**
 * The resource overlays applied to an app, as its [android.content.pm.ApplicationInfo.dump] lists them (`overlayPaths`,
 * Android 12+, and the older `resourceDirs`): the fields themselves aren't public, and Android blocks reading
 * `overlayPaths` by reflection.
 */
internal fun overlayPaths(info: android.content.pm.ApplicationInfo?): String {
    if (info == null) return ""
    val out = StringBuilder()
    runCatching {
        info.dump(
            { line ->
                val l = line.trim()
                if (l.startsWith("overlayPaths=") || l.startsWith("resourceDirs=")) out.append(l).append(';')
            },
            "",
        )
    }
    return out.toString()
}

/** [overlayPaths] with each path stamped by [stat] (`mtime:length`) so overlays rebuilt in place invalidate too. */
internal fun overlayStamp(info: android.content.pm.ApplicationInfo?, stat: (String) -> String): String {
    val paths = parseOverlayDumpPaths(overlayPaths(info))
    if (paths.isEmpty()) return ""
    return paths.joinToString(";") { p ->
        val st = stat(p)
        if (st.isEmpty()) p else "$p@$st"
    }
}

private val CONFIG_THEME_TOKEN = Regex("""\b(?:as\.\d+|themeSeq=\d+|themeChanged=\d+)\b""")

/**
 * Boot-lifetime theme/asset sequence tokens from [Configuration.toString] (`as.N`, Samsung's `themeSeq=N`, MIUI's
 * `themeChanged=N`). Used for live in-memory change detection only — never persisted in the disk cache stamp, because
 * these counters reset to 0 after a phone reboot.
 */
internal fun configThemeToken(configDump: String): String =
    CONFIG_THEME_TOKEN.findAll(configDump).map { it.value }.joinToString("|")

/** Active Samsung app-icon theme package (`current_sec_appicon_theme_package`), or empty when unset. */
fun samsungAppIconThemePackage(context: Context): String = runCatching {
    Settings.System.getString(context.contentResolver, SAMSUNG_APPICON_THEME_KEY)
        ?.takeIf { it.isNotEmpty() && it != "null" }
        .orEmpty()
}
    .getOrDefault("")

/** Whether Samsung's "Apply palette to app icons" (`colortheme_app_icon`) is turned on. */
fun samsungColorThemeAppIcons(context: Context): Boolean = runCatching {
    val cr = context.contentResolver
    Settings.Global.getInt(cr, SAMSUNG_COLORTHEME_APP_ICON_KEY, 0) == 1 ||
        Settings.System.getInt(cr, SAMSUNG_COLORTHEME_APP_ICON_KEY, 0) == 1
}
    .getOrDefault(false)

private fun readSystemSetting(cr: android.content.ContentResolver, key: String): String = runCatching {
    Settings.System.getString(cr, key)?.takeIf { it != "null" }.orEmpty()
}
    .getOrDefault("")

private fun readSecureSetting(cr: android.content.ContentResolver, key: String): String = runCatching {
    Settings.Secure.getString(cr, key)?.takeIf { it != "null" }.orEmpty()
}
    .getOrDefault("")

private fun readGlobalSetting(cr: android.content.ContentResolver, key: String): String = runCatching {
    Settings.Global.getString(cr, key)?.takeIf { it != "null" }.orEmpty()
}
    .getOrDefault("")

/**
 * Persistent, zero-disk-I/O snapshot of OS and OEM icon theming state: Monet palette roles, AOSP
 * `theme_customization_overlay_packages`, the adaptive icon mask, launcher-level overlays, Samsung Galaxy Themes /
 * Theme Park / Color Palette app icons, ColorOS/OxygenOS `ux_icon_config`, and MIUI `miui_theme_mode`. Safe to call on
 * the UI thread (no filesystem access).
 */
fun systemIconTheme(context: Context): String {
    val cr = context.contentResolver
    val monet =
        if (android.os.Build.VERSION.SDK_INT >= 31)
            listOf(
                    context.getColor(android.R.color.system_accent1_500),
                    context.getColor(android.R.color.system_accent1_100),
                    context.getColor(android.R.color.system_neutral1_800),
                    context.getColor(android.R.color.system_neutral2_700),
                    context.getColor(android.R.color.system_accent2_500),
                )
                .joinToString(",")
        else ""
    val mask =
        context.resources
            .getIdentifier("config_icon_mask", "string", "android")
            .takeIf { it != 0 }
            ?.let { runCatching { context.resources.getString(it) }.getOrNull() }
            .orEmpty()
    return listOf(
            monet,
            mask,
            readSecureSetting(cr, AOSP_THEME_CUSTOMIZATION_KEY),
            overlayPaths(context.applicationInfo),
            samsungAppIconThemePackage(context),
            readSystemSetting(cr, SAMSUNG_ACTIVE_THEME_KEY),
            readGlobalSetting(cr, SAMSUNG_COLORTHEME_APP_ICON_KEY),
            readSystemSetting(cr, SAMSUNG_COLORTHEME_APP_ICON_KEY),
            readSystemSetting(cr, "key_ux_icon_config"),
            readSystemSetting(cr, "ux_icon_config"),
            readSystemSetting(cr, "miui_theme_mode"),
        )
        .joinToString("|")
}

/**
 * Digest of Samsung Theme Park's on-disk icon state (`/data/overlays/themepark/state_applied.txt` and every PNG under
 * `/data/overlays/themepark/icons/`). Run off the UI thread so editing even a single icon in place inside an already
 * active Theme Park pack is detected on resume without StrictMode disk I/O (#270).
 */
internal fun themeParkOverlayDigest(
    stateFile: File = File(SAMSUNG_THEMEPARK_STATE_FILE),
    iconsDir: File = File(SAMSUNG_THEMEPARK_ICONS_DIR),
): String = runCatching {
    val stateStamp = fileStamp(stateFile)
    val files = iconsDir.listFiles()
    if (files == null) return@runCatching "$stateStamp|none"
    var hash = 1125899906842597L
    var maxMtime = 0L
    for (f in files) {
        val m = f.lastModified()
        if (m > maxMtime) maxMtime = m
        // Order-independent mix so filesystem enumeration order never causes false invalidations.
        val entry = f.name.hashCode().toLong() * 31L + m * 17L + f.length()
        hash = hash xor (entry * 0x9E3779B97F4A7C15UL.toLong())
    }
    "$stateStamp|${iconsDir.lastModified()}|${files.size}|$maxMtime|$hash"
}
    .getOrDefault("")

/** `mtime:length` for an existing readable file, or empty when absent/unreadable. */
internal fun fileStamp(f: File): String = if (f.exists()) "${f.lastModified()}:${f.length()}" else ""

/** Looks up or caches [path]'s mtime without ever passing a null or empty key to [ConcurrentHashMap] (#167). */
internal fun cachedFileMtime(
    cache: java.util.concurrent.ConcurrentHashMap<String, Long>,
    path: String?,
    stat: (String) -> Long = { File(it).lastModified() },
): Long = if (path.isNullOrEmpty()) 0L else cache.getOrPut(path) { stat(path) }

/** Looks up or caches [path]'s `mtime:length` stamp without passing a null or empty key to [ConcurrentHashMap]. */
internal fun cachedFileStamp(
    cache: java.util.concurrent.ConcurrentHashMap<String, String>,
    path: String?,
    stat: (String) -> String = { fileStamp(File(it)) },
): String = if (path.isNullOrEmpty()) "" else cache.getOrPut(path) { stat(path) }

/** Bitmaps held by an [Icons] cache, so [AppCache.icon] never recycles a shared cached custom icon. */
private val cachedBitmaps = java.util.Collections.synchronizedMap(java.util.WeakHashMap<Bitmap, Boolean>())

private fun markCachedBitmap(d: Drawable) {
    (d as? BitmapDrawable)?.bitmap?.let { cachedBitmaps[it] = true }
}

/** Picked image URIs that failed to open or decode, so repeated renders don't retry them until [Icons.evictCaches]. */
private val badImageUris = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

private fun clearBadImageUris() = badImageUris.clear()

class AppCache(
    context: Context,
    private val looks: String,
    private val night: Boolean =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES,
) {
    private val appContext = context.applicationContext ?: context
    private val pm = context.packageManager
    private val appInfo = context.applicationInfo
    private val dir = File(context.cacheDir, "apps")
    private val labelsFile = File(dir, "labels.bin")
    private val locale = context.resources.configuration.locales.toLanguageTags()
    /** Active Samsung app-icon theme package at cache creation (empty on non-Samsung or default icons). */
    private val samsungIconPkg = samsungAppIconThemePackage(context)
    private val samsungThemePark = isSamsungThemePark(samsungIconPkg)
    private val miuiThemeActive = readSystemSetting(context.contentResolver, "miui_theme_mode").isNotEmpty()
    /** Cached APK modification timestamps so stamp() doesn't stat() every APK on every label and icon read. */
    private val mtimes = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** Cached `mtime:length` stamps for overlay APKs and OEM theme files, cleared on [forget] and [clearIcons]. */
    private val fileStamps = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** All app labels kept in one compact file on disk and loaded once, avoiding hundreds of file opens per start. */
    private val labels: java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>> by
        lazy(LazyThreadSafetyMode.SYNCHRONIZED) { loadLabels() }
    private val labelsDirty = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun name(key: String) = key.replace('/', '#')

    private fun sourcePath(a: App): String =
        a.info.applicationInfo?.let { apkSourcePath(it.sourceDir, it.publicSourceDir) }.orEmpty()

    private fun mtime(path: String?): Long = cachedFileMtime(mtimes, path)

    private fun stat(path: String?): String = cachedFileStamp(fileStamps, path)

    /**
     * On-disk OEM theme file stamps (computed lazily on the worker thread and memoized per [AppCache]):
     * - Launcher's own overlay APKs (`mtime:length`)
     * - Samsung Galaxy Themes icon pack APK (`/data/overlays/main_packages/<pkg>.apk` + installed version)
     * - Samsung Theme Park `state_applied.txt` and `icons/` directory mtime
     * - MIUI `/data/system/theme/icons` (when readable)
     */
    @Volatile private var oemGlobalStampCache: String? = null

    private val oemGlobalStamp: String
        get() = oemGlobalStampCache ?: computeOemGlobalStamp().also { oemGlobalStampCache = it }

    private fun computeOemGlobalStamp(): String {
        val parts = ArrayList<String>(4)
        val selfOverlays = overlayStamp(appInfo, ::stat)
        if (selfOverlays.isNotEmpty()) parts += "self=$selfOverlays"
        if (samsungIconPkg.isNotEmpty()) {
            val mainApk = stat("$SAMSUNG_MAIN_PACKAGES_DIR$samsungIconPkg.apk")
            val pkgVer = packageVersion(pm, samsungIconPkg).orEmpty()
            parts += "sec=$samsungIconPkg@$mainApk/$pkgVer"
            if (samsungThemePark) {
                val stateSt = stat(SAMSUNG_THEMEPARK_STATE_FILE)
                val dirMtime = runCatching { File(SAMSUNG_THEMEPARK_ICONS_DIR).lastModified() }.getOrDefault(0L)
                parts += "tp=$stateSt/$dirMtime"
            }
        }
        if (miuiThemeActive) {
            val miui = stat("/data/system/theme/icons")
            if (miui.isNotEmpty()) parts += "miui=$miui"
        }
        return parts.joinToString(";")
    }

    private fun perAppOverlays(pkg: String, cls: String, info: android.content.pm.ApplicationInfo?): String {
        val ov = overlayStamp(info, ::stat)
        val tp = if (samsungThemePark) themeParkIconStamp(pkg, cls, ::stat) else ""
        return when {
            ov.isEmpty() -> tp
            tp.isEmpty() -> ov
            else -> "$ov;$tp"
        }
    }

    private fun labelStamp(a: App) = sourcePath(a).let { "$it|${mtime(it)}|${android.os.Build.FINGERPRINT}|$locale" }

    private fun stamp(a: App, extra: String) =
        sourcePath(a).let { apk ->
            iconStamp(
                apk,
                mtime(apk),
                android.os.Build.FINGERPRINT,
                perAppOverlays(a.pkg, a.cls, a.info.applicationInfo),
                night,
                "$extra|$oemGlobalStamp",
            )
        }

    /**
     * Source stamp for a custom icon: an `"app:pkg/cls"` icon depends on that app's APK, overlays and Theme Park PNG; a
     * `"pack:pkg:name"` icon depends on that icon pack's install version.
     */
    private fun drawnFrom(custom: String): String {
        appIconTarget(custom)?.let { pkg ->
            val cls = custom.removePrefix("app:").substringAfter('/', "")
            val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
            val apk = info?.let { apkSourcePath(it.sourceDir, it.publicSourceDir) }
            val ov = perAppOverlays(pkg, cls, info)
            return "|app:$pkg@${mtime(apk)}@$ov"
        }
        packIconTarget(custom)?.let { pkg ->
            val base = packageVersion(pm, pkg).orEmpty()
            val alloyRev = if (pkg == ALLOY_PKG) alloyIconInfo(appContext)?.first else null
            return "|pack:$pkg@${packCustomVersion(pkg, base, alloyRev)}"
        }
        return ""
    }

    private fun loadLabels(): java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>> {
        val map = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
        runCatching {
            if (!labelsFile.exists()) return map
            DataInputStream(labelsFile.inputStream().buffered()).use { s ->
                if (s.readUTF() != locale) return map
                val n = s.readInt()
                repeat(n) {
                    val k = s.readUTF()
                    val st = s.readUTF()
                    val v = s.readUTF()
                    map[k] = st to v
                }
            }
        }
        return map
    }

    private fun flushLabelsSoon() {
        if (!labelsDirty.compareAndSet(false, true)) return
        writer.execute {
            if (!labelsDirty.compareAndSet(true, false)) return@execute
            val snap = labels.entries.map { Triple(it.key, it.value.first, it.value.second) }
            write(labelsFile, locale) { out ->
                out.writeInt(snap.size)
                for ((k, st, v) in snap) {
                    out.writeUTF(k)
                    out.writeUTF(st)
                    out.writeUTF(v)
                }
            }
        }
    }

    fun label(a: App): String {
        val s = labelStamp(a)
        labels[a.key]
            ?.takeIf { it.first == s }
            ?.let {
                return it.second
            }
        return (a.info.label?.toString() ?: a.pkg).also { l ->
            labels[a.key] = s to l
            flushLabelsSoon()
        }
    }

    private val clearGen = java.util.concurrent.atomic.AtomicLong(0L)

    fun icon(a: App, custom: String, make: () -> Bitmap): Bitmap {
        val f = File(dir, name(a.key) + (if (night) NIGHT else "") + ".png")
        val s = stamp(a, "$looks|$custom${drawnFrom(custom)}")
        val gen = clearGen.get()
        if (clearingIcons.get() == 0 && !forgotten.containsKey(a.pkg)) {
            read(f, s) { stream ->
                    val opts =
                        BitmapFactory.Options().apply {
                            inTempStorage = decodeBuf.get()
                            if (HARDWARE_ICONS) inPreferredConfig = Bitmap.Config.HARDWARE
                        }
                    BitmapFactory.decodeStream(stream, null, opts)
                }
                ?.let {
                    return it
                }
        }
        // PNG encoding takes a few ms an icon; nothing draws into the bitmap again, so it's encoded off the UI thread.
        // With HARDWARE_ICONS, copy to GPU memory now and recycle the software copy once written (only when owned by
        // this call, not when borrowed from Icons.customs).
        // The parsed pack stays until real memory pressure: dropping it after a pause re-parsed a large appfilter.xml
        // (Delta's is 2.5 MB) on the next miss, and forced GCs here paused every thread mid-scroll (#218).
        val b = make()
        val result = if (HARDWARE_ICONS) b.copy(Bitmap.Config.HARDWARE, false) ?: b else b
        val recycleSource = result !== b && !cachedBitmaps.containsKey(b)
        writer.execute {
            try {
                // A clearIcons()/forget() since this miss must win over a late write of the stale PNG.
                if (clearGen.get() == gen) write(f, s) { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                if (recycleSource) b.recycle()
            }
        }
        return result
    }

    /** Packages with pending async disk deletion so an immediate UI redraw never reads a stale PNG (#187). */
    private val forgetSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private val forgotten = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Drops every cached icon PNG on disk (keeping labels and metadata), for opaque OEM theme broadcasts (#270). */
    fun clearIcons() {
        oemGlobalStampCache = null
        mtimes.clear()
        fileStamps.clear()
        clearGen.incrementAndGet()
        clearingIcons.incrementAndGet()
        writer.execute {
            try {
                dir.listFiles()?.forEach { f ->
                    val n = f.name
                    if (n != "labels.bin" && n != "date-icons.bin" && n != PACK_CALENDARS) f.delete()
                }
            } finally {
                clearingIcons.decrementAndGet()
            }
        }
    }

    /** Drops the entries of [pkgs]: an app can change its icon or label without an update. */
    fun forget(pkgs: Collection<String>) {
        oemGlobalStampCache = null
        mtimes.clear()
        fileStamps.clear()
        clearGen.incrementAndGet()
        val copy = pkgs.toSet()
        val seq = forgetSeq.incrementAndGet()
        for (pkg in copy) forgotten[pkg] = seq
        var removed = false
        for (k in labels.keys.toList()) {
            if (k.substringBefore('/') in copy && labels.remove(k) != null) removed = true
        }
        if (removed) flushLabelsSoon()
        writer.execute {
            try {
                dir.listFiles()?.forEach { f ->
                    val n = f.name
                    if (
                        n != "labels.bin" &&
                            n != "date-icons.bin" &&
                            n != PACK_CALENDARS &&
                            n.substringBefore('#') in copy
                    )
                        f.delete()
                }
            } finally {
                for (pkg in copy) forgotten.remove(pkg, seq)
            }
        }
    }

    /** Drops the entries of apps not in [keys] (uninstalled while the launcher wasn't running). */
    fun keepOnly(keys: Collection<String>) {
        val keySet = if (keys is Set<String>) keys else keys.toSet()
        val names = keySet.map(::name).toSet()
        writer.execute {
            var removed = false
            for (k in labels.keys.toList()) {
                if (k !in keySet && labels.remove(k) != null) removed = true
            }
            if (removed) flushLabelsSoon()
            val now = System.currentTimeMillis()
            dir.listFiles()?.forEach { f ->
                val n = f.name
                val staleTmp = n.endsWith(".tmp") && now - f.lastModified() > 60_000L
                if (
                    n != "labels.bin" &&
                        n != "date-icons.bin" &&
                        n != PACK_CALENDARS &&
                        (staleTmp ||
                            (!n.endsWith(".tmp") &&
                                (n.endsWith(".label") || n.substringBeforeLast('.').removeSuffix(NIGHT) !in names)))
                )
                    f.delete()
            }
        }
    }

    private fun <T> read(f: File, stamp: String, body: (DataInputStream) -> T?): T? = runCatching {
        DataInputStream(f.inputStream().buffered(2048)).use { if (it.readUTF() == stamp) body(it) else null }
    }
        .getOrNull()

    private fun write(f: File, stamp: String, body: (DataOutputStream) -> Unit) {
        dir.mkdirs()
        val tmp = File(dir, "${f.name}.${System.nanoTime()}.tmp")
        // A failed write (a full disk) leaves no half-written .tmp behind until the next keepOnly.
        runCatching {
            DataOutputStream(tmp.outputStream().buffered()).use {
                it.writeUTF(stamp)
                body(it)
            }
            check(tmp.renameTo(f))
        }
            .onFailure { tmp.delete() }
    }

    companion object {
        /** Ends a night icon's file name, before `.png`. */
        private const val NIGHT = "~night"
        /**
         * Shared count of pending full-disk icon clears across [AppCache] instances (matching [writer]), so a clear
         * immediately followed by `restyle()` or `MainActivity.recreate()` never lets the new instance read a PNG still
         * queued for deletion.
         */
        private val clearingIcons = java.util.concurrent.atomic.AtomicInteger(0)
        private val writer =
            java.util.concurrent
                .ThreadPoolExecutor(
                    1,
                    1,
                    10L,
                    java.util.concurrent.TimeUnit.SECONDS,
                    java.util.concurrent.LinkedBlockingQueue(),
                ) { r ->
                    Thread(r, "vulcan-cache-io").apply {
                        isDaemon = true
                        priority = Thread.NORM_PRIORITY - 1
                    }
                }
                .apply { allowCoreThreadTimeOut(true) }
        private val decodeBuf = ThreadLocal.withInitial { ByteArray(16 * 1024) }
    }
}

/** The largest power-of-two subsample that keeps a [side]-px image at least [target] px. */
fun sampleSize(side: Int, target: Int): Int = Integer.highestOneBit((side / target.coerceAtLeast(1)).coerceAtLeast(1))

/**
 * A picked image icon as its URI and whether it is drawn in the icon shape: "uri:<uri>" is shaped, "uriraw:<uri>" is
 * not (the edit dialog's per-icon opt-out, #92). Null for any other custom icon.
 */
fun imageIcon(custom: String): Pair<String, Boolean>? =
    when {
        custom.startsWith("uriraw:") -> custom.removePrefix("uriraw:") to false
        custom.startsWith("uri:") -> custom.removePrefix("uri:") to true
        else -> null
    }

/** Vulcan's active night mode (setting/schedule/sun times, falling back to system uiMode), like VulcanActivity. */
private fun isNightNow(context: Context, looks: Looks): Boolean {
    val sys =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val cal = Calendar.getInstance()
    val mode = looks.nightMode()
    if (mode == NightMode.SUN) {
        val lat = looks.raw("lat")?.toDoubleOrNull()
        val lon = looks.raw("lon")?.toDoubleOrNull()
        val offset = cal.timeZone.getOffset(cal.timeInMillis) / 3_600_000.0
        val sun = if (lat != null && lon != null) sunTimes(lat, lon, cal.get(Calendar.DAY_OF_YEAR), offset) else null
        if (sun != null) return isNightSun(cal.get(Calendar.HOUR_OF_DAY) + cal.get(Calendar.MINUTE) / 60.0, sun)
    }
    val effective = mode.takeIf { it != NightMode.SUN } ?: NightMode.SCHEDULE
    val minute = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    return isNight(effective, minute, looks.minutes("nightStart"), looks.minutes("nightEnd"), sys)
}

/** App icons with the chosen icon pack, shape and legacy-icon options applied. Built once per activity. */
class Icons(private val context: Context, private val looks: Looks, private val isNight: Boolean = false) {
    private val outline = shapeOutline(looks.str("shape"))
    private val packPkg: String =
        effectiveIconPack(looks.iconPack, looks.nightIconPack, isNight) { pkg ->
            pkg == ALLOY_PKG || packageVersion(context.packageManager, pkg) != null
        }
    @Volatile private var cachedPack: IconPack? = null
    @Volatile private var packLoaded = false
    @Volatile private var cachedCalendars: Map<String, String>? = null

    /**
     * Active icon pack, parsed lazily on first disk-cache miss and released on [trim]. Eagerly parsing large packs
     * (Arcticons, Lawnicons) on cold start held ~12 MB Java heap, ~10 MB native resources and ~150 ms startup even when
     * every icon was already cached on disk.
     */
    val pack: IconPack?
        get() {
            if (packPkg.isEmpty()) return null
            cachedPack?.let {
                return it
            }
            return synchronized(this) {
                if (!packLoaded) {
                    val loaded = loadIconPack(context, packPkg, nightMode = isNight)
                    if (loaded != null) {
                        cachedPack = loaded
                        packLoaded = true
                    } else if (packageVersion(context.packageManager, packPkg) == null) {
                        // Not installed: no point retrying. A transient failure with the pack installed retries next
                        // time.
                        packLoaded = true
                    }
                }
                cachedPack
            }
        }

    /** The active pack's install: when it was last updated and its version code (plus Alloy's live style rev). */
    private val packUpdated: String? =
        packPkg
            .takeIf { it.isNotEmpty() }
            ?.let { packageVersion(context.packageManager, it) }
            ?.let { v -> if (packPkg == ALLOY_PKG) "$v/${alloyIconInfo(context)?.first.orEmpty()}" else v }

    /**
     * The active pack's date icons (`<calendar>`), as [IconPack.calendars]. Kept on disk under the pack's version, so
     * knowing which icons change at midnight doesn't parse the pack at every cold start.
     */
    val calendars: Map<String, String>
        get() {
            cachedCalendars?.let {
                return it
            }
            synchronized(this) {
                cachedCalendars?.let {
                    return it
                }
                val loaded = loadCalendars()
                if (loaded != null) {
                    cachedCalendars = loaded
                    return loaded
                }
                return emptyMap()
            }
        }

    private fun loadCalendars(): Map<String, String>? {
        if (packPkg.isEmpty()) return emptyMap()
        val version = "$packPkg|$packUpdated"
        val file = java.io.File(java.io.File(context.cacheDir, "apps"), PACK_CALENDARS)
        val cached = runCatching {
            java.io.DataInputStream(file.inputStream().buffered()).use { s ->
                if (s.readUTF() != version) return@use null
                val count = s.readInt()
                if (count !in 0..20_000) return@use null
                HashMap<String, String>(count).also { map -> repeat(count) { map[s.readUTF()] = s.readUTF() } }
            }
        }
            .getOrNull()
        if (cached != null) return cached
        val p = pack
        if (p == null) {
            // Retry after a transient pack-load failure; an uninstalled pack has no calendars.
            return if (packageVersion(context.packageManager, packPkg) == null) emptyMap() else null
        }
        val found = p.calendars
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = java.io.File(file.parentFile, "pack-calendars.${System.nanoTime()}.tmp")
            java.io.DataOutputStream(tmp.outputStream().buffered()).use { out ->
                out.writeUTF(version)
                out.writeInt(found.size)
                for ((k, v) in found) {
                    out.writeUTF(k)
                    out.writeUTF(v)
                }
            }
            if (!tmp.renameTo(file)) tmp.delete()
        }
        return found
    }

    /** Returns the active pack only if it is already in memory, without triggering a cold XML parse. */
    val loadedPack: IconPack?
        get() = cachedPack

    /** The largest size any surface shows an icon at, in px: every icon is drawn once at this size (see [flat]). */
    internal val size =
        (listOf("iconSize", "dockIconSize", "drawerIconSize", "folderIconSize").maxOf { looks.iconDp(it) } *
                context.resources.displayMetrics.density)
            .toInt()
    /**
     * Vulcan's active night mode at the time this [Icons] was built, kept apart from [signature] so day/night files
     * stay separate and themed icons follow the launcher's own night mode rather than the system uiMode.
     */
    internal val uiNight: Boolean = isNightNow(context, looks)

    /**
     * Themed icons (Android 13+): an app's monochrome layer in the system's wallpaper colours, light or dark, as the
     * platform's own launcher pairs them. Null when off.
     */
    private val themeColors: Pair<Int, Int>? =
        if (android.os.Build.VERSION.SDK_INT >= 33 && looks.on("themedIcons")) {
            if (uiNight)
                context.getColor(android.R.color.system_neutral1_800) to
                    context.getColor(android.R.color.system_accent1_100)
            else
                context.getColor(android.R.color.system_accent1_100) to
                    context.getColor(android.R.color.system_neutral2_700)
        } else null

    /**
     * Snapshot of persistent OS/OEM icon theme settings at build time; compared on resume to catch live theme changes.
     */
    internal val systemTheme: String = systemIconTheme(context)

    /** Active Samsung Theme Park icon pack flag (drives off-thread in-place edit checks on resume, #270). */
    internal val samsungThemePark: Boolean = isSamsungThemePark(samsungAppIconThemePackage(context))

    /**
     * Everything that shapes an icon here, for [AppCache]: the pack and its version, the options, the size, the themed
     * colours, and [systemTheme] (system Monet palette, AOSP/OEM theme settings, adaptive-icon mask, launcher overlays,
     * Samsung Theme Park / Galaxy Themes / Color Palette app icons). Not day or night: [AppCache] keeps each mode's
     * icons apart, so a flip doesn't change this and drop every icon held.
     */
    val signature: String =
        listOf(
                packPkg,
                packUpdated,
                looks.str("shape"),
                looks.str("reshape"),
                looks.on("normalize"),
                looks.on("autogen"),
                looks.on("legacyIcons"),
                size,
                themeColors,
                systemTheme,
            )
            .joinToString("|")

    /**
     * [base] is the app's own icon; [custom] an "pack:<pkg>:<name>" or "uri:<uri>" override; [day] the day of the month
     * a pack's date icon shows; [older] the app's pre-Android 8 icon, shown for an adaptive one with Android 7.1 icons
     * on, unless themed icons draw its monochrome layer.
     */
    fun get(
        pkg: String,
        cls: String,
        custom: String,
        day: Int = today(),
        older: (() -> Drawable?)? = null,
        base: () -> Drawable,
    ): Drawable {
        custom(custom)?.let {
            return it
        }
        val p = pack
        val themed =
            p?.calendars?.get("$pkg/$cls")?.let { p.drawable(it + day) }
                ?: p?.map?.get("$pkg/$cls")?.let { p.drawable(it) }
                ?: p?.packageFallback?.get(pkg)?.let { p.drawable(it) }
        var icon = themed ?: base()
        if (themed == null && older != null && icon is AdaptiveIconDrawable && looks.on("legacyIcons")) {
            val themes = themeColors != null && android.os.Build.VERSION.SDK_INT >= 33 && icon.monochrome != null
            if (!themes) older()?.let { icon = it }
        }
        // An icon pack's own icon wins; apps with no monochrome layer keep their colours.
        if (themed == null && themeColors != null && android.os.Build.VERSION.SDK_INT >= 33)
            (icon as? AdaptiveIconDrawable)?.monochrome?.let { mono ->
                icon =
                    AdaptiveIconDrawable(
                        ColorDrawable(themeColors.first),
                        mono.mutate().apply { setTint(themeColors.second) },
                    )
            }
        if (
            themed == null &&
                p != null &&
                looks.on("autogen") &&
                (p.back.isNotEmpty() || p.masks.isNotEmpty() || p.upons.isNotEmpty())
        )
            autogen(icon, pkg, p)?.let {
                return it
            }
        return finished(icon, fromPack = themed != null || icon is OlderIcon)
    }

    /**
     * A legacy icon reshaped or normalized as the settings say (a pack's own icons and an [OlderIcon], picked to be
     * seen as drawn, only by "always"), then [drawn].
     */
    internal fun finished(icon: Drawable, fromPack: Boolean): Drawable {
        if (icon is AdaptiveIconDrawable) return drawn(icon)
        val reshape = looks.str("reshape")
        if (reshape == "always" || reshape == "unthemed" && !fromPack) return drawnReshaped(icon)
        return drawn(if (looks.on("normalize")) normalized(icon) else icon)
    }

    /** Reshapes [icon], flattens it to [size], and recycles any temporary full-size layer bitmap immediately. */
    private fun drawnReshaped(icon: Drawable): Drawable {
        val (d, temp) = reshaped(icon)
        return try {
            drawn(d)
        } finally {
            temp?.recycle()
        }
    }

    /** The last step of every icon: flattened, and clipped to the shape when it is an adaptive one. */
    private fun drawn(icon: Drawable) =
        flat(if (outline != null && icon is AdaptiveIconDrawable) ShapedIcon(icon, outline) else icon)

    private fun flat(icon: Drawable) = flatIcon(context, icon, size)

    /** The shape's visible area as a 64×64 mask, for [legacyFill] to see what it would cut off. */
    private val shapeMask by lazy {
        val n = 64
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawPath(shapePath(looks.str("shape"), Rect(0, 0, n, n)), Paint(Paint.ANTI_ALIAS_FLAG))
        val px = IntArray(n * n).also { bmp.getPixels(it, 0, n, 0, 0, n, n) }
        bmp.recycle()
        BooleanArray(n * n) { px[it] ushr 24 >= 128 }
    }

    /** How much of the box the shape shows: what [normalized] scales legacy and pack icons to. */
    private val shapeExtent by lazy { visibleExtent(shapeMask.map { if (it) 255 else 0 }, 64) ?: 1f }

    /**
     * A legacy icon as an adaptive one, so the shape clips it: an icon shape that loses none of its art fills the
     * shape, its edge stretched out ([legacyFill]); any other sits on a plate ([plateTint]). Returns the drawable plus
     * any temporary full-size layer bitmap for the caller to recycle once flattened. Bump [ICON_CACHE_VERSION] if
     * changes here (or in [shapeOutline], [normalized], or [autogen]) alter rendered output for existing icons.
     */
    private fun reshaped(icon: Drawable): Pair<Drawable, Bitmap?> {
        val n = 64
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, n, n)
        icon.draw(Canvas(bmp))
        val px = IntArray(n * n).also { bmp.getPixels(it, 0, n, 0, 0, n, n) }
        bmp.recycle()
        val (color, extent, peel) =
            legacyFill(px, n, shapeMask)
                ?: run {
                    // The layer is 108 units with the shape's 72 in its middle: the icon's visible part takes
                    // PLATE_FILL of it.
                    val visible = visibleExtentPx(px, n) ?: 1f
                    val inset = ((1 - 2 * PLATE_FILL / (3 * visible)) / 2).coerceIn(0f, 0.4f)
                    return AdaptiveIconDrawable(ColorDrawable(plateTint(px, n)), InsetDrawable(icon, inset)) to null
                }
        // The icon's visible part is scaled to just past the shape's edge (1.04), so its own rounded corners are
        // clipped away and its edge colour fills the rest.
        val fill = ((1 - 2 * 1.04f / (3 * extent)) / 2).coerceIn(-0.25f, 0.4f)
        val m = (2 * size).coerceAtLeast(n)
        if (peel) {
            // A peeled icon is small inside its plate: enlarged to the shape's edge it went soft (#92). It grows only
            // up to its own pixels (never smaller than on its plate, 1/6), and its edge colour fills the shape around
            // it. The plate is cleared from a full-size copy, so none of it shows over the fill.
            val src = (icon as? BitmapDrawable)?.bitmap?.width ?: icon.intrinsicWidth
            val inset = maxOf(fill, minOf((1 - src / (1.5f * size)) / 2, 1 / 6f))
            val big = Bitmap.createBitmap(m, m, Bitmap.Config.ARGB_8888)
            icon.setBounds(0, 0, m, m)
            icon.draw(Canvas(big))
            val all = IntArray(m * m).also { big.getPixels(it, 0, m, 0, 0, m, m) }
            peelPlate(all, m, grow = maxOf(1, m / 48))
            big.setPixels(all, 0, m, 0, 0, m, m)
            return AdaptiveIconDrawable(
                ColorDrawable(color),
                InsetDrawable(BitmapDrawable(context.resources, big), inset),
            ) to big
        }
        val layer = Bitmap.createBitmap(m, m, Bitmap.Config.ARGB_8888)
        // The whole layer drawn once, the icon's edge stretched out over its corners and any shadow or halo past it.
        InsetDrawable(icon, fill).apply {
            setBounds(0, 0, m, m)
            draw(Canvas(layer))
        }
        val all = IntArray(m * m).also { layer.getPixels(it, 0, m, 0, 0, m, m) }
        extendEdge(all, m)
        layer.setPixels(all, 0, m, 0, 0, m, m)
        return AdaptiveIconDrawable(ColorDrawable(color), BitmapDrawable(context.resources, layer)) to layer
    }

    /** Scales a legacy icon so its visible (non-transparent) part is as wide as the shape's ([normalInset]). */
    private fun normalized(icon: Drawable): Drawable {
        val n = 64
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, n, n)
        icon.draw(Canvas(bmp))
        val px = IntArray(n * n).also { bmp.getPixels(it, 0, n, 0, 0, n, n) }
        bmp.recycle()
        val extent = visibleExtentPx(px, n) ?: return icon
        return InsetDrawable(icon, normalInset(extent, shapeExtent))
    }

    /**
     * Item-level custom icons drawn so far, by their custom string: home re-resolves every item on each render, and an
     * image or pack icon costs a decode. Held for this [Icons], so it already matches the settings that shape them; an
     * "app:" icon, drawn from another app, is dropped when that app changes ([forgetApps]).
     */
    private val customs = android.util.LruCache<String, Drawable>(32)

    /** Drops custom icons drawn from [pkgs] (both `"app:"` and `"pack:"`) and any parsed pack for [pkgs]. */
    fun forgetApps(pkgs: Set<String>) {
        for (k in customs.snapshot().keys) if (customIconTarget(k) in pkgs) customs.remove(k)
        for (k in builtIcons.snapshot().keys) {
            if (k.startsWith("act:") && k.removePrefix("act:").substringBefore('/') in pkgs) builtIcons.remove(k)
        }
        clearParsedPacks(pkgs)
    }

    /** Releases parsed icon packs without evicting active custom icons (used when cold misses settle). */
    fun dropPacks(): Boolean {
        var dropped = false
        synchronized(this) {
            if (cachedPack != null) dropped = true
            cachedPack = null
            packLoaded = false
            cachedCalendars = null
        }
        if (parsedPacks.size() > 0) dropped = true
        parsedPacks.evictAll()
        return dropped
    }

    /** Cached shaped/action icons, kept separate from user [customs] so neither evicts the other (#204). */
    private val builtIcons = android.util.LruCache<String, Drawable>(32)

    /** Evicts in-memory icon caches on memory pressure, without dropping parsed pack metadata. */
    fun evictCaches() {
        customs.evictAll()
        builtIcons.evictAll()
        clearBadImageUris()
    }

    /**
     * Releases cached custom icons and parsed icon packs under memory pressure or when hidden. Returns true if any
     * cached icon or parsed pack was dropped.
     */
    fun trim(all: Boolean): Boolean {
        var dropped = customs.size() > 0 || builtIcons.size() > 0
        customs.evictAll()
        builtIcons.evictAll()
        synchronized(this) {
            if (cachedPack != null) dropped = true
            cachedPack = null
            packLoaded = false
            cachedCalendars = null
        }
        if (all) {
            if (parsedPacks.size() > 0) dropped = true
            parsedPacks.evictAll()
        }
        return dropped
    }

    /**
     * Icon for a launcher action shortcut: an adaptive tile with [symbol] centred inside the 72/108 safe zone so it
     * honours the chosen icon shape, system adaptive mask, and themed-icon palette (#204).
     */
    fun action(bg: Int, fg: Int, symbol: String): Drawable {
        val colors = themeColors ?: (bg to fg)
        val key = "action:${colors.first}:${colors.second}:$symbol"
        builtIcons.get(key)?.let {
            return it
        }
        val adaptive =
            AdaptiveIconDrawable(ColorDrawable(colors.first), InsetDrawable(Symbol(symbol, colors.second, 0), 1f / 3f))
        return drawn(adaptive).also {
            builtIcons.put(key, it)
            markCachedBitmap(it)
        }
    }

    /**
     * Shapes, themes (API 33+ monochrome), and caches [base] under [cacheKey] without triggering a synchronous
     * cold-start icon-pack parse on `MainActivity.render()` (#204).
     */
    fun shaped(cacheKey: String, base: () -> Drawable): Drawable {
        builtIcons.get(cacheKey)?.let {
            return it
        }
        var icon = base()
        if (themeColors != null && android.os.Build.VERSION.SDK_INT >= 33)
            (icon as? AdaptiveIconDrawable)?.monochrome?.let { mono ->
                icon =
                    AdaptiveIconDrawable(
                        ColorDrawable(themeColors.first),
                        mono.mutate().apply { setTint(themeColors.second) },
                    )
            }
        return finished(icon, fromPack = false).also {
            builtIcons.put(cacheKey, it)
            markCachedBitmap(it)
        }
    }

    /** Shapes a preview drawable from [pack] without inserting into [customs] (#275). */
    fun previewPackIcon(pack: IconPack, drawableName: String): Drawable? =
        pack.drawable(drawableName)?.let { finished(it, fromPack = true) }

    fun custom(custom: String): Drawable? {
        if (custom.isEmpty()) return null
        customs.get(custom)?.let {
            return it
        }
        return customUncached(custom)?.also {
            customs.put(custom, it)
            markCachedBitmap(it)
        }
    }

    private fun customUncached(custom: String): Drawable? {
        // A picked image takes the icon shape unless this icon opted out (uriraw:), whatever Reshape legacy icons says,
        // as Nova does (#92, #132).
        imageIcon(custom)?.let { (uri, reshape) ->
            return image(Uri.parse(uri))?.let { if (reshape) drawnReshaped(it) else flat(it) }
        }
        return when {
            // Another app's icon, as this launcher draws it (pack, theming, shape). Gone app: null, so the default
            // shows.
            custom.startsWith("app:") ->
                custom
                    .removePrefix("app:")
                    .split("/")
                    .takeIf { it.size == 2 }
                    ?.let { (pkg, cls) ->
                        runCatching { context.packageManager.getActivityIcon(android.content.ComponentName(pkg, cls)) }
                            .getOrNull()
                            ?.let { base -> get(pkg, cls, "", older = { olderOf(pkg, cls) }) { base } }
                    }
            // A pack icon picked by hand is shaped like the pack's own icons (#132).
            custom.startsWith("pack:") -> {
                val (pkg, name) =
                    custom.removePrefix("pack:").split(":", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                (if (pkg == packPkg) pack else loadIconPack(context, pkg))?.drawable(name)?.let {
                    finished(it, fromPack = true)
                }
            }
            else -> null
        }
    }

    /** The app pkg/cls's [olderIcon], as the app's own icon shows with Android 7.1 icons on. */
    private fun olderOf(pkg: String, cls: String): Drawable? = runCatching {
        context
            .getSystemService(android.content.pm.LauncherApps::class.java)
            .resolveActivity(Intent().setClassName(pkg, cls), android.os.Process.myUserHandle())
            ?.let { olderIcon(context, it) }
    }
        .getOrNull()

    private fun image(uri: Uri): Drawable? {
        val key = uri.toString()
        if (key in badImageUris) return null
        val drawable = runCatching { loadImage(uri) }.getOrNull()
        if (drawable == null) badImageUris.add(key)
        return drawable
    }

    private fun loadImage(uri: Uri): Drawable? {
        // A photo picked as an icon can be 12 MP (48 MB decoded): read its size first and decode it subsampled.
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = context.contentResolver.openInputStream(uri) ?: return null
        boundsStream.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        // Bound the long side too, or a 150x100000 panorama decodes at full height (L45-3).
        opts.inSampleSize = sampleSize(maxOf(opts.outWidth, opts.outHeight), size)
        opts.inJustDecodeBounds = false
        var b =
            context.contentResolver.openInputStream(uri)?.use {
                // Null for a file that isn't a readable image: the default icon shows, not an empty one.
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null
        val orientation =
            runCatching {
                context.contentResolver.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                }
            }
                .getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        b = orientBitmap(b, orientation)
        val side = minOf(b.width, b.height)
        if (b.width != side || b.height != side) {
            val square = Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
            if (square !== b) b.recycle()
            b = square
        }
        return BitmapDrawable(context.resources, b)
    }

    private fun orientBitmap(b: Bitmap, orientation: Int): Bitmap {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                m.setRotate(180f)
                m.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.setRotate(90f)
                m.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> m.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.setRotate(-90f)
                m.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> m.setRotate(-90f)
            else -> return b
        }
        return runCatching { Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true) }
            .getOrNull()
            ?.also { if (it !== b) b.recycle() } ?: b
    }

    /** ADW-style theming for apps the pack doesn't list: back plate, masked and scaled icon, overlay. */
    private fun autogen(icon: Drawable, pkg: String, p: IconPack): Drawable? {
        // abs of the remainder, not of the hash: abs(Int.MIN_VALUE) stays negative; this keeps every other app's pick.
        fun pick(list: List<String>) = if (list.isEmpty()) null else p.drawable(list[abs(pkg.hashCode() % list.size)])
        val back = pick(p.back)
        val mask = pick(p.masks)
        val upon = pick(p.upons)
        if (back == null && mask == null && upon == null) return null
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        back?.let {
            it.setBounds(0, 0, size, size)
            it.draw(c)
        }
        val inner = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val ic = Canvas(inner)
        val pad = ((1 - p.scale.coerceIn(0.3f, 1f)) * size / 2).toInt()
        icon.setBounds(pad, pad, size - pad, size - pad)
        icon.draw(ic)
        mask?.let { m ->
            m.setBounds(0, 0, size, size)
            val maskBmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            try {
                m.draw(Canvas(maskBmp))
                val mode = if (maskDrawsShape(maskBmp)) PorterDuff.Mode.DST_IN else PorterDuff.Mode.DST_OUT
                ic.drawBitmap(maskBmp, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(mode) })
            } finally {
                maskBmp.recycle()
            }
        }
        c.drawBitmap(inner, 0f, 0f, null)
        inner.recycle()
        upon?.let {
            it.setBounds(0, 0, size, size)
            it.draw(c)
        }
        return BitmapDrawable(context.resources, bmp)
    }
}

/**
 * Whether an icon pack's `iconmask` draws the kept shape (opaque center, transparent corners → `DST_IN`) rather than
 * the cut-away border (transparent center, opaque corners → `DST_OUT`).
 */
internal fun maskDrawsShape(cornersAlpha: IntArray, centerAlpha: Int): Boolean =
    centerAlpha > 128 // An opaque center draws the kept shape, including a full-bleed opaque square mask (DST_IN).

internal fun maskDrawsShape(bmp: Bitmap): Boolean {
    val w = bmp.width
    val h = bmp.height
    if (w < 3 || h < 3) return false
    val corners =
        intArrayOf(
            bmp.getPixel(0, 0) ushr 24,
            bmp.getPixel(w - 1, 0) ushr 24,
            bmp.getPixel(0, h - 1) ushr 24,
            bmp.getPixel(w - 1, h - 1) ushr 24,
        )
    return maskDrawsShape(corners, bmp.getPixel(w / 2, h / 2) ushr 24)
}
