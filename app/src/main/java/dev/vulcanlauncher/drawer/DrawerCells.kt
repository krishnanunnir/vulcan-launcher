package dev.vulcanlauncher.drawer

import dev.vulcanlauncher.home.scaleSpan
import dev.vulcanlauncher.model.DrawerStyle
import dev.vulcanlauncher.model.Looks
import dev.vulcanlauncher.model.landGridOf

// The one owner of the drawer's cells: how many fit, how tall a row is and how wide a column, in every style. The
// height is the list area's at rest (keyboard down, no search under way) split into rows, and neither the keyboard nor
// a search moves it; the width is the area's now, split evenly into columns. Two copies of this rule once disagreed
// (#151: the grid kept its rows while the keyboard was up, the paged style
// split whatever height was left, so its icons shrank and lost their labels); DrawerCellsTest fails the build if a
// second copy comes back.

/**
 * The drawer grid as (columns, rows) on a [w]×[h] screen: the portrait [cols]×[rows], scaled to the screen's shape, or
 * on a landscape screen its own [land] grid when one is set ("6x3", `drawerGridLand`).
 */
fun drawerGrid(cols: Int, rows: Int, land: String, w: Int, h: Int): Pair<Int, Int> =
    landGridOf(land)?.takeIf { w > h } ?: (scaleSpan(cols, minOf(w, h), w) to scaleSpan(rows, maxOf(w, h), h))

private fun drawerGrid(looks: Looks, dm: android.util.DisplayMetrics) =
    drawerGrid(
        looks.int("drawerCols"),
        looks.int("drawerRows"),
        looks.str("drawerGridLand"),
        dm.widthPixels,
        dm.heightPixels,
    )

/** Drawer grid columns for the screen's current orientation. */
fun drawerGridCols(looks: Looks, dm: android.util.DisplayMetrics): Int = drawerGrid(looks, dm).first

/** Drawer grid rows for the screen's current orientation. */
fun drawerGridRows(looks: Looks, dm: android.util.DisplayMetrics): Int = drawerGrid(looks, dm).second

/**
 * A drawer row's height (px): 0 while it isn't known, and in the list style, whose rows wrap their content. [known] is
 * the height so far; [area] the list area's height now, of which the keyboard has taken [keyboard] and persistent
 * chrome (the frequent row) [chrome]; [searching] says a search is under way, which hides the tabs and the frequent row
 * (or shows a search bar that is otherwise off), so the area isn't the resting one. First seen mid-search, the height
 * is a little off until the search ends. Both [keyboard] and [chrome] are added back before the split, so neither
 * shrinks the rows and the icons below their configured size (#151, #335); what doesn't fit scrolls.
 */
internal fun drawerRowHeight(
    known: Int,
    style: DrawerStyle,
    area: Int,
    keyboard: Int,
    searching: Boolean,
    rows: Int,
    chrome: Int = 0,
): Int =
    when {
        style == DrawerStyle.LIST -> 0
        area <= 0 || rows <= 0 -> known
        known > 0 && (searching || keyboard > 0) -> known
        else -> (area + keyboard + chrome) / rows
    }

/**
 * Columns across a list area [width] px wide with at least [side] px each side: (column width, start padding). The
 * columns take the whole width between the sides and what doesn't divide is split between the two, so the margins are
 * equal whatever width the area has now (#264: the grid kept the columns of an earlier, narrower width, all the slack
 * on one side).
 */
internal fun drawerColumns(width: Int, cols: Int, side: Int): Pair<Int, Int> {
    if (width <= 2 * side || cols <= 0) return 0 to side
    val column = (width - 2 * side) / cols
    return column to side + (width - 2 * side - column * cols) / 2
}

/**
 * Total height (px) for the compact app-results strip above rich results during search. Grid styles keep a single row
 * ([rowHeight]); [DrawerStyle.LIST] stacks [itemCount] rows separated by [verticalSpacing] so rows and `+N more` are
 * never clipped inside a fixed-height sliver.
 */
internal fun searchStripHeight(
    style: DrawerStyle,
    itemCount: Int,
    rowHeight: Int,
    verticalSpacing: Int,
    topPad: Int,
    bottomPad: Int,
): Int {
    val rowsH =
        if (style == DrawerStyle.LIST) {
            val n = itemCount.coerceAtLeast(1)
            n * rowHeight + (n - 1) * verticalSpacing
        } else rowHeight
    return rowsH + topPad + bottomPad
}

/**
 * Holds the cells of one drawer: its [rows], a row's height, a column's width and the side paddings that centre them.
 * Only [measure] changes them, so no other file can decide them.
 */
internal class DrawerCells(private val style: DrawerStyle, val rows: Int, private val cols: Int) {
    var rowHeight = 0
        private set

    var columnWidth = 0
        private set

    /** Side padding: the end's is the start's or a pixel more, and the columns fill exactly what's between. */
    var startPad = 0
        private set

    var endPad = 0
        private set

    /**
     * The list area was measured, [width] across with [side] px kept at each side, [area] high: see [drawerRowHeight]
     * and [drawerColumns]. [chrome] is the height persistent chrome (the frequent row) takes from the area, added back
     * so it never shrinks the rows (#335). True when the row height changed.
     */
    fun measure(width: Int, side: Int, area: Int, keyboard: Int, searching: Boolean, chrome: Int = 0): Boolean {
        val was = rowHeight
        rowHeight = drawerRowHeight(was, style, area, keyboard, searching, rows, chrome)
        if (width > 0) {
            val (column, start) = drawerColumns(width, cols, side)
            columnWidth = column
            startPad = start
            endPad = if (column > 0) width - start - column * cols else side
        }
        return rowHeight != was
    }
}
