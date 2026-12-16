package dev.vulcanlauncher

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import dev.vulcanlauncher.home.Workspace

/**
 * A slow drag must reveal the adjacent page before release, in both directions (#206, #216), and a wrap interrupted
 * before it settles must still turn pages the short way.
 */
internal fun DeviceCheck.wrapCheck(a: MainActivity) {
    val log = StringBuilder()
    var passed = true
    for (count in listOf(2, 4)) for (dir in listOf(-1, 1)) {
        val start = if (dir < 0) 0 else count - 1
        val target = count - 1 - start
        lateinit var w: Workspace
        runOnMainSync {
            w = Workspace(a)
            w.infinite = true
            repeat(count) { w.addView(View(a)) }
            val spec = View.MeasureSpec.EXACTLY
            w.measure(View.MeasureSpec.makeMeasureSpec(1000, spec), View.MeasureSpec.makeMeasureSpec(300, spec))
            w.layout(0, 0, 1000, 300)
            w.snapTo(start, false)
            val down = SystemClock.uptimeMillis()
            fun event(time: Long, action: Int, x: Float) {
                val e = MotionEvent.obtain(down, down + time, action, 500f - dir * x, 150f, 0)
                w.dispatchTouchEvent(e)
                e.recycle()
            }
            event(0, MotionEvent.ACTION_DOWN, -350f)
            event(100, MotionEvent.ACTION_MOVE, -150f)
            event(600, MotionEvent.ACTION_MOVE, 350f)
            val pageSlop = android.view.ViewConfiguration.get(a).scaledPagingTouchSlop
            val adjacent = w.getChildAt(target).x - w.scrollX
            if (adjacent != dir * (300f + pageSlop)) passed = false
            log.append("pages=$count direction=$dir adjacent=$adjacent ")
            event(800, MotionEvent.ACTION_UP, 350f)
        }
        val deadline = SystemClock.uptimeMillis() + 3000
        var settled = false
        while (!settled && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(50)
            runOnMainSync { settled = w.scrollX == target * w.width }
        }
        runOnMainSync {
            val ok = w.current == target && w.scrollX == target * w.width && w.getChildAt(target).translationX == 0f
            if (!ok) passed = false
            log.append("settled=$ok\n")
        }
    }
    // Interrupted wraps (#219 review): the page is still a pixel past the end when the next touch lands. A second swipe
    // the same way turns one more page, and a jump asked for meanwhile (edge flip, TalkBack) takes the short way.
    for (count in listOf(2, 4)) for (dir in listOf(-1, 1)) for (jump in listOf(false, true)) {
        val start = if (dir < 0) 0 else count - 1
        val wrapped = count - 1 - start
        val next = (wrapped + dir).mod(count)
        lateinit var w: Workspace
        fun swipe(w: Workspace) {
            val down = SystemClock.uptimeMillis()
            fun event(time: Long, action: Int, x: Float) {
                val e = MotionEvent.obtain(down, down + time, action, 500f - dir * x, 150f, 0)
                w.dispatchTouchEvent(e)
                e.recycle()
            }
            event(0, MotionEvent.ACTION_DOWN, -350f)
            event(100, MotionEvent.ACTION_MOVE, -150f)
            event(600, MotionEvent.ACTION_MOVE, 350f)
            event(800, MotionEvent.ACTION_UP, 350f)
        }
        runOnMainSync {
            w = Workspace(a)
            w.infinite = true
            repeat(count) { w.addView(View(a)) }
            val spec = View.MeasureSpec.EXACTLY
            w.measure(View.MeasureSpec.makeMeasureSpec(1000, spec), View.MeasureSpec.makeMeasureSpec(300, spec))
            w.layout(0, 0, 1000, 300)
            w.snapTo(start, false)
            swipe(w)
        }
        // The 750 ms settle has done all but its last pixel or so by now, and the page looks at rest.
        SystemClock.sleep(550)
        var midWrap = false
        var shortWay = true
        runOnMainSync {
            midWrap = w.scrollX !in 0..(count - 1) * w.width
            if (jump) {
                w.snapTo(next)
                // One page on from a page that is still a pixel or so out of its slot; the long way is 2-3 pages.
                shortWay = kotlin.math.abs(w.scrollX - next * w.width) <= w.width * 3 / 2
            } else swipe(w)
        }
        val deadline = SystemClock.uptimeMillis() + 3000
        var settled = false
        while (!settled && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(50)
            runOnMainSync { settled = w.scrollX == next * w.width }
        }
        runOnMainSync {
            val ok = shortWay && w.current == next && w.scrollX == next * w.width
            if (!ok) passed = false
            log.append(
                "interrupted pages=$count direction=$dir jump=$jump midWrap=$midWrap shortWay=$shortWay " +
                    "current=${w.current} want=$next ok=$ok\n",
            )
        }
    }
    finish(
        if (passed) Activity.RESULT_OK else Activity.RESULT_CANCELED,
        Bundle().apply { putString("stream", log.toString()) },
    )
}
