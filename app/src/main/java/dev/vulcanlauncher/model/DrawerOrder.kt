package dev.vulcanlauncher.model

import java.util.Locale

// The one owner of the drawer's order: where its apps and folders go, and the letters its index jumps by. The drawer,
// its paged style, Arrange apps, the Folders page's preview and the import review all ask here instead of deciding for
// themselves. Two copies of this rule once disagreed (#144: "Sorted with apps" showed sorted in the preview and put the
// folders after the apps in the drawer); DrawerOrderTest fails the build if a second copy comes back.
// Search is the one deliberate exception: it ranks by match (searchOrderNormalized, Search.kt), the drawer's order
// breaking ties.

/** The drawer's sorts, stored in looks.drawerSort by [key]. [SORTS] lists the same keys for the settings, in order. */
enum class DrawerSort(val key: String) {
    AZ("az"),
    ZA("za"),
    INSTALLED("installed"),
    USED("used"),
    MANUAL("manual");

    /** The name orders: the only ones the index has letters for, since under any other they'd repeat out of order. */
    val byName
        get() = this == AZ || this == ZA

    companion object {
        private val byKey = entries.associateBy { it.key }

        /** A key no sort has (a hand-edited backup) reads as A–Z, the default. */
        fun of(key: String) = byKey[key] ?: AZ
    }
}

/** Where the drawer's folders go: before the apps, or each in its place among them by the drawer's sort. */
enum class FolderPlace {
    FIRST,
    WITH_APPS;

    companion object {
        /** From looks.foldersFirst, kept an on/off so earlier backups stay valid. */
        fun of(foldersFirst: Boolean) = if (foldersFirst) FIRST else WITH_APPS
    }
}

/** The drawer's two order settings, read together. */
data class DrawerOrdering(val sort: DrawerSort, val place: FolderPlace)

/** The only reader of looks.drawerSort and looks.foldersFirst; [setDrawerSort] and [setFolderPlace] write them. */
fun Looks.drawerOrdering() = DrawerOrdering(DrawerSort.of(str("drawerSort")), FolderPlace.of(on("foldersFirst")))

/** Saves [sort] as the drawer's sort. */
fun Looks.setDrawerSort(sort: DrawerSort) = set("drawerSort", sort.key)

/** Saves [place] as where the drawer's folders go. */
fun Looks.setFolderPlace(place: FolderPlace) = set("foldersFirst", if (place == FolderPlace.FIRST) "on" else "off")

private fun <T> sortComparator(
    sort: DrawerSort,
    keyOf: (T) -> SortKey,
    byLabel: Comparator<T>,
    zaLabel: Comparator<T>,
): Comparator<T> =
    when (sort) {
        DrawerSort.AZ -> byLabel
        DrawerSort.ZA -> zaLabel
        DrawerSort.INSTALLED -> compareByDescending<T> { keyOf(it).installed }.then(byLabel)
        DrawerSort.USED -> compareByDescending<T> { keyOf(it).launches }.then(byLabel)
        DrawerSort.MANUAL -> compareBy<T> { keyOf(it).rank }.then(byLabel)
    }

/** Z→A label order: the locale's own script first, with only the collation reversed. */
private fun zaLabelOrder(locale: Locale): Comparator<String> {
    val asc = labelOrder(locale)
    val own = ownScript(locale)
    return Comparator { x, y ->
        val fx = isForeignScript(x, own)
        val fy = isForeignScript(y, own)
        if (fx != fy) (if (fx) 1 else -1) else asc.compare(y, x)
    }
}

/**
 * The comparator of [sort]. Ties fall to the label in [locale]'s order, so the list never shuffles between two opens.
 * MANUAL: arranged entries by their [SortKey.rank], then the never arranged ones A–Z.
 */
fun drawerComparator(sort: DrawerSort, locale: Locale = Locale.getDefault()): Comparator<SortKey> =
    sortComparator(
        sort,
        { it },
        compareBy(labelOrder(locale)) { k: SortKey -> k.label },
        compareBy(zaLabelOrder(locale)) { k: SortKey -> k.label },
    )

/** A drawer folder's entry in data.drawerOrder, beside the app keys ("pkg/cls/user", never with ':'). */
fun folderOrderKey(name: String) = "folder:$name"

/** Whether [key] in data.drawerOrder is a folder's place ([folderOrderKey]) rather than an app's. */
fun isFolderKey(key: String) = key.startsWith("folder:")

/**
 * A drawer folder's sort facts, so it has a place under every sort: its [name]; from its [members], the newest install
 * and their launches added up (a folder is as new as its newest app and as used as its apps together); its [rank].
 */
fun folderSortKey(name: String, members: List<SortKey>, rank: Int = Int.MAX_VALUE) =
    SortKey(name, members.maxOfOrNull { it.installed } ?: 0L, members.sumOf { it.launches }, rank)

/**
 * Each key's place in drawer tab [tab]'s arranged order, for MANUAL. A tab group's is its own [Group.order] (its apps
 * list until it's arranged); the other tabs share data.drawerOrder ([order]). Both hold the folders' places
 * ([folderOrderKey]) beside the app keys. A key listed twice keeps its first place; a key nothing has any more is never
 * asked for.
 */
fun drawerRanks(groups: List<Group>, tab: String, order: List<String>): Map<String, Int> {
    val list =
        groups.firstOrNull { it.name == tab && it.type == GroupType.TAB }?.let { g -> g.order.ifEmpty { g.apps } }
            ?: order
    val ranks = HashMap<String, Int>()
    list.forEachIndexed { i, k -> ranks.putIfAbsent(k, i) }
    return ranks
}

private class Keyed<T>(
    val value: T,
    val key: SortKey,
    val foreign: Boolean,
    val collation: java.text.CollationKey,
)

private fun <T> sortByKey(items: List<Pair<T, SortKey>>, sort: DrawerSort, locale: Locale): List<T> {
    if (items.size <= 1) return items.map { it.first }
    val c = primaryCollator(locale)
    val own = ownScript(locale)
    val keyed =
        Array(items.size) { i ->
            val (v, k) = items[i]
            Keyed(v, k, isForeignScript(k.label, own), c.getCollationKey(k.label))
        }
    val byLabel =
        Comparator<Keyed<T>> { a, b ->
            if (a.foreign != b.foreign) (if (a.foreign) 1 else -1) else a.collation.compareTo(b.collation)
        }
    val zaLabel =
        Comparator<Keyed<T>> { a, b ->
            if (a.foreign != b.foreign) (if (a.foreign) 1 else -1) else b.collation.compareTo(a.collation)
        }
    java.util.Arrays.sort(keyed, sortComparator(sort, { it.key }, byLabel, zaLabel))
    return ArrayList<T>(keyed.size).apply { for (e in keyed) add(e.value) }
}

/**
 * The drawer's list: [apps] and [folders] with their sort facts, ordered by [o]. FIRST: the folders before the apps,
 * sorted by [o.sort] (and keeping their Folders-page order under [DrawerSort.MANUAL], #281). WITH_APPS: one sort over
 * both, and on a tie a folder before the app.
 */
fun <T> drawerList(
    apps: List<Pair<T, SortKey>>,
    folders: List<Pair<T, SortKey>>,
    o: DrawerOrdering,
    locale: Locale = Locale.getDefault(),
): List<T> {
    // Arrays.sort on objects (TimSort) is stable: folders go in ahead, so they stay ahead of an equal app.
    return when (o.place) {
        FolderPlace.FIRST -> {
            val out = ArrayList<T>(folders.size + apps.size)
            if (o.sort == DrawerSort.MANUAL) {
                for (f in folders) out.add(f.first)
            } else {
                out.addAll(sortByKey(folders, o.sort, locale))
            }
            out.addAll(sortByKey(apps, o.sort, locale))
            out
        }
        FolderPlace.WITH_APPS -> {
            val combined = ArrayList<Pair<T, SortKey>>(folders.size + apps.size)
            combined.addAll(folders)
            combined.addAll(apps)
            sortByKey(combined, o.sort, locale)
        }
    }
}

/**
 * [drawerList] with the drawer's own shortcuts (#243) among the apps: they have no app of their own, so they sort by
 * their name, their own launch count and their place arranged by hand, exactly as the apps beside them do, and a folder
 * shown first still comes before them.
 */
fun <T> drawerListWithShortcuts(
    apps: List<Pair<T, SortKey>>,
    shortcuts: List<Pair<T, SortKey>>,
    folders: List<Pair<T, SortKey>>,
    o: DrawerOrdering,
    locale: Locale = Locale.getDefault(),
): List<T> = drawerList(apps + shortcuts, folders, o, locale)

/** The index's mark for the folders shown before the apps: they have no letter in the name order. */
const val FOLDERS_SECTION = "▤"

/** One index entry: its [letter], and the position in the list where it starts. */
data class Section(val letter: String, val start: Int)

/**
 * The index of [list], a [drawerList] ordered by [o], built from the list itself in one pass so it can't disagree with
 * it. Only the name orders have letters; under FIRST the folders at the top are one [FOLDERS_SECTION]. A letter shows
 * once: a label the language sorts away from its letter's run (Czech "ch" after "h") stays in the section it's in.
 */
fun <T> drawerSections(
    list: List<T>,
    label: (T) -> String,
    folder: (T) -> Boolean,
    o: DrawerOrdering,
    locale: Locale = Locale.getDefault(),
): List<Section> {
    if (!o.sort.byName) return emptyList()
    val out = ArrayList<Section>()
    val seen = HashSet<String>()
    list.forEachIndexed { i, e ->
        val letter = if (folder(e) && o.place == FolderPlace.FIRST) FOLDERS_SECTION else indexLetter(label(e), locale)
        if (seen.add(letter)) out += Section(letter, i)
    }
    return out
}

/** The section that position [p] of the list is in; before the first, the first. */
fun sectionAt(sections: List<Section>, p: Int): Int {
    for (i in sections.lastIndex downTo 0) if (sections[i].start <= p) return i
    return 0
}

/**
 * An arranged [order] (data.drawerOrder or a tab's [Group.order]) after the folders changed to [groups]: a renamed
 * folder ([renamed], old to new name) keeps its place, and the places of folders that are gone (deleted, made a tab)
 * are dropped. App keys stay as they are.
 */
fun foldersInOrder(order: List<String>, groups: List<Group>, renamed: Pair<String, String>? = null): List<String> {
    if (order.isEmpty()) return order
    val folders = groups.filter { it.type == GroupType.FOLDER }.map { folderOrderKey(it.name) }.toSet()
    val from = renamed?.let { folderOrderKey(it.first) }
    val to = renamed?.let { folderOrderKey(it.second) }
    return order.map { if (it == from) to!! else it }.filter { !isFolderKey(it) || it in folders }.distinct()
}

/** [groups] with each tab's arranged order kept in step with the folders, as [foldersInOrder]. */
fun tabsInOrder(groups: List<Group>, renamed: Pair<String, String>? = null) = groups.map {
    if (it.order.isEmpty()) it else it.copy(order = foldersInOrder(it.order, groups, renamed))
}

/**
 * The [rows] × [cols] slice of [list] that shows where its folders sit: from the row before the first folder (the top
 * when there's none), so the preview shows a real stretch of the drawer, never a sample sorted on its own.
 */
fun <T> previewSlice(list: List<T>, folder: (T) -> Boolean, cols: Int, rows: Int): List<T> {
    val first = list.indexOfFirst(folder).coerceAtLeast(0)
    val start = (first / cols - 1).coerceAtLeast(0) * cols
    return list.drop(start).take(cols * rows)
}
