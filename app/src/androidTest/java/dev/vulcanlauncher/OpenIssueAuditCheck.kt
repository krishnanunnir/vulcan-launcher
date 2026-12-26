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
import dev.vulcanlauncher.home.NowPanel
import dev.vulcanlauncher.home.closeOverlay
import dev.vulcanlauncher.home.pullNow
import dev.vulcanlauncher.home.showNow
import dev.vulcanlauncher.home.showOverview
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.icons.iconPacks
import dev.vulcanlauncher.icons.loadIconPack
import dev.vulcanlauncher.model.BADGES
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.LOOKS
import dev.vulcanlauncher.model.PageLayout
import dev.vulcanlauncher.model.groups
import dev.vulcanlauncher.settings.ICON_PACK_PAGE
import dev.vulcanlauncher.settings.addToGroup
import dev.vulcanlauncher.settings.saveGroups
import dev.vulcanlauncher.settings.sortDrawerFolder
import dev.vulcanlauncher.ui.viewBlur
import dev.vulcanlauncher.ui.windowBlur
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
            case("#299") {
                setup("nowPage" to "on")
                var panel: NowPanel? = null
                var width = 0
                ui {
                    a.showNow(slide = false)
                    panel = a.overlay?.view as? NowPanel
                    width = a.root.width
                    panel?.progress = 0.8f
                    panel?.settle(open = false)
                }
                SystemClock.sleep(50)
                ui { a.pullNow(width * 0.45f, 0f, end = false) }
                SystemClock.sleep(450)
                var stillOpen = false
                var finalProgress = -1f
                var closing = false
                ui {
                    stillOpen = a.overlay?.view === panel
                    finalProgress = panel?.progress ?: -1f
                    closing = panel?.isClosing == true
                }
                val ok = stillOpen && !closing && finalProgress > 0.35f
                note(
                    "#299",
                    if (ok) "NOT_REPRODUCED" else "REPRODUCED",
                    "stillOpen=$stillOpen closing=$closing finalProgress=$finalProgress",
                )
            }
            case("#267") {
                val apps = a.repo.apps.values.filter { !a.repo.spaces.isPrivate(it) }.take(6)
                for (mode in listOf("clock", "date")) {
                    setup("cols" to "4", "rows" to "5", "glanceStyle" to mode)
                    ui {
                        val clock = Item(0, 0, 0, 2, 1, action = "clock")
                        val icons =
                            listOf(
                                Item(0, 2, 0, 1, 1, apps[0].pkg, apps[0].cls, user = apps[0].serial),
                                Item(0, 3, 0, 1, 1, apps[1].pkg, apps[1].cls, user = apps[1].serial),
                                Item(0, 0, 1, 1, 1, apps[2].pkg, apps[2].cls, user = apps[2].serial),
                                Item(0, 1, 1, 1, 1, apps[3].pkg, apps[3].cls, user = apps[3].serial),
                            )
                        a.editLayout { PageLayout(listOf(clock) + icons, 1, 0) }
                    }
                    settle(500)
                    shot("267-$mode")
                    var detail = ""
                    var clipped = false
                    ui {
                        val cell = a.pages.first()
                        val clockView = (0 until cell.childCount).map { cell.getChildAt(it) }.first { it !is IconView }
                        val iconView =
                            (0 until cell.childCount).map { cell.getChildAt(it) }.first { it is IconView } as IconView
                        val cr = Rect().also { clockView.getGlobalVisibleRect(it) }
                        val ir = Rect().also { iconView.getGlobalVisibleRect(it) }
                        val iImg = Rect().also { iconView.image.getGlobalVisibleRect(it) }
                        val tvs = all(clockView).filterIsInstance<TextView>()
                        val tvInfo =
                            tvs.joinToString("; ") { tv ->
                                val tr = Rect().also { tv.getGlobalVisibleRect(it) }
                                val lay = tv.layout
                                val lines = tv.lineCount
                                val ell =
                                    if (lay != null && lines > 0) (0 until lines).sumOf { lay.getEllipsisCount(it) }
                                    else -1
                                val drawnEnd = if (lay != null && lines > 0) lay.getLineEnd(lines - 1) else -1
                                val len = tv.text?.length ?: 0
                                val visH = tr.height()
                                val layH = lay?.height ?: 0
                                if (
                                    tv.visibility == View.VISIBLE &&
                                        tv.tag != "status" &&
                                        (ell > 0 || (drawnEnd in 0 until len) || layH > visH + 2)
                                ) {
                                    clipped = true
                                }
                                "'${tv.text}' vis=${tv.visibility} rect=$tr lines=$lines ell=$ell drawn=$drawnEnd/$len layH=$layH visH=$visH"
                            }
                        detail = "clockRect=$cr iconRect=$ir iconImgRect=$iImg children=[$tvInfo]"
                    }
                    note("#267/$mode", if (clipped) "REPRODUCED" else "MEASURED", detail)
                }
                // Also test date-only on a cramped 5x7 grid where 2x1 cells are short and narrow.
                setup("cols" to "5", "rows" to "7", "glanceStyle" to "date")
                ui {
                    val clock = Item(0, 0, 0, 2, 1, action = "clock")
                    val icons =
                        listOf(
                            Item(0, 2, 0, 1, 1, apps[0].pkg, apps[0].cls, user = apps[0].serial),
                            Item(0, 3, 0, 1, 1, apps[1].pkg, apps[1].cls, user = apps[1].serial),
                        )
                    a.editLayout { PageLayout(listOf(clock) + icons, 1, 0) }
                }
                settle(500)
                shot("267-date-cramped")
                var crampedDetail = ""
                var crampedClipped = false
                ui {
                    val cell = a.pages.first()
                    val clockView = (0 until cell.childCount).map { cell.getChildAt(it) }.first { it !is IconView }
                    val tvs = all(clockView).filterIsInstance<TextView>()
                    crampedDetail =
                        tvs.joinToString("; ") { tv ->
                            val tr = Rect().also { tv.getGlobalVisibleRect(it) }
                            val lay = tv.layout
                            val lines = tv.lineCount
                            val ell =
                                if (lay != null && lines > 0) (0 until lines).sumOf { lay.getEllipsisCount(it) } else -1
                            val drawnEnd = if (lay != null && lines > 0) lay.getLineEnd(lines - 1) else -1
                            val len = tv.text?.length ?: 0
                            val layH = lay?.height ?: 0
                            if (
                                tv.visibility == View.VISIBLE &&
                                    tv.tag != "status" &&
                                    (ell > 0 || (drawnEnd in 0 until len) || layH > tr.height() + 2)
                            ) {
                                crampedClipped = true
                            }
                            "'${tv.text}' sp=${tv.textSize / a.resources.displayMetrics.scaledDensity} lines=$lines ell=$ell drawn=$drawnEnd/$len layH=$layH visH=${tr.height()}"
                        }
                }
                note("#267/date-cramped", if (crampedClipped) "REPRODUCED" else "MEASURED", crampedDetail)
            }
            case("#282") {
                setup("drawerStyle" to "grid", "drawerLabelColor" to "#E53935")
                ui { a.drawer.show(false) }
                settle(500)
                shot("282-drawer-label-color")
                var matchedColor = false
                ui {
                    val firstLabel =
                        all(grid()).filterIsInstance<IconView>().firstOrNull()?.let { iv ->
                            all(iv).filterIsInstance<TextView>().firstOrNull()
                        }
                    matchedColor = firstLabel?.currentTextColor == android.graphics.Color.parseColor("#E53935")
                }
                note("#282", if (matchedColor) "NOT_REPRODUCED" else "REPRODUCED", "matchedRedLabel=$matchedColor")
            }
            case("#320") {
                val sysRes = android.content.res.Resources.getSystem()
                val bgId = sysRes.getIdentifier("ic_corp_badge_color", "drawable", "android")
                val fgId = sysRes.getIdentifier("ic_corp_badge_case", "drawable", "android")
                val n = 128
                val rawBmp = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(rawBmp)
                if (bgId != 0) {
                    sysRes.getDrawable(bgId, null)?.apply {
                        setBounds(0, 0, n, n)
                        draw(c)
                    }
                }
                if (fgId != 0) {
                    sysRes.getDrawable(fgId, null)?.apply {
                        setBounds(0, 0, n, n)
                        draw(c)
                    }
                }
                val rawPx = IntArray(n * n).also { rawBmp.getPixels(it, 0, n, 0, 0, n, n) }
                val rawFit = dev.vulcanlauncher.icons.computeProfileBadgeFit(rawPx, n)
                val normalized =
                    dev.vulcanlauncher.icons.normalizeProfileBadge(
                        a.resources,
                        android.graphics.drawable.BitmapDrawable(a.resources, rawBmp),
                    )
                val outBmp = (normalized as? android.graphics.drawable.BitmapDrawable)?.bitmap
                val outFit = outBmp?.let { b ->
                    val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
                    dev.vulcanlauncher.icons.computeProfileBadgeFit(px, b.width)
                }
                // Save visual before/after composite on both green and white circular icons.
                val preview = android.graphics.Bitmap.createBitmap(440, 440, android.graphics.Bitmap.Config.ARGB_8888)
                val pc = android.graphics.Canvas(preview)
                pc.drawColor(0xFF14181F.toInt())
                val iconP = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                for ((row, iconColor) in listOf(0xFF25D366.toInt(), 0xFFFFFFFF.toInt()).withIndex()) {
                    for ((idx, badge) in
                        listOf(
                                android.graphics.drawable.BitmapDrawable(a.resources, rawBmp),
                                normalized,
                            )
                            .withIndex()) {
                        val left = 45 + idx * 220
                        val top = 45 + row * 220
                        val s = 130
                        iconP.color = iconColor
                        pc.drawCircle(left + s / 2f, top + s / 2f, s / 2f, iconP)
                        val b = (s * 0.4f).toInt()
                        badge.setBounds(left + s - b, top + s - b, left + s, top + s)
                        badge.draw(pc)
                    }
                }
                java.io.File(out, "320-before-after.png").outputStream().use {
                    preview.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                val ok = rawFit != null && rawFit.glyphScale in 0.60f..0.75f && outBmp != null && outFit == null
                note(
                    "#320",
                    if (ok) "NOT_REPRODUCED" else "REPRODUCED",
                    "bgId=$bgId fgId=$fgId rawScale=${rawFit?.glyphScale} outNeedsRefit=${outFit != null}",
                )
            }
            case("#269") {
                setup("drawerStyle" to "grid")
                val sample =
                    a.repo.apps.values
                        .filter { !a.repo.spaces.isPrivate(it) }
                        .sortedByDescending { a.repo.label(it).lowercase() }
                        .take(5)
                val unsortedKeys = sample.map { it.key }
                val expectedSortedKeys =
                    sample.sortedWith(compareBy(dev.vulcanlauncher.model.labelOrder()) { a.repo.label(it) }).map {
                        it.key
                    }
                ui { a.saveGroups(listOf(Group("Unsorted", GroupType.FOLDER, unsortedKeys))) }
                settle(300)
                ui {
                    val cur = a.store.groups().first { it.name == "Unsorted" }
                    a.sortDrawerFolder(cur)
                }
                settle(300)
                var afterKeys = emptyList<String>()
                ui { afterKeys = a.store.groups().first { it.name == "Unsorted" }.apps }
                val ok = afterKeys == expectedSortedKeys
                note("#269", if (ok) "NOT_REPRODUCED" else "REPRODUCED", "sorted=$ok count=${afterKeys.size}")
            }
            case("#discord-freeze") {
                val keys = a.repo.apps.values.filter { !a.repo.spaces.isPrivate(it) }.map { it.key }.take(140)
                val chunks = keys.chunked(20).take(7)
                val folders = chunks.mapIndexed { idx, chunk ->
                    Group("Folder ${idx + 1}", GroupType.FOLDER, chunk, keepInDrawer = false)
                }
                for (shadowMode in listOf("on", "off")) {
                    setup(
                        "drawerStyle" to "grid",
                        "iconShadow" to shadowMode,
                        "frequent" to "off",
                        "folderPreview" to "grid3",
                    )
                    ui {
                        a.saveGroups(folders)
                        a.repo.evictAllIcons()
                        dev.vulcanlauncher.icons.IconImage.clearShadows()
                        a.rebuild()
                    }
                    settle(200)
                    var tEnsure = 0L
                    var tShow = 0L
                    var tFirstFrame = 0L
                    val frameDone = java.util.concurrent.CountDownLatch(1)
                    var tShowStart = 0L
                    ui {
                        val t0 = SystemClock.uptimeMillis()
                        val d = a.drawer
                        val t1 = SystemClock.uptimeMillis()
                        tShowStart = t1
                        d.show(false)
                        val t2 = SystemClock.uptimeMillis()
                        tEnsure = t1 - t0
                        tShow = t2 - t1
                        android.view.Choreographer.getInstance().postFrameCallback {
                            tFirstFrame = SystemClock.uptimeMillis() - tShowStart
                            frameDone.countDown()
                        }
                    }
                    frameDone.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    settle(300)
                    var tOpenFolderRamCold = 0L
                    var tOpenFolderDiskCold = 0L
                    ui {
                        a.repo.evictAllIcons()
                        val g = grid()
                        val v = g.getChildAt(0)
                        val t0 = SystemClock.uptimeMillis()
                        g.performItemClick(v, 0, g.getItemIdAtPosition(0))
                        tOpenFolderRamCold = SystemClock.uptimeMillis() - t0
                    }
                    settle(200)
                    ui {
                        a.closeOverlay(animate = false)
                        a.repo.clearDiskIcons()
                        val g = grid()
                        val v = g.getChildAt(0)
                        val t0 = SystemClock.uptimeMillis()
                        g.performItemClick(v, 0, g.getItemIdAtPosition(0))
                        tOpenFolderDiskCold = SystemClock.uptimeMillis() - t0
                    }
                    settle(200)
                    note(
                        "#discord-freeze/shadow=$shadowMode",
                        "MEASURED",
                        "ensureMs=$tEnsure showMs=$tShow firstFrameMs=$tFirstFrame openFolderRamColdMs=$tOpenFolderRamCold openFolderDiskColdMs=$tOpenFolderDiskCold",
                    )
                }
            }
            case("#289") {
                for ((styleName, alpha) in listOf("list" to "50", "glass" to "100")) {
                    setup("blur" to "on", "drawerStyle" to styleName, "drawerAlpha" to alpha)
                    ui { a.drawer.show(false) }
                    settle(600)
                    shot("289-$styleName")
                    var detail = ""
                    ui {
                        val attrs = a.window.attributes
                        val flag = (attrs.flags and android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND) != 0
                        val r = if (android.os.Build.VERSION.SDK_INT >= 31) attrs.blurBehindRadius else -1
                        val cw =
                            if (android.os.Build.VERSION.SDK_INT >= 31) a.windowManager.isCrossWindowBlurEnabled
                            else false
                        detail =
                            "windowBlur=${a.windowBlur} viewBlur=${a.viewBlur} crossWindow=$cw flagBlurBehind=$flag radius=$r depth=${a.depth.value} contentAlpha=${a.content.alpha} rootBg=${a.drawer.root.background}"
                    }
                    note("#289/$styleName", "MEASURED", detail)
                }
            }
            case("#291") {
                setup()
                val packs = iconPacks(a)
                val act =
                    t.startActivitySync(
                        Intent(a, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    ) as SettingsActivity
                settings = act
                ui { act.showPage(ICON_PACK_PAGE) }
                settle(2000)
                shot("291-icon-pack-page")
                var detail = "packs=${packs.map { it.first }}"
                for ((pkg, _) in packs) {
                    val p = loadIconPack(a, pkg)
                    detail += " | $pkg(map=${p?.map?.size},back=${p?.back?.size})"
                }
                note("#291", "MEASURED", detail)
                ui { act.finish() }
                settings = null
            }
            case("#292") {
                setup("badges" to "dynamic")
                val act =
                    t.startActivitySync(
                        Intent(a, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    ) as SettingsActivity
                settings = act
                ui { act.showPage(BADGES) }
                settle(500)
                shot("292-badges-page")
                var detail = ""
                ui {
                    val cn = android.content.ComponentName(act, BadgeService::class.java)
                    val granted =
                        act.getSystemService(android.app.NotificationManager::class.java)
                            .isNotificationListenerAccessGranted(cn)
                    val hasBanner =
                        all(act.window.decorView).filterIsInstance<TextView>().any {
                            it.isShown && it.text?.toString() == act.getString(R.string.badges_perm_title)
                        }
                    detail =
                        "listenerGranted=$granted bannerShown=$hasBanner serviceConnected=${BadgeService.instance != null}"
                }
                note("#292", "MEASURED", detail)
                ui { act.finish() }
                settings = null
            }
            case("#279") {
                setup("drawerStyle" to "pages", "scrollEffect" to "cube", "drawerInfinite" to "on")
                ui { a.drawer.show(false) }
                settle(500)
                shot("279-paged-rest")
                val r = bounds(a.drawer.root)
                val from = point((r.right * 0.85f).toInt(), r.centerY())
                val to = point((r.right * 0.15f).toInt(), r.centerY())
                val time = SystemClock.uptimeMillis()
                event(time, MotionEvent.ACTION_DOWN, from.exactCenterX(), from.exactCenterY())
                for (i in 1..8) {
                    val f = i / 16f
                    event(
                        time,
                        MotionEvent.ACTION_MOVE,
                        from.exactCenterX() + (to.exactCenterX() - from.exactCenterX()) * f,
                        from.exactCenterY(),
                    )
                    SystemClock.sleep(20)
                }
                shot("279-paged-mid")
                event(time, MotionEvent.ACTION_UP, to.exactCenterX(), to.exactCenterY())
                settle(400)
                shot("279-paged-after")
                note("#279", "MEASURED", "Captured paged drawer rest, mid-swipe, and after-swipe with cube effect")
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
