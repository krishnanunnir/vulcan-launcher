package dev.vulcanlauncher

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.GridView
import android.widget.TextView
import dev.vulcanlauncher.home.closeOverlay
import dev.vulcanlauncher.home.showOverview
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.LOOKS
import dev.vulcanlauncher.model.PageLayout
import dev.vulcanlauncher.settings.addToGroup
import dev.vulcanlauncher.settings.saveGroups
import java.io.File

/**
 * Observation audit for open GitHub issues; only run on disposable emulators. Setup uses the app model. The rapid tab
 * test dispatches through the drawer directly to control animation timing. Any FAILING status (REPRODUCED, FAIL,
 * INCONCLUSIVE, CONTROL_FAILED, RESTORE ERROR) finishes the run with RESULT_CANCELED.
 */
class OpenIssueAuditCheck(private val t: Instrumentation, cases: String = "") {
    private val wanted = cases.split(',').filter(String::isNotBlank)
    private lateinit var a: MainActivity
    private lateinit var out: File
    private var settings: SettingsActivity? = null
    private val log = StringBuilder()

    private fun ui(f: () -> Unit) = t.runOnMainSync(f)

    private fun settle(ms: Long = 400) {
        t.waitForIdleSync()
        SystemClock.sleep(ms)
    }

    private var failures = 0

    private fun note(id: String, status: String, detail: String) {
        if (status in FAILING) failures++
        log.append("$id | $status | $detail\n")
        File(out, "results.txt").writeText(log.toString())
    }

    private fun dialogs(v: VulcanActivity = a) = showingDialogs(v)

    private fun bounds(v: View): Rect =
        Rect().also { r -> ui { require(v.getGlobalVisibleRect(r)) { "Not visible: ${v.contentDescription}" } } }

    private fun point(x: Int, y: Int) = Rect(x, y, x + 1, y + 1)

    private fun event(time: Long, action: Int, x: Float, y: Float) {
        val e =
            MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, x, y, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
        try {
            val accepted = t.uiAutomation.injectInputEvent(e, true)
            require(accepted || action == MotionEvent.ACTION_UP) { "Input rejected" }
        } finally {
            e.recycle()
        }
    }

    private fun tap(v: View) {
        // Dialog bounds are window-relative; injected input needs physical screen coordinates.
        val at = IntArray(2)
        ui { v.getLocationOnScreen(at) }
        val r = Rect(at[0], at[1], at[0] + v.width, at[1] + v.height)
        val time = SystemClock.uptimeMillis()
        event(time, MotionEvent.ACTION_DOWN, r.exactCenterX(), r.exactCenterY())
        event(time, MotionEvent.ACTION_UP, r.exactCenterX(), r.exactCenterY())
        settle()
    }

    private fun drag(from: Rect, to: Rect, hold: Long = 0, duringHold: () -> Unit = {}) {
        val time = SystemClock.uptimeMillis()
        event(time, MotionEvent.ACTION_DOWN, from.exactCenterX(), from.exactCenterY())
        try {
            SystemClock.sleep(hold)
            duringHold()
            for (i in 1..16) {
                val f = i / 16f
                event(
                    time,
                    MotionEvent.ACTION_MOVE,
                    from.exactCenterX() + (to.exactCenterX() - from.exactCenterX()) * f,
                    from.exactCenterY() + (to.exactCenterY() - from.exactCenterY()) * f,
                )
                SystemClock.sleep(25)
            }
        } finally {
            event(time, MotionEvent.ACTION_UP, to.exactCenterX(), to.exactCenterY())
        }
        settle()
    }

    private fun roots(): List<View> {
        val current = settings?.takeUnless { it.isFinishing } ?: a
        return listOf(current.window.decorView) + dialogs(current).map { it.window!!.decorView }
    }

    private fun shot(name: String) {
        t.uiAutomation.takeScreenshot()?.let { b ->
            File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            b.recycle()
        }
        val dump = StringBuilder()
        ui {
            roots()
                .flatMap(::all)
                .filter { it.isShown }
                .forEach { v ->
                    val r = Rect()
                    v.getGlobalVisibleRect(r)
                    dump.append(
                        "${v.javaClass.simpleName} $r alpha=${v.alpha} scale=${v.scaleX},${v.scaleY} desc=${v.contentDescription} text=${(v as? TextView)?.text}\n",
                    )
                }
        }
        File(out, "$name.txt").writeText(dump.toString())
    }

    private fun clean() {
        settings?.let { s ->
            ui {
                dialogs(s).forEach { it.dismiss() }
                s.finish()
            }
            settle()
        }
        settings = null
        ui {
            dialogs().forEach { it.dismiss() }
            a.homeMenus.closeMenu()
            a.closeOverlay()
            a.drawer.hide(false)
        }
        settle(100)
    }

    private fun setup(vararg prefs: Pair<String, String>) {
        clean()
        ui {
            t.targetContext.getSharedPreferences("looks", 0).edit().clear().commit()
            t.targetContext.getSharedPreferences("data", 0).edit().clear().commit()
            (mapOf(
                    "nowPage" to "off",
                    "searchBar" to "off",
                    "frequent" to "off",
                    "drawerStyle" to "grid",
                    "nightMode" to "off",
                ) + prefs)
                .forEach { (k, v) ->
                    require(LOOKS.first { it.key == k }.values.contains(v)) { "Invalid test setting $k=$v" }
                    a.looks[k] = v
                }
            a.editLayout(redraw = false) { PageLayout(listOf(Item(0, 0, 4, action = "drawer", label = "Audit")), 3, 0) }
            a.rebuild()
            a.workspace.snapTo(0, false)
        }
        settle()
    }

    private fun case(id: String, f: () -> Unit) {
        if (wanted.isNotEmpty() && id !in wanted) return
        try {
            f()
        } catch (e: Throwable) {
            note(id, "INCONCLUSIVE", e.stackTraceToString())
            runCatching { clean() }
        }
    }

    private fun text(root: View, value: String) =
        all(root).filterIsInstance<TextView>().first { it.text.toString() == value }

    private fun tabs() = field(a.drawer, "tabs") as ViewGroup

    private fun selected() = field(a.drawer, "tab").toString()

    private fun grid() = field(a.drawer, "grid") as GridView

    private fun seedTabs() {
        val keys = a.repo.apps.values.filter { !a.repo.spaces.isPrivate(it) }.map { it.key }
        require(keys.size >= 4)
        ui {
            a.saveGroups(
                listOf(Group("Zulu", GroupType.TAB, keys.take(4)), Group("Alpha", GroupType.TAB, keys.takeLast(4))),
            )
        }
        ui { a.drawer.show(false) }
        settle()
    }

    private fun swipeTabs(forward: Boolean) {
        val r = bounds(grid())
        val y = r.top + r.height() / 3
        drag(
            point(r.left + (r.width() * if (forward) .8f else .2f).toInt(), y),
            point(r.left + (r.width() * if (forward) .2f else .8f).toInt(), y),
        )
    }

    fun run() {
        t.targetContext.startActivity(
            Intent(t.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        repeat(100) { if (MainActivity.running?.get()?.hasWindowFocus() != true) SystemClock.sleep(100) }
        a = MainActivity.running?.get() ?: error("Launcher did not start")
        out = File(a.filesDir, "open-issue-audit").apply { mkdirs() }
        val original = auditBackup(a) { note("RESTORE", "INFO", it) }
        try {
            note(
                "ENV",
                "INFO",
                "API=${android.os.Build.VERSION.SDK_INT}; density=${a.dp}; size=${a.resources.displayMetrics.widthPixels}x${a.resources.displayMetrics.heightPixels}; fontScale=${a.resources.configuration.fontScale}; apps=${a.repo.apps.size}; longPressTimeout=${ViewConfiguration.getLongPressTimeout()}",
            )
            case("#34") {
                for ((name, prefs) in
                    listOf(
                        "no-search" to arrayOf("searchBar" to "off"),
                        "default-search" to arrayOf("searchBar" to "dockBelow"),
                        "no-dock" to arrayOf("dock" to "off"),
                        "system-theme" to arrayOf("accent" to "system", "searchBar" to "dockBelow"),
                    )) {
                    setup(*prefs)
                    val r = bounds(a.workspace)
                    val p = point(r.centerX(), r.top + r.height() / 3)
                    drag(p, p, ViewConfiguration.getLongPressTimeout() + 250L)
                    val menu = a.homeMenus.menu?.view ?: error("Hold did not open menu")
                    val row = (menu as ViewGroup).getChildAt(0)
                    val card = bounds(a.pages[a.workspace.current])
                    val buttons = bounds(row)
                    val gap = buttons.top - card.bottom
                    note(
                        "#34/$name",
                        if (gap < 0) "REPRODUCED" else "NO_OVERLAP",
                        "card=$card; buttons=$buttons; gapPx=$gap; gapDp=${gap/a.dp}; workspaceScale=${a.workspace.scaleX}",
                    )
                    shot("34-$name")
                }
            }
            case("#36") {
                for (style in listOf("grid", "housing", "glass", "list")) {
                    setup("drawerStyle" to style, "infiniteScroll" to "on")
                    seedTabs()
                    tap(text(tabs(), "Zulu"))
                    swipeTabs(true)
                    note(
                        "#36/$style/control",
                        if (selected() == "Alpha") "EXPECTED" else "CONTROL_FAILED",
                        "Zulu -> ${selected()}",
                    )
                    if (selected() != "Alpha") continue
                    shot("36-$style-last-before")
                    swipeTabs(true)
                    note(
                        "#36/$style/last",
                        if (selected() == "") "PASS" else "FAIL",
                        "forward boundary swipe: selected=${selected()}; expected All apps",
                    )
                    shot("36-$style-last-after")
                    tap(text(tabs(), a.getString(R.string.tab_all)))
                    swipeTabs(false)
                    note(
                        "#36/$style/first",
                        if (selected() == "Alpha") "PASS" else "FAIL",
                        "backward boundary swipe: selected=${selected()}; expected Alpha",
                    )
                    shot("36-$style-first-after")
                }
            }
            case("forum-tabs") {
                setup()
                val apps = a.repo.apps.values.filterNot(a.repo.spaces::isPrivate).take(12).map { it.key }
                ui {
                    a.saveGroups((1..9).map { Group("Drawer regression tab $it", GroupType.TAB, apps.drop(it - 1)) })
                    a.drawer.show(false)
                }
                settle()
                val keys = (field(a.drawer, "tabKeys") as List<*>).map { it.toString() }
                val n = keys.size
                val g = bounds(grid())
                val origin = IntArray(2).also { o -> ui { a.drawer.root.getLocationOnScreen(o) } }
                val y = g.top - origin[1] + g.height() * .35f
                fun at() = keys.indexOf(selected())
                fun send(down: Long, elapsed: Long, action: Int, x: Float, y: Float) {
                    val e = MotionEvent.obtain(down, down + elapsed, action, x, y, 0)
                    try {
                        a.drawer.root.dispatchTouchEvent(e)
                    } finally {
                        e.recycle()
                    }
                }
                /**
                 * [count] 55 ms swipes, each 90 ms after the last, so every down arrives before the previous animator's
                 * first frame.
                 */
                fun burst(count: Int, forward: Boolean) {
                    val from = g.left - origin[0] + g.width() * (if (forward) .8f else .2f)
                    val way = if (forward) -1 else 1
                    val start = SystemClock.uptimeMillis() - count * 90L
                    repeat(count) { i ->
                        val down = start + i * 90
                        send(down, 0, MotionEvent.ACTION_DOWN, from, y)
                        send(down, 20, MotionEvent.ACTION_MOVE, from + way * g.width() * .2f, y)
                        send(down, 40, MotionEvent.ACTION_MOVE, from + way * g.width() * .4f, y)
                        send(down, 55, MotionEvent.ACTION_UP, from + way * g.width() * .6f, y)
                    }
                }
                fun stuck(): String? {
                    var s: String? = null
                    ui {
                        if (
                            grid().translationX != 0f ||
                                (field(a.drawer, "peek") as View).visibility == View.VISIBLE ||
                                field(a.drawer, "tabAnim") != null
                        )
                            s = "grid=${grid().translationX}"
                    }
                    return s
                }
                fun expect(id: String, want: Int, what: String) {
                    val bad = stuck()
                    note(
                        "forum-tabs/$id",
                        if (at() == want && bad == null) "PASS" else "FAIL",
                        "$what: at ${at()}, expected $want of $n${bad?.let { ", stuck $it" } ?: ""}",
                    )
                }
                var rows = 0
                ui {
                    val t = tabs()
                    rows = (0 until t.childCount).map { t.getChildAt(it).top }.distinct().size
                }
                note("forum-tabs/wrap", if (rows > 1) "PASS" else "FAIL", "rows=$rows for $n tabs")

                ui { burst(5, true) }
                settle()
                expect("burst-forward", 5 % n, "five rapid swipes forward")
                ui { burst(5, false) }
                settle()
                expect("burst-back", 0, "five rapid swipes back")
                ui { burst(n + 2, true) }
                settle()
                expect("burst-wrap", 2 % n, "${n + 2} rapid swipes forward, round the end")
                repeat(3) {
                    ui { burst(1, true) }
                    settle()
                }
                expect("spaced", 5 % n, "three swipes, each left to settle")

                // Real input, through the framework and with frames drawn between the swipes.
                val sy = g.top + g.height() * .35f
                fun real(count: Int) {
                    repeat(count) {
                        val down = SystemClock.uptimeMillis()
                        event(down, MotionEvent.ACTION_DOWN, g.left + g.width() * .8f, sy)
                        for (f in listOf(.2f, .4f)) {
                            SystemClock.sleep(18)
                            event(down, MotionEvent.ACTION_MOVE, g.left + g.width() * (.8f - f), sy)
                        }
                        SystemClock.sleep(18)
                        event(down, MotionEvent.ACTION_UP, g.left + g.width() * .2f, sy)
                        SystemClock.sleep(30)
                    }
                    settle()
                }
                val before = at()
                real(5)
                expect("injected-burst", (before + 5) % n, "five injected 55 ms swipes, 30 ms apart")

                val slow = at()
                drag(
                    point((g.left + g.width() * .75f).toInt(), (g.top + g.height() * .35f).toInt()),
                    point((g.left + g.width() * .25f).toInt(), (g.top + g.height() * .35f).toInt()),
                )
                expect("slow-half", (slow + 1) % n, "slow drag half the width")
                val short = at()
                drag(
                    point((g.left + g.width() * .6f).toInt(), (g.top + g.height() * .35f).toInt()),
                    point((g.left + g.width() * .4f).toInt(), (g.top + g.height() * .35f).toInt()),
                )
                expect("slow-short", short, "slow drag a fifth of the width")

                // A tap on a chip while a swipe is still settling: the tapped tab wins.
                var target = -1
                ui {
                    val t = tabs()
                    val now = at()
                    target =
                        (0 until n).firstOrNull { i ->
                            i != now &&
                                i != (now + 1) % n &&
                                Rect().let { r ->
                                    t.getChildAt(i).getGlobalVisibleRect(r) && r.height() == t.getChildAt(i).height
                                }
                        } ?: -1
                    if (target >= 0) {
                        burst(1, true)
                        val chip = t.getChildAt(target)
                        val c = IntArray(2).also(chip::getLocationOnScreen)
                        val cx = c[0] - origin[0] + chip.width / 2f
                        val cy = c[1] - origin[1] + chip.height / 2f
                        val down = SystemClock.uptimeMillis()
                        send(down, 0, MotionEvent.ACTION_DOWN, cx, cy)
                        send(down, 30, MotionEvent.ACTION_UP, cx, cy)
                    }
                }
                settle()
                if (target < 0) note("forum-tabs/tap-during-settle", "INCONCLUSIVE", "no fully visible chip to tap")
                else expect("tap-during-settle", target, "chip $target tapped while a swipe settled")

                // Chips keep their width selected or not, so the rows don't rewrap on a switch.
                fun widths(): List<Int> {
                    var w = listOf<Int>()
                    ui {
                        val t = tabs()
                        w = (0 until t.childCount).map { t.getChildAt(it).width }
                    }
                    return w
                }
                val w1 = widths()
                ui { burst(1, true) }
                settle()
                val w2 = widths()
                note("forum-tabs/stable-width", if (w1 == w2) "PASS" else "FAIL", "before $w1 after $w2")
                shot("forum-tabs-end")
            }
            case("#37") {
                for (style in
                    listOf("grid", "housing", "glass", "list", "pages", "grid-dark-bottom", "grid-no-selector")) {
                    val bottom = style.startsWith("grid-")
                    setup(
                        "drawerStyle" to if (bottom) "grid" else style,
                        "fillFromBottom" to if (bottom) "on" else "off",
                        "accent" to if (bottom) "system" else "appliance",
                        "nightMode" to if (bottom) "on" else "off",
                    )
                    if (bottom) {
                        val keys = a.repo.apps.values.filter { !a.repo.spaces.isPrivate(it) }.take(2).map { it.key }
                        ui {
                            a.saveGroups(listOf(Group("Pair", GroupType.TAB, keys)))
                            a.drawer.show(false)
                        }
                        settle()
                        tap(text(tabs(), "Pair"))
                    } else {
                        ui { a.drawer.show(false) }
                        settle()
                    }
                    if (style == "grid-no-selector")
                        ui {
                            grid().selector =
                                android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                        }
                    val drawerRoot = a.drawer.root
                    val icon =
                        all(drawerRoot).filterIsInstance<IconView>().first { it.isShown && bounds(it).height() > 0 }
                    val r = bounds(icon.image)
                    shot("37-$style-before")
                    val time = SystemClock.uptimeMillis()
                    event(time, MotionEvent.ACTION_DOWN, r.exactCenterX(), r.exactCenterY())
                    try {
                        SystemClock.sleep(150)
                        shot("37-$style-press-150ms")
                        note(
                            "#37/$style/press",
                            "OBSERVED",
                            "elapsedMs=${SystemClock.uptimeMillis()-time}; selector=${grid().selector?.javaClass?.name}",
                        )
                        SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 150L)
                        shot("37-$style-held")
                        for (i in 1..5) {
                            event(
                                time,
                                MotionEvent.ACTION_MOVE,
                                r.exactCenterX() + i * 30 * a.dp,
                                r.exactCenterY() + i * 14 * a.dp,
                            )
                            SystemClock.sleep(35)
                            shot("37-$style-move-$i")
                        }
                        note(
                            "#37/$style",
                            "VISUAL_REVIEW_REQUIRED",
                            "icon=${icon.contentDescription}; bounds=$r; dragSource=${a.drag.dragSource?.javaClass?.simpleName}; dragMoved=${a.drag.dragMoved}; held and five movement frames saved",
                        )
                    } finally {
                        // Cancel the framework drag with Back before releasing, avoiding an accidental drop on home.
                        t.uiAutomation.injectInputEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK), true)
                        t.uiAutomation.injectInputEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK), true)
                        event(time, MotionEvent.ACTION_UP, r.exactCenterX() + 150 * a.dp, r.exactCenterY() + 70 * a.dp)
                    }
                    settle()
                }
            }
            case("#37-control") {
                for (transparent in listOf(false, true)) {
                    setup("drawerStyle" to "grid", "nightMode" to "on", "accent" to "system", "fillFromBottom" to "on")
                    val keys = a.repo.apps.values.filter { !a.repo.spaces.isPrivate(it) }.take(2).map { it.key }
                    ui {
                        a.saveGroups(listOf(Group("Pair", GroupType.TAB, keys)))
                        a.drawer.show(false)
                    }
                    settle()
                    tap(text(tabs(), "Pair"))
                    if (transparent)
                        ui {
                            grid().selector =
                                android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                        }
                    val icon = all(a.drawer.root).filterIsInstance<IconView>().first { it.isShown }
                    val r = bounds(icon.image)
                    val time = SystemClock.uptimeMillis()
                    val name = if (transparent) "transparent" else "stock"
                    event(time, MotionEvent.ACTION_DOWN, r.exactCenterX(), r.exactCenterY())
                    try {
                        for (at in listOf(250L, 500L, 750L)) {
                            SystemClock.sleep(maxOf(0L, time + at - SystemClock.uptimeMillis()))
                            shot("37-control-$name-$at")
                            note(
                                "#37-control/$name",
                                "VISUAL_REVIEW_REQUIRED",
                                "requestedAtMs=$at; capturedByMs=${SystemClock.uptimeMillis()-time}; selector=${grid().selector?.javaClass?.name}; paletteDark=${a.m3.dark}",
                            )
                        }
                    } finally {
                        t.uiAutomation.injectInputEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK), true)
                        t.uiAutomation.injectInputEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK), true)
                        event(time, MotionEvent.ACTION_UP, r.exactCenterX(), r.exactCenterY())
                    }
                    settle()
                }
            }
            case("#39") {
                setup()
                ui { a.showOverview() }
                settle(700)
                val panel = a.overlay?.view ?: error("No page editor")
                val title = text(panel, a.getString(R.string.pages))
                val tile = all(panel).first { it.contentDescription == a.getString(R.string.page_n, 1) }
                val r = bounds(tile)
                drag(r, r, ViewConfiguration.getLongPressTimeout() + 200L) {
                    val remove = text(panel, a.getString(R.string.page_remove))
                    val tr = bounds(title)
                    val rr = bounds(remove)
                    note(
                        "#39",
                        "MEASURED",
                        "title=$tr; remove=$rr; gapPx=${rr.top-tr.bottom}; gapDp=${(rr.top-tr.bottom)/a.dp}; targetHeightDp=${rr.height()/a.dp}",
                    )
                    shot("39-remove-page-held")
                }
                shot("39-page-editor-after-release")
            }
            case("#38") {
                setup()
                val key = a.repo.apps.values.first { !a.repo.spaces.isPrivate(it) }.key
                ui {
                    a.saveGroups(listOf(Group("Audit folder", GroupType.FOLDER, listOf(key))))
                    a.addToGroup(key)
                }
                settle()
                shot("38-folder-picker")
                note(
                    "#38",
                    "DESIGN_ONLY",
                    "Folder picker displayed; issue requests icons and visual polish, with no broken add-to-group operation reported",
                )
            }
        } finally {
            runCatching {
                clean()
                ui {
                    a.store.import(original, a.repo::mainActivity)
                    a.editLayout(redraw = false) { a.store.load(a.sub) }
                    a.rebuild()
                }
            }
                .onSuccess {
                    dropAuditBackup(a)
                    note("RESTORE", "OK", "Original exported configuration restored")
                }
                .onFailure { note("RESTORE", "ERROR", it.stackTraceToString()) }
        }
        log.append(if (failures == 0) "NO ISSUE REPRODUCED\n" else "$failures FAILED\n")
        t.finish(
            if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", log.toString()) },
        )
    }
}
