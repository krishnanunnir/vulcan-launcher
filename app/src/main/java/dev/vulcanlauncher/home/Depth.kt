package dev.vulcanlauncher.home

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.model.DrawerStyle
import dev.vulcanlauncher.model.drawerStyle
import dev.vulcanlauncher.ui.Palette
import dev.vulcanlauncher.ui.applyWindowBlur
import dev.vulcanlauncher.ui.housing
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.semBlur
import dev.vulcanlauncher.ui.viewBlur
import dev.vulcanlauncher.ui.windowBlur
import dev.vulcanlauncher.ui.withAlpha
import kotlin.math.roundToInt

/**
 * Dark status bar icons while a light panel ([over], or the drawer when it's null) covers home past halfway ([depth]).
 * The housing drawer stops below the status bar, over a dimmed home, and a dark scrim stays dark: light icons stay.
 * [forceDark]: always dark ("Dark"); [restDark]: dark while nothing covers home ("Auto" over a light wallpaper or bar).
 */
fun lightStatusIcons(
    depth: Float,
    darkTheme: Boolean,
    over: OverlayKind?,
    housingDrawer: Boolean,
    forceDark: Boolean,
    restDark: Boolean = false,
    coversTop: Boolean = true,
) =
    depth > 0.5f && !darkTheme && over?.darkScrim != true && (over != null && coversTop || !housingDrawer) ||
        forceDark ||
        depth <= 0.5f && restDark

/**
 * How far the home screen sits behind a panel: 0 at rest, 1 under an open panel. It sinks back slightly and its icons
 * blur through a RenderEffect. The wallpaper stays sharp: Android blurs behind a window only when its theme is
 * translucent, and a translucent home would keep the last app running behind it. Home keeps one, as `depth`.
 */
class Depth(private val a: MainActivity) {
    var value = 0f
        private set

    private var lastRenderContent: View? = null
    private var lastBlurRadius = -1f
    private var lastBarAppearance = -1

    /** Whether the wallpaper reads better under dark text, for "Auto" status bar icons; read in [watchWallpaper]. */
    private var lightWallpaper = false
    private var watchingWallpaper = false
    private var wallpaperQueryGen = 0
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var lastAnnouncedColors: WallpaperColors? = null
    private val wallpaperColors =
        if (Build.VERSION.SDK_INT >= 27)
            WallpaperManager.OnColorsChangedListener { colors, which ->
                if (which and WallpaperManager.FLAG_SYSTEM != 0) {
                    if (colors != null) lastAnnouncedColors = colors
                    lightWallpaper = supportsDarkText(colors ?: lastAnnouncedColors)
                    applySystemBarAppearance()
                }
            }
        else null

    /** While home is started ([on]), "Auto" status bar icons follow the wallpaper's colours off the UI thread. */
    fun watchWallpaper(on: Boolean) {
        if (Build.VERSION.SDK_INT < 27) return
        val listener = wallpaperColors ?: return
        val want = on && a.looks.str("darkStatusIcons") == "auto"
        val app = a.applicationContext
        if (!want) {
            if (!watchingWallpaper) return
            watchingWallpaper = false
            wallpaperQueryGen++
            a.runWallpaperTask {
                runCatching { WallpaperManager.getInstance(app).removeOnColorsChangedListener(listener) }
            }
            return
        }
        if (watchingWallpaper) return
        watchingWallpaper = true
        val gen = ++wallpaperQueryGen
        a.runWallpaperTask {
            val wm = WallpaperManager.getInstance(app)
            runCatching { wm.removeOnColorsChangedListener(listener) }
            val current = runCatching { wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull()
            if (current != null) lastAnnouncedColors = current
            val light = supportsDarkText(current ?: lastAnnouncedColors)
            runCatching { wm.addOnColorsChangedListener(listener, mainHandler) }
            mainHandler.post {
                if (wallpaperQueryGen == gen && watchingWallpaper && !a.isDestroyed && light != lightWallpaper) {
                    lightWallpaper = light
                    applySystemBarAppearance()
                }
            }
        }
    }

    /**
     * Android 12+ says whether dark text reads on the wallpaper; before, its main colour's brightness decides. A live
     * wallpaper that reports no colours gets light icons. Android gives one answer for the whole wallpaper, not its top
     * strip.
     */
    private fun supportsDarkText(c: WallpaperColors?): Boolean =
        when {
            c == null -> false
            Build.VERSION.SDK_INT >= 31 -> c.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
            Build.VERSION.SDK_INT >= 27 -> onColor(c.primaryColor.toArgb()) == Color.BLACK
            else -> false
        }

    /**
     * Applies light/dark system bar icon appearance via both `decorView.systemUiVisibility` (matching AndroidX
     * `WindowInsetsControllerCompat.Impl30` so legacy `DecorView` flags never disagree with `WindowInsetsController`
     * after lockscreen wake or OEM status-bar updates, #177) and [android.view.WindowInsetsController] on API 30+.
     */
    fun applySystemBarAppearance(force: Boolean = false, welcoming: Boolean = a.viewsReady && a.welcoming) {
        val housing = a.looks.drawerStyle() == DrawerStyle.HOUSING
        val icons = a.looks.str("darkStatusIcons")
        // Solid bars are painted in the theme's background, so "Auto" and the navigation bar's icons follow that.
        val lightBar = a.looks.str("statusBar") == "solid" && onColor(a.m3.surface) == Color.BLACK
        val restDark =
            icons == "auto" &&
                when (a.looks.str("statusBar")) {
                    "solid" -> lightBar
                    "shadow" -> false // the shade behind them is dark
                    else -> lightWallpaper
                }
        val fullFolder = a.overlay?.kind == OverlayKind.FOLDER && a.overlay?.coversTop == true
        val barDepth = if (fullFolder) 1f else value
        // The drawer, the Now page and a full-screen folder are light or dark by their own background — unless that
        // background is less than half opaque, in which case the wallpaper behind it decides.
        val dark =
            when {
                fullFolder ->
                    if (a.looks.int("folderAlpha") < 50) !lightWallpaper
                    else if (a.looks.str("folderColor") != "system")
                        onColor(a.looks.color("folderColor") or 0xFF000000.toInt()) == Color.WHITE
                    else a.m3.dark
                a.overlay?.kind == null -> {
                    val d = a.drawerOrNull
                    if (d != null && !d.housing && !d.glass && a.looks.int("drawerAlpha") < 50) !lightWallpaper
                    else d?.m3?.dark
                }
                a.overlay?.kind == OverlayKind.NOW ->
                    a.overlay?.view.let { (it as? NowPanel)?.m3 ?: it?.tag as? Palette }?.dark
                else -> null
            } ?: a.m3.dark
        val light =
            !welcoming &&
                lightStatusIcons(
                    barDepth,
                    dark,
                    a.overlay?.kind,
                    housing,
                    icons == "on",
                    restDark,
                    coversTop = a.overlay?.coversTop != false,
                )
        // The housing sheet leaves a dimmed strip under the status bar only: at the bottom it's light.
        // At rest with Auto status icons over a light wallpaper (and non-solid bars), darken 3-button nav icons too.
        val navRestDark = if (a.looks.str("statusBar") == "solid") lightBar else restDark
        val lightNav = !welcoming && lightStatusIcons(barDepth, dark, a.overlay?.kind, false, false, navRestDark)
        val appearance = (if (light) 1 else 0) or (if (lightNav) 2 else 0)
        if (!force && appearance == lastBarAppearance) return
        lastBarAppearance = appearance
        @Suppress("DEPRECATION")
        a.window.decorView.apply {
            val bits = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            val f =
                systemUiVisibility and
                    bits.inv() or
                    (if (light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else 0) or
                    (if (lightNav) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
            if (f != systemUiVisibility) systemUiVisibility = f
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val mask =
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            val icAppearance =
                (if (light) android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS else 0) or
                    (if (lightNav) android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0)
            a.window.insetsController?.setSystemBarsAppearance(icAppearance, mask)
        }
    }

    fun set(p: Float, blur: Boolean = true) {
        val clamped = p.coerceIn(0f, 1f)
        value = clamped
        // Dark status and navigation bar icons while a light panel covers home ("darkStatusIcons" is only for the
        // status bar over a light wallpaper).
        applySystemBarAppearance()
        val s = 1 - 0.04f * clamped
        if (a.content.scaleX != s) a.content.scaleX = s
        if (a.content.scaleY != s) a.content.scaleY = s
        a.wallpaperZoom(clamped)
        // The big clock text would read through a translucent panel and double up with its own clock.
        a.clocks.forEach { if (it.alpha != 1 - clamped) it.alpha = 1 - clamped }
        if (Build.VERSION.SDK_INT < 31) return
        val winR = if (clamped > 0f && a.windowBlur) (28 * a.dp * clamped).roundToInt() else 0
        a.applyWindowBlur(winR)
        // [blur] false: home is fading out under the drawer, so blurring it each frame would be wasted work.
        // Quantized to whole pixels and guarded against no-op updates: avoids rebuilding the full-screen RenderEffect
        // on every frame when unchanged.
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
    }

    /** Back to 0 for a rebuild. */
    fun reset() {
        lastRenderContent = null
        lastBlurRadius = -1f
        lastBarAppearance = -1
        a.applyWindowBlur(0)
        if (a.viewsReady) set(0f, blur = true) else value = 0f
    }
}

/**
 * The glass tint. [blurred] says whether what's behind is really blurred: then the tint is light, otherwise dense so
 * text stays readable over a sharp wallpaper.
 */
fun MainActivity.glassTint(blurred: Boolean, dark: Boolean = m3.dark, own: Int? = null): Int {
    val tint =
        when {
            dark -> if (blurred) 0x8C141416 else 0xE6161618
            else -> if (blurred) 0xA6F5F5F7 else 0xEBF7F7F9
        }.toInt()
    // A background of its own (Custom colors) tints the glass at the same strength.
    return own?.let { it and 0xFFFFFF or (tint and 0xFF000000.toInt()) } ?: tint
}

/** [frost]'s raised glass: lighter than a panel's tint, so a menu stands out over the drawer too. */
fun MainActivity.frostTint() = (if (m3.dark) 0xB32C2C30 else 0xC7FFFFFF).toInt()

/** [frost]'s hairline edge. */
fun MainActivity.frostEdge() = (if (m3.dark) 0x24FFFFFF else 0x1A000000).toInt()

/**
 * Frosted glass for a card or menu where a single view can blur what's behind it (Samsung): the glass tint, a hairline
 * edge and the blur. Elsewhere the housing, as with Blur off: a light tint over sharp icons reads as a smudge.
 */
fun MainActivity.frost(v: View, radius: Float, alphaPercent: Int = 100) {
    // See-through (folder Background opacity): a flat face and hairline, no shadow to show through it.
    if (!viewBlur && alphaPercent < 100) {
        v.background = rounded(m3.raised.withAlpha(alphaPercent), radius, frostEdge(), dp / 2)
        return
    }
    if (!viewBlur) {
        housing(v, radius)
        return
    }
    val tint = frostTint().withAlpha(alphaPercent)
    v.background = rounded(tint, radius, frostEdge(), dp / 2)
    // Samsung's blur draws instead of the background, so it carries the tint itself.
    v.semBlur((32 * dp).toInt(), tint, radius)
}
