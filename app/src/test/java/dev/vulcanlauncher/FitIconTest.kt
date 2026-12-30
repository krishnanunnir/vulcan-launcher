package dev.vulcanlauncher

import dev.vulcanlauncher.home.scaleSpan
import dev.vulcanlauncher.icons.fitIcon
import dev.vulcanlauncher.icons.BADGE_LIGHTEN
import dev.vulcanlauncher.icons.badgeAxisCenter
import dev.vulcanlauncher.icons.lightenBadgeColor
import dev.vulcanlauncher.icons.mainColor
import dev.vulcanlauncher.icons.sampleSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FitIconTest {
    @Test
    fun fitIcon() {
        // labelH is the label's text alone; the gap above it is a tenth of the fitted icon.
        assertEquals(192 to true, fitIcon(192, 270, 330, 45)) // 4x6 grid: room to spare
        assertEquals(164 to true, fitIcon(192, 180, 330, 45)) // narrow: icon shrinks, keeps air
        assertEquals(121 to true, fitIcon(192, 270, 190, 45)) // short: icon shrinks above the label, keeps air
        // #178: a two-line label that just fits leaves air under it, so it doesn't touch the row below
        assertEquals(165 to true, fitIcon(168, 270, 300, 100))
        assertEquals(96 to true, fitIcon(192, 270, 160, 50)) // tight: the air goes before the label does
        assertEquals(82 to false, fitIcon(192, 90, 330, 45)) // 12 columns: label goes, icon fits
        assertEquals(110 to false, fitIcon(192, 600, 120, 45)) // landscape row: label goes, icon keeps air
        assertEquals(138 to true, fitIcon(192, 1 shl 24, 210, 45)) // unspecified width
        assertEquals(91 to true, fitIcon(192, 270, 100, 0)) // no label: capped by height, with air
        // #227: 5x7 on a 411 dp phone (2.625x). 72 dp fits at 68 with its label, and a larger size never fits smaller.
        assertEquals(179 to true, fitIcon(189, 216, 254, 42))
        assertEquals(179 to true, fitIcon(252, 216, 254, 42))
        assertEquals(140 to true, fitIcon(252, 154, 296, 42)) // 7 columns: 53 dp, as Nova
    }

    @Test
    fun fitIconExact() {
        // #266, #227: exact = true overrides the vertical cell-height cap while clamping to cell width so dense grids
        // never collide sideways.
        assertEquals(192 to true, fitIcon(192, 270, 330, 45, exact = true)) // room to spare: unchanged
        assertEquals(180 to true, fitIcon(192, 180, 330, 45, exact = true)) // narrow: clamped to cell width
        assertEquals(192 to true, fitIcon(192, 270, 190, 45, exact = true)) // short: still 192, overflows height
        assertEquals(168 to true, fitIcon(168, 270, 300, 100, exact = true)) // two-line label: exact size kept
        assertEquals(192 to true, fitIcon(192, 270, 160, 50, exact = true)) // tight height: exact size kept
        // 5x7 on a 411 dp phone: 72 dp (189 px) stays 189 px instead of being capped to 179 px.
        assertEquals(189 to true, fitIcon(189, 216, 254, 42, exact = true))
        assertEquals(216 to true, fitIcon(252, 216, 254, 42, exact = true)) // 96 dp clamped to 216 px column width
        // 12 columns: clamped to cell width so columns never overlap horizontally.
        assertEquals(90 to true, fitIcon(192, 90, 330, 45, exact = true))
        // No label: still the full size within cell width.
        assertEquals(192 to true, fitIcon(192, 270, 100, 0, exact = true))
        // Label taller than the cell: still the full size within cell width.
        assertEquals(192 to true, fitIcon(192, 270, 30, 45, exact = true))
        // A cell with zero width or height bounds the icon to nothing.
        assertEquals(0 to false, fitIcon(192, 0, 330, 45, exact = true))
        assertEquals(0 to false, fitIcon(192, 270, 0, 45, exact = true))
    }
}

class ScaleSpanTest {
    @Test
    fun scaleSpan() {
        assertEquals(4, scaleSpan(4, 1080, 1080)) // portrait: unchanged
        assertEquals(9, scaleSpan(4, 1080, 2340)) // landscape columns
        assertEquals(3, scaleSpan(6, 2340, 1080)) // landscape rows
        assertEquals(1, scaleSpan(1, 2340, 1080)) // never below one
    }
}

class SampleSizeTest {
    @Test
    fun sampleSize() {
        assertEquals(16, sampleSize(3000, 168)) // 12 MP photo → 187 px, still above the icon size
        assertEquals(1, sampleSize(168, 168)) // already the right size
        assertEquals(1, sampleSize(100, 168)) // smaller: never upsampled
        assertEquals(1, sampleSize(-1, 168)) // unreadable bounds
    }

    @Test
    fun aBadgeTakesTheIconsMainColour() {
        val red = 0xFFE53935.toInt()
        val blue = 0xFF1E88E5.toInt()
        val white = 0xFFFFFFFF.toInt()
        // A blue glyph on a white plate: the blue, not the white around it or the see-through corners.
        assertEquals(blue, mainColor(IntArray(100) { if (it < 30) blue else if (it < 90) white else 0 }))
        // The most common hue wins over a smaller one.
        assertEquals(red, mainColor(IntArray(100) { if (it < 50) red else if (it < 70) blue else white }))
        // A grey icon (under a fifth colourful) averages all of it.
        assertEquals(
            0xFF606060.toInt(),
            mainColor(IntArray(100) { if (it < 50) 0xFF808080.toInt() else 0xFF404040.toInt() }),
        )
        // A tenth red in a grey icon isn't its colour: it only tints the average.
        assertEquals(0xFF8A7878.toInt(), mainColor(IntArray(100) { if (it < 10) red else 0xFF808080.toInt() }))
        // Nothing opaque: grey.
        assertEquals(0xFF9E9E9E.toInt(), mainColor(IntArray(16)))
    }

    @Test
    fun lightenBadgeColorBrightensAndPreservesAlpha() {
        val red = 0xFFE53935.toInt()
        val darkBlue = 0xFF1A237E.toInt()
        val grey = 0xFF808080.toInt()
        val white = 0xFFFFFFFF.toInt()
        assertEquals(red, lightenBadgeColor(red, 0f))
        assertEquals(white, lightenBadgeColor(red, 1f))
        assertEquals(white, lightenBadgeColor(white, BADGE_LIGHTEN))
        // Default brighter shade strictly increases every RGB channel for non-white colours.
        for (c in listOf(red, darkBlue, grey)) {
            val out = lightenBadgeColor(c)
            assertEquals(c ushr 24, out ushr 24)
            assertTrue((out shr 16 and 0xFF) > (c shr 16 and 0xFF))
            assertTrue((out shr 8 and 0xFF) > (c shr 8 and 0xFF))
            assertTrue((out and 0xFF) > (c and 0xFF))
        }
        // Non-opaque alpha channel is preserved untouched.
        val semiRed = 0x80E53935.toInt()
        assertEquals(0x80, lightenBadgeColor(semiRed) ushr 24)
    }

    @Test
    fun badgeAxisCenterMovesInwardFromAllEdges() {
        // Without inset, matches the previous overhang formula exactly.
        assertEquals(100f - 20f + 11f, badgeAxisCenter(100f, 20f, 11f, 30f, 0f, atEnd = true), 0.001f)
        assertEquals(0f + 20f - 11f, badgeAxisCenter(0f, 20f, 11f, 30f, 0f, atEnd = false), 0.001f)
        // With inward inset, right/bottom decrease and left/top increase.
        assertEquals(100f - 20f + 11f - 12f, badgeAxisCenter(100f, 20f, 11f, 30f, 12f, atEnd = true), 0.001f)
        assertEquals(0f + 20f - 11f + 12f, badgeAxisCenter(0f, 20f, 11f, 30f, 12f, atEnd = false), 0.001f)
        // When edge room clamps overhang to 0, inset still shifts inward cleanly.
        assertEquals(100f - 20f - 6f, badgeAxisCenter(100f, 20f, 11f, 0f, 6f, atEnd = true), 0.001f)
        assertEquals(0f + 20f + 6f, badgeAxisCenter(0f, 20f, 11f, 0f, 6f, atEnd = false), 0.001f)
    }
}
