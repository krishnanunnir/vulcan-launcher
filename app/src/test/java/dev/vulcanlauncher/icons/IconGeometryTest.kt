package dev.vulcanlauncher.icons

import dev.vulcanlauncher.model.badgeKeyProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Icon geometry (Icons.kt): legacy and pack icons take the shape's size, and no icon is loaded with a badge in it. */
class IconGeometryTest {
    /** The visible extent a legacy icon has once [normalInset] scales it. */
    private fun scaled(icon: Float, shape: Float) = icon * (1 - 2 * normalInset(icon, shape))

    private fun extentOf(mask: BooleanArray, n: Int) = visibleExtent(mask.map { if (it) 255 else 0 }, n)!!

    @Test
    fun legacyIconsTakeTheShapesExtent() {
        val n = 64
        // A circle shows the whole box, as adaptive icons do: a round legacy icon at 0.81 of its box (Voice Search,
        // #322) used to stop at 0.84 and showed smaller; now it reaches the circle's edge.
        val circle = extentOf(circleMask(n), n)
        assertEquals(1f, circle, 1e-6f)
        assertEquals(circle, scaled(0.81f, circle), 1e-4f)
        // A shape that doesn't reach the box's edge (a mask 48 of 64 wide) takes them only that far.
        val narrow = BooleanArray(n * n) { it % n in 8 until 56 && it / n in 8 until 56 }
        val e = extentOf(narrow, n)
        assertEquals(0.75f, e, 1e-6f)
        assertEquals(e, scaled(0.5f, e), 1e-4f)
        assertEquals(e, scaled(1f, e), 1e-4f)
        // A tiny icon grows at most 1.5×.
        assertEquals(0.3f * 1.5f, scaled(0.3f, circle), 1e-4f)
    }

    @Test
    fun badgeKeysNameTheirProfile() {
        assertNull(badgeKeyProfile("com.example"))
        assertEquals(11L, badgeKeyProfile("com.example#11"))
        assertEquals(11L, badgeKeyProfile("com.example#11/shortcut_1"))
        assertNull(badgeKeyProfile("com.example/shortcut_1"))
        assertNull(badgeKeyProfile("com.a#11|com.b")) // a folder shows no profile badge
        assertNull(badgeKeyProfile(""))
    }

    @Test
    fun iconAuditRegressions() {
        // L04-1: parseComponent accepts bare flat pkg/cls and trims inner whitespace.
        assertEquals("com.demo/com.demo.Main", parseComponent("com.demo/com.demo.Main"))
        assertEquals("com.demo/com.demo.Main", parseComponent("com.demo/.Main"))
        assertEquals("com.demo/com.demo.Main", parseComponent("ComponentInfo{ com.demo / .Main }"))
        assertNull(parseComponent("com.demo/."))

        // L06-4: full-bleed opaque mask draws shape (DST_IN), not cut-out (DST_OUT).
        assertTrue(maskDrawsShape(intArrayOf(255, 255, 255, 255), 255))

        // L21-1: multicolour icon picks dominant hue instead of falling back to grey.
        val multi =
            IntArray(100) { i ->
                when {
                    i < 35 -> 0xFF1A73E8.toInt() // blue
                    i < 65 -> 0xFF34A853.toInt() // green
                    else -> 0xFFEA4335.toInt() // red
                }
            }
        val picked = mainColor(multi)
        assertTrue(kotlin.math.abs((picked shr 16 and 0xFF) - (picked and 0xFF)) > 30)

        // L33-4: supplementary code-point initials never split surrogate pairs into tofu.
        assertEquals("A\uD83D\uDE00", dev.vulcanlauncher.home.glyphInitials("A\uD83D\uDE00", 2))
        assertEquals("\uD83D\uDE80", dev.vulcanlauncher.home.glyphInitials("\uD83D\uDE80Rocket", 1))
    }

    @Test
    fun profileBadgeFollowsRtlAndClearsNotificationDot() {
        // LTR: bottom-right by default, shifts to bottom-left only while an active badge occupies bottom-right.
        assertEquals(false, profileBadgeOnLeft(rtl = false, hasBadge = false, badgePos = "bottomRight"))
        assertEquals(true, profileBadgeOnLeft(rtl = false, hasBadge = true, badgePos = "bottomRight"))
        assertEquals(false, profileBadgeOnLeft(rtl = false, hasBadge = true, badgePos = "topRight"))
        assertEquals(false, profileBadgeOnLeft(rtl = false, hasBadge = true, badgePos = "bottomLeft"))
        // RTL: bottom-left by default, shifts to bottom-right only while an active badge occupies bottom-left.
        assertEquals(true, profileBadgeOnLeft(rtl = true, hasBadge = false, badgePos = "bottomLeft"))
        assertEquals(false, profileBadgeOnLeft(rtl = true, hasBadge = true, badgePos = "bottomLeft"))
        assertEquals(true, profileBadgeOnLeft(rtl = true, hasBadge = true, badgePos = "bottomRight"))
    }

    @Test
    fun profileLabelTemplateExtractsPrefixAndSuffix() {
        val workPrefix = parseProfileLabelTemplate("Work __VULCAN_LABEL__")
        assertEquals("Work " to "", workPrefix)
        assertEquals("Work Chrome", formatProfileLabel("Chrome", workPrefix))

        val suffixLocale = parseProfileLabelTemplate("__VULCAN_LABEL__ (Work)")
        assertEquals("" to " (Work)", suffixLocale)
        assertEquals("Chrome (Work)", formatProfileLabel("Chrome", suffixLocale))

        assertNull(parseProfileLabelTemplate("__VULCAN_LABEL__"))
        assertNull(parseProfileLabelTemplate("Work"))
        assertEquals("Chrome", formatProfileLabel("Chrome", null))
        assertEquals("", formatProfileLabel("", workPrefix))
    }

    @Test
    fun profileBadgeFitShrinksOverflowingGlyphAndLeavesPaddedBadgeAlone() {
        val n = 128
        val c = (n - 1) / 2f
        val r = n / 2f
        val plate = 0xFFFCFCFC.toInt()
        val blue = 0xFF1A73E8.toInt()

        fun makeBadge(glyphHalfW: Float, glyphHalfH: Float, squarePlate: Boolean = false): IntArray {
            val px = IntArray(n * n)
            for (y in 0 until n) {
                for (x in 0 until n) {
                    val dx = kotlin.math.abs(x - c)
                    val dy = kotlin.math.abs(y - c)
                    val inPlate = if (squarePlate) true else kotlin.math.hypot(dx, dy) <= r
                    val inGlyph = dx <= glyphHalfW * r && dy <= glyphHalfH * r
                    px[y * n + x] =
                        when {
                            inGlyph -> blue
                            inPlate -> plate
                            else -> 0
                        }
                }
            }
            return px
        }

        // Android 14–17 work badge: 24×24 briefcase (2..22 × 2..21) overflows the 20×20 white circle (~1.12R corner).
        val overflowing = makeBadge(glyphHalfW = 10f / 12f, glyphHalfH = 9f / 12f)
        val fit = computeProfileBadgeFit(overflowing, n)
        assertEquals(plate, fit?.plateColor)
        assertEquals(0.66f, fit!!.glyphScale, 0.02f)

        // Already-padded badge (like AOSP ic_corp_icon_badge at 0.66×) is left untouched.
        val padded = makeBadge(glyphHalfW = 0.55f, glyphHalfH = 0.52f)
        assertNull(computeProfileBadgeFit(padded, n))

        // Already-padded badge with a semi-transparent outer shadow/rim must not be double-shrunk.
        val paddedWithRim =
            padded.copyOf().also { px ->
                for (y in 0 until n) {
                    for (x in 0 until n) {
                        val d = kotlin.math.hypot(x - c, y - c)
                        if (d in (r - 1f)..(r + 1.5f) && px[y * n + x] == 0) px[y * n + x] = 0x90000000.toInt()
                    }
                }
            }
        assertNull(computeProfileBadgeFit(paddedWithRim, n))

        // Android 15–17 clone badge (two overlapping circles spanning 2..22 in 24×24) is scaled inside the plate.
        val clone =
            IntArray(n * n) { i ->
                val x = i % n
                val y = i / n
                val u = x / (n - 1f) * 24f
                val v = y / (n - 1f) * 24f
                val inGlyph =
                    kotlin.math.hypot(u - 14.5f, v - 9.5f) <= 7.5f || kotlin.math.hypot(u - 9.5f, v - 14.5f) <= 7.5f
                val inPlate = kotlin.math.hypot(x - c, y - c) <= r
                when {
                    inGlyph -> 0xFF444746.toInt()
                    inPlate -> plate
                    else -> 0
                }
            }
        val cloneFit = computeProfileBadgeFit(clone, n)
        assertEquals(plate, cloneFit?.plateColor)
        assertEquals(0.80f, cloneFit!!.glyphScale, 0.03f)

        // Transparent badge with no circular plate is left untouched.
        val bare =
            IntArray(n * n) { i ->
                val dx = kotlin.math.abs(i % n - c)
                val dy = kotlin.math.abs(i / n - c)
                if (dx <= r * 0.8f && dy <= r * 0.8f) blue else 0
            }
        assertNull(computeProfileBadgeFit(bare, n))

        // Square OEM plate is left untouched.
        val square = makeBadge(glyphHalfW = 0.8f, glyphHalfH = 0.8f, squarePlate = true)
        assertNull(computeProfileBadgeFit(square, n))
    }

    /**
     * Android's badged icons shrink the icon to fit the badge inside it (#320) and hide that it is adaptive: icons load
     * plain and IconImage draws the profile badge over them.
     */
    @Test
    fun noIconIsLoadedWithItsBadge() {
        val apis = Regex("""getBadgedIcon|getUserBadgedIcon|getShortcutBadgedIconDrawable""")
        val sources = java.io.File("src/main/java").walk().filter { it.extension == "kt" }.toList()
        assertTrue(sources.size > 50)
        val found = sources.flatMap { f -> apis.findAll(f.readText()).map { "${f.name}: ${it.value}" } }
        assertEquals("$found", emptyList<String>(), found)
    }
}
