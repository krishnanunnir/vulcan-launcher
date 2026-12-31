package dev.vulcanlauncher

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import android.view.accessibility.AccessibilityEvent

private const val TELECOM_PKG = "com.android.server.telecom"
private const val PHONE_PKG = "com.android.phone"

// Icon type constants from android.graphics.drawable.Icon, duplicated as raw ints so JVM unit tests can exercise the
// logic without the framework class (#277).
internal const val ICON_TYPE_RESOURCE = 2
internal const val ICON_TYPE_URI = 4
internal const val ICON_TYPE_URI_ADAPTIVE_BITMAP = 6

/**
 * Whether an icon of [type] may need the posting package's context rather than the launcher's (#277): resource and URI
 * icons resolve against the package that defined them.
 */
internal fun iconNeedsPackageContext(type: Int): Boolean =
    type == ICON_TYPE_RESOURCE || type == ICON_TYPE_URI || type == ICON_TYPE_URI_ADAPTIVE_BITMAP

/**
 * Extras keys that can carry a sender avatar as a fallback when getLargeIcon() is null (#277), in the order tried.
 * Deliberately excludes `android.picture` (BigPictureStyle attachments are full-res photos, not sender avatars).
 */
internal val AVATAR_EXTRA_KEYS: List<String> = listOf("android.largeIcon", "android.largeIcon.big")

/** Whether a MessagingStyle message's [senderKey]/[senderName] matches the local user (`EXTRA_MESSAGING_PERSON`). */
internal fun isSelfSender(selfKey: String?, selfName: String?, senderKey: String?, senderName: String?): Boolean =
    when {
        !selfKey.isNullOrEmpty() && !senderKey.isNullOrEmpty() -> selfKey == senderKey
        !selfName.isNullOrEmpty() && !senderName.isNullOrEmpty() -> selfName == senderName
        else -> false
    }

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

/**
 * Whether a notification passes the group-summary filter: a [Notification.FLAG_GROUP_SUMMARY] is suppressed only when
 * at least one child notification in the same [groupKey] is present (otherwise standalone summaries like "5 new emails"
 * would never badge).
 */
internal fun keepGroupSummary(
    isGroupSummary: Boolean,
    groupKey: String?,
    groupsWithChildren: Set<String>,
): Boolean = !isGroupSummary || groupKey == null || groupKey !in groupsWithChildren

/** Notification access (the user turns it on): keeps the active notifications for badges and the long-press menu. */
class BadgeService : NotificationListenerService() {
    companion object {
        private val stateLock = Any()
        @Volatile var instance: BadgeService? = null
        /** Package → its notifications that badge (see [badges]). */
        @Volatile var byPackage: Map<String, List<StatusBarNotification>> = emptyMap()
        /** Called with the packages whose notifications changed. */
        @Volatile var onChange: (Set<String>) -> Unit = {}

        /** Asks Android to rebind the listener if notification access is granted but the OS dropped the binding. */
        fun rebindIfDropped(context: Context) {
            if (instance != null) return
            val cn = ComponentName(context, BadgeService::class.java)
            val enabled = runCatching {
                Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            }
                .getOrDefault("")
            val full = cn.flattenToString()
            val short = cn.flattenToShortString()
            if (enabled.split(':').any { it == full || it == short }) {
                runCatching { requestRebind(cn) }
            }
        }
    }

    private val um by lazy { getSystemService(android.os.UserManager::class.java) }
    private val telecom by lazy { getSystemService(TelecomManager::class.java) }
    private val workerThread = HandlerThread("vulcan-badges").apply { start() }
    private val worker = Handler(workerThread.looper)
    private val refreshNow = Runnable { refresh() }

    override fun onCreate() {
        CrashLog.install(applicationContext)
        super.onCreate()
    }

    override fun onListenerConnected() {
        synchronized(stateLock) { instance = this }
        worker.removeCallbacks(refreshNow)
        worker.post(refreshNow)
    }

    override fun onListenerDisconnected() {
        worker.removeCallbacks(refreshNow)
        val old =
            synchronized(stateLock) {
                if (instance !== this) return
                instance = null
                byPackage.keys.also { byPackage = emptyMap() }
            }
        onChange(old)
        rebindIfDropped(this)
    }

    override fun onDestroy() {
        worker.removeCallbacks(refreshNow)
        workerThread.quitSafely()
        synchronized(stateLock) { if (instance === this) instance = null }
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = scheduleRefresh()

    override fun onNotificationRemoved(sbn: StatusBarNotification) = scheduleRefresh()

    override fun onNotificationRankingUpdate(rankingMap: RankingMap) = scheduleRefresh()

    private fun scheduleRefresh() {
        worker.removeCallbacks(refreshNow)
        worker.postDelayed(refreshNow, 100)
    }

    private val ranking = Ranking()

    private fun channelIdOf(sbn: StatusBarNotification): String? =
        if (currentRanking?.getRanking(sbn.key, ranking) == true) ranking.channel?.id else sbn.notification?.channelId

    /**
     * Launcher3's rule: ongoing notifications badge too (Sunup's foreground service, #82), except on the legacy
     * "Miscellaneous" channel; the channel's "Show dot" switch, group summaries with children and empty notifications
     * don't. System Telecom missed calls bypass Telecom's own `canShowBadge` (OEM skins often turn it off since Telecom
     * has no launcher icon, #257).
     */
    private fun badges(sbn: StatusBarNotification, groupsWithChildren: Set<String>): Boolean {
        val n = sbn.notification ?: return false
        val isSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0
        if (!keepGroupSummary(isSummary, sbn.groupKey, groupsWithChildren)) return false
        val hasRank = currentRanking?.getRanking(sbn.key, ranking) == true
        val chId = if (hasRank) ranking.channel?.id else n.channelId
        val missedCall = isTelecomMissedCall(sbn.packageName, sbn.isClearable, n.category, sbn.tag, chId)
        if (hasRank) {
            if (!missedCall && !ranking.canShowBadge()) return false
            if (chId == android.app.NotificationChannel.DEFAULT_CHANNEL_ID && !sbn.isClearable) return false
        } else if (!sbn.isClearable) return false
        val extras = n.extras ?: return false
        return runCatching {
                !(extras.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank() &&
                    extras.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank())
            }
            .getOrDefault(false)
    }

    private fun refresh() {
        if (instance !== this) return
        val defaultDialer = runCatching { telecom?.defaultDialerPackage }.getOrNull()?.takeIf { it.isNotEmpty() }
        // Keep the last good badges on a transient binder error rather than wiping all dots.
        val active =
            runCatching { activeNotifications }
                .getOrElse {
                    return
                } ?: return
        val groupsWithChildren = HashSet<String>()
        for (sbn in active) {
            val n = sbn.notification ?: continue
            if (n.flags and Notification.FLAG_GROUP_SUMMARY == 0) {
                sbn.groupKey?.let(groupsWithChildren::add)
            }
        }
        val next =
            active
                .filter { badges(it, groupsWithChildren) }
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
        val changed =
            synchronized(stateLock) {
                if (instance !== this) return
                val old = byPackage
                byPackage = next
                (old.keys + next.keys).filterTo(HashSet()) { ids(old, it) != ids(next, it) }
            }
        onChange(changed)
    }
}

/**
 * Accessibility service (the user turns it on): only used to perform global actions such as screen lock and recents.
 */
class ActionService : AccessibilityService() {
    companion object {
        var instance: ActionService? = null
    }

    override fun onCreate() {
        CrashLog.install(applicationContext)
        super.onCreate()
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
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

/**
 * Quick Settings tile (user-added from the Android Quick Settings editor): opens Vulcan Search from any app without
 * requiring an overlay permission.
 */
class SearchTileService : android.service.quicksettings.TileService() {
    override fun onCreate() {
        CrashLog.install(applicationContext)
        super.onCreate()
    }

    override fun onStartListening() {
        qsTile?.apply {
            state = android.service.quicksettings.Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        val intent =
            android.content
                .Intent(this, EntryActivity::class.java)
                .setAction(EntryActivity.OPEN_SEARCH)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            val pi =
                android.app.PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
                )
            startActivityAndCollapse(pi)
        } else {
            // Before API 34 the Intent form is the only one; lint's check ignores the version guard.
            @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated") @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
