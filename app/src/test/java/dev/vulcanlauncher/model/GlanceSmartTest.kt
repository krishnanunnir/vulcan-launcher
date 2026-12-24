package dev.vulcanlauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlanceSmartTest {
    @Test
    fun extractsCommonVerificationCodes() {
        assertEquals("482910", extractOtpCode("Messages", "Your verification code is 482910. Valid for 10 min."))
        assertEquals("739204", extractOtpCode("Bank Alert", "OTP: 739-204 for login"))
        assertEquals("518293", extractOtpCode("GitHub", "Your GitHub one-time code is 518 293"))
        assertEquals("9042", extractOtpCode("Signal", "Use PIN 9042 to verify your account"))
        assertEquals("12345678", extractOtpCode("Auth", "Security code: 12345678"))
        assertEquals("602411", extractOtpCode("Verification code 602411", "Do not share this code"))
        // Prefers 6-digit OTP when a shorter number also appears in the message.
        assertEquals("847291", extractOtpCode("Login", "Code expires in 15 min: 847291"))
    }

    @Test
    fun rejectsNonOtpNumbers() {
        assertNull(extractOtpCode("Delivery", "Order #482910 has shipped"))
        assertNull(extractOtpCode("Bank", "You spent $1234.50 at Store"))
        assertNull(extractOtpCode("Receipt", "Total ₹4500 paid on 12/24/2026"))
        assertNull(extractOtpCode("Calendar", "Meeting at 14:30 in room 2026"))
        assertNull(extractOtpCode("Auth Notice", "Copyright 2026 Example Corp"))
        assertNull(extractOtpCode("Security alert", "Call +1 555 123 4567 if this wasn't you"))
        assertNull(extractOtpCode("Chat", "See you at 5"))
    }

    @Test
    fun formatsOtpForDisplay() {
        assertEquals("482 910", formatOtpDisplay("482910"))
        assertEquals("1234 5678", formatOtpDisplay("12345678"))
        assertEquals("9042", formatOtpDisplay("9042"))
    }

    @Test
    fun enforcesOtpTtlAndDismissal() {
        val otp = LiveOtp("482910", "Messages", "k1", postTime = 10_000L)
        assertTrue(isLiveOtp(otp, nowMs = 10_000L))
        assertTrue(isLiveOtp(otp, nowMs = 10_000L + OTP_TTL_MS))
        assertFalse(isLiveOtp(otp, nowMs = 10_000L + OTP_TTL_MS + 1L))
        assertFalse(isLiveOtp(otp, nowMs = 15_000L, dismissedKeys = setOf("k1")))
        assertFalse(isLiveOtp(null, nowMs = 15_000L))
    }

    @Test
    fun formatsAndExtractsTimers() {
        assertEquals("00:00", formatTimerCountdown(-500L))
        assertEquals("04:32", formatTimerCountdown(272_000L))
        assertEquals("1:05:12", formatTimerCountdown(3_912_000L))

        // Active countdown chronometer from Clock app
        assertEquals(
            "05:00",
            extractTimerText(
                pkg = "com.google.android.deskclock",
                title = "Timer",
                body = "",
                chronometerBaseMs = 400_000L,
                usesChronometer = true,
                countDown = true,
                elapsedRealtimeMs = 100_000L,
            ),
        )
        // Expired countdown chronometer ignored
        assertNull(
            extractTimerText(
                pkg = "com.google.android.deskclock",
                title = "Timer",
                body = "",
                chronometerBaseMs = 50_000L,
                usesChronometer = true,
                countDown = true,
                elapsedRealtimeMs = 100_000L,
            ),
        )
        // Stopwatch chronometer
        assertEquals(
            "01:30",
            extractTimerText(
                pkg = "com.android.deskclock",
                title = "Stopwatch",
                body = "Running",
                chronometerBaseMs = 10_000L,
                usesChronometer = true,
                countDown = false,
                elapsedRealtimeMs = 100_000L,
            ),
        )
        // Fallback text timer without chronometer
        assertEquals(
            "04:18",
            extractTimerText(
                pkg = "org.example.app",
                title = "Kitchen Timer",
                body = "04:18 remaining",
                chronometerBaseMs = 0L,
                usesChronometer = false,
                countDown = false,
                elapsedRealtimeMs = 100_000L,
            ),
        )
        // Unrelated app with a time-like string is ignored
        assertNull(
            extractTimerText(
                pkg = "com.chat.app",
                title = "Alice",
                body = "Meet at 12:30",
                chronometerBaseMs = 0L,
                usesChronometer = false,
                countDown = false,
                elapsedRealtimeMs = 100_000L,
            ),
        )
    }

    @Test
    fun nextAlarmWindowCheck() {
        val now = 1_000_000L
        assertTrue(nextAlarmWithinWindow(now + 3_600_000L, now))
        assertTrue(nextAlarmWithinWindow(now + ALARM_WINDOW_MS, now))
        assertFalse(nextAlarmWithinWindow(now + ALARM_WINDOW_MS + 1L, now))
        assertFalse(nextAlarmWithinWindow(now, now))
        assertFalse(nextAlarmWithinWindow(now - 1000L, now))
    }
}
