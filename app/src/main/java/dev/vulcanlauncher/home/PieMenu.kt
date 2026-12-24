package dev.vulcanlauncher.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.drawer.EASE
import dev.vulcanlauncher.model.ACTION_SYMBOLS
import dev.vulcanlauncher.model.actionName
import dev.vulcanlauncher.model.pieCenter
import dev.vulcanlauncher.model.pieHitSlot
import dev.vulcanlauncher.model.pieSlotCenter
import dev.vulcanlauncher.model.resolvePieSlots
import dev.vulcanlauncher.model.urlAction
import dev.vulcanlauncher.model.urlLabel
import dev.vulcanlauncher.settings.PIE_MENU_PAGE
import dev.vulcanlauncher.showSettings
import dev.vulcanlauncher.ui.Palette
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private class PieEntry(val code: String, val label: String, val icon: Drawable?)

/** Opens the one-handed Appliance radial Pie quick-launch menu over home. */
fun MainActivity.showPieMenu(anchorX: Float = Float.NaN, anchorY: Float = Float.NaN) {
    drawerOrNull?.hide(animate = false)
    val config = store.pieConfig()
    val counts = launches()
    val hidden = repo.spaces.hidden
    val frequentKeys =
        repo.apps.values
            .filter { repo.spaces.shows(it, dev.vulcanlauncher.model.Surface.SUGGEST, hidden) }
            .sortedWith(
                compareByDescending<dev.vulcanlauncher.model.App> { counts.optInt(it.key) }.thenBy { repo.label(it) },
            )
            .map { it.key }
    val codes = resolvePieSlots(config, frequentKeys)
    val entries = codes.map { code -> resolvePieEntry(code) }

    val startX = if (!anchorX.isNaN() && anchorX > 0f) anchorX else root.width / 2f
    val startY = if (!anchorY.isNaN() && anchorY > 0f) anchorY else root.height * 0.62f

    val container = FrameLayout(this)
    val pieView =
        PieMenuView(this, m3, dp, entries, startX, startY, insets.top.toFloat(), insets.bottom.toFloat()) { chosen ->
            closeOverlay(animate = true)
            if (chosen != null && chosen.code.isNotEmpty() && chosen.code != "none") {
                homeMenus.perform(chosen.code)
            }
        }
    container.addView(pieView, FrameLayout.LayoutParams(-1, -1))

    // Quiet edit pill near the bottom so the user can configure slots without hunting through Settings.
    val editPill =
        text(getString(R.string.pie_edit), 12f, m3.onSurface, medium = true).apply {
            val hp = (14 * dp).toInt()
            val vp = (8 * dp).toInt()
            setPadding(hp, vp, hp, vp)
            background =
                pressable(
                    rounded(m3.raised, 18 * dp, stroke = m3.outlineVariant, strokeWidth = maxOf(1f, dp / 2)),
                    18 * dp,
                )
            elevation = 4 * dp
            setOnClickListener {
                closeOverlay(animate = false)
                showSettings(PIE_MENU_PAGE)
            }
        }
    container.addView(
        editPill,
        FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = insets.bottom + (24 * dp).toInt()
        },
    )

    val exit: ((() -> Unit) -> Unit) = { done ->
        container.animate().alpha(0f).setDuration(120).setInterpolator(EASE).withEndAction(done).start()
    }
    showOverlay(Overlay(OverlayKind.PIE, container, exit = exit, coversTop = false))
    container.alpha = 0f
    pieView.scaleX = 0.86f
    pieView.scaleY = 0.86f
    container.animate().alpha(1f).setDuration(130).setInterpolator(EASE).start()
    pieView.animate().scaleX(1f).scaleY(1f).setDuration(150).setInterpolator(EASE).start()
}

private fun MainActivity.resolvePieEntry(code: String): PieEntry {
    if (code.isEmpty() || code == "none") return PieEntry("", "", null)
    return when {
        code.startsWith("app:") -> {
            val app = repo.app(code.removePrefix("app:"))
            if (app != null) PieEntry(code, repo.label(app), repo.icon(app))
            else PieEntry(code, getString(R.string.action_app_fallback), symbol("apps", m3.onSurfaceVariant, 24f))
        }
        code.startsWith("shortcut:") -> {
            val sc = repo.shortcutOf(code)
            val label = sc?.shortLabel?.toString()?.takeIf { it.isNotBlank() } ?: getString(R.string.app_shortcut)
            val icon = sc?.let { repo.shortcutIcon(it) } ?: symbol("link", m3.onSurfaceVariant, 24f)
            PieEntry(code, label, icon)
        }
        code.startsWith("url:") -> {
            val label = urlAction(code)?.let(::urlLabel) ?: getString(R.string.open_website_item)
            PieEntry(code, label, symbol("globe", m3.onSurfaceVariant, 24f))
        }
        else -> {
            val sym = ACTION_SYMBOLS[code] ?: "sparkle"
            PieEntry(code, actionName(code, repo::appLabel), symbol(sym, m3.onSurface, 24f))
        }
    }
}

@SuppressLint("ViewConstructor")
private class PieMenuView(
    context: Context,
    private val m3: Palette,
    private val dp: Float,
    private val entries: List<PieEntry>,
    private val rawAnchorX: Float,
    private val rawAnchorY: Float,
    private val topInset: Float,
    private val bottomInset: Float,
    private val onFinish: (PieEntry?) -> Unit,
) : View(context) {
    private val outerRadius = 128f * dp
    private val ringRadius = 86f * dp
    private val innerRadius = 42f * dp
    private val iconBasePx = (40f * dp).roundToInt()
    private val edgeMargin = 16f * dp

    private var cx = 0f
    private var cy = 0f
    private var selected = -1
    private var activePointerDown = false

    private val scrimPaint = Paint().apply { color = 0x59000000 }
    private val shadowPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (m3.dark) 0x66000000 else 0x26000000
        }
    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = m3.raised }
    private val rimPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = maxOf(1f, dp)
        }
    private val wellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = m3.well }
    private val dividerPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = m3.outlineVariant
            strokeWidth = maxOf(1f, dp * 0.6f)
        }
    private val activeSlotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = m3.surfaceHigh }
    private val signalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = m3.signal }
    private val labelPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = m3.onSurface
            textSize = 11f * dp
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.06f
        }
    private val hintPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = m3.onSurfaceVariant
            textSize = 10f * dp
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.1f
        }

    init {
        isClickable = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val (x, y) =
            pieCenter(
                rawAnchorX,
                rawAnchorY,
                w.toFloat(),
                h.toFloat(),
                outerRadius,
                edgeMargin,
                topInset,
                bottomInset + 64f * dp,
            )
        cx = x
        cy = y
        pivotX = cx
        pivotY = cy
        rimPaint.shader =
            LinearGradient(
                cx,
                cy - outerRadius,
                cx,
                cy + outerRadius,
                if (m3.dark) 0x26FFFFFF else 0xCCFFFFFF.toInt(),
                if (m3.dark) 0x55000000 else 0x24000000,
                Shader.TileMode.CLAMP,
            )
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
        if (cx == 0f && cy == 0f) return

        // Soft Appliance housing lift shadow + raised circular face + 1 dp top-lit rim.
        canvas.drawCircle(cx, cy + 4f * dp, outerRadius + 2f * dp, shadowPaint)
        canvas.drawCircle(cx, cy, outerRadius, facePaint)
        canvas.drawCircle(cx, cy, outerRadius - rimPaint.strokeWidth / 2f, rimPaint)

        // Subtle radial spokes separating slots between inner well and outer rim.
        val count = entries.size
        if (count > 0) {
            val sector = (2.0 * PI) / count
            for (i in 0 until count) {
                val a = -PI / 2.0 + sector * (i - 0.5)
                val cosA = cos(a).toFloat()
                val sinA = sin(a).toFloat()
                canvas.drawLine(
                    cx + innerRadius * cosA,
                    cy + innerRadius * sinA,
                    cx + (outerRadius - 6f * dp) * cosA,
                    cy + (outerRadius - 6f * dp) * sinA,
                    dividerPaint,
                )
            }
        }

        // Recessed center well.
        canvas.drawCircle(cx, cy, innerRadius, wellPaint)
        canvas.drawCircle(cx, cy, innerRadius, dividerPaint)

        // Slot icons and active indicator.
        entries.forEachIndexed { idx, entry ->
            val (sx, sy) = pieSlotCenter(cx, cy, ringRadius, idx, count)
            val isSelected = idx == selected && entry.code.isNotEmpty()
            if (isSelected) {
                canvas.drawCircle(sx, sy, 28f * dp, activeSlotPaint)
                // One Signal Rule: a single 6 dp signal dot on the inner well rim pointing toward the active slice.
                val angle = -PI / 2.0 + (2.0 * PI * idx / count)
                val dotR = innerRadius - 7f * dp
                canvas.drawCircle(
                    cx + dotR * cos(angle).toFloat(),
                    cy + dotR * sin(angle).toFloat(),
                    3f * dp,
                    signalPaint,
                )
            }
            val icon = entry.icon ?: return@forEachIndexed
            val size = if (isSelected) (iconBasePx * 1.14f).roundToInt() else iconBasePx
            val half = size / 2
            icon.setBounds(
                (sx - half).roundToInt(),
                (sy - half).roundToInt(),
                (sx + half).roundToInt(),
                (sy + half).roundToInt(),
            )
            icon.draw(canvas)
        }

        // Center printed legend: active slot's label, or quiet "PIE" hint when resting in the center.
        val activeEntry = entries.getOrNull(selected)?.takeIf { it.code.isNotEmpty() }
        val maxTextW = innerRadius * 1.65f
        val textY = cy - (labelPaint.descent() + labelPaint.ascent()) / 2f
        if (activeEntry != null) {
            val ellipsized = TextUtils.ellipsize(activeEntry.label, labelPaint, maxTextW, TextUtils.TruncateAt.END)
            canvas.drawText(ellipsized, 0, ellipsized.length, cx, textY, labelPaint)
        } else {
            val hint = context.getString(R.string.pie_center_hint).uppercase()
            val ellipsized = TextUtils.ellipsize(hint, hintPaint, maxTextW, TextUtils.TruncateAt.END)
            canvas.drawText(ellipsized, 0, ellipsized.length, cx, textY, hintPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val dx = event.x - cx
        val dy = event.y - cy
        val maxHit = outerRadius + 28f * dp
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (hypot(dx, dy) > maxHit) {
                    onFinish(null)
                    return true
                }
                activePointerDown = true
                updateSelection(pieHitSlot(dx, dy, innerRadius * 0.72f, maxHit, entries.size))
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (activePointerDown) {
                    updateSelection(pieHitSlot(dx, dy, innerRadius * 0.72f, maxHit, entries.size))
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!activePointerDown) return true
                activePointerDown = false
                val hit = pieHitSlot(dx, dy, innerRadius * 0.72f, maxHit, entries.size)
                val chosen = entries.getOrNull(hit)?.takeIf { it.code.isNotEmpty() }
                onFinish(chosen)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                activePointerDown = false
                selected = -1
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateSelection(next: Int) {
        if (next != selected) {
            selected = next
            if (next >= 0 && entries.getOrNull(next)?.code?.isNotEmpty() == true) tick()
            invalidate()
        }
    }
}
