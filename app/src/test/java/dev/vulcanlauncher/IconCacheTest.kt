package dev.vulcanlauncher

import dev.vulcanlauncher.icons.ALLOY_PKG
import dev.vulcanlauncher.icons.SAMSUNG_THEMEPARK_ICONS_DIR
import dev.vulcanlauncher.icons.apkSourcePath
import dev.vulcanlauncher.icons.cachedFileMtime
import dev.vulcanlauncher.icons.cachedFileStamp
import dev.vulcanlauncher.icons.configThemeToken
import dev.vulcanlauncher.icons.iconStamp
import dev.vulcanlauncher.icons.isOpaqueOemThemeBroadcast
import dev.vulcanlauncher.icons.isSamsungThemePark
import dev.vulcanlauncher.icons.overlayPaths
import dev.vulcanlauncher.icons.packCustomVersion
import dev.vulcanlauncher.icons.parseOverlayDumpPaths
import dev.vulcanlauncher.icons.themeParkIconPaths
import dev.vulcanlauncher.icons.themeParkIconStamp
import dev.vulcanlauncher.icons.themeParkOverlayDigest
import dev.vulcanlauncher.model.ICON_PRIORITY_PREFETCH
import dev.vulcanlauncher.model.ICON_PRIORITY_VISIBLE
import dev.vulcanlauncher.model.ICON_PRIORITY_WARM
import dev.vulcanlauncher.model.MemoryTier
import dev.vulcanlauncher.model.compareIconTasks
import dev.vulcanlauncher.model.memoryBudget
import java.io.File
import java.nio.file.Files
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

    @Test
    fun parseOverlayDumpPathsExtractsBothOverlayPathsAndResourceDirs() {
        val dump =
            "resourceDirs=[/product/overlay/Nav.apk, /vendor/overlay/Accent.apk];" +
                "overlayPaths=[/data/resource-cache/a.frro];"
        assertEquals(
            listOf("/product/overlay/Nav.apk", "/vendor/overlay/Accent.apk", "/data/resource-cache/a.frro"),
            parseOverlayDumpPaths(dump),
        )
        assertEquals(emptyList<String>(), parseOverlayDumpPaths(""))
        assertEquals(emptyList<String>(), parseOverlayDumpPaths("overlayPaths=[];"))
    }

    @Test
    fun samsungThemeParkPathsAndPerAppStampMatchFrameworkLookup() {
        assertTrue(isSamsungThemePark("com.samsung.android.themedesigner.go.icon_123"))
        assertFalse(isSamsungThemePark("com.example.galaxytheme.appicon"))
        assertFalse(isSamsungThemePark(""))
        assertFalse(isSamsungThemePark(null))

        val cls = "com.example.MainActivity"
        val hash = Integer.toHexString(cls.hashCode()).lowercase(java.util.Locale.US)
        val paths = themeParkIconPaths("com.example", cls)
        assertEquals(
            listOf(
                "${SAMSUNG_THEMEPARK_ICONS_DIR}com.example-$hash.png",
                "${SAMSUNG_THEMEPARK_ICONS_DIR}com.example.png",
            ),
            paths,
        )
        assertEquals(listOf("${SAMSUNG_THEMEPARK_ICONS_DIR}com.example.png"), themeParkIconPaths("com.example", ""))

        // Activity-specific PNG wins over package fallback; in-place edit changes stamp; deletion clears stamp.
        val files = HashMap<String, String>()
        assertEquals("", themeParkIconStamp("com.example", cls) { files[it].orEmpty() })

        files[paths[1]] = "100:500"
        val pkgFallback = themeParkIconStamp("com.example", cls) { files[it].orEmpty() }
        assertEquals("${paths[1]}@100:500", pkgFallback)

        files[paths[1]] = "200:512"
        assertNotEquals(pkgFallback, themeParkIconStamp("com.example", cls) { files[it].orEmpty() })

        files[paths[0]] = "300:600"
        assertEquals("${paths[0]}@300:600", themeParkIconStamp("com.example", cls) { files[it].orEmpty() })

        files.clear()
        assertEquals("", themeParkIconStamp("com.example", cls) { files[it].orEmpty() })
    }

    @Test
    fun themeParkOverlayDigestDetectsInPlaceSingleIconEditsAndStateChanges() {
        val root = Files.createTempDirectory("tp-test").toFile()
        try {
            val state = File(root, "state_applied.txt")
            val icons = File(root, "icons").apply { mkdirs() }
            val d0 = themeParkOverlayDigest(state, icons)

            state.writeText("{\"v\":1}")
            val d1 = themeParkOverlayDigest(state, icons)
            assertNotEquals("state file added", d0, d1)

            val iconFile = File(icons, "com.example.app.png")
            iconFile.writeBytes(byteArrayOf(1, 2, 3, 4))
            val d2 = themeParkOverlayDigest(state, icons)
            assertNotEquals("icon added", d1, d2)

            // Overwriting the same filename in place (as Theme Park does on single-icon edits) changes length/mtime.
            iconFile.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6))
            iconFile.setLastModified(iconFile.lastModified() + 2000L)
            val d3 = themeParkOverlayDigest(state, icons)
            assertNotEquals("icon overwritten in place", d2, d3)

            // Stable when nothing changed.
            assertEquals(d3, themeParkOverlayDigest(state, icons))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun configThemeTokenExtractsAssetsAndOemThemeSequencesOnly() {
        val base = "{1.0 ?mcc ?mnc [en_US] sw411dp as.4 s.12 fv=0 themeSeq=2}"
        assertEquals("as.4|themeSeq=2", configThemeToken(base))
        assertNotEquals(
            configThemeToken(base),
            configThemeToken("{1.0 ?mcc ?mnc [en_US] sw411dp as.4 s.12 fv=0 themeSeq=3}"),
        )
        assertEquals("as.1|themeChanged=7", configThemeToken("{1.0 as.1 extra={themeChanged=7}}"))
        assertEquals("", configThemeToken("{1.0 ?mcc ?mnc [en_US] sw411dp}"))
    }

    @Test
    fun opaqueOemThemeBroadcastMatchesDeviceVendorOnly() {
        assertTrue(isOpaqueOemThemeBroadcast("miui.intent.action.ACTION_THEME_CHANGED", "Xiaomi"))
        assertTrue(isOpaqueOemThemeBroadcast("miui.intent.action.ACTION_THEME_CHANGED", "POCO"))
        assertFalse(isOpaqueOemThemeBroadcast("miui.intent.action.ACTION_THEME_CHANGED", "Samsung"))
        assertTrue(isOpaqueOemThemeBroadcast("com.huawei.android.ACTION_THEME_CHANGED", "HONOR"))
        assertFalse(isOpaqueOemThemeBroadcast("com.huawei.android.ACTION_THEME_CHANGED", "Google"))
        assertTrue(isOpaqueOemThemeBroadcast("oplus.intent.action.SKIN_CHANGED", "OnePlus"))
        assertTrue(isOpaqueOemThemeBroadcast("oppo.intent.action.SKIN_CHANGED", "realme"))
        assertFalse(isOpaqueOemThemeBroadcast("oplus.intent.action.SKIN_CHANGED", "Samsung"))
        assertFalse(isOpaqueOemThemeBroadcast("com.samsung.android.theme.themecenter.THEME_APPLY", "Samsung"))
    }

    @Test
    fun cachedFileStampSkipsNullOrEmptyAndMemoizes() {
        val cache = java.util.concurrent.ConcurrentHashMap<String, String>()
        var calls = 0
        assertEquals(
            "",
            cachedFileStamp(cache, null) {
                ++calls
                "1:2"
            },
        )
        assertEquals(
            "",
            cachedFileStamp(cache, "") {
                ++calls
                "1:2"
            },
        )
        assertEquals(0, calls)
        assertEquals(
            "10:20",
            cachedFileStamp(cache, "/x.png") {
                ++calls
                "10:20"
            },
        )
        assertEquals(
            "10:20",
            cachedFileStamp(cache, "/x.png") {
                ++calls
                "99:99"
            },
        )
        assertEquals(1, calls)
    }

    @Test
    fun packCustomVersionIncludesAlloyRevision() {
        assertEquals("100/2", packCustomVersion("com.example.pack", "100/2", "rev9"))
        assertEquals("100/2/rev9", packCustomVersion(ALLOY_PKG, "100/2", "rev9"))
        assertNotEquals(
            packCustomVersion(ALLOY_PKG, "100/2", "rev1"),
            packCustomVersion(ALLOY_PKG, "100/2", "rev2"),
        )
        assertEquals("100/2/", packCustomVersion(ALLOY_PKG, "100/2", null))
    }
}
