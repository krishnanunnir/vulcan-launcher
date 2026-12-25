package dev.vulcanlauncher

import dev.vulcanlauncher.home.HomeChromeInput
import dev.vulcanlauncher.home.Lifetime
import dev.vulcanlauncher.home.OverlayKind
import dev.vulcanlauncher.home.dockCoverTop
import dev.vulcanlauncher.home.drawerHomeProgress
import dev.vulcanlauncher.home.isIconCoveredByDock
import dev.vulcanlauncher.home.lightStatusIcons
import dev.vulcanlauncher.home.reconcileHomeChrome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeStateTest {
    @Test
    fun lightPanelsDarkenTheStatusIcons() {
        assertTrue(
            lightStatusIcons(
                1f,
                darkTheme = false,
                over = OverlayKind.FOLDER,
                housingDrawer = true,
                forceDark = false,
            ),
        )
        assertTrue(
            lightStatusIcons(
                1f,
                darkTheme = false,
                over = null,
                housingDrawer = false,
                forceDark = false,
            ),
        )
        // Under halfway, or a dark theme: light icons.
        assertFalse(
            lightStatusIcons(
                0.4f,
                darkTheme = false,
                over = OverlayKind.FOLDER,
                housingDrawer = false,
                forceDark = false,
            ),
        )
        assertFalse(
            lightStatusIcons(
                1f,
                darkTheme = true,
                over = OverlayKind.NOW,
                housingDrawer = false,
                forceDark = false,
            ),
        )
    }

    @Test
    fun darkScrimAndHousingDrawerKeepLightIcons() {
        assertFalse(
            lightStatusIcons(
                1f,
                darkTheme = false,
                over = OverlayKind.OVERVIEW,
                housingDrawer = false,
                forceDark = false,
            ),
        )
        assertFalse(
            lightStatusIcons(
                1f,
                darkTheme = false,
                over = null,
                housingDrawer = true,
                forceDark = false,
            ),
        )
        // The housing rule is the drawer's: a fullscreen panel over home darkens them, while a
        // popup/bottom folder
        // over the housing drawer leaves the dimmed dark strip above the sheet exposed (F236-17).
        assertFalse(
            lightStatusIcons(
                1f,
                darkTheme = false,
                over = OverlayKind.FOLDER,
                housingDrawer = true,
                forceDark = false,
                coversTop = false,
            ),
        )
        assertTrue(
            lightStatusIcons(
                1f,
                darkTheme = false,
                over = OverlayKind.RESIZE,
                housingDrawer = true,
                forceDark = false,
            ),
        )
        assertTrue(
            lightStatusIcons(
                0f,
                darkTheme = true,
                over = OverlayKind.OVERVIEW,
                housingDrawer = true,
                forceDark = true,
            ),
        )
    }

    @Test
    fun onlyTheOverviewUsesADarkScrim() {
        assertEquals(listOf(OverlayKind.OVERVIEW), OverlayKind.entries.filter { it.darkScrim })
    }

    @Test
    fun reachDeckKeepsHomeSharpAndFullBrightnessBehindReticle() {
        val s = reconcileHomeChrome(baseChrome().copy(overlayKind = OverlayKind.REACH))
        assertEquals(1f, s.contentAlpha)
        assertEquals(0f, s.depth)
        assertTrue(s.dockVisible)
        assertFalse(OverlayKind.REACH.darkScrim)
    }

    private fun baseChrome() =
        HomeChromeInput(
            dockEnabled = true,
            dockToggled = false,
            homeState = HomeState.NORMAL,
            overlayKind = null,
            nowProgress = 0f,
            drawerVisible = false,
            drawerProgress = 0f,
            drawerHandover = true,
            dragActive = false,
            menuOpen = false,
        )

    @Test
    fun normalHomeKeepsDockAndContentVisibleWithZeroDepth() {
        val s = reconcileHomeChrome(baseChrome())
        assertEquals(HomeState.NORMAL, s.reconciledHomeState)
        assertTrue(s.dockVisible)
        assertTrue(s.dockKeepSpace)
        assertEquals(1f, s.dockAndIndicatorAlpha)
        assertEquals(1f, s.contentAlpha)
        assertEquals(0f, s.contentTranslationXRatio)
        assertEquals(0f, s.contentTranslationYDp)
        assertEquals(0f, s.depth)
    }

    @Test
    fun strandedOverviewOrDragRecoversToNormalWhenMenuOrDragIsGone() {
        val fromOverview = reconcileHomeChrome(baseChrome().copy(homeState = HomeState.OVERVIEW, menuOpen = false))
        assertEquals(HomeState.NORMAL, fromOverview.reconciledHomeState)
        assertEquals(1f, fromOverview.dockAndIndicatorAlpha)

        val activeOverview = reconcileHomeChrome(baseChrome().copy(homeState = HomeState.OVERVIEW, menuOpen = true))
        assertEquals(HomeState.OVERVIEW, activeOverview.reconciledHomeState)
        assertEquals(0f, activeOverview.dockAndIndicatorAlpha)

        val fromDrag = reconcileHomeChrome(baseChrome().copy(homeState = HomeState.DRAG, dragActive = false))
        assertEquals(HomeState.NORMAL, fromDrag.reconciledHomeState)
        assertEquals(1f, fromDrag.dockAndIndicatorAlpha)
    }

    @Test
    fun drawerClosingOrGoneNeverClobbersOverviewOrNowContentVisibility() {
        val overviewWithDrawer =
            reconcileHomeChrome(
                baseChrome()
                    .copy(
                        overlayKind = OverlayKind.OVERVIEW,
                        drawerVisible = true,
                        drawerProgress = 0.2f,
                    ),
            )
        assertEquals(0f, overviewWithDrawer.contentAlpha)
        assertEquals(1f, overviewWithDrawer.depth)
        assertTrue(overviewWithDrawer.depthBlur)

        val nowWithDrawer =
            reconcileHomeChrome(
                baseChrome()
                    .copy(
                        overlayKind = OverlayKind.NOW,
                        nowProgress = 0.6f,
                        drawerVisible = true,
                        drawerProgress = 0.1f,
                    ),
            )
        assertEquals(0.4f, nowWithDrawer.contentAlpha, 1e-4f)
        assertEquals(0.12f, nowWithDrawer.contentTranslationXRatio, 1e-4f)
        assertEquals(0.6f, nowWithDrawer.depth, 1e-4f)
        assertFalse(nowWithDrawer.depthBlur)
    }

    @Test
    fun staleNowProgressDoesNotAffectNormalHomeOnceOverlayCloses() {
        val s = reconcileHomeChrome(baseChrome().copy(overlayKind = null, nowProgress = 0.9f))
        assertEquals(1f, s.contentAlpha)
        assertEquals(0f, s.contentTranslationXRatio)
        assertEquals(0f, s.depth)
    }

    @Test
    fun drawerHandoverHidesContentUntilGoneAndRestoresAtZero() {
        val mid = reconcileHomeChrome(baseChrome().copy(drawerVisible = true, drawerProgress = 0.15f))
        assertEquals(0.5f, drawerHomeProgress(0.15f), 1e-4f)
        assertEquals(0.5f, mid.contentAlpha, 1e-4f)
        assertEquals(-24f, mid.contentTranslationYDp, 1e-4f)
        assertEquals(0.5f, mid.depth, 1e-4f)

        val closed = reconcileHomeChrome(baseChrome().copy(drawerVisible = false, drawerProgress = 0.8f))
        assertEquals(1f, closed.contentAlpha)
        assertEquals(0f, closed.contentTranslationYDp)
        assertEquals(0f, closed.depth)
    }

    @Test
    fun toggledockPreservesSpaceForEnabledDockAndShowsDisabledDock() {
        val hidden = reconcileHomeChrome(baseChrome().copy(dockEnabled = true, dockToggled = true))
        assertFalse(hidden.dockVisible)
        assertTrue(hidden.dockKeepSpace)

        val shown = reconcileHomeChrome(baseChrome().copy(dockEnabled = false, dockToggled = true))
        assertTrue(shown.dockVisible)
        assertFalse(shown.dockKeepSpace)
    }

    @Test
    fun dockCoverTopSkipsUnlaidOutViewsAndRestoresIconsWhenDockHidden() {
        assertNull(
            dockCoverTop(
                dockOverlay = true,
                landscape = false,
                dockVisible = true,
                laidOut = false,
                dockBoxTop = 0,
                dockTopInBox = 0,
            ),
        )
        assertEquals(
            Int.MAX_VALUE,
            dockCoverTop(
                dockOverlay = true,
                landscape = false,
                dockVisible = false,
                laidOut = true,
                dockBoxTop = 1800,
                dockTopInBox = 0,
            ),
        )
        assertEquals(
            1820,
            dockCoverTop(
                dockOverlay = true,
                landscape = false,
                dockVisible = true,
                laidOut = true,
                dockBoxTop = 1800,
                dockTopInBox = 20,
            ),
        )
        assertTrue(isIconCoveredByDock(1900, 1820))
        assertFalse(isIconCoveredByDock(1700, 1820))
        assertFalse(isIconCoveredByDock(1900, Int.MAX_VALUE))
    }
}

class LifetimeTest {
    @Test
    fun boundWorkRunsWithinItsLifetime() {
        val l = Lifetime()
        var ran = 0
        val work = l.bind { ran++ }
        work()
        work()
        assertEquals(2, ran)
    }

    @Test
    fun aRebuildDropsWorkFromBefore() {
        val l = Lifetime()
        var stale = 0
        var fresh = 0
        val old = l.bind { stale++ }
        val alive = l.token()
        l.end()
        val now = l.bind { fresh++ }
        old()
        now()
        assertEquals(0, stale)
        assertEquals(1, fresh)
        assertFalse(alive())
        assertTrue(l.token()())
    }

    @Test
    fun everyRebuildEndsOneLifetime() {
        val l = Lifetime()
        val first = l.token()
        l.end()
        val second = l.token()
        l.end()
        assertFalse(first())
        assertFalse(second())
        assertEquals(2, l.generation)
    }
}
