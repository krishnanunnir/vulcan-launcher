package dev.vulcanlauncher.settings

import android.animation.ValueAnimator
import android.app.AlertDialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.applyChoice
import dev.vulcanlauncher.home.SEARCH_WIDGET_ID
import dev.vulcanlauncher.home.granted
import dev.vulcanlauncher.home.indicatorRowStart
import dev.vulcanlauncher.icons.IconStyle
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.icons.shapePath
import dev.vulcanlauncher.model.ACTION_SYMBOLS
import dev.vulcanlauncher.model.Choice
import dev.vulcanlauncher.model.DEFAULT_PAGE_CHOICE
import dev.vulcanlauncher.model.DOCK_PAD_X_STEPS
import dev.vulcanlauncher.model.DOCK_PAD_Y_STEPS
import dev.vulcanlauncher.model.DockBg
import dev.vulcanlauncher.model.PADDING_STEPS
import dev.vulcanlauncher.model.PAGES_CHOICE
import dev.vulcanlauncher.model.Reload
import dev.vulcanlauncher.model.SEARCH_BUTTONS
import dev.vulcanlauncher.model.SEARCH_LOGOS
import dev.vulcanlauncher.model.actionName
import dev.vulcanlauncher.model.choiceName
import dev.vulcanlauncher.model.choiceOf
import dev.vulcanlauncher.model.dockBg
import dev.vulcanlauncher.model.dockPaddingOf
import dev.vulcanlauncher.model.paddingOf
import dev.vulcanlauncher.model.searchIconsOf
import dev.vulcanlauncher.model.searchIconsValue
import dev.vulcanlauncher.model.togglesDock
import dev.vulcanlauncher.ui.SIGNAL
import dev.vulcanlauncher.ui.blend
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.valueName
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * Consolidated Home screen & Dock settings rows and interactive bottom sheets.
 *
 * All live previews and thumbnails draw purely on Android [Canvas] / standard Views using Appliance Light / Night
 * palette tokens and shared helpers from [SettingPatterns.kt].
 */

// ---- Shared drawing helpers ----

private val DUSK_TOP = 0xFF33404E.toInt()
private val DUSK_BOTTOM = 0xFF1E232B.toInt()
internal val SAMPLE_ICON_COLORS =
    intArrayOf(
        0xFFE06D44.toInt(),
        0xFF3D998A.toInt(),
        0xFF5674A8.toInt(),
        0xFFD99B38.toInt(),
        0xFF8C63A8.toInt(),
    )

private fun parseColorOr(value: String, fallback: Int): Int =
    if (value == "system") fallback else runCatching { Color.parseColor(value) }.getOrDefault(fallback)

private fun drawDuskBg(canvas: Canvas, w: Float, h: Float, radius: Float, paint: Paint) {
    paint.style = Paint.Style.FILL
    paint.shader = LinearGradient(0f, 0f, w, h, DUSK_TOP, DUSK_BOTTOM, Shader.TileMode.CLAMP)
    canvas.drawRoundRect(0f, 0f, w, h, radius, radius, paint)
    paint.shader = null
}

private fun drawScaledShape(canvas: Canvas, shape: Path, cx: Float, cy: Float, size: Float, color: Int, paint: Paint) {
    paint.style = Paint.Style.FILL
    paint.color = color
    canvas.save()
    canvas.translate(cx - size / 2f, cy - size / 2f)
    canvas.scale(size / 100f, size / 100f)
    canvas.drawPath(shape, paint)
    canvas.restore()
}

private fun SettingsActivity.sheetBody(vararg children: View): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val gap = (12 * dp).roundToInt()
        children.forEachIndexed { idx, child ->
            addView(
                child,
                LinearLayout.LayoutParams(-1, -2).apply { if (idx > 0) topMargin = gap },
            )
        }
    }

private fun SettingsActivity.disabledNote(note: String): TextView =
    text(note, 12.5f, m3.onSurfaceVariant).apply {
        setPaddingRelative((16 * dp).roundToInt(), 0, (16 * dp).roundToInt(), (10 * dp).roundToInt())
    }

// ---- 1. Home: Grid & padding ----

fun SettingsActivity.homeGridPaddingRow(): View {
    val colsChoice = choiceOf("cols")!!
    val rowsChoice = choiceOf("rows")!!
    val subChoice = choiceOf("subgrid")!!
    val padChoice = choiceOf("pageMargin")!!

    val curCols = looks.cols
    val curRows = looks.rows
    val curSub = looks.on("subgrid")
    val (curPx, curPt, curPb) = paddingOf(looks[padChoice])

    val summary = buildString {
        // LTR isolate prevents BiDi reversal ("5 × 6" -> "6 × 5") in Arabic/Hebrew locales.
        append("\u2066")
        append(getString(R.string.review_grid, curCols, curRows))
        append("\u2069")
        if (curPx != 0 || curPt != 0 || curPb != 0) {
            val padText =
                if (curPt == curPb) getString(R.string.padding_value, curPx, curPt)
                else getString(R.string.padding_value_ends, curPx, curPt, curPb)
            append(" · ")
            append(getString(R.string.grid_padding_suffix, padText))
        }
        if (curSub) {
            append(" · ")
            append(getString(R.string.set_subgrid_info))
        }
    }

    val thumb =
        canvasDrawable(44f, 34f) { c, w, h ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val pad = 3 * dp
            val r = RectF(pad, pad, w - pad, h - pad)
            p.style = Paint.Style.FILL
            p.color = m3.raised
            c.drawRoundRect(r, 5 * dp, 5 * dp, p)

            val hasPad = curPx != 0 || curPt != 0 || curPb != 0
            val ix = if (hasPad) (curPx / 48f) * 5 * dp + 1.5f * dp else 2.5f * dp
            val it = if (hasPad) (curPt / 48f) * 4 * dp + 1.5f * dp else 2.5f * dp
            val ib = if (hasPad) (curPb / 48f) * 4 * dp + 1.5f * dp else 2.5f * dp
            val gl = r.left + ix
            val gt = r.top + it
            val gr = r.right - ix
            val gb = r.bottom - ib

            if (hasPad) {
                p.color = withAlpha(m3.signal, 0x26)
                c.drawRoundRect(r, 5 * dp, 5 * dp, p)
                p.color = m3.raised
                c.drawRoundRect(gl, gt, gr, gb, 2 * dp, 2 * dp, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.2f * dp
                p.color = m3.signal
                c.drawRoundRect(gl, gt, gr, gb, 2 * dp, 2 * dp, p)
                p.style = Paint.Style.FILL
            }

            val showCols = curCols.coerceAtMost(6)
            val showRows = curRows.coerceAtMost(5)
            val cw = (gr - gl) / showCols
            val ch = (gb - gt) / showRows
            val dot = (minOf(cw, ch) * 0.28f).coerceAtLeast(1.1f * dp)
            p.color = withAlpha(m3.onSurfaceVariant, 0xAA)
            for (col in 0 until showCols) {
                for (row in 0 until showRows) {
                    c.drawCircle(gl + cw * (col + 0.5f), gt + ch * (row + 0.5f), dot, p)
                }
            }
            if (curSub) {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 0.8f * dp
                p.color = withAlpha(m3.signal, 0x99)
                val midX = (gl + gr) / 2f
                val midY = (gt + gb) / 2f
                c.drawLine(midX, gt, midX, gb, p)
                c.drawLine(gl, midY, gr, midY, p)
            }
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp
            p.color = m3.outline
            c.drawRoundRect(r, 5 * dp, 5 * dp, p)
        }

    return thumbRow(getString(R.string.sheet_grid_padding), summary, thumb) {
        var cols = curCols
        var rows = curRows
        var subgrid = curSub
        var px = curPx
        var pt = curPt
        var pb = curPb
        var tab = 0

        val preview =
            GridPaddingPreview(
                    this,
                    cols,
                    rows,
                    subgrid,
                    looks.dockCols,
                    looks.dockOn,
                    looks.str("shape"),
                    looks.on("labels"),
                    looks.str("searchBar"),
                )
                .apply { setPadding(px, pt, pb, animate = false) }

        val previewHolder =
            FrameLayout(this).apply {
                addView(
                    preview,
                    FrameLayout.LayoutParams(preview.prefWidth(), preview.prefHeight(), Gravity.CENTER_HORIZONTAL),
                )
            }

        val tabsHolder = FrameLayout(this)
        val bodyHolder = FrameLayout(this)

        lateinit var rebuildTabs: () -> Unit
        rebuildTabs = {
            tabsHolder.removeAllViews()
            tabsHolder.addView(
                sheetTabs(
                    listOf(getString(R.string.sheet_tab_grid), getString(R.string.sheet_tab_padding)),
                    tab,
                ) { next ->
                    tab = next
                    rebuildTabs()
                },
                FrameLayout.LayoutParams(-1, -2),
            )
            bodyHolder.removeAllViews()
            val gridPanel =
                sheetPanel(
                    listOf(
                        sheetSlider(
                            getString(colsChoice.title),
                            cols.toString(),
                            colsChoice.values.size - 1,
                            colsChoice.values.indexOf(cols.toString()).coerceAtLeast(0),
                        ) { i, valView ->
                            cols = colsChoice.values[i].toInt()
                            valView.text = choiceName(colsChoice, i)
                            preview.setGrid(cols, rows, subgrid)
                        },
                        sheetSlider(
                            getString(rowsChoice.title),
                            rows.toString(),
                            rowsChoice.values.size - 1,
                            rowsChoice.values.indexOf(rows.toString()).coerceAtLeast(0),
                        ) { i, valView ->
                            rows = rowsChoice.values[i].toInt()
                            valView.text = choiceName(rowsChoice, i)
                            preview.setGrid(cols, rows, subgrid)
                        },
                        sheetToggle(
                            getString(subChoice.title),
                            getString(subChoice.info),
                            subgrid,
                        ) { checked ->
                            subgrid = checked
                            preview.setGrid(cols, rows, subgrid)
                        },
                    ),
                )
            val steps = PADDING_STEPS
            val paddingPanel =
                sheetPanel(
                    listOf(
                        sheetSlider(
                            getString(R.string.padding_sides),
                            "$px dp",
                            steps.size - 1,
                            steps.indexOf(px).coerceAtLeast(0),
                        ) { i, valView ->
                            px = steps[i]
                            valView.text = "$px dp"
                            preview.setPadding(px, pt, pb)
                        },
                        sheetSlider(
                            getString(R.string.padding_top),
                            "$pt dp",
                            steps.size - 1,
                            steps.indexOf(pt).coerceAtLeast(0),
                        ) { i, valView ->
                            pt = steps[i]
                            valView.text = "$pt dp"
                            preview.setPadding(px, pt, pb)
                        },
                        sheetSlider(
                            getString(R.string.padding_bottom),
                            "$pb dp",
                            steps.size - 1,
                            steps.indexOf(pb).coerceAtLeast(0),
                        ) { i, valView ->
                            pb = steps[i]
                            valView.text = "$pb dp"
                            preview.setPadding(px, pt, pb)
                        },
                    ),
                )
            bodyHolder.addView(sheetTabDeck(listOf(gridPanel, paddingPanel), tab), FrameLayout.LayoutParams(-1, -2))
        }
        rebuildTabs()

        compositeSheet(
            R.string.sheet_grid_padding,
            sheetBody(sheetPreviewStage(previewHolder, wallpaper = false), tabsHolder, bodyHolder),
            staged = true,
        ) {
            applyChoice(colsChoice, cols.toString())
            applyChoice(rowsChoice, rows.toString())
            applyChoice(subChoice, if (subgrid) "on" else "off")
            applyChoice(padChoice, "${px}x${pt}x$pb")
            changed()
        }
    }
}

/**
 * Interactive blueprint of the home grid & padding inset. Adapted from SettingsUi's PaddingPreview with live [cols],
 * [rows], and [subgrid] updates and AA-contrast callout text drawn in [m3.onSurface].
 */
private class GridPaddingPreview(
    private val a: SettingsActivity,
    private var cols: Int,
    private var rows: Int,
    private var subgrid: Boolean,
    private val dockCols: Int,
    private val dock: Boolean,
    shape: String,
    private val labels: Boolean,
    private val search: String,
) : View(a) {
    private val dp = a.resources.displayMetrics.density
    private val screenW = (a.resources.displayMetrics.widthPixels / dp).coerceAtLeast(320f)
    private val screenH = (a.resources.displayMetrics.heightPixels / dp).coerceAtLeast(320f)
    private val phoneH = a.scaledPreviewHeight(fraction = 0.21f, minDp = 100f, maxDp = 182f).toFloat()
    private val phoneW = (phoneH * minOf(screenW, screenH) / maxOf(screenW, screenH)).coerceIn(66 * dp, 108 * dp)
    private val side = 46 * dp
    private val above = 6 * dp
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dashPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.8f * dp
            pathEffect = DashPathEffect(floatArrayOf(2.5f * dp, 2.5f * dp), 0f)
        }
    private val type =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 11 * a.resources.displayMetrics.scaledDensity
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    private val r = RectF()
    private val icon = shapePath(shape, Rect(0, 0, 100, 100))
    private var x = 0f
    private var yt = 0f
    private var yb = 0f
    private var anim: ValueAnimator? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        anim = null
        super.onDetachedFromWindow()
    }

    fun prefWidth() = (phoneW + 2 * side).roundToInt()

    fun prefHeight() = (phoneH + above + 2 * dp).roundToInt()

    fun setGrid(newCols: Int, newRows: Int, newSubgrid: Boolean) {
        cols = newCols
        rows = newRows
        subgrid = newSubgrid
        invalidate()
    }

    fun setPadding(px: Int, pt: Int, pb: Int, animate: Boolean = true) {
        anim?.cancel()
        if (!animate) {
            x = px.toFloat()
            yt = pt.toFloat()
            yb = pb.toFloat()
            invalidate()
            return
        }
        val x0 = x
        val t0 = yt
        val b0 = yb
        anim =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 220
                interpolator = DecelerateInterpolator(1.5f)
                addUpdateListener {
                    val f = it.animatedValue as Float
                    x = x0 + (px - x0) * f
                    yt = t0 + (pt - t0) * f
                    yb = b0 + (pb - b0) * f
                    invalidate()
                }
                start()
            }
    }

    override fun onDraw(canvas: Canvas) {
        val m3 = a.m3
        // Scale against the portrait phone frame height so landscape screens don't collapse s by half.
        val s = phoneH / maxOf(screenW, screenH)
        val edge = 1.5f * dp
        val corner = 16 * dp
        val pl = side
        val pt = above
        val pr = pl + phoneW
        val pb = pt + phoneH
        paint.style = Paint.Style.FILL

        paint.shader = LinearGradient(0f, pt, 0f, pb, m3.raised, m3.surfaceHigh, Shader.TileMode.CLAMP)
        r.set(pl, pt, pr, pb)
        canvas.drawRoundRect(r, corner, corner, paint)
        paint.shader = null

        val sy = pt + 9 * dp
        paint.color = withAlpha(m3.onSurfaceVariant, 0x99)
        r.set(pl + 10 * dp, sy - dp, pl + 22 * dp, sy + dp)
        canvas.drawRoundRect(r, dp, dp, paint)
        canvas.drawCircle(pr - 12 * dp, sy, 1.5f * dp, paint)
        canvas.drawCircle(pr - 17 * dp, sy, 1.5f * dp, paint)
        paint.color = m3.onSurface
        canvas.drawCircle((pl + pr) / 2f, sy, 2.2f * dp, paint)

        val bar = 56 * s
        val dockSearch = dock && (search == "dockAbove" || search == "dockBelow")
        val bottomBar = search == "bottom"
        // Stay below the drawn status bar / camera punch-hole even on narrow covers and short landscape frames.
        val top = maxOf(pt + 28 * s, sy + 5 * dp) + (if (search == "top") bar else 0f)
        val dockBottom = pb - (if (bottomBar) 28 * s + bar else 0f)
        val dockTop =
            if (dock) dockBottom - 112 * s - (if (dockSearch) bar else 0f)
            else if (bottomBar) dockBottom else pb - 28 * s
        val bottom = dockTop
        val il = pl + x * s
        val ir = pr - x * s
        val it = top + yt * s
        val ib = bottom - yb * s

        if (x > 0.5f || yt > 0.5f || yb > 0.5f) {
            canvas.save()
            canvas.clipRect(pl, top, pr, bottom)
            canvas.clipOutRect(il, it, ir, ib)
            paint.color = withAlpha(m3.signal, 0x24)
            canvas.drawRect(pl, top, pr, bottom, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp
            paint.color = withAlpha(m3.signal, 0x8C)
            val step = 5 * dp
            var d = -(bottom - top)
            while (d < phoneW) {
                canvas.drawLine(pl + d, bottom, pl + d + (bottom - top), top, paint)
                d += step
            }
            canvas.restore()
            paint.color = m3.signal
            paint.strokeWidth = 1.2f * dp
            r.set(il, it, ir, ib)
            canvas.drawRoundRect(r, 4 * dp, 4 * dp, paint)
            paint.style = Paint.Style.FILL
        }

        if (cols > 0 && rows > 0 && ir > il && ib > it) {
            val cw = (ir - il) / cols
            val ch = (ib - it) / rows
            if (subgrid) {
                dashPaint.color = withAlpha(m3.signal, 0x66)
                for (i in 0 until cols) {
                    val mx = il + cw * (i + 0.5f)
                    canvas.drawLine(mx, it, mx, ib, dashPaint)
                }
                for (j in 0 until rows) {
                    val my = it + ch * (j + 0.5f)
                    canvas.drawLine(il, my, ir, my, dashPaint)
                }
            }
            val size = minOf(cw, ch * (if (labels) 0.72f else 1f)) * 0.62f
            for (i in 0 until cols) {
                for (j in 0 until rows) {
                    val cx = il + cw * (i + 0.5f)
                    val cy = it + ch * (j + 0.5f) - (if (labels) size * 0.18f else 0f)
                    drawScaledShape(
                        canvas,
                        icon,
                        cx,
                        cy,
                        size,
                        withAlpha(m3.onSurfaceVariant, if ((i + j) % 3 == 0) 0x73 else 0x52),
                        paint,
                    )
                    if (labels) {
                        paint.color = withAlpha(m3.onSurfaceVariant, 0x40)
                        r.set(cx - size * 0.38f, cy + size * 0.66f, cx + size * 0.38f, cy + size * 0.66f + 1.2f * dp)
                        canvas.drawRoundRect(r, dp, dp, paint)
                    }
                }
            }
        }

        if (dock) {
            val dw = (phoneW - 2 * edge) / dockCols
            val dc = minOf(dw, 64 * s) * 0.66f
            val dy = dockBottom - 64 * s - (if (search == "dockBelow") bar else 0f)
            for (i in 0 until dockCols) {
                drawScaledShape(
                    canvas,
                    icon,
                    pl + edge + dw * (i + 0.5f),
                    dy,
                    dc,
                    withAlpha(m3.onSurfaceVariant, 0xB3),
                    paint,
                )
            }
        }

        val sy2 =
            when (search) {
                "top" -> top - bar / 2f
                "bottom" -> pb - 28 * s - bar / 2f
                "dockAbove" -> if (dock) dockTop + bar / 2f else null
                "dockBelow" -> if (dock) dockBottom - 28 * s - bar / 2f else null
                else -> null
            }
        if (sy2 != null) {
            paint.color = withAlpha(m3.onSurfaceVariant, 0x52)
            r.set(pl + 16 * s, sy2 - 18 * s, pr - 16 * s, sy2 + 18 * s)
            canvas.drawRoundRect(r, 18 * s, 18 * s, paint)
        }

        paint.color = withAlpha(m3.onSurface, 0x66)
        r.set((pl + pr) / 2f - 14 * dp, pb - 6 * dp, (pl + pr) / 2f + 14 * dp, pb - 4.5f * dp)
        canvas.drawRoundRect(r, dp, dp, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = edge
        paint.color = m3.outline
        r.set(pl + edge / 2f, pt + edge / 2f, pr - edge / 2f, pb - edge / 2f)
        canvas.drawRoundRect(r, corner, corner, paint)

        fun callout(value: Float, left: Boolean, ly: Float) {
            val shown = (value / 8f).coerceIn(0f, 1f)
            if (shown == 0f) return
            val label = "${round(value).toInt()} dp"
            type.color = withAlpha(m3.onSurface, (shown * 255).toInt())
            type.textAlign = if (left) Paint.Align.RIGHT else Paint.Align.LEFT
            val tx = if (left) pl - 10 * dp else pr + 10 * dp
            canvas.drawText(label, tx, ly - (type.ascent() + type.descent()) / 2f, type)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp
            paint.color = withAlpha(m3.signal, (shown * 255).toInt())
            val from = if (left) pl - 7 * dp else pr + 7 * dp
            val to = if (left) pl + value * s / 2f else pr - 6 * dp
            canvas.drawLine(from, ly, to, ly, paint)
            paint.style = Paint.Style.FILL
            canvas.drawCircle(to, ly, 1.6f * dp, paint)
        }
        callout(x, true, (top + bottom) / 2f)
        callout(yt, false, top + yt * s / 2f)
        callout(yb, false, bottom - yb * s / 2f)
    }
}

// ---- 2. Home: Icons & labels ----

/**
 * The size (dp) an icon of [style] shows at in a [w]x[h] px cell, 0 while the cell isn't known: a throwaway [IconView]
 * measured as the grid measures it, so the hint under a size slider says what home will draw (#227).
 */
internal fun SettingsActivity.shownIconDp(style: IconStyle, w: Int, h: Int): Int {
    if (w <= 0 || h <= 0) return 0
    val v = IconView(this, "A", ColorDrawable(), style, home.badgeStyle(), "")
    v.measure(
        View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
    )
    return (v.image.layoutParams.width / dp).roundToInt()
}

/** The line under an icon-size slider, filled by [showFit]. */
internal fun SettingsActivity.sizeHint(): TextView =
    text("", 13f, m3.onSurfaceVariant).apply {
        val p = (16 * dp).roundToInt()
        setPaddingRelative(p, 0, p, (10 * dp).roundToInt())
    }

/** Shows [text] only while the grid holds icons at [shown] dp (0: not known), below the [picked] size. */
internal fun TextView.showFit(shown: Int, picked: Int, text: () -> String) {
    val fits = shown in 1 until picked
    visibility = if (fits) View.VISIBLE else View.GONE
    if (fits) this.text = text()
}

fun SettingsActivity.homeIconsLabelsRow(): View {
    val iconSizeChoice = choiceOf("iconSize")!!
    val exactIconSizeChoice = choiceOf("exactIconSize")!!
    val labelsChoice = choiceOf("labels")!!
    val labelSizeChoice = choiceOf("labelSize")!!
    val labelColorChoice = choiceOf("labelColor")!!
    val labelFontChoice = choiceOf("labelFont")!!
    val labelLinesChoice = choiceOf("labelLines")!!
    val labelShadowChoice = choiceOf("labelShadow")!!

    val curIconSize = looks.int("iconSize")
    val curExactIconSize = looks.on("exactIconSize")
    val curLabels = looks.on("labels")
    val curLabelSize = looks.int("labelSize")
    val curLabelColor = looks[labelColorChoice]
    val curLabelFont = looks[labelFontChoice]
    val curLabelLines = looks.int("labelLines")
    val curLabelShadow = looks.on("labelShadow")
    val shape = shapePath(looks.str("shape"), Rect(0, 0, 100, 100))

    val summary =
        if (!curLabels) {
            "\u2066$curIconSize dp\u2069 · ${getString(R.string.set_labels)} ${getString(R.string.off).lowercase(Locale.getDefault())}"
        } else {
            buildString {
                append("\u2066$curIconSize dp\u2069 · \u2066$curLabelSize sp\u2069")
                if (curLabelLines == 2) {
                    append(" · ")
                    append(getString(R.string.labelLines_2))
                }
            }
        }

    val thumb =
        canvasDrawable(44f, 34f) { c, w, h ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            drawDuskBg(c, w, h, 7 * dp, p)
            val frac = ((curIconSize - 32f) / 64f).coerceIn(0f, 1f)
            val iconPx = (11f + frac * 6f) * dp
            val cy = if (curLabels) h * 0.40f else h * 0.50f
            drawScaledShape(c, shape, w / 2f, cy, iconPx, SAMPLE_ICON_COLORS[0], p)
            if (curLabels) {
                val ink = parseColorOr(curLabelColor, Color.WHITE)
                p.color = ink
                val barW = 16 * dp
                val barH = 2.2f * dp
                val y1 = cy + iconPx / 2f + 3.2f * dp
                c.drawRoundRect(w / 2f - barW / 2f, y1, w / 2f + barW / 2f, y1 + barH, dp, dp, p)
                if (curLabelLines == 2) {
                    val y2 = y1 + barH + 1.5f * dp
                    c.drawRoundRect(w / 2f - barW * 0.34f, y2, w / 2f + barW * 0.34f, y2 + barH, dp, dp, p)
                }
            }
        }

    return thumbRow(getString(R.string.sheet_icons_labels), summary, thumb) {
        var iconSize = curIconSize
        var exactIconSize = curExactIconSize
        var labelsOn = curLabels
        var labelSize = curLabelSize
        var labelColor = curLabelColor
        var labelFont = curLabelFont
        var labelLines = curLabelLines
        var labelShadow = curLabelShadow
        var tab = 0
        var fontScrollX = 0

        val sampleNames =
            listOf(
                getString(R.string.sample_app_camera),
                getString(R.string.badge_sample_calendar),
                getString(R.string.sample_app_recorder),
            )
        // Home's cells as they'll be: the page's size now, split by the grid set (home rebuilds when settings closes).
        val page = home.pages.firstOrNull()
        val sizeHint = sizeHint()
        val previewRow =
            LinearLayout(this).apply {
                gravity = Gravity.CENTER
                minimumHeight = (108 * dp).roundToInt()
                setPadding((4 * dp).roundToInt(), (10 * dp).roundToInt(), (4 * dp).roundToInt(), (10 * dp).roundToInt())
            }

        fun renderPreview() {
            previewRow.removeAllViews()
            val style =
                IconStyle(
                    (iconSize * dp).toInt(),
                    labelsOn,
                    labelSize.toFloat(),
                    0,
                    false,
                    false,
                    font = labelFont,
                    lines = labelLines,
                    exactSize = exactIconSize,
                )
            val shown = page?.let { shownIconDp(style, it.width / looks.cols, it.height / looks.rows) } ?: 0
            // Exact size: the icon shows at the configured dp, so there is no "capped" hint to show.
            if (!exactIconSize) {
                sizeHint.showFit(shown, iconSize) { getString(R.string.icon_size_fits, shown, looks.cols, looks.rows) }
            } else {
                sizeHint.visibility = View.GONE
            }
            // The icons as large as home shows them.
            val previewDp = if (shown > 0) minOf(shown, iconSize) else iconSize
            val iconPx = (previewDp * 0.85f * dp).roundToInt()
            val tf = if (labelFont == "system") Typeface.DEFAULT else Typeface.create(labelFont, Typeface.NORMAL)
            val ink = parseColorOr(labelColor, Color.WHITE)
            sampleNames.forEachIndexed { idx, name ->
                val col =
                    LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        addView(
                            View(context).apply {
                                background =
                                    canvasDrawable(previewDp * 0.85f, previewDp * 0.85f) { c, w, h ->
                                        val p = Paint(Paint.ANTI_ALIAS_FLAG)
                                        drawScaledShape(
                                            c,
                                            shape,
                                            w / 2f,
                                            h / 2f,
                                            minOf(w, h),
                                            SAMPLE_ICON_COLORS[idx],
                                            p,
                                        )
                                    }
                            },
                            LinearLayout.LayoutParams(iconPx, iconPx),
                        )
                        if (labelsOn) {
                            addView(
                                TextView(context).apply {
                                    text = name
                                    textSize = labelSize.toFloat()
                                    setTextColor(ink)
                                    typeface = tf
                                    gravity = Gravity.CENTER_HORIZONTAL
                                    maxLines = labelLines
                                    ellipsize = TextUtils.TruncateAt.END
                                    if (labelShadow) {
                                        setShadowLayer(2.5f * dp, 0f, dp, 0xB3000000.toInt())
                                    }
                                    setPadding((4 * dp).roundToInt(), (5 * dp).roundToInt(), (4 * dp).roundToInt(), 0)
                                },
                                LinearLayout.LayoutParams(-1, -2),
                            )
                        }
                    }
                previewRow.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
        renderPreview()

        val tabsHolder = FrameLayout(this)
        val bodyHolder = FrameLayout(this)

        lateinit var rebuildTabs: () -> Unit
        rebuildTabs = {
            tabsHolder.removeAllViews()
            tabsHolder.addView(
                sheetTabs(
                    listOf(getString(R.string.sheet_tab_size), getString(R.string.sheet_tab_font_color)),
                    tab,
                ) { next ->
                    tab = next
                    rebuildTabs()
                },
                FrameLayout.LayoutParams(-1, -2),
            )
            bodyHolder.removeAllViews()
            val sizePanel =
                sheetPanel(
                    listOf(
                        sheetSlider(
                            getString(iconSizeChoice.title),
                            "\u2066$iconSize dp\u2069",
                            iconSizeChoice.values.size - 1,
                            iconSizeChoice.values.indexOf(iconSize.toString()).coerceAtLeast(0),
                            note = sizeHint,
                        ) { i, valView ->
                            iconSize = iconSizeChoice.values[i].toInt()
                            valView.text = "\u2066${choiceName(iconSizeChoice, i)}\u2069"
                            renderPreview()
                        },
                        sheetToggle(
                            getString(exactIconSizeChoice.title),
                            getString(exactIconSizeChoice.info),
                            checked = exactIconSize,
                        ) { checked ->
                            exactIconSize = checked
                            renderPreview()
                        },
                        sheetToggle(
                            getString(labelsChoice.title),
                            checked = labelsOn,
                        ) { checked ->
                            labelsOn = checked
                            renderPreview()
                            rebuildTabs()
                        },
                        sheetSlider(
                            getString(labelSizeChoice.title),
                            if (labelsOn) "\u2066$labelSize sp\u2069" else getString(R.string.off),
                            labelSizeChoice.values.size - 1,
                            labelSizeChoice.values.indexOf(labelSize.toString()).coerceAtLeast(0),
                            enabled = labelsOn,
                        ) { i, valView ->
                            labelSize = labelSizeChoice.values[i].toInt()
                            valView.text = "\u2066${choiceName(labelSizeChoice, i)}\u2069"
                            renderPreview()
                        },
                        sheetToggle(
                            getString(R.string.set_two_line_labels),
                            if (labelsOn) getString(R.string.set_two_line_labels_info)
                            else getString(R.string.labels_off_unused),
                            checked = labelLines == 2,
                            enabled = labelsOn,
                        ) { twoLines ->
                            labelLines = if (twoLines) 2 else 1
                            renderPreview()
                        },
                    ),
                )
            val fontOptions = labelFontChoice.values.indices.map { choiceName(labelFontChoice, it) }
            val fontIdx = labelFontChoice.values.indexOf(labelFont).coerceAtLeast(0)
            val fontPanel =
                sheetPanel(
                    listOf(
                        horizontalChipsRow(
                            getString(labelFontChoice.title),
                            fontOptions,
                            fontIdx,
                            enabled = labelsOn,
                            initialScrollX = fontScrollX,
                            onScrollChanged = { fontScrollX = it },
                        ) { i ->
                            labelFont = labelFontChoice.values[i]
                            renderPreview()
                            rebuildTabs()
                        },
                        colorLinkRow(
                            labelColorChoice,
                            labelColor,
                            enabled = labelsOn,
                            disabledSummary = getString(R.string.labels_off_unused),
                        ) { picked ->
                            labelColor = picked
                            renderPreview()
                            rebuildTabs()
                        },
                        sheetToggle(
                            getString(labelShadowChoice.title),
                            if (!labelsOn) getString(R.string.labels_off_unused) else null,
                            checked = labelShadow,
                            enabled = labelsOn,
                        ) { checked ->
                            labelShadow = checked
                            renderPreview()
                        },
                    ),
                )
            bodyHolder.addView(sheetTabDeck(listOf(sizePanel, fontPanel), tab), FrameLayout.LayoutParams(-1, -2))
        }
        rebuildTabs()

        compositeSheet(
            R.string.sheet_icons_labels,
            sheetBody(sheetPreviewStage(previewRow, wallpaper = true), tabsHolder, bodyHolder),
            staged = true,
        ) {
            applyChoice(iconSizeChoice, iconSize.toString())
            applyChoice(exactIconSizeChoice, if (exactIconSize) "on" else "off")
            applyChoice(labelsChoice, if (labelsOn) "on" else "off")
            applyChoice(labelSizeChoice, labelSize.toString())
            applyChoice(labelColorChoice, labelColor)
            applyChoice(labelFontChoice, labelFont)
            applyChoice(labelLinesChoice, labelLines.toString())
            applyChoice(labelShadowChoice, if (labelShadow) "on" else "off")
            changed()
        }
    }
}

// ---- 3. Home: Search bar ----

fun SettingsActivity.homeSearchBarRow(): View {
    val barChoice = choiceOf("searchBar")!!
    val styleChoice = choiceOf("searchStyle")!!
    val iconsChoice = choiceOf("searchIcons")!!
    val colorChoice = choiceOf("searchColor")!!

    val curBar = looks[barChoice]
    val curStyle = looks[styleChoice]
    val curColor = looks[colorChoice]
    val searchWidgetId = store.data.getInt(SEARCH_WIDGET_ID, -1)
    val hasWidget = searchWidgetId > 0
    val widgetLabel =
        if (hasWidget) {
            home.awm
                .getAppWidgetInfo(searchWidgetId)
                ?.let { runCatching { it.loadLabel(packageManager) }.getOrNull() }
                ?.takeIf { it.isNotBlank() } ?: getString(R.string.now_card_widget)
        } else ""

    val summary =
        if (curBar == "off") getString(R.string.searchBar_off)
        else if (hasWidget) "${valueName(barChoice)} · $widgetLabel"
        else "${valueName(barChoice)} · ${valueName(styleChoice)}"

    fun searchBarCorner(style: String, height: Float): Float =
        when (style) {
            "rect" -> 0f
            "rounded" -> height * 0.28f
            else -> height / 2f
        }

    val thumb =
        canvasDrawable(44f, 34f) { c, w, h ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            drawDuskBg(c, w, h, 7 * dp, p)
            val fill = if (hasWidget) m3.raised else parseColorOr(curColor, m3.surface)
            val dockY = if (curBar == "dockBelow" || curBar == "bottom") h - 13 * dp else h - 7 * dp
            // Mini grid dots
            p.color = withAlpha(Color.WHITE, 0x55)
            for (i in 0 until 4) {
                c.drawCircle(9 * dp + i * 8.5f * dp, 13 * dp, 2 * dp, p)
            }
            // Dock dots
            p.color = withAlpha(Color.WHITE, 0xAA)
            for (i in 0 until 4) {
                c.drawCircle(9 * dp + i * 8.5f * dp, dockY, 2.1f * dp, p)
            }
            // Search bar pill (or replacement widget card)
            if (curBar != "off") {
                val bh = 5.5f * dp
                val by =
                    when (curBar) {
                        "top" -> 4 * dp
                        "dockAbove" -> dockY - 7.5f * dp
                        else -> h - 7.5f * dp
                    }
                val r = if (hasWidget) 2.2f * dp else searchBarCorner(curStyle, bh)
                p.color = fill
                c.drawRoundRect(5 * dp, by, w - 5 * dp, by + bh, r, r, p)
                if (hasWidget) {
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = 0.8f * dp
                    p.color = m3.signal
                    c.drawRoundRect(5 * dp, by, w - 5 * dp, by + bh, r, r, p)
                }
            }
        }

    return thumbRow(getString(R.string.sheet_home_search_bar), summary, thumb) {
        var placement = curBar
        var style = curStyle
        var colorVal = curColor
        var (logo, buttons) = searchIconsOf(looks[iconsChoice])
        var restoredWidget = false
        fun customWidget() = hasWidget && !restoredWidget
        val shape = shapePath(looks.str("shape"), Rect(0, 0, 100, 100))

        val preview =
            object : View(this) {
                private val p = Paint(Paint.ANTI_ALIAS_FLAG)
                private val txt =
                    android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        textSize = 11.5f * resources.displayMetrics.scaledDensity
                        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                    }
                private val rect = RectF()

                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (168 * dp).roundToInt())
                }

                override fun onDraw(canvas: Canvas) {
                    val w = width.toFloat()
                    val h = height.toFloat()
                    val padX = 12 * dp
                    val barH = 30 * dp

                    // Mini home grid (2 rows x 4 icons)
                    val topOffset = if (placement == "top") barH + 12 * dp else 10 * dp
                    val dockH = 26 * dp
                    val dockY =
                        if (placement == "dockBelow" || placement == "bottom") h - barH - dockH / 2f - 10 * dp
                        else h - dockH / 2f - 6 * dp
                    val indicatorY =
                        when (placement) {
                            "dockAbove" -> dockY - dockH / 2f - barH - 12 * dp
                            else -> dockY - dockH / 2f - 8 * dp
                        }
                    val gridBottom = indicatorY - 6 * dp
                    val row1Y = topOffset + (gridBottom - topOffset) * 0.28f
                    val row2Y = topOffset + (gridBottom - topOffset) * 0.78f
                    val iconSize = 17 * dp
                    val colW = (w - padX * 2) / 4f
                    for (r in 0 until 2) {
                        val cy = if (r == 0) row1Y else row2Y
                        for (col in 0 until 4) {
                            val cx = padX + colW * (col + 0.5f)
                            drawScaledShape(
                                canvas,
                                shape,
                                cx,
                                cy,
                                iconSize,
                                withAlpha(SAMPLE_ICON_COLORS[(col + r * 2) % SAMPLE_ICON_COLORS.size], 0xCC),
                                p,
                            )
                        }
                    }

                    // Subtle 3-dot page indicator separating home pages from the dock
                    val dotStep = 8 * dp
                    for (i in 0 until 3) {
                        p.style = Paint.Style.FILL
                        p.color = if (i == 1) withAlpha(Color.WHITE, 0xCC) else withAlpha(Color.WHITE, 0x4D)
                        canvas.drawCircle(w / 2f + (i - 1) * dotStep, indicatorY, 1.8f * dp, p)
                    }

                    // Dock row (5 icons)
                    val dockColW = (w - padX * 2) / 5f
                    p.style = Paint.Style.FILL
                    p.color = withAlpha(Color.WHITE, 0x1E)
                    rect.set(padX, dockY - 14 * dp, w - padX, dockY + 14 * dp)
                    canvas.drawRoundRect(rect, 14 * dp, 14 * dp, p)
                    for (i in 0 until 5) {
                        val cx = padX + dockColW * (i + 0.5f)
                        drawScaledShape(canvas, shape, cx, dockY, 17 * dp, SAMPLE_ICON_COLORS[i], p)
                    }

                    // Search bar (or replacement search widget)
                    if (placement != "off") {
                        val by =
                            when (placement) {
                                "top" -> 4 * dp
                                "dockAbove" -> dockY - dockH / 2f - barH - 4 * dp
                                else -> h - barH - 4 * dp
                            }
                        if (customWidget()) {
                            val rad = 10 * dp
                            rect.set(padX, by, w - padX, by + barH)
                            p.style = Paint.Style.FILL
                            p.color = m3.raised
                            canvas.drawRoundRect(rect, rad, rad, p)
                            p.style = Paint.Style.STROKE
                            p.strokeWidth = 1.2f * dp
                            p.color = m3.signal
                            canvas.drawRoundRect(rect, rad, rad, p)
                            val cy = by + barH / 2f
                            txt.color = m3.onSurface
                            val clipped =
                                TextUtils.ellipsize(
                                        widgetLabel,
                                        txt,
                                        (w - padX * 2 - 24 * dp).coerceAtLeast(24 * dp),
                                        TextUtils.TruncateAt.END,
                                    )
                                    .toString()
                            val tx = (w - txt.measureText(clipped)) / 2f
                            canvas.drawText(clipped, tx, cy - (txt.ascent() + txt.descent()) / 2f, txt)
                            p.style = Paint.Style.STROKE
                        } else {
                            val fill = parseColorOr(colorVal, m3.surface)
                            val ink = if (colorVal == "system") m3.onSurface else onColor(fill)
                            val ink2 = if (colorVal == "system") m3.onSurfaceVariant else withAlpha(ink, 0xB3)
                            val rad = searchBarCorner(style, barH)
                            rect.set(padX, by, w - padX, by + barH)
                            p.style = Paint.Style.FILL
                            p.color = fill
                            canvas.drawRoundRect(rect, rad, rad, p)
                            p.style = Paint.Style.STROKE
                            p.strokeWidth = dp
                            p.color = withAlpha(ink, 0x24)
                            canvas.drawRoundRect(rect, rad, rad, p)

                            // The logo: a loupe, Vulcan's sun over its horizon, or nothing (mirrored in RTL).
                            val rtlPreview = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
                            val cy = by + barH / 2f
                            val lx = if (rtlPreview) w - padX - 14 * dp else padX + 14 * dp
                            p.color = ink
                            p.strokeWidth = 1.6f * dp
                            when (logo) {
                                "search" -> {
                                    canvas.drawCircle(lx, cy - 1 * dp, 4.5f * dp, p)
                                    canvas.drawLine(lx + 3.2f * dp, cy + 2.2f * dp, lx + 6.5f * dp, cy + 5.5f * dp, p)
                                }
                                "vulcan" -> {
                                    p.style = Paint.Style.FILL
                                    p.color = SIGNAL
                                    canvas.drawArc(
                                        lx - 5 * dp,
                                        cy - 5 * dp,
                                        lx + 5 * dp,
                                        cy + 5 * dp,
                                        180f,
                                        180f,
                                        true,
                                        p,
                                    )
                                    p.style = Paint.Style.STROKE
                                    p.color = ink
                                    p.strokeCap = Paint.Cap.ROUND
                                    canvas.drawLine(lx - 4.6f * dp, cy + 2.6f * dp, lx + 4.6f * dp, cy + 2.6f * dp, p)
                                    p.strokeCap = Paint.Cap.BUTT
                                }
                            }

                            // Search hint text
                            txt.color = ink2
                            val searchLabel = getString(R.string.search)
                            val textX =
                                if (rtlPreview)
                                    w - padX - (if (logo == "none") 12 else 28) * dp - txt.measureText(searchLabel)
                                else padX + (if (logo == "none") 12 else 28) * dp
                            canvas.drawText(searchLabel, textX, cy - (txt.ascent() + txt.descent()) / 2f, txt)

                            // The buttons at the trailing edge, in their order.
                            buttons.forEachIndexed { i, b ->
                                p.style = Paint.Style.FILL
                                p.color = withAlpha(ink, 0x1A)
                                val mx =
                                    if (rtlPreview) padX + 14 * dp + (buttons.size - 1 - i) * 21 * dp
                                    else w - padX - 14 * dp - (buttons.size - 1 - i) * 21 * dp
                                canvas.drawCircle(mx, cy, 9 * dp, p)
                                val g = (5.5f * dp).toInt()
                                symbol(ACTION_SYMBOLS[b] ?: "bolt", ink, 11f).apply {
                                    setBounds(mx.toInt() - g, cy.toInt() - g, mx.toInt() + g, cy.toInt() + g)
                                    draw(canvas)
                                }
                            }
                            p.style = Paint.Style.STROKE
                        }
                    }
                }
            }

        val controlsHolder = FrameLayout(this)
        val placementOptions = barChoice.values.indices.map { choiceName(barChoice, it) }
        val styleOptions = styleChoice.values.indices.map { choiceName(styleChoice, it) }

        // Two tabs, so the sheet fits one screen: where the bar sits and its shape, then what's inside it.
        var tab = 0
        lateinit var rebuildControls: () -> Unit
        rebuildControls = {
            val active = placement != "off"
            val widgetActive = customWidget()
            val pillActive = active && !widgetActive
            val disabledReason = if (!active) getString(R.string.search_bar_off_unused) else widgetLabel
            val styleRow =
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        segmentedRow(
                            getString(styleChoice.title),
                            styleOptions,
                            styleChoice.values.indexOf(style).coerceAtLeast(0),
                            enabled = pillActive,
                        ) { i ->
                            style = styleChoice.values[i]
                            preview.invalidate()
                            rebuildControls()
                        },
                    )
                    if (!pillActive) addView(disabledNote(disabledReason))
                }

            val placeRows = {
                listOf(
                    wrappingChipsRow(
                        getString(barChoice.title),
                        placementOptions,
                        barChoice.values.indexOf(placement).coerceAtLeast(0),
                    ) { i ->
                        placement = barChoice.values[i]
                        preview.invalidate()
                        rebuildControls()
                    },
                    styleRow,
                )
            }
            val insideRows = {
                listOf(
                    wrappingChipsRow(
                        getString(R.string.search_logo),
                        SEARCH_LOGOS.map {
                            getString(
                                when (it) {
                                    "search" -> R.string.search_logo_search
                                    "vulcan" -> R.string.search_logo_vulcan
                                    else -> R.string.none
                                },
                            )
                        },
                        SEARCH_LOGOS.indexOf(logo),
                        enabled = pillActive,
                    ) { i ->
                        logo = SEARCH_LOGOS[i]
                        preview.invalidate()
                        rebuildControls()
                    },
                    // Up to two, in the order tapped: a third tap lets go of the first.
                    wrappingChipsRow(
                        getString(R.string.search_buttons),
                        SEARCH_BUTTONS.map { actionName(it) },
                        -1,
                        enabled = pillActive,
                        footer = text(getString(R.string.search_buttons_info), 13f, m3.onSurfaceVariant),
                        picked = buttons.map(SEARCH_BUTTONS::indexOf).toSet(),
                    ) { i ->
                        val b = SEARCH_BUTTONS[i]
                        buttons = if (b in buttons) buttons - b else (buttons + b).takeLast(2)
                        preview.invalidate()
                        rebuildControls()
                    },
                    colorLinkRow(
                        colorChoice,
                        colorVal,
                        enabled = pillActive,
                        disabledSummary = disabledReason,
                    ) { picked ->
                        colorVal = picked
                        preview.invalidate()
                        rebuildControls()
                    },
                )
            }
            val placeHolder = FrameLayout(this)
            val insideHolder = FrameLayout(this)
            val deck = sheetTabDeck(listOf(placeHolder, insideHolder), tab)
            val tabsHolder = FrameLayout(this)

            fun showActiveTab() {
                for (i in 0 until deck.childCount) {
                    val shown = i == tab
                    deck.getChildAt(i).apply {
                        visibility = if (shown) View.VISIBLE else View.INVISIBLE
                        importantForAccessibility =
                            if (shown) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    }
                }
            }

            fun rebuildTabs() {
                tabsHolder.removeAllViews()
                tabsHolder.addView(
                    sheetTabs(
                        listOf(getString(R.string.search_tab_place), getString(R.string.search_tab_inside)),
                        tab,
                    ) { next ->
                        tab = next
                        showActiveTab()
                        rebuildTabs()
                    },
                    FrameLayout.LayoutParams(-1, -2),
                )
            }

            controlsHolder.removeAllViews()
            controlsHolder.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    if (widgetActive) {
                        val restoreRow =
                            listItem(
                                symbol("refresh", m3.onSurface),
                                getString(R.string.search_bar_restore),
                                widgetLabel,
                            ) {
                                restoredWidget = true
                                preview.invalidate()
                                rebuildControls()
                            }
                        addView(
                            sheetPanel(listOf(restoreRow)),
                            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (10 * dp).roundToInt() },
                        )
                    }
                    addView(tabsHolder, LinearLayout.LayoutParams(-1, -2))
                    addView(
                        deck,
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() },
                    )
                },
                FrameLayout.LayoutParams(-1, -2),
            )
            placeHolder.addView(sheetPanel(placeRows()), FrameLayout.LayoutParams(-1, -2))
            insideHolder.addView(sheetPanel(insideRows()), FrameLayout.LayoutParams(-1, -2))
            rebuildTabs()
        }
        rebuildControls()

        compositeSheet(
            R.string.sheet_home_search_bar,
            sheetBody(sheetPreviewStage(preview, wallpaper = true), controlsHolder),
            staged = true,
        ) {
            applyChoice(barChoice, placement)
            applyChoice(styleChoice, style)
            applyChoice(iconsChoice, searchIconsValue(logo, buttons))
            applyChoice(colorChoice, colorVal)
            if (hasWidget && (restoredWidget || placement == "off")) {
                store.edit { data.remove(SEARCH_WIDGET_ID) }
                MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.widgetFlow?.dropWidget(searchWidgetId)
            }
            changed()
        }
    }
}

// ---- 4. Home: Pages stepper ----

fun SettingsActivity.homePagesRow(): View {
    val pages = home.pageLayout.pages
    val min = PAGES_CHOICE.values.first().toInt()
    val max = PAGES_CHOICE.values.last().toInt()
    return stepperRow(
        getString(PAGES_CHOICE.title),
        null,
        value = pages.coerceIn(min, max),
        min = min,
        max = max,
    ) { v ->
        applyChoice(PAGES_CHOICE, v.toString())
        refresh()
    }
}

// ---- 5. Home: Default page stepper ----

fun SettingsActivity.homeDefaultPageRow(): View {
    val pages = home.pageLayout.pages
    val enabled = pages > 1
    val current1Based = (home.pageLayout.defaultPage + 1).coerceIn(1, pages.coerceAtLeast(1))
    val summary =
        if (enabled) getString(R.string.pages_default_summary, current1Based, pages)
        else getString(R.string.default_page_one)
    return stepperRow(
        getString(DEFAULT_PAGE_CHOICE.title),
        summary,
        value = current1Based,
        min = 1,
        max = pages.coerceAtLeast(1),
        enabled = enabled,
    ) { v ->
        applyChoice(DEFAULT_PAGE_CHOICE, (v - 1).toString())
        refresh()
    }
}

// ---- 6. Home: Page indicator ----

private fun drawIndicatorStrip(
    canvas: Canvas,
    width: Float,
    cy: Float,
    style: String,
    position: Float,
    count: Int,
    color: Int,
    signal: Int,
    unit: Float,
    paint: Paint,
    rect: RectF,
    align: String,
) {
    val cx = width / 2f
    paint.style = Paint.Style.FILL
    when (style) {
        "none" -> {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.2f * unit
            paint.color = withAlpha(color, 0x45)
            val hw = 14 * unit
            canvas.drawLine(cx - hw, cy, cx + hw, cy, paint)
            paint.style = Paint.Style.FILL
        }
        "line" -> {
            val seg = 14 * unit
            val left = indicatorRowStart(width, seg * count, align, unit)
            paint.color = withAlpha(color, 0x55)
            rect.set(left, cy - unit, left + seg * count, cy + unit)
            canvas.drawRoundRect(rect, unit, unit, paint)
            paint.color = color
            rect.set(left + seg * position, cy - 1.5f * unit, left + seg * (position + 1f), cy + 1.5f * unit)
            canvas.drawRoundRect(rect, unit, unit, paint)
        }
        "plain",
        "signal" -> {
            val r = 2.6f * unit
            val step = 11 * unit
            val left = indicatorRowStart(width, step * (count - 1) + 2 * r, align, unit) + r
            for (i in 0 until count) {
                val near = (1f - abs(position - i)).coerceIn(0f, 1f)
                paint.color = blend(withAlpha(color, 0x80), if (style == "plain") color else signal, near)
                canvas.drawCircle(left + step * i, cy, r, paint)
            }
        }
        else -> { // "dots"
            val dot = 5f * unit
            val stretch = 10f * unit
            val gap = 5f * unit
            val widths = FloatArray(count) { i -> dot + stretch * (1f - abs(position - i)).coerceIn(0f, 1f) }
            // Placed by its widest state, as home draws it, so the row holds still while the pill grows.
            var x = indicatorRowStart(width, dot * count + stretch + gap * (count - 1), align, unit)
            for (i in 0 until count) {
                val near = (widths[i] - dot) / stretch
                paint.color = withAlpha(color, (110 + 145 * near).toInt())
                rect.set(x, cy - dot / 2f, x + widths[i], cy + dot / 2f)
                canvas.drawRoundRect(rect, dot / 2f, dot / 2f, paint)
                x += widths[i] + gap
            }
        }
    }
}

fun SettingsActivity.homeIndicatorRow(): View {
    val c = choiceOf("indicator")!!
    val colorChoice = choiceOf("indicatorColor")!!
    val alignChoice = choiceOf("indicatorAlign")!!
    val autoHideChoice = choiceOf("indicatorAutoHide")!!
    val curStyle = looks[c]
    val curAlign = looks[alignChoice]
    val brightInk = 0xFFF2F4F7.toInt()
    // Set, the indicator's own colour draws all of it, the current page brighter; else it's ink with the accent.
    fun ownColor() = looks[colorChoice].takeIf { it != "system" }?.let { looks.color(colorChoice.key) }

    fun indicatorGraphic(style: String, wDp: Float, hDp: Float, align: String = "center"): Drawable =
        canvasDrawable(wDp, hDp) { canvas, w, h ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val rect = RectF()
            drawDuskBg(canvas, w, h, 7 * dp, p)
            val own = ownColor()
            drawIndicatorStrip(
                canvas,
                w,
                h / 2f,
                style,
                1f,
                3,
                own ?: brightInk,
                own ?: m3.signal,
                dp * 0.85f,
                p,
                rect,
                align,
            )
        }

    fun indicatorInfo(key: String): String =
        getString(
            when (key) {
                "plain" -> R.string.indicator_plain_info
                "signal" -> R.string.indicator_signal_info
                "dots" -> R.string.indicator_dots_info
                "line" -> R.string.indicator_line_info
                else -> R.string.indicator_none_info
            },
        )

    return thumbRow(getString(c.title), valueName(c), indicatorGraphic(curStyle, 44f, 34f, curAlign)) {
        var selectedStyle = curStyle
        var align = curAlign
        var activePage = 0
        // The real number of home pages, but at least two so there is something to step across.
        val pageCount = home.pageLayout.pages.coerceIn(2, 9)
        val shape = shapePath(looks.str("shape"), Rect(0, 0, 100, 100))

        val caption =
            text(
                    "\u2068${getString(R.string.indicator_tap_preview, activePage + 1, pageCount)}\u2069",
                    12.5f,
                    withAlpha(Color.WHITE, 0xCC),
                )
                .apply {
                    gravity = Gravity.CENTER
                    setPadding(0, (6 * dp).roundToInt(), 0, 0)
                }

        val stageCanvas =
            object : View(this) {
                private val p = Paint(Paint.ANTI_ALIAS_FLAG)
                private val rect = RectF()
                var pos = 0f
                    set(v) {
                        field = v
                        invalidate()
                    }

                private var anim: ValueAnimator? = null

                override fun onDetachedFromWindow() {
                    anim?.cancel()
                    anim = null
                    super.onDetachedFromWindow()
                }

                fun animateTo(target: Int) {
                    anim?.cancel()
                    anim =
                        ValueAnimator.ofFloat(pos, target.toFloat()).apply {
                            duration = 220
                            interpolator = DecelerateInterpolator(1.5f)
                            addUpdateListener { pos = it.animatedValue as Float }
                            start()
                        }
                }

                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (98 * dp).roundToInt())
                }

                override fun onDraw(canvas: Canvas) {
                    val w = width.toFloat()
                    val padX = 16 * dp
                    // Bottom home app row (4 icons)
                    val appY = 20 * dp
                    val colW = (w - padX * 2) / 4f
                    for (i in 0 until 4) {
                        val cx = padX + colW * (i + 0.5f)
                        drawScaledShape(
                            canvas,
                            shape,
                            cx,
                            appY,
                            22 * dp,
                            withAlpha(SAMPLE_ICON_COLORS[(i + activePage) % SAMPLE_ICON_COLORS.size], 0xD9),
                            p,
                        )
                    }
                    // Indicator strip
                    if (selectedStyle != "none") {
                        val own = ownColor()
                        drawIndicatorStrip(
                            canvas,
                            w,
                            48 * dp,
                            selectedStyle,
                            pos,
                            pageCount,
                            own ?: brightInk,
                            own ?: m3.signal,
                            dp,
                            p,
                            rect,
                            align,
                        )
                    }
                    // 5-icon housing dock below
                    val dockTop = 62 * dp
                    val dockBottom = 94 * dp
                    rect.set(padX * 0.6f, dockTop, w - padX * 0.6f, dockBottom)
                    p.style = Paint.Style.FILL
                    p.color = m3.surface
                    canvas.drawRoundRect(rect, 16 * dp, 16 * dp, p)
                    rect.inset(3 * dp, 3 * dp)
                    p.color = blend(m3.surface, Color.BLACK, if (m3.dark) 0.3f else 0.08f)
                    canvas.drawRoundRect(rect, 13 * dp, 13 * dp, p)
                    val dockColW = rect.width() / 5f
                    val dockCy = rect.centerY()
                    for (i in 0 until 5) {
                        drawScaledShape(
                            canvas,
                            shape,
                            rect.left + dockColW * (i + 0.5f),
                            dockCy,
                            18 * dp,
                            SAMPLE_ICON_COLORS[i],
                            p,
                        )
                    }
                }
            }

        val previewContent =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(stageCanvas, LinearLayout.LayoutParams(-1, -2))
                addView(caption, LinearLayout.LayoutParams(-1, -2))
            }

        val radioHolder = FrameLayout(this)

        val orderedKeys = c.values.filter { it != "none" } + c.values.filter { it == "none" }

        fun updateIndicatorCaption() {
            caption.text =
                if (selectedStyle == "none") getString(R.string.indicator_hidden_preview)
                else "\u2068${getString(R.string.indicator_tap_preview, activePage + 1, pageCount)}\u2069"
        }
        updateIndicatorCaption()

        lateinit var rebuildList: () -> Unit
        lateinit var alignRow: () -> Unit
        lateinit var autoHideRow: () -> Unit
        lateinit var colorRow: () -> Unit
        rebuildList = {
            val items = orderedKeys.map { key ->
                val origIdx = c.values.indexOf(key).coerceAtLeast(0)
                VisualRadioItem(
                    title = choiceName(c, origIdx),
                    summary = indicatorInfo(key),
                    drawable = indicatorGraphic(key, 44f, 28f, align),
                )
            }
            radioHolder.removeAllViews()
            radioHolder.addView(
                visualRadioList(items, orderedKeys.indexOf(selectedStyle).coerceAtLeast(0)) { i ->
                    selectedStyle = orderedKeys[i]
                    applyChoice(c, selectedStyle)
                    updateIndicatorCaption()
                    stageCanvas.invalidate()
                    rebuildList()
                    alignRow()
                    autoHideRow()
                    colorRow()
                    changed()
                },
                FrameLayout.LayoutParams(-1, -2),
            )
        }

        // Where the indicator sits across the strip, and whether it shows only while the pages move (#323).
        val alignHolder = FrameLayout(this)
        val autoHideHolder = FrameLayout(this)
        alignRow = {
            alignHolder.removeAllViews()
            alignHolder.addView(
                segmentedRow(
                    getString(R.string.set_indicatorAlign),
                    alignChoice.values.indices.map { choiceName(alignChoice, it) },
                    alignChoice.values.indexOf(align).coerceAtLeast(0),
                    enabled = selectedStyle != "none",
                    summary = if (selectedStyle == "none") getString(R.string.indicator_hidden_preview) else null,
                ) { i ->
                    align = alignChoice.values[i]
                    applyChoice(alignChoice, align)
                    stageCanvas.invalidate()
                    rebuildList()
                    alignRow()
                    changed(alignChoice.reload)
                },
            )
        }
        autoHideRow = {
            autoHideHolder.removeAllViews()
            autoHideHolder.addView(
                sheetToggle(
                    getString(R.string.set_indicatorAutoHide),
                    getString(
                        if (selectedStyle == "none") R.string.indicator_hidden_preview
                        else R.string.set_indicatorAutoHide_info,
                    ),
                    checked = looks.on("indicatorAutoHide"),
                    enabled = selectedStyle != "none",
                ) { on ->
                    applyChoice(autoHideChoice, if (on) "on" else "off")
                    changed(autoHideChoice.reload)
                },
            )
        }
        alignRow()
        autoHideRow()
        rebuildList()

        val stage =
            sheetPreviewStage(previewContent, wallpaper = true) {
                if (selectedStyle != "none") {
                    stageCanvas.tick()
                    activePage = (activePage + 1) % pageCount
                    updateIndicatorCaption()
                    stageCanvas.animateTo(activePage)
                }
            }

        val colorHolder = FrameLayout(this)
        colorRow = {
            colorHolder.removeAllViews()
            colorHolder.addView(
                colorLinkRow(
                    colorChoice,
                    looks[colorChoice],
                    enabled = selectedStyle != "none",
                    disabledSummary = getString(R.string.indicator_hidden_preview),
                ) { picked ->
                    applyChoice(colorChoice, picked)
                    stageCanvas.invalidate()
                    rebuildList()
                    colorRow()
                    changed()
                },
            )
        }
        colorRow()

        val placement = sheetPanel(listOf(alignHolder, autoHideHolder))

        compositeSheet(
            R.string.set_indicator,
            sheetBody(stage, placement, radioHolder, sheetPanel(listOf(colorHolder))),
            staged = false,
        )
    }
}

// ---- 7. Home: Transition effect ----

private fun SettingsActivity.transitionGraphic(effect: String, wDp: Float, hDp: Float): Drawable =
    canvasDrawable(wDp, hDp) { c, w, h ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF()
        val pageStroke = 1.1f * dp
        val pageFill = m3.raised
        val pageTint = withAlpha(m3.signal, 0x38)
        val pageBorder = m3.onSurfaceVariant
        val accent = m3.signal

        fun drawCard(
            l: Float,
            t: Float,
            r: Float,
            b: Float,
            fill: Int = pageFill,
            border: Int = pageBorder,
            alpha: Int = 255,
        ) {
            p.style = Paint.Style.FILL
            p.color = withAlpha(fill, alpha)
            rect.set(l, t, r, b)
            c.drawRoundRect(rect, 2.5f * dp, 2.5f * dp, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = pageStroke
            p.color = withAlpha(border, alpha)
            c.drawRoundRect(rect, 2.5f * dp, 2.5f * dp, p)
        }

        fun drawQuad(
            x0: Float,
            y0: Float,
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            x3: Float,
            y3: Float,
            fill: Int,
            border: Int,
        ) {
            val path =
                Path().apply {
                    moveTo(x0, y0)
                    lineTo(x1, y1)
                    lineTo(x2, y2)
                    lineTo(x3, y3)
                    close()
                }
            p.style = Paint.Style.FILL
            p.color = fill
            c.drawPath(path, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = pageStroke
            p.color = border
            c.drawPath(path, p)
        }

        val my = h / 2f
        val mx = w / 2f
        val pw = w * 0.34f
        val ph = h * 0.66f
        val top = my - ph / 2f
        val bot = my + ph / 2f

        when (effect) {
            "simple" -> {
                drawCard(mx - pw - 2.5f * dp, top, mx - 2.5f * dp, bot)
                drawCard(mx + 2.5f * dp, top, mx + pw + 2.5f * dp, bot, pageTint, accent)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.2f * dp
                p.color = accent
                c.drawLine(mx - 4 * dp, my, mx + 4 * dp, my, p)
            }
            "cube" -> {
                val inset = 3 * dp
                drawQuad(mx - pw, top + inset, mx, top, mx, bot, mx - pw, bot - inset, pageFill, pageBorder)
                drawQuad(mx, top, mx + pw, top + inset, mx + pw, bot - inset, mx, bot, pageTint, accent)
            }
            "flip" -> {
                drawQuad(
                    mx - pw * 0.55f,
                    top + 2.5f * dp,
                    mx + pw * 0.55f,
                    top - 1 * dp,
                    mx + pw * 0.55f,
                    bot + 1 * dp,
                    mx - pw * 0.55f,
                    bot - 2.5f * dp,
                    pageTint,
                    accent,
                )
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp
                p.color = withAlpha(pageBorder, 0x99)
                c.drawLine(mx, top - 2 * dp, mx, bot + 2 * dp, p)
            }
            "flipVertical" -> {
                drawQuad(
                    mx - pw * 0.85f,
                    my - ph * 0.28f,
                    mx + pw * 0.85f,
                    my - ph * 0.28f,
                    mx + pw * 0.62f,
                    my + ph * 0.32f,
                    mx - pw * 0.62f,
                    my + ph * 0.32f,
                    pageTint,
                    accent,
                )
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp
                p.color = withAlpha(pageBorder, 0x99)
                c.drawLine(mx - pw, my, mx + pw, my, p)
            }
            "glass" -> {
                drawCard(mx - pw * 0.85f, top + 1.5f * dp, mx + pw * 0.25f, bot - 1.5f * dp, pageFill, pageBorder, 140)
                drawCard(mx - pw * 0.2f, top, mx + pw * 0.9f, bot, pageTint, accent, 220)
                p.style = Paint.Style.STROKE
                p.strokeWidth = dp
                p.color = withAlpha(Color.WHITE, 0xAA)
                c.drawLine(mx + 1 * dp, top + 2 * dp, mx + 5 * dp, bot - 2 * dp, p)
            }
            "accordion" -> {
                drawCard(mx - pw * 0.95f, top, mx - pw * 0.25f, bot, pageFill, pageBorder)
                drawCard(mx - pw * 0.1f, top, mx + pw * 0.95f, bot, pageTint, accent)
            }
            "cardStack" -> {
                drawCard(mx - pw * 0.55f, top + 2.5f * dp, mx + pw * 0.55f, bot - 2.5f * dp, pageFill, pageBorder, 140)
                drawCard(mx - pw * 0.1f, top, mx + pw * 0.95f, bot, pageTint, accent)
            }
            "inOut" -> {
                drawCard(mx - pw * 0.95f, top + 3 * dp, mx - 2.5f * dp, bot - 3 * dp, pageFill, pageBorder)
                drawCard(mx + 2.5f * dp, top + 3 * dp, mx + pw * 0.95f, bot - 3 * dp, pageTint, accent)
            }
            "revolvingDoor" -> {
                drawCard(mx - pw * 0.9f, top, mx + pw * 0.15f, bot, pageFill, pageBorder, 140)
                drawQuad(
                    mx - pw * 0.9f,
                    top,
                    mx + pw * 0.8f,
                    top + 3.5f * dp,
                    mx + pw * 0.8f,
                    bot - 3.5f * dp,
                    mx - pw * 0.9f,
                    bot,
                    pageTint,
                    accent,
                )
            }
            "tablet" -> {
                val inset = 2.5f * dp
                drawQuad(
                    mx - pw - 1.5f * dp,
                    top,
                    mx - 1.5f * dp,
                    top + inset,
                    mx - 1.5f * dp,
                    bot - inset,
                    mx - pw - 1.5f * dp,
                    bot,
                    pageFill,
                    pageBorder,
                )
                drawQuad(
                    mx + 1.5f * dp,
                    top + inset,
                    mx + pw + 1.5f * dp,
                    top,
                    mx + pw + 1.5f * dp,
                    bot,
                    mx + 1.5f * dp,
                    bot - inset,
                    pageTint,
                    accent,
                )
            }
            "throw" -> {
                drawCard(mx - pw * 0.9f, top, mx + pw * 0.15f, bot, pageFill, pageBorder, 150)
                c.save()
                c.rotate(18f, mx + pw * 0.3f, bot)
                drawCard(mx - 1 * dp, top, mx + pw * 0.9f, bot, pageTint, accent)
                c.restore()
            }
            "wipe" -> {
                drawCard(mx - pw * 0.85f, top, mx + pw * 0.85f, bot, pageFill, pageBorder)
                p.style = Paint.Style.FILL
                p.color = pageTint
                c.drawRect(mx, top, mx + pw * 0.85f, bot, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.6f * dp
                p.color = accent
                c.drawLine(mx, top - 1.5f * dp, mx, bot + 1.5f * dp, p)
            }
            else -> { // "zoomFade"
                drawCard(mx - pw * 0.9f, top, mx + pw * 0.9f, bot, pageFill, pageBorder, 120)
                drawCard(mx - pw * 0.48f, top + 3.5f * dp, mx + pw * 0.48f, bot - 3.5f * dp, pageTint, accent)
            }
        }
    }

fun SettingsActivity.homeTransitionRow(): View {
    val c = choiceOf("scrollEffect")!!
    val cur = looks[c]
    return thumbRow(getString(c.title), valueName(c), transitionGraphic(cur, 44f, 34f)) {
        var dlg: AlertDialog? = null
        // Thirteen effects: a three-wide card grid fits one screen where a list of thirteen rows scrolled.
        val items = c.values.mapIndexed { i, key -> VisualCardItem(choiceName(c, i), transitionGraphic(key, 44f, 28f)) }
        val list =
            visualCardGrid(items, c.values.indexOf(cur).coerceAtLeast(0)) { i ->
                applyChoice(c, c.values[i])
                dlg?.dismiss()
                changed()
            }
        dlg = compositeSheet(R.string.set_scrollEffect, list, staged = false)
    }
}

// ---- 7b. Home: Clock style ----

/** The clock item on a dusk home tile: a big clock over the date, or the date alone. */
private fun SettingsActivity.clockGraphic(big: Boolean, wDp: Float, hDp: Float): Drawable =
    canvasDrawable(wDp, hDp) { c, w, h ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        drawDuskBg(c, w, h, 7 * dp, p)
        p.textAlign = Paint.Align.CENTER
        val s = w / (72 * dp)
        val date = getString(R.string.sample_clock_date)
        if (big) {
            p.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            p.textSize = 22 * dp * s
            p.color = 0xFFF1F3F6.toInt()
            c.drawText("12:30", w / 2, h * 0.5f, p)
            p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            p.textSize = 7.5f * dp * s
            p.color = 0xFFC9D2DE.toInt()
            c.drawText(date, w / 2, h * 0.7f, p)
        } else {
            p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            p.textSize = 10 * dp * s
            p.color = 0xFFF1F3F6.toInt()
            c.drawText(date, w / 2, h * 0.46f, p)
            p.color = 0xFF6F7C8E.toInt()
            c.drawRoundRect(w * 0.3f, h * 0.56f, w * 0.7f, h * 0.56f + 2.5f * dp * s, dp, dp, p)
        }
        // A row of app icons along the bottom, so the tile reads as home; too small to see on the row's thumbnail.
        if (wDp >= 60) {
            for (i in 0 until 4) {
                p.color = SAMPLE_ICON_COLORS[i]
                c.drawCircle(w * (0.2f + i * 0.2f), h * 0.88f, 2.8f * dp, p)
            }
        }
    }

fun SettingsActivity.homeClockStyleRow(): View {
    val c = choiceOf("glanceStyle")!!
    val cur = looks[c]
    // What "From the theme" gives right now, as the clock item decides it (Glance.kt).
    fun big(key: String) =
        when (key) {
            "clock" -> true
            "date" -> false
            else -> m3.housing
        }
    val themeNow = getString(if (m3.housing) R.string.glanceStyle_now_clock else R.string.glanceStyle_now_date)
    return thumbRow(getString(c.title), valueName(c), clockGraphic(big(cur), 44f, 34f)) {
        var dlg: AlertDialog? = null
        val items =
            c.values.mapIndexed { i, key ->
                val name = choiceName(c, i)
                VisualCardItem(if (key == "style") "$name\n$themeNow" else name, clockGraphic(big(key), 72f, 52f))
            }
        val grid =
            visualCardGrid(items, c.values.indexOf(cur).coerceAtLeast(0)) { i ->
                applyChoice(c, c.values[i])
                dlg?.dismiss()
                changed(c.reload)
            }
        dlg = compositeSheet(c.title, grid, staged = false)
    }
}

// ---- 8. Home: Wallpaper scrolling ----

fun SettingsActivity.homeWallpaperScrollRow(): View {
    val c = choiceOf("wallpaperScroll")!!
    val options = c.values.indices.map { choiceName(c, it) }
    val chosen = c.values.indexOf(looks[c]).coerceAtLeast(0)
    return segmentedRow(
        getString(c.title),
        options,
        chosen,
        summary = getString(R.string.set_wallpaperScroll_info),
    ) { i ->
        applyChoice(c, c.values[i])
        changed()
    }
}

// ---- 9. Home: Widget frame ----

fun SettingsActivity.homeWidgetFrameRow(): View {
    val radiusChoice = choiceOf("widgetRadius")!!
    val paddingChoice = choiceOf("widgetPadding")!!
    val overlapChoice = choiceOf("widgetOverlap")!!

    val curRadius = looks.int("widgetRadius")
    val curPadding = looks.int("widgetPadding")
    val curOverlap = looks.on("widgetOverlap")

    val summary = buildString {
        append("\u2068")
        append(
            if (curRadius == 0)
                "${getString(R.string.color_default)} · ${getString(R.string.widget_padding)} $curPadding%"
            else getString(R.string.widget_frame_summary, curRadius, curPadding),
        )
        append("\u2069")
        if (curOverlap) {
            append(" · ")
            append(getString(overlapChoice.title))
        }
    }

    val thumb =
        canvasDrawable(44f, 34f) { c, w, h ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val dash =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = dp
                    color = m3.outline
                    pathEffect = DashPathEffect(floatArrayOf(2.5f * dp, 2 * dp), 0f)
                }
            val cell = RectF(4 * dp, 4 * dp, w - 4 * dp, h - 4 * dp)
            c.drawRoundRect(cell, 3 * dp, 3 * dp, dash)

            val padFrac = (curPadding / 200f).coerceIn(0f, 1f)
            val inset = padFrac * 5 * dp
            val card = RectF(cell.left + inset, cell.top + inset, cell.right - inset, cell.bottom - inset)
            // 0 leaves each widget's own native corners untouched; preview with a natural 16 dp corner feel.
            val effRadius = if (curRadius == 0) 16f else curRadius.toFloat()
            val rad = (effRadius / 32f) * minOf(card.width(), card.height()) * 0.45f
            p.style = Paint.Style.FILL
            p.color = m3.raised
            c.drawRoundRect(card, rad, rad, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.1f * dp
            p.color = m3.onSurfaceVariant
            c.drawRoundRect(card, rad, rad, p)

            if (curOverlap) {
                val ov = RectF(w - 17 * dp, h - 15 * dp, w - 3 * dp, h - 3 * dp)
                p.style = Paint.Style.FILL
                p.color = withAlpha(m3.signal, 0x38)
                c.drawRoundRect(ov, 3 * dp, 3 * dp, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.1f * dp
                p.color = m3.signal
                c.drawRoundRect(ov, 3 * dp, 3 * dp, p)
            }
        }

    return thumbRow(getString(R.string.sheet_widget_frame), summary, thumb) {
        var radius = curRadius
        var padding = curPadding
        var overlap = curOverlap

        val preview =
            object : View(this) {
                private val p = Paint(Paint.ANTI_ALIAS_FLAG)
                private val cellDash =
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = 1.2f * dp
                        pathEffect = DashPathEffect(floatArrayOf(4 * dp, 3 * dp), 0f)
                    }
                private val overlapDash =
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = 1.4f * dp
                        pathEffect = DashPathEffect(floatArrayOf(4 * dp, 3 * dp), 0f)
                    }
                private val clockPaint =
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        textSize = 24f * resources.displayMetrics.scaledDensity
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    }
                private val subPaint =
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        textSize = 11.5f * resources.displayMetrics.scaledDensity
                    }
                private val rect = RectF()
                private val cell = RectF()

                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    setMeasuredDimension(
                        MeasureSpec.getSize(widthMeasureSpec),
                        scaledPreviewHeight(fraction = 0.16f, minDp = 76f, maxDp = 128f),
                    )
                }

                override fun onDraw(canvas: Canvas) {
                    val w = width.toFloat()
                    val h = height.toFloat()
                    val cw = minOf(w - 32 * dp, 210 * dp)
                    val ch = (h - 24 * dp).coerceAtLeast(52 * dp)
                    val cl = (w - cw) / 2f
                    val ct = (h - ch) / 2f
                    cell.set(cl, ct, cl + cw, ct + ch)

                    cellDash.color = m3.outline
                    canvas.drawRoundRect(cell, 8 * dp, 8 * dp, cellDash)

                    val inset = (padding / 200f) * 20 * dp
                    rect.set(cell.left + inset, cell.top + inset, cell.right - inset, cell.bottom - inset)
                    // 0 leaves each widget's own native corners untouched; preview with a natural 16 dp corner feel.
                    val effRadius = if (radius == 0) 16f else radius.toFloat()
                    val corner = minOf(effRadius * dp, minOf(rect.width(), rect.height()) / 2f)

                    p.style = Paint.Style.FILL
                    p.color = m3.raised
                    canvas.drawRoundRect(rect, corner, corner, p)
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = 1.2f * dp
                    p.color = m3.outlineVariant
                    canvas.drawRoundRect(rect, corner, corner, p)

                    // Sample clock content inside widget frame
                    canvas.save()
                    canvas.clipRect(rect)
                    clockPaint.color = m3.onSurface
                    val cx = rect.left + 16 * dp
                    val cy = rect.centerY() - 2 * dp
                    canvas.drawText("11:08", cx, cy, clockPaint)
                    subPaint.color = m3.onSurfaceVariant
                    canvas.drawText(getString(R.string.sample_clock_date), cx, cy + 16 * dp, subPaint)
                    canvas.restore()

                    if (overlap) {
                        val ow = 72 * dp
                        val oh = 44 * dp
                        val ol = cell.right - ow + 10 * dp
                        val ot = cell.bottom - oh + 8 * dp
                        rect.set(ol, ot, ol + ow, ot + oh)
                        p.style = Paint.Style.FILL
                        p.color = withAlpha(m3.signal, 0x26)
                        canvas.drawRoundRect(rect, 10 * dp, 10 * dp, p)
                        overlapDash.color = m3.signal
                        canvas.drawRoundRect(rect, 10 * dp, 10 * dp, overlapDash)
                    }
                }
            }

        val radiusIdx = radiusChoice.values.indexOf(radius.toString()).coerceAtLeast(0)
        val paddingIdx = paddingChoice.values.indexOf(padding.toString()).coerceAtLeast(0)
        fun radiusLabel(r: Int, idx: Int) =
            if (r == 0) getString(R.string.color_default) else choiceName(radiusChoice, idx)
        val controls =
            sheetPanel(
                listOf(
                    sheetSlider(
                        getString(radiusChoice.title),
                        radiusLabel(radius, radiusIdx),
                        radiusChoice.values.size - 1,
                        radiusIdx,
                    ) { i, valView ->
                        radius = radiusChoice.values[i].toInt()
                        valView.text = radiusLabel(radius, i)
                        preview.invalidate()
                    },
                    sheetSlider(
                        getString(paddingChoice.title),
                        choiceName(paddingChoice, paddingIdx),
                        paddingChoice.values.size - 1,
                        paddingIdx,
                    ) { i, valView ->
                        padding = paddingChoice.values[i].toInt()
                        valView.text = choiceName(paddingChoice, i)
                        preview.invalidate()
                    },
                    sheetToggle(
                        getString(overlapChoice.title),
                        checked = overlap,
                    ) { checked ->
                        overlap = checked
                        preview.invalidate()
                    },
                ),
            )

        compositeSheet(
            R.string.sheet_widget_frame,
            sheetBody(sheetPreviewStage(preview, wallpaper = false), controls),
            staged = true,
        ) {
            val frameChanged = radius != curRadius || padding != curPadding
            applyChoice(radiusChoice, radius.toString())
            applyChoice(paddingChoice, padding.toString())
            // widgetOverlap is read at placement/resize/menu time; toggling it off must not rebuild and refit home.
            if (overlap != curOverlap) looks[overlapChoice] = if (overlap) "on" else "off"
            changed(if (frameChanged) Reload.REBUILD else Reload.LIVE)
        }
    }
}

// ---- 10. Home: Status bar ----

fun SettingsActivity.homeStatusBarRow(): View {
    val barChoice = choiceOf("statusBar")!!
    val darkChoice = choiceOf("darkStatusIcons")!!
    val clockChoice = choiceOf("hideClock")!!

    val canHideClock = android.os.Build.VERSION.SDK_INT < 37
    val curShown = looks[barChoice] != "hide"
    val curSolid = looks[barChoice] == "solid"
    val curShadow = looks[barChoice] == "shadow"
    val curIcons = looks[darkChoice]
    val curClock = looks[clockChoice]
    val curDark = curIcons == "on"
    val curHideClock = canHideClock && curClock != "off"
    // The solid bars' colour, as home paints them.
    val barColor = m3.surface

    val summary =
        if (!curShown) {
            getString(R.string.statusBar_hide)
        } else {
            buildString {
                append(
                    getString(
                        when (curIcons) {
                            "on" ->
                                if (curSolid) R.string.status_bar_solid_dark
                                else if (curShadow) R.string.status_bar_shadow_dark else R.string.status_bar_shown_dark
                            "off" ->
                                if (curSolid) R.string.status_bar_solid_light
                                else if (curShadow) R.string.status_bar_shadow_light
                                else R.string.status_bar_shown_light
                            else ->
                                if (curSolid) R.string.status_bar_solid_auto
                                else if (curShadow) R.string.status_bar_shadow_auto else R.string.status_bar_shown_auto
                        },
                    ),
                )
                if (curHideClock && granted(android.Manifest.permission.WRITE_SECURE_SETTINGS)) {
                    append(" · ")
                    append(
                        getString(
                            if (curClock == "page") R.string.status_bar_no_clock_page else R.string.status_bar_no_clock,
                        ),
                    )
                }
            }
        }

    val thumb =
        canvasDrawable(44f, 34f) { c, w, h ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            if (curDark) {
                p.color = 0xFFDCE2E8.toInt()
                c.drawRoundRect(0f, 0f, w, h, 7 * dp, 7 * dp, p)
            } else {
                drawDuskBg(c, w, h, 7 * dp, p)
            }
            if (curShown && curSolid) {
                p.color = barColor
                c.drawRoundRect(0f, 0f, w, 14 * dp, 7 * dp, 7 * dp, p)
                c.drawRect(0f, 7 * dp, w, 14 * dp, p)
            }
            if (curShown && curShadow) {
                p.shader = LinearGradient(0f, 0f, 0f, 16 * dp, 0x66000000, 0, Shader.TileMode.CLAMP)
                c.drawRoundRect(0f, 0f, w, 16 * dp, 7 * dp, 7 * dp, p)
                p.shader = null
            }
            // Camera punch-hole
            p.style = Paint.Style.FILL
            p.color = 0xFF121417.toInt()
            c.drawCircle(w / 2f, 8 * dp, 2 * dp, p)
            if (curShown) {
                val dark = curDark || curIcons == "auto" && curSolid && onColor(barColor) == Color.BLACK
                val ink = if (dark) 0xFF1F2329.toInt() else 0xFFF2F4F7.toInt()
                p.color = ink
                if (!curHideClock) {
                    c.drawRoundRect(5 * dp, 6.8f * dp, 14 * dp, 9.2f * dp, dp, dp, p)
                }
                c.drawCircle(w - 11.5f * dp, 8 * dp, 1.4f * dp, p)
                c.drawRoundRect(w - 8.5f * dp, 6.8f * dp, w - 4.5f * dp, 9.2f * dp, 0.8f * dp, 0.8f * dp, p)
            }
            // Subtle home clock below
            p.color = withAlpha(if (curDark) 0xFF1F2329.toInt() else Color.WHITE, 0x88)
            c.drawRoundRect(12 * dp, 18 * dp, w - 12 * dp, 24 * dp, 2 * dp, 2 * dp, p)
        }

    return thumbRow(getString(R.string.sec_status), summary, thumb) {
        var shown = curShown
        var solid = curSolid
        var shadow = curShadow
        var icons = curIcons
        var clock = curClock
        var lightWall = curDark

        // "Auto" reads what's behind the icons: the solid bar, or the preview's wallpaper.
        fun darkIcons() =
            when (icons) {
                "on" -> true
                "off" -> false
                else -> if (solid) onColor(barColor) == Color.BLACK else !shadow && lightWall
            }

        val caption =
            text("", 12.5f, m3.onSurfaceVariant).apply {
                gravity = Gravity.CENTER
                setPadding(0, (8 * dp).roundToInt(), 0, 0)
            }

        fun updateCaption() {
            val wallLabel = getString(if (lightWall) R.string.status_bar_wall_light else R.string.status_bar_wall_dark)
            caption.text = getString(R.string.status_bar_tap_preview, wallLabel)
            caption.setTextColor(if (lightWall) 0xFF2B313B.toInt() else withAlpha(Color.WHITE, 0xCC))
        }
        updateCaption()

        val stageCanvas =
            object : View(this) {
                private val p = Paint(Paint.ANTI_ALIAS_FLAG)
                private val smallText =
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        textSize = 11.5f * resources.displayMetrics.scaledDensity
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    }
                private val bigClock =
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        textSize = 30f * resources.displayMetrics.scaledDensity
                        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                        textAlign = Paint.Align.CENTER
                    }
                private val rect = RectF()

                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (96 * dp).roundToInt())
                }

                override fun onDraw(canvas: Canvas) {
                    val w = width.toFloat()
                    val h = height.toFloat()
                    val bezelL = 14 * dp
                    val bezelR = w - 14 * dp
                    val bezelT = 2 * dp
                    val bezelB = h - 2 * dp

                    // Phone screen top slice
                    p.style = Paint.Style.FILL
                    p.shader =
                        if (lightWall) {
                            LinearGradient(
                                0f,
                                bezelT,
                                0f,
                                bezelB,
                                0xFFE6ECF2.toInt(),
                                0xFFD0DBE6.toInt(),
                                Shader.TileMode.CLAMP,
                            )
                        } else {
                            LinearGradient(0f, bezelT, 0f, bezelB, DUSK_TOP, DUSK_BOTTOM, Shader.TileMode.CLAMP)
                        }
                    rect.set(bezelL, bezelT, bezelR, bezelB)
                    canvas.drawRoundRect(rect, 18 * dp, 18 * dp, p)
                    p.shader = null

                    p.style = Paint.Style.STROKE
                    p.strokeWidth = 1.5f * dp
                    p.color = withAlpha(if (lightWall) 0xFF1F2329.toInt() else Color.WHITE, 0x33)
                    canvas.drawRoundRect(rect, 18 * dp, 18 * dp, p)
                    p.style = Paint.Style.FILL

                    // Camera punch-hole
                    val barY = bezelT + 15 * dp
                    p.color = 0xFF101216.toInt()
                    canvas.drawCircle(w / 2f, barY, 4.2f * dp, p)

                    // Status bar icons
                    if (shown) {
                        if (shadow) {
                            p.shader =
                                LinearGradient(0f, bezelT, 0f, barY + 30 * dp, 0x66000000, 0, Shader.TileMode.CLAMP)
                            canvas.save()
                            canvas.clipRect(bezelL, bezelT, bezelR, barY + 30 * dp)
                            canvas.drawRoundRect(rect, 18 * dp, 18 * dp, p)
                            canvas.restore()
                            p.shader = null
                            p.color = 0xFF101216.toInt()
                            canvas.drawCircle(w / 2f, barY, 4.2f * dp, p)
                        }
                        if (solid) {
                            p.color = barColor
                            canvas.save()
                            canvas.clipRect(bezelL, bezelT, bezelR, barY + 10 * dp)
                            canvas.drawRoundRect(rect, 18 * dp, 18 * dp, p)
                            canvas.restore()
                            p.color = 0xFF101216.toInt()
                            canvas.drawCircle(w / 2f, barY, 4.2f * dp, p)
                        }
                        val iconInk = if (darkIcons()) 0xFF1C2026.toInt() else 0xFFF4F6F9.toInt()
                        if (!canHideClock || clock == "off") {
                            smallText.color = iconInk
                            canvas.drawText(
                                "11:08",
                                bezelL + 16 * dp,
                                barY - (smallText.ascent() + smallText.descent()) / 2f,
                                smallText,
                            )
                        }
                        // Signal bars
                        p.color = iconInk
                        val sigX = bezelR - 44 * dp
                        for (i in 0 until 4) {
                            val bh = (3f + i * 2f) * dp
                            canvas.drawRoundRect(
                                sigX + i * 3.2f * dp,
                                barY + 4.5f * dp - bh,
                                sigX + i * 3.2f * dp + 2 * dp,
                                barY + 4.5f * dp,
                                dp,
                                dp,
                                p,
                            )
                        }
                        // Battery icon
                        val batL = bezelR - 26 * dp
                        val batT = barY - 4 * dp
                        val batR = bezelR - 14 * dp
                        val batB = barY + 4 * dp
                        p.style = Paint.Style.STROKE
                        p.strokeWidth = 1.2f * dp
                        canvas.drawRoundRect(batL, batT, batR, batB, 2 * dp, 2 * dp, p)
                        p.style = Paint.Style.FILL
                        canvas.drawRoundRect(batL + 2 * dp, batT + 2 * dp, batR - 3 * dp, batB - 2 * dp, dp, dp, p)
                        canvas.drawRect(batR, barY - 2 * dp, batR + 1.8f * dp, barY + 2 * dp, p)
                    }

                    // Home clock below so duplicate-clock contrast is obvious
                    bigClock.color = if (lightWall) 0xFF1F252D.toInt() else 0xFFF4F6F9.toInt()
                    canvas.drawText("11:08", w / 2f, bezelB - 22 * dp, bigClock)
                }
            }

        val previewBox =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(stageCanvas, LinearLayout.LayoutParams(-1, -2))
                addView(caption, LinearLayout.LayoutParams(-1, -2))
            }

        val stageHolder = FrameLayout(this)

        fun rebuildStage() {
            stageHolder.removeAllViews()
            val bg =
                GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        if (lightWall) intArrayOf(0xFFE9EEF3.toInt(), 0xFFD4DEE8.toInt())
                        else intArrayOf(DUSK_TOP, DUSK_BOTTOM),
                    )
                    .apply { cornerRadius = 18 * dp }
            val pad = (12 * dp).roundToInt()
            val wrap =
                FrameLayout(this).apply {
                    background = pressable(bg, 18 * dp, if (lightWall) Color.BLACK else Color.WHITE)
                    setPadding(pad, pad, pad, pad)
                    (previewBox.parent as? FrameLayout)?.removeView(previewBox)
                    addView(previewBox, FrameLayout.LayoutParams(-1, -2))
                    setOnClickListener {
                        tick()
                        lightWall = !lightWall
                        updateCaption()
                        stageCanvas.invalidate()
                        rebuildStage()
                    }
                }
            stageHolder.addView(wrap, FrameLayout.LayoutParams(-1, -2))
        }
        rebuildStage()

        val controlsHolder = FrameLayout(this)

        lateinit var rebuildControls: () -> Unit
        rebuildControls = {
            controlsHolder.removeAllViews()
            controlsHolder.addView(
                sheetPanel(
                    listOfNotNull(
                        sheetToggle(
                            getString(R.string.status_bar_show_toggle),
                            checked = shown,
                        ) { checked ->
                            shown = checked
                            stageCanvas.invalidate()
                            rebuildControls()
                        },
                        sheetToggle(
                            getString(R.string.status_bar_shadow_toggle),
                            summary =
                                getString(
                                    if (!shown) R.string.status_bar_hidden_unused else R.string.status_bar_shadow_info,
                                ),
                            checked = shadow,
                            enabled = shown,
                        ) { checked ->
                            // Shadow and Solid are one setting's values: turning one on turns the other off.
                            shadow = checked
                            if (checked) solid = false
                            stageCanvas.invalidate()
                            rebuildControls()
                        },
                        sheetToggle(
                            getString(R.string.status_bar_solid_toggle),
                            summary =
                                getString(
                                    if (!shown) R.string.status_bar_hidden_unused else R.string.status_bar_solid_info,
                                ),
                            checked = solid,
                            enabled = shown,
                        ) { checked ->
                            solid = checked
                            if (checked) shadow = false
                            stageCanvas.invalidate()
                            rebuildControls()
                        },
                        segmentedRow(
                            getString(darkChoice.title),
                            darkChoice.values.indices.map { choiceName(darkChoice, it) },
                            darkChoice.values.indexOf(icons).coerceAtLeast(0),
                            enabled = shown,
                            summary =
                                when {
                                    !shown -> getString(R.string.status_bar_hidden_unused)
                                    icons == "auto" -> getString(R.string.status_bar_icons_auto_info)
                                    else -> null
                                },
                        ) { i ->
                            icons = darkChoice.values[i]
                            stageCanvas.invalidate()
                            rebuildControls()
                        },
                        if (canHideClock)
                            wrappingChipsRow(
                                getString(clockChoice.title),
                                clockChoice.values.indices.map { choiceName(clockChoice, it) },
                                clockChoice.values.indexOf(clock).coerceAtLeast(0),
                                enabled = shown,
                                footer =
                                    text(
                                        getString(
                                            if (!shown) R.string.status_bar_hidden_unused
                                            else R.string.set_hideClock_info,
                                        ),
                                        13f,
                                        m3.onSurfaceVariant,
                                    ),
                            ) { i ->
                                clock = clockChoice.values[i]
                                stageCanvas.invalidate()
                                rebuildControls()
                            }
                        else null,
                    ),
                ),
                FrameLayout.LayoutParams(-1, -2),
            )
        }
        rebuildControls()

        compositeSheet(
            R.string.sec_status,
            sheetBody(stageHolder, controlsHolder),
            staged = true,
        ) {
            applyChoice(barChoice, if (!shown) "hide" else if (solid) "solid" else if (shadow) "shadow" else "show")
            applyChoice(darkChoice, icons)
            if (canHideClock) applyChoice(clockChoice, clock)
            changed()
        }
    }
}

// ---- Dock: after opening an app (Nova's Automatically close and Remember position) ----

fun SettingsActivity.dockAfterLaunchRow(): View {
    val c = choiceOf("dockAfterLaunch")!!
    val v = looks[c]
    // One dock page has no first page to go back to.
    val onePage = looks.dockPages < 2
    val info =
        when {
            !looks.dockOn -> R.string.dock_off_unused
            v == "close" && !togglesDock { looks.str(it) } -> R.string.dockAfterLaunch_needs_toggle
            v == "first" && onePage -> R.string.dockAfterLaunch_first_one_page
            v == "first" -> R.string.dockAfterLaunch_first_info
            v == "close" -> R.string.dockAfterLaunch_close_info
            else -> R.string.dockAfterLaunch_stay_info
        }
    // Says why First page is greyed, unless the line above already does.
    val why =
        getString(info) +
            if (onePage && looks.dockOn && v != "first") "\n\n" + getString(R.string.dockAfterLaunch_first_one_page)
            else ""
    return wrappingChipsRow(
        getString(c.title),
        c.values.indices.map { choiceName(c, it) },
        c.values.indexOf(v).coerceAtLeast(0),
        enabled = looks.dockOn,
        footer = text(why, 13f, m3.onSurfaceVariant),
        disabled = if (onePage) setOf(c.values.indexOf("first")) else emptySet(),
    ) { i ->
        applyChoice(c, c.values[i])
        changed()
    }
}

// ---- 11. Home: Orientation ----

fun SettingsActivity.homeOrientationRow(): View {
    val c = choiceOf("orientation")!!
    val options = c.values.indices.map { choiceName(c, it) }
    val chosen = c.values.indexOf(effectiveOrientation()).coerceAtLeast(0)
    // Auto is SCREEN_ORIENTATION_UNSPECIFIED, which already obeys Android's rotation lock; this only says so.
    val info = if (c.values[chosen] == "auto") getString(R.string.orientation_auto_info) else null
    return segmentedRow(getString(c.title), options, chosen, summary = info) { i ->
        applyChoice(c, c.values[i])
        changed()
    }
}

// ---- Shared dock background drawing helper ----

private fun SettingsActivity.drawDockBar(
    canvas: Canvas,
    bounds: RectF,
    bg: DockBg,
    colorVal: String,
    alphaPct: Int,
    shadowOn: Boolean,
    paint: Paint,
) {
    val rect = RectF(bounds)
    val h = rect.height()
    if (bg == DockBg.NONE) return

    if ((bg == DockBg.HOUSING || (bg.castsShadow && shadowOn))) {
        val shadowRect = RectF(rect).apply { offset(0f, 2.5f * dp) }
        val sr =
            when (bg) {
                DockBg.HOUSING,
                DockBg.GLASS -> h / 2f
                DockBg.RECT -> 0f
                else -> minOf(h * 0.42f, 16 * dp)
            }
        paint.style = Paint.Style.FILL
        paint.color = 0x38000000
        canvas.drawRoundRect(shadowRect, sr, sr, paint)
    }

    when (bg) {
        DockBg.HOUSING -> {
            val c = parseColorOr(colorVal, m3.surface)
            val rad = h / 2f
            paint.style = Paint.Style.FILL
            paint.color = c
            canvas.drawRoundRect(rect, rad, rad, paint)
            val inset = maxOf(2f * dp, h * 0.11f)
            rect.inset(inset, inset)
            paint.color = blend(c, Color.BLACK, if (m3.dark) 0.3f else 0.08f)
            canvas.drawRoundRect(rect, (h - inset * 2) / 2f, (h - inset * 2) / 2f, paint)
        }
        DockBg.GLASS -> {
            val base = if (colorVal == "system") 0xFFFFFF else parseColorOr(colorVal, Color.WHITE) and 0xFFFFFF
            val rad = h / 2f
            paint.style = Paint.Style.FILL
            paint.shader =
                LinearGradient(
                    0f,
                    rect.top,
                    0f,
                    rect.bottom,
                    base or 0x45000000,
                    base or 0x26000000,
                    Shader.TileMode.CLAMP,
                )
            canvas.drawRoundRect(rect, rad, rad, paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp
            paint.color = 0x44FFFFFF
            canvas.drawRoundRect(rect, rad, rad, paint)
            paint.style = Paint.Style.FILL
        }
        DockBg.RECT -> {
            val c = parseColorOr(colorVal, m3.surfaceContainer)
            paint.style = Paint.Style.FILL
            paint.color = withAlpha(c, alphaPct * 255 / 100)
            canvas.drawRect(rect, paint)
        }
        DockBg.ROUNDED -> {
            val c = parseColorOr(colorVal, m3.surfaceContainer)
            val rad = minOf(h * 0.42f, 16 * dp)
            paint.style = Paint.Style.FILL
            paint.color = withAlpha(c, alphaPct * 255 / 100)
            canvas.drawRoundRect(rect, rad, rad, paint)
        }
        DockBg.CARD -> {
            val c = parseColorOr(colorVal, m3.surfaceContainer)
            val rad = minOf(h * 0.42f, 16 * dp)
            paint.style = Paint.Style.FILL
            paint.color = withAlpha(c, alphaPct * 255 / 100)
            canvas.drawRoundRect(rect, rad, rad, paint)
        }
        DockBg.NONE -> Unit
    }
}

// ---- 12. Dock: Icons & padding ----

private fun SettingsActivity.dockLabelName(c: Choice, v: String) =
    when (v) {
        "off" -> getString(R.string.off)
        "on" -> getString(R.string.drawer_label_same_as_home)
        else -> choiceName(c, c.values.indexOf(v).coerceAtLeast(0))
    }

fun SettingsActivity.dockIconsLayoutRow(): View {
    val colsChoice = choiceOf("dockCols")!!
    val pagesChoice = choiceOf("dockPages")!!
    val sizeChoice = choiceOf("dockIconSize")!!
    val labelsChoice = choiceOf("dockLabels")!!
    val padChoice = choiceOf("dockPadding")!!

    val enabled = looks.dockOn
    val curCols = looks.dockCols
    val curPages = looks.dockPages
    val curSize = looks.iconDp("dockIconSize")
    val curLabels = looks[labelsChoice] != "off"
    val (curPadX, curPadY) = dockPaddingOf(looks[padChoice])
    val shape = shapePath(looks.str("shape"), Rect(0, 0, 100, 100))

    val summary =
        if (!enabled) {
            getString(R.string.dock_off_unused)
        } else {
            buildString {
                append("\u2068")
                append(resources.getQuantityString(R.plurals.dock_icons_summary, curCols, curCols, curSize))
                append("\u2069")
                if (curPages > 1) {
                    append(" · ")
                    append("\u2068")
                    append(resources.getQuantityString(R.plurals.review_pages, curPages, curPages))
                    append("\u2069")
                }
                if (curPadX != 0 || curPadY != 0) {
                    append(" · ")
                    append("\u2066")
                    append(getString(R.string.padding_value, curPadX, curPadY))
                    append("\u2069")
                }
                if (curLabels) {
                    append(" · ")
                    append(getString(R.string.set_dockLabels))
                    if (looks[labelsChoice] != "on")
                        append(" ").append(dockLabelName(labelsChoice, looks[labelsChoice]))
                } else {
                    append(" · ")
                    append(getString(R.string.set_dockLabels))
                    append(" ")
                    append(getString(R.string.off).lowercase(Locale.getDefault()))
                }
            }
        }

    val thumb =
        canvasDrawable(44f, 34f) { c, w, h ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            drawDuskBg(c, w, h, 7 * dp, p)
            val showCols = curCols.coerceAtMost(6)
            val barH = if (curLabels) 17 * dp else 14 * dp
            val barTop = h - barH - 4 * dp
            val barRect = RectF(4 * dp, barTop, w - 4 * dp, barTop + barH)
            if (looks.dockBg() != DockBg.NONE) {
                p.color = withAlpha(Color.WHITE, 0x22)
                c.drawRoundRect(barRect, barH / 2f, barH / 2f, p)
            }
            val padInset = 2 * dp + (curPadX / 32f) * 4 * dp
            val step = (barRect.width() - padInset * 2) / showCols
            val iconS = minOf(step * 0.72f, 6.5f * dp)
            val iy = if (curLabels) barRect.centerY() - 1.5f * dp else barRect.centerY()
            for (i in 0 until showCols) {
                val cx = barRect.left + padInset + step * (i + 0.5f)
                drawScaledShape(
                    c,
                    shape,
                    cx,
                    iy,
                    iconS,
                    withAlpha(SAMPLE_ICON_COLORS[i % SAMPLE_ICON_COLORS.size], if (enabled) 255 else 110),
                    p,
                )
                if (curLabels) {
                    p.color = withAlpha(Color.WHITE, if (enabled) 0xB3 else 0x55)
                    c.drawRoundRect(
                        cx - iconS * 0.35f,
                        iy + iconS * 0.65f,
                        cx + iconS * 0.35f,
                        iy + iconS * 0.65f + 1.2f * dp,
                        dp,
                        dp,
                        p,
                    )
                }
            }
            if (curPages > 1) {
                p.color = withAlpha(Color.WHITE, 0xAA)
                val dotStep = 4 * dp
                val left = w / 2f - dotStep * (curPages - 1) / 2f
                for (i in 0 until curPages) {
                    c.drawCircle(left + i * dotStep, barTop - 3.5f * dp, 1.1f * dp, p)
                }
            }
        }

    return thumbRow(
        getString(R.string.sheet_dock_icons),
        summary,
        thumb,
        onClick =
            if (!enabled) null
            else {
                {
                    var dockCols = curCols
                    var dockPages = curPages
                    var defaultDock =
                        store.data
                            .getInt(dev.vulcanlauncher.model.DEFAULT_DOCK_PAGE, 0)
                            .coerceIn(0, maxOf(0, curPages - 1))
                    var dockIconSize = curSize
                    var sizeIdx = sizeChoice.values.indexOf(looks[sizeChoice]).coerceAtLeast(0)
                    var labelsVal = looks[labelsChoice]
                    var padX = curPadX
                    var padY = curPadY
                    var tab = 0
                    val sizeHint = sizeHint()

                    fun fitDock() {
                        val shown = home.dockIconDp(dockIconSize, dockCols, padX, padY)
                        sizeHint.showFit(shown, dockIconSize) {
                            getString(R.string.dock_icon_size_fits, shown, dockCols)
                        }
                    }
                    fitDock()

                    val bg = looks.dockBg()
                    val bgColor = looks.str("dockColor")
                    val bgAlpha = looks.int("dockAlpha")
                    val bgShadow = looks.on("dockShadow")

                    val preview =
                        object : View(this) {
                            private val p = Paint(Paint.ANTI_ALIAS_FLAG)
                            private val rect = RectF()
                            private val innerRect = RectF()
                            private val labelPaint =
                                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                    textSize = 9.5f * resources.displayMetrics.scaledDensity
                                    textAlign = Paint.Align.CENTER
                                }
                            private val sampleLabels =
                                listOf(
                                    getString(R.string.sample_app_phone),
                                    getString(R.string.sample_app_chat),
                                    getString(R.string.sample_app_web),
                                    getString(R.string.sample_app_camera),
                                    getString(R.string.badge_sample_mail),
                                    getString(R.string.sample_app_maps),
                                    getString(R.string.sample_app_music),
                                    getString(R.string.folder_sample_notes),
                                    getString(R.string.sample_app_clock),
                                )

                            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                                setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (104 * dp).roundToInt())
                            }

                            override fun onDraw(canvas: Canvas) {
                                val w = width.toFloat()
                                val h = height.toFloat()
                                val dockLabels = labelsVal != "off"
                                val labelSp = labelsVal.toIntOrNull() ?: looks.int("labelSize")
                                labelPaint.textSize = 9.5f * labelSp / 12 * resources.displayMetrics.scaledDensity
                                val sidePad = if (bg.floats) 10 * dp else 0f
                                val extraY = (padY / 16f) * 14 * dp
                                val labelH = if (dockLabels) labelPaint.textSize + 2.5f * dp else 0f
                                val barH = 50 * dp + labelH + extraY
                                val top = (h - barH) / 2f + (if (dockPages > 1) 4 * dp else 0f)
                                rect.set(sidePad, top, w - sidePad, top + barH)
                                drawDockBar(canvas, rect, bg, bgColor, bgAlpha, bgShadow, p)

                                val innerX = 8 * dp + (padX / 32f) * 26 * dp
                                val innerY = 4 * dp + extraY / 2f
                                if (tab == 1 && (padX > 0 || padY > 0)) {
                                    innerRect.set(
                                        rect.left + innerX,
                                        rect.top + innerY,
                                        rect.right - innerX,
                                        rect.bottom - innerY,
                                    )
                                    p.style = Paint.Style.STROKE
                                    p.strokeWidth = 1.2f * dp
                                    p.color = withAlpha(m3.signal, 0xCC)
                                    canvas.drawRoundRect(innerRect, 10 * dp, 10 * dp, p)
                                    p.style = Paint.Style.FILL
                                }
                                val availW = (rect.width() - innerX * 2).coerceAtLeast(1f)
                                val cellW = availW / dockCols
                                val scale =
                                    (home.dockIconDp(dockIconSize, dockCols, padX, padY) / 64f).coerceIn(0.55f, 1.15f)
                                val iconPx = minOf(cellW * 0.78f, 32 * dp * scale)
                                val cy = rect.centerY() - labelH / 2f
                                for (i in 0 until dockCols) {
                                    val cx = rect.left + innerX + cellW * (i + 0.5f)
                                    drawScaledShape(
                                        canvas,
                                        shape,
                                        cx,
                                        cy,
                                        iconPx,
                                        SAMPLE_ICON_COLORS[i % SAMPLE_ICON_COLORS.size],
                                        p,
                                    )
                                    if (dockLabels) {
                                        labelPaint.color = 0xFFF2F4F7.toInt()
                                        canvas.drawText(
                                            sampleLabels[i % sampleLabels.size],
                                            cx,
                                            cy + iconPx / 2f + 2 * dp + labelPaint.textSize * 0.9f,
                                            labelPaint,
                                        )
                                    }
                                }
                                if (dockPages > 1) {
                                    val step = 10 * dp
                                    val left = w / 2f - step * (dockPages - 1) / 2f
                                    for (i in 0 until dockPages) {
                                        p.color = if (i == defaultDock) m3.signal else withAlpha(Color.WHITE, 0x66)
                                        canvas.drawCircle(left + i * step, top - 8 * dp, 2.5f * dp, p)
                                    }
                                }
                            }
                        }

                    val steppersHolder = FrameLayout(this)

                    lateinit var rebuildSteppers: () -> Unit
                    rebuildSteppers = {
                        defaultDock = defaultDock.coerceIn(0, maxOf(0, dockPages - 1))
                        steppersHolder.removeAllViews()
                        val rows =
                            buildList<View> {
                                add(
                                    stepperRow(
                                        getString(colsChoice.title),
                                        null,
                                        value = dockCols,
                                        min = colsChoice.values.first().toInt(),
                                        max = colsChoice.values.last().toInt(),
                                    ) { v ->
                                        dockCols = v
                                        fitDock()
                                        preview.invalidate()
                                        rebuildSteppers()
                                    },
                                )
                                add(
                                    stepperRow(
                                        getString(pagesChoice.title),
                                        null,
                                        value = dockPages,
                                        min = pagesChoice.values.first().toInt(),
                                        max = pagesChoice.values.last().toInt(),
                                    ) { v ->
                                        dockPages = v
                                        defaultDock = defaultDock.coerceIn(0, maxOf(0, dockPages - 1))
                                        preview.invalidate()
                                        rebuildSteppers()
                                    },
                                )
                                if (dockPages > 1) {
                                    add(
                                        stepperRow(
                                            getString(R.string.set_defaultDockPage),
                                            null,
                                            value = defaultDock + 1,
                                            min = 1,
                                            max = dockPages,
                                        ) { v ->
                                            defaultDock = v - 1
                                            preview.invalidate()
                                            rebuildSteppers()
                                        },
                                    )
                                }
                            }
                        steppersHolder.addView(sheetPanel(rows), FrameLayout.LayoutParams(-1, -2))
                    }
                    rebuildSteppers()

                    val sizeAndLabels =
                        sheetPanel(
                            listOf(
                                sameAsHomeSlider(
                                    title = getString(sizeChoice.title),
                                    values = sizeChoice.values,
                                    homeValue = "home",
                                    initial = sizeIdx,
                                    ownStart =
                                        sizeChoice.values.indexOf(looks.int("iconSize").toString()).coerceAtLeast(1),
                                    homeText = "${looks.int("iconSize")} dp",
                                    readout = { sizeName(sizeChoice, it) },
                                    note = sizeHint,
                                ) { i ->
                                    sizeIdx = i
                                    dockIconSize = sizeChoice.values[i].toIntOrNull() ?: looks.int("iconSize")
                                    fitDock()
                                    preview.invalidate()
                                },
                                // Off, the home screen's size ("on") or its own, as folder labels.
                                sameAsHomeSlider(
                                    title = getString(labelsChoice.title),
                                    values = labelsChoice.values,
                                    homeValue = "on",
                                    initial = labelsChoice.values.indexOf(labelsVal).coerceAtLeast(0),
                                    ownStart =
                                        labelsChoice.values.indexOf(looks.int("labelSize").toString()).coerceAtLeast(2),
                                    offValue = "off",
                                    homeText = "${looks.int("labelSize")} sp",
                                    readout = { dockLabelName(labelsChoice, labelsChoice.values[it]) },
                                ) { i ->
                                    labelsVal = labelsChoice.values[i]
                                    preview.invalidate()
                                },
                            ),
                        )

                    val layoutTab =
                        LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(steppersHolder, LinearLayout.LayoutParams(-1, -2))
                            addView(
                                sizeAndLabels,
                                LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() },
                            )
                        }

                    val paddingTab =
                        sheetPanel(
                            listOf(
                                sheetSlider(
                                    getString(R.string.padding_sides),
                                    "$padX dp",
                                    DOCK_PAD_X_STEPS.lastIndex,
                                    DOCK_PAD_X_STEPS.indexOf(padX).coerceAtLeast(0),
                                ) { i, valView ->
                                    padX = DOCK_PAD_X_STEPS[i]
                                    valView.text = "$padX dp"
                                    fitDock()
                                    preview.invalidate()
                                },
                                sheetSlider(
                                    getString(R.string.padding_top_bottom),
                                    "$padY dp",
                                    DOCK_PAD_Y_STEPS.lastIndex,
                                    DOCK_PAD_Y_STEPS.indexOf(padY).coerceAtLeast(0),
                                ) { i, valView ->
                                    padY = DOCK_PAD_Y_STEPS[i]
                                    valView.text = "$padY dp"
                                    fitDock()
                                    preview.invalidate()
                                },
                            ),
                        )

                    val tabsHolder = FrameLayout(this)
                    val deckHolder = FrameLayout(this)

                    lateinit var rebuildTabs: () -> Unit
                    rebuildTabs = {
                        tabsHolder.removeAllViews()
                        tabsHolder.addView(
                            sheetTabs(
                                listOf(getString(R.string.sec_layout), getString(R.string.sheet_tab_padding)),
                                tab,
                            ) { next ->
                                tab = next
                                preview.invalidate()
                                rebuildTabs()
                            },
                            FrameLayout.LayoutParams(-1, -2),
                        )
                        (layoutTab.parent as? android.view.ViewGroup)?.removeView(layoutTab)
                        (paddingTab.parent as? android.view.ViewGroup)?.removeView(paddingTab)
                        deckHolder.removeAllViews()
                        deckHolder.addView(
                            sheetTabDeck(listOf(layoutTab, paddingTab), tab),
                            FrameLayout.LayoutParams(-1, -2),
                        )
                    }
                    rebuildTabs()

                    compositeSheet(
                        R.string.sheet_dock_icons,
                        sheetBody(sheetPreviewStage(preview, wallpaper = true), tabsHolder, deckHolder),
                        staged = true,
                    ) {
                        applyChoice(colsChoice, dockCols.toString())
                        applyChoice(pagesChoice, dockPages.toString())
                        applyChoice(sizeChoice, sizeChoice.values[sizeIdx])
                        applyChoice(labelsChoice, labelsVal)
                        applyChoice(padChoice, "${padX}x$padY")
                        store.edit {
                            data.putInt(
                                dev.vulcanlauncher.model.DEFAULT_DOCK_PAGE,
                                defaultDock.coerceIn(0, maxOf(0, dockPages - 1)),
                            )
                        }
                        dev.vulcanlauncher.MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.stale = true
                        changed()
                    }
                }
            },
    )
}

// ---- 13. Dock: Background ----

fun SettingsActivity.dockBackgroundRow(): View {
    val bgChoice = choiceOf("dockBg")!!
    val colorChoice = choiceOf("dockColor")!!
    val alphaChoice = choiceOf("dockAlpha")!!
    val shadowChoice = choiceOf("dockShadow")!!

    val enabled = looks.dockOn
    val curBgKey = looks[bgChoice]
    val curBg = DockBg.of(curBgKey)
    val curColor = looks[colorChoice]
    val curAlpha = looks.int("dockAlpha")
    val curShadow = looks.on("dockShadow")
    val shape = shapePath(looks.str("shape"), Rect(0, 0, 100, 100))

    val summary =
        if (!enabled) {
            getString(R.string.dock_off_unused)
        } else {
            buildString {
                append(valueName(bgChoice))
                if (curBg.usesAlpha) append(" · $curAlpha%")
            }
        }

    fun dockStyleGraphic(
        bg: DockBg,
        colorVal: String,
        alphaPct: Int,
        shadowOn: Boolean,
        wDp: Float,
        hDp: Float,
        icons: Boolean = true,
    ): Drawable =
        canvasDrawable(wDp, hDp) { c, w, h ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            drawDuskBg(c, w, h, 6 * dp, p)
            val barH = h * 0.44f
            val sidePad = if (bg.floats) 4 * dp else 0f
            val top = h - barH - (if (bg.floats) 4 * dp else 0f)
            val barRect = RectF(sidePad, top, w - sidePad, top + barH)
            drawDockBar(c, barRect, bg, colorVal, alphaPct, shadowOn, p)
            // The row's own thumbnail is the bar alone, so it doesn't look like Icons & padding above it; with no
            // background there's no bar to show, so None is the icons straight on the wallpaper.
            if (!icons && bg != DockBg.NONE) return@canvasDrawable
            val count = 4
            val step = (barRect.width() - 6 * dp) / count
            val iconS = minOf(step * 0.68f, barH * 0.56f)
            for (i in 0 until count) {
                val cx = barRect.left + 3 * dp + step * (i + 0.5f)
                drawScaledShape(c, shape, cx, barRect.centerY(), iconS, SAMPLE_ICON_COLORS[i], p)
            }
        }

    val thumb = dockStyleGraphic(curBg, curColor, curAlpha, curShadow, 44f, 34f, icons = false)

    return thumbRow(
        getString(bgChoice.title),
        summary,
        thumb,
        onClick =
            if (!enabled) null
            else {
                {
                    var bgKey = curBgKey
                    var colorVal = curColor
                    var alphaPct = curAlpha
                    var shadowOn = curShadow

                    val preview =
                        object : View(this) {
                            private val p = Paint(Paint.ANTI_ALIAS_FLAG)
                            private val rect = RectF()

                            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                                setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (84 * dp).roundToInt())
                            }

                            override fun onDraw(canvas: Canvas) {
                                val w = width.toFloat()
                                val h = height.toFloat()
                                val bg = DockBg.of(bgKey)
                                val barH = 52 * dp
                                val sidePad = if (bg.floats) 10 * dp else 0f
                                val top = if (bg.floats) (h - barH) / 2f else h - barH
                                rect.set(sidePad, top, w - sidePad, top + barH)
                                drawDockBar(canvas, rect, bg, colorVal, alphaPct, shadowOn, p)

                                val innerPad = 12 * dp
                                val step = (rect.width() - innerPad * 2) / 5f
                                val iconPx = minOf(step * 0.72f, 30 * dp)
                                for (i in 0 until 5) {
                                    val cx = rect.left + innerPad + step * (i + 0.5f)
                                    drawScaledShape(canvas, shape, cx, rect.centerY(), iconPx, SAMPLE_ICON_COLORS[i], p)
                                }
                            }
                        }

                    val cardsHolder = FrameLayout(this)
                    val controlsHolder = FrameLayout(this)

                    lateinit var rebuildSheet: () -> Unit
                    rebuildSheet = {
                        val bg = DockBg.of(bgKey)
                        val bgIdx = bgChoice.values.indexOf(bgKey).coerceAtLeast(0)
                        val bgLabel = choiceName(bgChoice, bgIdx)

                        val cards =
                            bgChoice.values.mapIndexed { i, key ->
                                VisualCardItem(
                                    label = choiceName(bgChoice, i),
                                    drawable = dockStyleGraphic(DockBg.of(key), colorVal, alphaPct, shadowOn, 48f, 26f),
                                )
                            }
                        cardsHolder.removeAllViews()
                        cardsHolder.addView(
                            visualCardGrid(cards, bgIdx, columns = 3) { i ->
                                bgKey = bgChoice.values[i]
                                preview.invalidate()
                                rebuildSheet()
                            },
                            FrameLayout.LayoutParams(-1, -2),
                        )

                        val alphaDisabledText =
                            if (bg == DockBg.NONE) getString(R.string.dock_shadow_no_bg)
                            else getString(R.string.not_used_by_bg, bgLabel)

                        val alphaControl =
                            LinearLayout(this).apply {
                                orientation = LinearLayout.VERTICAL
                                addView(
                                    sheetSlider(
                                        getString(alphaChoice.title),
                                        if (bg.usesAlpha) "$alphaPct%" else "—",
                                        alphaChoice.values.size - 1,
                                        alphaChoice.values.indexOf(alphaPct.toString()).coerceAtLeast(0),
                                        enabled = bg.usesAlpha,
                                    ) { i, valView ->
                                        alphaPct = alphaChoice.values[i].toInt()
                                        valView.text = choiceName(alphaChoice, i)
                                        preview.invalidate()
                                    },
                                )
                                if (!bg.usesAlpha) addView(disabledNote(alphaDisabledText))
                            }

                        val shadowSummary =
                            when {
                                !bg.castsShadow && bg == DockBg.NONE -> getString(R.string.dock_shadow_no_bg)
                                !bg.castsShadow -> getString(R.string.dock_shadow_housing)
                                else -> null
                            }

                        controlsHolder.removeAllViews()
                        controlsHolder.addView(
                            sheetPanel(
                                listOf(
                                    alphaControl,
                                    colorLinkRow(
                                        colorChoice,
                                        colorVal,
                                        enabled = bg.usesColor,
                                        disabledSummary = getString(R.string.dock_shadow_no_bg),
                                    ) { picked ->
                                        colorVal = picked
                                        preview.invalidate()
                                        rebuildSheet()
                                    },
                                    sheetToggle(
                                        getString(shadowChoice.title),
                                        summary = shadowSummary,
                                        checked = shadowOn,
                                        enabled = bg.castsShadow,
                                    ) { checked ->
                                        shadowOn = checked
                                        preview.invalidate()
                                    },
                                ),
                            ),
                            FrameLayout.LayoutParams(-1, -2),
                        )
                    }
                    rebuildSheet()

                    compositeSheet(
                        R.string.set_dockBg,
                        sheetBody(sheetPreviewStage(preview, wallpaper = true), cardsHolder, controlsHolder),
                        staged = true,
                    ) {
                        applyChoice(bgChoice, bgKey)
                        applyChoice(colorChoice, colorVal)
                        applyChoice(alphaChoice, alphaPct.toString())
                        applyChoice(shadowChoice, if (shadowOn) "on" else "off")
                        changed()
                    }
                }
            },
    )
}
