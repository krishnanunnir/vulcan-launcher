package dev.vulcanlauncher.home

import android.animation.ValueAnimator
import android.os.Build
import android.view.View
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.drawer.EASE
import dev.vulcanlauncher.model.DrawerStyle
import dev.vulcanlauncher.model.drawerStyle
import dev.vulcanlauncher.ui.housing
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.semBlur
import dev.vulcanlauncher.ui.viewBlur
import dev.vulcanlauncher.ui.windowBlur
import dev.vulcanlauncher.ui.withAlpha
import kotlin.math.roundToInt

/**
 * Dark status bar icons while a light panel ([over], or the drawer when it's null) covers home past halfway ([depth]).
 * The housing drawer stops below the status bar, over a dimmed home, and a dark scrim stays dark: light icons stay.
 */
fun lightStatusIcons(depth: Float, darkTheme: Boolean, over: OverlayKind?, housingDrawer: Boolean, forceDark: Boolean) =
    depth > 0.5f && !darkTheme && over?.darkScrim != true && (over != null || !housingDrawer) || forceDark

/**
 * How far the home screen sits behind a panel: 0 at rest, 1 under an open panel. It sinks back slightly and blurs: the
 * icons through a RenderEffect, the wallpaper (drawn by the system behind this window) through window blur. Home keeps
 * one, as `depth`.
 */
class Depth(private val a: MainActivity) {
    var value = 0f
        private set

    private var anim: ValueAnimator? = null
    private var lastRenderContent: View? = null
    private var lastBlurRadius = -1f
    private var lastBgBlurRadius = -1

    fun set(p: Float, blur: Boolean = true) = applyDepth(p, blur, fromAnim = false)

    private fun applyDepth(p: Float, blur: Boolean, fromAnim: Boolean) {
        if (!fromAnim) cancel()
        val clamped = p.coerceIn(0f, 1f)
        value = clamped
        // Dark status and navigation bar icons while a light panel covers home ("darkStatusIcons" is only for the
        // status bar over a light wallpaper).
        @Suppress("DEPRECATION")
        a.window.decorView.apply {
            val housing = a.looks.drawerStyle() == DrawerStyle.HOUSING
            val light =
                lightStatusIcons(
                    clamped,
                    a.m3.dark,
                    a.overlay?.kind,
                    housing,
                    a.looks.on("darkStatusIcons") && !a.welcoming,
                )
            // The housing sheet leaves a dimmed strip under the status bar only: at the bottom it's light.
            val lightNav = lightStatusIcons(clamped, a.m3.dark, a.overlay?.kind, false, false)
            val bits = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            val f =
                systemUiVisibility and
                    bits.inv() or
                    (if (light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else 0) or
                    (if (lightNav) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
            if (f != systemUiVisibility) systemUiVisibility = f
        }
        val s = 1 - 0.04f * clamped
        if (a.content.scaleX != s) a.content.scaleX = s
        if (a.content.scaleY != s) a.content.scaleY = s
        // The big clock text would read through a translucent panel and double up with its own clock.
        a.clocks.forEach { if (it.alpha != 1 - clamped) it.alpha = 1 - clamped }
        if (Build.VERSION.SDK_INT < 31) return
        // [blur] false: home is fading out under the drawer, so blurring it each frame would be wasted work.
        // Quantized to whole pixels and guarded against no-op updates: avoids rebuilding the full-screen RenderEffect
        // and calling windowBlur/setBackgroundBlurRadius (Binder IPC) on every frame when unchanged.
        val effectiveR =
            if (blur && clamped > 0f && a.looks.on("blur")) (24 * a.dp * clamped).roundToInt().toFloat() else 0f
        if (a.content !== lastRenderContent || effectiveR != lastBlurRadius) {
            lastRenderContent = a.content
            lastBlurRadius = effectiveR
            a.content.setRenderEffect(
                if (effectiveR > 0f)
                    android.graphics.RenderEffect.createBlurEffect(
                        effectiveR,
                        effectiveR,
                        android.graphics.Shader.TileMode.CLAMP,
                    )
                else null,
            )
        }
        val bg = if (clamped > 0f && a.windowBlur) (40 * a.dp * clamped).roundToInt() else 0
        if (bg != lastBgBlurRadius) {
            lastBgBlurRadius = bg
            a.window.setBackgroundBlurRadius(bg)
        }
    }

    /** Animates [set] to 1 ([on]) or 0. */
    fun blur(on: Boolean, animate: Boolean = false, duration: Long = 340) {
        cancel()
        val to = if (on) 1f else 0f
        if (!animate) {
            applyDepth(to, blur = true, fromAnim = false)
            return
        }
        val alive = a.lifetime.token()
        anim =
            ValueAnimator.ofFloat(value, to).apply {
                this.duration = duration
                interpolator = EASE
                addUpdateListener { if (alive()) applyDepth(it.animatedValue as Float, blur = true, fromAnim = true) }
                addListener(
                    object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            if (anim === animation) anim = null
                        }

                        override fun onAnimationCancel(animation: android.animation.Animator) {
                            if (anim === animation) anim = null
                        }
                    },
                )
                start()
            }
    }

    /** Back to 0 for a rebuild. Through [set], not the field alone: the window's blur outlives the old views. */
    fun reset() {
        cancel()
        lastRenderContent = null
        lastBlurRadius = -1f
        lastBgBlurRadius = -1
        if (a.viewsReady) applyDepth(0f, blur = true, fromAnim = false)
        else {
            value = 0f
            if (Build.VERSION.SDK_INT >= 31) a.window.setBackgroundBlurRadius(0)
        }
    }

    /** Stops any running fade when the activity is destroyed. */
    fun cancel() {
        anim?.cancel()
        anim = null
    }
}

/**
 * The glass tint. [blurred] says whether what's behind is really blurred: then the tint is light, otherwise dense so
 * text stays readable over a sharp wallpaper.
 */
fun MainActivity.glassTint(blurred: Boolean): Int =
    when {
        m3.dark -> if (blurred) 0x8C141416 else 0xE6161618
        else -> if (blurred) 0xA6F5F5F7 else 0xEBF7F7F9
    }.toInt()

/** [frost]'s raised glass: lighter than a panel's tint, so a menu stands out over the drawer too. */
fun MainActivity.frostTint() =
    when {
        m3.dark -> if (viewBlur) 0xB32C2C30 else 0xF02C2C30
        else -> if (viewBlur) 0xC7FFFFFF else 0xF5FFFFFF
    }.toInt()

/** [frost]'s hairline edge. */
fun MainActivity.frostEdge() = (if (m3.dark) 0x24FFFFFF else 0x1A000000).toInt()

/**
 * Frosted glass for a card or menu: the glass tint, a hairline edge, and on Samsung a real blur of what's behind [v].
 */
fun MainActivity.frost(v: View, radius: Float, alphaPercent: Int = 100) {
    // See-through (folder Background opacity): a flat face and hairline, no shadow to show through it.
    if (!looks.on("blur") && alphaPercent < 100) {
        v.background = rounded(m3.raised.withAlpha(alphaPercent), radius, frostEdge(), dp / 2)
        return
    }
    if (!looks.on("blur")) {
        housing(v, radius)
        return
    }
    val tint = frostTint().withAlpha(alphaPercent)
    v.background = rounded(tint, radius, frostEdge(), dp / 2)
    // Samsung's blur draws instead of the background, so it carries the tint itself.
    if (viewBlur) v.semBlur((32 * dp).toInt(), tint, radius)
}
