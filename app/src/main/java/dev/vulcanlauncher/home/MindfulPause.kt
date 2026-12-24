package dev.vulcanlauncher.home

import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import dev.vulcanlauncher.FocusTileService
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.ui.Palette
import dev.vulcanlauncher.ui.text
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/** Toggles Focus Mode, persists it, updates the Quick Settings tile, and refreshes home, drawer and Glance. */
fun MainActivity.toggleFocusMode() {
    val current = store.mindfulConfig()
    val next = current.copy(focusActive = !current.focusActive)
    store.saveMindfulConfig(next)
    toast(if (next.focusActive) R.string.focus_mode_on else R.string.focus_mode_off)
    requestFocusTileSync(this)
    refreshForFocusMode()
}

/** Re-renders home, drawer, Glance and Now after Focus Mode changes (from a gesture, settings, or the QS tile). */
fun MainActivity.refreshForFocusMode() {
    render()
    drawerOrNull?.refresh()
    glance.update()
    nowAhead.prepare()
}

/** Asks Android to refresh the Vulcan Focus Quick Settings tile state if the user added it. */
fun requestFocusTileSync(context: Context) {
    runCatching {
        TileService.requestListeningState(context, ComponentName(context, FocusTileService::class.java))
    }
}

/**
 * Shows a calm centered Appliance countdown dialog before launching a paused or focus-restricted app. Displays the
 * app's local daily open count and unlocks "Open anyway" once the pause finishes.
 */
fun MainActivity.showMindfulPause(app: App, anchor: View?) {
    val cfg = store.mindfulConfig()
    val delaySec = cfg.delaySec.coerceIn(3, 10)
    val openedToday = store.dailyLaunches(app.key)
    val label = repo.label(app)

    val ring = CountdownRingView(this, m3, dp, delaySec)
    val iconView =
        ImageView(this).apply {
            setImageDrawable(repo.icon(app))
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.25f) })
        }
    val countText =
        if (openedToday <= 0) getString(R.string.mindful_first_today)
        else resources.getQuantityString(R.plurals.mindful_opened_today, openedToday, openedToday)
    val detailText =
        if (cfg.focusActive && app.key in cfg.focusApps) {
            "$countText · ${getString(R.string.mindful_focus_active_badge)}"
        } else countText

    val pad = (24 * dp).toInt()
    val content =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(pad, pad, pad, (8 * dp).toInt())
            addView(
                iconView,
                LinearLayout.LayoutParams((44 * dp).toInt(), (44 * dp).toInt()).apply {
                    bottomMargin = (10 * dp).toInt()
                },
            )
            addView(
                text(getString(R.string.mindful_pause_heading, label), 18f, m3.onSurface, medium = true).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                },
            )
            addView(
                text(detailText, 13f, m3.onSurfaceVariant).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, (4 * dp).toInt(), 0, (18 * dp).toInt())
                },
            )
            addView(ring, LinearLayout.LayoutParams((96 * dp).toInt(), (96 * dp).toInt()))
            addView(
                text(getString(R.string.mindful_breathe_prompt), 13f, m3.onSurfaceVariant).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, (14 * dp).toInt(), 0, 0)
                },
            )
        }

    var animator: ValueAnimator? = null
    val d =
        dialog()
            .setView(content)
            .setNegativeButton(R.string.mindful_stay_here, null)
            .setPositiveButton(R.string.mindful_open_anyway) { _, _ -> launch(app, anchor, skipPause = true) }
            .create()
    d.setOnShowListener {
        val openBtn = d.getButton(AlertDialog.BUTTON_POSITIVE)
        openBtn.isEnabled = false
        openBtn.alpha = 0.38f
        animator =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = delaySec * 1000L
                interpolator = LinearInterpolator()
                addUpdateListener { a ->
                    val p = a.animatedValue as Float
                    ring.progress = p
                    val left = ceil((1f - p) * delaySec).toInt().coerceAtLeast(0)
                    ring.secondsLeft = left
                    if (p >= 1f) {
                        openBtn.isEnabled = true
                        openBtn.alpha = 1f
                    }
                }
                start()
            }
    }
    d.setOnDismissListener {
        animator?.cancel()
        animator = null
    }
    d.show()
}

private class CountdownRingView(
    context: Context,
    private val m3: Palette,
    private val dp: Float,
    totalSeconds: Int,
) : View(context) {
    var progress: Float = 0f
        set(v) {
            field = v.coerceIn(0f, 1f)
            invalidate()
        }

    var secondsLeft: Int = totalSeconds
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    private val trackPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = m3.well
            style = Paint.Style.STROKE
            strokeWidth = 6f * dp
        }
    private val progressPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = m3.onSurface
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 6f * dp
        }
    private val signalDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = m3.signal }
    private val textPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = m3.onSurface
            textSize = 28f * dp
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
    private val oval = RectF()

    override fun onDraw(canvas: Canvas) {
        val pad = 8f * dp
        oval.set(pad, pad, width - pad, height - pad)
        val cx = oval.centerX()
        val cy = oval.centerY()
        val r = oval.width() / 2f

        canvas.drawOval(oval, trackPaint)
        val sweep = 360f * progress
        if (sweep > 0f) {
            canvas.drawArc(oval, -90f, sweep, false, progressPaint)
        }
        // One Signal Rule: a single 6 dp signal dot rides the leading tip while counting down.
        if (progress < 1f) {
            val rad = (-90.0 + sweep) * PI / 180.0
            canvas.drawCircle(cx + r * cos(rad).toFloat(), cy + r * sin(rad).toFloat(), 3.5f * dp, signalDot)
        }

        val label = if (secondsLeft > 0) secondsLeft.toString() else "✓"
        val y = cy - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(label, cx, y, textPaint)
    }
}
