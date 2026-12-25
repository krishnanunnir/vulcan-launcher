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
        assertNull(badgeKeyProfile("com.a#11|com.b")) // a folder shows no profile badge
        assertNull(badgeKeyProfile(""))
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
