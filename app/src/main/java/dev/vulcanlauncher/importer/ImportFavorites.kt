package dev.vulcanlauncher.importer

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.net.Uri
import dev.vulcanlauncher.S
import dev.vulcanlauncher.icons.customCorners
import dev.vulcanlauncher.icons.customShape
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.SEARCH_BUTTONS
import dev.vulcanlauncher.model.appKey
import dev.vulcanlauncher.model.scheduleTime
import dev.vulcanlauncher.model.searchIconsValue
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.math.roundToInt

private fun File.deleteTree() {
    if (isDirectory) listFiles()?.forEach { it.deleteTree() }
    delete()
}

// A zip holding an SQLite database with a Launcher3-style `favorites` table (and, in older ones, `workspaceScreens` for
// the page order). Nova's .novabackup (see docs/nova-reference.md) adds its preferences XML with the grid settings;
// Nova
// 8.9.4 names them nova.db and nova.xml, older ones backup.db and com.teslacoilsw.launcher_preferences.xml.

/** [read] run on database [db], opened read-only from a copy that is deleted after. */
private fun <T> withDatabase(context: Context, db: ByteArray, read: (SQLiteDatabase) -> T): T {
    val dir =
        File(context.cacheDir, "launcher-import").apply {
            deleteTree()
            mkdirs()
        }
    val file = File(dir, "import.db")
    try {
        Files.write(file.toPath(), db)
        return SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use(read)
    } finally {
        dir.deleteTree()
    }
}

/** Column names present on [table] in [sql], or empty when the table does not exist. */
private fun tableColumns(sql: SQLiteDatabase, table: String): Set<String> =
    sql.rawQuery("PRAGMA table_info($table)", null).use { c ->
        LinkedHashSet<String>().apply {
            while (c.moveToNext()) {
                val idx = c.getColumnIndex("name")
                if (idx >= 0 && !c.isNull(idx)) add(c.getString(idx))
            }
        }
    }

private val FAVORITE_COLUMNS =
    listOf(
        "_id",
        "title",
        "intent",
        "container",
        "screen",
        "cellX",
        "cellY",
        "spanX",
        "spanY",
        "itemType",
        "profileId",
        "rank",
        "appWidgetProvider",
    )

private val NOVA_EXTRA_COLUMNS = listOf("_id", "novaFlags", "customIconSource", "flingUpIntent", "flingDownIntent")

/** Rows of the `favorites` table in database [db] and page order by screen _id; throws when it has no such table. */
fun readFavorites(context: Context, db: ByteArray): Pair<List<ImportRow>, Map<Long, Int>> =
    withDatabase(context, db) { sql ->
        val ranks = HashMap<Long, Int>()
        // fallback: a database without the table orders pages by screen _id; a damaged one is not read
        runCatching {
            sql.rawQuery(
                    "SELECT _id, screenRank FROM workspaceScreens ORDER BY screenRank LIMIT $MAX_IMPORT_ROWS",
                    null,
                )
                .use { c ->
                    var i = 0
                    while (c.moveToNext()) ranks[c.getLong(0)] = i++
                }
        }
            .unlessCorrupt {}
        val rows = ArrayList<ImportRow>()
        val existingCols = tableColumns(sql, "favorites")
        val projected = FAVORITE_COLUMNS.filter { it in existingCols }.ifEmpty { listOf("_id") }
        sql.rawQuery("SELECT ${projected.joinToString(", ")} FROM favorites LIMIT $MAX_IMPORT_ROWS", null).use { c ->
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

/**
 * A row of Nova's `drawer_groups`: [type] is its groupType, [color] its tabColor, [hideApps] whether a folder's apps
 * leave the drawer's list.
 */
class NovaGroup(
    val id: Long,
    val title: String,
    val type: String,
    val order: Int,
    val color: Int,
    val flags: Int = 0,
    val hideApps: Boolean = false,
)

/** Nova's tabColor when the tab has none of its own. */
private const val NOVA_NO_COLOR = 262914

/** drawer_groups flags of a smart folder Nova made itself (Games, Social…), which its drawer doesn't show. */
private const val NOVA_AUTO_FOLDER = 128

/** Nova's package: a home row of its own is one of its actions, or something only Nova has. */
private const val NOVA_PKG = "com.teslacoilsw.launcher"

/** novaFlags: widget has zero padding (Nova's Padding off / NO_WIDGET_PADDING). */
private const val NOVA_NO_WIDGET_PADDING = 1

/** novaFlags: the title is a name the user gave (an empty one hides the label, which Vulcan can't do per icon). */
private const val NOVA_CUSTOM_TITLE = 2

/** novaFlags of a folder: a tap opens its first app and a swipe the folder, as Vulcan's swipe "folder". */
private const val NOVA_SWIPE_FOLDER = 4

/** Extracts the drawer folder _id from a Nova component reference ("pkg/FOLDER:42" or "pkg/FOLDER:42#-1"). */
internal fun novaFolderRefId(component: String): Long? {
    val idx = component.indexOf("/FOLDER:")
    if (idx < 0) return null
    return component.substring(idx + 8).substringBefore('#').toLongOrNull()
}

/** Nova's own columns of a `favorites` row: novaFlags, customIconSource, flingUpIntent and flingDownIntent. */
class NovaExtra(val flags: Int = 0, val iconSource: String = "", val up: String = "", val down: String = "")

/**
 * A row of Nova's `customIcons`: where the icon came from ("android.resource://<pack>/drawable/<name>", empty for a
 * picked image) and the image Nova drew from it.
 */
class NovaIcon(val source: String, val image: ByteArray?)

/**
 * Nova's [rows] with what it keeps beyond Launcher3's columns ([extras] by _id), set the way Vulcan holds it: the names
 * the user gave, custom icons ([icon] turns a customIconSource into a Vulcan icon), swipe-up and swipe-down actions,
 * folders that open on a swipe, Nova's own action icons as Vulcan's actions, and dock pages. [renamed]: the apps
 * renamed in Nova's drawer. Returns the rows and how many icon swipes stay behind (an action Vulcan has no match for).
 */
fun novaRows(
    rows: List<ImportRow>,
    extras: Map<Long, NovaExtra>,
    renamed: Set<String>,
    icon: (String) -> String,
    dockCols: Int,
    drawerFolders: Map<Long, Pair<String, List<String>>> = emptyMap(),
    pagedDock: Boolean? = null,
    packs: Set<String>? = null,
): Pair<List<ImportRow>, Int> {
    // Nova 8's dock has pages: screen is the page and cellX the slot on it. An older one-page dock has the slot in
    // both.
    val paged = pagedDock ?: rows.any { it.container == -101L && it.screen.toDouble() != it.cellX }
    var left = 0
    var syntheticId = (rows.maxOfOrNull { it.id } ?: 0L) + 10_000L
    val expandedChildren = ArrayList<ImportRow>()
    val expansionCap = (MAX_IMPORT_ROWS - rows.size).coerceAtLeast(0)
    fun iconFor(source: String): String {
        val v = icon(source)
        if (packs == null || !v.startsWith("pack:")) return v
        return if (v.removePrefix("pack:").substringBefore(':') in packs) v else ""
    }
    val out = rows.map { r ->
        val e = extras[r.id] ?: NovaExtra()
        val component = intentComponent(r.intent)
        // A Nova drawer folder placed on home or dock ("pkg/FOLDER:<id>") becomes a real home folder with its apps.
        val drawerFolderId =
            if ((r.container == -100L || r.container == -101L) && component?.second?.startsWith("FOLDER:") == true)
                component.second.removePrefix("FOLDER:").substringBefore('#').toLongOrNull()
            else null
        val drawerFolder = drawerFolderId?.let(drawerFolders::get)?.takeIf { it.second.isNotEmpty() }
        if (drawerFolder != null) {
            val (folderTitle, appKeys) = drawerFolder
            for ((idx, key) in appKeys.withIndex()) {
                if (expandedChildren.size >= expansionCap) break
                val parsed = dev.vulcanlauncher.model.parseAppKey(key) ?: continue
                expandedChildren +=
                    ImportRow(
                        id = syntheticId++,
                        title = "",
                        intent = "#Intent;component=${parsed.first}/${parsed.second};end",
                        container = r.id,
                        screen = 0L,
                        cellX = idx.toDouble(),
                        cellY = 0.0,
                        spanX = 1.0,
                        spanY = 1.0,
                        itemType = ITEM_APP,
                        profileId = parsed.third,
                        rank = idx,
                    )
            }
            val up = e.up.takeIf { it.isNotBlank() }?.let(::novaAction)
            val down = e.down.takeIf { it.isNotBlank() }?.let(::novaAction)
            if (e.up.isNotBlank() && up == null) left++
            if (e.down.isNotBlank() && down == null) left++
            return@map r.withFields(
                title = r.title.ifEmpty { folderTitle },
                itemType = ITEM_FOLDER,
                action = "",
                named = true,
                icon = iconFor(e.iconSource),
                swipe = if (e.flags and NOVA_SWIPE_FOLDER != 0) "folder" else up.orEmpty(),
                swipeDown = down.orEmpty(),
                cellX = if (paged && r.container == -101L) r.screen * dockCols + r.cellX else r.cellX,
            )
        }
        val own = component?.first == NOVA_PKG
        // Nova's own icons ("App drawer", Nova Settings) become Vulcan's action; Nova's other things stay behind.
        val action = if (own) novaAction(r.intent)?.takeIf { it != "none" } else null
        val up =
            e.up.takeIf { it.isNotBlank() }?.let(::novaAction)?.takeIf { it != "first" || r.itemType == ITEM_FOLDER }
        val down =
            e.down.takeIf { it.isNotBlank() }?.let(::novaAction)?.takeIf { it != "first" || r.itemType == ITEM_FOLDER }
        if (e.up.isNotBlank() && up == null) left++
        if (e.down.isNotBlank() && down == null) left++
        val pad =
            if (
                (r.itemType == ITEM_WIDGET || r.itemType == ITEM_CUSTOM_WIDGET) &&
                    e.flags and NOVA_NO_WIDGET_PADDING != 0
            )
                0
            else -1
        r.withFields(
            itemType = if (own && action == null) ITEM_OWN else r.itemType,
            action = action.orEmpty(),
            // An app renamed only in Nova's drawer keeps its own name on home there; Vulcan has one name for both.
            named =
                e.flags and NOVA_CUSTOM_TITLE != 0 ||
                    r.itemType == ITEM_APP &&
                        component?.let { (p, c) -> appKey(p, c, maxOf(0L, r.profileId)) } in renamed,
            icon = iconFor(e.iconSource),
            swipe = if (r.itemType == ITEM_FOLDER && e.flags and NOVA_SWIPE_FOLDER != 0) "folder" else up.orEmpty(),
            swipeDown = down.orEmpty(),
            cellX = if (paged && r.container == -101L) r.screen * dockCols + r.cellX else r.cellX,
            pad = pad,
        )
    }
    return (if (expandedChildren.isEmpty()) out else out + expandedChildren) to left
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
 * Nova's default page ([value], its page index) as Vulcan's `defaultPage`, [pages] being Nova's pages to Vulcan's. An
 * empty page doesn't come over, so a default one becomes the page that takes its place.
 */
fun novaDefaultPage(value: String?, pages: Map<Long, Int>): Pair<String, String>? =
    value
        ?.trim()
        ?.toLongOrNull()
        ?.takeIf { it >= 0 }
        ?.let { p -> setting("defaultPage", pages[p] ?: pages.count { it.key < p }) }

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
    val rawMembers = members.groupBy({ it.first }, { it.second })
    val apps = rawMembers.mapValues { (_, c) -> c.mapNotNull { componentKey(it) }.distinct() }
    // A Nova tab's appgroups can reference nested drawer folders via "pkg/FOLDER:<id>#-1"; bind those folders to that
    // tab so Vulcan keeps them nested inside the same tab.
    val folderTabById = HashMap<Long, String>()
    for (g in groups) {
        if (g.type != "TAB_APP_GROUP") continue
        val title = g.title.trim().takeIf { it.isNotEmpty() } ?: continue
        for (raw in rawMembers[g.id].orEmpty()) {
            val fid = novaFolderRefId(raw) ?: continue
            folderTabById.putIfAbsent(fid, title)
        }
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
            val keys =
                rawMembers[g.id]
                    .orEmpty()
                    .filter { novaFolderRefId(it) == null }
                    .mapNotNull { componentKey(it) }
                    .distinct()
            // Keep a tab that only holds nested drawer folders so those folders aren't orphaned onto All apps.
            val hasNestedFolders =
                type == GroupType.TAB && rawMembers[g.id].orEmpty().any { novaFolderRefId(it) != null }
            if (keys.isEmpty() && !hasNestedFolders) return@mapNotNull null
            Group(
                g.title,
                type,
                keys,
                if (type == GroupType.TAB && g.color != NOVA_NO_COLOR) "#%06X".format(g.color and 0xFFFFFF) else null,
                keepInDrawer = !(type == GroupType.FOLDER && g.hideApps),
                tab = if (type == GroupType.FOLDER) folderTabById[g.id] else null,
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

/**
 * What Nova's database holds beyond Launcher3's tables: its drawer, its own `favorites` columns by _id, its icons, the
 * custom icons set in its drawer ([drawerIcons], a customIconSource by app key), and drawer folders by _id for
 * expanding drawer folders placed on home/dock.
 */
class NovaTables(
    val drawer: ImportedDrawer,
    val extras: Map<Long, NovaExtra>,
    val icons: Map<Long, NovaIcon>,
    val drawerIcons: Map<String, String> = emptyMap(),
    val drawerFolders: Map<Long, Pair<String, List<String>>> = emptyMap(),
)

/** More than any icon Nova saves (2 to 10 KB): a bigger image isn't kept. */
private const val MAX_ICON_BYTES = 1 shl 20

/** This result's value, or [fallback]'s when it failed, but for a damaged database: that is thrown. */
fun <T> Result<T>.unlessCorrupt(fallback: () -> T): T = getOrElse {
    if (it is SQLiteDatabaseCorruptException) throw it else fallback()
}

/** [NovaTables] from database [db]; each part empty for a database without it. Throws when it is damaged. */
fun readNovaTables(context: Context, db: ByteArray): NovaTables =
    withDatabase(context, db) { sql ->
        // fallback: a table this Nova version doesn't have reads as empty; a damaged database is not read
        fun <T> rows(query: String, row: (android.database.Cursor) -> T): List<T> = runCatching {
            sql.rawQuery("$query LIMIT $MAX_IMPORT_ROWS", null).use { c ->
                ArrayList<T>().apply { while (c.moveToNext()) add(row(c)) }
            }
        }
            .unlessCorrupt { emptyList() }
        fun android.database.Cursor.s(i: Int) = if (isNull(i)) "" else getString(i)
        // By name, as columns come and go between Nova versions.
        fun android.database.Cursor.str(n: String) = getColumnIndex(n).let { if (it < 0) "" else s(it) }
        fun android.database.Cursor.num(n: String, def: Int = 0) =
            getColumnIndex(n).let { if (it < 0 || isNull(it)) def else getInt(it) }
        fun android.database.Cursor.lng(n: String) =
            getColumnIndex(n).let { if (it < 0 || isNull(it)) 0L else getLong(it) }
        // Each app's (componentName, profileId, title) with its customIconSource.
        val apps =
            rows("SELECT * FROM allapps") { c ->
                Triple(c.str("componentName"), c.lng("profileId"), c.str("title")) to c.str("customIconSource")
            }
        val drawerGroups =
            rows("SELECT * FROM drawer_groups") { c ->
                NovaGroup(
                    c.lng("_id"),
                    c.str("title"),
                    c.str("groupType"),
                    c.num("tabOrder"),
                    c.num("tabColor", NOVA_NO_COLOR),
                    c.num("flags"),
                    c.num("hideApps") != 0,
                )
            }
        val groupMembers = rows("SELECT groupId, component FROM appgroups") { it.getLong(0) to it.s(1) }
        val appsByGroup =
            groupMembers.groupBy({ it.first }, { it.second }).mapValues { (_, c) ->
                c.mapNotNull { componentKey(it) }.distinct()
            }
        val drawerFolders =
            drawerGroups
                .filter { it.type == "FOLDER_APP_GROUP" && it.flags and NOVA_AUTO_FOLDER == 0 }
                .associate { g -> g.id to (g.title to appsByGroup[g.id].orEmpty()) }
        val favCols = runCatching {
            tableColumns(sql, "favorites").filter { it in NOVA_EXTRA_COLUMNS }
        }
            .unlessCorrupt { emptyList() }
        NovaTables(
            novaDrawer(drawerGroups, groupMembers, apps.map { it.first }),
            if (favCols.isEmpty()) emptyMap()
            else
                rows("SELECT ${favCols.joinToString(", ")} FROM favorites") { c ->
                        c.lng("_id") to
                            NovaExtra(
                                c.num("novaFlags"),
                                c.str("customIconSource"),
                                c.str("flingUpIntent"),
                                c.str("flingDownIntent"),
                            )
                    }
                    .toMap(),
            // An image too big to keep is left in the database, so it can't fill the cursor's window: only its row
            // goes.
            rows(
                    "SELECT _id, source, CASE WHEN LENGTH(icon) <= $MAX_ICON_BYTES THEN icon END FROM customIcons",
                ) { c ->
                    c.getLong(0) to NovaIcon(c.s(1), c.getBlob(2)?.takeIf { it.size <= MAX_ICON_BYTES })
                }
                .toMap(),
            apps
                .mapNotNull { (app, source) ->
                    source.takeIf { it.isNotBlank() }?.let { s -> componentKey("${app.first}#${app.second}")?.to(s) }
                }
                .toMap(),
            drawerFolders,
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
// fallback: an image that can't be saved leaves the item its app's own icon
private fun saveIcon(dir: File, png: ByteArray): String? = runCatching {
    val hash = MessageDigest.getInstance("SHA-256").digest(png).take(12).joinToString("") { "%02x".format(it) }
    val f = File(dir.apply { mkdirs() }, "$hash.png")
    if (!f.exists()) Files.write(f.toPath(), png)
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
        // fallback: a table this Lawnchair version doesn't have reads as empty; a damaged database is not read
        fun <T> rows(query: String, row: (android.database.Cursor) -> T): List<T> = runCatching {
            sql.rawQuery("$query LIMIT $MAX_IMPORT_ROWS", null).use { c ->
                ArrayList<T>().apply { while (c.moveToNext()) add(row(c)) }
            }
        }
            .unlessCorrupt { emptyList() }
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
        "long_menu_intent" to "longMenu",
    )

/** Nova's own actions (LAUNCHER_ACTION) that Vulcan has. */
private val NOVA_ACTIONS =
    mapOf(
        "NONE" to "none",
        "APP_DRAWER" to "drawer",
        "APP_SEARCH" to "search",
        "GLOBAL_SEARCH" to "search",
        "TEXT_SEARCH" to "search",
        "GOOGLE_SEARCH" to "search",
        "PLAY_STORE" to "app:com.android.vending/com.android.vending.AssetBrowserActivity/0",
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
        // A folder's swipe only: anywhere else Vulcan has no first item to open, so it stays behind.
        "FIRST_ITEM_IN_FOLDER" to "first",
    )

/**
 * The Vulcan action for a Nova gesture value ("Label$#Intent;…;end"): its LAUNCHER_ACTION, Nova's settings, or an app.
 */
fun novaAction(value: String): String? {
    val intent =
        value.indexOf("#Intent;").let { if (it >= 0) value.substring(it) else value.substringAfter("$", value) }
    Regex(";S\\.LAUNCHER_ACTION=([A-Z_]+);").find(intent)?.let {
        // Nova's "go to page" holds its page, 0-based like Vulcan's.
        if (it.groupValues[1] == "GOTO_SCREEN")
            return Regex(";i\\.PAGE_NUMBER=(\\d{1,2});").find(intent)?.let { p -> "page:${p.groupValues[1].toInt()}" }
        return NOVA_ACTIONS[it.groupValues[1]]
    }
    val raw = Regex(";component=([^;]+);").find(intent)?.groupValues?.get(1) ?: return null
    // fallback: a malformed %xx is read as written
    val component = runCatching { java.net.URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw)
    if (component.startsWith("com.teslacoilsw.launcher/"))
        return "settings".takeIf { component.endsWith("SettingsActivity") }
    // Preserve work-profile serial appended after `;end` (e.g. "Inbox$#Intent;...;end 12") or in `;l.profile=`.
    val serial =
        Regex(";end\\s+(\\d+)\\s*$").find(intent)?.groupValues?.get(1)?.toLongOrNull()
            ?: Regex(";[il]\\.profile(?:Id)?=(\\d+);").find(intent)?.groupValues?.get(1)?.toLongOrNull()
            ?: 0L
    return appAction(componentKey(if (serial > 0L && '#' !in component) "$component#$serial" else component))
}

/** Nova's night_mode values, as Vulcan's nightMode. */
private val NOVA_NIGHT =
    mapOf(
        "OFF" to "off",
        "NEVER" to "off",
        "ALWAYS" to "on",
        "SYSTEM" to "system",
        "DEFAULT" to "system",
        "AUTO" to "sun",
        "CUSTOM" to "schedule",
    )

/**
 * The icon pack's package from Nova's theme_icon_pack ("Label:GO:<package>:false", and ":<id>" when it has one), null
 * for Nova's own icons. Vulcan keeps it only when that pack is installed (readForReview).
 */
fun novaIconPack(value: String?): String? =
    value
        ?.split(':')
        ?.drop(1)
        ?.lastOrNull { Regex("[A-Za-z]\\w*(\\.[A-Za-z_]\\w*)+").matches(it) }
        ?.takeIf { it != NOVA_PKG }

/**
 * Nova's icon shapes by name, where Vulcan's name differs (or the nearest it has); the rest are Vulcan's lowercased.
 */
private val NOVA_SHAPES =
    mapOf(
        "DEFAULT" to "system",
        "NONE" to "system",
        "FOLDER_PLATFORM" to "system",
        "ROUNDED_SQUARE" to "rounded",
        "NEXUS_SQUARE" to "rounded",
        "LG_SQUARE" to "rounded",
        "SAMSUNG_SQUIRCLE" to "squircle",
        "SAMSUNG_SQUIRCLE_LEGACY" to "squircle",
        "HUAWEI_SQUIRCLE" to "squircle",
        "HEXAGON_90" to "hexagon",
    )

private val NOVA_CORNER_PAT = java.util.regex.Pattern.compile("\\{(\\d{1,2}):(ROUND|SQUIRCLE|CROP)\\}")
private val DOCK_BG_CORNER_PAT = java.util.regex.Pattern.compile("\\{(\\d+):")
private val SEARCH_BTN_PAT = java.util.regex.Pattern.compile("\\{([A-Z_]+)\\}")

/**
 * Nova's custom icon shape, "{SHAPE:{22:CROP}:{TR}:{BL}:{BR}:…}" (each corner 0–50, Nova's percentage ÷ 2, and ROUND,
 * CROP or SQUIRCLE), as Vulcan's `custom:` shape, which goes round clockwise. Null when it isn't one.
 */
fun novaCustomShape(value: String): String? {
    val style = mapOf("ROUND" to 'r', "SQUIRCLE" to 's', "CROP" to 'c')
    val c = ArrayList<Pair<Char, Int>>(4)
    val m = NOVA_CORNER_PAT.matcher(value.substringAfter("{SHAPE:", ""))
    while (m.find()) {
        c += style.getValue(m.group(2)!!) to m.group(1)!!.toInt()
    }
    if (c.size != 4) return null
    return customShape(listOf(c[0], c[1], c[3], c[2])).takeIf { customCorners(it) != null }
}

/**
 * Nova's value of each setting it stores only once changed, so a backup without one had this (T3-14). Only the ones
 * [novaLooks] or [NOVA_GESTURES] read: an absent key then sets what Nova showed, not whatever Vulcan had.
 */
val NOVA_DEFAULTS =
    mapOf(
        "adaptive_icon_reshape" to "ON",
        "adaptive_icon_prefer_legacy" to "false",
        "adaptive_icon_anim" to "true",
        "icon_normalization" to "true",
        "icon_normalization_shadows" to "true",
        "widget_corner_radius" to "16",
        "desktop_scroll_indicator" to "LINE",
        "wallpaper_scrolling" to "ON",
        "desktop_infinite_scroll" to "false",
        "desktop_lock" to "false",
        "desktop_default_page" to "0",
        "widget_overlap" to "false",
        "auto_add_shortcuts" to "false",
        // Icon size 125 %; the dock, drawer and folders match it.
        "desktop_cellspecs" to "1.25:true:13.0:262914:true:sans-serif-condensed:true:false",
        "dock_cellspecs" to "1.25:false:13.0:262914:true:sans-serif-condensed:true:true",
        "drawer_cellspecs" to "1.25:true:13.0:262914:false:sans-serif-condensed:true:true",
        "folder_cellspecs" to "1.25:true:13.0:262914:false:sans-serif-condensed:true:true",
        "folder_window_config" to "WINDOW:255:#ffffffff:24:true:true:3:4:HORIZONTAL:true:false:true",
        "folder_icon_config" to "NONE:GRID:true:#40302:160:true:false",
        "dock_enable" to "true",
        "dock_pages_count" to "1",
        "dock_background" to "false",
        "dock_infinite_scroll" to "false",
        "dock_overlay" to "false",
        "dock_autoclose" to "false",
        "dock_remember_position" to "false",
        "dock_show_shadow" to "false",
        "show_drop_targets" to "false",
        "drawer_style" to "VERTICAL",
        "drawer_searchbar_position" to "TOP",
        "searchbar_placement" to "DOCK_BELOW_ICONS",
        "drawer_show_keyboard_by_default" to "false",
        "drawer_predictive_apps" to "true",
        "drawer_predictive_shortcuts" to "true",
        "drawer_animation" to "SLIDE",
        "drawer_infinite_scroll" to "false",
        "drawer_fastscroll" to "true",
        "drawer_user_reset" to "true",
        "drawer_pull_to_search" to "false",
        "drawer_folders_before_apps" to "true",
        "drawer_isolate_tabs" to "false",
        "drawer_autoclose" to "false",
        "branch_search_contacts" to "false",
        "nova_now" to "true",
        "show_notification_bar" to "true",
        "notification_bar_dark_icons" to "AUTO",
        "notification_bar_hide_clock" to "DISABLED",
        "activity_animation" to "PSEUDO_PIE",
        "popup_menu_include_notifications" to "true",
        "show_undo_bar" to "true",
        "unread_count" to "false",
        "unread_count_provider" to "COUNTLESS",
        "unread_count_position" to "TOP_RIGHT",
        "night_mode" to "DEFAULT",
        "night_mode_custom_sunrise" to "360",
        "night_mode_custom_sunset" to "1320",
        "home_button_intent" to "#Intent;S.LAUNCHER_ACTION=APP_SEARCH;end",
        "home_button_action_default_page_only" to "true",
        "long_menu_intent" to "#Intent;S.LAUNCHER_ACTION=TEXT_SEARCH;end",
        "drawer_swipe_haptic" to "true",
        "gesture_pinch_out" to "#Intent;S.LAUNCHER_ACTION=SHOW_RECENT_APPS;end",
    )

/** Nova's on/off settings by name, with the Vulcan setting each is. */
private val NOVA_SWITCHES =
    mapOf(
        "icon_normalization" to "normalize",
        "icon_normalization_shadows" to "iconShadow",
        "adaptive_icon_prefer_legacy" to "legacyIcons",
        "desktop_infinite_scroll" to "infiniteScroll",
        "desktop_lock" to "lockLayout",
        "widget_overlap" to "widgetOverlap",
        "auto_add_shortcuts" to "autoAdd",
        "dock_enable" to "dock",
        "dock_infinite_scroll" to "dockInfinite",
        "dock_overlay" to "dockOverlay",
        "drawer_infinite_scroll" to "drawerInfinite",
        // Nova has two (drawer swipe, swipe down); Vulcan's one switch takes the drawer's.
        "drawer_swipe_haptic" to "haptics",
        "drawer_show_keyboard_by_default" to "showKeyboard",
        "drawer_predictive_apps" to "frequent",
        "drawer_fastscroll" to "fastScroll",
        "drawer_pull_to_search" to "pullToSearch",
        "drawer_folders_before_apps" to "foldersFirst",
        "drawer_isolate_tabs" to "isolateTabs",
        // Nova's App drawer › Advanced › "Automatically close".
        "drawer_autoclose" to "closeAfterLaunch",
        "branch_search_contacts" to "contactSearch",
        "nova_now" to "nowPage",
        "popup_menu_include_notifications" to "popupNotifications",
        "show_undo_bar" to "undoBar",
        "home_button_action_default_page_only" to "homeFirst",
        // Look & feel › Drop targets: the page zooms out as a drag starts.
        "show_drop_targets" to "dragZoom",
    )

/** Nova's page effects by name, with Vulcan's; NONE (no effect) is the plain slide. */
private val NOVA_EFFECTS =
    mapOf(
        "NONE" to "simple",
        "SIMPLE" to "simple",
        "CUBE" to "cube",
        "CARDSTACK" to "cardStack",
        "TABLET" to "tablet",
        "REVOLVING_DOOR" to "revolvingDoor",
        "FLIP" to "flip",
        "FLIP_VERTICAL" to "flipVertical",
        "IN_AND_OUT" to "inOut",
        "ACCORDION" to "accordion",
        "GLASS" to "glass",
        "WIPE" to "wipe",
        "ZOOMFADE" to "zoomFade",
        "THROW" to "throw",
    )

/** Nova's app-open animations by name, with Vulcan's nearest. */
private val NOVA_LAUNCH_ANIMS =
    mapOf(
        "SYSTEM" to "system",
        "CIRCLE" to "circle",
        "MARSHMALLOW" to "reveal",
        "PSEUDO_PIE" to "zoom",
        "JELLYBEAN" to "zoom",
        // Blink plays the system's own animation on Android 12 and later (recorded on 17).
        "ICS" to "system",
        "SLIDE_UP" to "slideUp",
        "SLIDE" to "slideLeft",
    )

/** Nova's icon size unit: a cellspecs scale of 1 is this many dp. */
private const val NOVA_ICON_DP = 48

/**
 * One of Nova's `desktop_`/`dock_`/`drawer_`/`folder_cellspecs` ("scale:labels:labelSp:colour:shadow:font:singleLine:
 * matchDesktop"): the icon in dp (Vulcan's 4 dp steps), the label's size in whole sp and font ("" is the system's).
 */
class NovaCells(
    val dp: Int,
    val labels: Boolean,
    val labelSp: Int,
    val shadow: Boolean,
    val font: String,
    val oneLine: Boolean,
    val matchDesktop: Boolean,
)

/** [NovaCells] from Nova's string, null for one that isn't. */
fun novaCells(value: String?): NovaCells? {
    val f = value?.split(':')?.takeIf { it.size >= 8 } ?: return null
    val scale = f[0].toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: return null
    return NovaCells(
        ((scale * NOVA_ICON_DP / 4).coerceIn(0.0, 100.0).roundToInt() * 4).coerceIn(32, 96),
        f[1] == "true",
        (f[2].toDoubleOrNull()?.takeIf { it.isFinite() } ?: 13.0).roundToInt().coerceIn(8, 24),
        f[4] == "true",
        f[5].ifEmpty { "system" },
        f[6] == "true",
        f[7] == "true",
    )
}

/**
 * Vulcan settings from Nova's preferences [values]: icons (pack, shape, size, normalising), labels, home, dock, drawer,
 * folders, the search bar, system bars, badges and night mode. A key [values] doesn't hold leaves that setting as it
 * is; [NovaFormat] fills in [NOVA_DEFAULTS] first.
 */
fun novaLooks(values: Map<String, String>): Map<String, String> =
    LinkedHashMap<String, String>().apply {
        fun set(ours: String, v: String?) {
            choice(ours, v)?.let { (k, x) -> put(k, x) }
        }
        fun onOff(b: Boolean) = if (b) "on" else "off"
        fun v(theirs: String) = values[theirs]
        novaIconPack(v("theme_icon_pack"))?.let { put("iconPack", it) }
        set("nightMode", NOVA_NIGHT[v("night_mode")])
        // A schedule is minutes after midnight in Nova, the time ("22:30") in Vulcan.
        if (v("night_mode") == "CUSTOM") {
            set("nightStart", v("night_mode_custom_sunset")?.toIntOrNull()?.let { scheduleTime(it.mod(1440)) })
            set("nightEnd", v("night_mode_custom_sunrise")?.toIntOrNull()?.let { scheduleTime(it.mod(1440)) })
        }
        v("adaptive_icon_shape")?.let { set("shape", novaCustomShape(it) ?: NOVA_SHAPES[it] ?: it.lowercase()) }
        set(
            "reshape",
            mapOf("OFF" to "off", "ON" to "always", "ALWAYS" to "always", "LEGACY" to "unthemed", "AUTO" to "unthemed")[
                v("adaptive_icon_reshape")],
        )
        for ((theirs, ours) in NOVA_SWITCHES) set(ours, mapOf("true" to "on", "false" to "off")[v(theirs)])
        // Stored the other way round: false is "Remember position" on.
        set("rememberPosition", mapOf("false" to "on", "true" to "off")[v("drawer_user_reset")])
        // An auto-closing dock writes dock_enable=false each time it closes after a launch; the dock is still there.
        if (v("dock_autoclose") == "true") set("dock", "on")
        setting("dockPages", v("dock_pages_count")?.toIntOrNull())?.let { (k, x) -> put(k, x) }
        // Dock › Automatically close, else Remember position: off sends a dock of 2+ pages back to its first page.
        val dockPaged = (v("dock_pages_count")?.toIntOrNull() ?: 1) >= 2
        set(
            "dockAfterLaunch",
            when {
                v("dock_autoclose") == "true" -> "close"
                v("dock_remember_position") == "false" && dockPaged -> "first"
                v("dock_autoclose") != null || v("dock_remember_position") != null -> "stay"
                else -> null
            },
        )
        // Icon layout: home's sets the size the dock, drawer and folders take when they match it.
        val home = novaCells(v("desktop_cellspecs"))
        home?.let { c ->
            set("iconSize", "${c.dp}")
            set("labels", onOff(c.labels))
            set("labelSize", "${c.labelSp}")
            set("labelShadow", onOff(c.shadow))
            set("labelFont", c.font)
            set("labelLines", if (c.oneLine) "1" else "2")
        }
        fun size(c: NovaCells) = if (c.matchDesktop) "home" else "${c.dp}"
        novaCells(v("dock_cellspecs"))?.let { c ->
            set("dockIconSize", size(c))
            set(
                "dockLabels",
                when {
                    !c.labels -> "off"
                    c.labelSp == home?.labelSp -> "on"
                    else -> "${c.labelSp}"
                },
            )
        }
        novaCells(v("drawer_cellspecs"))?.let { c ->
            set("drawerIconSize", size(c))
            set("drawerLabels", onOff(c.labels))
            set("drawerLabelSize", if (c.labelSp == home?.labelSp) "home" else "${c.labelSp}")
        }
        novaCells(v("folder_cellspecs"))?.let { c ->
            set("folderIconSize", size(c))
            set(
                "folderLabelSize",
                when {
                    !c.labels -> "off"
                    c.labelSp == home?.labelSp -> "home"
                    else -> "${c.labelSp}"
                },
            )
            set("folderLabelFont", if (c.font == home?.font) "home" else c.font)
        }
        // mode:alpha:colour:radius:card:showName:rows:cols:scroll:shadow:alignBottom:…; Nova keeps the colours
        // elsewhere.
        v("folder_window_config")
            ?.split(':')
            ?.takeIf { it.size >= 9 }
            ?.let { f ->
                set("folderWindow", mapOf("WINDOW" to "popup", "IMMERSIVE" to "fullscreen")[f[0]])
                set("folderRadius", f[3].toIntOrNull()?.let { "${((it.coerceIn(0, 48) + 2) / 4 * 4).coerceIn(0, 48)}" })
                // Nova shows the name under the icons, as Vulcan's "bottom".
                set("folderNames", mapOf("true" to "bottom", "false" to "off")[f[5]])
                // Rows shown before it scrolls. Nova's columns are a most the window shrinks from, which Vulcan's auto
                // is;
                // Vulcan's number is a fixed width.
                set("folderRows", f[6])
                set("folderScroll", f[8].lowercase())
            }
        // background:preview:clip:colour:alpha:outline:…; Nova 8.9.4 keeps its colours in color_scheme_day instead, and
        // its
        // colour screens leave this one as it was.
        v("folder_icon_config")
            ?.split(':')
            ?.takeIf { it.size >= 4 }
            ?.let { f ->
                set(
                    "folderBg",
                    mapOf(
                        "DEFAULT" to "icon",
                        "CIRCLE" to "circle",
                        "SQUIRCLE" to "squircle",
                        "SQUARE" to "square",
                        "FOLDER_PLATFORM" to "platform",
                    )[f[0]],
                )
                set(
                    "folderPreview",
                    when {
                        f[1] == "GRID_9" -> "grid3"
                        f[1].startsWith("RADIAL") -> "radial"
                        f[1].startsWith("FAN") -> "fan"
                        else -> f[1].lowercase()
                    },
                )
                set("folderClip", mapOf("true" to "on", "false" to "off")[f[2]])
                if (f.size >= 7) set("folderFirstBig", mapOf("true" to "on", "false" to "off")[f[6]])
            }
        // enabled:{corners…}:padding:behindNav.
        v("dock_background")?.let { bg ->
            var hasRadius = false
            val m = DOCK_BG_CORNER_PAT.matcher(bg)
            while (m.find()) {
                if ((m.group(1)?.toIntOrNull() ?: 0) > 0) {
                    hasRadius = true
                    break
                }
            }
            set("dockBg", if (!bg.startsWith("true")) "none" else if (hasRadius) "rounded" else "rect")
            if (bg.startsWith("true"))
                set("dockBehindNav", mapOf("true" to "on", "false" to "off")[bg.substringAfterLast(':')])
        }
        set("scrollEffect", NOVA_EFFECTS[v("scroll_effect")])
        set(
            "wallpaperScroll",
            mapOf("ON" to "on", "DISABLED" to "off", "REVERSE" to "reverse")[v("wallpaper_scrolling")],
        )
        set(
            "indicator",
            mapOf("NONE" to "none", "CIRCLE" to "plain", "DOT" to "plain", "LINE" to "line")[
                v("desktop_scroll_indicator")],
        )
        // Nova's 2 dp steps to Vulcan's 4.
        set(
            "widgetRadius",
            v("widget_corner_radius")?.toIntOrNull()?.let { "${((it.coerceIn(0, 32) + 2) / 4 * 4).coerceIn(0, 32)}" },
        )
        set(
            "orientation",
            mapOf(
                "NOSENSOR" to "portrait",
                "PORTRAIT" to "portrait",
                "UNSPECIFIED" to "auto",
                "LANDSCAPE" to "landscape",
            )[v("screen_orientation")],
        )
        set("statusBar", mapOf("true" to "show", "false" to "hide")[v("show_notification_bar")])
        // Desktop › Screen-edge shadow, under a shown bar.
        if (v("dock_show_shadow") == "true" && v("show_notification_bar") != "false") set("statusBar", "shadow")
        set("darkStatusIcons", mapOf("AUTO" to "auto", "ON" to "on", "OFF" to "off")[v("notification_bar_dark_icons")])
        set(
            "hideClock",
            mapOf("DISABLED" to "off", "HOMEPAGE" to "page", "DESKTOP" to "on", "ALL" to "on")[
                v("notification_bar_hide_clock")],
        )
        set("launchAnim", NOVA_LAUNCH_ANIMS[v("activity_animation")])
        // Nova's adaptive-icon animation sways the held icon's picture: Wiggle's "Held icon".
        set("wiggle", mapOf("true" to "held", "false" to "off")[v("adaptive_icon_anim")])
        set(
            "badges",
            if (v("unread_count") != "true") v("unread_count")?.let { "off" }
            else mapOf("NUMERIC" to "numeric", "DYNAMIC" to "dynamic")[v("unread_count_provider")] ?: "dots",
        )
        set(
            "badgePos",
            mapOf(
                "TOP_LEFT" to "topLeft",
                "TOP_RIGHT" to "topRight",
                "BOTTOM_LEFT" to "bottomLeft",
                "BOTTOM_RIGHT" to "bottomRight",
            )[v("unread_count_position")],
        )
        set(
            "drawerSearch",
            mapOf("TOP" to "top", "BOTTOM" to "bottom", "NONE" to "off")[v("drawer_searchbar_position")],
        )
        set(
            "drawerStyle",
            mapOf(
                "VERTICAL" to "grid",
                "HORIZONTAL" to "pages",
                "HORIZONTAL_PAGINATED" to "pages",
                "LIST" to "list",
                "VERTICAL_LIST" to "list",
            )[v("drawer_style")],
        )
        set(
            "searchBar",
            mapOf(
                "DOCK_ABOVE_ICONS" to "dockAbove",
                "DOCK_BELOW_ICONS" to "dockBelow",
                "PERSISTENT" to "top",
                // Nova's own search widget doesn't come over (it's Nova's); a bar at the top is the nearest.
                "WIDGET" to "top",
                "NONE" to "off",
            )[v("searchbar_placement")],
        )
        set("searchIcons", novaSearchIcons(v("desktop_searchbar_style")))
        set("drawerAnim", v("drawer_animation")?.lowercase()) // ZOOM, SLIDE, FADE
        // Nova's shortcut chips sit beside its frequent apps; Vulcan's come with them.
        if (v("drawer_predictive_shortcuts") == "true" && v("drawer_predictive_apps") != "false")
            set("frequent", "shortcuts")
        // Hidden, or above or below the apps: Vulcan's bottom controls put the tabs under them. CLASSIC is the name
        // Nova's
        // "Classic" tab type is taken to have (its default, BUBBLE, is seen); Vulcan's underline is the nearest.
        val tabBar = v("drawer_tabbar_position")
        set("tabBar", if (tabBar == "NONE") "off" else mapOf("CLASSIC" to "underline")[v("drawer_tab_style")])
        if (tabBar == "BOTTOM") set("fillFromBottom", "controls")
        // ROWSxCOLS, as drawer_grid. Left automatic when it's Nova's own, the portrait grid turned round.
        fun grid(g: String?) = Regex("^(\\d+)x(\\d+)").find(g.orEmpty().trim())?.destructured?.let { (r, c) -> r to c }
        val land = grid(v("drawer_grid_land"))
        if (land != null && land != grid(v("drawer_grid"))?.let { (r, c) -> c to r })
            set("drawerGridLand", "${land.second}x${land.first}")
    }

/**
 * Vulcan's `searchIcons` from Nova's `desktop_searchbar_style` ("{look}:monochrome:{LOGO}:{ACTIONS}", braces nested):
 * Nova's own logo is Vulcan's, its magnifier or the Google G the magnifier; the action icons Vulcan has, the first two.
 */
fun novaSearchIcons(style: String?): String? {
    val parts = ArrayList(listOf(StringBuilder()))
    var depth = 0
    for (ch in style ?: return null) {
        if (ch == '{') depth++
        if (ch == '}') depth--
        if (ch == ':' && depth == 0) parts += StringBuilder() else parts.last().append(ch)
    }
    if (parts.size < 4) return null
    val logo = parts[2].toString()
    val buttons = ArrayList<String>(2)
    val bm = SEARCH_BTN_PAT.matcher(parts[3])
    while (bm.find() && buttons.size < 2) {
        val btn = NOVA_ACTIONS[bm.group(1)]?.takeIf(SEARCH_BUTTONS::contains) ?: continue
        if (btn !in buttons) buttons += btn
    }
    return searchIconsValue(
        when {
            "fatter_search" in logo || "favicon:" in logo -> "search"
            "APP_SEARCH" in logo -> "vulcan"
            else -> "none"
        },
        buttons,
    )
}

/** Non-empty database candidates in priority order: launcher.db, backup.db, nova.db, then any other .db file. */
fun favoritesDbs(archive: BackupArchive): List<ByteArray> =
    ArrayList<ByteArray>().apply {
        val named = listOf("launcher.db", "backup.db", "nova.db")
        for (k in named) archive[k]?.takeIf { it.isNotEmpty() }?.let(::add)
        for ((k, v) in archive.files) if (k.endsWith(".db") && k !in named && v.isNotEmpty()) add(v)
    }

/** The database a favorites backup's layout is in: launcher.db or backup.db by name, else the first non-empty one. */
fun favoritesDb(archive: BackupArchive) = favoritesDbs(archive).firstOrNull()

/**
 * A favorites backup: [prefs] names the launcher's preferences files, the grid's source and the sign that a backup is
 * that launcher's; none for a catch-all.
 */
open class FavoritesFormat(override val name: Int, private val prefs: List<String>) : BackupFormat {
    override val reads = listOf(".db") + prefs

    override fun matches(archive: BackupArchive) =
        favoritesDbs(archive).isNotEmpty() && (prefs.isEmpty() || prefs.any { it in archive })

    override fun read(context: Context, archive: BackupArchive): ImportedBackup {
        val (db, loaded) =
            favoritesDbs(archive).firstNotNullOfOrNull { candidate ->
                // fallback: a database without a favorites table is another file; a damaged one fails the import
                runCatching { readFavorites(context, candidate) }.unlessCorrupt { null }?.let { candidate to it }
            }
                // A database without a layout table isn't a launcher backup at all.
                ?: throw ImportProblem(context.withLaunchers(S.s.not_launcher_backup))
        val (rows, ranks) = loaded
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
    ) =
        ImportedBackup(
            importToItems(
                rows,
                ranks,
                settings["dockCols"]?.toInt() ?: 5,
                subgrid = settings["subgrid"] == "on",
                folderName = context.getString(S.s.folder),
            ),
            settings,
            name,
        )
}

object NovaFormat : FavoritesFormat(S.s.format_nova, listOf("nova.xml", "com.teslacoilsw.launcher_preferences.xml")) {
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
        val isNova8 = "desktop_grid" in values || "workspace_screen_count" in values || "drawer_grid" in values
        val pagedDock =
            if (
                isNova8 &&
                    ranks.isEmpty() &&
                    (values["dock_pages_count"]?.toIntOrNull() ?: 1) > 1 &&
                    rows
                        .filter { it.container == -101L }
                        .all { it.screen >= 0L && it.cellX >= 0.0 && it.cellX < dockCols }
            )
                true
            else null
        val (own, swipesLeft) =
            novaRows(
                rows,
                nova.extras,
                nova.drawer.labels.keys,
                { novaIcon(it, nova.icons) { png -> saveIcon(dir, png) } },
                dockCols,
                nova.drawerFolders,
                pagedDock = pagedDock,
                // fallback: if installed icon packs can't be queried, keep imported pack refs unfiltered
                packs =
                    runCatching { dev.vulcanlauncher.icons.iconPacks(context).map { it.first }.toSet() }.getOrNull(),
            )
        // Nova stores a setting only once it's changed: one the backup doesn't hold is Nova's default.
        val all = NOVA_DEFAULTS + values
        val (gestures, left) = gestureSettings(all, NOVA_GESTURES, ::novaAction)
        val d = nova.drawer
        val drawerIcons =
            nova.drawerIcons
                .mapValues { (_, source) -> novaIcon(source, nova.icons) { png -> saveIcon(dir, png) } }
                .filterValues { it.isNotEmpty() }
        val pages = ranks.ifEmpty { usedScreenRanks(rows) }
        return ImportedBackup(
            importToItems(
                own,
                pages,
                dockCols,
                subgrid = settings["subgrid"] == "on",
                folderName = context.getString(S.s.folder),
            ),
            settings + novaLooks(all) + gestures + listOfNotNull(novaDefaultPage(all["desktop_default_page"], pages)),
            name,
            drawer = ImportedDrawer(d.groups, d.hidden, d.labels, drawerIcons),
            gesturesLeft = left + swipesLeft,
            settingsLeft = true,
        )
    }
}

/** Any other Launcher3-style backup: its layout comes over, its settings (whose names only it knows) don't. */
object Launcher3Format : FavoritesFormat(S.s.format_launcher3, emptyList()) {
    override val listed = false
}
