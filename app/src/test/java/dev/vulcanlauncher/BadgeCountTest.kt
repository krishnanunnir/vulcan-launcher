package dev.vulcanlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BadgeCountTest {
    @Test
    fun notificationCountPrefersExplicitNumberThenMessagesThenOne() {
        assertEquals(5, notificationCount(number = 5, messageCount = 0))
        assertEquals(5, notificationCount(number = 5, messageCount = 2))
        assertEquals(5, notificationCount(number = 0, messageCount = 5))
        assertEquals(1, notificationCount(number = 0, messageCount = 0))
        assertEquals(1, notificationCount(number = -1, messageCount = 0))
    }

    @Test
    fun telecomMissedCallsRouteToDefaultDialer() {
        val dialer = "org.fossify.phone"
        // System Telecom clearable missed call routes to Fossify Phone.
        assertEquals(
            dialer,
            badgePackage(
                "com.android.server.telecom",
                dialer,
                clearable = true,
                "missed_call",
                "MissedCallNotifier",
                "TelecomMissedCalls",
            ),
        )
        assertTrue(isTelecomMissedCall("com.android.server.telecom", clearable = true, null, null, null))
        // Ongoing active calls from Telecom are non-clearable and must not badge the dialer.
        assertEquals(
            "com.android.server.telecom",
            badgePackage("com.android.server.telecom", dialer, clearable = false, "call", null, "TelecomCall"),
        )
        assertFalse(isTelecomMissedCall("com.android.server.telecom", clearable = false, "call", null, "TelecomCall"))
        // com.android.phone routes only clearable missed-call / voicemail alerts.
        assertEquals(
            dialer,
            badgePackage("com.android.phone", dialer, clearable = true, "missed_call", null, null),
        )
        assertEquals(
            dialer,
            badgePackage("com.android.phone", dialer, clearable = true, null, null, "voicemail_channel"),
        )
        assertEquals(
            "com.android.phone",
            badgePackage("com.android.phone", dialer, clearable = true, "status", null, "sim_status"),
        )
        // Without a default dialer (e.g. Wi-Fi tablet), package stays untouched.
        assertEquals(
            "com.android.server.telecom",
            badgePackage("com.android.server.telecom", null, clearable = true, "missed_call", null, null),
        )
        // Normal apps are untouched.
        assertEquals(
            "com.whatsapp",
            badgePackage("com.whatsapp", dialer, clearable = true, "msg", null, "chats"),
        )
    }
}
