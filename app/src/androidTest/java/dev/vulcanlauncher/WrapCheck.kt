package dev.vulcanlauncher

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import dev.vulcanlauncher.home.Workspace

/** A slow drag must reveal the adjacent page before release, in both directions (#206, #216). */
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
            val adjacent = w.getChildAt(target).x - w.scrollX
            if (adjacent != dir * 500f) passed = false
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
    finish(
        if (passed) Activity.RESULT_OK else Activity.RESULT_CANCELED,
        Bundle().apply { putString("stream", log.toString()) },
    )
}
