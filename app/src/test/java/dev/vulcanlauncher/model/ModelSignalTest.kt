package dev.vulcanlauncher.model

import dev.vulcanlauncher.home.nowStillFresh
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The model's one change signal, [AppRepo.version] (docs/ARCHITECTURE.md, Caches): every event that changes an input
 * moves it on, and a cache stamped with it drops what it holds. AppRepo needs a device, so each event's handler is
 * checked in its source, as LooksTest checks settings.
 */
class ModelSignalTest {
    private val src = File("src/main/java/dev/vulcanlauncher")

    /** The body of the first `name` declaration in [file]: from its first `{` to the matching `}`. */
    private fun body(file: String, name: String): String {
        val text = File(src, file).readText()
        val at = Regex("""\b(fun|val|var)\s+$name\b""").find(text)?.range?.first ?: error("$name not in $file")
        val open = text.indexOf('{', at)
        var depth = 0
        for (i in open until text.length) {
            if (text[i] == '{') depth++
            if (text[i] == '}' && --depth == 0) return text.substring(at, i + 1)
        }
        error("$name in $file doesn't close")
    }

    @Test
    fun everyModelEventMovesTheSignal() {
        // loadApps is how packages, profiles (Private Space locked or unlocked), custom edits and dated icons reload.
        assertTrue(body("model/AppRepo.kt", "loadApps").contains("changed()"))
        assertTrue("icon style", body("model/AppRepo.kt", "restyle").contains("changed()"))
        assertTrue("night", body("model/AppRepo.kt", "night").contains("changed()"))
        // Hidden apps and custom names or icons, however they're written (including API 30+ clear() notices).
        assertTrue(body("model/AppRepo.kt", "storeListener").contains("key == null || key in MODEL_KEYS) changed()"))
        assertTrue("hidden" in MODEL_KEYS && "custom" in MODEL_KEYS)
        // Home's receivers: the date, with or without dated icons; profiles and packages through loadApps.
        assertTrue("date", body("MainActivity.kt", "dateReceiver").substringBefore("return").contains("repo.changed()"))
        assertTrue("profile", body("MainActivity.kt", "profileReceiver").contains("repo.loadApps("))
        assertTrue("packages", body("MainActivity.kt", "appsCallback").contains("repo.loadApps("))
    }

    @Test
    fun cachesThatShowTheModelCheckTheSignal() {
        assertTrue("Now page built ahead", body("home/Now.kt", "take").contains("a.repo.version"))
        val drawerInputs = body("drawer/Drawer.kt", "baseInputs")
        assertTrue("drawer lists model version", drawerInputs.contains("a.repo.version"))
        assertTrue("drawer lists data revision", drawerInputs.contains("Store.dataRevision.get()"))
        assertTrue("drawer lists looks revision", drawerInputs.contains("Store.looksRevision.get()"))
    }

    @Test
    fun aNowPageBuiltAheadIsDroppedOnAnyModelChange() {
        assertTrue(nowStillFresh(builtAt = 1_000, builtVersion = 7, now = 61_000, version = 7))
        // A package, a profile lock, a hidden app, a rename or midnight since it was built (#300).
        assertFalse(nowStillFresh(builtAt = 1_000, builtVersion = 7, now = 1_001, version = 8))
        // Its calendar and media drift with time.
        assertFalse(nowStillFresh(builtAt = 1_000, builtVersion = 7, now = 1_000 + 5 * 60_000, version = 7))
    }
}
