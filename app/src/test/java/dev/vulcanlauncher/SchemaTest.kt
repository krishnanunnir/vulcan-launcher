package dev.vulcanlauncher

import dev.vulcanlauncher.model.DRAWER
import dev.vulcanlauncher.model.DRAWER_FOLDERS
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.LOOKS
import dev.vulcanlauncher.model.PAGE_CHOICES
import dev.vulcanlauncher.model.TABS_GROUP
import dev.vulcanlauncher.model.toJson
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * docs/schema/vulcan-backup-2.json is what the Designer and an AI assistant read: every setting, its default, its
 * values, where it sits, and the actions it takes. It is kept by hand, so this holds it to [LOOKS] and [SECTIONS].
 */
class SchemaTest {
    private val root = JSONObject(schemaFile().readText())
    private val settings = root.getJSONObject("properties").getJSONObject("settings").getJSONObject("properties")

    private fun schemaFile(): File =
        listOf("../docs/schema/vulcan-backup-2.json", "docs/schema/vulcan-backup-2.json").map(::File).firstOrNull {
            it.exists()
        } ?: error("docs/schema/vulcan-backup-2.json not found")

    @Test
    fun everySettingIsListedWithItsDefaultValuesAndGroup() {
        // The page settings too: a backup still lists them in settings for older builds (Store.readableBackup).
        assertEquals((LOOKS + PAGE_CHOICES).map { it.key }.toSet(), settings.keys().asSequence().toSet())
        for (c in LOOKS + PAGE_CHOICES) {
            val p = settings.getJSONObject(c.key)
            assertEquals("${c.key} default", c.default, p.getString("default"))
            assertEquals("${c.key} group", c.group, p.getString("description").substringBefore('.'))
            if (!c.action) assertEquals("${c.key} values", c.values.toSet(), values(p).toSet())
        }
    }

    /** The schema's item is the backup's item: a field added to [Item] (or dropped) must be added to the schema too. */
    @Test
    fun itemPropertiesMatchTheItem() {
        val props = root.getJSONObject("\$defs").getJSONObject("item").getJSONObject("properties")
        assertEquals(Item(0, 0, 0).toJson().keys().asSequence().toSet(), props.keys().asSequence().toSet())
    }

    /**
     * A gesture, the home button and an icon swipe can open a page, an app, a shortcut, a website or a custom intent.
     */
    @Test
    fun everyActionSettingTakesPageAppAndShortcutCodes() {
        for (c in LOOKS.filter { it.action }) {
            val anyOf = settings.getJSONObject(c.key).getJSONArray("anyOf")
            val patterns =
                (0 until anyOf.length()).mapNotNull { anyOf.getJSONObject(it).optString("pattern").ifEmpty { null } }
            assertEquals(
                c.key,
                setOf(
                    "^page:[0-8]$",
                    "^app:[^/]+/[^/]+/\\d+$",
                    "^shortcut:[^/]+/.+/\\d+$",
                    "^url:https?://\\S+$",
                    "^uri:\\S+$",
                ),
                patterns.toSet(),
            )
        }
    }

    /**
     * The Designer shows the Drawer tabs and Drawer folders pages inside App drawer, the page that links to them, so
     * those two groups have no tab of their own there.
     */
    @Test
    fun sectionsMatchTheAppsGroups() {
        val listed = mutableMapOf<String, MutableSet<String>>()
        val groups = root.getJSONArray("x-sections")
        for (i in 0 until groups.length()) {
            val group = groups.getJSONObject(i)
            val keys = listed.getOrPut(group.getString("group")) { mutableSetOf() }
            val sections = group.getJSONArray("sections")
            for (j in 0 until sections.length()) {
                val rows = sections.getJSONObject(j).getJSONArray("keys")
                for (k in 0 until rows.length()) assertTrue(
                    "${rows.getString(k)} listed twice",
                    keys.add(rows.getString(k)),
                )
            }
        }
        // A group with no SECTIONS entry shows its settings as one untitled panel, so LOOKS has every key.
        val keysOf =
            (LOOKS + PAGE_CHOICES).groupBy { it.group }.mapValues { (_, choices) -> choices.map { it.key }.toSet() }
        val absorbed = mapOf(DRAWER to listOf(TABS_GROUP, DRAWER_FOLDERS))
        val shown = keysOf.keys - absorbed.values.flatten().toSet()
        for (group in shown) {
            val keys = keysOf.getValue(group) + absorbed[group].orEmpty().flatMap { keysOf.getValue(it) }
            assertEquals(group, keys, listed[group])
        }
        assertEquals(shown, listed.keys)
    }

    private fun values(p: JSONObject): List<String> {
        val array = p.optJSONArray("enum") ?: p.getJSONArray("anyOf").getJSONObject(0).getJSONArray("enum")
        return (0 until array.length()).map(array::getString)
    }
}
