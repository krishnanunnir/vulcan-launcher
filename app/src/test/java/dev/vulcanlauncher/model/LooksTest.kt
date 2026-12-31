package dev.vulcanlauncher.model

import dev.vulcanlauncher.home.fitItems
import dev.vulcanlauncher.icons.SHAPES
import dev.vulcanlauncher.icons.SHAPE_NAMES
import dev.vulcanlauncher.icons.badgeOutline
import dev.vulcanlauncher.icons.customCorners
import dev.vulcanlauncher.icons.customShape
import dev.vulcanlauncher.icons.parseComponent
import dev.vulcanlauncher.icons.shapeOutline
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LooksTest {
    @Test
    fun fitItemsMovesWhatNoLongerFits() {
        val keep = Item(0, 0, 0, pkg = "a")
        val offGrid = Item(0, 4, 4, pkg = "b") // 5x5 → 4x4
        val lostPage = Item(2, 0, 0, pkg = "c") // 3 pages → 2
        val dock = Item(DOCK, 4, 0, pkg = "d") // 5 dock slots → 4
        val wide = Item(1, 0, 0, w = 5, h = 2, widgetId = 7)
        val out = fitItems(listOf(keep, offGrid, lostPage, dock, wide), pages = 2, cols = 4, rows = 4, dockCols = 4)
        assertEquals(5, out.size)
        assertTrue(keep in out)
        assertEquals(Item(0, 1, 0, pkg = "b"), out.first { it.pkg == "b" })
        assertEquals(Item(0, 2, 0, pkg = "c"), out.first { it.pkg == "c" })
        assertEquals(Item(DOCK, 0, 0, pkg = "d"), out.first { it.pkg == "d" })
        assertEquals(Item(1, 0, 0, w = 4, h = 2, widgetId = 7), out.first { it.isWidget })
    }

    @Test
    fun fitItemsMovesNegativeCellsAndEmptySizes() {
        val keep = Item(0, 0, 0, pkg = "a")
        // As read from outside: wellFormed puts a bad cell off the grid, and fitItems moves it.
        val out =
            fitItems(
                listOf(keep, Item(0, -1, 0, pkg = "b"), Item(0, 2, 2, w = 0, h = -3, pkg = "c"))
                    .mapNotNull(::wellFormed),
                pages = 1,
                cols = 4,
                rows = 4,
                dockCols = 4,
            )
        assertEquals(listOf(keep, Item(0, 1, 0, pkg = "b"), Item(0, 2, 0, pkg = "c")), out)
    }

    @Test
    fun fitItemsKeepsItemWhenNoRoom() {
        val a = Item(0, 0, 0, pkg = "a")
        val b = Item(1, 0, 0, pkg = "b")
        assertEquals(listOf(a, b), fitItems(listOf(a, b), pages = 1, cols = 1, rows = 1, dockCols = 1))
    }

    @Test
    fun shapes() {
        assertNull(shapeOutline("system"))
        for (s in SHAPES.drop(1)) shapeOutline(s)!!.forEach { (x, y) ->
            assertTrue(s, x in -1e-4f..1.0001f && y in -1e-4f..1.0001f)
        }
        shapeOutline("circle")!!.forEach { (x, y) -> assertEquals(0.5, hypot(x - 0.5, y - 0.5), 1e-4) }
        assertEquals(listOf(0f to 0f, 1f to 0f, 1f to 1f, 0f to 1f), shapeOutline("square"))
        assertEquals(6, shapeOutline("hexagon")!!.size)
        // A teardrop badge's sharp corner points at the icon's centre, wherever the badge sits.
        for ((pos, point) in
            mapOf(
                "topRight" to (0f to 1f),
                "topLeft" to (1f to 1f),
                "bottomRight" to (0f to 0f),
                "bottomLeft" to (1f to 0f),
            )) assertTrue(pos, point in badgeOutline("teardrop", pos))
        assertEquals(shapeOutline("circle"), badgeOutline("circle", "bottomLeft"))
        assertEquals(SHAPES.size, SHAPE_NAMES.size)
    }

    @Test
    fun customShapes() {
        val v = "custom:c30,r20,s0,s30"
        assertEquals(listOf('c' to 30, 'r' to 20, 's' to 0, 's' to 30), customCorners(v))
        assertEquals(v, customShape(customCorners(v)!!))
        // Four round corners of 50 % make the circle; four of 0 % the square, whatever their style.
        shapeOutline("custom:r50,r50,r50,r50")!!.forEach { (x, y) -> assertEquals(0.5, hypot(x - 0.5, y - 0.5), 1e-4) }
        assertEquals(shapeOutline("square"), shapeOutline("custom:c0,s0,r0,c0"))
        // A cut corner is one straight edge between its two ends.
        assertEquals(
            listOf(0f to 0.3f, 0.3f to 0f),
            shapeOutline("custom:c30,r0,r0,r0")!!.take(2).map { (x, y) ->
                Math.round(x * 1000) / 1000f to Math.round(y * 1000) / 1000f
            },
        )
        // A squircle corner bulges past a round one of the same size, toward the corner.
        val round = shapeOutline("custom:r40,r0,r0,r0")!![8]
        val squircle = shapeOutline("custom:s40,r0,r0,r0")!![8]
        assertTrue(squircle.first < round.first && squircle.second < round.second)
        for (bad in
            listOf(
                "custom:r20,r20,r20",
                "custom:r60,r0,r0,r0",
                "custom:x10,r0,r0,r0",
                "custom:r+5,r0,r0,r0",
                "r20",
            )) assertNull(bad, customCorners(bad))
        val shape = LOOKS.first { it.key == "shape" }
        assertTrue(shape.accepts(v))
        assertTrue(!shape.accepts("custom:r60,r0,r0,r0"))
        assertTrue(!LOOKS.first { it.key == "folderBg" }.accepts(v))
    }

    @Test
    fun parseComponent() {
        assertEquals("com.a/com.a.Main", parseComponent("ComponentInfo{com.a/com.a.Main}"))
        assertEquals("com.a/com.a.Main", parseComponent("ComponentInfo{com.a/.Main}"))
        assertNull(parseComponent("ComponentInfo{com.a}"))
        assertNull(parseComponent(":LAUNCHER_ACTION_APP_DRAWER"))
    }

    @Test
    fun choicesHaveTheirDefault() {
        for (c in LOOKS) {
            assertTrue(c.key, c.default in c.values)
            // Every value has a name: a string resource, or untranslated text (numbers, sizes).
            assertEquals(c.key, c.values.size, maxOf(c.names.size, c.shown.size))
            c.values.indices.forEach { i -> assertTrue("${c.key} $i", i < c.names.size || c.shown[i].isNotEmpty()) }
        }
    }

    @Test
    fun preNovaDefaultsAreChangedValidChoices() {
        // "glance" is no longer a setting: it turns into a clock item.
        for ((k, v) in PRE_NOVA_DEFAULTS - "glance") {
            val c = choiceOf(k)!!
            assertTrue(k, v in c.values && v != c.default)
        }
    }

    /**
     * Every setting of a sectioned page shows in exactly one of its sections, and every section key is a real setting.
     */
    @Test
    fun sectionsCoverEverySetting() {
        for ((group, sections) in SECTIONS) {
            val listed = sections.flatMap { it.second }.flatMap { it.split('+') }.filterNot { it.startsWith("@") }
            assertEquals(group, listed.size, listed.toSet().size)
            val keys =
                LOOKS.filter { it.group == group }.map { it.key } +
                    if (group == LOOK) listOf("iconPack", "nightIconPack") else emptyList()
            assertEquals(group, keys.toSet(), listed.toSet())
        }
    }

    /** A section stays short enough to read; a full one gets a sibling section. Gestures are one row per input. */
    @Test
    fun sectionsStayShort() {
        for ((group, sections) in SECTIONS) for ((title, keys) in sections) if (keys !== GESTURE_KEYS)
            assertTrue("$group section $title has ${keys.size} rows", keys.size <= MAX_SECTION_ROWS)
    }

    /**
     * The three options added for #338 and #323: on, centred and always shown, so an install that never touches them
     * looks exactly as it did, and both page indicator options stay in that one sheet's row.
     */
    @Test
    fun theWorkBadgeAndIndicatorOptionsKeepWhatHomeDrewBefore() {
        val badge = choiceOf("workBadge")!!
        assertEquals(LOOK, badge.group)
        assertEquals(setOf("on", "off"), badge.values.toSet())
        assertEquals("on", badge.default)
        val align = choiceOf("indicatorAlign")!!
        assertEquals(HOME, align.group)
        assertEquals("center", align.default)
        assertEquals("off", choiceOf("indicatorAutoHide")!!.default)
        // Clubbed into the Page indicator sheet: the section keeps the rows it had.
        assertEquals("indicator+indicatorColor+indicatorAlign+indicatorAutoHide", FOCUS_TARGET["indicatorAlign"])
        assertEquals(FOCUS_TARGET["indicatorAlign"], FOCUS_TARGET["indicatorAutoHide"])
    }

    @Test
    fun pagePaddingReadsSidesTopAndBottom() {
        assertEquals(Triple(16, 8, 24), paddingOf("16x8x24"))
        // Two numbers, from before top and bottom were split (#96): the second is both.
        assertEquals(Triple(16, 8, 8), paddingOf("16x8"))
        assertEquals(Triple(0, 0, 0), paddingOf("0x0"))
        // Out of range is held to the last step; anything else, such as the old one-number value, is none.
        assertEquals(Triple(48, 0, 0), paddingOf("99x0"))
        assertEquals(Triple(0, 0, 0), paddingOf("32"))
        assertEquals(Triple(0, 0, 0), paddingOf("16xax8"))
        assertEquals(Triple(0, 0, 0), paddingOf(""))
    }

    @Test
    fun dockPaddingReadsSidesAndVertical() {
        assertEquals(16 to 8, dockPaddingOf("16x8"))
        assertEquals(0 to 0, dockPaddingOf("0x0"))
        assertEquals(32 to 16, dockPaddingOf("99x99"))
        assertEquals(0 to 0, dockPaddingOf("16"))
        assertEquals(0 to 0, dockPaddingOf("16x8x4"))
        assertEquals(0 to 0, dockPaddingOf(""))
        assertTrue(choiceOf("folderIconColor")!!.takesAlpha)
        assertTrue(choiceOf("searchColor")!!.takesAlpha)
        assertTrue(!choiceOf("folderColor")!!.takesAlpha)
    }

    @Test
    fun gridNumbersStayWithinTheirSetting() {
        fun c(key: String) = choiceOf(key)!!
        assertEquals(9, c("pages").intOf("100000"))
        assertEquals(2, c("cols").intOf("-4"))
        assertEquals(5, c("dockCols").intOf("five"))
        assertEquals(6, c("rows").intOf(null))
        assertEquals(7, c("rows").intOf("7"))
    }

    @Test
    fun aHugeSizeDoesNotOverflowIntoAFit() {
        val huge = Item(0, 1, 0, w = Int.MAX_VALUE, h = 1, pkg = "a")
        val moved = fitItems(listOfNotNull(wellFormed(huge)), 1, 5, 5, 5).single()
        assertEquals(5, moved.w)
        assertEquals(
            Item(0, MAX_CELL, MAX_CELL, w = MAX_CELL, h = 1),
            itemsFromJson(itemsToJson(listOf(Item(0, 1, 2, w = Int.MAX_VALUE, h = Int.MIN_VALUE)))).single(),
        )
    }

    /** Only settings home reads when used skip the rebuild; a new one is rebuilt for until it's proven otherwise. */
    @Test
    fun onlyUseTimeSettingsSkipTheRebuild() {
        val live = LOOKS.filter { it.reload == Reload.LIVE }.map { it.key }.toSet()
        assertEquals(
            GESTURE_KEYS.toSet() - setOf("g_swipeUp", "g_swipeRight") +
                setOf("homeButton", "homeFirst", "longMenu", "haptics"),
            live,
        )
    }

    @Test
    fun popupActionsAreTokensPerPlace() {
        val default = popupItemsOf(POPUP_ITEMS_DEFAULT)
        assertTrue("hide.drawer" in default && "hide.home" !in default && "saveApk.home" !in default)
        // Stored in one fixed order, whatever order they were ticked in; unknown tokens are dropped.
        assertEquals("uninstall.drawer,saveApk.home", popupItemsValue(setOf("saveApk.home", "uninstall.drawer")))
        assertEquals(setOf("store.home"), popupItemsOf("store.home,bogus,close.drawer"))
        assertEquals(POPUP_ITEMS_DEFAULT, popupItemsValue(default))
        val c = choiceOf("popupItems")!!
        assertTrue(c.accepts("") && c.accepts("saveApk.drawer") && c.accepts(POPUP_ITEMS_DEFAULT))
        assertTrue(!c.accepts("relaunch.home") && !c.accepts("store") && !c.accepts("store.home,"))
    }

    @Test
    fun closingTheDockNeedsAWayToShowItAgain() {
        assertTrue(!togglesDock { "none" })
        assertTrue(togglesDock { if (it == "homeButton") "toggledock" else "none" })
        assertTrue(togglesDock { if (it == "g_swipeDown") "toggledock" else "none" })
    }

    private companion object {
        const val MAX_SECTION_ROWS = 8
    }

    /**
     * `looks.str("dokBg")` compiles, and throws when it runs. Every key the sources read by name must be a setting.
     * Keys built at run time ("g_$gesture", "c_$role") aren't covered.
     */
    @Test
    fun everyKeyReadExists() {
        val read = Regex("""(?:\blooks\.(?:str|int|on|color)|\bthemed)\(\s*"(\w+)"""")
        val inLooks = Regex("""\b(?:str|int|on)\(\s*"(\w+)"""")
        val known = LOOKS.map { it.key }.toSet()
        val unknown =
            java.io
                .File("src/main/java")
                .walk()
                .filter { it.extension == "kt" }
                .flatMap { f ->
                    val text = f.readText()
                    val keys = read.findAll(text) + if (f.name == "Looks.kt") inLooks.findAll(text) else emptySequence()
                    keys.map { it.groupValues[1] }.filter { it !in known }.map { "${f.name}: $it" }
                }
        assertEquals(emptyList<String>(), unknown.toList())
    }

    /** Kotlin sources under src/main, by file name. */
    private fun sources() = java.io.File("src/main/java").walk().filter { it.extension == "kt" }

    /**
     * Every value code compares a setting to (`str("k") == "v"`, `in listOf(…)`, a `when` branch) is one the setting
     * has, so renaming or dropping a value fails here instead of leaving a branch that can never run.
     */
    @Test
    fun everyComparedValueExists() {
        val values = LOOKS.associate { it.key to it.values.toSet() }
        val quoted = Regex(""""([^"]*)"""")
        val compare = Regex("""\bstr\(\s*"(\w+)"\s*\)\s*(?:==|!=)\s*"([^"]*)"""")
        val among = Regex("""\bstr\(\s*"(\w+)"\s*\)\s*!?in\s*(?:listOf|setOf)\(([^)]*)\)""")
        val whenOn = Regex("""\bwhen\s*\(\s*(?:\w+\.)*str\(\s*"(\w+)"\s*\)\s*\)\s*\{""")
        val branch = Regex("""^\s*((?:"[^"]*"\s*,\s*)*"[^"]*")\s*->""", RegexOption.MULTILINE)
        val bad =
            sources()
                .flatMap { f ->
                    val text = f.readText()
                    val uses =
                        compare.findAll(text).map { it.groupValues[1] to listOf(it.groupValues[2]) } +
                            among.findAll(text).map { m ->
                                m.groupValues[1] to quoted.findAll(m.groupValues[2]).map { it.groupValues[1] }.toList()
                            } +
                            whenOn.findAll(text).map { m ->
                                // The when's own block, brace-matched; its branches' literal values.
                                var depth = 1
                                var i = m.range.last + 1
                                while (i < text.length && depth > 0) {
                                    if (text[i] == '{') depth++ else if (text[i] == '}') depth--
                                    i++
                                }
                                val block = text.substring(m.range.last + 1, i)
                                m.groupValues[1] to
                                    branch
                                        .findAll(block)
                                        .flatMap { b -> quoted.findAll(b.groupValues[1]).map { it.groupValues[1] } }
                                        .toList()
                            }
                    uses.flatMap { (k, vs) ->
                        val known = values[k] ?: return@flatMap emptyList()
                        vs.filter { it !in known }.map { "${f.name}: $k == \"$it\"" }
                    }
                }
                .toList()
        assertEquals(emptyList<String>(), bad)
    }

    /** The typed settings list exactly their setting's values, in order, and fall back to its default. */
    @Test
    fun typedChoicesMatchTheirSettings() {
        fun values(k: String) = LOOKS.first { it.key == k }.values
        fun default(k: String) = LOOKS.first { it.key == k }.default
        assertEquals(values("dockBg"), DockBg.entries.map { it.key })
        assertEquals(values("drawerStyle"), DrawerStyle.entries.map { it.key })
        assertEquals(values("badges"), BadgeMode.entries.map { it.key })
        assertEquals(values("nightMode"), NightMode.entries.map { it.key })
        assertEquals(values("drawerSort"), DrawerSort.entries.map { it.key })
        assertEquals(default("dockBg"), DockBg.of("?").key)
        assertEquals(default("drawerStyle"), DrawerStyle.of("?").key)
        assertEquals(default("badges"), BadgeMode.of("?").key)
        assertEquals(default("nightMode"), NightMode.of("?").key)
        assertEquals(default("drawerSort"), DrawerSort.of("?").key)
    }

    /** The typed settings are read only through their owner (Choices.kt), never by key, so no reader keeps a copy. */
    @Test
    fun typedChoicesHaveOneReader() {
        val read = Regex("""\b(?:str|raw)\(\s*"(?:dockBg|drawerStyle|badges|nightMode)"\s*\)""")
        val found =
            sources()
                .filter { it.name != "Choices.kt" }
                .flatMap { f -> read.findAll(f.readText()).map { "${f.name}: ${it.value}" } }
                .toList()
        assertEquals(emptyList<String>(), found)
    }

    @Test
    fun gestureActionPickerCoversEveryAction() {
        val listed =
            dev.vulcanlauncher.settings.GESTURE_LAUNCHER_ACTIONS +
                dev.vulcanlauncher.settings.GESTURE_SYSTEM_ACTIONS +
                listOf("none")
        assertEquals(ACTIONS.size, listed.size)
        assertEquals(ACTIONS.toSet(), listed.toSet())
    }

    /** #362: Settings search resolves option labels safely even when Choice.names contains 0 sentinels. */
    @Test
    fun choiceNamesNeverPassZeroResourceId() {
        for (c in LOOKS + PAGE_CHOICES) {
            for (i in c.values.indices) {
                val label =
                    c.name(i) { id ->
                        assertTrue("${c.key}[$i] passed 0 resource id", id != 0)
                        "res_$id"
                    }
                if (c.names.isNotEmpty() || c.shown.isNotEmpty()) {
                    assertTrue("${c.key}[$i] resolved empty label", label.isNotEmpty())
                }
            }
        }
    }

    /** #347: Landscape side dock honors auto (phones < 600dp), side (tablets too), and bottom overrides. */
    @Test
    fun dockOnSideRespectsModeAndTabletThreshold() {
        val land = android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val port = android.content.res.Configuration.ORIENTATION_PORTRAIT
        assertTrue(dockOnSide(land, 411, "auto"))
        assertTrue(dockOnSide(land, 599, "auto"))
        assertTrue(!dockOnSide(land, 600, "auto"))
        assertTrue(!dockOnSide(land, 800, "auto"))
        assertTrue(dockOnSide(land, 800, "side"))
        assertTrue(dockOnSide(land, 411, "side"))
        assertTrue(!dockOnSide(land, 411, "bottom"))
        assertTrue(!dockOnSide(land, 800, "bottom"))
        assertTrue(!dockOnSide(port, 411, "side"))
        assertTrue(!dockOnSide(port, 800, "side"))
    }
}
