package dev.vulcanlauncher.importer

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.net.Uri
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.appKey
import java.io.File
import java.security.MessageDigest

// A zip holding an SQLite database with a Launcher3-style `favorites` table (and, in older ones, `workspaceScreens` for
// the page order). Nova's .novabackup (see docs/nova-reference.md) adds its preferences XML with the grid settings;
// Nova
// 8.9.4 names them nova.db and nova.xml, older ones backup.db and com.teslacoilsw.launcher_preferences.xml.

/** [read] run on database [db], opened read-only from a copy that is deleted after. */
private fun <T> withDatabase(context: Context, db: ByteArray, read: (SQLiteDatabase) -> T): T {
    val dir =
        File(context.cacheDir, "launcher-import").apply {
            deleteRecursively()
            mkdirs()
        }
    val file = File(dir, "import.db")
    try {
        file.writeBytes(db)
        return SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use(read)
    } finally {
        dir.deleteRecursively()
    }
}

/** Rows of the `favorites` table in database [db] and page order by screen _id; throws when it has no such table. */
fun readFavorites(context: Context, db: ByteArray): Pair<List<ImportRow>, Map<Long, Int>> =
    withDatabase(context, db) { sql ->
        val ranks = HashMap<Long, Int>()
        runCatching {
            sql.rawQuery("SELECT _id, screenRank FROM workspaceScreens ORDER BY screenRank", null).use { c ->
                var i = 0
                while (c.moveToNext()) ranks[c.getLong(0)] = i++
            }
        }
        val rows = ArrayList<ImportRow>()
        sql.rawQuery("SELECT * FROM favorites LIMIT $MAX_IMPORT_ROWS", null).use { c ->
            fun s(n: String) = c.getColumnIndex(n).let { if (it < 0 || c.isNull(it)) "" else c.getString(it) }
            fun d(n: String, def: Double = 0.0) =
                c.getColumnIndex(n).let { if (it < 0 || c.isNull(it)) def else c.getDouble(it) }
            fun l(n: String, def: Long = 0) =
                c.getColumnIndex(n).let { if (it < 0 || c.isNull(it)) def else c.getLong(it) }
            while (c.moveToNext()) rows +=
                ImportRow(
                    l("_id"),
                    s("title"),
                    s("intent"),
                    l("container"),
                    l("screen"),
                    d("cellX", -1.0),
                    d("cellY", -1.0),
                    d("spanX").takeIf { it > 0 } ?: 1.0,
                    d("spanY").takeIf { it > 0 } ?: 1.0,
                    l("itemType").toInt(),
                    l("profileId", -1),
                    l("rank").toInt(),
                    s("appWidgetProvider"),
                )
        }
        rows to ranks
    }

/** A row of Nova's `drawer_groups`: [type] is its groupType, [color] its tabColor. */
class NovaGroup(
    val id: Long,
    val title: String,
    val type: String,
    val order: Int,
    val color: Int,
    val flags: Int = 0,
)

/** Nova's tabColor when the tab has none of its own. */
private const val NOVA_NO_COLOR = 262914

/** drawer_groups flags of a smart folder Nova made itself (Games, Social…), which its drawer doesn't show. */
private const val NOVA_AUTO_FOLDER = 128

/** Nova's package: a home row of its own is one of its actions, or something only Nova has. */
private const val NOVA_PKG = "com.teslacoilsw.launcher"

/** novaFlags: the title is a name the user gave (an empty one hides the label, which Vulcan can't do per icon). */
private const val NOVA_CUSTOM_TITLE = 2

/** novaFlags of a folder: a tap opens its first app and a swipe the folder, as Vulcan's swipe "folder". */
private const val NOVA_SWIPE_FOLDER = 4

/** Nova's own columns of a `favorites` row: novaFlags, customIconSource, flingUpIntent and flingDownIntent. */
class NovaExtra(val flags: Int = 0, val iconSource: String = "", val up: String = "", val down: String = "")

/**
 * A row of Nova's `customIcons`: where the icon came from ("android.resource://<pack>/drawable/<name>", empty for a
 * picked image) and the image Nova drew from it.
 */
class NovaIcon(val source: String, val image: ByteArray?)

/**
 * Nova's [rows] with what it keeps beyond Launcher3's columns ([extras] by _id), set the way Vulcan holds it: the names
 * the user gave, custom icons ([icon] turns a customIconSource into a Vulcan icon), swipe-up actions, folders that open
 * on a swipe, Nova's own action icons as Vulcan's actions, and dock pages. [renamed]: the apps renamed in Nova's
 * drawer. Returns the rows and how many icon swipes stay behind (Vulcan has no swipe down on an icon).
 */
fun novaRows(
    rows: List<ImportRow>,
    extras: Map<Long, NovaExtra>,
    renamed: Set<String>,
    icon: (String) -> String,
    dockCols: Int,
): Pair<List<ImportRow>, Int> {
    // Nova 8's dock has pages: screen is the page and cellX the slot on it. An older one-page dock has the slot in
    // both.
    val paged = rows.any { it.container == -101L && it.screen.toDouble() != it.cellX }
    var left = 0
    val out = rows.map { r ->
        val e = extras[r.id] ?: NovaExtra()
        val component = intentComponent(r.intent)
        val own = component?.first == NOVA_PKG
        // Nova's own icons ("App drawer", Nova Settings) become Vulcan's action; Nova's other things stay behind.
        val action = if (own) novaAction(r.intent)?.takeIf { it != "none" } else null
        val up = e.up.takeIf { it.isNotBlank() }?.let(::novaAction)
        if (e.up.isNotBlank() && up == null) left++
        if (e.down.isNotBlank()) left++
        r.copy(
            itemType = if (own && action == null) ITEM_OWN else r.itemType,
            action = action.orEmpty(),
            // An app renamed only in Nova's drawer keeps its own name on home there; Vulcan has one name for both.
            named =
                e.flags and NOVA_CUSTOM_TITLE != 0 ||
                    r.itemType == ITEM_APP &&
                        component?.let { (p, c) -> appKey(p, c, maxOf(0L, r.profileId)) } in renamed,
            icon = icon(e.iconSource),
            swipe = if (r.itemType == ITEM_FOLDER && e.flags and NOVA_SWIPE_FOLDER != 0) "folder" else up.orEmpty(),
            cellX = if (paged && r.container == -101L) r.screen * dockCols + r.cellX else r.cellX,
        )
    }
    return out to left
}

/**
 * A Nova customIconSource ("icontheme_content_table://…/customIcons/<id>") as a Vulcan icon, by [icons] (customIcons by
 * _id): an icon pack's drawable as that pack icon, a picked image as Nova's copy of it, which [save] stores and gives
 * the URI of. Empty for none.
 */
fun novaIcon(source: String, icons: Map<Long, NovaIcon>, save: (ByteArray) -> String?): String {
    val icon = icons[source.substringAfterLast("/customIcons/", "").toLongOrNull() ?: return ""] ?: return ""
    Regex("^android\\.resource://([\\w.]+)/drawable/(\\w+)$").find(icon.source)?.let {
        return "pack:${it.groupValues[1]}:${it.groupValues[2]}"
    }
    return icon.image?.let(save)?.let { "uri:$it" }.orEmpty()
}

/**
 * Page order for a backup without workspaceScreens (Nova 8, Lawnchair): its home screens in use, in order, as both drop
 * a page left empty.
 */
fun usedScreenRanks(rows: List<ImportRow>): Map<Long, Int> =
    rows
        .filter { it.container == -100L }
        .map { it.screen }
        .distinct()
        .sorted()
        .withIndex()
        .associate { (i, s) -> s to i }

/**
 * Nova's drawer from its tables: [groups]; [members] as `appgroups` (groupId, "pkg/cls#serial"), where group -1 holds
 * the hidden apps; [titles] as `allapps` (componentName, profileId, title), a title being a name the user gave the app.
 */
fun novaDrawer(
    groups: List<NovaGroup>,
    members: List<Pair<Long, String>>,
    titles: List<Triple<String, Long, String>>,
): ImportedDrawer {
    val apps =
        members.groupBy({ it.first }, { it.second }).mapValues { (_, c) ->
            c.mapNotNull { componentKey(it) }.distinct()
        }
    // The Apps and Work tabs are Vulcan's own; groupId -100 is Nova's list of apps it has sorted into smart folders.
    val made =
        groups.sortedWith(compareBy({ it.order }, { it.id })).mapNotNull { g ->
            val type =
                when (g.type) {
                    "TAB_APP_GROUP" -> GroupType.TAB
                    "FOLDER_APP_GROUP" ->
                        if (g.flags and NOVA_AUTO_FOLDER != 0) return@mapNotNull null else GroupType.FOLDER
                    else -> return@mapNotNull null
                }
            val keys = apps[g.id].orEmpty().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Group(
                g.title,
                type,
                keys,
                if (type == GroupType.TAB && g.color != NOVA_NO_COLOR) "#%06X".format(g.color and 0xFFFFFF) else null,
            )
        }
    val labels =
        titles
            .mapNotNull { (cn, user, title) ->
                title.trim().takeIf { it.isNotEmpty() }?.let { t -> componentKey("$cn#$user")?.let { it to t } }
            }
            .toMap()
    return ImportedDrawer(made, apps[-1L].orEmpty().toSet(), labels)
}

/** What Nova's database holds beyond Launcher3's tables: its drawer, its own `favorites` columns by _id, its icons. */
class NovaTables(val drawer: ImportedDrawer, val extras: Map<Long, NovaExtra>, val icons: Map<Long, NovaIcon>)

/** More than any icon Nova saves (2 to 10 KB): a bigger image isn't kept. */
private const val MAX_ICON_BYTES = 1 shl 20

/** [NovaTables] from database [db]; each part empty for a database without it. */
fun readNovaTables(context: Context, db: ByteArray): NovaTables =
    withDatabase(context, db) { sql ->
        fun <T> rows(query: String, row: (android.database.Cursor) -> T): List<T> = runCatching {
            sql.rawQuery("$query LIMIT $MAX_IMPORT_ROWS", null).use { c ->
                buildList { while (c.moveToNext()) add(row(c)) }
            }
        }
            .getOrDefault(emptyList())
        fun android.database.Cursor.s(i: Int) = if (isNull(i)) "" else getString(i)
        // By name, as columns come and go between Nova versions.
        fun android.database.Cursor.str(n: String) = getColumnIndex(n).let { if (it < 0) "" else s(it) }
        fun android.database.Cursor.num(n: String, def: Int = 0) =
            getColumnIndex(n).let { if (it < 0 || isNull(it)) def else getInt(it) }
        fun android.database.Cursor.lng(n: String) =
            getColumnIndex(n).let { if (it < 0 || isNull(it)) 0L else getLong(it) }
        NovaTables(
            novaDrawer(
                rows("SELECT * FROM drawer_groups") { c ->
                    NovaGroup(
                        c.lng("_id"),
                        c.str("title"),
                        c.str("groupType"),
                        c.num("tabOrder"),
                        c.num("tabColor", NOVA_NO_COLOR),
                        c.num("flags"),
                    )
                },
                rows("SELECT groupId, component FROM appgroups") { it.getLong(0) to it.s(1) },
                rows("SELECT componentName, profileId, title FROM allapps") { Triple(it.s(0), it.getLong(1), it.s(2)) },
            ),
            rows("SELECT * FROM favorites") { c ->
                    c.lng("_id") to
                        NovaExtra(
                            c.num("novaFlags"),
                            c.str("customIconSource"),
                            c.str("flingUpIntent"),
                            c.str("flingDownIntent"),
                        )
                }
                .toMap(),
            rows("SELECT _id, source, icon FROM customIcons") { c ->
                    c.getLong(0) to NovaIcon(c.s(1), c.getBlob(2)?.takeIf { it.size <= MAX_ICON_BYTES })
                }
                .toMap(),
        )
    }

/** Folder in the app's files for the images of imported custom icons. */
private const val IMPORTED_ICONS = "imported-icons"

/**
 * Keeps image [png] in [dir] under a name from its content (so importing it again reuses it), giving its file URI; null
 * when it can't be saved.
 */
// shortcut: an image stays when the import is cancelled or the icon is changed later (a few KB each); prune by the
// icons in use if that ever adds up.
private fun saveIcon(dir: File, png: ByteArray): String? = runCatching {
    val hash = MessageDigest.getInstance("SHA-256").digest(png).take(12).joinToString("") { "%02x".format(it) }
    val f = File(dir.apply { mkdirs() }, "$hash.png")
    if (!f.exists()) f.writeBytes(png)
    Uri.fromFile(f).toString()
}
    .getOrNull()

/**
 * Lawnchair's app-drawer folders (#149): [folders] as (id, title) in their order, [items] as (folderId, "pkg/cls#user")
 * in theirs, [serial] mapping the user (see [userSerial]). [keepInDrawer] is Lawnchair's "Hide folder apps" turned off.
 * Folders left with no apps go.
 */
fun lawnchairFolders(
    folders: List<Pair<Long, String>>,
    items: List<Pair<Long, String>>,
    keepInDrawer: Boolean,
    serial: (Long) -> Long?,
) = folders.mapNotNull { (id, title) ->
    val apps = items.filter { it.first == id }.mapNotNull { componentKey(it.second, serial) }.distinct()
    if (apps.isEmpty()) null else Group(title, GroupType.FOLDER, apps, keepInDrawer = keepInDrawer)
}

/**
 * The icons picked from an icon pack in Lawnchair, [rows] as its IconOverride's (target "pkg/cls#user", pack package,
 * drawable), as Vulcan icons by app key.
 */
fun lawnchairIcons(rows: List<Triple<String, String, String>>, serial: (Long) -> Long?): Map<String, String> =
    rows
        .mapNotNull { (target, pack, drawable) ->
            if (pack.isEmpty() || drawable.isEmpty() || ':' in pack) null
            else componentKey(target, serial)?.let { it to "pack:$pack:$drawable" }
        }
        .toMap()

/**
 * [lawnchairFolders] and [lawnchairIcons] from Lawnchair's `preferences` database [db]: none from one without those
 * tables (an older Lawnchair). Throws for a damaged one.
 */
fun readLawnchairPrefsDb(
    context: Context,
    db: ByteArray,
    keepInDrawer: Boolean,
    serial: (Long) -> Long?,
): Pair<List<Group>, Map<String, String>> =
    withDatabase(context, db) { sql ->
        fun <T> rows(query: String, row: (android.database.Cursor) -> T): List<T> = runCatching {
            sql.rawQuery("$query LIMIT $MAX_IMPORT_ROWS", null).use { c ->
                buildList { while (c.moveToNext()) add(row(c)) }
            }
        }
            .getOrElse { if (it is SQLiteDatabaseCorruptException) throw it else emptyList() }
        lawnchairFolders(
            rows("SELECT id, title FROM Folders ORDER BY rank, id") { it.getLong(0) to (it.getString(1) ?: "") },
            rows("SELECT folderId, item_info FROM FolderItems ORDER BY folderId, rank") {
                it.getLong(0) to (it.getString(1) ?: "")
            },
            keepInDrawer,
            serial,
        ) to
            lawnchairIcons(
                // Only an icon as it is: a Calendar or Clock one is drawn by Lawnchair itself.
                rows("SELECT target, packPackageName, drawableName FROM IconOverride WHERE type = 'Normal'") {
                    Triple(it.getString(0) ?: "", it.getString(1) ?: "", it.getString(2) ?: "")
                },
                serial,
            )
    }

/** Nova's gesture settings by name, with the Vulcan setting each is. */
val NOVA_GESTURES =
    mapOf(
        "gesture_swipe_up" to "g_swipeUp",
        "gesture_swipe_down" to "g_swipeDown",
        "gesture_swipe_two_up" to "g_swipeUp2",
        "gesture_two_finger_scroll_up" to "g_swipeUp2",
        "gesture_swipe_two_down" to "g_swipeDown2",
        "gesture_two_finger_scroll_down" to "g_swipeDown2",
        "gesture_swipe_left" to "g_swipeLeft",
        "gesture_swipe_right" to "g_swipeRight",
        "gesture_double_tap" to "g_doubleTap",
        "gesture_double_tap_swipe_up" to "g_doubleTapUp",
        "gesture_double_tap_swipe_down" to "g_doubleTapDown",
        "gesture_pinch" to "g_pinchIn",
        "gesture_pinch_in" to "g_pinchIn",
        "gesture_pinch_out" to "g_pinchOut",
        "gesture_rotate_cw" to "g_rotateCw",
        "gesture_rotate_ccw" to "g_rotateCcw",
        "home_button_intent" to "homeButton",
    )

/** Nova's own actions (LAUNCHER_ACTION) that Vulcan has. */
private val NOVA_ACTIONS =
    mapOf(
        "NONE" to "none",
        "APP_DRAWER" to "drawer",
        "APP_SEARCH" to "search",
        "GLOBAL_SEARCH" to "search",
        "ASSIST" to "assistant",
        "VOICE_SEARCH" to "voice",
        "EXPAND_STATUS_BAR" to "notifications",
        "EXPAND_STATUS_SETTINGS_BAR" to "quicksettings",
        "SHOW_RECENT_APPS" to "recents",
        "SHOW_PREVIEWS" to "previews",
        "GOTO_DEFAULT_SCREEN" to "defaultpage",
        "TOGGLE_DOCK" to "toggledock",
        "TOGGLE_STATUS_BAR" to "togglebar",
        "SCREEN_OFF" to "lock",
        "NOVA_SETTINGS" to "settings",
        "NOVA_NOW" to "now",
    )

/**
 * The Vulcan action for a Nova gesture value ("Label$#Intent;…;end"): its LAUNCHER_ACTION, Nova's settings, or an app.
 */
fun novaAction(value: String): String? {
    val intent =
        value.indexOf("#Intent;").let { if (it >= 0) value.substring(it) else value.substringAfter("$", value) }
    Regex(";S\\.LAUNCHER_ACTION=([A-Z_]+);").find(intent)?.let {
        return NOVA_ACTIONS[it.groupValues[1]]
    }
    val raw = Regex(";component=([^;]+);").find(intent)?.groupValues?.get(1) ?: return null
    val component = runCatching { java.net.URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw)
    if (component.startsWith("com.teslacoilsw.launcher/"))
        return "settings".takeIf { component.endsWith("SettingsActivity") }
    return appAction(componentKey(component))
}

/** Nova's night_mode values, as Vulcan's nightMode. */
private val NOVA_NIGHT =
    mapOf(
        "OFF" to "off",
        "NEVER" to "off",
        "ALWAYS" to "on",
        "SYSTEM" to "system",
        "AUTO" to "sun",
        "CUSTOM" to "schedule",
    )

/**
 * The icon pack's package from Nova's theme_icon_pack ("Label:GO:<package>:false"), null for Nova's own icons. Vulcan
 * keeps it only when that pack is installed (readForReview).
 */
fun novaIconPack(value: String?): String? =
    value
        ?.split(':')
        ?.let { it.getOrNull(it.size - 2) }
        ?.takeIf { it != NOVA_PKG && Regex("[A-Za-z]\\w*(\\.[A-Za-z_]\\w*)+").matches(it) }

/** Nova's icon shapes by name, where Vulcan's name differs; the rest are Vulcan's lowercased. */
private val NOVA_SHAPES = mapOf("DEFAULT" to "system", "NONE" to "system", "ROUNDED_SQUARE" to "rounded")

/**
 * Vulcan look settings from Nova's preferences [values]: icon pack and shape, drawer search, style, opacity and
 * keyboard, the search bar, night mode.
 */
fun novaLooks(values: Map<String, String>): Map<String, String> =
    listOfNotNull(
            novaIconPack(values["theme_icon_pack"])?.let { "iconPack" to it },
            choice("nightMode", NOVA_NIGHT[values["night_mode"]]),
            values["adaptive_icon_shape"]?.let { choice("shape", NOVA_SHAPES[it] ?: it.lowercase()) },
            choice(
                "reshape",
                mapOf(
                    "OFF" to "off",
                    "ON" to "always",
                    "ALWAYS" to "always",
                    "LEGACY" to "unthemed",
                    "AUTO" to "unthemed",
                )[values["adaptive_icon_reshape"]],
            ),
            choice(
                "drawerSearch",
                mapOf("TOP" to "top", "BOTTOM" to "bottom", "NONE" to "off")[values["drawer_searchbar_position"]],
            ),
            choice(
                "drawerStyle",
                mapOf(
                    "VERTICAL" to "grid",
                    "HORIZONTAL" to "pages",
                    "HORIZONTAL_PAGINATED" to "pages",
                    "LIST" to "list",
                    "VERTICAL_LIST" to "list",
                )[values["drawer_style"]],
            ),
            choice(
                "searchBar",
                mapOf(
                    "DOCK_ABOVE_ICONS" to "dockAbove",
                    "DOCK_BELOW_ICONS" to "dockBelow",
                    "PERSISTENT" to "top",
                    "NONE" to "off",
                )[values["searchbar_placement"]],
            ),
            choice("drawerAlpha", percentStep(values["drawer_transparency"]?.toDoubleOrNull()?.div(255))),
            choice("showKeyboard", mapOf("true" to "on", "false" to "off")[values["drawer_show_keyboard_by_default"]]),
        )
        .toMap()

/** The database a favorites backup's layout is in: launcher.db or backup.db by name, else the first one. */
fun favoritesDb(archive: BackupArchive) =
    archive["launcher.db"]
        ?: archive["backup.db"]
        ?: archive["nova.db"]
        ?: archive.files.entries.firstOrNull { it.key.endsWith(".db") }?.value

/**
 * A favorites backup: [prefs] names the launcher's preferences files, the grid's source and the sign that a backup is
 * that launcher's; none for a catch-all.
 */
open class FavoritesFormat(override val name: Int, private val prefs: List<String>) : BackupFormat {
    override val reads = listOf(".db") + prefs

    override fun matches(archive: BackupArchive) =
        favoritesDb(archive) != null && (prefs.isEmpty() || prefs.any { it in archive })

    override fun read(context: Context, archive: BackupArchive): ImportedBackup {
        val db = favoritesDb(archive)!!
        val (rows, ranks) =
            runCatching { readFavorites(context, db) }
                // A database without a layout table isn't a launcher backup at all.
                .getOrElse { throw ImportProblem(context.withLaunchers(R.string.not_launcher_backup)) }
        val xml = prefs.joinToString("") { archive.text(it) }
        return withLauncherOwn(context, db, rows, ranks, prefValues(xml), importedPrefs(xml))
    }

    /**
     * The backup from its [rows] (pages in [ranks]) and grid [settings], with what only this launcher's preferences
     * ([values]) and tables (in database [db]) hold; none here.
     */
    protected open fun withLauncherOwn(
        context: Context,
        db: ByteArray,
        rows: List<ImportRow>,
        ranks: Map<Long, Int>,
        values: Map<String, String>,
        settings: Map<String, String>,
    ) = ImportedBackup(importToItems(rows, ranks, settings["dockCols"]?.toInt() ?: 5), settings, name)
}

object NovaFormat :
    FavoritesFormat(R.string.format_nova, listOf("nova.xml", "com.teslacoilsw.launcher_preferences.xml")) {
    override fun withLauncherOwn(
        context: Context,
        db: ByteArray,
        rows: List<ImportRow>,
        ranks: Map<Long, Int>,
        values: Map<String, String>,
        settings: Map<String, String>,
    ): ImportedBackup {
        val nova = readNovaTables(context, db)
        val dockCols = settings["dockCols"]?.toInt() ?: 5
        val dir = File(context.filesDir, IMPORTED_ICONS)
        val (own, swipesLeft) =
            novaRows(
                rows,
                nova.extras,
                nova.drawer.labels.keys,
                { novaIcon(it, nova.icons) { png -> saveIcon(dir, png) } },
                dockCols,
            )
        val (gestures, left) = gestureSettings(values, NOVA_GESTURES, ::novaAction)
        return ImportedBackup(
            importToItems(own, ranks.ifEmpty { usedScreenRanks(rows) }, dockCols),
            settings + novaLooks(values) + gestures,
            name,
            drawer = nova.drawer,
            gesturesLeft = left + swipesLeft,
        )
    }
}

/** Any other Launcher3-style backup: its layout comes over, its settings (whose names only it knows) don't. */
object Launcher3Format : FavoritesFormat(R.string.format_launcher3, emptyList()) {
    override val listed = false
}
