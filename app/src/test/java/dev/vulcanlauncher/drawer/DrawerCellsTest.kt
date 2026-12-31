package dev.vulcanlauncher.drawer

import dev.vulcanlauncher.model.DrawerStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The drawer's row height (DrawerCells.kt): the keyboard and a search don't move it, and only one place decides it. */
class DrawerCellsTest {
    private val grids = DrawerStyle.entries - DrawerStyle.LIST

    private fun height(known: Int, area: Int, keyboard: Int = 0, searching: Boolean = false, style: DrawerStyle) =
        drawerRowHeight(known, style, area, keyboard, searching, 6)

    @Test
    fun landscapeGrid() {
        // Automatic: the portrait 4 x 6 scaled to the screen's shape.
        assertEquals(4 to 6, drawerGrid(4, 6, "auto", 1080, 2400))
        assertEquals(9 to 3, drawerGrid(4, 6, "auto", 2400, 1080))
        // Its own landscape grid shows only in landscape; a value it can't read is automatic.
        assertEquals(6 to 3, drawerGrid(4, 6, "6x3", 2400, 1080))
        assertEquals(4 to 6, drawerGrid(4, 6, "6x3", 1080, 2400))
        assertEquals(9 to 3, drawerGrid(4, 6, "40x1", 2400, 1080))
    }

    @Test
    fun issue151_keyboardUpKeepsTheRow() {
        for (style in grids) {
            val rest = height(0, 1200, style = style)
            assertEquals(200, rest)
            // The keyboard takes 500 px of the list area: the rows aren't split again from what is left.
            assertEquals("$style", 200, height(rest, 700, keyboard = 500, style = style))
        }
    }

    @Test
    fun scrollingResultsKeepsTheRow() {
        for (style in grids) {
            // A query hides the tabs and the frequent row, so the area is taller; a scroll then puts the keyboard away.
            assertEquals("$style", 200, height(200, 880, keyboard = 500, searching = true, style = style))
            assertEquals("$style", 200, height(200, 1380, searching = true, style = style))
        }
    }

    @Test
    fun theBarThatIsOffKeepsTheRow() {
        // Search bar "off": it shows for a search, before the keyboard does, and takes its height from the list.
        assertEquals(200, height(200, 1128, searching = true, style = DrawerStyle.GRID))
    }

    @Test
    fun firstSeenWithTheKeyboardUp() {
        assertEquals(200, height(0, 700, keyboard = 500, style = DrawerStyle.PAGES))
    }

    @Test
    fun firstSeenWhileSearchingThenCleared() {
        // Opened straight into a search (the mic): the tabs are hidden, so the first height is a little off...
        val first = height(0, 1380, searching = true, style = DrawerStyle.GRID)
        assertEquals(230, first)
        // ...and it stays put while the search lasts, then becomes the resting one.
        assertEquals(230, height(first, 880, keyboard = 500, searching = true, style = DrawerStyle.GRID))
        assertEquals(200, height(first, 1200, style = DrawerStyle.GRID))
    }

    @Test
    fun noAreaKeepsWhatIsKnown() {
        assertEquals(0, height(0, 0, keyboard = 500, style = DrawerStyle.GRID))
        assertEquals(0, height(0, -24, style = DrawerStyle.GRID))
        assertEquals(200, height(200, 0, style = DrawerStyle.GRID))
        assertEquals(200, drawerRowHeight(200, DrawerStyle.GRID, 1200, 0, false, 0))
    }

    @Test
    fun restingChangeIsFollowed() {
        // At rest the frequent row appears: the same rows share what is left.
        assertEquals(180, height(200, 1080, style = DrawerStyle.GRID))
    }

    /** #335: the frequent row is persistent chrome; added back before the split, it never shrinks the rows. */
    @Test
    fun frequentRowChromeDoesNotShrinkTheRows() {
        for (style in grids) {
            // Without the frequent row: area 1200 over 6 rows = 200 px each.
            val rest = drawerRowHeight(0, style, 1200, 0, false, 6)
            assertEquals("$style rest", 200, rest)
            // The frequent row (apps + shortcut chips + divider) takes 240 px: the area drops to 960, but the 240 is
            // added back as chrome, so the rows stay at 200 px and the grid scrolls instead of shrinking icons.
            val withFrequent = drawerRowHeight(0, style, 960, 0, false, 6, chrome = 240)
            assertEquals("$style with frequent row", 200, withFrequent)
            // Once known, the row height stays put when the frequent row appears mid-session (e.g. after a launch
            // populates usage data): known=200, area drops, chrome added back, same result.
            val midSession = drawerRowHeight(200, style, 960, 0, false, 6, chrome = 240)
            assertEquals("$style mid-session", 200, midSession)
            // The keyboard and the frequent row together: both added back.
            val both = drawerRowHeight(0, style, 460, 500, false, 6, chrome = 240)
            assertEquals("$style keyboard+chrome", 200, both)
            // Zero chrome is the old behaviour: the area alone decides.
            assertEquals("$style no chrome", 160, drawerRowHeight(0, style, 960, 0, false, 6, chrome = 0))
        }
    }

    /** #335: DrawerCells.measure passes chrome through to the row height rule. */
    @Test
    fun measurePassesChromeThrough() {
        val cells = DrawerCells(DrawerStyle.GRID, 6, 5)
        // First measure without the frequent row.
        cells.measure(1080, 0, 1200, 0, false)
        assertEquals(200, cells.rowHeight)
        // The frequent row appears, taking 240 px: without chrome the rows would shrink to 160.
        cells.measure(1080, 0, 960, 0, false, chrome = 240)
        assertEquals(200, cells.rowHeight)
        // A fresh drawer opening with the frequent row already visible: chrome is there from the first measure.
        val fresh = DrawerCells(DrawerStyle.GRID, 6, 5)
        fresh.measure(1080, 0, 960, 0, false, chrome = 240)
        assertEquals(200, fresh.rowHeight)
    }

    @Test
    fun listRowsWrap() {
        assertEquals(0, height(0, 1200, style = DrawerStyle.LIST))
        assertEquals(0, height(0, 700, keyboard = 500, searching = true, style = DrawerStyle.LIST))
    }

    @Test
    fun measureSaysWhenItChanged() {
        val cells = DrawerCells(DrawerStyle.GRID, 6, 5)
        assertEquals(0, cells.rowHeight)
        assertTrue(cells.measure(1080, 0, 1200, 0, false))
        assertEquals(200, cells.rowHeight)
        assertFalse(cells.measure(1080, 0, 1200, 0, false))
        assertFalse(cells.measure(1080, 0, 700, 500, false))
        assertTrue(cells.measure(1080, 0, 1080, 0, false))
        assertEquals(180, cells.rowHeight)
    }

    /** A whole search, step by step as the drawer's list area sees it: the row moves on no step of it. */
    @Test
    fun aSearchSessionNeverMovesTheRow() {
        for (style in grids) {
            val cells = DrawerCells(style, 6, 5)
            cells.measure(1080, 0, 1200, 0, false) // opened
            val rest = cells.rowHeight
            val steps =
                listOf(
                    Triple(700, 500, false), // search focused, the keyboard up
                    Triple(880, 500, true), // a letter typed: tabs and frequent row gone
                    Triple(880, 500, true), // results scrolled: focus gone, the keyboard still on its way out
                    Triple(1380, 0, true), // the keyboard gone, the query still there
                    Triple(880, 500, true), // back in the field, another letter
                    Triple(700, 500, false), // the query cleared
                    Triple(1200, 0, false), // the keyboard put away
                )
            for ((area, keyboard, searching) in steps) {
                assertFalse("$style $area/$keyboard/$searching", cells.measure(1080, 0, area, keyboard, searching))
                assertEquals(rest, cells.rowHeight)
            }
        }
    }

    /** #280: whatever the area left after the drawer's chrome, the rows fit inside it, with nothing cut. */
    @Test
    fun issue280_rowsFitTheAreaLeft() {
        for (rows in 3..9) for (area in listOf(1200, 1855, 2109, 2530, 2531, 2537)) {
            for (style in grids) {
                val cells = DrawerCells(style, rows, 4)
                cells.measure(1440, 0, area, 0, false)
                assertTrue("$style $rows/$area", rows * cells.rowHeight in (area - rows + 1)..area)
            }
        }
    }

    @Test
    fun issue264_columnsFillTheWidthWithEqualMargins() {
        // Pixel 9a, 1080 px, 8 dp (17 px) sides, five columns: 209 px each, 17 and 18 px margins (not 17 and 63).
        assertEquals(209 to 17, drawerColumns(1080, 5, 17))
        for (width in listOf(1035, 1080, 1440, 2400)) for (cols in 1..9) for (side in listOf(0, 17, 31)) {
            val cells = DrawerCells(DrawerStyle.GRID, 6, cols)
            cells.measure(width, side, 1200, 0, false)
            assertEquals(width, cells.startPad + cols * cells.columnWidth + cells.endPad)
            assertTrue("$width/$cols/$side", cells.endPad - cells.startPad in 0..1)
            assertTrue(cells.startPad >= side)
        }
        // A new width is followed at once (#264: the grid kept the columns of its first, narrower measure).
        val cells = DrawerCells(DrawerStyle.GRID, 6, 5)
        cells.measure(1035, 17, 1200, 0, false)
        cells.measure(1080, 17, 1200, 0, false)
        assertEquals(209, cells.columnWidth)
        assertEquals(17, cells.startPad)
        assertEquals(18, cells.endPad)
        assertEquals(0 to 17, drawerColumns(30, 5, 17))
    }

    /**
     * Nothing in the drawer but DrawerCells.kt works out a row's height: no other height split into rows, no second
     * caller of the rule or of the measuring, and no second grid that splits its own height (CellLayout does). A second
     * copy of the rule is how #151 happened. [DrawerCells.rowHeight]'s private setter is the other half.
     */
    @Test
    fun noSecondCopyOfTheRowHeight() {
        val rules =
            listOf(
                Regex("""/\s*(?:\w+\.)?rows\b""") to 0,
                Regex("""\bdrawerRowHeight\(""") to 0,
                Regex("""\bcells\.measure\(""") to 1,
                Regex("""\bCellLayout\(""") to 1,
            )
        val sources =
            java.io
                .File("src/main/java/dev/vulcanlauncher/drawer")
                .walk()
                .filter { it.extension == "kt" && it.name != "DrawerCells.kt" }
                .toList()
        assertTrue(sources.any { it.name == "Drawer.kt" })
        for ((rule, allowed) in rules) {
            val found = sources.flatMap { f -> rule.findAll(f.readText()).map { "${f.name}: ${it.value}" } }
            assertEquals("$rule: $found", allowed, found.size)
        }
    }

    @Test
    fun drawerTabMetricsScaleForTabletsAndKeepTopMargin() {
        val phone = drawerTabMetrics(smallestWidthDp = 411, drawerLabelSp = 12f)
        assertEquals(DrawerTabMetrics(textSp = 14f, chipHeightDp = 32, topPadDp = 8, horizPadDp = 16), phone)
        val tablet = drawerTabMetrics(smallestWidthDp = 600, drawerLabelSp = 12f)
        assertEquals(DrawerTabMetrics(textSp = 16f, chipHeightDp = 38, topPadDp = 10, horizPadDp = 20), tablet)
        assertTrue(tablet.textSp > phone.textSp && tablet.chipHeightDp > phone.chipHeightDp)
        assertEquals(18f, drawerTabMetrics(smallestWidthDp = 800, drawerLabelSp = 18f).textSp, 0.01f)
    }

    @Test
    fun wrapTabStripShowsWholeRows() {
        // 48 dp rows at 2.625: three whole rows on a phone (128 dp cut the third, L4-05).
        assertEquals(20 + 3 * 126, wrapTabStripHeight(2400, 126, 0, 20))
        // A short window: only the rows a third of it holds, never a part row, and at least one.
        assertEquals(20 + 2 * 126 + 8, wrapTabStripHeight(900, 126, 8, 20))
        assertEquals(20 + 126, wrapTabStripHeight(100, 126, 8, 20))
    }

    @Test
    fun equalTabBarDividesWidthEvenlyAndScrollsPastMinWidth() {
        val equal =
            layoutTabChips(
                chipWidths = listOf(80, 120, 60),
                availableWidth = 340,
                paddingStart = 10,
                paddingEnd = 10,
                paddingTop = 4,
                paddingBottom = 4,
                gap = 8,
                chipHeight = 48,
                wrap = false,
                rtl = false,
                equal = true,
                minEqualWidth = 60,
            )
        // Inner width 320 - 16 gap = 304 -> 102, 101, 101 across 3 chips, edge-to-edge.
        assertEquals(340, equal.width)
        assertEquals(56, equal.height)
        assertEquals(listOf(102, 101, 101), equal.chips.map { it.right - it.left })
        assertEquals(10, equal.chips.first().left)
        assertEquals(330, equal.chips.last().right)

        val rtl =
            layoutTabChips(
                chipWidths = listOf(80, 120, 60),
                availableWidth = 340,
                paddingStart = 10,
                paddingEnd = 10,
                paddingTop = 4,
                paddingBottom = 4,
                gap = 8,
                chipHeight = 48,
                wrap = false,
                rtl = true,
                equal = true,
                minEqualWidth = 60,
            )
        assertEquals(330, rtl.chips.first().right)
        assertEquals(10, rtl.chips.last().left)

        // When 6 tabs exceed available width at minEqualWidth, each keeps minEqualWidth and strip widens to scroll.
        val overflow =
            layoutTabChips(
                chipWidths = List(6) { 50 },
                availableWidth = 300,
                paddingStart = 10,
                paddingEnd = 10,
                paddingTop = 4,
                paddingBottom = 4,
                gap = 8,
                chipHeight = 48,
                wrap = false,
                rtl = false,
                equal = true,
                minEqualWidth = 72,
            )
        assertEquals(10 + 6 * 72 + 5 * 8 + 10, overflow.width)
        assertEquals(List(6) { 72 }, overflow.chips.map { it.right - it.left })
    }

    @Test
    fun isolateTabsBlocksPagedTabSwipe() {
        val keys = listOf("", "Games", "Work")
        assertEquals("Games" to true, pagedTabSwipe(keys, "", "swipeLeft", isolated = false))
        assertEquals(null, pagedTabSwipe(keys, "", "swipeLeft", isolated = true))
        assertEquals(null, pagedTabSwipe(keys, "Games", "swipeRight", isolated = true))
    }

    @Test
    fun searchStripHeightFitsStackedListRowsWithoutClipping() {
        assertEquals(200 + 16 + 16, searchStripHeight(DrawerStyle.GRID, 4, 200, 0, 16, 16))
        assertEquals(120 + 16 + 16, searchStripHeight(DrawerStyle.LIST, 1, 120, 32, 16, 16))
        assertEquals(2 * 120 + 32 + 16 + 16, searchStripHeight(DrawerStyle.LIST, 2, 120, 32, 16, 16))
        assertEquals(120 + 16 + 16, searchStripHeight(DrawerStyle.LIST, 0, 120, 32, 16, 16))
    }

    /** #363: clearing stale keyboard state after launching from search restores full resting row height. */
    @Test
    fun issue363_recoversFullRowHeightAfterStaleKeyboardClear() {
        for (style in grids) {
            val cells = DrawerCells(style, 6, 4)
            // First measure happened while shrunk to half-height with keyboard=0 (stale padding):
            cells.measure(1080, 0, 700, 0, false)
            assertEquals(116, cells.rowHeight)
            // After closed() resets padding to restBottom and keyboard=0, resting full area restores full rows:
            assertTrue("$style recovers", cells.measure(1080, 0, 1200, 0, false))
            assertEquals("$style full rowHeight", 200, cells.rowHeight)
        }
    }
}
