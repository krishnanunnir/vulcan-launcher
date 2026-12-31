package dev.vulcanlauncher

import dev.vulcanlauncher.home.NOW_CARD_MAX
import dev.vulcanlauncher.home.NOW_CARD_MIN
import dev.vulcanlauncher.home.NOW_CARD_STEP
import dev.vulcanlauncher.home.WidgetTarget
import dev.vulcanlauncher.home.cellEdge
import dev.vulcanlauncher.home.clampResizeHandle
import dev.vulcanlauncher.home.closeTarget
import dev.vulcanlauncher.home.drawnUnder
import dev.vulcanlauncher.home.initialWidgetSizeDp
import dev.vulcanlauncher.home.insetResizeEdges
import dev.vulcanlauncher.home.nowCardSteps
import dev.vulcanlauncher.home.nowWidgetDefaultHeightPx
import dev.vulcanlauncher.home.resolveResizeBounds
import dev.vulcanlauncher.home.stackDotMetrics
import dev.vulcanlauncher.home.stackFlipDirection
import dev.vulcanlauncher.home.supportsWidgetColors
import dev.vulcanlauncher.importer.resolveOctopiUser
import dev.vulcanlauncher.model.DOCK
import dev.vulcanlauncher.model.FakePrefs
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.PageLayout
import dev.vulcanlauncher.model.WIDGET_SLOT
import dev.vulcanlauncher.model.checked
import dev.vulcanlauncher.model.decodeItems
import dev.vulcanlauncher.model.editSaved
import dev.vulcanlauncher.model.fillSlot
import dev.vulcanlauncher.model.itemsFromJson
import dev.vulcanlauncher.model.itemsToJson
import dev.vulcanlauncher.model.layoutIn
import dev.vulcanlauncher.model.restore
import dev.vulcanlauncher.model.restoredWidgets
import dev.vulcanlauncher.model.toJson
import dev.vulcanlauncher.model.wellFormed
import dev.vulcanlauncher.model.withWidgets
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Permanent regression tests pinning the validated widget-subsystem audit fixes so they cannot recur. */
class WidgetAuditRegressionTest {
    @Test
    fun nowCardStepsNeverThrowsWhenMinDpExceedsMaxDp() {
        val s1 = nowCardSteps(1000f, minDp = 961, maxDp = NOW_CARD_MAX)
        assertEquals((961 + NOW_CARD_STEP - 1) / NOW_CARD_STEP, s1)
        val s2 = nowCardSteps(500f, minDp = 1005, maxDp = NOW_CARD_MAX)
        assertEquals((1005 + NOW_CARD_STEP - 1) / NOW_CARD_STEP, s2)
        assertEquals(NOW_CARD_MIN / NOW_CARD_STEP, nowCardSteps(10f, NOW_CARD_MIN, NOW_CARD_MAX))
        assertEquals(NOW_CARD_MAX / NOW_CARD_STEP, nowCardSteps(5000f, NOW_CARD_MIN, NOW_CARD_MAX))
    }

    @Test
    fun nowWidgetDefaultHeightPxClampsAndAvoidsIntOverflow() {
        val dp = 3f
        val maxPx = (NOW_CARD_MAX * dp).toInt()
        val minPx = (NOW_CARD_MIN * dp).toInt()
        assertEquals(maxPx, nowWidgetDefaultHeightPx(minHeightPx = 50_000, targetCellHeight = 0, dp = dp))
        assertEquals(maxPx, nowWidgetDefaultHeightPx(minHeightPx = 0, targetCellHeight = 50_000_000, dp = dp))
        assertEquals(maxPx, nowWidgetDefaultHeightPx(minHeightPx = 0, targetCellHeight = 9_000_000, dp = dp))
        assertTrue(nowWidgetDefaultHeightPx(minHeightPx = 0, targetCellHeight = 0, dp = dp) >= minPx)
    }

    @Test
    fun wellFormedAndCheckedRejectInvalidNestedAndDuplicateWidgetIds() {
        val neg = wellFormed(Item(0, 0, 0, 2, 2, widgetId = -5))
        assertNull("Standalone negative widgetId with no other identity should drop", neg)

        val folderWithWidget =
            wellFormed(
                Item(
                    0,
                    0,
                    0,
                    1,
                    1,
                    folder = true,
                    children =
                        listOf(
                            Item(0, 0, 0, widgetId = 42),
                            Item(0, 0, 0, pkg = "com.a", cls = "Main"),
                        ),
                ),
            )
        assertNotNull(folderWithWidget)
        assertEquals(1, folderWithWidget!!.children.size)
        assertFalse(folderWithWidget.children[0].isWidget)

        val deepStack =
            wellFormed(
                Item(
                    0,
                    0,
                    0,
                    2,
                    2,
                    widgetId = 1,
                    children = listOf(Item(0, 0, 0, widgetId = 2, children = listOf(Item(0, 0, 0, widgetId = 3)))),
                ),
            )
        assertNotNull(deepStack)
        assertTrue(deepStack!!.children.all { it.children.isEmpty() })

        val hybrid = wellFormed(Item(0, 0, 0, 2, 2, pkg = "com.a", cls = "W", widgetId = 9, action = WIDGET_SLOT))
        assertNotNull(hybrid)
        assertFalse(hybrid!!.isWidget && hybrid.isWidgetSlot)

        val dupItems =
            listOf(
                Item(0, 0, 0, 2, 2, widgetId = 7, children = listOf(Item(0, 0, 0, widgetId = 7))),
                Item(0, 2, 0, 2, 2, widgetId = 7),
            )
        val checked = PageLayout(dupItems, 1, 0).checked()
        assertEquals(listOf(7), checked.items.flatMap { it.widgetIds })

        val decoded = decodeItems(JSONArray().apply { dupItems.forEach { put(it.toJson()) } }).value!!
        assertEquals(listOf(7), decoded.flatMap { it.widgetIds })
    }

    @Test
    fun fillSlotMatchesExactLookFirstAndWithWidgetsPreservesStackLook() {
        val spotA = Item(0, 0, 0, 2, 2, pkg = "com.ex", cls = "W", action = WIDGET_SLOT, pad = 0, tint = "#111111")
        val spotB = Item(0, 0, 0, 2, 2, pkg = "com.ex", cls = "W", action = WIDGET_SLOT, pad = 100, tint = "#222222")
        val stack = Item(0, 0, 0, 2, 2, widgetId = 10, children = listOf(spotA, spotB))
        val filled = stack.fillSlot(spotB, 99)!!
        val added = filled.children.first { it.widgetId == 99 }
        assertEquals(100, added.pad)
        assertEquals("#222222", added.tint)

        val multiSpot =
            Item(
                0,
                0,
                0,
                2,
                2,
                widgetId = 10,
                pad = 50,
                tint = "#333333",
                own = Item(0, 0, 0, pad = 0, tint = "#000000"),
                children = listOf(spotA, spotB),
            )
        val collapsed = multiSpot.withWidgets(emptyList())!!
        assertEquals(50, collapsed.pad)
        assertEquals("#333333", collapsed.tint)
    }

    @Test
    fun restoredWidgetsPreservesPausedProfilesAndRejectsCrossProfileAdoption() {
        val workWidget = Item(0, 0, 0, 2, 2, pkg = "com.work", cls = "W", widgetId = 5, user = 10L)
        val pausedKept =
            restoredWidgets(
                listOf(workWidget),
                provider = { null },
                canAdd = { false },
                providerUser = { null },
                keepPaused = { it == 5 },
            )
        assertEquals(1, pausedKept.size)
        assertEquals(5, pausedKept[0].widgetId)
        assertEquals("com.work", pausedKept[0].pkg)

        val crossProfileRejected =
            restoredWidgets(
                listOf(workWidget),
                provider = { if (it == 5) "com.work/W" else null },
                canAdd = { true },
                providerUser = { if (it == 5) 0L else null },
            )
        assertEquals(1, crossProfileRejected.size)
        assertTrue(crossProfileRejected[0].isWidgetSlot)
    }

    @Test
    fun savedEditRestorePreventsSearchNowCollisionAndKeepsUnannotatedLiveNowCards() {
        val prefs = HashMap<String, FakePrefs>()
        fun pref(name: String) = prefs.getOrPut(name) { FakePrefs() }
        pref("data").edit().putInt("searchWidgetId", 42).commit()
        val nowJson =
            itemsToJson(
                listOf(
                    Item(0, 0, 0, 1, 1, pkg = "com.s", cls = "Bar", widgetId = 42),
                    Item(0, 0, 0, 1, 1, widgetId = 55),
                ),
            )
        val files =
            mapOf(
                "layout" to mapOf("version" to "3", "pages" to "1", "defaultPage" to "0", "items" to "[]"),
                "data" to mapOf("nowCustom" to nowJson),
            )
        editSaved(::pref, sync = true) {
            restore(
                files,
                layoutReadable = true,
                provider = { id -> if (id == 42) "com.s/Bar" else if (id == 55) "com.live/W" else null },
                canAdd = { true },
            )
        }
        assertEquals(42, pref("data").getInt("searchWidgetId", -1))
        val nowAfter = itemsFromJson(pref("data").getString("nowCustom", "[]")!!)
        assertEquals(listOf(55), nowAfter.map { it.widgetId })
    }

    @Test
    fun subgridOffAvoidsCreatingNewItemOverlap() {
        val subItems =
            listOf(
                Item(0, 0, 0, 1, 1, pkg = "a", cls = "A"),
                Item(0, 2, 0, 1, 1, pkg = "b", cls = "B"),
                Item(0, 0, 2, 1, 1, pkg = "c", cls = "C"),
                Item(0, 2, 2, 1, 1, pkg = "d", cls = "D"),
                Item(0, 1, 1, 1, 1, pkg = "e", cls = "E"),
            )
        val scaled = layoutIn(subItems, saved = 2, current = 1)
        assertEquals(5, scaled.map { it.x to it.y }.toSet().size)
    }

    @Test
    fun resizeGeometrySafeBoundsMaxResizeAndMirroredBlocked() {
        val (hx, hy) =
            clampResizeHandle(540f, 2400f, 31.5f, 1080f, 2400f, minX = 0f, minY = 96f, maxX = 1080f, maxY = 2256f)
        assertEquals(540f, hx, 0.01f)
        assertEquals(2224.5f, hy, 0.01f)
        val edges =
            insetResizeEdges(0f, 0f, 1080f, 2400f, 9f, 1080f, 2400f, minX = 0f, minY = 96f, maxX = 1080f, maxY = 2256f)
        assertEquals(105f, edges[1], 0.01f)
        assertEquals(2247f, edges[3], 0.01f)

        val capped =
            resolveResizeBounds(
                l = 0,
                t = 0,
                r = 2,
                b = 2,
                cx = 5,
                cy = 2,
                edgeMask = 4,
                minW = 1,
                minH = 1,
                cols = 5,
                rows = 6,
                transposed = false,
                mirrored = false,
                maxW = 3,
                maxH = 3,
            ) { _, _, _, _ ->
                true
            }
        assertNotNull(capped)
        assertEquals(3, capped!![2] - capped[0])

        val blocked =
            resolveResizeBounds(
                l = 0,
                t = 0,
                r = 2,
                b = 2,
                cx = 3,
                cy = 2,
                edgeMask = 4,
                minW = 1,
                minH = 1,
                cols = 5,
                rows = 6,
                transposed = false,
                mirrored = true,
            ) { _, _, _, _ ->
                false
            }
        assertNull(blocked)
    }

    @Test
    fun cellEdgeDrawnUnderCloseTargetAndStackPhysics() {
        assertEquals(0, cellEdge(0, 7, 1084))
        assertEquals(1084, cellEdge(7, 7, 1084))
        val existing = Item(0, 0, 0, 2, 2, pkg = "a", cls = "A")
        val missing = Item(0, 0, 0, 2, 2, pkg = "z", cls = "Z")
        assertNull(drawnUnder(listOf(existing), missing))

        val slot = Item(0, 0, 0, 2, 2, pkg = "com.ex", cls = "W", action = WIDGET_SLOT)
        val app = Item(0, 3, 0, 1, 1, pkg = "com.ex", cls = "Main")
        assertEquals(app, closeTarget(listOf(slot, app), "com.ex", "", 0L, listOf(0)))

        assertEquals(0, stackFlipDirection(offset = -1f, vx = 0f, width = 600, minDist = 72f, flingV = 600f))
        assertEquals(1, stackFlipDirection(offset = -150f, vx = 0f, width = 600, minDist = 72f, flingV = 600f))
        val dots = stackDotMetrics(count = 15, shown = 7, width = 100f, dp = 3f)
        assertTrue("Dot pill width (${dots[4]}) must fit inside 100px stack", dots[4] <= 100f)
    }

    @Test
    fun octopiProfileRejectsMalformedAndOverflowAndDockSlotSizeUsesWholeCells() {
        assertNull(resolveOctopiUser("not-a-number-overflow") { it.toLong() })
        assertNull(resolveOctopiUser("-5") { it.toLong() })
        assertNull(resolveOctopiUser("999999999999999") { it.toLong() })

        val dockSlot = Item(DOCK, 0, 0, 1, 1, pkg = "com.ex", cls = "W", action = WIDGET_SLOT)
        val (wDp, _) =
            initialWidgetSizeDp(
                WidgetTarget.HOME,
                dockSlot,
                null,
                0,
                0,
                cellW = 108,
                cellH = 160,
                cols = 10,
                rows = 12,
                sub = 2,
                screenWidthPx = 1080,
                screenHeightPx = 2400,
                dp = 3f,
            )
        assertTrue("Dock 1-col slot width ($wDp dp) should be whole-cell (~72dp), not half-cell (36dp)", wDp >= 60)
    }

    @Test
    fun malformedOrTooDeepChildrenReportedInDroppedAndSharedWidgetColorGate() {
        val nonArray = decodeItems(JSONArray("""[{"page":0,"x":0,"y":0,"folder":true,"children":"oops"}]"""))
        assertTrue("Non-array children must be reported in dropped (#144)", nonArray.dropped.isNotEmpty())
        val tooDeep =
            decodeItems(
                JSONArray(
                    """[{"page":0,"x":0,"y":0,"folder":true,"children":[{"page":0,"x":0,"y":0,"folder":true,"children":[{"page":0,"x":0,"y":0,"folder":true,"children":[{"page":0,"x":0,"y":0,"folder":true,"children":[{"page":0,"x":0,"y":0,"folder":true,"children":[{"page":0,"x":0,"y":0,"pkg":"a","cls":"B"}]}]}]}]}]}]""",
                ),
            )
        assertTrue("Truncated deep children must be reported in dropped (#144)", tooDeep.dropped.isNotEmpty())

        assertFalse(supportsWidgetColors(30))
        assertTrue(supportsWidgetColors(31))
        assertTrue(supportsWidgetColors(36))
        assertFalse(supportsWidgetColors(37))
    }
}
