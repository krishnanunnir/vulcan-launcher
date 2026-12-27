package dev.vulcanlauncher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import dev.vulcanlauncher.ui.blend

internal data class IndicatorSpacing(val lineSeg: Float, val dotStep: Float, val pillGap: Float)

/** Clamps indicator geometry to [width] (with 16 dp side inset) so many-page drawers never clip or jump. */
internal fun indicatorSpacing(width: Float, count: Int, d: Float): IndicatorSpacing {
    val avail = (width - 32 * d).coerceAtLeast(0f)
    val n = maxOf(2, count)
    val lineSeg = minOf(24 * d, if (avail > 0f) avail / n else 24 * d)
    val dotStep = minOf(14 * d, if (avail > 0f) avail / (n - 1) else 14 * d)
    val baseTotal = 6 * d * n + 12 * d
    val pillGap = if (avail > 0f) ((avail - baseTotal) / (n - 1)).coerceIn(0f, 6 * d) else 6 * d
    return IndicatorSpacing(lineSeg, dotStep, pillGap)
}

/**
 * Where the indicator's row starts: [span] px of it in a strip [width] px wide, kept 16 dp off the screen's edges.
 * "left" and "right" hold it to one edge, anything else centres it (#323).
 */
internal fun indicatorRowStart(width: Float, span: Float, align: String, d: Float): Float {
    val room = (width - span).coerceAtLeast(0f)
    val inset = minOf(16 * d, room / 2)
    return when (align) {
        "left" -> inset
        "right" -> room - inset
        else -> room / 2
    }
}

/** Page indicator under the home pages or horizontal drawer pages: signal dots, dots or a sliding line. */
class Indicator(
    context: Context,
    count: Int,
    private val style: String,
    private val color: Int,
    private val signal: Int = color,
    private val shadow: Boolean = true,
    private val collapseWhenSingle: Boolean = true,
    /** "center", "left" or "right", as home's Page indicator › Alignment (#323). */
    private val align: String = "center",
) : View(context) {
    /** Temporarily hides and collapses the indicator (e.g. while drawer search replaces the pager). */
    var suppressed = false
        set(v) {
            if (field != v) {
                field = v
                updateVisibility()
            }
        }

    /** Pages shown; with one there's nothing to show, collapsing when [collapseWhenSingle] else keeping its slot. */
    var count = count
        set(v) {
            field = v
            updateVisibility()
            invalidate()
        }

    private fun updateVisibility() {
        visibility =
            when {
                suppressed -> GONE
                count > 1 -> VISIBLE
                collapseWhenSingle -> GONE
                else -> INVISIBLE
            }
    }

    init {
        updateVisibility()
    }

    var position = 0f
        set(v) {
            field = v
            invalidate()
        }

    /**
     * Alpha the indicator is drawn at, on top of the view's own alpha: auto-hide fades it out once the pages settle
     * (#323), so the strip keeps its place and the pages above it never move.
     */
    var fade = 1f
        set(v) {
            val a = v.coerceIn(0f, 1f)
            if (field != a) {
                field = a
                invalidate()
            }
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = context.resources.displayMetrics.density
    private val rect = RectF()

    /** [c] at [fade], on top of the alpha it already carries. */
    private fun toned(c: Int) = (c and 0xFFFFFF) or ((((c ushr 24) and 0xFF) * fade).toInt() shl 24)

    /** The 0-based page index closest to tap position [x] in this view, or -1 if fewer than 2 pages. */
    fun pageAt(x: Float): Int {
        if (count < 2 || width <= 0) return -1
        val spacing = indicatorSpacing(width.toFloat(), count, d)
        return when (style) {
            "line" -> {
                val left = indicatorRowStart(width.toFloat(), spacing.lineSeg * count, align, d)
                ((x - left) / spacing.lineSeg).toInt().coerceIn(0, count - 1)
            }
            "plain",
            "signal" -> {
                val r = 3 * d
                val left = indicatorRowStart(width.toFloat(), spacing.dotStep * (count - 1) + 2 * r, align, d) + r
                kotlin.math.round((x - left) / spacing.dotStep).toInt().coerceIn(0, count - 1)
            }
            else -> {
                val dot = 6 * d
                val activeExtra = 12 * d
                val gap = spacing.pillGap
                val widths =
                    List(count) { i -> dot + activeExtra * (1 - kotlin.math.abs(position - i)).coerceIn(0f, 1f) }
                var cur = indicatorRowStart(width.toFloat(), dot * count + activeExtra + gap * (count - 1), align, d)
                var best = 0
                var bestDist = Float.MAX_VALUE
                for (i in 0 until count) {
                    val center = cur + widths[i] / 2f
                    val dist = kotlin.math.abs(x - center)
                    if (dist < bestDist) {
                        bestDist = dist
                        best = i
                    }
                    cur += widths[i] + gap
                }
                best
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (count < 2 || fade <= 0f) return
        val cy = height / 2f
        val spacing = indicatorSpacing(width.toFloat(), count, d)
        if (style == "line") {
            val seg = spacing.lineSeg
            val left = indicatorRowStart(width.toFloat(), seg * count, align, d)
            paint.color = toned(color and 0x55FFFFFF)
            canvas.drawRoundRect(rect.apply { set(left, cy - d, left + seg * count, cy + d) }, d, d, paint)
            paint.color = toned(color)
            canvas.drawRoundRect(
                rect.apply { set(left + seg * position, cy - 1.5f * d, left + seg * (position + 1), cy + 1.5f * d) },
                d,
                d,
                paint,
            )
            return
        }
        if (style == "plain" || style == "signal") {
            // A row of equal dots like a speaker grille; the current page's dot lights up: in full label colour, or in
            // the signal colour. A soft shadow under each keeps them crisp on any wallpaper, as it does for the labels.
            val r = 3 * d
            val step = spacing.dotStep
            val left = indicatorRowStart(width.toFloat(), step * (count - 1) + 2 * r, align, d) + r
            val shadowColor = toned(0x4D000000)
            val drawShadow = shadow && (shadowColor ushr 24) > 0
            if (drawShadow) paint.setShadowLayer(2 * d, 0f, 0.75f * d, shadowColor)
            for (i in 0 until count) {
                val near = (1 - kotlin.math.abs(position - i)).coerceIn(0f, 1f)
                paint.color =
                    toned(
                        blend(color and 0xFFFFFF or 0x80000000.toInt(), if (style == "plain") color else signal, near),
                    )
                canvas.drawCircle(left + step * i, cy, r, paint)
            }
            if (drawShadow) paint.clearShadowLayer()
            return
        }
        // M3-style dots: the current page stretches into a pill. The row is placed by its widest state, so it holds
        // still against its edge while the pill grows and shrinks.
        val dot = 6 * d
        val activeExtra = 12 * d
        val gap = spacing.pillGap
        val widths = List(count) { i -> dot + activeExtra * (1 - kotlin.math.abs(position - i)).coerceIn(0f, 1f) }
        var x = indicatorRowStart(width.toFloat(), dot * count + activeExtra + gap * (count - 1), align, d)
        val baseAlpha = (color ushr 24) and 0xFF
        for (i in 0 until count) {
            val near = (widths[i] - dot) / activeExtra
            paint.color = color
            paint.alpha = (((110 + 145 * near) * (baseAlpha / 255f)) * fade).toInt()
            canvas.drawRoundRect(
                rect.apply { set(x, cy - dot / 2, x + widths[i], cy + dot / 2) },
                dot / 2,
                dot / 2,
                paint,
            )
            x += widths[i] + gap
        }
    }
}
