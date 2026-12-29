package dev.vulcanlauncher.home

import dev.vulcanlauncher.model.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-logic checks for the lane 3 audit fixes (restack aliasing, RTL folder bounds, Now data revision). */
class AuditL3FixesTest {
    @Test
    fun restackedMissingItemKeepsTheListUnchanged() {
        val a = Item(0, 0, 0, pkg = "a")
        val b = Item(0, 0, 0, pkg = "b")
        val list = mutableListOf(a, b)
        val next = restacked(list, Item(0, 0, 0, pkg = "gone"), front = true)
        assertSame(list, next)
        // restack's guard: only replace the list when restacked returned a different one.
        if (next !== list) {
            list.clear()
            list.addAll(next)
        }
        assertEquals(listOf(a, b), list)
    }

    @Test
    fun restackedMovesAPresentItemToFrontOrBack() {
        val a = Item(0, 0, 0, pkg = "a")
        val b = Item(0, 0, 0, pkg = "b")
        assertEquals(listOf(b, a), restacked(listOf(a, b), a, front = true))
        assertEquals(listOf(a, b), restacked(listOf(b, a), a, front = false))
    }

    @Test
    fun folderHorizontalBoundsClearsTheDockOnEitherSide() {
        // LTR: a column dock on the right limits the right edge (existing behaviour).
        assertEquals(132 to 2040, folderHorizontalBounds(2400, 132, 126, dockLeft = 2040))
        // RTL: the same column dock mirrors to the left, so it limits the left edge instead.
        assertEquals(360 to 2268, folderHorizontalBounds(2400, 126, 132, dockLeft = null, dockRight = 360))
        // A dock edge behind the inset never loosens the safe left bound.
        assertEquals(126 to 2268, folderHorizontalBounds(2400, 126, 132, dockLeft = null, dockRight = 50))
        // Neither edge goes past the safe span when the dock sits beyond it.
        assertEquals(2268 to 2268, folderHorizontalBounds(2400, 126, 132, dockLeft = null, dockRight = 3000))
    }

    @Test
    fun nowStillFreshChecksTheDataRevisionToo() {
        assertTrue(
            nowStillFresh(
                builtAt = 1_000,
                builtVersion = 7,
                now = 61_000,
                version = 7,
                builtDataRevision = 3,
                dataRevision = 3,
            ),
        )
        // Saving a note or bookmark bumps the data revision without changing the model version.
        assertFalse(
            nowStillFresh(
                builtAt = 1_000,
                builtVersion = 7,
                now = 1_001,
                version = 7,
                builtDataRevision = 3,
                dataRevision = 4,
            ),
        )
        // Existing callers without revisions still compile and behave as before.
        assertTrue(nowStillFresh(builtAt = 1_000, builtVersion = 7, now = 61_000, version = 7))
    }
}
