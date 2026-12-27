package dev.vulcanlauncher.model

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Shortcuts kept in the app drawer rather than on home (#243): how they are stored, that Android keeps their shortcuts
 * pinned while they live there, and that the drawer sorts and searches them with the apps.
 */
class DrawerShortcutsTest {
    private val pwa = Item(0, 0, 0, pkg = "com.brave.browser", shortcutId = "webapp-1", label = "Music")
    private val contact = Item(0, 0, 0, pkg = "org.thoughtcrime.securesms", shortcutId = "contact-7", user = 10)
    private val site = Item(0, 0, 0, action = "url:https://vulcanlauncher.dev", label = "Vulcan")

    @Test
    fun drawerShortcutsSurviveTheStore() {
        // Its place on a home page means nothing in the drawer: it is stored without one.
        val placed = pwa.copy(page = 2, x = 3, y = 1, w = 2, h = 2)
        val back = drawerShortcutsFromJson(drawerShortcutsToJson(listOf(placed, contact, site)))
        assertEquals(listOf(pwa, contact, site), back)
    }

    @Test
    fun onlyWhatBelongsToTheDrawerIsKept() {
        // An app, a folder, a widget and a launcher action all have their own place; a shortcut and a link don't.
        val kept =
            drawerShortcutsFromJson(
                drawerShortcutsToJson(
                    listOf(
                        pwa,
                        Item(0, 0, 0, pkg = "com.example", cls = "com.example.Main", label = "App"),
                        Item(0, 0, 0, folder = true, children = listOf(pwa)),
                        Item(0, 0, 0, widgetId = 4),
                        Item(0, 0, 0, action = "lock"),
                        site,
                    ),
                ),
            )
        assertEquals(listOf(pwa, site), kept)
        // Nothing stored, a hand edit that isn't JSON, and a key holding the wrong shape: the drawer opens without
        // them.
        assertEquals(emptyList<Item>(), drawerShortcutsFromJson(null))
        assertEquals(emptyList<Item>(), drawerShortcutsFromJson(""))
        assertEquals(emptyList<Item>(), drawerShortcutsFromJson("not json"))
        assertEquals(emptyList<Item>(), drawerShortcutsFromJson("""{"pkg":"com.example"}"""))
        // The same shortcut twice (a restore of a backup made after a move) is one entry, the last one.
        assertEquals(
            listOf(pwa.copy(label = "Music app")),
            drawerShortcutsFromJson(drawerShortcutsToJson(listOf(pwa, pwa.copy(label = "Music app")))),
        )
    }

    @Test
    fun addingAndRemovingKeepsOneOfEachShortcut() {
        val items = withDrawerShortcut(withDrawerShortcut(emptyList(), pwa), pwa.copy(label = "Music app"))
        assertEquals(listOf(pwa.copy(label = "Music app")), items)
        val both = withDrawerShortcut(items, site)
        assertEquals(listOf(pwa.copy(label = "Music app"), site), both)
        assertEquals(listOf(site), withoutDrawerShortcut(both, drawerShortcutKey(pwa)))
        // A link's key is its action, so two websites stay apart.
        assertEquals(drawerShortcutKey(site), "url:https://vulcanlauncher.dev")
        assertEquals(shortcutCode("com.brave.browser", "webapp-1", 0), drawerShortcutKey(pwa))
    }

    @Test
    fun drawerShortcutsStayPinnedWithoutBeingOnHome() {
        // Android drops a pinned-only shortcut once no launcher pins it: one kept in the drawer counts as home's do.
        val pins = pinsByApp(emptyList(), emptyList(), listOf(pwa, contact, site))
        assertEquals(listOf("webapp-1"), pins["com.brave.browser" to 0L])
        assertEquals(listOf("contact-7"), pins["org.thoughtcrime.securesms" to 10L])
        assertEquals(2, pins.size)
        // Moved off home, it stays pinned: home's list no longer has it, the drawer's does.
        val moved = pinsByApp(emptyList(), emptyList(), listOf(pwa.copy(label = "Music app")))
        assertEquals(listOf("webapp-1"), moved["com.brave.browser" to 0L])
        // Removed from the drawer, nothing counts it, so the pin is released.
        assertEquals(emptyMap<Pair<String, Long>, List<String>>(), pinsByApp(emptyList(), emptyList(), emptyList()))
    }

    @Test
    fun drawerShortcutsSortWithTheApps() {
        fun app(name: String, launches: Int = 0, rank: Int = Int.MAX_VALUE) = name to SortKey(name, 0L, launches, rank)
        // Arranged by hand: Cal, then Notes. A shortcut is never arranged, so it follows them with the folder.
        val apps = listOf(app("Cal", launches = 1, rank = 0), app("Notes", launches = 9, rank = 1))
        val shortcut = drawerShortcutSortKey("Maps", 5)
        fun order(sort: DrawerSort, place: FolderPlace = FolderPlace.WITH_APPS) =
            drawerListWithShortcuts(
                apps,
                listOf("Maps" to shortcut),
                listOf("Office" to SortKey("Office", 0, 0)),
                DrawerOrdering(sort, place),
                Locale.ENGLISH,
            )
        // By name, in its place between the apps; a folder shown first still comes before them all.
        assertEquals(listOf("Cal", "Maps", "Notes", "Office"), order(DrawerSort.AZ))
        assertEquals(listOf("Office", "Notes", "Maps", "Cal"), order(DrawerSort.ZA))
        assertEquals(listOf("Office", "Cal", "Maps", "Notes"), order(DrawerSort.AZ, FolderPlace.FIRST))
        // Its own launch count puts it where a used app would be: between the two apps.
        assertEquals(listOf("Notes", "Maps", "Cal", "Office"), order(DrawerSort.USED))
        // Arranged: the apps by hand first, then the shortcut A–Z with the folder.
        assertEquals(listOf("Cal", "Notes", "Maps", "Office"), order(DrawerSort.MANUAL))
    }

    @Test
    fun searchFindsADrawerShortcutByName() {
        val searchable = drawerSearchables(listOf("pkg/cls/0" to "Notes"), listOf(pwa to "Music", site to "Vulcan"))
        assertEquals(listOf("pkg/cls/0", drawerShortcutKey(pwa), drawerShortcutKey(site)), searchable.map { it.key })
        // Typed as it is written, or in lower case with a typo, the shortcut is found with the apps and ranks as they
        // do.
        assertEquals(listOf("Music"), hits(searchable, "music").map { it.label })
        assertEquals(listOf("Music"), hits(searchable, "musc").map { it.label })
        assertEquals(listOf("Notes"), hits(searchable, "notes").map { it.label })
        assertEquals(listOf("Vulcan"), hits(searchable, "vulc").map { it.label })
        assertTrue(hits(searchable, "zzz").isEmpty())
        // A shortcut is a drawer entry of its own, and an app's is still its app: both come from the same list.
        val music = searchable.first { it.key == drawerShortcutKey(pwa) }
        assertEquals(pwa, music.item)
        assertNull(searchable.first { it.key == "pkg/cls/0" }.item)
    }

    private fun hits(searchable: List<DrawerSearchable>, query: String) =
        searchOrderNormalized(searchable, { it.form }, searchForm(query))
}
