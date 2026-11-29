package dev.vulcanlauncher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import dev.vulcanlauncher.ui.blend

/** Page indicator under the home pages: signal dots, dots or a sliding line. */
class Indicator(
    context: Context,
    count: Int,
    private val style: String,
    private val color: Int,
    private val signal: Int = color,
) : View(context) {
    /** Pages shown; with one there's nothing to show, and it takes no room. */
    var count = count
        set(v) {
            field = v
            visibility = if (v > 1) VISIBLE else GONE
            invalidate()
        }

    init {
        visibility = if (count > 1) VISIBLE else GONE
    }

    var position = 0f
        set(v) {
            field = v
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = context.resources.displayMetrics.density
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        if (count < 2) return
        val cy = height / 2f
        if (style == "line") {
            val seg = 24 * d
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
            // the signal colour. A soft
            // shadow under each keeps them crisp on any wallpaper, as it does for the labels.
            val r = 3 * d
            val step = 14 * d
            val left = width / 2f - step * (count - 1) / 2
            paint.setShadowLayer(2 * d, 0f, 0.75f * d, 0x4D000000)
            for (i in 0 until count) {
                val near = (1 - kotlin.math.abs(position - i)).coerceIn(0f, 1f)
                paint.color =
                    blend(color and 0xFFFFFF or 0x80000000.toInt(), if (style == "plain") color else signal, near)
                canvas.drawCircle(left + step * i, cy, r, paint)
            }
            paint.clearShadowLayer()
            return
        }
        // M3-style dots: the current page stretches into a pill.
        val dot = 6 * d
        val gap = 6 * d
        val widths = List(count) { i -> dot + 12 * d * (1 - kotlin.math.abs(position - i)).coerceIn(0f, 1f) }
        var x = (width - widths.sum() - gap * (count - 1)) / 2
        for (i in 0 until count) {
            val near = (widths[i] - dot) / (12 * d)
            paint.color = color
            paint.alpha = (110 + 145 * near).toInt()
            canvas.drawRoundRect(RectF(x, cy - dot / 2, x + widths[i], cy + dot / 2), dot / 2, dot / 2, paint)
            x += widths[i] + gap
        }
    }
}
