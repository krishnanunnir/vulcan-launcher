package dev.vulcanlauncher.home

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure date-fitting rules for the built-in clock widget (#267). */
class GlanceTest {
    @Test
    fun formatClockDateForWrapSplitsAfterCommaWhenWrapping() {
        assertEquals("Friday, December 11", formatClockDateForWrap("Friday, December 11", fitsSingleLine = true))
        assertEquals("Friday,\nDecember 11", formatClockDateForWrap("Friday, December 11", fitsSingleLine = false))
        assertEquals("December 11", formatClockDateForWrap("December 11", fitsSingleLine = false))
    }

    @Test
    fun fitClockDateSpShrinksUntilItFitsWithinTwoLinesAndHeight() {
        val picked =
            fitClockDateSp(maxSp = 22, minSp = 11, maxHeightPx = 100, maxLines = 2) { sp ->
                // Simulate 2 lines at ~3*sp px each -> fits when 6*sp <= 100 (sp <= 16)
                2 to (sp * 6)
            }
        assertEquals(16, picked)
    }

    @Test
    fun fitClockDateSpClampsToMinWhenSpaceIsTiny() {
        val picked = fitClockDateSp(maxSp = 22, minSp = 11, maxHeightPx = 20, maxLines = 2) { sp -> 2 to (sp * 6) }
        assertEquals(11, picked)
    }
}
