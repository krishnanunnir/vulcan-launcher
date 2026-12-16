package dev.vulcanlauncher

import android.app.Activity
import android.app.Instrumentation
import android.appwidget.AppWidgetHostView
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.widget.TextView
import dev.vulcanlauncher.home.CellLayout
import dev.vulcanlauncher.home.ResizeFrame
import dev.vulcanlauncher.home.searchBarMenu
import dev.vulcanlauncher.home.showResize
import dev.vulcanlauncher.model.DOCK
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.PageLayout
import dev.vulcanlauncher.model.withWidgets
import kotlin.math.abs

/**
 * The 0.36 review findings (#221): a restore keeps this phone's language and search widget, dock widgets keep their
 * size when they leave the dock, the landscape dock's resize frame follows the widget, a removed search widget's
 * provider restores Vulcan's bar, the layout lock covers "Restore Vulcan search", and the pin dialog takes the app
 * language. Run: adb shell am instrument -w -e check review dev.vulcanlauncher.test/dev.vulcanlauncher.DeviceCheck
 * Disposable emulator only: it binds widgets, replaces home, rotates, and uninstalls Gmail for user 0 (and puts it
 * back).
 */
class ReviewCheck(private val test: Instrumentation) {
    private lateinit var a: MainActivity
    private val log = StringBuilder()
    private var failures = 0

    private fun ui(block: () -> Unit) = test.runOnMainSync(block)

    private fun settle(ms: Long = 800) {
        test.waitForIdleSync()
        SystemClock.sleep(ms)
    }

    private fun expect(name: String, ok: Boolean) {
        log.append("${if (ok) "PASS" else "FAIL"} $name\n")
        if (!ok) failures++
    }

    private fun shell(cmd: String) =
        test.uiAutomation.executeShellCommand(cmd).let { fd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes().decodeToString() }
        }

    /** The live launcher once it has focus, after a recreate or a rotation. */
    private fun current(not: MainActivity? = null): MainActivity {
        repeat(100) {
            var ok = false
            ui {
                ok =
                    MainActivity.running?.get()?.let {
                        it !== not && !it.isDestroyed && (it.hasWindowFocus() || showingDialogs(it).isNotEmpty())
                    } == true
            }
            if (ok) return MainActivity.running!!.get()!!.also { settle() }
            SystemClock.sleep(100)
        }
        error("Launcher didn't come back")
    }

    private fun widget(pkg: String): Int {
        val info = a.awm.installedProviders.first { it.provider.packageName == pkg }
        val id = a.host.allocateAppWidgetId()
        check(a.awm.bindAppWidgetIdIfAllowed(id, info.provider)) { "bind $pkg (appwidget grantbind)" }
        return id
    }

    private fun home(vararg items: Item) {
        ui {
            a.overlays.closeAll()
            a.editLayout(redraw = false) { PageLayout(items.toList(), 1, 0) }
            a.rebuild()
        }
        settle()
    }

    private val data
        get() = a.getSharedPreferences("data", Context.MODE_PRIVATE)

    /** A full restore (and a reset) keeps this phone's own language and search widget; neither is in a backup. */
    private fun restoreKeepsDeviceState() {
        if (Build.VERSION.SDK_INT < 33) L10n.setLanguage(a, "de")
        val sid = widget("com.android.chrome")
        ui { a.widgetFlow.setSearchBarWidget(sid) }
        a = current()
        val json = a.store.export(a.repo.apps.values.toList())
        a.store.import(json, a.repo::mainActivity)
        ui { a.recreate() }
        a = current(a)
        if (Build.VERSION.SDK_INT < 33)
            expect(
                "restore keeps the language (${data.getString(L10n.PREF_LANGUAGE, null)})",
                data.getString(L10n.PREF_LANGUAGE, null) == "de",
            )
        expect(
            "restore keeps the search widget (${a.widgetFlow.searchBarWidgetId})",
            a.widgetFlow.searchBarWidgetId == sid && a.awm.getAppWidgetInfo(sid) != null,
        )
        if (Build.VERSION.SDK_INT < 33) {
            a.store.reset()
            expect("reset keeps the language", data.getString(L10n.PREF_LANGUAGE, null) == "de")
            a.store.import(json, a.repo::mainActivity)
            ui { a.recreate() }
            a = current(a)
            L10n.setLanguage(a, null)
        }
        ui {
            a.widgetFlow.setSearchBarWidget(-1)
            a.recreate()
        }
        a = current(a)
    }

    /** Dock widgets are counted in whole dock columns, home in sub-cells: leaving the dock converts. */
    private fun dockWidgetsKeepTheirSize() {
        var old = a
        ui {
            a.looks["subgrid"] = "on"
            a.recreate()
        }
        a = current(old)
        val sub = a.sub
        expect("subgrid on ($sub)", sub == 2)
        val ids = listOf(widget("com.google.android.deskclock"), widget("com.google.android.deskclock"))
        home(Item(DOCK, 0, 0, 2, 1, widgetId = ids[0]).withWidgets(ids)!!)
        val stack = a.items.first { it.isWidget }
        val shown = a.widgetFlow.shownWidget(stack)
        ui { a.widgetFlow.unstack(stack) }
        settle()
        val out = a.items.firstOrNull { it.widgetId == shown && it.page >= 0 }
        expect(
            "unstacked dock widget is ${2 * sub}×$sub on home (${out?.w}×${out?.h})",
            out?.w == 2 * sub && out.h == sub,
        )
        // Undo after its dock cells were taken: it comes back on home at its home size.
        val left = a.items.first { it.isWidget && it.page == DOCK }
        ui {
            a.looks["undoBar"] = "on"
            a.removeItem(left)
            a.editItems { it += Item(DOCK, 0, 0, action = "drawer", label = "Drawer") }
        }
        settle(300)
        val undo = all(a.root).filterIsInstance<TextView>().first { it.text == a.getString(R.string.undo) }
        ui { undo.performClick() }
        settle()
        val back = a.items.firstOrNull { it.widgetId == left.widgetId }
        expect(
            "undone dock widget is ${2 * sub}×$sub on home (${back?.page} ${back?.w}×${back?.h})",
            back?.page == 0 && back.w == 2 * sub && back.h == sub,
        )
        old = a
        ui {
            a.looks["subgrid"] = "off"
            a.recreate()
        }
        a = current(old)
    }

    /** The landscape dock runs top to bottom: the frame sits on the widget and its end handle grows it. */
    private fun landscapeDockResize() {
        val orientation = a.looks.str("orientation")
        var old = a
        ui {
            a.looks["orientation"] = "landscape"
            a.applyOrientation()
        }
        try {
            settle(1500)
            a = current(old)
            landscapeResize()
        } finally {
            ui { a.overlays.closeAll() }
            old = a
            ui {
                a.looks["orientation"] = orientation
                a.applyOrientation()
            }
            settle(1500)
            a = current(old)
        }
    }

    private fun landscapeResize() {
        val id = widget("com.google.android.deskclock")
        home(Item(DOCK, 0, 0, 2, 1, widgetId = id))
        val item = a.items.first { it.isWidget }
        val v = a.views.getValue(item)
        val cell = v.parent as CellLayout
        expect("dock is transposed in landscape", cell.transposed)
        ui { a.showResize(cell, item, v, 1, 1) }
        settle()
        val frame = a.overlay?.view as ResizeFrame
        val rc = frame.javaClass.getDeclaredMethod("rect").apply { isAccessible = true }.invoke(frame) as RectF
        val fl = IntArray(2).also { frame.getLocationInWindow(it) }
        val vl = IntArray(2).also { v.getLocationInWindow(it) }
        val want = Rect(vl[0] - fl[0], vl[1] - fl[1], vl[0] - fl[0] + v.width, vl[1] - fl[1] + v.height)
        fun near(x: Float, y: Int) = abs(x - y) <= 2
        expect(
            "resize frame on the widget ($rc vs $want)",
            near(rc.left, want.left) &&
                near(rc.top, want.top) &&
                near(rc.right, want.right) &&
                near(rc.bottom, want.bottom),
        )
        // Drag the end handle (bottom centre of the widget) one dock cell down.
        val down = SystemClock.uptimeMillis()
        fun touch(action: Int, y: Float) = ui {
            MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, want.exactCenterX(), y, 0).also {
                frame.dispatchTouchEvent(it)
                it.recycle()
            }
        }
        touch(MotionEvent.ACTION_DOWN, want.bottom.toFloat())
        touch(MotionEvent.ACTION_MOVE, want.bottom + cell.cellW.toFloat())
        touch(MotionEvent.ACTION_UP, want.bottom + cell.cellW.toFloat())
        expect("end handle grows it to 3 (${frame.result().w})", frame.result().w == 3)
    }

    /** Its provider uninstalled while home runs: the search bar goes back to Vulcan's. */
    private fun removedProviderRestoresBar() {
        val sid = widget("com.google.android.gm")
        ui {
            // A setup with the bar off has nowhere to hold the widget.
            a.looks["searchBar"] = "dockAbove"
            a.widgetFlow.setSearchBarWidget(sid)
        }
        a = current()
        expect("search widget shown", all(a.root).any { it is AppWidgetHostView && it.appWidgetId == sid })
        // Android 17+ refuses non-root `pm uninstall --user 0` on system apps; fall back to disabling the provider.
        val uninstallOut = shell("pm uninstall --user 0 com.google.android.gm").trim()
        val uninstalled = "Success" in uninstallOut
        val disableOut = if (!uninstalled) shell("pm disable-user --user 0 com.google.android.gm").trim() else ""
        try {
            var cleared = false
            repeat(32) {
                var id = -1
                ui { id = MainActivity.running?.get()?.widgetFlow?.searchBarWidgetId ?: -1 }
                if (id <= 0) {
                    cleared = true
                    return@repeat
                }
                SystemClock.sleep(250)
            }
            settle(500)
            a = current()
            expect(
                "no dead search widget (${a.widgetFlow.searchBarWidgetId}; out=$uninstallOut/$disableOut)",
                cleared &&
                    a.widgetFlow.searchBarWidgetId <= 0 &&
                    all(a.root).none { it is AppWidgetHostView && it.appWidgetId == sid },
            )
        } finally {
            if (uninstalled) shell("cmd package install-existing --user 0 com.google.android.gm")
            else shell("pm enable --user 0 com.google.android.gm")
        }
        ui { a.widgetFlow.setSearchBarWidget(-1) }
        a = current()
    }

    /** Locked, "Restore Vulcan search" leaves the widget, as "Replace with widget" does. */
    private fun lockCoversRestore() {
        val sid = widget("com.android.chrome")
        ui { a.widgetFlow.setSearchBarWidget(sid) }
        a = current()
        ui {
            a.looks["lockLayout"] = "on"
            a.searchBarMenu()
        }
        settle()
        ui {
            val lv = showingDialogs(a).last().listView
            lv.performItemClick(lv.getChildAt(1), 1, 1)
        }
        settle()
        expect(
            "locked restore keeps the widget (${a.widgetFlow.searchBarWidgetId})",
            a.widgetFlow.searchBarWidgetId == sid,
        )
        ui { a.looks["lockLayout"] = "off" }
        ui { a.widgetFlow.setSearchBarWidget(-1) }
        a = current()
    }

    /** The pin dialog speaks the language chosen in Vulcan (Android 12 and older keep it in data). */
    private fun pinDialogLanguage() {
        if (Build.VERSION.SDK_INT >= 33) return
        L10n.setLanguage(a, "de")
        ui { a.recreate() }
        a = current(a)
        val german = a.getString(R.string.undo)
        val monitor = test.addMonitor(PinActivity::class.java.name, null, false)
        val sm = a.getSystemService(ShortcutManager::class.java)
        val info =
            ShortcutInfo.Builder(a, "review-pin")
                .setShortLabel("Pin")
                .setIntent(Intent(a, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
                .build()
        sm.requestPinShortcut(info, null)
        val pin = test.waitForMonitorWithTimeout(monitor, 5000)
        expect("pin dialog opened", pin != null)
        if (pin != null) {
            expect(
                "pin dialog in the app language (${pin.getString(R.string.undo)} vs $german)",
                pin.getString(R.string.undo) == german,
            )
            ui { pin.finish() }
        }
        test.removeMonitor(monitor)
        L10n.setLanguage(a, null)
        ui { a.recreate() }
        a = current(a)
    }

    fun run(): Pair<Int, Bundle> {
        shell("appwidget grantbind --package ${test.targetContext.packageName} --user 0")
        test.targetContext.startActivity(
            Intent(test.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        a = current()
        val original = auditBackup(a) { log.append("$it\n") }
        val cases =
            listOf(
                ::restoreKeepsDeviceState,
                ::dockWidgetsKeepTheirSize,
                ::landscapeDockResize,
                ::removedProviderRestoresBar,
                ::lockCoversRestore,
                ::pinDialogLanguage,
            )
        for (case in cases) try {
            case()
        } catch (e: Throwable) {
            failures++
            log.append("ERROR ${case.name}: ${e.stackTraceToString().take(1500)}\n")
            runCatching { a = current() }
        }
        runCatching {
            L10n.setLanguage(a, null)
            ui { a.widgetFlow.setSearchBarWidget(-1) }
            a = current()
            a.store.import(original, a.repo::mainActivity)
            dropAuditBackup(a)
            ui { a.recreate() }
        }
            .onFailure { log.append("RESTORE FAILED ${it.message}\n") }
        log.append(if (failures == 0) "REVIEW PASSED\n" else "$failures FAILED\n")
        return (if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED) to
            Bundle().apply { putString("stream", log.toString()) }
    }
}
