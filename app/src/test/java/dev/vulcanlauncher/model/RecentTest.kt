package dev.vulcanlauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The drawer's Recent tab (#166): what it lists, the launch record behind it, and how it survives a backup. */
class RecentTest {
    private val a = "com.a/.Main/0"
    private val b = "com.b/.Main/0"
    private val c = "com.c/.Main/0"
    private val shortcut = "shortcut:com.d/dyn/0"

    @Test
    fun recentTabAppsAreMostRecentlyOpenedFirst() {
        val recents = mapOf(a to 300L, b to 100L, c to 200L)
        val installed = setOf(a, b, c)
        // Recency is the order: no sort by name on top of it.
        assertEquals(listOf(a, c, b), recentTabApps(recents, installed, emptySet(), emptySet(), 16))
    }

    @Test
    fun recentTabAppsLeavesOutWhatTheDrawerCannotShow() {
        val recents = mapOf(a to 400L, b to 300L, c to 200L, "com.gone/.Main/0" to 500L, shortcut to 600L)
        val installed = setOf(a, b, c)
        assertEquals(listOf(a, c), recentTabApps(recents, installed, setOf(b), emptySet(), 16))
        // Private Space's apps stay in their own tab.
        assertEquals(listOf(a), recentTabApps(recents, installed, setOf(b), setOf(c), 16))
        // A shortcut's code is no drawer app, whatever its app: it sorts ahead but never shows.
        assertFalse(shortcut in recentTabApps(recents, installed, emptySet(), emptySet(), 16))
    }

    @Test
    fun recentTabAppsTakesTheCapAndNothingWhenNoneIsAllowed() {
        val recents = mapOf(a to 300L, b to 200L, c to 100L)
        val installed = setOf(a, b, c)
        assertEquals(listOf(a, b), recentTabApps(recents, installed, emptySet(), emptySet(), 2))
        assertEquals(emptyList<String>(), recentTabApps(recents, installed, emptySet(), emptySet(), 0))
        assertEquals(emptyList<String>(), recentTabApps(emptyMap(), installed, emptySet(), emptySet(), 16))
    }

    @Test
    fun theCapIsOneOfTheOfferedOnes() {
        assertEquals(RECENT_LIMIT_DEFAULT, recentLimit(null))
        assertEquals(listOf(8, 12, 16, 20, 24, 30), RECENT_LIMITS)
        for (n in RECENT_LIMITS) assertEquals(n, recentLimit(n))
        // A hand-edited cap snaps to the nearest one offered, and never to nothing.
        assertEquals(12, recentLimit(11))
        assertEquals(8, recentLimit(10))
        assertEquals(30, recentLimit(1000))
    }

    @Test
    fun recordingKeepsTheNewestFew() {
        val many = (1..150).associate { "com.p$it/.Main/0" to it.toLong() }
        val kept = recordRecent(many, "com.new/.Main/0", 9_999L)
        assertEquals(RECENT_KEEP, kept.size)
        assertEquals(9_999L, kept["com.new/.Main/0"])
        assertFalse("com.p1/.Main/0" in kept)
        // Opening an app again moves it to the front instead of adding a second entry.
        val twice = recordRecent(mapOf(a to 100L, b to 200L), a, 300L)
        assertEquals(mapOf(a to 300L, b to 200L), twice)
        assertEquals(2, twice.size)
        // A record that can't be read is none, rather than a crash on the drawer's open.
        assertEquals(emptyMap<String, Long>(), recentLaunches(null))
        assertEquals(emptyMap<String, Long>(), recentLaunches("<html>"))
        assertEquals(mapOf(a to 5L), recentLaunches("""{"$a":5,"bad":"x","neg":-1}"""))
        assertEquals(recentLaunches(recentLaunchesJson(mapOf(a to 5L, b to 7L))), mapOf(a to 5L, b to 7L))
    }

    @Test
    fun recordingSurvivesTheStoreAsJson() {
        val files = FakeFiles()
        editSaved(files::get, sync = true) { recordRecent(a, 1_000L) }
        editSaved(files::get, sync = true) { recordRecent(b, 2_000L) }
        editSaved(files::get, sync = true) { recordRecent(a, 3_000L) }
        // Written as JSON text in `usage` alongside launch counts (never touching `data`, #166).
        val stored = files["usage"].getString(RECENT_LAUNCHES, null)
        assertEquals(mapOf(a to 3_000L, b to 2_000L), recentLaunches(stored))
        assertNull(files["data"].getString(RECENT_LAUNCHES, null))
    }

    @Test
    fun theTabAndItsCapAreBackedUpAsTheirOwnTypes() {
        // A flag is a boolean whatever text a backup holds: getBoolean throws on text, and it is read on every start.
        assertEquals(true, dataValue(RECENT_TAB, "true"))
        assertEquals(false, dataValue(RECENT_TAB, "false"))
        assertEquals(true, dataValue(RECENT_TAB, true))
        // The cap is an int; one that isn't a number is dropped, and the default cap applies.
        assertEquals(24, dataValue(RECENT_TAB_LIMIT, "24"))
        assertEquals(24, dataValue(RECENT_TAB_LIMIT, 24))
        assertNull(dataValue(RECENT_TAB_LIMIT, "lots"))
        assertTrue(RECENT_TAB in DATA_FLAGS)
        assertTrue(RECENT_TAB_LIMIT in DATA_INTS)
        for (k in listOf(RECENT_TAB, RECENT_TAB_LIMIT, RECENT_LAUNCHES)) assertTrue(k, restoredKey("data", k))
        assertEquals(mapOf(RECENT_TAB to true), dataTypeFixes(mapOf(RECENT_TAB to "true")))
    }

    @Test
    fun launchesDoNotChurnTheAutomaticBackups() {
        // Opening apps only moves when each was last opened: that must not push an older distinct backup out.
        val day1 = """{"home":[],"data":{"recentLaunches":{"$a":1000}}}"""
        val day2 = """{"home":[],"data":{"recentLaunches":{"$a":2000}}}"""
        val other = """{"home":[{"page":0}],"data":{"recentLaunches":{"$a":1000}}}"""
        assertEquals(backupIdentity(day1), backupIdentity(day2))
        assertEquals(listOf(day2, other), rotatedBackups(day2, listOf(day1, other), 3))
    }
}
