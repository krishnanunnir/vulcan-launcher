package dev.vulcanlauncher.home

import android.graphics.Point
import android.view.Choreographer
import android.view.View
import dev.vulcanlauncher.icons.IconImage
import dev.vulcanlauncher.icons.IconView
import kotlin.math.abs

/**
 * The drag shadow of [v], held at [touch]. With [sways] (Wiggle "Held icon", Nova's adaptive-icon animation) a held
 * icon's picture lags behind the finger on a spring and sways inside its shape, then settles; an icon that doesn't fill
 * its shape (a bare logo) tips instead. The hidden icon itself draws the sway ([IconImage.swayX]); the shadow is drawn
 * again each frame it moves.
 */
class SwayShadow(private val v: View, private val touch: Point, sways: Boolean) :
    View.DragShadowBuilder(v), Choreographer.FrameCallback {
    private val img = (v as? IconView)?.image?.takeIf { sways && it.width > 0 }
    private val framed = img?.framed() == true
    private val max = (img?.let { minOf(it.width, it.height) } ?: 0) * IconImage.SWAY_MAX
    private var x = 0f
    private var y = 0f
    private var vx = 0f
    private var vy = 0f
    private var pushX = 0f // the finger's movement since the last frame
    private var pushY = 0f
    private var fingerX = Float.NaN
    private var fingerY = Float.NaN
    private var last = 0L
    private var running = false

    override fun onProvideShadowMetrics(size: Point, touchPoint: Point) {
        super.onProvideShadowMetrics(size, touchPoint)
        touchPoint.set(touch.x, touch.y)
    }

    /** The finger is at [x], [y] on the screen. */
    fun moved(x: Float, y: Float) {
        if (img == null) return
        if (!fingerX.isNaN()) {
            pushX += x - fingerX
            pushY += y - fingerY
        }
        fingerX = x
        fingerY = y
        if (running) return
        running = true
        last = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(now: Long) {
        val img = img ?: return
        val dt = if (last == 0L) 1 / 60f else ((now - last) / 1e9f).coerceIn(0.001f, 0.05f)
        last = now
        // The picture stays where it was as its shape moves on under it, and a spring pulls it back.
        vx += (-STIFF * x - DAMP * vx) * dt
        vy += (-STIFF * y - DAMP * vy) * dt
        x = (x + vx * dt - pushX * LAG).coerceIn(-max, max)
        y = (y + vy * dt - pushY * LAG).coerceIn(-max, max)
        pushX = 0f
        pushY = 0f
        val still = abs(x) < 0.3f && abs(y) < 0.3f && abs(vx) < 4f && abs(vy) < 4f
        if (still) {
            x = 0f
            y = 0f
        }
        show(img)
        if (still) running = false else Choreographer.getInstance().postFrameCallback(this)
    }

    private fun show(img: IconImage) {
        if (framed) {
            img.swayX = x
            img.swayY = y
            img.invalidate()
        } else img.rotation = if (max > 0) x / max * TIP else 0f
        v.updateDragShadow(this)
    }

    /** The drag is over: the icon rests. */
    fun end() {
        val img = img ?: return
        Choreographer.getInstance().removeFrameCallback(this)
        running = false
        img.swayX = 0f
        img.swayY = 0f
        img.rotation = 0f
        img.invalidate()
    }

    private companion object {
        const val STIFF = 250f // about 2.5 swings a second
        const val DAMP = 8f // a few swings before it settles
        const val LAG = 0.35f // the share of the finger's movement the picture lags behind
        const val TIP = 6f // degrees, at the furthest sway
    }
}
