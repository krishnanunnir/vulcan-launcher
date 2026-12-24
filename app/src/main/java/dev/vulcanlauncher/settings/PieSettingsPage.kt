package dev.vulcanlauncher.settings

import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.home.showPieMenu
import dev.vulcanlauncher.model.ACTION_SYMBOLS
import dev.vulcanlauncher.model.PIE_SLOT_COUNTS
import dev.vulcanlauncher.model.PieConfig
import dev.vulcanlauncher.model.actionName
import dev.vulcanlauncher.model.pieSlotCenter
import dev.vulcanlauncher.model.resolvePieSlots
import dev.vulcanlauncher.panel
import dev.vulcanlauncher.showPage
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.pickList
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text

/** Settings subpage ID for the radial Pie quick-launch menu under Gestures & inputs. */
const val PIE_MENU_PAGE = "PieMenu"

fun SettingsActivity.pieMenuLink(): View {
    val config = store.pieConfig()
    val assigned = config.slots.count { it.isNotEmpty() }
    val summary =
        if (assigned > 0) getString(R.string.pie_summary_assigned, config.slotCount, assigned)
        else getString(R.string.pie_summary_auto, config.slotCount)
    return listItem(
        symbol("pie", m3.onPrimaryContainer),
        getString(R.string.pie_settings_title),
        summary,
        tonalIcon = true,
    ) {
        showPage(PIE_MENU_PAGE)
    }
}

fun SettingsActivity.pieMenuPage(list: LinearLayout) {
    val config = store.pieConfig()
    val counts = home.launches()
    val hidden = home.repo.spaces.hidden
    val frequentKeys =
        home.repo.apps.values
            .filter { home.repo.spaces.shows(it, dev.vulcanlauncher.model.Surface.SUGGEST, hidden) }
            .sortedWith(
                compareByDescending<dev.vulcanlauncher.model.App> { counts.optInt(it.key) }
                    .thenBy { home.repo.label(it) },
            )
            .map { it.key }
    val resolved = resolvePieSlots(config, frequentKeys)

    fun saveAndRefresh(next: PieConfig) {
        store.savePieConfig(next)
        showPage(PIE_MENU_PAGE, scroll?.scrollY ?: 0)
    }

    // Helper legend
    list.addView(
        text(getString(R.string.pie_settings_info), 13f, m3.onSurfaceVariant).apply {
            setPadding((20 * dp).toInt(), (4 * dp).toInt(), (20 * dp).toInt(), (12 * dp).toInt())
        },
    )

    // Live Appliance Canvas dial preview + 4 / 6 / 8 segmented selector
    val preview =
        object : View(this) {
                private val face = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = m3.raised }
                private val well = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = m3.well }
                private val stroke =
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = m3.outlineVariant
                        style = Paint.Style.STROKE
                        strokeWidth = maxOf(1f, dp)
                    }
                private val filled = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = m3.onSurface }
                private val auto = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = m3.outline }

                override fun onDraw(c: Canvas) {
                    val cx = width / 2f
                    val cy = height / 2f
                    val outer = minOf(width, height) * 0.44f
                    val ring = outer * 0.67f
                    val inner = outer * 0.32f
                    c.drawCircle(cx, cy, outer, face)
                    c.drawCircle(cx, cy, outer, stroke)
                    c.drawCircle(cx, cy, inner, well)
                    c.drawCircle(cx, cy, inner, stroke)
                    for (i in 0 until config.slotCount) {
                        val (sx, sy) = pieSlotCenter(cx, cy, ring, i, config.slotCount)
                        val explicit = config.slots.getOrNull(i).orEmpty().isNotEmpty()
                        c.drawCircle(sx, sy, 6f * dp, if (explicit) filled else auto)
                    }
                }
            }
            .apply {
                layoutParams =
                    LinearLayout.LayoutParams(-1, (132 * dp).toInt()).apply {
                        topMargin = (8 * dp).toInt()
                        bottomMargin = (8 * dp).toInt()
                    }
            }

    val countRow =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (14 * dp).toInt())
            addView(
                text(getString(R.string.pie_slot_count), 15f, m3.onSurface),
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            addView(
                sheetTabs(
                    tabs = PIE_SLOT_COUNTS.map { it.toString() },
                    chosen = PIE_SLOT_COUNTS.indexOf(config.slotCount).coerceAtLeast(0),
                ) { idx ->
                    val nextCount = PIE_SLOT_COUNTS[idx]
                    if (nextCount != config.slotCount) {
                        val resized = List(nextCount) { i -> config.slots.getOrNull(i).orEmpty() }
                        saveAndRefresh(PieConfig(nextCount, resized))
                    }
                },
                LinearLayout.LayoutParams((164 * dp).toInt(), -2),
            )
        }
    panel(list, getString(R.string.sec_pie_dial), listOf(preview, countRow))

    // Individual slots editor
    val slotRows =
        (0 until config.slotCount).map { idx ->
            val explicit = config.slots.getOrNull(idx).orEmpty()
            val effective = resolved.getOrNull(idx).orEmpty()
            val title = getString(R.string.pie_slot_n, idx + 1)
            val summary =
                when {
                    explicit.isNotEmpty() -> actionName(explicit, home.repo::appLabel)
                    effective.isNotEmpty() ->
                        getString(R.string.pie_slot_auto, actionName(effective, home.repo::appLabel))
                    else -> getString(R.string.pie_slot_empty)
                }
            val icon =
                when {
                    effective.startsWith("app:") ->
                        home.repo.app(effective.removePrefix("app:"))?.let(home.repo::icon)
                            ?: symbol("apps", m3.onSurfaceVariant)
                    effective.startsWith("shortcut:") ->
                        home.repo.shortcutOf(effective)?.let { home.repo.shortcutIcon(it) }
                            ?: symbol("link", m3.onSurfaceVariant)
                    effective.startsWith("url:") -> symbol("globe", m3.onSurfaceVariant)
                    effective.isNotEmpty() -> symbol(ACTION_SYMBOLS[effective] ?: "sparkle", m3.onSurfaceVariant)
                    else -> symbol("add", m3.onSurfaceVariant)
                }
            listItem(icon, title, summary) {
                pickPieSlotTarget(idx, explicit) { picked ->
                    val updated = List(config.slotCount) { i -> config.slots.getOrNull(i).orEmpty() }.toMutableList()
                    updated[idx] = picked
                    saveAndRefresh(PieConfig(config.slotCount, updated))
                }
            }
        }
    panel(list, getString(R.string.sec_pie_slots), slotRows)

    // Quick actions panel
    val actions =
        listOf(
            listItem(
                symbol("sparkle", m3.onPrimaryContainer),
                getString(R.string.pie_fill_frequent),
                getString(R.string.pie_fill_frequent_info),
                tonalIcon = true,
            ) {
                val filled = frequentKeys.take(config.slotCount).map { "app:$it" }
                saveAndRefresh(PieConfig(config.slotCount, filled))
            },
            listItem(
                symbol("pie", m3.onPrimaryContainer),
                getString(R.string.pie_preview_now),
                getString(R.string.pie_preview_now_info),
                tonalIcon = true,
            ) {
                finish()
                home.root.post { home.showPieMenu() }
            },
            listItem(
                symbol("delete", m3.onSurfaceVariant),
                getString(R.string.pie_clear_all),
                getString(R.string.pie_clear_all_info),
            ) {
                saveAndRefresh(PieConfig(config.slotCount, emptyList()))
            },
        )
    panel(list, getString(R.string.sec_pie_actions), actions)
}

private fun SettingsActivity.pickPieSlotTarget(index: Int, current: String, onPicked: (String) -> Unit) {
    val options = buildList {
        add("app" to getString(R.string.pie_pick_app))
        add("action" to getString(R.string.pie_pick_action))
        if (current.isNotEmpty()) add("clear" to getString(R.string.pie_slot_reset_auto))
    }
    sheet()
        .setTitle(getString(R.string.pie_slot_n, index + 1))
        .setItems(options.map { it.second }.toTypedArray()) { _, which ->
            when (options[which].first) {
                "app" -> {
                    val apps = home.repo.apps.values.sortedBy { home.repo.label(it).lowercase() }
                    pickList(
                        getString(R.string.pie_pick_app),
                        apps.map { home.repo.icon(it) to home.repo.label(it) },
                        appIcon = true,
                        search = true,
                    ) { i ->
                        onPicked("app:${apps[i].key}")
                    }
                }
                "action" -> {
                    val actions = (GESTURE_LAUNCHER_ACTIONS + GESTURE_SYSTEM_ACTIONS).filter { it != "pie" }
                    pickList(
                        getString(R.string.pie_pick_action),
                        actions.map { code ->
                            symbol(ACTION_SYMBOLS[code] ?: "sparkle", m3.onSurfaceVariant) to
                                actionName(code, home.repo::appLabel)
                        },
                    ) { i ->
                        onPicked(actions[i])
                    }
                }
                "clear" -> onPicked("")
            }
        }
        .show()
}
