package dev.vulcanlauncher

import android.app.Activity
import android.app.Instrumentation
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import dev.vulcanlauncher.home.NOW_CARD_STEP
import dev.vulcanlauncher.home.NOW_CUSTOM
import dev.vulcanlauncher.home.NOW_ORDER
import dev.vulcanlauncher.home.NOW_WIDGET_DRAFT
import dev.vulcanlauncher.home.NowPanel
import dev.vulcanlauncher.home.addToNowDraft
import dev.vulcanlauncher.home.closeOverlay
import dev.vulcanlauncher.home.dropStaleNowDraft
import dev.vulcanlauncher.home.editNowWidgets
import dev.vulcanlauncher.home.nowCardId
import dev.vulcanlauncher.home.nowCards
import dev.vulcanlauncher.home.nowWidgetBounds
import dev.vulcanlauncher.home.nowWidgetSteps
import dev.vulcanlauncher.home.saveNowCards
import dev.vulcanlauncher.home.showNow
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The Now page's widget editor with real widgets and touches: adb shell am instrument -w -e check now
 * dev.vulcanlauncher.test/dev.vulcanlauncher.DeviceCheck
 */
class NowCheck(private val test: Instrumentation) {
    private lateinit var a: MainActivity
    private val log = StringBuilder()
    private var failures = 0
    private val bound = mutableSetOf<Int>()

    private fun ui(block: () -> Unit) = test.runOnMainSync(block)

    private fun settle(ms: Long = 400) {
        test.waitForIdleSync()
        SystemClock.sleep(ms)
    }

    private fun expect(name: String, ok: Boolean, seen: () -> Any? = { "" }) {
        log.append("${if (ok) "PASS" else "FAIL ${seen()}"} $name\n")
        if (!ok) failures++
    }

    private val draft
        get() = a.nowAhead.widgetDraft

    private fun panel() = a.overlay?.view ?: error("Nothing is open")

    private fun find(what: String, match: (View) -> Boolean): View {
        var v: View? = null
        ui { v = all(panel()).firstOrNull { it.isShown && match(it) } }
        return v ?: error("No $what")
    }

    private fun text(id: Int) = a.getString(id).let { s -> find(s) { it is TextView && it.text.toString() == s } }

    private fun box(v: View): Rect {
        val r = Rect()
        ui {
            val at = IntArray(2).also(v::getLocationOnScreen)
            r.set(at[0], at[1], at[0] + v.width, at[1] + v.height)
        }
        return r
    }

    private fun touch(down: Long, action: Int, x: Float, y: Float) {
        val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        e.source = InputDevice.SOURCE_TOUCHSCREEN
        check(test.uiAutomation.injectInputEvent(e, true))
        e.recycle()
    }

    private fun tap(v: View) {
        ui { v.requestRectangleOnScreen(Rect(0, 0, v.width, v.height), true) }
        settle(100)
        val r = box(v)
        val down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, r.exactCenterX(), r.exactCenterY())
        touch(down, MotionEvent.ACTION_UP, r.exactCenterX(), r.exactCenterY())
        settle()
    }

    private fun click(v: View) {
        ui { v.performClick() }
        test.waitForIdleSync()
    }

    private fun frame(id: Int) =
        find("widget $id") { it is android.appwidget.AppWidgetHostView && it.appWidgetId == id }

    private fun handle() =
        find("handle") {
            it.contentDescription?.startsWith(a.getString(R.string.now_widget_drag_handle, "")) == true
        }

    /** Drags the handle by [dy] px, resting at the end for [hold] ms, and ends with [end]. */
    private fun drag(dy: Float, end: Int = MotionEvent.ACTION_UP, hold: Long = 0) {
        val r = box(handle())
        val (x, y) = r.exactCenterX() to r.exactCenterY()
        val down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        for (i in 1..12) {
            touch(down, MotionEvent.ACTION_MOVE, x, y + dy * i / 12)
            SystemClock.sleep(16)
        }
        SystemClock.sleep(hold)
        touch(down, end, x, y + dy)
        settle()
    }

    private fun shell(cmd: String) =
        test.uiAutomation.executeShellCommand(cmd).use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
        }

    private fun bind(info: AppWidgetProviderInfo): Int {
        val id = a.host.allocateAppWidgetId()
        bound += id
        check(a.awm.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)) { "Can't bind ${info.provider}" }
        return id
    }

    private fun alive(id: Int) = id in a.host.appWidgetIds

    private fun height(id: Int) = nowWidgetSteps(draft!!.cards.first { it.widgetId == id }.h, bounds(id))

    private fun bounds(id: Int) = nowWidgetBounds(a.awm.getAppWidgetInfo(id), a.dp)

    fun run() {
        shell("appwidget grantbind --package dev.vulcanlauncher --user 0")
        test.targetContext.startActivity(
            Intent(test.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        // Android may restart home by itself beside this start, and the first of the two then closes: take the one that
        // stays. Two seconds also passes the start's sweep of widget IDs nothing holds, which would free those bound
        // here.
        var live: MainActivity? = null
        var steady = 0
        repeat(150) {
            if (steady == 20) return@repeat
            SystemClock.sleep(100)
            val now = MainActivity.running?.get()?.takeIf { it.hasWindowFocus() }
            steady = if (now != null && now === live) steady + 1 else 0
            live = now
        }
        a = live ?: error("Launcher did not start")
        val before = listOf(NOW_CUSTOM, NOW_ORDER).associateWith { a.store.data.getString(it, null) }
        try {
            checkEditor()
        } catch (e: Throwable) {
            failures++
            log.append("FAIL ${e.stackTraceToString()}\n")
            java.io.File(a.getExternalFilesDir(null), "now-fail.png").outputStream().use {
                test.uiAutomation.takeScreenshot()?.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it)
            }
        } finally {
            ui {
                a.closeOverlay(animate = false)
                a.store.edit {
                    before.forEach { (k, v) -> if (v == null) data.remove(k) else data.putString(k, v) }
                }
                bound.forEach(a.widgetFlow::dropWidget)
            }
            settle()
        }
        log.append(if (failures == 0) "ALL NOW CHECKS PASSED\n" else "$failures FAILED\n")
        test.finish(
            if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", log.toString()) },
        )
    }

    private fun checkEditor() {
        // One that resizes, without a setup screen to answer, and another beside it.
        val providers = a.awm.installedProviders.filter { it.configure == null }
        val info =
            providers
                .filter { nowWidgetBounds(it, a.dp).run { resizable && max - default > 12 } }
                .minByOrNull {
                    nowWidgetBounds(it, a.dp).default
                } ?: error("No widget that resizes")
        val first = bind(info)
        val second = bind(info)
        ui {
            a.saveNowCards(listOf(first, second).map { dev.vulcanlauncher.model.Item(0, 0, 0, widgetId = it) })
            a.store.edit { data.putString(NOW_ORDER, "calendar,w$first,media,w$second,contacts,apps,notes") }
            a.showNow(slide = false)
            (a.overlay!!.view as NowPanel).progress = 1f
        }
        settle()
        val pageWidth = box(frame(first)).width()
        ui { a.editNowWidgets(first) }
        settle()
        expect("the editor opens with the chosen widget", draft?.selected == first)
        expect(
            "a widget is as wide as on the page",
            box(frame(first)).width() == pageWidth,
        ) {
            "$pageWidth ${box(frame(first))}"
        }

        val step = NOW_CARD_STEP * a.dp
        val start = height(first)
        drag(5 * step)
        expect("dragging the handle resizes by steps", height(first) == start + 5) { "$start ${height(first)}" }
        drag(-2 * step)
        expect("a second drag starts from the first one's height", height(first) == start + 3) { height(first) }
        expect(
            "the widget is as tall as the height shown",
            abs(box(frame(first)).height() - ((start + 3) * step).roundToInt()) <= 1,
        )
        expect("nothing is saved before Done", a.nowCards().all { it.h == 1 })
        drag(4 * step, end = MotionEvent.ACTION_CANCEL)
        expect("a cancelled drag puts the height back", height(first) == start + 3) { height(first) }

        tap(find("+") { it.contentDescription == a.getString(R.string.now_widget_taller) })
        expect("+ adds a step", height(first) == start + 4) { height(first) }
        tap(text(R.string.now_widget_default))
        expect("Default is stored as the widget's own height", draft!!.cards.first { it.widgetId == first }.h == 1)
        tap(text(R.string.now_widget_small))
        expect("Small is the least height", height(first) == bounds(first).min || bounds(first).run { min == default })
        expect("− stops at the least height") {
            !find("−") { it.contentDescription == a.getString(R.string.now_widget_shorter) }.isEnabled
        }

        // Held near the bottom edge, the page goes on scrolling under the finger and the widget goes on growing.
        val dock = box(text(R.string.done)).top
        val reach = dock - box(handle()).exactCenterY() - 24 * a.dp
        drag(reach, hold = 700)
        expect(
            "the page scrolls at its edge while dragging",
            height(first) > bounds(first).min + (reach / step).toInt() + 2,
        ) {
            "${height(first)} reach ${reach / step}"
        }
        tap(text(R.string.now_widget_large))
        expect("Large is within the greatest height", height(first) <= bounds(first).max)
        tap(text(R.string.now_widget_small))

        tap(find("Move down") { it.isEnabled && it.contentDescription == a.getString(R.string.move_down) })
        expect(
            "moving swaps the widgets and leaves the sections",
            draft!!.order == "calendar,w$second,media,w$first,contacts,apps,notes".split(','),
        ) {
            draft!!.order
        }
        val small = draft!!.cards.first { it.widgetId == first }.h
        ui { a.rebuild() }
        settle(1200)
        expect("a rebuild keeps the unsaved edits", draft?.cards?.first { it.widgetId == first }?.h == small)
        tap(text(R.string.done))
        expect("Done saves heights", a.nowCards().first { it.widgetId == first }.h == small) { a.nowCards() }
        expect(
            "Done saves the order",
            a.store.data.getString(NOW_ORDER, null) == "calendar,w$second,media,w$first,contacts,apps,notes",
        ) {
            a.store.data.getString(NOW_ORDER, null)
        }
        expect("Done goes back to the page", draft == null && a.overlay?.view is NowPanel)

        // Cancel: a removed widget is back, one added meanwhile is freed.
        ui { a.editNowWidgets(first) }
        settle()
        tap(find("Remove") { it.contentDescription == a.getString(R.string.remove) })
        expect("Remove takes it off the draft", draft!!.cards.none { it.widgetId == second })
        val added = bind(info)
        ui { a.addToNowDraft(added) }
        settle()
        expect(
            "an added widget joins the draft",
            draft!!.selected == added && a.nowCards().none { it.widgetId == added },
        )
        expect("its ID is held until then", added in a.widgetFlow.heldWidgetIds())
        ui { a.recreate() }
        settle(2500)
        a = MainActivity.running?.get() ?: error("Launcher did not restart")
        expect("the draft survives a recreate", draft?.added == setOf(added) && alive(added)) { draft }
        tap(text(R.string.cancel))
        expect("Cancel keeps the page's widgets", a.nowCards().map { it.widgetId }.toSet() == setOf(first, second))
        expect("Cancel frees only the added one", !alive(added) && alive(first) && alive(second))

        // Undo after another edit keeps that edit.
        ui { a.editNowWidgets(second) }
        settle()
        val order = draft!!.order
        // Clicked, not touched: the undo bar is gone after 2.5 s, which a busy emulator's touches can outlast.
        click(find("Remove") { it.contentDescription == a.getString(R.string.remove) })
        click(find("+") { it.contentDescription == a.getString(R.string.now_widget_taller) })
        val taller = draft!!.cards.first { it.widgetId == first }.h
        val undo =
            all(a.root).firstOrNull { it is TextView && it.isShown && it.text.toString() == a.getString(R.string.undo) }
        expect("the undo bar leaves Done in reach", undo != null && box(undo).bottom <= box(text(R.string.done)).top)
        undo?.let(::click)
        expect(
            "Undo puts the widget back and keeps the later edit",
            draft!!.cards.any { it.widgetId == second } &&
                draft!!.cards.first { it.widgetId == first }.h == taller &&
                draft!!.order == order,
        )
        tap(find("Remove") { it.contentDescription == a.getString(R.string.remove) })
        tap(text(R.string.done))
        expect("Done frees the removed widget", !alive(second) && alive(first) && a.nowCards().size == 1)

        // Closed from outside (Home): a Cancel.
        val later = bind(info)
        ui {
            a.editNowWidgets(first)
            a.addToNowDraft(later)
        }
        settle()
        ui { a.closeOverlay(animate = false) }
        settle()
        expect("closing home's panel discards the draft", draft == null && !alive(later) && a.nowCards().size == 1)

        // A process that died with the draft stored, and no other app's screen to come back from.
        val lost = bind(info)
        ui {
            a.editNowWidgets(first)
            val raw = draft!!.with(lost).encode()
            a.closeOverlay(animate = false)
            a.store.edit { data.putString(NOW_WIDGET_DRAFT, raw) }
        }
        expect("a stored draft holds its IDs", lost in a.widgetFlow.heldWidgetIds())
        ui { a.dropStaleNowDraft() }
        expect("a stale draft is dropped", lost !in a.widgetFlow.heldWidgetIds() && a.nowCards().size == 1)

        // The last one gone: the editor says so, and Done leaves an empty page.
        ui { a.editNowWidgets(first) }
        settle()
        tap(find("Remove") { it.contentDescription == a.getString(R.string.remove) })
        expect("an empty editor says so", runCatching { text(R.string.now_widget_empty_edit) }.isSuccess)
        tap(text(R.string.done))
        expect("the last widget can go", a.nowCards().isEmpty() && !alive(first))
        expect(
            "no card ID is left in the order",
            "w" !in a.store.data.getString(NOW_ORDER, null).orEmpty().split(',').map { it.take(1) },
        )
        check(nowCardId(dev.vulcanlauncher.model.Item(0, 0, 0, widgetId = 7)) == "w7")
    }

    private fun expect(name: String, ok: () -> Boolean) = expect(name, ok(), { "" })
}
