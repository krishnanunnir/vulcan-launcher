package dev.vulcanlauncher.settings

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.home.refreshForFocusMode
import dev.vulcanlauncher.home.requestFocusTileSync
import dev.vulcanlauncher.model.FocusStyle
import dev.vulcanlauncher.model.MINDFUL_DELAY_STEPS
import dev.vulcanlauncher.model.MindfulConfig
import dev.vulcanlauncher.panel
import dev.vulcanlauncher.showPage
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text

/** Settings subpage ID for Mindful Pause & Focus Mode under Home screen. */
const val MINDFUL_PAGE = "Mindful"

fun SettingsActivity.mindfulLink(): View {
    val cfg = store.mindfulConfig()
    val summary =
        when {
            cfg.focusActive -> getString(R.string.mindful_summary_focus_on, cfg.focusApps.size)
            cfg.pauseEnabled && cfg.pausedApps.isNotEmpty() ->
                getString(R.string.mindful_summary_paused, cfg.pausedApps.size, cfg.delaySec)
            else -> getString(R.string.mindful_summary_off)
        }
    return listItem(
        symbol("moon", m3.onPrimaryContainer),
        getString(R.string.mindful_settings_title),
        summary,
        tonalIcon = true,
    ) {
        showPage(MINDFUL_PAGE)
    }
}

fun SettingsActivity.mindfulPage(list: LinearLayout) {
    val cfg = store.mindfulConfig()

    fun saveAndRefresh(next: MindfulConfig, updateHome: Boolean = false) {
        store.saveMindfulConfig(next)
        requestFocusTileSync(this)
        if (updateHome) home.root.post { home.refreshForFocusMode() }
        showPage(MINDFUL_PAGE, scroll?.scrollY ?: 0)
    }

    list.addView(
        text(getString(R.string.mindful_settings_info), 13f, m3.onSurfaceVariant).apply {
            setPadding((20 * dp).toInt(), (4 * dp).toInt(), (20 * dp).toInt(), (12 * dp).toInt())
        },
    )

    // Mindful Pause section
    val pauseToggle =
        sheetToggle(
            title = getString(R.string.mindful_pause_toggle),
            summary = getString(R.string.mindful_pause_toggle_info),
            checked = cfg.pauseEnabled,
        ) { on ->
            saveAndRefresh(cfg.copy(pauseEnabled = on))
        }
    val delayRow =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (14 * dp).toInt())
            addView(
                text(getString(R.string.mindful_delay_label), 15f, m3.onSurface),
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            addView(
                sheetTabs(
                    tabs = MINDFUL_DELAY_STEPS.map { getString(R.string.mindful_seconds_short, it) },
                    chosen = MINDFUL_DELAY_STEPS.indexOf(cfg.delaySec).coerceAtLeast(0),
                ) { idx ->
                    val nextDelay = MINDFUL_DELAY_STEPS[idx]
                    if (nextDelay != cfg.delaySec) saveAndRefresh(cfg.copy(delaySec = nextDelay))
                },
                LinearLayout.LayoutParams((172 * dp).toInt(), -2),
            )
        }
    val pausedAppsRow =
        listItem(
            symbol("clock", m3.onPrimaryContainer),
            getString(R.string.mindful_paused_apps),
            if (cfg.pausedApps.isEmpty()) getString(R.string.mindful_none_selected)
            else resources.getQuantityString(R.plurals.mindful_apps_count, cfg.pausedApps.size, cfg.pausedApps.size),
            tonalIcon = true,
        ) {
            appSwitches(getString(R.string.mindful_paused_apps), cfg.pausedApps.toList()) { picked ->
                saveAndRefresh(cfg.copy(pausedApps = picked.toSet()))
            }
        }
    panel(list, getString(R.string.sec_mindful_pause), listOf(pauseToggle, delayRow, pausedAppsRow))

    // Focus Mode section
    val focusToggle =
        sheetToggle(
            title = getString(R.string.focus_mode_toggle),
            summary = getString(R.string.focus_mode_toggle_info),
            checked = cfg.focusActive,
        ) { on ->
            saveAndRefresh(cfg.copy(focusActive = on), updateHome = true)
        }
    val styleRow =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (14 * dp).toInt())
            addView(
                text(getString(R.string.focus_style_label), 15f, m3.onSurface),
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            addView(
                sheetTabs(
                    tabs = listOf(getString(R.string.focus_style_dim), getString(R.string.focus_style_hide)),
                    chosen = if (cfg.focusStyle == FocusStyle.HIDE) 1 else 0,
                ) { idx ->
                    val nextStyle = if (idx == 1) FocusStyle.HIDE else FocusStyle.DIM
                    if (nextStyle != cfg.focusStyle) {
                        saveAndRefresh(cfg.copy(focusStyle = nextStyle), updateHome = cfg.focusActive)
                    }
                },
                LinearLayout.LayoutParams((172 * dp).toInt(), -2),
            )
        }
    val focusAppsRow =
        listItem(
            symbol("hide", m3.onPrimaryContainer),
            getString(R.string.focus_apps_title),
            if (cfg.focusApps.isEmpty()) getString(R.string.mindful_none_selected)
            else resources.getQuantityString(R.plurals.mindful_apps_count, cfg.focusApps.size, cfg.focusApps.size),
            tonalIcon = true,
        ) {
            appSwitches(getString(R.string.focus_apps_title), cfg.focusApps.toList()) { picked ->
                saveAndRefresh(cfg.copy(focusApps = picked.toSet()), updateHome = cfg.focusActive)
            }
        }
    panel(list, getString(R.string.sec_focus_mode), listOf(focusToggle, styleRow, focusAppsRow))

    list.addView(
        text(getString(R.string.focus_mode_tile_tip), 12f, m3.onSurfaceVariant).apply {
            setPadding((20 * dp).toInt(), (4 * dp).toInt(), (20 * dp).toInt(), (16 * dp).toInt())
        },
    )
}
