package dev.vulcanlauncher.model

import dev.vulcanlauncher.R
import dev.vulcanlauncher.VulcanActivity
import dev.vulcanlauncher.icons.TAB_ICONS
import org.json.JSONArray
import org.json.JSONObject

// Drawer tabs and folders as data: reading, ordering and filling them, and the smart-folder categories.

/** Whether a drawer group is a tab or a folder, stored in data.groups by [key]. */
enum class GroupType(val key: String) {
    TAB("tab"),
    FOLDER("folder");

    companion object {
        private val byKey = entries.associateBy { it.key }

        /** null for a type no group has (a hand-edited file): that group is skipped. */
        fun of(key: String?) = if (key == null) null else byKey[key]
    }
}

/**
 * A drawer tab or drawer folder: [type] is a tab or a folder; [apps] are app keys; [color] a tab's own "#RRGGBB", null
 * for the theme's. A [hidden] tab is left out of the drawer as if it weren't there, its apps back in All apps; it keeps
 * its apps. [order]: a tab's arranged order for the manual sort, its app keys and the places of the folders it shows
 * ([folderOrderKey]), empty until arranged; [apps] stays the tab's members. [keepInDrawer]: for a folder, whether its
 * apps also stay loose in the main drawer list (`true` by default, as before the setting existed; `false` moves them
 * into the folder only). Saved only when `false`, so folders saved before it load as `true`. [tab]: for a folder, the
 * drawer tab that holds it (null for the home tab — All apps, or the first visible tab when All apps is hidden — or a
 * custom tab's name / `"work"`). Saved only when set. [catchAll]: for a tab, also show uncategorized apps (apps not in
 * any other visible tab or folder-only folder, including new installs; #258). Saved only when `true`.
 */
data class Group(
    val name: String,
    val type: GroupType,
    val apps: List<String>,
    val color: String? = null,
    val hidden: Boolean = false,
    val order: List<String> = emptyList(),
    val keepInDrawer: Boolean = true,
    val tab: String? = null,
    val icon: String? = null,
    val catchAll: Boolean = false,
)

/** Reads drawer tabs and folders directly from [Store] without instantiating [Drawer]. */
fun Store.groups(): List<Group> = groupsFromJson(data.getString("groups", "[]")!!)

/**
 * The groups in [s]. A restored or hand-edited file can hold anything: what isn't a group is skipped, never thrown.
 * Groups are found by name, so a blank name, a reserved tab key or a repeat (only checked when one is made in the app)
 * is numbered instead: as "work" it showed the Work apps, and a twin was edited and deleted along with the first.
 */
fun groupsFromJson(s: String): List<Group> =
    (runCatching { JSONArray(s) }.getOrNull() ?: JSONArray()).let { a ->
        (0 until a.length())
            .mapNotNull {
                val o = a.optJSONObject(it) ?: return@mapNotNull null
                val name = o.opt("name") as? String ?: return@mapNotNull null
                val type = GroupType.of(o.opt("type") as? String) ?: return@mapNotNull null
                val apps = o.optJSONArray("apps") ?: JSONArray()
                val color = tabColor(o.opt("color") as? String)
                val order = o.optJSONArray("order") ?: JSONArray()
                val keepInDrawer = o.optBoolean("keepInDrawer", true)
                val tab = if (type == GroupType.FOLDER) (o.opt("tab") as? String)?.trim()?.ifEmpty { null } else null
                val icon = if (type == GroupType.TAB) tabIcon(o.opt("icon") as? String) else null
                val catchAll = type == GroupType.TAB && o.optBoolean("catchAll")
                Group(
                    name,
                    type,
                    (0 until apps.length()).mapNotNull { i -> apps.opt(i) as? String },
                    color,
                    o.optBoolean("hidden"),
                    (0 until order.length()).mapNotNull { i -> order.opt(i) as? String },
                    keepInDrawer,
                    tab,
                    icon,
                    catchAll,
                )
            }
            .fold(ArrayList<Group>()) { out, g ->
                var name = g.name
                var n = 2
                while (name.isBlank() || nameTaken(out, name)) name = "${g.name} ${n++}".trim()
                out.apply { add(g.copy(name = name)) }
            }
    }

fun groupsToJson(groups: List<Group>) =
    JSONArray()
        .apply {
            groups.forEach {
                put(
                    JSONObject().put("name", it.name).put("type", it.type.key).put("apps", JSONArray(it.apps)).apply {
                        it.color?.let { c -> put("color", c) }
                        if (it.hidden) put("hidden", true)
                        if (it.order.isNotEmpty()) put("order", JSONArray(it.order))
                        if (!it.keepInDrawer) put("keepInDrawer", false)
                        if (it.type == GroupType.FOLDER && !it.tab.isNullOrBlank()) put("tab", it.tab)
                        if (it.type == GroupType.TAB && it.icon != null) put("icon", it.icon)
                        if (it.type == GroupType.TAB && it.catchAll) put("catchAll", true)
                    },
                )
            }
        }
        .toString()

/**
 * [group] with its apps sorted A–Z by [labelOf] in [locale]'s collation order (#269). Keys that don't resolve right now
 * (uninstalled, locked Private Space) stay at the end in their existing order.
 */
fun sortGroupApps(
    group: Group,
    labelOf: (String) -> String?,
    locale: java.util.Locale = java.util.Locale.getDefault(),
): Group {
    if (group.apps.size <= 1) return group
    val resolved = ArrayList<Pair<String, String>>(group.apps.size)
    val unresolved = ArrayList<String>()
    for (k in group.apps) {
        val label = labelOf(k)
        if (label != null) resolved += k to label else unresolved += k
    }
    val sorted = resolved.sortedWith(compareBy(labelOrder(locale)) { it.second }).map { it.first }
    val next = sorted + unresolved
    return if (next == group.apps) group else group.copy(apps = next)
}

/**
 * Drawer folders shown on [tab]. A folder with a [Group.tab] sits in that tab while it's in [visibleTabs]; when
 * unassigned or its tab is hidden, it falls back to [homeTab] so it is never stranded (#208).
 */
fun tabFolders(groups: List<Group>, tab: String, homeTab: String, visibleTabs: Set<String>): List<Group> =
    groups.filter { g ->
        g.type == GroupType.FOLDER && (g.tab?.takeIf { it in visibleTabs } ?: homeTab) == tab
    }

/**
 * Keeps folder [Group.tab] references consistent when tabs are renamed, deleted, or converted to folders: a [renamed]
 * tab moves its folders with it; a folder pointing at a deleted tab clears back to null (home tab). `"work"` is kept as
 * a built-in tab key.
 */
fun normalizeFolderTabs(groups: List<Group>, renamed: Pair<String, String>? = null): List<Group> {
    val tabNames = groups.filter { it.type == GroupType.TAB }.map { it.name }.toSet()
    val (oldName, newName) = renamed ?: ("" to "")
    return groups.map { g ->
        if (g.type != GroupType.FOLDER) {
            if (g.tab != null) g.copy(tab = null) else g
        } else {
            val target =
                when {
                    g.tab == null -> null
                    oldName.isNotEmpty() && oldName != newName && g.tab == oldName -> newName
                    else -> g.tab
                }
            val valid = target?.takeIf { it == "work" || it in tabNames }
            if (valid == g.tab) g else g.copy(tab = valid)
        }
    }
}

/**
 * App keys shown in a drawer tab, in [ordered] order (the order itself is [drawerList]'s). [tab] is "" (all apps),
 * "work", "private", or a tab group's name. [hidden]: the keys to leave out everywhere ([unlisted]). The main tab also
 * leaves out work apps when they have their own tab, Private Space apps (always in their own tab), apps in other tabs
 * unless [keepInAll], and apps in folders unless the folder keeps them in the drawer ([Group.keepInDrawer]). Folders
 * nested in a custom or Work tab likewise hide their apps from that tab's loose list when [Group.keepInDrawer] is off.
 */
fun tabApps(
    ordered: List<String>,
    groups: List<Group>,
    tab: String,
    hidden: Set<String>,
    keepInAll: Boolean,
    work: Set<String>,
    workTab: Boolean,
    private: Set<String> = emptySet(),
    homeTab: String = "",
): List<String> {
    val shown = ordered.filter { it !in hidden }
    val visibleTabs =
        groups.filter { it.type == GroupType.TAB && !it.hidden }.map { it.name }.toSet() +
            if (workTab) setOf("work") else emptySet()
    fun hiddenByFolders(folders: List<Group>): Set<String> {
        val kept = folders.filter { it.keepInDrawer }.flatMap { it.apps }.toSet()
        return folders.filterNot { it.keepInDrawer }.flatMap { it.apps }.toSet() - kept
    }
    return when (tab) {
        "" -> {
            val inTabs =
                if (keepInAll) emptySet()
                else groups.filter { it.type == GroupType.TAB && !it.hidden }.flatMap { it.apps }.toSet()
            // Moving a folder to a tab must preserve its own "Only in folder" rule in All Apps.
            val foldersForAll = groups.filter { it.type == GroupType.FOLDER }
            val grouped = inTabs + hiddenByFolders(foldersForAll)
            shown.filter { it !in grouped && !(workTab && it in work) && it !in private }
        }
        "work" -> {
            val inFolders = hiddenByFolders(tabFolders(groups, "work", homeTab, visibleTabs))
            shown.filter { it in work && it !in inFolders && it !in private }
        }
        "private" -> shown.filter { it in private }
        else -> {
            val inFolders = hiddenByFolders(tabFolders(groups, tab, homeTab, visibleTabs))
            val group = groups.firstOrNull { it.name == tab && it.type == GroupType.TAB }
            if (group == null) emptyList()
            else {
                val own = group.apps.toSet()
                val extra =
                    if (group.catchAll) {
                        val inTabs =
                            groups.filter { it.type == GroupType.TAB && !it.hidden }.flatMap { it.apps }.toSet()
                        val foldersAll = hiddenByFolders(groups.filter { it.type == GroupType.FOLDER })
                        val assigned = inTabs + foldersAll
                        shown.filter { it !in assigned && !(workTab && it in work) && it !in private }.toSet()
                    } else emptySet()
                shown.filter { (it in own || it in extra) && it !in inFolders && it !in private }
            }
        }
    }
}

/**
 * [order] after arranging the apps [shown] as [arranged]: they take the front, the rest keep their order after them.
 */
fun arranged(order: List<String>, arranged: List<String>) = arranged + (order - arranged.toSet())

/**
 * The row above the tabs: the [pinned] favourites when there are any, else the most [launches] apps but those [kept]
 * out ("Don't suggest"); [shown] filters.
 */
fun frequentApps(
    pinned: List<String>,
    launches: Map<String, Int>,
    shown: (String) -> Boolean,
    cols: Int,
    kept: Set<String> = emptySet(),
): List<String> =
    pinned
        .filter(shown)
        .ifEmpty {
            launches
                .filter { it.value > 0 && it.key !in kept && shown(it.key) }
                .entries
                .sortedByDescending { it.value }
                .map { it.key }
        }
        .take(cols)

/**
 * The app shortcuts opened most, best first: the "shortcut:pkg/id/user" keys of [launches] whose app is [shown], but
 * those [kept] out ("Don't suggest"). Nova's suggested shortcuts, under the frequent apps.
 */
fun frequentShortcuts(
    launches: Map<String, Int>,
    shown: (pkg: String, user: Long) -> Boolean,
    kept: Set<String> = emptySet(),
): List<String> =
    launches
        .filter { (k, n) -> n > 0 && k !in kept && shortcutAction(k)?.let { (p, _, u) -> shown(p, u) } == true }
        .entries
        .sortedByDescending { it.value }
        .map { it.key }

/** For each app key, the groups it's in, leaving out [except] (the group being edited). */
fun groupsOfApps(groups: List<Group>, except: String?): Map<String, List<String>> =
    groups
        .filter { it.name != except }
        .flatMap { g -> g.apps.map { it to g.name } }
        .groupBy({ it.first }, { it.second })

// ---- Smart folders ----

/** Smart-folder categories Android's own list (ApplicationInfo.CATEGORY_*, 0..8) lacks. */
const val CAT_FINANCE = 100
const val CAT_SHOPPING = 101
const val CAT_HEALTH = 102
const val CAT_TOOLS = 103

/**
 * Words in an app's package name or label that place it when its developer declared no category, as most don't. First
 * match wins, so the more specific come first: "Amazon Music" is music, "Prime Video" video, not shopping.
 */
private val CATEGORY_WORDS: List<Pair<Int, Set<String>>> =
    listOf(
        android.content.pm.ApplicationInfo.CATEGORY_GAME to
            setOf(
                "game",
                "games",
                "puzzle",
                "chess",
                "solitaire",
                "sudoku",
                "crossword",
                "casino",
                "poker",
                "arcade",
                "racing",
                "supercell",
                "rovio",
                "miniclip",
                "gameloft",
                "zynga",
                "ludo",
            ),
        android.content.pm.ApplicationInfo.CATEGORY_AUDIO to
            setOf(
                "music",
                "audio",
                "radio",
                "podcast",
                "podcasts",
                "spotify",
                "soundcloud",
                "audible",
                "saavn",
                "jiosaavn",
                "gaana",
                "deezer",
                "tidal",
                "shazam",
                "pandora",
                "audiobooks",
            ),
        android.content.pm.ApplicationInfo.CATEGORY_VIDEO to
            setOf(
                "video",
                "videos",
                "tv",
                "movies",
                "youtube",
                "netflix",
                "primevideo",
                "hotstar",
                "disney",
                "hulu",
                "twitch",
                "vlc",
                "mxplayer",
                "plex",
                "jellyfin",
                "kodi",
                "stremio",
                "crunchyroll",
            ),
        android.content.pm.ApplicationInfo.CATEGORY_IMAGE to
            setOf(
                "camera",
                "photo",
                "photos",
                "gallery",
                "image",
                "images",
                "pictures",
                "snapseed",
                "lightroom",
                "picsart",
                "pinterest",
                "vsco",
                "scanner",
                "lens",
            ),
        CAT_FINANCE to
            setOf(
                "bank",
                "banking",
                "pay",
                "wallet",
                "finance",
                "money",
                "upi",
                "paytm",
                "phonepe",
                "paypal",
                "venmo",
                "revolut",
                "wise",
                "crypto",
                "coinbase",
                "binance",
                "invest",
                "trading",
                "stocks",
                "zerodha",
                "groww",
                "kite",
                "gpay",
                "credit",
                "loan",
                "insurance",
                "splitwise",
                "budget",
                "expense",
                "expenses",
            ),
        CAT_SHOPPING to
            setOf(
                "shopping",
                "amazon",
                "flipkart",
                "ebay",
                "myntra",
                "meesho",
                "etsy",
                "aliexpress",
                "temu",
                "shein",
                "ikea",
                "nykaa",
                "ajio",
                "swiggy",
                "zomato",
                "food",
                "grocery",
                "groceries",
                "instamart",
                "zepto",
                "blinkit",
                "bigbasket",
                "doordash",
                "ubereats",
                "deliveroo",
                "dunzo",
                "walmart",
                "target",
            ),
        CAT_HEALTH to
            setOf(
                "health",
                "fit",
                "fitness",
                "workout",
                "gym",
                "running",
                "strava",
                "steps",
                "sleep",
                "meditation",
                "headspace",
                "yoga",
                "period",
                "medical",
                "doctor",
                "pharmacy",
                "practo",
                "cult",
                "wearable",
                "shealth",
            ),
        android.content.pm.ApplicationInfo.CATEGORY_MAPS to
            setOf(
                "maps",
                "map",
                "navigation",
                "gps",
                "transit",
                "metro",
                "rail",
                "train",
                "trains",
                "bus",
                "uber",
                "ola",
                "lyft",
                "rapido",
                "waze",
                "citymapper",
                "flight",
                "flights",
                "airline",
                "airlines",
                "booking",
                "airbnb",
                "travel",
                "trip",
                "irctc",
                "makemytrip",
                "goibibo",
                "redbus",
                "skyscanner",
            ),
        android.content.pm.ApplicationInfo.CATEGORY_SOCIAL to
            setOf(
                "phone",
                "dialer",
                "chat",
                "messenger",
                "messages",
                "messaging",
                "sms",
                "whatsapp",
                "telegram",
                "signal",
                "discord",
                "facebook",
                "instagram",
                "twitter",
                "threads",
                "snapchat",
                "reddit",
                "linkedin",
                "tiktok",
                "mastodon",
                "bluesky",
                "wechat",
                "viber",
                "social",
                "dating",
                "tinder",
                "bumble",
                "hinge",
                "contacts",
            ),
        android.content.pm.ApplicationInfo.CATEGORY_PRODUCTIVITY to
            setOf(
                "mail",
                "email",
                "gmail",
                "outlook",
                "calendar",
                "notes",
                "note",
                "docs",
                "drive",
                "office",
                "word",
                "excel",
                "sheets",
                "slides",
                "powerpoint",
                "notion",
                "todo",
                "todoist",
                "tasks",
                "keep",
                "onenote",
                "evernote",
                "dropbox",
                "onedrive",
                "pdf",
                "translate",
                "authenticator",
                "password",
                "passwords",
                "bitwarden",
                "keepass",
                "slack",
                "teams",
                "zoom",
                "meet",
                "skype",
                "obsidian",
                "trello",
            ),
        android.content.pm.ApplicationInfo.CATEGORY_NEWS to
            setOf(
                "news",
                "weather",
                "magazine",
                "magazines",
                "rss",
                "feedly",
                "inshorts",
                "kindle",
                "books",
                "comics",
            ),
        CAT_TOOLS to
            setOf(
                "calculator",
                "clock",
                "alarm",
                "files",
                "file",
                "settings",
                "flashlight",
                "torch",
                "recorder",
                "compass",
                "keyboard",
                "launcher",
                "backup",
                "cleaner",
                "battery",
                "browser",
                "chrome",
                "firefox",
                "brave",
                "opera",
                "duckduckgo",
                "vpn",
                "termux",
                "tools",
                "utilities",
                "store",
                "vending",
                "finder",
                "remote",
            ),
    )

/**
 * The smart-folder category for one app, or null to leave it out: what its developer declared, else a game flag, else
 * what its intent filters say it is ([role], e.g. a camera), else words in its [pkg] or [label], else Tools for a
 * system app nothing else placed.
 */
fun smartCategory(declared: Int, game: Boolean, role: Int?, pkg: String, label: String, system: Boolean): Int? {
    if (declared != android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED) return declared
    if (game) return android.content.pm.ApplicationInfo.CATEGORY_GAME
    if (role != null) return role
    val words = "$pkg $label".lowercase().split(Regex("[^\\p{L}\\p{N}]+")).toSet()
    CATEGORY_WORDS.firstOrNull { (_, w) -> w.any { it in words } }
        ?.let {
            return it.first
        }
    return if (system) CAT_TOOLS else null
}

/**
 * [groups] with smart folders added: [byName] maps each category's folder name to its apps' keys. An app already in a
 * drawer folder stays where it is. An existing folder of that name takes the new apps; a new one needs two and uses
 * [keepInDrawer]. Returns the groups, the folders made and the apps added to existing ones.
 */
fun smartGroups(
    groups: List<Group>,
    byName: Map<String, List<String>>,
    keepInDrawer: Boolean = false,
): Triple<List<Group>, Int, Int> {
    val foldered = groups.filter { it.type == GroupType.FOLDER }.flatMap { it.apps }.toSet()
    var made = 0
    var added = 0
    val out = groups.toMutableList()
    for ((name, keys) in byName) {
        val fresh = keys.filter { it !in foldered }.distinct()
        val i = out.indexOfFirst { it.name == name && it.type == GroupType.FOLDER }
        when {
            i >= 0 && fresh.isNotEmpty() -> {
                out[i] = out[i].copy(apps = out[i].apps + fresh)
                added += fresh.size
            }
            i < 0 && out.none { it.name == name } && fresh.size >= 2 -> {
                out += Group(name, GroupType.FOLDER, fresh, keepInDrawer = keepInDrawer)
                made++
            }
        }
    }
    return Triple(out, made, added)
}

/** data key: All apps is left out of the drawer's tabs. */
const val ALL_HIDDEN = "hideAllTab"
/** data keys: All apps' own name and colour (#131); unset, R.string.tab_all and the theme's fill. */
const val ALL_NAME = "allTabName"
const val ALL_COLOR = "allTabColor"
/** data key: All apps' own tab icon (a symbol name from [TAB_ICONS]); unset, no icon. */
const val ALL_ICON = "allTabIcon"

/** [v] when it's a tab colour ("#RRGGBB"), else null: a restored or hand-edited file can hold anything. */
fun tabColor(v: String?) = v?.takeIf { Regex("#[0-9a-fA-F]{6}").matches(it) }

/**
 * [v] when it's a known tab symbol name ([TAB_ICONS]) or a valid custom icon code (`pack:<pkg>:<drawable>`,
 * `app:<pkg>/<cls>`, `uri:<uri>`, `uriraw:<uri>`, #348), else null: a restored or hand-edited file can hold anything.
 */
fun tabIcon(v: String?): String? {
    if (v.isNullOrBlank()) return null
    if (v in TAB_ICONS) return v
    return when {
        v.startsWith("pack:") -> v.takeIf { it.indexOf(':', 5) in 6 until it.length - 1 }
        v.startsWith("app:") -> v.takeIf { it.indexOf('/', 4) in 5 until it.length - 1 }
        v.startsWith("uri:") -> v.takeIf { it.length > 4 }
        v.startsWith("uriraw:") -> v.takeIf { it.length > 7 }
        else -> null
    }
}

fun VulcanActivity.allTabName() =
    store.data.getString(ALL_NAME, null)?.trim()?.ifEmpty { null } ?: getString(R.string.tab_all)

fun VulcanActivity.allTabColor() = tabColor(store.data.getString(ALL_COLOR, null))

fun VulcanActivity.allTabIcon() = tabIcon(store.data.getString(ALL_ICON, null))

/**
 * Work apps have their own tab unless it's hidden. Before 0.32 that was the "workTab" setting; its value still counts
 * until the eye is used.
 */
fun VulcanActivity.workTabShown() = !store.data.getBoolean(WORK_HIDDEN, looks.raw("workTab") == "off")

const val WORK_HIDDEN = "hideWorkTab"
/**
 * data key: how many of the user's tabs (hidden ones too) come before the Work profile tab; 0 puts it right after All
 * apps.
 */
const val WORK_AT = "workTabAt"

/**
 * data key: Private Space is a section at the bottom of All apps instead of a tab in the bar (#149). A data flag rather
 * than a LOOKS setting: it's the system's space, and the row that sets it only exists on a phone that has one.
 */
const val PRIVATE_AT_BOTTOM = "privateAtBottom"

/**
 * data key: index of the built-in All apps tab inside the movable tab order (with Work included); 0 keeps it first
 * (#261).
 */
const val ALL_AT = "allTabAt"

/** A new group's [name] can't be used: another group has it, or it's the key of the Work, Private or Recent tab. */
fun nameTaken(groups: List<Group>, name: String) =
    name == "work" || name == "private" || name == "recent" || groups.any { it.name == name }

/**
 * [WORK_AT] ([at]: how many tabs come before Work) after the tabs changed from [old] to [new]: tabs taken out before
 * Work pull it forward.
 */
fun workAtAfter(old: List<String>, new: List<String>, at: Int) =
    if (new.size >= old.size) at else at - old.take(at.coerceAtLeast(0)).count { it !in new }

/** [ALL_AT] after user tabs changed from [old] to [new] while Work was at [workAt] (#261). */
fun allAtAfter(
    old: List<String>,
    new: List<String>,
    allAt: Int,
    workAt: Int,
    renamed: Pair<String, String>? = null,
): Int {
    val oldWithWork =
        old.toMutableList().apply {
            renamed?.let { (from, to) ->
                val i = indexOf(from)
                if (i >= 0) set(i, to)
            }
            add(workAt.coerceIn(0, size), "\u0000work")
        }
    val kept = new.toSet() + "\u0000work"
    return oldWithWork.take(allAt.coerceIn(0, oldWithWork.size)).count { it in kept }
}

/** [WORK_AT]'s value: an int, as Store's [dataValue] keeps it whatever a backup held. */
fun android.content.SharedPreferences.workAt() = getInt(WORK_AT, 0)

/** Whether Private Space sits at the drawer's bottom instead of in its tab bar (#149). */
fun android.content.SharedPreferences.privateAtBottom() = getBoolean(PRIVATE_AT_BOTTOM, false)

/** [ALL_AT]'s value: an int, defaulting to 0 (All apps first, #261). */
fun android.content.SharedPreferences.allAt() = getInt(ALL_AT, 0)

/**
 * Single source of truth for the drawer's visible tab order (#261, #166, #149): movable slots (`All apps`, `Work`, user
 * tabs) followed by the optional built-in `"recent"` tab and `"private"` tab (when shown in the bar rather than as a
 * bottom section).
 */
fun drawerVisibleTabs(
    allUserTabs: List<String>,
    hiddenUserTabs: Set<String>,
    allAt: Int,
    workAt: Int,
    allShown: Boolean,
    workShown: Boolean,
    recentShown: Boolean,
    privateInBar: Boolean,
): List<String> {
    val movable =
        dev.vulcanlauncher.settings.withBuiltInTabs(allUserTabs, allAt, workAt).flatMap { slot ->
            when (slot) {
                dev.vulcanlauncher.settings.ALL_SLOT -> listOfNotNull("".takeIf { allShown })
                dev.vulcanlauncher.settings.WORK_SLOT -> listOfNotNull("work".takeIf { workShown })
                else -> listOfNotNull(slot.takeIf { it !in hiddenUserTabs })
            }
        }
    return movable +
        listOfNotNull(
            "recent".takeIf { recentShown },
            PRIVATE_TAB.takeIf { privateInBar },
        )
}

/**
 * [ours] with [theirs] added: a group of the same name and type gets the apps it lacks, after its own; the rest come
 * after ours.
 */
fun mergedGroups(ours: List<Group>, theirs: List<Group>): List<Group> =
    theirs.fold(ours) { out, g ->
        val i = out.indexOfFirst { it.name == g.name && it.type == g.type }
        if (i < 0) out + g
        else out.toMutableList().apply { this[i] = this[i].copy(apps = (this[i].apps + g.apps).distinct()) }
    }
