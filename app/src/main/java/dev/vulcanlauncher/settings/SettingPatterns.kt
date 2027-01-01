package dev.vulcanlauncher.settings

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import dev.vulcanlauncher.S
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.VulcanActivity
import dev.vulcanlauncher.model.Choice
import dev.vulcanlauncher.model.choiceName
import dev.vulcanlauncher.model.chunks
import dev.vulcanlauncher.ui.Toggle
import dev.vulcanlauncher.ui.housingFace
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.parseColorOr
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.readAsSwitch
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.well
import kotlin.math.roundToInt

/**
 * Repeatable Settings UI pattern primitives (see docs/SETTINGS-PATTERNS.md and DESIGN.md).
 *
 * Every visual helper draws purely on Android [Canvas] with Appliance Light / Night palette tokens, stays safe across 7
 * locales (wrapping chips, full-width visual radio rows, 2-3 item segmented bars), and reuses Vulcan's native bottom
 * [sheet] and shared [pickColor] sheet.
 */

/** Applies a [android.widget.RadioButton] accessibility delegate with [selected] checked state. */
internal fun View.radioAccessibility(selected: Boolean, checkBox: Boolean = false) {
    isSelected = selected
    accessibilityDelegate =
        object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(
                v: View,
                info: android.view.accessibility.AccessibilityNodeInfo,
            ) {
                super.onInitializeAccessibilityNodeInfo(v, info)
                info.className =
                    (if (checkBox) android.widget.CheckBox::class.java else android.widget.RadioButton::class.java).name
                info.isCheckable = true
                info.isChecked = selected
            }
        }
}

/** Applies an 8-bit [alpha] (0–255) to an ARGB [color] for Canvas schematic drawing. */
internal fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

/** Turns a [Canvas] draw lambda into a sized [Drawable] in dp. */
fun SettingsActivity.canvasDrawable(wDp: Float, hDp: Float, drawBlock: (Canvas, Float, Float) -> Unit): Drawable {
    val wPx = (wDp * dp).roundToInt()
    val hPx = (hDp * dp).roundToInt()
    return object : Drawable() {
        override fun getIntrinsicWidth() = wPx

        override fun getIntrinsicHeight() = hPx

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = if (b.width() > 0) b.width().toFloat() else wPx.toFloat()
            val h = if (b.height() > 0) b.height().toFloat() else hPx.toFloat()
            canvas.save()
            canvas.translate(b.left.toFloat(), b.top.toFloat())
            drawBlock(canvas, w, h)
            canvas.restore()
        }

        override fun setAlpha(alpha: Int) {}

        override fun setColorFilter(cf: ColorFilter?) {}

        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}

/**
 * Scales a bottom-sheet preview height to the current window so compact phones (e.g. S23) and landscape screens still
 * show the sheet's controls right below the preview without hiding them below the fold.
 */
fun SettingsActivity.scaledPreviewHeight(fraction: Float = 0.21f, minDp: Float = 76f, maxDp: Float = 184f): Int {
    val hDp = resources.displayMetrics.heightPixels / dp
    // Short landscape screens (~411 dp tall): shrink the minimum proportionally so controls stay visible above the
    // fold.
    val effMin = if (hDp < 520f) minOf(minDp, hDp * 0.16f) else minDp
    val effFrac = if (hDp < 520f) minOf(fraction, 0.17f) else fraction
    return (hDp * effFrac).coerceIn(effMin, maxDp).let { (it * dp).roundToInt() }
}

/**
 * Pattern #13: Normal single-column settings row with a live 44×34 dp drawn thumbnail on the trailing edge. When
 * [onClick] is null (or inactive), summary stays AA-readable rather than dimming the row with alpha.
 */
fun SettingsActivity.thumbRow(
    title: CharSequence,
    summary: CharSequence?,
    thumb: Drawable,
    onClick: (() -> Unit)?,
): View {
    val box =
        FrameLayout(this).apply {
            background = if (m3.housing) well(10 * dp) else rounded(m3.well, 10 * dp)
            val pad = (2 * dp).roundToInt()
            setPadding(pad, pad, pad, pad)
            addView(
                ImageView(context).apply {
                    setImageDrawable(thumb)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                },
                FrameLayout.LayoutParams(-1, -1, Gravity.CENTER),
            )
            layoutParams = LinearLayout.LayoutParams((48 * dp).roundToInt(), (36 * dp).roundToInt())
        }
    return listItem(null, title, summary, trailing = box, onClick = onClick?.let { fn -> { fn() } }).apply {
        isEnabled = onClick != null
    }
}

/** Pattern #03: Tactile `− value +` stepper row for small exact integer settings (e.g. Pages 1–9, Dock pages 1–3). */
fun SettingsActivity.stepperRow(
    title: CharSequence,
    summary: CharSequence?,
    value: Int,
    min: Int,
    max: Int,
    enabled: Boolean = true,
    label: String = value.toString(),
    minLabelWidthDp: Float = 28f,
    labelSp: Float = 14f,
    marginDp: Float = 6f,
    onStep: (Int) -> Unit,
): View {
    val valView =
        text(label, labelSp, if (enabled) m3.onSurface else m3.onSurfaceVariant, medium = true).apply {
            gravity = Gravity.CENTER
            minWidth = (minLabelWidthDp * dp).roundToInt()
            contentDescription = "$title: $label"
        }
    fun btn(glyph: String, btnLabel: String, canTap: Boolean, delta: Int) =
        text(glyph, 16f, if (canTap) m3.onSurface else m3.outline, medium = true).apply {
            gravity = Gravity.CENTER
            contentDescription = btnLabel
            minWidth = (48 * dp).roundToInt()
            minHeight = (48 * dp).roundToInt()
            background =
                if (canTap)
                    pressable(if (m3.housing) housingFace(m3.raised, 9 * dp) else rounded(m3.raised, 9 * dp), 9 * dp)
                else rounded(m3.well, 9 * dp)
            isEnabled = canTap
            setOnClickListener {
                tick()
                onStep((value + delta).coerceIn(min, max))
            }
        }
    val pill =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = if (m3.housing) well(12 * dp) else rounded(m3.well, 12 * dp)
            val p = (3 * dp).roundToInt()
            setPadding(p, p, p, p)
            addView(btn("−", getString(S.s.stepper_decrease, title), enabled && value > min, -1))
            addView(
                valView,
                LinearLayout.LayoutParams(-2, -2).apply {
                    setMargins((marginDp * dp).roundToInt(), 0, (marginDp * dp).roundToInt(), 0)
                },
            )
            addView(btn("+", getString(S.s.stepper_increase, title), enabled && value < max, 1))
        }
    return listItem(null, title, summary, trailing = pill, onClick = null)
}

/**
 * Pattern #04: Segmented control for 2–3 short mutually exclusive labels (wraps safely for longer translations, #85).
 * Never stack two segmented pill bars on one sheet (use [sheetTabs] for sheet tab switching).
 */
fun SettingsActivity.segmentedControl(
    options: List<String>,
    chosen: Int,
    enabled: Boolean = true,
    onPick: (Int) -> Unit,
): View =
    LinearLayout(this).apply {
        background = rounded(0, 20 * dp, if (enabled) m3.outline else m3.outlineVariant)
        val inset = (2 * dp).roundToInt()
        setPadding(inset, inset, inset, inset)
        isBaselineAligned = false
        gravity = Gravity.CENTER_VERTICAL
        val fill = tabFill()
        val fontScale = resources.configuration.fontScale
        val segTextSp =
            when {
                fontScale >= 1.75f && options.size >= 3 -> 10.5f
                fontScale > 1.25f && options.size >= 3 -> 12f
                else -> 13.5f
            }
        val segPadH =
            ((when {
                    fontScale >= 1.75f && options.size >= 3 -> 3
                    fontScale > 1.25f && options.size >= 3 -> 4
                    else -> 8
                }) * dp)
                .roundToInt()
        options.forEachIndexed { i, label ->
            val selected = i == chosen
            addView(
                text(
                        label,
                        segTextSp,
                        when {
                            !enabled -> m3.onSurfaceVariant
                            selected -> onColor(fill)
                            else -> m3.onSurface
                        },
                        medium = true,
                    )
                    .apply {
                        gravity = Gravity.CENTER
                        minimumHeight = (48 * dp).roundToInt()
                        setPaddingRelative(
                            segPadH,
                            (6 * dp).roundToInt(),
                            segPadH,
                            (6 * dp).roundToInt(),
                        )
                        background =
                            if (enabled) pressable(if (selected) rounded(fill, 20 * dp) else null, 20 * dp)
                            else if (selected) rounded(m3.surfaceHighest, 20 * dp) else null
                        isEnabled = enabled
                        radioAccessibility(selected)
                        setOnClickListener {
                            if (enabled && i != chosen) {
                                tick()
                                onPick(i)
                            }
                        }
                    },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
            )
        }
    }

/** An icon size slider's value: "Same as home · 64 dp" for "home", else its size. */
fun SettingsActivity.sizeName(c: Choice, i: Int): String =
    if (c.values[i] == "home") getString(S.s.same_as_home_dp, looks.int("iconSize")) else choiceName(c, i)

/** Pattern #04 wrapped as a panel row with title, 2–3 item segmented bar, and optional helper [summary] below. */
fun SettingsActivity.segmentedRow(
    title: CharSequence,
    options: List<String>,
    chosen: Int,
    enabled: Boolean = true,
    summary: CharSequence? = null,
    onPick: (Int) -> Unit,
): View =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = pressable(null)
        setPaddingRelative(
            (16 * dp).roundToInt(),
            (10 * dp).roundToInt(),
            (16 * dp).roundToInt(),
            (12 * dp).roundToInt(),
        )
        addView(
            text(title, 15f, if (enabled) m3.onSurface else m3.onSurfaceVariant).apply {
                setPadding(0, 0, 0, (8 * dp).roundToInt())
            },
        )
        addView(segmentedControl(options, chosen, enabled, onPick), LinearLayout.LayoutParams(-1, -2))
        if (!summary.isNullOrEmpty()) {
            addView(
                text(summary, 13f, m3.onSurfaceVariant).apply {
                    setPadding(0, (8 * dp).roundToInt(), 0, 0)
                },
            )
        }
    }

/**
 * The one "selected" look for text chips and option keys: a latched key in ink when picked, a plain outline when not,
 * and a fainter outline (with fainter ink) for an option or a whole row that can't be picked right now.
 */
internal fun SettingsActivity.chipFace(selected: Boolean, enabled: Boolean, radius: Float = 12 * dp): Drawable =
    when {
        selected && enabled -> rounded(tabFill(), radius)
        selected -> rounded(m3.surfaceHighest, radius, m3.outlineVariant)
        else -> rounded(0, radius, if (enabled) m3.outline else m3.outlineVariant)
    }

/** Text colour on a [chipFace]. */
internal fun SettingsActivity.chipInk(selected: Boolean, enabled: Boolean): Int =
    when {
        selected && enabled -> onColor(tabFill())
        enabled -> m3.onSurface
        else -> m3.onSurfaceVariant
    }

/** Lightweight zero-dependency wrapping flow container for Pattern #05 choice chips. */
private class ChipFlow(context: android.content.Context, private val hGap: Int, private val vGap: Int) :
    ViewGroup(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        var x = 0
        var y = 0
        var rowH = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            child.measure(
                MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            )
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            if (x > 0 && x + cw > maxW) {
                x = 0
                y += rowH + vGap
                rowH = 0
            }
            x += cw + hGap
            if (ch > rowH) rowH = ch
        }
        val totalH = paddingTop + y + rowH + paddingBottom
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize(totalH, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l - paddingLeft - paddingRight
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        var x = 0
        var y = paddingTop
        var rowH = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            if (x > 0 && x + cw > maxW) {
                x = 0
                y += rowH + vGap
                rowH = 0
            }
            val left = if (rtl) (r - l - paddingRight - x - cw) else (paddingLeft + x)
            child.layout(left, y, left + cw, y + ch)
            x += cw + hGap
            if (ch > rowH) rowH = ch
        }
    }
}

/**
 * Pattern #05: Wrapping choice chips (4–7 text options, safe for German & Russian). Optional [footer] lets callers
 * reveal a contextual row underneath (e.g. Arrange apps when Manual is active). [picked] makes it a several-of chips
 * row: those chips show selected, and [chosen] is ignored.
 */
fun SettingsActivity.wrappingChipsRow(
    title: CharSequence,
    options: List<String>,
    chosen: Int,
    enabled: Boolean = true,
    footer: View? = null,
    /** Options greyed out on their own (the footer says why). */
    disabled: Set<Int> = emptySet(),
    picked: Set<Int>? = null,
    onPick: (Int) -> Unit,
): View =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val hPad = (16 * dp).roundToInt()
        setPaddingRelative(hPad, (10 * dp).roundToInt(), hPad, (12 * dp).roundToInt())
        addView(
            text(title, 15f, if (enabled) m3.onSurface else m3.onSurfaceVariant).apply {
                setPadding(0, 0, 0, (8 * dp).roundToInt())
            },
        )
        val flow = ChipFlow(context, (8 * dp).roundToInt(), (8 * dp).roundToInt())
        options.forEachIndexed { i, label ->
            val selected = picked?.contains(i) ?: (i == chosen)
            val enabled = enabled && i !in disabled
            val bg = chipFace(selected, enabled)
            // A several-of chip always carries its check, invisible until picked, so picking doesn't widen the chip
            // and reflow the row under the finger.
            val face: CharSequence =
                if (picked == null) label
                else
                    android.text.SpannableString("✓  $label").apply {
                        if (!selected)
                            setSpan(
                                android.text.style.ForegroundColorSpan(Color.TRANSPARENT),
                                0,
                                1,
                                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                    }
            val chip =
                text(face, 13.5f, chipInk(selected, enabled), medium = true).apply {
                    contentDescription = label
                    gravity = Gravity.CENTER
                    minimumHeight = (48 * dp).roundToInt()
                    setPaddingRelative(
                        (13 * dp).roundToInt(),
                        (6 * dp).roundToInt(),
                        (13 * dp).roundToInt(),
                        (6 * dp).roundToInt(),
                    )
                    background = if (enabled) pressable(bg, 12 * dp) else bg
                    isEnabled = enabled
                    radioAccessibility(selected, checkBox = picked != null)
                    setOnClickListener {
                        if (enabled) {
                            tick()
                            onPick(i)
                        }
                    }
                }
            flow.addView(chip)
        }
        addView(flow, LinearLayout.LayoutParams(-1, -2))
        footer?.let {
            addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() })
        }
    }

/**
 * Compact single-row horizontally scrolling chip strip (e.g. 7 label fonts inside a sheet without wrapping to 3–4
 * rows). Pass [initialScrollX] and [onScrollChanged] to preserve horizontal scroll across sheet rebuilds.
 */
fun SettingsActivity.horizontalChipsRow(
    title: CharSequence,
    options: List<String>,
    chosen: Int,
    enabled: Boolean = true,
    initialScrollX: Int = 0,
    onScrollChanged: ((Int) -> Unit)? = null,
    onPick: (Int) -> Unit,
): View =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val hPad = (16 * dp).roundToInt()
        setPadding(0, (10 * dp).roundToInt(), 0, (12 * dp).roundToInt())
        addView(
            LinearLayout(context).apply {
                setPaddingRelative(hPad, 0, hPad, (8 * dp).roundToInt())
                addView(
                    text(title, 15f, if (enabled) m3.onSurface else m3.onSurfaceVariant),
                    LinearLayout.LayoutParams(0, -2, 1f),
                )
                options.getOrNull(chosen)?.let { addView(text(it, 13.5f, m3.onSurfaceVariant)) }
            },
        )
        val strip =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPaddingRelative(hPad, 0, hPad, 0)
                options.forEachIndexed { i, label ->
                    val selected = i == chosen
                    val bg = chipFace(selected, enabled)
                    addView(
                        text(label, 13.5f, chipInk(selected, enabled), medium = true).apply {
                            gravity = Gravity.CENTER
                            minimumHeight = (48 * dp).roundToInt()
                            setPaddingRelative(
                                (12 * dp).roundToInt(),
                                (6 * dp).roundToInt(),
                                (12 * dp).roundToInt(),
                                (6 * dp).roundToInt(),
                            )
                            background = if (enabled) pressable(bg, 12 * dp) else bg
                            isEnabled = enabled
                            radioAccessibility(selected)
                            setOnClickListener {
                                if (enabled) {
                                    tick()
                                    onPick(i)
                                }
                            }
                        },
                        LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = (8 * dp).roundToInt() },
                    )
                }
            }
        addView(
            HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(strip, FrameLayout.LayoutParams(-2, -2))
                if (initialScrollX > 0) post { scrollTo(initialScrollX, 0) }
                if (onScrollChanged != null) {
                    setOnScrollChangeListener { _, x, _, _, _ -> onScrollChanged(x) }
                }
            },
            LinearLayout.LayoutParams(-1, -2),
        )
    }

class VisualCardItem(val label: String, val drawable: Drawable)

/**
 * Pattern #06: Selectable visual schematic cards in a balanced [columns]-wide grid. Selected card gets a switch-green
 * outline and raised face; labels wrap cleanly without clipping.
 */
fun SettingsActivity.visualCardGrid(
    items: List<VisualCardItem>,
    chosen: Int,
    columns: Int = 3,
    enabled: Boolean = true,
    onPick: (Int) -> Unit,
): View =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val gap = (8 * dp).roundToInt()
        items.chunks(columns).forEachIndexed { rowIndex, rowItems ->
            val row =
                LinearLayout(context).apply {
                    isBaselineAligned = false
                    for (c in 0 until columns) {
                        val idx = rowIndex * columns + c
                        val lp =
                            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                                if (c > 0) marginStart = gap
                            }
                        if (c >= rowItems.size) {
                            addView(View(context), lp)
                            continue
                        }
                        val item = rowItems[c]
                        val selected = idx == chosen
                        val cardBg =
                            if (selected && enabled) rounded(m3.raised, 14 * dp, m3.onSurface, 2f * dp)
                            else rounded(m3.well, 14 * dp, m3.outlineVariant, dp)
                        val card =
                            LinearLayout(context).apply {
                                orientation = LinearLayout.VERTICAL
                                gravity = Gravity.CENTER_HORIZONTAL
                                setPadding(
                                    (8 * dp).roundToInt(),
                                    (10 * dp).roundToInt(),
                                    (8 * dp).roundToInt(),
                                    (8 * dp).roundToInt(),
                                )
                                background = if (enabled) pressable(cardBg, 14 * dp) else cardBg
                                isEnabled = enabled
                                contentDescription = item.label
                                radioAccessibility(selected)
                                addView(
                                    ImageView(context).apply {
                                        setImageDrawable(item.drawable)
                                        scaleType = ImageView.ScaleType.FIT_CENTER
                                        if (!enabled) alpha = 0.55f
                                    },
                                    LinearLayout.LayoutParams(
                                        item.drawable.intrinsicWidth.coerceAtLeast((36 * dp).roundToInt()),
                                        item.drawable.intrinsicHeight.coerceAtLeast((24 * dp).roundToInt()),
                                    ),
                                )
                                addView(
                                    text(
                                            item.label,
                                            12.5f,
                                            if (selected && enabled) m3.onSurface else m3.onSurfaceVariant,
                                            medium = selected,
                                        )
                                        .apply {
                                            gravity = Gravity.CENTER
                                            maxLines = 2
                                            ellipsize = TextUtils.TruncateAt.END
                                            setPadding(0, (6 * dp).roundToInt(), 0, 0)
                                        },
                                )
                                setOnClickListener {
                                    if (enabled) {
                                        tick()
                                        onPick(idx)
                                    }
                                }
                            }
                        addView(card, lp)
                    }
                }
            addView(row, LinearLayout.LayoutParams(-1, -2).apply { if (rowIndex > 0) topMargin = gap })
        }
    }

class VisualRadioItem(val title: String, val summary: String? = null, val drawable: Drawable? = null)

/**
 * Pattern #14: Normal single-column radio option list where every choice carries a drawn graphic on the right. Ideal
 * for 4–8 visual choices or longer German/Russian option names; past that, a [visualCardGrid] keeps the sheet on one
 * screen.
 */
fun SettingsActivity.visualRadioList(
    items: List<VisualRadioItem>,
    chosen: Int,
    onPick: (Int) -> Unit,
): View {
    val rows = items.mapIndexed { i, item ->
        val selected = i == chosen
        val dot =
            View(this).apply {
                background =
                    canvasDrawable(20f, 20f) { c, w, h ->
                        val p = Paint(Paint.ANTI_ALIAS_FLAG)
                        val r = minOf(w, h) / 2f - 1.5f * dp
                        p.style = Paint.Style.STROKE
                        p.strokeWidth = 2f * dp
                        p.color = if (selected) m3.on else m3.outline
                        c.drawCircle(w / 2f, h / 2f, r, p)
                        if (selected) {
                            p.style = Paint.Style.FILL
                            p.color = m3.on
                            c.drawCircle(w / 2f, h / 2f, r * 0.52f, p)
                        }
                    }
            }
        val graphic =
            item.drawable?.let { drawable ->
                FrameLayout(this).apply {
                    background = rounded(m3.well, 9 * dp)
                    val p = (2 * dp).roundToInt()
                    setPadding(p, p, p, p)
                    addView(
                        ImageView(context).apply {
                            setImageDrawable(drawable)
                            scaleType = ImageView.ScaleType.FIT_CENTER
                        },
                        FrameLayout.LayoutParams(-1, -1, Gravity.CENTER),
                    )
                    layoutParams = LinearLayout.LayoutParams((48 * dp).roundToInt(), (32 * dp).roundToInt())
                }
            }
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (52 * dp).roundToInt()
            setPaddingRelative(
                (14 * dp).roundToInt(),
                (8 * dp).roundToInt(),
                (14 * dp).roundToInt(),
                (8 * dp).roundToInt(),
            )
            val rowBg = if (selected) rounded(m3.raised, 12 * dp) else null
            background = pressable(rowBg, 12 * dp)
            addView(
                dot,
                LinearLayout.LayoutParams((20 * dp).roundToInt(), (20 * dp).roundToInt()).apply {
                    marginEnd = (12 * dp).roundToInt()
                },
            )
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(item.title, 15f, m3.onSurface, medium = selected))
                    if (!item.summary.isNullOrEmpty()) {
                        addView(text(item.summary, 13f, m3.onSurfaceVariant))
                    }
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            if (graphic != null) {
                addView(
                    graphic,
                    (graphic.layoutParams as LinearLayout.LayoutParams).apply { marginStart = (12 * dp).roundToInt() },
                )
            }
            isSelected = selected
            accessibilityDelegate =
                object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(
                        v: View,
                        info: android.view.accessibility.AccessibilityNodeInfo,
                    ) {
                        super.onInitializeAccessibilityNodeInfo(v, info)
                        info.className = android.widget.RadioButton::class.java.name
                        info.isCheckable = true
                        info.isChecked = selected
                    }
                }
            setOnClickListener {
                tick()
                onPick(i)
            }
        }
    }
    return sheetPanel(rows)
}

/**
 * Recessed-well + raised-key tab bar for 2-tab composite sheets (e.g. Grid | Padding, Size | Font & color).
 * Deliberately styled differently from [segmentedControl] so two pill bars never look identical on one sheet.
 */
fun SettingsActivity.sheetTabs(tabs: List<String>, chosen: Int, onPick: (Int) -> Unit): View =
    LinearLayout(this).apply {
        background = if (m3.housing) well(14 * dp) else rounded(m3.well, 14 * dp)
        val p = (4 * dp).roundToInt()
        setPadding(p, p, p, p)
        isBaselineAligned = false
        tabs.forEachIndexed { i, label ->
            val selected = i == chosen
            val bg =
                if (selected) {
                    if (m3.housing) housingFace(m3.raised, 11 * dp) else rounded(m3.raised, 11 * dp)
                } else null
            addView(
                text(label, 14f, if (selected) m3.onSurface else m3.onSurfaceVariant, medium = selected).apply {
                    gravity = Gravity.CENTER
                    minimumHeight = (48 * dp).roundToInt()
                    setPadding(
                        (8 * dp).roundToInt(),
                        (4 * dp).roundToInt(),
                        (8 * dp).roundToInt(),
                        (4 * dp).roundToInt(),
                    )
                    background = pressable(bg, 11 * dp)
                    isSelected = selected
                    if (selected) elevation = 1.5f * dp
                    accessibilityDelegate =
                        object : View.AccessibilityDelegate() {
                            override fun onInitializeAccessibilityNodeInfo(
                                v: View,
                                info: android.view.accessibility.AccessibilityNodeInfo,
                            ) {
                                super.onInitializeAccessibilityNodeInfo(v, info)
                                info.isSelected = selected
                            }
                        }
                    setOnClickListener {
                        if (i != chosen) {
                            tick()
                            onPick(i)
                        }
                    }
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
            )
        }
    }

/** Reusable SeekBar control inside composite sheets with tick marks and live value readout. */
fun VulcanActivity.sheetSlider(
    title: CharSequence,
    valueText: String,
    max: Int,
    progress: Int,
    enabled: Boolean = true,
    disabledSummary: String? = null,
    /** A line under the bar, kept across rebuilds of the sheet: the caller sets its text and visibility. */
    note: View? = null,
    /** The visible title, when the row above already names it ([sameAsHomeSlider]); [title] still labels the bar. */
    label: CharSequence = title,
    onChange: (Int, TextView) -> Unit,
): View {
    val showDisabledNote = !enabled && disabledSummary != null
    val valView = text(if (showDisabledNote) "" else valueText, 14f, m3.onSurfaceVariant)
    val seek =
        SeekBar(this).apply {
            this.max = max
            this.progress = progress.coerceIn(0, max)
            isEnabled = enabled
            contentDescription = title
            val tint = ColorStateList.valueOf(if (enabled) m3.slider else m3.outlineVariant)
            progressTintList = tint
            thumbTintList = tint
            tickMarkTintList = tint
            if (max in 1..12) {
                tickMark =
                    GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setSize((4 * dp).roundToInt(), (4 * dp).roundToInt())
                    }
            }
            if (Build.VERSION.SDK_INT >= 30) stateDescription = if (showDisabledNote) disabledSummary else valueText
            setOnSeekBarChangeListener(
                object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(b: SeekBar, i: Int, user: Boolean) {
                        if (user) {
                            onChange(i, valView)
                            if (Build.VERSION.SDK_INT >= 30) stateDescription = valView.text
                        }
                    }

                    override fun onStartTrackingTouch(b: SeekBar) {}

                    override fun onStopTrackingTouch(b: SeekBar) {}
                },
            )
        }
    val hPad = (16 * dp).roundToInt()
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, (10 * dp).roundToInt(), 0, (4 * dp).roundToInt())
        addView(
            LinearLayout(context).apply {
                setPaddingRelative(hPad, 0, hPad, 0)
                addView(
                    text(label, 15f, if (enabled) m3.onSurface else m3.onSurfaceVariant),
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (12 * dp).roundToInt() },
                )
                if (!showDisabledNote) addView(valView)
            },
        )
        if (showDisabledNote) {
            addView(
                text(disabledSummary!!, 13f, m3.onSurfaceVariant).apply {
                    setPaddingRelative(hPad, (2 * dp).roundToInt(), hPad, 0)
                },
            )
        }
        addView(seek, LinearLayout.LayoutParams(-1, (40 * dp).roundToInt()))
        note?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            addView(it)
        }
    }
}

/**
 * A size that can follow home's: one chip row named by the setting (Off when [offValue] is given, Same as home screen,
 * Own size) and a slider for Own size only, so no slider stop has to mean "off" or "follow home". [values] are the
 * choice's, [homeValue] the one that follows home ("64 dp" in [homeText]). Picking Own size starts at [ownStart], an
 * index into [values] that is neither of those. [onPick] gets the new index.
 */
fun SettingsActivity.sameAsHomeSlider(
    title: CharSequence,
    values: List<String>,
    homeValue: String,
    initial: Int,
    ownStart: Int,
    homeText: String,
    readout: (Int) -> String,
    enabled: Boolean = true,
    disabledSummary: String? = null,
    note: View? = null,
    offValue: String? = null,
    onPick: (Int) -> Unit,
): View {
    val homeIdx = values.indexOf(homeValue)
    val offIdx = offValue?.let(values::indexOf) ?: -1
    val own = values.indices.filter { it != homeIdx && it != offIdx }
    var idx = initial
    var lastOwn = if (initial in own) initial else ownStart
    // The chips, in order: what each one sets.
    val modes = listOfNotNull(offIdx.takeIf { it >= 0 }, homeIdx, -1)
    val names =
        listOfNotNull(
            if (offIdx >= 0) getString(S.s.off) else null,
            getString(S.s.labelSize_home),
            getString(S.s.size_own),
        )
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun build() {
        box.removeAllViews()
        val isOwn = idx in own
        val footer =
            when {
                !enabled && disabledSummary != null -> disabledSummary
                idx == homeIdx -> homeText
                else -> null
            }?.let { text(it, 13f, m3.onSurfaceVariant) }
        box.addView(
            wrappingChipsRow(title, names, if (isOwn) modes.lastIndex else modes.indexOf(idx), enabled, footer) { i ->
                idx = if (modes[i] == -1) lastOwn else modes[i]
                onPick(idx)
                build()
            },
        )
        if (isOwn && enabled) {
            box.addView(
                sheetSlider(
                    title,
                    readout(idx),
                    own.lastIndex,
                    own.indexOf(idx).coerceAtLeast(0),
                    note = note,
                    label = getString(S.s.size_own),
                ) { i, valView ->
                    idx = own[i]
                    lastOwn = idx
                    valView.text = readout(idx)
                    onPick(idx)
                },
            )
        } else note?.let { (it.parent as? ViewGroup)?.removeView(it) }
    }
    build()
    return box
}

/** Reusable Toggle row inside composite sheets with Switch accessibility and AA-safe disabled copy. */
fun VulcanActivity.sheetToggle(
    title: CharSequence,
    summary: CharSequence? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onToggle: (Boolean) -> Unit,
): View {
    val toggle = Toggle(this, checked)
    return listItem(
            null,
            title,
            summary,
            trailing = toggle,
            onClick =
                if (enabled) {
                    {
                        toggle.checked = !toggle.checked
                        toggle.tick()
                        onToggle(toggle.checked)
                    }
                } else null,
        )
        .apply {
            readAsSwitch(toggle)
            isEnabled = enabled
            toggle.isEnabled = enabled
            if (!enabled) toggle.alpha = 0.45f
        }
}

/** Pattern #11: Color row inside a composite sheet that opens Vulcan's shared [pickColor] sheet. */
fun SettingsActivity.colorLinkRow(
    c: Choice,
    currentValue: String,
    enabled: Boolean = true,
    disabledSummary: String? = null,
    title: String = getString(c.title),
    onPicked: (String) -> Unit,
): View {
    val resolvedColor =
        when {
            currentValue == "window" -> {
                val base = if (looks.str("folderColor") == "system") m3.surfaceHigh else looks.color("folderColor")
                (base and 0xFFFFFF) or ((0xE6 * looks.int("folderAlpha") / 100) shl 24)
            }
            currentValue == "system" ->
                when (c.key) {
                    "indicatorColor" -> looks.color("labelColor")
                    "folderColor" -> m3.surfaceHigh
                    "folderLabelColor" ->
                        dev.vulcanlauncher.ui.softInk(
                            if (looks.str("folderColor") == "system") m3.surfaceHigh else looks.color("folderColor"),
                        )
                    "drawerLabelColor" -> m3.onSurface
                    "dockColor",
                    "searchColor" -> m3.surface
                    else -> m3.primary
                }
            else -> parseColorOr(currentValue, m3.raised)
        }
    val dot =
        View(this).apply {
            background =
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(resolvedColor)
                    setStroke(dp.roundToInt(), m3.outline)
                }
            layoutParams = LinearLayout.LayoutParams((26 * dp).roundToInt(), (26 * dp).roundToInt())
        }
    val summary =
        when {
            !enabled && disabledSummary != null -> disabledSummary
            currentValue == "window" -> getString(S.s.folderIconColor_window)
            currentValue == "system" && c.key == "indicatorColor" -> getString(S.s.indicatorColor_labels)
            currentValue == "system" ->
                if (m3.housing) getString(S.s.color_follows_theme) else getString(S.s.color_system)
            else -> {
                val idx = c.values.indexOf(currentValue)
                if (idx >= 0) choiceName(c, idx) else currentValue
            }
        }
    return listItem(
        null,
        title,
        summary,
        trailing = dot,
        onClick =
            if (enabled) {
                { pickColor(c, initial = currentValue, save = onPicked) }
            } else null,
    )
}

/** Rounded preview stage inside a composite sheet (either recessed well or dusk wallpaper gradient). */
fun SettingsActivity.sheetPreviewStage(
    content: View,
    wallpaper: Boolean = false,
    onClick: (() -> Unit)? = null,
): View =
    FrameLayout(this).apply {
        val bg: Drawable =
            if (wallpaper) {
                GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(0xFF33404E.toInt(), 0xFF242E38.toInt(), 0xFF1E232B.toInt()),
                    )
                    .apply { cornerRadius = 18 * dp }
            } else {
                if (m3.housing) well(18 * dp) else rounded(m3.well, 18 * dp)
            }
        background = if (onClick != null) pressable(bg, 18 * dp, Color.WHITE) else bg
        val p = (12 * dp).roundToInt()
        setPadding(p, p, p, p)
        addView(content, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        if (onClick != null) setOnClickListener { onClick() }
    }

/** Grouped card container for rows inside a bottom sheet, with hairline dividers. */
fun SettingsActivity.sheetPanel(rows: List<View>): View =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = if (m3.housing) housingFace(m3.raised, 18 * dp) else rounded(m3.surfaceContainer, 18 * dp)
        clipToOutline = true
        outlineProvider =
            object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) =
                    o.setRoundRect(0, 0, v.width, v.height, 18 * dp)
            }
        rows.forEachIndexed { i, row ->
            if (i > 0) {
                addView(
                    View(context).apply { setBackgroundColor(m3.outlineVariant) },
                    LinearLayout.LayoutParams(-1, maxOf(1, dp.roundToInt())).apply {
                        marginStart = (16 * dp).roundToInt()
                        marginEnd = (16 * dp).roundToInt()
                    },
                )
            }
            addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }

/**
 * Fixed-height container for multi-tab bottom sheets: measures every tab page (`measureAllChildren = true`) and toggles
 * visibility, so switching tabs never resizes or shifts the sheet under the user's finger even when tabs differ in
 * content height.
 */
fun SettingsActivity.sheetTabDeck(pages: List<View>, active: Int): FrameLayout =
    FrameLayout(this).apply {
        measureAllChildren = true
        pages.forEachIndexed { i, page ->
            val shown = i == active
            page.visibility = if (shown) View.VISIBLE else View.INVISIBLE
            page.importantForAccessibility =
                if (shown) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(page, FrameLayout.LayoutParams(-1, -2))
        }
    }

/**
 * Patterns #08 & #09: Opens a ScrollView-wrapped bottom sheet in thumb reach (landscape & large-font safe). Use
 * [staged] = true (Cancel + OK) for multi-control sheets; [staged] = false (Done) for immediate pickers.
 */
fun SettingsActivity.compositeSheet(
    title: Int,
    content: View,
    staged: Boolean = true,
    onApply: (() -> Unit)? = null,
): AlertDialog {
    val scroller =
        ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
            val h = (16 * dp).roundToInt()
            setPadding(h, (8 * dp).roundToInt(), h, (8 * dp).roundToInt())
            clipToPadding = false
            addView(content, FrameLayout.LayoutParams(-1, -2))
        }
    val builder = sheet().setTitle(title).setView(scroller)
    if (staged) {
        builder.setNegativeButton(S.s.cancel, null)
        builder.setPositiveButton(S.s.ok) { _, _ -> onApply?.invoke() }
    } else {
        builder.setPositiveButton(S.s.done, null)
    }
    return builder.show()
}

/** The › at the end of a row that opens another page, so it reads apart from rows that open a sheet. */
fun SettingsActivity.pageArrow(): View =
    android.widget.ImageView(this).apply {
        setImageDrawable(symbol("right", m3.onSurfaceVariant))
        if (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) scaleX = -1f
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = android.widget.LinearLayout.LayoutParams((24 * dp).roundToInt(), (24 * dp).roundToInt())
    }
