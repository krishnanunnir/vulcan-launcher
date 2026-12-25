package dev.vulcanlauncher

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import dev.vulcanlauncher.home.closeOverlay
import dev.vulcanlauncher.importer.novaCustomShape
import dev.vulcanlauncher.importer.readLauncherBackup
import dev.vulcanlauncher.model.DOCK
import dev.vulcanlauncher.model.GESTURE_KEYS
import dev.vulcanlauncher.model.Item
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * On-device check of the home gestures with real multi-touch MotionEvents (which `adb input` can't send), dispatched
 * into the launcher window. Each gesture is mapped to "jump to page N" and the resulting page is checked. Settings are
 * restored afterwards. Run: adb shell am instrument -w dev.vulcanlauncher.test/dev.vulcanlauncher.DeviceCheck (add -e
 * check import for the import check, -e check readable for the readable backup, -e check pages for the page overview,
 * -e check homestate for overlays across rebuilds, -e check touch for who owns each touch, -e check drawercells for the
 * drawer's cell size through a search) Disposable emulator only: -e check issues / openissues [-e cases '#33,#34']
 * (issue audits), -e check persona, -e check iconcache for app switches and pressure during disk warmup, -e check
 * review for the 0.36 review fixes.
 */
class DeviceCheck : Instrumentation() {
    private var mode = "gestures"
    private var issueCases = ""
    private var importFile = "test.novabackup"

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        mode = arguments?.getString("check") ?: "gestures"
        issueCases = arguments?.getString("cases").orEmpty()
        importFile = arguments?.getString("file") ?: "test.novabackup"
        start()
    }

    /**
     * -e check import [-e file name]: reads files/test.novabackup (or the named file, copied in with run-as) through
     * the real import code.
     */
    private fun importCheck() {
        val f = java.io.File(targetContext.filesDir, importFile)
        val b = readLauncherBackup(targetContext, android.net.Uri.fromFile(f))
        val layout = b.layout
        log.append(
            "format=${targetContext.getString(b.name)} newer=${b.newer} prefs=${b.settings} subgrid=${layout.subgrid} skipped=${layout.skipped}\n",
        )
        layout.items.forEach {
            log.append(
                "item page=${it.page} x=${it.x} y=${it.y} ${it.w}x${it.h} pkg=${it.pkg} cls=${it.cls} sc=${it.shortcutId} folder=${it.label.takeIf { _ -> it.folder }} children=${it.children.map { c -> c.pkg + (if (c.isShortcut) ":" + c.shortcutId else "") }}\n",
            )
        }
        finish(Activity.RESULT_OK, Bundle().apply { putString("stream", log.toString()) })
    }

    /**
     * -e check importer: runs Nova backup import on Android's ICU regex engine (F233-02, where JVM regex accepts
     * unescaped `}` but Android's ICU regex throws PatternSyntaxException). Read-only: uses cacheDir temp files.
     */
    private fun importerCheck() {
        val dir =
            java.io.File(targetContext.cacheDir, "devicecheck-importer").apply {
                deleteRecursively()
                mkdirs()
            }
        try {
            val dbFile = java.io.File(dir, "nova.db")
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { sql ->
                sql.execSQL(
                    "CREATE TABLE favorites (_id INTEGER, title TEXT, intent TEXT, container INTEGER, screen INTEGER, cellX REAL, cellY REAL, spanX REAL, spanY REAL, itemType INTEGER, flingDownIntent TEXT)",
                )
                sql.execSQL(
                    "INSERT INTO favorites VALUES (1, 'Clock', '#Intent;component=com.google.android.deskclock/.DeskClock;end', -100, 0, 0, 0, 1, 1, 0, '#Intent;S.LAUNCHER_ACTION=EXPAND_STATUS_BAR;end')",
                )
            }
            val dbBytes = dbFile.readBytes()
            fun writeZip(name: String, xml: String): java.io.File {
                val zipFile = java.io.File(dir, name)
                java.util.zip.ZipOutputStream(zipFile.outputStream()).use { z ->
                    z.putNextEntry(java.util.zip.ZipEntry("nova.db"))
                    z.write(dbBytes)
                    z.closeEntry()
                    z.putNextEntry(java.util.zip.ZipEntry("nova.xml"))
                    z.write(xml.toByteArray())
                    z.closeEntry()
                }
                return zipFile
            }
            expect("novaCustomShape(FLOWER) is null on ICU", novaCustomShape("FLOWER") == null)
            expect("novaCustomShape(DEFAULT) is null on ICU", novaCustomShape("DEFAULT") == null)
            val std =
                readLauncherBackup(
                    targetContext,
                    android.net.Uri.fromFile(
                        writeZip("std.novabackup", """<map><string name="adaptive_icon_shape">FLOWER</string></map>"""),
                    ),
                )
            expect("standard Nova shape imports (${std.settings["shape"]})", std.settings["shape"] == "flower")
            val custom =
                readLauncherBackup(
                    targetContext,
                    android.net.Uri.fromFile(
                        writeZip(
                            "custom.novabackup",
                            """<map><string name="adaptive_icon_shape">{SHAPE:{22:CROP}:{15:ROUND}:{10:SQUIRCLE}:{25:ROUND}:0}</string></map>""",
                        ),
                    ),
                )
            expect(
                "custom Nova shape imports (${custom.settings["shape"]})",
                custom.settings["shape"] == "custom:c22,r15,r25,s10",
            )
            expect(
                "per-icon flingDownIntent imports (${custom.layout.items.firstOrNull()?.swipeDown})",
                custom.layout.items.firstOrNull()?.swipeDown == "notifications",
            )
        } catch (e: Throwable) {
            failures++
            log.append("ERROR ${e.stackTraceToString()}\n")
        } finally {
            dir.deleteRecursively()
        }
        log.append(if (failures == 0) "IMPORTER CHECK PASSED\n" else "$failures FAILED\n")
        finish(
            if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", log.toString()) },
        )
    }

    /**
     * -e check readable: backs up the current setup, restores a hand-written (AI-style) backup through [Store.import]
     * with the launcher's own app lookup, checks what the recreated launcher shows, then restores the original setup.
     */
    private fun readableCheck() {
        a = launch()
        val original = a.store.export(a.repo.apps.values.toList())
        try {
            val doc = org.json.JSONObject(original)
            expect("format 2", doc.getString("format") == "vulcan-backup-2")
            val listed = doc.getJSONObject("reference").getJSONArray("installedApps")
            expect(
                "installed apps listed (${listed.length()})",
                (0 until listed.length()).any { listed.getJSONObject(it).getString("pkg") == "com.android.chrome" },
            )
            val ai =
                """{"format":"vulcan-backup-2","settings":{"cols":5,"rows":"100","labels":false,"labelColor":"#FFB300","dockBg":"housing","accent":"blue"},
                "home":{"items":[{"page":0,"x":0,"y":0,"pkg":"com.android.chrome"},
                {"page":0,"x":1,"y":0,"folder":true,"label":"Google","children":[{"page":0,"x":0,"y":0,"pkg":"com.google.android.gm"},{"page":0,"x":0,"y":0,"pkg":"com.google.android.apps.maps"}]},
                {"page":-1,"x":0,"y":0,"pkg":"com.google.android.dialer"},{"page":0,"x":4,"y":5,"action":"lock","label":"Lock"}]}}"""
            val rejected = a.store.import(ai, a.repo::mainActivity)
            expect("rejected $rejected", rejected.rejected.toSet() == setOf("rows=100", "accent=blue"))
            runOnMainSync { a.recreate() }
            SystemClock.sleep(2500)
            a = MainActivity.running?.get() ?: error("Launcher didn't come back")
            val items = a.items.toList()
            val chrome = items.firstOrNull { it.pkg == "com.android.chrome" }
            expect(
                "chrome resolved to ${chrome?.cls}",
                chrome?.cls == "com.google.android.apps.chrome.Main" && chrome.page == 0 && chrome.x == 0,
            )
            val folder = items.firstOrNull { it.folder }
            expect(
                "folder ${folder?.children?.map { it.cls }}",
                folder?.children?.size == 2 && folder.children.all { it.cls.isNotEmpty() },
            )
            expect(
                "dock dialer",
                items.any { it.page == DOCK && it.pkg == "com.google.android.dialer" && it.cls.isNotEmpty() },
            )
            expect("lock action", items.any { it.action == "lock" && it.x == 4 && it.y == 5 })
            expect(
                "settings cols=${a.looks.cols} rows=${a.looks.rows} labels=${a.looks.str("labels")} color=${a.looks.str("labelColor")}",
                a.looks.cols == 5 &&
                    a.looks.rows == 6 &&
                    !a.looks.on("labels") &&
                    a.looks.str("labelColor") == "#FFB300",
            )
            log.append("items: ${items.size}\n")
        } catch (e: Throwable) {
            failures++
            log.append("ERROR ${e.stackTraceToString()}\n")
        } finally {
            runCatching {
                a.store.import(original, a.repo::mainActivity)
                runOnMainSync { a.recreate() }
            }
        }
        log.append(if (failures == 0) "READABLE BACKUP PASSED\n" else "$failures FAILED\n")
        finish(
            if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", log.toString()) },
        )
    }

    private fun expect(what: String, ok: Boolean) {
        if (!ok) failures++
        log.append("${if (ok) "PASS" else "FAIL"} $what\n")
    }

    /** Starts the launcher and returns the live instance. */
    private fun launch(): MainActivity {
        // When Vulcan is the default home app Android relaunches it by itself, so startActivitySync would wait for an
        // instance that never comes; start it and pick up whichever instance is live.
        targetContext.startActivity(
            Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        var tries = 0
        while (
            MainActivity.running?.get()?.let { !it.isDestroyed && it.hasWindowFocus() } != true && tries++ < 100
        ) SystemClock.sleep(100)
        return MainActivity.running?.get() ?: error("Launcher activity didn't start")
    }

    private lateinit var a: MainActivity
    private val log = StringBuilder()
    private var failures = 0

    /** An ordinary switch retains a decoded icon. Pressure also cancels a warm waiting to start (#198, #218). */
    @Suppress("DEPRECATION")
    private fun iconCacheCheck() {
        a = launch()
        val repo = a.repo
        val app = repo.apps.values.first()
        runOnMainSync {
            repo.icon(app)
            a.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
            expect("app switch keeps icon", repo.isIconCached(app.key))
            repo.warm { true }
            a.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
            expect("background pressure clears cache", repo.apps.keys.none(repo::isIconCached))
        }
        SystemClock.sleep(1000)
        runOnMainSync {
            expect("cancelled warm leaves cache empty", repo.apps.keys.none(repo::isIconCached))
            repo.warm { true }
        }
        val px = maxOf(a.style("").sizePx, a.style("dock").sizePx, a.style("drawer").sizePx).toLong()
        val fits = repo.apps.size * px * px * 5 <= repo.memoryBudget.iconBytes
        val deadline = SystemClock.uptimeMillis() + 60_000
        while (fits && !repo.apps.keys.all(repo::isIconCached) && SystemClock.uptimeMillis() < deadline) SystemClock
            .sleep(100)
        runOnMainSync {
            expect("warm loads every app that fits", !fits || repo.apps.keys.all(repo::isIconCached))
            val held = (repo.cachedIcon(app) as? BitmapDrawable)?.bitmap
            expect(
                "one bitmap serves every surface",
                !fits || (repo.icon(app) as? BitmapDrawable)?.bitmap === held,
            )
        }
        // An updated app while home is in front: its icon is dropped and the app list replaced, which ends the pass.
        runOnMainSync { repo.loadApps(listOf(app.pkg)) }
        val again = repo.apps.getValue(app.key)
        val restarted = SystemClock.uptimeMillis() + 10_000
        while (!repo.isIconCached(again.key) && SystemClock.uptimeMillis() < restarted) SystemClock.sleep(100)
        runOnMainSync { expect("a reload starts the warm again", repo.isIconCached(again.key)) }
        finish(
            if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", log.toString()) },
        )
    }

    /** Repeat a deterministic drawer scan across builds, independent of fling speed and emulator rendering. */
    private fun iconBench() {
        a = launch()
        val repo = a.repo
        val apps = repo.apps.values.sortedBy { it.key }
        // Reading each icon would reorder the LRU between passes. Sample its byte count directly.
        val cache = field(repo, "iconCache") as android.util.LruCache<*, *>
        runOnMainSync { repo.evictAllIcons() }
        repeat(2) { pass ->
            var misses = 0
            val start = SystemClock.elapsedRealtime()
            for (batch in apps.chunked(24)) {
                val done = java.util.concurrent.CountDownLatch(batch.size)
                runOnMainSync {
                    for (app in batch) {
                        val hit = repo.iconLater(app) { done.countDown() }
                        if (hit == null) misses++ else done.countDown()
                    }
                }
                if (!done.await(15, java.util.concurrent.TimeUnit.SECONDS)) {
                    expect("all icon callbacks arrived", false)
                    break
                }
            }
            val bytes = cache.size()
            val ms = SystemClock.elapsedRealtime() - start
            log.append(
                "pass=${pass + 1} apps=${apps.size} misses=$misses bytes=$bytes limit=${repo.memoryBudget.iconBytes} elapsedMs=$ms\n",
            )
            expect("retained icons fit budget", bytes in 1..repo.memoryBudget.iconBytes)
        }
        finish(
            if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", log.toString()) },
        )
    }

    override fun onStart() {
        // These replace home, wipe settings or uninstall apps: never on a phone someone uses.
        val emulator = Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish"
        if (mode in setOf("review", "issues", "openissues", "persona", "pages") && !emulator)
            return finish(1, Bundle().apply { putString("stream", "-e check $mode runs on an emulator only\n") })
        if (mode == "iconbench") return iconBench()
        if (mode == "iconcache") return iconCacheCheck()
        if (mode == "openissues") return OpenIssueAuditCheck(this, issueCases).run()
        if (mode == "persona") return PersonaCheck(this).run()
        if (mode == "issues") return IssueReproCheck(this, issueCases).run()
        if (mode == "import") return importCheck()
        if (mode == "importer") return importerCheck()
        if (mode == "readable") return readableCheck()
        if (mode == "pages") return OverviewCheck(this).run()
        if (mode == "homestate") return HomeStateCheck(this).run()
        if (mode == "pull") return PullCheck(this).run()
        if (mode == "touch") return TouchCheck(this).run()
        if (mode == "drawercells") return DrawerCellsCheck(this).run()
        if (mode == "reach") return reachCheck()
        if (mode == "wrap") return wrapCheck(launch())
        if (mode == "drawerhot") return drawerHotPathCheck(launch())
        if (mode == "review") return ReviewCheck(this).run().let { (code, out) -> finish(code, out) }
        val looks = targetContext.getSharedPreferences("looks", Context.MODE_PRIVATE)
        val layout = targetContext.getSharedPreferences("layout", Context.MODE_PRIVATE)
        // The setup is copied to disk before the test touches it: a crash or a killed process skips the finally below,
        // and then the next run starts by putting this copy back instead of backing up the test's leftovers.
        val backup = targetContext.getSharedPreferences("devicecheck-backup", Context.MODE_PRIVATE)
        fun json(p: android.content.SharedPreferences) =
            org.json.JSONObject(p.all.mapValues { it.value.toString() }).toString()
        if (!backup.contains("looks"))
            backup.edit().putString("looks", json(looks)).putString("layout", json(layout)).commit()
        else log.append("Restoring the setup an earlier run left behind\n")
        fun restore(p: android.content.SharedPreferences, key: String) {
            val o = org.json.JSONObject(backup.getString(key, "{}")!!)
            p.edit().clear().apply { o.keys().forEach { putString(it, o.getString(it)) } }.commit()
        }
        try {
            layout.edit().putString("pages", "3").commit()
            looks.edit().putString("infiniteScroll", "off").putString("scrollEffect", "simple").commit()
            a = launch()
            // Gesture coordinates must not land on the first-run Launcher settings shortcut.
            runOnMainSync { a.editItems { it.clear() } }
            SystemClock.sleep(1500)
            val w = a.workspace.width.toFloat()
            val loc = IntArray(2).also { runOnMainSync { a.workspace.getLocationOnScreen(it) } }
            val top = loc[1].toFloat()
            val h = a.workspace.height.toFloat()
            val cx = w / 2
            val cy = top + h * 0.45f
            fun check(
                g: String,
                startPage: Int,
                target: Int,
                expect: Int = target,
                note: String = "",
                gesture: () -> Unit,
            ) {
                GESTURE_KEYS.forEach { looks.edit().putString(it, "none").commit() }
                looks.edit().putString("g_$g", "page:$target").commit()
                // Rebuild installs live drawer/Now pull callbacks from the gesture settings, just as Settings does.
                runOnMainSync {
                    a.closeOverlay()
                    a.drawer.hide()
                    a.rebuild()
                }
                waitForIdleSync()
                runOnMainSync { a.workspace.snapTo(startPage, animate = false) }
                waitForIdleSync()
                SystemClock.sleep(300)
                gesture()
                waitForIdleSync()
                SystemClock.sleep(600)
                var page = -1
                runOnMainSync { page = a.workspace.current }
                val ok = page == expect
                if (!ok) failures++
                log.append("${if (ok) "PASS" else "FAIL"} $g$note (page $startPage → $page, expected $expect)\n")
            }
            val ex = w * 0.9f // right column: empty on most layouts, so taps don't hit icons
            val ey = top + h * 0.12f
            check("swipeUp", 0, 2) { drag(ex, top + h * 0.8f, ex, top + h * 0.3f) }
            check("swipeDown", 0, 2) { drag(ex, top + h * 0.3f, ex, top + h * 0.8f) }
            check("swipeUp2", 0, 2) {
                two(cx - 150, cy + 300, cx + 150, cy + 300, cx - 150, cy - 300, cx + 150, cy - 300)
            }
            check("swipeDown2", 0, 1) {
                two(cx - 150, cy - 300, cx + 150, cy - 300, cx - 150, cy + 300, cx + 150, cy + 300)
            }
            check("pinchIn", 0, 2) { two(cx - 400, cy, cx + 400, cy, cx - 80, cy, cx + 80, cy) }
            check("pinchOut", 0, 1) { two(cx - 80, cy, cx + 80, cy, cx - 400, cy, cx + 400, cy) }
            check("rotateCw", 0, 2) { rotate(cx, cy, 300f, 60.0) }
            check("rotateCcw", 0, 1) { rotate(cx, cy, 300f, -60.0) }
            // #160: as a hand moves two fingers, sized in dp. A swipe whose gap drifts or with one finger behind is a
            // swipe; a pinch that travels, or a pinch or rotation about one still finger, is itself.
            val d = a.dp
            check("swipeUp2", 0, 2, note = ", the gap closing 40%") {
                two(
                    cx - 50 * d,
                    cy + 100 * d,
                    cx + 50 * d,
                    cy + 100 * d,
                    cx - 30 * d,
                    cy - 100 * d,
                    cx + 30 * d,
                    cy - 100 * d,
                )
            }
            check("swipeDown2", 0, 1, note = ", the gap spreading 60%") {
                two(
                    cx - 40 * d,
                    cy - 90 * d,
                    cx + 40 * d,
                    cy - 90 * d,
                    cx - 64 * d,
                    cy + 90 * d,
                    cx + 64 * d,
                    cy + 90 * d,
                )
            }
            check("swipeUp2", 0, 2, note = ", one finger behind") {
                two(
                    cx - 30 * d,
                    cy + 100 * d,
                    cx + 30 * d,
                    cy + 100 * d,
                    cx - 30 * d,
                    cy - 100 * d,
                    cx + 30 * d,
                    cy - 150 * d,
                )
            }
            check("pinchIn", 0, 2, note = ", the hand drifting") {
                two(
                    cx - 125 * d,
                    cy + 20 * d,
                    cx + 125 * d,
                    cy + 20 * d,
                    cx - 50 * d,
                    cy - 20 * d,
                    cx + 50 * d,
                    cy - 20 * d,
                )
            }
            check("pinchOut", 0, 1, note = ", one finger still") {
                two(cx - 45 * d, cy, cx + 45 * d, cy, cx - 45 * d, cy, cx + 165 * d, cy)
            }
            check("rotateCw", 0, 2, note = ", one finger still") {
                val r = 180 * d * cos(PI / 4).toFloat()
                two(cx - 90 * d, cy, cx + 90 * d, cy, cx - 90 * d, cy, cx - 90 * d + r, cy + r)
            }
            check("doubleTap", 0, 2) {
                tap(ex, ey)
                SystemClock.sleep(80)
                tap(ex, ey)
            }
            check("doubleTapUp", 0, 1) {
                tap(ex, ey + 600)
                SystemClock.sleep(80)
                drag(ex, ey + 600, ex, ey, hold = 0)
            }
            check("doubleTapDown", 0, 2) {
                tap(ex, ey)
                SystemClock.sleep(80)
                drag(ex, ey, ex, ey + 600, hold = 0)
            }
            check("swipeRight", 0, 2) { drag(w * 0.15f, cy, w * 0.85f, cy) }
            check("swipeLeft", 2, 0) { drag(w * 0.85f, cy, w * 0.15f, cy) }
            // #129: a long-press on an icon owns the touch; moving on from it must not also run the swipe gesture.
            val icon = Item(0, 1, 1, action = "drawer", label = "Hold")
            runOnMainSync { a.editItems { it.add(icon) } }
            check("swipeDown", 0, 2, expect = 0) {
                val at = IntArray(2)
                var iw = 0
                var ih = 0
                runOnMainSync {
                    a.views[icon]!!.let {
                        it.getLocationOnScreen(at)
                        iw = it.width
                        ih = it.height
                    }
                }
                drag(at[0] + iw / 2f, at[1] + ih / 2f, at[0] + iw / 2f, at[1] + ih / 2f + h * 0.4f, hold = 900)
            }
            runOnMainSync { a.editItems { it.remove(icon) } }
            log.append(if (failures == 0) "ALL GESTURES PASSED\n" else "$failures FAILED\n")
        } catch (e: Throwable) {
            failures++
            log.append("ERROR ${e.stackTraceToString()}\n")
        } finally {
            // commit(), not editLayout: Store.save is apply(), and finish() kills the process before that write reaches
            // the disk.
            restore(looks, "looks")
            restore(layout, "layout")
            if (::a.isInitialized)
                runOnMainSync {
                    a.editLayout(redraw = false) { a.store.load(a.looks.sub) }
                    a.recreate()
                }
            backup.edit().clear().commit()
        }
        finish(
            if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", log.toString()) },
        )
    }

    /**
     * -e check reach: verifies Reach Deck end-to-end with real touches — quick double-tap open, continuous
     * double-tap-hold-glide + clean cancel, folder dive + Back step-out, and hand-flip persistence.
     */
    private fun reachCheck() {
        a = launch()
        val prefs = targetContext.getSharedPreferences("looks", Context.MODE_PRIVATE)
        val savedLooks = prefs.all.toMap()
        val savedLayout = a.pageLayout
        val savedHand = a.store.data.getString("reachHand", null)
        try {
            val apps =
                a.repo.apps.values
                    .filter { it.serial == a.repo.apps.values.first().serial }
                    .distinctBy { it.pkg }
                    .take(3)
            check(apps.size >= 2) { "Needs at least 2 installed apps" }
            val folder =
                Item(
                    0,
                    0,
                    0,
                    folder = true,
                    label = "Work",
                    children = apps.take(2).map { Item(0, 0, 0, pkg = it.pkg, cls = it.cls, user = it.serial) },
                )
            val app2 = Item(0, 2, 0, pkg = apps[1].pkg, cls = apps[1].cls, user = apps[1].serial)
            runOnMainSync {
                a.overlays.closeAll()
                a.looks["g_doubleTap"] = "reach"
                a.looks["lockLayout"] = "off"
                a.editLayout(redraw = false) { dev.vulcanlauncher.model.PageLayout(listOf(folder, app2), 2, 0) }
                a.rebuild()
            }
            SystemClock.sleep(800)

            fun checkA11y(tag: String, root: android.view.View) {
                val bad = ArrayList<String>()
                runOnMainSync {
                    for (v in all(root)) {
                        if (v.visibility != android.view.View.VISIBLE || (!v.isClickable && !v.isLongClickable))
                            continue
                        val wDp = v.width / a.dp
                        val hDp = v.height / a.dp
                        val hasLabel =
                            !v.contentDescription.isNullOrEmpty() ||
                                (v is android.widget.TextView && !v.text.isNullOrEmpty()) ||
                                all(v).any {
                                    it.visibility == android.view.View.VISIBLE &&
                                        (!it.contentDescription.isNullOrEmpty() ||
                                            (it is android.widget.TextView && !it.text.isNullOrEmpty()))
                                }
                        if (!hasLabel) bad += "unlabeled ${v.javaClass.simpleName}"
                        if (wDp < 47.5f || hDp < 47.5f) {
                            bad += "small ${v.javaClass.simpleName} ${wDp.toInt()}x${hDp.toInt()}dp"
                        }
                    }
                }
                expect("a11y $tag clean (${bad.joinToString()})", bad.isEmpty())
            }

            // 1. Quick double-tap on empty space opens Reach Deck.
            val cx = a.root.width * 0.5f
            val cy = a.root.height * 0.55f
            tap(cx, cy)
            SystemClock.sleep(60)
            tap(cx, cy)
            SystemClock.sleep(450)
            expect("quick double-tap opens Reach Deck", a.overlay?.kind == dev.vulcanlauncher.home.OverlayKind.REACH)
            a.overlay?.view?.let { checkA11y("home", it) }

            // 1b. Hand-flip persists choice and updates content description.
            val swapBtn =
                all(a.overlay!!.view).filterIsInstance<android.widget.ImageView>().firstOrNull {
                    it.contentDescription == a.getString(R.string.reach_move_left) ||
                        it.contentDescription == a.getString(R.string.reach_move_right)
                }
            expect("hand-flip control present", swapBtn != null)
            if (swapBtn != null) {
                val before = a.store.data.getString("reachHand", null)
                runOnMainSync { swapBtn.performClick() }
                SystemClock.sleep(250)
                val after = a.store.data.getString("reachHand", null)
                expect("hand-flip persists reachHand ($before -> $after)", after != null && after != before)
            }

            // 2. Folder dive via Open button -> Back steps to Home grid -> Back closes Reach Deck.
            val openBtn =
                all(a.overlay!!.view).filterIsInstance<android.widget.TextView>().firstOrNull {
                    it.contentDescription == a.getString(R.string.action_open_folder)
                }
            expect("folder Open control present", openBtn != null)
            if (openBtn != null) {
                runOnMainSync { openBtn.performClick() }
                SystemClock.sleep(300)
                val gridBtn =
                    all(a.overlay!!.view).filterIsInstance<android.widget.TextView>().firstOrNull {
                        it.contentDescription == a.getString(R.string.reach_return_home)
                    }
                expect("folder dive switches footer to Grid", gridBtn != null)
                a.overlay?.view?.let { checkA11y("folder", it) }
                sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                SystemClock.sleep(300)
                expect(
                    "first Back returns from Folder to Reach Home",
                    a.overlay?.kind == dev.vulcanlauncher.home.OverlayKind.REACH,
                )
            }
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            SystemClock.sleep(300)
            expect("second Back closes Reach Deck", a.overlay == null)

            // 3. Continuous double-tap-hold-glide opens continuously and cancels cleanly on cutTouch / Back.
            // Dispatch the first tap's DOWN+UP atomically on the main thread so slow emulator scheduling cannot stretch
            // a single tap past longPress timeout.
            runOnMainSync {
                val t = SystemClock.uptimeMillis()
                val d1 = event(t, MotionEvent.ACTION_DOWN, listOf(cx to cy))
                a.window.decorView.dispatchTouchEvent(d1)
                d1.recycle()
                val u1 = event(t, MotionEvent.ACTION_UP, listOf(cx to cy))
                a.window.decorView.dispatchTouchEvent(u1)
                u1.recycle()
            }
            SystemClock.sleep(60)
            val down = SystemClock.uptimeMillis()
            send(event(down, MotionEvent.ACTION_DOWN, listOf(cx to cy)))
            SystemClock.sleep(350)
            var contNow = false
            var ovNow: Any? = null
            runOnMainSync {
                contNow = a.reach.continuousActive
                ovNow = a.overlay?.kind
            }
            expect(
                "double-tap-hold activates continuous Reach Deck (cont=$contNow ov=$ovNow)",
                contNow && ovNow == dev.vulcanlauncher.home.OverlayKind.REACH,
            )
            send(event(down, MotionEvent.ACTION_MOVE, listOf(cx + 24f to cy - 30f)))
            SystemClock.sleep(100)
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            send(event(down, MotionEvent.ACTION_UP, listOf(cx + 24f to cy - 30f)))
            SystemClock.sleep(300)
            expect("Back mid-glide cancels continuous mode cleanly", !a.reach.continuousActive && a.overlay == null)
        } catch (e: Throwable) {
            failures++
            log.append("ERROR ${e.stackTraceToString()}\n")
        } finally {
            runOnMainSync {
                a.overlays.closeAll()
                prefs.edit().clear().apply { savedLooks.forEach { (k, v) -> putString(k, v.toString()) } }.commit()
                a.store.data
                    .edit()
                    .apply {
                        if (savedHand == null) remove("reachHand") else putString("reachHand", savedHand)
                    }
                    .commit()
                a.editLayout(redraw = false) { savedLayout }
                a.rebuild()
            }
        }
        log.append(if (failures == 0) "REACH DECK CHECK PASSED\n" else "$failures FAILED\n")
        finish(
            if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", log.toString()) },
        )
    }

    /** Delivers the event to the launcher window's view tree (the window fills the screen, so coordinates match). */
    private fun send(e: MotionEvent) {
        runOnMainSync { a.window.decorView.dispatchTouchEvent(e) }
        e.recycle()
    }

    private fun event(down: Long, action: Int, pts: List<Pair<Float, Float>>): MotionEvent {
        val props =
            Array(pts.size) {
                MotionEvent.PointerProperties().apply {
                    id = it
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                }
            }
        val coords =
            Array(pts.size) { i ->
                MotionEvent.PointerCoords().apply {
                    x = pts[i].first
                    y = pts[i].second
                    pressure = 1f
                    size = 1f
                }
            }
        return MotionEvent.obtain(
            down,
            SystemClock.uptimeMillis(),
            action,
            pts.size,
            props,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
    }

    private fun tap(x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        send(event(t, MotionEvent.ACTION_DOWN, listOf(x to y)))
        send(event(t, MotionEvent.ACTION_UP, listOf(x to y)))
    }

    private fun drag(x0: Float, y0: Float, x1: Float, y1: Float, hold: Long = 0) {
        val t = SystemClock.uptimeMillis()
        send(event(t, MotionEvent.ACTION_DOWN, listOf(x0 to y0)))
        SystemClock.sleep(hold)
        for (i in 1..10) {
            val f = i / 10f
            send(event(t, MotionEvent.ACTION_MOVE, listOf(x0 + (x1 - x0) * f to y0 + (y1 - y0) * f)))
            SystemClock.sleep(12)
        }
        send(event(t, MotionEvent.ACTION_UP, listOf(x1 to y1)))
    }

    /** Two fingers moving from (a0, b0) to (a1, b1) along straight lines. */
    private fun two(ax0: Float, ay0: Float, bx0: Float, by0: Float, ax1: Float, ay1: Float, bx1: Float, by1: Float) =
        twoPath { f ->
            listOf(ax0 + (ax1 - ax0) * f to ay0 + (ay1 - ay0) * f, bx0 + (bx1 - bx0) * f to by0 + (by1 - by0) * f)
        }

    /** Two fingers on opposite ends of a diameter, turning by [degrees] (positive = clockwise on screen). */
    private fun rotate(cx: Float, cy: Float, r: Float, degrees: Double) = twoPath { f ->
        val t = degrees * f * PI / 180
        listOf(
            (cx + r * cos(PI + t)).toFloat() to (cy + r * sin(PI + t)).toFloat(),
            (cx + r * cos(t)).toFloat() to (cy + r * sin(t)).toFloat(),
        )
    }

    private fun twoPath(at: (Float) -> List<Pair<Float, Float>>) {
        val t = SystemClock.uptimeMillis()
        val start = at(0f)
        send(event(t, MotionEvent.ACTION_DOWN, start.take(1)))
        send(event(t, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), start))
        for (i in 1..12) {
            send(event(t, MotionEvent.ACTION_MOVE, at(i / 12f)))
            SystemClock.sleep(12)
        }
        val end = at(1f)
        send(event(t, MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), end))
        send(event(t, MotionEvent.ACTION_UP, end.take(1)))
    }
}
