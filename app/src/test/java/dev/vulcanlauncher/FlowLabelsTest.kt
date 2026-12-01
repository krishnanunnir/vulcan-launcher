package dev.vulcanlauncher

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Maestro flows (flows/) find Vulcan's views by their text. A label that changes in strings.xml without its flow
 * only failed on an emulator, weeks later ("Launcher settings", "Hidden apps"); here it fails the unit tests.
 */
class FlowLabelsTest {
    /** Other apps' names and other text that isn't Vulcan's to name: the emulators' apps, and Android's own. */
    private val outside =
        setOf(
            "Back", // the system navigation bar
            "Calendar",
            "Camera",
            "Chrome",
            "Clock",
            "Contacts",
            "Files",
            "Gmail",
            "Maps",
            "Messages",
            "Phone",
            "Photos",
            "YT Music",
            "YouTube",
        )

    /** Each string resource as a pattern, a format argument ("%1$s", "%d") a group: [filled] says what may fill it. */
    private fun resources(): List<Regex> {
        val xml = File("src/main/res/values/strings.xml").readText()
        return Regex("""<(?:string|item)\b[^>]*>(.*?)</(?:string|item)>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml)
            .map { m ->
                val text: String =
                    m.groupValues[1]
                        .replace("\\'", "'")
                        .replace("\\\"", "\"")
                        .replace("\\n", "\n")
                        .replace("&amp;", "&")
                        .replace("&lt;", "<")
                        .replace("&gt;", ">")
                text.split(Regex("""%(?:\d+\$)?[sd]"""))
            }
            .map { parts -> Regex(parts.joinToString("(.+)") { Regex.escape(it) }, RegexOption.DOT_MATCHES_ALL) }
            .toList()
    }

    /** The texts a flow looks for: tapOn, longPressOn, assert(Not)Visible and their text/above/below/element fields. */
    private val looked =
        Regex(
            """(?:\b(?:tapOn|longPressOn|assertVisible|assertNotVisible|text|above|below|element|leftOf|rightOf)\s*:\s*)"((?:[^"\\]|\\.)*)"""",
        )
    private val typed = Regex("""\binputText\s*:\s*"((?:[^"\\]|\\.)*)"""")

    /** Plain text only: a regex ("(?i)…", "a|b", "\\(") or a ${…} expression is the flow's own business. */
    private fun plain(s: String) = !Regex("""[\\|()\[\]*+?^$]|\$\{""").containsMatchIn(s)

    /**
     * A format argument filled with text the app could show there: a number, a name the flow typed, or another app's.
     * Any text would let "Show hidden apps" pass as "Show %s" after the real label was renamed.
     */
    private fun filled(args: List<String>, own: Set<String>) = args.all {
        it.toIntOrNull() != null || it in own || it in outside
    }

    @Test
    fun everyLabelAFlowLooksForIsOneTheAppHas() {
        val res = resources()
        val flows = File("../flows").walk().filter { it.extension == "yaml" }.toList()
        assertTrue("no flows found", flows.isNotEmpty())
        val stale = flows.flatMap { f ->
            val text = f.readLines().filterNot { it.trimStart().startsWith("#") }.joinToString("\n")
            val own = typed.findAll(text).map { it.groupValues[1] }.toSet() // names the flow gave things itself
            looked
                .findAll(text)
                .map { it.groupValues[1] }
                .filter { plain(it) && it !in outside && it !in own && it.toIntOrNull() == null }
                .filter { s -> res.none { r -> r.matchEntire(s)?.let { filled(it.groupValues.drop(1), own) } == true } }
                .map { "${f.name}: \"$it\"" }
                .toList()
        }
        assertEquals(emptyList<String>(), stale)
    }
}
