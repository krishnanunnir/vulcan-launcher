package dev.vulcanlauncher

import dev.vulcanlauncher.home.fitItems
import dev.vulcanlauncher.icons.Appfilter
import dev.vulcanlauncher.icons.readAppfilter
import dev.vulcanlauncher.importer.ImportRow
import dev.vulcanlauncher.importer.importToItems
import dev.vulcanlauncher.importer.importedPrefs
import dev.vulcanlauncher.importer.intentShortcut
import dev.vulcanlauncher.model.DOCK
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.MAX_CELL
import dev.vulcanlauncher.model.PAGES_CHOICE
import dev.vulcanlauncher.model.WORK_AT
import dev.vulcanlauncher.model.dataTypeFixes
import dev.vulcanlauncher.model.decodeLayout
import dev.vulcanlauncher.model.intOf
import dev.vulcanlauncher.model.itemsFromJson
import dev.vulcanlauncher.model.layoutFile
import dev.vulcanlauncher.model.legacyBackupFiles
import dev.vulcanlauncher.model.loadLayout
import dev.vulcanlauncher.model.readableBackup
import dev.vulcanlauncher.model.readableBackupFiles
import dev.vulcanlauncher.model.writeAtomically
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What stored, restored and imported data that this build didn't write turns into: each case is an input that once
 * crashed home or misplaced items (the commit that fixed it is named).
 */
class BoundaryTest {
    // A 6x5 grid with one page and a 5-cell dock, as home reads a stored layout: decoded, then fitted to the grid.
    private fun home(json: String, overlapOk: Boolean = false) =
        fitItems(itemsFromJson(json), 1, 6, 5, 5, overlapOk = overlapOk)

    @Test
    fun aNegativeCellOrAZeroSizeMovesOntoTheGrid() { // ef94dd8
        val out =
            home(
                """[{"page":0,"x":0,"y":0,"pkg":"a"},{"page":0,"x":-3,"y":-1,"pkg":"b"},{"page":0,"x":2,"y":2,"w":0,"h":-4,"pkg":"c"}]""",
            )
        assertEquals(Item(0, 0, 0, pkg = "a"), out[0])
        assertEquals(Item(0, 1, 0, pkg = "b"), out[1])
        // Size 0 is size 1, and its spot (now that it is off the grid) is the first free one.
        assertEquals(Item(0, 2, 0, pkg = "c"), out[2])
    }

    @Test
    fun aHugeSizeOrPositionCannotOverflowTheFit() { // e3a4a57
        val out =
            home(
                """[{"page":0,"x":1,"y":0,"w":2147483647,"h":1,"pkg":"a"},{"page":0,"x":2147483647,"y":0,"pkg":"b"}]""",
            )
        assertEquals(listOf(Item(0, 0, 0, 6, 1, pkg = "a"), Item(0, 0, 1, pkg = "b")), out)
        // Read back, a cell is held within MAX_CELL, so x + w can't wrap round to a small number.
        val read = itemsFromJson("""[{"page":0,"x":2147483647,"y":-2147483648}]""")[0]
        assertTrue(read.x in 0..MAX_CELL && read.y in 0..MAX_CELL)
    }

    @Test
    fun aDockItemOffTheDockMovesIntoIt() {
        val out =
            home(
                """[{"page":-1,"x":-1,"y":0,"pkg":"a"},{"page":-1,"x":1,"y":3,"pkg":"b"},{"page":-7,"x":0,"y":0,"pkg":"c"}]""",
            )
        assertEquals(listOf(Item(-1, 0, 0, pkg = "a"), Item(-1, 1, 0, pkg = "b"), Item(-1, 2, 0, pkg = "c")), out)
    }

    @Test
    fun aHomeItemOnAPageThatIsntThereMovesToTheFirstPage() {
        assertEquals(listOf(Item(0, 0, 0, pkg = "a")), home("""[{"page":2147483647,"x":0,"y":0,"pkg":"a"}]"""))
    }

    @Test
    fun overlappingItemsAreSeparatedUnlessOverlapIsChosen() { // b64cabc
        val json = """[{"page":0,"x":0,"y":0,"w":2,"h":2,"widgetId":5},{"page":0,"x":1,"y":1,"pkg":"a"}]"""
        assertEquals(Item(0, 2, 0, pkg = "a"), home(json)[1])
        assertEquals(Item(0, 1, 1, pkg = "a"), home(json, overlapOk = true)[1])
    }

    @Test
    fun aSettingNumberIsHeldToTheSettingsRange() { // a97d0a2
        val pages = PAGES_CHOICE
        assertEquals(listOf(9, 1, 1, 1, 3), listOf("100000", "-5", "abc", null, "3").map(pages::intOf))
    }

    @Test
    fun anImportedRowWithABadPlaceStaysOnTheGrid() { // 5e37e9b
        fun row(container: Long, screen: Long, x: Double, y: Double = 0.0, sx: Double = 1.0, sy: Double = 1.0) =
            ImportRow(1, "t", "#Intent;component=p/.A;end", container, screen, x, y, sx, sy, 0, 0, 0)
        val l =
            importToItems(
                listOf(
                    row(-101, -2, -3.0),
                    row(-100, -5, 1.0),
                    row(-100, 9_000_000_000, 0.0),
                    row(-100, 0, 1.0, 1.0, 0.0, -2.0),
                ),
                emptyMap(),
                5,
            )
        // A page past what Vulcan has is said to have no room, not kept where home never shows it.
        assertEquals(listOf(-1 to 0, 0 to 1, 0 to MAX_CELL), l.items.map { it.page to it.x })
        assertEquals(1, l.noRoom)
        // A span of 0 or less is a size of 1, and off the grid for home to move to the first free cell.
        assertEquals(1 to 1, l.items[2].w to l.items[2].h)
        // A NaN cell (roundToInt throws on it) once failed the whole import: it is off the grid like any bad cell.
        assertEquals(
            MAX_CELL,
            importToItems(listOf(row(-100, 0, Double.NaN, sx = Double.NaN)), emptyMap(), 5).items.single().x,
        )
        // A malformed escape in a shortcut id drops that shortcut, not the import.
        assertNull(intentShortcut("#Intent;package=p;S.shortcut_id=%zz;end"))
    }

    @Test
    fun anImportedGridSettingIsHeldToTheSettingsRange() {
        val xml =
            """<map><int name="desktop_grid_cols" value="100" /><int name="dock_grid_cols" value="0" /><string name="desktop_grid_rows">x</string></map>"""
        assertEquals(mapOf("cols" to "12", "dockCols" to "2"), importedPrefs(xml))
    }

    @Test
    fun aRestoredFlagOrStringOfTheWrongTypeIsPutRight() { // ef6086b, ef94dd8
        assertEquals(
            mapOf("welcome" to false, "groups" to "true"),
            dataTypeFixes(mapOf("welcome" to "false", "groups" to true, "hidden" to "[]")),
        )
        // A value a flag can't be is false, as a restore has always written it: left as text, getBoolean threw on every
        // start.
        assertEquals(mapOf("welcome" to false), dataTypeFixes(mapOf("welcome" to "on")))
        // The Work tab's place restored as text is an int again (getInt threw on it), and one that isn't a number goes.
        assertEquals(mapOf(WORK_AT to 2, "x" to "1.5"), dataTypeFixes(mapOf(WORK_AT to "2", "x" to 1.5)))
        assertEquals(mapOf(WORK_AT to null), dataTypeFixes(mapOf(WORK_AT to "two")))
    }

    @Test
    fun aBackupsSubgridOtherThanOneOrTwoIsTheSettingsOwn() { // 68dc274
        val (files, _) =
            readableBackupFiles(org.json.JSONObject("""{"format":"vulcan-backup-2","home":{"sub":7,"items":[]}}""")) {
                _,
                _ ->
                null
            }
        assertEquals("1", files.getValue("layout")["sub"])
        // A format 1 backup's layout is read as home would read it: a newer one is refused, not restored to be set
        // aside.
        val old =
            org.json.JSONObject(
                """{"format":"vulcan-backup-1","layout":{"items":"[{\"page\":0,\"x\":-1,\"y\":0}]","version":"4"}}""",
            )
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { legacyBackupFiles(old) }
        old.getJSONObject("layout").remove("version")
        assertEquals(layoutFile(listOf(Item(0, MAX_CELL, MAX_CELL)), 1, 1, 0), legacyBackupFiles(old).first["layout"])
    }

    @Test
    fun aStoredLayoutIsDecodedOnceAndSaysWhatItLeftOut() { // 0cdc623, 927f199, 68dc274
        val items =
            """[{"page":0,"x":0,"y":0,"pkg":"a"},{"page":"oops"},{"page":0,"x":1,"y":0,"folder":true,"children":[]}]"""
        val d = decodeLayout(items, "2", "2")
        assertEquals(listOf(Item(0, 0, 0, pkg = "a")), d.value!!.items)
        assertEquals(2, d.value!!.sub)
        // A folder left with no children is dropped with the unreadable item: home keeps the text before saving over
        // it.
        assertEquals(listOf("item 1", "item 2"), d.dropped)
        // A layout from a newer build isn't read at all, however it looks: its items may mean something else.
        assertNull(decodeLayout("[]", "4", "1").value)
        // Neither is one that isn't a list, or a value restored as the wrong type.
        for (bad in listOf("{", "{}", "5", null, 7)) assertNull(decodeLayout(bad, "2", "1").value)
        // No version is version 1, whose positions are in the current subgrid factor; so is one that isn't 1 or 2.
        assertNull(decodeLayout("[]", null, null).value!!.sub)
        assertEquals(listOf("sub 7"), decodeLayout("[]", "2", "7").repaired)
        assertNull(decodeLayout("[]", "2", true).value!!.sub)
    }

    private fun appfilter(xml: String) =
        org.kxml2.io.KXmlParser().let { p ->
            p.setInput(java.io.StringReader(xml))
            Appfilter().also { f -> runCatching { readAppfilter(p, f) } }
        }

    @Test
    fun anIconPacksDateIconsAreReadBesideItsFixedOnes() {
        val f =
            appfilter(
                """<resources><item component="ComponentInfo{g/g.C}" drawable="cal_31"/><calendar component="ComponentInfo{g/g.C}" prefix="cal_"/>
            <calendar component="ComponentInfo{g/g.C}" prefix="other_"/><calendar component="ComponentInfo{h/h.C}"/><calendar prefix="x_"/></resources>""",
            )
        assertEquals(mapOf("g/g.C" to "cal_31"), f.map)
        assertEquals(mapOf("g/g.C" to "cal_"), f.calendars)
    }

    @Test
    fun anIconPacksBadTagKeepsTheEntriesBeforeIt() { // 67eb179
        val f =
            appfilter(
                """<resources><item component="ComponentInfo{a/a.A}" drawable="x"/><item component="ComponentInfo{a/a.A}" drawable="y"/>
            <item component="nonsense" drawable="z"/><item drawable="w"/><iconback img1="b1" img2="b2"/><scale factor="NaN"/>
            <item component="ComponentInfo{b/b.B}" drawable="b"/><broken <item component="ComponentInfo{c/c.C}" drawable="c"/></resources>""",
            )
        assertEquals(mapOf("a/a.A" to "x", "b/b.B" to "b"), f.map)
        assertEquals(listOf("b1", "b2"), f.back)
        assertEquals(1f, f.scale)
        for ((v, want) in
            listOf(
                "0.8" to 0.8f,
                "1.5" to 1f,
                "0.1" to 0.3f,
                "0" to 1f,
                "-2" to 1f,
                "Infinity" to 1f,
                "x" to 1f,
            )) assertEquals(
            v,
            want,
            appfilter("""<resources><scale factor="$v"/></resources>""").scale,
        )
        val multi =
            appfilter("""<resources><iconmask img1="m1" img2="m2"/><iconupon img1="u1" img2="u2"/></resources>""")
        assertEquals(listOf("m1", "m2"), multi.masks)
        assertEquals(listOf("u1", "u2"), multi.upons)
        assertTrue(dev.vulcanlauncher.icons.maskDrawsShape(intArrayOf(0, 0, 0, 0), 255))
        org.junit.Assert.assertFalse(dev.vulcanlauncher.icons.maskDrawsShape(intArrayOf(255, 255, 255, 255), 0))
    }

    @Test
    fun aFileIsWrittenWholeOrNotAtAllAndAFailureIsThrown() { // 9889fb5, 0c1a90d
        val dir = java.nio.file.Files.createTempDirectory("vulcan").toFile()
        try {
            val f = java.io.File(dir, "a.json")
            f.writeAtomically("one")
            f.writeAtomically("two")
            assertEquals("two", f.readText())
            // A target that can't be replaced (here a directory with a file in it): the caller hears of it, no temp is
            // left.
            val busy =
                java.io.File(dir, "busy").apply {
                    mkdir()
                    java.io.File(this, "x").writeText("x")
                }
            org.junit.Assert.assertThrows(java.io.IOException::class.java) { busy.writeAtomically("three") }
            assertEquals(listOf("a.json", "busy"), dir.list()!!.sorted())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aLayoutItCantReadStaysStoredUntilTheUserEdits() { // prior-art review, section 3
        val mine = listOf(Item(0, 0, 0, pkg = "a"), Item(DOCK, 0, 0, pkg = "d"))
        val backup = readableBackup(emptyMap(), mine, 1, emptyMap(), emptyList()) { "s$it" }.toString()
        // A newer build's layout, after a downgrade: the newest readable backup stands in, the stored text is set
        // aside.
        val newer = mapOf("items" to """[{"page":0,"x":0,"y":0,"pkg":"n","v4":1}]""", "version" to "4", "sub" to "1")
        for (launch in
            1..2) { // the next start on the same build reads it the same way: nothing saved over it in between
            val l = loadLayout(newer, sequenceOf("not a backup", backup), 1)
            assertTrue(l.standIn)
            assertEquals(mine, l.layout.items)
            assertEquals("layout-v4.json", l.setAside)
            // What Store.layoutReadable checks before the saves and sweeps that would act on the stand-in.
            assertNull(decodeLayout(newer["items"], newer["version"], newer["sub"]).value)
        }
        // A build that reads version 4 gets the stored layout back, not the stand-in.
        val back = loadLayout(newer, sequenceOf(backup), 1, readable = 4)
        assertEquals(false, back.standIn)
        assertEquals(listOf(Item(0, 0, 0, pkg = "n")), back.layout.items)
        // The first edit saves as usual (layoutFile is what Store.save writes), and from then on that is what loads.
        val edited = loadLayout(layoutFile(mine + Item(0, 1, 0, pkg = "b"), 1, 1, 0), sequenceOf(backup), 1)
        assertEquals(false, edited.standIn)
        assertEquals(mine + Item(0, 1, 0, pkg = "b"), edited.layout.items)
        assertNull(edited.setAside)
        // No backup to recover from: home is empty, and still a stand-in. A value of the wrong type is unreadable, not
        // empty.
        assertTrue(loadLayout(mapOf("items" to 7), emptySequence(), 1).let { it.standIn && it.layout.items.isEmpty() })
        assertEquals(false, loadLayout(emptyMap(), emptySequence(), 1).standIn)
    }
}
