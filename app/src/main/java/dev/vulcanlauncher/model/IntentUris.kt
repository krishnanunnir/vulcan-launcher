package dev.vulcanlauncher.model

import android.content.Intent
import java.util.Locale

/**
 * A custom Intent URI action: "uri:" and an Intent URI (#295). It opens what an app offers without a launcher icon of
 * its own, and works anywhere an action does: a gesture, an icon swipe or a home icon.
 *
 * Vulcan reads the URI itself instead of leaving it to Intent.parseUri, because a backup or a hand edit is not to be
 * trusted with the whole syntax: a selector, a URI grant flag, a `file:` or other local-only scheme, and another of
 * Vulcan's own screens are all refused, so a stored URI can only open an app that says it takes it.
 */
const val URI_ACTION = "uri:"

/** Longest Intent URI kept: pasted deep links are short, and nothing in a layout needs a longer one. */
private const val MAX_INTENT_URI = 1024

/** Schemes a custom Intent URI may never use: local files, app-private data and the web's script URLs. */
private val BLOCKED_SCHEMES = setOf("file", "content", "javascript", "data", "blob", "about")

/** Extras carried into the Intent: a string, a boolean, an int or a long, as Intent's URI syntax writes them. */
private val EXTRA_KINDS = setOf('S', 'B', 'i', 'l')

private val URI_SCHEME_RE = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):(.*)$")
private val SCHEME_RE = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*$")
private val ACTION_RE = Regex("^[a-zA-Z_][a-zA-Z0-9_.]*$")
private val PKG_RE = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
private val CLS_RE = Regex("^\\.?[a-zA-Z_][a-zA-Z0-9_.$]*$")
private val TYPE_RE = Regex("^[a-zA-Z0-9.+_-]+/[a-zA-Z0-9.+_-]+$")
private val FLAGS_RE = Regex("^0[xX][0-9a-fA-F]{1,8}$")

/** A `pkg/cls` component of a custom Intent URI, its class a full name. */
data class IntentComponent(val packageName: String, val className: String)

/**
 * One extra of a custom Intent URI, as it is written there: [kind] is `S` (string), `B` (boolean), `i` (int) or `l`
 * (long), and [value] is what the URI holds for it.
 */
data class IntentExtra(val name: String, val kind: Char, val value: String)

/**
 * A custom Intent URI as Vulcan will launch it (#295): only the parts of Intent's URI syntax a launcher needs, [flags]
 * already through [sanitizeIntentFlags], and never a selector. [data] is an absolute URI.
 */
data class IntentUri(
    val action: String = "",
    val data: String = "",
    val type: String = "",
    val packageName: String = "",
    val component: IntentComponent? = null,
    val categories: List<String> = emptyList(),
    val flags: Int = 0,
    val extras: List<IntentExtra> = emptyList(),
)

/**
 * Reads a custom Intent URI: either the whole thing (`intent://scan/#Intent;scheme=zxing;package=com.example;end`, or
 * `intent:#Intent;component=com.example/.Main;end`) or its parameter list alone (`component=com.example/.Main;end`).
 * Null when it is malformed, uses a blocked scheme, carries a selector, or points at [selfPackage]: Vulcan itself.
 */
fun parseIntentUri(raw: String, selfPackage: String = ""): IntentUri? {
    val text = raw.trim()
    if (text.isEmpty() || text.length > MAX_INTENT_URI) return null
    if (text.any { it.isISOControl() || it.isWhitespace() }) return null
    val body = if (text.lowercase(Locale.ROOT).startsWith("intent:")) text.substring(7) else text
    val marker = body.indexOf("#Intent;")
    val head: String
    val params: String
    if (marker >= 0) {
        head = body.substring(0, marker)
        params = body.substring(marker + "#Intent;".length)
    } else {
        // No Intent marker: only a bare parameter list can make an intent on its own.
        if (!body.endsWith("end") || '=' !in body) return null
        head = ""
        params = body
    }
    var action = ""
    var scheme = ""
    var data = ""
    var type = ""
    var pkg = ""
    var component: IntentComponent? = null
    var flags = 0
    val categories = ArrayList<String>()
    val extras = ArrayList<IntentExtra>()
    for (token in params.split(';')) {
        val eq = token.indexOf('=')
        if (eq <= 0) continue
        val key = token.substring(0, eq)
        val value = token.substring(eq + 1)
        when {
            key == "action" -> action = value.takeIf { ACTION_RE.matches(it) } ?: return null
            key == "category" -> categories += value.takeIf { ACTION_RE.matches(it) } ?: return null
            // Intent's URI syntax writes a type's "/" as "|", and reads both.
            key == "type" -> type = value.replace('|', '/').takeIf { TYPE_RE.matches(it) } ?: return null
            key == "package" -> pkg = value.takeIf { PKG_RE.matches(it) } ?: return null
            key == "component" -> component = parseIntentComponent(value) ?: return null
            key == "data" -> data = value
            key == "scheme" -> scheme = value.takeIf { SCHEME_RE.matches(it) } ?: return null
            key == "launchFlags" ->
                flags = value.takeIf { FLAGS_RE.matches(it) }?.substring(2)?.toLong(16)?.toInt() ?: return null
            // Another app's component to open in place of this one, and a way around every check above.
            key == "SEL" -> return null
            key.length > 2 && key[1] == '.' && key[0] in EXTRA_KINDS ->
                extras += IntentExtra(key.substring(2), key[0], value)
            else -> {} // a key or an extra kind Vulcan doesn't carry: dropped, the rest still opens the app
        }
    }
    val uri =
        when {
            data.isNotEmpty() -> data
            head.isEmpty() -> if (scheme.isEmpty()) "" else "$scheme:"
            // "intent://host/path#Intent;scheme=x;end": the scheme names what the head is an address of.
            head.startsWith("//") -> if (scheme.isEmpty()) return null else "$scheme:$head"
            else -> head
        }
    if (uri.isNotEmpty()) {
        val m = URI_SCHEME_RE.matchEntire(uri) ?: return null
        if (m.groupValues[1].lowercase(Locale.ROOT) in BLOCKED_SCHEMES) return null
    }
    if (selfPackage.isNotEmpty() && (pkg == selfPackage || component?.packageName == selfPackage)) return null
    // Nothing to open: an intent with no action, address, package or component would open whatever it is sent to.
    if (action.isEmpty() && uri.isEmpty() && pkg.isEmpty() && component == null) return null
    return IntentUri(
        action,
        uri,
        type,
        pkg,
        component,
        categories.distinct(),
        sanitizeIntentFlags(flags),
        extras.take(16),
    )
}

/** The Intent URI in a "uri:" action [code]; null when it isn't one, or can't be used safely. */
fun intentUriAction(code: String, selfPackage: String = ""): IntentUri? =
    if (code.startsWith(URI_ACTION)) parseIntentUri(code.removePrefix(URI_ACTION), selfPackage) else null

/** User-typed [raw] as a "uri:" action code, or null when it can't be used (see [parseIntentUri]). */
fun intentUriCode(raw: String, selfPackage: String = ""): String? =
    raw.trim().takeIf { parseIntentUri(it, selfPackage) != null }?.let { URI_ACTION + it }

/** Flags a custom Intent URI keeps: the ones that say how the app opens, and none that carry data with them. */
private val FLAGS_KEPT =
    Intent.FLAG_ACTIVITY_NEW_TASK or
        Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
        Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
        Intent.FLAG_ACTIVITY_CLEAR_TOP or
        Intent.FLAG_ACTIVITY_SINGLE_TOP or
        Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
        Intent.FLAG_ACTIVITY_NO_HISTORY

/**
 * [flags] without what a stored URI has no business in: the URI grants (`FLAG_GRANT_READ_URI_PERMISSION`,
 * `FLAG_GRANT_WRITE_URI_PERMISSION`, `FLAG_GRANT_PERSISTABLE_URI_PERMISSION`, `FLAG_GRANT_PREFIX_URI_PERMISSION`) would
 * hand another app a file it can't otherwise read, and a receiver flag would turn an activity start into a broadcast.
 */
fun sanitizeIntentFlags(flags: Int) = flags and FLAGS_KEPT

/** A short name for [uri]: its class, its address, its package or its action, whichever says the most. */
fun intentUriLabel(uri: IntentUri): String {
    val label =
        when {
            uri.component != null -> uri.component.className.substringAfterLast('.').substringAfterLast('$')
            uri.data.isNotEmpty() -> uri.data.substringAfter("://", uri.data).trimEnd('/')
            uri.packageName.isNotEmpty() -> uri.packageName
            else -> uri.action.substringAfterLast('.')
        }
    return label.ifEmpty { uri.packageName.ifEmpty { uri.action } }
}

/** `pkg/cls` (the class also `.Cls`) as its full component, or null when it isn't one. */
private fun parseIntentComponent(value: String): IntentComponent? {
    val slash = value.indexOf('/')
    if (slash <= 0 || slash >= value.lastIndex) return null
    val pkg = value.substring(0, slash)
    val rawCls = value.substring(slash + 1)
    if (!PKG_RE.matches(pkg) || !CLS_RE.matches(rawCls)) return null
    return IntentComponent(pkg, if (rawCls.startsWith(".")) pkg + rawCls else rawCls)
}
