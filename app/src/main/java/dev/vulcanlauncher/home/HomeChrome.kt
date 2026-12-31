package dev.vulcanlauncher.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import dev.vulcanlauncher.HomeState
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.drawer.EASE
import dev.vulcanlauncher.ui.syncSemBlurAlpha

/** Inputs that decide the visibility, alpha and transforms of home's chrome and surfaces. */
data class HomeChromeInput(
    val dockEnabled: Boolean,
    val dockToggled: Boolean,
    val homeState: HomeState,
    val overlayKind: OverlayKind?,
    val nowProgress: Float,
    val drawerVisible: Boolean,
    val drawerProgress: Float,
    val drawerHandover: Boolean,
    val dragActive: Boolean,
    val menuOpen: Boolean,
)

/** Reconciled visual state for home's surfaces, derived purely from [HomeChromeInput]. */
data class HomeChromeState(
    val reconciledHomeState: HomeState,
    val dockVisible: Boolean,
    val dockKeepSpace: Boolean,
    val dockAndIndicatorAlpha: Float,
    val contentAlpha: Float,
    val contentTranslationXRatio: Float,
    val contentTranslationYDp: Float,
    val depth: Float,
    val depthBlur: Boolean,
)

/**
 * Whether the dock is showing now: the Dock setting, flipped by the Toggle dock gesture. The one rule for it: code that
 * means "showing now" reads [HomeChrome.dockShown], and raw `looks.dockOn` means the setting (DockShownTest).
 */
fun dockShown(enabled: Boolean, toggled: Boolean) = enabled != toggled

/** Fraction of home's recede/fade reached at drawer [progress] (finishes by 30%, as in Launcher3). */
fun drawerHomeProgress(progress: Float): Float = (progress.coerceIn(0f, 1f) / 0.3f).coerceIn(0f, 1f)

/**
 * Pure reconciliation of home's surface visibility and depth from live state. Ensures stranded drag/overview states
 * recover to [HomeState.NORMAL] and keeps overlapping surfaces (Overview, Now page, Drawer) from clobbering each other.
 */
fun reconcileHomeChrome(input: HomeChromeInput): HomeChromeState {
    val reconciledState =
        when {
            input.homeState == HomeState.OVERVIEW && !input.menuOpen -> HomeState.NORMAL
            input.homeState == HomeState.DRAG && !input.dragActive -> HomeState.NORMAL
            else -> input.homeState
        }
    val dockVisible = dockShown(input.dockEnabled, input.dockToggled)
    val dockAndIndicatorAlpha = if (reconciledState == HomeState.OVERVIEW) 0f else 1f
    val nowP = input.nowProgress.coerceIn(0f, 1f)
    val drawerHome = if (input.drawerVisible) drawerHomeProgress(input.drawerProgress) else 0f

    val contentAlpha: Float
    val txRatio: Float
    val tyDp: Float
    val depth: Float
    val depthBlur: Boolean
    when {
        input.overlayKind == OverlayKind.OVERVIEW -> {
            contentAlpha = 0f
            txRatio = 0f
            tyDp = 0f
            depth = 1f
            depthBlur = true
        }
        input.overlayKind == OverlayKind.NOW -> {
            contentAlpha = 1f - nowP
            txRatio = nowP * 0.2f
            tyDp = 0f
            depth = nowP
            depthBlur = false
        }
        input.drawerVisible -> {
            contentAlpha = if (input.drawerHandover) 1f - drawerHome else 1f
            txRatio = 0f
            tyDp = if (input.drawerHandover) -drawerHome * 48f else 0f
            depth = drawerHome
            depthBlur = !input.drawerHandover
        }
        else -> {
            contentAlpha = 1f
            txRatio = 0f
            tyDp = 0f
            depth = 0f
            depthBlur = true
        }
    }

    return HomeChromeState(
        reconciledHomeState = reconciledState,
        dockVisible = dockVisible,
        dockKeepSpace = input.dockEnabled,
        dockAndIndicatorAlpha = dockAndIndicatorAlpha,
        contentAlpha = contentAlpha,
        contentTranslationXRatio = txRatio,
        contentTranslationYDp = tyDp,
        depth = depth,
        depthBlur = depthBlur,
    )
}

/**
 * Top Y coordinate (in pagesBox space) below which home icons hide under an overlay dock, [Int.MAX_VALUE] when no icons
 * should be covered, or null when the dock is visible in overlay mode but hasn't finished layout yet.
 */
fun dockCoverTop(
    dockOverlay: Boolean,
    landscape: Boolean,
    dockVisible: Boolean,
    laidOut: Boolean,
    dockBoxTop: Int,
    dockTopInBox: Int,
): Int? =
    when {
        !dockOverlay || landscape || !dockVisible -> Int.MAX_VALUE
        !laidOut -> null
        else -> dockBoxTop + dockTopInBox
    }

fun isIconCoveredByDock(iconCenterY: Int, dockTop: Int): Boolean = iconCenterY > dockTop

/**
 * Single owner of home chrome visibility and surface state (`dockBox`, `indicator`, `content`, `coverDock`,
 * `barHidden`) so transitions, toggles, overlays, drawer motion and activity lifecycle returns always reconcile to one
 * canonical visual state.
 */
class HomeChrome(private val a: MainActivity) {
    var dockToggled = false
        private set

    /** The dock is showing now (see [dockShown]), not just turned on. */
    val dockShown
        get() = dockShown(a.looks.dockOn, dockToggled)

    var barHidden = false
        private set

    private var nowProgress = 0f
    private var overviewChrome = 1f
    private var overviewChromeTarget = 1f
    private var overviewChromeAnim: ValueAnimator? = null
    // Auto-hide (#323): the indicator stays up for a moment after the pages settle, then fades out.
    private var lastMove = 0L
    private var fadeSettle: Runnable? = null
    private var fadeAnim: ValueAnimator? = null
    // Set by reset() during teardown so the matching build() reschedules Now prewarming while resumed (#127).
    private var needsNowPrewarm = false

    fun initBar(hidden: Boolean) {
        barHidden = hidden
        a.applyBar()
    }

    fun toggleBar() {
        barHidden = !barHidden
        a.applyBar()
    }

    fun toggleDock() {
        dockToggled = !dockToggled
        reconcile()
    }

    /** An app opened from home: [leftHome] then applies dockAfterLaunch, once the dock no longer shows. */
    private var launched = false

    fun launched() {
        launched = true
    }

    /** Home is showing again: a launch that never took home away (split screen) is forgotten. */
    fun backHome() {
        launched = false
    }

    /**
     * Home was left after a launch: the dock goes back to its default page ("first"), or is closed until the Toggle
     * dock gesture shows it again ("close", Nova's Automatically close; skipped with no such gesture, or the dock would
     * be gone for good).
     */
    fun leftHome() {
        if (!launched || !a.viewsReady) return
        launched = false
        val shown = dockShown
        when (a.looks.str("dockAfterLaunch")) {
            "first" -> if (shown && a.looks.dockPages > 1) a.dock.snapTo(a.defaultDockPage(), animate = false)
            "close" ->
                if (shown && dev.vulcanlauncher.model.togglesDock { a.looks.str(it) }) {
                    dockToggled = a.looks.dockOn
                    if (a.looks.dockPages > 1) a.dock.snapTo(a.defaultDockPage(), animate = false)
                }
        }
    }

    fun setNowProgress(p: Float) {
        nowProgress = p.coerceIn(0f, 1f)
        reconcile()
    }

    /**
     * The pages moved (#323): with Auto-hide on, the indicator shows while they move and fades out once they settle, so
     * it doesn't sit on the wallpaper at rest. It fades by its own [Indicator.fade], not its alpha, which the overview
     * and an overlay own.
     */
    fun pagesMoved() {
        if (!a.viewsReady) return
        if (needsNowPrewarm) {
            needsNowPrewarm = false
            a.nowAhead.ensurePrepared()
        }
        if (!a.looks.on("indicatorAutoHide")) return
        fadeAnim?.cancel()
        fadeAnim = null
        if (a.indicator.fade != 1f) a.indicator.fade = 1f
        lastMove = android.os.SystemClock.uptimeMillis()
        // One runnable at a time: a moving page only pushes its deadline out, and doesn't post a frame's worth of them.
        if (fadeSettle == null) fadeSettle = a.later(SETTLE_MS) { settle() }
    }

    private fun settle() {
        val rest = SETTLE_MS - (android.os.SystemClock.uptimeMillis() - lastMove)
        if (rest > 0) {
            fadeSettle = a.later(rest) { settle() }
            return
        }
        fadeSettle = null
        if (!ValueAnimator.areAnimatorsEnabled()) {
            a.indicator.fade = 0f
            return
        }
        val alive = a.lifetime.token()
        fadeAnim =
            ValueAnimator.ofFloat(a.indicator.fade, 0f).apply {
                duration = FADE_MS
                interpolator = EASE
                addUpdateListener {
                    if (alive()) a.indicator.fade = it.animatedValue as Float
                }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (fadeAnim === animation) fadeAnim = null
                        }

                        override fun onAnimationCancel(animation: Animator) {
                            if (fadeAnim === animation) fadeAnim = null
                        }
                    },
                )
                start()
            }
    }

    private fun cancelFade() {
        a.cancelLater(fadeSettle)
        fadeSettle = null
        fadeAnim?.cancel()
        fadeAnim = null
        if (a.viewsReady && a.looks.on("indicatorAutoHide")) a.indicator.fade = 0f
    }

    fun cancel() {
        cancelFade()
        overviewChromeAnim?.cancel()
        overviewChromeAnim = null
    }

    fun reset() {
        cancel()
        dockToggled = false
        nowProgress = 0f
        overviewChrome = 1f
        overviewChromeTarget = 1f
        needsNowPrewarm = true
    }

    fun updateDockCover() {
        if (!a.viewsReady) return
        val laidOut = a.dockBox.isLaidOut && a.dock.isLaidOut && a.workspace.isLaidOut
        val dockTop =
            dockCoverTop(
                a.looks.on("dockOverlay"),
                a.landscape,
                a.dockBox.visibility == View.VISIBLE,
                laidOut,
                a.dockBox.top,
                a.dock.top,
            ) ?: return
        for (cell in a.pages) for (i in 0 until cell.childCount) {
            val child = cell.getChildAt(i)
            if (child is WidgetFrame || a.viewItems[child]?.let { it.isWidget || it.isWidgetSlot } == true) continue
            if (dockTop == Int.MAX_VALUE || (cell.isLaidOut && child.isLaidOut)) {
                child.visibility =
                    if (isIconCoveredByDock(a.workspace.top + cell.top + child.top + child.height / 2, dockTop))
                        View.INVISIBLE
                    else View.VISIBLE
            }
        }
    }

    /**
     * Reconciles all home surfaces to their canonical state. [animateOverviewChrome] animates `dockBox` / `indicator`
     * alpha between normal and hold-home overview; [snapAnimations] cancels any in-flight chrome fade and snaps.
     */
    fun reconcile(animateOverviewChrome: Boolean = false, snapAnimations: Boolean = false) {
        if (!a.viewsReady) return
        val state =
            reconcileHomeChrome(
                HomeChromeInput(
                    dockEnabled = a.looks.dockOn,
                    dockToggled = dockToggled,
                    homeState = a.drag.homeState,
                    overlayKind = a.overlay?.kind,
                    nowProgress = if (a.overlay?.kind == OverlayKind.NOW) nowProgress else 0f,
                    drawerVisible = a.drawerOrNull?.visible == true,
                    drawerProgress = a.drawerOrNull?.progress ?: 0f,
                    drawerHandover = a.drawerOrNull?.handover == true,
                    dragActive = a.drag.dragging,
                    menuOpen = a.overlays.menu != null,
                ),
            )

        if (state.reconciledHomeState != a.drag.homeState) a.drag.recoverToNormal()
        if (snapAnimations && state.reconciledHomeState == HomeState.NORMAL) a.drag.settleSpringIfNormal()

        val wantDockVisibility =
            when {
                state.dockVisible -> View.VISIBLE
                state.dockKeepSpace -> View.INVISIBLE
                else -> View.GONE
            }
        val becameVisible = a.dockBox.visibility != View.VISIBLE && wantDockVisibility == View.VISIBLE
        if (a.dockBox.visibility != wantDockVisibility) a.dockBox.visibility = wantDockVisibility

        val wantAlpha = state.dockAndIndicatorAlpha
        if (snapAnimations) {
            cancel()
            overviewChrome = wantAlpha
            overviewChromeTarget = wantAlpha
            applyChromeAlpha(wantAlpha)
        } else if (wantAlpha != overviewChromeTarget) {
            cancel()
            overviewChromeTarget = wantAlpha
            if (animateOverviewChrome && ValueAnimator.areAnimatorsEnabled()) {
                val alive = a.lifetime.token()
                overviewChromeAnim =
                    ValueAnimator.ofFloat(overviewChrome, wantAlpha).apply {
                        duration = 200
                        interpolator = EASE
                        addUpdateListener {
                            if (!alive()) return@addUpdateListener
                            val v = it.animatedValue as Float
                            overviewChrome = v
                            applyChromeAlpha(v)
                        }
                        addListener(
                            object : AnimatorListenerAdapter() {
                                override fun onAnimationEnd(animation: Animator) {
                                    if (overviewChromeAnim === animation) overviewChromeAnim = null
                                }

                                override fun onAnimationCancel(animation: Animator) {
                                    if (overviewChromeAnim === animation) overviewChromeAnim = null
                                }
                            },
                        )
                        start()
                    }
            } else {
                overviewChrome = wantAlpha
                applyChromeAlpha(wantAlpha)
            }
        } else if (overviewChromeAnim == null) {
            overviewChrome = wantAlpha
            applyChromeAlpha(wantAlpha)
        }

        resetStrayTransforms(a.dockBox)
        resetStrayTransforms(a.indicator)

        if (a.content.alpha != state.contentAlpha) a.content.alpha = state.contentAlpha
        val hidden = state.contentAlpha <= 0f || a.welcoming
        val wantA11y =
            if (hidden) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        if (a.content.importantForAccessibility != wantA11y) a.content.importantForAccessibility = wantA11y
        val wantFocus =
            if (hidden) android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
            else android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        if (a.content.descendantFocusability != wantFocus) a.content.descendantFocusability = wantFocus
        val tx = state.contentTranslationXRatio * a.root.width
        if (a.content.translationX != tx) a.content.translationX = tx
        val ty = state.contentTranslationYDp * a.dp
        if (a.content.translationY != ty) a.content.translationY = ty

        a.depth.set(state.depth, blur = state.depthBlur)
        updateDockCover()
        if (becameVisible && a.looks.on("dockOverlay") && !a.landscape && !a.dockBox.isLaidOut) {
            a.afterLayout(a.dockBox) { updateDockCover() }
        }
        a.syncBar()
    }

    private fun applyChromeAlpha(alpha: Float) {
        if (a.dockBox.alpha != alpha) {
            a.dockBox.alpha = alpha
            a.dockBox.syncSemBlurAlpha(alpha)
        }
        if (a.indicator.alpha != alpha) a.indicator.alpha = alpha
        a.homeSearchBar?.let { if (it.alpha != alpha) it.alpha = alpha }
        a.homeArrowStrip?.let { if (it.alpha != alpha) it.alpha = alpha }
    }

    private fun resetStrayTransforms(v: View) {
        if (v.translationX != 0f) v.translationX = 0f
        if (v.translationY != 0f) v.translationY = 0f
        if (v.scaleX != 1f) v.scaleX = 1f
        if (v.scaleY != 1f) v.scaleY = 1f
    }

    private companion object {
        /** How long the indicator stays up after the pages stop before it fades (#323). */
        const val SETTLE_MS = 700L
        const val FADE_MS = 350L
    }
}
