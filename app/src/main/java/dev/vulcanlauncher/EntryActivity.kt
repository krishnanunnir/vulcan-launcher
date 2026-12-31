package dev.vulcanlauncher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import dev.vulcanlauncher.home.homeSettingsIntents
import dev.vulcanlauncher.home.startFirst
import dev.vulcanlauncher.importer.MAX_BACKUP_BYTES
import dev.vulcanlauncher.importer.copyAtMost
import java.io.File
import java.io.IOException

/**
 * The ways into Vulcan from outside: the settings button on Android's App info page, the shortcuts on Vulcan's icon,
 * and a backup opened or shared from another app. It shows nothing and passes on nothing it was sent: it leaves home a
 * request ([take]) and brings it up, and home opens settings over itself, as settings reads home's live state.
 */
class EntryActivity : Activity() {
    companion object {
        /** The icon shortcut "Default home app" (shortcuts.xml). */
        const val HOME_SETTINGS = "dev.vulcanlauncher.action.HOME_SETTINGS"
        /** Opens drawer search directly: used by the Quick Settings tile, icon shortcut and Assistant hook. */
        const val OPEN_SEARCH = "dev.vulcanlauncher.action.OPEN_SEARCH"

        private val OPEN_NAME = Regex("open-[0-9a-f-]+\\.tmp")
        private val clearedOnStart = java.util.concurrent.atomic.AtomicBoolean(false)

        /** One incoming backup open request handed from [EntryActivity] to [MainActivity] -> [SettingsActivity]. */
        data class Pending(val page: String, val name: String?, val file: String?)

        /** One incoming search request handed from [EntryActivity] to [MainActivity] -> [Drawer]. */
        data class PendingSearch(val query: String)

        /** The settings page to open and the backup opened (display name + cache filename), until home next shows. */
        @Volatile private var pending: Pending? = null

        @Volatile private var pendingSearch: PendingSearch? = null

        fun take(): Pending? = pending.also { pending = null }

        fun takeSearch(): PendingSearch? = pendingSearch.also { pendingSearch = null }

        fun hasPendingSearch(): Boolean = pendingSearch != null

        private fun openDir(context: Context): File {
            val d = File(context.cacheDir, "backup-open")
            // Upgrade from older builds that wrote a single regular file named "backup-open".
            if (d.isFile) d.delete()
            d.mkdirs()
            return d
        }

        /** One unique temp file inside `cache/backup-open/` so concurrent opens never delete each other's copy. */
        fun opened(context: Context, fileName: String): File? =
            if (OPEN_NAME.matches(fileName)) File(openDir(context), fileName) else null

        /** Deletes a single incoming backup copy off the UI thread. */
        fun deleteAsync(context: Context, fileName: String?) {
            if (fileName == null || !OPEN_NAME.matches(fileName)) return
            val app = context.applicationContext
            Thread { runCatching { opened(app, fileName)?.delete() } }.start()
        }

        /**
         * Cleans up leftover `cache/backup-open/` copies once per cold process start (e.g. after process death while a
         * restore confirmation was showing). Only copies older than this process: one made since may already have been
         * handed on ([take]) and still be read.
         */
        fun clearStaleOnStart(context: Context) {
            if (!clearedOnStart.compareAndSet(false, true)) return
            val started =
                System.currentTimeMillis() -
                    (android.os.SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis())
            val d = File(context.cacheDir, "backup-open")
            if (d.isFile) d.delete() else d.listFiles()?.forEach { if (it.lastModified() < started) it.delete() }
        }
    }

    private val l10n = L10n.Holder()
    private var localeOverride: String? = null
    private var left = false

    override fun onStart() {
        super.onStart()
        left = false
    }

    override fun onStop() {
        left = true
        super.onStop()
    }

    // As VulcanActivity: Android 12 and older keep the app language in Vulcan's own data.
    override fun attachBaseContext(newBase: Context) {
        localeOverride = L10n.legacyOverride(newBase)
        super.attachBaseContext(L10n.applyLocaleContext(newBase))
    }

    override fun getResources(): android.content.res.Resources = l10n.get(super.getResources(), localeOverride)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(applicationContext)
        // Brought back (a rotation while a file copies): the first one finishes the job.
        if (savedInstanceState != null) return finish()
        when (intent.action) {
            Intent.ACTION_APPLICATION_PREFERENCES -> openSettings(applicationContext, "", null)
            HOME_SETTINGS -> {
                if (!startFirst(*homeSettingsIntents())) toast(getString(R.string.no_app_handles))
                finish()
            }
            OPEN_SEARCH,
            Intent.ACTION_ASSIST -> openSearch(applicationContext, "")
            Intent.ACTION_PROCESS_TEXT -> {
                val selected = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim().orEmpty()
                openSearch(applicationContext, selected.take(200))
            }
            Intent.ACTION_SEND -> {
                // Plain text came through "Search in Vulcan" only (backups are JSON or zip): a shared .txt file with no
                // text is nothing to search, never a backup to import.
                if (isPlainTextMime(intent.type)) {
                    val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
                    if (shared.isEmpty()) finish() else openSearch(applicationContext, shared.take(200))
                } else {
                    receive()
                }
            }
            Intent.ACTION_VIEW -> receive()
            else -> finish()
        }
    }

    /**
     * Copies the backup sent once into Vulcan's cache, off the main thread and within the caps a backup read has, then
     * opens Backup & restore on it. Only a content: URI of another app: a file: path or one of Vulcan's own providers
     * would have Vulcan read its own private files for the app that sent it.
     */
    private fun receive() {
        val uri = runCatching {
            if (intent.action == Intent.ACTION_VIEW) intent.data
            else if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
            .getOrNull()
        val authority = uri?.authority?.substringAfterLast('@')
        if (
            uri?.scheme != "content" ||
                authority.isNullOrEmpty() ||
                packageManager.resolveContentProvider(authority, 0)?.packageName == packageName
        ) {
            toast(getString(R.string.not_vulcan_backup))
            return finish()
        }
        // ponytail: nothing shows while a slow app (a cloud drive) sends the file, and a rotation meanwhile drops it;
        // a small progress dialog would cover both if people open big backups from the cloud.
        val app = applicationContext
        val tooLarge = getString(R.string.backup_too_large)
        val fileName = "open-${java.util.UUID.randomUUID()}.tmp"
        Thread {
            val name =
                runCatching {
                        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        }
                    }
                    .getOrNull()
                    ?.take(200) ?: uri.lastPathSegment.orEmpty().take(200)
            val target = opened(app, fileName)!!
            val copied = runCatching {
                val input = app.contentResolver.openInputStream(uri) ?: throw IOException()
                // Four times a backup's cap, as readArchive reads a zip; restoreBackup holds a Vulcan backup to one.
                input.use { i -> target.outputStream().use { i.copyAtMost(it, 4 * MAX_BACKUP_BYTES, tooLarge) } }
            }
            runOnUiThread {
                // Left with Back or switched to another app while a slow app sent the file: drop the hand-off so
                // settings never pops up over another app later.
                if (left || isFinishing || isDestroyed) {
                    deleteAsync(app, fileName)
                    if (!isFinishing && !isDestroyed) finish()
                    return@runOnUiThread
                }
                copied
                    .onSuccess { openSettings(app, BACKUP, name, fileName) }
                    .onFailure {
                        deleteAsync(app, fileName)
                        toast(getString(R.string.restore_failed, it.message.orEmpty()))
                        finish()
                    }
            }
        }
            .start()
    }

    /**
     * Home opens settings at [page] when it next shows (MainActivity.onResume), started first when it isn't running.
     */
    private fun openSettings(app: Context, page: String, opened: String?, openedFile: String? = null) {
        pending = Pending(page, opened, openedFile)
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    /**
     * Home opens drawer search with [query] (or keyboard ready when blank) when it next shows (MainActivity.onResume).
     */
    private fun openSearch(app: Context, query: String) {
        pendingSearch = PendingSearch(query)
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private fun toast(s: String) = Toast.makeText(applicationContext, s, Toast.LENGTH_SHORT).show()
}

/** Whether [type] is `text/plain`, ignoring optional MIME parameters such as `; charset=utf-8`. */
internal fun isPlainTextMime(type: String?): Boolean =
    type?.substringBefore(';')?.trim()?.equals("text/plain", ignoreCase = true) == true
