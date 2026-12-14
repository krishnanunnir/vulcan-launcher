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

        /** The settings page to open and the name of the backup opened, until home next shows. */
        private var pending: Pair<String, String?>? = null

        fun take() = pending.also { pending = null }

        /** The backup last opened, copied once out of the app that sent it. */
        fun opened(context: Context) = File(context.cacheDir, "backup-open")
    }

    private val l10n = L10n.Holder()
    private var localeOverride: String? = null

    // As VulcanActivity: Android 12 and older keep the app language in Vulcan's own data.
    override fun attachBaseContext(newBase: Context) {
        localeOverride = L10n.legacyOverride(newBase)
        super.attachBaseContext(L10n.applyLocaleContext(newBase))
    }

    override fun getResources(): android.content.res.Resources = l10n.get(super.getResources(), localeOverride)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Brought back (a rotation while a file copies): the first one finishes the job.
        if (savedInstanceState != null) return finish()
        when (intent.action) {
            Intent.ACTION_APPLICATION_PREFERENCES -> openSettings(applicationContext, "", null)
            HOME_SETTINGS -> {
                if (!startFirst(*homeSettingsIntents())) toast(getString(R.string.no_app_handles))
                finish()
            }
            Intent.ACTION_VIEW,
            Intent.ACTION_SEND -> receive()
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
        Thread {
            val name =
                runCatching {
                        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        }
                    }
                    .getOrNull()
                    ?.take(200) ?: uri.lastPathSegment.orEmpty().take(200)
            val copied = runCatching {
                val input = app.contentResolver.openInputStream(uri) ?: throw IOException()
                // Four times a backup's cap, as readArchive reads a zip; restoreBackup holds a Vulcan backup to one.
                input.use { i -> opened(app).outputStream().use { i.copyAtMost(it, 4 * MAX_BACKUP_BYTES, tooLarge) } }
            }
            runOnUiThread {
                // Left with Back while a slow app sent the file: settings mustn't open later out of the blue.
                if (isFinishing || isDestroyed) return@runOnUiThread
                copied
                    .onSuccess { openSettings(app, BACKUP, name) }
                    .onFailure {
                        opened(app).delete()
                        toast(getString(R.string.restore_failed, it.message.orEmpty()))
                    }
                finish()
            }
        }
            .start()
    }

    /**
     * Home opens settings at [page] when it next shows (MainActivity.onResume), started first when it isn't running.
     */
    private fun openSettings(app: Context, page: String, opened: String?) {
        pending = page to opened
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private fun toast(s: String) = Toast.makeText(applicationContext, s, Toast.LENGTH_SHORT).show()
}
