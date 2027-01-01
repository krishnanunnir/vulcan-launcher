package dev.vulcanlauncher.model

import dev.vulcanlauncher.home.firstFreeSpot
import dev.vulcanlauncher.home.movePage
import dev.vulcanlauncher.home.removePage
import dev.vulcanlauncher.home.settlePages

/** The most home pages there can be: the Pages setting's top value. */
const val MAX_PAGES = 9

/**
 * Home's layout: its items, page count and default page, stored together in one write ([Store.save]). Every edit is a
 * function from one of these to the next, and [MainActivity.editLayout] is the only place home stores one, so the three
 * can't disagree.
 */
data class PageLayout(val items: List<Item>, val pages: Int, val defaultPage: Int) {
    /** A default page left out of range (an older build, a hand edit, Pages lowered in Settings) is the last page. */
    private val default
        get() = defaultPage.coerceIn(0, maxOf(0, pages - 1))

    fun addPage() = copy(pages = (pages + 1).coerceAtMost(MAX_PAGES), defaultPage = default)

    /**
     * Removes page [i] and its items; the default page stays on its contents, or takes the page that moves into its
     * place.
     */
    fun removePageAt(i: Int): Pair<PageLayout, List<Item>> {
        if (pages <= 1 || i !in 0 until pages) return this to emptyList()
        val (kept, gone) = removePage(items, i)
        return PageLayout(kept, pages - 1, shifted(i, pages - 1)) to gone
    }

    /** The default page follows its contents, like every other page. */
    fun movePageTo(from: Int, to: Int) =
        PageLayout(
            movePage(items, from, to),
            pages,
            (0 until pages).toMutableList().apply { add(to, removeAt(from)) }.indexOf(default),
        )

    fun withDefault(i: Int) = copy(defaultPage = i.coerceIn(0, pages - 1))

    /** Pages set in Settings: items on pages that go are moved by [fitItems] when home is built again. */
    fun withPages(n: Int) =
        PageLayout(items, n.coerceIn(1, MAX_PAGES), defaultPage.coerceIn(0, n.coerceIn(1, MAX_PAGES) - 1))

    /** [settlePages] after a home drag, with the page it removed (-1 for none); the default page is never removed. */
    fun settleDrag(from: Int?): Pair<PageLayout, Int> {
        // Never the default page: the Home button would land somewhere else, unasked.
        val (kept, n, gone) = settlePages(items, pages, from?.takeIf { it != default })
        return PageLayout(kept, n, if (gone < 0) default.coerceAtMost(n - 1) else shifted(gone, n)) to gone
    }

    /**
     * Where a new [w]×[h] home item goes: the first free spot from [page] on, or the corner of a page added after the
     * last when they are all full. Null when it fits no page or there are [MAX_PAGES] already. The layout returned has
     * the page, not the item.
     */
    fun roomFor(w: Int, h: Int, cols: Int, rows: Int, page: Int = 0): Pair<PageLayout, Item>? {
        firstFreeSpot(items, pages, cols, rows, w, h, page)?.let {
            return this to it
        }
        if (pages >= MAX_PAGES || w > cols || h > rows) return null
        return addPage() to Item(pages, 0, 0, w, h)
    }

    /** [new] items placed one after another, each where [roomFor] puts it, and how many fitted. */
    fun withAll(new: List<Item>, cols: Int, rows: Int, page: Int = 0): Pair<PageLayout, Int> {
        var layout = this
        var placed = 0
        for (item in new) {
            val (roomy, spot) = layout.roomFor(item.w, item.h, cols, rows, page) ?: break
            layout = roomy.copy(items = roomy.items + item.copy(page = spot.page, x = spot.x, y = spot.y))
            placed++
        }
        return layout to placed
    }

    private fun shifted(removed: Int, n: Int) = (if (default > removed) default - 1 else default).coerceIn(0, n - 1)
}

/**
 * An imported layout ([items]) and the page count its backup gave, if any: never fewer pages than its items need, and
 * never this home's old empty pages.
 */
fun importedLayout(items: List<Item>, pages: Int?, defaultPage: Int): PageLayout {
    val needed = (items.filter { !isDock(it.page) }.maxOfOrNull { it.page } ?: 0) + 1
    val n = maxOf(needed, pages ?: 1).coerceAtMost(MAX_PAGES)
    return PageLayout(items, n, defaultPage.coerceIn(0, n - 1))
}

/**
 * [items] held to what the stored layout allows, as [decodeLayout] reads it: well-formed items with globally unique
 * widget IDs (#63, #65), a page count in range, a default page on one of them.
 */
fun PageLayout.checked(): PageLayout {
    val n = pages.coerceIn(1, MAX_PAGES)
    return PageLayout(dedupeWidgets(items.mapNotNull(::wellFormed)), n, defaultPage.coerceIn(0, n - 1))
}

/** [items] with every icon picked in Edit back to its default, folders' apps too, and how many there were. */
fun withoutCustomIcons(items: List<Item>): Pair<List<Item>, Int> {
    var n = 0
    fun reset(i: Item): Item {
        val own = if (i.isApp) "app:${i.pkg}/${i.cls}" else null
        val customIcon = i.icon.isNotEmpty() && i.icon != own
        val customNight = i.nightIcon.isNotEmpty() && i.nightIcon != own
        if (customIcon || customNight) n++
        val kids = i.children.map(::reset)
        return if (i.icon.isEmpty() && i.nightIcon.isEmpty() && kids == i.children) i
        else i.copy(icon = "", nightIcon = "", children = kids)
    }
    return items.map(::reset) to n
}

/**
 * Whether an [MainActivity.editLayout] stores its result: a user's edit always; an [automatic] one only over a layout
 * this build reads.
 */
fun savesNow(automatic: Boolean, readable: () -> Boolean) = !automatic || readable()

/** [this] split into consecutive lists of at most [size] items (avoiding stdlib `chunked` coroutine machinery). */
fun <T> List<T>.chunks(size: Int): List<List<T>> {
    require(size > 0)
    if (isEmpty()) return emptyList()
    val out = ArrayList<List<T>>((this.size + size - 1) / size)
    var i = 0
    while (i < this.size) {
        out += ArrayList(subList(i, minOf(i + size, this.size)))
        i += size
    }
    return out
}
