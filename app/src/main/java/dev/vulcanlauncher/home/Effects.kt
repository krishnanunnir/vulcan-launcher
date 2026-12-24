package dev.vulcanlauncher.home

import android.graphics.Rect
import android.view.View
import dev.vulcanlauncher.R
import kotlin.math.abs

val EFFECTS =
    listOf(
        "simple",
        "cube",
        "flip",
        "flipVertical",
        "glass",
        "accordion",
        "cardStack",
        "inOut",
        "revolvingDoor",
        "tablet",
        "throw",
        "wipe",
        "zoomFade",
    )
val EFFECT_NAMES =
    listOf(
        R.string.effect_simple,
        R.string.effect_cube,
        R.string.effect_flip,
        R.string.effect_flipvertical,
        R.string.effect_glass,
        R.string.effect_accordion,
        R.string.effect_cardstack,
        R.string.effect_inout,
        R.string.effect_revolvingdoor,
        R.string.effect_tablet,
        R.string.effect_throw,
        R.string.effect_wipe,
        R.string.effect_zoomfade,
    )

/**
 * How a page is drawn while scrolling. Translations are in page widths/heights, pivots and clip are fractions. Pages
 * are laid out side by side, so [tx] = -offset keeps a page in place on screen.
 */
data class PageTransform(
    val rotationX: Float = 0f,
    val rotationY: Float = 0f,
    val rotation: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val alpha: Float = 1f,
    val tx: Float = 0f,
    val pivotX: Float = 0.5f,
    val pivotY: Float = 0.5f,
    val clipLeft: Float = 0f,
)

internal val IDENTITY_TRANSFORM = PageTransform()

/** [o] is the page's offset from the screen in page widths: 0 = on screen, -1 = one page left, 1 = one page right. */
fun pageTransform(effect: String, o: Float): PageTransform {
    if (o == 0f || abs(o) >= 1f || effect == "simple") return IDENTITY_TRANSFORM
    val a = abs(o)
    return when (effect) {
        "cube" -> PageTransform(rotationY = 90 * o, pivotX = if (o < 0) 1f else 0f)
        "flip" -> PageTransform(rotationY = -180 * o, tx = -o, alpha = if (a < 0.5f) 1f else 0f)
        "flipVertical" -> PageTransform(rotationX = 180 * o, tx = -o, alpha = if (a < 0.5f) 1f else 0f)
        "glass" -> PageTransform(tx = -o / 2, alpha = 1 - a)
        "accordion" -> PageTransform(scaleX = 1 - a, pivotX = if (o < 0) 0f else 1f, tx = 0f)
        "cardStack" ->
            if (o > 0) PageTransform(tx = -o, scaleX = 1 - a / 4, scaleY = 1 - a / 4, alpha = 1 - a)
            else IDENTITY_TRANSFORM
        "inOut" -> PageTransform(scaleX = 1 - a * 0.3f, scaleY = 1 - a * 0.3f)
        "revolvingDoor" -> PageTransform(rotationY = -90 * o, pivotX = 0f)
        "tablet" -> PageTransform(rotationY = -30 * o)
        "throw" -> PageTransform(rotation = 25 * o, pivotY = 1f, alpha = 1 - a / 2)
        "wipe" -> if (o > 0) PageTransform(tx = -o, clipLeft = o) else IDENTITY_TRANSFORM
        "zoomFade" -> PageTransform(tx = -o, scaleX = 1 - a / 2, scaleY = 1 - a / 2, alpha = 1 - a)
        else -> IDENTITY_TRANSFORM
    }
}

/** How a widget stack turns to its next widget (Settings, Home screen, Widget stack animation). */
val STACK_EFFECTS = listOf("flip", "slide", "cube")

/**
 * How a stacked widget [o] widths from showing is drawn with stack [effect]: "flip" turns it on its centre in place,
 * the way the finger moves; "slide" moves it sideways; "cube" turns it round the edge it shares with its neighbour.
 * Pages sit side by side and a stack's widgets all in one place, so [PageTransform.tx] here counts from that place.
 */
fun stackTransform(effect: String, o: Float): PageTransform {
    val t =
        when (effect) {
            "slide" -> IDENTITY_TRANSFORM
            "cube" -> pageTransform("cube", o)
            // The page turn reversed, to follow the finger; 0f - keeps an unturned 0 from becoming -0.
            else -> pageTransform("flip", o).let { it.copy(rotationY = 0f - it.rotationY) }
        }
    return t.copy(tx = o + t.tx)
}

fun View.applyTransform(t: PageTransform) {
    if (t === IDENTITY_TRANSFORM) {
        if (rotationX != 0f) rotationX = 0f
        if (rotationY != 0f) rotationY = 0f
        if (rotation != 0f) rotation = 0f
        if (scaleX != 1f) scaleX = 1f
        if (scaleY != 1f) scaleY = 1f
        if (alpha != 1f) alpha = 1f
        if (translationX != 0f) translationX = 0f
        val px = 0.5f * width
        val py = 0.5f * height
        if (pivotX != px) pivotX = px
        if (pivotY != py) pivotY = py
        if (clipBounds != null) clipBounds = null
        return
    }
    rotationX = t.rotationX
    rotationY = t.rotationY
    rotation = t.rotation
    scaleX = t.scaleX
    scaleY = t.scaleY
    alpha = t.alpha
    translationX = t.tx * width
    pivotX = t.pivotX * width
    pivotY = t.pivotY * height
    clipBounds = if (t.clipLeft > 0f) Rect((t.clipLeft * width).toInt(), 0, width, height) else null
}
