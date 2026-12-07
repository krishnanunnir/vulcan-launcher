package dev.vulcanlauncher.settings

import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.model.EXT_REVOKE_CERT
import dev.vulcanlauncher.model.EXT_REVOKE_NETWORK
import dev.vulcanlauncher.model.ExtCap
import dev.vulcanlauncher.model.ExtMeta
import dev.vulcanlauncher.model.effectivePrefixOnly
import dev.vulcanlauncher.model.effectiveSearchPrefix
import dev.vulcanlauncher.model.isCapEnabled
import dev.vulcanlauncher.model.sanitizePrefix
import dev.vulcanlauncher.panel
import dev.vulcanlauncher.ui.Toggle
import dev.vulcanlauncher.ui.field
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.readAsSwitch
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tonalButton

const val EXTENSIONS_PAGE = "Extensions"

/**
 * Settings → Extensions: lists installed Vulcan extensions (separate APKs), shows truthful permission status ("No
 * internet permission" vs "Has internet permission"), requires consent on every enable, shows allow-list per-hook
 * pills, surfaces persisted revocation & circuit-breaker warnings, and enforces prefix-only defaults for search.
 */
fun SettingsActivity.extensionsPage(list: LinearLayout) {
    val host = home.extensions
    val installed = host.installed(fresh = true)
    list.addView(
        text(getString(R.string.ext_intro), 14f, m3.onSurfaceVariant).apply {
            setPadding((32 * dp).toInt(), (8 * dp).toInt(), (32 * dp).toInt(), 0)
        },
    )
    if (installed.isEmpty()) {
        panel(
            list,
            getString(R.string.ext_none_title),
            listOf(
                listItem(
                    symbol("widgets", m3.onPrimaryContainer),
                    getString(R.string.ext_none_headline),
                    getString(R.string.ext_none_info),
                    tonalIcon = true,
                    onClick = null,
                ),
            ),
        )
        return
    }
    val nowUptime = SystemClock.uptimeMillis()
    for (ext in installed) {
        val pref = host.pref(ext.pkg)
        val breaker = host.breakerStatus(ext.pkg)
        val rows = ArrayList<View>()

        val icon = runCatching {
            packageManager.getApplicationIcon(ext.pkg)
        }
            .getOrElse { symbol("widgets", m3.onPrimaryContainer) }
        val toggle = Toggle(this, pref.enabled)
        fun flip() {
            val next = !pref.enabled
            if (next) {
                val msg =
                    if (ext.hasInternet) getString(R.string.ext_enable_net_msg, hooksLabel(ext))
                    else getString(R.string.ext_enable_local_msg, hooksLabel(ext))
                dialog()
                    .setTitle(getString(R.string.ext_enable_net_title, ext.label))
                    .setMessage(msg)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.ext_enable) { _, _ ->
                        host.setEnabled(ext, true)
                        refresh()
                    }
                    .show()
            } else {
                host.setEnabled(ext, false)
                refresh()
            }
        }
        rows +=
            listItem(icon, ext.label, ext.summary.ifEmpty { ext.pkg }, trailing = toggle) { flip() }
                .apply { readAsSwitch(toggle) }

        // Truthful permission + capabilities row.
        val netText =
            if (ext.hasInternet) getString(R.string.ext_badge_network) else getString(R.string.ext_badge_no_internet)
        rows +=
            listItem(
                symbol(if (ext.hasInternet) "globe" else "shield", m3.onSurfaceVariant, 20f),
                netText,
                getString(R.string.ext_hooks_line, hooksLabel(ext)),
                onClick = null,
            )

        // Persisted trust revocation warning (network added or signing certificate changed).
        if (pref.revokedReason.isNotEmpty()) {
            val (rTitle, rInfo) =
                when (pref.revokedReason) {
                    EXT_REVOKE_CERT -> R.string.ext_revoked_cert_title to R.string.ext_revoked_cert_info
                    EXT_REVOKE_NETWORK -> R.string.ext_revoked_title to R.string.ext_revoked_info
                    else -> R.string.ext_revoked_title to R.string.ext_revoked_info
                }
            rows +=
                listItem(
                    symbol("info", m3.primary, 20f),
                    getString(rTitle),
                    getString(rInfo),
                    onClick = null,
                )
        }

        // Circuit-breaker health row when slow, crashing or auto-paused.
        if (pref.enabled && (breaker.autoPaused || breaker.inCooldown(nowUptime))) {
            val title =
                if (breaker.autoPaused) getString(R.string.ext_paused_title) else getString(R.string.ext_cooldown_title)
            val detail = getString(R.string.ext_error_detail, breaker.lastReason.ifEmpty { "error" }, breaker.failures)
            rows +=
                listItem(
                    symbol("info", m3.primary, 20f),
                    title,
                    detail,
                    trailing =
                        tonalButton(getString(R.string.ext_retry)) {
                            host.retry(ext)
                            refresh()
                        },
                    onClick = null,
                )
        }

        // Allow-list per-hook toggle pills when an enabled extension offers 2+ hooks.
        if (pref.enabled && ext.caps.size >= 2) {
            val pills =
                LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val ordered = listOf(ExtCap.GLANCE, ExtCap.CARD, ExtCap.SEARCH).filter { it in ext.caps }
                    for ((i, cap) in ordered.withIndex()) {
                        val on = isCapEnabled(ext, pref, cap)
                        val label =
                            getString(
                                when (cap) {
                                    ExtCap.GLANCE -> R.string.ext_cap_glance
                                    ExtCap.CARD -> R.string.ext_cap_cards
                                    ExtCap.SEARCH -> R.string.ext_cap_search
                                },
                            )
                        val bg = if (on) m3.primaryContainer else m3.surfaceHigh
                        val fg = if (on) m3.onPrimaryContainer else m3.onSurfaceVariant
                        addView(
                            text(if (on) "✓ $label" else label, 12f, fg, medium = on).apply {
                                setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                                background = pressable(rounded(bg, 16 * dp), 16 * dp, fg)
                                setOnClickListener {
                                    host.setCapEnabled(ext, cap, !on)
                                    refresh()
                                }
                            },
                            LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = (6 * dp).toInt() },
                        )
                    }
                }
            rows +=
                HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    setPadding((20 * dp).toInt(), (10 * dp).toInt(), (20 * dp).toInt(), (10 * dp).toInt())
                    addView(pills)
                }
        }

        // Search privacy controls (when Search is granted).
        if (isCapEnabled(ext, pref, ExtCap.SEARCH)) {
            val prefixOnly = effectivePrefixOnly(ext, pref)
            val prefix = effectiveSearchPrefix(ext, pref)
            // Extensions holding INTERNET are strictly prefix-only; no-internet extensions may opt into all-queries.
            if (!ext.hasInternet) {
                val allToggle = Toggle(this, !prefixOnly)
                rows +=
                    listItem(
                            null,
                            getString(R.string.ext_all_queries),
                            if (!prefixOnly) getString(R.string.ext_prefix_only_off)
                            else getString(R.string.ext_prefix_only_on, prefix),
                            trailing = allToggle,
                        ) {
                            host.setAllowAllQueries(ext, prefixOnly)
                            refresh()
                        }
                        .apply { readAsSwitch(allToggle) }
            }
            rows +=
                listItem(
                    null,
                    getString(R.string.ext_search_prefix),
                    getString(R.string.ext_search_prefix_value, prefix),
                ) {
                    editSearchPrefix(ext, prefix)
                }
        }

        if (ext.hasSettings) {
            rows +=
                listItem(
                    symbol("settings", m3.onSurfaceVariant, 20f),
                    getString(R.string.ext_configure),
                    getString(R.string.ext_configure_info, ext.label),
                ) {
                    if (!host.openSettings(ext)) toast(R.string.cant_open, ext.label)
                }
        }

        panel(list, ext.pkg, rows)
    }
}

private fun SettingsActivity.hooksLabel(ext: ExtMeta): String =
    listOfNotNull(
            if (ExtCap.GLANCE in ext.caps) getString(R.string.ext_cap_glance) else null,
            if (ExtCap.CARD in ext.caps) getString(R.string.ext_cap_cards) else null,
            if (ExtCap.SEARCH in ext.caps) getString(R.string.ext_cap_search) else null,
        )
        .joinToString(" · ")

private fun SettingsActivity.editSearchPrefix(ext: ExtMeta, current: String) {
    val input = field(current, getString(R.string.ext_search_prefix_hint))
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((24 * dp).toInt(), (8 * dp).toInt(), (24 * dp).toInt(), 0)
            addView(input)
        }
    dialog()
        .setTitle(R.string.ext_search_prefix)
        .setView(box)
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(R.string.ok) { _, _ ->
            home.extensions.setSearchPrefix(ext.pkg, sanitizePrefix(input.text.toString()))
            refresh()
        }
        .show()
}
