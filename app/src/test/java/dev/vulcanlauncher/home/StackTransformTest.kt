package dev.vulcanlauncher.home

import org.junit.Assert.assertEquals
import org.junit.Test

class StackTransformTest {
    @Test
    fun flipTurnsInPlaceTheWayTheFingerMoves() {
        // Pulled a quarter to the left: the shown widget turns a quarter of a half turn, and stays where it is.
        val out = stackTransform("flip", -0.25f)
        assertEquals(-45f, out.rotationY, 0f)
        assertEquals(0f, out.tx, 0f)
        assertEquals(1f, out.alpha, 0f)
        // Its neighbour, coming in from the right, is still past edge on and hidden; it shows once past half.
        assertEquals(0f, stackTransform("flip", 0.75f).alpha, 0f)
        assertEquals(1f, stackTransform("flip", 0.25f).alpha, 0f)
        // Pulled a quarter to the right, the shown widget turns the other way, in place too.
        assertEquals(45f, stackTransform("flip", 0.25f).rotationY, 0f)
        assertEquals(0f, stackTransform("flip", 0.25f).tx, 0f)
        // At rest nothing is turned, and an unknown value turns as Flip does.
        assertEquals(PageTransform(), stackTransform("flip", 0f))
        assertEquals(stackTransform("flip", -0.25f), stackTransform("unknown", -0.25f))
    }

    @Test
    fun slideMovesWithTheFingerAndCubeTurnsRoundTheSharedEdge() {
        assertEquals(PageTransform(tx = -0.3f), stackTransform("slide", -0.3f))
        assertEquals(PageTransform(tx = 0.7f), stackTransform("slide", 0.7f))
        val cube = stackTransform("cube", -0.3f)
        assertEquals(-27f, cube.rotationY, 0.001f)
        assertEquals(1f, cube.pivotX, 0f)
        assertEquals(-0.3f, cube.tx, 0f)
        assertEquals(0f, stackTransform("cube", 0.7f).pivotX, 0f)
    }
}
