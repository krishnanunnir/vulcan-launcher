package dev.vulcanlauncher.model

import android.content.Context
import android.content.SharedPreferences
import android.provider.DocumentsContract
import dev.vulcanlauncher.S
import dev.vulcanlauncher.home.NOW_CUSTOM
import dev.vulcanlauncher.home.WELCOME
import dev.vulcanlauncher.home.WELCOME_IMPORT
import dev.vulcanlauncher.home.scaleItems
import dev.vulcanlauncher.icons.customCorners
import dev.vulcanlauncher.importer.REPIN_SHORTCUTS
import dev.vulcanlauncher.importer.RESTORING_WIDGETS
import dev.vulcanlauncher.importer.SKIPPED_WIDGETS
import java.io.File
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.keyList(): List<String> {
    val out = ArrayList<String>(length())
    val ks = keys()
    while (ks.hasNext()) out += ks.next()
    return out
}

private fun File.readTextUtf8(): String = bufferedReader(Charsets.UTF_8).use { it.readText() }

/** First dock page. Dock page n is stored as page `-1 - n`. */
const val DOCK = -1

fun isDock(page: Int) = page < 0

fun dockIndex(page: Int) = -1 - page

/**
 * One thing placed on a home page, the dock or inside a folder: an app (pkg/cls/user), a widget (widgetId), a pinned
 * shortcut (pkg + shortcutId), a launcher action (action), an activity shortcut (pkg/cls + action "activity"), the
 * clock (action "clock") or a folder (children). A widget's children are the other widgets stacked with it. [w] and [h]
 * are in grid cells, except a Now page widget card's [h]: its height in NOW_CARD_STEPs, 1 for the widget's own.
 */
/** [Item.action] of an imported widget's spot. */
const val WIDGET_SLOT = "widgetSlot"

data class Item(
    val page: Int,
    val x: Int,
    val y: Int,
    val w: Int = 1,
    val h: Int = 1,
    val pkg: String = "",
    val cls: String = "",
    val widgetId: Int = -1,
    val user: Long = 0,
    val shortcutId: String = "",
    val action: String = "",
    val folder: Boolean = false,
    val children: List<Item> = emptyList(),
    val label: String = "",
    val icon: String = "",
    val swipe: String = "",
    val swipeDown: String = "",
    /** The icon shown in night mode in place of [icon] ("" keeps [icon]). */
    val nightIcon: String = "",
    /** A widget's own padding, in percent of Android's as Widget padding takes it; -1 follows that setting. */
    val pad: Int = -1,
    /** A widget's own colour (#RRGGBB), that Android 12+ redraws its dynamic colours from; "" keeps the phone's. */
    val tint: String = "",
    /** The front widget's own entry in a stack, when its look isn't the stack's: [pad] and [tint] are the stack's. */
    val own: Item? = null,
    /** A dock widget's size on home, in home cells, for when it goes back; 0 when it was never there. */
    val homeW: Int = 0,
    val homeH: Int = 0,
) {
    val isWidget
        get() = widgetId > 0

    val isShortcut
        get() = shortcutId.isNotEmpty()

    val isClock
        get() = action == "clock"

    val isAction
        get() = action.isNotEmpty() && action != "activity" && !isClock && !isWidgetSlot

    /** An imported widget's spot, waiting for a new widget from provider [pkg]/[cls] (see BackupImport). */
    val isWidgetSlot
        get() = action == WIDGET_SLOT

    /** Keeps its own size when moved, and never goes in the dock or a folder. */
    val isBlock
        get() = isWidget || isClock || isWidgetSlot

    /** A plain app icon: can be merged into folders. */
    val isApp
        get() = pkg.isNotEmpty() && !isShortcut && !isWidget && !folder && action.isEmpty()

    val appKey
        get() = appKey(pkg, cls, user)

    /** A widget's ids, the rest of its stack included (in [children]); none for anything else. */
    val widgetIds
        get() = if (isWidget) listOf(widgetId) + children.filter { it.isWidget }.map { it.widgetId } else emptyList()
}

/**
 * The spots this item holds that add a widget again, its own and its stack's, each at the item's place (as a restore
 * leaves them: see [restoredWidgets]). None for anything else.
 */
val Item.spots: List<Item>
    get() =
        (if (isWidgetSlot) listOf(copy(children = emptyList(), own = null)) else emptyList()) +
            (if (isWidget || isWidgetSlot) children.filter { it.isWidgetSlot } else emptyList()).map {
                it.copy(page = page, x = x, y = y, w = w, h = h)
            }

/**
 * This item with [id], a new widget from [slot]'s provider, in place of the first of its [spots] that adds that widget:
 * its own spot, or one in its stack. Prefers an exact match on `(pkg, cls, user, pad, tint)` before falling back to
 * `(pkg, cls, user)` so duplicate-provider spots in one stack keep their own look (#64). Null when it has no such spot.
 */
fun Item.fillSlot(slot: Item, id: Int): Item? {
    fun sameProvider(s: Item) = s.isWidgetSlot && s.pkg == slot.pkg && s.cls == slot.cls && s.user == slot.user
    fun exact(s: Item) = sameProvider(s) && s.pad == slot.pad && s.tint == slot.tint
    fun fillFront(): Item =
        Item(
            page,
            x,
            y,
            w,
            h,
            widgetId = id,
            children = children,
            pad = pad,
            tint = tint,
            own = own?.copy(widgetId = id),
            homeW = homeW,
            homeH = homeH,
        )
    fun fillChild(n: Int): Item {
        val rest = children.filterIndexed { i, _ -> i != n }
        val added = Item(0, 0, 0, widgetId = id, pad = children[n].pad, tint = children[n].tint)
        // A stack's widgets come first, then its spots; on a spot's own stack, the first widget added fronts it.
        return if (isWidget) copy(children = rest.filter { it.isWidget } + added + rest.filter { it.isWidgetSlot })
        else {
            val frontSpot =
                copy(
                    page = 0,
                    x = 0,
                    y = 0,
                    w = 1,
                    h = 1,
                    children = emptyList(),
                    pad = own?.pad ?: pad,
                    tint = own?.tint ?: tint,
                    own = null,
                )
            Item(
                page,
                x,
                y,
                w,
                h,
                widgetId = id,
                children = listOf(frontSpot) + rest,
                pad = pad,
                tint = tint,
                own = added,
                homeW = homeW,
                homeH = homeH,
            )
        }
    }
    if (exact(this)) return fillFront()
    if (isWidget || isWidgetSlot) {
        children
            .indexOfFirst(::exact)
            .takeIf { it >= 0 }
            ?.let {
                return fillChild(it)
            }
    }
    if (sameProvider(this)) return fillFront()
    if (isWidget || isWidgetSlot) {
        children
            .indexOfFirst(::sameProvider)
            .takeIf { it >= 0 }
            ?.let {
                return fillChild(it)
            }
    }
    return null
}

/**
 * This widget holding the stack [ids] (the first one fronts it in the layout), or null when none are left. A widget in
 * [known] keeps its own entry, so its padding and colour come back when it leaves the stack. The spots in [known] stay
 * in the stack after its widgets; with no widget left, the first of them fronts it, keeping stack-level [pad]/[tint]
 * while more than one spot remains (#66).
 */
fun Item.withWidgets(ids: List<Int>, known: List<Item> = children): Item? {
    val unique = ids.filter { it > 0 }.distinct()
    val spots = known.filter { it.isWidgetSlot }
    fun entry(id: Int) = (known + listOfNotNull(own)).firstOrNull { it.widgetId == id }
    return unique.firstOrNull()?.let {
        val front = entry(it)
        val alone = unique.size == 1 && spots.isEmpty()
        copy(
            widgetId = it,
            children = unique.drop(1).map { id -> entry(id) ?: Item(0, 0, 0, widgetId = id) } + spots,
            pad = front?.pad?.takeIf { alone } ?: pad,
            tint = front?.tint?.takeIf { alone } ?: tint,
            own = front.takeUnless { alone },
        )
    }
        ?: spots.firstOrNull()?.let { s ->
            val alone = spots.size == 1
            Item(
                page,
                x,
                y,
                w,
                h,
                s.pkg,
                s.cls,
                user = s.user,
                action = WIDGET_SLOT,
                children = spots.drop(1),
                pad = if (alone) s.pad else pad,
                tint = if (alone) s.tint else tint,
                own =
                    Item(0, 0, 0, pad = s.pad, tint = s.tint).takeIf {
                        !alone && (s.pad != pad || s.tint != tint)
                    },
                homeW = homeW,
                homeH = homeH,
            )
        }
}

/** A widget (and its stack) as entries in another stack, each with its own padding and colour. */
val Item.stacked
    get() = (own ?: this).let { listOf(Item(0, 0, 0, widgetId = widgetId, pad = it.pad, tint = it.tint)) } + children

/** [items] keeping only the widgets [valid] accepts; a stack loses the rest, and goes when none are left. */
fun keepWidgets(items: List<Item>, valid: (Int) -> Boolean): List<Item> = items.mapNotNull {
    if (it.isWidget) it.withWidgets(it.widgetIds.filter(valid)) else it
}

/**
 * A restored layout's widgets. An ID [provider] ("pkg/cls", null when gone) still knows stays, and the front one only
 * as the widget the backup noted (IDs are small numbers; another phone's can name a different widget here). When
 * [providerUser] returns a profile serial and the widget is annotated, the profile must match too (#138). When
 * [provider] is null because a profile is paused or locked and [keepPaused] accepts the ID, the live widget is kept
 * with its annotation intact (#137). A widget left with none, whose noted provider [canAdd] takes, becomes a spot to
 * add it again: an import or reset freed its ID. In a stack, each such widget becomes a spot of its own in the stack,
 * so the whole stack can be added again.
 */
fun restoredWidgets(
    items: List<Item>,
    provider: (Int) -> String?,
    canAdd: (Item) -> Boolean,
): List<Item> = restoredWidgets(items, provider, canAdd, { null }, { false }, { it.user })

fun restoredWidgets(
    items: List<Item>,
    provider: (Int) -> String?,
    canAdd: (Item) -> Boolean,
    providerUser: (Int) -> Long? = { null },
    keepPaused: (Int) -> Boolean = { false },
    remapSpotUser: (Item) -> Long = { it.user },
): List<Item> = items.mapNotNull { i ->
    if (!i.isWidget) return@mapNotNull i
    fun noted(w: Item) = if (w.pkg.isEmpty()) null else "${w.pkg}/${w.cls}"
    fun userMatches(w: Item): Boolean {
        if (w.pkg.isEmpty()) return true
        val actualUser = providerUser(w.widgetId) ?: return true
        return actualUser == w.user
    }
    val frontMismatch =
        noted(i) != null && provider(i.widgetId).let { p -> p != null && (p != noted(i) || !userMatches(i)) }
    fun stays(w: Item): Boolean {
        if (!w.isWidget) return false
        val actual = provider(w.widgetId) ?: return keepPaused(w.widgetId)
        val expected = noted(w)
        return if (expected != null) actual == expected && userMatches(w) else !frontMismatch
    }
    val (kept, gone) = (listOf(i) + i.children).partition(::stays)
    val spots = gone.mapNotNull { w ->
        if (noted(w) == null) return@mapNotNull null
        val look = w.own ?: w
        val rawSpot =
            Item(
                0,
                0,
                0,
                pkg = w.pkg,
                cls = w.cls,
                user = w.user,
                action = WIDGET_SLOT,
                pad = look.pad,
                tint = look.tint,
            )
        val mappedUser = remapSpotUser(rawSpot)
        val spot = if (mappedUser == rawSpot.user) rawSpot else rawSpot.copy(user = mappedUser)
        spot.takeIf(canAdd)
    }
    val frontKept = kept.firstOrNull()
    val frontPaused = frontKept != null && provider(frontKept.widgetId) == null
    val cleanedOwn =
        i.own?.let { o ->
            if (o.isWidget && provider(o.widgetId) != null) o.copy(pkg = "", cls = "", user = 0) else o
        }
    val cleanedChildren =
        i.children
            .filter { it.isWidget }
            .map { c ->
                if (provider(c.widgetId) != null) c.copy(pkg = "", cls = "", user = 0) else c
            }
    i.copy(
            pkg = if (frontPaused) frontKept!!.pkg else "",
            cls = if (frontPaused) frontKept!!.cls else "",
            user = if (frontPaused) frontKept!!.user else 0,
            children = emptyList(),
            own = cleanedOwn,
        )
        .withWidgets(kept.map { it.widgetId }, cleanedChildren + spots)
}

fun appKey(pkg: String, cls: String, user: Long) = "$pkg/$cls/$user"

fun Item.toJson(): JSONObject =
    JSONObject()
        .put("page", page)
        .put("x", x)
        .put("y", y)
        .put("w", w)
        .put("h", h)
        .put("pkg", pkg)
        .put("cls", cls)
        .put("widgetId", widgetId)
        .put("user", user)
        .put("shortcutId", shortcutId)
        .put("action", action)
        .put("folder", folder)
        .put("label", label)
        .put("icon", icon)
        .put("swipe", swipe)
        .put("swipeDown", swipeDown)
        .put("nightIcon", nightIcon)
        .put("pad", pad)
        .put("tint", tint)
        .put("children", JSONArray().apply { children.forEach { put(it.toJson()) } })
        .apply {
            own?.let { put("own", it.toJson()) }
            if (homeW > 0) put("homeW", homeW).put("homeH", homeH)
        }

/**
 * Far past any grid, and small enough that adding two never overflows. Every item read from outside (the stored layout,
 * a backup, another launcher's) is held within it by [wellFormed], so nothing after the read checks again.
 */
const val MAX_CELL = 1000

/**
 * What a decoder made of data this build may not have written: [value], null when the input as a whole can't be used
 * (not the right shape, or a newer format), and what it [dropped] or [repaired] on the way.
 */
class Decoded<T>(val value: T?, val dropped: List<String> = emptyList(), val repaired: List<String> = emptyList())

private const val MAX_FOLDER_DEPTH = 4
private const val MAX_LABEL_CHARS = 256

/** Only these custom icon prefixes are meaningful to [dev.vulcanlauncher.icons.Icons.custom]. */
private fun validIconValue(v: String): String {
    if (v.isEmpty() || v == "first") return v
    if (v.startsWith("app:")) {
        val rest = v.removePrefix("app:")
        if ('/' in rest && rest.substringBefore('/').isNotEmpty() && rest.substringAfter('/').isNotEmpty()) return v
    } else if (v.startsWith("pack:") && v.length > 5) {
        return v
    } else if (v.startsWith("uriraw:") && v.length > 7) {
        return v
    } else if (v.startsWith("uri:") && v.length > 4) {
        return v
    } else if (v.startsWith("glyph:") && v.length > 6) {
        return v
    }
    return ""
}

/** Keeps only well-formed icon values in a stored `custom` JSON map. */
// fallback: malformed JSON is left untouched for the caller's existing parser to ignore safely
private fun validCustoms(raw: String): String = runCatching {
    val o = JSONObject(raw)
    for (k in o.keyList()) {
        val c = o.optJSONObject(k) ?: continue
        for (field in listOf("icon", "night")) {
            if (!c.has(field)) continue
            val v = if (c.isNull(field)) "" else c.optString(field, "")
            val good = validIconValue(v)
            if (good != v) c.put(field, good)
        }
    }
    o.toString()
}
    .getOrDefault(raw)

/**
 * [i] as home can place it: a size of 1 to [MAX_CELL] and a cell from 0 to [MAX_CELL]. An item with a cell outside that
 * (negative, or a hand-written 2147483647) or a size below 1 is put at cell [MAX_CELL], off any grid, for fitItems to
 * move to the first free one. A page is held within ±[MAX_CELL]. Children too, and a folder left with none is null.
 */
fun wellFormed(i: Item, depth: Int = 0): Item? {
    // Drop legacy v0.35 Vulcan Card items cleanly on upgrade or backup restore.
    if (i.action == "card") return null
    val badWidgetId = i.widgetId != -1 && i.widgetId <= 0
    val widgetId = if (badWidgetId) -1 else i.widgetId
    if (badWidgetId && i.pkg.isEmpty() && i.action.isEmpty() && i.shortcutId.isEmpty() && !i.folder) return null
    // Resolve widget+slot/folder hybrids cleanly: a positive widgetId is a live widget, never a slot or folder (#65).
    val isWidget = widgetId > 0
    val action = if (isWidget && i.action == WIDGET_SLOT) "" else i.action
    val isWidgetSlot = !isWidget && action == WIDGET_SLOT
    val folder = i.folder && !isWidget && !isWidgetSlot
    val rawKids = if (depth < MAX_FOLDER_DEPTH) i.children.mapNotNull { wellFormed(it, depth + 1) } else emptyList()
    val kids =
        when {
            // Folders never hold widgets or widget spots (#65).
            folder -> rawKids.filterNot { it.isWidget || it.isWidgetSlot }
            // Widget stacks are strictly 1-level, hold only widgets/spots, and never duplicate a widgetId (#63, #65).
            isWidget || isWidgetSlot -> {
                val seen = if (isWidget) hashSetOf(widgetId) else HashSet()
                rawKids
                    .filter { (it.isWidget && seen.add(it.widgetId)) || it.isWidgetSlot }
                    .map { if (it.children.isEmpty()) it else it.copy(children = emptyList()) }
            }
            else -> emptyList()
        }
    if (folder && kids.isEmpty()) return null
    val off = i.x !in 0..MAX_CELL || i.y !in 0..MAX_CELL || i.w < 1 || i.h < 1
    return i.copy(
        page = i.page.coerceIn(-MAX_CELL, MAX_CELL),
        x = if (off) MAX_CELL else i.x,
        y = if (off) MAX_CELL else i.y,
        w = i.w.coerceIn(1, MAX_CELL),
        h = i.h.coerceIn(1, MAX_CELL),
        widgetId = widgetId,
        action = action,
        folder = folder,
        children = kids,
        label = i.label.take(MAX_LABEL_CHARS),
        icon = validIconValue(i.icon),
        nightIcon = validIconValue(i.nightIcon),
        pad = if (i.pad in 0..200) (i.pad + 12) / 25 * 25 else -1, // on the Padding slider's 25% steps
        tint = i.tint.takeIf { Regex("#[0-9a-fA-F]{6}").matches(it) }.orEmpty(),
        own =
            if (depth < 2 && (isWidget || isWidgetSlot))
                i.own?.let { wellFormed(it, depth + 1) }?.copy(children = emptyList(), own = null)
            else null,
        homeW = i.homeW.coerceIn(0, MAX_CELL),
        homeH = i.homeH.coerceIn(0, MAX_CELL),
    )
}

/** Strips any live [Item.widgetId] already seen earlier in the layout so two items/stacks never share one ID (#63). */
private fun dedupeWidgetItem(item: Item, seen: MutableSet<Int>): Item? =
    when {
        item.isWidget ->
            if (seen.add(item.widgetId)) {
                val kids = item.children.filter { !it.isWidget || seen.add(it.widgetId) }
                when {
                    kids.size == item.children.size -> item
                    kids.isEmpty() && item.own != null -> item.withWidgets(listOf(item.widgetId), emptyList())
                    else -> item.copy(children = kids)
                }
            } else {
                val keptIds = item.children.filter { it.isWidget && seen.add(it.widgetId) }.map { it.widgetId }
                item.withWidgets(keptIds)
            }
        item.isWidgetSlot && item.children.any { it.isWidget } -> {
            val kids = item.children.filter { !it.isWidget || seen.add(it.widgetId) }
            if (kids.size == item.children.size) item else item.copy(children = kids)
        }
        else -> item
    }

/** Deduplicates live [Item.widgetId]s globally across [items] and their widget stacks (#63). */
internal fun dedupeWidgets(items: List<Item>): List<Item> {
    val seen = HashSet<Int>()
    return items.mapNotNull { dedupeWidgetItem(it, seen) }
}

/** The item [o] as written, unchecked; [decodeItems] is what reads one from outside. */
/** Reads a string field from JSON, treating explicit JSON `null` as empty instead of Android's literal `"null"`. */
private fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key)

private fun itemFromJson(o: JSONObject, dropped: MutableList<String>? = null, name: String = "", depth: Int = 0): Item =
    Item(
        o.getInt("page"),
        o.getInt("x"),
        o.getInt("y"),
        o.optInt("w", 1),
        o.optInt("h", 1),
        o.str("pkg"),
        o.str("cls"),
        o.optInt("widgetId", -1),
        o.optLong("user"),
        o.str("shortcutId"),
        o.str("action"),
        o.optBoolean("folder"),
        if (depth < MAX_FOLDER_DEPTH) {
            val arr = o.optJSONArray("children")
            if (arr != null) {
                (0 until arr.length()).mapNotNull { n ->
                    // fallback: a child that can't be read is left out of its folder, and said in dropped
                    runCatching { itemFromJson(arr.getJSONObject(n), dropped, "$name child $n", depth + 1) }
                        .getOrNull()
                        .also { if (it == null) dropped?.add("$name child $n") }
                }
            } else {
                if (o.has("children") && !o.isNull("children")) dropped?.add("$name children")
                emptyList()
            }
        } else {
            if (o.has("children") && !o.isNull("children")) dropped?.add("$name children")
            emptyList()
        },
        o.str("label").take(MAX_LABEL_CHARS),
        o.str("icon"),
        o.str("swipe"),
        o.str("swipeDown"),
        o.str("nightIcon"),
        o.optInt("pad", -1),
        o.str("tint"),
        // fallback: an own look that can't be read is left out; the widget keeps the stack's
        if (depth < 2) o.optJSONObject("own")?.let { runCatching { itemFromJson(it, depth = depth + 1) }.getOrNull() }
        else null,
        o.optInt("homeW"),
        o.optInt("homeH"),
    )

/**
 * The items of [a], each [wellFormed] with unique widget IDs: one that can't be read is dropped, not the whole list.
 */
fun decodeItems(a: JSONArray): Decoded<List<Item>> {
    val dropped = ArrayList<String>()
    val repaired = ArrayList<String>()
    val seenWidgets = HashSet<Int>()
    val items =
        (0 until a.length()).mapNotNull { n ->
            // fallback: an item that can't be read is left out, and said in dropped
            val raw = runCatching { itemFromJson(a.getJSONObject(n), dropped, "item $n") }.getOrNull()
            val item = raw?.let { wellFormed(it) }?.let { dedupeWidgetItem(it, seenWidgets) }
            if (item == null) dropped += "item $n" else if (item != raw) repaired += "item $n"
            item
        }
    return Decoded(items, dropped, repaired)
}

fun itemsToJson(items: List<Item>) = JSONArray().apply { items.forEach { put(it.toJson()) } }.toString()

/** The items of [s] (see [decodeItems]). Throws when [s] isn't a JSON array. */
fun itemsFromJson(s: String): MutableList<Item> = decodeItems(JSONArray(s)).value!!.toMutableList()

/**
 * A stored layout: its items, the subgrid factor their home positions are in (null: a version 1 layout, in the current
 * one), its page count and its default page.
 */
class StoredLayout(val items: List<Item>, val sub: Int?, val pages: Int = 1, val defaultPage: Int = 0)

/**
 * The `layout` preferences as stored ([items], [version], [sub] are whatever the file holds). Null when they aren't a
 * layout this build can read: not a JSON list, or written by a newer build (after a downgrade), whose items may mean
 * something else. A subgrid factor other than 1 or 2 (a hand edit) is taken as the current one.
 */
fun decodeLayout(
    items: Any?,
    version: Any?,
    sub: Any?,
    pages: Any? = null,
    defaultPage: Any? = null,
    readable: Int = LAYOUT_VERSION,
): Decoded<StoredLayout> {
    val v = (version as? String)?.toIntOrNull() ?: 1
    if (v > readable) return Decoded(null, listOf("layout version $v"))
    val list =
        // fallback: said, in dropped
        (items as? String)?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return Decoded(null, listOf("items"))
    val d = decodeItems(list)
    val s = (sub as? String)?.toIntOrNull()
    val goodSub = s?.takeIf { it == 1 || it == 2 }
    val (n, home) = pageSettings(pages, defaultPage)
    val repaired =
        listOfNotNull(
            "sub $s".takeIf { s != null && goodSub == null },
            "pages $pages".takeIf { pages != null && pages != n.toString() },
            "defaultPage $defaultPage".takeIf { defaultPage != null && defaultPage != home.toString() },
        )
    return Decoded(StoredLayout(d.value!!, goodSub, n, home), d.dropped, d.repaired + repaired)
}

/**
 * A stored or restored page count and default page, held to their ranges: a default page past the last page is the
 * last. Missing (a fresh install, a hand-written backup) is one page, the first.
 */
fun pageSettings(pages: Any?, defaultPage: Any?): Pair<Int, Int> {
    val n = PAGES_CHOICE.intOf(pages as? String)
    return n to DEFAULT_PAGE_CHOICE.intOf(defaultPage as? String).coerceAtMost(n - 1)
}

/**
 * What home shows from the stored `layout` preferences [stored], in subgrid factor [sub]. [standIn] when they can't be
 * read (a bad restore, a hand edit, a newer build's after a downgrade): the newest readable of [backups] (or nothing)
 * stands in, and the stored text stays as it is until the user edits home, so a build that reads it brings it back.
 * [setAside] names the file the stored text is also copied to, with [why].
 */
class LoadedLayout(
    val layout: PageLayout,
    val standIn: Boolean,
    val setAside: String?,
    val why: List<String>,
    val repaired: List<String>,
)

fun loadLayout(
    stored: Map<String, Any?>,
    backups: List<String>,
    sub: Int,
    readable: Int = LAYOUT_VERSION,
): LoadedLayout {
    fun StoredLayout.inSub() = PageLayout(layoutIn(items, this.sub, sub), pages, defaultPage)
    // Missing is an empty layout; a value of the wrong type (a bad restore) is unreadable, not empty.
    val d =
        decodeLayout(
            stored["items"] ?: "[]",
            stored["version"],
            stored["sub"],
            stored["pages"],
            stored["defaultPage"],
            readable,
        )
    d.value?.let { l ->
        // An item this build can't read is dropped, and the next save loses it: the text as it was is kept first.
        return LoadedLayout(
            l.inSub(),
            false,
            "layout-unreadable.json".takeIf { d.dropped.isNotEmpty() },
            d.dropped,
            d.repaired,
        )
    }
    val newer = (stored["version"] as? String)?.toIntOrNull()?.takeIf { it > readable }
    // The backup's own page count and default page come with it.
    val l = backups.firstNotNullOfOrNull(::backupLayout)
    return LoadedLayout(
        l?.inSub() ?: PageLayout(emptyList(), 1, 0),
        true,
        if (newer != null) "layout-v$newer.json" else "layout-unreadable.json",
        d.dropped,
        emptyList(),
    )
}

enum class PageAdoption {
    MOVE,
    DROP,
    WAIT,
}

/**
 * What [Store.adoptPages] does with page keys found in `looks`, for a layout of stored [version]. Before version 3 they
 * are its page count and default page: MOVE. A version 3 layout has its own, and keys left in `looks` are stale (an
 * older build's, after a downgrade and back): DROP, unless a settings-only restore ([restored]) just put them there. A
 * layout this build can't read is a stand-in, and nothing automatic writes over it: WAIT until one it reads is stored.
 */
fun pageAdoption(version: Any?, readable: Boolean, restored: Boolean): PageAdoption =
    when {
        !readable -> PageAdoption.WAIT
        restored || ((version as? String)?.toIntOrNull() ?: 1) < 3 -> PageAdoption.MOVE
        else -> PageAdoption.DROP
    }

/** [items] without the apps and shortcuts of an uninstalled package. A folder left with one item turns back into it. */
fun removePackage(items: List<Item>, pkg: String, user: Long) = removeApps(items) { it.pkg == pkg && it.user == user }

/**
 * [items] with [child] taken out of the folder on cell ([page], [x], [y]); a folder left with one item turns back into
 * it, an empty one goes. Null, and nothing to do, when that folder or that child is no longer there.
 */
fun takeFromFolder(items: List<Item>, page: Int, x: Int, y: Int, child: Item): List<Item>? {
    val i = items.indexOfFirst { it.folder && it.page == page && it.x == x && it.y == y }
    val f = items.getOrNull(i) ?: return null
    val j = f.children.indexOf(child).takeIf { it >= 0 } ?: return null
    val rest = f.children.filterIndexed { k, _ -> k != j }
    return items.toMutableList().apply {
        when (rest.size) {
            0 -> removeAt(i)
            1 -> set(i, rest[0].copy(page = f.page, x = f.x, y = f.y, w = f.w, h = f.h))
            else -> set(i, f.copy(children = rest))
        }
    }
}

private fun goneApp(i: Item, gone: (Item) -> Boolean) =
    i.pkg.isNotEmpty() && !i.isWidget && !i.isWidgetSlot && !i.folder && gone(i)

/** How many icons [removeApps] would take out, folder entries included: what a restore reports as left out. */
fun missingApps(items: List<Item>, gone: (Item) -> Boolean) = items.sumOf { f ->
    (f.children + f).count { goneApp(it, gone) }
}

/**
 * [items] without the apps, shortcuts and activities [gone] picks. Widgets, widget spots and folders are never passed
 * to it: a widget's package may have no app Vulcan can see, so it would look uninstalled.
 */
fun removeApps(items: List<Item>, gone: (Item) -> Boolean): List<Item> {
    fun g(i: Item) = goneApp(i, gone)
    return items.filterNot(::g).mapNotNull { f ->
        val rest = f.children.filterNot(::g)
        when {
            rest.size == f.children.size -> f
            rest.isEmpty() -> null
            rest.size == 1 -> rest[0].copy(page = f.page, x = f.x, y = f.y, w = f.w, h = f.h)
            else -> f.copy(children = rest)
        }
    }
}

/**
 * Layout format. 2 stores "sub", the subgrid factor its home positions are in, next to the items; 1 (no "version") left
 * it to the subgrid setting in another file, so a crash between the two writes could halve or double every position. 3
 * stores "pages" and "defaultPage" there too, in the same write as the items; before, they were settings in `looks`
 * ([Store.adoptPages]). An older build refuses a version 3 layout rather than read its pages from settings that are
 * gone.
 */
const val LAYOUT_VERSION = 3

/** The `looks` keys that were the page count and default page before layout version 3. */
val PAGE_KEYS = listOf("pages", "defaultPage")

/**
 * Home positions saved in subgrid factor [saved] (null: a version 1 layout, already in [current]), converted to
 * [current].
 */
fun layoutIn(items: List<Item>, saved: Int?, current: Int): List<Item> =
    when {
        saved == null || saved == current -> items
        current > saved -> scaleItems(items, current / saved)
        else -> scaleDownItems(items, saved / current)
    }

/** Scales subgrid home items down by [f] without creating new overlaps when all 4 rounded corners clash (#82). */
private fun scaleDownItems(items: List<Item>, f: Int): List<Item> {
    val out = ArrayList<Item>(items.size)
    for (it in items) {
        if (isDock(it.page)) {
            out += it.copy(homeW = (it.homeW + f - 1) / f, homeH = (it.homeH + f - 1) / f)
            continue
        }
        val (w, h) = maxOf(1, it.w / f) to maxOf(1, it.h / f)
        fun clash(c: Item) =
            out.indices.any { j ->
                val o = out[j]
                val was = items[j]
                o.page == c.page &&
                    dev.vulcanlauncher.home.overlaps(c.x, c.y, w, h, o.x, o.y, o.w, o.h) &&
                    !dev.vulcanlauncher.home.overlaps(it.x, it.y, it.w, it.h, was.x, was.y, was.w, was.h)
            }
        val (fx, fy, cx, cy) = listOf(it.x / f, it.y / f, (it.x + f - 1) / f, (it.y + f - 1) / f)
        val spots = listOf(fx to fy, cx to fy, fx to cy, cx to cy).map { (x, y) -> it.copy(x = x, y = y, w = w, h = h) }
        out += spots.firstOrNull { c -> !clash(c) } ?: nearestFreeSpot(it, fx, fy, w, h, ::clash) ?: spots[0]
    }
    return out
}

/** Searches expanding Manhattan rings around ([fx], [fy]) for the nearest non-clashing cell on the same page (#82). */
private fun nearestFreeSpot(base: Item, fx: Int, fy: Int, w: Int, h: Int, clash: (Item) -> Boolean): Item? {
    val maxX = MAX_CELL - w
    val maxY = MAX_CELL - h
    for (d in 1..minOf(MAX_CELL, 64)) {
        for (dy in 0..d) {
            val dx = d - dy
            val candidates = listOf(fx + dx to fy + dy, fx - dx to fy + dy, fx + dx to fy - dy, fx - dx to fy - dy)
            for ((x, y) in candidates) {
                if (x !in 0..maxX || y !in 0..maxY) continue
                val c = base.copy(x = x, y = y, w = w, h = h)
                if (!clash(c)) return c
            }
        }
    }
    return null
}

/** Held by every write to saved state ([editSaved]) and to the automatic backups, in every Store and activity. */
private val SAVED_LOCK = Any()

/**
 * One change to saved state, made inside [editSaved]: each preference file it [file]s is edited, and all of them are
 * committed when the block returns. What a file holds now is [current]: under the lock, nobody else writes meanwhile.
 */
class SavedEdit internal constructor(private val prefs: (String) -> SharedPreferences) {
    private val editors = LinkedHashMap<String, SharedPreferences.Editor>()

    /** The layout saved by [saveLayout], with its subgrid factor. */
    var savedLayout: Pair<PageLayout, Int>? = null
        private set

    /** The editor of preference file [name] (`layout`, `looks`, `data` or `usage`). */
    fun file(name: String): SharedPreferences.Editor = editors.getOrPut(name) { prefs(name).edit() }

    /** Preference file [name] as stored now, before this edit. */
    fun current(name: String): SharedPreferences = prefs(name)

    val looks
        get() = file("looks")

    val data
        get() = file("data")

    val usage
        get() = file("usage")

    /** Saves [layout], its home positions in subgrid factor [sub]: the items, page count and default page together. */
    fun saveLayout(layout: PageLayout, sub: Int) {
        file("layout").apply { layoutFile(layout.items, sub, layout.pages, layout.defaultPage).forEach(::putString) }
        if (current("data").contains(USER_RESET)) data.remove(USER_RESET)
        savedLayout = layout to sub
    }

    /**
     * Commits every file touched. One file and not [sync]: applied (in memory now, on disk soon, as SharedPreferences
     * does). Otherwise each is committed to disk, and a failed commit puts back the ones before it and throws: a change
     * to several files lands whole or not at all.
     */
    internal fun commit(sync: Boolean) {
        if (editors.isEmpty()) return
        if (!sync && editors.size == 1) editors.values.single().apply()
        else {
            val before = editors.keys.associateWith { prefs(it).all }
            val done = ArrayList<String>()
            for ((name, e) in editors) {
                if (!e.commit()) {
                    (done + name).forEach { n ->
                        prefs(n).edit().clear().apply { before.getValue(n).forEach { (k, v) -> putAny(k, v) } }.commit()
                    }
                    throw NotSavedException(name)
                }
                done += name
            }
        }
        if ("layout" in editors) Store.layoutRevision.incrementAndGet()
        if ("looks" in editors) Store.looksRevision.incrementAndGet()
        if ("data" in editors) Store.dataRevision.incrementAndGet()
    }
}

/** Stores [v] whatever SharedPreferences type it is, as [SharedPreferences.getAll] gave it. */
@Suppress("UNCHECKED_CAST")
private fun SharedPreferences.Editor.putAny(k: String, v: Any?) {
    when (v) {
        is Boolean -> putBoolean(k, v)
        is Int -> putInt(k, v)
        is Long -> putLong(k, v)
        is Float -> putFloat(k, v)
        is Set<*> -> putStringSet(k, v as Set<String>)
        null -> remove(k)
        else -> putString(k, v.toString())
    }
}

/**
 * The one write path for saved state: the `layout`, `looks`, `data` and `usage` preferences ([prefs] by name). Holds
 * one lock, runs [edit] on the state as stored now, never a copy read earlier, commits every file it touched together
 * ([SavedEdit.commit], always to disk when [sync]), and bumps [Store.layoutRevision] once when the layout was one of
 * them. The automatic backups are written under the same lock, so one never holds half a change.
 */
fun <T> editSaved(prefs: (String) -> SharedPreferences, sync: Boolean = false, edit: SavedEdit.() -> T): T =
    synchronized(SAVED_LOCK) { SavedEdit(prefs).let { e -> e.edit().also { e.commit(sync) } } }

/** [editSaved] on this app's preference files. */
fun <T> Context.editSaved(sync: Boolean = false, edit: SavedEdit.() -> T): T =
    editSaved({ getSharedPreferences(it, Context.MODE_PRIVATE) }, sync, edit)

/**
 * Everything is stored as strings in SharedPreferences files: `layout` (home items), `looks` (settings), `data` (hidden
 * apps, drawer groups, custom app edits) and `usage` (launch counts: written on every app launch, so kept apart from
 * what the user set up). Every write goes through [edit] ([editSaved]).
 */
class Store(private val context: Context) {
    private val prefs = context.getSharedPreferences("layout", Context.MODE_PRIVATE)
    val data =
        context.getSharedPreferences("data", Context.MODE_PRIVATE)!!.also { d ->
            val fix = dataTypeFixes(d.all)
            if (fix.isNotEmpty()) {
                android.util.Log.w("Vulcan", "data: retyped ${fix.keys}")
                context.editSaved(sync = true) { fix.forEach { (k, v) -> file("data").putData(k, v) } }
            }
        }

    private val usage by
        lazy(LazyThreadSafetyMode.PUBLICATION) {
            context.getSharedPreferences("usage", Context.MODE_PRIVATE)
        }

    init {
        recoverBlankStore()
        adoptLaunches()
        adoptPages()
    }

    /**
     * If `layout.xml` was discarded by Android (truncated/corrupt) while automatic backups survive on disk, restore the
     * newest valid automatic backup instead of treating the phone as a fresh install and overwriting with defaults.
     * Skips recovery after an explicit [reset] ([USER_RESET]).
     */
    private fun recoverBlankStore() {
        val files =
            blankStoreRecovery(
                hasItems = !isNew,
                userReset = data.getBoolean(USER_RESET, false),
                // fallback: a backup that can't be read is passed over for the next one
                backups = autoBackups.map { f -> runCatching { f.readTextUtf8() }.getOrDefault("") },
            ) ?: return
        runCatching {
            val keepPaused = pausedWidgetPredicate()
            val safe = sanitizeRestoredFiles(files, ArrayList())
            edit(sync = true) {
                restore(
                    safe,
                    layoutReadable = true,
                    ::widgetProvider,
                    ::canAddWidget,
                    ::widgetProviderUser,
                    keepPaused,
                    ::resolveSpotUser,
                )
            }
            android.util.Log.w("Vulcan", "store: recovered blank layout from auto-backup")
        }
            .onFailure { android.util.Log.w("Vulcan", "store: blank recovery failed", it) }
    }

    /**
     * The one way saved state changes ([editSaved]): [edit] runs under the one lock on the state as stored now, and
     * what it touched is committed together.
     */
    fun <T> edit(sync: Boolean = false, edit: SavedEdit.() -> T): T =
        synchronized(SAVED_LOCK) {
            var saved: Pair<PageLayout, Int>? = null
            context
                .editSaved(sync) { edit().also { saved = savedLayout } }
                .also { saved?.let { (l, sub) -> layoutCache = LayoutCache(prefs.all, sub, l, true) } }
        }

    /**
     * Code outside home (PinActivity, an import) changes the layout here: [change] gets it as stored now, in subgrid
     * factor [sub], and its result is held to the stored layout's rules ([checked]).
     */
    fun editLayout(sub: Int, change: (PageLayout) -> PageLayout) = edit {
        saveLayout(change(load(sub)).checked(), sub)
    }

    /**
     * Launch counts and "Don't suggest" live in `usage`, while backups carry them in `data`: an install from before
     * moves them over on start, in one edit (a restore puts them in `usage` itself, [restore]).
     */
    private fun adoptLaunches() {
        if (!data.contains("launches") && !data.contains("unsuggested") && !data.contains(RECENT_LAUNCHES)) return
        edit(sync = true) {
            (current("data").all["launches"] as? String)?.let { usage.putString("launches", it) }
            unsuggestedSet(current("data").all["unsuggested"])?.let { usage.putStringSet("unsuggested", it) }
            (current("data").all[RECENT_LAUNCHES] as? String)?.let { usage.putString(RECENT_LAUNCHES, it) }
            data.remove("launches").remove("unsuggested").remove(RECENT_LAUNCHES)
        }
    }

    /** How often each app (by key) was opened. */
    fun launches() =
    // fallback: counts that don't parse count as none; the next launch writes them afresh
    runCatching {
        JSONObject(usage.getString("launches", "{}")!!)
    }
        .getOrElse { JSONObject() }

    fun countLaunch(key: String) = edit {
        launches().let { usage.putString("launches", it.put(key, it.optInt(key) + 1).toString()) }
        // Stored in `usage` alongside `launches` so every launch remains a single-file async apply() (#166).
        if (parseAppKey(key) != null) recordRecent(key, System.currentTimeMillis())
    }

    /** Whether the drawer shows its built-in Recent tab (#166). */
    val recentTab: Boolean
        get() = data.getBoolean(RECENT_TAB, false)

    /** How many apps the Recent tab shows (#166). */
    val recentTabLimit: Int
        get() = recentLimit(data.getInt(RECENT_TAB_LIMIT, RECENT_LIMIT_DEFAULT))

    /** When each app was last opened from Vulcan, by key (#166). */
    fun recentLaunches(): Map<String, Long> =
        recentLaunches(usage.getString(RECENT_LAUNCHES, null) ?: data.getString(RECENT_LAUNCHES, null))

    /** Apps kept out of the drawer's frequent row ("Don't suggest"), by key; next to the counts it overrides. */
    fun unsuggested(): Set<String> = usage.getStringSet("unsuggested", null)?.toSet().orEmpty()

    fun suggest(key: String, on: Boolean) = edit {
        usage.putStringSet("unsuggested", if (on) unsuggested() - key else unsuggested() + key)
    }

    /**
     * Changes whenever a launch is counted or an app kept out: the most used order, frequent row and Recent tab depend
     * on it.
     */
    val usageState: Any?
        get() =
            Triple(
                usage.getString("launches", null),
                usage.getStringSet("unsuggested", null),
                usage.getString(RECENT_LAUNCHES, null),
            )

    // ---- Super Search config, nicknames, bookmarks, notes (backed up in `data`) and opt-in local history (`usage`)
    // ----

    fun searchConfig(): SearchConfig = searchConfigFromJson(data.getString(SEARCH_CONFIG_KEY, null))

    fun saveSearchConfig(config: SearchConfig) = edit { data.putString(SEARCH_CONFIG_KEY, searchConfigToJson(config)) }

    fun nicknames(): List<NicknameEntry> = nicknamesFromJson(data.getString(SEARCH_NICKNAMES_KEY, null))

    fun saveNicknames(entries: List<NicknameEntry>) = edit {
        data.putString(SEARCH_NICKNAMES_KEY, nicknamesToJson(entries))
    }

    fun bookmarks(): List<BookmarkItem> = bookmarksFromJson(data.getString(SEARCH_BOOKMARKS_KEY, null))

    fun saveBookmarks(items: List<BookmarkItem>) = edit { data.putString(SEARCH_BOOKMARKS_KEY, bookmarksToJson(items)) }

    fun notes(): List<NoteItem> = notesFromJson(data.getString(SEARCH_NOTES_KEY, null))

    fun saveNotes(items: List<NoteItem>) = edit { data.putString(SEARCH_NOTES_KEY, notesToJson(items)) }

    fun searchCommands(): List<SearchCommand> = commandsFromJson(data.getString(SEARCH_COMMANDS_KEY, null))

    fun saveSearchCommands(items: List<SearchCommand>) = edit {
        data.putString(SEARCH_COMMANDS_KEY, commandsToJson(items))
    }

    /** Local-only search history (in `usage`, never exported to backups unless explicitly copied). */
    fun searchHistory(): List<SearchHistoryEntry> = historyFromJson(usage.getString(SEARCH_HISTORY_KEY, null))

    fun saveSearchHistory(entries: List<SearchHistoryEntry>) = edit {
        usage.putString(SEARCH_HISTORY_KEY, historyToJson(entries))
    }

    fun clearSearchHistory() = edit { usage.remove(SEARCH_HISTORY_KEY) }

    /** Nothing saved yet: first run, or after a reset. */
    val isNew
        get() = !prefs.contains("items")

    /** Daily automatic backups, newest first. Three generations, so a bad day can't overwrite the last good copy. */
    val autoBackups
        get() =
            listOf("auto-backup.json", "auto-backup-2.json", "auto-backup-3.json").map { File(context.filesDir, it) }

    /**
     * The saved layout, in subgrid factor [sub] (see [decodeLayout]). A layout that can't be read at all (a bad
     * restore, a hand edit) is kept in `files/layout-unreadable.json`, one from a newer build in
     * `files/layout-v<version>.json`, and the newest readable automatic backup is used, so the launcher never
     * crash-loops and never saves over it unread.
     */
    /** Cached decoded layout keyed by the raw SharedPreferences snapshot, avoiding JSON re-parse on every onResume. */
    private class LayoutCache(val raw: Map<String, Any?>, val sub: Int, val layout: PageLayout, val readable: Boolean)

    @Volatile private var layoutCache: LayoutCache? = null

    fun load(sub: Int): PageLayout {
        val all = prefs.all
        layoutCache
            ?.takeIf { it.readable && it.sub == sub && it.raw == all }
            ?.let {
                return it.layout
            }
        val l =
            loadLayout(
                all,
                // fallback: a backup that can't be read is passed over for the next one
                autoBackups.map { f -> runCatching { f.readTextUtf8() }.getOrDefault("") },
                sub,
            )
        if (l.repaired.isNotEmpty()) android.util.Log.w("Vulcan", "layout: repaired ${l.repaired}")
        l.setAside?.let { setAside(it, all["items"]?.toString() ?: "", l.why) }
        layoutCache = LayoutCache(all, sub, l.layout, !l.standIn)
        return l.layout
    }

    /**
     * Moves the page count and default page from `looks`, where they were before layout version 3, into the layout
     * ([pageAdoption]), in one edit of both files.
     */
    fun adoptPages() {
        if (PAGE_KEYS.none(context.getSharedPreferences("looks", Context.MODE_PRIVATE)::contains)) return
        edit(sync = true) {
            val old = PAGE_KEYS.associateWith { current("looks").getString(it, null) }.filterValues { it != null }
            if (old.isEmpty()) return@edit
            val all = current("layout").all
            when (pageAdoption(all["version"], layoutReadable, restored = false)) {
                PageAdoption.WAIT -> return@edit
                PageAdoption.MOVE ->
                    file("layout").apply {
                        old.forEach { (k, v) -> putString(k, v) }
                        // Only bump to version 3 once pages is present, so a pre-0.16 upgrade with only defaultPage
                        // set can still adopt PRE_NOVA_DEFAULTS["pages"] right after Store.<init>.
                        if ("pages" in old || all.containsKey("pages")) putString("version", LAYOUT_VERSION.toString())
                    }
                PageAdoption.DROP -> {}
            }
            old.keys.forEach(looks::remove)
        }
    }

    /**
     * False while home shows a stand-in for a stored layout it can't read (see [loadLayout]): what only tidies the
     * layout (a save on start, freeing widget IDs it doesn't hold, a daily backup) must wait, as the stored one may
     * hold them.
     */
    val layoutReadable: Boolean
        get() {
            val all = prefs.all
            layoutCache
                ?.takeIf { it.raw == all }
                ?.let {
                    return it.readable
                }
            return decodeLayout(all["items"] ?: "[]", all["version"], all["sub"]).value != null
        }

    private fun setAside(name: String, raw: String, why: List<String>) =
        synchronized(SAVED_LOCK) {
            android.util.Log.w("Vulcan", "layout: set aside in $name, can't read $why")
            runCatching { File(context.filesDir, name).writeAtomically(raw) }
                .onFailure { android.util.Log.e("Vulcan", "layout: can't keep $name", it) }
        }

    /**
     * Writes today's automatic backup, keeping the two before it, unless the newest is younger than [olderThan] ms. A
     * setup already kept moves to the front instead of taking a second slot, so restoring back and forth between
     * backups can't push out the last different one. Under the lock every edit holds ([editSaved]), so it never holds
     * half of one. False when nothing was written: a stand-in layout, or a backup young enough.
     */
    fun rotateAutoBackup(olderThan: Long = 0): Boolean =
        synchronized(SAVED_LOCK) {
            val newestFile = autoBackups[0]
            if (
                olderThan > 0 &&
                    newestFile.exists() &&
                    System.currentTimeMillis() - newestFile.lastModified() <= olderThan
            )
                return false
            val moves = stageAutoBackup() ?: return false
            try {
                placeAutoBackup(moves)
            } finally {
                moves.forEach { it.first.delete() }
            }
            true
        }

    /**
     * Writes the automatic backup of the setup as stored now into temp files, whole and synced, without replacing any
     * backup yet: [placeAutoBackup] moves them into their slots. Null for a stand-in layout, which isn't backed up (the
     * backups are what it came from, and the stored text is kept in its set-aside file). Throws when they can't be
     * written, leaving the backups as they were.
     */
    private fun stageAutoBackup(): List<Pair<File, File>>? {
        if (!layoutReadable) return null
        val newestFile = autoBackups[0]
        val old =
            // fallback: a backup that can't be read takes no slot; the rotation writes over it
            autoBackups.mapNotNull { f -> runCatching { f.readTextUtf8() to f.lastModified() }.getOrNull() }.toMap()
        val now = export()
        // fallback: an unreadable newest backup is a missing one
        val newest = runCatching { newestFile.readTextUtf8() }.getOrNull()
        // Unchanged since the newest: it is dated now instead, or the daily check (MainActivity.onStop) would rerun on
        // every stop while a kept backup that moved to the front shows its old date. If only launch counts changed,
        // slot 0 is refreshed in place so launching apps doesn't churn older distinct backups out of the ring.
        if (newest == now) {
            newestFile.setLastModified(System.currentTimeMillis())
            return emptyList()
        }
        val texts =
            if (newest != null && backupIdentity(newest) == backupIdentity(now)) listOf(now)
            else rotatedBackups(now, old.keys.toList(), autoBackups.size)
        // All written whole and synced before any replaces a file: a write cut short (a full disk) must not stand as a
        // backup or lose one. A kept backup keeps its date: the list in Settings tells them apart by it.
        val moves = autoBackups.take(texts.size).map { File(it.path + ".tmp") to it }
        try {
            texts.zip(moves).forEach { (text, m) ->
                m.first.writeSynced(text)
                old[text]?.let(m.first::setLastModified)
            }
        } catch (e: Exception) {
            moves.forEach { it.first.delete() }
            throw IllegalStateException(context.getString(S.s.auto_backup_not_saved), e)
        }
        return moves
    }

    /** Moves backups written by [stageAutoBackup] into their slots, oldest first: slot 0 is replaced last. */
    private fun placeAutoBackup(moves: List<Pair<File, File>>) =
        try {
            moves.asReversed().forEach { (tmp, f) -> tmp.moveTo(f) }
        } catch (e: Exception) {
            throw IllegalStateException(context.getString(S.s.auto_backup_not_saved), e)
        }

    /**
     * A change that replaces the setup (a restore, an import, a reset), as one edit committed to disk: what it replaces
     * is written as an automatic backup first, and that backup takes its slot only once the change is committed. When
     * the backup can't be written, throws and changes nothing, unless [backupRequired] is false: then it goes on, and
     * why is the second value (also when the backup couldn't take its slot after the commit).
     */
    fun <T> replace(backupRequired: Boolean = true, change: SavedEdit.() -> T): Pair<T, Throwable?> =
        synchronized(SAVED_LOCK) {
            val staged = runCatching { stageAutoBackup() }
            if (backupRequired) staged.getOrThrow()
            val moves = staged.getOrNull().orEmpty()
            try {
                val result = edit(sync = true, change)
                result to (staged.exceptionOrNull() ?: runCatching { placeAutoBackup(moves) }.exceptionOrNull())
            } finally {
                moves.forEach { it.first.delete() }
            }
        }

    // Lenient: a restored or hand-edited value of the wrong type reads as empty instead of crashing home on every
    // start.
    fun strings(key: String): MutableSet<String> =
        // fallback: a value that isn't a JSON list reads as empty (see above)
        (runCatching { JSONArray(data.getString(key, "[]")) }.getOrNull() ?: JSONArray()).let { a ->
            (0 until a.length()).mapNotNull { a.opt(it) as? String }.toMutableSet()
        }

    fun putStrings(key: String, set: Collection<String>) = edit {
        data.putString(key, JSONArray(set.toList()).toString())
    }

    // fallback: a value that isn't a JSON object reads as empty, as strings does
    fun obj(key: String) = runCatching { JSONObject(data.getString(key, "{}")!!) }.getOrElse { JSONObject() }

    fun putObj(key: String, o: JSONObject) = edit { data.putString(key, o.toString()) }

    /** The shortcuts kept in the app drawer rather than on home (#243), in the order they were added. */
    fun drawerShortcuts(): List<Item> = drawerShortcutsFromJson(data.getString(DRAWER_SHORTCUTS, null))

    fun saveDrawerShortcuts(items: List<Item>) = edit {
        // The key goes when the last one does, so a backup of a setup without any carries nothing.
        if (items.isEmpty()) data.remove(DRAWER_SHORTCUTS)
        else data.putString(DRAWER_SHORTCUTS, drawerShortcutsToJson(items))
    }

    /** The folder (a document tree the user picked) the automatic backups are also written to, or null (#256). */
    val backupFolder: String?
        get() = data.getString(BACKUP_FOLDER, null)

    /** [backupFolder]'s name, as the user sees it. */
    val backupFolderName: String?
        get() = data.getString(BACKUP_FOLDER_NAME, null)

    /** When [backupFolder] was last written (ms); -1 when the last try failed, 0 before the first. */
    val backupFolderSaved: Long
        get() = data.getString(BACKUP_FOLDER_SAVED, null)?.toLongOrNull() ?: 0

    /** Takes [tree] as [backupFolder], with access Android keeps across restarts; null stops and gives it back. */
    fun setBackupFolder(tree: android.net.Uri?) {
        val cr = context.contentResolver
        val rw =
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val old = backupFolder
        tree?.let { cr.takePersistableUriPermission(it, rw) }
        if (old != null && old != tree?.toString())
            runCatching { cr.releasePersistableUriPermission(android.net.Uri.parse(old), rw) }
        val name = tree?.let {
            // fallback: a folder whose name can't be asked goes by its document ID
            runCatching {
                val dir = DocumentsContract.buildDocumentUriUsingTree(it, DocumentsContract.getTreeDocumentId(it))
                cr.query(dir, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }
                .getOrNull() ?: DocumentsContract.getTreeDocumentId(it).substringAfterLast(':')
        }
        edit {
            data.putData(BACKUP_FOLDER, tree?.toString())
            data.putData(BACKUP_FOLDER_NAME, name)
            data.remove(BACKUP_FOLDER_SAVED)
            data.remove(BACKUP_FOLDER_DIGEST)
        }
    }

    /**
     * Writes the automatic backups into [backupFolder] too, under their own names, when its copies are the older: the
     * phone's file backup or a sync app then takes them off the device, where a reset or a lost phone can't reach.
     * Gives how many it wrote (0: no folder, nothing newer, or no backup yet), or null when the folder couldn't be
     * written (it is gone, or its access was taken back); the next call tries again. The backups are read under the
     * saved-state lock and written to the folder outside it, so its I/O never holds up an edit.
     */
    fun copyAutoBackupsToFolder(): Int? =
        synchronized(FOLDER_LOCK) {
            val snap =
                synchronized(SAVED_LOCK) {
                    val folder = backupFolder ?: return 0
                    val files = autoBackups.filter { it.exists() }
                    if (files.isEmpty()) return 0
                    val read =
                        // fallback: an unreadable backup or digest copies nothing now; the next call retries
                        runCatching {
                            val mtime = files.maxOf { it.lastModified() }
                            val newestBytes = Files.readAllBytes(files[0].toPath())
                            val digest = backupBytesDigest(newestBytes)
                            // Compare both snapshot's own max mtime (never wall-clock `started`) and slot-0's digest
                            // so same-second overwrites on 1 s mtime filesystems are never skipped.
                            if (
                                shouldSkipBackupFolderCopy(
                                    backupFolderSaved,
                                    data.getString(BACKUP_FOLDER_DIGEST, null),
                                    mtime,
                                    digest,
                                )
                            )
                                null
                            else
                                BackupCopySnapshot(
                                    folder,
                                    mtime,
                                    digest,
                                    listOf(files[0].name to newestBytes) +
                                        files.drop(1).map { it.name to Files.readAllBytes(it.toPath()) },
                                )
                        }
                    if (read.isFailure) return null
                    read.getOrNull() ?: return 0
                }
            val folder = snap.folder
            val newestMtime = snap.newestMtime
            val newestDigest = snap.newestDigest
            val copies = snap.copies
            val tree = android.net.Uri.parse(folder)
            val cr = context.contentResolver
            // ponytail: each copy is written in place, so a write cut short leaves that one damaged until the next
            // run (the copies inside Vulcan stay whole). Upgrade to write-then-rename if a folder app is seen to do it.
            // fallback: skip a single unwritable icon file; the item falls back to its default app icon
            val ok = runCatching {
                val dir = DocumentsContract.getTreeDocumentId(tree)
                val there = HashMap<String, String>() // name to document ID
                cr.query(
                        DocumentsContract.buildChildDocumentsUriUsingTree(tree, dir),
                        arrayOf(
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        ),
                        null,
                        null,
                        null,
                    )
                    ?.use { c -> while (c.moveToNext()) there[c.getString(0)] = c.getString(1) }
                // Oldest first, as the rotation: the newest copy is the last one replaced.
                for ((name, bytes) in copies.asReversed()) {
                    val doc =
                        there[name]?.let { DocumentsContract.buildDocumentUriUsingTree(tree, it) }
                            ?: DocumentsContract.createDocument(
                                cr,
                                DocumentsContract.buildDocumentUriUsingTree(tree, dir),
                                "application/json",
                                name,
                            )
                            ?: throw java.io.IOException("Could not create $name")
                    (cr.openOutputStream(doc, "wt") ?: throw java.io.IOException("Could not open $name")).use {
                        it.write(bytes)
                    }
                    // A folder app that took the write and kept nothing (#167): not a backup.
                    if (cr.openFileDescriptor(doc, "r")?.use { it.statSize } == 0L)
                        throw java.io.IOException("$name is empty")
                }
            }
                .onFailure { android.util.Log.w("Vulcan", "backup folder: not saved", it) }
                .isSuccess
            // Not for a folder picked meanwhile: its copies are still to be written.
            val saved =
            // fallback: a failed watermark edit leaves it stale, so the next copy rewrites the folder
            runCatching {
                edit {
                    if (backupFolder == folder) {
                        if (ok) {
                            data.putString(BACKUP_FOLDER_SAVED, "$newestMtime")
                            data.putString(BACKUP_FOLDER_DIGEST, newestDigest)
                        } else {
                            data.putString(BACKUP_FOLDER_SAVED, "-1")
                            data.remove(BACKUP_FOLDER_DIGEST)
                        }
                    }
                }
            }
                .isSuccess
            if (ok && saved) copies.size else null
        }

    /**
     * Whole configuration as one readable JSON document (see [readableBackup]), for backup files. [apps] are listed in
     * it so whoever edits the file knows what is installed.
     */
    fun export(apps: List<App> = emptyList()): String {
        // Sorted: the same setup always reads as the same text, which is how rotateAutoBackup spots one it already
        // keeps.
        val looks =
            context
                .getSharedPreferences("looks", Context.MODE_PRIVATE)
                .all
                .mapValues { it.value.toString() }
                .toSortedMap()
        // Through the decoder, as load reads it: a layout it would set aside isn't written into a backup as if it were
        // this build's.
        val stored =
            prefs.all.let {
                requireNotNull(
                    decodeLayout(it["items"] ?: "[]", it["version"], it["sub"], it["pages"], it["defaultPage"]).value,
                ) {
                    "Unreadable layout"
                }
            }
        val sub = stored.sub ?: if (looks["subgrid"] == "on") 2 else 1
        // Each widget notes its provider, so a restore can offer it again once its ID is gone (an import or reset freed
        // it).
        val awm = android.appwidget.AppWidgetManager.getInstance(context)
        val um = context.getSystemService(android.os.UserManager::class.java)
        fun annotateWidget(i: Item): Item {
            val annotated =
                (if (i.isWidget) awm.getAppWidgetInfo(i.widgetId) else null)?.let { w ->
                    i.copy(
                        pkg = w.provider.packageName,
                        cls = w.provider.className,
                        user = um.getSerialNumberForUser(w.profile),
                    )
                } ?: i
            return if (annotated.isWidget && annotated.children.isNotEmpty())
                annotated.copy(children = annotated.children.map(::annotateWidget))
            else annotated
        }
        val items = stored.items.map(::annotateWidget)
        // A backup keeps the launch counts where they always were, in data, and notes each Now widget card's provider
        // so a restore onto another phone can tell its own widget IDs from foreign ones.
        val data =
            (data.all
                    .filterKeys { it !in PASSING_STATE && it !in LEGACY_CARD_DATA_KEYS }
                    .mapValues { (k, v) ->
                        val raw = v.toString()
                        if (k == "nowCustom")
                            // fallback: cards that don't parse go into the backup as stored
                            runCatching { itemsToJson(itemsFromJson(raw).map(::annotateWidget)) }.getOrDefault(raw)
                        else raw
                    } +
                    listOfNotNull(
                        usage.getString("launches", null)?.let { "launches" to it },
                        usage.getString(RECENT_LAUNCHES, null)?.let { RECENT_LAUNCHES to it },
                        unsuggested()
                            .takeIf { it.isNotEmpty() }
                            ?.let { "unsuggested" to JSONArray(it.sorted()).toString() },
                    ))
                .toSortedMap()
        val doc =
            readableBackup(
                    looks,
                    items,
                    sub,
                    data,
                    apps.map { Triple(it.title, it.pkg, it.cls) to it.serial },
                    stored.pages,
                    stored.defaultPage,
                    context::getString,
                )
                .also { d -> customIconFilesPayload()?.let { d.put("customIconFiles", it) } }
        return doc.toString(2)
    }

    private fun customIconFilesPayload(): JSONObject? {
        val out = JSONObject()
        var total = 0
        for (dir in BACKUP_ICON_DIRS) {
            val files = File(context.filesDir, dir).listFiles() ?: continue
            for (f in files.sortedBy { it.name }) {
                if (!f.isFile) continue
                val name = f.name
                if (name.isEmpty() || name == "." || name == ".." || '/' in name || '\\' in name) continue
                val len = f.length()
                if (len <= 0 || len > MAX_BACKUP_ICON_BYTES || total + len > MAX_BACKUP_ICON_TOTAL) continue
                // fallback: skip unreadable local icon file rather than failing the whole backup export
                val bytes = runCatching { Files.readAllBytes(f.toPath()) }.getOrNull() ?: continue
                if (bytes.size > MAX_BACKUP_ICON_BYTES || total + bytes.size > MAX_BACKUP_ICON_TOTAL) continue
                total += bytes.size
                out.put("$dir/$name", java.util.Base64.getEncoder().encodeToString(bytes))
            }
        }
        return out.takeIf { it.length() > 0 }
    }

    private fun restoreCustomIconFiles(
        json: String,
        files: Map<String, Map<String, String>>,
    ): Map<String, Map<String, String>> {
        // fallback: unreadable JSON means no embedded icon files to restore; caller already parsed the backup
        val root = runCatching { JSONObject(json.removePrefix("\uFEFF")) }.getOrNull() ?: return files
        val embedded = root.optJSONObject("customIconFiles") ?: return files
        val replacements = HashMap<String, String>()
        var total = 0
        for (key in embedded.keyList()) {
            if (embedded.isNull(key)) continue
            val rel = key.trim().split('/')
            if (rel.size != 2) continue
            val dir = rel[0]
            val name = rel[1]
            if (dir !in BACKUP_ICON_DIRS) continue
            if (name.isEmpty() || name == "." || name == ".." || '/' in name || '\\' in name) continue
            val raw = embedded.optString(key, "")
            if (raw.isEmpty()) continue
            // fallback: skip invalid base64 icon entry rather than aborting the backup restore
            val bytes = runCatching { java.util.Base64.getDecoder().decode(raw) }.getOrNull() ?: continue
            if (bytes.isEmpty() || bytes.size > MAX_BACKUP_ICON_BYTES || total + bytes.size > MAX_BACKUP_ICON_TOTAL)
                continue
            total += bytes.size
            val dirFile = File(context.filesDir, dir).apply { mkdirs() }
            val out = File(dirFile, name)
            // fallback: skip a single unwritable icon file; the item falls back to its default app icon
            val ok = runCatching {
                val tmp = File(dirFile, ".$name.tmp")
                Files.write(tmp.toPath(), bytes)
                if (out.exists() && !out.delete()) {
                    tmp.delete()
                    return@runCatching false
                }
                if (!tmp.renameTo(out)) {
                    tmp.delete()
                    return@runCatching false
                }
                true
            }
                .getOrDefault(false)
            if (ok) replacements["$dir/$name"] = android.net.Uri.fromFile(out).toString()
        }
        if (replacements.isEmpty()) return files
        return rewriteIconFiles(files, replacements)
    }

    private fun sanitizeRestoredFiles(
        files: Map<String, Map<String, String>>,
        rejected: MutableList<String>,
    ): Map<String, Map<String, String>> {
        val looks = files["looks"] ?: return files
        val pack = looks["iconPack"] ?: return files
        if (pack.isEmpty()) return files
        // fallback: if querying installed packs fails, treat pack as uninstalled and reset to default
        val installed = runCatching {
            dev.vulcanlauncher.icons.iconPacks(context).map { it.first }
        }
            .getOrDefault(emptyList())
        if (pack in installed) return files
        rejected += "iconPack=$pack"
        return files + ("looks" to (looks + ("iconPack" to "")))
    }

    /**
     * What a restore did: whether it [replacedLayout], the "key=value" settings it [rejected], and the home items it
     * [dropped] (couldn't read) or [repaired] (held to the grid), as "item 3" or "item 3 child 1".
     */
    class RestoreResult(
        val replacedLayout: Boolean,
        val rejected: List<String>,
        val dropped: List<String> = emptyList(),
        val repaired: List<String> = emptyList(),
    )

    /**
     * Replaces the configuration from a backup, or merges the settings from an older Designer style file, in one edit
     * ([restore]) after the automatic backup of what it replaces. [cls] finds the main activity for apps written
     * without one. Throws on an unrecognised file, and when either can't be saved, leaving the setup as it was.
     */
    fun import(json: String, cls: (pkg: String, user: Long) -> String? = { _, _ -> null }): RestoreResult {
        // Read the whole file before writing anything, so a bad one leaves the current setup untouched.
        val backup = decodeBackup(json, cls)
        val (rawFiles, rawRejected) =
            backup.value
                ?: throw IllegalArgumentException(
                    backup.dropped.firstOrNull() ?: context.getString(notBackupReason(json)),
                )
        val rejected = rawRejected.toMutableList()
        val files = restoreCustomIconFiles(json, sanitizeRestoredFiles(rawFiles, rejected))
        val replacedLayout = "layout" in files
        return try {
            // What's about to be replaced stays restorable from Settings: nothing is replaced if it can't be saved.
            // shortcut: a backup that can't take its slot after the restore is committed (a failed rename) only logs.
            val keepPaused = pausedWidgetPredicate()
            replace(backupRequired = replacedLayout) {
                    restore(
                        files,
                        layoutReadable,
                        ::widgetProvider,
                        ::canAddWidget,
                        ::widgetProviderUser,
                        keepPaused,
                        ::resolveSpotUser,
                    )
                    RestoreResult(replacedLayout, rejected, backup.dropped, backup.repaired)
                }
                .also { (_, e) ->
                    if (replacedLayout && e != null) android.util.Log.w("Vulcan", "restore: not backed up", e)
                }
                .first
        } catch (e: NotSavedException) {
            throw IllegalStateException(context.getString(S.s.restore_not_saved), e)
        }
    }

    /** The provider ("pkg/cls") of widget [id] on this install, or null when it has none. */
    fun widgetProvider(id: Int): String? =
        android.appwidget.AppWidgetManager.getInstance(context).getAppWidgetInfo(id)?.provider?.let {
            "${it.packageName}/${it.className}"
        }

    /** The profile serial of widget [id] on this install, or null when it has none (#138). */
    fun widgetProviderUser(id: Int): Long? {
        val info = android.appwidget.AppWidgetManager.getInstance(context).getAppWidgetInfo(id) ?: return null
        return context.getSystemService(android.os.UserManager::class.java).getSerialNumberForUser(info.profile)
    }

    private fun profileKind(user: android.os.UserHandle): Profile {
        val la = context.getSystemService(android.content.pm.LauncherApps::class.java)
        val typedApi = android.os.Build.VERSION.SDK_INT >= 35
        val type =
            if (android.os.Build.VERSION.SDK_INT >= 35)
                // fallback: an unreadable profile type on Android 15+ counts as UNKNOWN so Private Space can't leak
                runCatching { la.getLauncherUserInfo(user)?.userType }.getOrNull()
            else null
        return profileOf(user == android.os.Process.myUserHandle(), type, user.hashCode(), typedApi = typedApi)
    }

    /**
     * Predicate returning true for widget IDs still owned by Vulcan's host while any profile is paused or locked
     * (#137), so restore/recovery does not wipe work or Private Space widgets whose provider info is temporarily null.
     */
    private fun pausedWidgetPredicate(): (Int) -> Boolean {
        val um = context.getSystemService(android.os.UserManager::class.java)
        val la = context.getSystemService(android.content.pm.LauncherApps::class.java)
        // fallback: if profiles can't be queried, assume none are paused so foreign IDs aren't kept
        val anyInactive = runCatching {
            la.profiles.any { spaceState(um.isQuietModeEnabled(it), um.isUserUnlocked(it)) != SpaceState.ON }
        }
            .getOrDefault(false)
        if (!anyInactive) return { false }
        val host =
            android.appwidget.AppWidgetHost(
                context.applicationContext ?: context,
                dev.vulcanlauncher.MainActivity.HOST_ID,
            )
        // fallback: if host IDs can't be queried, don't keep unverified IDs
        val owned = runCatching { host.appWidgetIds.toSet() }.getOrDefault(emptySet())
        return { id -> id > 0 && id in owned }
    }

    /**
     * Maps a restored widget spot's saved profile serial to a local profile serial (#148). Keeps serial 0 (personal)
     * and any serial present on this device; for a non-personal serial absent here, remaps to the unique local work
     * profile that has the provider installed.
     */
    private fun resolveSpotUser(slot: Item): Long {
        if (slot.user <= 0L) return 0L
        val um = context.getSystemService(android.os.UserManager::class.java)
        if (um.getUserForSerialNumber(slot.user) != null) return slot.user
        val la = context.getSystemService(android.content.pm.LauncherApps::class.java)
        val awm = android.appwidget.AppWidgetManager.getInstance(context)
        val c = android.content.ComponentName(slot.pkg, slot.cls)
        // fallback: if profiles can't be listed, keep the saved serial (canAddWidget will drop it)
        val profiles = runCatching { la.profiles }.getOrDefault(emptyList())
        val workMatches = profiles.filter { u ->
            profileKind(u) == Profile.WORK &&
                // fallback: a profile whose providers can't be queried doesn't match
                runCatching { awm.getInstalledProvidersForProfile(u) }.getOrNull().orEmpty().any { it.provider == c }
        }
        return if (workMatches.size == 1) um.getSerialNumberForUser(workMatches[0]) else slot.user
    }

    /** Whether widget spot [slot]'s provider is installed for its profile, so it can be added again. */
    fun canAddWidget(slot: Item): Boolean {
        val user =
            context.getSystemService(android.os.UserManager::class.java).getUserForSerialNumber(slot.user)
                ?: return false
        val kind = profileKind(user)
        if (kind == Profile.PRIVATE || kind == Profile.UNKNOWN) return false
        val c = android.content.ComponentName(slot.pkg, slot.cls)
        // fallback: a profile Vulcan can't read (locked) has no provider to offer; its spot goes
        // fallback: non-JSON strings need no URI rewriting and are returned unchanged
        return runCatching {
            android.appwidget.AppWidgetManager.getInstance(context).getInstalledProvidersForProfile(user)
        }
            .getOrNull()
            .orEmpty()
            .any { it.provider == c }
    }

    /**
     * Clears everything in one edit, after saving what was there as an automatic backup. The reset was asked for, so it
     * goes on without one: why is returned (null: backed up). Files beside the preferences and the SAF backup-folder
     * grant are released only once the multi-file commit succeeds (#141).
     */
    fun reset(): Throwable? {
        val (oldFolder, backupError) =
            replace(backupRequired = false) {
                val old = current("data").getString(BACKUP_FOLDER, null)
                clearKeeping(FILES + "usage", KEPT_ON_RESET)
                data.putBoolean(USER_RESET, true)
                old
            }
        oldFolder?.let { old ->
            // fallback: a folder whose SAF grant Android already dropped has nothing left to release
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    android.net.Uri.parse(old),
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        File(context.filesDir, "vulcan-cards.json").delete()
        return backupError
    }

    companion object {
        val FILES = listOf("layout", "looks", "data")
        /** Monotonic counter bumped whenever stored layout changes, so home knows if another activity wrote it. */
        val layoutRevision = java.util.concurrent.atomic.AtomicLong(0L)
        /**
         * Monotonic counter bumped whenever `looks` settings change, so caches skip cloning `SharedPreferences.all`.
         */
        val looksRevision = java.util.concurrent.atomic.AtomicLong(0L)
        /** Monotonic counter bumped whenever `data` changes, so caches skip cloning `SharedPreferences.all`. */
        val dataRevision = java.util.concurrent.atomic.AtomicLong(0L)
        /** Held while the backups are written into the backup folder, outside [SAVED_LOCK]. */
        private val FOLDER_LOCK = Any()
    }
}

/** "Don't suggest" as a backup has it (a JSON list of app keys), or null when it isn't one. */
private fun unsuggestedSet(raw: Any?): Set<String>? =
    // fallback: a list that doesn't parse is left out, as a value home can't read
    (raw as? String)
        ?.let { runCatching { JSONArray(it) }.getOrNull() }
        ?.let { a ->
            (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotEmpty) }.toSet()
        }

/**
 * Empties preference files [names], keeping what [keep] names (file to keys) as it is stored now. Removes each dropped
 * key explicitly rather than calling `clear()`, so `OnSharedPreferenceChangeListener` receives per-key notices on
 * Android 8–10 (API 26–29) as well as Android 11+.
 */
fun SavedEdit.clearKeeping(names: List<String>, keep: Map<String, Set<String>>) = names.forEach { n ->
    val kept = keep[n].orEmpty()
    val e = file(n)
    current(n).all.keys.forEach { k -> if (k !in kept) e.remove(k) }
}

/**
 * Puts backup [files] (see [decodeBackup]) in place of what is stored, in this one edit. With a layout every file is
 * replaced, but for [KEPT_ON_RESTORE]; without (a style file) its settings are merged, and its page count and default
 * page go onto the stored layout when that is [layoutReadable]. Launch counts go to `usage`. Widget IDs belong to the
 * install that made them: the layout's that [provider] ("pkg/cls" of an ID here) doesn't know become spots where
 * [canAdd] takes them ([restoredWidgets]), such a Now card goes, and so does a search-bar widget an item now holds.
 * Restored shortcuts are marked to be pinned again ([REPIN_SHORTCUTS]).
 */
fun SavedEdit.restore(
    files: Map<String, Map<String, String>>,
    layoutReadable: Boolean,
    provider: (Int) -> String?,
    canAdd: (Item) -> Boolean,
    providerUser: (Int) -> Long? = { null },
    keepPaused: (Int) -> Boolean = { false },
    remapSpotUser: (Item) -> Long = { it.user },
) {
    val whole = "layout" in files
    if (whole) clearKeeping(Store.FILES + "usage", KEPT_ON_RESTORE)
    var homeIds = emptySet<Int>()
    files["layout"]?.let { l ->
        val items =
            restoredWidgets(
                itemsFromJson(l.getValue("items")),
                provider,
                canAdd,
                providerUser,
                keepPaused,
                remapSpotUser,
            )
        homeIds = items.flatMap { it.widgetIds }.toSet()
        file("layout").apply {
            l.forEach { (k, v) -> putString(k, v) }
            putString("items", itemsToJson(items))
        }
    }
    // Validate the kept search-bar widget ID before restoring NOW_CUSTOM so Now and SearchBar never share an ID (#134).
    val rawSearchId = if (whole) current("data").all["searchWidgetId"] as? Int ?: -1 else -1
    val keepSearchId =
        rawSearchId > 0 && (provider(rawSearchId) != null || keepPaused(rawSearchId)) && rawSearchId !in homeIds
    val searchId = if (keepSearchId) rawSearchId else -1
    files["looks"]?.forEach { (k, v) ->
        if (!restoredKey("looks", k)) return@forEach
        if (!whole && k in PAGE_KEYS && layoutReadable) {
            file("layout").putString(k, v).putString("version", LAYOUT_VERSION.toString())
            looks.remove(k)
        } else looks.putString(k, v)
    }
    val seenNowIds = HashSet<Int>()
    files["data"]?.forEach { (k, v) ->
        if (!restoredKey("data", k)) return@forEach
        when (k) {
            "launches",
            RECENT_LAUNCHES -> usage.putString(k, v)
            "unsuggested" -> unsuggestedSet(v)?.let { usage.putStringSet(k, it) }
            NOW_CUSTOM ->
                data.putString(
                    k,
                    // fallback: cards that don't parse are kept as they are; home reads them as none
                    runCatching {
                            itemsToJson(
                                itemsFromJson(v).mapNotNull { c ->
                                    if (!c.isWidget) return@mapNotNull c
                                    if (c.widgetId in homeIds || c.widgetId == searchId || !seenNowIds.add(c.widgetId))
                                        return@mapNotNull null
                                    val actual = provider(c.widgetId)
                                    if (actual == null) {
                                        if (keepPaused(c.widgetId)) c else null
                                    } else {
                                        val matches =
                                            if (c.pkg.isEmpty()) true
                                            else {
                                                val actualUser = providerUser(c.widgetId)
                                                actual == "${c.pkg}/${c.cls}" &&
                                                    (actualUser == null || actualUser == c.user)
                                            }
                                        if (matches) c.copy(pkg = "", cls = "", user = 0) else null
                                    }
                                },
                            )
                        }
                        .getOrDefault(v),
                )
            else -> data.putData(k, dataValue(k, if (k == "custom") validCustoms(v) else v))
        }
    }
    if (whole) {
        data.putBoolean(REPIN_SHORTCUTS, true)
        if (rawSearchId > 0 && !keepSearchId) data.remove("searchWidgetId")
    }
}

/** A commit of saved state that failed ([SavedEdit.commit]); what it had committed before is put back. */
class NotSavedException(file: String) : IllegalStateException("$file not saved")

// ---- Readable backup (format 2): meant to be read and written by people and AI assistants ----

/** [this] without the fields left at their defaults. */
fun Item.toReadable(): JSONObject {
    val o = toJson().apply { remove("children") }
    val d = Item(page, x, y).toJson()
    for (k in d.keyList()) if (k != "children" && o.opt(k) == d.opt(k) && k !in listOf("page", "x", "y")) o.remove(k)
    if (children.isNotEmpty()) o.put("children", JSONArray(children.map { it.toReadable() }))
    return o
}

/**
 * Whether setting [this] can take [v]: one of its values, any #RRGGBB / #AARRGGBB colour, a custom icon shape, a night
 * schedule time ("22:30"), a custom search engine's address, or a page/app/shortcut/intent/url action.
 */
fun Choice.accepts(v: String) =
    v in values ||
        (key == "shape" && customCorners(v) != null) ||
        (isSchedule && scheduleMinutes(v) != null) ||
        (key == "searchEngine" && searchTemplate(v) != null) ||
        (COLOR_VALUES[0] in values && Regex("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})").matches(v)) ||
        (key == "popupItems" && popupItemsValid(v)) ||
        (action &&
            (Regex("page:[0-8]").matches(v) ||
                Regex("app:[^/]+/[^/]+/\\d+").matches(v) ||
                shortcutAction(v) != null ||
                legacyIntentCode(v) ||
                urlAction(v) != null ||
                intentUriAction(v, "dev.vulcanlauncher") != null))

val BACKUP_HOW_TO =
    listOf(
        "A Vulcan setup. Edit it by hand or with an AI assistant, then load it on the phone: long-press the home screen, Settings, Backup & restore, Restore from a file.",
        "settings: one value per key. reference.settings lists every key, what it does, its default and the values it takes. A colour setting also takes any #RRGGBB or #AARRGGBB. A value that isn't allowed is skipped and the setting keeps its default.",
        "home.pages: how many home pages there are (1 to 9); home.defaultPage: the one the Home button goes to, 0 for the first. settings repeats both for older versions of Vulcan; home's win.",
        "home.items: everything on the home pages and the dock. page 0 is the first home page; the dock is page -1 (a second dock page is -2). x and y count cells from the top left; w and h are the size in cells (default 1). The grid is settings.cols by settings.rows; the dock is one row of settings.dockCols. When home.sub is 2, home positions and sizes count half cells. Don't overlap items; one that falls off the grid moves to the first free cell.",
        "An app: {\"page\":0,\"x\":1,\"y\":3,\"pkg\":\"<package>\"} with pkg from reference.installedApps. cls picks one of its activities: leave it out for the main one, but give it when installedApps lists the package more than once (Google has search and voice search). Optional: label (replaces the name), swipe and swipeDown (action codes run when the icon is swiped up or down), nightIcon (the icon shown in night mode), user (a work profile number from installedApps).",
        "A folder: {\"page\":0,\"x\":0,\"y\":0,\"folder\":true,\"label\":\"Social\",\"children\":[apps, each with page, x and y set to 0]}. An action icon: {\"page\":0,\"x\":2,\"y\":0,\"action\":\"<action code>\",\"label\":\"Lock\"}.",
        "Action codes (gestures, swipe, action icons): see reference.actions, plus page:N (jump to page N, 0-based), app:<pkg>/<cls>/<user> (open an app), url:https://... (open a website in your browser) and uri:intent://... (open a custom Intent URI, for an app with no launcher icon).",
        "icon (on apps, folders, action icons and in data.custom): empty for the app's own icon, \"pack:<icon pack package>:<drawable name>\" for an installed icon pack, or \"uri:<uri>\" for a photo (\"uriraw:<uri>\" draws it without the icon shape).",
        "data.hidden: app keys (<pkg>/<cls>/<user>) left out of the drawer. data.groups: drawer tabs and folders, [{\"name\":\"Social\",\"type\":\"tab\" or \"folder\",\"apps\":[app keys],\"color\":\"#RRGGBB\" (optional, a tab's own colour),\"icon\":\"<symbol name>\" (optional, a tab's own vector symbol from TAB_ICONS),\"order\":[a tab's app keys and \"folder:<name>\" keys, as arranged by hand] (optional),\"keepInDrawer\":false (optional, show a folder's apps only inside the folder, not in the drawer list too),\"tab\":\"Games\" (optional, for a folder: which drawer tab holds it)}]. data.custom: an app's name and icon everywhere it has no home-screen override, {\"<app key>\":{\"label\":\"Mail\",\"icon\":\"\"}}. data.launches: launch counts, for sorting by most used. data.drawerOrder: app keys, and \"folder:<name>\" for the drawer's folders, in the order arranged by hand (the manual sort; a tab keeps its own in its order). data.drawerShortcuts: shortcuts kept in the app drawer rather than on home, as items without page, x and y: {\"shortcutId\":\"<id>\",\"pkg\":\"<package>\"} for a pinned shortcut, or {\"action\":\"url:https://...\"} for a website. data.favourites: app keys pinned above the drawer's tabs, in order. data.allTabName, data.allTabColor and data.allTabIcon: the All apps tab's own name, \"#RRGGBB\" colour and optional symbol name. data.recentTab: whether the drawer shows its Recent tab, the apps opened here most recently first; data.recentTabLimit: how many apps it shows; data.recentLaunches: when each app was last opened here, in epoch milliseconds.",
        "Widgets can't be made from this file; add them on the phone.",
    )

const val BACKUP_FOLDER = "backupFolder"
const val BACKUP_FOLDER_NAME = "backupFolderName"
const val BACKUP_FOLDER_SAVED = "backupFolderSaved"
const val BACKUP_FOLDER_DIGEST = "backupFolderDigest"

/** data keys of the folder the automatic backups also go to: access this phone was given, so never in a backup. */
val BACKUP_FOLDER_KEYS = setOf(BACKUP_FOLDER, BACKUP_FOLDER_NAME, BACKUP_FOLDER_SAVED, BACKUP_FOLDER_DIGEST)

private class BackupCopySnapshot(
    val folder: String,
    val newestMtime: Long,
    val newestDigest: String,
    val copies: List<Pair<String, ByteArray>>,
)

internal fun shouldSkipBackupFolderCopy(
    savedMtime: Long,
    savedDigest: String?,
    newestMtime: Long,
    newestDigest: String,
): Boolean = savedMtime == newestMtime && savedDigest != null && savedDigest == newestDigest

private fun backupBytesDigest(bytes: ByteArray): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/**
 * The readable backup document. [apps]: (label, package, activity) to profile serial of each installed app. [text]
 * reads a string resource: setting titles and value names are in the phone's language.
 */
/** data key: set by [Store.reset] so blank-store recovery doesn't undo an intentional reset. */
const val USER_RESET = "userReset"

/**
 * When `layout` lost its saved `"items"` (for instance after Android discarded a truncated XML file) and it wasn't an
 * intentional [Store.reset] ([userReset]), returns the first readable backup's files so startup restores instead of
 * wiping home with defaults.
 */
fun blankStoreRecovery(
    hasItems: Boolean,
    userReset: Boolean,
    backups: List<String>,
): Map<String, Map<String, String>>? {
    if (hasItems || userReset) return null
    return backups.firstNotNullOfOrNull { raw ->
        if (raw.isBlank()) null else decodeBackup(raw) { _, _ -> null }.value?.first?.takeIf { "layout" in it }
    }
}

/** data keys that say where a welcome or a widget's setup stands: true of the moment, so they stay out of backups. */
val PASSING_STATE =
    setOf(
        "welcome",
        "welcomeStep",
        "welcomeImport",
        "welcomePicks",
        USER_RESET,
        dev.vulcanlauncher.home.HAND_OFF,
        // A widget's setup before 0.37.2 kept these; an install upgraded mid-setup may still hold them.
        "pendingWidget",
        "pendingSlot",
        "widgetToNow",
        "widgetTarget",
        "searchWidgetId",
        RESTORING_WIDGETS,
        SKIPPED_WIDGETS,
        REPIN_SHORTCUTS,
        dev.vulcanlauncher.L10n.PREF_LANGUAGE,
    ) + BACKUP_FOLDER_KEYS

/** Legacy v0.35 Vulcan Card keys ignored on export and restore now that Cards live in a separate app. */
private val LEGACY_CARD_DATA_KEYS = setOf("cards", "cardParams", "cardState")

const val SEARCH_CONFIG_KEY = "searchConfig"
const val SEARCH_NICKNAMES_KEY = "searchNicknames"
const val SEARCH_BOOKMARKS_KEY = "searchBookmarks"
const val SEARCH_NOTES_KEY = "searchNotes"
const val SEARCH_HISTORY_KEY = "searchHistory"

/** data keys whose stored string value is JSON (not plain user text like allTabName). */
private val JSON_DATA_KEYS =
    setOf(
        "hidden",
        "favourites",
        "groups",
        "custom",
        "launches",
        "unsuggested",
        "drawerOrder",
        DRAWER_SHORTCUTS,
        "nowCustom",
        RECENT_LAUNCHES,
        SEARCH_CONFIG_KEY,
        SEARCH_NICKNAMES_KEY,
        SEARCH_BOOKMARKS_KEY,
        SEARCH_NOTES_KEY,
        SEARCH_COMMANDS_KEY,
    )

/** data keys read with getBoolean, which throws on text: on every start, for a hand-edited "hideWorkTab": "on". */
val DATA_FLAGS =
    setOf(
        WELCOME,
        WELCOME_IMPORT,
        RESTORING_WIDGETS,
        REPIN_SHORTCUTS,
        ALL_HIDDEN,
        WORK_HIDDEN,
        RECENT_TAB,
        PRIVATE_AT_BOTTOM,
        "widgetToNow",
        USER_RESET,
    )

/** data key: 0-based default dock page returned to on Home press (#203). */
const val DEFAULT_DOCK_PAGE = "defaultDockPage"

/** data keys read with getInt, which throws on text too. */
val DATA_INTS = setOf(WORK_AT, ALL_AT, "searchWidgetId", DEFAULT_DOCK_PAGE, RECENT_TAB_LIMIT)

/**
 * Value [v] of data key [key], as stored or as a backup has it (always text), in the type its reader takes: a flag
 * ([DATA_FLAGS]) is a boolean, true only for true or "true"; an int ([DATA_INTS]) an int, null (the key goes) when it
 * isn't a number; anything else text. The one decoder for data's types, used on every start and by every restore.
 */
fun dataValue(key: String, v: Any?): Any? =
    when {
        v == null -> null
        key in DATA_FLAGS -> v == true || v == "true"
        key in DATA_INTS -> v as? Int ?: v.toString().toIntOrNull()
        else -> v as? String ?: v.toString()
    }

/** Stores [v], typed by [dataValue]; null removes [key]. */
fun android.content.SharedPreferences.Editor.putData(key: String, v: Any?) {
    when (v) {
        null -> remove(key)
        is Boolean -> putBoolean(key, v)
        is Int -> putInt(key, v)
        else -> putString(key, v.toString())
    }
}

/**
 * looks keys that belong to this phone: its last known location (sunset night mode, looked up again after a restore)
 * and whether Vulcan hid its status-bar clock (restored elsewhere, it would take out a clock the user hid). Never in a
 * backup.
 */
val DEVICE_KEYS = setOf("lat", "lon", "clockHiddenByUs")

/**
 * What a reset leaves as it was: whether Vulcan hid the status-bar clock, and the app language on Android 12 and older
 * (from 13 Android keeps it, outside Vulcan's files).
 */
val KEPT_ON_RESET = mapOf("looks" to setOf("clockHiddenByUs"), "data" to setOf(dev.vulcanlauncher.L10n.PREF_LANGUAGE))

/**
 * What a full restore leaves as it was: [KEPT_ON_RESET], the widget replacing the search bar, bound here, and the
 * folder the automatic backups also go to. Any prior [dev.vulcanlauncher.home.HAND_OFF] targeted the replaced layout
 * and is cleared along with other [PASSING_STATE].
 */
val KEPT_ON_RESTORE =
    mapOf(
        "looks" to setOf("clockHiddenByUs"),
        "data" to setOf(dev.vulcanlauncher.L10n.PREF_LANGUAGE, "searchWidgetId") + BACKUP_FOLDER_KEYS,
    )

/**
 * Whether a restore writes [key] of preference file [file]. Passing state (a widget mid-setup, a welcome step) belongs
 * to the phone that wrote it, and a hand-edited one could crash every start; [DEVICE_KEYS] belong to this phone.
 */
fun restoredKey(file: String, key: String) =
    !(file == "data" && (key in PASSING_STATE || key in LEGACY_CARD_DATA_KEYS)) &&
        !(file == "looks" && key in DEVICE_KEYS)

/**
 * data's values ([all]) stored as the wrong type, each as [dataValue] types it (null: removed). A flag kept as text (a
 * restore before 0.31) made getBoolean throw, any other key kept as a boolean (a restore before 0.35 of a hand-edited
 * "groups": false) made getString throw, on every start.
 */
fun dataTypeFixes(all: Map<String, Any?>): Map<String, Any?> =
    all.filter { (k, v) -> dataValue(k, v) != v }.mapValues { (k, v) -> dataValue(k, v) }

/**
 * Writes [text] to this file whole or not at all: into "<name>.tmp", synced to disk, then renamed over this file.
 * Throws when any step fails, leaving the file as it was and no temp file behind.
 */
fun File.writeAtomically(text: String) =
    File("$path.tmp").let { tmp ->
        tmp.writeSynced(text)
        tmp.moveTo(this)
    }

/** Writes [text] to this file and syncs it to disk; a failed write deletes it and throws. */
fun File.writeSynced(text: String) =
    try {
        java.io.FileOutputStream(this).use {
            it.write(text.toByteArray())
            it.fd.sync()
        }
    } catch (e: Exception) {
        delete()
        throw e
    }

/** Renames this file to [to], replacing it; a failure deletes this file and throws. */
fun File.moveTo(to: File) {
    if (!renameTo(to)) {
        delete()
        throw java.io.IOException("can't replace ${to.name}")
    }
}

/**
 * A backup's content ignoring launch counts (`data.launches`) and when each app was last opened
 * (`data.recentLaunches`), so daily app launches don't churn backup slots.
 */
// fallback: text that isn't JSON is its own identity
fun backupIdentity(text: String): String = runCatching {
    JSONObject(text)
        .apply {
            optJSONObject("data")?.apply {
                remove("launches")
                remove("recentLaunches")
            }
        }
        .toString()
}
    .getOrDefault(text)

/**
 * The automatic backups after saving [now] in front of [kept] (newest first): one already kept moves up, not into a
 * second slot.
 */
fun rotatedBackups(now: String, kept: List<String>, slots: Int) =
    (listOf(now) + kept).distinctBy(::backupIdentity).take(slots)

private val BACKUP_ICON_DIRS = listOf("custom-icons", "imported-icons", "shortcut-icons")
private const val MAX_BACKUP_ICON_BYTES = 256 * 1024
private const val MAX_BACKUP_ICON_TOTAL = 4 * 1024 * 1024

private fun rewriteIconUri(v: String, replacements: Map<String, String>): String {
    val prefix =
        when {
            v.startsWith("uriraw:") -> "uriraw:"
            v.startsWith("uri:") -> "uri:"
            else -> return v
        }
    val uri = v.substring(prefix.length)
    // fallback: malformed percent-encoding keeps the original URI string for suffix matching
    val decoded = runCatching { android.net.Uri.decode(uri) }.getOrDefault(uri)
    val match =
        replacements.entries.firstOrNull { (rel, _) ->
            uri.endsWith("/$rel") || decoded.endsWith("/$rel")
        } ?: return v
    return prefix + match.value
}

private fun rewriteJsonStrings(v: Any?, replacements: Map<String, String>) {
    when (v) {
        is JSONObject ->
            for (k in v.keyList()) {
                val x = v.opt(k)
                if (x is String) {
                    val next = rewriteIconUri(x, replacements)
                    if (next != x) v.put(k, next)
                } else rewriteJsonStrings(x, replacements)
            }
        is JSONArray ->
            for (i in 0 until v.length()) {
                val x = v.opt(i)
                if (x is String) {
                    val next = rewriteIconUri(x, replacements)
                    if (next != x) v.put(i, next)
                } else rewriteJsonStrings(x, replacements)
            }
    }
}

private fun rewriteIconText(text: String, replacements: Map<String, String>): String {
    if ("uri:" !in text && "uriraw:" !in text) return text
    val t = text.trim()
    // fallback: non-JSON strings need no URI rewriting and are returned unchanged
    return runCatching {
            when {
                t.startsWith("{") -> JSONObject(t).also { rewriteJsonStrings(it, replacements) }.toString()
                t.startsWith("[") -> JSONArray(t).also { rewriteJsonStrings(it, replacements) }.toString()
                else -> text
            }
        }
        .getOrDefault(text)
}

private fun rewriteIconFiles(
    files: Map<String, Map<String, String>>,
    replacements: Map<String, String>,
): Map<String, Map<String, String>> = files.mapValues { (name, entries) ->
    entries.mapValues { (k, v) ->
        when {
            name == "layout" && k == "items" -> rewriteIconText(v, replacements)
            name == "data" && (k == "custom" || k == NOW_CUSTOM || k == DRAWER_SHORTCUTS) ->
                rewriteIconText(v, replacements)
            else -> v
        }
    }
}

fun readableBackup(
    looks: Map<String, String>,
    items: List<Item>,
    sub: Int,
    data: Map<String, String>,
    apps: List<Pair<Triple<String, String, String>, Long>>,
    pages: Int = 1,
    defaultPage: Int = 0,
    text: (Int) -> String,
): JSONObject =
    JSONObject()
        .put("format", "vulcan-backup-2")
        .put("howTo", JSONArray(BACKUP_HOW_TO))
        // The page settings too: a build from before layout version 3 restores them from here.
        .put(
            "settings",
            JSONObject(
                LOOKS.associate { it.key to it.default } +
                    (looks - DEVICE_KEYS - PAGE_KEYS) +
                    mapOf("pages" to pages.toString(), "defaultPage" to defaultPage.toString()),
            ),
        )
        .put(
            "home",
            JSONObject()
                .put("sub", sub)
                .put("pages", pages)
                .put("defaultPage", defaultPage)
                .put("items", JSONArray(items.map { it.toReadable() })),
        )
        // Values the launcher keeps as JSON text (hidden apps, groups, custom edits) are written as JSON, not as
        // strings of it.
        .put(
            "data",
            JSONObject().apply {
                data.forEach { (k, v) ->
                    val parsed =
                        if (k !in JSON_DATA_KEYS) null
                        else
                            // fallback: a value that doesn't parse is written as the string it is
                            runCatching {
                                val t = v.trim()
                                when {
                                    t.startsWith("{") -> JSONObject(t)
                                    t.startsWith("[") -> JSONArray(t)
                                    else -> null
                                }
                            }
                                .getOrNull()
                    put(k, parsed ?: v)
                }
            },
        )
        .put(
            "reference",
            JSONObject()
                .put(
                    "settings",
                    JSONObject().apply {
                        for (c in LOOKS) put(
                            c.key,
                            JSONObject()
                                .put("group", c.group)
                                .put("title", text(c.title))
                                .put("default", c.default)
                                .put(
                                    "values",
                                    if (c.action) "an action code"
                                    // Three numbers, 343 combinations: said in words rather than listed.
                                    else if (c.key == "pageMargin")
                                        "left and right x top x bottom in dp, each 0 to 48 in steps of 8, such as 16x8x24"
                                    else if (c.key == "popupItems")
                                        "the long-press menu's optional actions, comma-separated: each of " +
                                            POPUP_ITEMS.joinToString(", ") +
                                            " followed by .home or .drawer, such as uninstall.home,hide.drawer; empty for none"
                                    else
                                        JSONObject().apply {
                                            c.values.forEachIndexed { i, v -> put(v, c.name(i, text)) }
                                        },
                                ),
                        )
                    },
                )
                .put(
                    "actions",
                    JSONObject().apply {
                        for (i in ACTIONS.indices) put(ACTIONS[i], text(ACTION_NAMES[i]))
                    },
                )
                .put(
                    "installedApps",
                    JSONArray(
                        apps.sortedWith(compareBy(labelOrder()) { it.first.first }).map { (a, user) ->
                            JSONObject().put("label", a.first).put("pkg", a.second).put("cls", a.third).apply {
                                if (user != 0L) put("user", user)
                            }
                        },
                    ),
                ),
        )

/** The preference files a backup restores to (file → key → value), and the "key=value" settings it leaves out. */
typealias BackupFiles = Pair<Map<String, Map<String, String>>, List<String>>

/**
 * Backup [text] as the preference files it restores to and the "key=value" settings it leaves out, whichever format it
 * is in (see [readableBackupFiles], [legacyBackupFiles]), the one decoder for backup files. Never throws: the value is
 * null for a file this build can't restore, with why in dropped (empty: not a Vulcan backup at all).
 */
fun decodeBackup(text: String, cls: (pkg: String, user: Long) -> String? = { _, _ -> null }): Decoded<BackupFiles> =
// fallback: why the file can't be restored is the result, in dropped
runCatching {
    // Not JSON at all (cut short, binary, an array): no reason, the parser's own text is no message to show
    // (notBackupReason says which).
    // fallback: (see above)
    val root = runCatching { JSONObject(text.removePrefix("\uFEFF")) }.getOrNull() ?: return Decoded(null)
    when (root.optString("format")) {
        "vulcan-backup-2" -> lostItems(root).let { Decoded(readableBackupFiles(root, cls), it.dropped, it.repaired) }
        "vulcan-backup-1" -> lostItems(root).let { Decoded(legacyBackupFiles(root), it.dropped, it.repaired) }
        else -> Decoded<BackupFiles>(null)
    }
}
    .getOrElse { Decoded(null, listOf(it.message ?: it.toString())) }

/** The home items backup [root] holds that decoding drops or repairs ([decodeItems]), for the restore to say. */
private fun lostItems(root: JSONObject): Decoded<Unit> = runCatching {
    val a =
        root.optJSONObject("home")?.optJSONArray("items") ?: JSONArray(root.getJSONObject("layout").getString("items"))
    decodeItems(a).let { Decoded(Unit, it.dropped, it.repaired) }
}
// fallback: a backup without home items (a style file) loses none
.getOrDefault(Decoded(Unit))

/** Why [decodeBackup] refused [text] without a reason of its own, as a string resource (#167). */
fun notBackupReason(text: String): Int {
    val t = text.removePrefix("\uFEFF").trim()
    return when {
        t.isEmpty() -> S.s.backup_empty
        // A zip: Lawnchair's and Nova's backups are.
        t.startsWith("PK") -> S.s.backup_other_launcher
        // fallback: not JSON is not a newer backup
        runCatching { JSONObject(t).optString("format") }
            .getOrNull()
            ?.let { it.startsWith("vulcan-backup-") && it !in listOf("vulcan-backup-1", "vulcan-backup-2") } == true ->
            S.s.backup_newer
        else -> S.s.not_vulcan_backup
    }
}

/** The layout held in backup [text], whichever format it is in, or null when it holds none this build can read. */
fun backupLayout(text: String): StoredLayout? =
    decodeBackup(text).value?.first?.get("layout")?.let {
        decodeLayout(it["items"], it["version"], it["sub"], it["pages"], it["defaultPage"]).value
    }

/**
 * The `layout` preferences for [items], wellFormed and in subgrid factor [sub], with its page count and default page,
 * as this build writes them.
 */
fun layoutFile(items: List<Item>, sub: Int, pages: Int, defaultPage: Int) =
    mapOf(
        "items" to itemsToJson(items),
        "version" to LAYOUT_VERSION.toString(),
        "sub" to sub.toString(),
        "pages" to pages.toString(),
        "defaultPage" to defaultPage.toString(),
    )

/** The setting [key] is, the page settings included (they are stored with the layout, not in `looks`). */
fun choiceOf(key: String) = LOOKS_BY_KEY[key] ?: PAGE_CHOICES.firstOrNull { it.key == key }

/** Normalizes legacy setting values before [Choice.accepts] (e.g. pre-0.33 `folderNames` "on" → "bottom"). */
fun normalizeSettingValue(key: String, value: String): String =
    if (key == "folderNames" && value == "on") "bottom" else value

/**
 * The preference files a format 1 backup restores to, and the "key=value" settings left out: its settings are held to
 * what a format 2 one accepts, so a hand-edited "pages": "100000" can't crash home on every start.
 */
fun legacyBackupFiles(root: JSONObject): BackupFiles {
    val rejected = ArrayList<String>()
    // Without a layout it's settings to merge: only the files it has, or import() would clear the ones it lacks.
    val files =
        Store.FILES.filter { root.has("layout") || root.has(it) }
            .associateWith { name ->
                val o = root.optJSONObject(name) ?: JSONObject()
                val rawMap =
                    LinkedHashMap<String, String>()
                        .apply {
                            val ks = o.keys()
                            while (ks.hasNext()) {
                                val key = ks.next()
                                if (o.isNull(key)) continue
                                val raw =
                                    when (val v = o.get(key)) {
                                        true -> if (name == "looks") "on" else "true"
                                        false -> if (name == "looks") "off" else "false"
                                        else -> v.toString()
                                    }
                                put(key, if (name == "looks") normalizeSettingValue(key, raw) else raw)
                            }
                        }
                        .filter { (k, v) ->
                            (name != "looks" || choiceOf(k)?.accepts(v) != false).also { if (!it) rejected += "$k=$v" }
                        }
                if (name == "data") rawMap.filterKeys { it !in LEGACY_CARD_DATA_KEYS } else rawMap
            }
    // Its layout is read now, as load would read it, and stored as this build writes one; a newer or unreadable one is
    // refused.
    val looks = files["looks"].orEmpty()
    val layout =
        files["layout"]?.let { l ->
            // A backup from before version 2 is in the subgrid factor of the settings saved with it, and one from
            // before 3
            // has its page count and default page in them.
            val stored =
                requireNotNull(
                    decodeLayout(
                            l["items"],
                            l["version"],
                            l["sub"],
                            l["pages"] ?: looks["pages"],
                            l["defaultPage"] ?: looks["defaultPage"],
                        )
                        .value,
                ) {
                    "Unreadable layout"
                }
            layoutFile(
                stored.items,
                stored.sub ?: if (looks["subgrid"] == "on") 2 else 1,
                stored.pages,
                stored.defaultPage,
            )
        }
    // With a layout they went into it; without, they stay for Store.adoptPages to put on the current one.
    if (layout == null) return files to rejected
    return files + ("layout" to layout) + (if ("looks" in files) mapOf("looks" to looks - PAGE_KEYS) else emptyMap()) to
        rejected
}

/**
 * The preference files a readable backup restores to, and the "key=value" settings left out because the value isn't
 * allowed. A legacy Designer style file only supplies looks. [cls] fills in the main activity for apps written with
 * only a package.
 */
fun readableBackupFiles(root: JSONObject, cls: (pkg: String, user: Long) -> String?): BackupFiles {
    val rejected = ArrayList<String>()
    val looks = HashMap<String, String>()
    root.optJSONObject("settings")?.let { s ->
        for (k in s.keys()) {
            if (s.isNull(k)) continue
            val v =
                normalizeSettingValue(
                    k,
                    when (val raw = s.get(k)) {
                        true -> "on"
                        false -> "off"
                        else -> raw.toString()
                    },
                )
            if (choiceOf(k)?.accepts(v) != false) looks[k] = v else rejected += "$k=$v"
        }
    }
    if (!root.has("home") && !root.has("data")) {
        require(root.optJSONObject("settings") != null) { "Missing settings" }
        return mapOf("looks" to looks) to rejected
    }
    // Restoring replaces the layout: a home section that's missing, misspelt or the wrong shape must not read as an
    // empty one.
    val home =
        requireNotNull(root.optJSONObject("home")?.takeIf { it.optJSONArray("items") != null }) { "Missing home items" }
    fun fill(i: Item): Item =
        i.copy(
            cls = if (i.isApp && i.cls.isEmpty()) cls(i.pkg, i.user).orEmpty() else i.cls,
            children = i.children.map(::fill),
        )
    val items = decodeItems(home.getJSONArray("items")).value!!.map(::fill)
    // Subgrid factors are 1 and 2: any other (a hand edit) is the settings' own.
    val sub = home.optInt("sub").takeIf { it == 1 || it == 2 } ?: if (looks["subgrid"] == "on") 2 else 1
    val data =
        root.optJSONObject("data")?.let { d ->
            LinkedHashMap<String, String>().apply {
                val ks = d.keys()
                while (ks.hasNext()) {
                    val k = ks.next()
                    if (!d.isNull(k) && k !in LEGACY_CARD_DATA_KEYS) put(k, d.get(k).toString())
                }
            }
        } ?: emptyMap()
    // home's page settings win over settings' (a backup from before layout version 3 has only those), each read as the
    // layout decoder reads them: out of range is held to it, missing is one page, the first.
    fun page(k: String) = home.opt(k)?.takeIf { it != JSONObject.NULL }?.toString() ?: looks[k]
    val (pages, defaultPage) = pageSettings(page("pages"), page("defaultPage"))
    return mapOf(
        "layout" to layoutFile(items, sub, pages, defaultPage),
        // A phone's own file carries these markers; one written by hand doesn't, and without them the settings it left
        // out would be filled with the defaults of an install from before 0.16 (Looks.adoptDefaults).
        "looks" to
            (mapOf(
                "defaults" to "nova",
                "defaults032" to "on",
                "defaults0362" to "on",
                "defaults0362Dock" to "on",
            ) + looks - PAGE_KEYS),
        "data" to data,
    ) to rejected
}
