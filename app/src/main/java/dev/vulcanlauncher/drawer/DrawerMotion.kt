package dev.vulcanlauncher.drawer

import android.view.View
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.home.SCROLL
import dev.vulcanlauncher.home.drawerHomeProgress
import dev.vulcanlauncher.home.glassTint
import dev.vulcanlauncher.ui.semBlur
import dev.vulcanlauncher.ui.semBlurStep
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.viewBlur
import dev.vulcanlauncher.ui.windowBlur
import dev.vulcanlauncher.ui.withAlpha
import kotlin.math.abs
import kotlin.math.exp

/**
 * Whether a released drawer pull ends open: flung up faster than [fling] (px/s, upward positive), or past [threshold]
 * unless flung down. A pull up commits at 30% (Launcher3: 40%), a pull down closes below 70%.
 */
fun drawerOpens(progress: Float, vy: Float, fling: Float, threshold: Float = 0.5f) =
    vy > fling || vy > -fling && progress > threshold

/**
 * Launcher3's swipe-release duration (BaseSwipeDetector.calculateDuration), on an 800 ms base instead of its 1200 for a
 * quicker finish: [v] release speed in px/ms, [remaining] progress left.
 */
fun swipeDuration(v: Float, remaining: Float) =
    maxOf(80L, (800f / maxOf(2f, abs(0.5f * v)) * maxOf(0.2f, remaining)).toLong())

/**
 * Critically-damped spring curve matching the finger's release velocity ([signedSpeed] in progress/sec, positive toward
 * the target) over [durationMs], with zero overshoot and exact endpoints (0 → 0, 1 → 1).
 */
fun swipeSettleCurve(t: Float, initialSlope: Float): Float {
    if (t <= 0f) return 0f
    if (t >= 1f) return 1f
    val omega = 6f
    val s = initialSlope.coerceIn(0f, 12f)
    val f = { x: Float -> 1f - (1f + (omega - s) * x) * exp(-omega * x) }
    val end = f(1f)
    return if (end <= 1e-4f) t else (f(t) / end).coerceIn(0f, 1f)
}

/** Launcher3's release curve (scrollInterpolatorForVelocity): quintic ease-out after a fast fling, else cubic. */
private val SCROLL_CUBIC =
    android.view.animation.Interpolator { t ->
        val u = t - 1
        u * u * u + 1
    }

/** [from]..[to] of [p] as 0..1, clamped (Launcher3's clampToProgress over a linear curve). */
private fun span(p: Float, from: Float, to: Float) = ((p - from) / (to - from)).coerceIn(0f, 1f)

/**
 * Whether opening the drawer hands home over (lifting and fading home's icons out). Opaque drawers always hand over;
 * Glass hands over when neither view blur nor API 31+ RenderEffect blur is active so sharp home icons never ghost
 * behind the translucent tint, leaving only the wallpaper softly visible underneath.
 */
fun drawerUsesHandover(housing: Boolean, glass: Boolean, viewBlur: Boolean, blurOn: Boolean, api: Int): Boolean =
    !housing && (!glass || (!viewBlur && !(api >= 31 && blurOn)))

/** How the drawer opens and closes: following a finger up from home or down from the list, then animating the rest. */
internal class DrawerMotion(private val a: MainActivity, private val d: Drawer) {
    /** How open the drawer is: 0 closed, 1 open. Follows the finger while it's pulled, then animates the rest. */
    var progress = 0f
        private set

    var anim: android.animation.ValueAnimator? = null
    /** Where a running [anim] is heading: true for open. */
    var settlingOpen = false
        private set

    /** A finger is moving the drawer (home's swipe up, or its own pull down). */
    var held = false
        private set

    val closing
        get() = d.visible && anim != null && !settlingOpen

    private var lastBlur = -1
    private var pullBase = 0f
    /** How the drawer comes in (`drawerAnim`): "slide" up with the finger, "zoom" in from a little smaller, "fade". */
    private val entrance = a.looks.str("drawerAnim")

    /**
     * Finger travel that fully opens or closes the drawer (Launcher3's phones: 300 dp; shorter here, so it's quicker).
     */
    private fun travel() = 220 * a.dp

    /**
     * A pull down on the open drawer ([HomeTouch]'s drawer close): [down] px so far, then once more with [end] and the
     * upward velocity [vy] (px/s). Letting go short of 30% of the way down springs it back open.
     */
    fun followClose(down: Float, vy: Float, end: Boolean) {
        if (!held) {
            held = true
            stop()
            // As Launcher3, the keyboard goes as the drag down starts, not once the drawer is gone (#73).
            d.hideKeyboard()
        }
        setProgress(1 - down / travel())
        if (end) {
            held = false
            release(vy, 0.7f)
        }
    }

    /**
     * Opaque panels hand home over, as One UI does: home lifts and fades out as the drawer covers it, so it isn't
     * blurred every frame. Unblurred Glass also hands over so sharp home icons don't ghost behind the tint.
     */
    internal val handover =
        drawerUsesHandover(
            d.housing,
            d.glass,
            a.viewBlur || a.windowBlur,
            a.looks.on("blur"),
            android.os.Build.VERSION.SDK_INT,
        )

    /**
     * The drawer at [p], staged as Launcher3's swipe to all apps on phones but earlier: the sheet rises [travel] with
     * the finger, its background fading in over 5–30% and the apps over 25–60%, while home sinks back and is gone by
     * 30%. Zoom grows it from 92% in place as it fades in; Fade only fades it.
     */
    private fun setProgress(p: Float) {
        progress = p.coerceIn(0f, 1f)
        d.root.visibility = View.VISIBLE
        val slide = entrance != "zoom" && entrance != "fade"
        d.root.alpha =
            when {
                slide -> span(progress, 0.05f, 0.3f)
                entrance == "zoom" -> span(progress, 0f, 0.5f)
                else -> progress
            }
        val apps = if (slide) span(progress, 0.25f, 0.6f) else 1f
        for (i in 0 until d.root.childCount) d.root.getChildAt(i).alpha = apps
        d.root.translationY = if (slide) (1 - progress) * travel() else 0f
        val scale = if (entrance == "zoom") 0.92f + 0.08f * progress else 1f
        d.root.scaleX = scale
        d.root.scaleY = scale
        val home = drawerHomeProgress(progress)
        val drawerAlpha = a.looks.int("drawerAlpha")
        val translucentBlur = a.viewBlur && (d.glass || (!d.housing && drawerAlpha < 100))
        if (translucentBlur) {
            val r = semBlurStep((40 * a.dp * home).toInt())
            if (r != lastBlur) {
                lastBlur = r
                val tint = if (d.glass) a.glassTint(true, d.m3.dark, d.ownBg) else d.m3.surface.withAlpha(drawerAlpha)
                d.root.semBlur(r, tint, 0f)
            }
        } else if (d.glass && d.root.background == null) {
            d.root.background = android.graphics.drawable.ColorDrawable(a.glassTint(false, d.m3.dark, d.ownBg))
        }
        a.chrome.reconcile()
    }

    /**
     * Animates to open or closed from wherever the drawer is. [speed]: the release speed (px/s, upward positive) after
     * a finger pull, timed as Launcher3 does; null for a button or Back.
     */
    fun settle(open: Boolean, speed: Float? = null) {
        stop()
        held = false
        val to = if (open) 1f else 0f
        val left = kotlin.math.abs(to - progress)
        // Already there: finish now, so the keyboard isn't held back by an animation that moves nothing.
        if (left == 0f) {
            setProgress(to)
            if (!open) gone() else d.opened()
            return
        }
        val pxMs = (speed ?: 0f) / 1000
        settlingOpen = open
        // It writes home's depth and alpha: one running past a rebuild would write the new home's.
        val alive = a.lifetime.token()
        anim =
            android.animation.ValueAnimator.ofFloat(progress, to).apply {
                val dur =
                    if (speed != null) swipeDuration(pxMs, left)
                    else ((if (open) 260 else 200) * maxOf(0.4f, left)).toLong()
                duration = dur
                interpolator =
                    if (speed == null) android.view.animation.DecelerateInterpolator(1.6f)
                    else if (abs(pxMs) > 10) SCROLL
                    else {
                        val toward = if (open) speed else -speed
                        val slope = ((toward / travel()) * (dur / 1000f) / left.coerceAtLeast(0.05f)).coerceAtLeast(0f)
                        android.view.animation.Interpolator { t -> swipeSettleCurve(t, slope) }
                    }
                addUpdateListener { if (alive()) setProgress(it.animatedValue as Float) }
                addListener(
                    object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(x: android.animation.Animator) {
                            if (anim === x) {
                                anim = null
                                settlingOpen = false
                                if (alive()) {
                                    if (!open) gone() else d.opened()
                                }
                            }
                        }
                    },
                )
                start()
            }
    }

    /** Open at once, with no animation and without [Drawer.opened]'s keyboard: the drawer a recreate puts back. */
    fun openNow() {
        stop()
        held = false
        setProgress(1f)
    }

    /** Stops a running open/close animation where it is (without its end action). */
    fun stop() {
        val old = anim
        anim = null
        settlingOpen = false
        old?.cancel()
    }

    fun gone() {
        // Every close ends here, whatever started it: the keyboard mustn't stay up over home (#73).
        // Before GONE, which takes the focus and leaves the keyboard behind.
        d.hideKeyboard()
        d.root.visibility = View.GONE
        // Finish any tab-swipe animation only after the drawer is hidden, so its onAnimationEnd skips refresh()
        // and d.closed() stays the final teardown.
        d.endTabSwipe()
        d.closed()
        d.root.alpha = 1f
        d.root.scaleX = 1f
        d.root.scaleY = 1f
        for (i in 0 until d.root.childCount) d.root.getChildAt(i).alpha = 1f
        d.root.semBlur(0, 0, 0f)
        // A drag in progress still routes events to a GONE view by its bounds, so move it off-screen too.
        d.root.translationY = d.root.height.toFloat()
        progress = 0f
        held = false
        lastBlur = -1
        pullBase = 0f
        a.chrome.reconcile()
    }

    /**
     * Home's swipe up, while the finger is still down: [up] px pulled so far. On release ([end]) the drawer opens if
     * flung up ([vy] px/s, upward positive) or pulled past 30% of [travel]. Returns false for a pull that starts
     * downward.
     */
    fun pull(up: Float, vy: Float, end: Boolean): Boolean {
        if (!end && !d.visible && up <= 0f) return false
        // Once per gesture: a close still animating (held is false until this pull moves) is forgotten too.
        if (!d.visible || !held) {
            pullBase = if (d.visible) progress else 0f
            d.prepare()
        }
        stop()
        held = !end
        // On release too: the last MOVE can lag well behind where the finger lifted when input comes in sparse.
        setProgress(pullBase + up / travel())
        if (end) {
            val open = release(vy, 0.3f)
            if (open && !armed) d.root.tick() // a fling that never crossed the line still gets its tick
            armed = false
        } else {
            // The tick comes as the pull crosses the line where letting go opens the drawer, not on release (#97).
            if (!armed && progress >= 0.3f) {
                armed = true
                d.root.tick()
            } else if (armed && progress < 0.3f) armed = false
        }
        return true
    }

    /** Whether this pull has passed the open line and ticked for it. */
    private var armed = false

    /**
     * Ends a finger-driven pull: opens if flung up or past [threshold], unless flung down. Returns whether it opens.
     */
    private fun release(vy: Float, threshold: Float): Boolean {
        // Launcher3 counts anything over 1 dp/ms as a fling.
        val open = drawerOpens(progress, vy, 1000 * a.dp, threshold)
        settle(open, vy)
        return open
    }
}
