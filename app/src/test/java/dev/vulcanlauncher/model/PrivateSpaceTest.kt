package dev.vulcanlauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #149: Private Space as a section at the bottom of the app drawer, instead of its own tab in the bar. */
class PrivateSpaceTest {
    @Test
    fun theSpaceSitsAtTheBottomOnlyWhenAskedFor() {
        val prefs = FakePrefs()
        assertFalse(prefs.privateAtBottom())
        prefs.edit().putBoolean(PRIVATE_AT_BOTTOM, true).commit()
        assertTrue(prefs.privateAtBottom())
    }

    @Test
    fun theFlagReadsAsABooleanWhateverABackupSays() {
        // getBoolean throws on text, and this one is read on every start.
        assertTrue(PRIVATE_AT_BOTTOM in DATA_FLAGS)
        assertEquals(
            listOf(true, false, true, null),
            listOf("true", "false", true, null).map { dataValue(PRIVATE_AT_BOTTOM, it) },
        )
        // What a restore left as text is put right on the next start; a real flag is left alone.
        assertEquals(mapOf(PRIVATE_AT_BOTTOM to true), dataTypeFixes(mapOf(PRIVATE_AT_BOTTOM to "true")))
        assertEquals(emptyMap<String, Any?>(), dataTypeFixes(mapOf(PRIVATE_AT_BOTTOM to true)))
    }

    @Test
    fun theTabLeavesTheBarForTheDrawerBottom() {
        // No space set up: no tab, whatever the setting says.
        assertFalse(privateTabInBar(hasPrivate = false, atBottom = true, allApps = true, current = ""))
        // Default: the space is a tab in the bar.
        assertTrue(privateTabInBar(hasPrivate = true, atBottom = false, allApps = true, current = ""))
        // At the bottom, under All apps: the bar has no chip for it.
        assertFalse(privateTabInBar(hasPrivate = true, atBottom = true, allApps = true, current = ""))
        // Opened from a gesture, that tab is the one on screen and keeps its chip, so it can be left again.
        assertTrue(privateTabInBar(hasPrivate = true, atBottom = true, allApps = true, current = PRIVATE_TAB))
        // All apps hidden: the section has nothing to sit under, so the tab stays.
        assertTrue(privateTabInBar(hasPrivate = true, atBottom = true, allApps = false, current = ""))
    }
}
