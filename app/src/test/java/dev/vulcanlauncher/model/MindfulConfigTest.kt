package dev.vulcanlauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MindfulConfigTest {
    @Test
    fun encodeAndDecodeRoundTripAndClampCorruptInput() {
        val original =
            MindfulConfig(
                pauseEnabled = true,
                delaySec = 10,
                pausedApps = setOf("com.social/Main/0", "com.video/Main/0"),
                focusActive = true,
                focusStyle = FocusStyle.HIDE,
                focusApps = setOf("com.social/Main/0"),
            )
        assertEquals(original, decodeMindfulConfig(encodeMindfulConfig(original)))

        // Defaults and corrupt inputs never throw.
        assertEquals(MindfulConfig(), decodeMindfulConfig(null))
        assertEquals(MindfulConfig(), decodeMindfulConfig("{broken"))
        assertEquals(3, decodeMindfulConfig("""{"delaySec":1}""").delaySec)
        assertEquals(10, decodeMindfulConfig("""{"delaySec":99}""").delaySec)
        assertEquals(FocusStyle.DIM, decodeMindfulConfig("""{"focusStyle":"unknown"}""").focusStyle)
        assertEquals(setOf("a/A/0"), decodeMindfulConfig("""{"pausedApps":[123,null,"","a/A/0"]}""").pausedApps)
    }

    @Test
    fun pauseAndFocusPredicatesWorkTogether() {
        val cfg =
            MindfulConfig(
                pauseEnabled = true,
                delaySec = 5,
                pausedApps = setOf("p1"),
                focusActive = false,
                focusStyle = FocusStyle.DIM,
                focusApps = setOf("f1"),
            )
        assertTrue(shouldPauseApp(cfg, "p1"))
        assertFalse(shouldPauseApp(cfg, "f1"))
        assertFalse(isFocusDimmed(cfg, "f1"))
        assertFalse(isFocusHidden(cfg, "f1"))

        val dimFocus = cfg.copy(focusActive = true, focusStyle = FocusStyle.DIM)
        assertTrue(shouldPauseApp(dimFocus, "f1"))
        assertTrue(isFocusDimmed(dimFocus, "f1"))
        assertFalse(isFocusHidden(dimFocus, "f1"))

        val hideFocus = cfg.copy(focusActive = true, focusStyle = FocusStyle.HIDE)
        assertTrue(shouldPauseApp(hideFocus, "f1"))
        assertFalse(isFocusDimmed(hideFocus, "f1"))
        assertTrue(isFocusHidden(hideFocus, "f1"))

        // Disabling pause still pauses focusApps while Focus Mode is active.
        val pauseOffFocusOn = hideFocus.copy(pauseEnabled = false)
        assertFalse(shouldPauseApp(pauseOffFocusOn, "p1"))
        assertTrue(shouldPauseApp(pauseOffFocusOn, "f1"))
    }

    @Test
    fun dailyLaunchCounterIncrementsAndRollsOverOnNewDay() {
        val (day1Json1, c1) = incrementDailyLaunch(null, "2026-12-24", "com.a/Main/0")
        assertEquals(1, c1)
        assertEquals(1, dailyLaunchCount(day1Json1, "2026-12-24", "com.a/Main/0"))
        assertEquals(0, dailyLaunchCount(day1Json1, "2026-12-25", "com.a/Main/0"))

        val (day1Json2, c2) = incrementDailyLaunch(day1Json1, "2026-12-24", "com.a/Main/0")
        assertEquals(2, c2)
        assertEquals(2, dailyLaunchCount(day1Json2, "2026-12-24", "com.a/Main/0"))

        // Rolling to the next calendar day clears previous day's counts automatically.
        val (day2Json, c3) = incrementDailyLaunch(day1Json2, "2026-12-25", "com.b/Main/0")
        assertEquals(1, c3)
        assertEquals(0, dailyLaunchCount(day2Json, "2026-12-25", "com.a/Main/0"))
        assertEquals(1, dailyLaunchCount(day2Json, "2026-12-25", "com.b/Main/0"))
    }
}
