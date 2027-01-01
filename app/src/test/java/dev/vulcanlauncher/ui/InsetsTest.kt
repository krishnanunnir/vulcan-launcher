package dev.vulcanlauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** System insets (Insets.kt): one set of rules across API levels and navigation modes, read in one place. */
class InsetsTest {
    // A 1080 px wide phone at 2.625: a 24 dp status bar, a 48 dp button bar or a 16 dp gesture handle, a 300 dp
    // keyboard.
    private val status = 63
    private val buttons = 126
    private val handle = 42
    private val ime = 788

    @Test
    fun api30ButtonsAndGestures() {
        for (nav in listOf(buttons, handle)) {
            val rest = resolveInsets(RawInsets(30, 0, status, 0, nav))
            assertEquals(SystemInsets(0, status, 0, nav, 0), rest)
            assertEquals(nav, rest.bottom)
            // The keyboard's inset counts from the screen's bottom edge, the bar included: only the rest is its own.
            val typing = resolveInsets(RawInsets(30, 0, status, 0, nav, ime = ime))
            assertEquals(nav, typing.bars)
            assertEquals(ime - nav, typing.keyboard)
            assertEquals(ime, typing.bottom)
        }
    }

    @Test
    fun issue124_barsHiddenByAnotherAppStay() {
        // From API 30 the bars are read ignoring visibility, so a popup that hides them keeps the dock and the drawer
        // clear of where they come back; the keyboard never counts below them.
        val hidden = resolveInsets(RawInsets(35, 0, status, 0, buttons, ime = 0))
        assertEquals(buttons, hidden.bottom)
        assertEquals(0, hidden.keyboard)
    }

    @Test
    fun issue142_android10TakesTheWindowsStableBottom() {
        // The insets a view gets on Android 10 have lost their stable part; the window's own have it.
        val r = resolveInsets(RawInsets(29, 0, status, 0, buttons, stableBottom = 0, windowStableBottom = buttons))
        assertEquals(buttons, r.bars)
        assertEquals(0, r.keyboard)
        // The keyboard is what the visible bottom holds beyond the bar.
        val typing = resolveInsets(RawInsets(29, 0, status, 0, ime, stableBottom = 0, windowStableBottom = buttons))
        assertEquals(buttons, typing.bars)
        assertEquals(ime - buttons, typing.keyboard)
        // No window insets yet: the view's own.
        assertEquals(buttons, resolveInsets(RawInsets(28, 0, status, 0, buttons, stableBottom = buttons)).bars)
        // Hidden (immersive) bars before 30: the stable bottom still keeps their place.
        assertEquals(buttons, resolveInsets(RawInsets(26, 0, status, 0, 0, windowStableBottom = buttons)).bottom)
    }

    @Test
    fun splitScreenBefore30UsesTheViewsOwn() {
        // In split screen the window already stops above the bar: the window's stable bottom would count it twice.
        val r =
            resolveInsets(
                RawInsets(29, 0, 0, 0, 0, stableBottom = 0, windowStableBottom = buttons, multiWindow = true),
            )
        assertEquals(0, r.bars)
    }

    @Test
    fun sidesClearBarsAndCutout() {
        // Landscape with three buttons on the right and a notch on the left.
        val r = resolveInsets(RawInsets(34, 0, status, buttons, 0, cutoutLeft = 90, cutoutTop = 0))
        assertEquals(90, r.left)
        assertEquals(buttons, r.right)
        // A cutout at the bottom edge keeps content above it too.
        assertEquals(80, resolveInsets(RawInsets(34, 0, 0, 0, 0, cutoutBottom = 80)).bars)
    }

    @Test
    fun hiddenStatusBarKeepsOnlyTheNotch() {
        val raw = RawInsets(33, 0, status, 0, handle, cutoutTop = 90)
        assertEquals(90, resolveInsets(raw).top)
        assertEquals(90, resolveInsets(raw, statusHidden = true).top)
        val noNotch = RawInsets(33, 0, status, 0, handle, cutoutTop = 0)
        assertEquals(0, resolveInsets(noNotch, statusHidden = true).top)
        assertEquals(status, resolveInsets(noNotch).top)
    }

    @Test
    fun gestureStripsPassThrough() {
        val r =
            resolveInsets(
                RawInsets(30, 0, 0, 0, 0, gestureLeft = 1, gestureTop = 2, gestureRight = 3, gestureBottom = 4),
            )
        assertEquals(listOf(1, 2, 3, 4), listOf(r.gestureLeft, r.gestureTop, r.gestureRight, r.gestureBottom))
    }

    private val platformApis =
        Regex(
            """\b(?:get)?[sS]ystemWindowInset|\b(?:get)?[sS]tableInset|\bgetInsets(?:IgnoringVisibility)?\(|\b(?:get)?[rR]ootWindowInsets\b|\b(?:get)?[dD]isplayCutout\b|\b(?:get)?[tT]appableElementInsets\b|\b(?:get)?[sS]ystemGestureInsets\b|\b(?:get)?[mM]andatorySystemGestureInsets\b""",
        )

    /**
     * Nothing but Insets.kt reads the platform's insets. A second reader is how the drawer came to take the visible
     * bottom (the keyboard in it, the bar gone when hidden) while home took the stable one.
     */
    @Test
    fun onlyInsetsKtReadsThePlatform() {
        val sources =
            java.io.File("src/main/java").walk().filter { it.extension == "kt" && it.name != "Insets.kt" }.toList()
        assertTrue(sources.size > 50)
        val found = sources.flatMap { f ->
            f.readLines()
                .filterNot { it.trimStart().let { t -> t.startsWith("*") || t.startsWith("/*") } }
                .flatMap { line -> platformApis.findAll(line.substringBefore("//")).map { "${f.name}: ${it.value}" } }
        }
        assertEquals("$found", emptyList<String>(), found)
    }

    @Test
    fun platformInsetPatternCatchesJavaGettersAndIgnoresCutoutMode() {
        assertTrue(platformApis.containsMatchIn("insets.getSystemWindowInsetBottom()"))
        assertTrue(platformApis.containsMatchIn("insets.getStableInsetBottom()"))
        assertTrue(platformApis.containsMatchIn("view.getRootWindowInsets()"))
        assertTrue(platformApis.containsMatchIn("insets.getDisplayCutout()"))
        assertTrue(platformApis.containsMatchIn("insets.getTappableElementInsets()"))
        assertTrue(platformApis.containsMatchIn("insets.systemGestureInsets"))
        assertTrue(platformApis.containsMatchIn("insets.getMandatorySystemGestureInsets()"))
        assertEquals(false, platformApis.containsMatchIn("layoutInDisplayCutoutMode = SHORT_EDGES"))
    }
}
