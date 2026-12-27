package dev.vulcanlauncher.model

import android.content.Intent
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Custom Intent URI actions (#295): what is read from "uri:" codes, what is refused, and what it is called. */
class IntentUriTest {
    private val full = "intent://scan/#Intent;scheme=zxing;package=com.example.scanner;end"
    private val componentForm = "intent:#Intent;component=com.example/.Deep;action=android.intent.action.VIEW;end"

    @Test
    fun readsTheWholeIntentUri() {
        val uri = parseIntentUri(full)!!
        assertEquals("zxing://scan/", uri.data)
        assertEquals("com.example.scanner", uri.packageName)
        // Implicit data URI without an explicit action defaults to ACTION_VIEW (matching Intent.parseUri).
        assertEquals(Intent.ACTION_VIEW, uri.action)
    }

    @Test
    fun decodesPercentEncodedComponentAndExtras() {
        val uri =
            parseIntentUri(
                "intent:#Intent;component=com.example%2F.Deep;S.msg=Hello%20World%3B!;end",
            )!!
        assertEquals(IntentComponent("com.example", "com.example.Deep"), uri.component)
        assertEquals(listOf(IntentExtra("msg", 'S', "Hello World;!")), uri.extras)
    }

    @Test
    fun readsAComponentAndItsAction() {
        val uri = parseIntentUri(componentForm)!!
        assertEquals(IntentComponent("com.example", "com.example.Deep"), uri.component)
        assertEquals("android.intent.action.VIEW", uri.action)
        assertEquals("", uri.data)
    }

    @Test
    fun readsABareParameterList() {
        assertEquals(
            IntentComponent("com.example", "com.example.Deep"),
            parseIntentUri("component=com.example/.Deep;end")?.component,
        )
        assertEquals("com.example", parseIntentUri("package=com.example;end")?.packageName)
    }

    @Test
    fun readsCategoriesTypeDataAndExtras() {
        val uri =
            parseIntentUri(
                "intent:#Intent;action=android.intent.action.SEND;category=android.intent.category.DEFAULT;" +
                    "type=text|plain;data=https://example.com/x;S.subject=Hi;i.count=3;l.big=12;B.flag=true;" +
                    "f.ratio=1.5;end",
            )!!
        assertEquals(listOf("android.intent.category.DEFAULT"), uri.categories)
        assertEquals("text/plain", uri.type)
        assertEquals("https://example.com/x", uri.data)
        assertEquals(
            listOf(
                IntentExtra("subject", 'S', "Hi"),
                IntentExtra("count", 'i', "3"),
                IntentExtra("big", 'l', "12"),
                IntentExtra("flag", 'B', "true"),
            ),
            uri.extras,
        )
    }

    @Test
    fun refusesWhatItCantUseSafely() {
        // Local-only and nested intent schemes: refused both raw and percent-encoded.
        for (scheme in listOf("file", "content", "javascript", "data", "blob", "about", "intent", "android-app")) {
            assertNull(scheme, parseIntentUri("intent:#Intent;data=$scheme://x;end"))
            assertNull(scheme, parseIntentUri("intent://x/#Intent;scheme=$scheme;end"))
        }
        assertNull(parseIntentUri("intent:#Intent;data=file%3A%2F%2F%2Fetc%2Fpasswd;end"))
        // A selector opens another component in place of this one (both bare `;SEL;` and `SEL=...`).
        assertNull(parseIntentUri("intent:#Intent;component=com.example/.A;SEL;component=com.other/.B;end;end"))
        assertNull(parseIntentUri("intent:#Intent;component=com.example/.A;SEL=#Intent;component=com.other/.B;end;end"))
        // Trailing garbage after `;end` or missing `;end` is refused.
        assertNull(parseIntentUri("intent:#Intent;component=com.example/.A;end;component=com.other/.B"))
        assertNull(parseIntentUri("intent:#Intent;component=com.example/.A"))
        // Vulcan's own screens.
        assertNull(parseIntentUri(componentForm, selfPackage = "com.example"))
        assertNull(parseIntentUri("intent:#Intent;package=com.example;end", selfPackage = "com.example"))
        // Malformed or empty.
        assertNull(parseIntentUri(""))
        assertNull(parseIntentUri("   "))
        assertNull(parseIntentUri("https://example.com"))
        assertNull(parseIntentUri("intent:#Intent;end"))
        assertNull(parseIntentUri("intent:#Intent;component=no-slash;end"))
        assertNull(parseIntentUri("intent:#Intent;component=com.example/;end"))
        assertNull(parseIntentUri("intent:#Intent;launchFlags=0xzz;end"))
        assertNull(parseIntentUri("intent:#Intent;action=bad action;end"))
        assertNull(parseIntentUri("intent:#Intent;component=com.example/.A;end" + "x".repeat(1100)))
        assertNull(parseIntentUri("intent:#Intent;component=com.example/.A;\u0000;end"))
    }

    @Test
    fun onlyUriCodesAreRead() {
        assertNotNull(intentUriAction(URI_ACTION + componentForm))
        assertNull(intentUriAction("url:https://example.com"))
        assertNull(intentUriAction("intent:#Intent;component=com.example/.A;end"))
        assertEquals(URI_ACTION + componentForm, intentUriCode(componentForm))
        assertNull(intentUriCode("https://example.com"))
    }

    @Test
    fun theGrantsAndReceiverFlagsAreDropped() {
        val grants =
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        assertEquals(0, sanitizeIntentFlags(grants))
        assertEquals(0, sanitizeIntentFlags(0x1 or 0x2 or 0x40 or 0x80))
        // How the app opens is kept.
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, sanitizeIntentFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        assertEquals(
            Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP,
            sanitizeIntentFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
        // A URI that asks for a read grant keeps none of it.
        assertEquals(0, parseIntentUri("intent:#Intent;component=com.example/.A;launchFlags=0x1;end")!!.flags)
    }

    @Test
    fun aStoredUriIsLabeledWithWhatSaysMost() {
        assertEquals("Deep", intentUriLabel(parseIntentUri(componentForm)!!))
        assertEquals("scan", intentUriLabel(parseIntentUri(full)!!))
        assertEquals("com.example", intentUriLabel(parseIntentUri("intent:#Intent;package=com.example;end")!!))
        assertEquals(
            "VIEW",
            intentUriLabel(parseIntentUri("intent:#Intent;action=android.intent.action.VIEW;end")!!),
        )
        assertEquals("example.com/x", intentUriLabel(parseIntentUri("intent:#Intent;data=https://example.com/x;end")!!))
    }

    @Test
    fun anActionCodeSurvivesABackup() {
        val code = URI_ACTION + componentForm
        val item = Item(0, 0, 0, action = code, label = "Deep link", icon = "pack:com.example:x")
        val back = decodeItems(JSONArray(itemsToJson(listOf(item)))).value!!.single()
        assertEquals(code, back.action)
        assertEquals("Deep link", back.label)
        assertTrue(back.isAction)
    }

    @Test
    fun aGestureSettingTakesACustomIntentUri() {
        val gesture = choiceOf("g_swipeUp")!!
        assertTrue(gesture.accepts(URI_ACTION + componentForm))
        assertTrue(gesture.accepts(URI_ACTION + "component=com.example/.Deep;end"))
        assertTrue(!gesture.accepts(URI_ACTION + "intent:#Intent;data=file:///etc/passwd;end"))
        assertTrue(!gesture.accepts(URI_ACTION + "intent:#Intent;component=dev.vulcanlauncher/.MainActivity;end"))
        assertTrue(!gesture.accepts("uri:"))
    }

    @Test
    fun percentDecodingPreservesEmojiSurrogatePairs() {
        val parsed = parseIntentUri("intent:#Intent;component=com.example/.A;S.msg=hi%20\uD83D\uDE00%21;end")!!
        assertEquals("hi \uD83D\uDE00!", parsed.extras.single { it.name == "msg" }.value)
    }
}
