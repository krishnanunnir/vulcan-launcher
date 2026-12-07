package dev.vulcanlauncher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Chronometer
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.CardBlock
import dev.vulcanlauncher.model.ExtCap
import dev.vulcanlauncher.model.ExtTone
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.isCapEnabled
import dev.vulcanlauncher.settings.EXTENSIONS_PAGE
import dev.vulcanlauncher.showSettings
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tonalButton
import kotlin.math.roundToInt

/** Surface style for a placed Home extension card. */
private data class CardInk(
    val floating: Boolean,
    val primaryText: Int,
    val secondaryText: Int,
    val accent: Int,
    val track: Int,
    val shadow: Boolean,
)

private fun MainActivity.cardInk(surface: String): CardInk {
    val floating = surface == "floating"
    if (floating) {
        val fg = looks.color("labelColor")
        return CardInk(
            floating = true,
            primaryText = fg,
            secondaryText = (fg and 0x00FFFFFF) or 0xCC000000.toInt(),
            accent = m3.signalInk,
            track = (fg and 0x00FFFFFF) or 0x33000000,
            shadow = looks.on("labelShadow"),
        )
    }
    return CardInk(
        floating = false,
        primaryText = m3.onSurface,
        secondaryText = m3.onSurfaceVariant,
        accent = m3.primary,
        track = m3.surfaceHigh,
        shadow = false,
    )
}

private fun MainActivity.toneColors(tone: ExtTone, floating: Boolean): Pair<Int, Int> =
    when (tone) {
        ExtTone.OK -> m3.on to m3.onPrimary
        ExtTone.WARN -> m3.error to m3.onPrimary
        ExtTone.ACCENT -> m3.signalInk to m3.onPrimary
        ExtTone.NEUTRAL ->
            if (floating) {
                val fg = looks.color("labelColor")
                val lightText = android.graphics.Color.luminance(fg) > 0.5f
                (if (lightText) 0x55000000 else 0x33FFFFFF) to fg
            } else m3.surfaceHigh to m3.onSurfaceVariant
    }

/**
 * Builds the native 6-block appliance body for an extension card (shared between Now page cards and Home-screen placed
 * cards). When [compact] is true (1-row Home cells), trims to the leading block(s) with tighter padding so text never
 * clips awkwardly inside `CellLayout`'s `EXACTLY` bounds.
 */
fun MainActivity.buildExtCardBody(
    ec: CachedExtCard,
    surface: String = "card",
    compact: Boolean = false,
    snug: Boolean = false,
    showSubtitle: Boolean = true,
    onInlineRefresh: () -> Unit = {},
): LinearLayout {
    val p = ec.payload
    val ink = cardInk(surface)
    val pad = ((if (compact || snug) 10 else 16) * dp).toInt()
    fun TextView.styled() = apply { if (ink.shadow) setShadowLayer(4 * dp, 0f, dp, 0x77000000) }

    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        if (showSubtitle && p.subtitle.isNotEmpty() && !compact) {
            addView(
                text(p.subtitle, 13f, ink.secondaryText).styled().apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, 0, 0, pad / 2)
                },
            )
        }
        val blocksToDraw = if (compact) p.blocks.take(2) else p.blocks
        for ((idx, block) in blocksToDraw.withIndex()) {
            val topGap = if (idx == 0) 0 else ((if (compact || snug) 5 else 10) * dp).toInt()
            val v: View =
                when (block) {
                    is CardBlock.Hero -> renderHeroBlock(block, ink, compact || snug)
                    is CardBlock.Columns -> renderColumnsBlock(block, ink, compact || snug)
                    is CardBlock.Sparkline -> renderSparklineBlock(block, ink, compact, snug)
                    is CardBlock.Dots -> renderDotsBlock(block, ink, compact)
                    is CardBlock.Rows -> renderRowsBlock(ec, block, ink, compact || snug, onInlineRefresh)
                    is CardBlock.Chips -> renderChipsBlock(ec, block, ink, onInlineRefresh)
                }
            addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = topGap })
        }
        if (p.footer.isNotEmpty() && !compact && !snug) {
            addView(
                text(p.footer, 11f, ink.secondaryText).styled().apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, (8 * dp).toInt(), 0, 0)
                },
            )
        }
    }
}

private fun MainActivity.renderHeroBlock(b: CardBlock.Hero, ink: CardInk, compact: Boolean): View {
    fun TextView.styled() = apply { if (ink.shadow) setShadowLayer(4 * dp, 0f, dp, 0x77000000) }
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        if (b.label.isNotEmpty()) {
            addView(
                text(b.label, 11f, ink.secondaryText, medium = true).styled().apply {
                    letterSpacing = 0.12f
                    isAllCaps = true
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
            )
        }
        val row =
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                val numeralView: TextView =
                    if (b.chronometerTargetMs > 0L) {
                        Chronometer(context).apply {
                            val delta = b.chronometerTargetMs - System.currentTimeMillis()
                            base = SystemClock.elapsedRealtime() + delta
                            isCountDown = b.countDown
                            start()
                            textSize = if (compact) 30f else 42f
                            setTextColor(ink.primaryText)
                            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                            letterSpacing = -0.02f
                            includeFontPadding = false
                            maxLines = 1
                            styled()
                        }
                    } else {
                        text(b.value, if (compact) 30f else 42f, ink.primaryText).styled().apply {
                            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                            letterSpacing = -0.03f
                            includeFontPadding = false
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        }
                    }
                addView(numeralView, LinearLayout.LayoutParams(-2, -2))
                if (b.symbol != null) {
                    val sz = ((if (compact) 26 else 34) * dp).toInt()
                    addView(
                        ImageView(context).apply {
                            setImageDrawable(
                                symbol(
                                    b.symbol,
                                    if (ink.floating) ink.primaryText else ink.accent,
                                    if (compact) 26f else 34f,
                                ),
                            )
                        },
                        LinearLayout.LayoutParams(sz, sz).apply { marginStart = (10 * dp).toInt() },
                    )
                }
                addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                if (b.badge.isNotEmpty()) {
                    val (bg, fg) = toneColors(b.tone, ink.floating)
                    addView(
                        text(b.badge, 11f, fg, medium = true).apply {
                            letterSpacing = 0.08f
                            isAllCaps = true
                            maxLines = 1
                            background = rounded(bg, 12 * dp)
                            setPadding(
                                (10 * dp).toInt(),
                                (4 * dp).toInt(),
                                (10 * dp).toInt(),
                                (4 * dp).toInt(),
                            )
                        },
                        LinearLayout.LayoutParams(-2, -2),
                    )
                }
            }
        addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (2 * dp).toInt() })
        if (b.detail.isNotEmpty()) {
            addView(
                text(b.detail, 13f, ink.secondaryText).styled().apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, (2 * dp).toInt(), 0, 0)
                },
            )
        }
        b.progress?.let { pct -> addView(progressPillView(pct, ink)) }
    }
}

private fun MainActivity.renderColumnsBlock(
    b: CardBlock.Columns,
    ink: CardInk,
    compact: Boolean,
): View {
    fun TextView.styled() = apply { if (ink.shadow) setShadowLayer(4 * dp, 0f, dp, 0x77000000) }
    return LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        for (col in b.items) {
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(
                        (4 * dp).toInt(),
                        (4 * dp).toInt(),
                        (4 * dp).toInt(),
                        (4 * dp).toInt(),
                    )
                    if (col.label.isNotEmpty()) {
                        addView(
                            text(col.label, 11f, ink.secondaryText, medium = true).styled().apply {
                                isAllCaps = true
                                letterSpacing = 0.06f
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                gravity = Gravity.CENTER_HORIZONTAL
                            },
                            LinearLayout.LayoutParams(-2, -2),
                        )
                    }
                    if (col.symbol != null) {
                        val sz = ((if (compact) 16 else 20) * dp).toInt()
                        addView(
                            ImageView(context).apply {
                                setImageDrawable(
                                    symbol(
                                        col.symbol,
                                        if (ink.floating) ink.primaryText else ink.accent,
                                        if (compact) 16f else 20f,
                                    ),
                                )
                            },
                            LinearLayout.LayoutParams(sz, sz).apply {
                                topMargin = (4 * dp).toInt()
                                bottomMargin = (4 * dp).toInt()
                            },
                        )
                    }
                    if (col.value.isNotEmpty()) {
                        addView(
                            text(
                                    col.value,
                                    if (compact) 13f else 14f,
                                    ink.primaryText,
                                    medium = true,
                                )
                                .styled()
                                .apply {
                                    maxLines = 1
                                    ellipsize = TextUtils.TruncateAt.END
                                    gravity = Gravity.CENTER_HORIZONTAL
                                },
                            LinearLayout.LayoutParams(-2, -2),
                        )
                    }
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
        }
    }
}

private fun MainActivity.renderSparklineBlock(
    b: CardBlock.Sparkline,
    ink: CardInk,
    compact: Boolean,
    snug: Boolean = false,
): View {
    fun TextView.styled() = apply { if (ink.shadow) setShadowLayer(4 * dp, 0f, dp, 0x77000000) }
    val chartH = if (compact) 24 else if (snug) 28 else 44
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        contentDescription = b.altText.ifEmpty { null }
        addView(
            SparklineCanvas(context, b.values, b.bars, ink.accent, m3.signalInk, ink.floating, dp),
            LinearLayout.LayoutParams(-1, (chartH * dp).toInt()),
        )
        if (!compact && !snug && (b.minLabel.isNotEmpty() || b.maxLabel.isNotEmpty())) {
            addView(
                LinearLayout(context).apply {
                    setPadding(0, (2 * dp).toInt(), 0, 0)
                    addView(
                        text(b.minLabel, 11f, ink.secondaryText).styled().apply { maxLines = 1 },
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                    addView(
                        text(b.maxLabel, 11f, ink.secondaryText).styled().apply {
                            maxLines = 1
                            gravity = Gravity.END
                        },
                        LinearLayout.LayoutParams(-2, -2),
                    )
                },
            )
        }
    }
}

private class SparklineCanvas(
    context: Context,
    private val values: List<Float>,
    private val bars: Boolean,
    private val strokeColor: Int,
    private val dotColor: Int,
    private val floating: Boolean,
    private val dp: Float,
) : View(context) {
    private val linePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * dp
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = strokeColor
        }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = dotColor
        }
    private val path = Path()
    private val fillPath = Path()
    private val barRect = RectF()

    override fun onDraw(canvas: Canvas) {
        if (values.size < 2 || width <= 0 || height <= 0) return
        val min = values.min()
        val max = values.max()
        val span = (max - min).takeIf { it > 1e-4f } ?: 1f
        val padY = 5f * dp
        val padX = 4f * dp
        val w = (width - padX * 2).coerceAtLeast(1f)
        val h = (height - padY * 2).coerceAtLeast(1f)
        if (bars) {
            val base = if (min >= 0f && max > 0f) minOf(min * 0.85f, max * 0.45f) else min
            val barSpan = (max - base).takeIf { it > 1e-4f } ?: 1f
            val slot = w / values.size
            val barW = (slot * 0.56f).coerceIn(3f * dp, 9f * dp)
            val rad = barW / 2f
            val bottom = height - padY / 2f
            val availH = (bottom - padY).coerceAtLeast(4f * dp)
            for ((i, v) in values.withIndex()) {
                val frac = ((v - base) / barSpan).coerceIn(0.22f, 1f)
                val cx = padX + slot * (i + 0.5f)
                val top = bottom - availH * frac
                barRect.set(cx - barW / 2f, top, cx + barW / 2f, bottom)
                fillPaint.shader = null
                val isLast = i == values.lastIndex
                fillPaint.color = if (isLast) dotColor else strokeColor
                fillPaint.alpha = if (isLast) 255 else (110 + (i * 75 / values.lastIndex.coerceAtLeast(1)))
                canvas.drawRoundRect(barRect, rad, rad, fillPaint)
            }
            return
        }
        path.rewind()
        fillPath.rewind()
        val step = w / (values.size - 1)
        var lastX = padX
        var lastY = padY + h * 0.5f
        for ((i, v) in values.withIndex()) {
            val x = padX + step * i
            val y = padY + h * (1f - (v - min) / span)
            if (i == 0) {
                path.moveTo(x, y)
                fillPath.moveTo(x, height.toFloat())
                fillPath.lineTo(x, y)
            } else {
                val midX = (lastX + x) * 0.5f
                path.cubicTo(midX, lastY, midX, y, x, y)
                fillPath.cubicTo(midX, lastY, midX, y, x, y)
            }
            lastX = x
            lastY = y
        }
        if (!floating) {
            fillPath.lineTo(lastX, height.toFloat())
            fillPath.close()
            fillPaint.shader =
                LinearGradient(
                    0f,
                    padY,
                    0f,
                    height.toFloat(),
                    (strokeColor and 0x00FFFFFF) or 0x38000000,
                    strokeColor and 0x00FFFFFF,
                    Shader.TileMode.CLAMP,
                )
            canvas.drawPath(fillPath, fillPaint)
        }
        canvas.drawPath(path, linePaint)
        canvas.drawCircle(lastX, lastY, 3.6f * dp, dotPaint)
    }
}

private fun MainActivity.renderDotsBlock(b: CardBlock.Dots, ink: CardInk, compact: Boolean): View {
    fun TextView.styled() = apply { if (ink.shadow) setShadowLayer(4 * dp, 0f, dp, 0x77000000) }
    val dotSz = ((if (compact) 10 else 12) * dp).toInt()
    return LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        contentDescription = b.altText.ifEmpty { null }
        for ((i, level) in b.values.withIndex()) {
            val dotColor =
                when {
                    level <= 0 -> ink.track
                    level == 1 -> (m3.signalInk and 0x00FFFFFF) or 0x77000000
                    level == 2 -> (m3.signalInk and 0x00FFFFFF) or 0xBB000000.toInt()
                    else -> m3.signalInk
                }
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(
                        View(context).apply { background = rounded(dotColor, dotSz / 2f) },
                        LinearLayout.LayoutParams(dotSz, dotSz),
                    )
                    b.labels
                        .getOrNull(i)
                        ?.takeIf { it.isNotEmpty() && !compact }
                        ?.let { lbl ->
                            addView(
                                text(lbl, 10f, ink.secondaryText).styled().apply {
                                    isAllCaps = true
                                    maxLines = 1
                                    gravity = Gravity.CENTER_HORIZONTAL
                                    setPadding(0, (4 * dp).toInt(), 0, 0)
                                },
                                LinearLayout.LayoutParams(-2, -2),
                            )
                        }
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
        }
    }
}

private fun MainActivity.renderRowsBlock(
    ec: CachedExtCard,
    b: CardBlock.Rows,
    ink: CardInk,
    compact: Boolean,
    onInlineRefresh: () -> Unit,
): View {
    fun TextView.styled() = apply { if (ink.shadow) setShadowLayer(4 * dp, 0f, dp, 0x77000000) }
    val pad = ((if (compact) 4 else 6) * dp).toInt()
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val shown = if (compact) b.items.take(2) else b.items
        for (r in shown) {
            val rowPi = ec.rowTaps[r.sourceIndex]
            val tappable = rowPi != null || r.actionId.isNotEmpty() || r.copyText.isNotEmpty()
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    if (tappable && !compact) minimumHeight = (48 * dp).toInt()
                    setPadding(0, pad, 0, pad)
                    if (tappable) {
                        background = pressable(null, 8 * dp)
                        setOnClickListener {
                            extensions.runTap(
                                ec.pkg,
                                rowPi,
                                r.actionId,
                                r.copyText,
                                inline = r.inlineAction,
                                onInlineRefresh = onInlineRefresh,
                            )
                        }
                    }
                    addView(
                        LinearLayout(context).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            r.symbol?.let { sym ->
                                addView(
                                    ImageView(context).apply {
                                        setImageDrawable(
                                            symbol(
                                                sym,
                                                if (ink.floating) ink.primaryText else ink.accent,
                                                20f,
                                            ),
                                        )
                                    },
                                    LinearLayout.LayoutParams((20 * dp).toInt(), (20 * dp).toInt()).apply {
                                        marginEnd = (12 * dp).toInt()
                                    },
                                )
                            }
                            addView(
                                LinearLayout(context).apply {
                                    orientation = LinearLayout.VERTICAL
                                    addView(
                                        text(r.title, 15f, ink.primaryText).styled().apply {
                                            maxLines = r.lines
                                            ellipsize = TextUtils.TruncateAt.END
                                        },
                                    )
                                    if (r.subtitle.isNotEmpty()) {
                                        addView(
                                            text(r.subtitle, 13f, ink.secondaryText).styled().apply {
                                                maxLines = 1
                                                ellipsize = TextUtils.TruncateAt.END
                                            },
                                        )
                                    }
                                },
                                LinearLayout.LayoutParams(0, -2, 1f),
                            )
                            if (r.value.isNotEmpty()) {
                                addView(
                                    text(r.value, 14f, ink.accent, medium = true).styled().apply {
                                        maxLines = 1
                                        setPaddingRelative((8 * dp).toInt(), 0, 0, 0)
                                    },
                                )
                            }
                        },
                    )
                    r.progress?.let { pct -> addView(progressPillView(pct, ink)) }
                },
            )
        }
    }
}

private fun MainActivity.renderChipsBlock(
    ec: CachedExtCard,
    b: CardBlock.Chips,
    ink: CardInk,
    onInlineRefresh: () -> Unit,
): View {
    val chipRow =
        LinearLayout(this).apply {
            for ((i, ch) in b.items.withIndex()) {
                val chipPi = ec.chipTaps[ch.sourceIndex]
                val btn =
                    tonalButton(ch.label) {
                        extensions.runTap(
                            ec.pkg,
                            chipPi,
                            ch.actionId,
                            ch.copyText,
                            inline = ch.inlineAction,
                            onInlineRefresh = onInlineRefresh,
                        )
                    }
                addView(
                    btn,
                    LinearLayout.LayoutParams(-2, -2).apply {
                        if (i > 0) marginStart = (8 * dp).toInt()
                    },
                )
            }
        }
    return HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(chipRow)
    }
}

private fun MainActivity.progressPillView(pct: Int, ink: CardInk): View {
    val barH = (5 * dp).toInt()
    return LinearLayout(this).apply {
        background = rounded(ink.track, 3 * dp)
        clipToOutline = true
        if (pct > 0) {
            addView(
                View(context).apply { background = rounded(ink.accent, 3 * dp) },
                LinearLayout.LayoutParams(0, barH, pct.toFloat()),
            )
        }
        if (pct < 100) {
            addView(View(context), LinearLayout.LayoutParams(0, barH, (100 - pct).toFloat()))
        }
        layoutParams = LinearLayout.LayoutParams(-1, barH).apply { topMargin = (7 * dp).toInt() }
    }
}

/**
 * Builds a placed Home-screen extension card view wrapped in [WidgetFrame] so long-press always drags/resizes/removes
 * cleanly even over tappable rows or chips. NEVER returns null (renders an explicit removable placeholder when loading,
 * disabled, paused, or uninstalled so Home never gets an invisible dead zone).
 */
fun MainActivity.homeExtCardView(item: Item): View {
    val surface = item.surface.ifEmpty { "card" }
    val cardId = item.cls.ifEmpty { "default" }
    val compact = item.h <= sub
    val snug = !compact && item.h <= 2 * sub
    val padH = ((if (compact) 14 else 16) * dp).toInt()
    val padV = ((if (compact || snug) 9 else 14) * dp).toInt()
    val container =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padH, padV, padH, padV)
            background =
                when (surface) {
                    "floating" -> null
                    "tint" ->
                        rounded(
                            (m3.surfaceContainer and 0x00FFFFFF) or 0xB0000000.toInt(),
                            22 * dp,
                            (m3.outlineVariant and 0x00FFFFFF) or 0x99000000.toInt(),
                            dp,
                        )
                    else ->
                        rounded(
                            m3.surfaceContainer,
                            22 * dp,
                            (m3.outlineVariant and 0x00FFFFFF) or 0x55000000,
                            dp,
                        )
                }
            clipToOutline = surface != "floating"
        }

    val ext = extensions.installed().firstOrNull { it.pkg == item.pkg }
    val pref = extensions.pref(item.pkg)
    val enabled = ext != null && isCapEnabled(ext, pref, ExtCap.CARD)
    val cached = if (enabled) extensions.cachedCard(item.pkg, cardId, allowExpired = true) else null
    val breaker = extensions.breakerStatus(item.pkg, ExtCap.CARD)

    if (enabled && cached != null) {
        val expired = cached.payload.expiresAt > 0L && cached.payload.expiresAt <= System.currentTimeMillis()
        val body =
            buildExtCardBody(
                cached,
                surface = surface,
                compact = compact,
                snug = snug,
                showSubtitle = !compact && !snug,
                onInlineRefresh = { refreshHomeExtCards(item.pkg) },
            )
        if (expired) {
            body.alpha = 0.72f
            body.addView(
                text(getString(R.string.ext_card_stale), 11f, cardInk(surface).secondaryText).apply {
                    setPadding(0, (4 * dp).toInt(), 0, 0)
                },
            )
        }
        container.addView(body, LinearLayout.LayoutParams(-1, -2))
        if (cached.headerTap != null) {
            container.setOnClickListener { extensions.runTap(item.pkg, cached.headerTap, "", "") }
        }
    } else {
        // Explicit, visible, removable state (never null / invisible dead zone).
        val title = item.label.ifEmpty { ext?.label ?: item.pkg.substringAfterLast('.') }
        val statusText =
            when {
                ext == null -> getString(R.string.ext_card_not_installed)
                breaker.autoPaused -> getString(R.string.ext_paused_title)
                !enabled -> getString(R.string.ext_card_disabled)
                else -> getString(R.string.ext_card_loading)
            }
        val ink = cardInk(surface)
        container.addView(text(title, 14f, ink.primaryText, medium = true).apply { maxLines = 1 })
        container.addView(
            text(statusText, 12f, ink.secondaryText).apply {
                maxLines = 2
                setPadding(0, (4 * dp).toInt(), 0, 0)
            },
        )
        container.setOnClickListener { showSettings(EXTENSIONS_PAGE) }
    }

    // Wrap in WidgetFrame with subtle outer inset so stacked cards have crisp breathing room
    // (matching Android widgets).
    val inset = (5 * dp).toInt()
    val frame =
        WidgetFrame(this).apply {
            addView(
                container,
                android.widget.FrameLayout.LayoutParams(-1, -1).apply {
                    setMargins(inset, inset, inset, inset)
                },
            )
        }
    return frame
}

/** Re-renders placed Home extension cards for [pkg] (or all placed Home extension cards if null) in place. */
fun MainActivity.refreshHomeExtCards(pkg: String? = null) {
    val affected = items.filter { it.isExtCard && (pkg == null || it.pkg == pkg) }
    if (affected.isEmpty()) return
    render()
}

/** Collects geometry specs for all placed Home extension cards so `refreshCards()` passes real width/height dp. */
fun MainActivity.placedExtCardSpecs(): List<Triple<String, String, Triple<Int, Int, String>>> {
    val colW = (resources.displayMetrics.widthPixels / dp / maxOf(1, looks.cols * sub)).roundToInt()
    val rowH = (resources.displayMetrics.heightPixels / dp * 0.65f / maxOf(1, looks.rows * sub)).roundToInt()
    return items
        .filter { it.isExtCard }
        .take(dev.vulcanlauncher.model.EXT_MAX_PLACED_CARDS_TOTAL)
        .map { i ->
            Triple(
                i.pkg,
                i.cls.ifEmpty { "default" },
                Triple(
                    (i.w * colW).coerceIn(100, 600),
                    (i.h * rowH).coerceIn(60, 600),
                    i.surface.ifEmpty { "card" },
                ),
            )
        }
}
