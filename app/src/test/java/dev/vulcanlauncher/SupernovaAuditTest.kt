package dev.vulcanlauncher

import dev.vulcanlauncher.drawer.swipeSettleCurve
import dev.vulcanlauncher.home.solveReorder
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.ui.windowBlurStep
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SupernovaAuditTest {
    @Test
    fun solveReorderShiftsSingleBlockerToNearestFreeCell() {
        val blocker = Item(0, 1, 1, 1, 1, pkg = "com.a", cls = "A")
        val shifted = solveReorder(listOf(blocker), page = 0, cols = 4, rows = 4, x = 1, y = 1, w = 1, h = 1)
        assertNotNull(shifted)
        val moved = shifted!!.single()
        val dist = kotlin.math.abs(moved.x - 1) + kotlin.math.abs(moved.y - 1)
        assertEquals(1, dist)
        assertTrue(moved.x != 1 || moved.y != 1)
    }

    @Test
    fun solveReorderShiftsMultipleBlockersAndReturnsNullWhenFull() {
        val a = Item(0, 0, 0, 1, 1, pkg = "com.a", cls = "A")
        val b = Item(0, 1, 0, 1, 1, pkg = "com.b", cls = "B")
        val shifted = solveReorder(listOf(a, b), page = 0, cols = 2, rows = 2, x = 0, y = 0, w = 2, h = 1)
        assertNotNull(shifted)
        assertTrue(shifted!!.all { it.y == 1 })
        assertEquals(setOf(0, 1), shifted.map { it.x }.toSet())

        // 2x2 grid completely filled: dropping a 2x1 widget has nowhere to push blockers.
        val full =
            listOf(
                Item(0, 0, 0, 1, 1, pkg = "a", cls = "A"),
                Item(0, 1, 0, 1, 1, pkg = "b", cls = "B"),
                Item(0, 0, 1, 1, 1, pkg = "c", cls = "C"),
                Item(0, 1, 1, 1, 1, pkg = "d", cls = "D"),
            )
        assertNull(solveReorder(full, page = 0, cols = 2, rows = 2, x = 0, y = 0, w = 2, h = 1))
    }

    @Test
    fun swipeSettleCurveIsMonotonicAndBounded() {
        for (slope in listOf(0f, 1.5f, 4f, 12f, 30f)) {
            assertEquals(0f, swipeSettleCurve(0f, slope), 1e-5f)
            assertEquals(1f, swipeSettleCurve(1f, slope), 1e-5f)
            var prev = 0f
            for (i in 1..20) {
                val t = i / 20f
                val v = swipeSettleCurve(t, slope)
                assertTrue("slope=$slope t=$t v=$v prev=$prev", v >= prev - 1e-5f)
                assertTrue("slope=$slope t=$t v=$v", v <= 1f + 1e-5f)
                prev = v
            }
        }
    }

    @Test
    fun windowBlurStepQuantizesTo4Px() {
        assertEquals(0, windowBlurStep(-5))
        assertEquals(0, windowBlurStep(0))
        assertEquals(1, windowBlurStep(1))
        assertEquals(1, windowBlurStep(3))
        assertEquals(4, windowBlurStep(4))
        assertEquals(4, windowBlurStep(7))
        assertEquals(24, windowBlurStep(25))
    }

    @Test
    fun crashLogAppendCappedRetainsNewestTail() {
        val dir =
            File(System.getProperty("java.io.tmpdir"), "vulcan-crash-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val f = File(dir, "vulcan-crash.log")
            CrashLog.appendCapped(f, "A".repeat(80), maxBytes = 100)
            CrashLog.appendCapped(f, "B".repeat(60), maxBytes = 100)
            val content = f.readText(Charsets.UTF_8)
            assertEquals(100, content.length)
            assertTrue(content.endsWith("B".repeat(60)))
            assertTrue(content.startsWith("A".repeat(40)))
        } finally {
            dir.deleteRecursively()
        }
    }
}
