package dev.vulcanlauncher.ui

import android.app.AlertDialog
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import dev.vulcanlauncher.R
import dev.vulcanlauncher.VulcanActivity

/**
 * Dialogs: M3 surface, 28 dp corners and primary-coloured buttons. The scrim is the activity's (see
 * VulcanActivity.dialog). A [sheet] (pickers, forms) slides up from the bottom edge, in thumb reach; confirmations and
 * warnings stay centred (#46).
 */
fun VulcanActivity.styleDialog(d: AlertDialog, sheet: Boolean = false) {
    d.window?.apply {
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
                        setLayerGravity(1, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                        setLayerSize(1, (32 * dp).toInt(), (4 * dp).toInt())
                        setLayerInsetTop(1, (16 * dp).toInt())
                    },
            )
            setGravity(Gravity.BOTTOM)
            // M3's 640 dp cap: a tablet's sheet doesn't stretch edge to edge.
            setLayout(
                minOf(resources.displayMetrics.widthPixels, (640 * dp).toInt()),
                android.view.WindowManager.LayoutParams.WRAP_CONTENT,
            )
            setWindowAnimations(android.R.style.Animation_InputMethod)
            val pad = (8 * dp).toInt()
            decorView.setPadding(0, (20 * dp).toInt(), 0, pad)
            // ponytail: before Android 11 the sheet stops above the navigation bar; setFitInsetsTypes needs API 30.
            if (Build.VERSION.SDK_INT >= 30) {
                setDecorFitsSystemWindows(false)
                // Fit the top edge to the status bar so tall sheets never draw behind it, while leaving the bottom
                // edge unfitted so the sheet surface runs under the navigation bar on Android 15–17 (#148).
                attributes = attributes.apply {
                    fitInsetsTypes = android.view.WindowInsets.Type.statusBars()
                    fitInsetsSides = android.view.WindowInsets.Side.TOP
                    isFitInsetsIgnoringVisibility = true
                }
                // Without this flag the system paints its own opaque black bar over the sheet's bottom, cutting off
                // its buttons (Android 17, #148); with it the bar stays transparent over the sheet.
                addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                navigationBarColor = Color.TRANSPARENT
                isNavigationBarContrastEnforced = false
                val lightNav = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                val darkSurface = onColor(m3.surfaceHigh) == Color.WHITE
                insetsController?.setSystemBarsAppearance(if (darkSurface) 0 else lightNav, lightNav)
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
                    val s = v.systemInsets(insets)
                    v.setPadding(s.left, v.paddingTop, s.right, pad + s.bottom)
                    insets
                }
            }
            // Drag the sheet down by its top (handle, title) to close it, as Launcher3's; lists and fields keep their
            // touches. Taps outside the sheet fall through so Dialog.onTouchEvent cancels it.
            var y0 = 0f
            var dragging = false
            var velocity: android.view.VelocityTracker? = null
            decorView.addOnAttachStateChangeListener(
                object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {}

                    override fun onViewDetachedFromWindow(v: View) {
                        dragging = false
                        velocity?.recycle()
                        velocity = null
                    }
                },
            )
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
                                .withEndAction { if (d.isShowing && !isFinishing && !isDestroyed) d.cancel() }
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
    for (b in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) d.getButton(
            b,
        )
        ?.apply {
            // An accent the user made unreadable here must not hide the way back (Reset, Cancel).
            val btnInk = if (contrast(m3.primary, m3.surfaceHigh) >= 3) m3.primary else m3.onSurface
            setTextColor(btnInk)
            // Replace platform button background so TV/D-pad focus uses our readable stroke instead of a solid white
            // pill; restore horizontal padding and spacing that the platform InsetDrawable previously supplied.
            background = pressable(null, 20 * dp, btnInk)
            setPaddingRelative((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            minWidth = (64 * dp).toInt()
            minHeight = (48 * dp).toInt()
            if (b == AlertDialog.BUTTON_POSITIVE) {
                (layoutParams as? android.widget.LinearLayout.LayoutParams)?.let { lp ->
                    lp.marginStart = (8 * dp).toInt()
                    layoutParams = lp
                }
            }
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
 * Edge-to-edge system bar styling for full-screen dialogs (such as [dev.vulcanlauncher.settings.PersonaProfile]): keeps
 * status and navigation bars visible, transparent over [m3.surface], with matching light/dark icon appearance and no
 * opaque contrast scrim across API 26–37 (#148 pattern).
 */
@Suppress("DEPRECATION")
fun VulcanActivity.styleFullscreenDialog(d: Dialog) {
    d.window?.apply {
        setBackgroundDrawable(ColorDrawable(m3.surface))
        setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        if (Build.VERSION.SDK_INT >= 28) {
            attributes = attributes.apply {
                layoutInDisplayCutoutMode =
                    if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val darkSurface = onColor(m3.surface) == Color.WHITE
        if (Build.VERSION.SDK_INT >= 30) {
            attributes = attributes.apply { fitInsetsTypes = 0 }
            setDecorFitsSystemWindows(false)
            statusBarColor = Color.TRANSPARENT
            navigationBarColor = Color.TRANSPARENT
            isNavigationBarContrastEnforced = false
            isStatusBarContrastEnforced = false
            // Ensure PhoneWindow installs DecorView before querying insetsController.
            decorView
            val light =
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            insetsController?.setSystemBarsAppearance(if (darkSurface) 0 else light, light)
        } else {
            statusBarColor = m3.surface
            navigationBarColor = m3.surface
            if (Build.VERSION.SDK_INT >= 29) {
                isNavigationBarContrastEnforced = false
                isStatusBarContrastEnforced = false
            }
            val nav = if (Build.VERSION.SDK_INT >= 27) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
            decorView.systemUiVisibility = if (darkSurface) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or nav
        }
    }
}
