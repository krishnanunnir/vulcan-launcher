package dev.vulcanlauncher.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Multi-activity package matching for default home/dock icons (#179). */
class DefaultLayoutTest {
    private data class FakeApp(val pkg: String, val cls: String)

    private val oemContactsAndDialer =
        listOf(
            FakeApp("com.android.contacts", "com.android.contacts.activities.PeopleActivity"),
            FakeApp("com.android.contacts", "com.android.contacts.TwelveKeyDialer"),
            FakeApp("com.android.mms", "com.android.mms.ui.ConversationList"),
        )

    @Test
    fun exactClassMatchPicksDialerOverContactsInSamePackage() {
        val picked =
            pickDefaultActivity(
                oemContactsAndDialer,
                handlerPkg = "com.android.contacts",
                handlerCls = "com.android.contacts.TwelveKeyDialer",
                pkgOf = { it.pkg },
                clsOf = { it.cls },
                preferDialer = true,
            )
        assertEquals("com.android.contacts.TwelveKeyDialer", picked?.cls)
    }

    @Test
    fun targetActivityMatchWorksWhenHandlerIsAlias() {
        val picked =
            pickDefaultActivity(
                oemContactsAndDialer,
                handlerPkg = "com.android.contacts",
                handlerCls = "com.android.contacts.DialAlias",
                handlerTargetCls = "com.android.contacts.TwelveKeyDialer",
                pkgOf = { it.pkg },
                clsOf = { it.cls },
            )
        assertEquals("com.android.contacts.TwelveKeyDialer", picked?.cls)
    }

    @Test
    fun preferDialerPicksDialerWhenActionDialResolvesToInternalActivity() {
        val picked =
            pickDefaultActivity(
                oemContactsAndDialer,
                handlerPkg = "com.android.contacts",
                handlerCls = "com.android.contacts.InternalDialBridgeActivity",
                pkgOf = { it.pkg },
                clsOf = { it.cls },
                preferDialer = true,
            )
        assertEquals("com.android.contacts.TwelveKeyDialer", picked?.cls)
    }

    @Test
    fun singleActivityPackageAndMissingPackageFallbackCleanly() {
        val sms =
            pickDefaultActivity(
                oemContactsAndDialer,
                handlerPkg = "com.android.mms",
                handlerCls = "com.android.mms.DifferentInternalActivity",
                pkgOf = { it.pkg },
                clsOf = { it.cls },
            )
        assertEquals("com.android.mms.ui.ConversationList", sms?.cls)
        assertNull(
            pickDefaultActivity(
                oemContactsAndDialer,
                handlerPkg = "com.missing.pkg",
                handlerCls = null,
                pkgOf = { it.pkg },
                clsOf = { it.cls },
            ),
        )
    }
}
