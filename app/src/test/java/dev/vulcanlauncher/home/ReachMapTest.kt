package dev.vulcanlauncher.home

import dev.vulcanlauncher.model.DOCK
import dev.vulcanlauncher.model.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReachMapTest {
    private fun app(x: Int, y: Int, pkg: String, w: Int = 1, h: Int = 1, page: Int = 0) =
        Item(page, x, y, w, h, pkg = pkg, cls = "$pkg.Main")

    @Test
    fun homeLayoutMapsGridSubgridWidgetsDockAndRtlCleanly() {
        val pageItems =
            listOf(
                app(0, 0, "topLeft"),
                Item(0, 2, 0, w = 2, h = 1, action = "clock"),
                Item(0, 0, 2, w = 2, h = 2, widgetId = 7, children = listOf(Item(0, 0, 0, widgetId = 8))),
                Item(0, 3, 4, folder = true, label = "Work", children = listOf(app(0, 0, "mail"))),
            )
        val dockItems = listOf(app(0, 0, "phone", page = DOCK), app(3, 0, "browser", page = DOCK))

        val ltr =
            layoutHomeSlots(
                pageItems = pageItems,
                dockItems = dockItems,
                cols = 4,
                rows = 5,
                sub = 1,
                dockCols = 4,
                showDock = true,
                rtl = false,
            )
        assertEquals(6, ltr.slots.size)
        assertNotNull(ltr.dockArea)
        assertNotNull(ltr.separatorY)

        val topLeft = ltr.slots[0]
        assertEquals(ReachSlotKind.APP, topLeft.kind)
        assertFalse(topLeft.isDock)
        assertTrue(topLeft.box.left >= 0f && topLeft.box.right <= 0.25f)
        assertTrue(topLeft.box.top >= 0f && topLeft.box.bottom <= ltr.homeArea.bottom * 0.21f)

        val clock = ltr.slots[1]
        assertEquals(ReachSlotKind.CLOCK, clock.kind)
        assertTrue(clock.box.left >= 0.5f && clock.box.right <= 1f)

        val stack = ltr.slots[2]
        assertEquals(ReachSlotKind.WIDGET_STACK, stack.kind)
        assertTrue(stack.box.width > topLeft.box.width * 1.8f)

        val folder = ltr.slots[3]
        assertEquals(ReachSlotKind.FOLDER, folder.kind)

        val phone = ltr.slots[4]
        assertTrue(phone.isDock)
        assertTrue(phone.box.top > ltr.separatorY!!)

        // RTL mirrors columns horizontally on both home pages and dock.
        val rtl =
            layoutHomeSlots(
                pageItems = pageItems,
                dockItems = dockItems,
                cols = 4,
                rows = 5,
                sub = 1,
                dockCols = 4,
                showDock = true,
                rtl = true,
            )
        assertEquals(1f - topLeft.box.right, rtl.slots[0].box.left, 1e-4f)
        assertEquals(1f - topLeft.box.left, rtl.slots[0].box.right, 1e-4f)
        assertEquals(1f - phone.box.right, rtl.slots[4].box.left, 1e-4f)
    }

    @Test
    fun homeLayoutWithoutDockUsesFullVerticalField() {
        val out =
            layoutHomeSlots(
                pageItems = listOf(app(0, 4, "bottom")),
                dockItems = listOf(app(0, 0, "ignored", page = DOCK)),
                cols = 4,
                rows = 5,
                sub = 1,
                dockCols = 4,
                showDock = false,
                rtl = false,
            )
        assertNull(out.dockArea)
        assertNull(out.separatorY)
        assertEquals(1, out.slots.size)
        assertEquals(1f, out.homeArea.bottom, 1e-5f)
        assertTrue(out.slots[0].box.bottom > 0.95f)
    }

    @Test
    fun homeLayoutClampsCorruptCoordinatesAndHandlesSubgrid() {
        val corrupt = Item(0, x = -3, y = 99, w = 50, h = -2, pkg = "bad", cls = "C")
        val subItem = Item(0, x = 1, y = 1, w = 2, h = 2, pkg = "half", cls = "H")
        val out =
            layoutHomeSlots(
                pageItems = listOf(corrupt, subItem),
                dockItems = emptyList(),
                cols = 4,
                rows = 5,
                sub = 2,
                dockCols = 4,
                showDock = false,
                rtl = false,
            )
        for (s in out.slots) {
            assertTrue(s.box.left in 0f..1f && s.box.right in 0f..1f && s.box.left < s.box.right)
            assertTrue(s.box.top in 0f..1f && s.box.bottom in 0f..1f && s.box.top < s.box.bottom)
        }
        // Half-cell positioned item in 4x5 subgrid=2 starts at x=1/8=0.125 and ends at 3/8=0.375.
        val half = out.slots[1]
        assertTrue(half.box.cx in 0.24f..0.26f)
        assertTrue(half.box.cy in 0.19f..0.21f)
    }

    @Test
    fun magneticSnapHitsDirectZOrderSkipsDeadSpaceAndAppliesHysteresis() {
        val a = ReachSlot(0, app(0, 0, "a"), ReachSlotKind.APP, ReachBox(0.05f, 0.05f, 0.25f, 0.25f), zOrder = 0)
        val b = ReachSlot(1, app(3, 0, "b"), ReachSlotKind.APP, ReachBox(0.75f, 0.05f, 0.95f, 0.25f), zOrder = 1)
        val overlap =
            ReachSlot(2, app(0, 0, "top"), ReachSlotKind.WIDGET, ReachBox(0.05f, 0.05f, 0.35f, 0.25f), zOrder = 2)

        // Direct hit resolves highest zOrder immediately.
        assertEquals(2, nearestReachSlot(listOf(a, b, overlap), 0.12f, 0.12f, currentId = 1, aspect = 0.8f)?.id)

        // Empty dead space between a (right=0.25) and b (left=0.75): midpoint is 0.50.
        // Without a current lock, 0.53 snaps cleanly to b.
        assertEquals(1, nearestReachSlot(listOf(a, b), 0.53f, 0.15f, currentId = null, aspect = 1f)?.id)
        // With hysteresis (0.78), staying locked on a resists flipping at 0.53 (distA=0.28, distB=0.22 >
        // 0.28*0.78=0.2184).
        assertEquals(0, nearestReachSlot(listOf(a, b), 0.52f, 0.15f, currentId = 0, aspect = 1f)?.id)
        // Moving clearly closer to b (0.60: distA=0.35, distB=0.15 <= 0.35*0.78) cleanly flips to b.
        assertEquals(1, nearestReachSlot(listOf(a, b), 0.60f, 0.15f, currentId = 0, aspect = 1f)?.id)

        // Pulling finger far outside capture radius disarms cleanly (returns null to cancel continuous glide).
        assertNull(nearestReachSlot(listOf(a, b), 0.5f, -0.55f, currentId = 0, aspect = 1f))
        assertNull(nearestReachSlot(emptyList(), 0.5f, 0.5f, currentId = null, aspect = 1f))

        // Stationary tap mode uses a tight maxSnapDist so tapping far-away empty page space never launches a distant
        // dock app.
        val dockOnly = listOf(ReachSlot(0, app(0, 0, "dock"), ReachSlotKind.APP, ReachBox(0.05f, 0.85f, 0.25f, 0.98f)))
        assertNull(nearestReachSlot(dockOnly, 0.15f, 0.10f, currentId = 0, aspect = 0.7f, maxSnapDist = 0.16f))
        assertEquals(
            0,
            nearestReachSlot(dockOnly, 0.15f, 0.78f, currentId = null, aspect = 0.7f, maxSnapDist = 0.16f)?.id,
        )
    }

    @Test
    fun folderLayoutAdaptsGridMaintainsSquareKeycapsAndPaginatesLargeFolders() {
        val empty = layoutFolderSlots(emptyList())
        assertTrue(empty.slots.isEmpty())
        assertEquals(1, empty.pageCount)

        val small = layoutFolderSlots(List(3) { app(0, 0, "p$it") }, wellAspect = 0.7f)
        assertEquals(2, small.cols)
        assertEquals(2, small.rows)
        assertEquals(1, small.pageCount)
        assertEquals(3, small.slots.size)
        // Last row of 1 item in 2-col layout is horizontally centred.
        assertEquals(0.5f, small.slots[2].box.cx, 1e-4f)
        // Visual pixel aspect (box.width * wellAspect / box.height) stays near 1:1 square in a portrait well.
        val pixelRatio = (small.slots[0].box.width * 0.7f) / small.slots[0].box.height
        assertTrue("Expected near-square folder tile, got $pixelRatio", pixelRatio in 0.92f..1.08f)

        val large = layoutFolderSlots(List(22) { app(0, 0, "p$it") }, page = 1, wellAspect = 0.7f)
        assertEquals(2, large.pageCount)
        assertEquals(1, large.page)
        assertEquals(6, large.slots.size)
        assertEquals(16, large.slots.first().id)
        assertEquals(21, large.slots.last().id)
        assertEquals(3, large.cols) // 6 items on page 2 -> 3x2 grid
    }

    @Test
    fun deckBoundsStayInsideSafeAreaAcrossPhoneTinyLandscapeAndTablet() {
        // Standard portrait phone 1080x2400 @ 3x with status & nav insets.
        val phone =
            reachDeckBounds(
                rootW = 1080,
                rootH = 2400,
                insetLeft = 0,
                insetTop = 96,
                insetRight = 0,
                insetBottom = 144,
                dp = 3f,
                rightHand = true,
                landscape = false,
                gridAspect = 4f / 6f,
            )
        assertTrue(phone.left >= 0 && phone.left + phone.width <= 1080)
        assertTrue(phone.top >= 96 && phone.top + phone.height <= 2400 - 144)
        assertTrue(phone.left > 1080 - phone.width - 100) // right-anchored

        // Left-handed mirrors to left edge.
        val left =
            reachDeckBounds(
                rootW = 1080,
                rootH = 2400,
                insetLeft = 0,
                insetTop = 96,
                insetRight = 0,
                insetBottom = 144,
                dp = 3f,
                rightHand = false,
                landscape = false,
                gridAspect = 4f / 6f,
            )
        assertEquals((14 * 3f).toInt(), left.left)

        // Landscape with display cutout & nav insets on sides.
        val land =
            reachDeckBounds(
                rootW = 2400,
                rootH = 1080,
                insetLeft = 120,
                insetTop = 72,
                insetRight = 144,
                insetBottom = 48,
                dp = 3f,
                rightHand = true,
                landscape = true,
                gridAspect = 5f / 5f,
            )
        assertTrue(land.left >= 120 && land.left + land.width <= 2400 - 144)
        assertTrue(land.top >= 72 && land.top + land.height <= 1080 - 48)
        assertTrue(land.wellHeight >= (108 * 3f).toInt())

        // Tiny screen 480x800 @ 1.5x never clips, never throws, and keeps the well proportional instead of squishing
        // keycaps into flat horizontal pills.
        val tiny =
            reachDeckBounds(
                rootW = 480,
                rootH = 800,
                insetLeft = 0,
                insetTop = 36,
                insetRight = 0,
                insetBottom = 72,
                dp = 1.5f,
                rightHand = true,
                landscape = false,
                gridAspect = 5f / 6f,
            )
        assertTrue(tiny.width <= 480 && tiny.height <= 800 - 36 - 72)
        assertTrue(tiny.top >= 36 && tiny.left >= 0)
        val tinyWellRatio = (tiny.width - 20 * 1.5f) / tiny.wellHeight.toFloat()
        assertTrue("Expected non-squished tiny well ratio, got $tinyWellRatio", tinyWellRatio <= 1.25f)
    }

    @Test
    fun initialHandAndEdgePagingAndReticleClampingBehavePredictably() {
        assertTrue(reachInitialHand(anchorX = 800f, rootW = 1080, savedHand = "left", rtl = false))
        assertFalse(reachInitialHand(anchorX = 200f, rootW = 1080, savedHand = "right", rtl = false))
        assertFalse(reachInitialHand(anchorX = null, rootW = 1080, savedHand = "left", rtl = false))
        assertTrue(reachInitialHand(anchorX = null, rootW = 1080, savedHand = null, rtl = false))
        assertFalse(reachInitialHand(anchorX = null, rootW = 1080, savedHand = null, rtl = true))

        assertEquals(0, reachEdgePageDir(0.02f, 0.5f, page = 0, pageCount = 3, infinite = false))
        assertEquals(-1, reachEdgePageDir(0.02f, 0.5f, page = 0, pageCount = 3, infinite = true))
        assertEquals(1, reachEdgePageDir(0.97f, 0.5f, page = 0, pageCount = 3, infinite = false))
        assertEquals(0, reachEdgePageDir(0.97f, 0.5f, page = 2, pageCount = 3, infinite = false))
        assertEquals(0, reachEdgePageDir(0.5f, 0.5f, page = 1, pageCount = 3, infinite = true))

        assertEquals(2, reachStepPage(0, -1, pageCount = 3, infinite = true))
        assertEquals(0, reachStepPage(2, 1, pageCount = 3, infinite = true))
        assertEquals(0, reachStepPage(0, -1, pageCount = 3, infinite = false))
        assertEquals(2, reachStepPage(2, 1, pageCount = 3, infinite = false))

        // Speaker-grille tap: tapping right of the clustered dots steps +1 (not skipping Page 2!), tapping a specific
        // dot jumps directly to it.
        assertEquals(1, grilleTapTarget(x = 160f, width = 195f, count = 3, current = 0, gapPx = 20f, infinite = false))
        assertEquals(0, grilleTapTarget(x = 20f, width = 195f, count = 3, current = 1, gapPx = 20f, infinite = false))
        assertEquals(
            2,
            grilleTapTarget(x = 117.5f, width = 195f, count = 3, current = 0, gapPx = 20f, infinite = false),
        )
        assertEquals(2, grilleTapTarget(x = 20f, width = 195f, count = 3, current = 0, gapPx = 20f, infinite = true))

        // Reticle around an edge-hugging top-left icon clamps safely inside status bar and screen edges.
        val r =
            reticleRect(
                left = 0f,
                top = 80f,
                right = 140f,
                bottom = 220f,
                padPx = 18f,
                strokeHalfPx = 4f,
                rootW = 1080,
                rootH = 2400,
                insetTop = 96,
                insetBottom = 144,
            )
        assertEquals(4f, r.left, 1e-4f)
        assertEquals(100f, r.top, 1e-4f)
        assertEquals(158f, r.right, 1e-4f)
        assertEquals(238f, r.bottom, 1e-4f)
    }
}
