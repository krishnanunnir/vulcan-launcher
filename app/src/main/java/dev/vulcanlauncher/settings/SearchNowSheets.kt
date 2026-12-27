package dev.vulcanlauncher.settings

import android.Manifest
import android.view.View
import android.widget.LinearLayout
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.applyChoice
import dev.vulcanlauncher.home.NOW_MEDIA_HIDDEN
import dev.vulcanlauncher.home.NOW_NOTES_HIDDEN
import dev.vulcanlauncher.home.csv
import dev.vulcanlauncher.home.granted
import dev.vulcanlauncher.model.choiceName
import dev.vulcanlauncher.model.choiceOf
import dev.vulcanlauncher.model.normalizeUrlInput
import dev.vulcanlauncher.model.searchTemplate
import dev.vulcanlauncher.panel
import dev.vulcanlauncher.ui.field
import dev.vulcanlauncher.ui.text
import kotlin.math.roundToInt

/**
 * Search and Now page settings UI (docs/SETTINGS-PATTERNS.md).
 *
 * - [searchEngineRow]: inline wrapping choice chips for all 7 search engines with AA-readable gating when Web search is
 *   turned off.
 * - [nowPage]: the page's switch, then what is on it and its privacy, both folded away while it's off.
 */
fun SettingsActivity.searchEngineRow(): View {
    val c = choiceOf("searchEngine")!!
    val webOn = looks.on("webSearch")
    // The last chip is a custom engine (Nova's custom search URL), named by its site once one is set.
    val custom = searchTemplate(looks[c])
    val options =
        c.values.indices.map { choiceName(c, it) } +
            (custom?.let { android.net.Uri.parse(it).host?.removePrefix("www.") } ?: getString(R.string.engine_custom))
    val chosen = if (custom != null) c.values.size else c.values.indexOf(looks[c]).coerceAtLeast(0)
    val gateNote = if (!webOn) text(getString(R.string.search_engine_unused), 13f, m3.onSurfaceVariant) else null
    return wrappingChipsRow(
            title = getString(c.title),
            options = options,
            chosen = chosen,
            enabled = webOn,
            footer = gateNote,
        ) { i ->
            if (i < c.values.size) {
                applyChoice(c, c.values[i])
                changed(c.reload)
            } else
                askSearchTemplate(custom.orEmpty()) {
                    applyChoice(c, it)
                    changed(c.reload)
                }
        }
        .apply {
            tag = c.key
        }
}

/** Asks for a custom engine's web address, with %s where the query goes. One that can't be used stays to be fixed. */
private fun SettingsActivity.askSearchTemplate(current: String, onPicked: (String) -> Unit) {
    val input =
        field(current, getString(R.string.engine_custom_hint)).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setSelection(length())
        }
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (24 * dp).roundToInt()
            setPadding(p, (12 * dp).roundToInt(), p, (4 * dp).roundToInt())
            addView(input, LinearLayout.LayoutParams(-1, -2))
            addView(
                text(getString(R.string.engine_custom_info), 13f, m3.onSurfaceVariant),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = (8 * dp).roundToInt() },
            )
        }
    val d =
        sheet()
            .setTitle(R.string.engine_custom_title)
            .setView(box)
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel, null)
            .show()
    d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val code = "url:" + normalizeUrlInput(input.text.toString())
        if (searchTemplate(code) == null) toast(getString(R.string.engine_custom_invalid))
        else {
            d.dismiss()
            onPicked(code)
        }
    }
}

fun SettingsActivity.nowPage(list: LinearLayout) {
    fun toggle(key: String, summary: Int? = null): View {
        val c = choiceOf(key)!!
        return sheetToggle(
                title = getString(c.title),
                summary = summary?.let(::getString),
                checked = looks.on(key),
            ) { on ->
                applyChoice(c, if (on) "on" else "off")
                refresh()
            }
            .apply { tag = key }
    }
    /** What a section that needs [permission] says: that it's missing once it's on, else that it will ask. */
    fun access(key: String, permission: String, missing: Int): Int? =
        if (granted(permission)) null else if (looks.on(key)) missing else choiceOf(key)!!.info

    val on = looks.on("nowPage")
    panel(
        list,
        null,
        listOf(toggle("nowPage", if (on) R.string.now_page_on_info else R.string.now_page_off_note), colorsLink()),
    )
    if (!on) return

    val notes = store.data.getString(NOW_NOTES_HIDDEN, null) != "on"
    val max = choiceOf("nowAgendaMax")!!
    panel(
        list,
        getString(R.string.sec_now_on_page),
        listOfNotNull(
            toggle("nowClock", R.string.now_clock_date_summary),
            toggle(
                "nowCalendar",
                access("nowCalendar", Manifest.permission.READ_CALENDAR, R.string.now_agenda_summary_perm),
            ),
            if (looks.on("nowCalendar")) toggle("nowAgendaStrip") else null,
            if (looks.on("nowCalendar"))
                segmentedRow(getString(max.title), max.shown, max.values.indexOf(looks[max])) {
                        applyChoice(max, max.values[it])
                        refresh()
                    }
                    .apply { tag = max.key }
            else null,
            toggle("nowMedia", R.string.set_nowMedia_info),
            hiddenMediaRow(true),
            sheetToggle(
                    title = getString(R.string.now_notes_bookmarks),
                    summary = getString(R.string.now_notes_summary_on),
                    checked = notes,
                ) { show ->
                    store.edit {
                        if (show) data.remove(NOW_NOTES_HIDDEN) else data.putString(NOW_NOTES_HIDDEN, "on")
                    }
                    refresh()
                }
                .apply { tag = "nowNotes" },
            toggle(
                "nowContacts",
                access("nowContacts", Manifest.permission.READ_CONTACTS, R.string.now_contacts_perm_missing),
            ),
            toggle("nowApps"),
        ),
    )
    list.addView(
        text(getString(R.string.now_cards_info), 13f, m3.onSurfaceVariant).apply {
            setPaddingRelative(
                (32 * dp).roundToInt(),
                (6 * dp).roundToInt(),
                (24 * dp).roundToInt(),
                (4 * dp).roundToInt(),
            )
            tag = "@nowCards"
        },
    )
    panel(
        list,
        getString(R.string.sec_now_privacy),
        listOf(toggle("nowPrivacy", R.string.set_nowPrivacy_info)),
    )
}

/** Apps the media card was told not to show (from its hold menu), as chips: a tap shows that app's media again. */
private fun SettingsActivity.hiddenMediaRow(enabled: Boolean): View? {
    val hidden = csv(store.data.getString(NOW_MEDIA_HIDDEN, null))
    if (hidden.isEmpty()) return null
    val names = hidden.map { pkg ->
        runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }
            .getOrDefault(pkg)
    }
    val footer = text(getString(R.string.now_media_hidden_info), 13f, m3.onSurfaceVariant)
    return wrappingChipsRow(getString(R.string.now_media_hidden), names, -1, enabled, footer) { i ->
        store.edit { data.putString(NOW_MEDIA_HIDDEN, (hidden - hidden[i]).joinToString(",")) }
        refresh()
    }
}
