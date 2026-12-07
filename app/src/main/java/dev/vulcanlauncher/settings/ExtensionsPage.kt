package dev.vulcanlauncher.settings

import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.home.ExtensionsHost
import dev.vulcanlauncher.home.ExtensionsRuntime
import dev.vulcanlauncher.model.EXT_REVOKE_CERT
import dev.vulcanlauncher.model.EXT_REVOKE_NETWORK
import dev.vulcanlauncher.model.ExtCap
import dev.vulcanlauncher.model.ExtMeta
import dev.vulcanlauncher.model.effectivePrefixOnly
import dev.vulcanlauncher.model.effectiveSearchPrefix
import dev.vulcanlauncher.model.isCapEnabled
import dev.vulcanlauncher.model.sanitizePrefix
import dev.vulcanlauncher.ui.PANEL_RADIUS
import dev.vulcanlauncher.ui.PANEL_REST
import dev.vulcanlauncher.ui.Toggle
import dev.vulcanlauncher.ui.field
import dev.vulcanlauncher.ui.housing
import dev.vulcanlauncher.ui.housingFace
import dev.vulcanlauncher.ui.legend
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.readAsSwitch
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tonalButton
import dev.vulcanlauncher.ui.well

const val EXTENSIONS_PAGE = "Extensions"

/**
 * Settings → Extensions: calm Appliance-grade control panel for companion extension APKs. Discovers extensions and
 * loads app icons off the UI thread, renders an always-visible inline trust pill (`Offline` / `Internet`), discloses a
 * recessed segmented hook tray (`Glance` · `Cards` · `Search`) and non-clipping utility footer only while enabled, and
 * guards `MainActivity` access safely across lifecycle transitions.
 */
fun SettingsActivity.extensionsPage(list: LinearLayout) {
    list.addView(
        text(getString(R.string.ext_intro), 13.5f, m3.onSurfaceVariant).apply {
            setLineSpacing(2 * dp, 1f)
            setPadding((24 * dp).toInt(), (8 * dp).toInt(), (24 * dp).toInt(), (10 * dp).toInt())
        },
    )

    val host = liveExtensionsHost()
    val cardsHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    list.addView(cardsHost, LinearLayout.LayoutParams(-1, -2))

    if (host == null) {
        renderExtensionsList(cardsHost, null, emptyList(), emptyMap())
        return
    }

    // Show already-discovered extensions immediately with 0 UI-thread PM IPC, then refresh discovery & app icons
    // off the main thread.
    val cached = host.installedCached()
    if (cached != null) {
        renderExtensionsList(cardsHost, host, cached, emptyMap())
    }

    val pm = applicationContext.packageManager
    ExtensionsRuntime.executeOrch {
        val fresh = host.installed(fresh = true)
        val icons = HashMap<String, Drawable>(fresh.size)
        for (ext in fresh) {
            runCatching { pm.getApplicationIcon(ext.pkg) }.getOrNull()?.let { icons[ext.pkg] = it }
        }
        runOnUiThread {
            if (isDestroyed || page != EXTENSIONS_PAGE || cardsHost.parent == null) return@runOnUiThread
            renderExtensionsList(cardsHost, liveExtensionsHost(), fresh, icons)
        }
    }
}

private fun liveExtensionsHost(): ExtensionsHost? =
    MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.extensions

private fun SettingsActivity.renderExtensionsList(
    container: LinearLayout,
    host: ExtensionsHost?,
    installed: List<ExtMeta>,
    icons: Map<String, Drawable>,
) {
    container.removeAllViews()
    if (host == null || installed.isEmpty()) {
        container.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                housing(this, PANEL_RADIUS * dp)
                elevation = PANEL_REST * dp
                setPadding((24 * dp).toInt(), (28 * dp).toInt(), (24 * dp).toInt(), (28 * dp).toInt())
                addView(
                    ImageView(context).apply {
                        setImageDrawable(symbol("widgets", m3.onPrimaryContainer, 26f))
                        scaleType = ImageView.ScaleType.CENTER
                        background = if (m3.housing) well(24 * dp) else rounded(m3.primaryContainer, 24 * dp)
                    },
                    LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt()),
                )
                addView(
                    text(getString(R.string.ext_none_headline), 16f, m3.onSurface, medium = true).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, (14 * dp).toInt(), 0, (4 * dp).toInt())
                    },
                )
                addView(
                    text(getString(R.string.ext_none_info), 13.5f, m3.onSurfaceVariant).apply {
                        gravity = Gravity.CENTER
                        setLineSpacing(2 * dp, 1f)
                    },
                )
            },
            LinearLayout.LayoutParams(-1, -2).apply {
                setMargins((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
            },
        )
        return
    }

    val activeCount = installed.count { host.pref(it.pkg).enabled }
    container.addView(
        legend(getString(R.string.ext_active_count, activeCount, installed.size), 11.5f).apply {
            setPaddingRelative((24 * dp).toInt(), (8 * dp).toInt(), (24 * dp).toInt(), (10 * dp).toInt())
        },
    )

    val nowUptime = SystemClock.uptimeMillis()
    // Darkened green in light mode so 11–12 sp status pills hold >4.5:1 WCAG AA contrast over tinted surfaces.
    val okInk = if (m3.dark) m3.on else 0xFF2B691E.toInt()
    val fallbackIcon = symbol("widgets", m3.onPrimaryContainer)

    for (ext in installed) {
        val pref = host.pref(ext.pkg)
        val breaker = host.breakerStatus(ext.pkg)

        val card =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                housing(this, PANEL_RADIUS * dp)
                elevation = PANEL_REST * dp
                clipToOutline = true
            }

        val appIcon = icons[ext.pkg] ?: fallbackIcon
        val toggle = Toggle(this, pref.enabled)
        fun flip() {
            val h = liveExtensionsHost() ?: return
            val next = !h.pref(ext.pkg).enabled
            if (next) {
                val msg =
                    if (ext.hasInternet) getString(R.string.ext_enable_net_msg, hooksLabel(ext))
                    else getString(R.string.ext_enable_local_msg, hooksLabel(ext))
                dialog()
                    .setTitle(getString(R.string.ext_enable_net_title, ext.label))
                    .setMessage(msg)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.ext_enable) { _, _ ->
                        liveExtensionsHost()?.setEnabled(ext, true)
                        refresh()
                    }
                    .show()
            } else {
                h.setEnabled(ext, false)
                refresh()
            }
        }

        // Primary header row: framed icon + title & always-visible trust pill + concise summary + master switch.
        val trustInk = if (ext.hasInternet) m3.error else okInk
        val trustTint = if (ext.hasInternet) m3.error else m3.on
        val trustBg = (trustTint and 0x00FFFFFF) or 0x1E000000
        val trustPill =
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(trustBg, 10 * dp)
                setPadding((7 * dp).toInt(), (2 * dp).toInt(), (8 * dp).toInt(), (2 * dp).toInt())
                addView(
                    ImageView(context).apply {
                        setImageDrawable(symbol(if (ext.hasInternet) "globe" else "shield", trustInk, 12f))
                    },
                    LinearLayout.LayoutParams((12 * dp).toInt(), (12 * dp).toInt()).apply {
                        marginEnd = (4 * dp).toInt()
                    },
                )
                addView(
                    text(
                        getString(if (ext.hasInternet) R.string.ext_pill_internet else R.string.ext_pill_offline),
                        11f,
                        trustInk,
                        medium = true,
                    ),
                )
            }

        val headerRow =
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding((16 * dp).toInt(), (14 * dp).toInt(), (16 * dp).toInt(), (14 * dp).toInt())
                background = pressable(null)
                setOnClickListener { flip() }
                readAsSwitch(toggle)

                val iconFrame =
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER
                        background = if (m3.housing) well(14 * dp) else rounded(m3.surfaceHigh, 14 * dp)
                        alpha = if (pref.enabled) 1f else 0.55f
                        val p = (6 * dp).toInt()
                        setPadding(p, p, p, p)
                        addView(
                            ImageView(context).apply {
                                setImageDrawable(appIcon)
                                scaleType = ImageView.ScaleType.FIT_CENTER
                            },
                            LinearLayout.LayoutParams(-1, -1),
                        )
                    }
                addView(
                    iconFrame,
                    LinearLayout.LayoutParams((42 * dp).toInt(), (42 * dp).toInt()).apply {
                        marginEnd = (14 * dp).toInt()
                    },
                )

                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        // Label takes weight 1f so long 40-char extension names ellipsize cleanly without ever pushing
                        // the Offline/Internet trust pill off-screen.
                        addView(
                            LinearLayout(context).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                addView(
                                    text(ext.label, 15.5f, m3.onSurface, medium = true).apply {
                                        maxLines = 1
                                        ellipsize = TextUtils.TruncateAt.END
                                    },
                                    LinearLayout.LayoutParams(0, -2, 1f),
                                )
                                addView(
                                    trustPill,
                                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = (8 * dp).toInt() },
                                )
                            },
                        )
                        val desc = ext.summary.ifEmpty { hooksLabel(ext) }
                        addView(
                            text(desc, 13f, m3.onSurfaceVariant).apply {
                                maxLines = 2
                                ellipsize = TextUtils.TruncateAt.END
                                setPadding(0, (3 * dp).toInt(), 0, 0)
                            },
                        )
                    },
                    LinearLayout.LayoutParams(0, -2, 1f),
                )

                addView(toggle, LinearLayout.LayoutParams(-2, -2).apply { marginStart = (12 * dp).toInt() })
            }
        card.addView(headerRow)

        // Persisted trust revocation warning banner (if any).
        if (pref.revokedReason.isNotEmpty()) {
            val (rTitle, rInfo) =
                when (pref.revokedReason) {
                    EXT_REVOKE_CERT -> R.string.ext_revoked_cert_title to R.string.ext_revoked_cert_info
                    EXT_REVOKE_NETWORK -> R.string.ext_revoked_title to R.string.ext_revoked_info
                    else -> R.string.ext_revoked_title to R.string.ext_revoked_info
                }
            card.addView(statusBanner(getString(rTitle), getString(rInfo), m3.error))
        }

        // Circuit-breaker alert banner when slow, crashing, or auto-paused.
        if (pref.enabled && (breaker.autoPaused || breaker.inCooldown(nowUptime))) {
            val title =
                if (breaker.autoPaused) getString(R.string.ext_paused_title) else getString(R.string.ext_cooldown_title)
            val detail = getString(R.string.ext_error_detail, breaker.lastReason.ifEmpty { "error" }, breaker.failures)
            card.addView(
                statusBanner(title, detail, m3.signalInk, actionLabel = getString(R.string.ext_retry)) {
                    liveExtensionsHost()?.retry(ext)
                    refresh()
                },
            )
        }

        // Progressive disclosure: recessed segmented hook bar + quiet utility strip only while enabled.
        if (pref.enabled) {
            val orderedCaps = listOf(ExtCap.GLANCE, ExtCap.CARD, ExtCap.SEARCH).filter { it in ext.caps }
            if (orderedCaps.isNotEmpty()) {
                val tray =
                    LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        background = if (m3.housing) well(14 * dp) else rounded(m3.surfaceContainer, 14 * dp)
                        val p = (3 * dp).toInt()
                        setPadding(p, p, p, p)
                        for ((i, cap) in orderedCaps.withIndex()) {
                            val on = isCapEnabled(ext, pref, cap)
                            val label =
                                getString(
                                    when (cap) {
                                        ExtCap.GLANCE -> R.string.ext_cap_glance
                                        ExtCap.CARD -> R.string.ext_cap_cards_short
                                        ExtCap.SEARCH -> R.string.ext_cap_search_short
                                    },
                                )
                            val keyBg =
                                if (on) {
                                    if (m3.housing) housingFace(m3.raised, 11 * dp) else rounded(m3.surface, 11 * dp)
                                } else null
                            val fg = if (on) m3.onSurface else m3.onSurfaceVariant
                            val seg =
                                LinearLayout(context).apply {
                                    gravity = Gravity.CENTER
                                    minimumHeight = (42 * dp).toInt()
                                    setPadding((8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
                                    background = pressable(keyBg, 11 * dp, fg)
                                    contentDescription = "${ext.label} $label"
                                    readAsCheckable(on)
                                    setOnClickListener {
                                        liveExtensionsHost()?.setCapEnabled(ext, cap, !on)
                                        refresh()
                                    }
                                    val dotColor =
                                        if (on) m3.on else (m3.outlineVariant and 0x00FFFFFF) or 0xAA000000.toInt()
                                    addView(
                                        View(context).apply { background = rounded(dotColor, 3 * dp) },
                                        LinearLayout.LayoutParams((6 * dp).toInt(), (6 * dp).toInt()).apply {
                                            marginEnd = (6 * dp).toInt()
                                        },
                                    )
                                    addView(
                                        text(label, 12.5f, fg, medium = on).apply {
                                            maxLines = 1
                                            ellipsize = TextUtils.TruncateAt.END
                                            if (!on) alpha = 0.75f
                                        },
                                    )
                                }
                            addView(
                                seg,
                                LinearLayout.LayoutParams(0, -2, 1f).apply {
                                    if (i > 0) marginStart = (3 * dp).toInt()
                                },
                            )
                        }
                    }
                card.addView(
                    tray,
                    LinearLayout.LayoutParams(-1, -2).apply {
                        setMargins((14 * dp).toInt(), 0, (14 * dp).toInt(), (8 * dp).toInt())
                    },
                )
            }

            // Quiet single-row utility footer: horizontally scrollable search chips on left so Configure never clips.
            val searchOn = isCapEnabled(ext, pref, ExtCap.SEARCH)
            if (searchOn || ext.hasSettings) {
                val utilRow =
                    LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding((14 * dp).toInt(), (2 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt())

                        val leftChips =
                            LinearLayout(context).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                if (searchOn) {
                                    val prefix = effectiveSearchPrefix(ext, pref)
                                    val prefixOnly = effectivePrefixOnly(ext, pref)
                                    addView(
                                        outlinedChip(
                                            icon = "search",
                                            label = getString(R.string.ext_prefix_chip, prefix),
                                            active = false,
                                            activeInk = okInk,
                                            checkable = false,
                                        ) {
                                            editSearchPrefix(ext, prefix)
                                        },
                                    )
                                    if (!ext.hasInternet) {
                                        addView(
                                            outlinedChip(
                                                icon = null,
                                                label = getString(R.string.ext_all_queries_short),
                                                active = !prefixOnly,
                                                activeInk = okInk,
                                                checkable = true,
                                            ) {
                                                if (prefixOnly) {
                                                    dialog()
                                                        .setTitle(
                                                            getString(
                                                                R.string.ext_all_queries_confirm_title,
                                                                ext.label,
                                                            ),
                                                        )
                                                        .setMessage(R.string.ext_all_queries_confirm_msg)
                                                        .setNegativeButton(R.string.cancel, null)
                                                        .setPositiveButton(R.string.ok) { _, _ ->
                                                            liveExtensionsHost()?.setAllowAllQueries(ext, true)
                                                            refresh()
                                                        }
                                                        .show()
                                                } else {
                                                    liveExtensionsHost()?.setAllowAllQueries(ext, false)
                                                    refresh()
                                                }
                                            },
                                            LinearLayout.LayoutParams(-2, -2).apply { marginStart = (8 * dp).toInt() },
                                        )
                                    }
                                }
                            }
                        addView(
                            HorizontalScrollView(context).apply {
                                isHorizontalScrollBarEnabled = false
                                addView(leftChips)
                            },
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (6 * dp).toInt() },
                        )

                        if (ext.hasSettings) {
                            addView(
                                LinearLayout(context).apply {
                                    gravity = Gravity.CENTER_VERTICAL
                                    minimumHeight = (40 * dp).toInt()
                                    background = pressable(null, 14 * dp, m3.onSurface)
                                    setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
                                    setOnClickListener {
                                        val ok = liveExtensionsHost()?.openSettings(ext) == true
                                        if (!ok) toast(R.string.cant_open, ext.label)
                                    }
                                    addView(
                                        ImageView(context).apply {
                                            setImageDrawable(symbol("settings", m3.onSurface, 15f))
                                        },
                                        LinearLayout.LayoutParams((15 * dp).toInt(), (15 * dp).toInt()).apply {
                                            marginEnd = (6 * dp).toInt()
                                        },
                                    )
                                    addView(text(getString(R.string.ext_configure), 12.5f, m3.onSurface, medium = true))
                                },
                            )
                        }
                    }
                card.addView(utilRow)
            } else {
                card.setPadding(0, 0, 0, (6 * dp).toInt())
            }
        }

        container.addView(
            card,
            LinearLayout.LayoutParams(-1, -2).apply {
                setMargins((16 * dp).toInt(), 0, (16 * dp).toInt(), (12 * dp).toInt())
            },
        )
    }
}

private fun View.readAsCheckable(checked: Boolean) {
    accessibilityDelegate =
        object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = CheckBox::class.java.name
                info.isCheckable = true
                info.isChecked = checked
            }

            override fun onInitializeAccessibilityEvent(host: View, event: AccessibilityEvent) {
                super.onInitializeAccessibilityEvent(host, event)
                event.className = CheckBox::class.java.name
                event.isChecked = checked
            }
        }
}

private fun SettingsActivity.statusBanner(
    title: String,
    detail: String,
    accent: Int,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
): LinearLayout =
    LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = rounded((accent and 0x00FFFFFF) or 0x18000000, 14 * dp)
        setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
        layoutParams =
            LinearLayout.LayoutParams(-1, -2).apply {
                setMargins((14 * dp).toInt(), 0, (14 * dp).toInt(), (12 * dp).toInt())
            }
        addView(
            ImageView(context).apply { setImageDrawable(symbol("info", accent, 18f)) },
            LinearLayout.LayoutParams((18 * dp).toInt(), (18 * dp).toInt()).apply { marginEnd = (10 * dp).toInt() },
        )
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(title, 13f, accent, medium = true))
                addView(text(detail, 12f, m3.onSurfaceVariant).apply { setPadding(0, (2 * dp).toInt(), 0, 0) })
            },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        if (actionLabel != null && onAction != null) {
            addView(
                tonalButton(actionLabel, onAction),
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = (8 * dp).toInt() },
            )
        }
    }

private fun SettingsActivity.outlinedChip(
    icon: String?,
    label: String,
    active: Boolean,
    activeInk: Int,
    checkable: Boolean,
    onClick: () -> Unit,
): LinearLayout {
    val bg = if (active) (m3.on and 0x00FFFFFF) or 0x1E000000 else 0
    val stroke = if (active) (m3.on and 0x00FFFFFF) or 0x55000000 else m3.outlineVariant
    val fg = if (active) activeInk else m3.onSurfaceVariant
    return LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = (38 * dp).toInt()
        background = pressable(rounded(bg, 14 * dp, stroke, dp), 14 * dp, fg)
        setPadding((10 * dp).toInt(), (7 * dp).toInt(), (11 * dp).toInt(), (7 * dp).toInt())
        if (checkable) readAsCheckable(active)
        setOnClickListener { onClick() }
        if (icon != null) {
            addView(
                ImageView(context).apply { setImageDrawable(symbol(icon, fg, 14f)) },
                LinearLayout.LayoutParams((14 * dp).toInt(), (14 * dp).toInt()).apply { marginEnd = (5 * dp).toInt() },
            )
        } else if (active) {
            addView(
                View(context).apply { background = rounded(activeInk, 3 * dp) },
                LinearLayout.LayoutParams((6 * dp).toInt(), (6 * dp).toInt()).apply { marginEnd = (6 * dp).toInt() },
            )
        }
        addView(
            text(label, 12f, fg, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
        )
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
            liveExtensionsHost()?.setSearchPrefix(ext.pkg, sanitizePrefix(input.text.toString()))
            refresh()
        }
        .show()
}
