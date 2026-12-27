package dev.vulcanlauncher.settings

import dev.vulcanlauncher.home.NOW_CARDS
import dev.vulcanlauncher.home.NOW_CARD_MIN
import dev.vulcanlauncher.home.NOW_SEARCH
import dev.vulcanlauncher.home.csv
import dev.vulcanlauncher.home.movedBy
import dev.vulcanlauncher.home.nowApps
import dev.vulcanlauncher.home.nowCardId
import dev.vulcanlauncher.home.nowCardSteps
import dev.vulcanlauncher.home.nowOrder
import dev.vulcanlauncher.home.reorderWithin
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.allAtAfter
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReorderTest {
    @Test
    fun movesAnItem() {
        assertEquals(listOf("b", "c", "a"), moveItem(listOf("a", "b", "c"), 0, 2))
        assertEquals(listOf("c", "a", "b"), moveItem(listOf("a", "b", "c"), 2, 0))
        assertEquals(listOf("a", "b"), moveItem(listOf("a", "b"), 0, 5))
    }

    @Test
    fun targetFollowsTheDraggedCentre() {
        val tops = listOf(0, 100, 200, 300)
        val heights = List(4) { 100 }
        assertEquals(1, reorderTarget(tops, heights, 1, 0f))
        assertEquals(1, reorderTarget(tops, heights, 1, 49f)) // its bottom not yet past the next row's middle
        assertEquals(2, reorderTarget(tops, heights, 1, 51f))
        assertEquals(3, reorderTarget(tops, heights, 1, 260f))
        assertEquals(0, reorderTarget(tops, heights, 1, -60f))
    }

    @Test
    fun workTabMovesAmongTabs() {
        val tabs = listOf("A", "B", "C")
        assertEquals(listOf(WORK_SLOT, "A", "B", "C"), withWorkSlot(tabs, 0))
        assertEquals(listOf("A", "B", "C", WORK_SLOT), withWorkSlot(tabs, 9))
        assertEquals(tabs to 2, moveWithWork(tabs, 0, 0, 2)) // Work dragged down past A and B
        assertEquals(listOf("B", "A", "C") to 0, moveWithWork(tabs, 0, 2, 1)) // B dragged above A, under Work
        assertEquals(listOf("C", "A", "B") to 2, moveWithWork(tabs, 1, 3, 0)) // C to the top: Work stays right after A
        val g =
            listOf(
                Group("A", GroupType.TAB, emptyList()),
                Group("F", GroupType.FOLDER, emptyList()),
                Group("B", GroupType.TAB, emptyList()),
            )
        assertEquals(listOf("B", "F", "A"), withTabOrder(g, listOf("B", "A")).map { it.name })
    }

    @Test
    fun allAppsTabMovesAmongTabs() {
        val tabs = listOf("A", "B", "C")
        // Default: All apps first, then Work, then user tabs.
        assertEquals(listOf(ALL_SLOT, WORK_SLOT, "A", "B", "C"), withBuiltInTabs(tabs, 0, 0))
        // Without Work visible: drag A above All apps -> A leads, All apps moves after A.
        val (t1, all1, work1) = moveBuiltInTabs(tabs, 0, 0, hasWork = false, from = 1, to = 0)
        assertEquals(listOf("A", "B", "C"), t1)
        assertEquals(listOf("A", ALL_SLOT, "B", "C"), withBuiltInTabs(t1, all1, work1).filter { it != WORK_SLOT })
        // Drag All apps back to top -> allAt resets cleanly to 0.
        val (t2, all2, work2) = moveBuiltInTabs(t1, all1, work1, hasWork = false, from = 1, to = 0)
        assertEquals(0, all2)
        assertEquals(listOf(ALL_SLOT, "A", "B", "C"), withBuiltInTabs(t2, all2, work2).filter { it != WORK_SLOT })
        // With Work visible: drag Work before All apps -> Work leads.
        val (t3, all3, work3) = moveBuiltInTabs(tabs, 0, 0, hasWork = true, from = 1, to = 0)
        assertEquals(listOf(WORK_SLOT, ALL_SLOT, "A", "B", "C"), withBuiltInTabs(t3, all3, work3))
        // Deleting a tab before All apps pulls allAt forward cleanly.
        assertEquals(1, allAtAfter(listOf("A", "B", "C"), listOf("B", "C"), allAt = 2, workAt = 0))
        assertEquals(2, allAtAfter(listOf("A", "B", "C"), listOf("A", "C"), allAt = 2, workAt = 0))
    }

    @Test
    fun groupsReorderWithinTheirType() {
        val g =
            listOf(
                Group("A", GroupType.TAB, emptyList()),
                Group("F", GroupType.FOLDER, emptyList()),
                Group("B", GroupType.TAB, emptyList()),
                Group("C", GroupType.TAB, emptyList()),
            )
        assertEquals(listOf("C", "F", "A", "B"), reorderGroups(g, GroupType.TAB, 2, 0).map { it.name })
        assertEquals(g, reorderGroups(g, GroupType.FOLDER, 0, 0))
    }

    @Test
    fun pickedAppsLeaveOtherGroups() {
        val g = listOf(Group("A", GroupType.TAB, listOf("x", "y")), Group("B", GroupType.TAB, listOf("y", "z")))
        assertEquals(
            listOf(Group("A", GroupType.TAB, listOf("x")), Group("B", GroupType.TAB, listOf("y", "z"))),
            withoutApps(g, setOf("y"), "B"),
        )
    }

    @Test
    fun nowCardOrder() {
        assertEquals(NOW_CARDS, nowOrder(null))
        assertEquals(listOf("apps", "media", "calendar", "contacts", "notes"), nowOrder("apps,bogus,media"))
        // Your own cards join the order: new ones at the end, a removed one's id dropped.
        val w = Item(0, 0, 0, widgetId = 12)
        val a = Item(0, 0, 0, children = listOf(Item(0, 0, 0, pkg = "p", cls = "c")))
        val ids = listOf(nowCardId(w), nowCardId(a))
        assertEquals(NOW_CARDS + ids, nowOrder(null, ids))
        assertEquals(listOf(ids[1], "apps") + NOW_CARDS.dropLast(1) + ids[0], nowOrder("${ids[1]},apps,w99", ids))
        assertEquals(NOW_CARDS, nowOrder("${ids[1]}", emptyList()))
        // An app card's id follows its apps, so it stays put across restarts.
        assertEquals(nowCardId(a), nowCardId(a.copy()))
        assertTrue(nowCardId(a) != nowCardId(Item(0, 0, 0, children = listOf(Item(0, 0, 0, pkg = "q", cls = "c")))))
        // Moving among the cards shown leaves the hidden ones where they were.
        assertEquals(
            listOf("apps", "calendar", "media", "notes", "contacts"),
            reorderWithin(NOW_CARDS, listOf("media", "contacts", "apps"), 2, 0),
        )
    }

    @Test
    fun nowSearchCardAndPinnedApps() {
        // The search bar card is one card, whatever else its item holds.
        assertEquals(NOW_SEARCH, nowCardId(Item(0, 0, 0, action = NOW_SEARCH)))
        assertEquals(listOf(NOW_SEARCH) + NOW_CARDS, nowOrder("$NOW_SEARCH,media", listOf(NOW_SEARCH)))
        // Pinned apps lead in their order, frequent ones fill the rest, none twice and eight in all.
        assertEquals(listOf("b", "a", "c"), nowApps(listOf("b", "a"), listOf("a", "c")))
        assertEquals(8, nowApps(listOf("p"), List(20) { "f$it" }).size)
        assertEquals(listOf("a", "b"), nowApps(emptyList(), listOf("a", "b")))
        // Move left and right among the pins; past an end, or a key that isn't there, changes nothing.
        val pins = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), movedBy(pins, "b", -1))
        assertEquals(listOf("a", "c", "b"), movedBy(pins, "b", 1))
        assertEquals(pins, movedBy(pins, "a", -1))
        assertEquals(pins, movedBy(pins, "c", 1))
        assertEquals(pins, movedBy(pins, "z", 1))
        assertEquals(listOf("a", "b"), csv("a,,b"))
        assertEquals(emptyList<String>(), csv(null))
    }

    @Test
    fun nowWidgetCardHeight() {
        // Dragged heights go to the nearest 8dp step, never under the widget's minimum.
        assertEquals(15, nowCardSteps(123f, 48))
        assertEquals(16, nowCardSteps(125f, 48))
        assertEquals(6, nowCardSteps(-30f, 48))
        assertEquals(113, nowCardSteps(900f, 48))
        // A minimum between steps rounds up, so the card is never shorter than it.
        assertEquals(14, nowCardSteps(60f, 110))
        // Saved heights are at least NOW_CARD_MIN, so never 1, the widget's own height.
        assertTrue(nowCardSteps(0f, NOW_CARD_MIN) > 1)
    }

    @Test
    fun gridRowAndSlotPositions() {
        assertEquals(0, gridRows(0, 4))
        assertEquals(1, gridRows(1, 4))
        assertEquals(2, gridRows(8, 4))
        assertEquals(3, gridRows(9, 4))
        assertEquals(5, gridRows(5, 1))

        assertEquals(0 to 0, slotCoords(0, 4))
        assertEquals(3 to 0, slotCoords(3, 4))
        assertEquals(1 to 2, slotCoords(9, 4))
        assertEquals(0 to 3, slotCoords(3, 1))

        // LTR with padding (20, 10) and gaps (8, 12), cell 100x120.
        assertEquals(20 to 10, slotPosition(0, 4, 100, 120, gapX = 8, gapY = 12, padLeft = 20, padTop = 10))
        assertEquals(128 to 10, slotPosition(1, 4, 100, 120, gapX = 8, gapY = 12, padLeft = 20, padTop = 10))
        assertEquals(20 to 142, slotPosition(4, 4, 100, 120, gapX = 8, gapY = 12, padLeft = 20, padTop = 10))

        // RTL mirrors columns across the grid: slot 0 is rightmost (col 3), slot 3 is leftmost (col 0).
        assertEquals(
            344 to 10,
            slotPosition(0, 4, 100, 120, gapX = 8, gapY = 12, padLeft = 20, padTop = 10, rtl = true),
        )
        assertEquals(
            20 to 10,
            slotPosition(3, 4, 100, 120, gapX = 8, gapY = 12, padLeft = 20, padTop = 10, rtl = true),
        )
        assertEquals(
            236 to 142,
            slotPosition(5, 4, 100, 120, gapX = 8, gapY = 12, padLeft = 20, padTop = 10, rtl = true),
        )

        // Single-column list stays anchored at padLeft in both LTR and RTL.
        assertEquals(16 to 142, slotPosition(1, 1, 300, 120, gapY = 12, padLeft = 16, padTop = 10, rtl = true))
    }

    @Test
    fun shiftedSlotReflowsAcrossRowsAndMatchesMoveItem() {
        // Dragging item 1 (row 0, col 1) forward to slot 6 (row 1, col 2) in a 4-col grid.
        assertEquals(listOf(0, 6, 1, 2, 3, 4, 5, 7), (0 until 8).map { shiftedSlot(it, 1, 6) })
        // Dragging item 6 backward to slot 1.
        assertEquals(listOf(0, 2, 3, 4, 5, 6, 1, 7), (0 until 8).map { shiftedSlot(it, 6, 1) })
        // Dropping in place or invalid drag keeps slots untouched.
        assertEquals((0 until 6).toList(), (0 until 6).map { shiftedSlot(it, 3, 3) })
        assertEquals(2, shiftedSlot(2, -1, 4))

        // Property: shiftedSlot is always a bijection matching moveItem's new indices.
        val r = Random(140)
        repeat(200) {
            val n = r.nextInt(1, 25)
            val from = r.nextInt(0, n)
            val to = r.nextInt(0, n)
            val original = (0 until n).toList()
            val moved = moveItem(original, from, to)
            val mapped = original.map { shiftedSlot(it, from, to) }
            assertEquals(original, mapped.sorted())
            original.forEach { idx -> assertEquals(idx, moved[mapped[idx]]) }
        }
    }

    @Test
    fun gridTargetSlotHitTestsAndClamps() {
        assertEquals(-1, gridTargetSlot(50f, 50f, count = 0, cols = 4, cellW = 100, cellH = 100))
        assertEquals(0, gridTargetSlot(500f, 500f, count = 1, cols = 4, cellW = 100, cellH = 100))

        // 10 items in 4 columns (rows 0..2, row 2 has slots 8, 9), cell 100x100, gap 20x20, pad (10, 10).
        val hit = { cx: Float, cy: Float ->
            gridTargetSlot(cx, cy, count = 10, cols = 4, cellW = 100, cellH = 100, gapX = 20, gapY = 20, 10, 10)
        }
        assertEquals(0, hit(60f, 60f)) // center of slot 0
        assertEquals(5, hit(180f, 180f)) // center of slot 5 (col 1, row 1)
        // Gap bisector between col 0 [10..110] and col 1 [130..230] is x = 120.
        assertEquals(0, hit(119f, 60f))
        assertEquals(1, hit(121f, 60f))
        // Gap bisector between row 0 [10..110] and row 1 [130..230] is y = 120.
        assertEquals(1, hit(180f, 119f))
        assertEquals(5, hit(180f, 121f))
        // Outside grid edges clamp cleanly.
        assertEquals(0, hit(-100f, -50f))
        assertEquals(3, hit(900f, -50f))
        // Incomplete last row (8, 9 at cols 0, 1): empty tail cols 2 and 3 clamp to last slot (9).
        assertEquals(8, hit(60f, 300f))
        assertEquals(9, hit(420f, 300f))
        assertEquals(9, hit(900f, 900f))

        // RTL: leftmost visual column is col 3 (slot 3 in row 0, clamped to 9 in row 2).
        val hitRtl = { cx: Float, cy: Float ->
            gridTargetSlot(
                cx,
                cy,
                count = 10,
                cols = 4,
                cellW = 100,
                cellH = 100,
                gapX = 20,
                gapY = 20,
                10,
                10,
                rtl = true,
            )
        }
        assertEquals(3, hitRtl(60f, 60f))
        assertEquals(0, hitRtl(420f, 60f))
        assertEquals(9, hitRtl(60f, 300f)) // empty left tail in RTL row 2 clamps to 9

        // 1-column list mode (cols = 1).
        assertEquals(2, gridTargetSlot(250f, 250f, count = 5, cols = 1, cellW = 400, cellH = 100))
    }

    @Test
    fun gridTargetSlotHysteresisPreventsBorderJitter() {
        // 4 cols, 100x100 cells, no gaps/padding, currently at slot 0 [0..100, 0..100] with 12px hysteresis.
        val sticky = { cx: Float, cy: Float, cur: Int ->
            gridTargetSlot(
                cx,
                cy,
                count = 8,
                cols = 4,
                cellW = 100,
                cellH = 100,
                current = cur,
                hysteresisX = 12f,
                hysteresisY = 12f,
            )
        }
        // Slightly past the right edge (105) stays at 0; past 112 switches to 1.
        assertEquals(0, sticky(105f, 50f, 0))
        assertEquals(1, sticky(113f, 50f, 0))
        // Once at slot 1 [100..200], slight jitter back to 95 stays at 1; past 88 switches back to 0.
        assertEquals(1, sticky(95f, 50f, 1))
        assertEquals(0, sticky(87f, 50f, 1))
        // Rapid jump across columns still switches immediately.
        assertEquals(7, sticky(350f, 150f, 0))
    }

    @Test
    fun autoScrollStepScrollsNearEdgesAndClampsToBounds() {
        // Viewport 600px tall, edge zone 60px, max step 20px, maxScrollY 500px.
        assertEquals(0f, autoScrollStep(300f, 600, 60f, 20f, 200, 500), 1e-4f) // middle deadzone
        assertEquals(0f, autoScrollStep(60f, 600, 60f, 20f, 200, 500), 1e-4f) // exact inner boundary
        // Top zone: halfway in (pointerY = 30 -> t = 0.5 -> -20 * 0.25 = -5f).
        assertEquals(-5f, autoScrollStep(30f, 600, 60f, 20f, 200, 500), 1e-4f)
        // Above top edge clamps t to 1 (-20f), and clamps at scrollY = 8 to -8f, and 0f at top.
        assertEquals(-20f, autoScrollStep(-15f, 600, 60f, 20f, 200, 500), 1e-4f)
        assertEquals(-8f, autoScrollStep(0f, 600, 60f, 20f, 8, 500), 1e-4f)
        assertEquals(0f, autoScrollStep(0f, 600, 60f, 20f, 0, 500), 1e-4f)
        // Bottom zone: halfway in (pointerY = 570 -> t = 0.5 -> +5f), clamped near maxScrollY.
        assertEquals(5f, autoScrollStep(570f, 600, 60f, 20f, 200, 500), 1e-4f)
        assertEquals(20f, autoScrollStep(620f, 600, 60f, 20f, 200, 500), 1e-4f)
        assertEquals(6f, autoScrollStep(600f, 600, 60f, 20f, 494, 500), 1e-4f)
        assertEquals(0f, autoScrollStep(600f, 600, 60f, 20f, 500, 500), 1e-4f)
        // Non-scrollable container never scrolls.
        assertEquals(0f, autoScrollStep(0f, 600, 60f, 20f, 0, 0), 1e-4f)
        // Tiny viewport prevents overlapping top/bottom zones (edgeZone capped at height / 2).
        assertEquals(-5f, autoScrollStep(25f, 100, 80f, 20f, 100, 500), 1e-4f)
        assertEquals(0f, autoScrollStep(50f, 100, 80f, 20f, 100, 500), 1e-4f)
    }

    @Test
    fun gridMoveTargetRespectsDirectionsPartialRowsRtlAndListMode() {
        // 6 items in 4 columns:
        // [0, 1, 2, 3]
        // [4, 5]
        assertNull(gridMoveTarget(0, 6, 4, GridDirection.UP))
        assertNull(gridMoveTarget(0, 6, 4, GridDirection.LEFT))
        assertEquals(1, gridMoveTarget(0, 6, 4, GridDirection.RIGHT))
        assertEquals(4, gridMoveTarget(0, 6, 4, GridDirection.DOWN))

        // Moving DOWN from col 2 or col 3 in row 0 clamps to the last item (5) in partial row 1.
        assertEquals(5, gridMoveTarget(2, 6, 4, GridDirection.DOWN))
        assertEquals(5, gridMoveTarget(3, 6, 4, GridDirection.DOWN))
        assertNull(gridMoveTarget(3, 6, 4, GridDirection.RIGHT))

        // Bottom partial row: slot 5 can go UP to 1, LEFT to 4, cannot go DOWN or RIGHT.
        assertEquals(1, gridMoveTarget(5, 6, 4, GridDirection.UP))
        assertEquals(4, gridMoveTarget(5, 6, 4, GridDirection.LEFT))
        assertNull(gridMoveTarget(5, 6, 4, GridDirection.DOWN))
        assertNull(gridMoveTarget(5, 6, 4, GridDirection.RIGHT))
        // Start of row 1 (slot 4) has no item visually to its left.
        assertNull(gridMoveTarget(4, 6, 4, GridDirection.LEFT))
        assertEquals(5, gridMoveTarget(4, 6, 4, GridDirection.RIGHT))

        // RTL: slot 0 is on the right edge, so LEFT advances to 1 and RIGHT is null.
        assertEquals(1, gridMoveTarget(0, 6, 4, GridDirection.LEFT, rtl = true))
        assertNull(gridMoveTarget(0, 6, 4, GridDirection.RIGHT, rtl = true))
        assertEquals(4, gridMoveTarget(5, 6, 4, GridDirection.RIGHT, rtl = true))
        assertNull(gridMoveTarget(5, 6, 4, GridDirection.LEFT, rtl = true))

        // 1-column list mode (cols = 1) reduces to UP/DOWN only.
        assertNull(gridMoveTarget(0, 3, 1, GridDirection.UP))
        assertNull(gridMoveTarget(1, 3, 1, GridDirection.LEFT))
        assertNull(gridMoveTarget(1, 3, 1, GridDirection.RIGHT))
        assertEquals(0, gridMoveTarget(1, 3, 1, GridDirection.UP))
        assertEquals(2, gridMoveTarget(1, 3, 1, GridDirection.DOWN))
        assertNull(gridMoveTarget(2, 3, 1, GridDirection.DOWN))
    }
}
