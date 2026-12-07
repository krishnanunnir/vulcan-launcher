package dev.vulcanlauncher.icons

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import dev.vulcanlauncher.model.SvgOp
import dev.vulcanlauncher.model.parseSvgPathOps
import kotlin.math.cos
import kotlin.math.sin

/**
 * Outlined icons in the Material Symbols style, drawn on a 24-unit grid with round 2-unit strokes. Drawn here (not
 * copied from an icon font) so the APK carries no third-party assets.
 */
class Symbol(private val name: String, private val color: Int, private val size: Int) : Drawable() {
    private val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private var opacity = 255
    private val tmpRect = RectF()
    private val tmpPath = Path()
    private val customFilled = name.startsWith("svgf:")
    private val customPath: Path? =
        when {
            name.startsWith("svg:") -> buildSvgPath(name.removePrefix("svg:"))
            name.startsWith("svgf:") -> buildSvgPath(name.removePrefix("svgf:"))
            else -> null
        }
    private lateinit var c: Canvas

    private fun buildSvgPath(d: String): Path? {
        val ops = parseSvgPathOps(d) ?: return null
        return Path().apply {
            for (op in ops) {
                when (op) {
                    is SvgOp.Move -> moveTo(op.x, op.y)
                    is SvgOp.Line -> lineTo(op.x, op.y)
                    is SvgOp.Cubic -> cubicTo(op.x1, op.y1, op.x2, op.y2, op.x, op.y)
                    is SvgOp.Quad -> quadTo(op.x1, op.y1, op.x, op.y)
                    SvgOp.Close -> close()
                }
            }
        }
    }

    override fun getIntrinsicWidth() = size

    override fun getIntrinsicHeight() = size

    private fun stroke() {
        paint.style = Paint.Style.STROKE
    }

    private fun fill() {
        paint.style = Paint.Style.FILL
    }

    private fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
        stroke()
        c.drawLine(x1, y1, x2, y2, paint)
    }

    private fun circle(x: Float, y: Float, r: Float) {
        stroke()
        c.drawCircle(x, y, r, paint)
    }

    private fun dot(x: Float, y: Float, r: Float = 1.7f) {
        fill()
        c.drawCircle(x, y, r, paint)
    }

    private fun rect(l: Float, t: Float, r: Float, b: Float, rad: Float, filled: Boolean = false) {
        if (filled) fill() else stroke()
        tmpRect.set(l, t, r, b)
        c.drawRoundRect(tmpRect, rad, rad, paint)
    }

    private fun arc(l: Float, t: Float, r: Float, b: Float, start: Float, sweep: Float) {
        stroke()
        tmpRect.set(l, t, r, b)
        c.drawArc(tmpRect, start, sweep, false, paint)
    }

    private fun poly(vararg p: Float, close: Boolean = false, filled: Boolean = false) {
        tmpPath.rewind()
        tmpPath.moveTo(p[0], p[1])
        for (i in 2 until p.size step 2) tmpPath.lineTo(p[i], p[i + 1])
        if (close) tmpPath.close()
        if (filled) fill() else stroke()
        c.drawPath(tmpPath, paint)
    }

    private fun path(filled: Boolean = false, build: Path.() -> Unit) {
        if (filled) fill() else stroke()
        tmpPath.rewind()
        tmpPath.build()
        c.drawPath(tmpPath, paint)
    }

    private fun eye() {
        path {
            moveTo(2f, 12f)
            quadTo(12f, 2.5f, 22f, 12f)
            quadTo(12f, 21.5f, 2f, 12f)
            close()
        }
        circle(12f, 12f, 3f)
    }

    override fun draw(canvas: Canvas) {
        c = canvas
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
        paint.color = color
        paint.alpha = (color ushr 24) * opacity / 255
        // The back arrow points the way back: right in right-to-left languages.
        if (name == "back" && layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL) canvas.scale(-1f, 1f, 12f, 12f)
        customPath?.let { p ->
            canvas.clipRect(0f, 0f, 24f, 24f)
            if (customFilled) fill() else stroke()
            canvas.drawPath(p, paint)
            canvas.restore()
            return
        }
        when (name) {
            "add" -> {
                line(12f, 5f, 12f, 19f)
                line(5f, 12f, 19f, 12f)
            }
            "close" -> {
                line(6f, 6f, 18f, 18f)
                line(18f, 6f, 6f, 18f)
            }
            "back" -> {
                line(19f, 12f, 5f, 12f)
                poly(11f, 6f, 5f, 12f, 11f, 18f)
            }
            "right" -> poly(9f, 6f, 15f, 12f, 9f, 18f)
            "star" ->
                poly(
                    12.0f,
                    3.6f,
                    14.4f,
                    9.4f,
                    20.6f,
                    9.8f,
                    15.8f,
                    13.8f,
                    17.3f,
                    19.9f,
                    12.0f,
                    16.6f,
                    6.7f,
                    19.9f,
                    8.2f,
                    13.8f,
                    3.4f,
                    9.8f,
                    9.6f,
                    9.4f,
                    close = true,
                )
            "sort" -> {
                line(4f, 7f, 20f, 7f)
                line(4f, 12f, 15f, 12f)
                line(4f, 17f, 10f, 17f)
            }
            "check" -> poly(5f, 12.5f, 10f, 17.5f, 19f, 7f)
            "search" -> {
                circle(10.5f, 10.5f, 6.5f)
                line(15.5f, 15.5f, 20f, 20f)
            }
            "mic" -> {
                rect(9f, 3f, 15f, 14f, 3f)
                arc(6f, 5f, 18f, 17f, 0f, 180f)
                line(12f, 17f, 12f, 21f)
            }
            "more" -> {
                dot(12f, 5f)
                dot(12f, 12f)
                dot(12f, 19f)
            }
            "drag" -> for (x in listOf(9f, 15f)) for (y in listOf(6f, 12f, 18f)) dot(x, y, 1.6f)
            "apps" -> for (x in listOf(6f, 12f, 18f)) for (y in listOf(6f, 12f, 18f)) dot(x, y, 1.9f)
            "widgets" -> {
                rect(3.5f, 3.5f, 10.5f, 10.5f, 2f)
                rect(13.5f, 3.5f, 20.5f, 10.5f, 2f)
                rect(3.5f, 13.5f, 10.5f, 20.5f, 2f)
                rect(13.5f, 13.5f, 20.5f, 20.5f, 2f)
            }
            "flashlight" -> {
                poly(7f, 3f, 17f, 3f, 17f, 7f, 14.5f, 11f, 14.5f, 21f, 9.5f, 21f, 9.5f, 11f, 7f, 7f, close = true)
                line(7f, 7f, 17f, 7f)
                dot(12f, 14.5f, 1.2f)
            }
            "bolt" -> poly(13f, 3f, 5f, 14f, 12f, 14f, 11f, 21f, 19f, 10f, 12f, 10f, close = true)
            "image" -> {
                rect(3f, 4f, 21f, 20f, 3f)
                circle(8.5f, 9.5f, 1.5f)
                poly(3f, 17f, 9f, 11.5f, 13f, 15f, 16f, 12.5f, 21f, 17f)
            }
            "carousel" -> {
                rect(7f, 4f, 17f, 20f, 2f)
                line(3f, 7f, 3f, 17f)
                line(21f, 7f, 21f, 17f)
            }
            "lock",
            "unlock" -> {
                rect(5f, 11f, 19f, 21f, 2f)
                arc(8f, 3f, 16f, 11f, 180f, if (name == "lock") 180f else 140f)
                line(8f, 7f, 8f, 11f)
                if (name == "lock") line(16f, 7f, 16f, 11f)
                dot(12f, 16f, 1.4f)
            }
            "settings" -> {
                line(4f, 7f, 7f, 7f)
                circle(9.5f, 7f, 2.5f)
                line(12f, 7f, 20f, 7f)
                line(4f, 17f, 12f, 17f)
                circle(14.5f, 17f, 2.5f)
                line(17f, 17f, 20f, 17f)
            }
            "edit" -> {
                poly(4f, 20f, 5f, 15.5f, 15f, 5.5f, 18.5f, 9f, 8.5f, 19f, close = true)
                line(13f, 7.5f, 16.5f, 11f)
            }
            "delete" -> {
                line(4f, 7f, 20f, 7f)
                poly(9f, 7f, 9f, 4f, 15f, 4f, 15f, 7f)
                poly(6f, 7f, 7f, 20f, 17f, 20f, 18f, 7f)
                line(10f, 11f, 10f, 16f)
                line(14f, 11f, 14f, 16f)
            }
            "info" -> {
                circle(12f, 12f, 9f)
                line(12f, 11f, 12f, 16.5f)
                dot(12f, 7.8f, 1.3f)
            }
            "resize" -> {
                poly(14f, 4f, 20f, 4f, 20f, 10f)
                line(20f, 4f, 13.5f, 10.5f)
                poly(10f, 20f, 4f, 20f, 4f, 14f)
                line(4f, 20f, 10.5f, 13.5f)
            }
            "show" -> eye()
            "hide" -> {
                eye()
                line(4f, 4f, 20f, 20f)
            }
            "folder" ->
                poly(
                    3f,
                    6.5f,
                    3.5f,
                    5f,
                    9.5f,
                    5f,
                    11.5f,
                    7.5f,
                    20.5f,
                    7.5f,
                    21f,
                    9f,
                    21f,
                    18.5f,
                    20f,
                    19.5f,
                    4f,
                    19.5f,
                    3f,
                    18.5f,
                    close = true,
                )
            "download" -> {
                line(12f, 4f, 12f, 15f)
                poly(7f, 10f, 12f, 15f, 17f, 10f)
                line(5f, 20f, 19f, 20f)
            }
            "link" -> {
                rect(3f, 8f, 13f, 16f, 4f)
                rect(11f, 8f, 21f, 16f, 4f)
                line(8f, 12f, 16f, 12f)
            }
            "notifications" -> {
                path {
                    moveTo(6f, 17f)
                    lineTo(6f, 11f)
                    arcTo(RectF(6f, 5f, 18f, 17f), 180f, 180f)
                    lineTo(18f, 17f)
                }
                line(4f, 17f, 20f, 17f)
                line(10.5f, 20.5f, 13.5f, 20.5f)
                line(12f, 3f, 12f, 5f)
            }
            "clock" -> {
                circle(12f, 12f, 9f)
                poly(12f, 7f, 12f, 12f, 15.5f, 14f)
            }
            "home" -> {
                poly(4f, 10.5f, 12f, 4f, 20f, 10.5f, 20f, 20f, 4f, 20f, close = true)
                poly(10f, 20f, 10f, 14.5f, 14f, 14.5f, 14f, 20f)
            }
            "dock" -> {
                rect(5.5f, 2.5f, 18.5f, 21.5f, 3f)
                line(9f, 18f, 15f, 18f)
            }
            "palette" -> {
                circle(12f, 12f, 9f)
                dot(7.5f, 11f)
                dot(10f, 7f)
                dot(14.5f, 7f)
                dot(17f, 11f)
            }
            "sun" -> {
                circle(12f, 12f, 4f)
                for (k in 0 until 8) {
                    val t = Math.toRadians(k * 45.0)
                    line(
                        12 + 7 * cos(t).toFloat(),
                        12 + 7 * sin(t).toFloat(),
                        12 + 9.5f * cos(t).toFloat(),
                        12 + 9.5f * sin(t).toFloat(),
                    )
                }
            }
            "briefcase" -> {
                rect(3f, 7f, 21f, 20f, 2f)
                poly(9f, 7f, 9f, 4f, 15f, 4f, 15f, 7f)
                line(3f, 13f, 21f, 13f)
            }
            "badge" -> {
                rect(3f, 7f, 17f, 21f, 4f)
                dot(18.5f, 5.5f, 3f)
            }
            "gesture" ->
                path {
                    moveTo(3f, 17f)
                    cubicTo(6f, 6f, 10f, 6f, 11.5f, 12f)
                    cubicTo(13f, 18f, 17f, 18f, 21f, 7f)
                }
            "tabs" -> {
                rect(3f, 5f, 21f, 19f, 2f)
                line(3f, 9.5f, 21f, 9.5f)
                line(10f, 5f, 10f, 9.5f)
            }
            "archive" -> {
                rect(3f, 4f, 21f, 9f, 1.5f)
                poly(5f, 9f, 5f, 19f, 6f, 20f, 18f, 20f, 19f, 19f, 19f, 9f)
                line(10f, 13f, 14f, 13f)
            }
            "refresh" -> {
                arc(5f, 5f, 19f, 19f, 40f, 290f)
                poly(19.5f, 4f, 19f, 8.5f, 14.5f, 8f)
            }
            "shield" ->
                path {
                    moveTo(12f, 3f)
                    lineTo(19f, 6f)
                    lineTo(19f, 11f)
                    cubicTo(19f, 16f, 16f, 19.5f, 12f, 21f)
                    cubicTo(8f, 19.5f, 5f, 16f, 5f, 11f)
                    lineTo(5f, 6f)
                    close()
                }
            "recents" -> {
                rect(4f, 8f, 16f, 20f, 2f)
                poly(8f, 4.5f, 18f, 4.5f, 19.5f, 6f, 19.5f, 16f)
            }
            "power" -> {
                arc(5f, 5f, 19f, 19f, 300f, 300f)
                line(12f, 3f, 12f, 11f)
            }
            "sparkle" ->
                path {
                    moveTo(12f, 3f)
                    quadTo(13f, 11f, 21f, 12f)
                    quadTo(13f, 13f, 12f, 21f)
                    quadTo(11f, 13f, 3f, 12f)
                    quadTo(11f, 11f, 12f, 3f)
                    close()
                }
            "play" -> poly(8f, 5f, 19f, 12f, 8f, 19f, close = true, filled = true)
            "pause" -> {
                rect(6.5f, 5f, 10.5f, 19f, 1f, filled = true)
                rect(13.5f, 5f, 17.5f, 19f, 1f, filled = true)
            }
            "prev" -> {
                poly(18f, 6f, 9f, 12f, 18f, 18f, close = true, filled = true)
                rect(6f, 6f, 8f, 18f, 1f, filled = true)
            }
            "next" -> {
                poly(6f, 6f, 15f, 12f, 6f, 18f, close = true, filled = true)
                rect(16f, 6f, 18f, 18f, 1f, filled = true)
            }
            "person" -> {
                circle(12f, 8f, 4f)
                arc(4.5f, 14f, 19.5f, 28f, 180f, 180f)
            }
            "globe" -> {
                circle(12f, 12f, 9f)
                c.drawOval(RectF(8f, 3f, 16f, 21f), paint.apply { style = Paint.Style.STROKE })
                line(3f, 12f, 21f, 12f)
            }
            "cloud" -> {
                path {
                    moveTo(6.5f, 18f)
                    lineTo(17.5f, 18f)
                    arcTo(RectF(14f, 11f, 21f, 18f), 90f, -180f)
                    arcTo(RectF(7f, 6.5f, 16.5f, 16f), 0f, -165f)
                    arcTo(RectF(3f, 10.5f, 10f, 18f), 255f, -165f)
                    close()
                }
            }
            "partly_cloudy" -> {
                arc(10.5f, 4.5f, 17.5f, 11.5f, 200f, 190f)
                line(14f, 2f, 14f, 3.2f)
                line(19.5f, 4.5f, 18.6f, 5.4f)
                line(21f, 9f, 19.5f, 9f)
                path {
                    moveTo(6f, 19f)
                    lineTo(16.5f, 19f)
                    arcTo(RectF(13f, 12.5f, 19.5f, 19f), 90f, -180f)
                    arcTo(RectF(6.5f, 9f, 15f, 17.5f), 0f, -165f)
                    arcTo(RectF(3f, 12.5f, 9.5f, 19f), 255f, -165f)
                    close()
                }
            }
            "rain" -> {
                path {
                    moveTo(6.5f, 14.5f)
                    lineTo(17.5f, 14.5f)
                    arcTo(RectF(14f, 8.5f, 20.5f, 14.5f), 90f, -180f)
                    arcTo(RectF(7f, 4.5f, 16f, 13.5f), 0f, -165f)
                    arcTo(RectF(3.5f, 8.5f, 9.5f, 14.5f), 255f, -165f)
                    close()
                }
                line(8f, 17.5f, 7f, 20.5f)
                line(12.5f, 17.5f, 11.5f, 20.5f)
                line(17f, 17.5f, 16f, 20.5f)
            }
            "storm" -> {
                path {
                    moveTo(6.5f, 14f)
                    lineTo(17.5f, 14f)
                    arcTo(RectF(14f, 8f, 20.5f, 14f), 90f, -180f)
                    arcTo(RectF(7f, 4f, 16f, 13f), 0f, -165f)
                    arcTo(RectF(3.5f, 8f, 9.5f, 14f), 255f, -165f)
                    close()
                }
                poly(13f, 14.5f, 10f, 18.5f, 12.5f, 18.5f, 11f, 22f)
            }
            "snow" -> {
                line(12f, 4f, 12f, 20f)
                line(5f, 8f, 19f, 16f)
                line(19f, 8f, 5f, 16f)
            }
            "moon" -> {
                path {
                    moveTo(19f, 14.5f)
                    arcTo(RectF(4.5f, 4.5f, 19.5f, 19.5f), 25f, 240f)
                    quadTo(12f, 14f, 19f, 14.5f)
                    close()
                }
            }
            "wind" -> {
                line(3f, 9f, 15.5f, 9f)
                arc(13f, 5f, 18f, 9f, 270f, 180f)
                line(3f, 13.5f, 18.5f, 13.5f)
                arc(16f, 13.5f, 21f, 18f, 270f, 180f)
                line(3f, 17.5f, 11f, 17.5f)
            }
            "droplet" -> {
                path {
                    moveTo(12f, 3.5f)
                    cubicTo(12f, 3.5f, 6f, 10.5f, 6f, 14.5f)
                    arcTo(RectF(6f, 8.5f, 18f, 20.5f), 180f, -180f)
                    cubicTo(18f, 10.5f, 12f, 3.5f, 12f, 3.5f)
                    close()
                }
            }
            "flame" -> {
                path {
                    moveTo(12f, 3.5f)
                    cubicTo(16f, 7.5f, 18f, 11f, 18f, 14.5f)
                    arcTo(RectF(6f, 8.5f, 18f, 20.5f), 0f, 180f)
                    cubicTo(6f, 11f, 8f, 8.5f, 10f, 7f)
                    quadTo(9.5f, 10f, 11.5f, 11f)
                    quadTo(11f, 7f, 12f, 3.5f)
                    close()
                }
            }
            else -> dot(12f, 12f, 4f)
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        opacity = alpha
        invalidateSelf()
    }

    override fun setColorFilter(filter: ColorFilter?) {}

    @Deprecated("Required override") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
