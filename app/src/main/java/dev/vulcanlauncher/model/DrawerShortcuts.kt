package dev.vulcanlauncher.model

// Shortcuts kept in the app drawer rather than on home (#243): browser web apps (PWAs), contacts and other shortcuts
// that Android only offers to pin to the home screen, and links that have no app icon of their own. They are stored as
// Items under one data key, so a backup carries them, and pinsByApp keeps their shortcuts pinned while they live here.

/** data key: items placed in the app drawer rather than on home (#243). */
const val DRAWER_SHORTCUTS = "drawerShortcuts"

/**
 * Whether [i] can live in the app drawer: a pinned shortcut, a website, a legacy shortcut or a custom Intent URI — the
 * things Android only offers to pin to the home screen.
 */
fun isDrawerShortcut(i: Item) =
    !i.folder &&
        !i.isWidget &&
        !i.isWidgetSlot &&
        !i.isClock &&
        (i.isShortcut || i.action.startsWith("url:") || i.action.startsWith(URI_ACTION) || legacyIntentCode(i.action))

/**
 * A drawer shortcut's key: its shortcut code, or its action code for a link. The drawer counts its launches under it
 * too, so a shortcut in the drawer sorts by use as an app does.
 */
fun drawerShortcutKey(i: Item) = if (i.isShortcut) shortcutCode(i.pkg, i.shortcutId, i.user) else i.action

/** [i] as the drawer stores it: its place on a home page means nothing there. */
fun asDrawerShortcut(i: Item) = i.copy(page = 0, x = 0, y = 0, w = 1, h = 1)

/**
 * The drawer shortcuts stored as [s] (data.drawerShortcuts, JSON as [itemsToJson] writes it): one per key, the last
 * written one winning as [withDrawerShortcut] leaves it, and anything that can't be read or doesn't belong in the
 * drawer left out.
 */
fun drawerShortcutsFromJson(s: String?): List<Item> =
    s?.takeIf { it.isNotBlank() }
        // fallback: a hand-edited or half-restored value that isn't a JSON list leaves the drawer without shortcuts
        ?.let { runCatching { itemsFromJson(it) }.getOrNull() }
        .orEmpty()
        .filter(::isDrawerShortcut)
        .reversed()
        .distinctBy(::drawerShortcutKey)
        .reversed()

fun drawerShortcutsToJson(items: List<Item>) = itemsToJson(items.map(::asDrawerShortcut))

/** [items] with [item] in place of the one of its key, or added at the end when it's new. */
fun withDrawerShortcut(items: List<Item>, item: Item): List<Item> =
    items.filterNot { drawerShortcutKey(it) == drawerShortcutKey(item) } + asDrawerShortcut(item)

/** [items] without the drawer shortcut of [key]. */
fun withoutDrawerShortcut(items: List<Item>, key: String) = items.filterNot { drawerShortcutKey(it) == key }

/**
 * A drawer shortcut's sort facts: its name, no install date (it came with no app of its own), its own launch count, and
 * no arranged place, so it follows the apps arranged by hand.
 */
fun drawerShortcutSortKey(label: String, launches: Int) = SortKey(label, 0L, launches)

/**
 * One thing the drawer's search finds (#243): an app, by its [key] ([appKey]), or a drawer shortcut, by its [item].
 * [label] is its name as the drawer shows it, [form] that name as search matches it ([searchForm]), [camel] its
 * CamelCase initials ([camelAcronym]), and [pkgForm] the boilerplate-stripped package tokens ([packageSearchForm]) for
 * apps only.
 */
class DrawerSearchable(
    val key: String,
    val label: String,
    val form: String,
    val item: Item? = null,
    val camel: String = "",
    val pkgForm: String = "",
)

/**
 * The drawer's search list: [apps] (each its app key and name, in the drawer's order) and [shortcuts] (each with its
 * name), so typing a shortcut's name finds it with the apps and the drawer's order breaks ties, as it does there.
 */
fun drawerSearchables(apps: List<Pair<String, String>>, shortcuts: List<Pair<Item, String>>): List<DrawerSearchable> =
    apps.map { (key, name) ->
        DrawerSearchable(
            key,
            name,
            searchForm(name),
            camel = camelAcronym(name),
            pkgForm = packageSearchForm(key.substringBefore('/')),
        )
    } +
        shortcuts.map { (item, name) ->
            DrawerSearchable(drawerShortcutKey(item), name, searchForm(name), item, camel = camelAcronym(name))
        }
