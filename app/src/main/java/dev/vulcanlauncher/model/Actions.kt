package dev.vulcanlauncher.model

import dev.vulcanlauncher.R
import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Launcher actions, used by gestures, the home button, icon swipe actions and action shortcuts. Parameterised forms:
 * "page:N" (0-based page), "app:pkg/cls/user", "shortcut:pkg/id/user" (an app shortcut), "url:https://…" (a
 * website, #165) and "uri:…" (a custom Intent URI, #295).
 */
/** One launcher action: the [code] that is stored, its name, and its [symbol] on an action shortcut. */
class Action(val code: String, val name: Int, val symbol: String)

/** Every action, in the order pickers list them. A new one also needs its branch in HomeMenus.perform. */
val ACTION_LIST =
    listOf(
        Action("none", R.string.action_none, "close"),
        Action("drawer", R.string.action_drawer, "apps"),
        Action("now", R.string.action_now, "sun"),
        Action("notifications", R.string.action_notifications, "notifications"),
        Action("quicksettings", R.string.action_quicksettings, "settings"),
        Action("togglebar", R.string.action_togglebar, "notifications"),
        Action("recents", R.string.action_recents, "recents"),
        Action("defaultpage", R.string.action_defaultpage, "home"),
        Action("previews", R.string.action_previews, "carousel"),
        Action("toggledock", R.string.action_toggledock, "dock"),
        Action("search", R.string.action_search, "search"),
        Action("voice", R.string.action_voice, "mic"),
        Action("assistant", R.string.action_assistant, "sparkle"),
        Action("lock", R.string.action_lock, "lock"),
        Action("power", R.string.action_power, "power"),
        Action("settings", R.string.action_settings, "settings"),
        Action("homemenu", R.string.action_homemenu, "more"),
        Action("widgets", R.string.action_widgets, "widgets"),
        Action("wallpaper", R.string.action_wallpaper, "image"),
        Action("torch", R.string.action_torch, "flashlight"),
        Action("locklayout", R.string.action_locklayout, "lock"),
        Action("work", R.string.action_work, "person"),
        Action("private", R.string.action_private, "lock"),
        Action("homesettings", R.string.default_home, "home"),
    )
val ACTIONS = ACTION_LIST.map { it.code }
val ACTION_NAMES = ACTION_LIST.map { it.name }
val ACTION_SYMBOLS = ACTION_LIST.associate { it.code to it.symbol }

/**
 * Display name for an action code; [text] reads a string resource with format arguments, [appLabel] resolves "app:"
 * codes.
 */
fun actionName(code: String, text: (Int, Array<Any>) -> String, appLabel: (String) -> String? = { null }): String =
    when {
        code.startsWith("page:") ->
            text(R.string.action_jump_to_page, arrayOf((code.removePrefix("page:").toIntOrNull() ?: 0) + 1))
        code == "folder" -> text(R.string.action_open_folder, arrayOf())
        code == "first" -> text(R.string.action_first_in_folder, arrayOf())
        code.startsWith("app:") ->
            text(
                R.string.action_open_app,
                arrayOf(appLabel(code.removePrefix("app:")) ?: text(R.string.action_app_fallback, arrayOf())),
            )
        code.startsWith("shortcut:") -> appLabel(code) ?: text(R.string.app_shortcut, arrayOf())
        code.startsWith(LEGACY_INTENT) -> text(R.string.app_shortcut, arrayOf())
        code.startsWith("url:") ->
            urlAction(code)?.let { text(R.string.action_open_url, arrayOf(urlLabel(it))) }
                ?: text(R.string.open_website_item, arrayOf())
        code.startsWith(URI_ACTION) ->
            intentUriAction(code)?.let { text(R.string.action_open_intent, arrayOf(intentUriLabel(it))) }
                ?: text(R.string.intent_uri_item, arrayOf())
        else -> text(ACTION_NAMES.getOrElse(ACTIONS.indexOf(code)) { ACTION_NAMES[0] }, arrayOf())
    }

/**
 * Whether a folder's swipe opens it (and a tap then opens its first app). Its own swipe action wins: "folder" opens it,
 * any other action replaces it; "" follows the global Swipe to open setting.
 */
fun folderSwipeOpens(swipe: String, global: Boolean) = swipe == "folder" || swipe.isEmpty() && global

fun shortcutCode(pkg: String, id: String, user: Long) = "shortcut:$pkg/$id/$user"

/** A pre-Android 8 shortcut's action: "intent:" and the Intent.toUri(0) of what its app returned (#260). */
const val LEGACY_INTENT = "intent:"

fun legacyIntentCode(code: String) = code.startsWith("$LEGACY_INTENT#Intent;") && code.endsWith(";end")

/** "shortcut:pkg/id/user" as (package, shortcut id, user serial); the id may itself hold "/". */
fun shortcutAction(code: String): Triple<String, String, Long>? {
    val s = code.removePrefix("shortcut:").takeIf { it != code && it.count { c -> c == '/' } >= 2 } ?: return null
    val pkg = s.substringBefore('/')
    val id = s.substringAfter('/').substringBeforeLast('/')
    val user = s.substringAfterLast('/').toLongOrNull() ?: return null
    return if (pkg.isEmpty() || id.isEmpty()) null else Triple(pkg, id, user)
}

/**
 * Validates and extracts the `http://` or `https://` URL from a `"url:<url>"` action code (#165). Rejects non-web
 * schemes (`javascript:`, `file:`, `intent:`), whitespace, or missing hostnames.
 */
fun urlAction(code: String): String? {
    if (!code.startsWith("url:")) return null
    val raw = code.removePrefix("url:").trim()
    if (raw.isEmpty() || raw.any(Char::isWhitespace)) return null
    val lower = raw.lowercase(Locale.ROOT)
    // Android matches an intent's scheme by case, so "HTTPS://…" would find no browser: the scheme is kept lowercase.
    val scheme =
        when {
            lower.startsWith("https://") -> "https://"
            lower.startsWith("http://") -> "http://"
            else -> return null
        }
    val rest = raw.substring(scheme.length)
    val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
    if (authority.isEmpty() || authority.startsWith('.') || authority.endsWith('.')) return null
    val host =
        if (authority.startsWith('[')) {
            val close = authority.indexOf(']')
            if (close <= 1) return null
            val portPart = authority.substring(close + 1)
            if (
                portPart.isNotEmpty() &&
                    (!portPart.startsWith(':') || portPart.length == 1 || !portPart.substring(1).all(Char::isDigit))
            )
                return null
            authority.substring(0, close + 1)
        } else {
            val colon = authority.indexOf(':')
            if (colon >= 0) {
                val port = authority.substring(colon + 1)
                if (port.isEmpty() || !port.all(Char::isDigit)) return null
                authority.substring(0, colon)
            } else authority
        }
    return if (host.isNotEmpty() && !host.startsWith('.') && !host.endsWith('.')) scheme + rest else null
}

/** Normalizes user-typed website input into a valid `http://` or `https://` URL, prepending `https://` if needed. */
fun normalizeUrlInput(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.any(Char::isWhitespace)) return null
    val hasNonPortScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:(?!\\d+(?:[/?#]|$))").containsMatchIn(trimmed)
    val withScheme = if (hasNonPortScheme) trimmed else "https://$trimmed"
    return urlAction("url:$withScheme")
}

/** Compact display label for a URL action (host + path without scheme or trailing slash). */
fun urlLabel(url: String): String =
    url.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/').ifEmpty { url }

/**
 * Shortcut ids to keep pinned, by (package, user serial): those on home, in folders and in the app drawer ([drawer],
 * the ones that live there instead of on home, #243), and those an action opens ([codes]: gesture and home button
 * settings; icon swipes are read from [items]). Android drops a pinned-only shortcut (Direct dial) once no launcher
 * pins it.
 */
fun pinsByApp(
    items: List<Item>,
    codes: Collection<String>,
    drawer: List<Item> = emptyList(),
): Map<Pair<String, Long>, List<String>> {
    val all = items + items.flatMap { it.children } + drawer
    val placed = all.filter { it.isShortcut }.map { Triple(it.pkg, it.shortcutId, it.user) }
    val opened = (codes + all.flatMap { listOf(it.swipe, it.swipeDown, it.action) }).mapNotNull(::shortcutAction)
    return (placed + opened).groupBy({ it.first to it.third }, { it.second }).mapValues { it.value.distinct() }
}

fun android.content.Context.actionName(code: String, appLabel: (String) -> String? = { null }) =
    actionName(code, { id, args -> getString(id, *args) }, appLabel)

val GESTURE_KEYS =
    listOf(
        "g_swipeUp",
        "g_swipeDown",
        "g_swipeUp2",
        "g_swipeDown2",
        "g_swipeLeft",
        "g_swipeRight",
        "g_doubleTap",
        "g_doubleTapUp",
        "g_doubleTapDown",
        "g_pinchIn",
        "g_pinchOut",
        "g_rotateCw",
        "g_rotateCcw",
    )

/** Whether a gesture or the home button is set to Toggle dock; [action] reads a setting. */
fun togglesDock(action: (String) -> String) = (GESTURE_KEYS + "homeButton").any { action(it) == "toggledock" }

val GESTURE_NAMES =
    listOf(
        R.string.gesture_swipeup,
        R.string.gesture_swipedown,
        R.string.gesture_swipeup2,
        R.string.gesture_swipedown2,
        R.string.gesture_swipeleft,
        R.string.gesture_swiperight,
        R.string.gesture_doubletap,
        R.string.gesture_doubletapup,
        R.string.gesture_doubletapdown,
        R.string.gesture_pinchin,
        R.string.gesture_pinchout,
        R.string.gesture_rotatecw,
        R.string.gesture_rotateccw,
    )
val GESTURE_DEFAULTS =
    listOf(
        "drawer",
        "notifications",
        "none",
        "quicksettings",
        "none",
        "now",
        "none",
        "none",
        "none",
        "previews",
        "none",
        "none",
        "none",
    )

/** How far (dp) two fingers must move, together or against each other, before it is a gesture (#160). */
const val TWO_FINGER_MOVE_DP = 32f

/**
 * Classifies a finished two-finger gesture from the start and end positions of both fingers (px), returning a gesture
 * name without the "g_" prefix, or null when nothing clear happened. It compares distances, never only a ratio or an
 * angle, which fingers close together reach by drifting (#160): how far the fingers went the same way against how far
 * they moved relative to each other, and of that, how much turned the pair against how much changed the gap. [minMove]
 * is the least of any of them that counts. Screen coordinates (y grows downward), so a positive angle change is
 * clockwise.
 */
fun twoFingerGesture(
    ax0: Float,
    ay0: Float,
    bx0: Float,
    by0: Float,
    ax1: Float,
    ay1: Float,
    bx1: Float,
    by1: Float,
    minMove: Float,
): String? {
    val ax = ax1 - ax0
    val ay = ay1 - ay0
    val bx = bx1 - bx0
    val by = by1 - by0
    // How far both went the same way along one axis: the lesser finger's travel, none if they went opposite ways or one
    // stayed put. So a pinch or a rotation about a still finger has none.
    fun same(p: Float, q: Float) = if (p * q > 0) minOf(abs(p), abs(q)) else 0f
    val vertical = same(ay, by)
    val together = hypot(same(ax, bx), vertical)
    val apart = hypot(bx - ax, by - ay)
    // Further together than against each other: a swipe up or down, or nothing. Never a pinch or a rotation.
    if (together >= minMove && together >= apart)
        return when {
            vertical < minMove || abs(ay + by) <= abs(ax + bx) -> null
            ay < 0 -> "swipeUp2"
            else -> "swipeDown2"
        }
    val d0 = hypot(bx0 - ax0, by0 - ay0)
    val d1 = hypot(bx1 - ax1, by1 - ay1)
    val gap = abs(d1 - d0)
    // apart² = gap² + turning²: the part of the relative movement that turned the pair instead of changing the gap.
    val turning = sqrt(maxOf(0f, apart * apart - gap * gap))
    var turn = (atan2(by1 - ay1, bx1 - ax1) - atan2(by0 - ay0, bx0 - ax0)) * 180 / PI.toFloat()
    if (turn > 180) turn -= 360
    if (turn < -180) turn += 360
    return when {
        abs(turn) > 35 && turning >= minMove && turning >= gap -> if (turn > 0) "rotateCw" else "rotateCcw"
        gap >= minMove && d1 < d0 * 0.7f -> "pinchIn"
        gap >= minMove && d1 > d0 * 1.4f -> "pinchOut"
        else -> null
    }
}

val NIGHT_MODES = listOf("off", "on", "system", "schedule", "sun")
val NIGHT_MODE_NAMES =
    listOf(
        R.string.night_off,
        R.string.night_on,
        R.string.night_system,
        R.string.night_schedule,
        R.string.night_sun,
    )

/**
 * Local sunrise and sunset in hours (e.g. 6.5 = 06:30) for a day of the year, computed offline with the NOAA
 * approximation. Null during polar day or night.
 */
fun sunTimes(lat: Double, lon: Double, dayOfYear: Int, utcOffsetHours: Double): Pair<Double, Double>? {
    val g = 2 * Math.PI / 365 * (dayOfYear - 1 + 0.5)
    val eq =
        229.18 *
            (0.000075 + 0.001868 * Math.cos(g) -
                0.032077 * Math.sin(g) -
                0.014615 * Math.cos(2 * g) -
                0.040849 * Math.sin(2 * g))
    val decl =
        0.006918 - 0.399912 * Math.cos(g) + 0.070257 * Math.sin(g) - 0.006758 * Math.cos(2 * g) +
            0.000907 * Math.sin(2 * g) - 0.002697 * Math.cos(3 * g) + 0.00148 * Math.sin(3 * g)
    val la = Math.toRadians(lat)
    val cosHa = Math.cos(Math.toRadians(90.833)) / (Math.cos(la) * Math.cos(decl)) - Math.tan(la) * Math.tan(decl)
    if (cosHa !in -1.0..1.0) return null
    val ha = Math.toDegrees(Math.acos(cosHa))
    fun local(min: Double) = ((min / 60 + utcOffsetHours) % 24 + 24) % 24
    return local(720 - 4 * (lon + ha) - eq) to local(720 - 4 * (lon - ha) - eq)
}

/** Night between sunset and sunrise; [hour] is fractional local time. Handles sunset wrapping past midnight. */
fun isNightSun(hour: Double, sun: Pair<Double, Double>) =
    if (sun.first <= sun.second) hour < sun.first || hour >= sun.second else hour >= sun.second && hour < sun.first

val SEARCH_ENGINES = listOf("browser", "google", "duckduckgo", "bing", "startpage", "ecosia", "brave")
val SEARCH_ENGINE_NAMES =
    listOf(
        R.string.engine_browser,
        R.string.engine_google,
        R.string.engine_duckduckgo,
        R.string.engine_bing,
        R.string.engine_startpage,
        R.string.engine_ecosia,
        R.string.engine_brave,
    )

/** URL for a web search, or null for "hand the query to the default web search app". */
fun searchUrl(engine: String, q: String): String? {
    val e = java.net.URLEncoder.encode(q, "UTF-8")
    return when (engine) {
        "google" -> "https://www.google.com/search?q=$e"
        "duckduckgo" -> "https://duckduckgo.com/?q=$e"
        "bing" -> "https://www.bing.com/search?q=$e"
        "startpage" -> "https://www.startpage.com/do/search?q=$e"
        "ecosia" -> "https://www.ecosia.org/search?q=$e"
        "brave" -> "https://search.brave.com/search?q=$e"
        else -> searchTemplate(engine)?.replace("%s", e)
    }
}

/** A custom engine, "url:<web address with %s for the query>", as its address; null when it isn't one. */
fun searchTemplate(engine: String): String? = urlAction(engine)?.takeIf { "%s" in it }

/** Is it night at [minute] after midnight? A schedule from [start] to [end] (minutes) may wrap past midnight. */
fun isNight(mode: NightMode, minute: Int, start: Int, end: Int, systemNight: Boolean) =
    when (mode) {
        NightMode.ON -> true
        NightMode.SYSTEM -> systemNight
        NightMode.SCHEDULE -> if (start <= end) minute in start until end else minute >= start || minute < end
        NightMode.OFF,
        NightMode.SUN -> false // sunset to sunrise is decided by isNightSun
    }

/** [DrawerSort]'s keys, in the settings' order (a literal: tools/ui-test/gen_settings.py reads it). */
val SORTS = listOf("az", "za", "installed", "used", "manual")
val SORT_NAMES =
    listOf(
        R.string.sort_az,
        R.string.sort_za,
        R.string.sort_installed,
        R.string.sort_used,
        R.string.sort_manual,
    )

/** One drawer entry's sort facts. [rank]: its place in the arranged order; apps never arranged go after, A–Z. */
class SortKey(val label: String, val installed: Long, val launches: Int, val rank: Int = Int.MAX_VALUE)

private class LocaleSort(val collator: Collator, val ownScript: Character.UnicodeScript?)

private val localeSorts = java.util.concurrent.ConcurrentHashMap<Locale, LocaleSort>()

private val ASCII_UPPER = Array(26) { ('A' + it).toString() }

private fun firstLetterScript(s: String): Character.UnicodeScript? {
    for (i in 0 until s.length) {
        val ch = s[i]
        if (ch.isLetter()) return Character.UnicodeScript.of(ch.code)
    }
    return null
}

private fun localeSort(locale: Locale): LocaleSort =
    localeSorts.getOrPut(locale) {
        val c = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
        LocaleSort(c, firstLetterScript(locale.getDisplayLanguage(locale)))
    }

internal fun primaryCollator(locale: Locale): Collator =
    localeSort(locale).collator.let { c -> synchronized(c) { c.clone() as Collator } }

internal fun ownScript(locale: Locale): Character.UnicodeScript? = localeSort(locale).ownScript

internal fun isForeignScript(s: String, own: Character.UnicodeScript?): Boolean {
    if (own == null) return false
    val sc = firstLetterScript(s)
    return sc != null && sc != own
}

/**
 * Label order in the system language: Ä sorts with A in German, Ё with Е in Russian; case and accents are ignored.
 * Labels in the language's own script come first (Russian: Банк before Catima).
 */
fun labelOrder(locale: Locale = Locale.getDefault()): Comparator<String> {
    val c = primaryCollator(locale)
    val own = ownScript(locale)
    return Comparator { x, y ->
        val fx = isForeignScript(x, own)
        val fy = isForeignScript(y, own)
        if (fx != fy) if (fx) 1 else -1 else c.compare(x, y)
    }
}

/**
 * The drawer's index letter for a label: its first letter, or "#". Accents go where the language sorts the letter with
 * its plain one (German Ä → A, Ё → Е), and stay where it's a letter of its own ([locale] Swedish: Ö, after Z), so the
 * letters come in the same order as [labelOrder] puts the labels.
 */
fun indexLetter(label: String, locale: Locale = Locale.getDefault()): String {
    if (label.isEmpty()) return "#"
    val first = label[0]
    if (first in 'A'..'Z') return ASCII_UPPER[first - 'A']
    if (first in 'a'..'z') {
        if (first == 'i' && (locale.language == "tr" || locale.language == "az")) return "İ"
        return ASCII_UPPER[first - 'a']
    }
    if (!first.isLetter()) return "#"
    // Upper case in the language: Turkish i is İ, a letter of its own.
    val c = first.toString().uppercase(locale).take(1)
    val plain = Normalizer.normalize(c, Normalizer.Form.NFD).first().toString()
    if (plain == c) return c // most labels: no accent, no collator to make
    val primary = primaryCollator(locale)
    return if (primary.compare(c, plain) == 0) plain else c
}
