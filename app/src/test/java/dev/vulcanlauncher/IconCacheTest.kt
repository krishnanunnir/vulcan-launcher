package dev.vulcanlauncher

import dev.vulcanlauncher.model.ICON_PRIORITY_PREFETCH
import dev.vulcanlauncher.model.ICON_PRIORITY_VISIBLE
import dev.vulcanlauncher.model.MemoryTier
import dev.vulcanlauncher.model.compareIconTasks
import dev.vulcanlauncher.model.memoryBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IconCacheTest {
    @Test
    fun memoryBudgetTiersScaleWithDeviceRam() {
        val low = memoryBudget(2_000_000_000L, lowRam = false)
        assertEquals(MemoryTier.LOW, low.tier)
        assertEquals(64, low.iconCacheActive)
        assertEquals(28, low.iconCacheHidden)
        assertEquals(0, low.iconCacheBackground)
        assertFalse(low.overscroll)

        // isLowRamDevice always forces the low tier regardless of reported totalMem.
        val flaggedLow = memoryBudget(8_000_000_000L, lowRam = true)
        assertEquals(MemoryTier.LOW, flaggedLow.tier)
        assertFalse(flaggedLow.overscroll)

        // 4 GB / 6 GB phones (usable totalMem ~3.6-5.7 GB) land in MID.
        val mid4 = memoryBudget(3_700_000_000L, lowRam = false)
        assertEquals(MemoryTier.MID, mid4.tier)
        assertEquals(128, mid4.iconCacheActive)
        assertEquals(64, mid4.iconCacheHidden)
        assertEquals(28, mid4.iconCacheBackground)
        assertTrue(mid4.overscroll)

        val mid6 = memoryBudget(5_700_000_000L, lowRam = false)
        assertEquals(MemoryTier.MID, mid6.tier)

        // 8 GB+ phones (usable totalMem ~6.9 GB on Galaxy S23 after carveouts) land in HIGH.
        val high8 = memoryBudget(7_200_000_000L, lowRam = false)
        assertEquals(MemoryTier.HIGH, high8.tier)
        assertEquals(220, high8.iconCacheActive)
        assertEquals(110, high8.iconCacheHidden)
        assertEquals(48, high8.iconCacheBackground)
        assertTrue(high8.overscroll)
    }

    @Test
    fun iconTaskPriorityOrdersVisibleAheadOfPrefetch() {
        // Visible always preempts prefetch, even when prefetch was queued earlier.
        assertTrue(compareIconTasks(ICON_PRIORITY_VISIBLE, 100L, ICON_PRIORITY_PREFETCH, 1L) < 0)
        assertTrue(compareIconTasks(ICON_PRIORITY_PREFETCH, 1L, ICON_PRIORITY_VISIBLE, 100L) > 0)

        // Visible tasks run LIFO so the newest viewport/tab loads first.
        assertTrue(compareIconTasks(ICON_PRIORITY_VISIBLE, 20L, ICON_PRIORITY_VISIBLE, 10L) < 0)

        // Prefetch tasks run FIFO so nearer upcoming rows warm before farther ones.
        assertTrue(compareIconTasks(ICON_PRIORITY_PREFETCH, 10L, ICON_PRIORITY_PREFETCH, 20L) < 0)
    }
}
