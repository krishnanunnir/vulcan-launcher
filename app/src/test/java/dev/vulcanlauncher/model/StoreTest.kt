package dev.vulcanlauncher.model

import dev.vulcanlauncher.home.widgetSizes
import dev.vulcanlauncher.importer.REPIN_SHORTCUTS
import dev.vulcanlauncher.importer.readAtMost
import dev.vulcanlauncher.settings.pickerResult
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreTest {
    @Test
    fun refusedBackupsSayWhy() {
        assertEquals(dev.vulcanlauncher.R.string.backup_empty, notBackupReason(" \n"))
        assertEquals(dev.vulcanlauncher.R.string.backup_empty, notBackupReason("\uFEFF"))
        assertEquals(dev.vulcanlauncher.R.string.backup_other_launcher, notBackupReason("PK\u0003\u0004rest"))
        assertEquals(dev.vulcanlauncher.R.string.backup_newer, notBackupReason("""{"format":"vulcan-backup-9"}"""))
        assertEquals(dev.vulcanlauncher.R.string.not_vulcan_backup, notBackupReason("""{"format":"vulcan-backup-2"}"""))
        assertEquals(dev.vulcanlauncher.R.string.not_vulcan_backup, notBackupReason("""{"a":1}"""))
        assertEquals(dev.vulcanlauncher.R.string.not_vulcan_backup, notBackupReason("<html>"))
    }

    @Test
    fun widgetStacks() {
        val a = Item(1, 2, 0, 4, 2, widgetId = 7)
        val stack = a.withWidgets(a.widgetIds + listOf(8, 9))!!
        assertEquals(listOf(7, 8, 9), stack.widgetIds)
        assertEquals(Triple(1, 2, 4), Triple(stack.page, stack.x, stack.w))
        // Survives the store, so the stack is still whole after a restart or a backup.
        assertEquals(listOf(7, 8, 9), itemsFromJson(itemsToJson(listOf(stack)))[0].widgetIds)
        // Unstacking the front widget leaves the rest; the last one left is a plain widget.
        assertEquals(listOf(8, 9), stack.withWidgets(stack.widgetIds - 7)!!.widgetIds)
        assertEquals(emptyList<Item>(), stack.withWidgets(listOf(9))!!.children)
        assertEquals(null, stack.withWidgets(emptyList()))
        assertEquals(emptyList<Int>(), Item(0, 0, 0, pkg = "p", cls = "c").widgetIds)
        // A widget stacked onto another keeps its own padding and colour (through the store), for when it leaves.
        val b = Item(0, 0, 0, widgetId = 8, pad = 200, tint = "#2F5E46")
        val two = itemsFromJson(itemsToJson(listOf(a.copy(pad = 0).withWidgets(listOf(7, 8), b.stacked)!!)))[0]
        assertEquals(listOf(0 to "", 200 to "#2F5E46"), listOf(two, two.children[0]).map { it.pad to it.tint })
        assertEquals(200, two.withWidgets(listOf(7, 8, 9))!!.children[0].pad)
        // Unstacking the front widget restores the sole surviving child's own saved padding and colour.
        val loneB = two.withWidgets(listOf(8))!!
        assertEquals(200 to "#2F5E46", loneB.pad to loneB.tint)
        // Fronting what is left of a stack, a widget shows the stack's look and still keeps its own for when it leaves.
        val c = Item(0, 0, 0, widgetId = 9, pad = 50)
        val three = two.withWidgets(listOf(7, 8, 9), two.children + c)!!
        val bc = itemsFromJson(itemsToJson(listOf(three.withWidgets(listOf(8, 9))!!)))[0]
        assertEquals(0 to "", bc.pad to bc.tint)
        assertEquals(listOf(200 to "#2F5E46", 50 to ""), bc.stacked.map { it.pad to it.tint })
        assertEquals(200 to "#2F5E46", bc.withWidgets(listOf(8))!!.let { it.pad to it.tint })
        assertEquals(null, bc.withWidgets(listOf(8))!!.own)
        val cb =
            Item(
                0,
                0,
                0,
                pkg = "p",
                cls = "A",
                action = WIDGET_SLOT,
                pad = 100,
                children =
                    listOf(
                        Item(0, 0, 0, pkg = "p", cls = "B", action = WIDGET_SLOT, pad = 25),
                    ),
            )
        val filled = cb.fillSlot(cb.spots[1], 40)!!
        assertEquals(listOf(100, 25), listOf(filled.pad, filled.stacked[0].pad))
        // A dock widget's size on home comes through a restore too: its spot, then the widget added there.
        val docked = Item(-1, 0, 0, w = 2, widgetId = 7, pkg = "p", cls = "A", homeW = 4, homeH = 3)
        val spot = itemsFromJson(itemsToJson(restoredWidgets(listOf(docked), { null }) { true }))[0]
        assertEquals(true, spot.isWidgetSlot)
        assertEquals(4 to 3, spot.fillSlot(spot, 41)!!.let { it.homeW to it.homeH })
        // An uninstalled provider takes its widget out of the stack; the stack goes when nothing is left.
        val app = Item(0, 0, 0, pkg = "p", cls = "c")
        assertEquals(
            listOf(listOf(7, 9), emptyList()),
            keepWidgets(listOf(stack, app)) { it != 8 }.map { it.widgetIds },
        )
        assertEquals(listOf(app), keepWidgets(listOf(stack, app)) { false })
        assertEquals(listOf(9), keepWidgets(listOf(stack)) { it == 9 }[0].widgetIds)
        // An app's removal never touches a stack (its children have no package).
        assertEquals(listOf(stack), removePackage(listOf(stack), "", 0))
    }

    @Test
    fun restoredFlagsAreBooleansWhateverTheFileSays() {
        // getBoolean throws on text, and these are read on every start.
        for (k in
            listOf(
                "welcome",
                "welcomeImport",
                "restoringWidgets",
                "repinShortcuts",
                "hideAllTab",
                "hideWorkTab",
            )) assertEquals(k, true, dataValue(k, "true"))
        // Any other key stays text, even "false": a hand-edited "groups": false stored as a boolean made getString
        // throw.
        assertEquals("false", dataValue("groups", "false"))
        // The Work tab's place is an int, as GroupEditor stores it; a backup has it as text.
        assertEquals(listOf(3, null, 3), listOf("3", "x", 3).map { dataValue(WORK_AT, it) })
        // What such a restore left behind is put right on the next start; text and real flags are left alone.
        assertEquals(
            mapOf("groups" to "false", "welcome" to true, "hideWorkTab" to false),
            dataTypeFixes(
                mapOf(
                    "groups" to false,
                    "welcome" to "true",
                    "hideWorkTab" to "false",
                    "repinShortcuts" to true,
                    "hidden" to "[]",
                    "custom" to "true",
                ),
            ),
        )
    }

    @Test
    fun restoreSkipsPassingStateAndLocation() {
        assertEquals(false, restoredKey("data", "pendingWidget"))
        assertEquals(false, restoredKey("looks", "lat"))
        assertEquals(false, restoredKey("looks", "lon"))
        assertEquals(false, restoredKey("looks", "clockHiddenByUs"))
        assertEquals(true, restoredKey("data", "groups"))
        assertEquals(true, restoredKey("looks", "cols"))
    }

    @Test
    fun autoBackupsKeepDifferentSetups() {
        // Restoring back and forth between kept backups moves one up instead of pushing the last different one out.
        assertEquals(listOf("b", "a", "c"), rotatedBackups("b", listOf("a", "b", "c"), 3))
        assertEquals(listOf("d", "a", "b"), rotatedBackups("d", listOf("a", "b", "c"), 3))
        assertEquals(listOf("a"), rotatedBackups("a", emptyList(), 3))
        assertEquals(listOf("a", "b"), rotatedBackups("a", listOf("a", "b", "b"), 3))
        // Changing only launch counts must not evict older distinct backups.
        val day1 = """{"home":[{"page":0}],"data":{"launches":{"a/b/0":1}}}"""
        val day2 = """{"home":[{"page":0}],"data":{"launches":{"a/b/0":2}}}"""
        val older = """{"home":[{"page":1}],"data":{"launches":{"a/b/0":1}}}"""
        assertEquals(listOf(day2, older), rotatedBackups(day2, listOf(day1, older), 3))
        assertEquals(backupIdentity(day1), backupIdentity(day2))
    }

    @Test
    fun swipeDownAndNightIconRoundTrip() {
        val item =
            Item(
                0,
                1,
                2,
                pkg = "a",
                cls = "b",
                swipe = "drawer",
                swipeDown = "notifications",
                nightIcon = "pack:p:moon",
            )
        assertEquals(listOf(item), itemsFromJson(itemsToJson(listOf(item))))
        // Layouts saved before them read as none.
        val old = itemsFromJson("""[{"page":0,"x":1,"y":2,"pkg":"a","cls":"b","swipe":"drawer","swipeDown":null}]""")[0]
        assertEquals("", old.swipeDown)
        assertEquals("", old.nightIcon)
    }

    @Test
    fun widgetPaddingAndColourKeepAndRepair() {
        val w = Item(0, 0, 0, 4, 2, widgetId = 7, pad = 25, tint = "#2F5E46")
        assertEquals(w, itemsFromJson(itemsToJson(listOf(w))).single())
        val odd = decodeItems(org.json.JSONArray(listOf(w.toJson().put("pad", 900).put("tint", "red"))))
        assertEquals(Pair(-1, ""), odd.value!!.single().let { it.pad to it.tint })
        assertEquals(listOf("item 0"), odd.repaired)
    }

    @Test
    fun explicitJsonNullFieldsDecodeAsEmptyStrings() {
        val json =
            """[{"page":0,"x":1,"y":2,"pkg":"com.example","cls":"com.example.Main","shortcutId":null,"action":null,"label":null,"icon":null,"swipe":null}]"""
        val items = itemsFromJson(json)
        assertEquals(1, items.size)
        val item = items[0]
        assertEquals("", item.shortcutId)
        assertEquals("", item.action)
        assertEquals("", item.label)
        assertEquals("", item.icon)
        assertEquals("", item.swipe)
        assertEquals(true, item.isApp)
        assertEquals(false, item.isAction)
        assertEquals(false, item.isShortcut)
    }

    @Test
    fun restoredWidgetsComeBackAsSpots() {
        val providers = mapOf(7 to "p/W", 8 to "q/V")
        fun restore(items: List<Item>, canAdd: Boolean = true) = restoredWidgets(items, providers::get) { canAdd }
        // A live widget stays, without the provider its backup noted.
        assertEquals(
            listOf(Item(0, 1, 1, 2, 2, widgetId = 7)),
            restore(listOf(Item(0, 1, 1, 2, 2, pkg = "p", cls = "W", widgetId = 7))),
        )
        // Its ID freed by an import or reset: a spot that adds the same widget again, in the same place and profile.
        assertEquals(
            listOf(Item(0, 1, 1, 2, 2, pkg = "p", cls = "W", user = 10, action = WIDGET_SLOT)),
            restore(listOf(Item(0, 1, 1, 2, 2, pkg = "p", cls = "W", user = 10, widgetId = 5))),
        )
        // The spot keeps the widget's own padding and colour, for the widget added again there.
        assertEquals(
            0 to "#2F5E46",
            restore(listOf(Item(0, 0, 0, pkg = "p", cls = "W", widgetId = 5, pad = 0, tint = "#2F5E46")))[0].let {
                it.pad to it.tint
            },
        )
        // A hand-edited padding comes back on the Padding slider's 25% steps.
        assertEquals(
            listOf(25, -1, -1, 0),
            listOf(30, 999, -7, 0).map { wellFormed(Item(0, 0, 0, widgetId = 5, pad = it))!!.pad },
        )
        // The same ID naming another widget here (another phone's backup) is a spot too.
        assertEquals(WIDGET_SLOT, restore(listOf(Item(0, 0, 0, pkg = "p", cls = "W", widgetId = 8)))[0].action)
        // Gone with no provider noted (a backup from before 0.35), or one that isn't installed: dropped, as before.
        assertEquals(emptyList<Item>(), restore(listOf(Item(0, 0, 0, widgetId = 5))))
        assertEquals(
            emptyList<Item>(),
            restore(listOf(Item(0, 0, 0, pkg = "p", cls = "W", widgetId = 5)), canAdd = false),
        )
        // A stack keeps what's left of it, and the widget it lost comes back as a spot in it.
        val stack = Item(0, 0, 0, pkg = "p", cls = "W", widgetId = 5).withWidgets(listOf(5, 8))!!
        assertEquals(listOf(8), restore(listOf(stack))[0].widgetIds)
        assertEquals(listOf("p/W"), restore(listOf(stack))[0].spots.map { "${it.pkg}/${it.cls}" })
        // A cross-device stack with mismatched child providers does not adopt foreign widgets.
        val foreignStack =
            Item(
                0,
                0,
                0,
                pkg = "p",
                cls = "W",
                widgetId = 8,
                children = listOf(Item(0, 0, 0, pkg = "r", cls = "Z", widgetId = 7)),
            )
        assertEquals(WIDGET_SLOT, restore(listOf(foreignStack))[0].action)
    }

    @Test
    fun restoredStacksComeBackSpotBySpot() {
        // A stack of three whose IDs are all gone (#293): one spot fronts it, the other two stay stacked behind it.
        val backup =
            Item(
                1,
                2,
                3,
                4,
                2,
                pkg = "p",
                cls = "W",
                widgetId = 5,
                children =
                    listOf(
                        Item(0, 0, 0, pkg = "p", cls = "W", widgetId = 6, pad = 0),
                        Item(0, 0, 0, pkg = "q", cls = "V", user = 10, widgetId = 7),
                    ),
            )
        val spots = restoredWidgets(listOf(backup), { null }) { true }.single()
        assertEquals(WIDGET_SLOT, spots.action)
        assertEquals(emptyList<Int>(), spots.widgetIds)
        assertEquals(listOf("p/W", "p/W", "q/V"), spots.spots.map { "${it.pkg}/${it.cls}" })
        // Each spot is at the stack's place, with its widget's own profile and padding.
        assertEquals(listOf(Item(1, 2, 3, 4, 2)), spots.spots.map { Item(it.page, it.x, it.y, it.w, it.h) }.distinct())
        assertEquals(listOf(0L, 0L, 10L), spots.spots.map { it.user })
        assertEquals(listOf(-1, 0, -1), spots.spots.map { it.pad })
        // A spot whose app can't add it is dropped, as a lone one is.
        assertEquals(
            2,
            restoredWidgets(listOf(backup), { null }) { it.pkg == "p" }.single().spots.size,
        )
        // Adding them one by one rebuilds the stack in place: widgets first, then the spots still to add.
        val q = spots.spots[2]
        val one = spots.fillSlot(spots.spots[0], 20)!!
        assertEquals(listOf(20), one.widgetIds)
        assertEquals(Item(1, 2, 3, 4, 2), Item(one.page, one.x, one.y, one.w, one.h))
        val two = one.fillSlot(q, 21)!!
        assertEquals(listOf(20, 21), two.widgetIds)
        assertEquals(listOf("p/W"), two.spots.map { "${it.pkg}/${it.cls}" })
        val three = two.fillSlot(two.spots[0], 22)!!
        assertEquals(listOf(20, 21, 22), three.widgetIds)
        assertEquals(emptyList<Item>(), three.spots)
        assertEquals(0, three.children.last().pad) // the widget added keeps its own padding for when it leaves
        // A spot behind the front one, added first, fronts the stack; the front spot waits behind it.
        val back = spots.fillSlot(q, 30)!!
        assertEquals(listOf(30), back.widgetIds)
        assertEquals(listOf("p/W", "p/W"), back.spots.map { "${it.pkg}/${it.cls}" })
        // Nothing to fill for a widget it doesn't hold.
        assertEquals(null, spots.fillSlot(Item(0, 0, 0, pkg = "r", cls = "Z", action = WIDGET_SLOT), 40))
        // The spots survive the sweep of dead widget IDs, and a backup of the half-rebuilt stack.
        assertEquals(two.spots, keepWidgets(listOf(two)) { true }.single().spots)
        assertEquals(listOf("p/W"), keepWidgets(listOf(two)) { false }.single().spots.map { "${it.pkg}/${it.cls}" })
        assertEquals(listOf(two), itemsFromJson(itemsToJson(listOf(two))))
        assertEquals(two.spots, restoredWidgets(listOf(two), { "x/Y" }) { true }.single().spots)
    }

    @Test
    fun pickedFilesHaveASizeCap() {
        assertEquals(3, java.io.ByteArrayInputStream(ByteArray(3)).readAtMost(3, "big").size)
        val e =
            assertThrows(java.io.IOException::class.java) {
                java.io.ByteArrayInputStream(ByteArray(20000)).readAtMost(10000, "big")
            }
        assertEquals("big", e.message)
    }

    @Test
    fun badItemIsDroppedNotTheLayout() {
        val json =
            """[{"page":0,"x":0,"y":0,"pkg":"a","cls":"b"}, {"page":"oops"}, 7,
            {"page":1,"x":0,"y":0,"folder":true,"children":[{"x":1}, {"page":0,"x":0,"y":0,"pkg":"c"}]}]"""
        assertEquals(
            listOf(
                Item(0, 0, 0, pkg = "a", cls = "b"),
                Item(1, 0, 0, folder = true, children = listOf(Item(0, 0, 0, pkg = "c"))),
            ),
            itemsFromJson(json),
        )
        assertThrows(Exception::class.java) { itemsFromJson("{not json") }
    }

    @Test
    fun uninstalledPackageLeavesHome() {
        val gone = Item(0, 0, 0, pkg = "x", cls = "X")
        val workTwin = Item(0, 1, 0, pkg = "x", cls = "X", user = 10)
        val shortcut = Item(0, 2, 0, pkg = "x", shortcutId = "s")
        val widget = Item(1, 0, 0, 2, 2, pkg = "x", widgetId = 5)
        val other = Item(0, 0, 0, pkg = "y", cls = "Y")
        val pair = Item(2, 3, 4, 2, 2, folder = true, children = listOf(gone, other))
        val trio = pair.copy(children = listOf(gone, other, workTwin))
        val solo = Item(3, 0, 0, folder = true, children = listOf(gone, shortcut))
        assertEquals(
            listOf(
                workTwin,
                widget,
                other.copy(page = 2, x = 3, y = 4, w = 2, h = 2),
                trio.copy(children = listOf(other, workTwin)),
            ),
            removePackage(listOf(gone, workTwin, shortcut, widget, pair, trio, solo), "x", 0),
        )
    }

    @Test
    fun layoutReadsInTheSubgridItWasSavedIn() {
        val whole = listOf(Item(0, 1, 2, 2, 1, pkg = "a"), Item(DOCK, 3, 0, pkg = "d"))
        val half = listOf(Item(0, 2, 4, 4, 2, pkg = "a"), Item(DOCK, 3, 0, pkg = "d")) // the dock has no subgrid
        assertEquals(half, layoutIn(whole, 1, 2))
        assertEquals(whole, layoutIn(half, 2, 1))
        assertEquals(half, layoutIn(half, 2, 2))
        // Version 1 saved no factor: it was always in the current one.
        assertEquals(whole, layoutIn(whole, null, 2))
    }

    @Test
    fun aDraggedFolderChildIsTakenFromTheFolderAsItIsNow() {
        val a = Item(0, 0, 0, pkg = "a")
        val b = Item(0, 0, 0, pkg = "b")
        val c = Item(0, 0, 0, pkg = "c")
        val other = Item(0, 3, 3, pkg = "z")
        // Renamed and re-sorted since the drag began: found by its cell, and the child by itself, not by its old place.
        val folder = Item(1, 2, 2, folder = true, label = "New name", children = listOf(c, b, a))
        assertEquals(
            listOf(other, folder.copy(children = listOf(c, b))),
            takeFromFolder(listOf(other, folder), 1, 2, 2, a),
        )
        // Two left: the folder turns back into the one that stays, on the folder's cell.
        val pair = folder.copy(children = listOf(a, b))
        assertEquals(listOf(b.copy(page = 1, x = 2, y = 2)), takeFromFolder(listOf(pair), 1, 2, 2, a))
        // The child or the folder is gone: nothing to do, so the drop places nothing.
        assertEquals(null, takeFromFolder(listOf(other, folder), 1, 2, 2, Item(0, 0, 0, pkg = "gone")))
        assertEquals(null, takeFromFolder(listOf(other), 1, 2, 2, a))
    }

    @Test
    fun appsGoneWhileTheLauncherWasDeadLeaveHome() {
        val gone = Item(0, 0, 0, pkg = "x")
        val kept = Item(0, 1, 0, pkg = "y")
        val action = Item(0, 2, 0, action = "drawer")
        val widget = Item(1, 0, 0, 2, 2, pkg = "x", widgetId = 3)
        val folder = Item(2, 1, 1, folder = true, label = "F", children = listOf(gone, kept))
        val asked = mutableListOf<Item>()
        assertEquals(
            listOf(kept, action, widget, kept.copy(page = 2, x = 1, y = 1)),
            removeApps(listOf(gone, kept, action, widget, folder)) {
                asked += it
                it.pkg == "x"
            },
        )
        // Never asked about widgets, folders or items without a package.
        assertEquals(listOf(gone, kept, gone, kept), asked)
        // A restore reports the same icons: the one on home and the one in the folder.
        assertEquals(2, missingApps(listOf(gone, kept, action, widget, folder)) { it.pkg == "x" })
    }

    @Test
    fun widgetSizesStayInTheGrid() {
        assertEquals(listOf(2 to 1, 3 to 1, 2 to 2, 3 to 2), widgetSizes(1, 4, 2, 1, 4, 6))
    }

    @Test
    fun readableBackupRoundTrips() {
        val items =
            listOf(
                Item(0, 1, 2, pkg = "a", cls = "A", label = "Mail"),
                Item(
                    -1,
                    0,
                    0,
                    folder = true,
                    label = "F",
                    children = listOf(Item(0, 0, 0, pkg = "b", cls = "B", user = 10)),
                ),
            )
        val doc =
            readableBackup(
                mapOf("cols" to "5", "c_surface" to "#101828", "lat" to "51.5", "lon" to "-0.1"),
                items,
                1,
                mapOf("hidden" to "[]", "unsuggested" to """["a/A/0"]"""),
                listOf(Triple("A app", "a", "A") to 0L),
            ) {
                "s$it"
            }
        // The phone's location (sunset night mode) never leaves it in a backup.
        assertEquals(false, doc.getJSONObject("settings").has("lat") || doc.getJSONObject("settings").has("lon"))
        // Fields left at their defaults aren't written.
        assertEquals(
            setOf("page", "x", "y", "pkg", "cls", "label"),
            doc.getJSONObject("home").getJSONArray("items").getJSONObject(0).keys().asSequence().toSet(),
        )
        assertEquals("a/A/0", doc.getJSONObject("data").getJSONArray("unsuggested").getString(0))
        val (files, rejected) = readableBackupFiles(org.json.JSONObject(doc.toString()), { _, _ -> null })
        assertEquals(items, itemsFromJson(files["layout"]!!["items"]!!))
        assertEquals("5", files["looks"]!!["cols"])
        assertEquals("5", files["looks"]!!["dockCols"]) // every setting is written out, defaults too
        assertEquals("on", files["looks"]!!["defaults0362Dock"])
        assertEquals("#101828", files["looks"]!!["c_surface"]) // custom colours travel with the settings
        assertEquals("[]", files["data"]!!["hidden"])
        assertEquals("""["a/A/0"]""", files["data"]!!["unsuggested"])
        assertEquals(emptyList<String>(), rejected)
    }

    @Test
    fun unreadableLayoutFallsBackToABackupOfEitherFormat() {
        val items = listOf(Item(0, 2, 4, pkg = "a", cls = "A"), Item(-1, 0, 0, pkg = "b", cls = "B"))
        // What export() writes to files/auto-backup.json today.
        val now = readableBackup(emptyMap(), items, 2, emptyMap(), emptyList()) { "s$it" }
        val l = backupLayout(now.toString())!!
        assertEquals(items, l.items)
        assertEquals(2, l.sub)
        // The format before it: the preference files as they were, the subgrid factor in the settings.
        val old =
            org.json
                .JSONObject()
                .put("format", "vulcan-backup-1")
                .put("layout", org.json.JSONObject().put("items", itemsToJson(items)))
                .put("looks", org.json.JSONObject().put("subgrid", "on"))
        assertEquals(items to 2, backupLayout(old.toString())!!.let { it.items to it.sub })
        // A settings-only style file holds no layout: the next backup is tried, home isn't taken as empty.
        assertEquals(null, backupLayout("""{"format":"vulcan-backup-2","settings":{}}"""))
    }

    @Test
    fun handWrittenBackupIsChecked() {
        val json =
            """{"format":"vulcan-backup-2","settings":{"cols":"100","labels":false,"labelColor":"#80FF8800","g_doubleTap":"lock",
            "g_swipeDown":"page:2","accent":"#12","iconPack":"x.pack"},"home":{"items":[{"page":0,"x":0,"y":0,"pkg":"chrome"},
            {"page":0,"x":1,"y":0,"pkg":"maps","shortcutId":"s"}]}}"""
        val (files, rejected) =
            readableBackupFiles(org.json.JSONObject(json)) { pkg, _ -> if (pkg == "chrome") "Main" else null }
        assertEquals(setOf("cols=100", "accent=#12"), rejected.toSet())
        assertEquals(
            mapOf(
                "labels" to "off",
                "labelColor" to "#80FF8800",
                "g_doubleTap" to "lock",
                "g_swipeDown" to "page:2",
                "iconPack" to "x.pack",
                "defaults" to "nova",
                "defaults032" to "on",
                "defaults0362" to "on",
                "defaults0362Dock" to "on",
            ),
            files["looks"],
        )
        assertEquals(
            listOf(Item(0, 0, 0, pkg = "chrome", cls = "Main"), Item(0, 1, 0, pkg = "maps", shortcutId = "s")),
            itemsFromJson(files["layout"]!!["items"]!!),
        )
        assertEquals("1", files["layout"]!!["sub"])
    }

    @Test
    fun aBackupFromBeforeTheTabBarStillRestores() {
        // Tab bar replaced the Work tab setting; an older file still loads, and the retired key does no harm.
        val json = """{"format":"vulcan-backup-2","settings":{"tabBar":"scroll","workTab":"off"},"home":{"items":[]}}"""
        val (files, rejected) = readableBackupFiles(org.json.JSONObject(json)) { _, _ -> null }
        assertEquals(emptyList<String>(), rejected)
        assertEquals("scroll", files["looks"]!!["tabBar"])
        assertEquals("off", files["looks"]!!["workTab"])
    }

    @Test
    fun legacyFolderNamesOnAndTrueMigrateToBottomInBackups() {
        val v2Str = """{"format":"vulcan-backup-2","settings":{"folderNames":"on"},"home":{"items":[]}}"""
        val (f2s, r2s) = readableBackupFiles(org.json.JSONObject(v2Str)) { _, _ -> null }
        assertEquals(emptyList<String>(), r2s)
        assertEquals("bottom", f2s["looks"]!!["folderNames"])

        val v2Bool = """{"format":"vulcan-backup-2","settings":{"folderNames":true}}"""
        val (f2b, r2b) = readableBackupFiles(org.json.JSONObject(v2Bool)) { _, _ -> null }
        assertEquals(emptyList<String>(), r2b)
        assertEquals("bottom", f2b["looks"]!!["folderNames"])

        val v1Str = """{"looks":{"folderNames":"on"}}"""
        val (f1s, r1s) = legacyBackupFiles(org.json.JSONObject(v1Str))
        assertEquals(emptyList<String>(), r1s)
        assertEquals("bottom", f1s["looks"]!!["folderNames"])

        val v1Bool = """{"looks":{"folderNames":true}}"""
        val (f1b, r1b) = legacyBackupFiles(org.json.JSONObject(v1Bool))
        assertEquals(emptyList<String>(), r1b)
        assertEquals("bottom", f1b["looks"]!!["folderNames"])
    }

    @Test
    fun settingsOnlyDesignerFileDoesNotSupplyLayoutOrDrawerData() {
        val style = org.json.JSONObject("""{"format":"vulcan-backup-2","settings":{"labels":false,"cols":"100"}}""")
        val (files, rejected) = readableBackupFiles(style) { _, _ -> error("A style has no apps") }
        assertEquals(mapOf("looks" to mapOf("labels" to "off")), files)
        assertEquals(listOf("cols=100"), rejected)

        // A real backup can intentionally restore an empty home.
        style.put("home", org.json.JSONObject("""{"items":[]}"""))
        val (backup, _) = readableBackupFiles(style) { _, _ -> null }
        assertEquals("[]", backup["layout"]?.get("items"))
        assertEquals(emptyMap<String, String>(), backup["data"])
    }

    @Test
    fun backupDataIsReadableJson() {
        val groups = """[{"name":"Social","type":"tab","apps":["a/A/0"]}]"""
        val doc =
            readableBackup(emptyMap(), emptyList(), 1, mapOf("groups" to groups, "pendingWidget" to ""), emptyList()) {
                "s$it"
            }
        // Stored JSON text is written as JSON, so people and assistants can edit it, and read back as the same text.
        assertEquals("Social", doc.getJSONObject("data").getJSONArray("groups").getJSONObject(0).getString("name"))
        val (files, _) = readableBackupFiles(org.json.JSONObject(doc.toString())) { _, _ -> null }
        assertEquals(groups, files["data"]!!["groups"])
        assertEquals("", files["data"]!!["pendingWidget"])
    }

    @Test
    fun groupsFromAnything() {
        // A restored or hand-edited file can hold anything here; home must still start (it read these on every
        // refresh).
        for (bad in listOf("oops", "{\"a\":1}", "5", "")) assertEquals(emptyList<Group>(), groupsFromJson(bad))
        val s =
            """[{"type":"folder"}, 5, null, {"name":"X","type":"folder","apps":"no"},
            {"name":"Y","type":"tab","apps":["a",1,null,{"b":2},"c"]}, {"name":7,"type":"tab","apps":[]}]"""
        assertEquals(
            listOf(Group("X", GroupType.FOLDER, emptyList()), Group("Y", GroupType.TAB, listOf("a", "c"))),
            groupsFromJson(s),
        )
        assertEquals(
            listOf(Group("Z", GroupType.FOLDER, listOf("k"))),
            groupsFromJson(groupsToJson(listOf(Group("Z", GroupType.FOLDER, listOf("k"))))),
        )
        assertFalse("keepInDrawer" in groupsToJson(listOf(Group("Z", GroupType.FOLDER, listOf("k")))))
        // A folder's keepInDrawer = false survives JSON round-trip; a missing or non-boolean value loads as true.
        val keptFolder = Group("K", GroupType.FOLDER, listOf("k"), keepInDrawer = false)
        assertEquals(listOf(keptFolder), groupsFromJson(groupsToJson(listOf(keptFolder))))
        assertEquals(
            listOf(Group("T", GroupType.TAB, emptyList()), Group("F", GroupType.FOLDER, emptyList())),
            groupsFromJson(
                """[{"name":"T","type":"tab","apps":[]},{"name":"F","type":"folder","apps":[],"keepInDrawer":"yes"}]""",
            ),
        )
        // A tab's colour survives a save; one that isn't #RRGGBB falls back to the theme's.
        assertEquals(
            listOf(Group("T", GroupType.TAB, listOf("k"), "#E53935")),
            groupsFromJson(groupsToJson(listOf(Group("T", GroupType.TAB, listOf("k"), "#E53935")))),
        )
        assertEquals(
            listOf(Group("T", GroupType.TAB, emptyList())),
            groupsFromJson("""[{"name":"T","type":"tab","apps":[],"color":"red"}]"""),
        )
        // All apps' colour (#131) takes the same check.
        assertEquals("#2F6F73", tabColor("#2F6F73"))
        assertEquals(null, tabColor("red"))
        assertEquals(null, tabColor(null))
        // Reserved tab keys, blank names and repeats are numbered, so each group keeps its own identity and apps.
        val read =
            groupsFromJson(
                groupsToJson(listOf("work", "private", "", "T", "T").map { Group(it, GroupType.TAB, emptyList()) }),
            )
        assertEquals(listOf("work 2", "private 2", "2", "T", "T 2"), read.map { it.name })
    }

    @Test
    fun tabIconsRoundTripAndValidate() {
        // A tab's icon survives a JSON round-trip; a folder never carries one.
        val tab = Group("T", GroupType.TAB, listOf("k"), icon = "star")
        assertEquals(listOf(tab), groupsFromJson(groupsToJson(listOf(tab))))
        assertTrue("\"icon\":\"star\"" in groupsToJson(listOf(tab)))
        val folder = Group("F", GroupType.FOLDER, listOf("k"), icon = "star")
        assertFalse("icon" in groupsToJson(listOf(folder)))
        assertEquals(null, groupsFromJson(groupsToJson(listOf(folder)))[0].icon)
        // No icon means no icon key in the JSON.
        val plain = Group("T", GroupType.TAB, emptyList())
        assertFalse("icon" in groupsToJson(listOf(plain)))
        // An unknown symbol name from a corrupt or hand-edited backup is ignored, not crashed on.
        assertEquals(
            listOf(Group("T", GroupType.TAB, emptyList())),
            groupsFromJson("""[{"name":"T","type":"tab","apps":[],"icon":"nonexistent"}]"""),
        )
        assertEquals(
            listOf(Group("T", GroupType.TAB, emptyList())),
            groupsFromJson("""[{"name":"T","type":"tab","apps":[],"icon":42}]"""),
        )
        assertEquals(
            listOf(Group("T", GroupType.TAB, emptyList())),
            groupsFromJson("""[{"name":"T","type":"tab","apps":[],"icon":null}]"""),
        )
        // A folder's icon field is always dropped, even a valid one.
        assertEquals(
            listOf(Group("F", GroupType.FOLDER, emptyList())),
            groupsFromJson("""[{"name":"F","type":"folder","apps":[],"icon":"star"}]"""),
        )
        // tabIcon validates against the curated TAB_ICONS list.
        assertEquals("star", tabIcon("star"))
        assertEquals("apps", tabIcon("apps"))
        assertEquals(null, tabIcon("nonexistent"))
        assertEquals(null, tabIcon(""))
        assertEquals(null, tabIcon(null))
        // Every name in TAB_ICONS is accepted by tabIcon.
        for (name in dev.vulcanlauncher.icons.TAB_ICONS) assertEquals(name, tabIcon(name))
    }

    @Test
    fun aBackupWithoutHomeItemsIsRefusedNotReadAsEmpty() {
        for (home in listOf("", ""","home":{}""", ""","home":{"Items":[]}""", ""","home":[]""")) assertThrows(
            IllegalArgumentException::class.java,
        ) {
            readableBackupFiles(org.json.JSONObject("""{"format":"vulcan-backup-2","data":{}$home}""")) { _, _ -> null }
        }
        assertEquals(
            emptyList<Item>(),
            itemsFromJson(
                readableBackupFiles(org.json.JSONObject("""{"format":"vulcan-backup-2","home":{"items":[]}}""")) { _, _
                        ->
                        null
                    }
                    .first
                    .getValue("layout")
                    .getValue("items"),
            ),
        )
    }

    @Test
    fun appPickerKeepsTickedAppsItCouldNotShow() {
        assertEquals(listOf("a", "c", "locked"), pickerResult(listOf("a", "b", "c"), setOf("c", "locked", "a")))
        assertEquals(emptyList<String>(), pickerResult(listOf("a"), emptySet()))
    }

    @Test
    fun groupNamesAndTheWorkTabsPlace() {
        val groups = listOf(Group("Games", GroupType.TAB, emptyList()))
        assertEquals(
            listOf(true, true, true, false),
            listOf("Games", "work", "private", "Work").map { nameTaken(groups, it) },
        )
        // A, Work, B, C with A deleted: Work stays between what's left of its neighbours.
        assertEquals(0, workAtAfter(listOf("A", "B", "C"), listOf("B", "C"), 1))
        assertEquals(1, workAtAfter(listOf("A", "B", "C"), listOf("A", "B"), 1))
        // A rename, an added tab or a reorder leaves it alone.
        assertEquals(2, workAtAfter(listOf("A", "B"), listOf("A", "X"), 2))
        assertEquals(1, workAtAfter(listOf("A"), listOf("A", "B"), 1))
    }

    @Test
    fun aHandWrittenBackupIsNotTakenForAnOldInstall() {
        val looks =
            readableBackupFiles(
                    org.json.JSONObject("""{"format":"vulcan-backup-2","settings":{"cols":"6"},"home":{"items":[]}}"""),
                ) { _, _ ->
                    null
                }
                .first
                .getValue("looks")
        assertEquals(
            mapOf(
                "cols" to "6",
                "defaults" to "nova",
                "defaults032" to "on",
                "defaults0362" to "on",
                "defaults0362Dock" to "on",
            ),
            looks,
        )
    }

    @Test
    fun aFormatOneBackupIsCheckedLikeFormatTwo() {
        val old =
            org.json.JSONObject(
                """{"format":"vulcan-backup-1","layout":{"items":"[]"},"looks":{"pages":"100000","cols":"6","subgrid":"on"},"data":{"hidden":"[]"}}""",
            )
        val (files, rejected) = legacyBackupFiles(old)
        assertEquals(mapOf("cols" to "6", "subgrid" to "on"), files["looks"])
        assertEquals(listOf("pages=100000"), rejected)
        assertEquals(mapOf("hidden" to "[]"), files["data"])
    }

    @Test
    fun aFormatOneBackupWithoutALayoutReplacesNoLayout() {
        // import() clears every file when "layout" is among them: settings alone must not wipe home.
        val (files, _) = legacyBackupFiles(org.json.JSONObject("""{"format":"vulcan-backup-1","looks":{"cols":"6"}}"""))
        assertEquals(mapOf("looks" to mapOf("cols" to "6")), files)
    }

    @Test
    fun backupPreservesBracketedTabNamesAndSkipsJsonNulls() {
        val json =
            readableBackup(
                mapOf("cols" to "5"),
                emptyList(),
                1,
                mapOf(ALL_NAME to "[1] Apps", "hidden" to "[\"a/A#0\"]"),
                emptyList(),
            ) {
                ""
            }
        assertEquals("[1] Apps", json.getJSONObject("data").getString(ALL_NAME))
        assertTrue(json.getJSONObject("data").get("hidden") is org.json.JSONArray)
        val withNull =
            org.json.JSONObject(
                """{"format":"vulcan-backup-2","settings":{"cols":"5","iconPack":null},"home":{"items":[]},"data":{"allTabName":null}}""",
            )
        val (files, _) = readableBackupFiles(withNull) { _, _ -> null }
        assertFalse("iconPack" in files.getValue("looks"))
        assertFalse("allTabName" in files.getValue("data"))
        assertTrue(REPIN_SHORTCUTS in PASSING_STATE)
    }

    @Test
    fun backupFolderBelongsToThisPhone() {
        // Access this phone was given: never written into a backup or read from one, and a restore leaves it alone.
        assertTrue(PASSING_STATE.containsAll(BACKUP_FOLDER_KEYS))
        assertFalse(restoredKey("data", BACKUP_FOLDER))
        assertTrue(KEPT_ON_RESTORE.getValue("data").containsAll(BACKUP_FOLDER_KEYS))
    }

    @Test
    fun handOffStaysOutOfBackupsAndClearsOnFullRestore() {
        val key = dev.vulcanlauncher.home.HAND_OFF
        assertTrue(key in PASSING_STATE)
        assertFalse(restoredKey("data", key))
        assertFalse(key in KEPT_ON_RESTORE.getValue("data"))
        val f = FakeFiles()
        f["data"].map[key] = "2 1000 {\"id\":42}"
        val files = mapOf("layout" to layoutFile(emptyList(), 1, 1, 0), "looks" to emptyMap(), "data" to emptyMap())
        editSaved(f::get, sync = true) { restore(files, true, { null }, { false }) }
        assertFalse(key in f["data"].map)
    }

    @Test
    fun clearKeepingNotifiesRemovedModelKeysOnPreApi30() {
        val f = FakeFiles()
        f["data"].map["hidden"] = "[\"a/A/0\"]"
        f["data"].map["custom"] = "{\"a/A/0\":{\"label\":\"X\"}}"
        f["data"].map[dev.vulcanlauncher.L10n.PREF_LANGUAGE] = "fr"
        val notified = ArrayList<String?>()
        f["data"].registerOnSharedPreferenceChangeListener { _, k -> notified += k }
        editSaved(f::get, sync = true) { clearKeeping(listOf("data"), KEPT_ON_RESET) }
        assertEquals(mapOf(dev.vulcanlauncher.L10n.PREF_LANGUAGE to "fr"), f["data"].all)
        assertTrue("hidden should notify listener on API 26-29, got $notified", "hidden" in notified)
        assertTrue("custom should notify listener on API 26-29, got $notified", "custom" in notified)
    }

    @Test
    fun legacyVulcanCardsAreDroppedCleanlyOnDecodeAndRestore() {
        val backup =
            org.json.JSONObject(
                """{
                    "format": "vulcan-backup-2",
                    "settings": {"cols": "5"},
                    "home": {
                        "items": [
                            {"page": 0, "x": 0, "y": 0, "w": 4, "h": 2, "cls": "year-progress", "shortcutId": "year-progress_12345678", "action": "card", "surface": "floating"},
                            {"page": 0, "x": 0, "y": 2, "pkg": "com.example.app", "cls": "com.example.app.Main"}
                        ]
                    },
                    "data": {
                        "hidden": ["a/A/0"],
                        "cards": ["{\"schema\":\"vulcan-card-1\"}"],
                        "cardParams": {"year-progress_12345678": {"label": "2026"}},
                        "cardState": {"counters": {"water": 3}}
                    }
                }""",
            )
        val (files, _) = readableBackupFiles(backup) { _, _ -> null }
        val restored = itemsFromJson(files.getValue("layout").getValue("items"))
        assertEquals(1, restored.size)
        assertEquals("com.example.app", restored.single().pkg)
        val data = files.getValue("data")
        assertTrue("hidden" in data)
        assertFalse("cards" in data)
        assertFalse("cardParams" in data)
        assertFalse("cardState" in data)
        assertFalse(restoredKey("data", "cards"))
        assertFalse(restoredKey("data", "cardParams"))
        assertFalse(restoredKey("data", "cardState"))
    }

    @Test
    fun blankStoreRecoveryRestoresUnlessItemsExistOrUserReset() {
        val backup =
            readableBackup(
                    mapOf("cols" to "6"),
                    listOf(Item(0, 0, 0, pkg = "a", cls = "A")),
                    1,
                    emptyMap(),
                    emptyList(),
                ) {
                    "s$it"
                }
                .toString()
        val recovered = blankStoreRecovery(hasItems = false, userReset = false, backups = sequenceOf("", backup))
        assertTrue(recovered != null && "layout" in recovered && recovered["looks"]?.get("cols") == "6")
        assertEquals(null, blankStoreRecovery(hasItems = true, userReset = false, backups = sequenceOf(backup)))
        assertEquals(null, blankStoreRecovery(hasItems = false, userReset = true, backups = sequenceOf(backup)))
        assertEquals(null, blankStoreRecovery(hasItems = false, userReset = false, backups = sequenceOf("", "{bad")))
        assertTrue(USER_RESET in PASSING_STATE)
        assertFalse(restoredKey("data", USER_RESET))
    }

    @Test
    fun backupOptionsRoundTripAndStayLocal() {
        assertEquals(BackupOptions(), backupOptionsFromJson(null))
        assertEquals(BackupOptions(), backupOptionsFromJson("not-json"))
        val custom =
            BackupOptions(
                includeUsage = false,
                includeSearchConfig = true,
                includeSearchHabits = false,
                includeSearchHistory = true,
            )
        assertEquals(custom, backupOptionsFromJson(backupOptionsToJson(custom)))
        assertTrue(BACKUP_OPTIONS_KEY in PASSING_STATE)
        assertFalse(restoredKey("data", BACKUP_OPTIONS_KEY))
    }

    @Test
    fun backupOptionsFilterExportDataMapInOnePass() {
        val stored =
            mapOf<String, Any?>(
                SEARCH_CONFIG_KEY to "{}",
                "hidden" to "[\"a/A/0\"]",
                BACKUP_OPTIONS_KEY to "{}",
            )
        val usage =
            mapOf(
                "launches" to "{\"a/A/0\":2}",
                RECENT_LAUNCHES to "{\"a/A/0\":1000}",
                SEARCH_HABITS_KEY to "[{\"q\":\"m\",\"k\":\"a/A/0\",\"c\":2,\"t\":1000}]",
                SEARCH_HISTORY_KEY to "[{\"kind\":\"query\",\"value\":\"m\",\"label\":\"m\",\"ts\":1000}]",
            )
        val allOn =
            buildBackupDataMap(
                storedData = stored,
                options = BackupOptions(includeSearchHistory = true),
                readUsage = { usage[it] },
                unsuggestedKeys = setOf("b/B/0"),
            )
        assertEquals(
            setOf(
                "hidden",
                SEARCH_CONFIG_KEY,
                "launches",
                RECENT_LAUNCHES,
                "unsuggested",
                SEARCH_HABITS_KEY,
                SEARCH_HISTORY_KEY,
            ),
            allOn.keys,
        )
        val noneOn =
            buildBackupDataMap(
                storedData = stored,
                options =
                    BackupOptions(
                        includeUsage = false,
                        includeSearchConfig = false,
                        includeSearchHabits = false,
                        includeSearchHistory = false,
                    ),
                readUsage = { usage[it] },
                unsuggestedKeys = setOf("b/B/0"),
            )
        assertEquals(setOf("hidden"), noneOn.keys)
        // Empty habit/history arrays are omitted cleanly even when toggled ON.
        val emptyArrays =
            buildBackupDataMap(
                storedData = emptyMap(),
                options =
                    BackupOptions(
                        includeUsage = false,
                        includeSearchConfig = false,
                        includeSearchHabits = true,
                        includeSearchHistory = true,
                    ),
                readUsage = { "[]" },
                unsuggestedKeys = emptySet(),
            )
        assertTrue(emptyArrays.isEmpty())
    }

    @Test
    fun backupRoundTripsSearchHabitsHistoryConfigAndIgnoresVolatileIdentity() {
        val habitsJson = habitsToJson(listOf(SearchHabit("m", "com.maps/cls/0", 3, 2000L)))
        val historyJson = historyToJson(listOf(SearchHistoryEntry("query", "maps", "maps", 2000L)))
        val cfg = SearchConfig(learnHabits = true, appQuickActions = false, autoLaunchExact = true)
        val cfgJson = searchConfigToJson(cfg)
        val recentsJson = recentLaunchesJson(mapOf("com.maps/cls/0" to 2000L))
        fun sampleBackup(extra: Map<String, String>) =
            readableBackup(
                mapOf("pullToSearch" to "on", "badgeInset" to "3"),
                listOf(Item(0, 0, 0, pkg = "com.maps", cls = "cls")),
                1,
                extra,
                emptyList(),
            ) {
                "s$it"
            }

        val backup =
            sampleBackup(
                mapOf(
                    SEARCH_CONFIG_KEY to cfgJson,
                    RECENT_LAUNCHES to recentsJson,
                    SEARCH_HABITS_KEY to habitsJson,
                    SEARCH_HISTORY_KEY to historyJson,
                ),
            )
        // Written as real JSON arrays/objects, not escaped strings.
        val dataObj = backup.getJSONObject("data")
        assertTrue(dataObj.get(SEARCH_HABITS_KEY) is JSONArray)
        assertTrue(dataObj.get(SEARCH_HISTORY_KEY) is JSONArray)
        assertTrue(dataObj.get(SEARCH_CONFIG_KEY) is JSONObject)

        val decoded = decodeBackup(backup.toString()) { _, _ -> null }.value!!.first
        val f = FakeFiles()
        editSaved(f::get) { restore(decoded, layoutReadable = true, provider = { null }, canAdd = { true }) }
        assertEquals("on", f["looks"].getString("pullToSearch", null))
        assertEquals("3", f["looks"].getString("badgeInset", null))
        assertEquals(cfg, searchConfigFromJson(f["data"].getString(SEARCH_CONFIG_KEY, null)))
        assertEquals(
            listOf(SearchHabit("m", "com.maps/cls/0", 3, 2000L)),
            habitsFromJson(f["usage"].getString(SEARCH_HABITS_KEY, null)),
        )
        assertEquals(
            listOf(SearchHistoryEntry("query", "maps", "maps", 2000L)),
            historyFromJson(f["usage"].getString(SEARCH_HISTORY_KEY, null)),
        )
        assertEquals(mapOf("com.maps/cls/0" to 2000L), recentLaunches(f["usage"].getString(RECENT_LAUNCHES, null)))

        // Volatile usage fields never change backupIdentity (prevents daily auto-backup churn).
        val changed =
            sampleBackup(
                    mapOf(
                        SEARCH_CONFIG_KEY to cfgJson,
                        RECENT_LAUNCHES to recentLaunchesJson(mapOf("com.cam/cls/0" to 9999L)),
                        SEARCH_HABITS_KEY to habitsToJson(listOf(SearchHabit("c", "com.cam/cls/0", 9, 9999L))),
                        SEARCH_HISTORY_KEY to historyToJson(listOf(SearchHistoryEntry("query", "cam", "cam", 9999L))),
                    ),
                )
                .toString()
        assertEquals(backupIdentity(backup.toString()), backupIdentity(changed))

        // Corrupt habit/history payloads are dropped safely without throwing.
        val fBad = FakeFiles()
        val hostile =
            mapOf(
                "data" to
                    mapOf(
                        SEARCH_HABITS_KEY to """[{"q":"","k":"a","c":2,"t":1},{"q":"m","k":"a","c":0,"t":1}]""",
                        SEARCH_HISTORY_KEY to """[{"kind":"bad","value":"x","label":"x","ts":1}]""",
                    ),
            )
        editSaved(fBad::get) { restore(hostile, layoutReadable = true, provider = { null }, canAdd = { true }) }
        assertEquals(null, fBad["usage"].getString(SEARCH_HABITS_KEY, null))
        assertEquals(null, fBad["usage"].getString(SEARCH_HISTORY_KEY, null))
    }

    // ---- Saved state has one write path (editSaved) ----

    @Test
    fun anEditAfterAnExternalWriteKeepsIt() {
        val f = FakeFiles()
        // Each edit reads the layout as stored now, under the lock: never a copy read before the other wrote.
        val add = { label: String ->
            editSaved(f::get) {
                val items = itemsFromJson(current("layout").getString("items", "[]")!!)
                file("layout").putString("items", itemsToJson(items + Item(0, items.size, 0, label = label)))
            }
        }
        val rev = Store.layoutRevision.get()
        add("pinned") // PinActivity, from a Store of its own
        add("home") // then home's next edit
        assertEquals(listOf("pinned", "home"), itemsFromJson(f["layout"].getString("items", null)!!).map { it.label })
        // The revision home checks moves once per layout write, and not for other files.
        assertEquals(rev + 2, Store.layoutRevision.get())
        editSaved(f::get) { data.putString("hidden", "[]") }
        assertEquals(rev + 2, Store.layoutRevision.get())
    }

    @Test
    fun aChangeThatFailsPartwayLeavesEveryFileAsItWas() {
        val f = FakeFiles()
        f["layout"].map["items"] = "[old]"
        f["data"].map["hidden"] = "[old]"
        f["data"].failCommit = true
        val rev = Store.layoutRevision.get()
        // The layout's commit lands, data's fails: the layout is put back too.
        assertThrows(NotSavedException::class.java) {
            editSaved(f::get, sync = true) {
                file("layout").putString("items", "[new]")
                data.putString("hidden", "[new]").putString("added", "x")
            }
        }
        assertEquals(mapOf("items" to "[old]"), f["layout"].all)
        assertEquals(mapOf("hidden" to "[old]"), f["data"].all)
        assertEquals(rev, Store.layoutRevision.get())
        // A change that throws before it's done commits nothing.
        f["data"].failCommit = false
        assertThrows(IllegalStateException::class.java) {
            editSaved(f::get) {
                file("layout").putString("items", "[half]")
                error("cut short")
            }
        }
        assertEquals(mapOf("items" to "[old]"), f["layout"].all)
    }

    @Test
    fun aBackupDuringAnImportNeverSeesHalfOfIt() {
        val f = FakeFiles()
        val inside = java.util.concurrent.CountDownLatch(1)
        val import = Thread {
            editSaved(f::get, sync = true) {
                file("layout").putString("items", "[imported]")
                inside.countDown()
                Thread.sleep(100)
                data.putString("groups", "[imported]")
            }
        }
        import.start()
        inside.await()
        // The automatic backup reads under the same lock (Store.rotateAutoBackup): it waits for the whole import.
        val seen =
            editSaved(f::get) {
                current("layout").getString("items", null) to current("data").getString("groups", null)
            }
        import.join()
        assertEquals("[imported]" to "[imported]", seen)
    }

    @Test
    fun aRestoreKeepsOnlyTheWidgetIdsThisInstallOwns() {
        val f = FakeFiles()
        f["data"].map["searchWidgetId"] = 7
        f["data"].map["pendingWidget"] = "3 p/W 0"
        val mine = Item(0, 0, 0, 2, 2, "p", "W", widgetId = 5)
        val foreign = Item(0, 2, 0, 2, 2, "p", "W", widgetId = 987654)
        val cards =
            listOf(Item(0, 0, 0, pkg = "p", cls = "W", widgetId = 6), Item(0, 0, 0, pkg = "p", cls = "W", widgetId = 9))
        val files =
            mapOf(
                "layout" to layoutFile(listOf(mine, foreign), 1, 1, 0),
                "looks" to mapOf("cols" to "5"),
                "data" to mapOf(dev.vulcanlauncher.home.NOW_CUSTOM to itemsToJson(cards)),
            )
        editSaved(f::get, sync = true) {
            restore(files, true, { id -> if (id in listOf(5, 6, 7)) "p/W" else null }, { true })
        }
        val items = itemsFromJson(f["layout"].getString("items", null)!!)
        // Another phone's ID became a spot to add the widget again; this install's stays.
        assertEquals(listOf(5), items.flatMap { it.widgetIds })
        assertTrue(items.any { it.action == WIDGET_SLOT })
        assertEquals(
            listOf(6),
            itemsFromJson(f["data"].getString(dev.vulcanlauncher.home.NOW_CUSTOM, null)!!).map { it.widgetId },
        )
        // Bound here and on no item: kept. The passing state of before goes, and the shortcuts are pinned again.
        assertEquals(7, f["data"].map["searchWidgetId"])
        assertFalse("pendingWidget" in f["data"].map)
        assertEquals(true, f["data"].map[REPIN_SHORTCUTS])
        assertEquals("5", f["looks"].map["cols"])
    }

    @Test
    fun editSavedBumpsOnlyTouchedFileRevisions() {
        val f = FakeFiles()
        val l0 = Store.layoutRevision.get()
        val k0 = Store.looksRevision.get()
        val d0 = Store.dataRevision.get()
        editSaved(f::get) { data.putString("groups", "[]") }
        assertEquals(l0, Store.layoutRevision.get())
        assertEquals(k0, Store.looksRevision.get())
        assertEquals(d0 + 1, Store.dataRevision.get())
        editSaved(f::get) { looks.putString("cols", "5") }
        assertEquals(l0, Store.layoutRevision.get())
        assertEquals(k0 + 1, Store.looksRevision.get())
        assertEquals(d0 + 1, Store.dataRevision.get())
    }

    @Test
    fun backupFolderCopyWatermarkHandlesSameSecondLegacyAndUnchanged() {
        // Unchanged backup: same mtime and matching digest -> skip.
        assertTrue(shouldSkipBackupFolderCopy(savedMtime = 1000L, savedDigest = "abc", 1000L, "abc"))
        // Same-second overwrite: same mtime, different digest -> must copy.
        assertFalse(shouldSkipBackupFolderCopy(savedMtime = 1000L, savedDigest = "abc", 1000L, "def"))
        // Legacy upgrade: no digest saved yet -> must copy and record digest.
        assertFalse(shouldSkipBackupFolderCopy(savedMtime = 1000L, savedDigest = null, 1000L, "abc"))
        // Newer mtime: different mtime even with matching digest -> must copy.
        assertFalse(shouldSkipBackupFolderCopy(savedMtime = 1000L, savedDigest = "abc", 2000L, "abc"))
    }

    @Test
    fun wellFormedCapsDeepFolderNestingAndHugeLabels() {
        var leaf = Item(0, 0, 0, pkg = "a", cls = "A", label = "x".repeat(1000))
        repeat(20) {
            leaf = Item(0, 0, 0, folder = true, label = "f$it", children = listOf(leaf))
        }
        // Deeply nested folders past the depth cap collapse cleanly without throwing StackOverflowError.
        assertEquals(null, wellFormed(leaf))
        val flat = wellFormed(Item(0, 0, 0, pkg = "a", cls = "A", label = "y".repeat(1000)))!!
        assertEquals(256, flat.label.length)
    }
}
