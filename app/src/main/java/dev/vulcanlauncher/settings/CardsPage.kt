package dev.vulcanlauncher.settings

import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.model.BUILTIN_CARDS
import dev.vulcanlauncher.model.CARD_MAX_HTML_BYTES
import dev.vulcanlauncher.model.CardKind
import dev.vulcanlauncher.model.CardTemplate
import dev.vulcanlauncher.model.DecodeResult
import dev.vulcanlauncher.panel
import dev.vulcanlauncher.showPage
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tonalButton

const val CARDS_PAGE = "Cards"

/** Settings → Cards: manage starter and user-imported offline HTML Snapshot and JSON DSL cards. */
fun SettingsActivity.cardsPage(list: LinearLayout) {
    val home = MainActivity.running?.get()?.takeUnless { it.isDestroyed }
    val host = home?.cards
    list.addView(
        text(getString(R.string.cards_intro), 14f, m3.onSurfaceVariant).apply {
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), (12 * dp).toInt())
        },
    )
    if (host == null) return

    fun refresh() {
        showPage(CARDS_PAGE, scroll = this.scroll?.scrollY ?: 0, restoring = true)
    }

    // Import panel: file picker (.html / .json) or direct paste (#c= link / source).
    panel(
        list,
        getString(R.string.cards_import),
        listOf(
            listItem(
                symbol("folder", m3.onPrimaryContainer),
                getString(R.string.cards_import_file),
                getString(R.string.cards_import_file_info),
                tonalIcon = true,
            ) {
                runCatching {
                    startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
                        MainActivity.REQ_IMPORT_CARD,
                    )
                }
                    .onFailure { toast(R.string.cant_open, getString(R.string.cards_import_file)) }
            },
            listItem(
                symbol("link", m3.onPrimaryContainer),
                getString(R.string.cards_import_paste),
                getString(R.string.cards_import_paste_info),
                tonalIcon = true,
            ) {
                openPasteCardDialog(host, ::refresh)
            },
        ),
    )

    // Imported user cards.
    val custom = host.savedCards()
    if (custom.isEmpty()) {
        panel(
            list,
            getString(R.string.cards_custom),
            listOf(
                listItem(
                    symbol("sparkle", m3.onSurfaceVariant),
                    getString(R.string.cards_custom_empty),
                    getString(R.string.cards_custom_empty_info),
                ) {},
            ),
        )
    } else {
        panel(
            list,
            getString(R.string.cards_custom),
            custom.map { card -> cardSummaryRow(card, host, deletable = true, onChanged = ::refresh) },
        )
    }

    // Built-in starter cards (HTML Snapshot + Native 6-Block DSL).
    panel(
        list,
        getString(R.string.cards_builtin),
        BUILTIN_CARDS.map { card -> cardSummaryRow(card, host, deletable = false, onChanged = ::refresh) },
    )
}

private fun SettingsActivity.cardSummaryRow(
    card: CardTemplate,
    host: dev.vulcanlauncher.home.CardHost,
    deletable: Boolean,
    onChanged: () -> Unit,
): LinearLayout {
    val badge = getString(if (card.kind == CardKind.HTML) R.string.cards_badge_html else R.string.cards_badge_dsl)
    val summary = "$badge · ${card.defaultW}×${card.defaultH} · ${card.params.size} options"
    val trailing =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(
                tonalButton(getString(R.string.cards_share_link)) { host.shareCardLink(card) },
            )
            if (deletable) {
                addView(
                    tonalButton(getString(R.string.remove)) {
                        host.deleteCard(card.id)
                        onChanged()
                    },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = (6 * dp).toInt() },
                )
            }
        }
    return listItem(
        symbol(if (card.kind == CardKind.HTML) "sparkle" else "widgets", m3.onSurfaceVariant),
        card.name,
        summary,
        trailing = trailing,
    ) {
        host.shareCardLink(card)
    }
}

private fun SettingsActivity.openPasteCardDialog(
    host: dev.vulcanlauncher.home.CardHost,
    onImported: () -> Unit,
) {
    val pad = (16 * dp).toInt()
    val input =
        EditText(this).apply {
            hint = getString(R.string.cards_paste_hint)
            setTextColor(m3.onSurface)
            setHintTextColor(m3.onSurfaceVariant)
            minLines = 4
            maxLines = 10
            gravity = Gravity.TOP or Gravity.START
            setPadding(pad, pad, pad, pad)
        }
    sheet()
        .setTitle(R.string.cards_import_paste)
        .setView(input)
        .setPositiveButton(R.string.cards_import) { _, _ ->
            when (val res = host.importCard(input.text.toString())) {
                is DecodeResult.Ok -> {
                    toast(R.string.cards_imported, res.value.name)
                    onImported()
                }
                is DecodeResult.Invalid -> toast(R.string.cards_import_invalid, res.reason)
            }
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

/** Reads an imported `.html` / `.json` card document from [uri] (capped at 32 KB UTF-8). */
fun SettingsActivity.importCardFromUri(uri: Uri) {
    val home = MainActivity.running?.get()?.takeUnless { it.isDestroyed } ?: return
    val text = runCatching {
        contentResolver.openInputStream(uri)?.use { stream ->
            val buf = ByteArray(CARD_MAX_HTML_BYTES + 1)
            var total = 0
            while (total < buf.size) {
                val n = stream.read(buf, total, buf.size - total)
                if (n <= 0) break
                total += n
            }
            if (total > CARD_MAX_HTML_BYTES) throw IllegalArgumentException("file_too_large")
            String(buf, 0, total, Charsets.UTF_8)
        }
    }
        .getOrElse {
            toast(R.string.cards_import_invalid, it.message ?: "read_error")
            return
        }
    if (text == null) {
        toast(R.string.cards_import_invalid, "empty")
        return
    }
    when (val res = home.cards.importCard(text)) {
        is DecodeResult.Ok -> {
            toast(R.string.cards_imported, res.value.name)
            if (page == CARDS_PAGE) showPage(CARDS_PAGE, restoring = true)
        }
        is DecodeResult.Invalid -> toast(R.string.cards_import_invalid, res.reason)
    }
}
