package dev.vulcanlauncher.drawer

import org.junit.Assert.assertEquals
import org.junit.Test

class DrawerCellHeightTest {
    @Test
    fun reconstructsFullCellHeightWhenMeasuredWithImeOpen() {
        assertEquals(
            320,
            drawerCellHeight(gridHeight = 1600, imeInset = 0, paddingTop = 0, paddingBottom = 0, rows = 5),
        )
        assertEquals(
            300,
            drawerCellHeight(gridHeight = 1600, imeInset = 0, paddingTop = 40, paddingBottom = 60, rows = 5),
        )
        // Reopened directly into search while IME reduces gridHeight by 900px: compensates with imeInset.
        assertEquals(
            320,
            drawerCellHeight(gridHeight = 700, imeInset = 900, paddingTop = 0, paddingBottom = 0, rows = 5),
        )
        assertEquals(0, drawerCellHeight(gridHeight = 0, imeInset = 900, paddingTop = 0, paddingBottom = 0, rows = 5))
        assertEquals(0, drawerCellHeight(gridHeight = 1600, imeInset = 0, paddingTop = 0, paddingBottom = 0, rows = 0))
    }

    @Test
    fun keepsCellHeightStableWhenSearchingAndWhileImeAnimatesClosed() {
        // 1. Initial browse measures full height.
        val initial =
            nextDrawerCellHeight(
                0,
                gridHeight = 1600,
                imeInset = 0,
                paddingTop = 0,
                paddingBottom = 0,
                rows = 5,
                searching = false,
            )
        assertEquals(320, initial)

        // 2. Search opens IME: squashed gridHeight must not shrink cellH (#151).
        val duringImeSearch =
            nextDrawerCellHeight(
                initial,
                gridHeight = 700,
                imeInset = 900,
                paddingTop = 0,
                paddingBottom = 0,
                rows = 5,
                searching = true,
            )
        assertEquals(320, duringImeSearch)

        // 3. Scrolling clears search focus before IME finishes hiding (searching=false, imeInset still > 0): stays
        // locked.
        val whileImeClosing =
            nextDrawerCellHeight(
                duringImeSearch,
                gridHeight = 700,
                imeInset = 900,
                paddingTop = 0,
                paddingBottom = 0,
                rows = 5,
                searching = false,
            )
        assertEquals(320, whileImeClosing)

        // 4. IME gone but search text remains -> stays locked.
        val withQueryNoIme =
            nextDrawerCellHeight(
                whileImeClosing,
                gridHeight = 1600,
                imeInset = 0,
                paddingTop = 0,
                paddingBottom = 0,
                rows = 5,
                searching = true,
            )
        assertEquals(320, withQueryNoIme)

        // 5. Returned to normal browse without IME: adapts if available height changes.
        val resizedBrowse =
            nextDrawerCellHeight(
                withQueryNoIme,
                gridHeight = 1800,
                imeInset = 0,
                paddingTop = 0,
                paddingBottom = 0,
                rows = 5,
                searching = false,
            )
        assertEquals(360, resizedBrowse)
    }

    @Test
    fun computesFullInitialHeightIfOpenedStraightIntoSearchBeforeFirstLayout() {
        val h =
            nextDrawerCellHeight(
                currentCellH = 0,
                gridHeight = 700,
                imeInset = 900,
                paddingTop = 0,
                paddingBottom = 0,
                rows = 5,
                searching = true,
            )
        assertEquals(320, h)
    }
}
