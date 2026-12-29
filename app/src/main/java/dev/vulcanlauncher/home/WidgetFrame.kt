package dev.vulcanlauncher.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import kotlin.math.abs

/** Clamps a [WidgetStack] horizontal swipe [raw] offset to one card [width] in either direction. */
fun stackOffset(raw: Float, width: Int): Float = if (width > 0) raw.coerceIn(-width.toFloat(), width.toFloat()) else raw

/** Wraps a widget so a long-press reaches us even though the widget handles its own touches. */
open class WidgetFrame(context: Context) : FrameLayout(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    protected var fired = false
        private set

    private var longPress: Runnable? = null
    /** Where the touch that may become a long-press went down, on screen: the widget takes the DOWN, not us. */
    var downRawY = 0f
        private set

    // In dispatch, not intercept: a touch on a part of the widget no child takes never reaches intercept again after
    // DOWN, so its UP didn't cancel the timer and a plain tap became a failed drag that left the widget hidden (#60).
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (parent is WidgetStack) return super.dispatchTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fired = false
                downX = ev.x
                downY = ev.y
                downRawY = ev.rawY
                (context as MainActivity).let { home ->
                    home.cancelLater(longPress)
                    // Bound to home's lifetime, and only for a frame still on home in a window that has the touch.
                    longPress =
                        home.later(ViewConfiguration.getLongPressTimeout().toLong()) {
                            if (parent != null && isAttachedToWindow && hasWindowFocus()) {
                                fired = true
                                super.requestDisallowInterceptTouchEvent(false)
                                performLongClick()
                            }
                        }
                    // However this touch ends, even unseen here (taken by home's root, or the frame moved away), no
                    // long-press after it.
                    // home's root runs it after the UP reached us, so a fired hold still kept the widget from it.
                    home.whenTouchEnds { endPress() }
                }
            }
            MotionEvent.ACTION_MOVE -> if (abs(ev.x - downX) > slop || abs(ev.y - downY) > slop) cancelPress()
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> cancelPress()
        }
        // The event that intercepting takes only cancels the widget and never reaches our touch listener: what must
        // happen
        // when a hold is let go goes through whenTouchEnds instead (the Now page's Remove, #105).
        return super.dispatchTouchEvent(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent) = fired

    // Consume unclaimed DOWNs without delegating to View.onTouchEvent, whose built-in CheckForLongPress would fire a
    // second performLongClick() and never cancels on >slop movement inside the widget's bounds.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean = true

    protected fun cancelPress() {
        (context as MainActivity).cancelLater(longPress)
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
    // The page indicator's shadow: the dots sit on the wallpaper, so they need it to read on a light one.
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { setShadowLayer(2 * dp, 0f, 0.75f * dp, 0x4D000000) }
    private var startX = 0f
    private var startY = 0f
    private var dragging = false
    private var anim: ValueAnimator? = null

    init {
        if (frames.isNotEmpty()) shown = shown.coerceIn(0, frames.lastIndex)
        frames.forEachIndexed { i, f ->
            (f.parent as? ViewGroup)?.removeView(f)
            // A cached frame may still hold home's drag listener from when it stood alone; the stack takes the
            // long-press.
            f.setOnLongClickListener(null)
            f.isLongClickable = false
            f.translationX = 0f
            f.visibility = if (i == shown) VISIBLE else INVISIBLE
            addView(f, LayoutParams(-1, -1))
        }
        setWillNotDraw(false)
    }

    /** How far the shown widget is pulled sideways; the neighbour it reveals follows it in. */
    private var offset = 0f
        set(raw) {
            val v = stackOffset(raw, width)
            field = v
            val n = frames.size
            if (n == 0) return
            val next = if (v < 0) (shown + 1) % n else (shown - 1 + n) % n
            frames.forEachIndexed { i, f ->
                f.translationX = if (i == shown) v else v + if (v < 0) width else -width
                f.visibility = if (i == shown || i == next && v != 0f) VISIBLE else INVISIBLE
            }
        }

    private fun track(ev: MotionEvent): Boolean {
        if (fired && !dragging) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                anim?.end()
                startX = ev.x
                startY = ev.y
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - startX
                if (!dragging && abs(dx) > touchSlop && abs(dx) > abs(ev.y - startY)) {
                    dragging = true
                    cancelPress()
                    startX += if (dx > 0) touchSlop else -touchSlop // without jumping the slop it took to decide
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) offset = ev.x - startX
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL ->
                if (dragging) {
                    dragging = false
                    // A quick flick sends few moves: where it let go counts, and a short flick flips as a long drag
                    // does.
                    val up = ev.actionMasked == MotionEvent.ACTION_UP
                    if (up) offset = ev.x - startX
                    settle(up, flick = up && ev.eventTime - ev.downTime < 250)
                    return true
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
     * Shows widget [to] at once (TalkBack's scroll actions, which its touch exploration needs instead of the swipe).
     */
    internal fun flipBy(delta: Int) = flipTo(shown + delta)

    private fun flipTo(to: Int) {
        anim?.end()
        shown = (to + frames.size) % frames.size
        offset = 0f
        invalidate()
        onFlip(shown)
        announceForAccessibility(context.getString(R.string.page_of, shown + 1, frames.size))
    }

    override fun getAccessibilityClassName(): CharSequence = android.widget.HorizontalScrollView::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isScrollable = true
        info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, args: android.os.Bundle?): Boolean =
        when (action) {
            android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> {
                flipTo(shown + 1)
                true
            }
            android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> {
                flipTo(shown - 1)
                true
            }
            else -> super.performAccessibilityAction(action, args)
        }

    /** A fifth of the width, or a [flick], flips to the neighbour; less springs back. */
    private fun settle(released: Boolean, flick: Boolean) {
        val dir = if (offset < 0) 1 else -1
        val flip = released && offset != 0f && (flick || abs(offset) > width / 5f)
        anim?.cancel()
        anim =
            ValueAnimator.ofFloat(offset, if (flip) -dir * width.toFloat() else 0f).apply {
                duration = 200
                addUpdateListener { offset = it.animatedValue as Float }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(a: Animator) {
                            if (anim !== a) return
                            anim = null
                            if (!flip) return
                            shown = (shown + dir + frames.size) % frames.size
                            offset = 0f
                            invalidate()
                            onFlip(shown)
                        }
                    },
                )
                start()
            }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        anim = null
        super.onDetachedFromWindow()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val r = 3 * dp
        val gap = 10 * dp
        val x0 = width / 2f - (frames.size - 1) * gap / 2
        for (i in frames.indices) {
            paint.color = if (i == shown) dot else dot and 0xFFFFFF or 0x66000000
            canvas.drawCircle(x0 + i * gap, height - r - 2 * dp, r, paint)
        }
    }
}
