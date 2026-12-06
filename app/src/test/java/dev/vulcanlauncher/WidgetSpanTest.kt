package dev.vulcanlauncher

import dev.vulcanlauncher.home.cellCount
import dev.vulcanlauncher.home.filterWidgets
import dev.vulcanlauncher.home.firstFreeSpot
import dev.vulcanlauncher.home.widgetSpan
import dev.vulcanlauncher.ui.blend
import dev.vulcanlauncher.ui.withAlpha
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
}
