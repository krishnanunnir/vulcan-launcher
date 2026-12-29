package dev.vulcanlauncher.home

import dev.vulcanlauncher.model.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Make-space reorder solver's sub-cell fallback (L2-05). */
class DragReorderTest {
    private fun app(x: Int, y: Int = 0, w: Int = 1, h: Int = 1, pkg: String) =
        Item(0, x, y, w, h, pkg = pkg, cls = "$pkg.Main")

    @Test
    fun oddSubCellSpotIsFoundWhenNoAlignedSpotExists() {
        // On a half-cell row: the target takes x=0 and a fixed icon takes x=2, so both even x candidates are blocked.
        val blocker = app(0, pkg = "blocker")
        val fixed = app(2, pkg = "fixed")
        val out =
            solveReorder(listOf(blocker, fixed), page = 0, cols = 4, rows = 1, x = 0, y = 0, w = 1, h = 1, step = 2)
        assertNotNull(out)
        val moved = out!!.first { it.pkg == "blocker" }
        assertEquals(1, moved.x)
        assertEquals(0, moved.y)
    }

    @Test
    fun alignedSpotIsPreferredWhenItExists() {
        val blocker = app(0, w = 2, pkg = "blocker")
        val out = solveReorder(listOf(blocker), page = 0, cols = 6, rows = 2, x = 0, y = 0, w = 1, h = 1, step = 2)
        assertNotNull(out)
        assertEquals(2, out!!.first { it.pkg == "blocker" }.x)
    }

    @Test
    fun noFreeSpotReturnsNull() {
        val blocker = app(0, pkg = "blocker")
        assertNull(solveReorder(listOf(blocker), page = 0, cols = 2, rows = 1, x = 0, y = 0, w = 2, h = 1, step = 2))
    }
}
