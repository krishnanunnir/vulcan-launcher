package dev.vulcanlauncher

import dev.vulcanlauncher.drawer.TabChipBounds
import dev.vulcanlauncher.drawer.drawerOpens
import dev.vulcanlauncher.drawer.drawerPageIndicatorStyle
import dev.vulcanlauncher.drawer.drawerUsesHandover
import dev.vulcanlauncher.drawer.layoutTabChips
import dev.vulcanlauncher.drawer.oneRow
import dev.vulcanlauncher.drawer.pagedTabSwipe
import dev.vulcanlauncher.drawer.swipeDuration
import dev.vulcanlauncher.drawer.swipedTab
import dev.vulcanlauncher.home.edgeFlipDirection
import dev.vulcanlauncher.home.indicatorSpacing
import dev.vulcanlauncher.home.pageLayerActive
import dev.vulcanlauncher.home.releasePage
import dev.vulcanlauncher.home.releaseVelocity
import dev.vulcanlauncher.home.rubberBand
import dev.vulcanlauncher.home.searchInk
import dev.vulcanlauncher.home.snapDuration
import dev.vulcanlauncher.home.unwrap
import dev.vulcanlauncher.home.wallpaperOffset
import dev.vulcanlauncher.home.wallpaperStep
import dev.vulcanlauncher.home.wrapSnapTarget
import dev.vulcanlauncher.model.DrawerSort
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.SortKey
import dev.vulcanlauncher.model.arranged
import dev.vulcanlauncher.model.drawerComparator
import dev.vulcanlauncher.model.frequentApps
import dev.vulcanlauncher.model.frequentShortcuts
import dev.vulcanlauncher.model.groupsOfApps
import dev.vulcanlauncher.model.tabApps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawerPullTest {
    @Test
    fun releaseOpensByDistanceOrFling() {
        assertTrue(drawerOpens(0.6f, 0f, 1000f)) // past halfway
        assertFalse(drawerOpens(0.4f, 0f, 1000f)) // short of halfway
        assertTrue(drawerOpens(0.1f, 1500f, 1000f)) // short pull, flung up
        assertFalse(drawerOpens(0.9f, -1500f, 1000f)) // nearly open, flung down
        assertTrue(drawerOpens(0.35f, 0f, 1000f, 0.3f)) // pulled up past 30%: opens
        assertFalse(drawerOpens(0.65f, 0f, 1000f, 0.7f)) // pulled down below 70%: closes
    }

    @Test
    fun releaseIsQuickerWhenFlungFaster() {
        assertEquals(200L, swipeDuration(0f, 0.5f)) // slow release: 400 ms per whole travel
        assertEquals(80L, swipeDuration(10f, 0.5f)) // 10 px/ms: five times quicker
        assertEquals(80L, swipeDuration(50f, 0.5f)) // never under 80 ms
        assertEquals(80L, swipeDuration(0f, 0f)) // a tiny remainder still counts as a fifth
    }
}

class PagingTest {
    @Test
    fun flingSettlesFromWhereTheFingerIs() {
        assertEquals(2, releasePage(1, 1.3f, -2000f, 500f)) // flung on toward the next page
        assertEquals(
            1,
            releasePage(1, 1.3f, 2000f, 500f),
        ) // short drag toward 2, flung back: home to 1, not past it to 0
        assertEquals(1, releasePage(1, 1.6f, 2000f, 500f)) // long drag toward 2, flung back: returns to 1
        assertEquals(0, releasePage(1, 1.0f, 2000f, 500f)) // flung from rest goes one page
        assertEquals(1, releasePage(0, 0.45f, 100f, 500f)) // slow release past 40%: on to the next page
        assertEquals(0, releasePage(0, 0.35f, 100f, 500f)) // slow release short of 40%: back
        assertEquals(0, releasePage(1, 0.55f, 100f, 500f)) // dragged back from 1 past 40%: on to 0
        assertEquals(0, releasePage(0, -0.1f, 100f, 500f)) // released in edge overscroll
    }

    @Test
    fun flingDuringSettleAdvancesFromTargetedPage() {
        // Settling 0 -> 1 (from=1), caught anywhere in (0, 1): a second forward fling moves on to 2.
        assertEquals(2, releasePage(1, 0.35f, -2000f, 500f, startPos = 0.35f))
        assertEquals(2, releasePage(1, 0.85f, -2000f, 500f, startPos = 0.65f))
        assertEquals(2, releasePage(1, 0.98f, -2000f, 500f, startPos = 0.98f))
        assertEquals(2, releasePage(1, 1.30f, -2000f, 500f, startPos = 0.65f))
        // Settling 2 -> 1 (from=1), caught in (1, 2): a second backward fling moves on to 0.
        assertEquals(0, releasePage(1, 1.45f, 2000f, 500f, startPos = 1.45f))
        assertEquals(0, releasePage(1, 1.15f, 2000f, 500f, startPos = 1.45f))
        // Reversing mid-settle: settling 0 -> 1 flung back returns to 0; dragged past 1 and flung back returns to 1.
        assertEquals(0, releasePage(1, 0.65f, 2000f, 500f, startPos = 0.65f))
        assertEquals(1, releasePage(1, 1.35f, 2000f, 500f, startPos = 0.65f))
        // Catching mid-settle and tapping (no drag, no fling) settles to the nearest page.
        assertEquals(1, releasePage(1, 0.55f, 0f, 500f, startPos = 0.55f))
        assertEquals(0, releasePage(1, 0.35f, 0f, 500f, startPos = 0.35f))
        // Slow drag more than a page: settles to the nearest page unless >40% past the crossed boundary.
        assertEquals(1, releasePage(0, 1.20f, 0f, 500f, startPos = 0f))
        assertEquals(2, releasePage(0, 1.45f, 0f, 500f, startPos = 0f))
    }

    @Test
    fun edgeFlipDirectionChecksZoneAndBounds() {
        assertEquals(0, edgeFlipDirection(500f, 1000, current = 1, count = 4, infinite = false))
        assertEquals(-1, edgeFlipDirection(50f, 1000, current = 1, count = 4, infinite = false))
        assertEquals(1, edgeFlipDirection(950f, 1000, current = 1, count = 4, infinite = false))
        // Non-infinite stops at the first and last page; infinite keeps turning across the seam.
        assertEquals(0, edgeFlipDirection(50f, 1000, current = 0, count = 4, infinite = false))
        assertEquals(0, edgeFlipDirection(950f, 1000, current = 3, count = 4, infinite = false))
        assertEquals(-1, edgeFlipDirection(50f, 1000, current = 0, count = 4, infinite = true))
        assertEquals(1, edgeFlipDirection(950f, 1000, current = 3, count = 4, infinite = true))
        // Single page or unlaid-out width never flips.
        assertEquals(0, edgeFlipDirection(950f, 1000, current = 0, count = 1, infinite = true))
        assertEquals(0, edgeFlipDirection(0f, 0, current = 0, count = 4, infinite = true))
    }

    @Test
    fun releaseVelocityRecoversUnseenJumpOnUp() {
        // Real fling already tracked by VelocityTracker: kept untouched.
        assertEquals(-3000f, releaseVelocity(-3000f, 500f, -10f, 16L, 42), 0.1f)
        // Real slow drag that paused before lifting: unseen jump is tiny, so 0 velocity is kept.
        assertEquals(0f, releaseVelocity(0f, 500f, -5f, 100L, 42), 0.1f)
        // Injected swipe with 0 MOVEs or a t=0 MOVE at downX: VelocityTracker saw 0, UP jumped -650 px in 60 ms.
        assertEquals(-650f * 1000f / 60f, releaseVelocity(0f, 500f, -650f, 60L, 42), 1f)
    }

    @Test
    fun wrappingReleaseUsesTheAdjacentSlotAndCanReverse() {
        assertEquals(-1, releasePage(0, -0.55f, 0f, 500f))
        assertEquals(4, releasePage(3, 3.55f, 0f, 500f))
        assertEquals(0, releasePage(0, -0.55f, -900f, 500f))
        assertEquals(3, releasePage(3, 3.55f, 900f, 500f))
    }

    @Test
    fun interruptedWrapIsReadNearWhereThePageGoes() {
        // 4 pages of 1000 px. A wrap back from page 0 stopped at -999 (page 3 borrowed) heads for page 2 the short way.
        assertEquals(3001, unwrap(-999, 2000, 4, 1000))
        // A wrap on from page 3 stopped at 3999 (page 0 borrowed) heads for page 1 forward from just before 0.
        assertEquals(-1, unwrap(3999, 1000, 4, 1000))
        // Wrapping on in the same direction keeps the borrowed side.
        assertEquals(-999, unwrap(-999, -1000, 4, 1000))
        assertEquals(3999, unwrap(3999, 4000, 4, 1000))
        // Settling back on the page it left, or anywhere inside the pages: unchanged.
        assertEquals(-300, unwrap(-300, 0, 4, 1000))
        assertEquals(1500, unwrap(1500, 3000, 4, 1000))
        // 2 pages: the second swipe back from 1 (reached by wrapping back from 0) starts just past page 1, not at -999.
        assertEquals(1001, unwrap(-999, 1000, 2, 1000))
    }

    /**
     * #351: wrapping settles already past the seam animate straight to canonical end so no final jump blanks a frame.
     */
    @Test
    fun wrapSnapTargetEliminatesFinalJumpOncePastSeam() {
        // 5 pages (0..4) of 1000 px: forward wrap past page 4 (4300) toward slot 5 (current 0) unwraps to -700 -> 0.
        assertEquals(-700 to 0, wrapSnapTarget(4300, slot = 5, current = 0, count = 5, width = 1000))
        // Backward wrap past page 0 (-300) toward slot -1 (current 4) unwraps to 4700 -> 4000.
        assertEquals(4700 to 4000, wrapSnapTarget(-300, slot = -1, current = 4, count = 5, width = 1000))
        // 2 pages: both wrap directions settle directly to canonical 0 or 1000.
        assertEquals(-700 to 0, wrapSnapTarget(1300, slot = 2, current = 0, count = 2, width = 1000))
        assertEquals(1700 to 1000, wrapSnapTarget(-300, slot = -1, current = 1, count = 2, width = 1000))
        // Reverse fling started inside interior (scrollX=50, slot=-1): keeps slotX=-1000 so page 1 exits cleanly first.
        assertEquals(50 to -1000, wrapSnapTarget(50, slot = -1, current = 4, count = 5, width = 1000))
        // Non-wrap interior settle unchanged.
        assertEquals(1300 to 2000, wrapSnapTarget(1300, slot = 2, current = 2, count = 5, width = 1000))
    }

    @Test
    fun snapTakesLongerWhenSlower() {
        assertEquals(750L, snapDuration(500, 1000, 100f, 250f, 1500f)) // slow release: fixed 750 ms
        assertTrue(
            snapDuration(500, 1000, 2000f, 250f, 1500f) > snapDuration(500, 1000, 6000f, 250f, 1500f),
        ) // faster fling, quicker snap
        assertEquals(
            snapDuration(500, 1000, 300f, 250f, 1500f),
            snapDuration(500, 1000, 1500f, 250f, 1500f),
        ) // floored at the minimum snap speed
        // Wide/tablet screens never exceed 750 ms.
        assertTrue(snapDuration(1500, 3000, 1500f, 250f, 1500f) <= 750L)
        assertEquals(0, dev.vulcanlauncher.ui.semBlurStep(0))
        assertEquals(1, dev.vulcanlauncher.ui.semBlurStep(3))
        assertEquals(16, dev.vulcanlauncher.ui.semBlurStep(23))
        assertEquals(
            dev.vulcanlauncher.home.NOW_CARD_MAX / dev.vulcanlauncher.home.NOW_CARD_STEP,
            dev.vulcanlauncher.home.nowCardSteps(5000f, 48),
        )
    }

    @Test
    fun overscrollResistsAndStopsAtTheLimit() {
        assertEquals(0f, rubberBand(0f, 100f), 0f)
        assertTrue(rubberBand(50f, 100f) in 1f..50f)
        assertTrue(rubberBand(10_000f, 100f) < 100f)
        assertEquals(-rubberBand(50f, 100f), rubberBand(-50f, 100f), 0f)
    }

    /** #279: the hardware-layer band has hysteresis, so a page crossing |o|=1 mid-swipe never toggles its layer. */
    @Test
    fun pageLayerHysteresisPreventsMidSwipeToggling() {
        // Not moving, or a simple effect: no layer regardless of position.
        assertFalse(pageLayerActive(useLayer = false, offset = 0f, wasActive = false))
        assertFalse(pageLayerActive(useLayer = false, offset = 0f, wasActive = true))
        // A page on screen or just entering takes a layer.
        assertTrue(pageLayerActive(useLayer = true, offset = 0f, wasActive = false))
        assertTrue(pageLayerActive(useLayer = true, offset = 0.5f, wasActive = false))
        assertTrue(pageLayerActive(useLayer = true, offset = -0.99f, wasActive = false))
        // A page at exactly 1.0 (the old boundary) does not enter from outside.
        assertFalse(pageLayerActive(useLayer = true, offset = 1f, wasActive = false))
        assertFalse(pageLayerActive(useLayer = true, offset = -1f, wasActive = false))
        // Once active, a page keeps its layer well past 1.0 — through the whole swipe to the next page.
        assertTrue(pageLayerActive(useLayer = true, offset = 1f, wasActive = true))
        assertTrue(pageLayerActive(useLayer = true, offset = -1f, wasActive = true))
        assertTrue(pageLayerActive(useLayer = true, offset = 1.49f, wasActive = true))
        assertTrue(pageLayerActive(useLayer = true, offset = -1.49f, wasActive = true))
        // Only past the exit band does an active page drop its layer.
        assertFalse(pageLayerActive(useLayer = true, offset = 1.5f, wasActive = true))
        assertFalse(pageLayerActive(useLayer = true, offset = -1.5f, wasActive = true))
        assertFalse(pageLayerActive(useLayer = true, offset = 2f, wasActive = true))
        // Simulate a full swipe from page 0 to page 1: neither page toggles mid-gesture.
        // Crossing scrollX == width while still dragging or animating keeps scroll active (#279).
        assertTrue(
            dev.vulcanlauncher.home.workspaceScrollActive(
                dragging = true,
                animating = false,
                scrollX = 1000,
                width = 1000,
            ),
        )
        assertTrue(
            dev.vulcanlauncher.home.workspaceScrollActive(
                dragging = false,
                animating = true,
                scrollX = 1000,
                width = 1000,
            ),
        )
        assertTrue(
            dev.vulcanlauncher.home.workspaceScrollActive(
                dragging = false,
                animating = false,
                scrollX = 500,
                width = 1000,
            ),
        )
        assertFalse(
            dev.vulcanlauncher.home.workspaceScrollActive(
                dragging = false,
                animating = false,
                scrollX = 1000,
                width = 1000,
            ),
        )
        // Outgoing page 0: o goes 0 → -1. Stays active throughout (entered at 0, -1 < 1.5 exit).
        var outgoingActive = pageLayerActive(useLayer = true, offset = 0f, wasActive = false)
        assertTrue(outgoingActive)
        for (step in 1..10) {
            val o = -step / 10f
            val nowActive = pageLayerActive(useLayer = true, offset = o, wasActive = outgoingActive)
            assertEquals("outgoing page at o=$o", outgoingActive, nowActive)
            outgoingActive = nowActive
        }
        // Incoming page 1: o goes 1 → 0. Enters once when o drops below 1.0, then stays.
        var incomingActive = pageLayerActive(useLayer = true, offset = 1f, wasActive = false)
        assertFalse(incomingActive) // at rest at o=1, no layer yet
        var toggles = 0
        for (step in 1..10) {
            val o = 1f - step / 10f
            val nowActive = pageLayerActive(useLayer = true, offset = o, wasActive = incomingActive)
            if (nowActive != incomingActive) toggles++
            incomingActive = nowActive
        }
        assertEquals("incoming page toggles at most once", 1, toggles)
        assertTrue(incomingActive) // ends active on screen
    }

    @Test
    fun wallpaperThatDoesNotScrollStaysAsPicked() {
        // One page, or scrolling off: the system's own default edge, where the picker framed it (#253).
        assertEquals(0f, wallpaperOffset(0f, 1, "on", rtl = false), 0f)
        assertEquals(1f, wallpaperOffset(0f, 1, "on", rtl = true), 0f)
        assertEquals(0f, wallpaperOffset(0f, 1, "reverse", rtl = false), 0f)
        assertEquals(0f, wallpaperOffset(2f, 5, "off", rtl = false), 0f)
        // One page is not two: no step.
        assertEquals(0f, wallpaperStep(1), 0f)
        assertEquals(0f, wallpaperStep(0), 0f)
    }

    @Test
    fun wallpaperScrollsAcrossThePages() {
        assertEquals(0f, wallpaperOffset(0f, 3, "on", rtl = false), 0f)
        assertEquals(0.5f, wallpaperOffset(1f, 3, "on", rtl = false), 0f)
        assertEquals(1f, wallpaperOffset(2f, 3, "on", rtl = false), 0f)
        assertEquals(0.75f, wallpaperOffset(0.5f, 3, "reverse", rtl = false), 0f)
        // Overscroll past an end holds the edge.
        assertEquals(1f, wallpaperOffset(2.4f, 3, "on", rtl = false), 0f)
        assertEquals(0.5f, wallpaperStep(3), 0f)
    }
}

class SwipedTabTest {
    @org.junit.Test
    fun neighbours() {
        val keys = listOf("", "work", "Games")
        org.junit.Assert.assertEquals("work", swipedTab(keys, "", true))
        org.junit.Assert.assertEquals("", swipedTab(keys, "work", false))
        org.junit.Assert.assertEquals("", swipedTab(keys, "Games", true))
        org.junit.Assert.assertEquals("Games", swipedTab(keys, "", false))
        org.junit.Assert.assertNull(swipedTab(listOf(""), "", true))
        org.junit.Assert.assertNull(swipedTab(emptyList(), "", true))
        // Without wrapping, the ends stop.
        org.junit.Assert.assertNull(swipedTab(keys, "Games", true, wrap = false))
        org.junit.Assert.assertNull(swipedTab(keys, "", false, wrap = false))
        org.junit.Assert.assertEquals("work", swipedTab(keys, "", true, wrap = false))
    }

    @org.junit.Test
    fun pagedSwipeCrossesTabsAndSetsLandingPage() {
        val keys = listOf("", "work", "Games")
        // LTR: swipeLeft past last page → next tab (first page); swipeRight past first page → previous tab (last page)
        org.junit.Assert.assertEquals("work" to true, pagedTabSwipe(keys, "", "swipeLeft", rtl = false, wrap = false))
        org.junit.Assert.assertEquals("" to false, pagedTabSwipe(keys, "work", "swipeRight", rtl = false, wrap = false))
        // Without wrap, edges stop.
        org.junit.Assert.assertNull(pagedTabSwipe(keys, "Games", "swipeLeft", rtl = false, wrap = false))
        org.junit.Assert.assertNull(pagedTabSwipe(keys, "", "swipeRight", rtl = false, wrap = false))
        // With wrap, edges wrap round.
        org.junit.Assert.assertEquals("" to true, pagedTabSwipe(keys, "Games", "swipeLeft", rtl = false, wrap = true))
        org.junit.Assert.assertEquals("Games" to false, pagedTabSwipe(keys, "", "swipeRight", rtl = false, wrap = true))
        // RTL reverses tab order while preserving visual landing page (leftmost vs rightmost).
        org.junit.Assert.assertEquals("" to true, pagedTabSwipe(keys, "work", "swipeLeft", rtl = true, wrap = false))
        org.junit.Assert.assertEquals("work" to false, pagedTabSwipe(keys, "", "swipeRight", rtl = true, wrap = false))
        // Single tab or unrelated gesture is ignored.
        org.junit.Assert.assertNull(pagedTabSwipe(listOf(""), "", "swipeLeft"))
        org.junit.Assert.assertNull(pagedTabSwipe(keys, "", "swipeUp"))
    }

    @org.junit.Test
    fun glassDrawerHandsHomeOverWhenNotBlurred() {
        // Opaque grid/list/pages always hand home over.
        org.junit.Assert.assertTrue(
            drawerUsesHandover(housing = false, glass = false, viewBlur = false, blurOn = false, api = 35),
        )
        // Housing sheet keeps dimmed home visible above its top edge.
        org.junit.Assert.assertFalse(
            drawerUsesHandover(housing = true, glass = false, viewBlur = false, blurOn = false, api = 35),
        )
        // Glass without blur (blur off or API < 31) hands home over so sharp icons don't ghost behind the tint.
        org.junit.Assert.assertTrue(
            drawerUsesHandover(housing = false, glass = true, viewBlur = false, blurOn = false, api = 35),
        )
        org.junit.Assert.assertTrue(
            drawerUsesHandover(housing = false, glass = true, viewBlur = false, blurOn = true, api = 30),
        )
        // Glass with Samsung viewBlur or API 31+ RenderEffect blur keeps blurred home behind.
        org.junit.Assert.assertFalse(
            drawerUsesHandover(housing = false, glass = true, viewBlur = true, blurOn = true, api = 35),
        )
        org.junit.Assert.assertFalse(
            drawerUsesHandover(housing = false, glass = true, viewBlur = false, blurOn = true, api = 35),
        )
    }
}

class DrawerPageIndicatorTest {
    @Test
    fun styleFollowsHomeSettingWithSignalFallback() {
        assertEquals("plain", drawerPageIndicatorStyle("plain"))
        assertEquals("signal", drawerPageIndicatorStyle("signal"))
        assertEquals("dots", drawerPageIndicatorStyle("dots"))
        assertEquals("line", drawerPageIndicatorStyle("line"))
        assertEquals("signal", drawerPageIndicatorStyle("none"))
        assertEquals("signal", drawerPageIndicatorStyle(""))
    }

    @Test
    fun spacingStaysNominalOnFewPagesAndClampsMonotonicallyOnMany() {
        val d = 3f // 360 dp phone = 1080 px; avail = 328 dp = 984 px
        val w = 360 * d

        // 2 and 10 pages fit comfortably at default spacing.
        for (n in listOf(2, 10)) {
            val s = indicatorSpacing(w, n, d)
            assertEquals(24 * d, s.lineSeg, 0.01f)
            assertEquals(14 * d, s.dotStep, 0.01f)
            assertEquals(6 * d, s.pillGap, 0.01f)
        }

        // 20, 30 and 60 pages shrink monotonically without overflowing or jumping back up.
        val s20 = indicatorSpacing(w, 20, d)
        val s30 = indicatorSpacing(w, 30, d)
        val s60 = indicatorSpacing(w, 60, d)
        assertTrue(s20.lineSeg * 20 <= w - 32 * d + 0.01f)
        assertTrue(s30.lineSeg < s20.lineSeg)
        assertTrue(s30.dotStep * 29 <= w - 32 * d + 0.01f)
        assertTrue(s30.pillGap in 0f..(6 * d))
        assertTrue(s60.lineSeg < s30.lineSeg)
        assertTrue(s60.dotStep < s30.dotStep)
        assertEquals(0f, s60.pillGap, 0.01f)
    }
}

class ManualOrderTest {
    private fun eq(expected: Any?, actual: Any?) = org.junit.Assert.assertEquals(expected, actual)

    @org.junit.Test
    fun manualSortUsesRankThenLabels() {
        val keys =
            listOf(SortKey("Zulu", 0, 0, 0), SortKey("Bravo", 0, 0), SortKey("Mike", 0, 0, 1), SortKey("Alpha", 0, 0))
        eq(
            listOf("Zulu", "Mike", "Alpha", "Bravo"),
            keys.sortedWith(drawerComparator(DrawerSort.MANUAL, java.util.Locale.ENGLISH)).map { it.label },
        )
    }

    @org.junit.Test
    fun tabOnlyFiltersTheOrderItIsGiven() {
        // The order is drawerList's (DrawerOrderTest.tabGroupRanksAreItsOwnList); tabApps only picks the tab's apps.
        val groups = listOf(Group("T", GroupType.TAB, listOf("c", "a", "x", "b")))
        val all = listOf("a", "b", "c")
        eq(listOf("a", "b", "c"), tabApps(all, groups, "T", emptySet(), true, emptySet(), false))
        eq(listOf("b", "c"), tabApps(all, groups, "T", setOf("a"), true, emptySet(), false))
    }

    @org.junit.Test
    fun arrangingKeepsTheRestBehind() {
        eq(listOf("c", "a", "b", "x"), arranged(listOf("a", "x", "b", "c"), listOf("c", "a", "b")))
        eq(listOf("b", "a"), arranged(emptyList(), listOf("b", "a")))
    }

    @org.junit.Test
    fun favouritesReplaceMostUsed() {
        val used = mapOf("a" to 5, "b" to 9, "c" to 0, "h" to 20)
        val shown = { k: String -> k != "h" && k != "gone" }
        eq(listOf("b", "a"), frequentApps(emptyList(), used, shown, 4))
        eq(listOf("c", "a"), frequentApps(listOf("c", "gone", "a"), used, shown, 4))
        eq(listOf("c"), frequentApps(listOf("c", "a"), used, shown, 1))
        eq(listOf("b", "a"), frequentApps(listOf("gone"), used, shown, 4))
        // "Don't suggest" keeps an app out of the most used, never out of the favourites.
        eq(listOf("a"), frequentApps(emptyList(), used, shown, 4, kept = setOf("b")))
        eq(listOf("c", "a"), frequentApps(listOf("c", "a"), used, shown, 4, kept = setOf("a")))
    }

    @Test
    fun searchShowsOneRowOfApps() {
        val apps = listOf("a", "b", "c", "d", "e", "f")
        eq(listOf("a", "b", "c", "+3"), oneRow(apps, 4, false) { "+$it" })
        eq(apps, oneRow(apps, 4, true) { "+$it" })
        eq(listOf("a", "b"), oneRow(listOf("a", "b"), 4, false) { "+$it" })
        eq(listOf("a", "b", "c", "d"), oneRow(listOf("a", "b", "c", "d"), 4, false) { "+$it" })
    }

    @Test
    fun suggestedShortcutsAreTheMostUsedOnes() {
        val used =
            mapOf(
                "shortcut:com.mail/compose/0" to 3,
                "shortcut:com.web/new/tab/0" to 7, // an id may hold a "/"
                "shortcut:com.hidden/x/0" to 9,
                "shortcut:com.mail/inbox/10" to 4, // the work profile's mail isn't shown
                "shortcut:com.mail/never/0" to 0,
                "com.mail/com.mail.Main/0" to 50, // an app, not a shortcut
            )
        val shown = { pkg: String, user: Long -> pkg != "com.hidden" && user == 0L }
        eq(listOf("shortcut:com.web/new/tab/0", "shortcut:com.mail/compose/0"), frequentShortcuts(used, shown))
        eq(listOf("shortcut:com.mail/compose/0"), frequentShortcuts(used, shown, setOf("shortcut:com.web/new/tab/0")))
    }

    @org.junit.Test
    fun otherGroupsOfEachApp() {
        val groups =
            listOf(
                Group("A", GroupType.TAB, listOf("x", "y")),
                Group("B", GroupType.FOLDER, listOf("x")),
                Group("C", GroupType.TAB, listOf("z")),
            )
        eq(mapOf("x" to listOf("A", "B"), "y" to listOf("A"), "z" to listOf("C")), groupsOfApps(groups, null))
        eq(mapOf("x" to listOf("B"), "z" to listOf("C")), groupsOfApps(groups, "A"))
    }
}

class DrawerTabsLayoutTest {
    @Test
    fun scrollModeCentersWhenChipsFitAndScrollsWhenOverflowing() {
        // Two 100px chips + 20px gap = 220px inside 500px (with 20px start/end padding -> 460px inner, offset = 120).
        val fit = layoutTabChips(listOf(100, 100), 500, 20, 20, 0, 10, 20, 40, wrap = false, rtl = false)
        assertEquals(500, fit.width)
        assertEquals(50, fit.height)
        assertEquals(listOf(TabChipBounds(140, 0, 240, 40), TabChipBounds(260, 0, 360, 40)), fit.chips)
        assertEquals(fit.chips.first().left, fit.width - fit.chips.last().right)

        // Overflowing chips keep fixed widths and start at paddingStart so HorizontalScrollView scrolls from edge to
        // edge.
        val overflow = layoutTabChips(listOf(200, 200, 200), 500, 20, 20, 0, 10, 20, 40, wrap = false, rtl = false)
        assertEquals(680, overflow.width)
        assertEquals(
            listOf(TabChipBounds(20, 0, 220, 40), TabChipBounds(240, 0, 440, 40), TabChipBounds(460, 0, 660, 40)),
            overflow.chips,
        )

        // RTL mirrors around the strip width without changing chip widths.
        val fitRtl = layoutTabChips(listOf(120, 80), 500, 20, 20, 0, 10, 20, 40, wrap = false, rtl = true)
        assertEquals(listOf(TabChipBounds(240, 0, 360, 40), TabChipBounds(140, 0, 220, 40)), fitRtl.chips)
    }

    @Test
    fun wrapModeCentersEachRowAndPreservesChipWidths() {
        // Single row fits: centered.
        val oneRow = layoutTabChips(listOf(100, 100), 500, 20, 20, 4, 8, 20, 40, wrap = true, rtl = false)
        assertEquals(500, oneRow.width)
        assertEquals(52, oneRow.height)
        assertEquals(listOf(TabChipBounds(140, 4, 240, 44), TabChipBounds(260, 4, 360, 44)), oneRow.chips)

        // Multiple rows: innerWidth = 300; [140, 140] fits row 1 (total 300 -> offset 0), [100] wraps to row 2
        // (centered).
        val twoRows = layoutTabChips(listOf(140, 140, 100), 340, 20, 20, 0, 8, 20, 40, wrap = true, rtl = false)
        assertEquals(340, twoRows.width)
        assertEquals(108, twoRows.height)
        assertEquals(
            listOf(
                TabChipBounds(20, 0, 160, 40),
                TabChipBounds(180, 0, 320, 40),
                TabChipBounds(120, 60, 220, 100),
            ),
            twoRows.chips,
        )

        // RTL wrap keeps each chip's width and centers each row from right to left.
        val twoRowsRtl = layoutTabChips(listOf(140, 100, 80), 340, 20, 20, 0, 8, 20, 40, wrap = true, rtl = true)
        assertEquals(
            listOf(
                TabChipBounds(160, 0, 300, 40),
                TabChipBounds(40, 0, 140, 40),
                TabChipBounds(130, 60, 210, 100),
            ),
            twoRowsRtl.chips,
        )
    }

    @Test
    fun searchBarInkReadsOnItsColour() {
        assertEquals(0xFF2A2A28.toInt(), searchInk(0xFFFFFFFF.toInt(), 0x11111111)) // a light bar: dark ink
        assertEquals(-1, searchInk(0xFF202020.toInt(), 0x11111111)) // a dark bar: white ink
        assertEquals(0x11111111, searchInk(0x40FFFFFF, 0x11111111)) // see-through: the ink of what is behind
        assertEquals(0x11111111, searchInk(0x80FFFFFF.toInt(), 0x11111111)) // 50% alpha stays see-through
    }
}
