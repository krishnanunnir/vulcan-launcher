package dev.vulcanlauncher.home

import android.app.PendingIntent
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
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.VulcanActivity
import dev.vulcanlauncher.model.CardBlock
import dev.vulcanlauncher.model.CardColors
import dev.vulcanlauncher.model.ExtCap
import dev.vulcanlauncher.model.ExtTone
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.isCapEnabled
import dev.vulcanlauncher.settings.EXTENSIONS_PAGE
import dev.vulcanlauncher.showSettings
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tonalButton
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Surface style for a placed Home extension or local card. */
private data class CardInk(
    val floating: Boolean,
    val primaryText: Int,
    val secondaryText: Int,
    val accent: Int,
    val signal: Int,
    val track: Int,
    val shadow: Boolean,
)

/** Shared surface background drawable for Home & Settings cards, honoring optional `"colors": { "bg" }`. */
fun VulcanActivity.cardSurfaceBackground(
    surface: String,
    colors: CardColors? = null,
    radiusDp: Float = 22f,
): android.graphics.drawable.Drawable? {
    if (surface == "floating") return null
    val customBg = colors?.bg
    if (customBg != null) {
        val lightBg = android.graphics.Color.luminance(customBg) > 0.5f
        val border = if (lightBg) 0x26000000 else 0x33FFFFFF
        val fill = if (surface == "tint") (customBg and 0x00FFFFFF) or 0xB8000000.toInt() else customBg
        return rounded(fill, radiusDp * dp, border, dp)
    }
    return when (surface) {
        "tint" ->
            rounded(
                (m3.surfaceContainer and 0x00FFFFFF) or 0xB0000000.toInt(),
                radiusDp * dp,
                (m3.outlineVariant and 0x00FFFFFF) or 0x99000000.toInt(),
                dp,
            )
        else ->
            rounded(
                m3.surfaceContainer,
                radiusDp * dp,
                (m3.outlineVariant and 0x00FFFFFF) or 0x55000000,
                dp,
            )
    }
}

private fun VulcanActivity.cardInk(surface: String, colors: CardColors? = null): CardInk {
    val floating = surface == "floating"
    val customAccent = colors?.accent
    if (floating) {
        val fg = colors?.text ?: looks.color("labelColor")
        return CardInk(
            floating = true,
            primaryText = fg,
            secondaryText = (fg and 0x00FFFFFF) or 0xCC000000.toInt(),
            accent = customAccent ?: m3.signalInk,
            signal = customAccent ?: m3.signalInk,
            track = (fg and 0x00FFFFFF) or 0x33000000,
            shadow = looks.on("labelShadow"),
        )
    }
    val customBg = colors?.bg
    val primary = colors?.text ?: customBg?.let(::onColor) ?: m3.onSurface
    val hasCustomBase = colors?.text != null || customBg != null
    val secondary = if (hasCustomBase) (primary and 0x00FFFFFF) or 0xB8000000.toInt() else m3.onSurfaceVariant
    val track = if (hasCustomBase) (primary and 0x00FFFFFF) or 0x29000000 else m3.surfaceHigh
    return CardInk(
        floating = false,
        primaryText = primary,
        secondaryText = secondary,
        accent = customAccent ?: if (hasCustomBase) primary else m3.primary,
        signal = customAccent ?: m3.signalInk,
        track = track,
        shadow = false,
    )
}

private fun VulcanActivity.toneColors(tone: ExtTone, ink: CardInk): Pair<Int, Int> =
    when (tone) {
        ExtTone.OK -> m3.on to onColor(m3.on)
        ExtTone.WARN -> m3.error to m3.onError
        ExtTone.ACCENT -> ink.signal to onColor(ink.signal)
        ExtTone.NEUTRAL ->
            if (ink.floating) {
                val fg = ink.primaryText
                val lightText = android.graphics.Color.luminance(fg) > 0.5f
                (if (lightText) 0x55000000 else 0x33FFFFFF) to fg
            } else ink.track to ink.secondaryText
    }

private fun VulcanActivity.toneStroke(tone: ExtTone, ink: CardInk): Int =
    when (tone) {
        ExtTone.OK -> m3.on
        ExtTone.WARN -> m3.error
        ExtTone.ACCENT -> ink.signal
        ExtTone.NEUTRAL -> ink.primaryText
    }

/**
 * Builds the native appliance block body for an extension or local DSL card (shared between Now page cards, Home placed
 * cards, and live Settings previews). When [onAction] is provided, row and chip taps dispatch there instead of calling
 * `extensions.runTap`.
 */
fun VulcanActivity.buildExtCardBody(
    ec: CachedExtCard,
    surface: String = "card",
    compact: Boolean = false,
    snug: Boolean = false,
    showSubtitle: Boolean = true,
    onInlineRefresh: () -> Unit = {},
    onAction: ((actionId: String, copyText: String, inline: Boolean, pi: PendingIntent?) -> Unit)? = null,
): LinearLayout {
    val p = ec.payload
    val ink = cardInk(surface, p.colors)
    val pad = ((if (compact || snug) 10 else 16) * dp).toInt()
    val dispatch: (String, String, Boolean, PendingIntent?) -> Unit =
        onAction
            ?: { actionId, copyText, inline, pi ->
                (this as? MainActivity)
                    ?.extensions
                    ?.runTap(
                        ec.pkg,
                        pi,
                        actionId,
                        copyText,
                        inline = inline,
                        onInlineRefresh = onInlineRefresh,
                    )
            }
    fun TextView.styled() = apply { if (ink.shadow) setShadowLayer(4 * dp, 0f, dp, 0x77000000) }

    val singleVisual =
        p.blocks.size == 1 && (p.blocks[0] is CardBlock.Ring || p.blocks[0] is CardBlock.Clock) && p.footer.isEmpty()

    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        if (singleVisual) gravity = Gravity.CENTER
        if (showSubtitle && p.subtitle.isNotEmpty() && !compact && !singleVisual) {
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
                    is CardBlock.Rows -> renderRowsBlock(ec, block, ink, compact || snug, dispatch)
                    is CardBlock.Chips -> renderChipsBlock(ec, block, dispatch)
                    is CardBlock.Ring -> renderRingBlock(block, ink)
                    is CardBlock.Clock -> renderClockBlock(block, ink)
                }
            val lp =
                if (singleVisual) LinearLayout.LayoutParams(-1, -1)
                else LinearLayout.LayoutParams(-1, -2).apply { topMargin = topGap }
            addView(v, lp)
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

private fun VulcanActivity.renderHeroBlock(b: CardBlock.Hero, ink: CardInk, compact: Boolean): View {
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
                val isChrono = b.chronometerTargetMs > 0L
                val numeralView: TextView =
                    if (isChrono) {
                        Chronometer(context).apply {
                            val delta = b.chronometerTargetMs - System.currentTimeMillis()
                            base = SystemClock.elapsedRealtime() + delta
                            isCountDown = b.countDown
                            start()
                            textSize = if (compact) 30f else 42f
                            setTextColor(ink.primaryText)
                            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                            // Tabular numerals + fixed flex width stop 1 Hz ticks from re-laying out Home.
                            fontFeatureSettings = "tnum"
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
                addView(
                    numeralView,
                    if (isChrono) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-2, -2),
                )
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
                if (!isChrono) addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                if (b.badge.isNotEmpty()) {
                    val (bg, fg) = toneColors(b.tone, ink)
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

private fun VulcanActivity.renderRingBlock(b: CardBlock.Ring, ink: CardInk): View =
    RingCanvas(this, b, toneStroke(b.tone, ink), ink, dp).apply {
        contentDescription = listOf(b.label, b.text, b.subtext).filter { it.isNotEmpty() }.joinToString(" ")
    }

private fun VulcanActivity.renderClockBlock(b: CardBlock.Clock, ink: CardInk): View =
    AnalogClockCanvas(this, b, ink, dp).apply {
        contentDescription = String.format(java.util.Locale.US, "%02d:%02d", b.hour, b.minute)
    }

/** Native Canvas circular progress ring (zero WebView, zero per-frame allocations). */
private class RingCanvas(
    context: Context,
    private val b: CardBlock.Ring,
    arcColor: Int,
    ink: CardInk,
    private val dp: Float,
) : View(context) {
    private val trackPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ink.track
        }
    private val arcPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = arcColor
        }
    private val labelPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = ink.secondaryText
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0.12f
        }
    private val valuePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = ink.primaryText
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
    private val subPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = ink.secondaryText
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    private val arcRect = RectF()
    private val labelUpper = b.label.uppercase(java.util.Locale.US)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val def = (132 * dp).toInt()
        val w = resolveSize(def, widthMeasureSpec)
        val h = resolveSize(def, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val side = min(width, height).toFloat()
        if (side <= 8f) return
        val cx = width * 0.5f
        val cy = height * 0.5f
        val stroke = (side * 0.068f).coerceIn(4f * dp, 11f * dp)
        val r = (side * 0.44f - stroke * 0.5f).coerceAtLeast(8f)
        trackPaint.strokeWidth = stroke
        arcPaint.strokeWidth = stroke
        arcRect.set(cx - r, cy - r, cx + r, cy + r)

        canvas.drawCircle(cx, cy, r, trackPaint)
        val sweep = (b.value.coerceIn(0, 100) / 100f) * 360f
        if (sweep > 0f) canvas.drawArc(arcRect, -90f, sweep, false, arcPaint)

        labelPaint.textSize = (side * 0.082f).coerceIn(8f * dp, 12f * dp)
        valuePaint.textSize = (side * 0.24f).coerceIn(18f * dp, 36f * dp)
        subPaint.textSize = (side * 0.084f).coerceIn(8f * dp, 12f * dp)

        if (labelUpper.isNotEmpty()) {
            canvas.drawText(labelUpper, cx, cy - r * 0.34f, labelPaint)
        }
        val valOffset = (valuePaint.descent() + valuePaint.ascent()) * 0.5f
        canvas.drawText(b.text, cx, cy - valOffset + r * 0.02f, valuePaint)
        if (b.subtext.isNotEmpty()) {
            canvas.drawText(b.subtext, cx, cy + r * 0.54f, subPaint)
        }
    }
}

/** Native Canvas Braun / Dieter Rams analog clock face (zero WebView, zero per-frame allocations). */
private class AnalogClockCanvas(
    context: Context,
    private val b: CardBlock.Clock,
    ink: CardInk,
    private val dp: Float,
) : View(context) {
    private val ringPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ink.track
        }
    private val majorTickPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = ink.primaryText
            alpha = 230
        }
    private val minorTickPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = ink.secondaryText
            alpha = 115
        }
    private val handPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = ink.primaryText
        }
    private val pivotPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ink.signal
        }
    private val dateBgPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ink.track
        }
    private val brandPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = ink.secondaryText
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0.16f
        }
    private val datePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = ink.primaryText
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
    private val dateRect = RectF()
    private val brandUpper = b.label.uppercase(java.util.Locale.US)
    private val dayStr = if (b.day > 0) b.day.toString() else ""

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val def = (136 * dp).toInt()
        setMeasuredDimension(resolveSize(def, widthMeasureSpec), resolveSize(def, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val side = min(width, height).toFloat()
        if (side <= 8f) return
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = side * 0.45f

        ringPaint.strokeWidth = (side * 0.013f).coerceAtLeast(1f * dp)
        canvas.drawCircle(cx, cy, r, ringPaint)

        majorTickPaint.strokeWidth = (side * 0.016f).coerceAtLeast(1.2f * dp)
        minorTickPaint.strokeWidth = (side * 0.008f).coerceAtLeast(0.7f * dp)
        val outerR = r * 0.94f
        val majorR = r * 0.81f
        val minorR = r * 0.89f
        for (i in 0 until 60) {
            val major = i % 5 == 0
            val rad = Math.toRadians(i * 6.0 - 90.0)
            val cosA = cos(rad).toFloat()
            val sinA = sin(rad).toFloat()
            val r1 = if (major) majorR else minorR
            canvas.drawLine(
                cx + cosA * r1,
                cy + sinA * r1,
                cx + cosA * outerR,
                cy + sinA * outerR,
                if (major) majorTickPaint else minorTickPaint,
            )
        }

        if (brandUpper.isNotEmpty()) {
            brandPaint.textSize = (side * 0.064f).coerceIn(6.5f * dp, 10f * dp)
            canvas.drawText(brandUpper, cx, cy - r * 0.36f, brandPaint)
        }

        if (b.showDate && dayStr.isNotEmpty()) {
            val bw = r * 0.34f
            val bh = r * 0.25f
            val bx = cx + r * 0.46f
            dateRect.set(bx - bw * 0.5f, cy - bh * 0.5f, bx + bw * 0.5f, cy + bh * 0.5f)
            canvas.drawRoundRect(dateRect, bh * 0.22f, bh * 0.22f, dateBgPaint)
            datePaint.textSize = (side * 0.075f).coerceIn(7.5f * dp, 11f * dp)
            val off = (datePaint.descent() + datePaint.ascent()) * 0.5f
            canvas.drawText(dayStr, bx, cy - off, datePaint)
        }

        val hAngle = Math.toRadians(((b.hour % 12) * 30.0 + b.minute * 0.5) - 90.0)
        val mAngle = Math.toRadians((b.minute * 6.0) - 90.0)

        handPaint.strokeWidth = (side * 0.032f).coerceAtLeast(2.4f * dp)
        canvas.drawLine(
            cx,
            cy,
            cx + cos(hAngle).toFloat() * (r * 0.54f),
            cy + sin(hAngle).toFloat() * (r * 0.54f),
            handPaint,
        )

        handPaint.strokeWidth = (side * 0.019f).coerceAtLeast(1.5f * dp)
        canvas.drawLine(
            cx,
            cy,
            cx + cos(mAngle).toFloat() * (r * 0.76f),
            cy + sin(mAngle).toFloat() * (r * 0.76f),
            handPaint,
        )

        canvas.drawCircle(cx, cy, (side * 0.034f).coerceAtLeast(2.8f * dp), pivotPaint)
    }
}

private fun VulcanActivity.renderColumnsBlock(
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

private fun VulcanActivity.renderSparklineBlock(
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
            SparklineCanvas(context, b.values, b.bars, ink.accent, ink.signal, ink.floating, dp),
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
    private var areaShader: LinearGradient? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        areaShader =
            if (!bars && !floating && h > 0) {
                LinearGradient(
                    0f,
                    5f * dp,
                    0f,
                    h.toFloat(),
                    (strokeColor and 0x00FFFFFF) or 0x38000000,
                    strokeColor and 0x00FFFFFF,
                    Shader.TileMode.CLAMP,
                )
            } else null
    }

    override fun onDraw(canvas: Canvas) {
        if (values.size < 2 || width <= 0 || height <= 0) return
        var min = Float.POSITIVE_INFINITY
        var max = Float.NEGATIVE_INFINITY
        for (i in values.indices) {
            val v = values[i]
            if (v < min) min = v
            if (v > max) max = v
        }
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
            for (i in values.indices) {
                val v = values[i]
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
        for (i in values.indices) {
            val v = values[i]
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
        if (!floating && areaShader != null) {
            fillPath.lineTo(lastX, height.toFloat())
            fillPath.close()
            fillPaint.shader = areaShader
            canvas.drawPath(fillPath, fillPaint)
        }
        canvas.drawPath(path, linePaint)
        canvas.drawCircle(lastX, lastY, 3.6f * dp, dotPaint)
    }
}

private fun VulcanActivity.renderDotsBlock(b: CardBlock.Dots, ink: CardInk, compact: Boolean): View {
    fun TextView.styled() = apply { if (ink.shadow) setShadowLayer(4 * dp, 0f, dp, 0x77000000) }
    val dotSz = ((if (compact) 10 else 12) * dp).toInt()
    return LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        contentDescription = b.altText.ifEmpty { null }
        for ((i, level) in b.values.withIndex()) {
            val dotColor =
                when {
                    level <= 0 -> ink.track
                    level == 1 -> (ink.signal and 0x00FFFFFF) or 0x77000000
                    level == 2 -> (ink.signal and 0x00FFFFFF) or 0xBB000000.toInt()
                    else -> ink.signal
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

private fun VulcanActivity.renderRowsBlock(
    ec: CachedExtCard,
    b: CardBlock.Rows,
    ink: CardInk,
    compact: Boolean,
    dispatch: (actionId: String, copyText: String, inline: Boolean, pi: PendingIntent?) -> Unit,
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
                        setOnClickListener { dispatch(r.actionId, r.copyText, r.inlineAction, rowPi) }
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

private fun VulcanActivity.renderChipsBlock(
    ec: CachedExtCard,
    b: CardBlock.Chips,
    dispatch: (actionId: String, copyText: String, inline: Boolean, pi: PendingIntent?) -> Unit,
): View {
    val chipRow =
        LinearLayout(this).apply {
            for ((i, ch) in b.items.withIndex()) {
                val chipPi = ec.chipTaps[ch.sourceIndex]
                val btn =
                    tonalButton(ch.label) {
                            dispatch(ch.actionId, ch.copyText, ch.inlineAction, chipPi)
                        }
                        .apply {
                            ch.symbol?.let { sym ->
                                val d = symbol(sym, m3.onSecondaryContainer, 16f)
                                d.setBounds(0, 0, d.intrinsicWidth, d.intrinsicHeight)
                                compoundDrawablePadding = (6 * dp).toInt()
                                setCompoundDrawablesRelative(d, null, null, null)
                            }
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

private fun VulcanActivity.progressPillView(pct: Int, ink: CardInk): View {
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
 * cleanly even over tappable rows or chips. NEVER calls PackageManager or disk I/O on the UI thread, and NEVER returns
 * null.
 */
fun MainActivity.homeExtCardView(item: Item): View {
    val surface = item.surface.ifEmpty { "card" }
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
    bindExtCardContainer(container, item)
    val inset = (5 * dp).toInt()
    return WidgetFrame(this).apply {
        addView(
            container,
            FrameLayout.LayoutParams(-1, -1).apply {
                setMargins(inset, inset, inset, inset)
            },
        )
    }
}

private fun MainActivity.bindExtCardContainer(container: LinearLayout, item: Item) {
    container.removeAllViews()
    container.setOnClickListener(null)
    val surface = item.surface.ifEmpty { "card" }
    val cardId = item.cls.ifEmpty { "default" }
    val compact = item.h <= sub
    val snug = !compact && item.h <= 2 * sub

    val discovered = extensions.installedCached()
    val ext = discovered?.firstOrNull { it.pkg == item.pkg }
    val pref = extensions.pref(item.pkg)
    val enabled = ext != null && isCapEnabled(ext, pref, ExtCap.CARD)
    val cached = if (enabled) extensions.cachedCard(item.pkg, cardId, allowExpired = true) else null
    val breaker = extensions.breakerStatus(item.pkg, ExtCap.CARD)

    if (enabled && cached != null) {
        container.background = cardSurfaceBackground(surface, cached.payload.colors)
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
        val singleVisual =
            cached.payload.blocks.size == 1 &&
                cached.payload.footer.isEmpty() &&
                (cached.payload.blocks[0] is CardBlock.Ring || cached.payload.blocks[0] is CardBlock.Clock)
        if (expired) {
            body.alpha = 0.72f
            if (singleVisual && body.childCount > 0) {
                body.getChildAt(0).layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            }
            body.addView(
                text(getString(R.string.ext_card_stale), 11f, cardInk(surface).secondaryText).apply {
                    setPadding(0, (4 * dp).toInt(), 0, 0)
                },
            )
        }
        container.addView(body, LinearLayout.LayoutParams(-1, if (singleVisual) -1 else -2))
        if (cached.headerTap != null) {
            container.setOnClickListener { extensions.runTap(item.pkg, cached.headerTap, "", "") }
        }
    } else {
        val title = item.label.ifEmpty { ext?.label ?: item.pkg.substringAfterLast('.') }
        val statusText =
            when {
                !pref.enabled -> getString(R.string.ext_card_disabled)
                discovered == null -> getString(R.string.ext_card_loading)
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
}

/** Updates placed Home extension card bodies in place inside their existing [WidgetFrame]s (never calls `render()`). */
fun MainActivity.refreshHomeExtCards(pkg: String? = null) {
    for (item in items) {
        if (!item.isExtCard || (pkg != null && item.pkg != pkg)) continue
        val frame = views[item] as? WidgetFrame ?: continue
        val container = frame.getChildAt(0) as? LinearLayout ?: continue
        bindExtCardContainer(container, item)
    }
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
