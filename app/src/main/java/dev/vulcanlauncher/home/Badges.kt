package dev.vulcanlauncher.home

import android.graphics.drawable.Drawable
import dev.vulcanlauncher.BadgeService
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.icons.IconImage
import dev.vulcanlauncher.model.BadgeMode
import dev.vulcanlauncher.model.badgeMode

/** Notification badges on home's and the drawer's icons. Home keeps one, as `badges`. */
class Badges(private val a: MainActivity) {
    /** [pkgs]: redraw only icons badged by these packages; null redraws all. */
    fun update(pkgs: Set<String>? = null) {
        val on = a.looks.badgeMode().shows
        pkgs?.let { icons.keys.removeAll(it) }
        for (v in a.iconViews) if (pkgs == null || v.badgeKey.split("|").any { it in pkgs })
            show(v.image, if (on) v.badgeKey else "")
    }

    /** Each package's dynamic badge icon, loaded once per change rather than on every bind. */
    private val icons = HashMap<String, Drawable?>()

    fun show(image: IconImage, keys: String) {
        val parts = if (keys.isEmpty()) emptyList() else keys.split("|")
        val first = parts.firstNotNullOfOrNull { k -> BadgeService.byPackage[k]?.firstOrNull()?.let { k to it } }
        image.badgeCount = parts.sumOf { BadgeService.byPackage[it]?.size ?: 0 }
        image.badgeIcon =
            if (a.looks.badgeMode() == BadgeMode.DYNAMIC)
                first?.let { (k, n) ->
                    icons.getOrPut(k) { runCatching { n.notification?.getLargeIcon()?.loadDrawable(a) }.getOrNull() }
                }
            else null
    }

    /** Forgets the loaded badge icons, for a rebuild. */
    fun clear() = icons.clear()
}
