package dev.vulcanlauncher.settings

import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.applyChoice
import dev.vulcanlauncher.drawer.installedBrowsers
import dev.vulcanlauncher.home.GlyphIcon
import dev.vulcanlauncher.home.REQ_IMPORT_BOOKMARKS
import dev.vulcanlauncher.home.launch
import dev.vulcanlauncher.importer.readAtMost
import dev.vulcanlauncher.model.BookmarkItem
import dev.vulcanlauncher.model.CommandKind
import dev.vulcanlauncher.model.CustomSearchEngine
import dev.vulcanlauncher.model.NicknameEntry
import dev.vulcanlauncher.model.NoteItem
import dev.vulcanlauncher.model.SEARCH_ENGINES
import dev.vulcanlauncher.model.SearchCommand
import dev.vulcanlauncher.model.SearchConfig
import dev.vulcanlauncher.model.SearchEngineDef
import dev.vulcanlauncher.model.SearchScope
import dev.vulcanlauncher.model.choiceOf
import dev.vulcanlauncher.model.mergeBookmarks
import dev.vulcanlauncher.model.normalizeEngineTemplate
import dev.vulcanlauncher.model.normalizeUrlInput
import dev.vulcanlauncher.model.parseActivityTarget
import dev.vulcanlauncher.model.parseChromeBookmarksHtml
import dev.vulcanlauncher.model.parseCommandAliases
import dev.vulcanlauncher.model.resolveCommandUri
import dev.vulcanlauncher.model.urlLabel
import dev.vulcanlauncher.model.validateCommandTarget
import dev.vulcanlauncher.panel
import dev.vulcanlauncher.showPage
import dev.vulcanlauncher.ui.Toggle
import dev.vulcanlauncher.ui.field
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.pickList
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.readAsSwitch
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import java.util.Locale
import kotlin.math.roundToInt

/** Settings subpages under Search (Pattern #12 tonal icon-well CRUD subpages). */
const val SEARCH_ENGINES_PAGE = "SearchEngines"
const val SEARCH_ALIASES_PAGE = "SearchAliases"
const val SEARCH_NOTES_PAGE = "SearchBookmarksNotes"
const val SEARCH_COMMANDS_PAGE = "SearchCommands"

private const val MAX_BOOKMARKS_HTML_BYTES = 4L * 1024L * 1024L

fun SettingsActivity.searchEnginesLink() =
    listItem(
        symbol("globe", m3.onPrimaryContainer),
        getString(R.string.search_engines_page),
        getString(R.string.search_engines_page_info),
        tonalIcon = true,
    ) {
        showPage(SEARCH_ENGINES_PAGE)
    }

fun SettingsActivity.searchAliasesLink() =
    listItem(
        symbol("tag", m3.onPrimaryContainer),
        getString(R.string.search_aliases_page),
        getString(R.string.search_aliases_page_info),
        tonalIcon = true,
    ) {
        showPage(SEARCH_ALIASES_PAGE)
    }

fun SettingsActivity.searchNotesLink() =
    listItem(
        symbol("bookmark", m3.onPrimaryContainer),
        getString(R.string.search_notes_page),
        getString(R.string.search_notes_page_info),
        tonalIcon = true,
    ) {
        showPage(SEARCH_NOTES_PAGE)
    }

fun SettingsActivity.searchCommandsLink() =
    listItem(
        symbol("bolt", m3.onPrimaryContainer),
        getString(R.string.search_commands_page),
        getString(R.string.search_commands_page_info),
        tonalIcon = true,
    ) {
        showPage(SEARCH_COMMANDS_PAGE)
    }

private fun SettingsActivity.saveSearchConfigAndRefresh(config: SearchConfig) {
    store.saveSearchConfig(config)
    MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.drawerOrNull?.invalidate()
    refresh()
}

private fun SettingsActivity.primaryEngineKey(): String {
    val cur = looks.str("searchEngine")
    return if (cur in SEARCH_ENGINES && cur != "browser") cur else "google"
}

// ---- Subpage 1: Search engines & bar ----

fun SettingsActivity.searchEnginesPage(list: LinearLayout) {
    val config = store.searchConfig()
    val primaryId = primaryEngineKey()
    val all = config.allEngines()
    val builtins = all.filterNot { it.custom }
    val customs = config.customEngines

    list.addView(
        text(getString(R.string.search_engine_bar_info), 13.5f, m3.onSurfaceVariant).apply {
            setPaddingRelative(
                (24 * dp).roundToInt(),
                (8 * dp).roundToInt(),
                (24 * dp).roundToInt(),
                (4 * dp).roundToInt(),
            )
        },
    )

    val customRows =
        customs.map { ce ->
            val aliasStr =
                ce.aliases
                    .takeIf { it.isNotEmpty() }
                    ?.let { getString(R.string.search_engine_aliases_label, it.joinToString(", ")) }
                    ?: getString(R.string.search_engine_no_aliases)
            val badgeBg = if (m3.dark) m3.well else m3.surfaceHigh
            val badge = GlyphIcon(badgeBg, m3.onSurfaceVariant, text = ce.name.take(2).uppercase())
            listItem(badge, ce.name, "${urlLabel(ce.urlTemplate)} · $aliasStr") {
                editCustomEngineSheet(config, ce)
            }
        } +
            listOf(
                listItem(
                    symbol("add", m3.onPrimaryContainer),
                    getString(R.string.search_add_engine),
                    tonalIcon = true,
                ) {
                    editCustomEngineSheet(config, null)
                },
            )
    panel(list, getString(R.string.sec_search_engines_custom), customRows)

    // The bar's engines first, in the bar's order (tap one to move it); the rest wait under More engines.
    val webEngine = looks.str("searchEngine")
    val (inBar, more) = builtins.partition { config.isEnabled(it, primaryId) }
    fun engineRow(eng: SearchEngineDef, on: Boolean, idx: Int): android.view.View {
        val aliases = config.aliasesOf(eng)
        val aliasText =
            if (aliases.isEmpty()) getString(R.string.search_engine_no_aliases)
            else getString(R.string.search_engine_aliases_label, aliases.joinToString(", "))
        // The web search engine is always in the bar, so it shows where it's set instead of a switch.
        val isWeb = eng.id == webEngine
        val summary = if (isWeb) getString(R.string.search_engine_web_default) + " · " + aliasText else aliasText
        val toggle =
            if (isWeb) null
            else
                Toggle(this, on).let { t ->
                    t.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    val hPad = (4 * dp).roundToInt()
                    android.widget.FrameLayout(this).apply {
                        minimumHeight = (48 * dp).roundToInt()
                        setPadding(hPad, 0, hPad, 0)
                        contentDescription = eng.name
                        isFocusable = true
                        background = pressable(null, 24 * dp)
                        readAsSwitch(t)
                        addView(t, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                        setOnClickListener {
                            t.checked = !t.checked
                            // Turned on, an engine joins the end of the bar rather than its built-in place.
                            val ids = config.allEngines().map { it.id }.toMutableList()
                            if (t.checked) {
                                ids.remove(eng.id)
                                ids.add(inBar.lastOrNull()?.let { ids.indexOf(it.id) + 1 } ?: 0, eng.id)
                            }
                            saveSearchConfigAndRefresh(
                                config.copy(
                                    enabledOverrides = config.enabledOverrides + (eng.id to t.checked),
                                    engineOrder = ids,
                                ),
                            )
                        }
                    }
                }
        val badgeBg = if (m3.dark) m3.well else m3.surfaceHigh
        val badge = GlyphIcon(badgeBg, m3.onSurfaceVariant, text = eng.badge)
        return listItem(badge, eng.name, summary, trailing = toggle) {
            engineOptionsSheet(config, eng, if (on) inBar else emptyList(), idx)
        }
    }
    panel(list, getString(R.string.sec_search_engines_bar), inBar.mapIndexed { i, e -> engineRow(e, true, i) })
    if (more.isNotEmpty())
        panel(list, getString(R.string.sec_search_engines_more), more.mapIndexed { i, e -> engineRow(e, false, i) })
}

private fun SettingsActivity.engineOptionsSheet(
    config: SearchConfig,
    eng: SearchEngineDef,
    orderedBuiltins: List<SearchEngineDef>,
    index: Int,
) {
    val actions = ArrayList<Pair<String, () -> Unit>>()
    actions += getString(R.string.search_engine_edit_aliases) to { editEngineAliasesSheet(config, eng) }
    // The engines the web search setting knows can be chosen here too, so there's one place that shows both.
    val web = choiceOf("searchEngine")
    if (web != null && eng.id in web.values && looks.str("searchEngine") != eng.id) {
        actions +=
            getString(R.string.search_engine_use_for_web) to
                {
                    if (config.enabledOverrides[eng.id] == false) {
                        store.saveSearchConfig(config.copy(enabledOverrides = config.enabledOverrides - eng.id))
                        MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.drawerOrNull?.invalidate()
                    }
                    applyChoice(web, eng.id)
                    changed(web.reload)
                }
    }
    if (orderedBuiltins.isEmpty()) {
        // Not in the bar: no place to move.
    } else if (index > 0) {
        actions +=
            getString(R.string.search_engine_move_up) to
                {
                    val ids = config.allEngines().map { it.id }.toMutableList()
                    val cur = ids.indexOf(eng.id)
                    val prev = ids.indexOf(orderedBuiltins[index - 1].id)
                    if (cur >= 0 && prev >= 0 && cur != prev) {
                        ids[cur] = ids[prev].also { ids[prev] = ids[cur] }
                        saveSearchConfigAndRefresh(config.copy(engineOrder = ids))
                    }
                }
    }
    if (index < orderedBuiltins.lastIndex) {
        actions +=
            getString(R.string.search_engine_move_down) to
                {
                    val ids = config.allEngines().map { it.id }.toMutableList()
                    val cur = ids.indexOf(eng.id)
                    val next = ids.indexOf(orderedBuiltins[index + 1].id)
                    if (cur >= 0 && next >= 0 && cur != next) {
                        ids[cur] = ids[next].also { ids[next] = ids[cur] }
                        saveSearchConfigAndRefresh(config.copy(engineOrder = ids))
                    }
                }
    }
    sheet()
        .setTitle(eng.name)
        .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

private fun SettingsActivity.editEngineAliasesSheet(config: SearchConfig, eng: SearchEngineDef) {
    val current = config.aliasesOf(eng).joinToString(", ")
    val input = field(current, getString(R.string.search_engine_aliases_hint))
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (24 * dp).roundToInt()
            setPadding(p, (12 * dp).roundToInt(), p, 0)
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
    sheet()
        .setTitle(eng.name)
        .setView(box)
        .setPositiveButton(R.string.save) { _, _ ->
            val parsed =
                input.text
                    .toString()
                    .split(',', ' ')
                    .map { it.trim().lowercase(Locale.ROOT) }
                    .filter { it.isNotEmpty() }
            saveSearchConfigAndRefresh(config.copy(engineAliases = config.engineAliases + (eng.id to parsed)))
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

private fun SettingsActivity.editCustomEngineSheet(config: SearchConfig, existing: CustomSearchEngine?) {
    val pad = (24 * dp).roundToInt()
    val gap = (12 * dp).roundToInt()
    val nameField = field(existing?.name.orEmpty(), getString(R.string.search_engine_name_hint))
    val urlField =
        field(existing?.urlTemplate.orEmpty(), getString(R.string.search_engine_url_hint)).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
    val aliasField =
        field(existing?.aliases?.joinToString(", ").orEmpty(), getString(R.string.search_engine_aliases_hint))
    val browsers = installedBrowsers(packageManager)
    var chosenBrowser = existing?.browserPkg.orEmpty()
    var browserSummary: android.widget.TextView? = null
    val browserRow =
        listItem(
                symbol("globe"),
                getString(R.string.search_engine_browser),
                browsers.firstOrNull { it.first == chosenBrowser }?.second
                    ?: getString(R.string.search_engine_browser_default),
            ) {
                val labels = listOf(getString(R.string.search_engine_browser_default)) + browsers.map { it.second }
                val currentIdx =
                    if (chosenBrowser.isEmpty()) 0
                    else (browsers.indexOfFirst { it.first == chosenBrowser } + 1).coerceAtLeast(0)
                sheet()
                    .setTitle(R.string.search_engine_browser)
                    .setSingleChoiceItems(labels.toTypedArray(), currentIdx) { d, i ->
                        chosenBrowser = if (i == 0) "" else browsers[i - 1].first
                        browserSummary?.text = labels[i]
                        d.dismiss()
                    }
                    .show()
            }
            .also { row ->
                val texts = (row as? LinearLayout)?.getChildAt(1) as? LinearLayout
                browserSummary = texts?.getChildAt(1) as? android.widget.TextView
            }
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, gap, pad, 0)
            addView(nameField, LinearLayout.LayoutParams(-1, -2))
            addView(urlField, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            addView(aliasField, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            addView(
                browserRow,
                LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = gap
                    marginStart = -pad
                    marginEnd = -pad
                },
            )
        }
    val b =
        sheet()
            .setTitle(if (existing == null) R.string.search_add_engine else R.string.search_edit_engine)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
    if (existing != null) {
        b.setNeutralButton(R.string.remove) { _, _ ->
            saveSearchConfigAndRefresh(
                config.copy(customEngines = config.customEngines.filterNot { it.id == existing.id }),
            )
        }
    }
    val d = b.show()
    d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val name = nameField.text.toString().trim()
        val url = normalizeEngineTemplate(urlField.text.toString())
        if (name.isEmpty() || url == null) {
            toast(getString(R.string.engine_custom_invalid))
            return@setOnClickListener
        }
        val aliases =
            aliasField.text
                .toString()
                .split(',', ' ')
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { it.isNotEmpty() }
        val item =
            CustomSearchEngine(
                id = existing?.id ?: "custom:${System.currentTimeMillis()}",
                name = name,
                urlTemplate = url,
                aliases = aliases,
                browserPkg = chosenBrowser,
            )
        val updated = config.customEngines.filterNot { existing != null && it.id == existing.id } + item
        saveSearchConfigAndRefresh(config.copy(customEngines = updated))
        d.dismiss()
    }
}

// ---- Subpage 2: Aliases, nicknames & history ----

fun SettingsActivity.searchAliasesPage(list: LinearLayout) {
    val config = store.searchConfig()
    val historyCount = store.searchHistory().size
    val habitCount = store.searchHabits().size

    fun toggleRow(titleRes: Int, infoRes: Int, checked: Boolean, onToggle: (Boolean) -> Unit): android.view.View {
        val t = Toggle(this, checked)
        return listItem(null, getString(titleRes), getString(infoRes), trailing = t) {
                t.checked = !t.checked
                onToggle(t.checked)
            }
            .apply { readAsSwitch(t) }
    }

    val behaviorRows =
        listOf(
            toggleRow(R.string.search_usage_ranking, R.string.search_usage_ranking_info, config.usageRanking) { on ->
                saveSearchConfigAndRefresh(config.copy(usageRanking = on))
            },
            toggleRow(R.string.search_learn_habits, R.string.search_learn_habits_info, config.learnHabits) { on ->
                saveSearchConfigAndRefresh(config.copy(learnHabits = on))
            },
            toggleRow(
                R.string.search_app_quick_actions,
                R.string.search_app_quick_actions_info,
                config.appQuickActions,
            ) { on ->
                saveSearchConfigAndRefresh(config.copy(appQuickActions = on))
            },
            toggleRow(
                R.string.search_auto_launch_exact,
                R.string.search_auto_launch_exact_info,
                config.autoLaunchExact,
            ) { on ->
                saveSearchConfigAndRefresh(config.copy(autoLaunchExact = on))
            },
            toggleRow(R.string.search_suffix_aliases, R.string.search_suffix_aliases_info, config.suffixAliases) { on ->
                saveSearchConfigAndRefresh(config.copy(suffixAliases = on))
            },
            toggleRow(R.string.search_save_history, R.string.search_save_history_info, config.saveHistory) { on ->
                saveSearchConfigAndRefresh(config.copy(saveHistory = on))
            },
            toggleRow(
                R.string.search_clipboard_suggest,
                R.string.search_clipboard_suggest_info,
                config.clipboardSuggest,
            ) { on ->
                saveSearchConfigAndRefresh(config.copy(clipboardSuggest = on))
            },
        ) +
            // Only when there's something to clear: an empty list has no action to offer.
            (if (habitCount == 0) emptyList()
            else
                listOf(
                    listItem(
                        symbol("delete"),
                        getString(R.string.search_clear_habits_now),
                        resources.getQuantityString(R.plurals.search_habits_count, habitCount, habitCount),
                    ) {
                        store.clearSearchHabits()
                        toast(R.string.search_habits_cleared)
                        refresh()
                    },
                )) +
            (if (historyCount == 0) emptyList()
            else
                listOf(
                    listItem(
                        symbol("delete"),
                        getString(R.string.search_clear_history_now),
                        resources.getQuantityString(R.plurals.search_history_count, historyCount, historyCount),
                    ) {
                        store.clearSearchHistory()
                        toast(R.string.search_history_cleared)
                        refresh()
                    },
                ))
    panel(list, getString(R.string.sec_search_behavior), behaviorRows)

    val scopes =
        listOf(
            SearchScope.APPS to R.string.search_scope_apps,
            SearchScope.CONTACTS to R.string.search_scope_contacts,
            SearchScope.SETTINGS to R.string.search_scope_settings,
            SearchScope.CALENDAR to R.string.search_scope_calendar,
            SearchScope.BOOKMARKS to R.string.search_scope_bookmarks,
            SearchScope.NOTES to R.string.search_scope_notes,
            SearchScope.SHORTCUTS to R.string.search_scope_shortcuts,
            SearchScope.WORLD_CLOCK to R.string.search_scope_clock,
        )
    val aliasRows = scopes.map { (scope, titleRes) ->
        val cur = config.aliasesOf(scope)
        val summary =
            if (cur.isEmpty()) getString(R.string.search_engine_no_aliases)
            else getString(R.string.search_engine_aliases_label, cur.joinToString(", "))
        listItem(symbol("tag"), getString(titleRes), summary) {
            editSectionAliasSheet(config, scope, getString(titleRes))
        }
    }
    panel(list, getString(R.string.sec_search_section_aliases), aliasRows)

    val nicknames = store.nicknames()
    val nickRows =
        nicknames.map { entry ->
            val parts =
                listOfNotNull(
                    entry.nicknames
                        .takeIf { it.isNotEmpty() }
                        ?.let {
                            getString(R.string.search_nickname_summary, it.joinToString(", "))
                        },
                    entry.trigger.takeIf { it.isNotEmpty() }?.let { getString(R.string.search_trigger_summary, it) },
                )
            val displayTitle =
                if (entry.kind == "app") home.repo.appLabel(entry.target) ?: entry.label.ifEmpty { entry.target }
                else entry.label.ifEmpty { entry.target }
            listItem(symbol("tag"), displayTitle, parts.joinToString(" · ")) {
                editNicknameEntrySheet(entry)
            }
        } +
            listOf(
                listItem(
                    symbol("add", m3.onPrimaryContainer),
                    getString(R.string.search_add_app_nickname),
                    if (nicknames.isEmpty()) getString(R.string.search_nicknames_empty) else null,
                    tonalIcon = true,
                ) {
                    pickAppForNickname()
                },
            )
    panel(list, getString(R.string.sec_search_nicknames), nickRows)
}

private fun SettingsActivity.editSectionAliasSheet(config: SearchConfig, scope: SearchScope, title: String) {
    val input = field(config.aliasesOf(scope).joinToString(", "), getString(R.string.search_engine_aliases_hint))
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (24 * dp).roundToInt()
            setPadding(p, (12 * dp).roundToInt(), p, 0)
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
    sheet()
        .setTitle(title)
        .setView(box)
        .setPositiveButton(R.string.save) { _, _ ->
            val parsed =
                input.text
                    .toString()
                    .split(',', ' ')
                    .map { it.trim().lowercase(Locale.ROOT) }
                    .filter { it.isNotEmpty() }
            saveSearchConfigAndRefresh(config.copy(sectionAliases = config.sectionAliases + (scope to parsed)))
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

private fun SettingsActivity.pickAppForNickname() {
    val apps = home.repo.apps.values.sortedBy { home.repo.label(it).lowercase() }
    val rows = apps.map { home.repo.icon(it) to home.repo.label(it) }
    pickList(getString(R.string.search_add_app_nickname), rows, appIcon = true, search = true) { i ->
        val app = apps[i]
        val existing = store.nicknames().firstOrNull { it.kind == "app" && it.target == app.key }
        editNicknameEntrySheet(existing ?: NicknameEntry(app.key, "app", home.repo.label(app)))
    }
}

private fun SettingsActivity.editNicknameEntrySheet(entry: NicknameEntry) {
    val pad = (24 * dp).roundToInt()
    val gap = (12 * dp).roundToInt()
    val nickField = field(entry.nicknames.joinToString(", "), getString(R.string.search_nickname_hint))
    val trigField = field(entry.trigger, getString(R.string.search_trigger_hint))
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, gap, pad, 0)
            addView(nickField, LinearLayout.LayoutParams(-1, -2))
            addView(trigField, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
        }
    val b =
        sheet()
            .setTitle(entry.label.ifEmpty { getString(R.string.search_edit_nickname) })
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.save) { _, _ ->
                val nicks = nickField.text.toString().split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val trig = trigField.text.toString().trim().lowercase(Locale.ROOT).filter { !it.isWhitespace() }
                val rest = store.nicknames().filterNot { it.kind == entry.kind && it.target == entry.target }
                val updated =
                    if (nicks.isEmpty() && trig.isEmpty()) rest
                    else listOf(entry.copy(nicknames = nicks, trigger = trig)) + rest
                store.saveNicknames(updated)
                MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.drawerOrNull?.invalidate()
                toast(R.string.search_nickname_saved)
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
    if (entry.nicknames.isNotEmpty() || entry.trigger.isNotEmpty()) {
        b.setNeutralButton(R.string.remove) { _, _ ->
            store.saveNicknames(store.nicknames().filterNot { it.kind == entry.kind && it.target == entry.target })
            MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.drawerOrNull?.invalidate()
            refresh()
        }
    }
    b.show()
}

// ---- Subpage 3: Bookmarks & quick notes (with Chrome HTML bookmark import via SAF) ----

private const val NOTES_PAGE_CHUNK = 50

private fun SettingsActivity.pagedPanel(
    list: LinearLayout,
    title: String,
    headerRows: List<View>,
    emptyText: String,
    total: Int,
    buildRow: (Int) -> View,
) {
    if (total == 0) {
        panel(list, title, headerRows + listItem(null, emptyText, onClick = null))
        return
    }
    var shown = minOf(NOTES_PAGE_CHUNK, total)
    panel(list, title, headerRows + List(shown, buildRow))
    val card = list.getChildAt(list.childCount - 1) as LinearLayout
    fun addHairline(prev: View) {
        card.addView(
            View(this).apply { setBackgroundColor(m3.outlineVariant) },
            LinearLayout.LayoutParams(-1, maxOf(1, (dp / 2).roundToInt())).apply {
                marginStart = ((if ((prev as? LinearLayout)?.getChildAt(0) is ImageView) 72 else 16) * dp).toInt()
                marginEnd = (16 * dp).toInt()
            },
        )
    }
    fun appendMoreButton() {
        val remaining = total - shown
        if (remaining <= 0) return
        val lastRow = card.getChildAt(card.childCount - 1)
        val dividerIdx = card.childCount
        addHairline(lastRow)
        card.addView(
            listItem(
                symbol("down", m3.onPrimaryContainer),
                getString(R.string.search_show_more, minOf(NOTES_PAGE_CHUNK, remaining)),
                tonalIcon = true,
            ) {
                card.removeViews(dividerIdx, card.childCount - dividerIdx)
                val end = minOf(shown + NOTES_PAGE_CHUNK, total)
                for (i in shown until end) {
                    addHairline(card.getChildAt(card.childCount - 1))
                    card.addView(buildRow(i))
                }
                shown = end
                appendMoreButton()
            },
        )
    }
    appendMoreButton()
}

fun SettingsActivity.searchNotesPage(list: LinearLayout) {
    val config = store.searchConfig()
    val bookmarks = store.bookmarks()
    val notes = store.notes()

    val bmToggle = Toggle(this, config.searchBookmarks)
    val bmToggleRow =
        listItem(null, getString(R.string.search_enable_bookmarks), trailing = bmToggle) {
                bmToggle.checked = !bmToggle.checked
                saveSearchConfigAndRefresh(config.copy(searchBookmarks = bmToggle.checked))
            }
            .apply { readAsSwitch(bmToggle) }

    val bmHeader =
        listOf(
            bmToggleRow,
            listItem(symbol("add", m3.onPrimaryContainer), getString(R.string.search_bookmark_new), tonalIcon = true) {
                editBookmarkSheet(null)
            },
            listItem(
                symbol("download", m3.onPrimaryContainer),
                getString(R.string.search_import_bookmarks),
                getString(R.string.search_import_bookmarks_info),
                tonalIcon = true,
            ) {
                val intent =
                    Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("text/html")
                        .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/html", "application/xhtml+xml", "*/*"))
                handOffs.launch(this, REQ_IMPORT_BOOKMARKS, intent)
            },
        )
    pagedPanel(
        list,
        getString(R.string.sec_search_bookmarks),
        bmHeader,
        getString(R.string.search_bookmarks_empty),
        bookmarks.size,
    ) { i ->
        val bm = bookmarks[i]
        val sub = if (bm.folder.isNotEmpty()) "${bm.folder} · ${urlLabel(bm.url)}" else urlLabel(bm.url)
        listItem(symbol("bookmark"), bm.title, sub) { editBookmarkSheet(bm) }.applyFirstStrongText()
    }

    val noteToggle = Toggle(this, config.searchNotes)
    val noteToggleRow =
        listItem(null, getString(R.string.search_enable_notes), trailing = noteToggle) {
                noteToggle.checked = !noteToggle.checked
                saveSearchConfigAndRefresh(config.copy(searchNotes = noteToggle.checked))
            }
            .apply { readAsSwitch(noteToggle) }

    val noteHeader =
        listOf(
            noteToggleRow,
            listItem(symbol("add", m3.onPrimaryContainer), getString(R.string.search_note_new), tonalIcon = true) {
                editNoteSheet(null)
            },
        )
    pagedPanel(
        list,
        getString(R.string.sec_search_notes),
        noteHeader,
        getString(R.string.search_notes_empty),
        notes.size,
    ) { i ->
        val note = notes[i]
        listItem(
                symbol("note"),
                note.headline.ifBlank { getString(R.string.search_badge_note) },
                note.preview.ifEmpty { null },
                summaryLines = 2,
            ) {
                editNoteSheet(note)
            }
            .applyFirstStrongText()
    }
}

/** Handles SAF HTML document selection for Chrome/Firefox exported bookmarks.html. */
fun SettingsActivity.importBookmarksHtml(uri: Uri) {
    val tooLarge = getString(R.string.backup_too_large)
    Thread {
        val result = runCatching {
            val stream = contentResolver.openInputStream(uri) ?: throw java.io.IOException("Could not open file")
            val html = stream.use { it.readAtMost(MAX_BOOKMARKS_HTML_BYTES, tooLarge) }.decodeToString()
            parseChromeBookmarksHtml(html)
        }
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            result
                .onSuccess { parsed ->
                    val (merged, added) = mergeBookmarks(store.bookmarks(), parsed)
                    if (added > 0) {
                        store.saveBookmarks(merged)
                        MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.drawerOrNull?.invalidate()
                        toast(resources.getQuantityString(R.plurals.search_bookmarks_imported, added, added))
                        refresh()
                    } else {
                        toast(R.string.search_bookmarks_none_new)
                    }
                }
                .onFailure { toast(R.string.restore_failed, it.message) }
        }
    }
        .start()
}

private fun SettingsActivity.editBookmarkSheet(existing: BookmarkItem?) {
    val pad = (24 * dp).roundToInt()
    val gap = (12 * dp).roundToInt()
    val titleField = field(existing?.title.orEmpty(), getString(R.string.search_bookmark_title_hint))
    val urlField =
        field(existing?.url.orEmpty(), getString(R.string.search_bookmark_url_hint)).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
    val folderField = field(existing?.folder.orEmpty(), getString(R.string.search_bookmark_folder_hint))
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, gap, pad, 0)
            addView(titleField, LinearLayout.LayoutParams(-1, -2))
            addView(urlField, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            addView(folderField, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
        }
    val b =
        sheet()
            .setTitle(if (existing == null) R.string.search_bookmark_new else R.string.search_edit)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
    if (existing != null) {
        b.setNeutralButton(R.string.remove) { _, _ ->
            store.saveBookmarks(store.bookmarks().filterNot { it.id == existing.id })
            MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.drawerOrNull?.invalidate()
            refresh()
        }
    }
    val d = b.show()
    d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val url = normalizeUrlInput(urlField.text.toString())
        if (url == null) {
            toast(R.string.open_website_invalid)
            return@setOnClickListener
        }
        val title = titleField.text.toString().trim().ifEmpty { urlLabel(url) }
        val folder = folderField.text.toString().trim()
        val list = store.bookmarks().filterNot { existing != null && it.id == existing.id }
        val item =
            BookmarkItem(
                id = existing?.id ?: "bm_${System.currentTimeMillis()}",
                title = title,
                url = url,
                folder = folder,
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            )
        store.saveBookmarks(listOf(item) + list.filterNot { it.url.equals(url, ignoreCase = true) })
        MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.drawerOrNull?.invalidate()
        d.dismiss()
        refresh()
    }
}

private fun View.applyFirstStrongText(): View {
    if (this is android.widget.TextView) {
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    } else if (this is android.view.ViewGroup) {
        for (i in 0 until childCount) getChildAt(i).applyFirstStrongText()
    }
    return this
}

private fun SettingsActivity.editNoteSheet(existing: NoteItem?) {
    val pad = (24 * dp).roundToInt()
    val gap = (12 * dp).roundToInt()
    val titleField = field(existing?.title.orEmpty(), getString(R.string.search_note_title_hint))
    val bodyField =
        EditText(this).apply {
            setText(existing?.body.orEmpty())
            hint = getString(R.string.search_note_body_hint)
            inputType =
                InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 4
            maxLines = 10
            textSize = 15f
            setTextColor(m3.onSurface)
            setHintTextColor(m3.onSurfaceVariant)
            val p = (16 * dp).roundToInt()
            setPadding(p, (14 * dp).roundToInt(), p, (14 * dp).roundToInt())
            gravity = Gravity.TOP or Gravity.START
            fun outline(f: Boolean) {
                background = rounded(0, 4 * dp, if (f) m3.primary else m3.outline, if (f) 2 * dp else dp)
            }
            outline(false)
            setOnFocusChangeListener { _, f -> outline(f) }
        }
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, gap, pad, 0)
            addView(titleField, LinearLayout.LayoutParams(-1, -2))
            addView(bodyField, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
        }
    val b =
        sheet()
            .setTitle(if (existing == null) R.string.search_note_new else R.string.search_badge_note)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
    if (existing != null) {
        b.setNeutralButton(R.string.remove) { _, _ ->
            store.saveNotes(store.notes().filterNot { it.id == existing.id })
            MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.drawerOrNull?.invalidate()
            refresh()
        }
    }
    val d = b.show()
    d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val title = titleField.text.toString().trim()
        val body = bodyField.text.toString().trim()
        if (title.isEmpty() && body.isEmpty()) {
            titleField.requestFocus()
            return@setOnClickListener
        }
        val list = store.notes().filterNot { existing != null && it.id == existing.id }
        val item =
            NoteItem(
                id = existing?.id ?: "note_${System.currentTimeMillis()}",
                title = title,
                body = body,
                updatedAt = System.currentTimeMillis(),
            )
        store.saveNotes(listOf(item) + list)
        MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.drawerOrNull?.invalidate()
        d.dismiss()
        refresh()
    }
}

// ---- Subpage 4: Custom commands & deep links ----

fun SettingsActivity.searchCommandsPage(list: LinearLayout) {
    val commands = store.searchCommands()
    list.addView(
        text(getString(R.string.search_commands_info), 13f, m3.onSurfaceVariant).apply {
            setPadding((20 * dp).toInt(), (4 * dp).toInt(), (20 * dp).toInt(), (12 * dp).toInt())
        },
    )

    if (commands.isNotEmpty()) {
        val rows = commands.map { cmd ->
            val icon =
                if (cmd.kind == CommandKind.ACTIVITY) {
                    parseActivityTarget(cmd.target)?.first?.let { pkg ->
                        runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull()
                    } ?: symbol("apps", m3.onSurfaceVariant)
                } else symbol("bolt", m3.onSurfaceVariant)
            val sub = buildString {
                if (cmd.aliases.isNotEmpty()) append(cmd.aliases.joinToString(", ") + " · ")
                append(cmd.target)
            }
            listItem(icon, cmd.name, sub) { showCommandEditor(existing = cmd, defaultKind = cmd.kind) }
        }
        panel(list, getString(R.string.search_command_saved), rows)
    } else {
        val starters =
            listOf(
                SearchCommand(
                    id = "starter_mail",
                    name = getString(R.string.search_command_starter_mail),
                    kind = CommandKind.URI,
                    target = "mailto:%s",
                    aliases = listOf("mail"),
                ),
                SearchCommand(
                    id = "starter_geo",
                    name = getString(R.string.search_command_starter_geo),
                    kind = CommandKind.URI,
                    target = "geo:0,0?q=%s",
                    aliases = listOf("geo"),
                ),
            )
        val starterRows = starters.map { s ->
            listItem(
                symbol("add", m3.onSurfaceVariant),
                s.name,
                "${s.aliases.joinToString(", ")} · ${s.target}",
            ) {
                val saved = s.copy(id = "cmd_${System.currentTimeMillis()}")
                store.saveSearchCommands(store.searchCommands() + saved)
                MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.drawerOrNull?.invalidate()
                refresh()
            }
        }
        panel(list, getString(R.string.search_command_starters), starterRows)
    }
    val addRows =
        listOf(
            listItem(
                symbol("bolt", m3.onPrimaryContainer),
                getString(R.string.search_command_add_uri),
                getString(R.string.search_command_add_uri_info),
                tonalIcon = true,
            ) {
                showCommandEditor(existing = null, defaultKind = CommandKind.URI)
            },
            listItem(
                symbol("apps", m3.onPrimaryContainer),
                getString(R.string.search_command_add_activity),
                getString(R.string.search_command_add_activity_info),
                tonalIcon = true,
            ) {
                pickExportedActivityForCommand()
            },
        )
    panel(list, getString(R.string.search_command_new), addRows)
}

private fun SettingsActivity.pickExportedActivityForCommand() {
    val apps = home.repo.apps.values.sortedBy { home.repo.label(it).lowercase() }
    pickList(
        getString(R.string.search_command_add_activity),
        apps.map { home.repo.icon(it) to home.repo.label(it) },
        appIcon = true,
        search = true,
    ) { idx ->
        val app = apps[idx]
        val appName = home.repo.label(app)
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= 33)
                packageManager.getPackageInfo(
                    app.pkg,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_ACTIVITIES.toLong()),
                )
            else @Suppress("DEPRECATION") packageManager.getPackageInfo(app.pkg, PackageManager.GET_ACTIVITIES)
        }
            .getOrNull()
        // A permission-guarded activity would only ever answer "can't open".
        val exported =
            info?.activities.orEmpty().filter {
                it.exported && it.enabled && it.permission == null && it.name.isNotBlank()
            }
        if (exported.isEmpty()) {
            toast(R.string.search_command_no_activities, appName)
            return@pickList
        }
        val appIcon = home.repo.icon(app)
        pickList(
            appName,
            exported.map { act ->
                val shortName = act.name.removePrefix(app.pkg).removePrefix(".")
                val label = runCatching { act.loadLabel(packageManager).toString() }.getOrDefault(shortName)
                val display = if (label.isNotBlank() && label != appName) "$label ($shortName)" else shortName
                appIcon to display
            },
            appIcon = true,
            search = true,
        ) { actIdx ->
            val act = exported[actIdx]
            val shortName = act.name.removePrefix(app.pkg).removePrefix(".")
            val label = runCatching { act.loadLabel(packageManager).toString() }.getOrDefault(shortName)
            val prefillName =
                if (label.isNotBlank() && label != appName) "$appName · $label" else "$appName · $shortName"
            showCommandEditor(
                existing = null,
                defaultKind = CommandKind.ACTIVITY,
                prefillName = prefillName,
                prefillTarget = "${app.pkg}/${act.name}",
            )
        }
    }
}

private fun SettingsActivity.showCommandEditor(
    existing: SearchCommand?,
    defaultKind: CommandKind,
    prefillName: String = "",
    prefillTarget: String = "",
) {
    val kind = existing?.kind ?: defaultKind
    val pad = (24 * dp).roundToInt()
    val gap = (12 * dp).roundToInt()
    val nameField = field(existing?.name ?: prefillName, getString(R.string.search_command_name_hint))
    val targetField =
        field(
                existing?.target ?: prefillTarget,
                getString(
                    if (kind == CommandKind.ACTIVITY) R.string.search_command_activity_hint
                    else R.string.search_command_uri_hint,
                ),
            )
            .apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            }
    val aliasField =
        field(existing?.aliases?.joinToString(", ").orEmpty(), getString(R.string.search_command_aliases_hint))
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, gap, pad, 0)
            addView(nameField, LinearLayout.LayoutParams(-1, -2))
            addView(targetField, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            addView(aliasField, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
        }
    val builder =
        sheet()
            .setTitle(if (existing == null) R.string.search_command_new else R.string.search_command_edit)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
    if (existing != null) {
        builder.setNeutralButton(R.string.remove) { _, _ ->
            store.saveSearchCommands(store.searchCommands().filterNot { it.id == existing.id })
            MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.drawerOrNull?.invalidate()
            refresh()
        }
    } else {
        builder.setNeutralButton(R.string.search_command_test, null)
    }
    val dialog = builder.create()
    dialog.setOnShowListener {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = nameField.text.toString().trim()
            val target = validateCommandTarget(kind, targetField.text.toString(), packageName)
            if (name.isEmpty() || target == null) {
                toast(R.string.search_command_invalid)
                return@setOnClickListener
            }
            val aliases = parseCommandAliases(aliasField.text.toString())
            val updated =
                SearchCommand(
                    id = existing?.id ?: "cmd_${System.currentTimeMillis()}",
                    name = name,
                    kind = kind,
                    target = target,
                    aliases = aliases,
                )
            val rest = store.searchCommands().filterNot { existing != null && it.id == existing.id }
            store.saveSearchCommands(rest + updated)
            MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.drawerOrNull?.invalidate()
            dialog.dismiss()
            refresh()
        }
        if (existing == null) {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val target = validateCommandTarget(kind, targetField.text.toString(), packageName)
                if (target == null) {
                    toast(R.string.search_command_invalid)
                    return@setOnClickListener
                }
                val intent =
                    when (kind) {
                        CommandKind.URI ->
                            Intent(Intent.ACTION_VIEW, Uri.parse(resolveCommandUri(target, "test")))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        CommandKind.ACTIVITY -> {
                            val (pkg, cls) = parseActivityTarget(target, packageName) ?: return@setOnClickListener
                            Intent().setComponent(ComponentName(pkg, cls)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    }
                if (intent.resolveActivity(packageManager)?.packageName == packageName) {
                    toast(R.string.search_command_invalid)
                    return@setOnClickListener
                }
                runCatching { startActivity(intent) }.onFailure { toast(R.string.no_app_handles) }
            }
        }
    }
    dialog.show()
}
