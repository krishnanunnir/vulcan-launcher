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

/** Page indicator under the home pages or horizontal drawer pages: signal dots, dots or a sliding line. */
class Indicator(
    context: Context,
    count: Int,
    private val style: String,
    private val color: Int,
    private val signal: Int = color,
    private val shadow: Boolean = true,
    private val collapseWhenSingle: Boolean = true,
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

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = context.resources.displayMetrics.density
    private val rect = RectF()

    /** The 0-based page index closest to tap position [x] in this view, or -1 if fewer than 2 pages. */
    fun pageAt(x: Float): Int {
        if (count < 2 || width <= 0) return -1
        val spacing = indicatorSpacing(width.toFloat(), count, d)
        return when (style) {
            "line" -> {
                val left = (width - spacing.lineSeg * count) / 2f
                ((x - left) / spacing.lineSeg).toInt().coerceIn(0, count - 1)
            }
            "plain",
            "signal" -> {
                val left = width / 2f - spacing.dotStep * (count - 1) / 2f
                kotlin.math.round((x - left) / spacing.dotStep).toInt().coerceIn(0, count - 1)
            }
            else -> {
                val dot = 6 * d
                val activeExtra = 12 * d
                val gap = spacing.pillGap
                val widths =
                    List(count) { i -> dot + activeExtra * (1 - kotlin.math.abs(position - i)).coerceIn(0f, 1f) }
                var cur = (width - widths.sum() - gap * (count - 1)) / 2f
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
        if (count < 2) return
        val cy = height / 2f
        val spacing = indicatorSpacing(width.toFloat(), count, d)
        if (style == "line") {
            val seg = spacing.lineSeg
            val left = (width - seg * count) / 2
            paint.color = color and 0x55FFFFFF
            canvas.drawRoundRect(rect.apply { set(left, cy - d, left + seg * count, cy + d) }, d, d, paint)
            paint.color = color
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
            val left = width / 2f - step * (count - 1) / 2
            if (shadow) paint.setShadowLayer(2 * d, 0f, 0.75f * d, 0x4D000000)
            for (i in 0 until count) {
                val near = (1 - kotlin.math.abs(position - i)).coerceIn(0f, 1f)
                paint.color =
                    blend(color and 0xFFFFFF or 0x80000000.toInt(), if (style == "plain") color else signal, near)
                canvas.drawCircle(left + step * i, cy, r, paint)
            }
            if (shadow) paint.clearShadowLayer()
            return
        }
        // M3-style dots: the current page stretches into a pill.
        val dot = 6 * d
        val activeExtra = 12 * d
        val gap = spacing.pillGap
        val widths = List(count) { i -> dot + activeExtra * (1 - kotlin.math.abs(position - i)).coerceIn(0f, 1f) }
        var x = (width - widths.sum() - gap * (count - 1)) / 2
        for (i in 0 until count) {
            val near = (widths[i] - dot) / activeExtra
            paint.color = color
            paint.alpha = (110 + 145 * near).toInt()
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
