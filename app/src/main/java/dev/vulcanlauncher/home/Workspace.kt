package dev.vulcanlauncher.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.animation.Interpolator
import android.widget.EdgeEffect
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Effective release velocity (px/s) for a touch ending on UP. Android's [VelocityTracker] ignores ACTION_UP, so an
 * injected swipe whose MOVE events didn't cover the stroke (0 MOVEs, or a zero-displacement MOVE at t=0) reports
 * [trackedVx] near 0 even though the finger jumped [unseenDx] px between the last MOVE/DOWN and UP. When [trackedVx]
 * wouldn't trigger a fling on its own and the unseen jump exceeds [pageSlop], derive speed from that final stroke.
 */
fun releaseVelocity(trackedVx: Float, flingV: Float, unseenDx: Float, dtMs: Long, pageSlop: Int): Float =
    if (abs(trackedVx) <= flingV && abs(unseenDx) > pageSlop) unseenDx * 1000f / maxOf(1L, dtMs) else trackedVx

/**
 * The page a released swipe settles on, by Launcher3's rule. [pos]: scroll position in pages; [from]: the page the
 * swipe started on (or was settling toward); [startPos]: scroll position when the touch began; [vx]: release velocity
 * (px/s, negative toward the next page). A fling faster than [flingV] advances from [from] (or cancels a drag pulled
 * back against it); a slow drag past 40% of a page moves one page on. Else the nearest.
 */
fun releasePage(from: Int, pos: Float, vx: Float, flingV: Float, startPos: Float = from.toFloat()): Int {
    val fling = abs(vx) > flingV
    if (fling) {
        val forward = vx < 0
        return if (forward) {
            if (pos < minOf(from.toFloat(), startPos)) ceil(pos).toInt() else maxOf(from + 1, floor(pos).toInt() + 1)
        } else {
            if (pos > maxOf(from.toFloat(), startPos)) floor(pos).toInt() else minOf(from - 1, ceil(pos).toInt() - 1)
        }
    }
    val base = if (pos >= startPos) floor(pos).toInt() else ceil(pos).toInt() // the page being left
    val delta = pos - base
    if (abs(pos - startPos) <= 0.4f || abs(delta) <= 0.4f) return pos.roundToInt()
    return if (delta > 0) base + 1 else base - 1
}

/**
 * Infinite scroll: a scroll position [x] past either end shows the page borrowed from the other end, so the same view
 * is also drawn one round ([n] pages of [w] px) away. Returns whichever of the two lies nearer [to], so a wrap
 * interrupted before it settles is never left a round away from where the page goes next.
 */
fun unwrap(x: Int, to: Int, n: Int, w: Int): Int {
    val round = n * w
    return when {
        x < 0 && abs(x + round - to) < abs(x - to) -> x + round
        x > (n - 1) * w && abs(x - round - to) < abs(x - to) -> x - round
        else -> x
    }
}

/**
 * Start and destination `scrollX` for a wrapping [Workspace.snapTo] settle (#351). When [scrollX] is already past the
 * seam (`< 0` or `> (count - 1) * width`), unwrapping directly toward canonical `current * width` lets the animator
 * finish at rest with zero final-frame coordinate jump; when [scrollX] is still inside `0..(count - 1) * width` (a
 * reverse fling across the seam), keep `slot * width` so the departing interior page slides off smoothly first.
 */
internal fun wrapSnapTarget(scrollX: Int, slot: Int, current: Int, count: Int, width: Int): Pair<Int, Int> {
    val end = current * width
    val slotX = slot * width
    if (width <= 0 || count <= 1) return scrollX to end
    val pastSeam = scrollX < 0 || scrollX > (count - 1) * width
    val destination = if (slot != current && pastSeam) end else slotX
    return unwrap(scrollX, destination, count, width) to destination
}

/**
 * Whether [Workspace] is actively scrolling (#279): true while a horizontal drag or snap animation is in progress, or
 * while [scrollX] sits between page boundaries. Relying only on `scrollX % width != 0` drops hardware layers for a
 * single frame whenever a multi-page drag crosses `scrollX == k * width`, defeating [pageLayerActive]'s hysteresis.
 */
fun workspaceScrollActive(dragging: Boolean, animating: Boolean, scrollX: Int, width: Int): Boolean =
    dragging || animating || (width > 0 && scrollX % width != 0)

/**
 * Whether a page keeps a hardware layer mid-swipe (#279). A page enters the layer set inside [enterAt] page widths of
 * the screen and leaves only past [exitAt], so a page crossing the boundary mid-gesture doesn't destroy and recreate
 * its GPU offscreen buffer every frame — each `setLayerType` toggle reallocates a full-screen RenderTarget and
 * flickers. [wasActive] is the page's previous state, giving the hysteresis band between [enterAt] and [exitAt].
 */
fun pageLayerActive(
    useLayer: Boolean,
    offset: Float,
    wasActive: Boolean,
    enterAt: Float = 1f,
    exitAt: Float = 1.5f,
): Boolean {
    if (!useLayer) return false
    val a = abs(offset)
    return if (wasActive) a < exitAt else a < enterAt
}

/**
 * Launcher3's page-snap duration (ms) for [dist] px on [width]-px pages: 750 ms after a slow release, else timed from
 * the release [velocity] (px/s, at least [minSnapV]) over a distance eased toward half a page.
 */
fun snapDuration(dist: Int, width: Int, velocity: Float, minFlingV: Float, minSnapV: Float): Long {
    if (abs(velocity) < minFlingV || width == 0) return 750
    val half = width / 2f
    val ratio = minOf(1f, dist / width.toFloat())
    val distance = half + half * sin((ratio - 0.5f) * 0.3f * Math.PI.toFloat() / 2)
    return (4 * (1000 * distance / maxOf(minSnapV, abs(velocity))).roundToInt().toLong()).coerceAtMost(750L)
}

/** Launcher3's SCROLL curve: quintic ease-out, so a snapped page lands softly. */
val SCROLL = Interpolator { t ->
    val u = t - 1
    u * u * u * u * u + 1
}

/**
 * Before Android 12 (no stretch overscroll): overscroll past an edge by [over] px, damped so it resists more the
 * further it goes and never passes [limit].
 */
fun rubberBand(over: Float, limit: Float) =
    if (limit <= 0f) 0f else Math.copySign(limit * (1 - 1 / (abs(over) * 0.55f / limit + 1)), over)

/**
 * Where the wallpaper sits at workspace position [pos] of [pages] pages, for `WallpaperManager.setWallpaperOffsets`: 0
 * its near edge, 1 its far one. A wallpaper that doesn't scroll (one page, or [mode] "off") stays where the system puts
 * it with no launcher's say, which is how its picker framed it: the left edge, the right one in [rtl]. Half-way showed
 * it shifted off the picked framing by half its spare width (#253).
 */
fun wallpaperOffset(pos: Float, pages: Int, mode: String, rtl: Boolean): Float {
    if (pages <= 1 || mode == "off") return if (rtl) 1f else 0f
    val f = (pos / (pages - 1)).coerceIn(0f, 1f)
    return if (mode == "reverse") 1 - f else f
}

/** The offset between two pages. None with one page: a step of 1 told the wallpaper there are two (#253). */
fun wallpaperStep(pages: Int) = if (pages > 1) 1f / (pages - 1) else 0f

/**
 * Horizontally paged screens (home pages, dock pages, drawer pages). Turning pages is a child's claim on home's touch
 * ([HomeTouch]): past its slop sideways it calls requestDisallowInterceptTouchEvent. Swipes up and down, double taps
 * and two-finger gestures are home's root's. Reports the swipes past the first and last page ("swipeRight",
 * "swipeLeft") through [onGesture].
 */
class Workspace(context: Context) : ViewGroup(context) {
    var onGesture: (String) -> Unit = {}
    /** Scroll position in pages (0 = first page), for the page indicator and wallpaper. */
    var onScroll: (Float) -> Unit = {}
    /**
     * Optional live swipe right past the first page: called with px pulled so far while the finger moves, then once
     * more with [end] and the release velocity (px/s). Returning true takes the gesture over (no stretch, no
     * "swipeRight").
     */
    var onEdgePull: ((px: Float, vx: Float, end: Boolean) -> Boolean)? = null
    private var edgePulling = false
    private var edgePx = 0f
    var effect = "simple"
    var infinite = false

    private val wraps
        get() = infinite && childCount > 1

    // At the seam the last child is on the left of child zero. Draw the right-hand page last for overlapping effects.
    init {
        isChildrenDrawingOrderEnabled = true
    }

    @Suppress("DEPRECATION")
    override fun getChildDrawingOrder(childCount: Int, drawingPosition: Int): Int {
        if (!wraps || scrollX in 0..(childCount - 1) * width) return drawingPosition
        return when (drawingPosition) {
            0 -> childCount - 1
            childCount - 1 -> 0
            else -> drawingPosition
        }
    }

    /**
     * Shrunk (the hold-home overview, a drag): px between pages, so the neighbours peek in apart from the current one.
     * The transition effect is off meanwhile, as in Launcher3's spring-loaded workspace.
     */
    var gap = 0f
        set(v) {
            field = v
            if (width > 0) onScrollChanged(scrollX, 0, scrollX, 0)
        }

    /**
     * The overview: a tap picks the page under it (-1 for none), a hold lifts it ([onPageHold]); swipes still turn
     * pages, but nothing else (drawer, gestures), and the pages' icons take no touches meanwhile.
     */
    var onPageTap: ((Int) -> Unit)? = null
    var onPageHold: ((Int) -> Unit)? = null
    // Bound to home's lifetime: a rebuild mid-hold replaces this workspace, and its hold must not lift a page of the
    // new one.
    private var hold: Runnable? = null
    private val home
        get() = context as MainActivity

    /** The touch began in the overview: the hold that opens it ends with a lift that must not count as a tap. */
    private var overviewTouch = false

    /** The page under ([x], [y]) in this view's coordinates, wherever the gap has moved it; -1 for none. */
    fun pageAt(x: Float, y: Float): Int {
        if (y < 0 || y > height) return -1
        for (i in 0 until childCount) getChildAt(i).let { c ->
            val l = c.left - scrollX + c.translationX
            if (x >= l && x < l + c.width) return i
        }
        return -1
    }

    var current = 0
        private set

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    // Launcher3's paging thresholds: twice the touch slop to start, 500 dp/s to fling, 250 dp/s to time a snap by
    // speed.
    private val pageSlop = ViewConfiguration.get(context).scaledPagingTouchSlop
    private val density = context.resources.displayMetrics.density
    private val flingV = 500 * density
    private val minFling = 250 * density
    private val minSnapV = 1500 * density
    private var fromPage = 0
    private var targetSlot = 0
    // Android 12+: Launcher3's stretch at the first and last page. Earlier versions keep the rubber band.
    private val stretch = Build.VERSION.SDK_INT >= 31
    private val edgeLeft = EdgeEffect(context)
    private val edgeRight = EdgeEffect(context)
    private var pulledLeft = 0f
    private var pulledRight = 0f
    private var downX = 0f
    private var downY = 0f
    private var downScroll = 0
    private var startScroll = 0
    private var lastMoveX = 0f
    private var lastMoveTime = 0L
    private var mode = NONE
    private var velocity: VelocityTracker? = null
    private var handledDown = -1L
    // The finger the page follows: when it lifts and another stays, the page goes on from where it was.
    private val pointer = PointerTrack()
    private var anim: ValueAnimator? = null

    /**
     * Space (px) between each page's grid and the edges of its slot, left and right, top, and bottom: Page padding
     * (#96).
     */
    var marginX = 0
    var marginTop = 0
    var marginBottom = 0

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val h = MeasureSpec.getSize(heightSpec)
        val mx = marginX.coerceAtMost(w / 4)
        val mt = marginTop.coerceAtMost(h / 4)
        val mb = marginBottom.coerceAtMost(h / 4)
        for (i in 0 until childCount) getChildAt(i)
            .measure(
                MeasureSpec.makeMeasureSpec(w - 2 * mx, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h - mt - mb, MeasureSpec.EXACTLY),
            )
        setMeasuredDimension(w, h)
    }

    // ponytail: pages run left to right in right-to-left languages too (each page's grid is mirrored, see CellLayout);
    // Launcher3 also reverses the page order, which means mirroring scrollX, the transition effects and the edge
    // gestures.
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val mx = marginX.coerceAtMost(width / 4)
        val mt = marginTop.coerceAtMost(height / 4)
        val mb = marginBottom.coerceAtMost(height / 4)
        for (i in 0 until childCount) getChildAt(i).layout(i * width + mx, mt, (i + 1) * width - mx, height - mb)
        if (changed) anim?.cancel()
        if (changed || (mode != HORIZONTAL && anim?.isRunning != true)) scrollTo(current * width, 0)
        // A page added while shrunk (the overview's "+") takes its place in the gap once it's laid out.
        if (gap > 0f) onScrollChanged(scrollX, 0, scrollX, 0)
    }

    /** [velocity]: the finger's speed (px/s) on release; the page leaves at that speed and slows to a stop. */
    fun snapTo(page: Int, animate: Boolean = true, velocity: Float = 0f) {
        val last = maxOf(0, childCount - 1)
        val slot = if (wraps) page.coerceIn(-1, childCount) else page.coerceIn(0, last)
        current =
            when (slot) {
                -1 -> last
                childCount -> 0
                else -> slot
            }
        targetSlot = slot
        anim?.cancel()
        val end = current * width
        val (unwrapped, destination) =
            if (wraps && width > 0) wrapSnapTarget(scrollX, slot, current, childCount, width)
            else scrollX to (slot * width)
        if (wraps && unwrapped != scrollX) scrollTo(unwrapped, 0)
        if (!animate || width == 0 || scrollX == destination) {
            targetSlot = current
            scrollTo(end, 0)
            return
        }
        anim =
            ValueAnimator.ofInt(scrollX, destination).apply {
                duration = snapDuration(abs(destination - scrollX), width, velocity, minFling, minSnapV)
                interpolator = SCROLL
                // The real and translated pages coincide here. A cancelled animator never commits a stale destination.
                addUpdateListener {
                    val x = it.animatedValue as Int
                    if (x == destination) targetSlot = current
                    scrollTo(if (x == destination) end else x, 0)
                }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (anim === animation) {
                                anim = null
                                releaseLayers()
                            }
                        }
                    },
                )
                start()
            }
    }

    /** Drops page hardware layers once neither a drag nor a snap animation is active (#279). */
    private fun releaseLayers() {
        if (workspaceScrollActive(mode == HORIZONTAL, anim?.isRunning == true, scrollX, width)) return
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.layerType != LAYER_TYPE_NONE) child.setLayerType(LAYER_TYPE_NONE, null)
        }
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (width == 0) return
        // As Launcher3: pages on screen mid-swipe draw from a hardware layer, so the transition effect moves a cached
        // texture instead of redrawing every icon each frame. At rest no page holds one.
        val w = width
        val moving = workspaceScrollActive(mode == HORIZONTAL, anim?.isRunning == true, l, w)
        // [w], not `width`: inside apply that's the page's own, 0 for a page not laid out yet (the overview's new one)
        // (#70).
        // Plain horizontal scrolling ("simple") and overview gaps are pure translations that need no offscreen GPU FBO
        // (each page hardware layer allocates a full-screen ~10 MB Scratch RenderTarget). Only use a hardware layer
        // when a non-trivial transition effect is actively moving pages.
        val useLayer = moving && gap == 0f && effect != "simple"
        var shiftChanged = false
        for (i in 0 until childCount) getChildAt(i).apply {
            val shift = wrapShift(i, l, w)
            if (shift != wrapShift(i, oldl, w)) shiftChanged = true
            val o = (i * w + shift - l) / w.toFloat()
            applyTransform(if (gap > 0f) IDENTITY_TRANSFORM else pageTransform(effect, o))
            if (gap > 0f) translationX = gap * o.coerceIn(-1f, 1f)
            if (shift != 0) translationX += shift
            // Hysteresis on the layer band (#279): a page crossing |o| = 1 mid-swipe kept toggling its hardware
            // layer, and each toggle reallocated a full-screen GPU buffer — the flicker.
            val active = pageLayerActive(useLayer, o, layerType == LAYER_TYPE_HARDWARE)
            val type = if (active) LAYER_TYPE_HARDWARE else LAYER_TYPE_NONE
            if (layerType != type) setLayerType(type, null)
        }
        // View.scrollTo() schedules postInvalidateOnAnimation() (next vsync), while child.translationX updates its
        // RenderNode on this vsync. When a wrap jumps scrollX and drops wrapShift together, invalidate synchronously so
        // Workspace re-records its DisplayList in the same frame and never blanks for one frame (#351).
        if (shiftChanged || (wraps && abs(l - oldl) >= w)) invalidate()
        onScroll(l / width.toFloat())
    }

    /** Past either end, the page borrowed from the other end is drawn this many px from its own slot. */
    private fun wrapShift(i: Int, l: Int, w: Int) =
        when {
            // Borrow the opposite page for one width without duplicating widgets or changing child order.
            wraps && l < 0 && i == childCount - 1 -> -childCount * w
            wraps && l > (childCount - 1) * w && i == 0 -> childCount * w
            else -> 0
        }

    private val invMatrix = Matrix()
    private val tmpPoint = FloatArray(2)

    /** The item of the current page under ([wx], [wy]) in this view's coordinates, and the point in the item's own. */
    private fun itemAt(wx: Float, wy: Float): Pair<View, FloatArray>? {
        val page = getChildAt(current) as? ViewGroup ?: return null
        if (page.visibility != View.VISIBLE || page.alpha <= 0f) return null
        // Into the page's own coordinates, inverting any active effect/gap/wrap transform (#87, #96).
        var x = wx - page.left + scrollX
        var y = wy - page.top + scrollY
        val m = page.matrix
        if (!m.isIdentity) {
            if (!m.invert(invMatrix)) return null
            tmpPoint[0] = x
            tmpPoint[1] = y
            invMatrix.mapPoints(tmpPoint)
            x = tmpPoint[0]
            y = tmpPoint[1]
        }
        val clip = page.clipBounds
        if (clip != null && !clip.contains(x.toInt(), y.toInt())) return null
        for (i in page.childCount - 1 downTo 0) {
            val c = page.getChildAt(i)
            if (c.visibility == View.VISIBLE && x >= c.left && x < c.right && y >= c.top && y < c.bottom)
                return c to floatArrayOf(x - c.left, y - c.top)
        }
        return null
    }

    private val at = IntArray(2)
    private val origin = IntArray(2)

    /** [itemAt] for a point in [root]'s coordinates, while this view is showing. */
    fun itemAt(root: View, rx: Float, ry: Float): Pair<View, FloatArray>? {
        if (!isShown || scaleX <= 0f || scaleY <= 0f) return null
        getLocationInWindow(at)
        root.getLocationInWindow(origin)
        val x = (rx - (at[0] - origin[0])) / scaleX
        val y = (ry - (at[1] - origin[1])) / scaleY
        return if (x < 0 || y < 0 || x >= width || y >= height) null else itemAt(x, y)
    }

    /** Shared by intercept and touch handling; returns true once the gesture belongs to the pager. */
    private fun track(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            if (handledDown == ev.downTime) return mode == HORIZONTAL
            handledDown = ev.downTime
        }
        velocity?.addMovement(ev)
        pointer.onEvent(ev)
        val x = pointer.x
        val y = pointer.y
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val sliding = anim?.isRunning == true
                anim?.cancel()
                // A wrap stopped short is drawn at whichever end its mostly shown page really is, so the finger can
                // take it on either way.
                if (wraps && width > 0) {
                    val prev = scrollX
                    val near = (scrollX + width / 2).floorDiv(width).mod(childCount) * width
                    val next = unwrap(prev, near, childCount, width)
                    scrollTo(next, 0)
                    if (next != prev) targetSlot += (next - prev) / width
                }
                downX = x
                downY = y
                downScroll = scrollX
                startScroll = scrollX
                lastMoveX = x
                lastMoveTime = ev.eventTime
                // As Launcher3: a touch on pages still sliding catches them, so a tap stops the slide instead of
                // landing on whatever icon is passing under the finger (L4-02), and a fling advances from the page
                // already targeted rather than where the scroll happened to be caught.
                val off = if (width > 0) scrollX.mod(width) else 0
                mode = if (sliding && minOf(off, width - off) > pageSlop / 3) HORIZONTAL else NONE
                if (mode == HORIZONTAL) fromPage = if (wraps) targetSlot else current
                velocity?.recycle()
                velocity = VelocityTracker.obtain().apply { addMovement(ev) }
                overviewTouch = onPageTap != null
                if (overviewTouch) {
                    hold =
                        home.later(ViewConfiguration.getLongPressTimeout().toLong()) {
                            if (mode == NONE && parent != null && hasWindowFocus()) {
                                mode = DONE
                                onPageHold?.invoke(pageAt(downX, downY))
                            }
                        }
                    home.whenTouchEnds { home.cancelLater(hold) }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                lastMoveX = x
                lastMoveTime = ev.eventTime
                if (mode == NONE) decide(x, y)
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                // An injected swipe can bring its UP with no MOVE (or a zero-displacement MOVE at t=0): judge it like a
                // move and advance scrollX once so it turns the page instead of clicking an icon (L4-02, F236-18).
                if (ev.actionMasked == MotionEvent.ACTION_UP) {
                    if (mode == NONE) decide(x, y)
                    if (mode == HORIZONTAL && childCount > 0 && abs(x - lastMoveX) > pageSlop) {
                        val max = (childCount - 1) * width
                        val next = (startScroll - (x - downX)).toInt()
                        scrollTo(if (wraps) next.coerceIn(-width, max + width) else next.coerceIn(0, max), 0)
                    }
                }
                val turned = mode == HORIZONTAL
                finish(ev)
                return turned
            }
        }
        return mode == HORIZONTAL
    }

    /** Whose touch it is, once the finger at ([x], [y]) has gone past a slop. */
    private fun decide(x: Float, y: Float) {
        val dx = abs(x - downX)
        val dy = abs(y - downY)
        // Sideways on a widget stack: left to the stack, which flips its widgets.
        if (dx > pageSlop && dx > dy && itemAt(downX, downY)?.first is WidgetStack) mode = CHILD
        else if (dx > pageSlop && dx > dy) {
            // The page starts moving from where the finger is now, not jumping the slop it took to decide.
            mode = HORIZONTAL
            fromPage =
                when {
                    wraps && scrollX < 0 && targetSlot >= 0 -> 0
                    wraps && scrollX > (childCount - 1) * width && targetSlot <= childCount - 1 -> childCount - 1
                    wraps -> targetSlot
                    else -> current
                }
            // Offset only by the slop it took to decide, not the full delta (a late MOVE under load must not discard
            // the swipe distance already covered).
            startScroll += if (x > downX) pageSlop else -pageSlop
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        // Up or down first: not a page turn, whoever takes it.
        else if (dy > slop && dy > dx) mode = CHILD
    }

    private fun finish(ev: MotionEvent) {
        val tracker = velocity
        tracker?.computeCurrentVelocity(1000)
        val dx = pointer.x - downX
        val last = childCount - 1
        // A touch taken away (CANCEL: the system drag starting, a parent stepping in) settles the page without
        // applying fling velocity and is no gesture (#129).
        val up = ev.actionMasked == MotionEvent.ACTION_UP
        val trackedVx = if (up) tracker?.xVelocity ?: 0f else 0f
        val unseen = pointer.x - lastMoveX
        val vx = if (up) releaseVelocity(trackedVx, flingV, unseen, ev.eventTime - lastMoveTime, pageSlop) else 0f
        val w = maxOf(1, width).toFloat()
        home.cancelLater(hold)
        if (!up && wraps && mode == HORIZONTAL && scrollX !in 0..last * width) snapTo(fromPage)
        else if (onPageTap != null)
            when {
                mode == HORIZONTAL ->
                    snapTo(releasePage(fromPage, scrollX / w, vx, flingV, downScroll / w), velocity = vx)
                mode == NONE && ev.actionMasked == MotionEvent.ACTION_UP && overviewTouch ->
                    onPageTap?.invoke(pageAt(pointer.x, pointer.y))
            }
        else
            when {
                mode == HORIZONTAL && edgePulling -> {
                    snapTo(0)
                    onEdgePull?.invoke(if (up) edgePx else 0f, if (up) vx else 0f, true)
                }
                mode == HORIZONTAL && up && current == 0 && dx > slop * 6 && !infinite && scrollX <= 0 -> {
                    snapTo(0)
                    onGesture("swipeRight")
                }
                mode == HORIZONTAL &&
                    up &&
                    current == last &&
                    dx < -slop * 6 &&
                    !infinite &&
                    scrollX >= last * width -> {
                    snapTo(last)
                    onGesture("swipeLeft")
                }
                mode == HORIZONTAL ->
                    snapTo(releasePage(fromPage, scrollX / w, vx, flingV, downScroll / w), velocity = vx)
                width > 0 && scrollX != current * width -> snapTo(current)
            }
        velocity?.recycle()
        velocity = null
        mode = NONE
        edgePulling = false
        releaseLayers()
        if (pulledLeft != 0f || pulledRight != 0f) {
            edgeLeft.onRelease()
            edgeRight.onRelease()
            pulledLeft = 0f
            pulledRight = 0f
            postInvalidateOnAnimation()
        }
    }

    /** Stretches the edge being pulled past by [over] px (negative: before the first page), as a share of the page. */
    private fun pull(over: Float, y: Float) {
        if (Build.VERSION.SDK_INT < 31 || width == 0 || height == 0) return
        val left = maxOf(0f, -over) / width
        val right = maxOf(0f, over) / width
        if (left != pulledLeft) {
            edgeLeft.onPullDistance(left - pulledLeft, 1 - y / height)
            pulledLeft = left
        }
        if (right != pulledRight) {
            edgeRight.onPullDistance(right - pulledRight, y / height)
            pulledRight = right
        }
        postInvalidateOnAnimation()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        // The edges draw as HorizontalScrollView's do; on Android 12+ drawing one stretches this whole view.
        if (!edgeLeft.isFinished) {
            val s = canvas.save()
            canvas.rotate(270f)
            canvas.translate(-height.toFloat(), scrollX.toFloat())
            edgeLeft.setSize(height, width)
            if (edgeLeft.draw(canvas)) postInvalidateOnAnimation()
            canvas.restoreToCount(s)
        }
        if (!edgeRight.isFinished) {
            val s = canvas.save()
            canvas.rotate(90f)
            canvas.translate(0f, -(scrollX + width).toFloat())
            edgeRight.setSize(height, width)
            if (edgeRight.draw(canvas)) postInvalidateOnAnimation()
            canvas.restoreToCount(s)
        }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        anim = null
        mode = NONE
        releaseLayers()
        velocity?.recycle()
        velocity = null
        super.onDetachedFromWindow()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent) = track(ev) || onPageTap != null

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        track(ev)
        if (mode == HORIZONTAL && ev.actionMasked == MotionEvent.ACTION_MOVE) {
            if (childCount == 0) return true
            val max = (childCount - 1) * width
            val x = (startScroll - (pointer.x - downX)).toInt()
            val inside = x.coerceIn(0, max)
            edgePx = maxOf(0, -x).toFloat()
            if (
                !infinite &&
                    onPageTap == null &&
                    (edgePulling || edgePx > 0) &&
                    onEdgePull?.invoke(edgePx, 0f, false) == true
            ) {
                edgePulling = true
                scrollTo(0, 0)
            } else
                when {
                    wraps -> scrollTo(x.coerceIn(-width, max + width), 0)
                    infinite -> scrollTo(inside, 0)
                    stretch -> {
                        scrollTo(inside, 0)
                        pull((x - inside).toFloat(), pointer.y)
                    }
                    else -> scrollTo(inside + rubberBand((x - inside).toFloat(), width / 8f).toInt(), 0)
                }
        }
        return true
    }

    // TalkBack's touch exploration swallows the paging swipe; its scroll actions (two-finger swipe) turn pages instead.
    override fun getAccessibilityClassName(): CharSequence = android.widget.HorizontalScrollView::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isScrollable = childCount > 1
        if (childCount > 1 && (infinite || current > 0)) info.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
        if (childCount > 1 && (infinite || current < childCount - 1))
            info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
    }

    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean {
        val to =
            when (action) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> current + 1
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> current - 1
                else -> return super.performAccessibilityAction(action, args)
            }
        if (childCount < 2) return false
        snapTo(to)
        announceForAccessibility(context.getString(R.string.page_of, current + 1, childCount))
        return true
    }

    private companion object {
        const val NONE = 0
        const val HORIZONTAL = 1
        const val DONE = 4
        const val CHILD = 5
    }
}
