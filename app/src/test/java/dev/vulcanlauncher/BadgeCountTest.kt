package dev.vulcanlauncher

import dev.vulcanlauncher.home.badgeFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test
    fun dynamicBadgeShowsTheSenderThenTheConversationThenTheLargeIconThenTheCount() {
        val asked = ArrayList<String>()
        fun face(name: String, has: Boolean): () -> String? = {
            asked += name
            if (has) name else null
        }
        // A chat's sender first, and nothing after it is read (#277: Messages has no large icon at all).
        assertEquals("sender", badgeFace(face("sender", true), face("shortcut", true), face("large", true)))
        assertEquals(listOf("sender"), asked)
        assertEquals("shortcut", badgeFace(face("sender", false), face("shortcut", true), face("large", true)))
        assertEquals("large", badgeFace(face("sender", false), face("shortcut", false), face("large", true)))
        // A source that throws (the shortcut host check) is skipped like one that has nothing.
        assertEquals("large", badgeFace({ null }, { throw SecurityException("not the launcher") }, { "large" }))
        // None: the badge shows the count.
        assertNull(badgeFace<String>({ null }, { null }, { null }))
    }

    @Test
    fun standaloneGroupSummaryBadgesWhileGroupedSummaryIsSuppressed() {
        val withChildren = setOf("g1")
        assertTrue(keepGroupSummary(isGroupSummary = false, groupKey = "g1", groupsWithChildren = withChildren))
        assertFalse(keepGroupSummary(isGroupSummary = true, groupKey = "g1", groupsWithChildren = withChildren))
        assertTrue(keepGroupSummary(isGroupSummary = true, groupKey = "g2", groupsWithChildren = withChildren))
        assertTrue(keepGroupSummary(isGroupSummary = true, groupKey = null, groupsWithChildren = withChildren))
    }

    @Test
    fun resourceAndUriIconsNeedThePostingPackagesContext() {
        // TYPE_BITMAP (1) and TYPE_ADAPTIVE_BITMAP (5) load fine against the launcher's own context.
        assertFalse(iconNeedsPackageContext(1))
        assertFalse(iconNeedsPackageContext(5))
        assertFalse(iconNeedsPackageContext(0))
        // TYPE_RESOURCE (2), TYPE_URI (4), and TYPE_URI_ADAPTIVE_BITMAP (6) resolve against the posting package (#277).
        assertTrue(iconNeedsPackageContext(ICON_TYPE_RESOURCE))
        assertTrue(iconNeedsPackageContext(ICON_TYPE_URI))
        assertTrue(iconNeedsPackageContext(ICON_TYPE_URI_ADAPTIVE_BITMAP))
    }

    @Test
    fun avatarExtraKeysExcludeBigPictureAttachmentsAndSkipSelf() {
        // #277: Telegram forks set the avatar in extras without calling setLargeIcon(Icon); android.picture is a
        // BigPictureStyle photo attachment, not a sender avatar.
        assertEquals(listOf("android.largeIcon", "android.largeIcon.big"), AVATAR_EXTRA_KEYS)
        assertTrue(isSelfSender("me", "Me", "me", "Me"))
        assertTrue(isSelfSender(null, "Me", null, "Me"))
        assertFalse(isSelfSender("me", "Me", "alice", "Alice"))
        assertFalse(isSelfSender(null, null, null, "Alice"))
        assertNull(dev.vulcanlauncher.home.badgeBitmapSize(64, 64))
        assertEquals(96 to 48, dev.vulcanlauncher.home.badgeBitmapSize(1024, 512))
    }

    @Test
    fun pickPreviewAppKeyPrefersSystemAppsAndWrapsSeed() {
        val sys = listOf("com.android.settings", "com.android.camera", "com.android.phone")
        val all = sys + listOf("org.example.app")
        assertEquals("com.android.settings", dev.vulcanlauncher.settings.pickPreviewAppKey(sys, all, 0))
        assertEquals("com.android.camera", dev.vulcanlauncher.settings.pickPreviewAppKey(sys, all, 1))
        assertEquals("com.android.phone", dev.vulcanlauncher.settings.pickPreviewAppKey(sys, all, -1))
        assertEquals("com.android.camera", dev.vulcanlauncher.settings.pickPreviewAppKey(sys, all, 4))
        // Falls back to all apps when no system apps exist; null when both are empty.
        assertEquals("org.example.app", dev.vulcanlauncher.settings.pickPreviewAppKey(emptyList(), listOf("org.example.app"), 0))
        assertNull(dev.vulcanlauncher.settings.pickPreviewAppKey(emptyList(), emptyList(), 0))
    }
}
