package dev.vulcanlauncher

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import android.view.accessibility.AccessibilityEvent
import dev.vulcanlauncher.home.balActivityOptions
import dev.vulcanlauncher.model.LiveOtp
import dev.vulcanlauncher.model.extractOtpCode
import dev.vulcanlauncher.model.extractTimerText
import dev.vulcanlauncher.model.isLiveOtp

private const val TELECOM_PKG = "com.android.server.telecom"
private const val PHONE_PKG = "com.android.phone"

/**
 * How many unread items one notification represents (#257): its explicit [Notification.number] when set (as Launcher3's
 * DotInfo), else the incoming message count from a MessagingStyle's [Notification.EXTRA_MESSAGES] (so five WhatsApp
 * messages in one chat count as 5, not 1), else 1.
 */
internal fun notificationCount(number: Int, messageCount: Int): Int =
    when {
        number > 0 -> number
        messageCount > 0 -> messageCount
        else -> 1
    }

/**
 * Whether [pkg]'s notification is a system-posted missed call (or voicemail) that belongs on the user's default dialer
 * when that dialer doesn't post its own missed-call notifications (such as Fossify Phone, #257). Ongoing calls are
 * non-clearable and stay excluded.
 */
internal fun isTelecomMissedCall(
    pkg: String,
    clearable: Boolean,
    category: String?,
    tag: String?,
    channelId: String?,
): Boolean {
    if (!clearable) return false
    if (pkg == TELECOM_PKG) return true
    if (pkg != PHONE_PKG) return false
    return category == "missed_call" ||
        tag?.contains("missed", ignoreCase = true) == true ||
        channelId?.contains("missed", ignoreCase = true) == true ||
        channelId?.contains("voicemail", ignoreCase = true) == true
}

/** Package an active notification badges: routes system Telecom missed calls to [defaultDialer] when set (#257). */
internal fun badgePackage(
    pkg: String,
    defaultDialer: String?,
    clearable: Boolean,
    category: String?,
    tag: String?,
    channelId: String?,
): String =
    if (!defaultDialer.isNullOrEmpty() && isTelecomMissedCall(pkg, clearable, category, tag, channelId)) defaultDialer
    else pkg

/** Unread count carried by one active notification (see [notificationCount]). */
@Suppress("DEPRECATION")
internal fun StatusBarNotification.badgeCount(): Int {
    val n = notification ?: return 1
    if (n.number > 0) return n.number
    val msgs = runCatching {
        val extras = n.extras ?: return@runCatching 0
        val raw = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return@runCatching 0
        if (raw.isEmpty()) return@runCatching 0
        val self =
            if (Build.VERSION.SDK_INT >= 28) extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON) as? Person
            else null
        var count = 0
        for (item in raw) {
            val b = item as? Bundle ?: continue
            if (self != null && Build.VERSION.SDK_INT >= 28) {
                val sender = b.getParcelable("sender_person") as? Person
                if (sender != null && samePerson(self, sender)) continue
            }
            count++
        }
        count
    }
        .getOrDefault(0)
    return notificationCount(n.number, msgs)
}

private fun samePerson(a: Person, b: Person): Boolean {
    if (Build.VERSION.SDK_INT < 28) return false
    val ak = a.key
    val bk = b.key
    if (!ak.isNullOrEmpty() && !bk.isNullOrEmpty()) return ak == bk
    val an = a.name?.toString()
    val bn = b.name?.toString()
    return !an.isNullOrEmpty() && an == bn
}

/** Whether a notification action accepts an inline direct reply via [RemoteInput]. */
fun Notification.Action.hasRemoteInput(): Boolean = !remoteInputs.isNullOrEmpty()

/** Sends an inline quick reply for a notification [action] without opening the source app. */
fun sendNotificationReply(context: Context, action: Notification.Action, replyText: String): Boolean {
    val inputs = action.remoteInputs?.takeIf { it.isNotEmpty() } ?: return false
    val pi = action.actionIntent ?: return false
    val results = Bundle().apply { for (input in inputs) putCharSequence(input.resultKey, replyText) }
    val fillIn = Intent()
    RemoteInput.addResultsToIntent(inputs, fillIn, results)
    return runCatching {
        val opts = balActivityOptions()
        if (opts != null && Build.VERSION.SDK_INT >= 34) pi.send(context, 0, fillIn, null, null, null, opts)
        else pi.send(context, 0, fillIn)
    }
        .isSuccess
}

/** Notification access (the user turns it on): keeps active notifications in memory for badges, Glance and Now. */
class BadgeService : NotificationListenerService() {
    companion object {
        var instance: BadgeService? = null
        /** Package → its notifications that badge (see [badges]). */
        var byPackage: Map<String, List<StatusBarNotification>> = emptyMap()
        /** Active notifications kept strictly in memory (never written to disk). */
        @Volatile var activeAll: List<StatusBarNotification> = emptyList()
        /** Newest unexpired OTP extracted from an active notification (strictly in memory). */
        @Volatile private var liveOtp: LiveOtp? = null
        private val dismissedOtpKeys = LinkedHashSet<String>()
        /** Called with the packages whose notifications changed. */
        var onChange: (Set<String>) -> Unit = {}

        /** Returns the live verification code if still within [dev.vulcanlauncher.model.OTP_TTL_MS] and undismissed. */
        fun currentOtp(nowMs: Long = System.currentTimeMillis()): LiveOtp? {
            val otp = liveOtp
            return if (isLiveOtp(otp, nowMs, dismissedOtpKeys)) otp else null
        }

        /** Marks a live OTP key dismissed (e.g. after copying) and notifies home listeners. */
        fun dismissOtp(key: String) {
            synchronized(dismissedOtpKeys) {
                dismissedOtpKeys.add(key)
                while (dismissedOtpKeys.size > 32) {
                    val it = dismissedOtpKeys.iterator()
                    if (it.hasNext()) {
                        it.next()
                        it.remove()
                    }
                }
            }
            if (liveOtp?.key == key) liveOtp = null
            onChange(emptySet())
        }

        /** Active ongoing timer or stopwatch reading from clock notifications, paired with its tap intent. */
        fun activeTimer(elapsedRealtimeMs: Long = SystemClock.elapsedRealtime()): Pair<String, PendingIntent?>? {
            for (sbn in activeAll) {
                val n = sbn.notification ?: continue
                if (n.flags and Notification.FLAG_ONGOING_EVENT == 0) continue
                val extras = n.extras ?: continue
                val title = runCatching {
                    extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                }
                    .getOrNull()
                    .orEmpty()
                val body = runCatching {
                    extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                }
                    .getOrNull()
                    .orEmpty()
                val usesChrono = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
                val countDown =
                    Build.VERSION.SDK_INT >= 24 && extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false)
                val baseMs =
                    if (usesChrono && n.`when` > 0L) elapsedRealtimeMs + (n.`when` - System.currentTimeMillis()) else 0L
                val reading =
                    extractTimerText(sbn.packageName, title, body, baseMs, usesChrono, countDown, elapsedRealtimeMs)
                if (reading != null) return reading to n.contentIntent
            }
            return null
        }

        /** Newest clearable, non-summary notifications suitable for the Now page Notifications card. */
        fun activeInboxNotifications(max: Int = 4): List<StatusBarNotification> =
            activeAll
                .asSequence()
                .filter { sbn ->
                    val n = sbn.notification ?: return@filter false
                    if (!sbn.isClearable || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return@filter false
                    val extras = n.extras ?: return@filter false
                    runCatching {
                            !(extras.getCharSequence(Notification.EXTRA_TITLE).isNullOrEmpty() &&
                                extras.getCharSequence(Notification.EXTRA_TEXT).isNullOrEmpty())
                        }
                        .getOrDefault(false)
                }
                .sortedByDescending { it.postTime }
                .take(max)
                .toList()
    }

    private val um by lazy { getSystemService(android.os.UserManager::class.java) }
    private val telecom by lazy { getSystemService(TelecomManager::class.java) }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var refreshQueued = false
    private val refreshNow = Runnable {
        refreshQueued = false
        refresh()
    }

    override fun onListenerConnected() {
        instance = this
        refresh()
    }

    override fun onListenerDisconnected() {
        main.removeCallbacks(refreshNow)
        refreshQueued = false
        instance = null
        val old = byPackage.keys
        byPackage = emptyMap()
        activeAll = emptyList()
        liveOtp = null
        synchronized(dismissedOtpKeys) { dismissedOtpKeys.clear() }
        onChange(old)
    }

    override fun onDestroy() {
        main.removeCallbacks(refreshNow)
        refreshQueued = false
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = scheduleRefresh()

    override fun onNotificationRemoved(sbn: StatusBarNotification) = scheduleRefresh()

    override fun onNotificationRankingUpdate(rankingMap: RankingMap) = scheduleRefresh()

    private fun scheduleRefresh() {
        if (!refreshQueued) {
            refreshQueued = true
            main.postDelayed(refreshNow, 100)
        }
    }

    private val ranking = Ranking()

    private fun channelIdOf(sbn: StatusBarNotification): String? =
        if (currentRanking?.getRanking(sbn.key, ranking) == true) ranking.channel?.id else sbn.notification?.channelId

    /**
     * Launcher3's rule: ongoing notifications badge too (Sunup's foreground service, #82), except on the legacy
     * "Miscellaneous" channel; the channel's "Show dot" switch, group summaries and empty notifications don't. System
     * Telecom missed calls bypass Telecom's own `canShowBadge` (OEM skins often turn it off since Telecom has no
     * launcher icon, #257).
     */
    private fun badges(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification ?: return false
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        val hasRank = currentRanking?.getRanking(sbn.key, ranking) == true
        val chId = if (hasRank) ranking.channel?.id else n.channelId
        val missedCall = isTelecomMissedCall(sbn.packageName, sbn.isClearable, n.category, sbn.tag, chId)
        if (hasRank) {
            if (!missedCall && !ranking.canShowBadge()) return false
            if (chId == android.app.NotificationChannel.DEFAULT_CHANNEL_ID && !sbn.isClearable) return false
        } else if (!sbn.isClearable) return false
        val extras = n.extras ?: return false
        return runCatching {
                !(extras.getCharSequence(Notification.EXTRA_TITLE).isNullOrEmpty() &&
                    extras.getCharSequence(Notification.EXTRA_TEXT).isNullOrEmpty())
            }
            .getOrDefault(false)
    }

    private fun refresh() {
        val old = byPackage
        val defaultDialer = runCatching { telecom?.defaultDialerPackage }.getOrNull()?.takeIf { it.isNotEmpty() }
        val all = runCatching { activeNotifications.orEmpty().toList() }.getOrDefault(emptyList())
        activeAll = all
        val nowMs = System.currentTimeMillis()
        val dismissed = synchronized(dismissedOtpKeys) { dismissedOtpKeys.toSet() }
        liveOtp =
            all.asSequence()
                .filter { sbn ->
                    val n = sbn.notification ?: return@filter false
                    n.flags and Notification.FLAG_GROUP_SUMMARY == 0 && sbn.key !in dismissed
                }
                .sortedByDescending { it.postTime }
                .mapNotNull { sbn ->
                    val extras = sbn.notification?.extras ?: return@mapNotNull null
                    val title = runCatching {
                        extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                    }
                        .getOrNull()
                        .orEmpty()
                    val body = runCatching {
                        extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                    }
                        .getOrNull()
                        .orEmpty()
                    val code = extractOtpCode(title, body) ?: return@mapNotNull null
                    val sender = title.ifEmpty {
                        runCatching {
                                packageManager
                                    .getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0))
                                    .toString()
                            }
                            .getOrDefault(sbn.packageName)
                    }
                    LiveOtp(code, sender, sbn.key, sbn.postTime).takeIf { isLiveOtp(it, nowMs, dismissed) }
                }
                .firstOrNull()
        byPackage =
            all.filter(::badges)
                // A profile's notifications under "pkg#serial" (AppRepo.badgeKey), the personal ones under the package
                // alone; system Telecom missed calls route to the default dialer (#257).
                .groupBy { sbn ->
                    val pkg =
                        badgePackage(
                            sbn.packageName,
                            defaultDialer,
                            sbn.isClearable,
                            sbn.notification?.category,
                            sbn.tag,
                            channelIdOf(sbn),
                        )
                    if (sbn.user == android.os.Process.myUserHandle()) pkg
                    else "$pkg#${um.getSerialNumberForUser(sbn.user)}"
                }
        // As Launcher3's notification dots: only the packages that changed (including in-place count updates) redraw.
        fun ids(m: Map<String, List<StatusBarNotification>>, p: String) =
            m[p]?.map { Triple(it.key, it.postTime, it.badgeCount()) }
        onChange((old.keys + byPackage.keys).filterTo(HashSet()) { ids(old, it) != ids(byPackage, it) })
    }
}

/**
 * Accessibility service (the user turns it on): only used to perform global actions such as screen lock and recents.
 */
class ActionService : AccessibilityService() {
    companion object {
        var instance: ActionService? = null
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    // Destroyed without an unbind (the process's service torn down): no stale instance left for performGlobalAction.
    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}
}
