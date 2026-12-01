package dev.vulcanlauncher.home

import org.junit.Assert.assertEquals
import org.junit.Test

class FolderLayoutTest {
    @Test
    fun folderVisibleHeightCapsAtAvailableHeightWithoutShrinkingCellHeight() {
        assertEquals(800, folderVisibleHeight(rows = 6, cellH = 200, maxRows = 4, maxGridH = -1))
        assertEquals(400, folderVisibleHeight(rows = 2, cellH = 200, maxRows = 4, maxGridH = -1))
        assertEquals(1200, folderVisibleHeight(rows = 6, cellH = 200, maxRows = null, maxGridH = -1))
        assertEquals(500, folderVisibleHeight(rows = 6, cellH = 200, maxRows = 4, maxGridH = 500))
        assertEquals(0, folderVisibleHeight(rows = 6, cellH = 200, maxRows = 4, maxGridH = 0))
        assertEquals(0, folderVisibleHeight(rows = 0, cellH = 200, maxRows = 4, maxGridH = 500))
    }

    @Test
    fun folderLiftYKeepsPopupClearOfBottomAndStatusBar() {
        // Already fits inside [minTop, maxBottom].
        assertEquals(0f, folderLiftY(cardTop = 400, cardHeight = 500, minTop = 100, maxBottom = 1200), 0.01f)
        // Pushed up above IME/dock.
        assertEquals(-250f, folderLiftY(cardTop = 700, cardHeight = 500, minTop = 100, maxBottom = 950), 0.01f)
        // Clamped so top never enters status bar/cutout.
        assertEquals(-300f, folderLiftY(cardTop = 400, cardHeight = 900, minTop = 100, maxBottom = 950), 0.01f)
        // Pushed down below top inset if anchored too high.
        assertEquals(50f, folderLiftY(cardTop = 50, cardHeight = 400, minTop = 100, maxBottom = 1200), 0.01f)
    }
}
