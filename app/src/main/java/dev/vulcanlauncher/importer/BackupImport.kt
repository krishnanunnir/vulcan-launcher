package dev.vulcanlauncher.importer

import android.content.Context
import android.net.Uri
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.MAX_PAGES
import dev.vulcanlauncher.model.WIDGET_SLOT
import dev.vulcanlauncher.model.accepts
import dev.vulcanlauncher.model.appKey
import dev.vulcanlauncher.model.choiceOf
import dev.vulcanlauncher.model.dockIndex
import dev.vulcanlauncher.model.isDock
import dev.vulcanlauncher.model.urlAction
import dev.vulcanlauncher.model.wellFormed
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipInputStream
import kotlin.math.roundToInt
import org.json.JSONObject

// Importing another launcher's backup: the shared part. Each format (ImportFavorites.kt, ImportInfoPb.kt,
// ImportJsonTables.kt)
// reads its files into Launcher3-style rows; [importToItems] turns them into Vulcan items.

/** One `favorites` row. [container]: -100 desktop, -101 dock, otherwise the _id of the folder it is in. */
class ImportRow(
    val id: Long,
    val title: String,
    val intent: String,
    val container: Long,
    val screen: Long,
    val cellX: Double,
    val cellY: Double,
    val spanX: Double,
    val spanY: Double,
    val itemType: Int,
    val profileId: Long,
    val rank: Int,
    /** A widget's provider, "pkg/.Cls". */
    val provider: String = "",
    /** Whether [title] is a name the user gave an app, shown in place of the app's own (a shortcut always shows it). */
    val named: Boolean = false,
    /** Its custom icon and swipe-up action, as [Item.icon] and [Item.swipe] hold them. */
    val icon: String = "",
    val swipe: String = "",
    /** Its swipe-down action, as [Item.swipeDown] holds it. */
    val swipeDown: String = "",
    /** The Vulcan action an app or shortcut row is (another launcher's own action, such as opening its drawer). */
    val action: String = "",
    /** Widget padding override (0 for Nova's NO_WIDGET_PADDING flag, -1 to follow global widgetPadding). */
    val pad: Int = -1,
) {
    fun withFields(
        title: String = this.title,
        cellX: Double = this.cellX,
        itemType: Int = this.itemType,
        named: Boolean = this.named,
        icon: String = this.icon,
        swipe: String = this.swipe,
        swipeDown: String = this.swipeDown,
        action: String = this.action,
        pad: Int = this.pad,
    ) =
        ImportRow(
            id,
            title,
            intent,
            container,
            screen,
            cellX,
            cellY,
            spanX,
            spanY,
            itemType,
            profileId,
            rank,
            provider,
            named,
            icon,
            swipe,
            swipeDown,
            action,
            pad,
        )
}

// ImportRow.itemType, numbered as Launcher3 does (7 and up are each launcher's own).
const val ITEM_APP = 0
const val ITEM_SHORTCUT = 1
const val ITEM_FOLDER = 2
const val ITEM_WIDGET = 4
const val ITEM_CUSTOM_WIDGET = 5
const val ITEM_DEEP_SHORTCUT = 6
/** A row the launcher alone has (its "open drawer" icon, a dock folder): counted as its own, never placed. */
const val ITEM_OWN = -1

/** Package and class from an intent URI ("#Intent;…;component=pkg/.Cls;end"), or null when it names no component. */
fun intentComponent(intent: String): Pair<String, String>? {
    val body = intent.indexOf("#Intent;").let { if (it >= 0) intent.substring(it) else intent }
    val raw = Regex("(?:^|;)component=([^;]+)").find(body)?.groupValues?.get(1) ?: return null
    // fallback: a malformed %xx is read as written
    val c = runCatching { java.net.URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw)
    val pkg = c.substringBefore("/")
    val cls = c.substringAfter("/", "")
    if (pkg.isEmpty() || cls.isEmpty()) return null
    return pkg to if (cls.startsWith(".")) pkg + cls else cls
}

/** (package, shortcut id) of a deep-shortcut intent, or null. */
fun intentShortcut(intent: String): Pair<String, String>? {
    val body = intent.indexOf("#Intent;").let { if (it >= 0) intent.substring(it) else intent }
    val id = Regex("(?:^|;)S\\.shortcut_id=([^;]+)").find(body)?.groupValues?.get(1) ?: return null
    val pkg =
        Regex("(?:^|;)package=([^;]+)").find(body)?.groupValues?.get(1) ?: intentComponent(intent)?.first ?: return null
    // fallback: a malformed %xx drops this shortcut, not the whole import.
    return runCatching { pkg to java.net.URLDecoder.decode(id.replace("+", "%2B"), "UTF-8") }.getOrNull()
}

/**
 * What a shortcut's [intent] opens: a web page (a "url:" action), an app's launcher entry (that app) or another of an
 * app's screens (an "activity" item, such as Wi-Fi settings). Null for anything else, such as a phone call, which
 * Vulcan can't hold.
 */
fun shortcutItem(intent: String, user: Long, label: String): Item? {
    val data = intent.substringBefore("#Intent;", "")
    if (data.isNotEmpty()) return urlAction("url:$data")?.let { Item(0, 0, 0, action = "url:$it", label = label) }
    val (pkg, cls) = intentComponent(intent) ?: return null
    val app = "category=android.intent.category.LAUNCHER" in intent
    return Item(0, 0, 0, pkg = pkg, cls = cls, user = user, action = if (app) "" else "activity", label = label)
}

/**
 * A widget's spot from its provider ("pkg/.Cls"), filled with a new widget of that kind after the import. Null for the
 * other launcher's own widgets ("pkg/#custom-widget-0"), which exist only inside it.
 */
fun widgetSlot(provider: String, user: Long = 0L): Item? =
    intentComponent("component=$provider")
        ?.takeIf { '#' !in it.second }
        ?.let { (pkg, cls) -> Item(0, 0, 0, pkg = pkg, cls = cls, user = maxOf(0L, user), action = WIDGET_SLOT) }

/**
 * In Store.data: set by an import with widgets, until each spot is filled or the user stops
 * (MainActivity.restoreNextWidget).
 */
const val RESTORING_WIDGETS = "restoringWidgets"

/** Store.data: the spots whose widget's setup screen was backed out of during this restore, as a JSON list. */
const val SKIPPED_WIDGETS = "skippedWidgets"

/**
 * In Store.data: set by a restore or import made while Vulcan isn't the default home app, until its shortcuts are
 * pinned (#103).
 */
const val REPIN_SHORTCUTS = "repinShortcuts"

/**
 * Result of converting an imported layout: items, whether it uses half cells, how many rows couldn't be brought over
 * (the other launcher's own, or nothing in Vulcan to hold them), how many were left out as their app isn't on this
 * phone, how many were shortcuts Vulcan can't open (a phone call), and how many sat past the pages Vulcan has.
 */
class ImportedLayout(
    val items: List<Item>,
    val subgrid: Boolean,
    val skipped: Int,
    val missing: Int = 0,
    val shortcuts: Int = 0,
    val noRoom: Int = 0,
    /** Widgets whose app isn't on this phone, counted apart from [missing] apps (L4-09). */
    val missingWidgets: Int = 0,
) {
    val widgets
        get() = items.count { it.isWidgetSlot }
}

/**
 * Converts imported rows to Vulcan items. [screenRank] maps screen _id → page index. Widgets become [widgetSlot]s:
 * their IDs belong to the other launcher's widget host, so new ones are made in their place. Dock positions past
 * [dockCols] go to later dock pages, up to [dockPages]; what lands past those or past [MAX_PAGES] is counted, not kept
 * (home would never show it). Home is on the half-cell grid when [subgrid] (the launcher had it on) or when an item
 * sits on a half cell. A folder without a title is named [folderName].
 */
fun importToItems(
    rows: List<ImportRow>,
    screenRank: Map<Long, Int>,
    dockCols: Int,
    dockPages: Int = choiceOf("dockPages")!!.values.last().toInt(),
    subgrid: Boolean = false,
    folderName: String = "Folder",
): ImportedLayout {
    // Only a real half value: a missing position (NaN) is placed in the first free cell, not taken as a half one.
    fun Double.half() = isFinite() && this % 1 != 0.0
    val subgrid =
        subgrid ||
            rows.any {
                it.container == -100L && (it.cellX.half() || it.cellY.half() || it.spanX.half() || it.spanY.half())
            }
    val f = if (subgrid) 2 else 1
    var skipped = 0
    var shortcuts = 0
    var noRoom = 0
    var missingWidgets = 0
    fun miss(r: ImportRow) =
        when {
            r.itemType == ITEM_SHORTCUT -> shortcuts++
            // Malformed/missing widget provider (not the other launcher's own "#custom-widget") counts as a missing
            // widget rather than "only works in <launcher>" (#157).
            (r.itemType == ITEM_WIDGET || r.itemType == ITEM_CUSTOM_WIDGET) && '#' !in r.provider -> missingWidgets++
            else -> skipped++
        }
    fun leaf(r: ImportRow): Item? {
        val user = maxOf(0L, r.profileId)
        val label = if (r.itemType == ITEM_APP && !r.named) "" else r.title
        val item =
            when (r.itemType) {
                ITEM_DEEP_SHORTCUT ->
                    intentShortcut(r.intent)?.let { (pkg, id) ->
                        Item(0, 0, 0, pkg = pkg, shortcutId = id, user = user, label = label)
                    }
                ITEM_APP,
                ITEM_SHORTCUT ->
                    when {
                        r.action.isNotEmpty() -> Item(0, 0, 0, action = r.action, label = label)
                        r.itemType == ITEM_SHORTCUT -> shortcutItem(r.intent, user, label)
                        else ->
                            intentComponent(r.intent)?.let { (pkg, cls) ->
                                Item(0, 0, 0, pkg = pkg, cls = cls, user = user, label = label)
                            }
                    }
                else -> null
            }
        return item?.copy(icon = r.icon, swipe = r.swipe, swipeDown = r.swipeDown)
    }
    val inFolder = rows.groupBy { it.container }
    val out = ArrayList<Item>()
    for (r in rows.filter { it.container == -100L || it.container == -101L }) {
        val base =
            when (r.itemType) {
                ITEM_FOLDER -> {
                    val kids =
                        inFolder[r.id]
                            .orEmpty()
                            .sortedWith(compareBy({ it.rank }, { it.cellY }, { it.cellX }))
                            .mapNotNull { k ->
                                leaf(k).also { if (it == null) miss(k) }
                            }
                    if (kids.isEmpty()) null
                    else
                        Item(
                            0,
                            0,
                            0,
                            folder = true,
                            label = r.title.ifEmpty { folderName },
                            children = kids,
                            icon = r.icon,
                            swipe = r.swipe,
                            swipeDown = r.swipeDown,
                        )
                }
                ITEM_WIDGET,
                ITEM_CUSTOM_WIDGET ->
                    widgetSlot(r.provider, r.profileId)?.let { if (r.pad >= 0) it.copy(pad = r.pad) else it }
                else -> leaf(r)
            }
        if (base == null) {
            miss(r)
            continue
        }
        val item =
            if (r.container == -101L) {
                // Never below 0: a negative position would land on a home page.
                val pos = cell(if (r.cellX >= 0) r.cellX else r.screen.toDouble()).coerceAtLeast(0)
                // A dock widget keeps its width (the dock is one row of whole cells).
                val w = if (base.isWidgetSlot) cell(r.spanX).coerceAtLeast(1) else 1
                base.copy(page = -1 - pos / dockCols, x = pos % dockCols, y = 0, w = w, h = 1)
            } else {
                // An unlisted screen is taken as a page number; a negative one (or one past Int) must not become a dock
                // page.
                val page = screenRank[r.screen] ?: r.screen.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
                base.copy(
                    page = page,
                    x = cell(r.cellX * f),
                    y = cell(r.cellY * f),
                    w = cell(r.spanX * f),
                    h = cell(r.spanY * f),
                )
            }
        if (if (isDock(item.page)) dockIndex(item.page) >= dockPages else item.page >= MAX_PAGES) {
            noRoom++
            continue
        }
        // Held to what home can place, as a stored layout is (an off-grid cell moves to the first free one).
        wellFormed(item)?.let { out += it } ?: skipped++
    }
    return ImportedLayout(
        out,
        subgrid,
        skipped,
        shortcuts = shortcuts,
        noRoom = noRoom,
        missingWidgets = missingWidgets,
    )
}

/** A cell or span from a backup row, in whole cells: NaN (which roundToInt throws on) is -1, off the grid. */
private fun cell(d: Double) = if (d.isNaN()) -1 else d.roundToInt()

private fun codePointEntity(cp: Int?, fallback: String): String =
    if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else fallback

private fun unescapeXml(s: String): String =
    if ('&' !in s) s
    else
        Regex("&(?:#x([0-9a-fA-F]+)|#(\\d+)|(amp|quot|apos|lt|gt));").replace(s) { m ->
            when {
                m.groupValues[1].isNotEmpty() -> codePointEntity(m.groupValues[1].toIntOrNull(16), m.value)
                m.groupValues[2].isNotEmpty() -> codePointEntity(m.groupValues[2].toIntOrNull(), m.value)
                else ->
                    when (m.groupValues[3]) {
                        "amp" -> "&"
                        "quot" -> "\""
                        "apos" -> "'"
                        "lt" -> "<"
                        "gt" -> ">"
                        else -> m.value
                    }
            }
        }

/** Linear-time attribute parser for a tag's attribute text. */
private fun prefAttrs(raw: String): Map<String, String> {
    val out = HashMap<String, String>()
    var i = 0
    val n = raw.length
    while (i < n) {
        while (i < n && raw[i].isWhitespace()) i++
        val nameStart = i
        while (
            i < n && (raw[i].isLetterOrDigit() || raw[i] == '_' || raw[i] == '-' || raw[i] == '.' || raw[i] == ':')
        ) i++
        if (i == nameStart) {
            i++
            continue
        }
        val key = raw.substring(nameStart, i)
        while (i < n && raw[i].isWhitespace()) i++
        if (i < n && raw[i] == '=') {
            i++
            while (i < n && raw[i].isWhitespace()) i++
            if (i < n && (raw[i] == '"' || raw[i] == '\'')) {
                val q = raw[i++]
                val vStart = i
                while (i < n && raw[i] != q) i++
                if (i < n) {
                    out[key] = unescapeXml(raw.substring(vStart, i))
                    i++
                } else {
                    out[key] = unescapeXml(raw.substring(vStart))
                    i = n
                }
            } else {
                val vStart = i
                while (i < n && !raw[i].isWhitespace()) i++
                out[key] = unescapeXml(raw.substring(vStart, i))
            }
        }
    }
    return out
}

/** A SharedPreferences XML file's int, long, float, boolean and string values by name. */
fun prefValues(xml: String): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    var pos = 0
    val n = xml.length
    while (pos < n) {
        val lt = xml.indexOf('<', pos)
        if (lt < 0) break
        var i = lt + 1
        if (i >= n) break
        if (xml.startsWith("!--", i)) {
            val end = xml.indexOf("-->", i + 3)
            if (end < 0) break
            pos = end + 3
            continue
        }
        if (xml[i] == '/' || xml[i] == '?' || xml[i] == '!') {
            val gt = xml.indexOf('>', i)
            if (gt < 0) break
            pos = gt + 1
            continue
        }
        val nameStart = i
        while (
            i < n && (xml[i].isLetterOrDigit() || xml[i] == '_' || xml[i] == '-' || xml[i] == '.' || xml[i] == ':')
        ) i++
        val tag = xml.substring(nameStart, i)
        var quote = '\u0000'
        var gt = -1
        var j = i
        while (j < n) {
            val c = xml[j]
            if (quote != '\u0000') {
                if (c == quote) quote = '\u0000'
            } else if (c == '"' || c == '\'') {
                quote = c
            } else if (c == '>') {
                gt = j
                break
            }
            j++
        }
        if (gt < 0) break
        val selfClosing = gt > lt && xml[gt - 1] == '/'
        val interesting = tag == "string" || tag == "int" || tag == "long" || tag == "float" || tag == "boolean"
        if (interesting) {
            val attrs = prefAttrs(xml.substring(i, if (selfClosing) gt - 1 else gt))
            val name = attrs["name"]
            if (tag == "string" && !selfClosing) {
                val end = xml.indexOf("</string>", gt + 1)
                if (end < 0) break
                if (name != null) {
                    val body = xml.substring(gt + 1, end)
                    out[name] =
                        if (body.startsWith("<![CDATA[") && body.endsWith("]]>")) body.substring(9, body.length - 3)
                        else unescapeXml(body)
                }
                pos = end + 9
                continue
            }
            if (selfClosing && name != null) out[name] = attrs["value"] ?: ""
        }
        pos = gt + 1
    }
    return out
}

/**
 * Vulcan setting [ours] set to [n], kept within what the setting allows (a value outside it shows wrong in settings and
 * is refused by a later restore); null for no number.
 */
fun setting(ours: String, n: Int?): Pair<String, String>? {
    val allowed = choiceOf(ours)!!.values
    return n?.let { ours to it.coerceIn(allowed.first().toInt(), allowed.last().toInt()).toString() }
}

/**
 * Vulcan setting [ours] set to [v] if it takes that value (see [Choice.accepts]); null for null or a value it doesn't.
 */
fun choice(ours: String, v: String?): Pair<String, String>? =
    choiceOf(ours)!!.let { c -> v?.takeIf(c::accepts)?.let { ours to it } }

/** An opacity from 0 to 1 as a percent setting's value, on the nearest step of 10. */
fun percentStep(f: Double?) =
    f?.takeIf { it.isFinite() }?.let { ((it.coerceIn(0.0, 1.0) * 10).roundToInt() * 10).toString() }

/**
 * The app key of "pkg/cls" or "pkg/cls#N" (".Cls" is short for "pkg.Cls"), [serial] turning N into this phone's user
 * serial (null drops the app); null for anything else.
 */
fun componentKey(s: String, serial: (Long) -> Long? = { maxOf(0L, it) }): String? {
    val (component, user) = s.substringBefore('#') to (s.substringAfter('#', "0").toLongOrNull() ?: return null)
    val pkg = component.substringBefore('/', "").takeIf { it.isNotEmpty() } ?: return null
    val cls =
        component
            .substringAfter('/')
            .let { if (it.startsWith('.')) pkg + it else it }
            .takeIf { it.isNotEmpty() && '/' !in it } ?: return null
    return appKey(pkg, cls, serial(user) ?: return null)
}

/** "app:" and the key: the action that opens that app. */
fun appAction(key: String?) = key?.let { "app:$it" }

/** [settings] without the gestures that open an app not [installed] here, and how many went (they stay behind). */
fun withoutMissingApps(settings: Map<String, String>, installed: Set<String>): Pair<Map<String, String>, Int> {
    val gone = settings.filterValues { it.startsWith("app:") && it.removePrefix("app:") !in installed }.keys
    return settings - gone to gone.size
}

/** Vulcan settings from a favorites backup's preferences XML (only the grid and page settings carry over). */
fun importedPrefs(xml: String): Map<String, String> {
    val values = prefValues(xml).toMutableMap()
    // Nova 8 keeps a grid as one "ROWSxCOLS" ("6x5 subgrid", the word when items may sit on half cells) and the page
    // count under another name; older Novas had a key each.
    for ((grid, rows, cols) in
        listOf(
            Triple("desktop_grid", "desktop_grid_rows", "desktop_grid_cols"),
            Triple("drawer_grid", "drawer_app_grid_rows", "drawer_app_grid_cols"),
        )) Regex("^(\\d+)x(\\d+)").find(values[grid].orEmpty().trim())?.let { m ->
        values[rows] = m.groupValues[1]
        values[cols] = m.groupValues[2]
    }
    values["workspace_screen_count"]?.let { values["desktop_page_count"] = it }
    val subgrid =
        values["desktop_grid"]
            ?.trim()
            ?.takeIf { Regex("^\\d+x\\d+").containsMatchIn(it) }
            ?.let { if (it.endsWith("subgrid")) "on" else "off" }
    val map =
        mapOf(
            "desktop_grid_cols" to "cols",
            "desktop_grid_rows" to "rows",
            "desktop_page_count" to "pages",
            "dock_grid_cols" to "dockCols",
            "dock_pages_count" to "dockPages",
            "drawer_app_grid_cols" to "drawerCols",
            "drawer_app_grid_rows" to "drawerRows",
        )
    return map.mapNotNull { (theirs, ours) -> setting(ours, values[theirs]?.toIntOrNull()) }.toMap() +
        listOfNotNull(choice("subgrid", subgrid))
}

/** More than any backup holds: a picked file is read on the main thread, so a bigger one (or a zip bomb) is refused. */
const val MAX_BACKUP_BYTES = 16L shl 20

/**
 * Copies this stream to [out], throwing [IOException] with message [tooLarge] once more than [max] bytes come. Returns
 * the bytes copied.
 */
fun InputStream.copyAtMost(out: OutputStream, max: Long, tooLarge: String): Long {
    val buf = ByteArray(8192)
    var total = 0L
    while (true) {
        val n = read(buf).takeIf { it >= 0 } ?: return total
        total += n
        if (total > max) throw IOException(tooLarge)
        out.write(buf, 0, n)
    }
}

fun InputStream.readAtMost(max: Long, tooLarge: String): ByteArray =
    ByteArrayOutputStream().also { copyAtMost(it, max, tooLarge) }.toByteArray()

/**
 * More rows or zip entries than any launcher backup has: a file with more entries is refused, rows past it are left
 * out, not read for minutes on the main thread.
 */
const val MAX_IMPORT_ROWS = 5000

/** A launcher backup's files by base name (no path from the archive is ever used), only those a format reads. */
class BackupArchive(
    val files: Map<String, ByteArray>,
    /** Not a zip but a JSON text: a Vulcan backup picked here. */
    val isJson: Boolean = false,
) {
    operator fun get(name: String) = files[name]

    operator fun contains(name: String) = name in files

    /** The text of file [name], or "". */
    fun text(name: String) = files[name]?.decodeToString().orEmpty()
}

/**
 * Entries some format reads ([BackupFormat.reads]); anything else (icons, wallpapers, screenshots) is passed over
 * unread.
 */
private fun wanted(name: String) = BACKUP_FORMATS.any { f ->
    f.reads.any { if (it.startsWith(".")) name.endsWith(it) else name == it }
}

/** A file's first bytes start a JSON object (a Vulcan backup), not a zip (another launcher's). */
fun isJsonText(head: ByteArray) = head.decodeToString().removePrefix("\uFEFF").trimStart().startsWith("{")

/**
 * Reads a picked file as a backup archive, within the caps: [MAX_BACKUP_BYTES] an entry read, four times that for
 * everything unpacked (skipped entries included, as they're unpacked to move past them, but not held to the cap an
 * entry: a wallpaper photo can be bigger), [MAX_IMPORT_ROWS] entries. Throws an [IOException] with [tooLarge] past
 * them, and with [damaged] for a zip that breaks off or is corrupt (a download that stopped early): Java's own text
 * ("Unexpected end of ZLIB input stream") means nothing to the user. A file that isn't a zip comes back empty.
 */
fun readArchive(input: InputStream, tooLarge: String, damaged: String): BackupArchive {
    val buffered = java.io.BufferedInputStream(input)
    buffered.mark(64)
    val head = ByteArray(64).let { it.copyOf(maxOf(0, buffered.read(it))) }
    buffered.reset()
    if (isJsonText(head)) return BackupArchive(emptyMap(), isJson = true)
    val files = LinkedHashMap<String, ByteArray>()
    var left = 4 * MAX_BACKUP_BYTES
    val skip =
        object : OutputStream() {
            override fun write(b: Int) {}

            override fun write(b: ByteArray, off: Int, len: Int) {}
        }
    try {
        ZipInputStream(buffered).use { zip ->
            for (count in 0..MAX_IMPORT_ROWS) {
                val e = zip.nextEntry ?: break
                if (count == MAX_IMPORT_ROWS) throw IOException(tooLarge)
                val name = e.name.substringAfterLast('/').substringAfterLast('\\')
                fun copy(out: OutputStream, max: Long) {
                    left -= zip.copyAtMost(out, minOf(max, left), tooLarge)
                }
                if (!e.isDirectory && wanted(name) && name !in files)
                    files[name] = ByteArrayOutputStream().also { copy(it, MAX_BACKUP_BYTES) }.toByteArray()
                else copy(skip, left)
            }
        }
    } catch (e: Exception) {
        // ZipException, EOFException, or IllegalArgumentException for an entry name that isn't UTF-8.
        throw if (e is IOException && e.message == tooLarge) e else IOException(damaged, e)
    }
    return BackupArchive(files)
}

/**
 * A backup's drawer: its tabs and folders (empty ones left out), the apps it hid, and the names and icons ("pack:<pack
 * package>:<drawable>") it gave apps, by app key. As read; the review keeps only the apps installed here
 * ([installedOnly]).
 */
class ImportedDrawer(
    val groups: List<Group> = emptyList(),
    val hidden: Set<String> = emptySet(),
    val labels: Map<String, String> = emptyMap(),
    val icons: Map<String, String> = emptyMap(),
)

/**
 * Only the apps installed here: a hidden flag or a name for an app this phone doesn't have would sit in the settings
 * forever and pile up import after import. Groups left with no apps go too, except a tab a kept folder still belongs
 * to. Apps already [named] in Vulcan keep that name, those it already gave an icon ([iconed]) keep that icon, and an
 * icon comes over only from a [packs] installed here.
 */
fun ImportedDrawer.installedOnly(
    installed: Set<String>,
    named: Set<String> = emptySet(),
    iconed: Set<String> = emptySet(),
    packs: Collection<String> = emptySet(),
) =
    ImportedDrawer(
        run {
            val filtered = groups.map { it.copy(apps = it.apps.filter(installed::contains)) }
            val folderTabs =
                filtered.filter { it.type == GroupType.FOLDER && it.apps.isNotEmpty() }.mapNotNull { it.tab }
            filtered.filter { g ->
                when (g.type) {
                    GroupType.FOLDER -> g.apps.isNotEmpty()
                    GroupType.TAB -> g.apps.isNotEmpty() || g.name in folderTabs
                }
            }
        },
        hidden.filterTo(mutableSetOf(), installed::contains),
        labels.filterKeys { it in installed && it !in named },
        icons.filter { (k, v) ->
            k in installed && k !in iconed && (v.startsWith("uri:") || v.split(':').getOrNull(1) in packs)
        },
    )

/**
 * Vulcan's app-wide `custom` map with an imported drawer's names ([labels]) and icons ([icons]) merged in, by app key;
 * [customs] itself is not changed. A merged name or icon keeps the app's other stored field (an imported name doesn't
 * drop its icon, and vice versa). A drawer custom icon is app-wide in Vulcan, so it also shows on home items the backup
 * gave no icon of their own, exactly as a drawer icon edit does natively (#273); an item the backup gave its own icon
 * keeps it, its [Item.icon] winning over the map.
 */
fun mergeImportedCustoms(
    customs: JSONObject,
    labels: Map<String, String>,
    icons: Map<String, String>,
): JSONObject {
    val out = JSONObject(customs.toString())
    labels.forEach { (key, label) ->
        out.put(key, (out.optJSONObject(key) ?: JSONObject().put("icon", "")).put("label", label))
    }
    icons.forEach { (key, icon) ->
        out.put(key, (out.optJSONObject(key) ?: JSONObject().put("label", "")).put("icon", icon))
    }
    return out
}

/**
 * What an import read: the layout, Vulcan settings, the launcher's name (R.string), whether it came from a newer
 * version than this reads, its drawer, how many of its gestures do something Vulcan has no action for, whether it holds
 * a wallpaper (which stays behind), whether a part of it was damaged and passed over, and whether it had settings
 * Vulcan doesn't have ([settingsLeft]).
 */
class ImportedBackup(
    val layout: ImportedLayout,
    val settings: Map<String, String>,
    val name: Int,
    val newer: Boolean = false,
    val drawer: ImportedDrawer = ImportedDrawer(),
    val gesturesLeft: Int = 0,
    val wallpaper: Boolean = false,
    val damaged: Boolean = false,
    val settingsLeft: Boolean = false,
)

/**
 * Gesture settings from another launcher's [values] (its key to its value), [keys] giving the Vulcan setting for each
 * of its keys and [action] the Vulcan action for a value, null for one Vulcan doesn't have. Returns the settings and
 * how many gestures were left out. A key the backup doesn't hold keeps Vulcan's setting.
 */
fun gestureSettings(
    values: Map<String, String>,
    keys: Map<String, String>,
    action: (String) -> String?,
): Pair<Map<String, String>, Int> {
    keys.values.forEach {
        choiceOf(it)!!
    } // a mistyped key fails at once (and in everySettingAFormatSetsIsASetting), not only for a backup that sets it
    val held = keys.filterKeys { !values[it].isNullOrBlank() }
    val set = held.mapNotNull { (theirs, ours) -> choice(ours, action(values[theirs]!!)) }.toMap()
    return set to held.values.distinct().count { it !in set }
}

/** A problem to tell the user as it is, not as "can't read this file". */
class ImportProblem(message: String) : Exception(message)

/**
 * One launcher's backup file. A new launcher is one object reading its files into [ImportRow]s (or [Item]s) and a line
 * in [BACKUP_FORMATS]; everything after (the review, the widgets, storing it) is shared.
 */
interface BackupFormat {
    /** The launcher's name, shown in the review. */
    val name: Int
    /** Whether [name] is in the list of launchers Vulcan says it imports from; false for a catch-all. */
    val listed: Boolean
        get() = true

    /** The archive entries it reads: exact names, or suffixes starting with ".". */
    val reads: List<String>

    /** Whether [archive] is this format's, from its entries alone. */
    fun matches(archive: BackupArchive): Boolean

    /** Throws [ImportProblem] to say what's wrong; anything else is reported as a file of this kind it can't read. */
    fun read(context: Context, archive: BackupArchive): ImportedBackup
}

/** In order: the first that matches reads the file (favorites databases are last, as other formats hold one too). */
val BACKUP_FORMATS = listOf<BackupFormat>(InfoPbFormat, JsonTablesFormat, NovaFormat, Launcher3Format)

/** The launchers Vulcan imports from, for the user: "Lawnchair, Nova or Octopi". */
fun Context.importLaunchers(): String {
    val names = BACKUP_FORMATS.filter { it.listed }.map { getString(it.name) }.sorted()
    return if (names.size < 2) names.joinToString()
    else getString(R.string.list_or, names.dropLast(1).joinToString(", "), names.last())
}

/** [text] (with one %1$s) filled in with [importLaunchers]. */
fun Context.withLaunchers(text: Int): String = getString(text, importLaunchers())

/** Reads another launcher's backup chosen by the user. Throws with a readable message when it isn't one. */
fun readLauncherBackup(context: Context, uri: Uri): ImportedBackup {
    val archive =
        (context.contentResolver.openInputStream(uri)
                ?: throw ImportProblem(context.withLaunchers(R.string.not_launcher_backup)))
            .use {
                readArchive(
                    it,
                    context.getString(R.string.backup_too_large),
                    context.getString(R.string.import_damaged),
                )
            }
    if (archive.isJson) throw ImportProblem(context.getString(R.string.import_is_vulcan))
    val format =
        BACKUP_FORMATS.firstOrNull { it.matches(archive) }
            ?: throw ImportProblem(context.withLaunchers(R.string.not_launcher_backup))
    return try {
        format.read(context, archive)
    } catch (e: ImportProblem) {
        throw e
    } catch (e: Exception) {
        // A corrupt database, or protoFields on an info.pb that isn't one (a number that doesn't parse isn't damage).
        if (
            e is android.database.sqlite.SQLiteDatabaseCorruptException ||
                e is IllegalArgumentException && e !is NumberFormatException
        )
            throw ImportProblem(context.getString(R.string.import_damaged))
        throw ImportProblem(context.getString(R.string.import_unreadable, context.getString(format.name)))
    }
}
