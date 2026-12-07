package dev.vulcanlauncher.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.home.CardStore
import dev.vulcanlauncher.home.refreshLocalCards
import dev.vulcanlauncher.model.BUILTIN_CARDS
import dev.vulcanlauncher.model.CARD_MAX_DSL_BYTES
import dev.vulcanlauncher.model.CARD_MAX_SAVED
import dev.vulcanlauncher.model.CardTemplate
import dev.vulcanlauncher.model.DecodeResult
import dev.vulcanlauncher.model.cardDeclaredActions
import dev.vulcanlauncher.model.encodeCardLink
import dev.vulcanlauncher.model.parseCardTemplate
import dev.vulcanlauncher.panel
import dev.vulcanlauncher.showPage
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tonalButton

const val CARDS_PAGE = "Cards"

/** Settings → Cards: manage starter and user-imported offline native JSON DSL cards (works without live Home). */
fun SettingsActivity.cardsPage(list: LinearLayout) {
    list.addView(
        text(getString(R.string.cards_intro), 14f, m3.onSurfaceVariant).apply {
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), (12 * dp).toInt())
        },
    )

    fun refresh() {
        showPage(CARDS_PAGE, scroll = this.scroll?.scrollY ?: 0, restoring = true)
    }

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
                openPasteCardDialog(::refresh)
            },
        ),
    )

    val custom = CardStore.loadSaved(this)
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
            custom.map { card -> cardSummaryRow(card, deletable = true, onChanged = ::refresh) },
        )
    }

    panel(
        list,
        getString(R.string.cards_builtin),
        BUILTIN_CARDS.map { card -> cardSummaryRow(card, deletable = false, onChanged = ::refresh) },
    )
}

private fun SettingsActivity.notifyHomeCardsChanged() {
    val h = MainActivity.running?.get()?.takeUnless { it.isDestroyed } ?: return
    h.cards.invalidateCache()
    h.cards.onHomeResumed()
    h.refreshLocalCards()
    h.stale = true
}

private fun SettingsActivity.shareCard(card: CardTemplate) {
    val link = encodeCardLink(card.rawSource)
    if (link == null) {
        toast(R.string.cards_share_too_large)
        return
    }
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(card.name, link))
    toast(R.string.cards_share_copied)
}

private fun SettingsActivity.cardSummaryRow(
    card: CardTemplate,
    deletable: Boolean,
    onChanged: () -> Unit,
): LinearLayout {
    val badge = getString(R.string.cards_badge_dsl)
    val opts = resources.getQuantityString(R.plurals.cards_options_count, card.params.size, card.params.size)
    val summary = "$badge · ${card.defaultW}×${card.defaultH} · $opts"
    val trailing =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(tonalButton(getString(R.string.cards_share_link)) { shareCard(card) })
            if (deletable) {
                addView(
                    tonalButton(getString(R.string.remove)) {
                        CardStore.deleteCard(this@cardSummaryRow, card.id)
                        notifyHomeCardsChanged()
                        onChanged()
                    },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = (6 * dp).toInt() },
                )
            }
        }
    return listItem(
        symbol("widgets", m3.onSurfaceVariant),
        card.name,
        summary,
        trailing = trailing,
    ) {
        shareCard(card)
    }
}

/** Shows a confirmation preview (name, size, refresh, actions, overwrite/cap warnings) before saving a card. */
private fun SettingsActivity.confirmAndSaveCard(rawInput: String, onImported: () -> Unit) {
    val parsed = parseCardTemplate(rawInput, builtIn = false)
    if (parsed !is DecodeResult.Ok) {
        toast(R.string.cards_import_invalid, (parsed as DecodeResult.Invalid).reason)
        return
    }
    val card = parsed.value
    val existing = CardStore.loadSaved(this)
    val replacesCustom = existing.any { it.id == card.id }
    val replacesBuiltIn = BUILTIN_CARDS.any { it.id == card.id }
    val dropsOldest = !replacesCustom && existing.size >= CARD_MAX_SAVED
    val actions = cardDeclaredActions(card)
    val opts = resources.getQuantityString(R.plurals.cards_options_count, card.params.size, card.params.size)

    val lines = ArrayList<String>()
    lines += getString(R.string.cards_preview_meta, card.id, card.defaultW, card.defaultH, card.refresh.wire, opts)
    lines +=
        if (actions.isEmpty()) getString(R.string.cards_preview_no_actions)
        else getString(R.string.cards_preview_actions, actions.joinToString(", "))
    if (replacesCustom || replacesBuiltIn) {
        lines += getString(R.string.cards_preview_replaces, card.id)
    }
    if (dropsOldest) {
        lines += getString(R.string.cards_preview_cap_warning, existing.last().name)
    }

    sheet()
        .setTitle(getString(R.string.cards_preview_title, card.name))
        .setMessage(lines.joinToString("\n\n"))
        .setPositiveButton(R.string.cards_import) { _, _ ->
            CardStore.saveCard(this, card)
            notifyHomeCardsChanged()
            toast(R.string.cards_imported, card.name)
            onImported()
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

private fun SettingsActivity.openPasteCardDialog(onImported: () -> Unit) {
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
            confirmAndSaveCard(input.text.toString(), onImported)
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

/** Reads an imported `.json` card document from [uri] (capped at 8 KB UTF-8) and shows a confirmation preview. */
fun SettingsActivity.importCardFromUri(uri: Uri) {
    val text = runCatching {
        contentResolver.openInputStream(uri)?.use { stream ->
            val buf = ByteArray(CARD_MAX_DSL_BYTES + 1)
            var total = 0
            while (total < buf.size) {
                val n = stream.read(buf, total, buf.size - total)
                if (n <= 0) break
                total += n
            }
            if (total > CARD_MAX_DSL_BYTES) throw IllegalArgumentException("file_too_large")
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
    confirmAndSaveCard(text) {
        if (page == CARDS_PAGE) showPage(CARDS_PAGE, restoring = true)
    }
}
