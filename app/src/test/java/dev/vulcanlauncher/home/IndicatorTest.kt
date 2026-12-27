package dev.vulcanlauncher.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the page indicator's row sits in its strip: left, centred or right, on a wide screen and a narrow one. */
class IndicatorTest {
    private val d = 3f // a 360 dp phone at xxhdpi: 1080 px wide
    private val width = 360 * d

    @Test
    fun centreKeepsTheRowInTheMiddle() {
        assertEquals((width - 100f) / 2f, indicatorRowStart(width, 100f, "center", d), 0.01f)
        // No setting (an install from before it, or a hand-edited backup) draws it centred, as home always did.
        assertEquals(indicatorRowStart(width, 100f, "center", d), indicatorRowStart(width, 100f, "", d), 0.01f)
    }

    @Test
    fun leftAndRightHoldTheRow16DpOffTheirEdge() {
        assertEquals(16 * d, indicatorRowStart(width, 100f, "left", d), 0.01f)
        assertEquals(width - 16 * d, indicatorRowStart(width, 100f, "right", d) + 100f, 0.01f)
        // The three are in order, so a page's dot never jumps past its neighbour's when the setting changes.
        assertTrue(
            indicatorRowStart(width, 100f, "left", d) < indicatorRowStart(width, 100f, "center", d) &&
                indicatorRowStart(width, 100f, "center", d) < indicatorRowStart(width, 100f, "right", d),
        )
    }

    @Test
    fun theRowNeverLeavesTheStrip() {
        for (align in listOf("center", "left", "right")) {
            for (strip in listOf(width, 44 * d, 20f)) {
                for (span in listOf(0f, strip * 0.4f, strip)) {
                    val start = indicatorRowStart(strip, span, align, d)
                    assertTrue("$align $strip $span", start >= 0f && start + span <= strip + 0.01f)
                }
            }
        }
    }

    @Test
    fun aFullStripCollapsesTheInset() {
        // Nothing to inset: the row takes the whole strip, so all three placements start at its edge.
        for (align in listOf("center", "left", "right")) {
            assertEquals(align, 0f, indicatorRowStart(100f, 100f, align, d), 0.01f)
        }
    }

    @Test
    fun manyPagesShrinkTheRowToFitAndStillPlaceIt() {
        val n = 40
        val span = indicatorSpacing(width, n, d).lineSeg * n
        assertTrue(span <= width - 32 * d + 0.01f)
        assertEquals(16 * d, indicatorRowStart(width, span, "left", d), 0.01f)
        assertEquals(width - 16 * d, indicatorRowStart(width, span, "right", d) + span, 0.01f)
    }
}
