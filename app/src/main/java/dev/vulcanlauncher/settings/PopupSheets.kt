package dev.vulcanlauncher.settings

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.applyChoice
import dev.vulcanlauncher.model.POPUP_ITEMS
import dev.vulcanlauncher.model.POPUP_PLACES
import dev.vulcanlauncher.model.choiceName
import dev.vulcanlauncher.model.choiceOf
import dev.vulcanlauncher.model.popupItemsOf
import dev.vulcanlauncher.model.popupItemsValue
import dev.vulcanlauncher.ui.Toggle
import dev.vulcanlauncher.ui.readAsSwitch
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import kotlin.math.roundToInt

// Look & feel › Menus & popups: the long-press menu's style and which of its optional actions show (Nova's Popup menu).

/** A long-press menu in [style]: two shortcut rows and a row of action tiles, one panel or ([style] separate) three. */
private fun SettingsActivity.popupGlyph(
    style: String,
    wDp: Float,
    hDp: Float,
    face: Int,
    ink: Int,
    border: Int = 0,
): Drawable =
    canvasDrawable(wDp, hDp) { c: Canvas, w: Float, h: Float ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val gap = if (style == "separate") h * 0.06f else 0f
        val rowH = (h - 2 * gap) * 0.25f
        val tilesH = h - 2 * gap - 2 * rowH
        val r =
            when (style) {
                "square" -> h * 0.05f
                "separate" -> minOf(rowH / 2, h * 0.16f)
                else -> h * 0.22f
            }
        val tops = listOf(0f, rowH + gap, 2 * rowH + 2 * gap)
        val heights = listOf(rowH, rowH, tilesH)
        p.color = face
        if (style == "separate") tops.zip(heights).forEach { (t, hh) -> c.drawRoundRect(0f, t, w, t + hh, r, r, p) }
        else c.drawRoundRect(0f, 0f, w, h, r, r, p)
        if (border != 0) {
            val s =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = border
                    this.style = Paint.Style.STROKE
                    strokeWidth = maxOf(1f, 0.75f * dp)
                }
            val ins = s.strokeWidth / 2f
            if (style == "separate")
                tops.zip(heights).forEach { (t, hh) ->
                    c.drawRoundRect(ins, t + ins, w - ins, t + hh - ins, r, r, s)
                }
            else c.drawRoundRect(ins, ins, w - ins, h - ins, r, r, s)
        }
        p.color = ink
        for (i in 0..1) {
            val cy = tops[i] + rowH / 2
            c.drawCircle(w * 0.12f, cy, rowH * 0.18f, p)
            c.drawRoundRect(w * 0.22f, cy - rowH * 0.08f, w * 0.62f, cy + rowH * 0.08f, rowH, rowH, p)
        }
        if (style != "separate") {
            p.alpha = 0x40
            c.drawRect(0f, 2 * rowH, w, 2 * rowH + maxOf(1f, h * 0.01f), p)
            p.alpha = 0xFF
        }
        for (i in 0..3) c.drawCircle(w * (0.14f + i * 0.24f), tops[2] + tilesH / 2, tilesH * 0.14f, p)
    }

internal fun SettingsActivity.popupStyleRow(): View {
    val c = choiceOf("popupStyle")!!
    val v = looks.str("popupStyle")
    val tileFace = if (m3.dark) m3.surfaceHighest else m3.surfaceHigh
    return thumbRow(
        getString(c.title),
        choiceName(c, c.values.indexOf(v).coerceAtLeast(0)),
        popupGlyph(v, 28f, 24f, tileFace, m3.onSurfaceVariant, border = m3.outlineVariant),
    ) {
        showPopupStyleSheet()
    }
}

private fun SettingsActivity.showPopupStyleSheet() {
    val c = choiceOf("popupStyle")!!
    var chosen = looks.str("popupStyle")
    val preview = ImageView(this)
    val previewFace = if (m3.dark) m3.raised else Color.WHITE
    val previewInk = if (m3.dark) m3.onSurfaceVariant else 0xFF5F6368.toInt()
    val tileFace = if (m3.dark) m3.surfaceHighest else m3.surfaceHigh
    fun showPreview() = preview.setImageDrawable(popupGlyph(chosen, 180f, 108f, previewFace, previewInk))
    val gridHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun rebuildGrid() {
        gridHost.removeAllViews()
        val items =
            c.values.mapIndexed { i, s ->
                VisualCardItem(
                    choiceName(c, i),
                    popupGlyph(s, 52f, 40f, tileFace, m3.onSurfaceVariant, border = m3.outlineVariant),
                )
            }
        gridHost.addView(
            visualCardGrid(items, c.values.indexOf(chosen).coerceAtLeast(0), columns = 3) { i ->
                chosen = c.values[i]
                showPreview()
                rebuildGrid()
            },
        )
    }
    showPreview()
    rebuildGrid()
    val root =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(sheetPreviewStage(preview, wallpaper = true))
            addView(gridHost, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * dp).roundToInt() })
        }
    compositeSheet(R.string.set_popupStyle, root) {
        applyChoice(c, chosen)
        changed()
    }
}

/** The menu's action tiles alone (icon over label), so this row doesn't look like the style row above it. */
private fun SettingsActivity.popupActionsGlyph(wDp: Float, hDp: Float, face: Int, ink: Int): Drawable =
    canvasDrawable(wDp, hDp) { c: Canvas, w: Float, h: Float ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = face
        c.drawRoundRect(0f, h * 0.12f, w, h * 0.88f, h * 0.18f, h * 0.18f, p)
        p.color = ink
        val s = h * 0.2f
        for (i in 0..2) {
            val cx = w * (0.2f + i * 0.3f)
            p.style = Paint.Style.STROKE
            p.strokeWidth = maxOf(1f, 1.3f * dp)
            c.drawRoundRect(cx - s / 2, h * 0.24f, cx + s / 2, h * 0.24f + s, s * 0.3f, s * 0.3f, p)
            p.style = Paint.Style.FILL
            c.drawRoundRect(cx - s * 0.6f, h * 0.6f, cx + s * 0.6f, h * 0.68f, h, h, p)
        }
    }

/** Each optional action's name in this setting. */
private val POPUP_ITEM_NAMES =
    mapOf(
        "uninstall" to R.string.uninstall,
        "store" to R.string.popup_item_store,
        "hide" to R.string.popup_item_hide,
        "widgets" to R.string.widgets,
        "saveApk" to R.string.save_apk,
    )

internal fun SettingsActivity.popupItemsRow(): View {
    val c = choiceOf("popupItems")!!
    val shown = popupItemsOf(looks.str("popupItems"))
    val names =
        POPUP_ITEMS.filter { i -> POPUP_PLACES.any { "$i.$it" in shown } }
            .map { getString(if (it == "hide") R.string.hide else POPUP_ITEM_NAMES.getValue(it)) }
    return thumbRow(
        getString(c.title),
        names.joinToString(", ").ifEmpty { getString(R.string.popup_items_none) },
        popupActionsGlyph(28f, 24f, m3.surfaceHigh, m3.onSurfaceVariant),
    ) {
        showPopupItemsSheet()
    }
}

/** A Home / Drawer switch for each optional action, as Nova's checkbox grid. */
private fun SettingsActivity.showPopupItemsSheet() {
    val c = choiceOf("popupItems")!!
    val shown = popupItemsOf(looks.str("popupItems")).toMutableSet()
    val places = POPUP_PLACES.map { if (it == "home") R.string.popup_place_home else R.string.popup_place_drawer }
    val heads = places.map {
        text(getString(it), 13f, m3.onSurfaceVariant, medium = true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
        }
    }
    // As wide as the widest header, so a large font never breaks "Drawer" mid-word.
    val col = maxOf(64 * dp, heads.maxOf { it.paint.measureText(it.text.toString()) } + 12 * dp).roundToInt()
    fun line(label: View, cells: List<View>) =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            val p = (16 * dp).roundToInt()
            setPadding(p, 0, p / 2, 0)
            minimumHeight = (52 * dp).roundToInt()
            addView(label, LinearLayout.LayoutParams(0, -2, 1f))
            cells.forEach { addView(it, LinearLayout.LayoutParams(col, -2)) }
        }
    val header = line(View(this), heads)
    val rows = POPUP_ITEMS.map { item ->
        val name = getString(POPUP_ITEM_NAMES.getValue(item))
        line(
            text(name, 16f, m3.onSurface),
            POPUP_PLACES.mapIndexed { i, place ->
                val token = "$item.$place"
                val toggle = Toggle(this, token in shown)
                android.widget.FrameLayout(this).apply {
                    addView(toggle, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                    minimumHeight = (48 * dp).roundToInt()
                    contentDescription = "$name, ${getString(places[i])}"
                    readAsSwitch(toggle)
                    setOnClickListener {
                        toggle.checked = !toggle.checked
                        tick()
                        if (toggle.checked) shown += token else shown -= token
                    }
                }
            },
        )
    }
    val root =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                text(getString(R.string.popup_items_info), 14f, m3.onSurfaceVariant).apply {
                    setPadding(0, 0, 0, (12 * dp).roundToInt())
                },
            )
            addView(sheetPanel(listOf(header) + rows))
        }
    compositeSheet(R.string.set_popupItems, root) {
        applyChoice(c, popupItemsValue(shown))
        changed()
    }
}
