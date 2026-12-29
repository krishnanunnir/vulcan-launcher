package dev.vulcanlauncher.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whether the dock shows (HomeChrome.kt): one rule, and every raw read of the setting is one that means the setting.
 */
class DockShownTest {
    @Test
    fun toggleFlipsTheSetting() {
        assertTrue(dockShown(enabled = true, toggled = false))
        assertFalse(dockShown(enabled = true, toggled = true))
        assertTrue(dockShown(enabled = false, toggled = true))
        assertFalse(dockShown(enabled = false, toggled = false))
    }

    /**
     * Every raw `looks.dockOn` read in the app, each labelled: "setting" (what the user turned on: the layout's space,
     * a settings row) or "showing" (the definition of [HomeChrome.dockShown]). Code that means the dock is showing now
     * reads `chrome.dockShown`; #302 was a Home press that read the setting there, so a dock shown by Toggle dock never
     * went back to its default page. A new read must be added here with its label.
     */
    private val reads =
        listOf(
            Triple(
                "MainActivity.kt",
                "visibility = if (looks.dockOn)",
                "setting: built for it, reconcile() then shows",
            ),
            Triple("HomeLayout.kt", "looks.on(\"dockOverlay\") && looks.dockOn", "setting: the pages' space"),
            Triple("HomeLayout.kt", "looks.on(\"swipeIndicator\") && looks.dockOn", "setting: the dock's arrow"),
            Triple("MainActivity.kt", "looks.on(\"dockBehindNav\") && looks.dockOn", "setting: the dock's space"),
            Triple("SettingsUi.kt", "&& !looks.dockOn", "setting: a settings row"),
            Triple("HomeSheets.kt", "looks.dockOn,", "setting: the grid preview"),
            Triple("HomeSheets.kt", "!looks.dockOn -> R.string.dock_off_unused", "setting: a settings row"),
            Triple("HomeSheets.kt", "onePage && looks.dockOn", "setting: a settings row"),
            Triple("HomeSheets.kt", "enabled = looks.dockOn,", "setting: a settings row"),
            Triple("HomeSheets.kt", "val enabled = looks.dockOn", "setting: a settings row"),
            Triple("HomeSheets.kt", "val enabled = looks.dockOn", "setting: a settings row"),
            Triple("HomeChrome.kt", "dockShown(a.looks.dockOn, dockToggled)", "showing: the definition"),
            Triple("HomeChrome.kt", "dockToggled = a.looks.dockOn", "setting: the toggle that hides it"),
            Triple("HomeChrome.kt", "dockEnabled = a.looks.dockOn,", "setting: reconcile's input"),
        )

    @Test
    fun everyRawReadIsLabelled() {
        val found =
            java.io
                .File("src/main/java")
                .walk()
                .filter { it.extension == "kt" && it.name != "Looks.kt" }
                .flatMap { f ->
                    f.readLines()
                        .filter {
                            Regex("""looks\.dockOn\b|looks\.on\("dock"\)""").containsMatchIn(it) &&
                                !it.trimStart().startsWith("*")
                        }
                        .map { f.name to it.trim() }
                }
                .toMutableList()
        for ((file, snippet, label) in reads) {
            val hit = found.indexOfFirst { (f, line) -> f == file && snippet in line }
            assertTrue("$file: no read \"$snippet\" ($label) any more; drop it here", hit >= 0)
            found.removeAt(hit)
        }
        assertEquals("unlabelled looks.dockOn reads: setting, or chrome.dockShown?", emptyList<Any>(), found)
    }
}
