package dev.vulcanlauncher

import dev.vulcanlauncher.icons.apkSourcePath
import dev.vulcanlauncher.icons.cachedFileMtime
import dev.vulcanlauncher.icons.iconStamp
import dev.vulcanlauncher.icons.overlayPaths
import dev.vulcanlauncher.model.ICON_PRIORITY_PREFETCH
import dev.vulcanlauncher.model.ICON_PRIORITY_VISIBLE
import dev.vulcanlauncher.model.ICON_PRIORITY_WARM
import dev.vulcanlauncher.model.MemoryTier
import dev.vulcanlauncher.model.compareIconTasks
import dev.vulcanlauncher.model.memoryBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IconCacheTest {
    @Test
    fun memoryBudgetTiersScaleWithDeviceRam() {
        val low = memoryBudget(2_000_000_000L, lowRam = false)
        assertEquals(MemoryTier.LOW, low.tier)
        assertEquals(20_000_000, low.iconBytes)
        assertFalse(low.overscroll)

        // isLowRamDevice always forces the low tier regardless of reported totalMem.
        val flaggedLow = memoryBudget(8_000_000_000L, lowRam = true)
        assertEquals(MemoryTier.LOW, flaggedLow.tier)
        assertFalse(flaggedLow.overscroll)

        // 4 GB / 6 GB phones (usable totalMem ~3.6-5.7 GB) land in MID.
        val mid4 = memoryBudget(3_700_000_000L, lowRam = false)
        assertEquals(MemoryTier.MID, mid4.tier)
        // The 214-app #218 workload fits even with 192px icons.
        assertTrue(214 * 192 * 192 * 4 <= mid4.iconBytes)
        assertEquals(37_000_000, mid4.iconBytes)
        assertFalse(mid4.overscroll)

        val mid6 = memoryBudget(5_700_000_000L, lowRam = false)
        assertEquals(MemoryTier.MID, mid6.tier)

        // 8 GB+ phones (usable totalMem ~6.9 GB on Galaxy S23 after carveouts) land in HIGH.
        val high8 = memoryBudget(7_200_000_000L, lowRam = false)
        assertEquals(MemoryTier.HIGH, high8.tier)
        assertEquals(72_000_000, high8.iconBytes)
        assertTrue(high8.overscroll)
    }

    @Test
    fun budgetIsBoundedOnSmallAndLargeDevices() {
        val mib = 1024 * 1024
        assertEquals(12 * mib, memoryBudget(0, true).iconBytes)
        assertEquals(24 * mib, memoryBudget(8_000_000_000L, true).iconBytes)
        assertEquals(96 * mib, memoryBudget(16_000_000_000L, false).iconBytes)
    }

    @Test
    fun iconTaskPriorityOrdersVisibleAheadOfPrefetch() {
        assertTrue(compareIconTasks(ICON_PRIORITY_PREFETCH, 10L, ICON_PRIORITY_WARM, 1L) < 0)
        // Visible always preempts prefetch, even when prefetch was queued earlier.
        assertTrue(compareIconTasks(ICON_PRIORITY_VISIBLE, 100L, ICON_PRIORITY_PREFETCH, 1L) < 0)
        assertTrue(compareIconTasks(ICON_PRIORITY_PREFETCH, 1L, ICON_PRIORITY_VISIBLE, 100L) > 0)

        // Visible tasks run LIFO so the newest viewport/tab loads first.
        assertTrue(compareIconTasks(ICON_PRIORITY_VISIBLE, 20L, ICON_PRIORITY_VISIBLE, 10L) < 0)

        // Prefetch tasks run FIFO so nearer upcoming rows warm before farther ones.
        assertTrue(compareIconTasks(ICON_PRIORITY_PREFETCH, 10L, ICON_PRIORITY_PREFETCH, 20L) < 0)
    }

    @Test
    fun nullOrEmptyApkSourcePathNeverTouchesConcurrentHashMap() {
        assertEquals("", apkSourcePath(null, null))
        assertEquals("/pub/base.apk", apkSourcePath(null, "/pub/base.apk"))
        assertEquals("/pub/base.apk", apkSourcePath("", "/pub/base.apk"))
        assertEquals("/src/base.apk", apkSourcePath("/src/base.apk", "/pub/base.apk"))

        val cache = java.util.concurrent.ConcurrentHashMap<String, Long>()
        var stats = 0
        assertEquals(
            0L,
            cachedFileMtime(cache, null) {
                ++stats
                123L
            },
        )
        assertEquals(
            0L,
            cachedFileMtime(cache, "") {
                ++stats
                123L
            },
        )
        assertEquals(0, stats)
        assertTrue(cache.isEmpty())

        assertEquals(
            42L,
            cachedFileMtime(cache, "/src/base.apk") {
                ++stats
                42L
            },
        )
        assertEquals(
            42L,
            cachedFileMtime(cache, "/src/base.apk") {
                ++stats
                99L
            },
        )
        assertEquals(1, stats)
    }

    @Test
    fun aCachedIconIsStampedWithEveryInputItIsDrawnFrom() {
        fun stamp(
            apk: String = "/a.apk",
            mtime: Long = 1,
            overlays: String = "",
            night: Boolean = false,
            looks: String = "L",
        ) = iconStamp(apk, mtime, "build", overlays, night, looks)
        val base = stamp()
        assertEquals(base, stamp())
        assertNotEquals("app updated", base, stamp(mtime = 2))
        // A theme overlay turned on or off with the launcher stopped (#270).
        assertNotEquals("overlay on", base, stamp(overlays = "overlayPaths=[/data/resource-cache/blue.frro];"))
        assertNotEquals("night", base, stamp(night = true))
        // Looks carries the pack (its update time and version code), the themed colours and the custom icon.
        assertNotEquals("pack or theme", base, stamp(looks = "L2"))
    }

    @Test
    fun anAppWithoutInfoHasNoOverlays() {
        assertEquals("", overlayPaths(null))
    }
}
