package dev.vulcanlauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHabitsTest {
    @Test
    fun jsonRoundTripAndMalformedEntries() {
        val raw =
            habitsToJson(
                listOf(
                    SearchHabit("m", "com.maps/cls/0", 3, 2000L),
                    SearchHabit("ca", "com.calc/cls/0", 1, 1000L),
                ),
            )
        val parsed = habitsFromJson(raw)
        assertEquals(2, parsed.size)
        assertEquals("com.maps/cls/0", parsed[0].targetKey)
        assertEquals(3, parsed[0].count)
        assertEquals(emptyList<SearchHabit>(), habitsFromJson(null))
        assertEquals(emptyList<SearchHabit>(), habitsFromJson("not-json"))
        // Blank query, blank key, and non-positive count are dropped safely.
        val dirty = """[{"q":"","k":"a","c":2,"t":10},{"q":"m","k":"","c":2,"t":10},{"q":"m","k":"a","c":0,"t":10}]"""
        assertEquals(emptyList<SearchHabit>(), habitsFromJson(dirty))
    }

    @Test
    fun recordHabitNormalizesIncrementsAndEvictsLru() {
        var habits = emptyList<SearchHabit>()
        habits = recordHabit(habits, "  M  ", "com.maps/cls/0", nowMs = 100L, limit = 2)
        habits = recordHabit(habits, "m", "com.maps/cls/0", nowMs = 200L, limit = 2)
        assertEquals(1, habits.size)
        assertEquals(2, habits[0].count)
        assertEquals(200L, habits[0].lastUsedMs)

        habits = recordHabit(habits, "c", "com.cam/cls/0", nowMs = 300L, limit = 2)
        habits = recordHabit(habits, "s", "com.set/cls/0", nowMs = 400L, limit = 2)
        assertEquals(listOf("com.set/cls/0", "com.cam/cls/0"), habits.map { it.targetKey })
        // Updating an existing entry at capacity keeps it without dropping the other newest item.
        habits = recordHabit(habits, "c", "com.cam/cls/0", nowMs = 500L, limit = 2)
        assertEquals(listOf("com.cam/cls/0", "com.set/cls/0"), habits.map { it.targetKey })
        assertEquals(2, habits[0].count)
    }

    @Test
    fun indexHabitsBuildsConstantTimeLookupAndFiltersMinCount() {
        val habits =
            listOf(
                SearchHabit("m", "com.maps/cls/0", 2, 200L),
                SearchHabit("m", "com.mail/cls/0", 1, 300L),
                SearchHabit("c", "com.cam/cls/0", 5, 400L),
            )
        val index = indexHabitsByQuery(habits)
        assertEquals(mapOf("com.maps/cls/0" to 2), index["m"])
        assertEquals(mapOf("com.cam/cls/0" to 5), index["c"])
        assertEquals(null, index["missing"])
        assertEquals(emptyMap<String, Map<String, Int>>(), indexHabitsByQuery(emptyList()))
    }

    @Test
    fun habitCountsEnforceMinimumPicks() {
        val habits =
            listOf(
                SearchHabit("m", "com.maps/cls/0", 2, 200L),
                SearchHabit("m", "com.mail/cls/0", 1, 300L),
                SearchHabit("c", "com.cam/cls/0", 5, 400L),
            )
        assertEquals(mapOf("com.maps/cls/0" to 2), habitCountsForQuery(habits, "m"))
        assertEquals(mapOf("com.maps/cls/0" to 2, "com.mail/cls/0" to 1), habitCountsForQuery(habits, "m", minCount = 1))
        assertEquals(emptyMap<String, Int>(), habitCountsForQuery(habits, ""))
    }

    @Test
    fun frecencyDecaysWithFourteenDayHalfLifeAndFloorsUnknownAge() {
        val dayMs = 86_400_000L
        val now = 30L * dayMs
        assertEquals(0.0, frecencyScore(0, now, now), 1e-6)
        assertEquals(10.0, frecencyScore(10, now, now), 1e-6)
        assertEquals(5.0, frecencyScore(10, now - 14L * dayMs, now), 1e-6)
        assertEquals(2.5, frecencyScore(10, now - 28L * dayMs, now), 1e-6)
        // Unknown timestamp (outside top-100 recentLaunches) and future timestamp use the 0.25 floor.
        assertEquals(2.5, frecencyScore(10, 0L, now), 1e-6)
        assertEquals(2.5, frecencyScore(10, now + dayMs, now), 1e-6)
    }

    @Test
    fun autoLaunchExactRequiresAllSafetyGuards() {
        val ok =
            AutoLaunchCheck(
                enabled = true,
                typedForward = true,
                pinned = false,
                hasEngine = false,
                inAppScope = true,
                normalizedQuery = "gmail",
                matchCount = 1,
            )
        assertTrue(shouldAutoLaunchExact(ok, exactMatch = true, hasCompetingHit = false))
        assertFalse(shouldAutoLaunchExact(ok.copy(enabled = false), exactMatch = true, hasCompetingHit = false))
        assertFalse(shouldAutoLaunchExact(ok.copy(typedForward = false), exactMatch = true, hasCompetingHit = false))
        assertFalse(shouldAutoLaunchExact(ok.copy(pinned = true), exactMatch = true, hasCompetingHit = false))
        assertFalse(shouldAutoLaunchExact(ok.copy(hasEngine = true), exactMatch = true, hasCompetingHit = false))
        assertFalse(shouldAutoLaunchExact(ok.copy(inAppScope = false), exactMatch = true, hasCompetingHit = false))
        assertFalse(shouldAutoLaunchExact(ok.copy(normalizedQuery = "g"), exactMatch = true, hasCompetingHit = false))
        assertFalse(shouldAutoLaunchExact(ok.copy(matchCount = 2), exactMatch = true, hasCompetingHit = false))
        assertFalse(shouldAutoLaunchExact(ok, exactMatch = false, hasCompetingHit = false))
        assertFalse(shouldAutoLaunchExact(ok, exactMatch = true, hasCompetingHit = true))
    }
}
