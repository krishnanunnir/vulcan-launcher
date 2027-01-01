package dev.vulcanlauncher

import dev.vulcanlauncher.home.StackFlip
import dev.vulcanlauncher.home.WidgetTarget
import dev.vulcanlauncher.home.cellCount
import dev.vulcanlauncher.home.dropSpan
import dev.vulcanlauncher.home.filterWidgets
import dev.vulcanlauncher.home.firstFreeSpot
import dev.vulcanlauncher.home.fitItems
import dev.vulcanlauncher.home.initialWidgetSizeDp
import dev.vulcanlauncher.home.nowWidgetDefaultHeightPx
import dev.vulcanlauncher.home.resizeEdge
import dev.vulcanlauncher.home.resolveResizeBounds
import dev.vulcanlauncher.home.restacked
import dev.vulcanlauncher.home.scaleItems
import dev.vulcanlauncher.home.stackFlip
import dev.vulcanlauncher.home.stackOffset
import dev.vulcanlauncher.home.widgetSpan
import dev.vulcanlauncher.model.DOCK
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.layoutIn
import dev.vulcanlauncher.ui.blend
import dev.vulcanlauncher.ui.withAlpha
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetSpanTest {
    @Test
    fun targetCellsAreClampedToThePage() {
        // A 5×2 widget on a 4-column grid is placed, and labelled, 4×2.
        assertEquals(4 to 2, widgetSpan(5 to 2, 0, 0, 100f, 100f, 4, 5, 1))
        // Subgrid: target cells become sub-cells.
        assertEquals(6 to 4, widgetSpan(3 to 2, 0, 0, 50f, 50f, 8, 10, 2))
    }

    @Test
    fun minimumSizeRoundsUpToSubCells() {
        assertEquals(2 to 1, widgetSpan(null, 110, 90, 100f, 100f, 4, 5, 1))
        // 110 px over 50 px half cells: three half cells, shown as 1½.
        val (w, h) = widgetSpan(null, 110, 40, 50f, 50f, 8, 10, 2)
        assertEquals(3 to 1, w to h)
        assertEquals("1½", cellCount(w, 2))
        assertEquals("½", cellCount(1, 2))
        assertEquals("2", cellCount(4, 2))
        assertEquals(1 to 1, widgetSpan(null, 0, 0, 100f, 100f, 4, 5, 1))
        assertEquals(1 to 1, widgetSpan(null, 100, 100, 0f, 0f, 4, 5, 1))
        assertEquals(4 to 5, widgetSpan(null, 9999, 9999, 100f, 100f, 4, 5, 1))
    }

    @Test
    fun freeSpotAndColorHelpersClampOutOfRangeInputs() {
        assertNull(firstFreeSpot(emptyList(), 0, 4, 5, 1, 1, 0))
        assertEquals(0, firstFreeSpot(emptyList(), 2, 4, 5, 1, 1, -3)?.page)
        assertEquals(1, firstFreeSpot(emptyList(), 2, 4, 5, 1, 1, 9)?.page)
        assertEquals(0xFFFFFFFF.toInt(), blend(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 2f))
        assertEquals(0xFF000000.toInt(), blend(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), -1f))
        assertEquals(0xFF123456.toInt(), 0xFF123456.toInt().withAlpha(150))
        assertEquals(0x00123456, 0xFF123456.toInt().withAlpha(-10))
    }

    @Test
    fun filterWidgetsMatchesAppsAndWidgetLabels() {
        val groups =
            listOf(
                "Clock" to listOf("Analog", "Digital", "World"),
                "Calendar" to listOf("Month", "Agenda"),
                "Notes" to listOf("Quick note"),
            )
        fun run(q: String) =
            filterWidgets(groups, q, { it.first }, { it.second }, { it }).map { it.first.first to it.second }
        assertEquals(groups, run("   "))
        // Matching an app keeps all of its widgets.
        assertEquals(listOf("Clock" to listOf("Analog", "Digital", "World")), run("clock"))
        // Matching only a widget label keeps just that widget under its app.
        assertEquals(listOf("Calendar" to listOf("Agenda")), run("agen"))
        assertEquals(emptyList<Pair<String, List<String>>>(), run("zzzzz"))
    }

    @Test
    fun dockWidgetDropSpanAndFitItemsShrinkCleanly() {
        // Home 4×2 subgrid widget (sub = 2 → 2×1 cells) drops into 5-col dock as 2×1.
        val homeWidget = Item(0, 0, 0, w = 4, h = 2, widgetId = 10)
        assertEquals(2 to 1, dropSpan(homeWidget, toDock = true, sub = 2, cols = 5, rows = 1))
        // Dragging a 2-col dock widget back to home (sub = 2) restores 4×2 sub-cells.
        val dockWidget = Item(DOCK, 0, 0, w = 2, h = 1, widgetId = 10)
        assertEquals(4 to 2, dropSpan(dockWidget, toDock = false, sub = 2, cols = 10, rows = 12))
        // One that came from home gets its size there back; resized in the dock, its new width counts.
        val home = Item(DOCK, 0, 0, w = 2, h = 1, widgetId = 10, homeW = 3, homeH = 6)
        assertEquals(3 to 6, dropSpan(home, toDock = false, sub = 2, cols = 10, rows = 12))
        assertEquals(6 to 6, dropSpan(home.copy(w = 3), toDock = false, sub = 2, cols = 10, rows = 12))
        assertEquals(
            listOf(2 to 3, 6 to 12),
            listOf(layoutIn(listOf(home), 2, 1)[0], scaleItems(listOf(home), 2)[0]).map { it.homeW to it.homeH },
        )
        // With the dock off it takes that size on home, or one row where only that fits.
        fun undocked(rows: Int) = fitItems(listOf(home), 1, 10, rows, dockCols = 0, dockPages = 0, sub = 2)[0]
        assertEquals(3 to 6, undocked(12).let { it.w to it.h })
        val full = Item(0, 0, 2, w = 10, h = 10, widgetId = 11)
        assertEquals(4 to 2, fitItems(listOf(full, home), 1, 10, 12, 0, 0, 2)[1].let { it.w to it.h })
        // Oversized dock widget shrinks inside dock when dockCols shrinks (5 → 3).
        val wideDock = Item(DOCK, 2, 0, w = 5, h = 1, widgetId = 11)
        val fitted = fitItems(listOf(wideDock), pages = 1, cols = 5, rows = 6, dockCols = 3, dockPages = 1)
        assertEquals(Item(DOCK, 0, 0, w = 3, h = 1, widgetId = 11), fitted.single())
        // WidgetTarget round-trips cleanly and falls back to HOME.
        assertEquals(WidgetTarget.SEARCH_BAR, WidgetTarget.of("searchBar"))
        assertEquals(WidgetTarget.NOW, WidgetTarget.of("now"))
        assertEquals(WidgetTarget.HOME, WidgetTarget.of("unknown"))
    }

    @Test
    fun stackOffsetClampsToCardWidthAndRestackedIgnoresMissingItems() {
        assertEquals(-180f, stackOffset(-640f, 180), 0f)
        assertEquals(180f, stackOffset(520f, 180), 0f)
        assertEquals(42f, stackOffset(42f, 180), 0f)
        assertEquals(-500f, stackOffset(-500f, 0), 0f)

        val a = Item(0, 0, 0, 2, 2, widgetId = 1)
        val b = Item(0, 0, 0, 2, 2, widgetId = 2)
        val gone = Item(0, 0, 0, 2, 2, widgetId = 99)
        assertEquals(listOf(a, b), restacked(listOf(a, b), gone, front = true))
        assertEquals(listOf(a, b), restacked(listOf(a, b), gone, front = false))
        assertEquals(listOf(b, a), restacked(listOf(a, b), a, front = true))
        assertEquals(listOf(b, a), restacked(listOf(a, b), b, front = false))
    }

    @Test
    fun stackFlipTurnsInPlaceAndSwapsEdgeOn() {
        // #290: first half turns current 0->±90°, second half turns neighbour ∓90°->0°.
        assertEquals(StackFlip(0f, 0f, false), stackFlip(0f, 200))
        assertEquals(StackFlip(0f, 0f, false), stackFlip(-50f, 0))
        assertEquals(StackFlip(-45f, 0f, false), stackFlip(-50f, 200))
        assertEquals(StackFlip(-90f, 0f, false), stackFlip(-100f, 200))
        assertEquals(StackFlip(0f, 45f, true), stackFlip(-150f, 200))
        assertEquals(StackFlip(0f, 0f, true), stackFlip(-200f, 200))
        assertEquals(StackFlip(45f, 0f, false), stackFlip(50f, 200))
        assertEquals(StackFlip(90f, 0f, false), stackFlip(100f, 200))
        assertEquals(StackFlip(0f, -45f, true), stackFlip(150f, 200))
        assertEquals(StackFlip(0f, 0f, true), stackFlip(200f, 200))
    }

    @Test
    fun initialBindSizeAndNowDefaultHeightHandleTargetsAndPreLayoutFallback() {
        // Android 12+ widget with minHeight = 0 and targetCellHeight = 3 expands to 3 * 74dp instead of 64dp.
        assertEquals(444, nowWidgetDefaultHeightPx(minHeightPx = 0, targetCellHeight = 3, dp = 2f))
        assertEquals(128, nowWidgetDefaultHeightPx(minHeightPx = 0, targetCellHeight = 0, dp = 2f))

        // Search bar target always reports full width × 52dp.
        assertEquals(
            328 to 52,
            initialWidgetSizeDp(WidgetTarget.SEARCH_BAR, null, 4 to 2, 0, 0, 0, 0, 4, 5, 1, 720, 1600, 2f),
        )
        // Now target uses full width × Now card height.
        assertEquals(
            328 to 222,
            initialWidgetSizeDp(WidgetTarget.NOW, null, 4 to 3, 0, 0, 0, 0, 4, 5, 1, 720, 1600, 2f),
        )
        // Home target falls back to screen dimensions before the first layout pass instead of 1×1dp.
        assertEquals(
            180 to 160,
            initialWidgetSizeDp(WidgetTarget.HOME, null, 2 to 1, 0, 0, 0, 0, 4, 5, 1, 720, 1600, 2f),
        )
    }

    @Test
    fun resizeBoundsSupportTransposedDockAndSingleAxisCornerFallback() {
        // Landscape transposed dock (1 row × 5 cols vertically): top handle (bit 2) moves l, bottom handle (bit 8)
        // moves r.
        assertArrayEquals(
            intArrayOf(1, 0, 4, 1),
            resolveResizeBounds(
                2,
                0,
                4,
                1,
                cx = 1,
                cy = 0,
                edgeMask = 2,
                1,
                1,
                5,
                1,
                transposed = true,
                mirrored = false,
            ) { _, _, _, _ ->
                true
            },
        )
        assertArrayEquals(
            intArrayOf(1, 0, 5, 1),
            resolveResizeBounds(
                1,
                0,
                3,
                1,
                cx = 5,
                cy = 0,
                edgeMask = 8,
                1,
                1,
                5,
                1,
                transposed = true,
                mirrored = false,
            ) { _, _, _, _ ->
                true
            },
        )
        // Bottom-right corner drag (4 or 8 = 12): when downward growth past row 2 is blocked, horizontal growth to col
        // 4 still succeeds.
        assertArrayEquals(
            intArrayOf(0, 0, 4, 2),
            resolveResizeBounds(
                0,
                0,
                2,
                2,
                cx = 4,
                cy = 3,
                edgeMask = 12,
                1,
                1,
                4,
                5,
                transposed = false,
                mirrored = false,
            ) { _, nt, _, nh ->
                nt + nh <= 2
            },
        )
    }

    @Test
    fun smallWidgetKeepsAMiddleBetweenItsResizeEdges() {
        // 40 px wide, 28 px reach: the top handle in its middle grabs neither side.
        assertEquals(
            listOf(1, 1, 0, 2, 2, 0),
            listOf(-20f, 10f, 20f, 30f, 60f, 70f).map { resizeEdge(it, 0f, 40f, 28f) },
        )
        assertEquals(listOf(1, 0, 2), listOf(28f, 100f, 172f).map { resizeEdge(it, 0f, 200f, 28f) })
    }
}
