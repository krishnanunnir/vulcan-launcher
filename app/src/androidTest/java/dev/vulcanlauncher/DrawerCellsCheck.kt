package dev.vulcanlauncher

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.GridView
import android.widget.TextView
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.model.DrawerStyle
import org.json.JSONObject

/**
 * A drawer cell keeps its size through a search, in every drawer style (#151): with the keyboard up, with a query
 * typed, while the results scroll and the keyboard goes, and once the query is cleared. Run: adb shell am instrument -w
 * -e check drawercells dev.vulcanlauncher.test/dev.vulcanlauncher.DeviceCheck Emulator only, API 30 or newer, with a
 * soft keyboard that shows (tools/check.sh sets show_ime_with_hard_keyboard): it changes the drawer's settings and the
 * launch counts for the run and puts them back after.
 */
class DrawerCellsCheck(private val test: Instrumentation) {
    private lateinit var a: MainActivity
    private val log = StringBuilder()
    private var failures = 0

    private fun ui(block: () -> Unit) = test.runOnMainSync(block)

    private fun <T> onUi(block: () -> T): T {
        val out = ArrayList<T>(1)
        ui { out += block() }
        return out[0]
    }

    private fun settle(ms: Long = 600) {
        test.waitForIdleSync()
        SystemClock.sleep(ms)
    }

    private fun expect(name: String, ok: Boolean) {
        log.append("${if (ok) "PASS" else "FAIL"} $name\n")
        if (!ok) failures++
    }

    private fun poll(ms: Long = 5000, done: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < end) {
            if (done()) return true
            SystemClock.sleep(100)
        }
        return done()
    }

    private val search
        get() = field(a.drawer, "search") as EditText

    private val grid
        get() = field(a.drawer, "grid") as GridView

    private val pager
        get() = field(a.drawer, "pager") as View

    private fun keyboardUp() = onUi {
        a.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
    }

    /**
     * The sizes of the cells the list shows now: cell height, icon width, label shown. The height is here because a
     * cell that grows keeps its icon's size. A list row wraps its content, so it has no height to hold.
     */
    private fun cells(listStyle: Boolean) = onUi {
        val area = (if (pager.isShown) pager else grid).parent as View
        all(area)
            .filterIsInstance<IconView>()
            .filter { it.isShown }
            .map { v ->
                val label = all(v).any { it is TextView && it.isShown }
                if (listStyle) listOf(v.image.width, label) else listOf(v.height, v.image.width, label)
            }
            .toSet()
    }

    /** A real drag on [v], from and to fractions of its height. */
    private fun drag(v: View, from: Float, to: Float) {
        val at = onUi { IntArray(2).also(v::getLocationInWindow) }
        val x = at[0] + v.width / 2f
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, f: Float) {
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, at[1] + v.height * f, 0)
            e.source = InputDevice.SOURCE_TOUCHSCREEN
            ui { a.window.decorView.dispatchTouchEvent(e) }
            e.recycle()
            SystemClock.sleep(16)
        }
        send(MotionEvent.ACTION_DOWN, from)
        for (i in 1..12) send(MotionEvent.ACTION_MOVE, from + (to - from) * i / 12)
        send(MotionEvent.ACTION_UP, to)
    }

    /**
     * #47: on an 8-column grid the last column's icons reach under the letter index. A finger on one of them is the
     * icon's, and the edge beside it the index's. Only a DOWN and a CANCEL are sent, so nothing launches.
     */
    private fun letterIndexLeavesIcons() {
        ui {
            a.drawer.hide(false)
            mapOf("drawerStyle" to "grid", "drawerCols" to "8", "fastScroll" to "on", "drawerSearch" to "style")
                .forEach { (k, v) -> a.looks[k] = v }
            a.rebuild()
        }
        settle()
        ui { a.drawer.show(false) }
        settle(1500) // the letters fade out a second after any scroll: at rest only the thumb shows
        val index = field(a.drawer, "index") as View
        // It hides for a list that fits on one screen, as on a bare emulator: this check is about its touches, so show
        // it.
        ui { index.visibility = View.VISIBLE }
        settle(300)
        fun window(v: View) =
            IntArray(2).also(v::getLocationInWindow).let { (x, y) ->
                android.graphics.Rect(x, y, x + v.width, y + v.height)
            }
        val (icon, strip) =
            onUi {
                val last = all(grid).filterIsInstance<IconView>().filter { it.isShown }.maxByOrNull { window(it).right }
                last?.let { window(it.image) } to window(index)
            }
        // A missing index would let the first check below pass for nothing.
        expect("letter index: it lies along the edge $strip", onUi { index.isShown } && strip.width() > 0)
        if (icon == null || icon.right <= strip.left) {
            log.append("SKIP letter index: no icon reaches under it on this screen\n")
            return
        }
        fun takes(x: Int, y: Int): Boolean {
            val down = SystemClock.uptimeMillis()
            fun send(action: Int) =
                MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x.toFloat(), y.toFloat(), 0).also {
                    it.source = InputDevice.SOURCE_TOUCHSCREEN
                    ui { a.window.decorView.dispatchTouchEvent(it) }
                    it.recycle()
                }
            send(MotionEvent.ACTION_DOWN)
            val took = onUi { field(index, "dragging") as Boolean }
            send(MotionEvent.ACTION_CANCEL)
            return took
        }
        expect("letter index: a last-column icon under it keeps the tap $icon", !takes(icon.right - 2, icon.centerY()))
        expect("letter index: the edge beside the icon scrubs", takes(strip.right - 2, icon.centerY()))
        ui { a.drawer.hide(false) }
        settle(200)
    }

    /** One search from open to cleared in [style], with the search bar at [bar] (looks.drawerSearch). */
    private fun session(style: DrawerStyle, bar: String, letters: List<String>) {
        val name = style.key + if (bar == "off") ", search bar off" else ""
        val listStyle = style == DrawerStyle.LIST
        ui {
            a.drawer.hide(false)
            mapOf("drawerStyle" to style.key, "drawerSearch" to bar, "frequent" to "on", "showKeyboard" to "off")
                .forEach { (k, v) -> a.looks[k] = v }
            a.rebuild()
        }
        settle()
        ui { a.drawer.show(false) }
        settle(1000)
        val rest = cells(listStyle)
        expect("$name: the drawer shows its apps $rest", rest.isNotEmpty())
        fun same(step: String) = cells(listStyle).let { expect("$name: $step $it", it == rest) }

        ui { a.drawer.focusSearch() }
        if (!poll { keyboardUp() }) {
            expect("$name: the keyboard shows", false)
            return
        }
        settle()
        same("keyboard up, nothing typed")
        ui { search.setText(letters[0]) }
        settle(1200)
        same("a query typed")
        // Apps come one row at a time, then a key for the rest: open them all, so the results run past the screen.
        ui {
            val more = all(grid).filterIsInstance<TextView>().firstOrNull { it.text == a.getString(R.string.more_apps) }
            if (more != null) grid.performItemClick(more, grid.getPositionForView(more), 0)
        }
        settle(600)
        same("all the apps shown")
        val overflows = onUi { grid.isShown && (grid.canScrollVertically(1) || grid.canScrollVertically(-1)) }
        expect("$name: the results are a list longer than the screen", overflows)
        if (overflows) {
            // Towards where the list can go: under a bottom bar the results stack from the bottom, and a drag down at
            // a list's top would close the drawer.
            val up = onUi { grid.canScrollVertically(1) }
            drag(grid, if (up) 0.7f else 0.3f, if (up) 0.3f else 0.7f)
            expect("$name: the drawer is still open", onUi { a.drawer.visible })
            same("results scrolled, keyboard on its way out")
        } else ui { a.drawer.hideKeyboard() }
        expect("$name: the keyboard goes and search loses focus", poll { !keyboardUp() && !onUi { search.hasFocus() } })
        settle()
        same("keyboard gone, query still typed")
        ui { search.setText(letters[1]) }
        settle(1200)
        same("query changed with the keyboard down")
        ui { search.setText("") }
        settle(1000)
        same("query cleared")
        ui { a.drawer.hide(false) }
        settle(200)
    }

    fun run() {
        val context = test.targetContext
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        poll(10000) { MainActivity.running?.get()?.let { !it.isDestroyed && it.hasWindowFocus() } == true }
        a = MainActivity.running?.get() ?: error("Launcher did not start")
        val looks = context.getSharedPreferences("looks", Context.MODE_PRIVATE)
        val usage = context.getSharedPreferences("usage", Context.MODE_PRIVATE)
        // Copied to disk before the run touches them, as DeviceCheck does: a killed process skips the finally below,
        // and the next run then puts this copy back instead of backing up the leftovers.
        val backup = context.getSharedPreferences("drawercells-backup", Context.MODE_PRIVATE)
        fun json(p: SharedPreferences) = JSONObject(p.all.mapValues { it.value.toString() }).toString()
        if (!backup.contains("looks"))
            backup.edit().putString("looks", json(looks)).putString("usage", json(usage)).commit()
        else log.append("Restoring the setup an earlier run left behind\n")
        fun restore(p: SharedPreferences, key: String) {
            val o = JSONObject(backup.getString(key, "{}")!!)
            p.edit().clear().apply { o.keys().forEach { putString(it, o.getString(it)) } }.commit()
        }
        try {
            val apps = a.repo.apps.values.filter { !a.repo.spaces.isPrivate(it) }
            // The frequent row shows, so there is something for a query to hide.
            val counts = JSONObject().apply { apps.take(4).forEachIndexed { i, app -> put(app.key, 20 - i) } }
            usage.edit().putString("launches", counts.toString()).commit()
            // The two letters most labels have: results long enough to scroll, and a second query to change to.
            val letters =
                ('a'..'z')
                    .map { it.toString() }
                    .sortedByDescending { c -> apps.count { a.repo.label(it).contains(c, ignoreCase = true) } }
                    .take(2)
            letterIndexLeavesIcons()
            for (style in DrawerStyle.entries) session(style, "style", letters)
            session(DrawerStyle.GRID, "off", letters)
        } catch (e: Throwable) {
            failures++
            log.append("ERROR ${e.stackTraceToString()}\n")
        } finally {
            runCatching {
                ui { a.drawer.hide(false) }
                restore(looks, "looks")
                restore(usage, "usage")
                backup.edit().clear().commit()
                ui { a.rebuild() }
            }
        }
        log.append(if (failures == 0) "ALL DRAWER CELL CHECKS PASSED\n" else "$failures FAILED\n")
        test.finish(
            if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", log.toString()) },
        )
    }
}
