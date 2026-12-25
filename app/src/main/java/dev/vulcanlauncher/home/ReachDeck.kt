package dev.vulcanlauncher.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.pm.ShortcutInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.vulcanlauncher.BadgeService
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.badgeCount
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.DOCK
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.isDock
import dev.vulcanlauncher.ui.blend
import dev.vulcanlauncher.ui.confirm
import dev.vulcanlauncher.ui.housingFace
import dev.vulcanlauncher.ui.legend
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.well
import java.util.Date
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

private const val REACH_HAND_KEY = "reachHand"
private const val REACH_HOLD_MS = 180L
private const val REACH_FOLDER_DWELL_MS = 360L
private const val REACH_EDGE_DWELL_MS = 420L

/**
 * Reach Deck: a thumb-sized Braun rangefinder control console for your actual home screen. Rises under the left or
 * right thumb, magnetically snaps across occupied grid items while steering a Signal Orange optical reticle across the
 * real icons above, dives in-place into folders (tap or 360 ms glide-dwell), previews live notifications and dynamic
 * app shortcuts, flips widget stacks, and scrubs home pages.
 */
class ReachDeck(private val a: MainActivity) {
    private var panel: ReachPanel? = null
    private var holdTimer: Runnable? = null

    /**
     * True while a continuous double-tap-and-hold stroke owns the touch stream via `HomeTouch`'s `"reach"` claimant.
     */
    var continuousActive = false
        private set

    /** Continuous double-tap-hold is armed when Double tap is bound to Reach Deck and home is bare. */
    fun armed(): Boolean =
        a.looks.str("g_doubleTap") == "reach" &&
            a.overlays.panel == null &&
            a.overlays.menu == null &&
            a.drawerOrNull?.visible != true &&
            !a.welcoming

    /** Starts the 180 ms stationary hold timer on the second DOWN of a double-tap on empty home space. */
    fun startHold(x: Float, y: Float) {
        cancelHold()
        holdTimer =
            a.later(REACH_HOLD_MS) {
                holdTimer = null
                if (!armed()) return@later
                continuousActive = true
                a.root.tick()
                open(continuous = true, anchorX = x, anchorY = y)
            }
    }

    /** Cancels any pending double-tap-hold timer (the user lifted quickly for a tap or swiped past slop). */
    fun cancelHold() {
        a.cancelLater(holdTimer)
        holdTimer = null
    }

    /** Forwards MOVE / UP / CANCEL from `HomeTouch`'s `"reach"` claimant into the live Reach Deck panel. */
    fun onContinuousEvent(action: Int, x: Float, y: Float) {
        val active = panel
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            continuousActive = false
        }
        active?.onContinuousEvent(action, x, y)
    }

    /** Opens Reach Deck (or closes it if already open and triggered again via tap/gesture). */
    fun open(continuous: Boolean = false, anchorX: Float? = null, anchorY: Float? = null) {
        if (!a.viewsReady || a.welcoming) return
        if (panel != null && !continuous) {
            a.closeOverlay()
            return
        }
        // Make sure off-screen pages are mounted before scrubbing across them from the Deck.
        a.flushDeferredRender()
        val rtl = a.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val rightHand = reachInitialHand(anchorX, a.root.width, savedHand(), rtl)
        val p = ReachPanel(a, this, rightHand, continuous)
        panel = p
        a.showOverlay(
            Overlay(
                kind = OverlayKind.REACH,
                view = p,
                exit = p::animateExit,
                refresh = p::refreshData,
                coversTop = false,
                back = p::handleBack,
                closed = {
                    p.cleanup()
                    if (panel === p) panel = null
                    continuousActive = false
                },
            ),
        )
        p.animateEnter()
        if (continuous && anchorX != null && anchorY != null) {
            a.afterLayout(p) {
                if (panel === p && continuousActive) p.onContinuousEvent(MotionEvent.ACTION_MOVE, anchorX, anchorY)
            }
        }
    }

    internal fun savedHand(): String? = a.store.data.getString(REACH_HAND_KEY, null)

    internal fun saveHand(rightHand: Boolean) {
        a.store.data.edit().putString(REACH_HAND_KEY, if (rightHand) "right" else "left").apply()
    }

    /** Refreshes badge pips and notification snippets when `BadgeService` updates while Reach Deck is open. */
    fun refreshBadges() {
        panel?.refreshBadges()
    }

    /** Tears down timers and restores any scaled home view on `MainActivity.teardown()`. */
    fun reset() {
        cancelHold()
        continuousActive = false
        panel?.cleanup()
        panel = null
    }
}

private enum class ReachMode {
    HOME,
    FOLDER,
    SHORTCUTS,
}

@SuppressLint("ViewConstructor")
private class ReachPanel(
    private val a: MainActivity,
    private val controller: ReachDeck,
    initialRightHand: Boolean,
    private var continuousGlide: Boolean,
) : FrameLayout(a) {
    private val dp = a.dp
    private val slop = ViewConfiguration.get(a).scaledTouchSlop.toFloat()
    private val rtl = a.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    private val animOn
        get() = ValueAnimator.areAnimatorsEnabled()

    private var rightHand = initialRightHand
    private var mode = ReachMode.HOME
    private var returnToFolder: Item? = null
    private var openFolder: Item? = null
    private var openFolderPage = 0
    private var shortcutsItem: Item? = null

    private var homeLayout =
        layoutHomeSlots(
            emptyList(),
            emptyList(),
            a.looks.cols,
            a.looks.rows,
            a.sub,
            a.looks.dockCols,
            false,
            rtl,
        )
    private var folderLayout = layoutFolderSlots(emptyList(), 0, rtl)
    private var activeSlot: ReachSlot? = null
    private var disarmed = false
    private var everAimedInWell = false
    private var wellAspect = 0.72f
    private var clockTickTimer: Runnable? = null
    private var enterAnim: ValueAnimator? = null

    // Real home-screen icon currently popped to 1.08× under the Signal Orange reticle.
    private var highlightedView: View? = null

    // Dwell timers (bound to home's lifetime via a.later, never bare postDelayed).
    private var folderDwellTimer: Runnable? = null
    private var folderDwellAnim: ValueAnimator? = null
    private var folderDwellSlotId: Int? = null
    private var folderDwellProgress = 0f

    private var edgeDwellTimer: Runnable? = null
    private var edgeDwellDir = 0

    private var holdActionsTimer: Runnable? = null

    // Cache of resolved miniature icons & unread counts for zero-allocation Canvas frames.
    private val slotIcons = HashMap<Item, Drawable?>()
    private val slotLabels = HashMap<Item, String>()
    private val slotUnreads = HashMap<Item, Int>()

    // Views
    private val reticleView = ReticleOverlayView()
    private val plate: LinearLayout
    private val statusDot: View
    private val legendLabel: TextView
    private val targetLabel: TextView
    private val subtitleLabel: TextView
    private val closeBtn: ImageView
    private val wellContainer: FrameLayout
    private val blueprintView: BlueprintWellView
    private val shortcutsScroll: ScrollView
    private val shortcutsBox: LinearLayout
    private val handBtn: ImageView
    private val grilleView: PageGrilleView
    private val contextBtn: TextView

    private val signalColor: Int
        get() = if (a.m3.dark) a.m3.signal else a.m3.signalInk

    init {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        clipChildren = false
        clipToPadding = false
        isClickable = false

        addView(reticleView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        statusDot =
            View(a).apply {
                background = a.rounded(signalColor, 99 * dp)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        legendLabel =
            a.legend("", 10f, a.m3.onSurfaceVariant).apply {
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
            }
        targetLabel =
            a.text("", 14.5f, a.m3.onSurface, medium = true).apply {
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
                accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
            }
        subtitleLabel =
            a.text("", 11.5f, a.m3.onSurfaceVariant).apply {
                minLines = 1
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        closeBtn =
            ImageView(a).apply {
                setImageDrawable(a.symbol("close", a.m3.onSurfaceVariant, 20f))
                contentDescription = a.getString(R.string.reach_close)
                scaleType = ImageView.ScaleType.CENTER
                background = a.pressable(null, 24 * dp)
                setOnClickListener {
                    tick()
                    a.closeOverlay()
                }
            }

        val header =
            LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(
                    (16 * dp).roundToInt(),
                    (11 * dp).roundToInt(),
                    (6 * dp).roundToInt(),
                    (4 * dp).roundToInt(),
                )
                addView(
                    LinearLayout(a).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(
                            LinearLayout(a).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                addView(
                                    statusDot,
                                    LinearLayout.LayoutParams(
                                            (5 * dp).roundToInt(),
                                            (5 * dp).roundToInt(),
                                        )
                                        .apply {
                                            marginEnd = (6 * dp).roundToInt()
                                        },
                                )
                                addView(legendLabel, LinearLayout.LayoutParams(0, -2, 1f))
                            },
                            LinearLayout.LayoutParams(-1, -2),
                        )
                        addView(
                            targetLabel,
                            LinearLayout.LayoutParams(-1, -2).apply {
                                topMargin = (1 * dp).roundToInt()
                            },
                        )
                        addView(
                            subtitleLabel,
                            LinearLayout.LayoutParams(-1, -2),
                        )
                    },
                    LinearLayout.LayoutParams(0, -2, 1f),
                )
                addView(
                    closeBtn,
                    LinearLayout.LayoutParams((48 * dp).roundToInt(), (48 * dp).roundToInt()),
                )
            }

        blueprintView = BlueprintWellView()
        shortcutsBox =
            LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                val p = (6 * dp).roundToInt()
                setPadding(p, p, p, p)
            }
        shortcutsScroll =
            ScrollView(a).apply {
                isVerticalScrollBarEnabled = false
                visibility = GONE
                addView(shortcutsBox, LayoutParams(-1, -2))
            }

        wellContainer =
            FrameLayout(a).apply {
                val r = 16 * dp
                background =
                    if (a.m3.housing) a.well(r, a.m3.well) else a.rounded(a.m3.well, r, a.m3.outlineVariant, dp * 0.75f)
                clipToOutline = true
                outlineProvider =
                    object : ViewOutlineProvider() {
                        override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, r)
                    }
                addView(blueprintView, LayoutParams(-1, -1))
                addView(shortcutsScroll, LayoutParams(-1, -1))
            }

        handBtn =
            ImageView(a).apply {
                setImageDrawable(a.symbol("swap", a.m3.onSurfaceVariant, 20f))
                scaleType = ImageView.ScaleType.CENTER
                background = a.pressable(null, 24 * dp)
                setOnClickListener {
                    tick()
                    flipHand()
                }
            }
        grilleView = PageGrilleView()
        contextBtn =
            a.legend("", 10.5f, a.m3.onSurface).apply {
                gravity = Gravity.CENTER
                minWidth = (52 * dp).roundToInt()
                maxWidth = (108 * dp).roundToInt()
                minimumHeight = (48 * dp).roundToInt()
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                val hp = (12 * dp).roundToInt()
                setPaddingRelative(hp, 0, hp, 0)
                val bg =
                    if (a.m3.housing) a.housingFace(a.m3.raised, 12 * dp)
                    else a.rounded(a.m3.raised, 12 * dp, a.m3.outlineVariant, dp)
                // Inset the visible machined key 6dp top/bottom inside the 48dp touch target so it sits concentrically
                // inside the 24dp outer housing plate corner.
                val insetY = (6 * dp).roundToInt()
                background = InsetDrawable(a.pressable(bg, 12 * dp), 0, insetY, 0, insetY)
                setOnClickListener { onContextButton() }
            }

        val footer =
            LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(
                    (6 * dp).roundToInt(),
                    0,
                    (12 * dp).roundToInt(),
                    (6 * dp).roundToInt(),
                )
                addView(
                    handBtn,
                    LinearLayout.LayoutParams((48 * dp).roundToInt(), (48 * dp).roundToInt()),
                )
                addView(grilleView, LinearLayout.LayoutParams(0, (48 * dp).roundToInt(), 1f))
                addView(
                    contextBtn,
                    LinearLayout.LayoutParams(-2, (48 * dp).roundToInt()).apply {
                        marginStart = (4 * dp).roundToInt()
                    },
                )
            }

        plate =
            object : LinearLayout(a) {
                    @SuppressLint("ClickableViewAccessibility")
                    override fun onTouchEvent(event: MotionEvent): Boolean = true
                }
                .apply {
                    orientation = LinearLayout.VERTICAL
                    val r = 24 * dp
                    background =
                        if (a.m3.housing) a.housingFace(a.m3.surface, r)
                        else a.rounded(a.m3.surface, r, a.m3.outlineVariant, dp)
                    elevation = 10 * dp
                    outlineProvider =
                        object : ViewOutlineProvider() {
                            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, r)
                        }
                    addView(header, LinearLayout.LayoutParams(-1, -2))
                    addView(
                        wellContainer,
                        LinearLayout.LayoutParams(-1, (180 * dp).roundToInt()).apply {
                            val mx = (10 * dp).roundToInt()
                            setMargins(mx, (2 * dp).roundToInt(), mx, (4 * dp).roundToInt())
                        },
                    )
                    addView(footer, LinearLayout.LayoutParams(-1, -2))
                }

        addView(plate, LayoutParams(-2, -2, Gravity.TOP or Gravity.LEFT))
        updateHandDescription()
        rebuildModel(selectDefault = !continuousGlide)
        positionPlate(animate = false)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) positionPlate(animate = false)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Tapping outside the machined corner plate dismisses Reach Deck cleanly on UP.
        if (event.actionMasked == MotionEvent.ACTION_UP && !continuousGlide) {
            if (event.x < plate.left || event.x > plate.right || event.y < plate.top || event.y > plate.bottom) {
                a.closeOverlay()
            }
        }
        return true
    }

    fun animateEnter() {
        enterAnim?.cancel()
        enterAnim = null
        plate.animate().cancel()
        reticleView.animate().cancel()
        if (!animOn) {
            plate.alpha = 1f
            plate.translationY = 0f
            plate.scaleX = 1f
            plate.scaleY = 1f
            reticleView.alpha = 1f
            return
        }
        plate.alpha = 0f
        plate.translationY = 18 * dp
        plate.scaleX = 0.94f
        plate.scaleY = 0.94f
        reticleView.alpha = 0f
        // Drive enter with a synchronous main-thread ValueAnimator (not RenderThread ViewPropertyAnimator) so low-fps
        // displays never stall mid-fade leaving the opaque Braun housing translucent.
        enterAnim =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 170
                interpolator = DecelerateInterpolator()
                addUpdateListener { va ->
                    val f = va.animatedValue as Float
                    plate.alpha = f
                    plate.translationY = (1f - f) * 18 * dp
                    val s = 0.94f + 0.06f * f
                    plate.scaleX = s
                    plate.scaleY = s
                    reticleView.alpha = (f * 1.15f).coerceAtMost(1f)
                }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            enterAnim = null
                            plate.alpha = 1f
                            plate.translationY = 0f
                            plate.scaleX = 1f
                            plate.scaleY = 1f
                            reticleView.alpha = 1f
                            plate.invalidate()
                            this@ReachPanel.invalidate()
                        }
                    },
                )
                start()
            }
    }

    fun animateExit(done: () -> Unit) {
        enterAnim?.cancel()
        enterAnim = null
        clearHighlight()
        if (!animOn) {
            done()
            return
        }
        reticleView.animate().alpha(0f).setDuration(110).start()
        plate
            .animate()
            .alpha(0f)
            .translationY(12 * dp)
            .scaleX(0.96f)
            .scaleY(0.96f)
            .setDuration(130)
            .withEndAction(done)
            .start()
    }

    /** Back steps out of Shortcuts -> Folder -> Home before closing Reach Deck. */
    fun handleBack(): Boolean {
        cancelTimers()
        return when (mode) {
            ReachMode.SHORTCUTS -> {
                val backFolder = returnToFolder
                returnToFolder = null
                shortcutsItem = null
                if (backFolder != null && backFolder in a.items) {
                    enterFolder(backFolder, openFolderPage, buzz = false)
                } else {
                    enterHome(buzz = false)
                }
                true
            }
            ReachMode.FOLDER -> {
                enterHome(buzz = false)
                true
            }
            ReachMode.HOME -> false
        }
    }

    fun refreshData(): Boolean {
        if (mode == ReachMode.FOLDER) {
            val f = openFolder
            val fresh = f?.let { cur ->
                a.items.firstOrNull {
                    it.folder && it.page == cur.page && it.x == cur.x && it.y == cur.y
                }
            }
            if (fresh == null || fresh.children.isEmpty()) {
                openFolder = null
                mode = ReachMode.HOME
            } else {
                openFolder = fresh
            }
        }
        if (mode == ReachMode.SHORTCUTS) {
            val item = shortcutsItem
            val stillHere = item != null && (item in a.items || a.items.any { it.folder && item in it.children })
            if (!stillHere) {
                shortcutsItem = null
                mode = ReachMode.HOME
            }
        }
        rebuildModel(selectDefault = activeSlot == null)
        return true
    }

    fun refreshBadges() {
        updateUnreadCache()
        blueprintView.invalidate()
        updateReadout()
        if (mode == ReachMode.SHORTCUTS) shortcutsItem?.let(::populateShortcuts)
    }

    fun cleanup() {
        enterAnim?.cancel()
        enterAnim = null
        cancelTimers()
        clearHighlight()
        reticleView.stopAnim()
    }

    private fun cancelTimers() {
        a.cancelLater(folderDwellTimer)
        folderDwellTimer = null
        folderDwellAnim?.cancel()
        folderDwellAnim = null
        folderDwellSlotId = null
        folderDwellProgress = 0f
        a.cancelLater(edgeDwellTimer)
        edgeDwellTimer = null
        edgeDwellDir = 0
        a.cancelLater(holdActionsTimer)
        holdActionsTimer = null
        a.cancelLater(clockTickTimer)
        clockTickTimer = null
    }

    private fun scheduleClockTick() {
        a.cancelLater(clockTickTimer)
        clockTickTimer = null
        if (mode != ReachMode.HOME || homeLayout.slots.none { it.kind == ReachSlotKind.CLOCK }) return
        val msToNextMin = (60_000L - (System.currentTimeMillis() % 60_000L)).coerceIn(1_000L, 60_000L) + 150L
        clockTickTimer =
            a.later(msToNextMin) {
                clockTickTimer = null
                blueprintView.invalidate()
                scheduleClockTick()
            }
    }

    private fun positionPlate(animate: Boolean) {
        val rw = if (width > 0) width else a.root.width
        val rh = if (height > 0) height else a.root.height
        if (rw <= 0 || rh <= 0) return
        val cols = a.looks.cols.coerceAtLeast(1)
        val rows = a.looks.rows.coerceAtLeast(1)
        val dockVisible = a.dockBox.visibility == VISIBLE && !a.landscape
        val aspect = cols.toFloat() / (rows + if (dockVisible) 1.15f else 0f)
        val bounds =
            reachDeckBounds(
                rootW = rw,
                rootH = rh,
                insetLeft = a.insets.left,
                insetTop = a.insets.top,
                insetRight = a.insets.right,
                insetBottom = a.insets.bottom,
                dp = dp,
                rightHand = rightHand,
                landscape = a.landscape,
                gridAspect = aspect,
                chromeHeightDp = 122f,
            )
        val lp = (plate.layoutParams as LayoutParams)
        val oldLeft = lp.leftMargin
        lp.width = bounds.width
        lp.height = LayoutParams.WRAP_CONTENT
        lp.leftMargin = bounds.left
        lp.topMargin = bounds.top
        plate.layoutParams = lp

        val wlp = wellContainer.layoutParams as LinearLayout.LayoutParams
        if (wlp.height != bounds.wellHeight) {
            wlp.height = bounds.wellHeight
            wellContainer.layoutParams = wlp
        }
        val innerW = (bounds.width - (38 * dp).roundToInt()).coerceAtLeast(1)
        val innerH = (bounds.wellHeight - (18 * dp).roundToInt()).coerceAtLeast(1)
        val nextAspect = innerW.toFloat() / innerH.toFloat()
        if (abs(nextAspect - wellAspect) > 0.02f) {
            wellAspect = nextAspect
            if (mode == ReachMode.FOLDER) {
                openFolder?.let { folder ->
                    folderLayout = layoutFolderSlots(folder.children, openFolderPage, rtl, wellAspect = wellAspect)
                    blueprintView.invalidate()
                }
            }
        }

        if (animate && animOn && oldLeft != bounds.left && oldLeft > 0) {
            plate.translationX = (oldLeft - bounds.left).toFloat()
            plate.animate().translationX(0f).setDuration(180).setInterpolator(DecelerateInterpolator()).start()
        }
    }

    private fun flipHand() {
        rightHand = !rightHand
        controller.saveHand(rightHand)
        updateHandDescription()
        positionPlate(animate = true)
        blueprintView.invalidate()
    }

    private fun updateHandDescription() {
        handBtn.contentDescription = a.getString(if (rightHand) R.string.reach_move_left else R.string.reach_move_right)
    }

    private fun rebuildModel(selectDefault: Boolean) {
        val page = a.workspace.current
        val dockPage = DOCK - a.dock.current
        val showDock = a.dockBox.visibility == VISIBLE && !a.landscape
        val pageItems = a.items.filter { it.page == page }
        val dockItems = if (showDock) a.items.filter { it.page == dockPage } else emptyList()

        homeLayout =
            layoutHomeSlots(
                pageItems = pageItems,
                dockItems = dockItems,
                cols = a.looks.cols,
                rows = a.looks.rows,
                sub = a.sub,
                dockCols = a.looks.dockCols,
                showDock = showDock,
                rtl = rtl,
            )

        openFolder?.let { folder ->
            folderLayout = layoutFolderSlots(folder.children, openFolderPage, rtl, wellAspect = wellAspect)
            openFolderPage = folderLayout.page
        }

        val currentSlots = currentSlots()
        slotIcons.clear()
        slotLabels.clear()
        for (slot in currentSlots) {
            val item = slot.item
            if (!item.isWidget && !item.isWidgetSlot && !item.isClock) {
                val resolved = a.resolve(item)
                slotLabels[item] = resolved?.first?.toString()?.ifEmpty { fallbackLabel(item) } ?: fallbackLabel(item)
                slotIcons[item] = resolved?.second
            } else {
                slotLabels[item] = fallbackLabel(item)
                slotIcons[item] = widgetOwnerIcon(item)
            }
        }
        updateUnreadCache()

        // Preserve previous locked item if still present, else optionally lock top-most item.
        val prevItem = activeSlot?.item
        val kept = prevItem?.let { p -> currentSlots.firstOrNull { it.item == p } }
        activeSlot =
            when {
                disarmed -> null
                kept != null -> kept
                selectDefault -> currentSlots.firstOrNull { !it.isDock } ?: currentSlots.firstOrNull()
                else -> null
            }

        syncWellModeViews()
        syncReticle(animate = false)
        updateReadout()
        scheduleClockTick()
        blueprintView.invalidate()
        grilleView.invalidate()
    }

    private fun updateUnreadCache() {
        slotUnreads.clear()
        for (slot in currentSlots()) {
            slotUnreads[slot.item] = unreadCountFor(slot.item)
        }
    }

    private fun currentSlots(): List<ReachSlot> =
        when (mode) {
            ReachMode.HOME -> homeLayout.slots
            ReachMode.FOLDER -> folderLayout.slots
            ReachMode.SHORTCUTS -> emptyList()
        }

    private fun fallbackLabel(item: Item): String =
        when {
            item.label.isNotEmpty() -> item.label
            item.folder -> a.getString(R.string.folder)
            item.isClock -> a.getString(R.string.clock)
            item.isWidget -> {
                val info = a.awm.getAppWidgetInfo(a.widgetFlow.shownWidget(item))
                info?.loadLabel(a.packageManager)?.toString()?.ifEmpty {
                    a.getString(R.string.widgets)
                } ?: a.getString(R.string.widgets)
            }
            item.isWidgetSlot -> a.getString(R.string.widgets)
            else -> a.getString(R.string.action_app_fallback)
        }

    private fun widgetOwnerIcon(item: Item): Drawable? {
        if (!item.isWidget) return null
        val pkg = a.awm.getAppWidgetInfo(a.widgetFlow.shownWidget(item))?.provider?.packageName ?: return null
        val owner = a.repo.apps.values.firstOrNull { it.pkg == pkg } ?: return null
        return a.repo.icon(owner)
    }

    private fun unreadCountFor(item: Item): Int {
        val hidden = a.repo.hiddenBadges
        if (item.folder) {
            return item.children.sumOf { c ->
                val key = a.repo.badgeKey(c.pkg, c.user)
                if (key in hidden) 0 else BadgeService.byPackage[key]?.sumOf { it.badgeCount() } ?: 0
            }
        }
        if (item.pkg.isEmpty()) return 0
        val key = a.repo.badgeKey(item.pkg, item.user)
        if (key in hidden) return 0
        return BadgeService.byPackage[key]?.sumOf { it.badgeCount() } ?: 0
    }

    private fun latestNotificationFor(item: Item): StatusBarNotification? {
        val hidden = a.repo.hiddenBadges
        val list =
            if (item.folder) {
                item.children.flatMap { c ->
                    val key = a.repo.badgeKey(c.pkg, c.user)
                    if (key in hidden) emptyList() else BadgeService.byPackage[key].orEmpty()
                }
            } else if (item.pkg.isNotEmpty()) {
                val key = a.repo.badgeKey(item.pkg, item.user)
                if (key in hidden) emptyList() else BadgeService.byPackage[key].orEmpty()
            } else {
                emptyList()
            }
        return list.maxByOrNull { it.postTime }
    }

    private fun notificationSnippet(n: StatusBarNotification): String {
        val extras = n.notification.extras
        val title = runCatching {
            extras?.getCharSequence("android.title")?.toString()?.trim()
        }
            .getOrNull()
            .orEmpty()
        val body = runCatching {
            extras?.getCharSequence("android.text")?.toString()?.trim()
        }
            .getOrNull()
            .orEmpty()
        return when {
            title.isNotEmpty() && body.isNotEmpty() -> "$title: $body"
            body.isNotEmpty() -> body
            else -> title
        }
    }

    private fun ownerAppFor(item: Item): App? {
        a.repo.app(item)?.let {
            return it
        }
        if (item.isShortcut || item.action == "activity") {
            return a.repo.apps.values.firstOrNull { it.pkg == item.pkg && it.serial == item.user }
        }
        if (item.isWidget) {
            val pkg = a.awm.getAppWidgetInfo(a.widgetFlow.shownWidget(item))?.provider?.packageName ?: return null
            return a.repo.apps.values.firstOrNull { it.pkg == pkg }
        }
        return null
    }

    private fun enterHome(buzz: Boolean = true) {
        cancelTimers()
        mode = ReachMode.HOME
        openFolder = null
        openFolderPage = 0
        shortcutsItem = null
        returnToFolder = null
        disarmed = false
        if (buzz) tick()
        rebuildModel(selectDefault = true)
    }

    private fun enterFolder(folder: Item, page: Int = 0, buzz: Boolean = true) {
        cancelTimers()
        mode = ReachMode.FOLDER
        openFolder = folder
        openFolderPage = page
        shortcutsItem = null
        returnToFolder = null
        disarmed = false
        if (buzz) confirm()
        rebuildModel(selectDefault = !continuousGlide)
    }

    private fun enterShortcuts(item: Item) {
        cancelTimers()
        returnToFolder = if (mode == ReachMode.FOLDER) openFolder else null
        shortcutsItem = item
        mode = ReachMode.SHORTCUTS
        continuousGlide = false
        disarmed = false
        tick()
        populateShortcuts(item)
        syncWellModeViews()
        syncReticle(animate = true)
        updateReadout()
    }

    private fun syncWellModeViews() {
        val inShortcuts = mode == ReachMode.SHORTCUTS
        blueprintView.visibility = if (inShortcuts) GONE else VISIBLE
        shortcutsScroll.visibility = if (inShortcuts) VISIBLE else GONE
        grilleView.syncAccessibility(!inShortcuts)
        updateContextButton()
    }

    private fun updateContextButton() {
        val slot = activeSlot
        val (label, desc, enabled) =
            when (mode) {
                ReachMode.SHORTCUTS -> Triple(a.getString(R.string.reach_back), a.getString(R.string.reach_back), true)
                ReachMode.FOLDER ->
                    Triple(
                        a.getString(R.string.reach_grid),
                        a.getString(R.string.reach_return_home),
                        true,
                    )
                ReachMode.HOME ->
                    when {
                        slot == null ->
                            Triple(
                                a.getString(R.string.reach_actions),
                                a.getString(R.string.reach_actions),
                                false,
                            )
                        slot.kind == ReachSlotKind.FOLDER ->
                            Triple(
                                a.getString(R.string.reach_open),
                                a.getString(R.string.action_open_folder),
                                true,
                            )
                        slot.kind == ReachSlotKind.WIDGET_STACK ->
                            Triple(
                                a.getString(R.string.reach_next),
                                a.getString(R.string.reach_next_widget),
                                true,
                            )
                        else ->
                            Triple(
                                a.getString(R.string.reach_actions),
                                a.getString(R.string.reach_actions),
                                true,
                            )
                    }
            }
        contextBtn.text = label.uppercase(java.util.Locale.getDefault())
        contextBtn.contentDescription = desc
        contextBtn.isEnabled = enabled
        contextBtn.alpha = if (enabled) 1f else 0.42f
    }

    private fun onContextButton() {
        when (mode) {
            ReachMode.SHORTCUTS,
            ReachMode.FOLDER -> {
                handleBack()
            }
            ReachMode.HOME -> {
                val slot = activeSlot ?: return
                when (slot.kind) {
                    ReachSlotKind.FOLDER -> enterFolder(slot.item, 0, buzz = true)
                    ReachSlotKind.WIDGET_STACK -> flipWidgetStack(slot.item)
                    else -> enterShortcuts(slot.item)
                }
            }
        }
    }

    private fun flipWidgetStack(item: Item) {
        val stack = a.views[item] as? WidgetStack ?: return
        tick()
        stack.flipNext()
        blueprintView.invalidate()
        updateReadout()
    }

    private fun updateReadout() {
        val live = !disarmed && (activeSlot != null || mode == ReachMode.SHORTCUTS)
        statusDot.background = a.rounded(if (live) signalColor else a.m3.outline, 99 * dp)

        val page = a.workspace.current
        val pages = a.pages.size.coerceAtLeast(1)

        when {
            disarmed -> {
                legendLabel.text = a.getString(R.string.reach_release_close).uppercase(java.util.Locale.getDefault())
                targetLabel.text = a.getString(R.string.reach_cancelled)
                subtitleLabel.text = a.getString(R.string.reach_slide_back_hint)
            }
            mode == ReachMode.SHORTCUTS -> {
                val item = shortcutsItem
                legendLabel.text = a.getString(R.string.reach_shortcuts).uppercase(java.util.Locale.getDefault())
                targetLabel.text =
                    item?.let { slotLabels[it] ?: fallbackLabel(it) } ?: a.getString(R.string.action_reach)
                val unread = item?.let(::unreadCountFor) ?: 0
                subtitleLabel.text =
                    if (unread > 0) a.resources.getQuantityString(R.plurals.reach_unread_count, unread, unread)
                    else a.getString(R.string.reach_shortcuts_hint)
            }
            mode == ReachMode.FOLDER -> {
                val folder = openFolder
                val fname = folder?.label?.ifEmpty { a.getString(R.string.folder) } ?: a.getString(R.string.folder)
                legendLabel.text =
                    if (folderLayout.pageCount > 1)
                        a.getString(
                                R.string.reach_folder_page_legend,
                                fname,
                                folderLayout.page + 1,
                                folderLayout.pageCount,
                            )
                            .uppercase(java.util.Locale.getDefault())
                    else a.getString(R.string.reach_folder_legend, fname).uppercase(java.util.Locale.getDefault())
                val slot = activeSlot
                if (slot != null) {
                    targetLabel.text = slotLabels[slot.item] ?: fallbackLabel(slot.item)
                    subtitleLabel.text = subtitleForSlot(slot)
                } else {
                    targetLabel.text = fname
                    subtitleLabel.text = a.getString(R.string.reach_glide_hint)
                }
            }
            else -> {
                val slot = activeSlot
                legendLabel.text =
                    when {
                        homeLayout.slots.isEmpty() ->
                            a.getString(R.string.reach_empty_legend).uppercase(java.util.Locale.getDefault())
                        slot?.isDock == true ->
                            a.getString(R.string.reach_dock_legend).uppercase(java.util.Locale.getDefault())
                        pages > 1 ->
                            a.getString(R.string.reach_page_of_legend, page + 1, pages)
                                .uppercase(java.util.Locale.getDefault())
                        else ->
                            a.getString(R.string.reach_page_legend, page + 1).uppercase(java.util.Locale.getDefault())
                    }
                if (slot != null) {
                    targetLabel.text = slotLabels[slot.item] ?: fallbackLabel(slot.item)
                    subtitleLabel.text = subtitleForSlot(slot)
                } else if (homeLayout.slots.isEmpty()) {
                    targetLabel.text = a.getString(R.string.reach_empty_page)
                    subtitleLabel.text =
                        if (pages > 1) a.getString(R.string.reach_empty_pages_hint)
                        else a.getString(R.string.reach_empty_single_hint)
                } else {
                    targetLabel.text = a.getString(R.string.action_reach)
                    subtitleLabel.text = a.getString(R.string.reach_glide_hint)
                }
            }
        }
        updateContextButton()
    }

    private fun subtitleForSlot(slot: ReachSlot): String {
        val item = slot.item
        val unread = slotUnreads[item] ?: unreadCountFor(item)
        if (unread > 0) {
            val latest = latestNotificationFor(item)?.let(::notificationSnippet).orEmpty()
            return if (latest.isNotEmpty()) latest
            else a.resources.getQuantityString(R.plurals.reach_unread_count, unread, unread)
        }
        return when (slot.kind) {
            ReachSlotKind.FOLDER ->
                a.resources.getQuantityString(
                    R.plurals.reach_folder_apps,
                    item.children.size,
                    item.children.size,
                )
            ReachSlotKind.WIDGET_STACK -> {
                val stack = a.views[item] as? WidgetStack
                val idx = (stack?.stackIndex ?: 0) + 1
                val total = stack?.stackSize ?: (item.children.size + 1)
                a.getString(R.string.reach_widget_stack_status, idx, total)
            }
            ReachSlotKind.CLOCK -> a.getString(R.string.reach_open_clock)
            ReachSlotKind.WIDGET -> a.getString(R.string.reach_open_widget_app)
            else ->
                if (continuousGlide) a.getString(R.string.reach_release_open)
                else a.getString(R.string.reach_tap_or_hold_hint)
        }
    }

    private fun populateShortcuts(item: Item) {
        shortcutsBox.removeAllViews()
        val owner = ownerAppFor(item)

        // 1. Live notification row (gracefully skipped when Notification Access isn't granted or
        // none present).
        val notif = latestNotificationFor(item)
        if (notif != null) {
            val extras = notif.notification.extras
            val title = runCatching {
                extras?.getCharSequence("android.title")?.toString()
            }
                .getOrNull()
                .orEmpty()
            val body = runCatching {
                extras?.getCharSequence("android.text")?.toString()
            }
                .getOrNull()
                .orEmpty()
            val dismissBtn =
                if (notif.isClearable) {
                    ImageView(a).apply {
                        setImageDrawable(a.symbol("close", a.m3.onSurfaceVariant, 18f))
                        contentDescription = a.getString(R.string.reach_dismiss_notification)
                        scaleType = ImageView.ScaleType.CENTER
                        background = a.pressable(null, 24 * dp)
                        layoutParams =
                            LinearLayout.LayoutParams(
                                (48 * dp).roundToInt(),
                                (48 * dp).roundToInt(),
                            )
                        setOnClickListener {
                            tick()
                            BadgeService.instance?.cancelNotification(notif.key)
                            a.later(120) { refreshBadges() }
                        }
                    }
                } else null
            shortcutsBox.addView(
                shortcutRow(
                    icon = a.symbol("notifications", a.m3.onSurface, 20f),
                    title = title.ifEmpty { a.getString(R.string.reach_notification) },
                    summary = body.ifEmpty { null },
                    trailing = dismissBtn,
                ) {
                    confirm()
                    a.closeOverlay()
                    runCatching { notif.notification.contentIntent?.sendAllowed() }
                },
            )
        }

        // 2. Dynamic / static app shortcuts from LauncherApps.
        val shortcuts: List<ShortcutInfo> =
            if (owner != null && a.looks.on("popupShortcuts")) a.repo.shortcutsFor(owner).take(4) else emptyList()
        for (sc in shortcuts) {
            val label = sc.shortLabel?.toString()?.ifEmpty { sc.longLabel?.toString().orEmpty() }.orEmpty()
            if (label.isEmpty()) continue
            shortcutsBox.addView(
                shortcutRow(
                    icon = a.repo.shortcutIcon(sc),
                    title = label,
                    appIcon = true,
                ) {
                    confirm()
                    val anchor = a.views[item]
                    a.closeOverlay()
                    a.startShortcut(sc.`package`, sc.id, sc.userHandle, anchor)
                },
            )
        }

        // 3. Direct Open (or Next Widget for Widget Stack).
        if (reachSlotKind(item) == ReachSlotKind.WIDGET_STACK) {
            shortcutsBox.addView(
                shortcutRow(
                    a.symbol("widgets", a.m3.onSurface, 20f),
                    a.getString(R.string.reach_next_widget),
                ) {
                    flipWidgetStack(item)
                },
            )
        } else {
            shortcutsBox.addView(
                shortcutRow(
                    icon = slotIcons[item] ?: a.symbol("apps", a.m3.onSurface, 20f),
                    title =
                        a.getString(
                            R.string.reach_open_target,
                            slotLabels[item] ?: fallbackLabel(item),
                        ),
                    appIcon = slotIcons[item] != null,
                ) {
                    launchItem(item)
                },
            )
        }

        // 4. App info (when backed by an installed app).
        if (owner != null) {
            shortcutsBox.addView(
                shortcutRow(
                    a.symbol("info", a.m3.onSurfaceVariant, 20f),
                    a.getString(R.string.app_info),
                ) {
                    tick()
                    a.closeOverlay()
                    runCatching {
                        a.launcherApps.startAppDetailsActivity(
                            owner.info.componentName,
                            owner.info.user,
                            null,
                            null,
                        )
                    }
                },
            )
        }

        // 5. Full long-press popup at the real home view (for Edit / Resize / Remove / Widgets /
        // Hide).
        val realView = a.views[item]
        if (realView != null) {
            shortcutsBox.addView(
                shortcutRow(
                    a.symbol("more", a.m3.onSurfaceVariant, 20f),
                    a.getString(R.string.reach_item_menu),
                ) {
                    tick()
                    a.closeOverlay(animate = false)
                    a.homeMenus.showPopup(realView, item)
                },
            )
        }
    }

    private fun shortcutRow(
        icon: Drawable?,
        title: String,
        summary: String? = null,
        trailing: View? = null,
        appIcon: Boolean = false,
        onClick: () -> Unit,
    ): View =
        a.listItem(
                icon = icon,
                title = title,
                summary = summary,
                trailing = trailing,
                dense = true,
                appIcon = appIcon,
                summaryLines = 1,
            ) {
                onClick()
            }
            .apply {
                val bg =
                    if (a.m3.housing) a.housingFace(a.m3.raised, 12 * dp)
                    else a.rounded(a.m3.raised, 12 * dp, a.m3.outlineVariant, dp * 0.75f)
                background = a.pressable(bg, 12 * dp)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (5 * dp).roundToInt() }
            }

    private fun targetItemForReticle(): Item? =
        when (mode) {
            ReachMode.HOME -> activeSlot?.item
            ReachMode.FOLDER -> openFolder
            ReachMode.SHORTCUTS -> returnToFolder ?: shortcutsItem
        }

    private fun targetViewForReticle(): View? = targetItemForReticle()?.let { a.views[it] }

    private fun syncReticle(animate: Boolean) {
        val targetItem = if (disarmed) null else targetItemForReticle()
        val targetView = targetItem?.let { a.views[it] }
        if (targetView !== highlightedView) {
            clearHighlight()
            if (targetView != null) {
                highlightedView = targetView
                if (animOn) targetView.animate().scaleX(1.08f).scaleY(1.08f).setDuration(110).start()
                else {
                    targetView.scaleX = 1.08f
                    targetView.scaleY = 1.08f
                }
            }
        }
        if (targetView == null || targetItem == null || !targetView.isAttachedToWindow || targetView.width <= 0) {
            reticleView.setTarget(null, animate = animate)
            return
        }
        val rootLoc = IntArray(2).also(a.root::getLocationInWindow)
        val rw = if (width > 0) width else a.root.width
        val rh = if (height > 0) height else a.root.height

        // Compute settled, unscaled bounds in HomeRoot coordinates so both mid-scroll workspace page flips and the
        // 1.08× pop animation never shift or clamp the Signal Orange reticle off-target.
        val pageView = if (!isDock(targetItem.page)) a.pages.getOrNull(targetItem.page) else null
        val l: Float
        val t: Float
        if (pageView != null && targetView.parent === pageView && a.workspace.width > 0) {
            val wsLoc = IntArray(2).also(a.workspace::getLocationInWindow)
            l =
                (wsLoc[0] - rootLoc[0]) +
                    (pageView.left - targetItem.page * a.workspace.width) +
                    targetView.left.toFloat()
            t = (wsLoc[1] - rootLoc[1]) + pageView.top + targetView.top.toFloat()
        } else {
            val loc = IntArray(2).also(targetView::getLocationInWindow)
            val scaledW = targetView.width * targetView.scaleX
            val scaledH = targetView.height * targetView.scaleY
            val cx = (loc[0] - rootLoc[0]) + scaledW * 0.5f
            val cy = (loc[1] - rootLoc[1]) + scaledH * 0.5f
            l = cx - targetView.width * 0.5f
            t = cy - targetView.height * 0.5f
        }
        val clamped =
            reticleRect(
                left = l,
                top = t,
                right = l + targetView.width,
                bottom = t + targetView.height,
                padPx = 5 * dp,
                strokeHalfPx = 3.5f * dp,
                rootW = rw,
                rootH = rh,
                insetTop = a.insets.top,
                insetBottom = a.insets.bottom,
            )
        reticleView.setTarget(
            RectF(clamped.left, clamped.top, clamped.right, clamped.bottom),
            animate = animate,
        )
    }

    private fun clearHighlight() {
        val prev = highlightedView ?: return
        highlightedView = null
        if (animOn) prev.animate().scaleX(1f).scaleY(1f).setDuration(110).start()
        else {
            prev.scaleX = 1f
            prev.scaleY = 1f
        }
    }

    private fun setActiveSlot(next: ReachSlot?, wasDisarmed: Boolean = false) {
        val changed = next?.id != activeSlot?.id || disarmed != wasDisarmed
        disarmed = wasDisarmed
        activeSlot = next
        if (!changed) return

        // Cancel any pending folder dwell if we moved away from that folder.
        if (next == null || next.kind != ReachSlotKind.FOLDER || next.id != folderDwellSlotId) {
            a.cancelLater(folderDwellTimer)
            folderDwellTimer = null
            folderDwellAnim?.cancel()
            folderDwellAnim = null
            folderDwellSlotId = null
            folderDwellProgress = 0f
        }

        if (next != null) tick()
        syncReticle(animate = true)
        updateReadout()
        blueprintView.invalidate()
    }

    private fun armFolderDwell(slot: ReachSlot) {
        if (mode != ReachMode.HOME || slot.kind != ReachSlotKind.FOLDER) return
        if (folderDwellSlotId == slot.id) return
        a.cancelLater(folderDwellTimer)
        folderDwellAnim?.cancel()
        folderDwellSlotId = slot.id
        folderDwellProgress = 0f
        if (animOn) {
            folderDwellAnim =
                ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = REACH_FOLDER_DWELL_MS
                    addUpdateListener {
                        folderDwellProgress = it.animatedValue as Float
                        blueprintView.invalidate()
                    }
                    start()
                }
        } else {
            folderDwellProgress = 1f
            blueprintView.invalidate()
        }
        folderDwellTimer =
            a.later(REACH_FOLDER_DWELL_MS) {
                folderDwellTimer = null
                folderDwellAnim?.cancel()
                folderDwellAnim = null
                folderDwellSlotId = null
                folderDwellProgress = 0f
                if (mode == ReachMode.HOME && activeSlot?.item == slot.item) {
                    enterFolder(slot.item, 0, buzz = true)
                }
            }
    }

    private fun updateEdgeDwell(nx: Float, ny: Float) {
        val page = if (mode == ReachMode.FOLDER) openFolderPage else a.workspace.current
        val count = if (mode == ReachMode.FOLDER) folderLayout.pageCount else a.pages.size
        val infinite = mode == ReachMode.HOME && a.workspace.infinite
        val dir = reachEdgePageDir(nx, ny, page, count, infinite)
        if (dir == edgeDwellDir) return
        a.cancelLater(edgeDwellTimer)
        edgeDwellTimer = null
        edgeDwellDir = dir
        if (dir == 0) return
        edgeDwellTimer =
            a.later(REACH_EDGE_DWELL_MS) {
                edgeDwellTimer = null
                val d = edgeDwellDir
                edgeDwellDir = 0
                if (d != 0) stepPage(d)
            }
    }

    private fun stepPage(dir: Int) {
        if (mode == ReachMode.FOLDER) {
            if (openFolder == null) return
            val next = reachStepPage(openFolderPage, dir, folderLayout.pageCount, infinite = false)
            if (next != openFolderPage) {
                openFolderPage = next
                activeSlot = null
                tick()
                rebuildModel(selectDefault = !continuousGlide)
            }
            return
        }
        if (a.pages.size <= 1) return
        val next = reachStepPage(a.workspace.current, dir, a.pages.size, a.workspace.infinite)
        if (next != a.workspace.current) {
            activeSlot = null
            tick()
            a.workspace.snapTo(next, animate = animOn)
            rebuildModel(selectDefault = !continuousGlide)
        }
    }

    private fun jumpToPage(target: Int) {
        if (mode == ReachMode.FOLDER) {
            val safe = target.coerceIn(0, maxOf(0, folderLayout.pageCount - 1))
            if (safe != openFolderPage) {
                openFolderPage = safe
                activeSlot = null
                tick()
                rebuildModel(selectDefault = true)
            }
            return
        }
        val safe = target.coerceIn(0, maxOf(0, a.pages.size - 1))
        if (safe != a.workspace.current) {
            activeSlot = null
            tick()
            a.workspace.snapTo(safe, animate = animOn)
            rebuildModel(selectDefault = true)
        }
    }

    private fun launchItem(item: Item) {
        val kind = reachSlotKind(item)
        if (kind == ReachSlotKind.WIDGET_STACK) {
            flipWidgetStack(item)
            return
        }
        confirm()
        val realView = a.views[item] ?: openFolder?.let { a.views[it] }
        a.closeOverlay()
        when (kind) {
            ReachSlotKind.CLOCK -> {
                if (realView != null) realView.performClick() else a.open(item, null)
            }
            ReachSlotKind.WIDGET -> {
                val owner = ownerAppFor(item)
                if (owner != null) a.launch(owner, realView) else a.toast(R.string.cant_open, fallbackLabel(item))
            }
            else -> a.open(item, realView)
        }
    }

    /**
     * Called by `ReachDeck` while the continuous double-tap-hold-glide finger moves or lifts anywhere on `HomeRoot`.
     */
    fun onContinuousEvent(action: Int, rootX: Float, rootY: Float) {
        if (mode == ReachMode.SHORTCUTS) return
        val loc = IntArray(2).also(blueprintView::getLocationInWindow)
        val rootLoc = IntArray(2).also(a.root::getLocationInWindow)
        val bx = rootX - (loc[0] - rootLoc[0])
        val by = rootY - (loc[1] - rootLoc[1])
        when (action) {
            MotionEvent.ACTION_MOVE -> {
                val aimed = blueprintView.handleGlidePoint(bx, by, allowDwell = true, glide = true)
                if (aimed) everAimedInWell = true
            }
            MotionEvent.ACTION_UP -> {
                continuousGlide = false
                cancelTimers()
                val slot = activeSlot
                when {
                    // User held slightly past 180 ms outside the corner well and lifted without gliding in:
                    // keep Reach Deck open in interactive mode rather than snapping shut unexpectedly.
                    !everAimedInWell -> {
                        disarmed = false
                        rebuildModel(selectDefault = true)
                    }
                    disarmed || slot == null -> a.closeOverlay()
                    mode == ReachMode.HOME && slot.kind == ReachSlotKind.FOLDER -> {
                        enterFolder(slot.item, 0, buzz = true)
                    }
                    else -> launchItem(slot.item)
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                continuousGlide = false
                cancelTimers()
                a.closeOverlay()
            }
        }
    }

    // ---- Full-screen precision Signal Orange optical corner-bracket reticle ----

    private inner class ReticleOverlayView : View(a) {
        private val current = RectF()
        private var target: RectF? = null
        private var anim: ValueAnimator? = null
        private val keylinePaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = 0xA6000000.toInt()
            }
        private val signalPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        private val path = Path()

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun stopAnim() {
            anim?.cancel()
            anim = null
        }

        fun setTarget(next: RectF?, animate: Boolean) {
            if (next == null) {
                stopAnim()
                target = null
                invalidate()
                return
            }
            val hadTarget = target != null
            target = RectF(next)
            if (!hadTarget || !animate || !animOn) {
                stopAnim()
                current.set(next)
                invalidate()
                return
            }
            val from = RectF(current)
            stopAnim()
            anim =
                ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 110
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        val f = it.animatedValue as Float
                        current.set(
                            from.left + (next.left - from.left) * f,
                            from.top + (next.top - from.top) * f,
                            from.right + (next.right - from.right) * f,
                            from.bottom + (next.bottom - from.bottom) * f,
                        )
                        invalidate()
                    }
                    start()
                }
        }

        override fun onDraw(canvas: Canvas) {
            if (target == null || current.isEmpty) return
            val w = current.width()
            val h = current.height()
            val arm = min(min(w, h) * 0.28f, 16 * dp).coerceAtLeast(8 * dp)

            path.rewind()
            // Top-left bracket
            path.moveTo(current.left, current.top + arm)
            path.lineTo(current.left, current.top)
            path.lineTo(current.left + arm, current.top)
            // Top-right bracket
            path.moveTo(current.right - arm, current.top)
            path.lineTo(current.right, current.top)
            path.lineTo(current.right, current.top + arm)
            // Bottom-right bracket
            path.moveTo(current.right, current.bottom - arm)
            path.lineTo(current.right, current.bottom)
            path.lineTo(current.right - arm, current.bottom)
            // Bottom-left bracket
            path.moveTo(current.left + arm, current.bottom)
            path.lineTo(current.left, current.bottom)
            path.lineTo(current.left, current.bottom - arm)

            keylinePaint.strokeWidth = 4.6f * dp
            canvas.drawPath(path, keylinePaint)
            signalPaint.color = a.m3.signal
            signalPaint.strokeWidth = 2.6f * dp
            canvas.drawPath(path, signalPaint)
        }
    }

    // ---- Recessed Blueprint Field Canvas (Home grid + Folder interior) ----

    private inner class BlueprintWellView : View(a) {
        private val padPx = 9 * dp
        private val tmpRect = RectF()
        private val iconBounds = Rect()

        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val keyFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val keyRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val signalStroke =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
            }
        private val inkPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
        private val pipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val pipHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        private var downX = 0f
        private var downY = 0f
        private var moved = false
        private var longFired = false
        private var downHitSlot = false

        init {
            isFocusable = true
            isClickable = true
            contentDescription = a.getString(R.string.reach_blueprint_desc)
        }

        private fun fieldLeft() = padPx

        private fun fieldTop() = padPx

        private fun fieldWidth() = (width - 2 * padPx).coerceAtLeast(1f)

        private fun fieldHeight() = (height - 2 * padPx).coerceAtLeast(1f)

        fun handleGlidePoint(px: Float, py: Float, allowDwell: Boolean, glide: Boolean): Boolean {
            val fw = fieldWidth()
            val fh = fieldHeight()
            val nx = (px - fieldLeft()) / fw
            val ny = (py - fieldTop()) / fh
            val slots = currentSlots()
            val resolved =
                nearestReachSlot(
                    slots = slots,
                    nx = nx,
                    ny = ny,
                    currentId = activeSlot?.id,
                    aspect = fw / fh,
                    maxSnapDist = if (glide) Float.MAX_VALUE else 0.16f,
                )
            if (resolved == null) {
                if (glide) setActiveSlot(null, wasDisarmed = slots.isNotEmpty())
                updateEdgeDwell(0.5f, 0.5f)
                return false
            }
            setActiveSlot(resolved, wasDisarmed = false)
            if (allowDwell) {
                if (mode == ReachMode.HOME && resolved.kind == ReachSlotKind.FOLDER) armFolderDwell(resolved)
                updateEdgeDwell(nx, ny)
            }
            return true
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    downX = ev.x
                    downY = ev.y
                    moved = false
                    longFired = false
                    downHitSlot = handleGlidePoint(ev.x, ev.y, allowDwell = false, glide = false)
                    val downSlot = if (downHitSlot) activeSlot else null
                    a.cancelLater(holdActionsTimer)
                    if (downSlot != null) {
                        holdActionsTimer =
                            a.later(ViewConfiguration.getLongPressTimeout().toLong()) {
                                holdActionsTimer = null
                                if (!moved && activeSlot?.id == downSlot.id) {
                                    longFired = true
                                    if (mode == ReachMode.HOME && downSlot.kind == ReachSlotKind.FOLDER) {
                                        enterFolder(downSlot.item, 0, buzz = true)
                                    } else {
                                        enterShortcuts(downSlot.item)
                                    }
                                }
                            }
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (longFired) return true
                    if (!moved && hypot(ev.x - downX, ev.y - downY) > slop) {
                        moved = true
                        a.cancelLater(holdActionsTimer)
                        holdActionsTimer = null
                    }
                    if (moved) handleGlidePoint(ev.x, ev.y, allowDwell = true, glide = true)
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    a.cancelLater(holdActionsTimer)
                    holdActionsTimer = null
                    a.cancelLater(folderDwellTimer)
                    folderDwellTimer = null
                    folderDwellAnim?.cancel()
                    folderDwellAnim = null
                    folderDwellSlotId = null
                    folderDwellProgress = 0f
                    a.cancelLater(edgeDwellTimer)
                    edgeDwellTimer = null
                    edgeDwellDir = 0
                    if (longFired) return true
                    // Stationary tap in empty drafting space far from any icon: never launch a distant app.
                    if (!moved && !downHitSlot) return true
                    val slot = activeSlot
                    if (disarmed) {
                        disarmed = false
                        updateReadout()
                        syncReticle(animate = false)
                        blueprintView.invalidate()
                        return true
                    }
                    if (slot == null) return true
                    if (mode == ReachMode.HOME && slot.kind == ReachSlotKind.FOLDER) {
                        enterFolder(slot.item, 0, buzz = true)
                    } else {
                        launchItem(slot.item)
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    cancelTimers()
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }

        override fun performClick(): Boolean {
            super.performClick()
            val slot = activeSlot ?: return false
            if (mode == ReachMode.HOME && slot.kind == ReachSlotKind.FOLDER) {
                enterFolder(slot.item, 0, buzz = true)
            } else {
                launchItem(slot.item)
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            val fl = fieldLeft()
            val ft = fieldTop()
            val fw = fieldWidth()
            val fh = fieldHeight()
            val slots = currentSlots()

            if (slots.isEmpty()) {
                drawEmptyDraftingMark(canvas, fl + fw / 2f, ft + fh / 2f)
                return
            }

            // 1. Crisp drafting-grid dots & engraved dock divider rule in HOME mode.
            if (mode == ReachMode.HOME) {
                dotPaint.color = a.m3.onSurfaceVariant and 0xFFFFFF or 0x47000000
                val cols = homeLayout.gridCols
                val rows = homeLayout.gridRows
                val homeH = fh * homeLayout.homeArea.height
                val dotR = 1.45f * dp
                for (r in 0 until rows) {
                    val cy = ft + (r + 0.5f) / rows * homeH
                    for (c in 0 until cols) {
                        val cx = fl + (c + 0.5f) / cols * fw
                        canvas.drawCircle(cx, cy, dotR, dotPaint)
                    }
                }
                homeLayout.separatorY?.let { sep ->
                    val sy = ft + sep * fh
                    rulePaint.color = a.m3.onSurfaceVariant and 0xFFFFFF or 0x42000000
                    rulePaint.strokeWidth = maxOf(1f, 0.9f * dp)
                    canvas.drawLine(fl + 4 * dp, sy, fl + fw - 4 * dp, sy, rulePaint)
                }
                homeLayout.dockArea?.let { da ->
                    val dcy = ft + da.cy * fh
                    val dCols = homeLayout.dockCols
                    for (c in 0 until dCols) {
                        val cx = fl + (c + 0.5f) / dCols * fw
                        canvas.drawCircle(cx, dcy, dotR, dotPaint)
                    }
                }
            }

            // 2. Miniature raised Braun keycaps for every occupied item (2-tone top-lit rim + bottom shade).
            val baseCorner = (if (mode == ReachMode.FOLDER) 11f else 7f) * dp
            val dark = a.m3.dark
            val topRimColor = blend(a.m3.raised, Color.WHITE, if (dark) 0.16f else 0.78f)
            val shadeColor =
                if (a.m3.housing) blend(a.m3.well, Color.BLACK, if (dark) 0.42f else 0.18f) else a.m3.outlineVariant

            for (slot in slots) {
                val active = !disarmed && activeSlot?.id == slot.id
                tmpRect.set(
                    fl + slot.box.left * fw,
                    ft + slot.box.top * fh,
                    fl + slot.box.right * fw,
                    ft + slot.box.bottom * fh,
                )
                val corner = min(baseCorner, min(tmpRect.width(), tmpRect.height()) * 0.24f)

                // Subtle 1dp bottom drop bevel in housing mode so keycaps feel physically proud of the well.
                if (a.m3.housing && !active) {
                    keyFill.color = shadeColor
                    tmpRect.offset(0f, 1.1f * dp)
                    canvas.drawRoundRect(tmpRect, corner, corner, keyFill)
                    tmpRect.offset(0f, -1.1f * dp)
                }

                // Keycap plate
                keyFill.color = a.m3.raised
                canvas.drawRoundRect(tmpRect, corner, corner, keyFill)

                // Keycap rim or Signal Orange active lock border
                if (active) {
                    signalStroke.color = signalColor
                    signalStroke.strokeWidth = 2.1f * dp
                    canvas.drawRoundRect(tmpRect, corner, corner, signalStroke)
                } else {
                    keyRim.color = if (a.m3.housing) topRimColor else a.m3.outlineVariant
                    keyRim.strokeWidth = maxOf(1f, 0.9f * dp)
                    canvas.drawRoundRect(tmpRect, corner, corner, keyRim)
                }

                // Miniature item visual inside keycap
                drawSlotGlyph(canvas, slot, tmpRect)

                // Unread notification pip (strictly Legend Ink — never Signal Orange!)
                val unread = slotUnreads[slot.item] ?: 0
                if (unread > 0) {
                    val pr = 2.6f * dp
                    val px = tmpRect.right - 4.5f * dp
                    val py = tmpRect.top + 4.5f * dp
                    pipHalo.color = a.m3.raised
                    canvas.drawCircle(px, py, pr + 1.1f * dp, pipHalo)
                    pipPaint.color = a.m3.onSurface
                    canvas.drawCircle(px, py, pr, pipPaint)
                }

                // Folder dwell ring during continuous glide
                if (folderDwellSlotId == slot.id && folderDwellProgress > 0f) {
                    signalStroke.color = signalColor
                    signalStroke.strokeWidth = 2.6f * dp
                    val r = min(tmpRect.width(), tmpRect.height()) * 0.42f
                    val arcRect =
                        RectF(
                            tmpRect.centerX() - r,
                            tmpRect.centerY() - r,
                            tmpRect.centerX() + r,
                            tmpRect.centerY() + r,
                        )
                    canvas.drawArc(arcRect, -90f, 360f * folderDwellProgress, false, signalStroke)
                }
            }
        }

        private fun drawSlotGlyph(canvas: Canvas, slot: ReachSlot, rect: RectF) {
            val w = rect.width()
            val h = rect.height()
            val minSide = min(w, h)
            when (slot.kind) {
                ReachSlotKind.CLOCK -> {
                    inkPaint.color = a.m3.onSurface
                    val time = DateFormat.getTimeFormat(a).format(Date())
                    var size = min(h * 0.48f, 12.5f * dp).coerceAtLeast(8f * dp)
                    inkPaint.textSize = size
                    val maxW = (w - 10 * dp).coerceAtLeast(12 * dp)
                    val measured = inkPaint.measureText(time)
                    if (measured > maxW && measured > 0f) {
                        size = (size * (maxW / measured)).coerceAtLeast(7.5f * dp)
                        inkPaint.textSize = size
                    }
                    canvas.drawText(
                        time,
                        rect.centerX(),
                        rect.centerY() - (inkPaint.ascent() + inkPaint.descent()) / 2f,
                        inkPaint,
                    )
                }
                ReachSlotKind.WIDGET,
                ReachSlotKind.WIDGET_STACK -> {
                    val icon = slotIcons[slot.item]
                    val pad = minSide * 0.18f
                    if (icon != null && w > h * 1.4f) {
                        val sz = (h - pad * 2f).coerceAtMost(20 * dp).roundToInt().coerceAtLeast(1)
                        val ix = (rect.left + pad).roundToInt()
                        val iy = (rect.centerY() - sz / 2f).roundToInt()
                        iconBounds.set(ix, iy, ix + sz, iy + sz)
                        icon.bounds = iconBounds
                        icon.draw(canvas)
                        // Subtle drafting lines representing widget content beside icon.
                        rulePaint.color = a.m3.onSurfaceVariant and 0xFFFFFF or 0x66000000.toInt()
                        rulePaint.strokeWidth = 1.6f * dp
                        rulePaint.strokeCap = Paint.Cap.ROUND
                        val lx = ix + sz + 5 * dp
                        val rx = rect.right - pad
                        if (rx > lx + 8 * dp) {
                            canvas.drawLine(
                                lx,
                                rect.centerY() - 2.6f * dp,
                                rx,
                                rect.centerY() - 2.6f * dp,
                                rulePaint,
                            )
                            canvas.drawLine(
                                lx,
                                rect.centerY() + 2.6f * dp,
                                lx + (rx - lx) * 0.65f,
                                rect.centerY() + 2.6f * dp,
                                rulePaint,
                            )
                        }
                    } else if (icon != null) {
                        val sz = (minSide * 0.52f).roundToInt().coerceAtLeast(1)
                        val cx = rect.centerX().roundToInt()
                        val cy = rect.centerY().roundToInt()
                        iconBounds.set(cx - sz / 2, cy - sz / 2, cx + sz / 2, cy + sz / 2)
                        icon.bounds = iconBounds
                        icon.draw(canvas)
                    } else {
                        rulePaint.color = a.m3.onSurfaceVariant and 0xFFFFFF or 0x80000000.toInt()
                        rulePaint.strokeWidth = 1.6f * dp
                        canvas.drawLine(
                            rect.left + pad,
                            rect.centerY(),
                            rect.right - pad,
                            rect.centerY(),
                            rulePaint,
                        )
                    }
                    if (slot.kind == ReachSlotKind.WIDGET_STACK) {
                        val stack = a.views[slot.item] as? WidgetStack
                        val idx = (stack?.stackIndex ?: 0) + 1
                        val total = stack?.stackSize ?: (slot.item.children.size + 1)
                        inkPaint.color = a.m3.onSurfaceVariant
                        inkPaint.textSize = 8f * dp
                        canvas.drawText(
                            "$idx/$total",
                            rect.right - 10 * dp,
                            rect.bottom - 3.5f * dp,
                            inkPaint,
                        )
                    }
                }
                else -> {
                    val icon = slotIcons[slot.item]
                    if (icon != null) {
                        val frac = if (mode == ReachMode.FOLDER) 0.66f else 0.72f
                        val sz = (minSide * frac).roundToInt().coerceAtLeast(1)
                        val cx = rect.centerX().roundToInt()
                        val cy = rect.centerY().roundToInt()
                        iconBounds.set(cx - sz / 2, cy - sz / 2, cx + sz / 2, cy + sz / 2)
                        icon.bounds = iconBounds
                        icon.draw(canvas)
                    }
                    if (slot.kind == ReachSlotKind.FOLDER) {
                        // Machined top-edge folder notch bar so folders are instantly legible at miniature scale.
                        val barW = min(w * 0.34f, 10 * dp)
                        val barH = 2.2f * dp
                        val bx = rect.left + 4.5f * dp
                        val by = rect.top + 3.2f * dp
                        pipPaint.color = a.m3.onSurfaceVariant and 0xFFFFFF or 0xCC000000.toInt()
                        canvas.drawRoundRect(bx, by, bx + barW, by + barH, barH * 0.5f, barH * 0.5f, pipPaint)
                    }
                }
            }
        }

        private fun drawEmptyDraftingMark(canvas: Canvas, cx: Float, cy: Float) {
            rulePaint.color = a.m3.outlineVariant
            rulePaint.strokeWidth = 1.4f * dp
            val r = 12 * dp
            canvas.drawCircle(cx, cy, r, rulePaint)
            canvas.drawLine(cx - r - 4 * dp, cy, cx - r + 3 * dp, cy, rulePaint)
            canvas.drawLine(cx + r - 3 * dp, cy, cx + r + 4 * dp, cy, rulePaint)
            canvas.drawLine(cx, cy - r - 4 * dp, cx, cy - r + 3 * dp, rulePaint)
            canvas.drawLine(cx, cy + r - 3 * dp, cx, cy + r + 4 * dp, rulePaint)
        }
    }

    // ---- Miniature Braun Speaker-Grille Page Scrubber (48dp touch height) ----

    private inner class PageGrilleView : View(a) {
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private var downX = 0f
        private var swiped = false

        init {
            syncAccessibility(visibleMode = true)
        }

        private fun pageCount(): Int =
            if (mode == ReachMode.FOLDER) folderLayout.pageCount else a.pages.size.coerceAtLeast(1)

        private fun currentPage(): Int = if (mode == ReachMode.FOLDER) openFolderPage else a.workspace.current

        private fun dotGapPx(n: Int): Float = min(13 * dp, (width - 12 * dp) / maxOf(1, n))

        fun syncAccessibility(visibleMode: Boolean) {
            val active = visibleMode && pageCount() > 1
            visibility = if (active) VISIBLE else INVISIBLE
            isClickable = active
            isFocusable = active
            importantForAccessibility = if (active) IMPORTANT_FOR_ACCESSIBILITY_YES else IMPORTANT_FOR_ACCESSIBILITY_NO
            invalidate()
        }

        override fun getContentDescription(): CharSequence =
            a.getString(R.string.page_of, currentPage() + 1, pageCount())

        override fun getAccessibilityClassName(): CharSequence = android.widget.HorizontalScrollView::class.java.name

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            val count = pageCount()
            val cur = currentPage()
            info.isScrollable = count > 1
            if (count > 1 && (cur > 0 || (mode == ReachMode.HOME && a.workspace.infinite))) {
                info.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
            }
            if (count > 1 && (cur < count - 1 || (mode == ReachMode.HOME && a.workspace.infinite))) {
                info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
            }
        }

        override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean =
            when (action) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> {
                    stepPage(1)
                    true
                }
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> {
                    stepPage(-1)
                    true
                }
                else -> super.performAccessibilityAction(action, args)
            }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            val n = pageCount()
            if (n <= 1) return false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    swiped = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - downX
                    if (!swiped && abs(dx) > slop * 1.4f) {
                        swiped = true
                        stepPage(if (dx < 0) 1 else -1)
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (!swiped) {
                        val infinite = mode == ReachMode.HOME && a.workspace.infinite
                        val next = grilleTapTarget(ev.x, width.toFloat(), n, currentPage(), dotGapPx(n), infinite)
                        jumpToPage(next)
                    }
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }

        override fun onDraw(canvas: Canvas) {
            val n = pageCount()
            if (n <= 1) return
            val cur = currentPage()
            val gap = dotGapPx(n)
            val x0 = width / 2f - (n - 1) * gap / 2f
            val cy = height / 2f
            // Equal-diameter Braun speaker-grille holes: current dot darkens without changing size (DESIGN.md).
            val r = 2.5f * dp
            for (i in 0 until n) {
                val active = i == cur
                dotPaint.color = if (active) a.m3.onSurface else a.m3.onSurfaceVariant and 0xFFFFFF or 0x61000000
                canvas.drawCircle(x0 + i * gap, cy, r, dotPaint)
            }
        }
    }
}
