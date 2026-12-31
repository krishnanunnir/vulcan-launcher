package dev.vulcanlauncher.home

import android.widget.LinearLayout
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.settings.pickWidgetColor
import dev.vulcanlauncher.settings.sheetSlider
import dev.vulcanlauncher.settings.sheetToggle

// A widget's own look, from its hold menu: padding, colour and which of two overlapping items draws on top. Each is
// kept on the widget's item, so it goes into backups and costs no setting.

/** Puts [new] in place of [item], if home still has it. */
private fun MainActivity.save(item: Item, new: Item) {
    editItems { list ->
        val i = list.indexOfFirst { it === item }.takeIf { it >= 0 } ?: list.indexOf(item)
        if (i >= 0) list[i] = new
    }
}

/** The widget's own Padding: the same as other widgets' (Widget padding), or 0–200% of Android's, shown as it moves. */
fun MainActivity.padWidget(item: Item) {
    val global = looks.int("widgetPadding")
    var same = item.pad < 0
    var pct = if (same) global else item.pad
    var saved = false
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun show() = widgetFlow.previewPadding(item, if (same) global else pct)
    fun build() {
        box.removeAllViews()
        box.addView(
            sheetToggle(getString(R.string.widget_pad_same, "$global%"), checked = same) { on ->
                same = on
                show()
                build()
            },
        )
        val shownPct = if (same) global else pct
        box.addView(
            sheetSlider(
                getString(R.string.widget_padding),
                "$shownPct%",
                8,
                (shownPct / 25).coerceIn(0, 8),
                enabled = !same,
            ) { i, value ->
                pct = i * 25
                value.text = "$pct%"
                show()
            },
        )
    }
    build()
    sheet()
        .setTitle(R.string.widget_padding)
        .setView(box)
        .setPositiveButton(R.string.done) { _, _ ->
            saved = true
            save(item, item.copy(pad = if (same) -1 else pct))
        }
        .setNegativeButton(R.string.cancel, null)
        .setOnDismissListener { if (!saved) widgetFlow.previewPadding(item, if (item.pad < 0) global else item.pad) }
        .show()
}

/** The widget's own colour, that Android 12+ redraws its dynamic colours from; "Phone's colors" undoes it. */
fun MainActivity.tintWidget(item: Item) {
    pickWidgetColor(item.tint) { save(item, item.copy(tint = it.orEmpty())) }
}

/** Draws [item] over ([front]) or under the items that share its cells without collapsing equal duplicates. */
fun MainActivity.restack(item: Item, front: Boolean) {
    editItems { list ->
        val idx = list.indexOfFirst { it === item }.takeIf { it >= 0 } ?: list.indexOf(item)
        if (idx < 0) return@editItems
        val target = if (front) list.lastIndex else 0
        if (idx == target) return@editItems
        val moved = list.removeAt(idx)
        if (front) list.add(moved) else list.add(0, moved)
    }
}
