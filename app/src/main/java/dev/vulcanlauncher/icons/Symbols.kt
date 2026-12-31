package dev.vulcanlauncher.icons

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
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
    private lateinit var c: Canvas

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
            "left" -> poly(15f, 6f, 9f, 12f, 15f, 18f)
            "up" -> {
                line(12f, 19f, 12f, 5f)
                poly(6f, 11f, 12f, 5f, 18f, 11f)
            }
            "down" -> {
                line(12f, 5f, 12f, 19f)
                poly(6f, 13f, 12f, 19f, 18f, 13f)
            }
            // A crescent: a circle less a smaller one up and to the right, joined where they cross.
            "moon" ->
                path {
                    moveTo(19.94f, 13.02f)
                    arcTo(RectF(4f, 4f, 20f, 20f), 7.3f, 255.4f)
                    arcTo(RectF(10f, 1f, 23f, 14f), 211.9f, -153.8f)
                    close()
                }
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
            "padding" -> {
                rect(3.5f, 3.5f, 20.5f, 20.5f, 3f)
                rect(8.5f, 8.5f, 15.5f, 15.5f, 1.5f)
            }
            "layers" -> {
                rect(3.5f, 3.5f, 14.5f, 14.5f, 2f)
                rect(9.5f, 9.5f, 20.5f, 20.5f, 2f)
            }
            "share" -> {
                circle(17.5f, 5.5f, 2.5f)
                circle(6.5f, 12f, 2.5f)
                circle(17.5f, 18.5f, 2.5f)
                line(8.7f, 10.7f, 15.3f, 6.8f)
                line(8.7f, 13.3f, 15.3f, 17.2f)
            }
            "pin" -> {
                poly(8f, 3.5f, 16f, 3.5f, 15f, 10f, 18f, 14f, 6f, 14f, 9f, 10f, close = true)
                line(12f, 14f, 12f, 20.5f)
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
            "bookmark" -> poly(6.5f, 4f, 17.5f, 4f, 17.5f, 20f, 12f, 16f, 6.5f, 20f, close = true)
            "note" -> {
                rect(4.5f, 3.5f, 19.5f, 20.5f, 2f)
                line(8f, 8.5f, 16f, 8.5f)
                line(8f, 12.5f, 16f, 12.5f)
                line(8f, 16.5f, 13f, 16.5f)
            }
            "copy" -> {
                rect(8.5f, 8.5f, 19.5f, 20.5f, 2f)
                poly(5.5f, 15.5f, 4.5f, 15.5f, 4.5f, 4.5f, 15.5f, 4.5f, 15.5f, 5.5f)
            }
            "phone" ->
                path {
                    moveTo(6.5f, 4.5f)
                    lineTo(9.5f, 4.5f)
                    lineTo(10.8f, 8.5f)
                    lineTo(8.8f, 10.2f)
                    quadTo(10.2f, 13.8f, 13.8f, 15.2f)
                    lineTo(15.5f, 13.2f)
                    lineTo(19.5f, 14.5f)
                    lineTo(19.5f, 17.5f)
                    quadTo(19.5f, 19.8f, 17.2f, 19.8f)
                    quadTo(6.2f, 18.8f, 4.2f, 6.8f)
                    quadTo(4.2f, 4.5f, 6.5f, 4.5f)
                    close()
                }
            "message" -> {
                path {
                    moveTo(4.5f, 6f)
                    lineTo(19.5f, 6f)
                    lineTo(19.5f, 16.5f)
                    lineTo(9.5f, 16.5f)
                    lineTo(5.5f, 20f)
                    lineTo(5.5f, 16.5f)
                    lineTo(4.5f, 16.5f)
                    close()
                }
                line(8.5f, 10f, 15.5f, 10f)
                line(8.5f, 13f, 13.5f, 13f)
            }
            "calendar" -> {
                rect(4f, 5.5f, 20f, 20f, 2f)
                line(4f, 10f, 20f, 10f)
                line(8.5f, 3.5f, 8.5f, 7f)
                line(15.5f, 3.5f, 15.5f, 7f)
                dot(8.5f, 14f, 1.1f)
                dot(12f, 14f, 1.1f)
                dot(15.5f, 14f, 1.1f)
            }
            "filter" -> poly(4f, 5.5f, 20f, 5.5f, 14f, 12.5f, 14f, 19f, 10f, 17.5f, 10f, 12.5f, close = true)
            "history" -> {
                arc(4.5f, 4.5f, 19.5f, 19.5f, -40f, 290f)
                // Arrowhead tip at the arc's end (9.43, 4.95), barbs behind it along the tangent.
                poly(6.7f, 9.8f, 9.4f, 5f, 4.3f, 3f)
                poly(12f, 8f, 12f, 12.5f, 15f, 14.5f)
            }
            "tag" -> {
                poly(4f, 12f, 12f, 4f, 20f, 4f, 20f, 12f, 12f, 20f, close = true)
                dot(16f, 8f, 1.3f)
            }
            "music" -> {
                poly(9f, 18f, 9f, 5f, 19f, 3f, 19f, 16f)
                circle(6.5f, 18f, 2.5f)
                circle(16.5f, 16f, 2.5f)
            }
            "camera" -> {
                rect(3f, 7f, 21f, 20f, 2f)
                poly(8f, 7f, 9.5f, 4f, 14.5f, 4f, 16f, 7f)
                circle(12f, 13f, 3.5f)
            }
            "mail" -> {
                rect(3f, 5f, 21f, 19f, 2f)
                poly(3f, 7f, 12f, 13f, 21f, 7f)
            }
            "cart" -> {
                poly(3f, 4f, 5f, 4f, 7f, 15f, 18f, 15f, 20f, 7f, 6f, 7f)
                circle(9f, 19f, 1.5f)
                circle(17f, 19f, 1.5f)
            }
            "gamepad" -> {
                path {
                    moveTo(7f, 8f)
                    lineTo(17f, 8f)
                    quadTo(21f, 8f, 21f, 13f)
                    quadTo(21f, 18f, 17f, 18f)
                    lineTo(15f, 18f)
                    lineTo(13f, 15f)
                    lineTo(11f, 15f)
                    lineTo(9f, 18f)
                    lineTo(7f, 18f)
                    quadTo(3f, 18f, 3f, 13f)
                    quadTo(3f, 8f, 7f, 8f)
                    close()
                }
                line(7f, 11f, 7f, 15f)
                line(5f, 13f, 9f, 13f)
                dot(16f, 12f, 1.2f)
                dot(18f, 14f, 1.2f)
            }
            "heart" ->
                path {
                    moveTo(12f, 20f)
                    cubicTo(12f, 20f, 4f, 15f, 4f, 9f)
                    cubicTo(4f, 5f, 9f, 4f, 12f, 8f)
                    cubicTo(15f, 4f, 20f, 5f, 20f, 9f)
                    cubicTo(20f, 15f, 12f, 20f, 12f, 20f)
                    close()
                }
            "book" -> {
                poly(4f, 4f, 12f, 4f, 12f, 20f, 4f, 20f, close = true)
                poly(12f, 4f, 20f, 4f, 20f, 20f, 12f, 20f)
                line(12f, 4f, 12f, 20f)
            }
            "tool" -> {
                path {
                    moveTo(14f, 6f)
                    quadTo(14f, 3f, 17f, 3f)
                    quadTo(20f, 3f, 20f, 6f)
                    lineTo(20f, 7f)
                    lineTo(9f, 18f)
                    quadTo(7f, 21f, 4f, 21f)
                    quadTo(3f, 21f, 3f, 19f)
                    quadTo(3f, 17f, 6f, 15f)
                    lineTo(17f, 4f)
                    close()
                }
                circle(17f, 6f, 1.5f)
            }
            "cloud" ->
                path {
                    moveTo(7.5f, 18f)
                    lineTo(17.5f, 18f)
                    quadTo(21f, 18f, 21f, 14.5f)
                    quadTo(21f, 11.2f, 17.8f, 11f)
                    quadTo(17.2f, 6.5f, 12.5f, 6.5f)
                    quadTo(8.5f, 6.5f, 7.6f, 10.2f)
                    quadTo(4f, 10.4f, 4f, 14.2f)
                    quadTo(4f, 18f, 7.5f, 18f)
                    close()
                }
            "plane" ->
                poly(
                    12f,
                    3f,
                    14f,
                    9.5f,
                    20.5f,
                    13f,
                    20.5f,
                    15f,
                    14f,
                    13.5f,
                    14f,
                    18f,
                    16.5f,
                    19.5f,
                    16.5f,
                    21f,
                    12f,
                    19.5f,
                    7.5f,
                    21f,
                    7.5f,
                    19.5f,
                    10f,
                    18f,
                    10f,
                    13.5f,
                    3.5f,
                    15f,
                    3.5f,
                    13f,
                    10f,
                    9.5f,
                    close = true,
                )
            "car" -> {
                poly(5f, 11f, 7.5f, 6.5f, 16.5f, 6.5f, 19f, 11f)
                rect(3.5f, 11f, 20.5f, 17f, 2f)
                circle(7.5f, 17.5f, 1.8f)
                circle(16.5f, 17.5f, 1.8f)
            }
            "wallet" -> {
                rect(3.5f, 6f, 20.5f, 18.5f, 2.5f)
                rect(15f, 10.5f, 20.5f, 14.5f, 1.2f)
                dot(17.5f, 12.5f, 0.9f)
            }
            "gift" -> {
                rect(4f, 8.5f, 20f, 12f, 1f)
                rect(5.5f, 12f, 18.5f, 20f, 1.5f)
                line(12f, 8.5f, 12f, 20f)
                circle(9.5f, 6.5f, 2f)
                circle(14.5f, 6.5f, 2f)
            }
            "film" -> {
                rect(3.5f, 5f, 20.5f, 19f, 2f)
                line(7.5f, 5f, 7.5f, 19f)
                line(16.5f, 5f, 16.5f, 19f)
                line(3.5f, 9.5f, 7.5f, 9.5f)
                line(3.5f, 14.5f, 7.5f, 14.5f)
                line(16.5f, 9.5f, 20.5f, 9.5f)
                line(16.5f, 14.5f, 20.5f, 14.5f)
            }
            "headphones" -> {
                path {
                    moveTo(4f, 14f)
                    lineTo(4f, 12f)
                    quadTo(4f, 5f, 12f, 5f)
                    quadTo(20f, 5f, 20f, 12f)
                    lineTo(20f, 14f)
                }
                rect(3.5f, 13.5f, 7.5f, 19.5f, 1.8f)
                rect(16.5f, 13.5f, 20.5f, 19.5f, 1.8f)
            }
            "code" -> {
                poly(8f, 8f, 3.5f, 12f, 8f, 16f)
                poly(16f, 8f, 20.5f, 12f, 16f, 16f)
                line(13.5f, 6f, 10.5f, 18f)
            }
            "flag" -> {
                line(5.5f, 4f, 5.5f, 20f)
                poly(5.5f, 5f, 18.5f, 5f, 16f, 9.5f, 18.5f, 14f, 5.5f, 14f)
            }
            "coffee" -> {
                rect(4f, 8f, 15.5f, 17.5f, 2.5f)
                path {
                    moveTo(15.5f, 9.5f)
                    quadTo(20f, 9.5f, 20f, 12.5f)
                    quadTo(20f, 15.5f, 15.5f, 15.5f)
                }
                line(4f, 20f, 16.5f, 20f)
            }
            "map" -> {
                poly(
                    3.5f,
                    6.5f,
                    9f,
                    4.5f,
                    15f,
                    7f,
                    20.5f,
                    5f,
                    20.5f,
                    17.5f,
                    15f,
                    19.5f,
                    9f,
                    17f,
                    3.5f,
                    19f,
                    close = true,
                )
                line(9f, 4.5f, 9f, 17f)
                line(15f, 7f, 15f, 19.5f)
            }
            "paw" -> {
                circle(7f, 8.5f, 1.8f)
                circle(11f, 6f, 1.8f)
                circle(15.5f, 6.8f, 1.8f)
                circle(18.5f, 10.2f, 1.7f)
                path {
                    moveTo(12f, 11.5f)
                    quadTo(16.5f, 11.5f, 16.5f, 16.5f)
                    quadTo(16.5f, 19.5f, 12f, 18.5f)
                    quadTo(7.5f, 19.5f, 7.5f, 16.5f)
                    quadTo(7.5f, 11.5f, 12f, 11.5f)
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

/**
 * The curated set of built-in symbol names offered as drawer tab icons (#329, #348). Every name here is drawn by
 * [Symbol]; a restored or hand-edited backup naming anything else (other than a valid custom icon code) is ignored
 * ([dev.vulcanlauncher.model.tabIcon]).
 */
val TAB_ICONS =
    listOf(
        "apps",
        "star",
        "home",
        "briefcase",
        "folder",
        "globe",
        "music",
        "camera",
        "message",
        "phone",
        "mail",
        "cart",
        "gamepad",
        "heart",
        "bolt",
        "palette",
        "book",
        "tool",
        "settings",
        "lock",
        "calendar",
        "clock",
        "search",
        "mic",
        "person",
        "play",
        "download",
        "link",
        "pin",
        "tag",
        "archive",
        "shield",
        "refresh",
        "history",
        "bookmark",
        "note",
        "image",
        "sun",
        "moon",
        "sparkle",
        "widgets",
        "layers",
        "cloud",
        "plane",
        "car",
        "wallet",
        "gift",
        "film",
        "headphones",
        "code",
        "flag",
        "coffee",
        "map",
        "paw",
    )

/**
 * Filters tab icon picker entries by lowercase substring against either localized label or English symbol key (#348).
 */
fun filterTabIcons(items: List<Pair<String?, String>>, query: String): List<Pair<String?, String>> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return items
    return items.filter { (key, label) ->
        label.lowercase().contains(q) || (key != null && key.lowercase().contains(q))
    }
}
