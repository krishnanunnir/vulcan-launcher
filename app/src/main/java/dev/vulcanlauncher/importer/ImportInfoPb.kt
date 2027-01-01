package dev.vulcanlauncher.importer

import android.content.Context
import android.os.UserHandle
import android.os.UserManager
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.appKey

// A zip with an `info.pb` describing the backup, a Launcher3 `launcher.db` (its `favorites` table read as Nova's is),
// `com.android.launcher3.prefs.xml` and a DataStore `preferences.preferences_pb`: Lawnchair's .lawnchairbackup.
//
// info.pb fields: 2 backup version (1 is the one this reads), 4 contents (bit 0: layout and settings, bit 1:
// wallpaper),
// 7 grid state { 1 "columns,rows", 2 dock icons }.

/**
 * A protobuf message's fields by number: varints as Long, length-delimited ones as ByteArray (fixed-size ones are
 * skipped). Throws [IllegalArgumentException] on bytes that aren't a message.
 */
fun protoFields(b: ByteArray): Map<Int, List<Any>> {
    val out = HashMap<Int, MutableList<Any>>()
    var i = 0
    fun varint(): Long {
        var r = 0L
        var shift = 0
        while (true) {
            require(i < b.size && shift < 64) { "not a protobuf message" }
            val x = b[i++].toInt()
            r = r or ((x and 0x7f).toLong() shl shift)
            if (x and 0x80 == 0) return r
            shift += 7
        }
    }
    fun skip(n: Long) {
        require(n in 0..(b.size - i).toLong()) { "not a protobuf message" }
        i += n.toInt()
    }
    while (i < b.size) {
        val key = varint()
        val fieldLong = key ushr 3
        require(fieldLong in 1L..Int.MAX_VALUE.toLong()) { "not a protobuf message" }
        val field = fieldLong.toInt()
        val value: Any? =
            when ((key and 7).toInt()) {
                0 -> varint()
                2 -> {
                    val n = varint()
                    val start = i
                    skip(n)
                    b.copyOfRange(start, i)
                }
                1 -> {
                    skip(8)
                    null
                }
                5 -> {
                    skip(4)
                    null
                }
                else -> throw IllegalArgumentException("not a protobuf message")
            }
        if (value != null) out.getOrPut(field, ::ArrayList) += value
    }
    return out
}

private fun Map<Int, List<Any>>.long(f: Int) = this[f]?.firstOrNull() as? Long

private fun Map<Int, List<Any>>.bytes(f: Int) = this[f]?.firstOrNull() as? ByteArray

/**
 * A DataStore preferences file's whole-number entries: a map entry is { 1 name, 2 value { [field] } }, field 3 an int
 * and 1 a boolean (as 0 or 1).
 */
fun dataStoreInts(b: ByteArray, field: Int = 3): Map<String, Int> =
    protoFields(b)[1]
        .orEmpty()
        .mapNotNull { e ->
            val entry = protoFields(e as? ByteArray ?: return@mapNotNull null)
            val n = entry.bytes(2)?.let(::protoFields)?.long(field) ?: return@mapNotNull null
            entry.bytes(1)?.decodeToString()?.let { it to n.toInt() }
        }
        .toMap()

/** A DataStore preferences file's text entries: a string { 5 } as one, a string set { 6 { 1 each } } as its strings. */
fun dataStoreStrings(b: ByteArray): Map<String, List<String>> =
    protoFields(b)[1]
        .orEmpty()
        .mapNotNull { e ->
            val entry = protoFields(e as? ByteArray ?: return@mapNotNull null)
            val value = entry.bytes(2)?.let(::protoFields) ?: return@mapNotNull null
            val texts =
                value.bytes(5)?.let { listOf(it.decodeToString()) }
                    ?: value.bytes(6)?.let { set ->
                        protoFields(set)[1].orEmpty().mapNotNull { (it as? ByteArray)?.decodeToString() }
                    }
                    ?: return@mapNotNull null
            entry.bytes(1)?.decodeToString()?.let { it to texts }
        }
        .toMap()

/** Lawnchair's gesture settings by name, with the Vulcan setting each is (its Back button has no Vulcan setting). */
val LAWNCHAIR_GESTURES =
    mapOf(
        "swipe_up_gesture_handler" to "g_swipeUp",
        "swipe_down_gesture_handler" to "g_swipeDown",
        "double_tap_gesture_handler" to "g_doubleTap",
        "home_press_gesture_handler" to "homeButton",
    )

// "openNotificationdata" is what Lawnchair itself writes for Open notifications (seen in a real backup).
private val LAWNCHAIR_ACTIONS =
    mapOf(
        "noOp" to "none",
        "sleep" to "lock",
        "recents" to "recents",
        "openNotifications" to "notifications",
        "openNotificationdata" to "notifications",
        "openAppDrawer" to "drawer",
        "openAppSearch" to "search",
        "openSearch" to "search",
        "openAssistant" to "assistant",
    )

/**
 * This phone's user serial for Android user id [id] (Lawnchair's "#N" in an app key is one; Vulcan's app keys hold
 * serials), or null for a user this phone doesn't have.
 */
fun Context.userSerial(id: Long): Long? =
    if (id !in 0..Int.MAX_VALUE / 100_000L) null // a user's uids start at id × 100000
    else
        // fallback: a user this phone doesn't have is null
        runCatching {
            getSystemService(UserManager::class.java)
                .getSerialNumberForUser(UserHandle.getUserHandleForUid((id * 100_000L).toInt()))
        }
            .getOrNull()
            ?.takeIf { it >= 0 }

/**
 * The Vulcan action for a Lawnchair gesture value, JSON such as {"type":"openApp","target":{"key":"pkg/cls#0"}};
 * [serial] maps the app's user (see [userSerial]).
 */
fun lawnchairAction(value: String, serial: (Long) -> Long?): String? {
    // fallback: a gesture value that isn't JSON does nothing, as one this build doesn't know
    val o = runCatching { org.json.JSONObject(value) }.getOrNull() ?: return null
    val type = o.optString("type")
    return if (type == "openApp")
        appAction(o.optJSONObject("target")?.optString("key")?.let { componentKey(it, serial) })
    else LAWNCHAIR_ACTIONS[type]
}

/** The names the user gave apps in Lawnchair (pref_appNameMap, JSON {"pkg/cls#user": name}) by app key. */
fun lawnchairNames(json: String?, serial: (Long) -> Long?): Map<String, String> {
    // fallback: names that aren't JSON stay behind
    val o = json?.let { runCatching { org.json.JSONObject(it) }.getOrNull() } ?: return emptyMap()
    return o.keys()
        .asSequence()
        .mapNotNull { k ->
            o.optString(k)
                .trim()
                .takeIf { it.isNotEmpty() }
                ?.let { name -> componentKey(k, serial)?.let { it to name } }
        }
        .toMap()
}

/** Lawnchair's icon shapes where Vulcan's name differs; the rest are Vulcan's as they are. */
private val LAWNCHAIR_SHAPES = mapOf("roundedSquare" to "rounded")

/**
 * What Lawnchair's DataStore file holds beyond its plain settings: Vulcan settings (gestures, icon shape), how many
 * gestures stay behind, the hidden apps and each app's own swipe-up action by app key, and whether the file couldn't be
 * read (then all of it is empty).
 */
class LawnchairOwn(
    val settings: Map<String, String> = emptyMap(),
    val left: Int = 0,
    val hidden: Set<String> = emptySet(),
    val swipes: Map<String, String> = emptyMap(),
    val damaged: Boolean = false,
)

/** An app's own swipe-up gesture in Lawnchair's DataStore file: its app key ("pkg/cls#user") and this. */
private const val APP_SWIPE_UP = ":SWIPE_UP"

/** [LawnchairOwn] from Lawnchair's DataStore file [b]; [serial] maps a user id in an app key (see [userSerial]). */
fun lawnchairOwn(b: ByteArray?, serial: (Long) -> Long?): LawnchairOwn {
    b ?: return LawnchairOwn()
    val (strings, bools) =
    // fallback: said, as damaged
    runCatching { dataStoreStrings(b) to dataStoreInts(b, 1) }.getOrNull() ?: return LawnchairOwn(damaged = true)
    val first = strings.mapNotNull { (k, v) -> v.firstOrNull()?.let { k to it } }.toMap()
    val (gestures, left) = gestureSettings(first, LAWNCHAIR_GESTURES) { lawnchairAction(it, serial) }
    // Vulcan has no Back gesture: one set to do something stays behind.
    val back = first["back_press_gesture_handler"]?.takeIf { lawnchairAction(it, serial) != "none" }
    // Lawnchair uses an app's own swipe only while "Icon swipe gestures" is on; one Vulcan has no action for stays
    // behind.
    val appSwipes =
        if (bools["icon_swipe_gestures"] != 1) emptyList()
        else first.filterKeys { it.endsWith(APP_SWIPE_UP) }.map { (k, v) -> k to lawnchairAction(v, serial) }
    val swipes =
        appSwipes
            .mapNotNull { (k, action) ->
                action
                    ?.takeIf { it != "none" }
                    ?.let { a -> componentKey(k.removeSuffix(APP_SWIPE_UP), serial)?.let { it to a } }
            }
            .toMap()
    val shape = first["icon_shape"]?.let { choice("shape", LAWNCHAIR_SHAPES[it] ?: it) }
    return LawnchairOwn(
        gestures + listOfNotNull(shape),
        left + listOfNotNull(back).size + appSwipes.count { it.second == null },
        strings["hidden_apps"].orEmpty().mapNotNull { componentKey(it, serial) }.toSet(),
        swipes,
    )
}

/** "columns,rows" as two numbers, or null. */
private fun gridSize(s: String?) = s?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size == 2 }

/** Lawnchair's themes (pref_launcherTheme), as Vulcan's nightMode. */
private val LAWNCHAIR_THEMES = mapOf("light" to "off", "dark" to "on", "system" to "system")

/**
 * Vulcan settings from an info.pb backup: the grid as the backup states it (info.pb), else as its preferences remember
 * it; the icon pack and theme from its preferences; the drawer's and folders' columns and labels on home and in the
 * dock from the DataStore file when set.
 */
fun infoPbSettings(info: ByteArray, prefsXml: String, dataStore: ByteArray?): Map<String, String> {
    val grid = protoFields(info).bytes(7)?.let(::protoFields)
    val prefs = prefValues(prefsXml)
    val size = gridSize(grid?.bytes(1)?.decodeToString()) ?: gridSize(prefs["migration_src_workspace_size"])
    val dock =
        grid?.long(2)?.toInt()?.takeIf { it > 0 }
            ?: prefs["migration_src_hotseat_count"]?.toIntOrNull()
            ?: prefs["pref_hotseatColumns"]?.toIntOrNull()
    // fallback: a DataStore file that doesn't parse leaves these settings at Vulcan's (lawnchairOwn says it's damaged)
    val ints = dataStore?.let { runCatching { dataStoreInts(it) }.getOrNull() }.orEmpty()
    val bools = dataStore?.let { runCatching { dataStoreInts(it, 1) }.getOrNull() }.orEmpty()
    fun onOff(key: String) = bools[key]?.let { if (it != 0) "on" else "off" }
    return listOfNotNull(
            setting("cols", size?.get(0) ?: prefs["pref_workspaceColumns"]?.toIntOrNull()),
            setting("rows", size?.get(1) ?: prefs["pref_workspaceRows"]?.toIntOrNull()),
            setting("dockCols", dock),
            setting("drawerCols", ints["drawer_columns"]),
            choice("folderCols", ints["folder_columns"]?.toString()),
            choice("labels", onOff("show_icon_labels_on_home_screen")),
            choice("dockLabels", onOff("enable_label_dock")),
            choice("drawerAlpha", percentStep(prefs["pref_drawerOpacity"]?.toDoubleOrNull())),
            // Vulcan keeps it only when that pack is installed (readForReview); "" is Lawnchair's own icons.
            prefs["pref_iconPackPackage"]?.takeIf { it.isNotBlank() }?.let { "iconPack" to it },
            choice("nightMode", LAWNCHAIR_THEMES[prefs["pref_launcherTheme"]]),
        )
        .toMap()
}

private const val PREFS = "com.android.launcher3.prefs.xml"

object InfoPbFormat : BackupFormat {
    override val name = R.string.format_lawnchair
    // "preferences" is Lawnchair's own database, with its app-drawer folders and icon changes.
    override val reads = listOf("info.pb", "launcher.db", PREFS, "preferences.preferences_pb", "preferences")

    override fun matches(archive: BackupArchive) = "info.pb" in archive

    override fun read(context: Context, archive: BackupArchive): ImportedBackup {
        val info = archive["info.pb"]!!
        val fields = protoFields(info)
        val contents = fields.long(4) ?: 1L
        val db = archive["launcher.db"]
        // A backup of the wallpaper alone has no layout.
        if (db == null || contents and 1L == 0L)
            throw ImportProblem(context.getString(R.string.import_no_layout, context.getString(name)))
        val settings = infoPbSettings(info, archive.text(PREFS), archive["preferences.preferences_pb"])
        val (rows, ranks) = readFavorites(context, db)
        val serials = HashMap<Long, Long?>()
        val serial = { id: Long ->
            if (id in serials) serials[id] else context.userSerial(id).also { serials[id] = it }
        }
        val own = lawnchairOwn(archive["preferences.preferences_pb"], serial)
        val prefs = prefValues(archive.text(PREFS))
        // Lawnchair hides a folder's apps from the list unless "Hide folder apps" is turned off.
        val keepInDrawer = prefs["pref_hideFolderApps"] == "false"
        val extra =
            archive["preferences"]?.let { runCatching { readLawnchairPrefsDb(context, it, keepInDrawer, serial) } }
        // fallback: a preferences database that can't be read leaves its folders and icons behind; a damaged one fails
        // the import
        val (folders, icons) = extra?.unlessCorrupt { null } ?: (emptyList<Group>() to emptyMap())
        val dockCols = settings["dockCols"]?.toInt() ?: 5
        // An app's own swipe-up, on each of its icons.
        val swiped = rows.map { r ->
            val swipe =
                if (r.itemType != ITEM_APP) null
                else intentComponent(r.intent)?.let { (p, c) -> own.swipes[appKey(p, c, maxOf(0L, r.profileId))] }
            swipe?.let { r.withFields(swipe = it) } ?: r
        }
        return ImportedBackup(
            // Lawnchair keeps no page order and leaves gaps where pages were emptied; its dock is one row.
            importToItems(
                swiped,
                ranks.ifEmpty { usedScreenRanks(rows) },
                dockCols,
                dockPages = 1,
                folderName = context.getString(R.string.folder),
            ),
            settings + own.settings,
            name,
            newer = (fields.long(2) ?: 1L) > 1L,
            drawer = ImportedDrawer(folders, own.hidden, lawnchairNames(prefs["pref_appNameMap"], serial), icons),
            gesturesLeft = own.left,
            wallpaper = contents and 2L != 0L,
            damaged = own.damaged || extra?.isFailure == true,
        )
    }
}
