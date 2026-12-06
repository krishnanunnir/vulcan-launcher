package dev.vulcanlauncher

import android.accessibilityservice.AccessibilityService
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent

/** Notification access (the user turns it on): keeps the active notifications for badges and the long-press menu. */
class BadgeService : NotificationListenerService() {
    companion object {
        var instance: BadgeService? = null
        /** Package → its notifications that badge (see [badges]). */
        var byPackage: Map<String, List<StatusBarNotification>> = emptyMap()
        /** Called with the packages whose notifications changed. */
        var onChange: (Set<String>) -> Unit = {}
    }

    private val um by lazy { getSystemService(android.os.UserManager::class.java) }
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

    /**
     * Launcher3's rule: ongoing notifications badge too (Sunup's foreground service, #82), except on the legacy
     * "Miscellaneous" channel; the channel's "Show dot" switch, group summaries and empty notifications don't.
     */
    private fun badges(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification ?: return false
        if (n.flags and android.app.Notification.FLAG_GROUP_SUMMARY != 0) return false
        if (currentRanking?.getRanking(sbn.key, ranking) == true) {
            if (!ranking.canShowBadge()) return false
            if (ranking.channel?.id == android.app.NotificationChannel.DEFAULT_CHANNEL_ID && !sbn.isClearable)
                return false
        } else if (!sbn.isClearable) return false
        val extras = n.extras ?: return false
        return runCatching {
                !(extras.getCharSequence(android.app.Notification.EXTRA_TITLE).isNullOrEmpty() &&
                    extras.getCharSequence(android.app.Notification.EXTRA_TEXT).isNullOrEmpty())
            }
            .getOrDefault(false)
    }

    private fun refresh() {
        val old = byPackage
        byPackage =
            runCatching { activeNotifications.orEmpty() }
                .getOrDefault(emptyArray())
                .filter(::badges)
                // A profile's notifications under "pkg#serial" (AppRepo.badgeKey), the personal ones under the package
                // alone.
                .groupBy {
                    if (it.user == android.os.Process.myUserHandle()) it.packageName
                    else "${it.packageName}#${um.getSerialNumberForUser(it.user)}"
                }
        // As Launcher3's notification dots: only the packages that changed get redrawn.
        fun ids(m: Map<String, List<StatusBarNotification>>, p: String) = m[p]?.map { it.key to it.postTime }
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
