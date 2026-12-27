package dev.vulcanlauncher.home

import android.app.Notification
import android.content.pm.LauncherApps
import android.graphics.drawable.Drawable
import android.os.Build
import android.service.notification.StatusBarNotification
import dev.vulcanlauncher.BadgeService
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.badgeCount
import dev.vulcanlauncher.icons.IconImage
import dev.vulcanlauncher.model.BadgeMode
import dev.vulcanlauncher.model.badgeMode

/**
 * The face a dynamic badge shows, from the first of [tries] that has one, in order: who the notification is from (a
 * chat's sender), then its conversation, then its large icon. Null: the badge shows the count instead (#277).
 */
fun <T : Any> badgeFace(vararg tries: () -> T?): T? = tries.firstNotNullOfOrNull { runCatching(it).getOrNull() }

/** Notification badges on home's and the drawer's icons. Home keeps one, as `badges`. */
class Badges(private val a: MainActivity) {
    /** [pkgs]: redraw only icons badged by these packages; null redraws all. */
    fun update(pkgs: Set<String>? = null) {
        val on = a.looks.badgeMode().shows
        // Faces of notifications that are gone: their key and post time won't come back.
        val live = BadgeService.byPackage.values.flatMapTo(HashSet()) { list -> list.map(::faceKey) }
        icons.keys.retainAll(live)
        noFace.retainAll(live)
        for (v in a.iconViews) if (pkgs == null || v.badgeKey.split("|").any { it.substringBefore('/') in pkgs })
            show(v.image, if (on) v.badgeKey else "")
    }

    /**
     * Each notification's dynamic badge face, by [faceKey]: its key and when it was posted, the inputs of [face]. A new
     * message (a new sender) is a new post, so it is read again; anything else is read once, not on every bind.
     * Notifications with no face are tracked in [noFace] so failed lookups don't retry Binder IPC on every bind.
     */
    private val icons = HashMap<String, Drawable>()
    private val noFace = HashSet<String>()

    private fun faceKey(n: StatusBarNotification) = "${n.key}@${n.postTime}"

    fun show(image: IconImage, keys: String) {
        if (keys.isEmpty()) {
            image.badgeCount = 0
            image.badgeIcon = null
            return
        }
        val dynamic = a.looks.badgeMode() == BadgeMode.DYNAMIC
        val hidden = a.repo.hiddenBadges
        val distinct = keys.split("|").filterTo(LinkedHashSet()) { it.isNotEmpty() }
        val appKeys = distinct.filterTo(HashSet()) { '/' !in it }
        var count = 0
        var newest: StatusBarNotification? = null
        for (k in distinct) {
            val slash = k.indexOf('/')
            val pkgKey = if (slash >= 0) k.substring(0, slash) else k
            val shortcutId = if (slash >= 0) k.substring(slash + 1) else null
            // If a folder already holds the parent app, don't double-count its pinned shortcut too.
            if (shortcutId != null && pkgKey in appKeys) continue
            if (pkgKey in hidden) continue
            val all = BadgeService.byPackage[pkgKey] ?: continue
            val list = if (shortcutId != null) all.filter { it.notification?.shortcutId == shortcutId } else all
            if (list.isEmpty()) continue
            count += list.sumOf { it.badgeCount() }
            for (n in list) {
                if (newest == null || n.postTime > newest.postTime) newest = n
            }
        }
        image.badgeCount = count
        image.badgeIcon =
            if (dynamic)
                newest?.let { n ->
                    val fk = faceKey(n)
                    icons[fk]
                        ?: if (fk in noFace) null
                        else
                            face(n)?.also { icons[fk] = it }
                                ?: run {
                                    noFace += fk
                                    null
                                }
                }
            else null
    }

    private fun face(sbn: StatusBarNotification): Drawable? {
        val n = sbn.notification ?: return null
        return badgeFace(
            { sender(n)?.loadDrawable(a) },
            { conversation(sbn, n) },
            { n.getLargeIcon()?.loadDrawable(a) },
        )
    }

    /** The newest message's sender's picture, in a MessagingStyle chat. */
    private fun sender(n: Notification): android.graphics.drawable.Icon? {
        if (Build.VERSION.SDK_INT < 30) return null
        val raw = n.extras?.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return null
        return Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw).asReversed().firstNotNullOfOrNull {
            it.senderPerson?.icon
        }
    }

    /** The conversation shortcut's icon (a chat's avatar), which home may ask for as the default launcher. */
    private fun conversation(sbn: StatusBarNotification, n: Notification): Drawable? {
        val id = n.shortcutId ?: return null
        var flags =
            LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
        if (Build.VERSION.SDK_INT >= 30) flags = flags or LauncherApps.ShortcutQuery.FLAG_MATCH_CACHED
        val q = LauncherApps.ShortcutQuery().setPackage(sbn.packageName).setShortcutIds(listOf(id)).setQueryFlags(flags)
        val info = a.launcherApps.getShortcuts(q, sbn.user)?.firstOrNull() ?: return null
        return a.launcherApps.getShortcutIconDrawable(info, a.resources.displayMetrics.densityDpi)
    }

    /** Forgets the loaded badge faces, under memory pressure. */
    fun clear() {
        icons.clear()
        noFace.clear()
    }
}
