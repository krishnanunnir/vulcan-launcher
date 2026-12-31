package dev.vulcanlauncher.home

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.ui.systemInsets

/**
 * Home's root: the pages, the drawer, the drop bar and whatever is open over them. It decides who owns each touch
 * ([HomeTouch]): a claimant here takes it by intercepting, a child by requestDisallowInterceptTouchEvent.
 */
@SuppressLint("ViewConstructor")
class HomeRoot(private val a: MainActivity) : FrameLayout(a) {
    private val env =
        object : HomeTouchEnv {
            override fun shows() =
                if (a.overlays.panel != null || a.overlays.menu != null) HomeShows.OVERLAY
                else a.drawerOrNull?.touchState ?: HomeShows.HOME

            override fun overlayOpen() = a.overlays.panel != null || a.overlays.menu != null

            override fun dragPending() = a.drag.waiting

            override fun lift() = a.drag.lift()

            override fun swipeAt(x: Float, y: Float, down: Boolean) =
                (item(x, y)?.first as? IconView)?.let { iv ->
                    val run = if (down) iv.onSwipeDown else iv.onSwipe
                    run?.let {
                        {
                            iv.nudge(if (down) 1 else -1)
                            it()
                        }
                    }
                }

            override fun scrollsAt(x: Float, y: Float, dir: Int) =
                item(x, y)?.let { (v, p) -> v is WidgetFrame && scrollsAt(v, p[0], p[1], dir) } == true ||
                    searchBarScrollsAt(x, y, dir)

            override fun tapsHome(x: Float, y: Float) = a.homeTaps.any { hits(it, x, y) } && item(x, y) == null

            override fun pullsDrawer(x: Float, y: Float) = a.looks.str("g_swipeUp") == "drawer" || onDockBar(x, y)

            override fun pullFrom(x: Float, y: Float) = a.drawer.pullFrom(this@HomeRoot, x, y)

            override fun pullToSearch() = a.looks.on("pullToSearch")

            override fun tabsAt(x: Float, y: Float) = a.drawer.tabsAt(this@HomeRoot, x, y)

            override fun velocity() =
                velocity?.let {
                    it.computeCurrentVelocity(1000)
                    floatArrayOf(it.xVelocity, it.yVelocity)
                } ?: floatArrayOf(0f, 0f)

            override fun pull(up: Float, vy: Float, end: Boolean) {
                a.drawer.pull(up, vy, end)
            }

            override fun close(down: Float, vy: Float, end: Boolean) = a.drawer.followClose(down, vy, end)

            override fun search() = a.drawer.focusSearch()

            override fun tabs(dx: Float, end: Boolean, vx: Float, cancelled: Boolean) =
                a.drawer.followTabs(dx, end, vx, cancelled)

            override fun gesture(name: String) = a.homeMenus.perform(a.looks.str("g_$name"))
        }

    val touch =
        HomeTouch(
            env,
            ViewConfiguration.get(a).scaledTouchSlop.toFloat(),
            a.dp,
            ViewConfiguration.getDoubleTapTimeout().toLong(),
            ViewConfiguration.getLongPressTimeout().toLong(),
        )
    private val pointer = PointerTrack()
    private var velocity: VelocityTracker? = null
    private var tapDownX = 0f
    private var tapDownY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastDownTime = 0L
    private var tapOnHome = false
    private val tapSlop = ViewConfiguration.get(a).scaledTouchSlop.toFloat()

    /** The dock or home item under the point, and the point in the item's own coordinates. */
    private fun item(x: Float, y: Float) =
        a.dock.takeIf { a.dockBox.visibility == View.VISIBLE }?.itemAt(this, x, y) ?: a.workspace.itemAt(this, x, y)

    /** On the dock, page indicator, or swipe arrow strip above it: a swipe up here always pulls the drawer (#344). */
    private fun onDockBar(x: Float, y: Float) =
        hits(a.dockBox, x, y) || a.homeArrowStrip?.let { hits(it, x, y) } == true || hits(a.indicator, x, y)

    /** The hosted search-bar widget frame, whether placed above/below pages or inside the dock box (#238). */
    private fun hostedSearchWidget(): WidgetFrame? {
        fun frameIn(v: View?) = (v as? android.view.ViewGroup)?.getChildAt(0) as? WidgetFrame
        frameIn(a.homeSearchBar)
            ?.takeIf { it.isShown }
            ?.let {
                return it
            }
        if (a.dockBox.visibility == View.VISIBLE) {
            for (i in 0 until a.dockBox.childCount) {
                val c = a.dockBox.getChildAt(i)
                if (c !== a.dock)
                    frameIn(c)
                        ?.takeIf { it.isShown }
                        ?.let {
                            return it
                        }
            }
        }
        return null
    }

    /** True when a hosted search-bar widget under ([x], [y]) in root coordinates can still scroll [dir] (#238). */
    private fun searchBarScrollsAt(x: Float, y: Float, dir: Int): Boolean {
        val wf = hostedSearchWidget() ?: return false
        if (!hits(wf, x, y)) return false
        val sx = wf.scaleX
        val sy = wf.scaleY
        if (sx == 0f || sy == 0f) return false
        return scrollsAt(wf, (x - (at[0] - origin[0])) / sx, (y - (at[1] - origin[1])) / sy, dir)
    }

    private val at = IntArray(2)
    private val origin = IntArray(2)

    /** [v] is showing and the point (in this view's coordinates) is on it. */
    fun hits(v: View, x: Float, y: Float): Boolean {
        if (!v.isShown) return false
        v.getLocationInWindow(at)
        getLocationInWindow(origin)
        val l = at[0] - origin[0]
        val t = at[1] - origin[1]
        return x >= l && x < l + v.width * v.scaleX && y >= t && y < t + v.height * v.scaleY
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val action = ev.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            velocity?.recycle()
            velocity = VelocityTracker.obtain()
            a.drawerOrNull?.prepareTouch(this, ev.x, ev.y)
            tapDownX = ev.x
            tapDownY = ev.y
            tapOnHome = env.shows() == HomeShows.HOME && env.tapsHome(ev.x, ev.y)
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            tapOnHome = false
        }
        velocity?.addMovement(ev)
        pointer.onEvent(ev)
        lastX = pointer.x
        lastY = pointer.y
        lastDownTime = ev.downTime
        var secondIdx = -1
        if (ev.pointerCount >= 2) {
            for (i in 0 until ev.pointerCount) {
                if (ev.getPointerId(i) != pointer.id) {
                    secondIdx = i
                    break
                }
            }
        }
        touch.feed(
            Touch(
                action,
                pointer.x,
                pointer.y,
                ev.eventTime,
                ev.pointerCount,
                if (secondIdx >= 0) ev.getX(secondIdx) else 0f,
                if (secondIdx >= 0) ev.getY(secondIdx) else 0f,
            ),
            blocked = action == MotionEvent.ACTION_DOWN && (inGestureStrip(ev) || a.welcoming),
        ) // the welcome or an import's review covers home: none of its gestures
        // A cut touch reaches no child either: they were cancelled when it was cut.
        dispatching = true
        val handled = touch.arbiter.cut || super.dispatchTouchEvent(ev)
        dispatching = false
        if (cancelOwed) {
            cancelOwed = false
            if (action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL) cancelChildren()
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (
                action == MotionEvent.ACTION_UP &&
                    tapOnHome &&
                    !touch.arbiter.cut &&
                    touch.owner == null &&
                    kotlin.math.hypot(ev.x - tapDownX, ev.y - tapDownY) <= tapSlop
            ) {
                a.wallpaperTap(ev.x.toInt(), ev.y.toInt())
            }
            tapOnHome = false
            touch.arbiter.ended(action == MotionEvent.ACTION_UP)
            velocity?.recycle()
            velocity = null
        }
        return handled
    }

    private var dispatching = false
    private var cancelOwed = false

    /**
     * HOME, BACK or a rebuild while a finger is down: the touch ends here ([TouchArbiter.cut]), for home's claimants
     * and for whichever child had it. Called from inside that touch's own dispatch, the children's CANCEL waits for it
     * to return.
     */
    fun cutTouch() {
        if (!touch.arbiter.cut()) return
        if (dispatching) cancelOwed = true else cancelChildren()
    }

    private fun cancelChildren() {
        val now = android.os.SystemClock.uptimeMillis()
        val down = if (lastDownTime > 0L) lastDownTime else now
        val e = MotionEvent.obtain(down, now, MotionEvent.ACTION_CANCEL, lastX, lastY, 0)
        try {
            super.dispatchTouchEvent(e)
        } finally {
            e.recycle()
        }
    }

    /**
     * Vulcan is the default home: its exclusion rects are exempt from the system's 200 dp cap. Checked on each resume.
     */
    var defaultHome = true

    fun checkDefaultHome() {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val held =
                a.getSystemService(android.app.role.RoleManager::class.java)
                    .isRoleHeld(android.app.role.RoleManager.ROLE_HOME)
            if (held != defaultHome) {
                defaultHome = held
                invalidate()
            }
        }
    }

    private val band = android.graphics.Rect()
    private val noRects = emptyList<android.graphics.Rect>()
    private var lastExclNormal: Boolean? = null
    private var lastExclDefault = false
    private var lastExclW = -1
    private var lastExclH = -1

    // While home shows as it is, an edge swipe is home's (a page turn, the Now page), not Back (#127). Anything open
    // over it clears the rect, so Back works there. Not the default home, the system caps the rect at 200 dp per edge:
    // a band centred on the screen. Set only on change, so zero allocations or getter calls on steady frames.
    private val exclude =
        android.view.ViewTreeObserver.OnPreDrawListener {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val normal =
                    a.overlays.panel == null &&
                        a.overlays.menu == null &&
                        a.drawerOrNull?.visible != true &&
                        !a.welcoming
                if (
                    normal != lastExclNormal ||
                        defaultHome != lastExclDefault ||
                        width != lastExclW ||
                        height != lastExclH
                ) {
                    lastExclNormal = normal
                    lastExclDefault = defaultHome
                    lastExclW = width
                    lastExclH = height
                    if (normal && width > 0) {
                        val band200 = (200 * a.dp).toInt()
                        if (defaultHome) band.set(0, 0, width, height)
                        else band.set(0, (height - band200) / 2, width, (height + band200) / 2)
                        systemGestureExclusionRects = listOf(android.graphics.Rect(band))
                    } else {
                        systemGestureExclusionRects = noRects
                    }
                }
            }
            true
        }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(exclude)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(exclude)
        velocity?.recycle()
        velocity = null
        super.onDetachedFromWindow()
    }

    /**
     * A DOWN in the strips where the system's gestures always win (API 30+): no claimant, the system takes it. When
     * default home is showing normally, Vulcan excludes the full screen from system Back, so left/right edges stay
     * active for home swipes.
     */
    private fun inGestureStrip(ev: MotionEvent): Boolean {
        val m = systemInsets()
        val verticalEdge = ev.y < m.gestureTop || ev.y >= height - m.gestureBottom
        if (verticalEdge) return true
        val ownsHorizontalEdges = defaultHome && lastExclNormal == true
        return !ownsHorizontalEdges && (ev.x < m.gestureLeft || ev.x >= width - m.gestureRight)
    }

    // A claimant owns the touch: Android cancels every child that had it.
    override fun onInterceptTouchEvent(ev: MotionEvent) = touch.owner != null

    // Every touch is home's to arbitrate, even where no child takes the DOWN.
    @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(ev: MotionEvent) = true

    /**
     * Releases a child view's touch claim so home claimants (such as a waiting long-press drag lift) can take over
     * without sending a synthetic CANCEL (#54).
     */
    fun clearChildClaim() {
        touch.arbiter.clearChildClaim()
        super.requestDisallowInterceptTouchEvent(false)
    }

    override fun requestDisallowInterceptTouchEvent(disallow: Boolean) {
        if (disallow) touch.arbiter.childClaimed()
        super.requestDisallowInterceptTouchEvent(disallow)
    }

    // A view gone while the state says open: closed, so nothing acts on it later.
    override fun onViewRemoved(child: View) {
        super.onViewRemoved(child)
        a.overlays.removed(child)
    }
}

/** True when a list under the point ([x], [y] in [v]'s coordinates) can still scroll [dir] (1: its content up). */
internal fun scrollsAt(v: View, x: Float, y: Float, dir: Int): Boolean {
    if (v.canScrollVertically(dir)) return true
    if (v !is android.view.ViewGroup) return false
    val px = x + v.scrollX
    val py = y + v.scrollY
    for (i in v.childCount - 1 downTo 0) {
        val c = v.getChildAt(i)
        if (
            c.visibility == View.VISIBLE &&
                px >= c.left &&
                px < c.right &&
                py >= c.top &&
                py < c.bottom &&
                scrollsAt(c, px - c.left, py - c.top, dir)
        )
            return true
    }
    return false
}

/** Runs [f] once when the touch now on home ends, with true for an UP, whether or not the caller sees that end. */
fun MainActivity.whenTouchEnds(f: (up: Boolean) -> Unit) {
    (root as? HomeRoot)?.touch?.arbiter?.whenEnds(f)
}
