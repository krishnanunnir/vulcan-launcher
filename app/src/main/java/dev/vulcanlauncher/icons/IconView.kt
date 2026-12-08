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
import dev.vulcanlauncher.ui.onColor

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
) {
    /** Resolved once per surface style instead of calling Typeface.create() for every IconView. */
    val typeface: Typeface by
        lazy(LazyThreadSafetyMode.NONE) {
            if (font == "system") Typeface.DEFAULT else Typeface.create(font, Typeface.NORMAL)
        }
}

/** Badge settings: style "off" / "dots" / "numeric" / "dynamic". */
class BadgeStyle(val style: BadgeMode, val pos: String, val scale: Float, val color: Int, val shape: String = "circle")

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
 * Icon size and label visibility for a [w]x[h] cell (px) holding an icon of [size] over a [labelH]-tall label: the icon
 * shrinks to fit, keeping an eighth of the cell as air; if that would halve it, the label goes first. Under a label the
 * air is given up before the label is, down to half the icon: without it a two-line label touched the icon in the row
 * below (#178).
 */
fun fitIcon(size: Int, w: Int, h: Int, labelH: Int): Pair<Int, Boolean> {
    val bare = minOf(size, w - w / 8, h - h / 8).coerceAtLeast(0)
    val withLabel = minOf(size, w - w / 8, h - labelH)
    val aired = minOf(withLabel, h - labelH - h / 8).coerceAtLeast(size / 2)
    return if (labelH == 0) bare to true else if (withLabel >= size / 2) aired to true else bare to false
}

/** TalkBack can't drag: an item offers its menu (and on home "Move to page") as accessibility actions instead. */
fun accessibleActions(v: View, menu: () -> Unit, move: (() -> Unit)? = null) {
    v.accessibilityDelegate =
        object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(AccessibilityAction(R.id.action_menu, host.context.getString(R.string.a11y_menu)))
                if (move != null)
                    info.addAction(AccessibilityAction(R.id.action_move, host.context.getString(R.string.move_to_page)))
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
                    else -> super.performAccessibilityAction(host, action, args)
                }
        }
}

/** The icon drawn with an optional drop shadow and notification badge. */
class IconImage(context: Context, icon: Drawable, private val shadow: Boolean, val badgeStyle: BadgeStyle) :
    View(context) {
    var icon = icon
        set(v) {
            if (field === v) return
            field = v
            invalidate()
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

    private val badgeOutline = badgeOutline(badgeStyle.shape, badgeStyle.pos)
    private val badgeRect = android.graphics.Rect()
    private var badgePath: android.graphics.Path? = null // rebuilt only when the badge moves or resizes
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
        if (shadow) {
            val bmp =
                shadows[icon]
                    ?: if (!canvas.isHardwareAccelerated) {
                        makeShadow(icon)?.also { shadows[icon] = it }
                    } else {
                        val target = icon
                        // Post so extraction starts after frame 1 finishes on RenderThread, keeping frame 1 free of
                        // GPU->CPU readback and RenderEffect GL shader/FBO overhead.
                        post { requestShadow(target, this) }
                        null
                    }
            if (bmp != null) {
                val pad = s * SHADOW_PAD_FRAC
                shadowDst.set(l - pad, t + s / 30f - pad, l + s + pad, t + s + s / 30f + pad)
                canvas.drawBitmap(bmp, null, shadowDst, shadowPaint)
            }
        }
        icon.setBounds(l, t, l + s, t + s)
        icon.draw(canvas)
        if (badgeCount <= 0 || badgeStyle.style == BadgeMode.OFF) return
        val r = s * 0.16f * badgeStyle.scale * (if (badgeStyle.style == BadgeMode.DOTS) 0.8f else 1.25f)
        // Sits half off the icon's corner; IconView lets it draw past the image (#82).
        // In the first or last column a 64 dp icon is 4 dp from the screen edge, which cut the badge off: it moves in
        // to fit.
        val over = r * 0.55f
        val cx =
            if (badgeStyle.pos.endsWith("Right")) l + s - r + minOf(over, width - l - s + roomRight.toFloat())
            else l + r - minOf(over, l + roomLeft.toFloat())
        // Vertically only as far as its own view's blank space, or it covers the label of the row above (or its own).
        val cy =
            if (badgeStyle.pos.startsWith("top")) t + r - minOf(r * 0.55f, roomUp.toFloat())
            else t + s - r + minOf(r * 0.55f, roomDown.toFloat())
        val l2 = (cx - r).toInt()
        val t2 = (cy - r).toInt()
        val r2 = (cx + r).toInt()
        val b2 = (cy + r).toInt()
        if (
            badgePath == null ||
                badgeRect.left != l2 ||
                badgeRect.top != t2 ||
                badgeRect.right != r2 ||
                badgeRect.bottom != b2
        ) {
            badgeRect.set(l2, t2, r2, b2)
            badgePath = outlinePath(badgeOutline, badgeRect)
        }
        val path = badgePath!!
        val dyn = badgeIcon
        if (badgeStyle.style == BadgeMode.DYNAMIC && dyn != null) {
            dyn.bounds = badgeRect
            canvas.save()
            canvas.clipPath(path)
            dyn.draw(canvas)
            canvas.restore()
            return
        }
        paint.color = badgeStyle.color
        canvas.drawPath(path, paint)
        if (badgeStyle.style != BadgeMode.DOTS) {
            paint.color =
                onColor(badgeStyle.color) // readable on a bright badge (#82), by the same contrast rule as the rest
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = r * 1.2f
            paint.typeface = Typeface.DEFAULT_BOLD
            canvas.drawText(
                if (badgeCount > 99) "99+" else "$badgeCount",
                cx,
                cy - (paint.ascent() + paint.descent()) / 2,
                paint,
            )
        }
    }

    companion object {
        private const val SHADOW_PX = 64
        private const val SHADOW_PAD = 8
        private const val SHADOW_PAD_FRAC = SHADOW_PAD.toFloat() / SHADOW_PX

        /**
         * Each icon's downscaled blurred ALPHA_8 shadow (80×80 = 6.4 KB, drawn bilinearly at any icon size): icons are
         * shared across home/dock/drawer, so a recycled drawer view hits the cache immediately without recomputing.
         * Dropped with the icon or in [clearShadows]. UI thread only.
         */
        private val shadows = java.util.WeakHashMap<Drawable, Bitmap>()
        private val shadowWaiters =
            java.util.WeakHashMap<Drawable, MutableList<java.lang.ref.WeakReference<IconImage>>>()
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

        private fun requestShadow(icon: Drawable, view: IconImage) {
            if (!view.isAttachedToWindow || view.icon !== icon) return
            if (shadows[icon] != null) {
                view.invalidate()
                return
            }
            val existing = shadowWaiters[icon]
            if (existing != null) {
                existing += java.lang.ref.WeakReference(view)
                return
            }
            val list = ArrayList<java.lang.ref.WeakReference<IconImage>>(2)
            list += java.lang.ref.WeakReference(view)
            shadowWaiters[icon] = list
            // Snapshot an isolated copy for the worker thread so icon's bounds are never mutated off the UI thread.
            val srcBmp = (icon as? android.graphics.drawable.BitmapDrawable)?.bitmap?.takeIf { !it.isRecycled }
            val clone = if (srcBmp == null) icon.constantState?.newDrawable() else null
            shadowWorker.execute {
                val bmp =
                    if (srcBmp != null) makeShadowFromBitmap(srcBmp) else if (clone != null) makeShadow(clone) else null
                ui.post {
                    val waiters = shadowWaiters.remove(icon) ?: return@post
                    if (bmp != null) shadows[icon] = bmp
                    for (ref in waiters) ref.get()?.let { v ->
                        if (v.isAttachedToWindow && v.icon === icon) v.invalidate()
                    }
                }
            }
        }

        private fun makeShadowFromBitmap(src: Bitmap): Bitmap? = runCatching {
            val sw =
                if (src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) ?: return null
                else src
            val total = SHADOW_PX + SHADOW_PAD * 2
            val padded = Bitmap.createBitmap(total, total, Bitmap.Config.ARGB_8888)
            try {
                Canvas(padded)
                    .drawBitmap(
                        sw,
                        null,
                        android.graphics.Rect(SHADOW_PAD, SHADOW_PAD, SHADOW_PAD + SHADOW_PX, SHADOW_PAD + SHADOW_PX),
                        Paint(Paint.FILTER_BITMAP_FLAG),
                    )
                val radius = (SHADOW_PX / 24f).coerceAtLeast(0.5f)
                padded.extractAlpha(
                    Paint().apply { maskFilter = BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL) },
                    null,
                )
            } finally {
                padded.recycle()
                if (sw !== src) sw.recycle()
            }
        }
            .getOrNull()

        private fun makeShadow(icon: Drawable): Bitmap? = runCatching {
            (icon as? android.graphics.drawable.BitmapDrawable)
                ?.bitmap
                ?.takeIf { !it.isRecycled }
                ?.let {
                    return makeShadowFromBitmap(it)
                }
            val total = SHADOW_PX + SHADOW_PAD * 2
            val r =
                rendered(total, total) {
                    icon.setBounds(SHADOW_PAD, SHADOW_PAD, SHADOW_PAD + SHADOW_PX, SHADOW_PAD + SHADOW_PX)
                    icon.draw(it)
                }
            val b =
                if (r.config == Bitmap.Config.HARDWARE) r.copy(Bitmap.Config.ARGB_8888, false).also { r.recycle() }
                else r
            b?.let {
                try {
                    val radius = (SHADOW_PX / 24f).coerceAtLeast(0.5f)
                    it.extractAlpha(
                        Paint().apply { maskFilter = BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL) },
                        null,
                    )
                } finally {
                    it.recycle()
                }
            }
        }
            .getOrNull()

        /** Releases cached blurred shadow bitmaps under memory pressure. UI thread only. */
        fun clearShadows() {
            shadows.clear()
            shadowWaiters.clear()
        }
    }
}

/**
 * Icon plus label. [badgeKey] is the package whose notifications badge it ("" for none, several joined by "|" for
 * folders). A vertical fling on the icon calls [onSwipe] (icon swipe actions) when set.
 */
class IconView(
    context: Context,
    label: CharSequence,
    icon: Drawable,
    style: IconStyle,
    badge: BadgeStyle,
    badgeKey: String,
) : LinearLayout(context) {
    var badgeKey = badgeKey
        private set

    val image = IconImage(context, icon, style.iconShadow, badge)
    var onSwipe: (() -> Unit)? = null
    private val sizePx = style.sizePx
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
                if (style.horizontal) setPaddingRelative(style.sizePx / 3, 0, 0, 0)
                else setPadding(side, style.sizePx / 10, side, 0)
                if (style.shadow) setShadowLayer(4f, 0f, 1f, 0xAA000000.toInt())
                setTextColor(style.labelColor)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }

    init {
        orientation = if (style.horizontal) HORIZONTAL else VERTICAL
        gravity = if (style.horizontal) Gravity.CENTER_VERTICAL else Gravity.CENTER
        contentDescription = label
        clipChildren = false // the badge pokes past the icon's corner
        addView(image, LayoutParams(sizePx, sizePx))
        text?.let { addView(it) }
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
        image.roomDown = label?.paddingTop ?: (height - image.bottom)
        // ponytail: only on home pages and the dock, and to the page's edge, not the screen's: a padded page moves an
        // edge badge in though there is room. Use the position on screen if drawer or folder icons ever reach the edge.
        val page = parent as? CellLayout // null while dragged or in a list: no edge to keep to
        image.roomLeft = if (page != null) l + image.left else Int.MAX_VALUE / 2
        image.roomRight = if (page != null) page.width - r + (width - image.right) else Int.MAX_VALUE / 2
    }

    /** Shows another app in this view, for lists that recycle their views. */
    fun bind(label: CharSequence, icon: Drawable, badgeKey: String) {
        image.animate().cancel()
        if (image.scaleX != 1f) image.scaleX = 1f
        if (image.scaleY != 1f) image.scaleY = 1f
        text?.let { if (it.text != label) it.text = label }
        contentDescription = label
        image.icon = icon
        this.badgeKey = badgeKey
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
            val (s, showLabel) = fitIcon(sizePx, w, avail(heightSpec), labelH)
            text?.let {
                val v = if (showLabel) VISIBLE else GONE
                if (it.visibility != v) it.visibility = v
            }
            val lp = image.layoutParams
            if (lp.width != s) lp.width = s
            if (lp.height != s) lp.height = s
        }
        super.onMeasure(widthSpec, heightSpec)
    }

    /** Launcher3's press feedback: the icon grows to 1.1× while held, so a long-press visibly lifts it. */
    override fun dispatchSetPressed(pressed: Boolean) {
        super.dispatchSetPressed(pressed)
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
