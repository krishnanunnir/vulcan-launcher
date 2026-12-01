package dev.vulcanlauncher.ui

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import dev.vulcanlauncher.R
import dev.vulcanlauncher.VulcanActivity

/**
 * Dialogs: M3 surface, 28 dp corners and primary-coloured buttons. The scrim is the activity's (see
 * VulcanActivity.dialog). A [sheet] (pickers, forms) slides up from the bottom edge, in thumb reach; confirmations and
 * warnings stay centred (#46).
 */
@Suppress("DEPRECATION") // SOFT_INPUT_ADJUST_RESIZE / setDecorFitsSystemWindows / navigationBarColor support API 26-36+
fun VulcanActivity.styleDialog(d: AlertDialog, sheet: Boolean = false) {
    var topInset = window?.decorView?.currentWindowInsets()?.top ?: 0
    val padTop = (20 * dp).toInt()
    val padBottom = (8 * dp).toInt()
    d.window?.apply {
        setSoftInputMode(
            (attributes.softInputMode and android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE) or
                android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
        )
        if (sheet) {
            // As Launcher3's sheets: 28 dp top corners, a 32×4 dp handle, the surface running on under the navigation
            // bar.
            val r = 28 * dp
            val handle =
                GradientDrawable().apply {
                    setColor(m3.onSurface and 0x00FFFFFF or 0x66000000)
                    cornerRadius = 2 * dp
                }
            setBackgroundDrawable(
                android.graphics.drawable
                    .LayerDrawable(
                        arrayOf(
                            GradientDrawable().apply {
                                setColor(m3.surfaceHigh)
                                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                            },
                            handle,
                        ),
                    )
                    .apply {
                        paddingMode = android.graphics.drawable.LayerDrawable.PADDING_MODE_STACK
                        setLayerGravity(1, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                        setLayerSize(1, (32 * dp).toInt(), (4 * dp).toInt())
                        setLayerInsetTop(1, (16 * dp).toInt())
                    },
            )
            setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            val maxW = (640 * dp).toInt()
            // M3's 640 dp cap: a tablet's sheet doesn't stretch edge to edge.
            setLayout(
                sheetWidthPx(windowBounds().first, maxW),
                android.view.WindowManager.LayoutParams.WRAP_CONTENT,
            )
            setWindowAnimations(android.R.style.Animation_InputMethod)
            decorView.setPadding(0, padTop, 0, padBottom)
            // ponytail: before Android 11 the sheet stops above the navigation bar; setFitInsetsTypes needs API 30.
            if (Build.VERSION.SDK_INT >= 30) {
                attributes = attributes.apply {
                    fitInsetsTypes = 0
                    layoutInDisplayCutoutMode =
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
                setDecorFitsSystemWindows(false)
                navigationBarColor = Color.TRANSPARENT
                val lightNav = onColor(m3.surfaceHigh) != Color.WHITE
                insetsController?.setSystemBarsAppearance(
                    if (lightNav) android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0,
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                )
                // The keyboard still lifts the sheet: it's padded by whichever is taller, the navigation bar or the
                // keyboard.
                // The keyboard's pad lays the sheet out once more in its old, shorter frame before the window grows. A
                // short
                // sheet's content is squeezed to 0 there, which drops its focus (View.sizeChange): the field being
                // typed in
                // lost it, and Backspace with it (an app's Edit in a folder). It gets it back once it has a size again.
                var refocus: View? = null
                decorView.viewTreeObserver.addOnGlobalLayoutListener {
                    refocus
                        ?.takeIf { it.height > 0 }
                        ?.let { f ->
                            refocus = null
                            if (f.isAttachedToWindow && !f.isFocused) f.requestFocus()
                        }
                }
                decorView.setOnApplyWindowInsetsListener { v, insets ->
                    refocus = v.findFocus() ?: refocus
                    val barAndCutout = readWindowInsets(insets, includeIme = false)
                    val bottomAndIme = readWindowInsets(insets, includeIme = true)
                    topInset =
                        maxOf(barAndCutout.top, this@styleDialog.window?.decorView?.currentWindowInsets()?.top ?: 0)
                    val (boundsW, _) = windowBounds()
                    val sheetW = sheetWidthPx(boundsW, maxW)
                    if (attributes.width != sheetW) {
                        setLayout(sheetW, android.view.WindowManager.LayoutParams.WRAP_CONTENT)
                    }
                    val (padL, padR) = centeredSheetSideInsets(boundsW, sheetW, barAndCutout.left, barAndCutout.right)
                    v.setPadding(padL, padTop, padR, padBottom + bottomAndIme.bottom)
                    insets
                }
            } else if (Build.VERSION.SDK_INT >= 28) {
                attributes = attributes.apply {
                    layoutInDisplayCutoutMode =
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            // Drag the sheet down by its top (handle, title) to close it, as Launcher3's; lists and fields keep their
            // touches. Taps outside the sheet fall through so Dialog.onTouchEvent cancels it.
            var y0 = 0f
            var dragging = false
            var velocity: android.view.VelocityTracker? = null
            decorView.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (e.x < 0 || e.x > v.width || e.y < 0 || e.y > v.height) return@setOnTouchListener false
                        v.animate().cancel()
                        dragging = true
                        y0 = e.rawY - v.translationY
                        velocity?.recycle()
                        velocity =
                            android.view.VelocityTracker.obtain().also { vt ->
                                val raw = MotionEvent.obtain(e).apply { setLocation(e.rawX, e.rawY) }
                                vt.addMovement(raw)
                                raw.recycle()
                            }
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!dragging) return@setOnTouchListener false
                        val raw = MotionEvent.obtain(e).apply { setLocation(e.rawX, e.rawY) }
                        velocity?.addMovement(raw)
                        raw.recycle()
                        v.translationY = (e.rawY - y0).coerceAtLeast(0f)
                        true
                    }
                    MotionEvent.ACTION_UP,
                    MotionEvent.ACTION_CANCEL -> {
                        if (!dragging) return@setOnTouchListener false
                        dragging = false
                        val vy =
                            velocity?.run {
                                computeCurrentVelocity(1000)
                                yVelocity.also {
                                    recycle()
                                    velocity = null
                                }
                            } ?: 0f
                        val dismiss =
                            e.actionMasked == MotionEvent.ACTION_UP &&
                                (v.translationY > v.height / 4f || (v.translationY > 16 * dp && vy > 800 * dp))
                        if (dismiss)
                            v.animate()
                                .translationY(v.height.toFloat())
                                .setDuration(150)
                                .withEndAction { d.cancel() }
                                .start()
                        else v.animate().translationY(0f).setDuration(200).start()
                        true
                    }
                    else -> dragging
                }
            }
        } else
            setBackgroundDrawable(
                InsetDrawable(
                    rounded(m3.surfaceHigh, 28 * dp),
                    (24 * dp).toInt(),
                    (24 * dp).toInt(),
                    (24 * dp).toInt(),
                    (24 * dp).toInt(),
                ),
            )
    }
    val maxHeight: (() -> Int?)? =
        if (sheet) {
            {
                val (_, boundsH) = windowBounds()
                val dec = d.window?.decorView
                if (boundsH > 0 && dec != null) {
                    sheetMaxContentHeight(boundsH, topInset, dec.paddingTop, dec.paddingBottom)
                } else {
                    null
                }
            }
        } else {
            null
        }
    wrapDialogContent(d, maxHeight)
    for (b in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) d.getButton(
            b,
        )
        ?.apply {
            // An accent the user made unreadable here must not hide the way back (Reset, Cancel).
            setTextColor(if (contrast(m3.primary, m3.surfaceHigh) >= 3) m3.primary else m3.onSurface)
            isAllCaps = false
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
    // A list's checked radio or box in the switch-on colour: the dialog theme's colorAccent is fixed (themes.xml), so
    // a custom accent or "Your colour" didn't reach it. Unreadable on this surface, it falls back to ink, as the
    // buttons.
    val checked = if (contrast(m3.on, m3.surfaceHigh) >= 3) m3.on else m3.onSurface
    val tint =
        android.content.res.ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(checked, m3.onSurfaceVariant),
        )
    d.listView?.setOnHierarchyChangeListener(
        object : android.view.ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View, child: View) {
                (child as? android.widget.CheckedTextView)?.checkMarkTintList = tint
            }

            override fun onChildViewRemoved(parent: View, child: View) {}
        },
    )
}

/**
 * Wraps the dialog's internal panel so AlertDialogLayout never crushes its zero-minHeight button bar below the measured
 * button height, and optionally caps height below status bars and cutouts on edge-to-edge sheets.
 */
private fun wrapDialogContent(d: AlertDialog, maxContentHeight: (() -> Int?)?) {
    val content = d.findViewById<android.view.ViewGroup>(android.R.id.content) ?: return
    if (content.childCount != 1) return
    val panel = content.getChildAt(0)
    if (panel is SheetFrame) return
    val buttonPanel = findButtonPanel(d)
    val panelLp = panel.layoutParams ?: android.widget.FrameLayout.LayoutParams(-1, -2)
    content.removeViewAt(0)
    val wrapper = SheetFrame(content.context, panel, buttonPanel, maxContentHeight).apply { addView(panel, panelLp) }
    content.addView(wrapper, android.widget.FrameLayout.LayoutParams(-1, -2))
}

private fun findButtonPanel(d: AlertDialog): View? {
    val sample =
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)
            .firstNotNullOfOrNull { d.getButton(it)?.takeIf { b -> b.visibility != View.GONE } } ?: return null
    val bar = sample.parent as? View ?: return null
    return (bar.parent as? android.widget.ScrollView) ?: bar
}

private class SheetFrame(
    context: android.content.Context,
    private val panel: View,
    private val buttonPanel: View?,
    private val maxContentHeight: (() -> Int?)?,
) : android.widget.FrameLayout(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wSize = MeasureSpec.getSize(widthMeasureSpec)
        val wMode = MeasureSpec.getMode(widthMeasureSpec)
        val bp = buttonPanel?.takeIf { it.visibility != View.GONE }
        if (bp != null && wSize > 0) {
            val availW = maxOf(0, wSize - panel.paddingLeft - panel.paddingRight)
            val bpWMode = if (wMode == MeasureSpec.EXACTLY) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST
            bp.minimumHeight = 0
            bp.measure(
                MeasureSpec.makeMeasureSpec(availW, bpWMode),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            )
            bp.minimumHeight = bp.measuredHeight
        }
        val cap = maxContentHeight?.invoke()
        val constrainedH =
            if (cap != null) {
                val hMode = MeasureSpec.getMode(heightMeasureSpec)
                val hSize = MeasureSpec.getSize(heightMeasureSpec)
                val minH = bp?.measuredHeight ?: 0
                val bounded = maxOf(minH, if (hMode == MeasureSpec.UNSPECIFIED) cap else minOf(hSize, cap))
                MeasureSpec.makeMeasureSpec(
                    bounded,
                    if (hMode == MeasureSpec.EXACTLY) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST,
                )
            } else {
                heightMeasureSpec
            }
        super.onMeasure(widthMeasureSpec, constrainedH)
    }
}
