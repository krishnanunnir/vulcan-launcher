package dev.vulcanlauncher

import dev.vulcanlauncher.importer.BACKUP_FORMATS
import dev.vulcanlauncher.importer.BackupArchive
import dev.vulcanlauncher.importer.ImportRow
import dev.vulcanlauncher.importer.ImportedDrawer
import dev.vulcanlauncher.importer.InfoPbFormat
import dev.vulcanlauncher.importer.JsonTablesFormat
import dev.vulcanlauncher.importer.Launcher3Format
import dev.vulcanlauncher.importer.MAX_BACKUP_BYTES
import dev.vulcanlauncher.importer.MAX_IMPORT_ROWS
import dev.vulcanlauncher.importer.NOVA_DEFAULTS
import dev.vulcanlauncher.importer.NOVA_GESTURES
import dev.vulcanlauncher.importer.NovaExtra
import dev.vulcanlauncher.importer.NovaFormat
import dev.vulcanlauncher.importer.NovaGroup
import dev.vulcanlauncher.importer.NovaIcon
import dev.vulcanlauncher.importer.componentKey
import dev.vulcanlauncher.importer.favoritesDb
import dev.vulcanlauncher.importer.favoritesDbs
import dev.vulcanlauncher.importer.gestureSettings
import dev.vulcanlauncher.importer.importToItems
import dev.vulcanlauncher.importer.importedPrefs
import dev.vulcanlauncher.importer.infoPbSettings
import dev.vulcanlauncher.importer.installedOnly
import dev.vulcanlauncher.importer.intentShortcut
import dev.vulcanlauncher.importer.jsonTablesDrawer
import dev.vulcanlauncher.importer.jsonTablesToRows
import dev.vulcanlauncher.importer.lawnchairAction
import dev.vulcanlauncher.importer.lawnchairFolders
import dev.vulcanlauncher.importer.lawnchairIcons
import dev.vulcanlauncher.importer.lawnchairNames
import dev.vulcanlauncher.importer.lawnchairOwn
import dev.vulcanlauncher.importer.mergeImportedCustoms
import dev.vulcanlauncher.importer.novaAction
import dev.vulcanlauncher.importer.novaCells
import dev.vulcanlauncher.importer.novaCustomShape
import dev.vulcanlauncher.importer.novaDefaultPage
import dev.vulcanlauncher.importer.novaDrawer
import dev.vulcanlauncher.importer.novaIcon
import dev.vulcanlauncher.importer.novaIconPack
import dev.vulcanlauncher.importer.novaLooks
import dev.vulcanlauncher.importer.novaRows
import dev.vulcanlauncher.importer.novaSearchIcons
import dev.vulcanlauncher.importer.octopiGestures
import dev.vulcanlauncher.importer.prefValues
import dev.vulcanlauncher.importer.protoFields
import dev.vulcanlauncher.importer.readArchive
import dev.vulcanlauncher.importer.shortcutItem
import dev.vulcanlauncher.importer.usedScreenRanks
import dev.vulcanlauncher.importer.withoutMissingApps
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.MAX_CELL
import dev.vulcanlauncher.model.MAX_PAGES
import dev.vulcanlauncher.model.isDock
import dev.vulcanlauncher.model.mergedGroups
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Other launchers' backups: reading the archive, telling formats apart, and each format's parsing (fixtures built
 * here).
 */
class LauncherImportTest {
    private fun zip(vararg entries: Pair<String, ByteArray>) =
        ByteArrayOutputStream()
            .also { out ->
                ZipOutputStream(out).use { z ->
                    entries.forEach { (n, b) ->
                        z.putNextEntry(ZipEntry(n))
                        z.write(b)
                        z.closeEntry()
                    }
                }
            }
            .toByteArray()

    private fun archive(bytes: ByteArray) = readArchive(ByteArrayInputStream(bytes), "too large", "damaged")

    /** A phone with only the personal user: Lawnchair's user 0 is serial 0, any other user isn't here. */
    private fun personalOnly(id: Long) = id.takeIf { it == 0L }

    private fun format(vararg names: String) = BACKUP_FORMATS.firstOrNull {
        it.matches(archive(zip(*names.map { it to ByteArray(1) }.toTypedArray())))
    }

    @Test
    fun archiveKeepsBaseNamesOfWhatFormatsRead() {
        val a =
            archive(
                zip(
                    "../../evil/launcher.db" to byteArrayOf(1),
                    "x/Screen.txt" to "[]".toByteArray(),
                    "wallpaper.png" to ByteArray(500),
                ),
            )
        assertEquals(setOf("launcher.db", "Screen.txt"), a.files.keys)
        assertEquals("[]", a.text("Screen.txt"))
    }

    @Test
    fun archiveKeepsOnlyWhatSomeFormatReads() {
        val a =
            archive(
                zip(
                    "com.android.launcher3.prefs.xml" to byteArrayOf(1),
                    "other.prefs.xml" to byteArrayOf(2),
                    "notes.xml" to byteArrayOf(3),
                ),
            )
        assertEquals(setOf("com.android.launcher3.prefs.xml"), a.files.keys)
    }

    @Test
    fun archiveCapsHoldAgainstBombsAndJunk() {
        assertThrows(IOException::class.java) { archive(zip("big.db" to ByteArray((MAX_BACKUP_BYTES + 1).toInt()))) }
        // Exactly the entry cap is accepted; one more is refused.
        val capped = zip(*(0 until MAX_IMPORT_ROWS).map { "$it.png" to ByteArray(0) }.toTypedArray())
        assertTrue(archive(capped).files.isEmpty())
        assertThrows(IOException::class.java) {
            archive(zip(*(0..MAX_IMPORT_ROWS).map { "$it.png" to ByteArray(0) }.toTypedArray()))
        }
        assertTrue(archive("%PDF-1.4 not a zip".toByteArray()).files.isEmpty())
        // A download that stopped early: said plainly, not as "Unexpected end of ZLIB input stream".
        val whole = zip("nova.db" to ByteArray(4000) { (it * 7).toByte() }, "nova.xml" to ByteArray(10))
        val cut = assertThrows(IOException::class.java) { archive(whole.copyOf(whole.size / 2)) }
        assertEquals("damaged", cut.message)
        val big =
            assertThrows(IOException::class.java) {
                archive(zip("big.db" to ByteArray((MAX_BACKUP_BYTES + 1).toInt())))
            }
        assertEquals("too large", big.message)
        assertTrue(archive("  {\"format\":\"vulcan-backup-2\"}".toByteArray()).isJson)
    }

    @Test
    fun aBigWallpaperIsPassedOverNotRefused() {
        // Lawnchair saves the wallpaper as a full-size PNG, often before launcher.db; Vulcan never reads it.
        val a =
            archive(zip("wallpaper.png" to ByteArray((MAX_BACKUP_BYTES * 2).toInt()), "launcher.db" to byteArrayOf(7)))
        assertEquals(setOf("launcher.db"), a.files.keys)
        // Everything unpacked is still held to four times an entry's cap.
        val bomb = zip("wallpaper.png" to ByteArray((MAX_BACKUP_BYTES * 4 + 1).toInt()))
        assertEquals("too large", assertThrows(IOException::class.java) { archive(bomb) }.message)
    }

    @Test
    fun formatsAreToldApartByWhatIsInside() {
        assertEquals(InfoPbFormat, format("info.pb", "launcher.db", "screenshot.png"))
        assertEquals(InfoPbFormat, format("info.pb", "wallpaper.png")) // read, then said to hold no layout
        assertEquals(JsonTablesFormat, format("Screen.txt", "HomeScreenIcon.txt", "User.txt"))
        assertEquals(NovaFormat, format("nova.db", "nova.xml", "com.teslacoilsw.launcher_preferences.xml"))
        assertEquals(NovaFormat, format("backup.db", "com.teslacoilsw.launcher_preferences.xml"))
        // Another Launcher3-style launcher's: read, but never called Nova's.
        assertEquals(Launcher3Format, format("2026-11-01.db", "other_preferences.xml"))
        assertEquals(null, format("notes.txt", "photo.png"))
    }

    // A protobuf varint, and a length-delimited field.
    private fun varint(v: Long): ByteArray {
        val o = ByteArrayOutputStream()
        var x = v
        while (x >= 0x80) {
            o.write(((x and 0x7f) or 0x80).toInt())
            x = x ushr 7
        }
        o.write(x.toInt())
        return o.toByteArray()
    }

    private fun int(f: Int, v: Long) = varint((f shl 3).toLong()) + varint(v)

    private fun msg(f: Int, b: ByteArray) = varint(((f shl 3) or 2).toLong()) + varint(b.size.toLong()) + b

    @Test
    fun backupInfoGridAndDrawerColumns() {
        val info =
            int(1, 1500020300) +
                int(2, 1) +
                msg(3, int(1, 1795828798)) +
                int(4, 1) +
                msg(7, msg(1, "4,5".toByteArray()) + int(2, 4))
        val dataStore =
            msg(1, msg(1, "drawer_columns".toByteArray()) + msg(2, int(3, 5))) +
                msg(1, msg(1, "dark".toByteArray()) + msg(2, int(1, 1)))
        assertEquals(
            mapOf("cols" to "4", "rows" to "5", "dockCols" to "4", "drawerCols" to "5"),
            infoPbSettings(info, "", dataStore),
        )
        // No grid in info.pb: the preferences' remembered one, and the chosen dock size.
        val prefs =
            """<string name="migration_src_workspace_size">6,7</string><int name="pref_hotseatColumns" value="6" />"""
        assertEquals(mapOf("cols" to "6", "rows" to "7", "dockCols" to "6"), infoPbSettings(int(2, 1), prefs, null))
        // Out of range is held to the setting, a broken DataStore file is passed over.
        assertEquals(
            mapOf("cols" to "12", "rows" to "3", "dockCols" to "9"),
            infoPbSettings(msg(7, msg(1, "40,1".toByteArray()) + int(2, 99)), "", byteArrayOf(10, 99)),
        )
    }

    @Test
    fun nova8GridIsRowsByColumns() {
        // As in a real Nova 8.9.4 nova.xml: 5 columns (its apps reach cellX 4), 6 rows.
        val xml =
            """<int name="dock_grid_cols" value="5" /><string name="desktop_grid">6x5 subgrid</string>
            <int name="workspace_screen_count" value="2" /><string name="drawer_grid">6x4</string><string name="drawer_grid_land">4x6</string>"""
        assertEquals(
            mapOf(
                "cols" to "5",
                "rows" to "6",
                "pages" to "2",
                "dockCols" to "5",
                "drawerCols" to "4",
                "drawerRows" to "6",
                "subgrid" to "on",
            ),
            importedPrefs(xml),
        )
        // Without the word, items stay on whole cells (T3-19).
        assertEquals("off", importedPrefs("""<string name="desktop_grid">6x5</string>""")["subgrid"])
        // An older Nova's own keys win over nothing; junk in the grid is passed over.
        assertEquals(
            mapOf("cols" to "7"),
            importedPrefs("""<int name="desktop_grid_cols" value="7" /><string name="desktop_grid">big</string>"""),
        )
    }

    @Test
    fun everySettingAFormatSetsIsASetting() {
        // setting() looks its key up strictly, before the value; running each format's settings code once reaches every
        // call, so a mistyped key fails here, not at import. A new format's settings function goes here too.
        importedPrefs("")
        novaLooks(emptyMap())
        novaLooks(NOVA_DEFAULTS) // reaches the settings an absent key leaves alone
        gestureSettings(emptyMap(), NOVA_GESTURES) { null }
        infoPbSettings(ByteArray(0), "", null)
        lawnchairOwn(null) { it }
        jsonTablesToRows(tables) { 0 }
    }

    @Test
    fun componentKeysAreAppKeys() {
        assertEquals("com.a/com.a.Main/0", componentKey("com.a/com.a.Main#-1"))
        assertEquals("com.a/com.a.Main/0", componentKey("com.a/.Main"))
        assertEquals("com.a/com.a.Main/12", componentKey("com.a/com.a.Main#12"))
        assertEquals(null, componentKey("com.a/com.a.Main#10") { null }) // a user that isn't on this phone
        for (bad in listOf("", "com.a", "/x", "com.a/", "com.a/b/c", "com.a/b#x")) assertEquals(
            bad,
            null,
            componentKey(bad),
        )
    }

    // As in a real Nova 8.9.4 nova.xml.
    private fun nova(action: String) =
        "Label\$#Intent;action=com.teslacoilsw.launcher.ACTION;launchFlags=0x10000000;component=com.teslacoilsw.launcher/.NovaShortcutHandler;S.LAUNCHER_ACTION=$action;end"

    @Test
    fun novaGesturesBecomeActions() {
        val values =
            mapOf(
                "gesture_swipe_up" to nova("APP_DRAWER"),
                "gesture_pinch" to nova("SHOW_PREVIEWS"),
                "home_button_intent" to nova("APP_SEARCH"),
                "long_menu_intent" to nova("NOVA_NOW"),
                "gesture_two_finger_scroll_up" to
                    "Nova Settings\$#Intent;action=android.intent.action.MAIN;launchFlags=0x30008000;component=com.teslacoilsw.launcher/.preferences.SettingsActivity;end",
                "gesture_swipe_right" to
                    "Maps\$#Intent;action=android.intent.action.MAIN;component=com.google.android.apps.maps/com.google.android.maps.MapsActivity;end",
                "gesture_double_tap" to nova("GOOGLE_LENS"),
                "gesture_swipe_left" to "",
                "desktop_grid" to "6x5",
            )
        val (set, left) = gestureSettings(values, NOVA_GESTURES, ::novaAction)
        assertEquals(
            mapOf(
                "g_swipeUp" to "drawer",
                "g_pinchIn" to "previews",
                "homeButton" to "search",
                "longMenu" to "now",
                "g_swipeUp2" to "settings",
                "g_swipeRight" to "app:com.google.android.apps.maps/com.google.android.maps.MapsActivity/0",
            ),
            set,
        )
        assertEquals(1, left) // Lens; the empty one is Nova's "none", left as Vulcan has it
    }

    @Test
    fun novaDrawerExtrasAndSearchBarIcons() {
        assertEquals(
            mapOf(
                "drawerAnim" to "zoom",
                "drawerInfinite" to "on",
                "frequent" to "shortcuts",
                "tabBar" to "underline",
                "fillFromBottom" to "controls",
                "drawerGridLand" to "7x3",
                "searchIcons" to "vulcan:assistant",
            ),
            novaLooks(
                mapOf(
                    "drawer_animation" to "ZOOM",
                    "drawer_infinite_scroll" to "true",
                    "drawer_predictive_shortcuts" to "true",
                    "drawer_tabbar_position" to "BOTTOM",
                    "drawer_tab_style" to "CLASSIC",
                    "drawer_grid" to "6x5",
                    "drawer_grid_land" to "3x7",
                    "desktop_searchbar_style" to "{false:false:#f0dce2f9:0.5}:true:{APP_SEARCH}:{{ASSIST}:{WEATHER}}",
                ),
            ),
        )
        // Hidden tabs win over their style; chips need the apps row; Nova's untouched landscape grid stays automatic.
        assertEquals(
            mapOf("tabBar" to "off", "frequent" to "off"),
            novaLooks(
                mapOf(
                    "drawer_tabbar_position" to "NONE",
                    "drawer_tab_style" to "CLASSIC",
                    "drawer_predictive_apps" to "false",
                    "drawer_predictive_shortcuts" to "true",
                    "drawer_grid" to "6x5",
                    "drawer_grid_land" to "5x6",
                ),
            ),
        )
        assertEquals(
            "search:voice,drawer",
            novaSearchIcons(
                "{false:true:#ffdce2f9:1.0}:false:{{APP_SEARCH:{android.resource://x/drawable/ic_qsb_fatter_search}}}:" +
                    "{{VOICE_SEARCH}:{APP_DRAWER}:{ASSIST}}",
            ),
        )
        assertEquals("none:", novaSearchIcons("{a:b}:false:{}:{}"))
        assertEquals(null, novaSearchIcons("{false:false}"))
    }

    @Test
    fun novaLooksAndDrawer() {
        val xml =
            """<string name="adaptive_icon_shape">FLOWER</string><string name="adaptive_icon_reshape">OFF</string>
            <string name="drawer_searchbar_position">TOP</string><string name="drawer_style">VERTICAL</string>
            <string name="searchbar_placement">DOCK_BELOW_ICONS</string><int name="drawer_transparency" value="128" />
            <boolean name="drawer_show_keyboard_by_default" value="true" />"""
        assertEquals(
            mapOf(
                "shape" to "flower",
                "reshape" to "off",
                "drawerSearch" to "top",
                "drawerStyle" to "grid",
                "searchBar" to "dockBelow",
                "showKeyboard" to "on",
            ),
            novaLooks(prefValues(xml)),
        ) // drawer_transparency is a dead key (T3-01): the drawer keeps its own opacity
        assertEquals(
            mapOf("shape" to "rounded"),
            novaLooks(mapOf("adaptive_icon_shape" to "ROUNDED_SQUARE", "drawer_style" to "SIDEWAYS")),
        )
        // Nova 8.9.4 enum names (VERTICAL_LIST, HORIZONTAL_PAGINATED, reshape AUTO, night_mode AUTO/CUSTOM).
        assertEquals(
            mapOf("drawerStyle" to "list", "reshape" to "unthemed", "nightMode" to "sun"),
            novaLooks(
                mapOf(
                    "drawer_style" to "VERTICAL_LIST",
                    "adaptive_icon_reshape" to "AUTO",
                    "night_mode" to "AUTO",
                ),
            ),
        )
        assertEquals(
            mapOf("drawerStyle" to "pages", "nightMode" to "schedule"),
            novaLooks(mapOf("drawer_style" to "HORIZONTAL_PAGINATED", "night_mode" to "CUSTOM")),
        )
        // Screen-edge shadow under a shown bar; the dock's Automatically close wins over Remember position.
        assertEquals(
            mapOf("statusBar" to "shadow", "dock" to "on", "dockAfterLaunch" to "close", "dragZoom" to "on"),
            novaLooks(
                mapOf(
                    "dock_show_shadow" to "true",
                    "show_notification_bar" to "true",
                    "dock_autoclose" to "true",
                    "dock_remember_position" to "true",
                    "show_drop_targets" to "true",
                ),
            ),
        )
        assertEquals(
            mapOf("statusBar" to "hide", "dockPages" to "2", "dockAfterLaunch" to "first"),
            novaLooks(
                mapOf(
                    "dock_show_shadow" to "true",
                    "show_notification_bar" to "false",
                    "dock_remember_position" to "false",
                    "dock_pages_count" to "2",
                ),
            ),
        )
        // One dock page has no first page to go back to.
        assertEquals(
            mapOf("dockPages" to "1", "dockAfterLaunch" to "stay"),
            novaLooks(mapOf("dock_remember_position" to "false", "dock_pages_count" to "1")),
        )
        val groups =
            listOf(
                NovaGroup(1, "Apps", "TAB_APPS", 0, 262914),
                NovaGroup(4, "Games", "FOLDER_APP_GROUP", 101, 262914, hideApps = true),
                NovaGroup(3, "Work stuff", "TAB_APP_GROUP", 2, 0xFF1E88E5.toInt(), hideApps = true),
                NovaGroup(5, "Empty", "TAB_APP_GROUP", 3, 262914),
                NovaGroup(6, "Social", "FOLDER_APP_GROUP", 101, 262914, flags = 128), // Nova's own smart folder
            )
        val members =
            listOf(
                4L to "com.g/com.g.G#-1",
                3L to "com.w/.W#-1",
                -1L to "com.h/com.h.H#-1",
                -100L to "com.g/com.g.G#-1",
                4L to "junk",
                6L to "com.s/com.s.S#-1",
            )
        val drawer =
            novaDrawer(groups, members, listOf(Triple("com.r/com.r.R", -1L, "Mine"), Triple("com.s/com.s.S", -1L, "")))
        assertEquals(
            listOf(
                Group("Work stuff", GroupType.TAB, listOf("com.w/com.w.W/0"), "#1E88E5"),
                // A folder that hides its apps takes them out of the drawer's list (T3-03); a tab can't.
                Group("Games", GroupType.FOLDER, listOf("com.g/com.g.G/0"), keepInDrawer = false),
            ),
            drawer.groups,
        )
        assertTrue(
            novaDrawer(listOf(NovaGroup(4, "Mine", "FOLDER_APP_GROUP", 1, 262914)), listOf(4L to "a/.A#0"), emptyList())
                .groups
                .single()
                .keepInDrawer,
        )
        assertEquals(setOf("com.h/com.h.H/0"), drawer.hidden)
        assertEquals(mapOf("com.r/com.r.R/0" to "Mine"), drawer.labels)
    }

    @Test
    fun lawnchairDrawerFolders() {
        // As a Lawnchair 15 Beta 3 backup has them (its `preferences` database), plus a work app, junk and an empty
        // one.
        val folders = listOf(1L to "Work", 2L to "Empty", 3L to "Games")
        val items =
            listOf(
                1L to "com.android.chrome/com.google.android.apps.chrome.Main#0",
                1L to "com.android.camera2/com.android.camera.CameraLauncher#0",
                1L to "com.w/.W#10",
                3L to "junk",
                3L to "com.g/.G#0",
            )
        assertEquals(
            listOf(
                Group(
                    "Work",
                    GroupType.FOLDER,
                    listOf(
                        "com.android.chrome/com.google.android.apps.chrome.Main/0",
                        "com.android.camera2/com.android.camera.CameraLauncher/0",
                    ),
                    keepInDrawer = false,
                ),
                Group("Games", GroupType.FOLDER, listOf("com.g/com.g.G/0"), keepInDrawer = false),
            ),
            lawnchairFolders(folders, items, keepInDrawer = false, ::personalOnly),
        )
        assertTrue(lawnchairFolders(folders, items, keepInDrawer = true, ::personalOnly).all { it.keepInDrawer })
    }

    @Test
    fun lawnchairDataStoreText() {
        fun entry(k: String, value: ByteArray) = msg(1, msg(1, k.toByteArray()) + msg(2, value))
        fun text(v: String) = msg(5, v.toByteArray())
        val ds =
            entry(
                "hidden_apps",
                msg(6, msg(1, "com.c/com.c.Cal#0".toByteArray()) + msg(1, "com.w/com.w.W#10".toByteArray())),
            ) +
                entry("icon_shape", text("hexagon")) +
                entry("swipe_down_gesture_handler", text("""{"type":"recents"}""")) +
                entry(
                    "home_press_gesture_handler",
                    text("""{"type":"openApp","appName":"Camera","target":{"type":"app","key":"com.k/com.k.Cam#0"}}"""),
                ) +
                entry("double_tap_gesture_handler", text("""{"type":"openShortcut"}""")) +
                entry("drawer_columns", msg(3, varint(5)))
        val own = lawnchairOwn(ds, ::personalOnly)
        assertEquals(
            mapOf("shape" to "hexagon", "g_swipeDown" to "recents", "homeButton" to "app:com.k/com.k.Cam/0"),
            own.settings,
        )
        assertEquals(1, own.left)
        assertEquals(setOf("com.c/com.c.Cal/0"), own.hidden) // user 10 isn't on this phone
        // Android user 10 is serial 12 here: its app comes over as that user's.
        assertEquals(
            setOf("com.c/com.c.Cal/0", "com.w/com.w.W/12"),
            lawnchairOwn(ds) { mapOf(0L to 0L, 10L to 12L)[it] }.hidden,
        )
        assertEquals(
            "roundedSquare is ours",
            "rounded",
            lawnchairOwn(entry("icon_shape", text("roundedSquare")), ::personalOnly).settings["shape"],
        )
        assertEquals(
            mapOf("drawerAlpha" to "60"),
            infoPbSettings(ByteArray(0), """<float name="pref_drawerOpacity" value="0.6" />""", null),
        )
        assertEquals("notifications", lawnchairAction("""{"type":"openNotificationdata"}""", ::personalOnly))
        lawnchairOwn(byteArrayOf(10, 99), ::personalOnly).let { assertTrue(it.settings.isEmpty() && it.damaged) }
        // An app hidden and then shown again leaves an empty set: nothing hidden, and the rest still reads.
        val emptied = entry("hidden_apps", msg(6, ByteArray(0))) + entry("icon_shape", text("hexagon"))
        assertEquals(
            listOf<Byte>(0x0A, 11) + "hidden_apps".toByteArray().toList() + listOf<Byte>(0x12, 2, 0x32, 0),
            msg(1, "hidden_apps".toByteArray()).toList() + msg(2, msg(6, ByteArray(0))).toList(),
        )
        lawnchairOwn(emptied, ::personalOnly).let {
            assertEquals(mapOf("shape" to "hexagon"), it.settings)
            assertTrue(it.hidden.isEmpty() && !it.damaged)
        }
    }

    private fun dsEntry(k: String, value: ByteArray) = msg(1, msg(1, k.toByteArray()) + msg(2, value))

    private fun dsText(v: String) = msg(5, v.toByteArray())

    private fun dsBool(v: Boolean) = int(1, if (v) 1 else 0)

    @Test
    fun lawnchairLooksComeOver() {
        // As a Lawnchair 15 Beta 3 backup holds them: labels off on home and on in the dock, 3 folder columns, a pack.
        val ds =
            dsEntry("show_icon_labels_on_home_screen", dsBool(false)) +
                dsEntry("enable_label_dock", dsBool(true)) +
                dsEntry("folder_columns", int(3, 3)) +
                dsEntry("drawer_columns", int(3, 6))
        val prefs =
            """<string name="pref_launcherTheme">dark</string><string name="pref_iconPackPackage">test.minipack</string>"""
        assertEquals(
            mapOf(
                "drawerCols" to "6",
                "folderCols" to "3",
                "labels" to "off",
                "dockLabels" to "on",
                "iconPack" to "test.minipack",
                "nightMode" to "on",
            ),
            infoPbSettings(ByteArray(0), prefs, ds),
        )
        // Lawnchair's own icons, a theme and folder width Vulcan doesn't have: left as Vulcan has them.
        assertEquals(
            emptyMap<String, String>(),
            infoPbSettings(
                ByteArray(0),
                """<string name="pref_iconPackPackage"></string><string name="pref_launcherTheme">wallpaper</string>""",
                dsEntry("folder_columns", int(3, 9)),
            ),
        )
    }

    @Test
    fun lawnchairAppSwipesAndBack() {
        val ds =
            dsEntry("icon_swipe_gestures", dsBool(true)) +
                dsEntry("stub.app41/android.app.Activity#0:SWIPE_UP", dsText("""{"type":"openNotifications"}""")) +
                dsEntry("com.w/.W#10:SWIPE_UP", dsText("""{"type":"recents"}""")) +
                dsEntry("com.n/.N#0:SWIPE_UP", dsText("""{"type":"noOp"}""")) +
                dsEntry("com.s/.S#0:SWIPE_UP", dsText("""{"type":"openShortcut"}""")) +
                dsEntry("back_press_gesture_handler", dsText("""{"type":"sleep"}"""))
        val own = lawnchairOwn(ds) { mapOf(0L to 0L, 10L to 11L)[it] }
        assertEquals(
            mapOf("stub.app41/android.app.Activity/0" to "notifications", "com.w/com.w.W/11" to "recents"),
            own.swipes,
        )
        assertEquals("the shortcut swipe and Back stay behind", 2, own.left)
        // With "Icon swipe gestures" off Lawnchair ignores them, and so does the import; Back set to nothing isn't one.
        val off =
            dsEntry("com.s/.S#0:SWIPE_UP", dsText("""{"type":"recents"}""")) +
                dsEntry("back_press_gesture_handler", dsText("""{"type":"noOp"}"""))
        lawnchairOwn(off, ::personalOnly).let { assertTrue(it.swipes.isEmpty() && it.left == 0) }
    }

    @Test
    fun lawnchairNamesAndIcons() {
        // pref_appNameMap as Lawnchair 15 writes it: XML-escaped JSON with escaped slashes.
        val xml =
            """<string name="pref_appNameMap">{&quot;com.android.chrome\/com.google.android.apps.chrome.Main#0&quot;: &quot;Web Browser&quot;, &quot;com.google.android.gm\/com.google.android.gm.ConversationListActivityGmail#11&quot;: &quot;Work Mail&quot;, &quot;stub.app10\/android.app.Activity#0&quot;: &quot;Ten &lt;in&gt; \&quot;Folder\&quot;&quot;, &quot;com.b\/.B#0&quot;: &quot; &quot;, &quot;com.x\/.X#7&quot;: &quot;Gone&quot;}</string>"""
        assertEquals(
            mapOf(
                "com.android.chrome/com.google.android.apps.chrome.Main/0" to "Web Browser",
                "com.google.android.gm/com.google.android.gm.ConversationListActivityGmail/12" to "Work Mail",
                "stub.app10/android.app.Activity/0" to "Ten <in> \"Folder\"",
            ),
            lawnchairNames(prefValues(xml)["pref_appNameMap"]) { mapOf(0L to 0L, 11L to 12L)[it] },
        )
        assertTrue(lawnchairNames("not json", ::personalOnly).isEmpty())
        assertTrue(lawnchairNames(null, ::personalOnly).isEmpty())
        assertEquals(
            mapOf("com.android.chrome/com.google.android.apps.chrome.Main/0" to "pack:test.minipack:ic_star"),
            lawnchairIcons(
                listOf(
                    Triple("com.android.chrome/com.google.android.apps.chrome.Main#0", "test.minipack", "ic_star"),
                    Triple("com.w/.W#10", "test.minipack", "ic_moon"), // a user this phone doesn't have
                    Triple("com.s/.S#0", "", "ic_system"), // Lawnchair's own icons, no pack
                    Triple("junk", "test.minipack", "ic_x"),
                ),
                ::personalOnly,
            ),
        )
        // An icon comes over for an app here, from a pack installed here, unless Vulcan already has one for it.
        val icons = mapOf("a/A#0" to "pack:p.q:x", "b/B#0" to "pack:gone.pack:y", "c/C#0" to "pack:p.q:z")
        assertEquals(
            mapOf("a/A#0" to "pack:p.q:x"),
            ImportedDrawer(icons = icons)
                .installedOnly(icons.keys, iconed = setOf("c/C#0"), packs = listOf("p.q"))
                .icons,
        )
    }

    @Test
    fun importedDrawerIconsJoinTheAppWideCustomMap() {
        // A drawer custom icon comes over in Vulcan's app-wide `custom` map, so home items the backup gave no icon of
        // their own show it too, as a drawer icon edit does natively (#273); an item with its own icon keeps it. The
        // merge keeps each app's other stored field and never mutates the map it is given.
        val customs = JSONObject().put("a/A/0", JSONObject().put("label", "Mail").put("icon", "pack:p.q:old"))
        val merged = mergeImportedCustoms(customs, mapOf("a/A/0" to "Post"), mapOf("b/B/0" to "uri:file:///x.png"))
        // The imported name replaces the stored one but keeps the stored icon.
        assertEquals("Post", merged.getJSONObject("a/A/0").getString("label"))
        assertEquals("pack:p.q:old", merged.getJSONObject("a/A/0").getString("icon"))
        // The imported icon starts a new entry with the other field empty.
        assertEquals("uri:file:///x.png", merged.getJSONObject("b/B/0").getString("icon"))
        assertEquals("", merged.getJSONObject("b/B/0").optString("label"))
        // An imported icon keeps a stored name.
        val reiconed = mergeImportedCustoms(customs, emptyMap(), mapOf("a/A/0" to "pack:p.q:new"))
        assertEquals("Mail", reiconed.getJSONObject("a/A/0").getString("label"))
        assertEquals("pack:p.q:new", reiconed.getJSONObject("a/A/0").getString("icon"))
        // The given map is not mutated, and unrelated apps are untouched.
        assertEquals("Mail", customs.getJSONObject("a/A/0").getString("label"))
        assertFalse(customs.has("b/B/0"))
        assertEquals(1, mergeImportedCustoms(customs, emptyMap(), emptyMap()).length())
    }

    @Test
    fun pagesPastWhatVulcanHasAreCountedNotHidden() {
        // 12 home pages (Vulcan has MAX_PAGES), and a dock of 4 with a fifth icon Lawnchair hides.
        val home = (0L until 12L).map { novaRow(it + 1, "x", app("com.a/.A"), -100, it, 0.0) }
        val dock = (0..4).map { novaRow(100L + it, "d", app("com.d/.D"), -101, it.toLong(), it.toDouble()) }
        val l = importToItems(home + dock, usedScreenRanks(home), 4, dockPages = 1)
        assertEquals((0 until MAX_PAGES).toList(), l.items.filter { !isDock(it.page) }.map { it.page })
        assertEquals(4, l.items.count { isDock(it.page) })
        assertEquals(12 - MAX_PAGES + 1, l.noRoom)
        assertEquals(0, l.skipped)
        // Nova's paged dock keeps its later pages.
        assertEquals(0, importToItems(dock, emptyMap(), 4).noRoom)
    }

    @Test
    fun octopiDrawerAndGestures() {
        val items =
            """[{"componentName":"com.c/com.c.Cal","shortcutID":"","profile":"UserHandle{0}","hidden":true,"nickname":""},
            {"componentName":"com.k/com.k.Cam","shortcutID":"","profile":"UserHandle{0}","hidden":false,"nickname":" Snap "},
            {"componentName":"com.k/com.k.Cam","shortcutID":"s1","profile":"UserHandle{0}","hidden":true,"nickname":"x"}]"""
        val drawer = jsonTablesDrawer(mapOf("DrawerItem" to items)) { 0L }
        assertEquals(setOf("com.c/com.c.Cal/0"), drawer.hidden)
        assertEquals(mapOf("com.k/com.k.Cam/0" to "Snap"), drawer.labels)
        val screen =
            org.json.JSONObject(
                """{"actionTypeDoubleTap":"SCREEN_OFF","actionTypeSwipeUp":"","actionTypePinchIn":"GOOGLE",
            "actionTypeSwipeDown":"","componentNameSwipeDown":"com.m/com.m.M","drawerBackgroundAlpha":0.5}""",
            )
        assertEquals(
            mapOf("g_doubleTap" to "lock", "g_swipeDown" to "app:com.m/com.m.M/0") to 1,
            octopiGestures(screen),
        )
        assertEquals(
            "50",
            jsonTablesToRows(
                    tables +
                        ("Screen" to "[" + screen.toString().replace("{", """{"screenId":1,"homeIconsX":5,""") + "]"),
                ) {
                    0
                }
                .settings["drawerAlpha"],
        )
    }

    @Test
    fun importedGroupsJoinOursByName() {
        val ours =
            listOf(Group("Games", GroupType.FOLDER, listOf("a")), Group("Work stuff", GroupType.TAB, listOf("b")))
        val theirs =
            listOf(
                Group("Games", GroupType.FOLDER, listOf("c", "a")),
                Group("Games", GroupType.TAB, listOf("d")),
                Group("New", GroupType.TAB, listOf("e")),
            )
        assertEquals(
            listOf(
                Group("Games", GroupType.FOLDER, listOf("a", "c")),
                Group("Work stuff", GroupType.TAB, listOf("b")),
                Group("Games", GroupType.TAB, listOf("d")),
                Group("New", GroupType.TAB, listOf("e")),
            ),
            mergedGroups(ours, theirs),
        )
    }

    @Test
    fun protobufReaderRefusesWhatIsNotOne() {
        assertEquals(listOf<Any>(150L), protoFields(byteArrayOf(8, 0x96.toByte(), 1))[1])
        for (bad in
            listOf(
                byteArrayOf(8),
                byteArrayOf(10, 50, 1),
                byteArrayOf(15),
                byteArrayOf(8) + ByteArray(11) { 0xff.toByte() },
            )) assertThrows(IllegalArgumentException::class.java) { protoFields(bad) }
        assertThrows(IllegalArgumentException::class.java) { infoPbSettings(byteArrayOf(10, 50), "", null) }
    }

    private val screen =
        """[
        {"screenId":1,"screenWidth":1080,"screenHeight":2400,"screenOrientation":"PORTRAIT","screenConfigCompleted":true,
         "homeIconsX":5,"homeIconsY":6,"drawerIconsX":4,"defaultHomeScreenIndex":1,"leftPadding":30,"rightPadding":30},
        {"screenId":2,"screenWidth":2400,"screenHeight":1080,"screenOrientation":"LANDSCAPE","screenConfigCompleted":true,"homeIconsX":8,"homeIconsY":4}]"""

    private fun icon(
        page: Int,
        x: Double,
        y: Double,
        folder: Int? = 1,
        index: Int = 0,
        cmp: String = "com.a/com.a.Main",
        sc: String = "",
        user: Int = 0,
    ) =
        """{"homeScreenOwnerId":$page,"homeScreenFolderOwnerId":${folder ?: "null"},"homeScreenFolderIndex":$index,"componentName":"$cmp",
            "packageName":"${cmp.substringBefore('/')}","label":"L","shortcutID":"$sc","profile":"UserHandle{$user}","x":$x,"y":$y,"width":204.0,"height":333.5}"""

    private val tables =
        mapOf(
            "Screen" to screen,
            "HomeScreen" to
                """[{"homeScreenId":7,"screenOwnerId":1,"homeScreenIndex":1},{"homeScreenId":3,"screenOwnerId":1,"homeScreenIndex":0},
            {"homeScreenId":9,"screenOwnerId":2,"homeScreenIndex":0}]""",
            "HomeScreenFolder" to
                """[{"homeScreenFolderId":1,"homeScreenOwnerId":3,"folderInternalName":"blank","label":"","x":0,"y":0,"width":180,"height":180},
            {"homeScreenFolderId":2,"homeScreenOwnerId":3,"folderInternalName":"123","label":"Tools","x":204.0,"y":466.0,"width":204.0,"height":333.5}]""",
            "HomeScreenIcon" to
                "[" +
                    listOf(
                            icon(3, 0.0, 1799.5),
                            icon(3, 204.0, 1799.5, folder = null),
                            icon(3, 102.0, 821.4),
                            icon(3, 612.0, 466.0, folder = 2, index = 1, cmp = "com.c/.C"),
                            icon(3, 204.0, 466.0, folder = 2, index = 0, cmp = "com.b/com.b.B"),
                            icon(7, 0.0, 132.5, sc = "id one", user = 10),
                            icon(9, 0.0, 0.0, cmp = "com.landscape/.L"),
                        )
                        .joinToString(",") +
                    "]",
            "HomeScreenWidget" to
                """[{"provider":"com.w/com.w.Clock","profile":"UserHandle{0}","homeScreenOwnerId":3,"homeScreenFolderOwnerId":null,
            "x":306.0,"y":1134.0,"width":816.0,"height":816.0}]""",
            "HomePanels" to
                """[{"homePanelId":4,"screenOwnerId":1,"panelType":"DOCK_CLASSIC","width":1020.0,"maxGridItemsX":5}]""",
            "PanelIcons" to
                """[{"homePanelOwnerId":4,"homePanelFolderOwnerId":null,"componentName":"com.d/com.d.Dial","packageName":"com.d","profile":"UserHandle{0}","x":0.0,"panelIndex":0},
            {"homePanelOwnerId":4,"homePanelFolderOwnerId":null,"componentName":"com.m/com.m.Msg","packageName":"com.m","profile":"UserHandle{0}","x":204.0,"panelIndex":0},
            {"homePanelOwnerId":4,"homePanelFolderOwnerId":null,"componentName":"openAppDrawer","packageName":"","profile":"UserHandle{0}","x":816.0,"panelIndex":0}]""",
        )

    @Test
    fun jsonTablesInPixelsBecomeCells() {
        val (rows, ranks, settings) = jsonTablesToRows(tables) { if (it == 10) 7L else 0L }
        assertEquals(mapOf(3L to 0, 7L to 1), ranks) // the portrait screen's pages, in order
        assertEquals(
            mapOf(
                "cols" to "5",
                "rows" to "6",
                "dockCols" to "5",
                "drawerCols" to "4",
                "pages" to "2",
                "defaultPage" to "1",
            ),
            settings,
        )
        val loose = rows.filter { it.container == -100L && it.itemType == 0 }
        assertEquals(listOf(0.0 to 5.0, 1.0 to 5.0, 0.5 to 2.0), loose.map { it.cellX to it.cellY })
        val folder = rows.single { it.itemType == 2 }
        assertEquals(Triple("Tools", 1.0, 1.0), Triple(folder.title, folder.cellX, folder.cellY))
        assertEquals(listOf(1, 0), rows.filter { it.container == 2L }.map { it.rank })
        val shortcut = rows.single { it.itemType == 6 }
        assertEquals(Triple(7L, 7L, 0.0), Triple(shortcut.screen, shortcut.profileId, shortcut.cellY))
        assertEquals("com.a" to "id one", intentShortcut(shortcut.intent))
        val widget = rows.single { it.itemType == 4 }
        assertEquals(
            listOf(1.0, 3.0, 4.0, 2.0),
            listOf(widget.cellX, widget.cellY, widget.spanX, widget.spanY),
        ) // ran past the edge: pulled in
        assertEquals(listOf(0.0, 1.0, 4.0), rows.filter { it.container == -101L }.map { it.cellX })
        assertTrue(rows.none { "landscape" in it.intent })

        val layout = importToItems(rows, ranks, 5)
        assertTrue(layout.subgrid)
        assertEquals(1, layout.skipped) // the "open drawer" icon
        assertEquals(listOf("com.b", "com.c"), layout.items.single { it.folder }.children.map { it.pkg })
        assertEquals(2, layout.items.count { isDock(it.page) })
        assertEquals(1, layout.widgets)
    }

    @Test
    fun brokenJsonTablesFailOrDropRows() {
        assertThrows(Exception::class.java) { jsonTablesToRows(tables + ("Screen" to "[]")) { 0 } }
        assertThrows(Exception::class.java) { jsonTablesToRows(tables + ("HomeScreenIcon" to "{not json")) { 0 } }
        // Missing and absurd numbers stay rows; importToItems keeps them on the grid or leaves them out.
        val odd =
            tables +
                ("HomeScreenIcon" to
                    """[{"homeScreenOwnerId":3,"componentName":"com.a/.A","x":1e300},{"homeScreenOwnerId":3,"componentName":"com.b/.B"}]""")
        val (rows, ranks, _) = jsonTablesToRows(odd) { 0 }
        importToItems(rows, ranks, 5).items.forEach { assertTrue(it.x in 0..MAX_CELL && it.y in 0..MAX_CELL) }
        assertFalse(rows.isEmpty())
    }

    @Test
    fun nestedDrawerFolderAndItsTabSurviveInstalledOnly() {
        val drawer =
            novaDrawer(
                listOf(
                    NovaGroup(1L, "Work Tab", "TAB_APP_GROUP", 0, 262914),
                    NovaGroup(7L, "Tools", "FOLDER_APP_GROUP", 1, 262914, hideApps = true),
                ),
                listOf(1L to "com.teslacoilsw.launcher/FOLDER:7#-1", 7L to "com.t/.Tool#0"),
                emptyList(),
            )
        val toolKey = "com.t/com.t.Tool/0"
        assertEquals(emptyList<String>(), drawer.groups.first { it.type == GroupType.TAB }.apps)
        assertEquals(listOf(toolKey), drawer.groups.first { it.type == GroupType.FOLDER }.apps)
        val kept = drawer.installedOnly(setOf(toolKey))
        assertEquals(listOf("Work Tab", "Tools"), kept.groups.map { it.name })
        assertEquals(listOf(GroupType.TAB, GroupType.FOLDER), kept.groups.map { it.type })
        assertEquals("Work Tab", kept.groups.first { it.type == GroupType.FOLDER }.tab)
        // The folder's app isn't here, so both folder and its empty tab go.
        assertEquals(emptyList<Group>(), drawer.installedOnly(setOf("other/X/0")).groups)
    }

    @Test
    fun importedDrawerKeepsOnlyInstalledApps() {
        val d =
            ImportedDrawer(
                    listOf(
                        Group("Tab", GroupType.TAB, listOf("a/A#0", "gone/G#0")),
                        Group("Gone", GroupType.FOLDER, listOf("gone/G#0")),
                    ),
                    setOf("a/A#0", "gone/G#0"),
                    mapOf("a/A#0" to "Mail", "gone/G#0" to "Old"),
                )
                .installedOnly(setOf("a/A#0"))
        assertEquals(listOf(Group("Tab", GroupType.TAB, listOf("a/A#0"))), d.groups)
        assertEquals(setOf("a/A#0"), d.hidden)
        assertEquals(mapOf("a/A#0" to "Mail"), d.labels)
        // A picked image comes over as Nova's copy of it (T3-16); a pack icon only from a pack installed here.
        assertEquals(
            mapOf("a/A#0" to "uri:file:///x.png"),
            ImportedDrawer(icons = mapOf("a/A#0" to "uri:file:///x.png", "b/B#0" to "pack:gone.pack:b"))
                .installedOnly(setOf("a/A#0", "b/B#0"))
                .icons,
        )
        assertTrue(
            "a name given in Vulcan stays",
            ImportedDrawer(labels = mapOf("a/A#0" to "Mail"))
                .installedOnly(setOf("a/A#0"), setOf("a/A#0"))
                .labels
                .isEmpty(),
        )
    }

    @Test
    fun novaDbBeatsOtherDatabases() {
        val nova = byteArrayOf(1)
        val other = byteArrayOf(2)
        assertEquals(nova, favoritesDb(BackupArchive(linkedMapOf("widgets.db" to other, "nova.db" to nova))))
        assertEquals(other, favoritesDb(BackupArchive(linkedMapOf("widgets.db" to other))))
        // Real Nova 8.9.4 backups can ship an empty 0-byte launcher.db alongside nova.db (F231-03).
        assertEquals(nova, favoritesDb(BackupArchive(linkedMapOf("launcher.db" to byteArrayOf(), "nova.db" to nova))))
        assertEquals(
            listOf(nova, other),
            favoritesDbs(
                BackupArchive(linkedMapOf("launcher.db" to byteArrayOf(), "widgets.db" to other, "nova.db" to nova)),
            ),
        )
    }

    @Test
    fun novaNightScheduleNeverCollapsesDistinctTimes() {
        // To the minute, two distinct times stay distinct (F231-06's 23:30–00:15 rounded to one hour).
        fun night(sunset: Int, sunrise: Int) =
            novaLooks(
                    mapOf(
                        "night_mode" to "CUSTOM",
                        "night_mode_custom_sunset" to "$sunset",
                        "night_mode_custom_sunrise" to "$sunrise",
                    ),
                )
                .let { it["nightStart"] to it["nightEnd"] }
        assertEquals("23:30" to "0:15", night(1410, 15))
        assertEquals("23:10" to "23:20", night(1390, 1400))
        assertEquals("0:15" to "23:30", night(15, 1410))
        assertEquals("0:00" to "0:00", night(0, 0))
    }

    @Test
    fun aMissingPlaceIsNotAHalfCell() {
        fun row(x: Double, y: Double) =
            ImportRow(1, "t", "#Intent;component=p/.A;end", -100, 0, x, y, 1.0, 1.0, 0, 0, 0)
        val l = importToItems(listOf(row(1.0, 1.0), row(2.0, 3.0), row(Double.NaN, Double.NaN)), emptyMap(), 5)
        assertFalse(l.subgrid)
        assertEquals(listOf(1 to 1, 2 to 3), l.items.take(2).map { it.x to it.y }) // not doubled
        assertEquals(MAX_CELL, l.items[2].x) // off the grid, for home to move to the first free cell
        assertTrue("a real half cell still turns them on", importToItems(listOf(row(0.5, 1.0)), emptyMap(), 5).subgrid)
        // The same from Octopi: an icon with no x and y.
        val icons =
            "[" +
                icon(3, 0.0, 1799.5) +
                "," +
                icon(3, 204.0, 1799.5) +
                "," +
                icon(3, 0.0, 0.0).replace(Regex(""","x":[^,]*,"y":[^,]*"""), "") +
                "]"
        val (rows, ranks, _) =
            jsonTablesToRows(tables + ("HomeScreenIcon" to icons) + ("HomeScreenWidget" to "[]")) {
                0
            } // its widget sits on a half cell
        assertTrue(rows.any { it.container == -100L && it.cellX.isNaN() })
        assertFalse(importToItems(rows, ranks, 5).subgrid)
    }

    @Test
    fun aGestureForAnAppNotHereStaysBehind() {
        val (kept, gone) =
            withoutMissingApps(
                mapOf(
                    "g_swipeUp" to "app:a/A/0",
                    "g_doubleTap" to "app:gone/G/0",
                    "homeButton" to "drawer",
                    "cols" to "5",
                ),
                setOf("a/A/0"),
            )
        assertEquals(mapOf("g_swipeUp" to "app:a/A/0", "homeButton" to "drawer", "cols" to "5"), kept)
        assertEquals(1, gone)
    }

    @Test
    fun importerHandlesEntitiesReversedAttrsBomAndZeroWidth() {
        val xml =
            """<map><string value="A &amp; B &quot;C&quot;" name="k1"/><boolean name="k2" value="true"/><string name="k3"><![CDATA[x<y]]></string></map>"""
        assertEquals(mapOf("k1" to "A & B \"C\"", "k2" to "true", "k3" to "x<y"), prefValues(xml))
        // Unclosed <string> tags must parse in linear time (no quadratic ReDoS).
        val unclosed = "<string a>".repeat(16_000)
        val t0 = System.nanoTime()
        assertEquals(emptyMap<String, String>(), prefValues(unclosed))
        assertTrue((System.nanoTime() - t0) < 1_000_000_000L)
        // Protobuf field 0 is rejected.
        assertThrows(IllegalArgumentException::class.java) { protoFields(byteArrayOf(0, 1)) }
        // UTF-8 BOM JSON is detected as a JSON archive.
        val bomJson = ("\uFEFF" + """{"Screen":[]}""").toByteArray()
        assertTrue(readArchive(java.io.ByteArrayInputStream(bomJson), "big", "damaged").isJson)
        // Widget slots preserve work-profile user serial.
        val workWidget = ImportRow(1, "", "#Intent;end", -100, 0, 0.0, 0.0, 2.0, 2.0, 4, 10L, 0, "com.w/com.w.Provider")
        assertEquals(10L, importToItems(listOf(workWidget), emptyMap(), 5).items.single().user)
        // Known Octopi actionType wins over a stale componentName left in the same row.
        val staleGesture =
            org.json.JSONObject(
                """{"actionTypeDoubleTap":"SCREEN_OFF","componentNameDoubleTap":"com.old/com.old.A"}""",
            )
        assertEquals(mapOf("g_doubleTap" to "lock") to 0, octopiGestures(staleGesture))
    }

    // Rows as a real Nova 8.9.4 nova.db holds them.
    private fun novaRow(
        id: Long,
        title: String,
        intent: String,
        container: Long,
        screen: Long,
        x: Double,
        type: Int = 0,
        y: Double = 0.0,
        w: Double = 1.0,
        provider: String = "",
    ) = ImportRow(id, title, intent, container, screen, x, y, w, 1.0, type, 0, 0, provider)

    private fun app(cn: String) =
        "#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;launchFlags=0x10200000;component=$cn;end"

    private fun novaIntent(action: String) =
        "#Intent;action=com.teslacoilsw.launcher.ACTION;launchFlags=0x10000000;component=com.teslacoilsw.launcher/.NovaShortcutHandler;S.LAUNCHER_ACTION=$action;end"

    @Test
    fun novaDockPagesKeepTheirSlots() {
        // 6 slots on each of 3 dock pages: screen is the page, cellX the slot.
        val rows =
            listOf(
                novaRow(1, "Phone", app("com.p/.P"), -101, 0, 0.0),
                novaRow(2, "Mail", app("com.m/.M"), -101, 0, 4.0),
                novaRow(3, "Stub 13", app("com.s/.S13"), -101, 1, 5.0),
                novaRow(4, "Stub 14", app("com.s/.S14"), -101, 2, 0.0),
                novaRow(5, "", "", -101, 2, 1.0, type = 4, w = 4.0, provider = "com.g/.Search"),
            )
        val (own, _) = novaRows(rows, emptyMap(), emptySet(), { "" }, 6)
        val items = importToItems(own, emptyMap(), 6).items
        assertEquals(
            listOf(Triple(-1, 0, 1), Triple(-1, 4, 1), Triple(-2, 5, 1), Triple(-3, 0, 1), Triple(-3, 1, 4)),
            items.map { Triple(it.page, it.x, it.w) },
        )
        // An older one-page dock has the slot in screen too: read as before.
        val old = listOf(novaRow(1, "A", app("com.a/.A"), -101, 3, 3.0), novaRow(2, "B", app("com.b/.B"), -101, 6, 6.0))
        val oldItems = importToItems(novaRows(old, emptyMap(), emptySet(), { "" }, 5).first, emptyMap(), 5).items
        assertEquals(listOf(-1 to 3, -2 to 1), oldItems.map { it.page to it.x })
    }

    @Test
    fun novaRowsBringNamesIconsSwipesAndActions() {
        val settings =
            "#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;launchFlags=0x10200000;package=com.android.settings;component=com.android.settings/com.android.settings.Settings;end"
        val rows =
            listOf(
                novaRow(1, "Call", app("com.p/.P"), -100, 0, 0.0),
                novaRow(2, "", app("com.m/.M"), -100, 0, 1.0), // a hidden label
                novaRow(3, "Clock", app("com.c/.C"), -100, 0, 2.0),
                novaRow(4, "Drive", app("com.d/.D"), -100, 0, 3.0),
                novaRow(5, "Drawer", novaIntent("APP_DRAWER"), -100, 0, 4.0, type = 1),
                novaRow(
                    6,
                    "Nova Settings",
                    app("com.teslacoilsw.launcher/.preferences.SettingsActivity"),
                    -101,
                    0,
                    0.0,
                ),
                novaRow(7, "Lens", novaIntent("GOOGLE_LENS"), -100, 1, 0.0, type = 1),
                novaRow(8, "SwipeTest", "", -100, 1, 1.0, type = 2),
                novaRow(9, "A", app("com.a/.A"), 8, 0, 0.0),
                novaRow(10, "B", app("com.b/.B"), 8, 0, 1.0),
            )
        val extras =
            mapOf(
                1L to NovaExtra(flags = 2),
                2L to NovaExtra(flags = 2),
                3L to NovaExtra(up = novaIntent("APP_DRAWER"), down = settings),
                4L to NovaExtra(flags = 1, iconSource = "icon:4"),
                8L to NovaExtra(flags = 6, down = settings),
            )
        val (own, left) =
            novaRows(rows, extras, setOf("com.c/com.c.C/0"), { if (it.isEmpty()) "" else "pack:p:$it" }, 5)
        assertEquals(0, left) // both swipes down come over
        val layout = importToItems(own, usedScreenRanks(own), 5)
        val home = layout.items.filter { !it.folder }.associateBy { it.label.ifEmpty { it.pkg.ifEmpty { it.action } } }
        assertEquals(setOf("Call", "com.m", "Clock", "com.d", "Drawer", "settings"), home.keys)
        assertEquals("drawer", home.getValue("Clock").swipe) // renamed in the drawer only: Nova's home name stays
        assertEquals("app:com.android.settings/com.android.settings.Settings/0", home.getValue("Clock").swipeDown)
        assertEquals("pack:p:icon:4", home.getValue("com.d").icon)
        assertEquals("drawer", home.getValue("Drawer").action)
        assertEquals(-1, home.getValue("settings").page)
        assertEquals("folder", layout.items.single { it.folder }.swipe)
        assertEquals(home.getValue("Clock").swipeDown, layout.items.single { it.folder }.swipeDown)
        assertEquals(1, layout.skipped) // Lens: only Nova has it
    }

    @Test
    fun novaFirstItemInFolderStaysOnFolders() {
        val rows =
            listOf(
                novaRow(1, "Mail", "", -100, 0, 0.0, type = 2),
                novaRow(2, "A", app("com.a/.A"), 1, 0, 0.0),
                novaRow(3, "B", app("com.b/.B"), -100, 0, 1.0),
            )
        val first = NovaExtra(up = novaIntent("FIRST_ITEM_IN_FOLDER"))
        val (own, left) = novaRows(rows, mapOf(1L to first, 3L to first), emptySet(), { "" }, 5)
        assertEquals(1, left) // an app's swipe has no folder to open the first item of
        assertEquals("first", own.single { it.id == 1L }.swipe)
        assertEquals("", own.single { it.id == 3L }.swipe)
    }

    @Test
    fun shortcutsOpenWhatTheyPointAt() {
        val web = shortcutItem("https://example.com/#Intent;action=android.intent.action.VIEW;end", 0, "Example")
        assertEquals("url:https://example.com/", web?.action)
        val wifi =
            shortcutItem(
                "#Intent;action=android.intent.action.MAIN;launchFlags=0x10200000;component=com.android.settings/.Settings\$WifiSettingsActivity;end",
                0,
                "Wi-Fi",
            )
        assertEquals(
            Triple("activity", "com.android.settings.Settings\$WifiSettingsActivity", "Wi-Fi"),
            wifi?.let { Triple(it.action, it.cls, it.label) },
        )
        assertEquals("", shortcutItem(app("com.a/.A"), 0, "A")?.action) // an app's own entry stays an app
        assertEquals(null, shortcutItem("tel:5551234#Intent;action=android.intent.action.CALL;end", 0, "Mom"))
        val call =
            ImportRow(
                1,
                "Mom",
                "tel:5551234#Intent;action=android.intent.action.CALL;end",
                -100,
                0,
                0.0,
                0.0,
                1.0,
                1.0,
                1,
                0,
                0,
            )
        val l = importToItems(listOf(call), emptyMap(), 5)
        assertEquals(0 to 1, l.skipped to l.shortcuts) // said as a shortcut Vulcan can't open, not "only in Nova"
    }

    @Test
    fun novaPagesInUseCloseTheGap() {
        val rows = listOf(0L, 1L, 2L, 4L).map { novaRow(it + 1, "x", app("com.a/.A"), -100, it, 0.0) }
        assertEquals(mapOf(0L to 0, 1L to 1, 2L to 2, 4L to 3), usedScreenRanks(rows))
        assertEquals(listOf(0, 1, 2, 3), importToItems(rows, usedScreenRanks(rows), 5).items.map { it.page })
    }

    @Test
    fun novaIconsFromPacksAndPictures() {
        val icons =
            mapOf(
                1L to NovaIcon("android.resource://test.minipack/drawable/ic_heart", byteArrayOf(1)),
                2L to NovaIcon("", byteArrayOf(9, 9)),
                3L to NovaIcon("", null),
            )
        fun icon(id: Int) =
            novaIcon("icontheme_content_table://com.teslacoilsw.launcher.settings/customIcons/$id", icons) {
                "file:///icons/${it.size}.png"
            }
        assertEquals("pack:test.minipack:ic_heart", icon(1))
        assertEquals("uri:file:///icons/2.png", icon(2))
        assertEquals("", icon(3))
        assertEquals("", icon(4))
        assertEquals("", novaIcon("", icons) { "x" })
    }

    @Test
    fun novaIconPackAndNightMode() {
        assertEquals(
            mapOf("iconPack" to "test.minipack", "nightMode" to "on"),
            novaLooks(mapOf("theme_icon_pack" to "Mini Pack:GO:test.minipack:false", "night_mode" to "ALWAYS")),
        )
        assertEquals("a.b", novaIconPack("Odd: name:GO:a.b:false"))
        // With the id Nova adds once a pack has one (T3-20).
        assertEquals("com.donnnno.arcticons", novaIconPack("Arcticons:GO:com.donnnno.arcticons:false:42"))
        assertEquals(null, novaIconPack("Nova:GO:com.teslacoilsw.launcher:false"))
        assertEquals(null, novaIconPack(""))
    }

    @Test
    fun novaDefaultsAreWhatAFreshNovaShows() {
        // A fresh Nova 8.9.4 after its quick-start stores none of these (T3-14), so an import sets what Nova showed.
        assertEquals(
            mapOf(
                "nightMode" to "system",
                "reshape" to "always",
                "normalize" to "on",
                "iconShadow" to "on",
                "legacyIcons" to "off",
                "infiniteScroll" to "off",
                "lockLayout" to "off",
                "widgetOverlap" to "off",
                "autoAdd" to "off",
                "dock" to "on",
                "dockInfinite" to "off",
                "dockOverlay" to "off",
                // One dock page: Remember position off has no first page to go back to.
                "dockAfterLaunch" to "stay",
                "dragZoom" to "off",
                "drawerInfinite" to "off",
                "showKeyboard" to "off",
                "frequent" to "shortcuts", // the apps row and its suggested shortcuts
                "fastScroll" to "on",
                "rememberPosition" to "off",
                "pullToSearch" to "off",
                "foldersFirst" to "on",
                "isolateTabs" to "off",
                "closeAfterLaunch" to "off",
                "contactSearch" to "off",
                "nowPage" to "on",
                "popupNotifications" to "on",
                "undoBar" to "on",
                "haptics" to "on",
                "homeFirst" to "on",
                // Icon size 125 % of 48 dp, condensed 13 sp labels; the rest match home.
                "iconSize" to "60",
                "labels" to "on",
                "labelSize" to "13",
                "labelShadow" to "on",
                "labelFont" to "sans-serif-condensed",
                "labelLines" to "1",
                "dockIconSize" to "home",
                "dockLabels" to "off",
                "drawerIconSize" to "home",
                "drawerLabels" to "on",
                "drawerLabelSize" to "home",
                "folderIconSize" to "home",
                "folderLabelSize" to "home",
                "folderLabelFont" to "home",
                "folderWindow" to "popup",
                "folderRadius" to "24",
                "folderNames" to "bottom",
                "folderRows" to "3",
                "folderScroll" to "horizontal",
                "folderPreview" to "grid",
                "folderClip" to "on",
                "folderFirstBig" to "off",
                "dockBg" to "none",
                "dockPages" to "1",
                "wallpaperScroll" to "on",
                "indicator" to "line",
                "widgetRadius" to "16",
                "statusBar" to "show",
                "darkStatusIcons" to "auto",
                "hideClock" to "off",
                "launchAnim" to "zoom",
                "wiggle" to "held",
                "badges" to "off",
                "badgePos" to "topRight",
                "drawerSearch" to "top",
                "drawerStyle" to "grid",
                "searchBar" to "dockBelow",
                "drawerAnim" to "slide",
            ),
            novaLooks(NOVA_DEFAULTS),
        )
        // Its home button and a held Menu key open search, and a pinch out the recent apps.
        assertEquals(
            mapOf("homeButton" to "search", "longMenu" to "search", "g_pinchOut" to "recents") to 0,
            gestureSettings(NOVA_DEFAULTS, NOVA_GESTURES, ::novaAction),
        )
        // A value the backup holds wins over the default.
        assertEquals("off", novaLooks(NOVA_DEFAULTS + ("icon_normalization" to "false"))["normalize"])
    }

    @Test
    fun novaIconLayoutFromCellspecs() {
        // Values Nova 8.9.4 wrote as each was changed (T3-02).
        val home = "1.0000004:true:14.4:262914:false:sans-serif-light:false:false"
        assertEquals(
            mapOf(
                "iconSize" to "48",
                "labels" to "on",
                "labelSize" to "14",
                "labelShadow" to "off",
                "labelFont" to "sans-serif-light",
                "labelLines" to "2",
                "dockIconSize" to "60", // its own 126 %
                "dockLabels" to "13", // its own size
                "drawerIconSize" to "home", // matches home
                "drawerLabels" to "off",
                "drawerLabelSize" to "home",
                "folderIconSize" to "60",
                "folderLabelSize" to "18",
                "folderLabelFont" to "home",
            ),
            novaLooks(
                mapOf(
                    "desktop_cellspecs" to home,
                    "dock_cellspecs" to "1.26:true:13.0:262914:true:sans-serif-condensed:true:false",
                    "drawer_cellspecs" to "1.25:false:14.4:262914:false:sans-serif-condensed:true:true",
                    "folder_cellspecs" to "1.26:true:18.0:262914:true:sans-serif-light:false:false",
                ),
            ),
        )
        // Nova's "Normal" font is stored empty; 150 % is 72 dp, and 148 % the nearest 4 dp step to 71 dp.
        assertEquals("system", novaCells("1.0:true:13.0:262914:true::true:false")!!.font)
        assertEquals(72, novaCells("1.4999998:true:13.0:262914:true::true:false")!!.dp)
        assertEquals(72, novaCells("1.4799998:true:13.0:262914:true::true:false")!!.dp)
        assertEquals(96, novaCells("9:true:13.0:262914:true::true:false")!!.dp)
        // The dock's labels at the home screen's size, and hidden.
        for ((dock, labels) in
            listOf(
                "1.0:true:14.4:262914:false::true:false" to "on",
                "1.0:false:14.4:1:false::true:false" to "off",
            )) assertEquals(
            labels,
            novaLooks(mapOf("desktop_cellspecs" to home, "dock_cellspecs" to dock))["dockLabels"],
        )
        // A folder's hidden labels; junk is passed over.
        assertEquals(
            mapOf("folderIconSize" to "home", "folderLabelSize" to "off", "folderLabelFont" to "system"),
            novaLooks(mapOf("folder_cellspecs" to "1.25:false:13.0:262914:false::true:true")),
        )
        for (bad in listOf("", "abc", "NaN:true:13:1:true:x:true:false", "1.25:true")) assertEquals(
            null,
            novaCells(bad),
        )
    }

    @Test
    fun novaFolderLookAndDock() {
        // As Nova 8.9.4 wrote them (T3-05, T3-06).
        assertEquals(
            mapOf(
                "folderWindow" to "fullscreen",
                "folderRadius" to "28",
                "folderNames" to "off",
                "folderRows" to "2",
                "folderScroll" to "vertical",
                "folderBg" to "circle",
                "folderPreview" to "grid3",
                "folderClip" to "off",
                "folderFirstBig" to "off",
                "dockBg" to "rounded",
                "dockBehindNav" to "on",
            ),
            novaLooks(
                mapOf(
                    "folder_window_config" to "IMMERSIVE:255:#ffffffff:26:false:false:2:5:VERTICAL:false:true:true",
                    "folder_icon_config" to "CIRCLE:GRID_9:false:#ffffffff:160:false:false",
                    "dock_background" to
                        "true:{{32:SQUIRCLE}:{5:ROUND}:{0:ROUND}:{0:ROUND}:false:{0.0:0.0:0.0:0.0:0.0:0.0:0.0:0.0}}:8:true",
                ),
            ),
        )
        assertEquals(
            mapOf(
                "folderPreview" to "radial",
                "dockBg" to "rect",
                "dockBehindNav" to "off",
                "dock" to "off",
            ),
            novaLooks(
                mapOf(
                    "folder_icon_config" to "NONE:RADIAL_5:junk:#40302",
                    "dock_background" to
                        "true:{{0:ROUND}:{0:ROUND}:{0:ROUND}:{0:ROUND}:true:{0.0:0.0:0.0:0.0:0.0:0.0:0.0:0.0}}:0:false",
                    "dock_enable" to "false",
                ),
            ),
        )
    }

    @Test
    fun novaAutoClosingDockStays() {
        // Nova wrote dock_enable=false when its auto-closing dock closed after a launch (nova-live snapshot 144).
        assertEquals("on", novaLooks(mapOf("dock_enable" to "false", "dock_autoclose" to "true"))["dock"])
        assertEquals("off", novaLooks(mapOf("dock_enable" to "false"))["dock"])
        assertEquals("off", novaLooks(mapOf("drawer_user_reset" to "true"))["rememberPosition"])
    }

    @Test
    fun novaHomeSystemBarsBadgesAndNight() {
        assertEquals(
            mapOf(
                "scrollEffect" to "cube",
                "wallpaperScroll" to "reverse",
                "indicator" to "plain",
                "widgetRadius" to "16",
                "orientation" to "auto",
                "statusBar" to "hide",
                "darkStatusIcons" to "on",
                "hideClock" to "on",
                "launchAnim" to "slideUp",
                "badges" to "numeric",
                "badgePos" to "bottomLeft",
                "searchBar" to "top",
                "nightMode" to "schedule",
                "nightStart" to "22:30",
                "nightEnd" to "6:30",
            ),
            novaLooks(
                mapOf(
                    "scroll_effect" to "CUBE",
                    "wallpaper_scrolling" to "REVERSE",
                    "desktop_scroll_indicator" to "DOT",
                    "widget_corner_radius" to "17",
                    "screen_orientation" to "UNSPECIFIED",
                    "show_notification_bar" to "false",
                    "notification_bar_dark_icons" to "ON",
                    "notification_bar_hide_clock" to "ALL",
                    "activity_animation" to "SLIDE_UP",
                    "unread_count" to "true",
                    "unread_count_provider" to "NUMERIC",
                    "unread_count_position" to "BOTTOM_LEFT",
                    "searchbar_placement" to "WIDGET", // T3-08
                    // A 22:30 to 06:30 schedule, in minutes (T3-09), to the minute (T2-LF-13).
                    "night_mode" to "CUSTOM",
                    "night_mode_custom_sunset" to "1350",
                    "night_mode_custom_sunrise" to "390",
                ),
            ),
        )
        // Auto icons and the clock hidden on the main page only come over; a time past midnight wraps.
        assertEquals(
            mapOf(
                "scrollEffect" to "simple",
                "darkStatusIcons" to "auto",
                "hideClock" to "page",
                "badges" to "dots",
                "nightMode" to "schedule",
                "nightStart" to "0:10",
            ),
            novaLooks(
                mapOf(
                    "scroll_effect" to "NONE",
                    "notification_bar_dark_icons" to "AUTO",
                    "notification_bar_hide_clock" to "HOMEPAGE",
                    "unread_count" to "true",
                    "unread_count_provider" to "COUNTLESS",
                    "unread_count_position" to "MIDDLE",
                    "night_mode" to "CUSTOM",
                    "night_mode_custom_sunset" to "1450",
                    "night_mode_custom_sunrise" to "x",
                ),
            ),
        )
    }

    @Test
    fun novaDrawerSwitches() {
        // T3-12: each a Nova switch the user turned from its default.
        assertEquals(
            mapOf(
                "frequent" to "off",
                "fastScroll" to "off",
                "rememberPosition" to "on",
                "pullToSearch" to "on",
                "foldersFirst" to "off",
                "isolateTabs" to "on",
                "closeAfterLaunch" to "on",
                "contactSearch" to "on",
                "nowPage" to "off",
            ),
            novaLooks(
                mapOf(
                    "drawer_predictive_apps" to "false",
                    "drawer_fastscroll" to "false",
                    "drawer_user_reset" to "false", // Remember position, stored the other way round
                    "drawer_pull_to_search" to "true",
                    "drawer_folders_before_apps" to "false",
                    "drawer_isolate_tabs" to "true",
                    "drawer_autoclose" to "true",
                    "branch_search_contacts" to "true",
                    "nova_now" to "false",
                ),
            ),
        )
    }

    @Test
    fun novaActionsVulcanHasComeOver() {
        // T3-15: no longer counted as staying behind.
        assertEquals("search", novaAction(nova("TEXT_SEARCH")))
        assertEquals("search", novaAction(nova("GOOGLE_SEARCH")))
        assertEquals(
            "app:com.android.vending/com.android.vending.AssetBrowserActivity/0",
            novaAction(nova("PLAY_STORE")),
        )
        // As Nova 8.9.4 wrote a home button set to its page 2.
        val page2 =
            "Page 2\$#Intent;action=com.teslacoilsw.launcher.ACTION;launchFlags=0x10000000;component=com.teslacoilsw.launcher/.NovaShortcutHandler;S.LAUNCHER_ACTION=GOTO_SCREEN;i.PAGE_NUMBER=1;end"
        assertEquals("page:1", novaAction(page2))
        assertEquals(null, novaAction(nova("GOTO_SCREEN")))
        assertEquals(
            mapOf("homeFirst" to "off"),
            novaLooks(mapOf("home_button_action_default_page_only" to "false")),
        )
    }

    @Test
    fun novaOemShapesTakeTheNearest() {
        // T3-13
        for ((nova, ours) in
            listOf(
                "SAMSUNG_SQUIRCLE" to "squircle",
                "SAMSUNG_SQUIRCLE_LEGACY" to "squircle",
                "HUAWEI_SQUIRCLE" to "squircle",
                "NEXUS_SQUARE" to "rounded",
                "LG_SQUARE" to "rounded",
                "FOLDER_PLATFORM" to "system",
                "HEXAGON_90" to "hexagon",
                "TAPERED" to "tapered",
            )) assertEquals(nova, mapOf("shape" to ours), novaLooks(mapOf("adaptive_icon_shape" to nova)))
    }

    @Test
    fun novaCustomShapesComeOver() {
        // Nova lists the corners TL, TR, BL, BR; Vulcan goes round clockwise (TL, TR, BR, BL).
        val nova = "{SHAPE:{22:CROP}:{20:ROUND}:{5:SQUIRCLE}:{50:ROUND}:false:{0.0:0.0:0.0:0.0:0.0:0.0:0.0:0.0}}"
        assertEquals(mapOf("shape" to "custom:c22,r20,r50,s5"), novaLooks(mapOf("adaptive_icon_shape" to nova)))
        assertEquals(null, novaCustomShape("{SHAPE:{60:CROP}:{20:ROUND}:{5:SQUIRCLE}:{50:ROUND}:false:{}}"))
        assertEquals(null, novaCustomShape("{SHAPE:{20:ROUND}:{20:ROUND}:false:{}}"))
        assertEquals(null, novaCustomShape("SQUIRCLE"))
    }

    @Test
    fun subgridWordAndUntitledFolders() {
        // T3-19: "6x5 subgrid" puts home on the half-cell grid though every item sits on a whole cell, and an untitled
        // folder takes the name it's given (the app's "Folder", translated).
        val rows =
            listOf(
                novaRow(1, "Mail", app("com.m/.M"), -100, 0, 1.0, y = 2.0),
                novaRow(2, "", "", -100, 0, 2.0, type = 2),
                novaRow(3, "A", app("com.a/.A"), 2, 0, 0.0),
            )
        val l = importToItems(rows, emptyMap(), 5, subgrid = true, folderName = "Ordner")
        assertTrue(l.subgrid)
        assertEquals(2 to 4, l.items.first { !it.folder }.let { it.x to it.y })
        assertEquals("Ordner", l.items.single { it.folder }.label)
        assertFalse(importToItems(rows, emptyMap(), 5).subgrid)
    }

    @Test
    fun novaDefaultPageFollowsItsItems() {
        // Nova's pages 0, 2 and 5 hold items; its empty pages don't come over (T3-07).
        val pages = mapOf(0L to 0, 2L to 1, 5L to 2)
        assertEquals("defaultPage" to "1", novaDefaultPage("2", pages))
        // An empty default page: the page that takes its place.
        assertEquals("defaultPage" to "2", novaDefaultPage("3", pages))
        assertEquals("defaultPage" to "0", novaDefaultPage("0", emptyMap()))
        for (bad in listOf(null, "", "x", "-1")) assertEquals(null, novaDefaultPage(bad, pages))
    }

    @Test
    fun aDamagedOctopiDrawerFailsTheImport() {
        // Before, it read as a drawer with nothing hidden and no names, and the import went on without them.
        assertThrows(org.json.JSONException::class.java) {
            jsonTablesDrawer(mapOf("DrawerItem" to """[{"componentName":"com.c/com.c.Cal","hid""")) { 0L }
        }
    }

    @Test
    fun novaFolderFirstBigNoWidgetPaddingDrawerFoldersAndWorkSwipes() {
        // 1. folder_icon_config field 6 maps to folderFirstBig.
        val firstBigOn = novaLooks(mapOf("folder_icon_config" to "CIRCLE:GRID:true:#ffffffff:160:false:true"))
        assertEquals("on", firstBigOn["folderFirstBig"])
        val firstBigOff = novaLooks(mapOf("folder_icon_config" to "CIRCLE:GRID:true:#ffffffff:160:false:false"))
        assertEquals("off", firstBigOff["folderFirstBig"])

        // 2. novaFlags & 1 (NO_WIDGET_PADDING) sets Item.pad = 0 on imported widget slots.
        val wRows =
            listOf(
                ImportRow(1, "", "", -100, 0, 0.0, 0.0, 2.0, 2.0, 4, 0, 0, provider = "com.w/.NoPad"),
                ImportRow(2, "", "", -100, 0, 2.0, 0.0, 2.0, 2.0, 4, 0, 0, provider = "com.w/.DefaultPad"),
            )
        val (flagged, _) =
            novaRows(wRows, mapOf(1L to NovaExtra(flags = 1), 2L to NovaExtra(flags = 0)), emptySet(), { "" }, 5)
        val wItems = importToItems(flagged, emptyMap(), 5).items
        assertEquals(0, wItems.first { it.cls == "com.w.NoPad" }.pad)
        assertEquals(-1, wItems.first { it.cls == "com.w.DefaultPad" }.pad)

        // 3. Drawer folders placed on home ("pkg/FOLDER:<id>") expand into real home folders.
        val folderRef =
            ImportRow(
                10,
                "",
                "#Intent;component=com.teslacoilsw.launcher/FOLDER:7;end",
                -100,
                0,
                1.0,
                1.0,
                1.0,
                1.0,
                0,
                0,
                0,
            )
        val drawerFolders = mapOf(7L to ("Social" to listOf("com.a/com.a.Main/0", "com.b/com.b.Main/12")))
        val (expanded, _) = novaRows(listOf(folderRef), emptyMap(), emptySet(), { "" }, 5, drawerFolders)
        val homeFolder = importToItems(expanded, emptyMap(), 5).items.single()
        assertTrue(homeFolder.folder)
        assertEquals("Social", homeFolder.label)
        assertEquals(listOf("com.a/com.a.Main/0", "com.b/com.b.Main/12"), homeFolder.children.map { it.appKey })

        // 4. Drawer folders nested inside a tab keep Group.tab pointing to that tab.
        val drawer =
            novaDrawer(
                listOf(
                    NovaGroup(1L, "Work Tab", "TAB_APP_GROUP", 0, 262914),
                    NovaGroup(7L, "Tools", "FOLDER_APP_GROUP", 1, 262914, hideApps = true),
                ),
                listOf(
                    1L to "com.teslacoilsw.launcher/FOLDER:7#-1",
                    7L to "com.t/.Tool#0",
                ),
                emptyList(),
            )
        val tabGroup = drawer.groups.first { it.type == GroupType.TAB }
        val nestedFolder = drawer.groups.first { it.type == GroupType.FOLDER }
        assertEquals("Work Tab", tabGroup.name)
        assertEquals("Work Tab", nestedFolder.tab)

        // 5. Work-profile serial on Nova swipe actions is preserved.
        assertEquals(
            "app:com.mail/com.mail.Inbox/12",
            novaAction("Inbox\$#Intent;component=com.mail/.Inbox;end 12"),
        )
        assertEquals(
            "app:com.mail/com.mail.Inbox/11",
            novaAction("#Intent;component=com.mail/.Inbox;l.profile=11;end"),
        )
    }

    @Test
    fun importerHardeningRegressionTests() {
        // V-15: huge corner integer in dock_background does not throw NumberFormatException.
        val bgLooks = novaLooks(mapOf("dock_background" to "true:{999999999999999999:ROUND}:0:false"))
        assertEquals("rect", bgLooks["dockBg"])

        // V-29: extreme numeric prefs clamp safely instead of overflowing Int.
        assertEquals(96, novaCells("1e30:true:13.0:262914:true::true:false")!!.dp)
        val radiusLooks =
            novaLooks(
                mapOf(
                    "folder_window_config" to
                        "WINDOW:255:#ffffffff:2147483647:true:true:3:4:HORIZONTAL:true:false:true",
                    "widget_corner_radius" to "2147483647",
                ),
            )
        assertEquals("48", radiusLooks["folderRadius"])
        assertEquals("32", radiusLooks["widgetRadius"])

        // V-30: supplementary Unicode entities in SharedPreferences XML decode as surrogate pairs.
        val xml = """<map><string name="hex">&#x1F600;</string><string name="dec">&#128512;</string></map>"""
        assertEquals(mapOf("hex" to "\uD83D\uDE00", "dec" to "\uD83D\uDE00"), prefValues(xml))

        // V-31: protobuf field numbers >= 2^32 are rejected instead of truncating to low field numbers.
        val hugeFieldKey = (1L shl 35) // field number = 2^32, wire type 0 (varint)
        val encoded = mutableListOf<Byte>()
        var v = hugeFieldKey
        while (v != 0L) {
            var b = (v and 0x7fL).toInt()
            v = v ushr 7
            if (v != 0L) b = b or 0x80
            encoded += b.toByte()
        }
        encoded += 1.toByte()
        assertThrows(IllegalArgumentException::class.java) { protoFields(encoded.toByteArray()) }

        // V-18: explicit pagedDock keeps Nova 8 docks where screen == cellX on their own pages.
        val ambiguousDock =
            listOf(
                novaRow(1, "A", app("com.a/.A"), -101, 0, 0.0),
                novaRow(2, "B", app("com.b/.B"), -101, 1, 1.0),
            )
        val pagedItems =
            importToItems(
                    novaRows(ambiguousDock, emptyMap(), emptySet(), { "" }, 5, pagedDock = true).first,
                    emptyMap(),
                    5,
                )
                .items
        assertEquals(listOf(-1 to 0, -2 to 1), pagedItems.map { it.page to it.x })

        // V-17: missing work profile in Octopi tables drops entries instead of remapping them to personal profile 0.
        val tables =
            mapOf(
                "Screen" to
                    """[{"screenId":1,"screenOrientation":"PORTRAIT","homeIconsX":4,"homeIconsY":5,"screenWidth":1080}]""",
                "HomeScreen" to """[{"homeScreenId":10,"screenOwnerId":1,"homeScreenIndex":0}]""",
                "HomeScreenIcon" to
                    """[
                        {"homeScreenOwnerId":10,"label":"Personal","componentName":"com.a/.A","profile":"UserHandle{0}","x":0,"y":0,"width":200,"height":200},
                        {"homeScreenOwnerId":10,"label":"GoneWork","componentName":"com.a/.A","profile":"UserHandle{10}","x":200,"y":0,"width":200,"height":200}
                    ]""",
                "HomeScreenWidget" to
                    """[{"homeScreenOwnerId":10,"label":"W","provider":"com.a/.W","profile":"UserHandle{10}","x":0,"y":200,"width":400,"height":200}]""",
                "DrawerItem" to
                    """[
                        {"componentName":"com.a/.A","profile":"UserHandle{10}","hidden":true,"nickname":"WorkNick"},
                        {"componentName":"com.b/.B","profile":"UserHandle{0}","hidden":true,"nickname":"PersNick"}
                    ]""",
            )
        val octopiSerial: (Int) -> Long = { if (it == 0) 0L else -1L }
        val (octRows, _, _) = jsonTablesToRows(tables, octopiSerial)
        assertEquals(listOf("Personal"), octRows.map { it.title })
        val octDrawer = jsonTablesDrawer(tables, octopiSerial)
        assertEquals(setOf("com.b/com.b.B/0"), octDrawer.hidden)
        assertEquals(mapOf("com.b/com.b.B/0" to "PersNick"), octDrawer.labels)
    }
}
