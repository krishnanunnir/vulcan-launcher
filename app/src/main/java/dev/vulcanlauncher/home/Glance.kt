package dev.vulcanlauncher.home

import android.Manifest
import android.app.AlarmManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.PersistableBundle
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import dev.vulcanlauncher.BadgeService
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.OTP_TTL_MS
import dev.vulcanlauncher.model.nextAlarmWithinWindow
import dev.vulcanlauncher.ui.text
import java.util.Date

// The clock: a home item showing the time, date and one line of status (the glance).

/**
 * The clock item's view. Appliance: a large light clock over a printed legend (date · status); otherwise the date over
 * a status line ("glanceStyle" picks either). The big clock grows with the item, like a clock widget. The date or clock
 * opens the calendar or clock; the status line is filled by [Glance.update]. A long-press anywhere on it is the item's
 * own (move, resize, remove).
 */
fun MainActivity.clockView() =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.BOTTOM
        val big =
            when (looks.str("glanceStyle")) {
                "clock" -> true
                "date" -> false
                else -> m3.housing
            }
        tag = big
        val box = this
        // A part held is the box held: the box buzzes as Haptic feedback says, so the part doesn't as well.
        fun View.holdsBox() {
            isHapticFeedbackEnabled = false
            setOnLongClickListener { box.performLongClick() }
        }
        setPadding((16 * dp).toInt(), (4 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
        val color = looks.color("labelColor")
        fun TextView.look() = apply { if (looks.on("labelShadow")) setShadowLayer(4 * dp, 0f, dp, 0x66000000) }
        val calendar = {
            runCatching {
                startActivity(
                    Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            Unit
        }
        if (big) {
            addView(
                TextClock(context).apply {
                    format12Hour = "h:mm"
                    format24Hour = "HH:mm"
                    setAutoSizeTextTypeUniformWithConfiguration(20, 200, 2, android.util.TypedValue.COMPLEX_UNIT_SP)
                    gravity = Gravity.START or Gravity.BOTTOM
                    maxLines = 1
                    letterSpacing = -0.02f
                    includeFontPadding = false
                    setTextColor(color)
                    typeface = android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)
                    look()
                    setOnClickListener {
                        runCatching {
                            startActivity(
                                Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    }
                    holdsBox()
                },
                LinearLayout.LayoutParams(-1, 0, 1f),
            )
        }
        // Appliance: date and status on one printed legend line ("MON 19 OCT · CHARGED"); otherwise two lines.
        val legend = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        legend.addView(
            TextClock(context).apply {
                if (big) {
                    format12Hour = datePattern("EEEdMMM")
                    format24Hour = format12Hour
                    textSize = 13f
                    letterSpacing = 0.12f
                    isAllCaps = true
                    setPadding(0, (6 * dp).toInt(), 0, 0)
                } else {
                    format12Hour = datePattern("EEEEdMMMM")
                    format24Hour = format12Hour
                    textSize = 22f
                }
                maxLines = 1
                setTextColor(color)
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                look()
                setOnClickListener { calendar() }
                holdsBox()
            },
            LinearLayout.LayoutParams(-2, -2),
        )
        if (big) addView(legend, LinearLayout.LayoutParams(-2, -2))
        else addView(legend.getChildAt(0).also { legend.removeAllViews() })
        (if (big) legend else this).addView(
            TextView(context).apply {
                tag = "status"
                textSize = if (big) 13f else 15f
                if (big) {
                    letterSpacing = 0.12f
                    isAllCaps = true
                    typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                    setPadding(0, (6 * dp).toInt(), 0, 0)
                } else setPadding(0, (2 * dp).toInt(), 0, 0)
                setTextColor(if (big) color else color and 0xFFFFFF or 0xD9000000.toInt())
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                look()
                holdsBox()
            },
            LinearLayout.LayoutParams(-2, -2),
        )
    }

/** The clock views on home, from [MainActivity.views]. */
val MainActivity.clocks
    get() = views.filterKeys { it.isClock }.values

/**
 * One worker for the glance line's lookups (a media-session and a calendar query), which are binder and provider calls.
 */
private val glanceWorker =
    java.util.concurrent
        .ThreadPoolExecutor(
            1,
            1,
            10L,
            java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.LinkedBlockingQueue(),
        ) { r ->
            Thread(r, "vulcan-glance").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
        }
        .apply { allowCoreThreadTimeOut(true) }

/** The clock's status line (the glance). Home keeps one, as `glance`. */
class Glance(private val a: MainActivity) {
    /** The last answer. */
    private var status: Pair<String, (() -> Unit)?>? = null

    /** The number of the latest lookup. */
    @Volatile private var asked = 0
    private var expiryTask: Runnable? = null

    /**
     * Refreshes the glance status line: live OTP, media playing, active timer, next event today, next alarm within 24h,
     * else charging, else nothing. The last answer is shown at once (a clock just rendered keeps its line), and the new
     * one is looked up off the UI thread.
     */
    fun update() {
        if (a.clocks.isEmpty()) return
        show(status)
        val mine = ++asked
        glanceWorker.execute {
            if (asked != mine) return@execute // a newer update is queued behind this one
            val s = runCatching { a.glanceStatus() }.getOrNull()
            val otpLeftMs =
                BadgeService.currentOtp()?.let {
                    (it.postTime + OTP_TTL_MS - System.currentTimeMillis()).coerceAtLeast(1L)
                }
            a.runOnUiThread {
                if (asked == mine && !a.isDestroyed) {
                    status = s
                    show(s)
                    expiryTask?.let(a::cancelLater)
                    expiryTask = otpLeftMs?.let { ms -> a.later(ms + 500L) { update() } }
                }
            }
        }
    }

    private fun show(status: Pair<String, (() -> Unit)?>?) {
        val (text, tap) = status ?: (null to null)
        for (c in a.clocks) {
            val line = c.findViewWithTag<TextView>("status") ?: continue
            line.text = if (text != null && c.tag == true) " · $text" else text
            line.visibility = if (text == null) View.GONE else View.VISIBLE
            line.setOnClickListener(tap?.let { f -> View.OnClickListener { f() } })
        }
    }
}

/** Copies a verification code to the clipboard, marking it sensitive on Android 13+ so the system hides it. */
internal fun copyOtpToClipboard(context: Context, code: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    val clip = ClipData.newPlainText(context.getString(R.string.now_otp_title), code)
    if (Build.VERSION.SDK_INT >= 33) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    cm.setPrimaryClip(clip)
}

/** Formats the next scheduled alarm when it rings within 24 hours, paired with its open action. */
internal fun MainActivity.nextAlarmInfo(): Pair<String, () -> Unit>? {
    val alarm = runCatching { getSystemService(AlarmManager::class.java)?.nextAlarmClock }.getOrNull() ?: return null
    if (!nextAlarmWithinWindow(alarm.triggerTime, System.currentTimeMillis())) return null
    val timeText = android.text.format.DateFormat.getTimeFormat(this).format(Date(alarm.triggerTime))
    val open: () -> Unit = {
        val sent = alarm.showIntent?.let { runCatching { it.sendAllowed() }.isSuccess } == true
        if (!sent)
            runCatching { startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    return timeText to open
}

private fun MainActivity.glanceStatus(): Pair<String, (() -> Unit)?>? {
    // Live OTP (strictly in-memory for 2 min via opt-in NotificationListenerService).
    BadgeService.currentOtp()?.let { otp ->
        return getString(R.string.glance_otp, otp.code) to
            {
                copyOtpToClipboard(this, otp.code)
                BadgeService.dismissOtp(otp.key)
                toast(R.string.otp_copied, otp.code)
                glance.update()
            }
    }
    // Media sessions are readable only with notification access (the badge service).
    runCatching {
        getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(this, BadgeService::class.java))
            .firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
    }
        .getOrNull()
        ?.let { c ->
            val md = c.metadata
            val what =
                listOfNotNull(
                        md?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE),
                        md?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST),
                    )
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                    .ifEmpty { getString(R.string.now_playing) }
            val action = c.sessionActivity
            return "♪  $what" to
                {
                    action?.let { runCatching { it.sendAllowed() } }
                    Unit
                }
        }
    // Active timer or stopwatch from ongoing clock notifications (uses existing NotificationListenerService).
    BadgeService.activeTimer()?.let { (reading, intent) ->
        return "⏱  $reading" to
            intent?.let { pi ->
                {
                    runCatching { pi.sendAllowed() }
                    Unit
                }
            }
    }
    if (granted(Manifest.permission.READ_CALENDAR))
        runCatching {
            val now = System.currentTimeMillis()
            val endOfDay =
                java.util.Calendar.getInstance()
                    .apply {
                        set(java.util.Calendar.HOUR_OF_DAY, 23)
                        set(java.util.Calendar.MINUTE, 59)
                        set(java.util.Calendar.SECOND, 59)
                    }
                    .timeInMillis
            val uri =
                CalendarContract.Instances.CONTENT_URI.buildUpon()
                    .also {
                        ContentUris.appendId(it, now)
                        ContentUris.appendId(it, endOfDay)
                    }
                    .build()
            contentResolver
                .query(
                    uri,
                    arrayOf(
                        CalendarContract.Instances.EVENT_ID,
                        CalendarContract.Instances.TITLE,
                        CalendarContract.Instances.BEGIN,
                    ),
                    "${CalendarContract.Instances.ALL_DAY}=0 AND ${CalendarContract.Instances.VISIBLE}=1 AND ${CalendarContract.Instances.SELF_ATTENDEE_STATUS}!=${CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED} AND ${CalendarContract.Instances.END}>?",
                    arrayOf(now.toString()),
                    "${CalendarContract.Instances.BEGIN} ASC",
                )
                ?.use { c ->
                    if (c.moveToFirst()) {
                        val id = c.getLong(0)
                        val at =
                            if (c.getLong(2) <= now) getString(R.string.now_now)
                            else android.text.format.DateFormat.getTimeFormat(this).format(Date(c.getLong(2)))
                        return "$at  ${c.getString(1) ?: ""}" to
                            {
                                runCatching {
                                    startActivity(
                                        Intent(
                                                Intent.ACTION_VIEW,
                                                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id),
                                            )
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                                Unit
                            }
                    }
                }
        }
    // Next alarm within 24 hours (AlarmManager.getNextAlarmClock requires no permission).
    nextAlarmInfo()?.let { (timeText, open) ->
        return "⏰  $timeText" to open
    }
    val b = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
    val level =
        b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) * 100 /
            maxOf(1, b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100))
    return when (b.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)) {
        android.os.BatteryManager.BATTERY_STATUS_CHARGING -> getString(R.string.charging, level) to null
        android.os.BatteryManager.BATTERY_STATUS_FULL -> getString(R.string.charged) to null
        else -> null
    }
}
