package dev.vulcanlauncher.ui

import dev.vulcanlauncher.settings.hex
import dev.vulcanlauncher.settings.hexArgb
import dev.vulcanlauncher.settings.parseHexColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    private fun lum(c: Int) = luminance(c)

    /** WCAG contrast ratio; M3 pairs text roles with their containers at 4.5:1 or more. */
    private fun contrast(a: Int, b: Int) = (maxOf(lum(a), lum(b)) + 0.05) / (minOf(lum(a), lum(b)) + 0.05)

    @Test
    fun widgetColoursFollowTheSeed() {
        val ramps = seedWidgetTones(0xFF2F5E46.toInt())
        assertEquals(5, ramps.size)
        ramps.forEach {
            assertEquals(13, it.size)
            assertEquals(0xFFFFFFFF.toInt(), it.first()) // shade 0 is tone 100
            assertEquals(0xFF000000.toInt(), it.last())
        }
        // Shade 500 is tone 50, and the accent keeps the seed's green.
        val mid = ramps[0][7]
        assertEquals(0.184, lum(mid), 0.01)
        assertTrue((mid shr 8 and 255) > (mid shr 16 and 255) && (mid shr 8 and 255) > (mid and 255))
    }

    @Test
    fun tones() {
        val blue = 0xFF1E88E5.toInt()
        assertEquals(0xFF000000.toInt(), tone(blue, 0, 1f, 1f))
        assertEquals(0xFFFFFFFF.toInt(), tone(blue, 100, 1f, 1f))
        assertEquals(
            119.0,
            (tone(0xFFFF0000.toInt(), 50, 0f, 1f) and 255).toDouble(),
            1.0,
        ) // no saturation: grey at L* 50 (#777777)
        val red = tone(0xFFFF0000.toInt(), 50, 1f, 1f) // hue kept: red dominates
        assertTrue((red shr 16 and 255) > 3 * (red shr 8 and 255))
        assertEquals(0xFF804020.toInt(), blend(0xFF000000.toInt(), 0xFFFF8040.toInt(), 0.5f) or 0xFF000000.toInt())
    }

    @Test
    fun schemeContrast() {
        for (seed in
            listOf(
                0xFF1E88E5.toInt(),
                0xFFFDD835.toInt(),
                0xFF6750A4.toInt(),
                0xFF9E9E9E.toInt(),
                0xFF43A047.toInt(),
                0xFFE53935.toInt(),
                0xFF000000.toInt(),
            )) for (dark in listOf(false, true)) {
            check(seedPalette(seed, dark), "seed ${Integer.toHexString(seed)} dark=$dark", dark)
        }
        for (dark in listOf(false, true)) {
            val p = appliancePalette(dark)
            check(p, "appliance dark=$dark", dark)
            // The signal as a glyph or dot on the housing and in a well: 3:1, the WCAG minimum for graphics.
            for (bg in listOf(p.surface, p.well)) assertTrue(
                "appliance signalInk dark=$dark",
                contrast(p.signalInk, bg) >= 3.0,
            )
        }
        for (seed in listOf(0xFF1E88E5.toInt(), 0xFFFDD835.toInt())) for (dark in listOf(false, true)) {
            val p = amoledPalette(seedPalette(seed, dark))
            check(p, "amoled ${Integer.toHexString(seed)}", true)
            assertEquals(0xFF000000.toInt(), p.surface) // always black, whatever the night setting
            assertTrue("amoled well distinct from black surface", lum(p.well) > lum(p.surface))
            assertTrue("amoled well recessed below container", lum(p.well) < lum(p.surfaceContainer))
        }
    }

    @Test
    fun customColors() {
        // Every preset reads well before the user changes anything.
        for (dark in listOf(false, true)) for (p in
            listOf(
                appliancePalette(dark),
                seedPalette(0xFF1E88E5.toInt(), dark),
                amoledPalette(seedPalette(0xFF1E88E5.toInt(), dark)),
            )) assertEquals("preset dark=$dark", null, p.lowContrast())
        val navy = 0xFF0A1A3A.toInt()
        val p = amoledPalette(appliancePalette(false, mapOf("surface" to navy, "accent" to 0xFFFF00FF.toInt())))
        assertEquals(navy, p.surface) // overrides survive AMOLED
        assertEquals(0xFFFF00FF.toInt(), p.signal)
        assertTrue(lum(p.surfaceHigh) > lum(p.surface)) // containers step toward the text
        // White background under the dark scheme's light text: caught.
        assertTrue(seedPalette(0xFF1E88E5.toInt(), true, mapOf("surface" to 0xFFFFFFFF.toInt())).lowContrast() != null)
        // A dark accent on a dark background: the accent's 3:1 is what fails.
        assertEquals(
            3.0,
            seedPalette(0xFF1E88E5.toInt(), true, mapOf("accent" to 0xFF1C1DE8.toInt())).lowContrast()?.second,
        )
        // A custom accent on M3 gets readable text on it.
        assertTrue(
            seedPalette(0xFF1E88E5.toInt(), false, mapOf("accent" to 0xFFFDD835.toInt())).let {
                contrast(it.onPrimary, it.primary) >= 4.5
            },
        )
    }

    /**
     * The Appliance dialogs' checked colour (res/values/themes.xml) is the switch-on green: a copy that must stay
     * equal.
     */
    @Test
    fun applianceDialogAccentMatchesPalette() {
        val xml = java.io.File("src/main/res/values/themes.xml").readText()
        fun accent(style: String) =
            Regex("""name="$style"[^>]*>\s*<item name="android:colorAccent">#(\w{6})<""").find(xml)!!.groupValues[1]
        assertEquals(hex(appliancePalette(false).on), "#" + accent("VulcanDialogAppliance"))
        assertEquals(hex(appliancePalette(true).on), "#" + accent("VulcanDialogApplianceDark"))
    }

    @Test
    fun hexArgbAndParseHexColorHandleAlphaCleanly() {
        assertEquals("#FF1E88E5", hexArgb(0xFF1E88E5.toInt(), allowAlpha = true))
        assertEquals("#801E88E5", hexArgb(0x801E88E5.toInt(), allowAlpha = true))
        assertEquals("#1E88E5", hexArgb(0x801E88E5.toInt(), allowAlpha = false))
        assertEquals(0x801E88E5.toInt(), parseHexColor("#801e88e5", allowAlpha = true))
        assertEquals(0xFF1E88E5.toInt(), parseHexColor("1e88e5", allowAlpha = true))
        assertEquals(0xFF1E88E5.toInt(), parseHexColor("#801e88e5", allowAlpha = false))
        assertEquals(null, parseHexColor("#12345", allowAlpha = true))
    }

    private fun check(p: Palette, name: String, dark: Boolean) {
        for ((role, pair) in
            mapOf(
                "surface" to (p.onSurface to p.surfaceHigh),
                "variant" to (p.onSurfaceVariant to p.surfaceHigh),
                "primary" to (p.onPrimary to p.primary),
                "primaryContainer" to (p.onPrimaryContainer to p.primaryContainer),
                "secondaryContainer" to (p.onSecondaryContainer to p.secondaryContainer),
                "inverse" to (p.inverseOnSurface to p.inverseSurface),
                "error" to (p.onError to p.error),
            )) {
            val ratio = contrast(pair.first, pair.second)
            assertTrue("$name $role $ratio", ratio >= 4.5)
        }
        // Surface containers step away from the surface in order.
        val steps = listOf(p.surface, p.surfaceContainer, p.surfaceHigh, p.surfaceHighest).map(::lum)
        assertEquals(steps, if (dark) steps.sorted() else steps.sortedDescending())
        // Dark surfaceHighest stays brighter than raised so glyphs/chips over raised cards remain visible.
        if (dark) assertTrue("$name surfaceHighest > raised", lum(p.surfaceHighest) > lum(p.raised))
        // Inline error copy over sheet surfaceHigh meets WCAG AA 4.5:1.
        val errRatio = contrast(p.error, p.surfaceHigh)
        assertTrue("$name error-on-surfaceHigh $errRatio", errRatio >= 4.5)
    }

    @Test
    fun softInkByContrast() {
        // Mid grey: luminance 0.22 reads as dark, but black text has more contrast on it (5.3:1 against 3.9:1). The
        // folder window and the colour sheet both take the contrast rule (d870fd3), not a luminance cut at 0.5.
        assertEquals(0xFF1B1B1F.toInt(), softInk(0xFF808080.toInt()))
        assertEquals(0xFF1B1B1F.toInt(), softInk(0xFFFFFFFF.toInt()))
        assertEquals(0xFFF1F0F4.toInt(), softInk(0xFF000000.toInt()))
    }
}
