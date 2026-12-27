package dev.vulcanlauncher

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.PageLayout

/** Disposable emulator only. Times the synchronous edit and bind work, excluding the following frame. */
fun Instrumentation.renderCheck(a: MainActivity) {
    val saved = a.pageLayout
    val samples = mutableListOf<Long>()
    val full = mutableListOf<Long>()
    var retained = 0
    var error: Throwable? = null
    runOnMainSync {
        try {
            check(saved.items.none { it.isWidget })
            val icons =
                List(36) { i ->
                    Item(i / 12, i % 4 * a.sub, (i % 12) / 4 * a.sub, action = "drawer", label = "Test $i")
                }
            val single = icons.take(12)
            a.editLayout { PageLayout(single, 1, 0) }
            a.flushDeferredRender()
            val changed = single.first().copy(label = "Changed")
            a.replace(0, changed)
            check(single.first() !in a.views && a.views.size == single.size)
            check(a.viewItems[a.views.getValue(changed)] == changed)
            check(a.iconViews.size == single.size)
            a.editLayout { PageLayout(icons, 3, 0) }
            a.flushDeferredRender()
            check(a.views.size == icons.size)
            repeat(50) { i ->
                val other = a.views.getValue(icons.last())
                val next = icons.first().copy(label = "Updated $i")
                val start = System.nanoTime()
                val all = i % 2 == 0
                if (all) {
                    a.editItems(redraw = false) { it[0] = next }
                    a.render()
                } else a.replace(0, next)
                if (i >= 10) {
                    val elapsed = (System.nanoTime() - start) / 1000
                    if (all) full += elapsed
                    else {
                        samples += elapsed
                        if (a.views[icons.last()] === other) retained++
                    }
                }
                check(a.views.size == icons.size && a.viewItems.size == icons.size && a.iconViews.size == icons.size)
                check(a.views.all { (item, v) -> a.viewItems[v] == item && v.parent === a.pages[item.page] })
            }
            check(retained == 20)
            val old = a.views.getValue(icons.last())
            a.repo.changed()
            a.replace(0, icons.first())
            check(a.views.getValue(icons.last()) !== old)
            val untouched = a.views.getValue(icons.last())
            val moved = icons.first().copy(page = 1, y = 3 * a.sub)
            a.replace(0, moved)
            check(a.views.getValue(moved).parent === a.pages[1] && icons.first() !in a.views)
            check(a.views.getValue(icons.last()) === untouched)
        } catch (t: Throwable) {
            error = t
        } finally {
            a.editLayout { saved }
        }
    }
    // Instrumentation exits immediately on finish. Drain the pending layout write before Android kills this process.
    check(targetContext.getSharedPreferences("layout", android.content.Context.MODE_PRIVATE).edit().commit())
    finish(
        if (error == null) Activity.RESULT_OK else Activity.RESULT_CANCELED,
        Bundle().apply {
            putString(
                "stream",
                error?.stackTraceToString()
                    ?: "Edit in us, full ${full.sorted()[10]}, local ${samples.sorted()[10]}, unaffected page retained $retained/20",
            )
        },
    )
}
