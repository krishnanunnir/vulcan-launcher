package dev.vulcanlauncher.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.home.REQ_PERMISSION
import dev.vulcanlauncher.home.granted
import dev.vulcanlauncher.model.Choice
import dev.vulcanlauncher.model.LEGACY_INTENT
import dev.vulcanlauncher.model.LOOKS
import dev.vulcanlauncher.model.URI_ACTION
import dev.vulcanlauncher.model.accepts
import dev.vulcanlauncher.model.actionName
import dev.vulcanlauncher.model.choiceValueName
import dev.vulcanlauncher.model.isSchedule
import dev.vulcanlauncher.model.normalizeSettingValue
import dev.vulcanlauncher.model.scheduleName
import dev.vulcanlauncher.model.searchIconsOf
import dev.vulcanlauncher.model.takesAlpha
import dev.vulcanlauncher.ui.COLOR_ROLES
import dev.vulcanlauncher.ui.SURFACE_ROLES
import dev.vulcanlauncher.ui.colorKey
import java.util.Base64
import org.json.JSONObject
import org.json.JSONTokener

private const val DESIGNER = "https://vulcanlauncher.dev/design/"
private const val MAX_PAYLOAD = 8192
private val styleUrl = Regex("https://vulcanlauncher\\.dev/design/?#s=([A-Za-z0-9_-]+)")
private val hexRgb = Regex("#[0-9a-fA-F]{6}")
private val hexArgb = Regex("#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})")

/** Only the Now surface role allows alpha (matching [ColorEditor]); all other custom palette roles must be opaque. */
private fun validCustomHex(key: String, value: String): Boolean =
    (if (key == "c_now" || key == "cn_now") hexArgb else hexRgb).matches(value)

/** All Day (`c_*`) and Night (`cn_*`) custom palette role keys carried in Style Links. */
private val CUSTOM_COLOR_KEYS: List<Triple<String, Int, Boolean>> =
    (COLOR_ROLES + SURFACE_ROLES).flatMap { (role, title) ->
        listOf(Triple(colorKey(role, false), title, false), Triple(colorKey(role, true), title, true))
    }

private val CUSTOM_COLOR_BY_KEY: Map<String, Pair<Int, Boolean>> = CUSTOM_COLOR_KEYS.associate { (k, title, dark) ->
    k to (title to dark)
}

/** Counts how many portable settings differ from their defaults and would be encoded in [styleLink]. */
fun shareableStyleCount(value: (Choice) -> String, customColor: (String) -> String?): Int =
    LOOKS.count { choice -> value(choice).let { v -> v != choice.default && choice.shareable(v) } } +
        CUSTOM_COLOR_KEYS.count { (k, _, _) -> customColor(k)?.let { validCustomHex(k, it) } == true }

/** A Designer #s link holds a UTF-8 JSON object encoded as unpadded URL-safe Base64. */
fun styleLink(value: (Choice) -> String, customColor: (String) -> String?): String {
    val settings = JSONObject()
    for (choice in LOOKS) {
        val v = value(choice)
        if (v != choice.default && choice.shareable(v)) settings.put(choice.key, v)
    }
    for ((k, _, _) in CUSTOM_COLOR_KEYS) {
        val v = customColor(k)
        if (v != null && validCustomHex(k, v)) settings.put(k, v)
    }
    return DESIGNER + "#s=" + Base64.getUrlEncoder().withoutPadding().encodeToString(settings.toString().toByteArray())
}

/**
 * Only portable, recognised settings can be shared or applied. App and shortcut actions carry a device's profile ID,
 * and a custom Intent URI names components only the phone it was written on has. A colour is opaque #RRGGBB, unless the
 * colour editor lets it be see-through.
 */
private fun Choice.shareable(value: String) =
    !value.startsWith("app:") &&
        !value.startsWith("shortcut:") &&
        !value.startsWith(LEGACY_INTENT) &&
        (key == "searchEngine" || !value.startsWith("url:")) &&
        !value.startsWith(URI_ACTION) &&
        (!value.startsWith("#") || value.length == 7 || (takesAlpha && value.length == 9)) &&
        accepts(value)

/** Null means an unreadable link; an empty map is a readable link with no supported changes. Never fetches the URL. */
fun readStyleLink(text: String): Map<String, String>? {
    val url = text.trim()
    if (url.length > DESIGNER.length + 3 + MAX_PAYLOAD) return null
    val payload = styleUrl.matchEntire(url)?.groupValues?.get(1) ?: return null
    if (payload.length > MAX_PAYLOAD) return null
    val settings =
        runCatching {
            val bytes = Base64.getUrlDecoder().decode(payload)
            val parser = JSONTokener(bytes.decodeToString(throwOnInvalidSequence = true))
            (parser.nextValue() as? JSONObject)?.takeIf { parser.nextClean() == '\u0000' }
        }
            .getOrNull() ?: return null
    return LinkedHashMap<String, String>().apply {
        for (choice in LOOKS) {
            val value =
                normalizeSettingValue(
                    choice.key,
                    when (val raw = settings.opt(choice.key)) {
                        true -> "on"
                        false -> "off"
                        is String,
                        is Number -> raw.toString()
                        else -> continue
                    },
                )
            if (choice.shareable(value)) put(choice.key, value)
        }
        for ((k, _, _) in CUSTOM_COLOR_KEYS) {
            val raw = (settings.opt(k) as? String)?.trim() ?: continue
            if (validCustomHex(k, raw)) put(k, raw)
        }
    }
}

internal fun SettingsActivity.copyStyleLink(url: String) {
    getSystemService(ClipboardManager::class.java)
        .setPrimaryClip(ClipData.newPlainText(getString(R.string.share_style_link), url))
    if (Build.VERSION.SDK_INT < 33) toast(R.string.copied)
}

internal fun SettingsActivity.sendStyleLink(url: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
    runCatching { startActivity(Intent.createChooser(send, getString(R.string.share_style_link))) }
        .onFailure { toast(R.string.no_app_handles) }
}

/**
 * Validates [raw] as a style link, computes its diff against current [looks], and opens the per-setting confirmation
 * dialog. Calls [onInvalid] on malformed input and [onProceed] before showing the review dialog (so a caller sheet can
 * dismiss itself).
 */
internal fun SettingsActivity.reviewStyleLink(
    raw: String,
    onInvalid: (String) -> Unit,
    onProceed: () -> Unit,
) {
    val settings = readStyleLink(raw)
    if (settings == null) {
        onInvalid(getString(R.string.apply_style_invalid))
        return
    }
    onProceed()
    val changes = settings.filter { (key, value) ->
        val cur = if (key in CUSTOM_COLOR_BY_KEY) looks.raw(key).orEmpty() else looks.str(key)
        !cur.equals(value, ignoreCase = value.startsWith("#"))
    }
    if (changes.isEmpty()) {
        toast(R.string.apply_style_no_changes)
        return
    }
    dialog()
        .setTitle(R.string.apply_style_link)
        // Each change by name: a link from anyone can change the grid, orientation or gestures, not just colours.
        .setMessage(
            resources.getQuantityString(R.plurals.apply_style_confirm, changes.size, changes.size) +
                "\n\n" +
                changes.entries.joinToString("\n") { (k, v) ->
                    CUSTOM_COLOR_BY_KEY[k]?.let { (roleTitle, dark) ->
                        val mode = getString(if (dark) R.string.night_dark_label else R.string.night_day_label)
                        return@joinToString "${getString(roleTitle)} ($mode): $v"
                    }
                    LOOKS.first { it.key == k }
                        .let { c ->
                            val shown =
                                when {
                                    c.key == "searchIcons" -> {
                                        val (logo, buttons) = searchIconsOf(v)
                                        val logoName =
                                            when (logo) {
                                                "search" -> getString(R.string.search_logo_search)
                                                "vulcan" -> getString(R.string.app_name)
                                                else -> getString(R.string.none)
                                            }
                                        val parts =
                                            ArrayList<String>().apply {
                                                add(logoName)
                                                buttons.forEach { add(actionName(it, home.repo::appLabel)) }
                                            }
                                        parts.joinToString(" · ")
                                    }
                                    c.action -> actionName(v, home.repo::appLabel)
                                    c.isSchedule -> scheduleName(v) ?: v
                                    else -> choiceValueName(c, v)
                                }
                            "${getString(c.title)}: $shown"
                        }
                },
        )
        .setPositiveButton(R.string.apply_style_apply) { _, _ ->
            looks.applyStyle(changes)
            changed()
            toast(R.string.apply_style_done)
            val perms =
                ArrayList<String>()
                    .apply {
                        if (changes["contactSearch"] == "on" || changes["nowContacts"] == "on")
                            add(android.Manifest.permission.READ_CONTACTS)
                        if (changes["nowCalendar"] == "on" || changes["calendarSearch"] == "on")
                            add(android.Manifest.permission.READ_CALENDAR)
                        if (changes["nightMode"] == "sun") add(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                    }
                    .filterNot(::granted)
            if (perms.isNotEmpty()) requestPermissionsSafely(perms.toTypedArray(), REQ_PERMISSION)
            if (
                changes["hideClock"].let { it == "on" || it == "page" } &&
                    !granted(android.Manifest.permission.WRITE_SECURE_SETTINGS)
            )
                dialog()
                    .setTitle(R.string.setup_needed)
                    .setMessage(getString(R.string.hide_clock_help, packageName))
                    .setPositiveButton(R.string.ok, null)
                    .show()
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}
