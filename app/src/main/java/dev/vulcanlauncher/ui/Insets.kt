package dev.vulcanlauncher.ui

import android.app.Activity
import android.graphics.Insets
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

/** Pixel insets on each edge of a window or view. */
data class InsetsRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    companion object {
        val ZERO = InsetsRect(0, 0, 0, 0)
    }
}

/** Edge-wise maximum of two [InsetsRect]s. */
fun combineInsets(a: InsetsRect, b: InsetsRect) =
    InsetsRect(maxOf(a.left, b.left), maxOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))

/**
 * Whether the dock draws behind the bottom navigation bar. False when floating, in landscape (side dock), disabled, or
 * when a search bar sits below the dock at the bottom of the screen.
 */
fun dockBehindNav(
    dockBehindNav: Boolean,
    dockOn: Boolean,
    floatingDock: Boolean,
    landscape: Boolean,
    searchBar: String,
) = dockBehindNav && dockOn && !floatingDock && !landscape && searchBar != "bottom"

/** Resolved paddings and overlay insets for [dev.vulcanlauncher.MainActivity]'s root layout. */
data class HomeInsetLayout(
    val content: InsetsRect,
    val dockBottom: Int,
    val drawer: InsetsRect,
    val drawerStableBottom: Int,
    val dropBar: InsetsRect,
    val overlay: InsetsRect,
)

/**
 * Splits [barInsets] (stable system bars + cutouts, ignoring IME and transient bar hiding) and [imeInsets] (live bars +
 * cutouts + IME) across home's layers so the home grid and dock stay still when the keyboard opens while overlays,
 * drawer, and folder rename react to it.
 */
fun computeHomeInsets(
    barInsets: InsetsRect,
    imeInsets: InsetsRect,
    behindNav: Boolean,
    dropBarPad: Int,
): HomeInsetLayout {
    val left = maxOf(barInsets.left, imeInsets.left)
    val top = barInsets.top
    val right = maxOf(barInsets.right, imeInsets.right)
    val stableBottom = barInsets.bottom
    val activeBottom = maxOf(stableBottom, imeInsets.bottom)
    return HomeInsetLayout(
        content = InsetsRect(left, top, right, if (behindNav) 0 else stableBottom),
        dockBottom = if (behindNav) stableBottom else 0,
        drawer = InsetsRect(left, top, right, activeBottom),
        drawerStableBottom = stableBottom,
        dropBar = InsetsRect(left + dropBarPad, top + dropBarPad, right + dropBarPad, dropBarPad),
        overlay = InsetsRect(left, top, right, activeBottom),
    )
}

/** Width (px) for a bottom sheet inside a [boundsWidth]-wide window, capped at [maxSheetWidthPx]. */
fun sheetWidthPx(boundsWidth: Int, maxSheetWidthPx: Int) =
    if (boundsWidth > 0) minOf(boundsWidth, maxSheetWidthPx) else maxSheetWidthPx

/**
 * Horizontal padding (px) needed inside a horizontally centered [sheetWidth]-wide sheet within a [boundsWidth]-wide
 * window so content clears [leftInset] and [rightInset] without asymmetrically squashing wide centered sheets.
 */
fun centeredSheetSideInsets(boundsWidth: Int, sheetWidth: Int, leftInset: Int, rightInset: Int): Pair<Int, Int> {
    val sideMargin = ((boundsWidth - sheetWidth) / 2).coerceAtLeast(0)
    return (leftInset - sideMargin).coerceAtLeast(0) to (rightInset - sideMargin).coerceAtLeast(0)
}

/** Maximum inner content height (px) for a bottom sheet clear of [topInset], [padTop], and [padBottom]. */
fun sheetMaxContentHeight(boundsHeight: Int, topInset: Int, padTop: Int, padBottom: Int) =
    (boundsHeight - topInset - padTop - padBottom).coerceAtLeast(0)

/**
 * Reads window insets uniformly across API 26–37+.
 *
 * [includeIme]: include the soft keyboard on the bottom edge (sheets, drawer, icon grid, rename). [ignoreVisibility]:
 * read non-transient bar sizes even when another window hides them (#124). [hideStatusBar]: keep only display cutouts
 * on the top edge when the status bar is hidden.
 */
@Suppress("DEPRECATION")
fun readWindowInsets(
    ins: WindowInsets,
    includeIme: Boolean = false,
    ignoreVisibility: Boolean = false,
    hideStatusBar: Boolean = false,
): InsetsRect {
    if (Build.VERSION.SDK_INT >= 30) {
        val bars =
            if (ignoreVisibility) ins.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
            else ins.getInsets(WindowInsets.Type.systemBars())
        val cutout = ins.getInsets(WindowInsets.Type.displayCutout())
        val ime = if (includeIme) ins.getInsets(WindowInsets.Type.ime()) else Insets.NONE
        val combined = Insets.max(Insets.max(bars, cutout), ime)
        val top = if (hideStatusBar) cutout.top else combined.top
        return InsetsRect(combined.left, top, combined.right, combined.bottom)
    }
    val cutout = if (Build.VERSION.SDK_INT >= 28) ins.displayCutout else null
    val left = maxOf(ins.systemWindowInsetLeft, cutout?.safeInsetLeft ?: 0)
    val right = maxOf(ins.systemWindowInsetRight, cutout?.safeInsetRight ?: 0)
    val top =
        if (hideStatusBar) cutout?.safeInsetTop ?: 0 else maxOf(ins.systemWindowInsetTop, cutout?.safeInsetTop ?: 0)
    val baseBottom = if (ignoreVisibility) ins.stableInsetBottom else ins.systemWindowInsetBottom
    val bottom = maxOf(baseBottom, cutout?.safeInsetBottom ?: 0)
    return InsetsRect(left, top, right, bottom)
}

/** Current window insets attached to this view, or [InsetsRect.ZERO] before attach. */
fun View.currentWindowInsets(
    includeIme: Boolean = false,
    ignoreVisibility: Boolean = false,
    hideStatusBar: Boolean = false,
): InsetsRect =
    rootWindowInsets?.let { readWindowInsets(it, includeIme, ignoreVisibility, hideStatusBar) } ?: InsetsRect.ZERO

/** Full window bounds (width, height) in px, matching edge-to-edge windows on API 30+. */
@Suppress("DEPRECATION")
fun Activity.windowBounds(): Pair<Int, Int> =
    if (Build.VERSION.SDK_INT >= 30) {
        val b = windowManager.currentWindowMetrics.bounds
        b.width() to b.height()
    } else {
        val dm = resources.displayMetrics
        dm.widthPixels to dm.heightPixels
    }

/** Configures light/dark status and navigation bar icon appearance on [Window]. */
@Suppress("DEPRECATION")
fun Window.applySystemBarAppearance(lightStatus: Boolean, lightNav: Boolean) {
    if (Build.VERSION.SDK_INT >= 30) {
        // Ensure PhoneWindow has installed its DecorView before querying insetsController (API 35 NPE otherwise).
        decorView
        val mask =
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        val appearance =
            (if (lightStatus) WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS else 0) or
                (if (lightNav) WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0)
        insetsController?.setSystemBarsAppearance(appearance, mask)
    } else {
        var flags = decorView.systemUiVisibility
        flags =
            if (lightStatus) flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            else flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        if (Build.VERSION.SDK_INT >= 27) {
            flags =
                if (lightNav) flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                else flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        }
        decorView.systemUiVisibility = flags
    }
}

/** Styles an opaque surface window (Settings, IconGrid, PersonaProfile) edge-to-edge with matching bar appearance. */
@Suppress("DEPRECATION")
fun Window.styleSurfaceBars(surfaceColor: Int, dark: Boolean) {
    setBackgroundDrawable(ColorDrawable(surfaceColor))
    statusBarColor = surfaceColor
    navigationBarColor = surfaceColor
    if (Build.VERSION.SDK_INT >= 29) {
        isNavigationBarContrastEnforced = false
        isStatusBarContrastEnforced = false
    }
    if (Build.VERSION.SDK_INT >= 30) {
        decorView
        setDecorFitsSystemWindows(false)
        attributes = attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    } else if (Build.VERSION.SDK_INT >= 28) {
        attributes = attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }
    applySystemBarAppearance(lightStatus = !dark, lightNav = !dark)
}
