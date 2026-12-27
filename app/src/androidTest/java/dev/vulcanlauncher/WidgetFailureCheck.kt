package dev.vulcanlauncher

import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import dev.vulcanlauncher.home.WidgetHostView

/** Exercise traversal after createView has already returned. No provider or widget permission needed. */
fun Instrumentation.widgetFailureCheck(a: MainActivity) {
    val layout = a.pageLayout
    val result = runCatching {
        for (phase in listOf("measure", "draw")) {
            lateinit var host: WidgetHostView
            val canvas = Canvas(Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888))
            fun traverse() {
                host.measure(
                    View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
                )
                host.layout(0, 0, 200, 100)
                host.draw(canvas)
            }
            fun recovered() =
                host.childCount == 1 &&
                    host.findViewById<android.widget.TextView>(android.R.id.text1)?.text == "Recovered"
            var failure: Throwable? = null
            val exec =
                if (android.os.Build.VERSION.SDK_INT >= 28) java.util.concurrent.Executors.newSingleThreadExecutor()
                else null
            try {
                runOnMainSync {
                    host = WidgetHostView(a)
                    host.updateAppWidget(RemoteViews("android", android.R.layout.simple_list_item_1))
                    if (exec != null && android.os.Build.VERSION.SDK_INT >= 28) {
                        host.asyncExecutor = exec
                        host.setExecutor(exec)
                    }
                    val text = host.findViewById<android.widget.TextView>(android.R.id.text1)
                    text.background =
                        object : android.graphics.drawable.ColorDrawable() {
                            override fun getMinimumWidth(): Int {
                                if (phase == "measure") error("broken widget measure")
                                return 0
                            }

                            override fun draw(canvas: Canvas) {
                                if (phase == "draw") error("broken widget draw")
                            }
                        }
                    text.layoutParams.width = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                    text.text = "Test"
                    failure = runCatching { traverse() }.exceptionOrNull()
                    if (failure == null) a.root.addView(host, 200, 100)
                }
                failure?.let { throw it }
                waitForIdleSync()
                runOnMainSync {
                    try {
                        // Newer Android versions may already have replaced a failing draw with the platform error view.
                        val old = host.findViewById<android.widget.TextView>(android.R.id.text1)
                        check(old == null || old.visibility == View.GONE) { "Missing $phase fallback" }
                        old?.background = null
                        host.updateAppWidget(
                            RemoteViews("android", android.R.layout.simple_list_item_1).apply {
                                setTextViewText(android.R.id.text1, "Recovered")
                            },
                        )
                        traverse()
                        // Vulcan's own fallback recovers at once. Where Android already swapped the view, the update
                        // may still be inflating in the background.
                        if (old != null) check(recovered()) { "No immediate recovery after $phase" }
                    } catch (e: Throwable) {
                        failure = e
                    }
                }
                exec?.submit {}?.get()
                waitForIdleSync()
                runOnMainSync {
                    try {
                        failure?.let { throw it }
                        traverse()
                        check(recovered()) { "No recovery after $phase" }
                        check(a.pageLayout == layout)
                    } catch (e: Throwable) {
                        failure = e
                    } finally {
                        a.root.removeView(host)
                    }
                }
                failure?.let { throw it }
            } finally {
                exec?.shutdownNow()
            }
        }
    }
    finish(
        if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
        Bundle().apply {
            putString("stream", result.exceptionOrNull()?.stackTraceToString() ?: "Widget fallback and recovery passed")
        },
    )
}
