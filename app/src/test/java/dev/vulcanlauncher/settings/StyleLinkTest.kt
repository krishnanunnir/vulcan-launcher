package dev.vulcanlauncher.settings

import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.LOOKS
import dev.vulcanlauncher.model.valueLabel
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StyleLinkTest {
    private val prefix = "https://vulcanlauncher.dev/design/#s="

    private fun link(json: String) = prefix + Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray())

    @Test
    fun readsDesignerSettingsWithoutImportingPrivateOrInvalidValues() {
        val url =
            link(
                """{"accent":"#abcdef","labels":false,"cols":6,"shape":"invalid","lat":"12.34","g_swipeDown":"app:example/Main/0","g_swipeUp":"shortcut:example/id/0"}""",
            )
        assertEquals(mapOf("accent" to "#abcdef", "labels" to "off", "cols" to "6"), readStyleLink("  $url\n"))
        assertEquals(mapOf("labels" to "on"), readStyleLink(link("""{"labels":"on"}""")))
        assertEquals(mapOf("folderNames" to "bottom"), readStyleLink(link("""{"folderNames":"on"}""")))
        assertEquals(mapOf("folderNames" to "bottom"), readStyleLink(link("""{"folderNames":true}""")))
        assertEquals(emptyMap<String, String>(), readStyleLink(link("""{"dockColor":"#00FFFFFF"}""")))
    }

    @Test
    fun exportedLinkUsesDesignerFormatAndOmitsDefaultsAndAppTargets() {
        val url =
            styleLink({ choice ->
                when (choice.key) {
                    "accent" -> "#4287F5"
                    "g_swipeDown" -> "app:example/Main/0"
                    "g_swipeUp" -> "shortcut:example/id/0"
                    else -> choice.default
                }
            }) {
                null
            }
        val data = JSONObject(Base64.getUrlDecoder().decode(url.removePrefix(prefix)).decodeToString())
        assertEquals(setOf("accent"), data.keys().asSequence().toSet())
        assertEquals("#4287F5", data.getString("accent"))
        assertEquals(emptyMap<String, String>(), readStyleLink(styleLink({ it.default }) { null }))
        assertEquals(0, shareableStyleCount({ it.default }) { null })
        assertEquals(
            1,
            shareableStyleCount({ choice ->
                when (choice.key) {
                    "accent" -> "#4287F5"
                    "g_swipeDown" -> "app:example/Main/0"
                    else -> choice.default
                }
            }) {
                null
            },
        )
    }

    @Test
    fun seeThroughSearchColorIsShared() {
        val url = styleLink({ if (it.key == "searchColor") "#80212121" else it.default }) { null }
        assertEquals(mapOf("searchColor" to "#80212121"), readStyleLink(url))
    }

    @Test
    fun customIconShapeIsSharedAndNamedCustom() {
        val custom = "custom:s35,s35,s35,s35"
        val url = styleLink({ if (it.key == "shape") custom else it.default }) { null }
        assertEquals(mapOf("shape" to custom), readStyleLink(url))
        val shapeChoice = LOOKS.first { it.key == "shape" }
        assertEquals("Custom", shapeChoice.valueLabel(custom) { if (it == R.string.shape_custom) "Custom" else "?$it" })
    }

    @Test
    fun customDayAndNightColorsRoundTripThroughStyleLinks() {
        val custom = mapOf("c_accent" to "#2266EE", "cn_accent" to "#12AB34", "cn_surface" to "#0D1B2A")
        assertEquals(3, shareableStyleCount({ it.default }, custom::get))
        val url = styleLink({ if (it.key == "accent") "amoled" else it.default }, custom::get)
        assertEquals(
            mapOf("accent" to "amoled", "c_accent" to "#2266EE", "cn_accent" to "#12AB34", "cn_surface" to "#0D1B2A"),
            readStyleLink(url),
        )
        // Malformed custom color hex values, unknown keys, and alpha on opaque palette roles are ignored.
        assertEquals(
            mapOf("c_accent" to "#2266EE", "c_now" to "#80112233", "cn_now" to "#CC000000"),
            readStyleLink(
                link(
                    """{"c_accent":"#2266EE","cn_accent":"#ZZZ","c_unknown":"#112233","c_onSurface":"#00FFFFFF","c_surface":"#00000000","c_now":"#80112233","cn_now":"#CC000000"}""",
                ),
            ),
        )
    }

    @Test
    fun rejectsWrongSitesAndMalformedPayloads() {
        val valid = link("""{"labels":"off"}""")
        for (url in
            listOf(
                valid.replace(".dev/", ".dev.example/"),
                valid.replace("/design/", "/other/"),
                prefix + "?",
                link("[]"),
                link("{"),
                link("{}[]"),
                prefix + "a".repeat(8193),
            )) {
            assertNull(url.take(100), readStyleLink(url))
        }
    }
}
