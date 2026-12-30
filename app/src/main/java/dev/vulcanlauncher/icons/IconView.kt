package dev.vulcanlauncher.icons

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.LinearLayout
import android.widget.TextView
import dev.vulcanlauncher.R
import dev.vulcanlauncher.home.CellLayout
import dev.vulcanlauncher.model.BadgeMode
import dev.vulcanlauncher.model.badgeKeyProfile
import dev.vulcanlauncher.ui.blend
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.pressable

/** How an icon looks on one surface (home, dock, drawer, folder). */
class IconStyle(
    val sizePx: Int,
    val labels: Boolean,
    val labelSize: Float,
    val labelColor: Int,
    val shadow: Boolean,
    val iconShadow: Boolean,
    val horizontal: Boolean = false,
    val font: String = "sans-serif",
    val lines: Int = 1,
    val exactSize: Boolean = false,
) {
    /** Resolved once per surface style instead of calling Typeface.create() for every IconView. */
    val typeface: Typeface by
        lazy(LazyThreadSafetyMode.NONE) {
            if (font == "system") Typeface.DEFAULT else Typeface.create(font, Typeface.NORMAL)
        }
}

/**
 * Badge settings: style "off" / "dots" / "numeric" / "dynamic". [fromIcon]: each badge in its icon's [mainColor].
 * [insetDp]: inward shift (dp) from the corner overhang for dots and numeric badges.
 */
class BadgeStyle(
    val style: BadgeMode,
    val pos: String,
    val scale: Float,
    val color: Int,
    val shape: String = "circle",
    val fromIcon: Boolean = false,
    val insetDp: Float = 0f,
) {
    /** Pre-lightened fixed badge colour and contrast ink (computed once, reused across every icon when !fromIcon). */
    val lightColor: Int by lazy(LazyThreadSafetyMode.NONE) { lightenBadgeColor(color) }
    val lightInk: Int by lazy(LazyThreadSafetyMode.NONE) { onColor(lightColor) }
}

/** Fraction to blend DOTS and NUMERIC badges' resolved colour toward white (brighter shade). */
const val BADGE_LIGHTEN = 0.30f

/** Fraction of a badge's radius that overhangs past the icon corner before any inward offset is applied. */
internal const val BADGE_OVERHANG_RATIO = 0.55f

private const val COLOR_ALPHA_MASK = 0xFF000000.toInt()
private const val COLOR_RGB_MASK = 0x00FFFFFF
private const val COLOR_OPAQUE_WHITE = 0xFFFFFFFF.toInt()

/** Returns [color] lightened toward white by [factor] while preserving its alpha channel. */
fun lightenBadgeColor(color: Int, factor: Float = BADGE_LIGHTEN): Int {
    val rgb = blend(color, COLOR_OPAQUE_WHITE, factor.coerceIn(0f, 1f))
    return (color and COLOR_ALPHA_MASK) or (rgb and COLOR_RGB_MASK)
}

/** Badge center coordinate along one axis, shifted inward by [inset] px from the corner overhang. */
fun badgeAxisCenter(
    edge: Float,
    half: Float,
    over: Float,
    room: Float,
    inset: Float,
    atEnd: Boolean,
): Float {
    val shift = minOf(over, room) - inset
    return if (atEnd) edge - half + shift else edge + half - shift
}

/**
 * The colour an icon reads as, from its ARGB [pixels]: the most common hue among its colourful pixels, or the average
 * of all of it when under a fifth is colourful (a grey or black-and-white icon).
 */
fun mainColor(pixels: IntArray): Int {
    val hues = Array(12) { LongArray(4) } // per 30° of hue: count, red, green, blue
    val all = LongArray(4)
    for (p in pixels) {
        if (p ushr 24 < 128) continue
        val r = p shr 16 and 0xFF
        val g = p shr 8 and 0xFF
        val b = p and 0xFF
        val sums = mutableListOf(all)
        val max = maxOf(r, g, b)
        val d = (max - minOf(r, g, b)).toFloat()
        if (max >= 50 && d >= max / 4f) {
            val h = if (max == r) (g - b) / d else if (max == g) 2 + (b - r) / d else 4 + (r - g) / d
            sums += hues[((h * 2 + 12) % 12).toInt().coerceIn(0, 11)]
        }
        for (s in sums) {
            s[0]++
            s[1] += r.toLong()
            s[2] += g.toLong()
            s[3] += b.toLong()
        }
    }
    if (all[0] == 0L) return 0xFF9E9E9E.toInt()
    val best = hues.maxBy { it[0] }.takeIf { it[0] * 5 >= all[0] } ?: all
    return (0xFF shl 24) or
        ((best[1] / best[0]).toInt() shl 16) or
        ((best[2] / best[0]).toInt() shl 8) or
        (best[3] / best[0]).toInt()
}

private val badgeOutlines = java.util.concurrent.ConcurrentHashMap<String, List<Pair<Float, Float>>>()

/** Badge outline in the unit square for [pos]; a teardrop's point faces the icon's centre. */
fun badgeOutline(shape: String, pos: String): List<Pair<Float, Float>> {
    if (shape != "teardrop") return shapeOutline(shape) ?: shapeOutline("circle")!!
    val key = "$shape|$pos"
    return badgeOutlines.getOrPut(key) {
        val o = shapeOutline(shape) ?: shapeOutline("circle")!!
        val mx = pos.endsWith("Right")
        val my = pos.startsWith("bottom") // the outline's point is at the bottom right
        o.map { (x, y) -> (if (mx) 1 - x else x) to (if (my) 1 - y else y) }
    }
}

/**
 * Icon size and label visibility for a [w]x[h] cell (px) holding an icon of [size] over a [labelH]-tall label, which
 * sits a tenth of the icon below it: the icon shrinks to fit, keeping an eleventh of the cell as air (as much as Nova
 * keeps); if that would halve it, the label goes first. Under a label a sixteenth of the cell stays as air, down to
 * half the icon, so a two-line label doesn't touch the icon in the row below (#178).
 */
fun fitIcon(size: Int, w: Int, h: Int, labelH: Int, exact: Boolean = false): Pair<Int, Boolean> {
    if (exact) {
        // #266, #227: override the cell-height cap while clamping to cell width so dense grids never collide sideways.
        if (w <= 0 || h <= 0) return 0 to false
        return minOf(size, w) to true
    }
    val bare = minOf(size, w - w / 11, h - h / 11).coerceAtLeast(0)
    val withLabel = minOf(size, w - w / 11, (h - labelH) * 10 / 11)
    val aired = minOf(withLabel, (h - labelH - h / 16) * 10 / 11).coerceAtLeast(size / 2)
    return if (labelH == 0) bare to true else if (withLabel >= size / 2) aired to true else bare to false
}

/**
 * TalkBack can't drag: an item offers its menu, "Move to page", and optional directional cell/slot moves ([moveDirs]:
 * map of action ID → handler returning whether it moved) as accessibility actions instead.
 */
fun accessibleActions(
    v: View,
    menu: () -> Unit,
    move: (() -> Unit)? = null,
    moveDirs: Map<Int, () -> Boolean> = emptyMap(),
) {
    v.accessibilityDelegate =
        object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(AccessibilityAction(R.id.action_menu, host.context.getString(R.string.a11y_menu)))
                if (move != null)
                    info.addAction(AccessibilityAction(R.id.action_move, host.context.getString(R.string.move_to_page)))
                val dirLabels =
                    listOf(
                        R.id.action_move_up to R.string.move_up,
                        R.id.action_move_down to R.string.move_down,
                        R.id.action_move_left to R.string.move_left,
                        R.id.action_move_right to R.string.move_right,
                    )
                for ((id, label) in dirLabels) {
                    if (id in moveDirs) info.addAction(AccessibilityAction(id, host.context.getString(label)))
                }
            }

            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?) =
                when {
                    action == R.id.action_menu -> {
                        menu()
                        true
                    }
                    action == R.id.action_move && move != null -> {
                        move()
                        true
                    }
                    action in moveDirs -> {
                        moveDirs.getValue(action).invoke()
                        true
                    }
                    else -> super.performAccessibilityAction(host, action, args)
                }
        }
}

/**
 * Soft icon-shape silhouette shown during the rare async decode of an uncached icon, so labels never float over blank
 * voids. Shared across drawer cells on the UI thread with zero bitmap allocations.
 */
class ShapePlaceholderDrawable(private val shape: String, color: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private var path: android.graphics.Path? = null
    private var lastW = -1
    private var lastH = -1

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width()
        val h = b.height()
        if (w <= 0 || h <= 0) return
        if (path == null || w != lastW || h != lastH) {
            lastW = w
            lastH = h
            path = shapePath(shape, android.graphics.Rect(0, 0, w, h))
        }
        val dx = b.left.toFloat()
        val dy = b.top.toFloat()
        if (dx == 0f && dy == 0f) {
            canvas.drawPath(path!!, paint)
        } else {
            canvas.save()
            canvas.translate(dx, dy)
            canvas.drawPath(path!!, paint)
            canvas.restore()
        }
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(filter: android.graphics.ColorFilter?) {}

    @Deprecated("Required override") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/** The desaturated, faded look a paused space's (#73) or a suspended app's (#205) icon draws with. */
internal val iconGreyFilter: android.graphics.ColorFilter by
    lazy(LazyThreadSafetyMode.NONE) {
        android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })
    }

/** How faded a greyed icon draws. */
internal const val ICON_GREY_ALPHA = 140

/**
 * The faces [markGreyedFace] marked, so [IconImage] greys the profile badge drawn over one too (#337). Weak keys: an
 * entry lives exactly as long as its face does. Synchronized for off-thread shortcut face loaders (#243).
 */
private val greyedFaceMarks = java.util.WeakHashMap<Drawable, Boolean>()

/** [d], a desaturated and faded copy of an icon, marked so the profile badge drawn over it greys with it (#337). */
internal fun markGreyedFace(d: Drawable): Drawable = d.also {
    synchronized(greyedFaceMarks) { greyedFaceMarks[it] = true }
}

/** Whether [d] is a greyed face: a paused space's or a suspended app's icon (#73, #205). */
internal fun isGreyedFace(d: Drawable): Boolean = synchronized(greyedFaceMarks) { greyedFaceMarks.containsKey(d) }

/** The icon drawn with an optional drop shadow and notification badge. */
class IconImage(context: Context, icon: Drawable, private val shadow: Boolean, val badgeStyle: BadgeStyle) :
    View(context) {
    var icon = icon
        set(v) {
            if (field === v) return
            field = v
            invalidate()
        }

    private var alphaAnim: android.animation.ObjectAnimator? = null

    // Avoid allocating per-icon offscreen GPU saveLayers (and clipping badges outside view bounds) during alpha
    // reveals.
    override fun hasOverlappingRendering(): Boolean = false

    /** Cancels any in-flight reveal fade and restores full opacity (used when recycling a cell). */
    fun cancelReveal() {
        alphaAnim?.cancel()
        alphaAnim = null
        if (alpha != 1f) alpha = 1f
    }

    /**
     * Replaces a placeholder with a freshly decoded [d]. Uses a brief alpha reveal only when [animate] is true and the
     * view is attached, via a dedicated [ObjectAnimator] so it never cancels press-scale animations.
     */
    fun revealIcon(d: Drawable, animate: Boolean = true) {
        val wasPlaceholder = icon is ShapePlaceholderDrawable
        icon = d
        alphaAnim?.cancel()
        alphaAnim = null
        if (animate && wasPlaceholder && isAttachedToWindow && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            alpha = 0.25f
            alphaAnim =
                android.animation.ObjectAnimator.ofFloat(this, ALPHA, 0.25f, 1f).apply {
                    duration = 110L
                    start()
                }
        } else if (alpha != 1f) {
            alpha = 1f
        }
    }

    var badgeCount = 0
        set(v) {
            if (field == v) return
            field = v
            invalidate()
        }

    var badgeIcon: Drawable? = null
        set(v) {
            if (field === v) return
            field = v
            invalidate()
        }

    /** The work (or other) profile's badge, drawn over the icon's bottom corner at its edge (#320). */
    var profile: Drawable? = null
        set(v) {
            if (field === v) return
            field = v
            invalidate()
        }

    private val badgeOutline = badgeOutline(badgeStyle.shape, badgeStyle.pos)
    private val badgeInsetPx = badgeStyle.insetDp * resources.displayMetrics.density
    private val badgeRect = android.graphics.Rect()
    private var badgePath: android.graphics.Path? = null // rebuilt only when the badge moves or resizes
    private var hasCachedBadgeColor = false
    private var cachedRawBadgeColor = 0
    private var cachedLightBadgeColor = 0
    private var cachedBadgeInk = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = 0x66000000 }
    private val shadowDst = android.graphics.RectF()
    /**
     * Blank pixels above and below this image inside its IconView; a badge never draws past them onto a neighbour's
     * label.
     */
    var roomUp = 0
    var roomDown = 0
    /** Pixels from this image to its page's left and right edges; a badge never draws past them, off the screen. */
    var roomLeft = Int.MAX_VALUE / 2
    var roomRight = Int.MAX_VALUE / 2

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height)
        if (s <= 0) return
        val l = (width - s) / 2
        val t = (height - s) / 2
        if (
            shadow &&
                icon !is ShapePlaceholderDrawable &&
                (icon as? dev.vulcanlauncher.home.FolderIcon)?.hasPlaceholders != true
        ) {
            val entry =
                shadows[icon]
                    ?: if (!canvas.isHardwareAccelerated) {
                        (makeShadow(icon) ?: NO_SHADOW).also { shadows[icon] = it }
                    } else {
                        scheduleShadow(icon, this)
                        null
                    }
            if (entry != null && entry.bmp != null) {
                val scale = s / SHADOW_PX.toFloat()
                val left = l + entry.dx * scale
                val top = t + s / 30f + entry.dy * scale
                shadowDst.set(left, top, left + entry.bmp.width * scale, top + entry.bmp.height * scale)
                canvas.drawBitmap(entry.bmp, null, shadowDst, shadowPaint)
            }
        }
        icon.setBounds(l, t, l + s, t + s)
        if (swayX == 0f && swayY == 0f) icon.draw(canvas) else drawSwayed(canvas, l, t, s)
        profile?.let {
            val b = (s * 0.4f).toInt()
            val hasBadge = badgeCount > 0 && badgeStyle.style != BadgeMode.OFF
            val onLeft = profileBadgeOnLeft(layoutDirection == LAYOUT_DIRECTION_RTL, hasBadge, badgeStyle.pos)
            val x = if (onLeft) l else l + s - b
            it.setBounds(x, t + s - b, x + b, t + s)
            // A paused space's icon greys out, so its profile badge has to grey with it: drawn on top on its own, the
            // badge stayed in full colour beside a greyed icon (#337).
            if (isGreyedFace(icon)) drawGreyed(canvas, it) else it.draw(canvas)
        }
        if (badgeCount <= 0 || badgeStyle.style == BadgeMode.OFF) return
        val r = s * 0.16f * badgeStyle.scale * (if (badgeStyle.style == BadgeMode.DOTS) 0.8f else 1.25f)
        val dyn = badgeIcon
        val showsDyn = badgeStyle.style == BadgeMode.DYNAMIC && dyn != null
        val text =
            if (!showsDyn && badgeStyle.style != BadgeMode.DOTS) (if (badgeCount > 99) "99+" else "$badgeCount")
            else null
        val halfW =
            if (text != null) {
                paint.textSize = r * 1.2f
                paint.typeface = Typeface.DEFAULT_BOLD
                maxOf(r, paint.measureText(text) / 2f + r * 0.45f)
            } else r
        // Sits half off the icon's corner; IconView lets it draw past the image (#82).
        // In the first or last column a 64 dp icon is 4 dp from the screen edge, which cut the badge off: it moves in
        // to fit.
        val over = r * BADGE_OVERHANG_RATIO
        val insetPx = if (showsDyn) 0f else badgeInsetPx
        val cx =
            if (badgeStyle.pos.endsWith("Right"))
                badgeAxisCenter(
                    (l + s).toFloat(),
                    halfW,
                    over,
                    (width - l - s + roomRight).toFloat(),
                    insetPx,
                    atEnd = true,
                )
            else badgeAxisCenter(l.toFloat(), halfW, over, (l + roomLeft).toFloat(), insetPx, atEnd = false)
        // Vertically only as far as its own view's blank space, or it covers the label of the row above (or its own).
        val cy =
            if (badgeStyle.pos.startsWith("top"))
                badgeAxisCenter(t.toFloat(), r, over, roomUp.toFloat(), insetPx, atEnd = false)
            else badgeAxisCenter((t + s).toFloat(), r, over, roomDown.toFloat(), insetPx, atEnd = true)
        val l2 = (cx - halfW).toInt()
        val t2 = (cy - r).toInt()
        val r2 = (cx + halfW).toInt()
        val b2 = (cy + r).toInt()
        val existingPath = badgePath
        val path =
            if (
                existingPath != null &&
                    badgeRect.left == l2 &&
                    badgeRect.top == t2 &&
                    badgeRect.right == r2 &&
                    badgeRect.bottom == b2
            ) {
                existingPath
            } else {
                badgeRect.set(l2, t2, r2, b2)
                (if (halfW > r + 0.5f) {
                        android.graphics.Path().apply {
                            addRoundRect(android.graphics.RectF(badgeRect), r, r, android.graphics.Path.Direction.CW)
                        }
                    } else {
                        outlinePath(badgeOutline, badgeRect)
                    })
                    .also { badgePath = it }
            }
        if (showsDyn) {
            dyn.bounds = badgeRect
            canvas.save()
            canvas.clipPath(path)
            dyn.draw(canvas)
            canvas.restore()
            return
        }
        val useIconColor = usesDynamicBadgeColor()
        val fill = if (useIconColor) updateAndGetIconBadgeFill() else badgeStyle.lightColor
        val ink = if (useIconColor) cachedBadgeInk else badgeStyle.lightInk
        paint.color = fill
        canvas.drawPath(path, paint)
        if (text != null) {
            paint.color = ink // readable on a bright badge (#82), by the same contrast rule as the rest
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = r * 1.2f
            paint.typeface = Typeface.DEFAULT_BOLD
            canvas.drawText(
                text,
                cx,
                cy - (paint.ascent() + paint.descent()) / 2,
                paint,
            )
        }
    }

    private fun usesDynamicBadgeColor(): Boolean =
        badgeStyle.fromIcon &&
            icon !is ShapePlaceholderDrawable &&
            (icon as? dev.vulcanlauncher.home.FolderIcon)?.hasPlaceholders != true

    private fun updateAndGetIconBadgeFill(): Int {
        val raw = iconColorAsync(badgeStyle.color)
        if (!hasCachedBadgeColor || raw != cachedRawBadgeColor) {
            hasCachedBadgeColor = true
            cachedRawBadgeColor = raw
            cachedLightBadgeColor = lightenBadgeColor(raw)
            cachedBadgeInk = onColor(cachedLightBadgeColor)
        }
        return cachedLightBadgeColor
    }

    /**
     * Draws [d] desaturated and faded, as the greyed icon under it draws, then puts its own colour and alpha back: a
     * profile badge is shared by every icon of its profile.
     */
    private fun drawGreyed(canvas: Canvas, d: Drawable) {
        val filter = d.colorFilter
        val alpha = d.alpha
        d.colorFilter = iconGreyFilter
        d.alpha = ICON_GREY_ALPHA
        try {
            d.draw(canvas)
        } finally {
            d.colorFilter = filter
            d.alpha = alpha
        }
    }

    /**
     * A held icon's sway (Wiggle "Held icon", home/SwayShadow.kt): how far its picture is off centre inside its own
     * shape, in px, up to [SWAY_MAX] of its size.
     */
    var swayX = 0f
    var swayY = 0f

    /** The icon's own pixels are its shape: its picture, a little larger, slides about inside them. */
    private fun drawSwayed(canvas: Canvas, l: Int, t: Int, s: Int) {
        val r = android.graphics.RectF(l.toFloat(), t.toFloat(), (l + s).toFloat(), (t + s).toFloat())
        val shape = canvas.saveLayer(r, null)
        icon.draw(canvas)
        canvas.saveLayer(r, swayPaint)
        canvas.translate(swayX, swayY)
        // Just enough larger to cover its shape where it moved, if that is as little as 75 % of the icon.
        val zoom = 1 + 2.8f * kotlin.math.hypot(swayX, swayY) / s
        canvas.scale(zoom, zoom, r.centerX(), r.centerY())
        icon.draw(canvas)
        canvas.restoreToCount(shape)
    }

    /**
     * Whether [icon] fills its shape (a backdrop all the way to its sides), so its picture can sway inside it; a bare
     * logo can't. UI thread only.
     */
    fun framed(): Boolean {
        val px = pixels16() ?: return false
        return listOf(2 + 8 * 16, 13 + 8 * 16, 8 + 2 * 16, 8 + 13 * 16).all { px[it] ushr 24 > 0xC0 }
    }

    /** [icon]'s [mainColor], found once per icon drawable (icons are shared) from a 16 px copy. UI thread only. */
    fun iconColor(): Int =
        iconColors[icon] ?: pixels16()?.let(::mainColor)?.also { iconColors[icon] = it } ?: 0xFF9E9E9E.toInt()

    /**
     * Non-blocking [iconColor] for [onDraw]: returns the cached colour or fast-paths software bitmaps immediately, and
     * offloads GPU-backed `HARDWARE` icons to [shadowWorker] so [onDraw] never blocks on
     * `HardwareRenderer.syncAndDraw`.
     */
    private fun iconColorAsync(fallback: Int): Int {
        iconColors[icon]?.let {
            return it
        }
        val bmp = (icon as? android.graphics.drawable.BitmapDrawable)?.bitmap
        if (bmp != null && !bmp.isRecycled && bmp.config != Bitmap.Config.HARDWARE) {
            return bitmapPixels16(bmp)?.let(::mainColor)?.also { iconColors[icon] = it } ?: fallback
        }
        val d = icon
        if (colorWaiters.containsKey(d)) {
            val list = colorWaiters[d]!!
            if (list.none { it.get() === this }) list += java.lang.ref.WeakReference(this)
            return fallback
        }
        val list = ArrayList<java.lang.ref.WeakReference<IconImage>>(2)
        list += java.lang.ref.WeakReference(this)
        colorWaiters[d] = list
        val folderIcon = d as? dev.vulcanlauncher.home.FolderIcon
        if (bmp != null && !bmp.isRecycled) {
            shadowWorker.execute {
                val c = runCatching { bitmapPixels16(bmp)?.let(::mainColor) }.getOrNull() ?: fallback
                ui.post { finishColor(d, c) }
            }
        } else if (folderIcon != null) {
            shadowWorker.execute {
                val c =
                    runCatching {
                        val tmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                        try {
                            folderIcon.drawSoftware(Canvas(tmp), 16, silhouetteOnly = false)
                            val px = IntArray(16 * 16).also { tmp.getPixels(it, 0, 16, 0, 0, 16, 16) }
                            mainColor(px)
                        } finally {
                            tmp.recycle()
                        }
                    }
                        .getOrNull() ?: fallback
                ui.post { finishColor(d, c) }
            }
        } else {
            // Non-BitmapDrawable (other custom drawables): defer past the active draw pass so onDraw stays unblocked.
            ui.post {
                if (icon !== d) {
                    colorWaiters.remove(d)?.forEach { it.get()?.invalidate() }
                    return@post
                }
                val c = runCatching { pixels16()?.let(::mainColor) }.getOrNull() ?: fallback
                finishColor(d, c)
            }
        }
        return fallback
    }

    /** [icon] as 16×16 pixels, or null if a `HARDWARE` bitmap copy fails. */
    private fun pixels16(): IntArray? {
        val bmp = (icon as? android.graphics.drawable.BitmapDrawable)?.bitmap
        if (bmp != null && !bmp.isRecycled) return bitmapPixels16(bmp)
        val old = android.graphics.Rect(icon.bounds)
        // A software canvas refuses icons held by the GPU only (HARDWARE_ICONS), a folder's too: drawn as a window is.
        val shot =
            snapshot(16, 16) {
                icon.setBounds(0, 0, 16, 16)
                icon.draw(it)
            }
        icon.bounds = old
        val sw =
            if (shot.config != Bitmap.Config.HARDWARE) shot
            else shot.copy(Bitmap.Config.ARGB_8888, false).also { shot.recycle() } ?: return null
        val px = IntArray(16 * 16).also { sw.getPixels(it, 0, 16, 0, 0, 16, 16) }
        sw.recycle()
        return px
    }

    companion object {
        /** How far a held icon's picture may sway off centre, as a share of its size. */
        const val SWAY_MAX = 0.06f
        private val swayPaint =
            Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN) }
        private const val SHADOW_PX = 64
        private val iconColors = java.util.WeakHashMap<Drawable, Int>()
        private val colorWaiters =
            java.util.WeakHashMap<Drawable, MutableList<java.lang.ref.WeakReference<IconImage>>>()

        private fun bitmapPixels16(src: Bitmap): IntArray? {
            val sw =
                if (src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) ?: return null
                else src
            val small = Bitmap.createScaledBitmap(sw, 16, 16, true)
            val px = IntArray(16 * 16).also { small.getPixels(it, 0, 16, 0, 0, 16, 16) }
            if (small !== sw) small.recycle()
            if (sw !== src) sw.recycle()
            return px
        }

        private fun finishColor(d: Drawable, color: Int) {
            iconColors[d] = color
            colorWaiters.remove(d)?.forEach { it.get()?.invalidate() }
        }

        /**
         * Blurred ALPHA_8 shadow plus the offset returned by [Bitmap.extractAlpha] relative to the [SHADOW_PX] core.
         */
        private class ShadowBitmap(val bmp: Bitmap?, val dx: Int, val dy: Int)

        private val NO_SHADOW = ShadowBitmap(null, 0, 0)

        /**
         * Each icon's downscaled blurred ALPHA_8 shadow (~6 KB, drawn bilinearly at any icon size): icons are shared
         * across home/dock/drawer, so a recycled drawer view hits the cache immediately without recomputing. Dropped
         * with the icon or in [clearShadows]. UI thread only.
         */
        private val shadows = java.util.WeakHashMap<Drawable, ShadowBitmap>()
        private val shadowWaiters =
            java.util.WeakHashMap<Drawable, MutableList<java.lang.ref.WeakReference<IconImage>>>()
        private var shadowGeneration = 0
        private val ui = android.os.Handler(android.os.Looper.getMainLooper())
        private val shadowWorker =
            java.util.concurrent
                .ThreadPoolExecutor(
                    1,
                    1,
                    5L,
                    java.util.concurrent.TimeUnit.SECONDS,
                    java.util.concurrent.LinkedBlockingQueue(),
                ) { r ->
                    Thread(r, "vulcan-shadow").apply {
                        isDaemon = true
                        priority = Thread.NORM_PRIORITY - 1
                    }
                }
                .apply { allowCoreThreadTimeOut(true) }

        /** Registers [view] as waiting for [icon]'s shadow and posts one background extraction after frame 1. */
        private fun scheduleShadow(icon: Drawable, view: IconImage) {
            val existing = shadowWaiters[icon]
            if (existing != null) {
                if (existing.none { it.get() === view }) existing += java.lang.ref.WeakReference(view)
                return
            }
            val list = ArrayList<java.lang.ref.WeakReference<IconImage>>(2)
            list += java.lang.ref.WeakReference(view)
            shadowWaiters[icon] = list
            val gen = shadowGeneration
            // Post to the main looper (not view.post, which drops work if this first view detaches) so extraction
            // starts after frame 1 finishes on RenderThread without stranding other attached views sharing [icon].
            ui.post { if (gen == shadowGeneration) startShadow(icon, gen) }
        }

        private fun startShadow(icon: Drawable, gen: Int) {
            if (gen != shadowGeneration || shadowWaiters[icon] == null) return // cleared before post ran
            val folderIcon = icon as? dev.vulcanlauncher.home.FolderIcon
            val srcBmp = (icon as? android.graphics.drawable.BitmapDrawable)?.bitmap?.takeIf { !it.isRecycled }
            val clone = if (srcBmp == null && folderIcon == null) icon.constantState?.newDrawable()?.mutate() else null
            // FolderIcon renders its 64x64 shadow source purely in software off the UI thread so opening a drawer full
            // of folders never blocks the main thread on synchronous HardwareRenderer snapshots.
            val snapped =
                if (srcBmp == null && clone == null && folderIcon == null) {
                    runCatching {
                        snapshot(SHADOW_PX, SHADOW_PX) {
                            icon.setBounds(0, 0, SHADOW_PX, SHADOW_PX)
                            icon.draw(it)
                        }
                    }
                        .getOrNull()
                } else null
            if (srcBmp == null && clone == null && snapped == null && folderIcon == null) {
                shadowWaiters.remove(icon)
                shadows[icon] = NO_SHADOW
                return
            }
            shadowWorker.execute {
                val entry =
                    when {
                        srcBmp != null -> makeShadowFromBitmap(srcBmp)
                        folderIcon != null -> {
                            val bmp = runCatching {
                                Bitmap.createBitmap(SHADOW_PX, SHADOW_PX, Bitmap.Config.ARGB_8888).also {
                                    folderIcon.drawSoftware(Canvas(it), SHADOW_PX, silhouetteOnly = true)
                                }
                            }
                                .getOrNull()
                            bmp?.let { makeShadowFromBitmap(it, recycleInput = true) }
                        }
                        snapped != null -> makeShadowFromBitmap(snapped, recycleInput = true)
                        else -> makeShadow(clone!!)
                    }
                ui.post {
                    if (gen != shadowGeneration) return@post
                    val waiters = shadowWaiters.remove(icon)
                    shadows[icon] = entry ?: NO_SHADOW
                    if (entry != null && waiters != null) {
                        for (ref in waiters) {
                            ref.get()?.let { v -> if (v.isAttachedToWindow && v.icon === icon) v.invalidate() }
                        }
                    }
                }
            }
        }

        private fun makeShadowFromBitmap(src: Bitmap, recycleInput: Boolean = false): ShadowBitmap? =
            try {
                runCatching {
                    val sw =
                        if (src.config == Bitmap.Config.HARDWARE)
                            src.copy(Bitmap.Config.ARGB_8888, false) ?: return@runCatching null
                        else src
                    val scaled =
                        if (sw.width == SHADOW_PX && sw.height == SHADOW_PX) sw
                        else
                            Bitmap.createBitmap(SHADOW_PX, SHADOW_PX, Bitmap.Config.ARGB_8888).also { dst ->
                                Canvas(dst)
                                    .drawBitmap(
                                        sw,
                                        null,
                                        android.graphics.Rect(0, 0, SHADOW_PX, SHADOW_PX),
                                        Paint(Paint.FILTER_BITMAP_FLAG),
                                    )
                            }
                    try {
                        val radius = (SHADOW_PX / 24f).coerceAtLeast(0.5f)
                        val offset = IntArray(2)
                        val alpha =
                            scaled.extractAlpha(
                                Paint().apply { maskFilter = BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL) },
                                offset,
                            )
                        ShadowBitmap(alpha, offset[0], offset[1])
                    } finally {
                        if (scaled !== sw) scaled.recycle()
                        if (sw !== src) sw.recycle()
                    }
                }
                    .getOrNull()
            } finally {
                if (recycleInput && !src.isRecycled) src.recycle()
            }

        private fun makeShadow(icon: Drawable): ShadowBitmap? = runCatching {
            (icon as? android.graphics.drawable.BitmapDrawable)
                ?.bitmap
                ?.takeIf { !it.isRecycled }
                ?.let {
                    return makeShadowFromBitmap(it)
                }
            // Use snapshot() on API 35+ for all non-BitmapDrawable drawables too (e.g. LayerDrawable /
            // AdaptiveIconDrawable wrapping hardware bitmaps), because Picture-based rendered() drops hardware
            // bitmaps on Android 17.
            val r =
                snapshot(SHADOW_PX, SHADOW_PX) {
                    icon.setBounds(0, 0, SHADOW_PX, SHADOW_PX)
                    icon.draw(it)
                }
            makeShadowFromBitmap(r, recycleInput = true)
        }
            .getOrNull()

        /** Releases cached blurred shadow bitmaps under memory pressure. UI thread only. */
        fun clearShadows() {
            shadowGeneration++
            shadows.clear()
            shadowWaiters.clear()
        }
    }
}

/**
 * Icon plus label. [badgeKey] is the package whose notifications badge it ("" for none, several joined by "|" for
 * folders). A swipe up on the icon calls [onSwipe], a swipe down [onSwipeDown] (icon swipe actions), when set.
 */
class IconView(
    context: Context,
    label: CharSequence,
    icon: Drawable,
    style: IconStyle,
    badge: BadgeStyle,
    badgeKey: String,
    private val showProfile: Boolean = true,
) : LinearLayout(context) {
    var badgeKey = badgeKey
        private set

    val image = IconImage(context, icon, style.iconShadow, badge)
    var onSwipe: (() -> Unit)? = null
    var onSwipeDown: (() -> Unit)? = null
    private val sizePx = style.sizePx
    private val exactSize = style.exactSize
    private val text: TextView? =
        if (!style.labels) null
        else
            TextView(context).apply {
                text = label
                maxLines = if (style.horizontal) 1 else style.lines
                // Every label takes all its lines, so a one-line label's icon lines up with a two-line one's (#75).
                minLines = maxLines
                typeface = style.typeface
                ellipsize = android.text.TextUtils.TruncateAt.END
                textSize = style.labelSize
                gravity = if (style.horizontal) Gravity.START else Gravity.TOP or Gravity.CENTER_HORIZONTAL
                // A little air between icon and label; touching labels look cramped.
                // Side air too, so a label that fills its cell doesn't run into the next one.
                val side = (3 * resources.displayMetrics.density).toInt()
                // Under the icon, the gap above the label follows the icon's fitted size (see onMeasure).
                if (style.horizontal) setPaddingRelative(style.sizePx / 3, 0, 0, 0) else setPadding(side, 0, side, 0)
                if (style.shadow) setShadowLayer(4f, 0f, 1f, 0xAA000000.toInt())
                setTextColor(style.labelColor)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }

    init {
        orientation = if (style.horizontal) HORIZONTAL else VERTICAL
        gravity = if (style.horizontal) Gravity.CENTER_VERTICAL else Gravity.CENTER
        val profileKey = if (showProfile) badgeKey else ""
        contentDescription = profileLabel(context, label, profileKey)
        clipChildren = false // the badge pokes past the icon's corner
        (context as? dev.vulcanlauncher.VulcanActivity)?.let { a ->
            background = with(a) { pressable(null, 12 * resources.displayMetrics.density, style.labelColor) }
        }
        addView(image, LayoutParams(sizePx, sizePx))
        text?.let { addView(it) }
        image.profile = profileBadge(context, profileKey)
    }

    /** TalkBack reads the badge's count too, which is otherwise only pixels. */
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val n = image.badgeCount
        if (n <= 0 || image.badgeStyle.style == BadgeMode.OFF) return
        val count = resources.getQuantityString(R.plurals.a11y_notifications, n, n)
        if (android.os.Build.VERSION.SDK_INT >= 30) info.stateDescription = count
        else info.contentDescription = "$contentDescription, $count"
    }

    // A badge on a large icon reaches past its cell too, so the cell's container mustn't clip it either.
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        (parent as? ViewGroup)?.clipChildren = false
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val label = text?.takeIf { it.visibility == VISIBLE && orientation == VERTICAL }
        image.roomUp = image.top
        image.roomDown = label?.let { it.top - image.bottom } ?: (height - image.bottom)
        // ponytail: only on home pages and the dock, and to the page's edge, not the screen's: a padded page moves an
        // edge badge in though there is room. Use the position on screen if drawer or folder icons ever reach the edge.
        val page = parent as? CellLayout // null while dragged or in a list: no edge to keep to
        image.roomLeft = if (page != null) l + image.left else Int.MAX_VALUE / 2
        image.roomRight = if (page != null) page.width - r + (width - image.right) else Int.MAX_VALUE / 2
    }

    /** Shows another app in this view, for lists that recycle their views. */
    fun bind(label: CharSequence, icon: Drawable, badgeKey: String) {
        image.animate().cancel()
        image.cancelReveal()
        if (image.scaleX != 1f) image.scaleX = 1f
        if (image.scaleY != 1f) image.scaleY = 1f
        text?.let { if (it.text != label) it.text = label }
        val profileKey = if (showProfile) badgeKey else ""
        contentDescription = profileLabel(context, label, profileKey)
        image.icon = icon
        this.badgeKey = badgeKey
        image.profile = profileBadge(context, profileKey)
        if (visibility != VISIBLE) visibility = VISIBLE
    }

    /** Shrinks the icon (and drops the label) when the cell is too small for them, instead of clipping. */
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        if (orientation == VERTICAL) {
            fun avail(spec: Int) =
                if (MeasureSpec.getMode(spec) == MeasureSpec.UNSPECIFIED) 1 shl 24 else MeasureSpec.getSize(spec)
            val w = avail(widthSpec)
            val labelH =
                text?.run {
                    measure(
                        MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                    )
                    measuredHeight
                } ?: 0
            val (s, showLabel) = fitIcon(sizePx, w, avail(heightSpec), labelH, exact = exactSize)
            text?.let {
                val v = if (showLabel) VISIBLE else GONE
                if (it.visibility != v) it.visibility = v
                // Exact size: no gap above the label, so the icon truly renders at the configured dp (#266, #227).
                (it.layoutParams as LayoutParams).topMargin = if (exactSize) 0 else s / 10
            }
            val lp = image.layoutParams
            if (lp.width != s) lp.width = s
            if (lp.height != s) lp.height = s
        }
        super.onMeasure(widthSpec, heightSpec)
    }

    /**
     * Tactile 8 dp vertical nudge played when an icon's swipe-up ([dir] = -1) or swipe-down ([dir] = 1) action fires.
     */
    fun nudge(dir: Int) {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return
        val dy = dir * 8f * resources.displayMetrics.density
        image
            .animate()
            .translationY(dy)
            .setDuration(110)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                image
                    .animate()
                    .translationY(0f)
                    .setDuration(100)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .start()
            }
            .start()
    }

    /** Launcher3's press feedback: the icon grows to 1.1× while held, so a long-press visibly lifts it. */
    override fun dispatchSetPressed(pressed: Boolean) {
        super.dispatchSetPressed(pressed)
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) return
        val s = if (pressed) 1.1f else 1f
        image
            .animate()
            .scaleX(s)
            .scaleY(s)
            .setDuration(200)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()
    }
}

/**
 * Whether the profile badge sits at the bottom-left corner of an icon: bottom-end by default (right in LTR, left in
 * RTL), flipped to the opposite bottom corner when an active notification badge occupies that corner (#320).
 */
fun profileBadgeOnLeft(rtl: Boolean, hasBadge: Boolean, badgePos: String): Boolean =
    if (rtl) !(hasBadge && badgePos == "bottomLeft") else (hasBadge && badgePos == "bottomRight")

/**
 * Each profile's badge by `(serial, densityDpi, uiModeNight)`, shared by every icon in it (UI thread). Cleared on
 * memory pressure ([clearProfileCaches]).
 */
private val profileBadges = HashMap<Triple<Long, Int, Int>, Drawable?>()

/**
 * Each profile's TalkBack label template `(prefix, suffix)` by `(serial, localeTag)` (UI thread), so [IconView.bind]
 * never runs UserManager / PackageManager Binder IPCs while scrolling the drawer.
 */
private val profileLabelTemplates = HashMap<Pair<Long, String>, Pair<String, String>?>()

/** Releases cached profile badges and TalkBack label templates under memory pressure. UI thread only. */
fun clearProfileCaches() {
    profileBadges.clear()
    profileLabelTemplates.clear()
}

/**
 * Profile serials whose briefcase badge is hidden by Look & feel › Work profile badge (#338). Owned by
 * [Spaces] + [Looks] and refreshed on home rebuild/profile load — zero SharedPreferences reads or Binder IPC during
 * scroll.
 */
@Volatile internal var hiddenProfileBadgeSerials: Set<Long> = emptySet()

private const val PROFILE_LABEL_SENTINEL = "__VULCAN_LABEL__"

/**
 * Splits Android's badged sentinel [formatted] into `(prefix, suffix)` around [sentinel], or null when [formatted]
 * leaves it unchanged or omits [sentinel].
 */
fun parseProfileLabelTemplate(
    formatted: CharSequence,
    sentinel: String = PROFILE_LABEL_SENTINEL,
): Pair<String, String>? {
    val s = formatted.toString()
    val at = s.indexOf(sentinel)
    if (at < 0) return null
    val prefix = s.substring(0, at)
    val suffix = s.substring(at + sentinel.length)
    return if (prefix.isEmpty() && suffix.isEmpty()) null else prefix to suffix
}

/** Applies a cached `(prefix, suffix)` [template] to [label], returning [label] unchanged when null or empty. */
fun formatProfileLabel(label: CharSequence, template: Pair<String, String>?): CharSequence =
    if (template == null || label.isEmpty()) label else "${template.first}$label${template.second}"

/** Normalized geometry for refitting an oversized profile badge glyph onto a circular plate (#320). */
data class ProfileBadgeFit(val plateColor: Int, val plateRadius: Float, val glyphScale: Float)

private const val PROFILE_BADGE_MAX_GLYPH_RATIO = 0.80f
private const val PROFILE_BADGE_TARGET_GLYPH_RATIO = 0.74f
private const val PROFILE_BADGE_OUT_RADIUS_RATIO = 0.46875f // 60/128 → 0.375× icon in the 0.4× slot (AOSP 24/64)

/**
 * Inspects an [n]×[n] ARGB bitmap from `getUserBadgedDrawableForDensity` and returns refit parameters when its glyph
 * crowds or overflows a circular plate (as Android's 24×24 `ic_corp_badge_case` does on `ic_corp_badge_color`, #320).
 * Returns `null` when there is no uniform circular plate or the glyph already fits comfortably inside it.
 */
fun computeProfileBadgeFit(pixels: IntArray, n: Int): ProfileBadgeFit? {
    if (n <= 0 || pixels.size < n * n) return null
    val c = (n - 1) / 2f
    val minRing = n * 0.425f
    val maxRing = n * 0.49f
    val counts = HashMap<Int, Int>()
    var opaqueRing = 0
    for (y in 0 until n) {
        val dy = y - c
        for (x in 0 until n) {
            val p = pixels[y * n + x]
            if (p ushr 24 < 200) continue
            val d = kotlin.math.hypot(x - c, dy)
            if (d in minRing..maxRing) {
                val rgb = p or (0xFF shl 24)
                counts[rgb] = (counts[rgb] ?: 0) + 1
                opaqueRing++
            }
        }
    }
    if (opaqueRing == 0) return null
    val best = counts.maxBy { it.value }
    if (best.value * 2 < opaqueRing) return null
    val plateColor = best.key
    val pr = plateColor shr 16 and 0xFF
    val pg = plateColor shr 8 and 0xFF
    val pb = plateColor and 0xFF
    var plateRadius = 0f
    var maxGlyphRadius = 0f
    for (y in 0 until n) {
        val dy = y - c
        for (x in 0 until n) {
            val p = pixels[y * n + x]
            if (p ushr 24 < 128) continue
            val diff =
                maxOf(
                    kotlin.math.abs((p shr 16 and 0xFF) - pr),
                    kotlin.math.abs((p shr 8 and 0xFF) - pg),
                    kotlin.math.abs((p and 0xFF) - pb),
                )
            val d = kotlin.math.hypot(x - c, dy)
            if (diff <= 24) {
                if (d > plateRadius) plateRadius = d
            } else if (diff >= 48 && p ushr 24 >= 220) {
                if (d > maxGlyphRadius) maxGlyphRadius = d
            }
        }
    }
    if (plateRadius <= 0f || plateRadius > n * 0.54f) return null
    if (maxGlyphRadius <= plateRadius * PROFILE_BADGE_MAX_GLYPH_RATIO) return null
    return ProfileBadgeFit(
        plateColor = plateColor,
        plateRadius = plateRadius,
        glyphScale = (plateRadius * PROFILE_BADGE_TARGET_GLYPH_RATIO) / maxGlyphRadius,
    )
}

/**
 * Refits [raw] onto a circular plate matching AOSP's `ic_corp_icon_badge` proportions (with a soft drop shadow and
 * hairline rim) when its glyph overflows the system badge circle. Leaves already-padded or non-circular badges as-is.
 */
internal fun normalizeProfileBadge(
    res: android.content.res.Resources,
    raw: Drawable,
    fallbackSize: Int = 128,
): Drawable {
    val existing =
        (raw as? android.graphics.drawable.BitmapDrawable)?.bitmap?.takeIf {
            !it.isRecycled && it.config != Bitmap.Config.HARDWARE && it.width > 0 && it.width == it.height
        }
    val src =
        existing
            ?: Bitmap.createBitmap(fallbackSize, fallbackSize, Bitmap.Config.ARGB_8888).also { bmp ->
                val old = android.graphics.Rect(raw.bounds)
                raw.setBounds(0, 0, fallbackSize, fallbackSize)
                raw.draw(Canvas(bmp))
                raw.bounds = old
            }
    try {
        val size = src.width
        val px = IntArray(size * size)
        src.getPixels(px, 0, size, 0, 0, size, size)
        val fit = computeProfileBadgeFit(px, size) ?: return raw
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val cx = size / 2f
        val cy = size / 2f - size * 0.015f
        val outR = size * PROFILE_BADGE_OUT_RADIUS_RATIO
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // Soft downward drop shadow matching AOSP ic_corp_icon_badge_shadow.
        paint.color = 0x0F000000
        for (dy in floatArrayOf(0.005f, 0.012f, 0.020f, 0.028f)) {
            canvas.drawCircle(cx, cy + size * dy, outR, paint)
        }
        paint.color = fit.plateColor
        canvas.drawCircle(cx, cy, outR, paint)
        val drawScale = fit.glyphScale * (outR / fit.plateRadius)
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(drawScale, drawScale)
        canvas.translate(-cx, -size / 2f)
        canvas.drawBitmap(src, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        canvas.restore()
        val lum =
            (android.graphics.Color.red(fit.plateColor) * 299 +
                android.graphics.Color.green(fit.plateColor) * 587 +
                android.graphics.Color.blue(fit.plateColor) * 114) / 1000
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(1f, outR * 0.025f)
        paint.color = if (lum >= 128) 0x1A000000 else 0x26FFFFFF
        canvas.drawCircle(cx, cy, outR, paint)
        return android.graphics.drawable.BitmapDrawable(res, out)
    } finally {
        if (existing == null) src.recycle()
    }
}

/** The badge of the profile [badgeKey] names ([badgeKeyProfile]), null for the user's own. */
private fun profileBadge(context: Context, badgeKey: String): Drawable? {
    val serial = badgeKeyProfile(badgeKey) ?: return null
    // The work profile's briefcase badge can be turned off (#338); every surface that draws one asks here.
    if (serial in hiddenProfileBadgeSerials) return null
    val night = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
    val key = Triple(serial, context.resources.displayMetrics.densityDpi, night)
    if (key !in profileBadges)
        profileBadges[key] =
            context.getSystemService(android.os.UserManager::class.java).getUserForSerialNumber(serial)?.let { user ->
                // The badge alone: Android draws it into a blank square's bitmap, filling it.
                val n = 128
                val blank =
                    android.graphics.drawable.BitmapDrawable(
                        context.resources,
                        Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888),
                    )
                val raw =
                    context.packageManager.getUserBadgedDrawableForDensity(
                        blank,
                        user,
                        android.graphics.Rect(0, 0, n, n),
                        0,
                    )
                normalizeProfileBadge(context.resources, raw)
            }
    return profileBadges[key]
}

/** TalkBack label badged for [badgeKey]'s profile (e.g. "Work Chrome"), or [label] for the user's own profile. */
private fun profileLabel(context: Context, label: CharSequence, badgeKey: String): CharSequence {
    if (label.isEmpty()) return label
    val serial = badgeKeyProfile(badgeKey) ?: return label
    val key = serial to context.resources.configuration.locales.toLanguageTags()
    if (key !in profileLabelTemplates) {
        profileLabelTemplates[key] =
            context.getSystemService(android.os.UserManager::class.java).getUserForSerialNumber(serial)?.let { user ->
                runCatching { context.packageManager.getUserBadgedLabel(PROFILE_LABEL_SENTINEL, user) }
                    .getOrNull()
                    ?.let(::parseProfileLabelTemplate)
            }
    }
    return formatProfileLabel(label, profileLabelTemplates[key])
}

/**
 * Draws [icon] with [badgeKey]'s profile badge over its bottom-end corner, for surfaces outside [IconView] (widget
 * picker headers, app pickers, edit previews, #320). Returns [icon] unchanged for the user's own profile. Clones both
 * drawables when possible so alpha, colorFilter and bounds never mutate shared cache entries.
 */
fun withProfileBadge(context: Context, icon: Drawable, badgeKey: String): Drawable {
    val sharedBadge = profileBadge(context, badgeKey) ?: return icon
    val res = context.resources
    val ownIcon = icon.constantState?.newDrawable(res)?.mutate()
    val base = ownIcon ?: icon
    val ownBadge = sharedBadge.constantState?.newDrawable(res)?.mutate()
    val badge = ownBadge ?: sharedBadge
    val rtl = res.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    return object : Drawable() {
        override fun draw(canvas: Canvas) {
            val b = bounds
            val s = minOf(b.width(), b.height())
            if (s <= 0) return
            val oldIconBounds = if (ownIcon == null) android.graphics.Rect(base.bounds) else null
            val oldBadgeBounds = if (ownBadge == null) android.graphics.Rect(badge.bounds) else null
            base.bounds = b
            base.draw(canvas)
            val size = (s * 0.4f).toInt()
            val x = if (rtl) b.left else b.right - size
            badge.setBounds(x, b.bottom - size, x + size, b.bottom)
            badge.draw(canvas)
            if (oldIconBounds != null) base.bounds = oldIconBounds
            if (oldBadgeBounds != null) badge.bounds = oldBadgeBounds
        }

        override fun getIntrinsicWidth() = base.intrinsicWidth

        override fun getIntrinsicHeight() = base.intrinsicHeight

        override fun setAlpha(alpha: Int) {
            ownIcon?.alpha = alpha
            ownBadge?.alpha = alpha
        }

        override fun setColorFilter(filter: android.graphics.ColorFilter?) {
            ownIcon?.colorFilter = filter
            ownBadge?.colorFilter = filter
        }

        @Deprecated("Required override") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }
}
