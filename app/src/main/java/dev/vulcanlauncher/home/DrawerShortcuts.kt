package dev.vulcanlauncher.home

import android.content.Intent
import android.view.View
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.LEGACY_INTENT
import dev.vulcanlauncher.model.URI_ACTION
import dev.vulcanlauncher.model.actionName
import dev.vulcanlauncher.model.drawerShortcutKey
import dev.vulcanlauncher.model.isDrawerShortcut
import dev.vulcanlauncher.model.urlAction
import dev.vulcanlauncher.model.withDrawerShortcut
import dev.vulcanlauncher.model.withoutDrawerShortcut
import dev.vulcanlauncher.settings.editItem

// Shortcuts that live in the app drawer instead of on home (#243): browser web apps, contacts and other pinned
// shortcuts, and the links Vulcan makes itself. They are one list under data.drawerShortcuts
// (model/DrawerShortcuts.kt), which the drawer, its search, the pin sync and backups all read from there.

/**
 * Whether drawer shortcut [i] belongs to a locked Private Space, unidentifiable profile, or removed profile, so it must
 * stay hidden from the drawer and search (#176, #179).
 */
fun MainActivity.isDrawerShortcutHidden(i: Item): Boolean {
    if (!i.isShortcut) return false
    val u = repo.userOfOrNull(i.user) ?: return true
    return repo.isProfileHidden(u)
}

/** A drawer shortcut's name: its own, or the one its shortcut or action has (empty when its profile is hidden). */
fun MainActivity.drawerShortcutLabel(i: Item): String {
    if (isDrawerShortcutHidden(i)) return ""
    return i.label.ifEmpty {
        if (i.isShortcut) repo.pinnedShortcut(i)?.shortLabel?.toString().orEmpty()
        else actionName(i.action, repo::appLabel)
    }
}

/**
 * Moves [item] off home into the app drawer (#243). Both lists count for [syncPins], so Android keeps its pinned
 * shortcut pinned while it moves; a link has no pin of its own.
 */
fun MainActivity.moveToDrawer(item: Item) {
    if (!isDrawerShortcut(item)) return
    store.saveDrawerShortcuts(withDrawerShortcut(store.drawerShortcuts(), item))
    if (item in items) editItems(redraw = false) { it.remove(item) }
    if (item.isShortcut) syncPins(item.pkg, item.user)
    drawerOrNull?.invalidate()
    render()
    toast(R.string.moved_to_drawer)
}

/** Puts a drawer shortcut back on home's first free spot, and out of the drawer (#243). */
fun MainActivity.addToHomeFromDrawer(item: Item) {
    if (!addItem(item.copy(page = 0, x = 0, y = 0, w = sub, h = sub))) return
    store.saveDrawerShortcuts(withoutDrawerShortcut(store.drawerShortcuts(), drawerShortcutKey(item)))
    drawerOrNull?.invalidate()
}

/** Takes a drawer shortcut out of the drawer; Android unpins its shortcut once nothing counts it. */
fun MainActivity.removeDrawerShortcut(item: Item) {
    store.saveDrawerShortcuts(withoutDrawerShortcut(store.drawerShortcuts(), drawerShortcutKey(item)))
    if (item.isShortcut) syncPins(item.pkg, item.user)
    drawerOrNull?.invalidate()
    toast(R.string.item_removed)
}

/** Edit for a drawer shortcut: its name and icon, written back into the drawer's own list (#243). */
fun MainActivity.editDrawerShortcut(item: Item) =
    editItem(
        item,
        swipes = false,
        replace = { new ->
            store.saveDrawerShortcuts(withDrawerShortcut(store.drawerShortcuts(), new))
            drawerOrNull?.invalidate()
        },
    )

/**
 * Launches a drawer shortcut, counting non-pinned links and closing the drawer only when the launch succeeds (#243).
 */
fun MainActivity.openDrawerShortcut(item: Item, v: View?) {
    val ok =
        when {
            item.isShortcut -> {
                val u = repo.userOfOrNull(item.user)
                if (u == null || repo.isProfileHidden(u)) {
                    toast(R.string.shortcut_unavailable)
                    false
                } else startShortcut(item.pkg, item.shortcutId, u, v)
            }
            item.action.startsWith(URI_ACTION) -> startIntentUri(item.action)
            item.action.startsWith(LEGACY_INTENT) -> startLegacyShortcut(item.action)
            item.action.startsWith("url:") ->
                urlAction(item.action)?.let { url ->
                    runCatching {
                        startActivity(
                            Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                        .onSuccess { leftForApp() }
                        .onFailure { toast(R.string.no_app_handles) }
                        .isSuccess
                } ?: false
            else -> false
        }
    if (!ok) return
    if (!item.isShortcut) store.countLaunch(drawerShortcutKey(item))
    if (looks.on("closeAfterLaunch")) drawerOrNull?.hide(animate = false)
}

/** The long-press menu of a drawer shortcut: Edit, Add to home (when unlocked), Remove (#243). */
fun MainActivity.drawerShortcutMenu(anchor: View, item: Item) {
    // Lined up with the icon horizontally, clear of its label vertically (matching HomeMenus.showPopup).
    val at =
        homeMenus.screenRect(anchor).apply {
            homeMenus.screenRect((anchor as? IconView)?.image ?: anchor).let {
                left = it.left
                right = it.right
            }
        }
    homeMenus.showMenu(at, narrow = true) {
        with(homeMenus) {
            val actions =
                ArrayList<Triple<String, String, () -> Unit>>().apply {
                    add(Triple("edit", getString(R.string.edit)) { editDrawerShortcut(item) })
                    if (!locked) add(Triple("add", getString(R.string.add_to_home)) { addToHomeFromDrawer(item) })
                    add(Triple("close", getString(R.string.remove)) { removeDrawerShortcut(item) })
                }
            addActions(actions, 4, emptySet())
        }
    }
}
