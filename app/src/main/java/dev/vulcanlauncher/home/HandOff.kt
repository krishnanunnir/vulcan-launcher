package dev.vulcanlauncher.home

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent

// What an app opened for a result is answering. Only this file and the activities' result entry points use them
// (HandOffTest.onlyTheFlowStartsHandOffs).
const val REQ_BIND = 1
const val REQ_CONFIG = 2
const val REQ_SHORTCUT = 3
const val REQ_BACKUP = 4
const val REQ_RESTORE = 5
const val REQ_ICON = 6
const val REQ_RECONFIG = 7
const val REQ_DOC = 8
const val REQ_PERMISSION = 9 // requestPermissions only: it opens no other app's screen
const val REQ_HOME = 10
const val REQ_ACTION_SHORTCUT = 11
const val REQ_VOICE = 12
const val REQ_SAVE_APK = 13
const val REQ_BACKUP_FOLDER = 14
const val REQ_IMPORT_BOOKMARKS = 15

/** data key: home's open hand-off ([HandOff.encode]). */
const val HAND_OFF = "handOff"

/**
 * How long a hand-off with no answer is kept once home is back. The answer always lands before home resumes, so only
 * one that will never come (the phone restarted, or the other app was killed, while it was open) waits this long.
 */
const val HANDOFF_MAX_AGE = 30 * 60_000L

/** How a hand-off ended: its answer came, the other app said no (or Back), it never opened, or it was given up. */
enum class HandOffEnd {
    DELIVERED,
    CANCELLED,
    FAILED,
    EXPIRED,
}

/** One hand-off to another app that waits for its answer: [code] says what for, [payload] what the answer needs. */
data class HandOff(val code: Int, val payload: String = "", val at: Long = 0L) {
    fun encode() = "$code $at $payload"

    companion object {
        fun decode(s: String?): HandOff? {
            val parts = s?.split(" ", limit = 3) ?: return null
            val code = parts[0].toIntOrNull() ?: return null
            val at = parts.getOrNull(1)?.toLongOrNull() ?: return null
            return HandOff(code, parts.getOrElse(2) { "" }, at)
        }
    }
}

/**
 * The one hand-off an activity has open (#297, #298). It is recorded only once the other app's screen opened, kept by
 * [write] (home's in its data, so it outlives the process: MainActivity is stateNotNeeded), and every way it ends goes
 * to [ended] once: the answer ([result]), a launch that throws ([start]), a newer hand-off, or [expire].
 */
class HandOffs(
    private val read: () -> String?,
    private val write: (String?) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    private val ended: (HandOff, HandOffEnd, Intent?) -> Unit,
) {
    val current: HandOff?
        get() = HandOff.decode(read())

    /**
     * Runs [launch] and records the hand-off once it returned. A throw ends it at once (FAILED) and gives false. One
     * still open was never answered and won't be now: it is given up first.
     */
    fun start(code: Int, payload: String = "", launch: () -> Unit): Boolean {
        current?.let { end(it, HandOffEnd.EXPIRED, null) }
        val h = HandOff(code, payload, now())
        try {
            launch()
        } catch (_: Exception) {
            ended(h, HandOffEnd.FAILED, null)
            return false
        }
        write(h.encode())
        return true
    }

    /** onActivityResult. An answer for nothing open (given up, or another activity's) is dropped. */
    fun result(code: Int, ok: Boolean, data: Intent?) {
        val h = current?.takeIf { it.code == code } ?: return
        end(h, if (ok) HandOffEnd.DELIVERED else HandOffEnd.CANCELLED, data)
    }

    /** onResume, after any answer has landed: gives up a hand-off no answer came for in [HANDOFF_MAX_AGE]. */
    fun expire() {
        current?.takeIf { now() - it.at > HANDOFF_MAX_AGE }?.let { end(it, HandOffEnd.EXPIRED, null) }
    }

    private fun end(h: HandOff, how: HandOffEnd, data: Intent?) {
        write(null)
        ended(h, how, data)
    }
}

/**
 * Persists [value] for home's open hand-off (#297): a non-null record is committed synchronously so it survives a
 * process kill right after launching the other app, falling back to an async write on commit failure so in-memory state
 * stays intact rather than rolling back to null. Clearing ([value] == null) uses an async write so returning from
 * another app never blocks the UI thread on fsync or rolls a finished hand-off back into memory.
 */
fun persistHandOff(
    value: String?,
    syncWrite: (String) -> Unit,
    asyncWrite: (String?) -> Unit,
    onSyncFailure: (Throwable) -> Unit = {},
) {
    if (value == null) {
        asyncWrite(null)
        return
    }
    runCatching { syncWrite(value) }
        .onFailure { e ->
            onSyncFailure(e)
            asyncWrite(value)
        }
}

/** Opens [intent] for its answer, as hand-off [code]. False when nothing could open it. */
@Suppress("DEPRECATION")
fun HandOffs.launch(activity: Activity, code: Int, intent: Intent, payload: String = "") =
    start(code, payload) { activity.startActivityForResult(intent, code) }

/**
 * Opens widget [id]'s own setup screen for its answer; AppWidgetHost starts it with startIntentSenderForResult. When
 * that fails, falls back to launching [configure] directly only for the personal profile so a secondary/work [profile]
 * widget never mislaunches the personal profile's configure activity (#40).
 */
@Suppress("DEPRECATION")
fun HandOffs.launchWidgetSetup(
    activity: Activity,
    host: AppWidgetHost,
    id: Int,
    code: Int,
    payload: String = "",
    configure: ComponentName? = null,
    profile: android.os.UserHandle? = null,
) =
    start(code, payload) {
        try {
            host.startAppWidgetConfigureActivityForResult(activity, id, 0, code, balActivityOptions())
        } catch (e: Exception) {
            if (configure == null || (profile != null && profile != android.os.Process.myUserHandle())) throw e
            activity.startActivityForResult(
                Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                    .setComponent(configure)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
                code,
                balActivityOptions(),
            )
        }
    }
