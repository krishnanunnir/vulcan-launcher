package dev.vulcanlauncher.home

import android.animation.ValueAnimator
import android.os.Build
import android.view.View
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.drawer.EASE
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
 * icons through a RenderEffect, the wallpaper (drawn by the system behind this window) through window blur.
 */
fun MainActivity.setDepth(p: Float, blur: Boolean = true) {
    depth = p
    // Dark status bar icons while a light panel covers home.
    @Suppress("DEPRECATION")
    window.decorView.apply {
        val light =
            lightStatusIcons(
                p,
                m3.dark,
                this@setDepth.overlay?.kind,
                looks.str("drawerStyle") == "housing",
                looks.on("darkStatusIcons"),
            )
        val f =
            if (light) systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            else systemUiVisibility and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        if (f != systemUiVisibility) systemUiVisibility = f
    }
    val s = 1 - 0.04f * p
    content.scaleX = s
    content.scaleY = s
    // The big clock text would read through a translucent panel and double up with its own clock.
    clocks.forEach { it.alpha = 1 - p }
    if (Build.VERSION.SDK_INT < 31) return
    // [blur] false: home is fading out under the drawer, so blurring it each frame would be wasted work.
    val r = if (blur && looks.on("blur")) 24 * dp * p else 0f
    content.setRenderEffect(
        if (r > 0.5f) android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.CLAMP)
        else null,
    )
    window.setBackgroundBlurRadius(if (windowBlur) (40 * dp * p).roundToInt() else 0)
}

/** Animates [setDepth] to 1 ([on]) or 0. */
fun MainActivity.blurHome(on: Boolean, animate: Boolean = false, duration: Long = 340) {
    depthAnim?.cancel()
    val to = if (on) 1f else 0f
    if (!animate) {
        setDepth(to)
        return
    }
    depthAnim =
        ValueAnimator.ofFloat(depth, to).apply {
            this.duration = duration
            interpolator = EASE
            addUpdateListener { setDepth(it.animatedValue as Float) }
            start()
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
