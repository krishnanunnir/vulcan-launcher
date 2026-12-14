package dev.vulcanlauncher.drawer

import dev.vulcanlauncher.home.scaleSpan
import dev.vulcanlauncher.model.DrawerStyle
import dev.vulcanlauncher.model.Looks
import dev.vulcanlauncher.model.landGridOf

// The one owner of the drawer's cells: how many fit, and how tall a row is in every style. The height is the list
// area's at rest (keyboard down, no search under way) split into rows, and neither the keyboard nor a search moves
// it. Two copies of this rule once disagreed (#151: the grid kept its rows while the keyboard was up, the paged style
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
 * the height so far; [area] the list area's height now, of which the keyboard has taken [keyboard]; [searching] says a
 * search is under way, which hides the tabs and the frequent row (or shows a search bar that is otherwise off), so the
 * area isn't the resting one. First seen mid-search, the height is a little off until the search ends.
 */
internal fun drawerRowHeight(
    known: Int,
    style: DrawerStyle,
    area: Int,
    keyboard: Int,
    searching: Boolean,
    rows: Int,
): Int =
    when {
        style == DrawerStyle.LIST -> 0
        area <= 0 || rows <= 0 -> known
        known > 0 && (searching || keyboard > 0) -> known
        else -> (area + keyboard) / rows
    }

/** Holds the row height of one drawer. Only [measure] changes it, so no other file can decide it. */
internal class DrawerCells(private val style: DrawerStyle, val rows: Int) {
    var rowHeight = 0
        private set

    /** The list area was measured: see [drawerRowHeight]. True when the row height changed. */
    fun measure(area: Int, keyboard: Int, searching: Boolean): Boolean {
        val was = rowHeight
        rowHeight = drawerRowHeight(was, style, area, keyboard, searching, rows)
        return rowHeight != was
    }
}
