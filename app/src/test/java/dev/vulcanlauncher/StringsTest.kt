package dev.vulcanlauncher

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test

/** Translations (res/values-xx/strings.xml) must match the English strings: same names, same format arguments. */
class StringsTest {
    /** Strings and plurals by name, along with each item's text and whether English marks it untranslatable. */
    private data class Entry(val items: List<String>, val translatable: Boolean)

    private fun entries(f: File): Map<String, Entry> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
        val out = LinkedHashMap<String, Entry>()
        val strings = doc.getElementsByTagName("string")
        for (i in 0 until strings.length) {
            val n = strings.item(i)
            val name = n.attributes.getNamedItem("name").nodeValue
            val tr = n.attributes.getNamedItem("translatable")?.nodeValue != "false"
            out[name] = Entry(listOf(n.textContent), tr)
        }
        val plurals = doc.getElementsByTagName("plurals")
        for (i in 0 until plurals.length) {
            val n = plurals.item(i)
            val name = n.attributes.getNamedItem("name").nodeValue
            val tr = n.attributes.getNamedItem("translatable")?.nodeValue != "false"
            val items = mutableListOf<String>()
            val kids = n.childNodes
            for (j in 0 until kids.length) {
                val c = kids.item(j)
                if (c.nodeName == "item") items += c.textContent
            }
            out[name] = Entry(items, tr)
        }
        return out
    }

    /** Format arguments in sorted order, keeping duplicates so missing or extra placeholders fail. */
    private fun args(s: String) =
        Regex("%(\\d+\\$)?[sd]|%(\\d+\\$)?\\.?\\d*[fFgG]").findAll(s).map { it.value }.sorted().toList()

    @Test
    fun translationsMatchEnglish() {
        val res = File("src/main/res")
        val english = entries(File(res, "values/strings.xml"))
        assertTrue(english.size > 300)
        for (dir in res.listFiles { f -> f.name.startsWith("values-") }.orEmpty()) {
            val f = File(dir, "strings.xml").takeIf { it.exists() } ?: continue
            for ((name, entry) in entries(f)) {
                val en = english[name]
                assertTrue("${dir.name}: $name isn't in values/strings.xml", en != null)
                assertTrue("${dir.name}: $name is marked translatable=\"false\" in English", en!!.translatable)
                val expected = args(en.items.last())
                for (item in entry.items) {
                    val got = args(item)
                    // Plurals may omit %d in a "one" quantity ("1 app" vs "One app"), so allow empty args only on a
                    // plural item if English's "one" also omits them; otherwise exact match.
                    val ok = got == expected || (entry.items.size > 1 && en.items.any { args(it) == got })
                    assertTrue("${dir.name}: $name has other format arguments than English ($got vs $expected)", ok)
                }
            }
        }
    }
}
