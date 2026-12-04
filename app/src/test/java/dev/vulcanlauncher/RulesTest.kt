package dev.vulcanlauncher

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The project's hard rules, read from the files that would break them. Each was a sentence in CLAUDE.md. */
class RulesTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()
    private val sources = File("src/main/java").walk().filter { it.extension == "kt" }.toList()
    private val permissions =
        Regex("""<uses-permission[^>]*android:name="([^"]+)"""").findAll(manifest).map { it.groupValues[1] }.toList()

    /** Vulcan's reason to exist: nothing that could reach a network. */
    @Test
    fun nothingCanReachTheNetwork() {
        val network = permissions.filter { Regex("INTERNET|NETWORK|WIFI|BLUETOOTH|NFC").containsMatchIn(it) }
        assertEquals("network permissions", emptyList<String>(), network)
        val allowed = setOf("java.net.URI", "java.net.URLEncoder", "java.net.URLDecoder")
        val imports = sources.flatMap { f ->
            f.readLines()
                .filter { Regex("""^import (java\.net|javax\.net|android\.net\.http)\b""").containsMatchIn(it) }
                .filterNot { it.removePrefix("import ").trim() in allowed }
                .map { "${f.name}: $it" }
        }
        assertEquals("networking imports", emptyList<String>(), imports)
    }

    /** Every permission is justified to the user in docs/PERMISSIONS.md's table before it ships. */
    @Test
    fun everyPermissionIsInThePermissionsTable() {
        val table = File("../docs/PERMISSIONS.md").readLines().filter { it.startsWith("|") }.joinToString("\n")
        val missing = permissions.map { it.substringAfterLast('.') }.filterNot { "`$it`" in table }
        assertEquals("permissions missing from the table in docs/PERMISSIONS.md", emptyList<String>(), missing)
    }

    /** Platform API only at runtime. A runtime dependency needs the owner's yes; then list it here. */
    @Test
    fun noRuntimeDependencies() {
        val block = File("build.gradle.kts").readText().substringAfter("\ndependencies {").substringBefore("\n}")
        val runtime =
            block
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("//") }
                .filterNot {
                    it.startsWith("testImplementation(") || it.startsWith("androidTestImplementation(")
                }
        assertEquals("runtime dependencies", emptyList<String>(), runtime)
    }

    /** Views are built in Kotlin. */
    @Test
    fun noXmlLayouts() {
        val layouts = File("src/main/res").listFiles()!!.filter { it.name.startsWith("layout") }
        assertEquals("layout resource folders", emptyList<File>(), layouts)
    }

    /**
     * Android remembers the default home, the accessibility grant and the notification-listener grant by class name:
     * moving or renaming one of these loses it for every user who updates.
     */
    @Test
    fun theManifestsClassesStayWhereTheyAre() {
        val named = Regex("""android:name="(\.[\w.]+)"""").findAll(manifest).map { it.groupValues[1] }.toSet()
        val pinned =
            listOf("MainActivity", "SettingsActivity", "IconGridActivity", "PinActivity", "PersonaCardProvider") +
                listOf("BadgeService", "ActionService")
        for (name in pinned) assertTrue("$name left the manifest's root package", ".$name" in named)
        assertFalse("a manifest class outside the root package", named.any { it.count { c -> c == '.' } > 1 })
    }

    /**
     * Work deferred against home's views goes through `later`, `afterLayout` or a `lifetime.token()` check, so a
     * rebuild drops it (#70, #111, #117). The numbers are the bare posts each file had when this was written: go down,
     * not up. A new file starts at none.
     */
    @Test
    fun homeDefersWorkThroughItsLifetime() {
        val known =
            mapOf("MainActivity.kt" to 6, "Drawer.kt" to 2, "Now.kt" to 2, "Welcome.kt" to 5, "WidgetFlow.kt" to 2)
        val bare = Regex("""\bpost(Delayed|OnAnimation)?\s*[({]""")
        val home = sources.filter { it.name == "MainActivity.kt" || it.parentFile.name in setOf("home", "drawer") }
        for (f in home) {
            val n =
                f.readLines()
                    .filterNot { it.trim().startsWith("//") || it.trim().startsWith("*") }
                    .count(bare::containsMatchIn)
            assertTrue(
                "${f.name}: $n bare post calls; use later {}, afterLayout {} or a lifetime.token() check",
                n <= (known[f.name] ?: 0),
            )
        }
    }
}
