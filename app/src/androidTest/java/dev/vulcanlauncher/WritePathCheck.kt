package dev.vulcanlauncher

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.os.SystemClock
import dev.vulcanlauncher.importer.readNovaTables
import dev.vulcanlauncher.model.BACKUP_FOLDER
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.Store
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Saved state has one write path (Core 1): #301, #304, #305, #306, #308, #309 on a disposable emulator. adb shell am
 * instrument -w -e check writepath dev.vulcanlauncher.test/dev.vulcanlauncher.DeviceCheck. Restores the setup it found.
 */
class WritePathCheck(private val t: Instrumentation) {
    private lateinit var a: MainActivity
    private val log = StringBuilder()
    private var failures = 0

    private fun ui(f: () -> Unit) = t.runOnMainSync(f)

    private fun check(id: String, ok: Boolean, detail: String) {
        if (!ok) failures++
        log.append("$id | ${if (ok) "EXPECTED" else "REPRODUCED"} | $detail\n")
    }

    private fun case(id: String, f: () -> Unit) =
        runCatching(f).onFailure {
            failures++
            log.append("$id | INCONCLUSIVE | ${it.stackTraceToString().take(1500)}\n")
        }

    /** A backup of the current setup with [cols] columns and [extra] app items added. */
    private fun variant(base: String, cols: String, extra: Int): String =
        JSONObject(base)
            .apply {
                getJSONObject("settings").put("cols", cols)
                val items = getJSONObject("home").getJSONArray("items")
                repeat(extra) { n ->
                    items.put(JSONObject().put("page", 0).put("x", n).put("y", 5).put("action", "lock"))
                }
            }
            .toString()

    fun run() {
        t.targetContext.startActivity(
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .setPackage(t.targetContext.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        SystemClock.sleep(800)
        repeat(100) { if (MainActivity.running?.get()?.hasWindowFocus() != true) SystemClock.sleep(100) }
        a = MainActivity.running?.get() ?: error("Launcher did not start")
        val ctx = a.applicationContext
        val original = auditBackup(a) { log.append("RESTORE | INFO | $it\n") }
        try {
            case("#301") {
                val sub = a.sub
                // PinActivity's write, from a Store of its own, while home is stopped (no onResume in between).
                Store(ctx).editLayout(sub) {
                    it.copy(items = it.items + Item(0, 0, 0, sub, sub, action = "lock", label = "pin301"))
                }
                // Then a write from home's own copy (Settings changing the page count does this).
                ui { a.editLayout(redraw = false) { it.copy(pages = it.pages + 1) } }
                val kept = Store(ctx).load(sub).items.any { it.label == "pin301" }
                check("#301", kept, "pinned item ${if (kept) "kept" else "lost"} after home's next editLayout")
            }
            case("#304") {
                // A backup opened on a cold start: home takes the request (onResume) before the worker clears stale
                // files.
                val dir = File(ctx.cacheDir, "backup-open").apply { mkdirs() }
                val f = File(dir, "open-${java.util.UUID.randomUUID()}.tmp").apply { writeText("{}") }
                EntryActivity.take()
                val cleared = EntryActivity::class.java.getDeclaredField("clearedOnStart").apply { isAccessible = true }
                (cleared.get(null) as java.util.concurrent.atomic.AtomicBoolean).set(false)
                EntryActivity.clearStaleOnStart(ctx)
                check("#304", f.exists(), "this process's incoming copy ${if (f.exists()) "kept" else "deleted"}")
                f.delete()
            }
            case("#305") {
                // Daily backups run on a worker while a restore replaces the files: none may hold half of each.
                val base = a.store.export()
                val (x, y) = variant(base, "4", 0) to variant(base, "6", 3)
                val count = { s: String -> JSONObject(s).getJSONObject("home").getJSONArray("items").length() }
                val want = mapOf("4" to count(x), "6" to count(y))
                val seen = ArrayList<String>()
                var stop = false
                val backups = Thread {
                    val s = Store(ctx)
                    while (!stop) {
                        runCatching { s.rotateAutoBackup() }
                        runCatching { seen += s.autoBackups[0].readText() }
                    }
                }
                backups.start()
                repeat(40) { n -> ui { a.store.import(if (n % 2 == 0) x else y, a.repo::mainActivity) } }
                stop = true
                backups.join()
                val half = seen.count {
                    val o = JSONObject(it)
                    val cols = o.getJSONObject("settings").optString("cols")
                    cols in want && want[cols] != count(it)
                }
                check("#305", half == 0, "$half of ${seen.size} automatic backups held half an import")
            }
            case("#306") {
                // A layout home can't read: no automatic backup is written, so there is nothing to copy.
                a.store.autoBackups.forEach { it.delete() }
                ctx.getSharedPreferences("layout", 0).edit().putString("version", "99").commit()
                ctx.getSharedPreferences("data", 0)
                    .edit()
                    .putString(BACKUP_FOLDER, "content://com.android.externalstorage.documents/tree/primary%3ADownload")
                    .commit()
                val s = Store(ctx)
                runCatching { if (!s.autoBackups[0].exists()) s.rotateAutoBackup() }
                val copied = s.copyAutoBackupsToFolder()
                val saidSaved = (copied ?: 0) > 0
                val wrote = s.autoBackups.any { it.exists() }
                check(
                    "#306",
                    !saidSaved || wrote,
                    "folder copied=$copied (saved=$saidSaved) with a backup written=$wrote",
                )
                ctx.getSharedPreferences("data", 0).edit().remove(BACKUP_FOLDER).commit()
                ui { a.store.import(original, a.repo::mainActivity) }
            }
            case("#308") {
                val o = JSONObject(original)
                val items = o.getJSONObject("home").getJSONArray("items")
                val before = items.length()
                items.put(JSONObject().put("page", "nope"))
                items.put(
                    JSONObject()
                        .put("page", 0)
                        .put("x", 0)
                        .put("y", 6)
                        .put("folder", true)
                        .put(
                            "children",
                            JSONArray()
                                .put(JSONObject().put("page", 0).put("x", 0).put("y", 0).put("action", "lock"))
                                .put(JSONObject().put("page", "bad"))
                                .put(JSONObject().put("page", 0).put("x", 0).put("y", 0).put("action", "lock")),
                        ),
                )
                items.put(JSONObject().put("page", 0).put("x", 3).put("y", 6).put("widgetId", 987654))
                var result: Any? = null
                ui { result = a.store.import(o.toString(), a.repo::mainActivity) }
                val r = result.toString()
                check("#308", "item" in r, "result reports what was dropped: $r (backup had ${before + 3} items)")
                val foreign = a.store.load(a.sub).items.any { 987654 in it.widgetIds }
                check(
                    "#308 widgets",
                    !foreign,
                    "foreign widget ID ${if (foreign) "committed by the restore" else "not stored"}",
                )
                ui { a.store.import(original, a.repo::mainActivity) }
            }
            case("#309") {
                val f = File(ctx.cacheDir, "nova309.db").apply { delete() }
                SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
                    db.execSQL("CREATE TABLE favorites (_id INTEGER PRIMARY KEY)")
                    db.execSQL("CREATE TABLE customIcons (_id INTEGER PRIMARY KEY, source TEXT, icon BLOB)")
                    db.insert(
                        "customIcons",
                        null,
                        android.content.ContentValues().apply {
                            put("_id", 1)
                            put("source", "big")
                            put("icon", ByteArray(3 shl 20))
                        },
                    )
                    db.insert(
                        "customIcons",
                        null,
                        android.content.ContentValues().apply {
                            put("_id", 2)
                            put("source", "small")
                            put("icon", ByteArray(2048))
                        },
                    )
                }
                val icons = readNovaTables(ctx, f.readBytes()).icons
                check("#309 blob", icons[2L]?.image != null, "small icon kept beside an oversized one: ${icons.keys}")
                // A database that is damaged past its first page.
                SQLiteDatabase.openOrCreateDatabase(f.apply { delete() }, null).use { db ->
                    db.execSQL("CREATE TABLE favorites (_id INTEGER PRIMARY KEY, title TEXT)")
                    repeat(400) { db.execSQL("INSERT INTO favorites (title) VALUES ('${"x".repeat(200)}')") }
                }
                val bytes = f.readBytes().also { b -> for (i in 8192 until b.size) b[i] = 0x5a }
                val thrown = runCatching { readNovaTables(ctx, bytes) }.exceptionOrNull()
                check(
                    "#309 corrupt",
                    thrown != null,
                    "damaged database ${if (thrown != null) "rejected: $thrown" else "read as empty"}",
                )
                f.delete()
            }
        } finally {
            runCatching {
                ui {
                    a.store.import(original, a.repo::mainActivity)
                    a.rebuild()
                }
            }
                .onSuccess { dropAuditBackup(a) }
                .onFailure { log.append("RESTORE | ERROR | ${it.stackTraceToString()}\n") }
        }
        log.append(if (failures == 0) "NO ISSUE REPRODUCED\n" else "$failures FAILED\n")
        t.finish(
            if (failures == 0) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", log.toString()) },
        )
    }
}
