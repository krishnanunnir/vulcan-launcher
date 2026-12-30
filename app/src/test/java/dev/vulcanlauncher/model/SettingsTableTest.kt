package dev.vulcanlauncher.model

import dev.vulcanlauncher.R
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The UI sweep's table (tools/ui-test/settings.json), made from LOOKS itself with the English names, so it can't drift
 * from the source the way a parser of it did. It checks on every run; VULCAN_WRITE_SETTINGS=1 (gen_settings.py) writes.
 */
class SettingsTableTest {
    private val english: Map<Int, String> by lazy {
        val xml = File("src/main/res/values/strings.xml").readText()
        val text =
            Regex("""<string name="(\w+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(xml).associate {
                it.groupValues[1] to it.groupValues[2].replace("\\'", "'").replace("&amp;", "&")
            }
        R.string::class.java.fields.filter { it.name in text }.associate { it.getInt(null) to text.getValue(it.name) }
    }

    private fun table(): JSONArray =
        JSONArray(
            LOOKS.map { c ->
                val names = c.values.indices.map { i -> c.name(i, english::getValue) }
                JSONObject()
                    .put("group", c.group)
                    .put("key", c.key)
                    .put("title", english.getValue(c.title))
                    .put("default", c.default)
                    .put("values", JSONArray(c.values))
                    .put("names", JSONArray(names))
                    .put("action", c.action)
            },
        )

    @Test
    fun everySettingHasItsNames() {
        val t = table()
        assertEquals(LOOKS.size, t.length())
        for (i in 0 until t.length()) {
            val e = t.getJSONObject(i)
            if (!e.getBoolean("action"))
                assertEquals(e.getString("key"), e.getJSONArray("values").length(), e.getJSONArray("names").length())
        }
        if (System.getenv("VULCAN_WRITE_SETTINGS") == "1") {
            val out = File("../tools/ui-test/settings.json")
            out.writeText(t.toString(1) + "\n")
            assertTrue(out.length() > 0)
        }
    }

    @Test
    fun everyConsolidatedAndLinkSectionTokenIsWired() {
        val settingsUi = File("src/main/java/dev/vulcanlauncher/SettingsUi.kt").readText()
        val nowSheets = File("src/main/java/dev/vulcanlauncher/settings/SearchNowSheets.kt").readText()
        val missing =
            SECTIONS.entries
                .flatMap { (group, sections) ->
                    sections.flatMap { it.second }.map { token -> group to token }
                }
                .filter { (_, token) -> '+' in token || token.startsWith("@") }
                .filterNot { (group, token) ->
                    val literal = "\"$token\""
                    literal in settingsUi || (group == NOW && literal in nowSheets)
                }
        assertEquals("SECTIONS tokens missing from SettingsUi.kt", emptyList<Pair<String, String>>(), missing)
    }
}
