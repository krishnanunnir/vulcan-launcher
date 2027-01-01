package dev.vulcanlauncher

import dev.vulcanlauncher.home.EFFECTS
import dev.vulcanlauncher.home.EFFECT_NAMES
import dev.vulcanlauncher.home.MAX_FOLDER_PREVIEW
import dev.vulcanlauncher.home.PREVIEWS
import dev.vulcanlauncher.home.PageTransform
import dev.vulcanlauncher.home.Slot
import dev.vulcanlauncher.home.clampResizeHandle
import dev.vulcanlauncher.home.firstFreeSpot
import dev.vulcanlauncher.home.fitItems
import dev.vulcanlauncher.home.folderDrawSlots
import dev.vulcanlauncher.home.folderGrid
import dev.vulcanlauncher.home.folderHorizontalBounds
import dev.vulcanlauncher.home.folderLabelShadow
import dev.vulcanlauncher.home.folderPadding
import dev.vulcanlauncher.home.folderPageCount
import dev.vulcanlauncher.home.folderPageRows
import dev.vulcanlauncher.home.folderPreview
import dev.vulcanlauncher.home.folderScrollHeight
import dev.vulcanlauncher.home.insetResizeEdges
import dev.vulcanlauncher.home.movePage
import dev.vulcanlauncher.home.pageTransform
import dev.vulcanlauncher.home.removePage
import dev.vulcanlauncher.home.resolveFolderIconDp
import dev.vulcanlauncher.home.resolveFolderIconTint
import dev.vulcanlauncher.home.resolveNowBackground
import dev.vulcanlauncher.home.scaleItems
import dev.vulcanlauncher.home.settlePages
import dev.vulcanlauncher.home.sharedLabelSp
import dev.vulcanlauncher.home.spanAround
import dev.vulcanlauncher.icons.SHAPES
import dev.vulcanlauncher.icons.matchPackDrawable
import dev.vulcanlauncher.model.ACTIONS
import dev.vulcanlauncher.model.ACTION_NAMES
import dev.vulcanlauncher.model.COLOR_NAMES
import dev.vulcanlauncher.model.COLOR_VALUES
import dev.vulcanlauncher.model.DOCK
import dev.vulcanlauncher.model.DrawerSort
import dev.vulcanlauncher.model.GESTURE_DEFAULTS
import dev.vulcanlauncher.model.GESTURE_KEYS
import dev.vulcanlauncher.model.GESTURE_NAMES
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.LOOKS
import dev.vulcanlauncher.model.NightMode
import dev.vulcanlauncher.model.Outcome
import dev.vulcanlauncher.model.Profile
import dev.vulcanlauncher.model.SortKey
import dev.vulcanlauncher.model.SpaceState
import dev.vulcanlauncher.model.Surface
import dev.vulcanlauncher.model.accepts
import dev.vulcanlauncher.model.actionName
import dev.vulcanlauncher.model.choiceOf
import dev.vulcanlauncher.model.drawerComparator
import dev.vulcanlauncher.model.folderSwipeOpens
import dev.vulcanlauncher.model.groupsFromJson
import dev.vulcanlauncher.model.groupsToJson
import dev.vulcanlauncher.model.indexLetter
import dev.vulcanlauncher.model.isNight
import dev.vulcanlauncher.model.itemsFromJson
import dev.vulcanlauncher.model.itemsToJson
import dev.vulcanlauncher.model.labelOrder
import dev.vulcanlauncher.model.layoutIn
import dev.vulcanlauncher.model.normalizeUrlInput
import dev.vulcanlauncher.model.pinsByApp
import dev.vulcanlauncher.model.profileOf
import dev.vulcanlauncher.model.scheduleMinutes
import dev.vulcanlauncher.model.scheduleTime
import dev.vulcanlauncher.model.shortcutAction
import dev.vulcanlauncher.model.shortcutCode
import dev.vulcanlauncher.model.shows
import dev.vulcanlauncher.model.spaceState
import dev.vulcanlauncher.model.tabApps
import dev.vulcanlauncher.model.urlAction
import dev.vulcanlauncher.model.urlLabel
import dev.vulcanlauncher.model.workSwitch
import dev.vulcanlauncher.settings.badgeShapeColumns
import dev.vulcanlauncher.ui.followsWallpaper
import dev.vulcanlauncher.ui.nightColorCopy
import dev.vulcanlauncher.ui.surfaceColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParityTest {
    @Test
    fun profiles() {
        val p = "android.os.usertype.profile."
        assertEquals(Profile.PERSONAL, profileOf(true, null, 0))
        assertEquals(Profile.WORK, profileOf(false, p + "MANAGED", 10))
        assertEquals(Profile.PRIVATE, profileOf(false, p + "PRIVATE", 11))
        assertEquals(Profile.CLONE, profileOf(false, p + "CLONE", 12))
        // Before Android 15 there's no type: a second profile is work, unless its id is a known clone's.
        assertEquals(Profile.WORK, profileOf(false, null, 10))
        assertEquals(Profile.CLONE, profileOf(false, null, 95))
        assertEquals(Profile.CLONE, profileOf(false, null, 999))
        // Android's word wins over the id.
        assertEquals(Profile.WORK, profileOf(false, p + "MANAGED", 999))
        // A type Android names that isn't work is never work, whatever its id (#130).
        assertEquals(Profile.CLONE, profileOf(false, p + "COMMUNAL", 10))
        // Android 15+: missing userType never falls back to WORK (would leak locked Private Space).
        assertEquals(Profile.UNKNOWN, profileOf(false, null, 10, typedApi = true))
        assertEquals(Profile.PERSONAL, profileOf(true, null, 0, typedApi = true))
        assertEquals(false, shows(Surface.SUGGEST, Profile.UNKNOWN, hidden = false))
        assertEquals(false, shows(Surface.DRAWER, Profile.UNKNOWN, hidden = false, reveal = true))
        assertEquals(SpaceState.OFF, spaceState(quiet = true, unlocked = false))
        assertEquals(SpaceState.CHANGING, spaceState(quiet = false, unlocked = false))
        assertEquals(SpaceState.ON, spaceState(quiet = false, unlocked = true))
    }

    @Test
    fun workSwitch() {
        val (on, off, changing) = SpaceState.values()
        assertEquals(null, workSwitch(emptyMap<String, SpaceState>()))
        // Pause while any is on, and only those not paused yet.
        assertEquals(true to listOf("a"), workSwitch(mapOf("a" to on, "b" to off)))
        assertEquals(true to listOf("a", "b"), workSwitch(mapOf("a" to on, "b" to changing)))
        assertEquals(false to listOf("a", "b"), workSwitch(mapOf("a" to off, "b" to off)))
        // #130: with the profile Android refused no longer counted, the paused one resumes.
        assertEquals(false to listOf("a"), workSwitch(mapOf("a" to off)))
        // The best outcome of several profiles is the one reported.
        assertEquals(Outcome.DONE, listOf(Outcome.FAILED, Outcome.DONE, Outcome.ASKED).minBy { it.ordinal })
        assertEquals(Outcome.FAILED, listOf(Outcome.ASKED, Outcome.FAILED).minBy { it.ordinal })
    }

    /** Where hidden, work, private and clone apps show: every case, as it was before one rule decided it. */
    @Test
    fun visibility() {
        for (kind in Profile.values()) for (hidden in listOf(false, true)) for (reveal in listOf(false, true)) {
            val listed = kind != Profile.UNKNOWN && (!hidden || reveal)
            assertEquals("drawer $kind $hidden $reveal", listed, shows(Surface.DRAWER, kind, hidden, reveal))
            assertEquals("search $kind $hidden $reveal", listed, shows(Surface.SEARCH, kind, hidden, reveal))
            // Never offered unasked: a hidden app, even revealed, or a Private Space / unidentified profile one.
            assertEquals(
                "suggest $kind $hidden $reveal",
                !hidden && kind != Profile.PRIVATE && kind != Profile.UNKNOWN,
                shows(Surface.SUGGEST, kind, hidden, reveal),
            )
        }
    }

    @Test
    fun actions() {
        assertEquals(ACTIONS.size, ACTIONS.toSet().size)
        assertEquals(ACTIONS.size, ACTION_NAMES.size)
        assertEquals(GESTURE_KEYS.size, GESTURE_NAMES.size)
        assertEquals(GESTURE_KEYS.size, GESTURE_DEFAULTS.size)
        assertTrue(GESTURE_DEFAULTS.all { it in ACTIONS })
        // A fake string lookup that shows which resource and arguments were used.
        val t = { id: Int, args: Array<Any> -> "$id:" + args.joinToString() }
        assertEquals("${R.string.action_jump_to_page}:3", actionName("page:2", t))
        assertEquals("${R.string.action_open_app}:Clock", actionName("app:a/b/0", t) { "Clock" })
        assertEquals("${R.string.action_lock}:", actionName("lock", t))
        assertEquals("${R.string.action_none}:", actionName("bogus", t))
        assertEquals(13, GESTURE_KEYS.size) // 13 home gestures
        assertEquals("${R.string.action_open_folder}:", actionName("folder", t))
        assertEquals("${R.string.action_first_in_folder}:", actionName("first", t))
    }

    @Test
    fun shortcutActions() {
        val code = shortcutCode("com.android.contacts", "dial/42", 10)
        assertEquals(Triple("com.android.contacts", "dial/42", 10L), shortcutAction(code))
        listOf("shortcut:", "shortcut:pkg/id", "shortcut:/id/0", "shortcut:pkg//0", "shortcut:pkg/id/x", "app:a/b/0")
            .forEach { assertNull(it, shortcutAction(it)) }
        val t = { id: Int, args: Array<Any> -> "$id:" + args.joinToString() }
        assertEquals("Mom", actionName(code, t) { if (it == code) "Mom" else null })
        assertEquals("${R.string.app_shortcut}:", actionName(code, t))
        // Kept pinned: home's own, a folder's, an icon swipe's (up or down) and a gesture's; never an unrelated app's.
        val items =
            listOf(
                Item(0, 0, 0, pkg = "c", shortcutId = "home", swipeDown = shortcutCode("c", "down", 0)),
                Item(
                    0,
                    1,
                    0,
                    folder = true,
                    children =
                        listOf(
                            Item(0, 0, 0, pkg = "c", shortcutId = "inFolder", swipe = shortcutCode("c", "swipe", 0)),
                        ),
                ),
            )
        val pins =
            pinsByApp(
                items,
                listOf(
                    "lock",
                    shortcutCode("c", "gesture", 0),
                    shortcutCode("c", "work", 10),
                    shortcutCode("c", "home", 0),
                ),
            )
        assertEquals(setOf("home", "down", "inFolder", "swipe", "gesture"), pins["c" to 0L]?.toSet())
        assertEquals(listOf("work"), pins["c" to 10L])
        assertEquals(2, pins.size)
    }

    @Test
    fun folderSwipe() {
        // #66: a folder's own swipe action beats the global Swipe to open; #65: "folder" turns it on per folder.
        assertFalse(folderSwipeOpens("page:2", global = true))
        assertFalse(folderSwipeOpens("none", global = true))
        assertTrue(folderSwipeOpens("folder", global = false))
        assertTrue(folderSwipeOpens("", global = true))
        assertFalse(folderSwipeOpens("", global = false))
    }

    @Test
    fun night() {
        fun at(h: Int, m: Int = 0) = h * 60 + m
        assertTrue(isNight(NightMode.ON, at(12), at(20), at(7), false))
        assertFalse(isNight(NightMode.OFF, at(23), at(20), at(7), true))
        assertTrue(isNight(NightMode.SYSTEM, at(12), at(20), at(7), true))
        assertTrue(isNight(NightMode.SCHEDULE, at(23), at(20), at(7), false))
        assertTrue(isNight(NightMode.SCHEDULE, at(3), at(20), at(7), false))
        assertFalse(isNight(NightMode.SCHEDULE, at(7), at(20), at(7), false))
        assertTrue(isNight(NightMode.SCHEDULE, at(10), at(9), at(17), false))
        assertFalse(isNight(NightMode.SCHEDULE, at(18), at(9), at(17), false))
        // To the minute, as Nova's schedule (T2-LF-13): 22:30 to 6:15.
        assertFalse(isNight(NightMode.SCHEDULE, at(22, 29), at(22, 30), at(6, 15), false))
        assertTrue(isNight(NightMode.SCHEDULE, at(22, 30), at(22, 30), at(6, 15), false))
        assertTrue(isNight(NightMode.SCHEDULE, at(6, 14), at(22, 30), at(6, 15), false))
        assertFalse(isNight(NightMode.SCHEDULE, at(6, 15), at(22, 30), at(6, 15), false))
    }

    /** The one set of custom colours from before 0.36.2 becomes both the day set and the night set, once. */
    @Test
    fun nightColorsStartAsTheDayColors() {
        assertEquals(
            mapOf("cn_surface" to "#FFFFFF", "cn_drawer" to "#ECEAE4"),
            nightColorCopy(
                mapOf(
                    "c_surface" to "#FFFFFF",
                    "c_drawer" to "#ECEAE4",
                    "c_accent" to "#3F6B8A",
                    "cn_accent" to "#112233",
                ),
            ),
        )
        assertEquals(emptyMap<String, String>(), nightColorCopy(mapOf("cols" to "5")))
    }

    /** A surface's own background sets its look, light or dark, and which set of colours it takes. */
    @Test
    fun surfacesTakeTheLookOfTheirBackground() {
        val day = mapOf("accent" to 0xFF3F6B8A.toInt(), "now" to 0xFF1F2630.toInt())
        val night = mapOf("onSurface" to 0xFFEEEEEE.toInt(), "drawer" to 0xFFECEAE4.toInt())
        // Nothing of its own: the surface takes everything's palette.
        assertNull(surfaceColors(false, day, night, "drawer", "drawerAccent"))
        // A light night drawer is light, with the day colours and its background.
        assertEquals(false to day + ("surface" to 0xFFECEAE4.toInt()), surfaceColors(true, day, night, "drawer"))
        // A dark Now page by day is dark, with the night colours.
        assertEquals(true to night + ("surface" to 0xFF1F2630.toInt()), surfaceColors(false, day, night, "now"))
        // An accent alone keeps the look showing.
        val accented = mapOf("drawerAccent" to 0xFFFFD54F.toInt())
        assertEquals(
            false to accented + ("accent" to 0xFFFFD54F.toInt()),
            surfaceColors(false, accented, night, "drawer", "drawerAccent"),
        )
    }

    /** Home recolours with a new wallpaper only for a theme built from the wallpaper's own colours. */
    @Test
    fun themeFollowsWallpaper() {
        assertTrue(followsWallpaper("wallpaper", 26) && followsWallpaper("wallpaper", 36))
        assertTrue(followsWallpaper("system", 30) && followsWallpaper("amoled", 30))
        assertFalse(followsWallpaper("system", 31) || followsWallpaper("amoled", 31))
        assertFalse(followsWallpaper("appliance", 30) || followsWallpaper("#1E88E5", 30))
        assertTrue(choiceOf("accent")!!.accepts("wallpaper"))
    }

    /** Schedule times are "H:MM"; a whole hour as stored before 0.36.2 still reads, and anything else doesn't. */
    @Test
    fun scheduleTimes() {
        assertEquals(1350, scheduleMinutes("22:30"))
        assertEquals(1200, scheduleMinutes("20"))
        assertEquals(0, scheduleMinutes("0:00"))
        assertEquals(1439, scheduleMinutes("23:59"))
        assertEquals(375, scheduleMinutes("6:15"))
        // Only what the backup schema allows: no sign, no leading zero on the hour (F232-06).
        for (bad in
            listOf(
                null,
                "",
                "24",
                "24:00",
                "7:5",
                "7:60",
                "-1",
                "7:30:00",
                "x",
                "7:",
                ":30",
                "123",
                "07",
                "06:15",
                "+5",
                "+5:+5",
                "7:+5",
            )) assertNull(
            bad,
            scheduleMinutes(bad),
        )
        assertEquals("22:30", scheduleTime(1350))
        assertEquals("7:05", scheduleTime(425))
        for (m in 0 until 24 * 60) assertEquals(m, scheduleMinutes(scheduleTime(m)))
        val start = choiceOf("nightStart")!!
        assertTrue(start.accepts("22:30"))
        assertTrue(start.accepts("20"))
        assertFalse(start.accepts("24:00"))
        assertFalse(choiceOf("cols")!!.accepts("4:00"))
    }

    @Test
    fun sorting() {
        val keys = listOf(SortKey("b", 1, 5), SortKey("A", 3, 0), SortKey("c", 2, 9))
        assertEquals(listOf("A", "b", "c"), keys.sortedWith(drawerComparator(DrawerSort.AZ)).map { it.label })
        assertEquals(listOf("c", "b", "A"), keys.sortedWith(drawerComparator(DrawerSort.ZA)).map { it.label })
        assertEquals(listOf("A", "c", "b"), keys.sortedWith(drawerComparator(DrawerSort.INSTALLED)).map { it.label })
        assertEquals(listOf("c", "b", "A"), keys.sortedWith(drawerComparator(DrawerSort.USED)).map { it.label })
    }

    @Test
    fun localeSorting() {
        val de = listOf("Zoom", "Äpfel", "apps", "Öffi", "Bank")
        assertEquals(
            listOf("Äpfel", "apps", "Bank", "Öffi", "Zoom"),
            de.sortedWith(labelOrder(java.util.Locale.GERMAN)),
        )
        val ru = listOf("Yahoo", "Электричка", "Catima", "Ёлка", "Банк", "Organic", "Контакт")
        assertEquals(
            listOf("Банк", "Ёлка", "Контакт", "Электричка", "Catima", "Organic", "Yahoo"),
            ru.sortedWith(labelOrder(java.util.Locale("ru"))),
        )
        val german = java.util.Locale.GERMAN
        assertEquals(listOf("A", "O", "#"), listOf("Äpfel", "Öffi", "1Password").map { indexLetter(it, german) })
        assertEquals("Е", indexLetter("Ёлка", java.util.Locale("ru")))
    }

    @Test
    fun effects() {
        assertEquals(13, EFFECTS.size)
        assertEquals(EFFECTS.size, EFFECT_NAMES.size)
        for (e in EFFECTS) {
            assertEquals(e, PageTransform(), pageTransform(e, 0f)) // the page on screen is untouched
            assertEquals(e, PageTransform(), pageTransform(e, 1f)) // fully off screen too
            val t = pageTransform(e, 0.5f)
            assertTrue(e, t.alpha in 0f..1f && t.scaleX in 0f..1f && t.clipLeft in 0f..1f)
        }
        assertEquals(-0.5f, pageTransform("cardStack", 0.5f).tx) // incoming card stays in place
        assertEquals(0.5f, pageTransform("wipe", 0.5f).clipLeft)
    }

    @Test
    fun folderPreviews() {
        for (s in PREVIEWS) for (n in 1..10) {
            val slots = folderPreview(s, n, false)
            assertTrue("$s $n", slots.size in 1..minOf(n, MAX_FOLDER_PREVIEW))
            slots.forEach {
                assertTrue("$s $n x", it.cx - it.size / 2 >= -0.01f && it.cx + it.size / 2 <= 1.01f)
                assertTrue("$s $n y", it.cy - it.size / 2 >= -0.01f && it.cy + it.size / 2 <= 1.01f)
            }
        }
        assertEquals(4, folderPreview("grid", 9, false).size)
        assertEquals(9, folderPreview("grid3", 12, false).size)
        assertEquals(5, folderPreview("grid3", 5, false).size)
        fun near(want: List<Pair<Float, Float>>, got: List<Slot>) {
            assertEquals(want.size, got.size)
            want.zip(got).forEach { (w, g) ->
                assertEquals(w.first, g.cx, 0.001f)
                assertEquals(w.second, g.cy, 0.001f)
            }
        }
        // 3×3: 4 or fewer icons scale up to the 2×2 preview so small folders fill the frame (#274).
        near(listOf(0.5f to 0.5f), folderPreview("grid3", 1, false))
        near(listOf(0.29f to 0.5f, 0.71f to 0.5f), folderPreview("grid3", 2, false))
        near(listOf(0.5f to 0.29f, 0.29f to 0.71f, 0.71f to 0.71f), folderPreview("grid3", 3, false))
        near(listOf(0.29f to 0.29f, 0.71f to 0.29f, 0.29f to 0.71f, 0.71f to 0.71f), folderPreview("grid3", 4, false))
        // 5+: 3×3 grid with rows centred and a short last row centred (L4-08).
        near(
            listOf(0.24f to 0.37f, 0.5f to 0.37f, 0.76f to 0.37f, 0.37f to 0.63f, 0.63f to 0.63f),
            folderPreview("grid3", 5, false),
        )
        near(
            List(9) { floatArrayOf(0.24f, 0.5f, 0.76f).let { c -> c[it % 3] to c[it / 3] } },
            folderPreview("grid3", 9, false),
        )
        assertEquals(
            listOf(0.5f to 0.29f, 0.29f to 0.71f, 0.71f to 0.71f),
            folderPreview("grid", 3, false).map { it.cx to it.cy },
        )
        assertEquals(0.56f, folderPreview("grid", 3, true)[0].size)
        // Fan (#352): front icon upright, side pair tilted behind it with clean breathing room inside the rim.
        val (front, left, right) = folderPreview("fan", 3, false)
        assertEquals(Slot(0.5f, 0.52f, 0.52f), front)
        assertEquals(Slot(0.36f, 0.56f, 0.48f, -18f), left)
        assertEquals(Slot(0.64f, 0.56f, 0.48f, 18f), right)
        assertTrue(folderPreview("grid", 0, false).isEmpty())
        assertTrue(folderPreview("grid3", 0, false).isEmpty())
    }

    @Test
    fun folderClipSpreadsPreviewsAcrossTheRim() {
        // Unclipped ("off"), or with no rim to clip to, a folder icon draws exactly the plain preview slots (#186).
        for (s in PREVIEWS) for (n in 1..10) for (big in listOf(false, true)) {
            val plain = folderPreview(s, n, big)
            assertEquals(plain, folderDrawSlots(s, n, big, clip = "off", bg = "circle"))
            assertEquals(plain, folderDrawSlots(s, n, big, clip = "on", bg = "none"))
            assertEquals(plain, folderDrawSlots(s, n, big, clip = "on", bg = "platform"))
            assertEquals(plain, folderDrawSlots(s, n, big, clip = "overhang", bg = "none"))
            assertEquals(plain, folderDrawSlots(s, n, big, clip = "overhang", bg = "platform"))
        }
        // Both "on" (cut at rim) and "overhang" (drawn past rim, #227) expand about the centre without overflowing 0..1
        // (#186, #352).
        for (s in PREVIEWS) for (n in 1..10) for (big in listOf(false, true)) {
            val plain = folderPreview(s, n, big)
            val clipped = folderDrawSlots(s, n, big, clip = "on", bg = "circle")
            val overhang = folderDrawSlots(s, n, big, clip = "overhang", bg = "circle")
            assertEquals(clipped, overhang)
            assertEquals(plain.size, clipped.size)
            plain.zip(clipped).forEach { (p, c) ->
                assertTrue("$s $n $big size", c.size > p.size)
                assertTrue("$s $n $big rotation", p.rotation == c.rotation)
                val rot = Math.toRadians(c.rotation.toDouble())
                val h = c.size / 2 * (kotlin.math.abs(kotlin.math.cos(rot)) + kotlin.math.abs(kotlin.math.sin(rot)))
                assertTrue("$s $n $big x", c.cx - h >= -0.001f && c.cx + h <= 1.001f)
                assertTrue("$s $n $big y", c.cy - h >= -0.001f && c.cy + h <= 1.001f)
            }
        }
        // The expansion is what makes the clip visible: a clipped corner icon's outer edge crosses the circle a round
        // background inscribes, where the plain slot's stays inside it.
        fun rimDistance(s: Slot): Double {
            val dx = 0.5f - (s.cx - s.size / 2)
            val dy = 0.5f - s.cy
            return kotlin.math.sqrt((dx * dx + dy * dy).toDouble())
        }
        for (style in listOf("grid", "grid3")) {
            val n = if (style == "grid") 4 else 9
            assertTrue("$style plain stays inside the rim", rimDistance(folderPreview(style, n, false).first()) < 0.5)
            assertTrue(
                "$style clipped crosses the rim",
                rimDistance(folderDrawSlots(style, n, false, clip = "on", bg = "circle").first()) > 0.5,
            )
            assertTrue(
                "$style overhang crosses the rim",
                rimDistance(folderDrawSlots(style, n, false, clip = "overhang", bg = "circle").first()) > 0.5,
            )
        }
    }

    @Test
    fun catchAllTabReceivesUncategorizedAppsAndSurvivesJson() {
        // #258: a catch-all tab collects uncategorized / newly installed apps when All apps is hidden,
        // without pulling in apps from other visible tabs, hidden apps, folder-only folders, work, or private space.
        val all = listOf("a", "b", "c", "d", "w", "p", "h")
        val groups =
            listOf(
                Group("Games", GroupType.TAB, listOf("b")),
                Group("Others", GroupType.TAB, listOf("a"), catchAll = true),
                Group("Tools", GroupType.FOLDER, listOf("c"), keepInDrawer = false),
            )
        assertEquals(groups, groupsFromJson(groupsToJson(groups)))
        assertEquals(
            listOf("a", "d"),
            tabApps(
                all,
                groups,
                "Others",
                hidden = setOf("h"),
                keepInAll = false,
                work = setOf("w"),
                workTab = true,
                private = setOf("p"),
            ),
        )
        // With workTab = false (#321), uncategorized work apps merge into both All apps and a catch-all tab.
        assertEquals(
            listOf("a", "d", "w"),
            tabApps(
                all,
                groups,
                "Others",
                hidden = setOf("h"),
                keepInAll = false,
                work = setOf("w"),
                workTab = false,
                private = setOf("p"),
            ),
        )
        // Old JSON without catchAll defaults to false.
        assertFalse(groupsFromJson("""[{"name":"Others","type":"tab","apps":["a"]}]""")[0].catchAll)
    }

    @Test
    fun swipeHintEdgesAndNightIconPackSelection() {
        // #285 #2: directional swipe hint edges reflect enabled flag and up/down actions independently.
        assertEquals(
            dev.vulcanlauncher.icons.SwipeHintEdges(false, false),
            dev.vulcanlauncher.icons.swipeHintEdges(false, hasUp = true, hasDown = true),
        )
        assertEquals(
            dev.vulcanlauncher.icons.SwipeHintEdges(true, false),
            dev.vulcanlauncher.icons.swipeHintEdges(true, hasUp = true, hasDown = false),
        )
        assertEquals(
            dev.vulcanlauncher.icons.SwipeHintEdges(false, true),
            dev.vulcanlauncher.icons.swipeHintEdges(true, hasUp = false, hasDown = true),
        )
        assertEquals(
            dev.vulcanlauncher.icons.SwipeHintEdges(true, true),
            dev.vulcanlauncher.icons.swipeHintEdges(true, hasUp = true, hasDown = true),
        )
        // #285 #5: night icon pack activates in night mode when set and installed; otherwise falls back to day pack.
        assertEquals("day.pack", dev.vulcanlauncher.icons.effectiveIconPack("day.pack", "night.pack", isNight = false))
        assertEquals("night.pack", dev.vulcanlauncher.icons.effectiveIconPack("day.pack", "night.pack", isNight = true))
        assertEquals("day.pack", dev.vulcanlauncher.icons.effectiveIconPack("day.pack", "", isNight = true))
        assertEquals(
            "day.pack",
            dev.vulcanlauncher.icons.effectiveIconPack("day.pack", "gone.pack", isNight = true) { false },
        )
    }

    @Test
    fun overviewLabelsShareOneSize() {
        // Every label fits: the size stays.
        assertEquals(13f, sharedLabelSp(listOf(50f, 80f), 100f, 13f))
        // The widest (German "Einstellungen") sets one smaller size for the whole row, in half steps (L4-07).
        assertEquals(10.5f, sharedLabelSp(listOf(60f, 120f, 90f), 100f, 13f))
        // Never below the floor; past it the label ellipsizes.
        assertEquals(9f, sharedLabelSp(listOf(400f), 100f, 13f))
        assertEquals(13f, sharedLabelSp(emptyList(), 100f, 13f))
    }

    @Test
    fun pages() {
        val a = Item(0, 0, 0, pkg = "a")
        val b = Item(1, 0, 0, pkg = "b")
        val c = Item(2, 0, 0, pkg = "c")
        val d = Item(DOCK, 0, 0, pkg = "d")
        val (kept, gone) = removePage(listOf(a, b, c, d), 1)
        assertEquals(listOf(b), gone)
        assertEquals(listOf(a, c.copy(page = 1), d), kept)
        assertEquals(
            listOf(a.copy(page = 2), b.copy(page = 0), c.copy(page = 1), d),
            movePage(listOf(a, b, c, d), 0, 2),
        )
        assertEquals(
            listOf(a.copy(page = 1), b.copy(page = 2), c.copy(page = 0), d),
            movePage(listOf(a, b, c, d), 2, 0),
        )
    }

    @Test
    fun dragPages() {
        val a = Item(0, 0, 0, pkg = "a")
        val b = Item(1, 0, 0, pkg = "b")
        val d = Item(DOCK, 0, 0, pkg = "d")
        // Nothing landed on the extra page (2): it goes; page 1 still has b.
        assertEquals(Triple(listOf(a, b, d), 2, -1), settlePages(listOf(a, b, d), 2, 1))
        // b moved from page 1 to the extra page: it's kept, and the emptied page 1 goes.
        assertEquals(Triple(listOf(a, b, d), 2, 1), settlePages(listOf(a, b.copy(page = 2), d), 2, 1))
        // b moved from page 1 to page 0: page 1 goes; a page that was empty before stays.
        assertEquals(Triple(listOf(a, b.copy(page = 0)), 2, 1), settlePages(listOf(a, b.copy(page = 0)), 3, 1))
        // The last page is never removed.
        assertEquals(Triple(listOf(d), 1, -1), settlePages(listOf(d), 1, 0))
    }

    @Test
    fun subgridScaling() {
        val icon = Item(0, 2, 3, pkg = "a")
        val widget = Item(0, 1, 0, 3, 2, widgetId = 4)
        val dock = Item(DOCK, 2, 0, pkg = "d")
        val up = scaleItems(listOf(icon, widget, dock), 2)
        assertEquals(listOf(Item(0, 4, 6, 2, 2, pkg = "a"), Item(0, 2, 0, 6, 4, widgetId = 4), dock), up)
        assertEquals(listOf(icon, widget, dock), layoutIn(up, 2, 1))
        assertEquals(Item(0, 1, 1, 1, 1, pkg = "x"), layoutIn(listOf(Item(0, 3, 3, 1, 1, pkg = "x")), 2, 1)[0])
    }

    @Test
    fun dockPagesAndFreeSpots() {
        val onSecondDockPage = Item(-2, 1, 0, pkg = "a")
        assertEquals(listOf(onSecondDockPage), fitItems(listOf(onSecondDockPage), 1, 4, 4, dockCols = 4, dockPages = 2))
        assertEquals(
            Item(DOCK, 0, 0, pkg = "a"),
            fitItems(listOf(onSecondDockPage), 1, 4, 4, dockCols = 4, dockPages = 1)[0],
        )
        val busy = listOf(Item(0, 0, 0), Item(0, 1, 0))
        assertEquals(Item(0, 0, 1, 1, 1), firstFreeSpot(busy, 1, 2, 2, 1, 1))
        assertEquals(Item(1, 0, 0, 2, 2), firstFreeSpot(busy, 2, 2, 2, 2, 2))
        assertNull(firstFreeSpot(busy, 1, 2, 1, 1, 1))
    }

    @Test
    fun itemJsonRoundTrip() {
        val folder =
            Item(
                1,
                2,
                3,
                folder = true,
                label = "Work",
                swipe = "page:1",
                children =
                    listOf(Item(0, 0, 0, pkg = "p", cls = "c", user = 10), Item(0, 0, 0, pkg = "q", shortcutId = "s1")),
            )
        val list =
            listOf(folder, Item(DOCK, 0, 0, action = "drawer", icon = "pack:x:y"), Item(0, 0, 0, 4, 2, widgetId = 9))
        assertEquals(list, itemsFromJson(itemsToJson(list)))
        // Stage 1 layouts (no new fields) still load.
        assertEquals(
            Item(0, 1, 2, pkg = "a", cls = "b"),
            itemsFromJson("""[{"page":0,"x":1,"y":2,"w":1,"h":1,"pkg":"a","cls":"b","widgetId":-1}]""")[0],
        )
        assertTrue(folder.folder && !folder.isApp)
        assertTrue(list[1].isAction && !list[1].isApp)
        assertTrue(Item(0, 0, 0, pkg = "p", cls = "c", action = "activity").let { !it.isAction && !it.isApp })
    }

    @Test
    fun folderPopupOverItsIcon() {
        assertEquals(400, spanAround(500, 200, 16, 1064)) // centred on the icon
        assertEquals(16, spanAround(50, 200, 16, 1064)) // pushed in from the left edge
        assertEquals(864, spanAround(1050, 200, 16, 1064)) // and from the right
        assertEquals(16, spanAround(500, 2000, 16, 1064)) // too big: starts at the edge
    }

    @Test
    fun folderWindowKeepsSymmetricPadding() {
        assertEquals(16, folderPadding(full = false))
        assertEquals(16, folderPadding(full = true))
    }

    @Test
    fun folderGridFitsTheScreen() {
        assertEquals(2 to 100, folderGrid(4, 100, 60, 1000)) // room to spare: 2×2 at full width
        assertEquals(4 to 100, folderGrid(12, 100, 60, 1000))
        assertEquals(4 to 75, folderGrid(12, 100, 60, 300)) // narrow screen: cells shrink, still four columns
        assertEquals(3 to 66, folderGrid(12, 100, 60, 200)) // narrower: a column goes rather than squash the icons
        assertEquals(1 to 50, folderGrid(3, 100, 60, 50)) // never fewer than one
        assertEquals(6 to 100, folderGrid(4, 100, 60, 1000, want = 6)) // set columns win over the content-sized grid
        assertEquals(3 to 66, folderGrid(4, 100, 60, 200, want = 6)) // but still fit the screen
        // Larger folders auto-expand cleanly to 5×5 in portrait and 6×6 in landscape when screen width allows (#197).
        assertEquals(5 to 100, folderGrid(25, 100, 60, 1000))
        assertEquals(6 to 100, folderGrid(36, 100, 60, 1000, landscape = true))
        assertEquals(4 to 62, folderGrid(25, 100, 60, 250)) // narrow screen still drops columns rather than squashing
    }

    @Test
    fun folderIconTintSizeAndHorizontalPaging() {
        val parse: (String) -> Int? = { s ->
            val hex = s.trim().removePrefix("#")
            if (hex.length == 6 || hex.length == 8)
                hex.toLongOrNull(16)?.toInt()?.let {
                    if (hex.length == 6) it or 0xFF000000.toInt() else it
                }
            else null
        }
        // "window" follows open folder window color & alpha (0xE6 scaled by alpha%).
        assertEquals(0xE6112233.toInt(), resolveFolderIconTint("window", 0xFF112233.toInt(), 100, parse))
        assertEquals(0x73112233, resolveFolderIconTint("window", 0xFF112233.toInt(), 50, parse))
        // Independent opaque #RRGGBB and translucent #AARRGGBB ignore open window color & alpha (#168).
        assertEquals(0xFFE53935.toInt(), resolveFolderIconTint("#E53935", 0xFF112233.toInt(), 50, parse))
        assertEquals(0x33FFFFFF, resolveFolderIconTint("#33FFFFFF", 0xFF112233.toInt(), 100, parse))
        // Corrupt color falls back cleanly to open window.
        assertEquals(0xE6112233.toInt(), resolveFolderIconTint("bogus", 0xFF112233.toInt(), 100, parse))

        // Now page background opacity (#168): explicit #AARRGGBB keeps alpha; opaque #RRGGBB and unset stay 96% (0xF5).
        assertEquals(0xF5112233.toInt(), resolveNowBackground(null, 0xFF112233.toInt(), parse))
        assertEquals(0xF5E53935.toInt(), resolveNowBackground("#E53935", 0xFF112233.toInt(), parse))
        assertEquals(0x66000000, resolveNowBackground("#66000000", 0xFF112233.toInt(), parse))
        assertEquals(0x00112233, resolveNowBackground("#00112233", 0xFF112233.toInt(), parse))
        assertEquals(0xF5112233.toInt(), resolveNowBackground("bogus", 0xFF112233.toInt(), parse))

        // Icon pack default matching (#275): calendar icon first (when present), then exact component, then package
        // fallback.
        val map = mapOf("com.a/com.a.Main" to "ic_a", "com.b/com.b.Old" to "ic_b")
        val cals = mapOf("com.cal/com.cal.Main" to "cal_")
        val fallback = mapOf("com.a" to "ic_a", "com.b" to "ic_b")
        assertEquals("ic_a", matchPackDrawable(map, cals, fallback, "com.a", "com.a.Main", 15))
        assertEquals("ic_b", matchPackDrawable(map, cals, fallback, "com.b", "com.b.New", 15))
        assertEquals("cal_15", matchPackDrawable(map, cals, fallback, "com.cal", "com.cal.Main", 15))
        assertEquals(null, matchPackDrawable(map, cals, fallback, "com.cal", "com.cal.Main", 15) { false })
        assertEquals(null, matchPackDrawable(map, cals, fallback, "com.missing", "com.missing.Main", 15))

        // Open folder icon size: "home" follows home icon size, explicit dp is clamped 32..96.
        assertEquals(64, resolveFolderIconDp("home", 64))
        assertEquals(48, resolveFolderIconDp("48", 64))
        assertEquals(32, resolveFolderIconDp("12", 64))
        assertEquals(96, resolveFolderIconDp("120", 64))

        // Horizontal folder paging: 4 rows popup, 5 rows fullscreen, or fixed folderRows.
        assertEquals(4, folderPageRows(totalRows = 6, shownRows = null, full = false, horizontal = true))
        assertEquals(5, folderPageRows(totalRows = 6, shownRows = null, full = true, horizontal = true))
        assertEquals(3, folderPageRows(totalRows = 6, shownRows = 3, full = false, horizontal = true))
        assertEquals(6, folderPageRows(totalRows = 6, shownRows = null, full = true, horizontal = false))
        // A page can't scroll: paged rows stop at what the window holds (landscape, L4-06), and at least one shows.
        assertEquals(2, folderPageRows(totalRows = 7, shownRows = null, full = true, horizontal = true, fitRows = 2))
        assertEquals(2, folderPageRows(totalRows = 7, shownRows = 4, full = true, horizontal = true, fitRows = 2))
        assertEquals(1, folderPageRows(totalRows = 7, shownRows = null, full = true, horizontal = true, fitRows = 0))
        assertEquals(7, folderPageRows(totalRows = 7, shownRows = null, full = true, horizontal = false, fitRows = 2))
        assertEquals(2, folderPageCount(itemCount = 20, cols = 4, pageRows = 4))
        assertEquals(1, folderPageCount(itemCount = 0, cols = 3, pageRows = 4))

        // Folder labels take home's shadow only for light text on a see-through window (T2-FO-03).
        val white = 0xFFFFFFFF.toInt()
        val dark = 0xFF1B1B1F.toInt()
        assertTrue(folderLabelShadow(homeShadow = true, windowAlphaPercent = 40, ink = white))
        assertFalse(folderLabelShadow(homeShadow = true, windowAlphaPercent = 100, ink = white))
        assertFalse(folderLabelShadow(homeShadow = true, windowAlphaPercent = 40, ink = dark))
        assertFalse(folderLabelShadow(homeShadow = false, windowAlphaPercent = 40, ink = white))

        // Folder horizontal bounds stay clear of bars, cutouts and a landscape dock column (FW4A15-01).
        assertEquals(0 to 1080, folderHorizontalBounds(1080, insetLeft = 0, insetRight = 0, dockLeft = null))
        assertEquals(132 to 2274, folderHorizontalBounds(2400, insetLeft = 132, insetRight = 126, dockLeft = null))
        assertEquals(126 to 2268, folderHorizontalBounds(2400, insetLeft = 126, insetRight = 132, dockLeft = null))
        assertEquals(132 to 2040, folderHorizontalBounds(2400, insetLeft = 132, insetRight = 126, dockLeft = 2040))
        // A dock column wider than the screen or behind the nav bar never pushes past the safe edge.
        assertEquals(132 to 2274, folderHorizontalBounds(2400, insetLeft = 132, insetRight = 126, dockLeft = 2350))
        assertEquals(0 to 0, folderHorizontalBounds(0, insetLeft = 100, insetRight = 100, dockLeft = null))

        // Vertical folder scroll viewport clamps to available height in landscape so the footer never clips.
        assertEquals(
            384,
            folderScrollHeight(totalRows = 5, shownRows = null, cellH = 96, availHeight = 600, full = false),
        )
        assertEquals(
            260,
            folderScrollHeight(totalRows = 5, shownRows = null, cellH = 96, availHeight = 260, full = false),
        )
        assertEquals(
            96,
            folderScrollHeight(totalRows = 5, shownRows = null, cellH = 96, availHeight = 40, full = false),
        )
        assertEquals(
            576,
            folderScrollHeight(totalRows = 6, shownRows = null, cellH = 96, availHeight = 800, full = true),
        )
        assertEquals(
            260,
            folderScrollHeight(totalRows = 6, shownRows = null, cellH = 96, availHeight = 260, full = true),
        )
        assertEquals(288, folderScrollHeight(totalRows = 6, shownRows = 3, cellH = 96, availHeight = 600, full = false))
    }

    @Test
    fun visualQaGeometryHelpers() {
        // Housing dock uses full-pill radius for a 1-row dock and 32 dp rounded corners when a search bar is stacked
        // inside.
        assertEquals(1000f, dockHousingRadiusDp(hasSearchInDock = false), 0f)
        assertEquals(32f, dockHousingRadiusDp(hasSearchInDock = true), 0f)

        // Resize handles and frame edges clamp inside view bounds when a widget touches column 0 or the right edge.
        assertEquals(10.5f to 500f, clampResizeHandle(0f, 500f, 10.5f, 1080f, 2400f))
        assertEquals(1069.5f to 500f, clampResizeHandle(1080f, 500f, 10.5f, 1080f, 2400f))
        assertEquals(400f to 500f, clampResizeHandle(400f, 500f, 10.5f, 1080f, 2400f))
        val inset = insetResizeEdges(0f, 100f, 1080f, 600f, 3f, 1080f, 2400f)
        assertEquals(3f, inset[0], 0f)
        assertEquals(100f, inset[1], 0f)
        assertEquals(1077f, inset[2], 0f)
        assertEquals(600f, inset[3], 0f)

        // Badge shape grid stays 4-up when every word fits and wraps to 2x2 at large font scales or verbose locales.
        assertEquals(4, badgeShapeColumns(cardInnerTextPx = 170f, longestWordPx = 140f))
        assertEquals(2, badgeShapeColumns(cardInnerTextPx = 170f, longestWordPx = 185f))
        assertEquals(4, badgeShapeColumns(cardInnerTextPx = 170f, longestWordPx = 140f, longestLabelPx = 300f))
        assertEquals(2, badgeShapeColumns(cardInnerTextPx = 170f, longestWordPx = 140f, longestLabelPx = 340f))
    }

    @Test
    fun urlAndPrivateActionsValidateAndFormatCleanly() {
        assertEquals("https://vulcanlauncher.dev", normalizeUrlInput("vulcanlauncher.dev"))
        assertEquals("http://example.org/docs", normalizeUrlInput("http://example.org/docs"))
        assertEquals(null, normalizeUrlInput("javascript:alert(1)"))
        assertEquals(null, normalizeUrlInput("file:///etc/passwd"))
        assertEquals(null, normalizeUrlInput("https://bad host.com"))
        assertEquals(null, normalizeUrlInput("   "))

        assertEquals("https://vulcanlauncher.dev", urlAction("url:https://vulcanlauncher.dev"))
        // Android matches a scheme by case: a mixed-case one is stored lowercase, the rest as typed.
        assertEquals("https://Example.com/A", normalizeUrlInput("HTTPS://Example.com/A"))
        assertEquals("http://example.com", urlAction("url:Http://example.com"))
        assertEquals("example.com", urlLabel(urlAction("url:HTTPS://www.example.com/")!!))
        // A port is not a scheme, whatever follows it.
        assertEquals("https://example.com:8080/x", normalizeUrlInput("example.com:8080/x"))
        assertEquals("https://example.com:8080?tab=1", normalizeUrlInput("example.com:8080?tab=1"))
        assertEquals("https://localhost:3000#top", normalizeUrlInput("localhost:3000#top"))
        assertEquals(null, normalizeUrlInput("mailto:someone@example.com"))
        assertEquals(null, urlAction("url:intent://scan"))
        assertEquals("vulcanlauncher.dev/guide", urlLabel("https://www.vulcanlauncher.dev/guide/"))

        val swipeUp = LOOKS.first { it.key == "g_swipeUp" }
        assertTrue(swipeUp.accepts("private"))
        assertTrue(swipeUp.accepts("url:https://vulcanlauncher.dev"))
        assertTrue(!swipeUp.accepts("url:javascript:alert(1)"))
    }

    @Test
    fun drawerTabs() {
        val all = listOf("a", "b", "c", "d", "w")
        val groups =
            listOf(
                Group("Games", GroupType.TAB, listOf("b")),
                Group("Tools", GroupType.FOLDER, listOf("c"), keepInDrawer = false),
                Group("Quick", GroupType.FOLDER, listOf("d")),
            )
        // Folder apps stay in the main list unless keepInDrawer is off; tab apps stay in All apps when keepInAll.
        assertEquals(listOf("a", "b", "d"), tabApps(all, groups, "", emptySet(), true, setOf("w"), true))
        assertEquals(listOf("a", "d"), tabApps(all, groups, "", emptySet(), false, setOf("w"), true))
        assertEquals(listOf("a", "d", "w"), tabApps(all, groups, "", setOf("b"), true, setOf("w"), false))
        assertEquals(listOf("a", "b", "d", "w"), tabApps(all, groups, "", emptySet(), true, setOf("w"), false))
        assertEquals(listOf("w"), tabApps(all, groups, "work", emptySet(), true, setOf("w"), true))
        assertEquals(listOf("b"), tabApps(all, groups, "Games", emptySet(), true, emptySet(), false))
        assertEquals(emptyList<String>(), tabApps(all, groups, "Tools", emptySet(), true, emptySet(), false))
        // If an app is in both a hiding folder and a folder that keeps its apps in the drawer, keepInDrawer wins.
        val shared =
            listOf(
                Group("Hide", GroupType.FOLDER, listOf("c"), keepInDrawer = false),
                Group("Keep", GroupType.FOLDER, listOf("c")),
            )
        assertEquals(listOf("a", "b", "c", "d"), tabApps(all, shared, "", emptySet(), true, setOf("w"), true))
        // Private Space apps only ever show in their own tab, even with no work tab or if listed in a custom/work tab.
        assertEquals(listOf("a", "b", "d"), tabApps(all, groups, "", emptySet(), true, emptySet(), false, setOf("w")))
        assertEquals(listOf("w"), tabApps(all, groups, "private", emptySet(), true, emptySet(), false, setOf("w")))
        assertEquals(emptyList<String>(), tabApps(all, groups, "work", emptySet(), true, setOf("w"), true, setOf("w")))
        val leakedTab = listOf(Group("Games", GroupType.TAB, listOf("b", "w")))
        assertEquals(listOf("b"), tabApps(all, leakedTab, "Games", emptySet(), true, emptySet(), false, setOf("w")))
        assertEquals(groups, groupsFromJson(groupsToJson(groups)))
    }

    @Test
    fun settingsCatalogue() {
        val keys = LOOKS.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(15, SHAPES.size) // 15 icon shapes
        assertEquals(6, PREVIEWS.size)
        assertEquals(COLOR_VALUES.size, COLOR_NAMES.size)
    }
}
