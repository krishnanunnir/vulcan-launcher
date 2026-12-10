package dev.vulcanlauncher.drawer

import org.junit.Assert.assertEquals
import org.junit.Test

/** Neighbouring tab selection for low-priority drawer icon warming (#202). */
class AdjacentTabsTest {
    @Test
    fun selectsNextThenPreviousRespectingInfiniteWrap() {
        val tabs = listOf("", "Favourites", "Games", "Work")
        assertEquals(listOf("Favourites"), adjacentTabs(tabs, "", infinite = false))
        assertEquals(listOf("Favourites", "Work"), adjacentTabs(tabs, "", infinite = true))
        assertEquals(listOf("Games", ""), adjacentTabs(tabs, "Favourites", infinite = false))
        assertEquals(listOf("Games"), adjacentTabs(tabs, "Work", infinite = false))
        assertEquals(listOf("", "Games"), adjacentTabs(tabs, "Work", infinite = true))
    }

    @Test
    fun handlesTwoSingleAndUnknownTabsWithoutDuplicates() {
        assertEquals(listOf("Favourites"), adjacentTabs(listOf("", "Favourites"), "", infinite = true))
        assertEquals(emptyList<String>(), adjacentTabs(listOf(""), "", infinite = true))
        assertEquals(emptyList<String>(), adjacentTabs(listOf("", "Favourites"), "Missing", infinite = true))
    }
}
