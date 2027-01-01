package dev.vulcanlauncher.settings

import android.app.AlertDialog
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.applyChoice
import dev.vulcanlauncher.model.ACTIONS
import dev.vulcanlauncher.model.ACTION_NAMES
import dev.vulcanlauncher.model.ACTION_SYMBOLS
import dev.vulcanlauncher.model.Choice
import dev.vulcanlauncher.model.LEGACY_INTENT
import dev.vulcanlauncher.model.URI_ACTION
import dev.vulcanlauncher.model.actionName
import dev.vulcanlauncher.model.choiceOf
import dev.vulcanlauncher.model.chunks
import dev.vulcanlauncher.model.urlAction
import dev.vulcanlauncher.ui.housingFace
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.well
import kotlin.math.roundToInt

/**
 * Gestures & inputs rows and 3-tab Action Picker bottom sheet (docs/SETTINGS-PATTERNS.md).
 *
 * - [homeFirstRow]: concise "Default page first" toggle with AA-readable gating when Home button is already Default
 *   page or Nothing.
 * - [gestureActionRow]: drawn Canvas motion glyph + concise label + trailing action value pill (or quiet "Off" text) so
 *   active bindings stand out at a glance.
 * - [openGestureActionSheet]: fixed-height 3-tab bottom sheet (`Launcher | System | Apps`) using [sheetTabDeck] with
 *   auto-tabbing to the current binding, 1-tap action selection, and a header Clear button.
 */
internal val GESTURE_LAUNCHER_ACTIONS =
    listOf(
        "drawer",
        "now",
        "search",
        "defaultpage",
        "previews",
        "toggledock",
        "settings",
        "homemenu",
        "widgets",
        "wallpaper",
        "locklayout",
        "private",
    )

internal val GESTURE_SYSTEM_ACTIONS =
    listOf(
        "notifications",
        "quicksettings",
        "togglebar",
        "recents",
        "lock",
        "power",
        "voice",
        "assistant",
        "torch",
        "work",
        "homesettings",
    )

private fun SettingsActivity.gestureTitleAndSub(c: Choice): Pair<String, String?> =
    when (c.key) {
        "g_swipeLeft" -> getString(R.string.gesture_swipeleft_short) to getString(R.string.gesture_swipeleft_sub)
        "g_swipeRight" -> getString(R.string.gesture_swiperight_short) to getString(R.string.gesture_swiperight_sub)
        "g_rotateCw" -> getString(R.string.gesture_rotatecw_short) to null
        "g_rotateCcw" -> getString(R.string.gesture_rotateccw_short) to null
        else -> getString(c.title) to null
    }

private fun actionSymbolName(code: String): String =
    when {
        code.startsWith("page:") -> "carousel"
        code.startsWith("app:") -> "apps"
        code.startsWith("shortcut:") || code.startsWith(LEGACY_INTENT) -> "link"
        code.startsWith("url:") -> "globe"
        code.startsWith(URI_ACTION) -> "bolt"
        else -> ACTION_SYMBOLS[code] ?: "close"
    }

fun SettingsActivity.homeFirstRow(): View {
    val c = choiceOf("homeFirst")!!
    val hb = looks.str("homeButton")
    val active = hb != "defaultpage" && hb != "none"
    val summary =
        if (active) getString(R.string.home_first_info, actionName(hb, home.repo::appLabel))
        else getString(R.string.home_first_unused)
    return sheetToggle(
            title = getString(R.string.home_first_title),
            summary = summary,
            checked = looks[c] == "on",
            enabled = active,
        ) { on ->
            applyChoice(c, if (on) "on" else "off")
        }
        .apply {
            tag = c.key
        }
}

fun SettingsActivity.gestureActionRow(c: Choice): View {
    val code = looks[c]
    val assigned = code != "none"
    val (title, sub) = gestureTitleAndSub(c)
    val glyphColor = if (assigned) m3.onPrimaryContainer else m3.onSurfaceVariant

    val glyphView =
        ImageView(this).apply {
            setImageDrawable(gestureGlyphDrawable(c.key, glyphColor))
            scaleType = ImageView.ScaleType.FIT_CENTER
            val p = (8 * dp).roundToInt()
            setPadding(p, p, p, p)
            background =
                if (assigned) rounded(m3.primaryContainer, 10 * dp)
                else if (m3.housing) well(10 * dp) else rounded(m3.well, 10 * dp)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    val labelText = if (assigned) actionName(code, home.repo::appLabel) else getString(R.string.off)
    // Stack the action pill below the gesture title when both wouldn't fit side-by-side (e.g. 1.5x font scale or long
    // German gesture/action labels), preventing mid-word breaks and truncated action pills.
    val rowAvailPx = minOf(resources.displayMetrics.widthPixels, (640 * dp).roundToInt()) - (96 * dp)
    val titlePaint =
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 15f * resources.displayMetrics.scaledDensity
        }
    val pillPaint =
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 12.5f * resources.displayMetrics.scaledDensity
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
    val pillWidthPx =
        if (assigned) pillPaint.measureText(labelText) + 39f * dp else pillPaint.measureText(labelText) + 8f * dp
    val stackAction = assigned && (titlePaint.measureText(title) + pillWidthPx + 16f * dp > rowAvailPx)

    val trailing: View =
        if (assigned) {
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background =
                    if (m3.housing) housingFace(m3.raised, 999 * dp)
                    else rounded(m3.raised, 999 * dp, m3.outlineVariant, dp)
                setPaddingRelative(
                    (9 * dp).roundToInt(),
                    (5 * dp).roundToInt(),
                    (10 * dp).roundToInt(),
                    (5 * dp).roundToInt(),
                )
                addView(
                    ImageView(context).apply {
                        setImageDrawable(symbol(actionSymbolName(code), m3.onSurfaceVariant))
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    LinearLayout.LayoutParams((14 * dp).roundToInt(), (14 * dp).roundToInt()).apply {
                        marginEnd = (6 * dp).roundToInt()
                    },
                )
                addView(
                    text(labelText, 12.5f, m3.onSurface, medium = true).apply {
                        maxLines = if (stackAction) 2 else 1
                        ellipsize = TextUtils.TruncateAt.END
                        if (!stackAction) maxWidth = (156 * dp).roundToInt()
                    },
                )
            }
        } else {
            text(labelText, 12.5f, m3.onSurfaceVariant).apply {
                setPaddingRelative((4 * dp).roundToInt(), 0, (4 * dp).roundToInt(), 0)
            }
        }

    return LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = (54 * dp).roundToInt()
        setPaddingRelative(
            (16 * dp).roundToInt(),
            (9 * dp).roundToInt(),
            (16 * dp).roundToInt(),
            (9 * dp).roundToInt(),
        )
        isFocusable = true
        background = pressable(null)
        addView(
            glyphView,
            LinearLayout.LayoutParams((36 * dp).roundToInt(), (36 * dp).roundToInt()).apply {
                marginEnd = (14 * dp).roundToInt()
            },
        )
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(title, 15f, m3.onSurface))
                if (sub != null) {
                    addView(text(sub, 12.5f, m3.onSurfaceVariant))
                }
                if (stackAction) {
                    addView(
                        trailing,
                        LinearLayout.LayoutParams(-2, -2).apply { topMargin = (6 * dp).roundToInt() },
                    )
                }
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { if (!stackAction) marginEnd = (10 * dp).roundToInt() },
        )
        if (!stackAction) addView(trailing)
        setOnClickListener { openGestureActionSheet(c) }
        tag = c.key
    }
}

private fun SettingsActivity.openGestureActionSheet(c: Choice) {
    val current = looks[c]
    val (title, _) = gestureTitleAndSub(c)
    val initialTab =
        when {
            current in GESTURE_SYSTEM_ACTIONS -> 1
            current.startsWith("app:") ||
                current.startsWith("shortcut:") ||
                current.startsWith(LEGACY_INTENT) ||
                current.startsWith("page:") ||
                current.startsWith("url:") ||
                current.startsWith(URI_ACTION) -> 2
            else -> 0
        }
    var activeTab = initialTab
    var dialog: AlertDialog? = null

    fun applyAndClose(code: String) {
        looks[c] = code
        dialog?.dismiss()
        changed(c.reload)
    }

    val header =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (4 * dp).roundToInt(), 0, (12 * dp).roundToInt())
            val assigned = current != "none"
            addView(
                ImageView(context).apply {
                    setImageDrawable(
                        gestureGlyphDrawable(c.key, if (assigned) m3.onPrimaryContainer else m3.onSurfaceVariant),
                    )
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    val p = (8 * dp).roundToInt()
                    setPadding(p, p, p, p)
                    background =
                        if (assigned) rounded(m3.primaryContainer, 10 * dp)
                        else if (m3.housing) well(10 * dp) else rounded(m3.well, 10 * dp)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams((36 * dp).roundToInt(), (36 * dp).roundToInt()).apply {
                    marginEnd = (12 * dp).roundToInt()
                },
            )
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(title, 17f, m3.onSurface, medium = true))
                    val subText =
                        if (assigned)
                            getString(R.string.action_picker_assigned, actionName(current, home.repo::appLabel))
                        else getString(R.string.action_picker_none_assigned)
                    addView(text(subText, 12.5f, m3.onSurfaceVariant))
                },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (8 * dp).roundToInt() },
            )
            if (assigned) {
                addView(
                    text(getString(R.string.action_picker_clear), 13f, m3.onSurface, medium = true).apply {
                        gravity = Gravity.CENTER
                        minWidth = (48 * dp).roundToInt()
                        minimumHeight = (48 * dp).roundToInt()
                        setPaddingRelative(
                            (14 * dp).roundToInt(),
                            (6 * dp).roundToInt(),
                            (14 * dp).roundToInt(),
                            (6 * dp).roundToInt(),
                        )
                        val bg =
                            if (m3.housing) housingFace(m3.raised, 999 * dp)
                            else rounded(m3.raised, 999 * dp, m3.outlineVariant, dp)
                        background = pressable(bg, 999 * dp)
                        setOnClickListener {
                            tick()
                            applyAndClose("none")
                        }
                    },
                )
            }
        }

    fun actionGrid(codes: List<String>): View {
        val gap = (8 * dp).roundToInt()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            codes.chunks(2).forEachIndexed { rowIdx, pair ->
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        isBaselineAligned = false
                        pair.forEachIndexed { colIdx, code ->
                            val selected = code == current
                            val labelRes = ACTION_NAMES[ACTIONS.indexOf(code)]
                            val card =
                                LinearLayout(context).apply {
                                    gravity = Gravity.CENTER_VERTICAL
                                    minimumHeight = (50 * dp).roundToInt()
                                    setPaddingRelative(
                                        (10 * dp).roundToInt(),
                                        (8 * dp).roundToInt(),
                                        (10 * dp).roundToInt(),
                                        (8 * dp).roundToInt(),
                                    )
                                    val bg =
                                        if (selected) rounded(m3.raised, 14 * dp, m3.onSurface, 2f * dp)
                                        else if (m3.housing) housingFace(m3.surfaceContainer, 14 * dp)
                                        else rounded(m3.surfaceContainer, 14 * dp, m3.outlineVariant, dp)
                                    background = pressable(bg, 14 * dp)
                                    radioAccessibility(selected)
                                    contentDescription = getString(labelRes)
                                    addView(
                                        ImageView(context).apply {
                                            setImageDrawable(
                                                symbol(
                                                    actionSymbolName(code),
                                                    if (selected) m3.onSurface else m3.onSurfaceVariant,
                                                ),
                                            )
                                            scaleType = ImageView.ScaleType.FIT_CENTER
                                            val p = (5 * dp).roundToInt()
                                            setPadding(p, p, p, p)
                                            background =
                                                if (selected) rounded(m3.primaryContainer, 8 * dp)
                                                else rounded(m3.well, 8 * dp)
                                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                        },
                                        LinearLayout.LayoutParams((28 * dp).roundToInt(), (28 * dp).roundToInt())
                                            .apply { marginEnd = (9 * dp).roundToInt() },
                                    )
                                    addView(
                                        text(getString(labelRes), 13f, m3.onSurface, medium = selected).apply {
                                            maxLines = 2
                                            ellipsize = TextUtils.TruncateAt.END
                                        },
                                        LinearLayout.LayoutParams(0, -2, 1f),
                                    )
                                    if (selected) {
                                        addView(
                                            View(context).apply {
                                                background = rounded(m3.signal, 99 * dp)
                                            },
                                            LinearLayout.LayoutParams((7 * dp).roundToInt(), (7 * dp).roundToInt())
                                                .apply { marginStart = (6 * dp).roundToInt() },
                                        )
                                    }
                                    setOnClickListener {
                                        tick()
                                        applyAndClose(code)
                                    }
                                }
                            addView(
                                card,
                                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                                    if (colIdx > 0) marginStart = gap
                                },
                            )
                        }
                        if (pair.size == 1) {
                            addView(
                                View(context),
                                // Match the card's height: a 1 px spacer collapsed the row, and the last card with it.
                                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                                    marginStart = gap
                                },
                            )
                        }
                    },
                    LinearLayout.LayoutParams(-1, -2).apply { if (rowIdx > 0) topMargin = gap },
                )
            }
        }
    }

    val appsPage =
        sheetPanel(
            listOf(
                listItem(
                    symbol("apps", m3.onPrimaryContainer),
                    getString(R.string.open_app_item),
                    getString(R.string.action_open_app_info),
                    tonalIcon = true,
                ) {
                    dialog?.dismiss()
                    pickApp(getString(R.string.open_app)) {
                        looks[c] = "app:${it.key}"
                        changed(c.reload)
                    }
                },
                listItem(
                    symbol("globe", m3.onPrimaryContainer),
                    getString(R.string.open_website_item),
                    getString(R.string.open_website_info),
                    tonalIcon = true,
                ) {
                    dialog?.dismiss()
                    askWebsiteUrl(urlAction(current).orEmpty()) {
                        looks[c] = it
                        changed(c.reload)
                    }
                },
                listItem(
                    symbol("bolt", m3.onPrimaryContainer),
                    getString(R.string.intent_uri_item),
                    getString(R.string.intent_uri_info),
                    tonalIcon = true,
                ) {
                    dialog?.dismiss()
                    askIntentUri(current.takeIf { it.startsWith(URI_ACTION) }.orEmpty()) {
                        looks[c] = it
                        changed(c.reload)
                    }
                },
                listItem(
                    symbol("link", m3.onPrimaryContainer),
                    getString(R.string.app_shortcut_item),
                    getString(R.string.action_shortcut_info),
                    tonalIcon = true,
                ) {
                    dialog?.dismiss()
                    pickShortcut {
                        looks[c] = it
                        changed(c.reload)
                    }
                },
                listItem(
                    symbol("carousel", m3.onPrimaryContainer),
                    getString(R.string.jump_to_page_item),
                    getString(R.string.action_jump_page_info),
                    tonalIcon = true,
                ) {
                    dialog?.dismiss()
                    sheet()
                        .setTitle(R.string.page)
                        .setItems(Array(home.pageLayout.pages) { getString(R.string.page_n, it + 1) }) { _, p ->
                            looks[c] = "page:$p"
                            changed(c.reload)
                        }
                        .show()
                },
            ),
        )

    val pages = listOf(actionGrid(GESTURE_LAUNCHER_ACTIONS), actionGrid(GESTURE_SYSTEM_ACTIONS), appsPage)
    val tabLabels =
        listOf(
            getString(R.string.panel_launcher),
            getString(R.string.action_tab_system),
            getString(R.string.now_card_apps),
        )
    val tabsHolder = FrameLayout(this)
    val deck = sheetTabDeck(pages, activeTab)

    fun rebuildTabs() {
        tabsHolder.removeAllViews()
        tabsHolder.addView(
            sheetTabs(tabLabels, activeTab) { idx ->
                activeTab = idx
                pages.forEachIndexed { i, page ->
                    val shown = i == activeTab
                    page.visibility = if (shown) View.VISIBLE else View.INVISIBLE
                    page.importantForAccessibility =
                        if (shown) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                        else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                }
                rebuildTabs()
            },
            FrameLayout.LayoutParams(-1, -2),
        )
    }
    rebuildTabs()

    val body =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(header, LinearLayout.LayoutParams(-1, -2))
            addView(
                tabsHolder,
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (12 * dp).roundToInt() },
            )
            addView(deck, LinearLayout.LayoutParams(-1, -2))
        }

    val scroller =
        ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            val h = (16 * dp).roundToInt()
            setPadding(h, (12 * dp).roundToInt(), h, (16 * dp).roundToInt())
            clipToPadding = false
            addView(body, FrameLayout.LayoutParams(-1, -2))
        }

    dialog = sheet().setView(scroller).show()
}

// ---- Drawn Canvas motion glyphs for every gesture & Home button ----

private fun SettingsActivity.gestureGlyphDrawable(key: String, color: Int): Drawable =
    canvasDrawable(20f, 20f) { c, w, h ->
        val stroke =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.STROKE
                strokeWidth = 1.9f * dp
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        val fill =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.FILL
            }
        val s = minOf(w, h) / 24f
        c.save()
        c.translate((w - 24f * s) / 2f, (h - 24f * s) / 2f)

        fun arrow(x0: Float, y0: Float, x1: Float, y1: Float, head: Float = 4.2f) {
            c.drawLine(x0 * s, y0 * s, x1 * s, y1 * s, stroke)
            val dx = x1 - x0
            val dy = y1 - y0
            val len = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
            val ux = dx / len
            val uy = dy / len
            val px = -uy
            val py = ux
            val bx = x1 - ux * head
            val by = y1 - uy * head
            val p =
                Path().apply {
                    moveTo((bx + px * head * 0.72f) * s, (by + py * head * 0.72f) * s)
                    lineTo(x1 * s, y1 * s)
                    lineTo((bx - px * head * 0.72f) * s, (by - py * head * 0.72f) * s)
                }
            c.drawPath(p, stroke)
        }

        when (key) {
            "homeButton" -> {
                c.drawRoundRect(RectF(4.5f * s, 7.5f * s, 19.5f * s, 16.5f * s), 4.5f * s, 4.5f * s, stroke)
                c.drawCircle(12f * s, 12f * s, 1.8f * s, fill)
            }
            "longMenu" -> for (y in floatArrayOf(7f, 12f, 17f)) c.drawLine(5f * s, y * s, 19f * s, y * s, stroke)
            "g_swipeUp" -> arrow(12f, 19.5f, 12f, 4.5f, 4.8f)
            "g_swipeDown" -> arrow(12f, 4.5f, 12f, 19.5f, 4.8f)
            "g_swipeLeft" -> arrow(19.5f, 12f, 4.5f, 12f, 4.8f)
            "g_swipeRight" -> arrow(4.5f, 12f, 19.5f, 12f, 4.8f)
            "g_swipeUp2" -> {
                arrow(8f, 19.5f, 8f, 5.5f, 3.6f)
                arrow(16f, 19.5f, 16f, 5.5f, 3.6f)
            }
            "g_swipeDown2" -> {
                arrow(8f, 5.5f, 8f, 19.5f, 3.6f)
                arrow(16f, 5.5f, 16f, 19.5f, 3.6f)
            }
            "g_doubleTap" -> {
                c.drawCircle(12f * s, 12f * s, 2.8f * s, fill)
                c.drawCircle(12f * s, 12f * s, 6.2f * s, stroke)
                val dashed =
                    Paint(stroke).apply {
                        pathEffect = DashPathEffect(floatArrayOf(2.5f * s, 3f * s), 0f)
                    }
                c.drawCircle(12f * s, 12f * s, 9.6f * s, dashed)
            }
            "g_doubleTapUp" -> {
                c.drawCircle(12f * s, 17.5f * s, 2.2f * s, fill)
                c.drawCircle(12f * s, 17.5f * s, 4.5f * s, stroke)
                arrow(12f, 11.2f, 12f, 3.8f, 3.6f)
            }
            "g_doubleTapDown" -> {
                c.drawCircle(12f * s, 6.5f * s, 2.2f * s, fill)
                c.drawCircle(12f * s, 6.5f * s, 4.5f * s, stroke)
                arrow(12f, 12.8f, 12f, 20.2f, 3.6f)
            }
            "g_pinchIn" -> {
                arrow(4f, 4f, 10.2f, 10.2f, 3.4f)
                arrow(20f, 20f, 13.8f, 13.8f, 3.4f)
            }
            "g_pinchOut" -> {
                arrow(10.2f, 10.2f, 4f, 4f, 3.4f)
                arrow(13.8f, 13.8f, 20f, 20f, 3.4f)
            }
            "g_rotateCw" -> {
                c.drawArc(RectF(4.5f * s, 4.5f * s, 19.5f * s, 19.5f * s), 35f, 285f, false, stroke)
                val head =
                    Path().apply {
                        moveTo(19.5f * s, 5.5f * s)
                        lineTo(19.5f * s, 10.8f * s)
                        lineTo(14.2f * s, 10.8f * s)
                    }
                c.drawPath(head, stroke)
            }
            "g_rotateCcw" -> {
                c.drawArc(RectF(4.5f * s, 4.5f * s, 19.5f * s, 19.5f * s), 145f, -285f, false, stroke)
                val head =
                    Path().apply {
                        moveTo(4.5f * s, 5.5f * s)
                        lineTo(4.5f * s, 10.8f * s)
                        lineTo(9.8f * s, 10.8f * s)
                    }
                c.drawPath(head, stroke)
            }
        }
        c.restore()
    }
