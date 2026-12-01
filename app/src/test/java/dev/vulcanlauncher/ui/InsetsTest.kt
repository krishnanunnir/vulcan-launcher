package dev.vulcanlauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InsetsTest {
    @Test
    fun combineInsetsTakesEdgeMaximums() {
        val a = InsetsRect(left = 10, top = 80, right = 0, bottom = 48)
        val b = InsetsRect(left = 0, top = 64, right = 144, bottom = 96)
        assertEquals(InsetsRect(left = 10, top = 80, right = 144, bottom = 96), combineInsets(a, b))
        assertEquals(a, combineInsets(a, InsetsRect.ZERO))
    }

    @Test
    fun dockBehindNavRequiresNonFloatingPortraitWithoutBottomSearch() {
        assertTrue(
            dockBehindNav(
                dockBehindNav = true,
                dockOn = true,
                floatingDock = false,
                landscape = false,
                searchBar = "none",
            ),
        )
        assertTrue(
            dockBehindNav(
                dockBehindNav = true,
                dockOn = true,
                floatingDock = false,
                landscape = false,
                searchBar = "top",
            ),
        )
        assertFalse(
            dockBehindNav(
                dockBehindNav = false,
                dockOn = true,
                floatingDock = false,
                landscape = false,
                searchBar = "none",
            ),
        )
        assertFalse(
            dockBehindNav(
                dockBehindNav = true,
                dockOn = false,
                floatingDock = false,
                landscape = false,
                searchBar = "none",
            ),
        )
        assertFalse(
            dockBehindNav(
                dockBehindNav = true,
                dockOn = true,
                floatingDock = true,
                landscape = false,
                searchBar = "none",
            ),
        )
        assertFalse(
            dockBehindNav(
                dockBehindNav = true,
                dockOn = true,
                floatingDock = false,
                landscape = true,
                searchBar = "none",
            ),
        )
        assertFalse(
            dockBehindNav(
                dockBehindNav = true,
                dockOn = true,
                floatingDock = false,
                landscape = false,
                searchBar = "bottom",
            ),
        )
    }

    @Test
    fun threeButtonNavWithoutBehindNavPadsHomeContentAndKeepsDockBottomZero() {
        val nav = InsetsRect(left = 0, top = 96, right = 0, bottom = 144)
        val layout = computeHomeInsets(barInsets = nav, imeInsets = nav, behindNav = false, dropBarPad = 24)
        assertEquals(InsetsRect(0, 96, 0, 144), layout.content)
        assertEquals(0, layout.dockBottom)
        assertEquals(144, layout.drawerStableBottom)
        assertEquals(InsetsRect(0, 96, 0, 144), layout.drawer)
        assertEquals(InsetsRect(24, 120, 24, 24), layout.dropBar)
        assertEquals(InsetsRect(0, 96, 0, 144), layout.overlay)
    }

    @Test
    fun dockBehindNavMovesBottomPaddingFromContentToDock() {
        val nav = InsetsRect(left = 0, top = 96, right = 0, bottom = 72)
        val layout = computeHomeInsets(barInsets = nav, imeInsets = nav, behindNav = true, dropBarPad = 16)
        assertEquals(InsetsRect(0, 96, 0, 0), layout.content)
        assertEquals(72, layout.dockBottom)
        assertEquals(72, layout.drawerStableBottom)
        assertEquals(InsetsRect(0, 96, 0, 72), layout.drawer)
    }

    @Test
    fun imeExpandsDrawerAndOverlayWithoutMovingHomeOrDock() {
        val nav = InsetsRect(left = 0, top = 100, right = 0, bottom = 144)
        val ime = InsetsRect(left = 12, top = 100, right = 0, bottom = 920)
        val layout = computeHomeInsets(barInsets = nav, imeInsets = ime, behindNav = false, dropBarPad = 20)
        assertEquals(InsetsRect(12, 100, 0, 144), layout.content)
        assertEquals(0, layout.dockBottom)
        assertEquals(144, layout.drawerStableBottom)
        assertEquals(InsetsRect(12, 100, 0, 920), layout.drawer)
        assertEquals(InsetsRect(12, 100, 0, 920), layout.overlay)
        assertEquals(InsetsRect(32, 120, 20, 20), layout.dropBar)
    }

    @Test
    fun landscapeThreeButtonNavPropagatesSideInsetsEverywhere() {
        val landscapeNav = InsetsRect(left = 48, top = 0, right = 144, bottom = 0)
        val layout =
            computeHomeInsets(barInsets = landscapeNav, imeInsets = landscapeNav, behindNav = false, dropBarPad = 24)
        assertEquals(InsetsRect(48, 0, 144, 0), layout.content)
        assertEquals(InsetsRect(48, 0, 144, 0), layout.drawer)
        assertEquals(InsetsRect(72, 24, 168, 24), layout.dropBar)
    }

    @Test
    fun sheetWidthAndCenteredSideInsetsAvoidSquashingWideSheets() {
        assertEquals(1080, sheetWidthPx(boundsWidth = 1080, maxSheetWidthPx = 1920))
        assertEquals(1920, sheetWidthPx(boundsWidth = 2560, maxSheetWidthPx = 1920))
        assertEquals(1920, sheetWidthPx(boundsWidth = 0, maxSheetWidthPx = 1920))

        // Full-width phone sheet keeps nav/cutout side insets directly.
        assertEquals(
            0 to 144,
            centeredSheetSideInsets(boundsWidth = 1080, sheetWidth = 1080, leftInset = 0, rightInset = 144),
        )
        // Tablet centered sheet has large margins outside the sheet -> zero extra padding inside.
        assertEquals(
            0 to 0,
            centeredSheetSideInsets(boundsWidth = 2560, sheetWidth = 1920, leftInset = 80, rightInset = 144),
        )
        // Narrow landscape overlapping by 44px adds only the remaining overlap.
        assertEquals(
            0 to 44,
            centeredSheetSideInsets(boundsWidth = 2120, sheetWidth = 1920, leftInset = 60, rightInset = 144),
        )
    }

    @Test
    fun sheetMaxContentHeightCapsBelowStatusBarAndAboveBottomInsets() {
        assertEquals(2072, sheetMaxContentHeight(boundsHeight = 2400, topInset = 100, padTop = 60, padBottom = 168))
        assertEquals(1316, sheetMaxContentHeight(boundsHeight = 2400, topInset = 100, padTop = 60, padBottom = 924))
        assertEquals(0, sheetMaxContentHeight(boundsHeight = 400, topInset = 100, padTop = 60, padBottom = 500))
    }
}
