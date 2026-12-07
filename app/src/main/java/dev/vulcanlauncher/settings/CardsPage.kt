package dev.vulcanlauncher.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.home.CachedExtCard
import dev.vulcanlauncher.home.CardStore
import dev.vulcanlauncher.home.ExtensionsRuntime
import dev.vulcanlauncher.home.buildExtCardBody
import dev.vulcanlauncher.home.cardSurfaceBackground
import dev.vulcanlauncher.home.refreshLocalCards
import dev.vulcanlauncher.model.BUILTIN_CARDS
import dev.vulcanlauncher.model.CARD_MAX_DSL_BYTES
import dev.vulcanlauncher.model.CARD_MAX_PLACED_TOTAL
import dev.vulcanlauncher.model.CARD_MAX_SAVED
import dev.vulcanlauncher.model.CardBlock
import dev.vulcanlauncher.model.CardTemplate
import dev.vulcanlauncher.model.DecodeResult
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.LOCAL_CARD_ACTION
import dev.vulcanlauncher.model.LocalCardEnv
import dev.vulcanlauncher.model.cardDeclaredActions
import dev.vulcanlauncher.model.encodeCardLink
import dev.vulcanlauncher.model.evaluateDslCard
import dev.vulcanlauncher.model.parseCardTemplate
import dev.vulcanlauncher.showPage
import dev.vulcanlauncher.ui.PANEL_RADIUS
import dev.vulcanlauncher.ui.PANEL_REST
import dev.vulcanlauncher.ui.housing
import dev.vulcanlauncher.ui.iconButton
import dev.vulcanlauncher.ui.legend
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.well
import java.util.UUID

const val CARDS_PAGE = "Cards"

/**
 * Settings → Cards: live native showcase gallery for offline Vulcan Cards. Displays real rendered previews of every
 * card (pairing 2×2 dials side-by-side and wide cards full-width), one-tap Add to Home, compact Share/Remove icons, and
 * a 2-tile Import strip at the top. Works cleanly even if `MainActivity` is not currently alive.
 */
fun SettingsActivity.cardsPage(list: LinearLayout) {
    val liveHome = MainActivity.running?.get()?.takeUnless { it.isDestroyed }
    val previewEnv = liveHome?.cards?.readLocalEnv() ?: LocalCardEnv()

    list.addView(
        text(getString(R.string.cards_intro), 13.5f, m3.onSurfaceVariant).apply {
            setLineSpacing(2 * dp, 1f)
            setPadding((24 * dp).toInt(), (8 * dp).toInt(), (24 * dp).toInt(), (14 * dp).toInt())
        },
    )

    fun refresh() {
        showPage(CARDS_PAGE, scroll = this.scroll?.scrollY ?: 0, restoring = true)
    }

    // Side-by-side quick-action strip for importing a .json file or pasting a #c= link.
    val importStrip =
        LinearLayout(this).apply {
            addView(
                importActionTile("folder", getString(R.string.cards_import_file_short)) {
                    runCatching {
                        startActivityForResult(
                            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
                            MainActivity.REQ_IMPORT_CARD,
                        )
                    }
                        .onFailure { toast(R.string.cant_open, getString(R.string.cards_import_file)) }
                },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (6 * dp).toInt() },
            )
            addView(
                importActionTile("link", getString(R.string.cards_import_paste_short)) {
                    openPasteCardDialog(::refresh)
                },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = (6 * dp).toInt() },
            )
        }
    list.addView(
        importStrip,
        LinearLayout.LayoutParams(-1, -2).apply {
            setMargins((16 * dp).toInt(), 0, (16 * dp).toInt(), (8 * dp).toInt())
        },
    )

    // Imported user cards (only shown when non-empty so the gallery starts immediately).
    val custom = CardStore.loadSaved(this)
    val customIds = custom.mapTo(HashSet()) { it.id }
    if (custom.isNotEmpty()) {
        list.addView(
            legend(getString(R.string.cards_custom), 11.5f).apply {
                setPaddingRelative((24 * dp).toInt(), (16 * dp).toInt(), (24 * dp).toInt(), (10 * dp).toInt())
            },
        )
        addCardGallery(list, custom, previewEnv, deletable = true, onChanged = ::refresh)
    }

    // Built-in starter showcase gallery (skip starters overridden by a custom card of the same ID).
    val starters = BUILTIN_CARDS.filter { it.id !in customIds }
    if (starters.isNotEmpty()) {
        list.addView(
            legend(getString(R.string.cards_builtin), 11.5f).apply {
                setPaddingRelative((24 * dp).toInt(), (16 * dp).toInt(), (24 * dp).toInt(), (10 * dp).toInt())
            },
        )
        addCardGallery(list, starters, previewEnv, deletable = false, onChanged = ::refresh)
    }
}

private fun SettingsActivity.importActionTile(icon: String, label: String, onClick: () -> Unit): LinearLayout =
    LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        housing(this, 20 * dp)
        elevation = PANEL_REST * dp
        clipToOutline = true
        val inner =
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = pressable(null, 20 * dp)
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                setOnClickListener { onClick() }
                addView(
                    ImageView(context).apply {
                        setImageDrawable(symbol(icon, m3.onPrimaryContainer, 20f))
                        scaleType = ImageView.ScaleType.CENTER
                        background = if (m3.housing) well(18 * dp) else rounded(m3.primaryContainer, 18 * dp)
                    },
                    LinearLayout.LayoutParams((36 * dp).toInt(), (36 * dp).toInt()).apply {
                        marginEnd = (10 * dp).toInt()
                    },
                )
                addView(
                    text(label, 14f, m3.onSurface, medium = true).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(0, -2, 1f),
                )
            }
        addView(inner, LinearLayout.LayoutParams(-1, -2))
    }

/** Lays out compact 2×2 cards side-by-side in pairs and wider cards full-width, each with a live native preview. */
private fun SettingsActivity.addCardGallery(
    list: LinearLayout,
    cards: List<CardTemplate>,
    env: LocalCardEnv,
    deletable: Boolean,
    onChanged: () -> Unit,
) {
    var i = 0
    while (i < cards.size) {
        val c = cards[i]
        val next = cards.getOrNull(i + 1)
        if (c.defaultW <= 3 && next != null && next.defaultW <= 3) {
            val pairRow =
                LinearLayout(this).apply {
                    addView(
                        cardShowcaseTile(c, env, compactTile = true, deletable = deletable, onChanged = onChanged),
                        LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = (6 * dp).toInt() },
                    )
                    addView(
                        cardShowcaseTile(next, env, compactTile = true, deletable = deletable, onChanged = onChanged),
                        LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = (6 * dp).toInt() },
                    )
                }
            list.addView(
                pairRow,
                LinearLayout.LayoutParams(-1, -2).apply {
                    setMargins((16 * dp).toInt(), 0, (16 * dp).toInt(), (12 * dp).toInt())
                },
            )
            i += 2
        } else {
            list.addView(
                cardShowcaseTile(c, env, compactTile = false, deletable = deletable, onChanged = onChanged),
                LinearLayout.LayoutParams(-1, -2).apply {
                    setMargins((16 * dp).toInt(), 0, (16 * dp).toInt(), (12 * dp).toInt())
                },
            )
            i++
        }
    }
}

private fun SettingsActivity.cardShowcaseTile(
    card: CardTemplate,
    env: LocalCardEnv,
    compactTile: Boolean,
    deletable: Boolean,
    onChanged: () -> Unit,
): LinearLayout {
    val payload = evaluateDslCard(card, env, emptyMap())
    val singleDial =
        payload != null &&
            payload.blocks.size == 1 &&
            (payload.blocks[0] is CardBlock.Ring || payload.blocks[0] is CardBlock.Clock)

    val previewStage =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background =
                if (payload?.colors?.bg != null) cardSurfaceBackground("card", payload.colors, radiusDp = 18f)
                else if (m3.housing) well(18 * dp)
                else
                    rounded(
                        m3.surfaceContainer,
                        18 * dp,
                        (m3.outlineVariant and 0x00FFFFFF) or 0x66000000,
                        dp,
                    )
            clipToOutline = true
            val padH = ((if (singleDial) 10 else 14) * dp).toInt()
            val padV = ((if (singleDial) 10 else 12) * dp).toInt()
            setPadding(padH, padV, padH, padV)
            if (payload != null) {
                val ec =
                    CachedExtCard(
                        "vulcan.card",
                        card.id,
                        card.name,
                        payload,
                        m3.dark,
                        null,
                        emptyMap(),
                        emptyMap(),
                    )
                val body =
                    buildExtCardBody(
                        ec,
                        surface = "card",
                        compact = card.defaultH <= 1,
                        snug = card.defaultH == 2 && !singleDial,
                        showSubtitle = false,
                        onAction = { _, _, _, _ -> },
                    )
                val lp =
                    if (singleDial) LinearLayout.LayoutParams(-1, (132 * dp).toInt())
                    else LinearLayout.LayoutParams(-1, -2)
                addView(body, lp)
            }
        }

    val optsText = resources.getQuantityString(R.plurals.cards_options_count, card.params.size, card.params.size)
    val gridText = "${card.defaultW}×${card.defaultH}"
    val metaText = if (compactTile) gridText else "$gridText · $optsText"

    val addPill =
        text(getString(R.string.cards_add_short), 12.5f, m3.onPrimary, medium = true).apply {
            gravity = Gravity.CENTER
            minHeight = (40 * dp).toInt()
            contentDescription = getString(R.string.cards_add_card_a11y, card.name)
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
            background = pressable(rounded(m3.primary, 20 * dp), 20 * dp, m3.onPrimary)
            setOnClickListener { placeCardOnHome(card) }
        }

    val shareBtn =
        iconButton("link", "${getString(R.string.cards_share_link)}: ${card.name}", m3.onSurfaceVariant) {
                shareCard(card)
            }
            .apply {
                layoutParams = LinearLayout.LayoutParams((40 * dp).toInt(), (40 * dp).toInt())
            }

    val removeBtn =
        if (deletable) {
            iconButton("close", "${getString(R.string.remove)} ${card.name}", m3.onSurfaceVariant) {
                    sheet()
                        .setTitle(getString(R.string.cards_delete_confirm_title, card.name))
                        .setMessage(R.string.cards_delete_confirm_msg)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.remove) { _, _ ->
                            CardStore.deleteCard(this@cardShowcaseTile, card.id)
                            notifyHomeCardsChanged()
                            onChanged()
                        }
                        .show()
                }
                .apply { layoutParams = LinearLayout.LayoutParams((40 * dp).toInt(), (40 * dp).toInt()) }
        } else null

    val footer =
        if (compactTile) {
            // Compact 2-column cards: full-width title on row 1 so names never truncate, actions cleanly aligned on row
            // 2.
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((4 * dp).toInt(), (10 * dp).toInt(), (2 * dp).toInt(), (2 * dp).toInt())
                addView(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            text(card.name, 14.5f, m3.onSurface, medium = true).apply {
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            },
                            LinearLayout.LayoutParams(0, -2, 1f),
                        )
                        addView(
                            text(gridText, 11.5f, m3.onSurfaceVariant).apply {
                                setPadding((6 * dp).toInt(), 0, 0, 0)
                            },
                        )
                    },
                )
                addView(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, (8 * dp).toInt(), 0, 0)
                        addView(shareBtn)
                        removeBtn?.let { addView(it) }
                        addView(android.view.View(context), LinearLayout.LayoutParams(0, 1, 1f))
                        addView(addPill)
                    },
                )
            }
        } else {
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding((4 * dp).toInt(), (10 * dp).toInt(), (2 * dp).toInt(), (2 * dp).toInt())
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(
                            text(card.name, 14.5f, m3.onSurface, medium = true).apply {
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            },
                        )
                        addView(
                            text(metaText, 12f, m3.onSurfaceVariant).apply {
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            },
                        )
                    },
                    LinearLayout.LayoutParams(0, -2, 1f),
                )
                addView(shareBtn)
                removeBtn?.let { addView(it) }
                addView(addPill, LinearLayout.LayoutParams(-2, -2).apply { marginStart = (6 * dp).toInt() })
            }
        }

    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        housing(this, PANEL_RADIUS * dp)
        elevation = PANEL_REST * dp
        clipToOutline = true
        setPadding((12 * dp).toInt(), (12 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
        addView(previewStage, LinearLayout.LayoutParams(-1, -2))
        addView(footer, LinearLayout.LayoutParams(-1, -2))
    }
}

private fun SettingsActivity.placeCardOnHome(card: CardTemplate) {
    val h = MainActivity.running?.get()?.takeUnless { it.isDestroyed }
    if (h == null) {
        toast(R.string.cant_open, card.name)
        return
    }
    if (h.items.count { it.isLocalCard } >= CARD_MAX_PLACED_TOTAL) {
        toast(R.string.cards_limit)
        return
    }
    val instanceId = "${card.id}_${UUID.randomUUID().toString().take(8)}"
    val item =
        Item(
            page = 0,
            x = 0,
            y = 0,
            w = minOf(card.defaultW, h.looks.cols) * h.sub,
            h = minOf(card.defaultH, h.looks.rows) * h.sub,
            cls = card.id,
            shortcutId = instanceId,
            action = LOCAL_CARD_ACTION,
            label = card.name,
            surface = "card",
        )
    if (h.addItem(item, quiet = true)) {
        if (h.resumed) h.cards.onHomeResumed() else h.stale = true
        toast(R.string.added_to_home)
    } else {
        toast(R.string.no_room)
    }
}

private fun SettingsActivity.notifyHomeCardsChanged() {
    val h = MainActivity.running?.get()?.takeUnless { it.isDestroyed } ?: return
    h.cards.invalidateCache()
    if (h.resumed) {
        h.cards.onHomeResumed()
        h.refreshLocalCards()
    }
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
            if (!CardStore.saveCard(this, card)) {
                toast(R.string.cards_import_invalid, "write_error")
                return@setPositiveButton
            }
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

/** Reads an imported `.json` card document from [uri] off the UI thread (capped at 8 KB UTF-8) and shows a preview. */
fun SettingsActivity.importCardFromUri(uri: Uri) {
    val resolver = applicationContext.contentResolver
    ExtensionsRuntime.executeOrch {
        val result = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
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
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            val text = result.getOrElse {
                toast(R.string.cards_import_invalid, it.message ?: "read_error")
                return@runOnUiThread
            }
            if (text == null) {
                toast(R.string.cards_import_invalid, "empty")
                return@runOnUiThread
            }
            confirmAndSaveCard(text) {
                if (page == CARDS_PAGE) showPage(CARDS_PAGE, restoring = true)
            }
        }
    }
}
