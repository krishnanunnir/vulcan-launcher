package dev.vulcanlauncher.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.ui.onColor
import kotlin.math.abs

/** Clamps a [WidgetStack] horizontal swipe [raw] offset to one card [width] in either direction. */
fun stackOffset(raw: Float, width: Int): Float = if (width > 0) raw.coerceIn(-width.toFloat(), width.toFloat()) else raw

/**
 * In-place flip angles (degrees around Y) and face choice for a [WidgetStack] card drag at [offset] over [width]
 * (#290). The first half (`|p| <= 0.5`) turns the current widget 0°→±90°; the second half (`|p| > 0.5`) turns the
 * neighbour ∓90°→0°. Neither widget rotates past ±90°, so content never mirrors and two widgets never sit side by side.
 */
data class StackFlip(val currentAngle: Float, val nextAngle: Float, val showNext: Boolean)

fun stackFlip(offset: Float, width: Int): StackFlip {
    if (width <= 0 || offset == 0f) return StackFlip(0f, 0f, false)
    val p = (stackOffset(offset, width) / width).coerceIn(-1f, 1f)
    return if (abs(p) <= 0.5f) {
        StackFlip(currentAngle = p * 180f, nextAngle = 0f, showNext = false)
    } else {
        val nextAngle = if (p < 0f) (p + 1f) * 180f else (p - 1f) * 180f
        StackFlip(currentAngle = 0f, nextAngle = nextAngle, showNext = true)
    }
}

/**
 * Decides whether a released [WidgetStack] drag at [offset] px with horizontal release velocity [vx] (px/s) flips to
 * the next card (`1`), previous card (`-1`), or snaps back (`0`). Requires either a genuine fling velocity agreeing
 * with a meaningful net drag distance ([minDist]) or a slow drag past a fifth of [width] (#47).
 */
fun stackFlipDirection(offset: Float, vx: Float, width: Int, minDist: Float, flingV: Float): Int {
    if (width <= 0 || offset == 0f) return 0
    val dir = if (offset < 0f) 1 else -1
    if (abs(vx) >= flingV) {
        return if (offset * vx > 0f && abs(offset) >= minDist) dir else 0
    }
    return if (abs(offset) > maxOf(width / 5f, minDist)) dir else 0
}

/**
 * Computes clamped page-dot layout for a [WidgetStack] of [count] widgets inside [width] px (#49, #50). Returns
 * `[visibleCount, activeIndex, dotRadius, gap, pillWidth, pillHeight]`.
 */
internal fun stackDotMetrics(count: Int, shown: Int, width: Float, dp: Float): FloatArray {
    val r = 2.75f * dp
    val padX = 6f * dp
    val padY = 2.5f * dp
    val margin = 4f * dp
    val maxPillW = (width - 2f * margin).coerceAtLeast(0f)
    val idealGap = 9f * dp
    val minGap = 2.4f * r
    val maxSpan = (maxPillW - 2f * padX - 2f * r).coerceAtLeast(0f)
    val maxDots = if (maxSpan <= 0f) 1 else (maxSpan / minGap).toInt() + 1
    val visible = minOf(count, maxOf(1, maxDots))
    val gap = if (visible <= 1) 0f else minOf(idealGap, maxSpan / (visible - 1))
    val windowStart = if (count <= visible) 0 else (shown - visible / 2).coerceIn(0, count - visible)
    val active = (shown - windowStart).coerceIn(0, visible - 1)
    val rowSpan = if (visible > 1) (visible - 1) * gap else 0f
    val pillW = (rowSpan + 2f * r + 2f * padX).coerceAtMost(maxPillW)
    val pillH = 2f * r + 2f * padY
    return floatArrayOf(visible.toFloat(), active.toFloat(), r, gap, pillW, pillH)
}

/** Wraps a widget so a long-press reaches us even though the widget handles its own touches. */
open class WidgetFrame(context: Context) : FrameLayout(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val holdPointer = PointerTrack()
    private var downX = 0f
    private var downY = 0f
    protected var fired = false
        private set

    private var longPress: Runnable? = null
    /** Where the touch that may become a long-press went down, on screen: the widget takes the DOWN, not us. */
    var downRawY = 0f
        private set

    /** Guards provider child views against crashing the launcher during touch dispatch (#215). */
    private fun dispatchChildTouch(ev: MotionEvent): Boolean =
        try {
            super.dispatchTouchEvent(ev)
        } catch (t: Throwable) {
            if (t is RuntimeException || t is StackOverflowError || t is OutOfMemoryError) {
                Log.w("Vulcan", "widget touch dispatch failed", t)
                false
            } else throw t
        }

    // In dispatch, not intercept: a touch on a part of the widget no child takes never reaches intercept again after
    // DOWN, so its UP didn't cancel the timer and a plain tap became a failed drag that left the widget hidden (#60).
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (parent is WidgetStack) return dispatchChildTouch(ev)
        holdPointer.onEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fired = false
                downX = holdPointer.x
                downY = holdPointer.y
                downRawY = ev.rawY
                (context as? MainActivity)?.let { home ->
                    home.cancelLater(longPress)
                    // Bound to home's lifetime, and only for a frame still on home in a window that has the touch.
                    longPress =
                        home.later(ViewConfiguration.getLongPressTimeout().toLong()) {
                            if (parent != null && isAttachedToWindow && hasWindowFocus()) {
                                fired = true
                                super.requestDisallowInterceptTouchEvent(false)
                                // Clear any scrollable child's claim so HomeTouch can lift the hold into a drag (#54).
                                (home.root as? HomeRoot)?.clearChildClaim()
                                performLongClick()
                            }
                        }
                    // However this touch ends, even unseen here (taken by home's root, or the frame moved away), no
                    // long-press after it.
                    // home's root runs it after the UP reached us, so a fired hold still kept the widget from it.
                    home.whenTouchEnds { endPress() }
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> cancelPress()
            MotionEvent.ACTION_POINTER_UP -> Unit
            MotionEvent.ACTION_MOVE ->
                if (ev.pointerCount > 1 || abs(holdPointer.x - downX) > slop || abs(holdPointer.y - downY) > slop)
                    cancelPress()
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> cancelPress()
        }
        // The event that intercepting takes only cancels the widget and never reaches our touch listener: what must
        // happen
        // when a hold is let go goes through whenTouchEnds instead (the Now page's Remove, #105).
        return dispatchChildTouch(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent) = fired

    // Consume unclaimed DOWNs without delegating to View.onTouchEvent, whose built-in CheckForLongPress would fire a
    // second performLongClick() and never cancels on >slop movement inside the widget's bounds.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean = true

    protected fun cancelPress() {
        (context as? MainActivity)?.cancelLater(longPress)
        longPress = null
    }

    /** The press is over: no long-press after it, and the next touch reaches the widget (not reset on a MOVE). */
    private fun endPress() {
        cancelPress()
        fired = false
    }

    // Taken off home mid-press by a render, or moved into a stack, without a rebuild: its touch ends unseen, so the
    // long-press must not fire when the frame is put back, and a hold that fired must not keep taking its touches. A
    // frame in a stack never sees the DOWN that otherwise resets it (#296).
    override fun onDetachedFromWindow() {
        endPress()
        super.onDetachedFromWindow()
    }
}

/**
 * Widgets stacked in one spot: one shows, and a sideways swipe brings the next, wrapping round. Up and down stay with
 * the widget (a scrolling list) and the home screen. [shown] starts showing; [onFlip] gets the index now shown. [dot]:
 * the dots' colour.
 */
class WidgetStack(
    context: Context,
    private val frames: List<View>,
    private var shown: Int,
    private val dot: Int,
    private val onFlip: (Int) -> Unit,
) : WidgetFrame(context) {
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val dp = resources.displayMetrics.density
    private val flingV = maxOf(ViewConfiguration.get(context).scaledMinimumFlingVelocity.toFloat(), 350f * dp)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = onColor(dot) and 0xFFFFFF or 0x73000000 }
    private val pillRect = RectF()
    private val pointer = PointerTrack()
    private var velocity: VelocityTracker? = null
    private var handledDown = -1L
    private var startX = 0f
    private var startY = 0f
    private var dragging = false
    private var anim: ValueAnimator? = null

    init {
        if (frames.isNotEmpty()) shown = shown.coerceIn(0, frames.lastIndex)
        frames.forEachIndexed { i, f ->
            (f.parent as? ViewGroup)?.removeView(f)
            // A cached frame may still hold home's drag listener or accessibility delegate from when it stood alone;
            // the stack owns long-press and accessibility actions (#57).
            f.setOnLongClickListener(null)
            f.isLongClickable = false
            f.accessibilityDelegate = null
            f.translationX = 0f
            f.rotationY = 0f
            f.cameraDistance = 8000f * dp
            f.visibility = if (i == shown) VISIBLE else INVISIBLE
            addView(f, LayoutParams(-1, -1))
        }
        contentDescription = stackLabel()
        setWillNotDraw(false)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        frames.forEach { f ->
            f.pivotX = w / 2f
            f.pivotY = h / 2f
            f.cameraDistance = 8000f * dp
        }
    }

    private fun stackLabel(): String {
        val shownLabel =
            frames.getOrNull(shown)?.contentDescription?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.now_card_widget)
        return if (frames.size > 1) "$shownLabel, ${context.getString(R.string.page_of, shown + 1, frames.size)}"
        else shownLabel.toString()
    }

    /** How far the shown widget is turned sideways; swaps to the neighbour edge-on at 90° (#290). */
    private var offset = 0f
        set(raw) {
            val v = stackOffset(raw, width)
            field = v
            val n = frames.size
            if (n == 0) return
            val next = if (v < 0) (shown + 1) % n else (shown - 1 + n) % n
            val flip = stackFlip(v, width)
            val cx = width / 2f
            val cy = height / 2f
            frames.forEachIndexed { i, f ->
                f.translationX = 0f
                if (width > 0 && height > 0) {
                    f.pivotX = cx
                    f.pivotY = cy
                }
                when {
                    i == shown && !flip.showNext -> {
                        f.rotationY = flip.currentAngle
                        f.visibility = VISIBLE
                    }
                    i == next && flip.showNext -> {
                        f.rotationY = flip.nextAngle
                        f.visibility = VISIBLE
                    }
                    else -> {
                        f.rotationY = 0f
                        f.visibility = INVISIBLE
                    }
                }
            }
        }

    private fun track(ev: MotionEvent): Boolean {
        if (fired && !dragging) return false
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            if (handledDown == ev.downTime) return dragging
            handledDown = ev.downTime
        }
        pointer.onEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                anim?.end()
                velocity?.recycle()
                velocity = VelocityTracker.obtain().apply { addMovement(ev) }
                startX = pointer.x
                startY = pointer.y
                dragging = false
            }
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_POINTER_UP -> {
                velocity?.addMovement(ev)
                if (dragging) offset = pointer.x - startX
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(ev)
                val dx = pointer.x - startX
                if (!dragging && abs(dx) > touchSlop && abs(dx) > abs(pointer.y - startY)) {
                    dragging = true
                    cancelPress()
                    startX += if (dx > 0) touchSlop else -touchSlop // without jumping the slop it took to decide
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) offset = pointer.x - startX
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                velocity?.addMovement(ev)
                val up = ev.actionMasked == MotionEvent.ACTION_UP
                val vx =
                    if (up) {
                        velocity?.let { vt ->
                            vt.computeCurrentVelocity(1000)
                            if (pointer.id != -1) vt.getXVelocity(pointer.id) else vt.xVelocity
                        } ?: 0f
                    } else 0f
                velocity?.recycle()
                velocity = null
                if (dragging) {
                    dragging = false
                    if (up) offset = pointer.x - startX
                    settle(up, vx)
                    return true
                }
            }
        }
        return dragging
    }

    override fun onInterceptTouchEvent(ev: MotionEvent) = track(ev) || super.onInterceptTouchEvent(ev)

    // DOWN on a part of the widget no child takes lands here: taken, so a sideways swipe from there still flips. Taps
    // belong to the widget's own views; TalkBack flips with the scroll actions below.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        track(ev)
        return true
    }

    /**
     * Shows widget [shown] + [delta] at once (TalkBack's scroll actions, which its touch exploration needs instead of
     * the swipe). Finishes any in-flight settle first so [shown] is up to date (#51).
     */
    internal fun flipBy(delta: Int) {
        if (frames.size <= 1) return
        anim?.end()
        flipTo(shown + delta)
    }

    private fun flipTo(to: Int) {
        if (frames.isEmpty()) return
        anim?.end()
        shown = ((to % frames.size) + frames.size) % frames.size
        offset = 0f
        contentDescription = stackLabel()
        invalidate()
        onFlip(shown)
        announceForAccessibility(contentDescription)
    }

    override fun getAccessibilityClassName(): CharSequence = android.widget.HorizontalScrollView::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isScrollable = frames.size > 1
        if (frames.size > 1) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        }
    }

    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean =
        when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> {
                flipBy(1)
                true
            }
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> {
                flipBy(-1)
                true
            }
            else -> super.performAccessibilityAction(action, args)
        }

    /** A fifth of the width, or a genuine fling velocity with meaningful distance, flips to the neighbour (#47). */
    private fun settle(released: Boolean, vx: Float) {
        val minDist = minOf(width * 0.12f, 24f * dp).coerceAtLeast(8f * dp)
        val dir = if (released && frames.size > 1) stackFlipDirection(offset, vx, width, minDist, flingV) else 0
        val flip = dir != 0
        val prev = anim
        anim = null
        prev?.cancel()
        anim =
            ValueAnimator.ofFloat(offset, if (flip) -dir * width.toFloat() else 0f).apply {
                duration = 200
                addUpdateListener { offset = it.animatedValue as Float }
                addListener(
                    object : AnimatorListenerAdapter() {
                        private var cancelled = false

                        override fun onAnimationCancel(a: Animator) {
                            cancelled = true
                        }

                        override fun onAnimationEnd(a: Animator) {
                            if (cancelled || anim !== a) return
                            anim = null
                            if (!flip) return
                            shown = (shown + dir + frames.size) % frames.size
                            offset = 0f
                            contentDescription = stackLabel()
                            invalidate()
                            onFlip(shown)
                        }
                    },
                )
                start()
            }
    }

    override fun onDetachedFromWindow() {
        val running = anim
        anim = null
        running?.cancel()
        dragging = false
        offset = 0f
        frames.forEach { f ->
            f.rotationY = 0f
            f.translationX = 0f
        }
        velocity?.recycle()
        velocity = null
        super.onDetachedFromWindow()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (frames.size <= 1 || width <= 0 || height <= 0) return
        val m = stackDotMetrics(frames.size, shown, width.toFloat(), dp)
        val count = m[0].toInt()
        val active = m[1].toInt()
        val r = m[2]
        val gap = m[3]
        val pillW = m[4]
        val pillH = m[5]
        if (pillW <= 0f) return
        val cy = (height - 2f * dp - pillH / 2f).coerceAtLeast(pillH / 2f)
        pillRect.set((width - pillW) / 2f, cy - pillH / 2f, (width + pillW) / 2f, cy + pillH / 2f)
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, pillPaint)
        val x0 = width / 2f - (count - 1) * gap / 2f
        for (i in 0 until count) {
            paint.color = if (i == active) dot else dot and 0xFFFFFF or 0x66000000
            canvas.drawCircle(x0 + i * gap, cy, r, paint)
        }
    }
}
