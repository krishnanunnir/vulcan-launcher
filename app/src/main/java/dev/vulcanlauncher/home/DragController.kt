package dev.vulcanlauncher.home

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ComponentName
import android.content.pm.ShortcutInfo
import android.graphics.Point
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.UserHandle
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import dev.vulcanlauncher.FolderChild
import dev.vulcanlauncher.GroupChild
import dev.vulcanlauncher.HomeState
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SPRING_SCALE
import dev.vulcanlauncher.drawer.EASE
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.MAX_PAGES
import dev.vulcanlauncher.model.isDock
import dev.vulcanlauncher.model.name
import dev.vulcanlauncher.model.stacked
import dev.vulcanlauncher.model.withWidgets
import dev.vulcanlauncher.springScale
import dev.vulcanlauncher.ui.confirm
import dev.vulcanlauncher.ui.holdBuzz
import dev.vulcanlauncher.ui.luminance
import dev.vulcanlauncher.ui.onHold
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import kotlin.math.hypot

private const val EDGE_FLIP_MS = 700L

/** -1 near the left edge, +1 near the right edge, 0 anywhere between or when no page lies that way. */
fun edgeFlipDirection(x: Float, width: Int, current: Int, count: Int, infinite: Boolean): Int {
    if (width <= 0 || count < 2) return 0
    val edge = width * 0.06f
    val dir =
        when {
            x < edge -> -1
            x > width - edge -> 1
            else -> 0
        }
    return if (dir == 0 || (!infinite && current + dir !in 0 until count)) 0 else dir
}

/** A page held in the overview, being dragged: onto another page they swap places, onto Remove it goes. */
class PageMove(val index: Int)

/**
 * Drag and drop on home, and the shrunk page it shares with the hold-home overview: the drag in progress, drop targets,
 * spring-loaded pages and page reordering.
 */
class DragController(private val a: MainActivity) {
    /** Home was built again: the drag, the shrunk page and the extra pages all belonged to the old views. */
    fun reset() {
        cancelEdgeFlip()
        wiggles.forEach { it.cancel() }
        wiggles = emptyList()
        sway?.end()
        sway = null
        dragSource?.alpha = 1f
        dragSource = null
        pageDragging = false
        dragGrabX = 0.5f
        dragGrabY = 0.5f
        removed = false
        pending = null
        springAnim?.cancel()
        springAnim = null
        spring = 0f
        homeState = HomeState.NORMAL
        removePlusPage()
        dragPage?.let {
            a.detachPage(it)
            dragPage = null
        }
        a.pages.forEach {
            it.background = null
            it.landing = null
            it.alpha = 1f
        }
        a.dockPages.forEach { it.landing = null }
        if (a.viewsReady) {
            a.workspace.apply {
                scaleX = 1f
                scaleY = 1f
                gap = 0f
                onPageTap = null
                onPageHold = null
                clipChildren = true
                (parent as? ViewGroup)?.clipChildren = true
            }
            dropBar.visibility = View.GONE
            dropBar.alpha = 0f
            a.chrome.reconcile(snapAnimations = true)
        }
    }

    /** Clears a long-press waiting for movement when the touch is cut outside [dispatchTouchEvent]. */
    fun cancelPending() {
        if (pending == null) return
        pending = null
        dragSource = null
    }

    /** Recovers stranded overview/drag state when returning to home with no active menu or drag. */
    fun recoverToNormal() {
        endPageDrag()
        if (homeState == HomeState.NORMAL) return
        homeState = HomeState.NORMAL
        removePlusPage()
        dragPage?.let {
            a.detachPage(it)
            dragPage = null
        }
        snapWorkspaceRest()
    }

    /** Finishes an in-flight spring-back animation when normal home stops or regains focus. */
    fun settleSpringIfNormal() {
        if (homeState != HomeState.NORMAL) return
        val anim = springAnim
        if (anim != null && anim.isRunning) {
            anim.end()
            springAnim = null
        } else if (spring != 0f) {
            snapWorkspaceRest()
        }
    }

    private fun snapWorkspaceRest() {
        springAnim?.cancel()
        springAnim = null
        spring = 0f
        a.pages.forEach {
            it.background = null
            it.landing = null
            it.alpha = 1f
        }
        a.dockPages.forEach { it.landing = null }
        a.workspace.apply {
            scaleX = 1f
            scaleY = 1f
            gap = 0f
            onPageTap = null
            onPageHold = null
            clipChildren = true
            (parent as? ViewGroup)?.clipChildren = true
        }
        dropBar.visibility = View.GONE
        dropBar.alpha = 0f
    }

    lateinit var dropBar: LinearLayout

    private var edgeTimer: Runnable? = null
    private var edgeWs: Workspace? = null
    private var edgeDir = 0
    var dragSource: View? = null
    private var pageDragging = false
    val dragging: Boolean
        get() = dragSource != null || pageDragging

    private var dragPayload: Any? = null
    private var dragStart: PointF? = null
    private var dragGrabX = 0.5f
    private var dragGrabY = 0.5f
    var dragMoved = false
        private set

    fun startDrag(v: View, payload: Any) {
        a.flushDeferredRender()
        if (a.locked) {
            a.homeMenus.showPopup(v, payload)
            return
        }
        dragSource = v
        dragPayload = payload
        dragStart = null
        dragMoved = false
        dropped = false
        removed = false
        dragFrom = (payload as? Item)?.page?.takeIf { !isDock(it) }
        (dropBar.getChildAt(0) as TextView).text =
            a.getString(if (payload is Item || payload is FolderChild) R.string.remove else R.string.cancel)
        dropBar.getChildAt(1).visibility = if (infoOf(payload) != null) View.VISIBLE else View.GONE
        dropBar.getChildAt(2).visibility = if (uninstallOf(payload) != null) View.VISIBLE else View.GONE
        // As Launcher3: the lifted icon stays where it was under the finger (the default shadow centres on it), and
        // its cell is left empty.
        val at = IntArray(2).also { v.getLocationInWindow(it) }
        val touch =
            Point(
                (a.lastDown.x - at[0]).toInt().coerceIn(0, v.width),
                (a.lastDown.y - at[1]).toInt().coerceIn(0, v.height),
            )
        dragGrabX = if (v.width > 0) touch.x.toFloat() / v.width else 0.5f
        dragGrabY = if (v.height > 0) touch.y.toFloat() / v.height else 0.5f
        // The system drag waits for the finger to move (onTouch): started at the long-press itself, it held the main
        // thread 25–30 ms (performDrag) and sent a stream of pointer-icon calls, on every press that only wanted the
        // menu.
        pending = { lift(v, payload, touch) }
        // The menu shows the moment the long-press registers, as on the wallpaper; moving the drag closes it
        // (trackDrag).
        // Not for a drag out of a menu row (a shortcut): that menu stays until the drag moves.
        if (a.homeMenus.menu == null)
            a.later { if (dragSource === v && !dragMoved && v.isAttachedToWindow) a.homeMenus.showPopup(v, payload) }
    }

    /** A long-press whose drag starts once the finger moves ([startDrag]); null otherwise. */
    private var pending: (() -> Unit)? = null

    /**
     * A long-press waits for the finger to move: home's root ([HomeTouch]) then gives the drag the touch and calls
     * [lift].
     */
    val waiting
        get() = pending != null

    /** Starts the system drag of the waiting long-press. */
    fun lift() {
        val p = pending ?: return
        pending = null
        p()
    }

    /**
     * The activity's touch stream: a waiting drag goes on release. A new DOWN: an accessibility long-press, which has
     * no touch stream of its own.
     */
    fun onTouch(ev: MotionEvent) {
        if (pending == null) return
        when (ev.actionMasked) {
            // Released in place: the menu stays, as a drag that never moved.
            MotionEvent.ACTION_UP -> {
                val src = dragSource
                val payload = dragPayload
                pending = null
                dragSource = null
                if (src != null && !dragMoved && src.isAttachedToWindow && a.homeMenus.menu == null)
                    a.homeMenus.showPopup(src, payload)
            }
            MotionEvent.ACTION_CANCEL,
            MotionEvent.ACTION_DOWN -> {
                pending = null
                dragSource = null
            }
        }
    }

    private fun lift(v: View, payload: Any, touch: Point) {
        val shadow: View.DragShadowBuilder =
            if (v is WidgetFrame) widgetShadow(v, touch)
            else SwayShadow(v, touch, sways = a.looks.str("wiggle") == "held")
        val started =
            v.isAttachedToWindow &&
                v.startDragAndDrop(ClipData.newPlainText("", ""), shadow, payload, View.DRAG_FLAG_OPAQUE)
        // No drag means no ENDED to undo what follows; the menu already shows.
        if (!started) {
            dragSource = null
            return
        }
        sway = shadow as? SwayShadow
        if (payload is Item) v.alpha = 0f
        if (a.looks.on("wiggle"))
            wiggles =
                a.iconViews.map { iv ->
                    android.animation.ObjectAnimator.ofFloat(iv.image, "rotation", -4f, 4f).apply {
                        duration = 140
                        repeatCount = android.animation.ValueAnimator.INFINITE
                        repeatMode = android.animation.ValueAnimator.REVERSE
                        start()
                    }
                }
    }

    /**
     * Drag shadow for a widget or widget stack: draws the live widget on hardware shadow canvases (with a translucent
     * card fallback on error), and skips drawing live [WidgetHostView] descendants onto software canvases where
     * hardware bitmaps would trip [WidgetHostView.failed] and corrupt the live widget (#92).
     */
    private fun widgetShadow(v: WidgetFrame, touch: Point) =
        object : View.DragShadowBuilder(v) {
            override fun onProvideShadowMetrics(size: Point, touchPoint: Point) {
                size.set(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1))
                touchPoint.set(touch.x.coerceIn(0, size.x), touch.y.coerceIn(0, size.y))
            }

            override fun onDrawShadow(canvas: android.graphics.Canvas) {
                if (!canvas.isHardwareAccelerated) {
                    drawWidgetPlaceholder(canvas, v.width, v.height)
                    return
                }
                val save = canvas.saveCount
                try {
                    v.draw(canvas)
                } catch (_: Throwable) {
                    canvas.restoreToCount(save)
                    drawWidgetPlaceholder(canvas, v.width, v.height)
                }
            }
        }

    private fun drawWidgetPlaceholder(canvas: android.graphics.Canvas, w: Int, h: Int) {
        val card = pageCard()
        card.setBounds(0, 0, w.coerceAtLeast(1), h.coerceAtLeast(1))
        card.draw(canvas)
    }

    private var wiggles = listOf<android.animation.Animator>()

    /** The drag shadow in flight, which sways with the finger. */
    private var sway: SwayShadow? = null

    /**
     * A drag that never moves is a long-press: its menu stays. [keepOverlay]: a folder window reordering its icons,
     * which keeps it and the drawer behind it until the drag leaves the folder.
     */
    fun trackDrag(v: View, e: DragEvent, keepOverlay: Boolean = false) {
        // Only our own drags: one from another window (desktop windowing) has no localState here, and no dragEnded to
        // undo this.
        if (e.action != DragEvent.ACTION_DRAG_LOCATION || e.localState == null || dragSource == null) return
        val loc = IntArray(2).also { v.getLocationOnScreen(it) }
        val x = loc[0] + e.x
        val y = loc[1] + e.y
        sway?.moved(x, y)
        // A drag on home keeps the page full size (#106) until it reaches the drop targets' strip at the top.
        if (dragMoved) {
            if (homeState == HomeState.NORMAL && dragSource != null && y < a.insets.top + 72 * a.dp)
                setHomeState(HomeState.DRAG)
            return
        }
        val s = dragStart ?: PointF(x, y).also { dragStart = it }
        if (hypot(x - s.x, y - s.y) > 16 * a.dp) {
            dragMoved = true
            // As Nova: a drag within a folder keeps home as it is until it leaves the folder (openFolderWindow's
            // leave).
            // Zoom out while dragging (Nova's Drop targets): home shrinks at once too, as a drawer drag does.
            if (!keepOverlay)
                liftDrag(shrink = a.looks.on("dragZoom") || a.drawerOrNull?.visible == true || a.overlay != null)
            a.root.tick()
            a.homeMenus.closeMenu()
            if (!keepOverlay) {
                a.drawerOrNull?.hide(animate = false)
                a.closeOverlay()
            }
        }
    }

    /**
     * Home's drag mode: drop targets and the shrunk page. A drag that never moves stays a long-press: none until it
     * does. [shrink] false (a drag that started on home): both wait until the drag nears the top (trackDrag). A drawer
     * folder's app has no drop targets: it only reorders or copies to home.
     */
    fun liftDrag(shrink: Boolean = true) {
        // Every drag, shrunk or not, strokes its drop outline in the accent: unset it drew black (#106).
        (a.pages + a.dockPages).forEach { it.outlineColor = workspaceAccent() }
        if (shrink) setHomeState(HomeState.DRAG)
        addDragPage()
    }

    /** For views that cover home (drawer, folder window): follow the drag but never accept the drop. */
    val passDrag = View.OnDragListener { v, e ->
        trackDrag(v, e)
        if (e.action == DragEvent.ACTION_DRAG_LOCATION || e.action == DragEvent.ACTION_DRAG_ENDED) cancelEdgeFlip()
        e.action != DragEvent.ACTION_DROP
    }

    fun dropListener(cell: CellLayout) = View.OnDragListener { v, e ->
        if (e.localState == null) return@OnDragListener false // another window's drag: not for home
        (e.localState as? PageMove)?.let {
            return@OnDragListener pageDrag(cell, e, it)
        }
        trackDrag(v, e)
        when (e.action) {
            DragEvent.ACTION_DRAG_LOCATION -> {
                edgeFlip(if (isDock(cell.page)) a.dock else a.workspace, e.x, cell.width)
                val merge = a.mergeTarget(cell, e.x, e.y, e.localState)
                a.folderFx.hover(cell, merge)
                val stack = stackTarget(cell, e.x, e.y, e.localState)
                cell.landing =
                    when {
                        stack != null -> Rect(stack.x, stack.y, stack.x + stack.w, stack.y + stack.h)
                        merge != null || !dragMoved -> null
                        else -> landing(cell, e.x, e.y, e.localState)
                    }
            }
            DragEvent.ACTION_DRAG_EXITED -> {
                a.folderFx.hover(cell, null)
                cell.landing = null
            }
            DragEvent.ACTION_DROP -> {
                cancelEdgeFlip()
                a.folderFx.clearHover()
                return@OnDragListener drop(cell, e.x, e.y, e.localState)
            }
            // An accepted drop's ENDED goes to the accepting view only, so every cell must clean up too.
            DragEvent.ACTION_DRAG_ENDED -> dragEnded()
        }
        true
    }

    /**
     * Drop target shown at the top while dragging, as in Launcher3: an outline in the label colour, filled while
     * hovered.
     */
    fun dropTarget(kind: String) =
        a.text(
                a.getString(
                    when (kind) {
                        "uninstall" -> R.string.uninstall
                        "info" -> R.string.app_info
                        else -> R.string.remove
                    },
                ),
                14f,
                medium = true,
            )
            .apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                val p = (16 * a.dp).toInt()
                setPadding(p, 0, p * 5 / 4, 0)
                compoundDrawablePadding = p / 2
                fun look(hover: Boolean) {
                    val line = a.looks.color("labelColor")
                    val fg = if (hover) a.m3.onPrimaryContainer else line
                    // Translucent scrim behind the pill so light label colours stay readable on a light wallpaper.
                    val scrim = if (luminance(line) > 0.45f) 0x8C000000.toInt() else 0xA6FFFFFF.toInt()
                    background =
                        if (hover) a.rounded(a.m3.primaryContainer, 24 * a.dp)
                        else a.rounded(scrim, 24 * a.dp, line, 1.5f * a.dp)
                    setTextColor(fg)
                    setCompoundDrawablesRelative(
                        a.symbol(
                                when (kind) {
                                    "uninstall" -> "delete"
                                    "info" -> "info"
                                    else -> "close"
                                },
                                fg,
                                20f,
                            )
                            .apply {
                                setBounds(0, 0, intrinsicWidth, intrinsicHeight)
                            },
                        null,
                        null,
                        null,
                    )
                }
                look(false)
                setOnDragListener { _, e ->
                    val p = e.localState ?: return@setOnDragListener false
                    when (e.action) {
                        DragEvent.ACTION_DRAG_ENTERED -> {
                            cancelEdgeFlip()
                            look(true)
                            tick()
                        }
                        DragEvent.ACTION_DRAG_EXITED -> look(false)
                        DragEvent.ACTION_DROP -> {
                            cancelEdgeFlip()
                            when (kind) {
                                "remove" ->
                                    when (p) {
                                        is PageMove -> {
                                            endPageDrag()
                                            a.later {
                                                a.removePageAt(p.index) {
                                                    a.afterLayout(a.workspace) {
                                                        a.workspace.snapTo(
                                                            minOf(p.index, a.pageLayout.pages - 1),
                                                            animate = false,
                                                        )
                                                        a.homeMenus.homeOverview(animate = false)
                                                    }
                                                }
                                            }
                                        }
                                        is Item -> {
                                            a.removeItem(p)
                                            removed = true
                                        }
                                        is FolderChild -> a.removeFromFolder(p, redraw = false)
                                    }
                                "uninstall" ->
                                    appOf(p)?.let { a.uninstall(it) }
                                        ?: uninstallOf(p)?.let { (pkg, user) ->
                                            runCatching {
                                                a.startActivity(
                                                    android.content
                                                        .Intent(
                                                            android.content.Intent.ACTION_DELETE,
                                                            android.net.Uri.parse("package:$pkg"),
                                                        )
                                                        .putExtra(android.content.Intent.EXTRA_USER, user),
                                                )
                                            }
                                                .onFailure { a.toast(R.string.no_app_handles) }
                                        }
                                "info" ->
                                    infoOf(p)?.let { (c, user) ->
                                        runCatching { a.launcherApps.startAppDetailsActivity(c, user, null, null) }
                                    }
                            }
                        }
                        DragEvent.ACTION_DRAG_ENDED -> {
                            cancelEdgeFlip()
                            look(false)
                            dragEnded()
                        }
                    }
                    true
                }
            }

    var spring = 0f
    private var springAnim: ValueAnimator? = null

    /** Space [homeOverview]'s buttons take at the bottom of the screen; 0 for a drag, which has none. */
    var springBottom = 0
    /** The shrunk page's scale, from [springScale]. */
    private var cardScale = SPRING_SCALE
    /** The [springBottom] [cardScale] was worked out for. */
    private var cardBottom = 0

    /**
     * Launcher3's spring-loaded home, for a drag and for the hold-home overview: the pages shrink into outlined cards a
     * gap apart, so the neighbours peek in, and the top strip is left to the drop targets. [on] false grows them back;
     * [animate] false jumps there (a rebuild reopening the overview).
     */
    private fun springLoad(on: Boolean, animate: Boolean = true) {
        val accent = workspaceAccent()
        (a.pages + a.dockPages).forEach {
            it.outlineColor = accent
            if (!on) it.landing = null
        }
        val box = a.workspace.parent as ViewGroup
        // Also mid-way: the overview opened while a drop's shrink was still undoing needs room for its buttons.
        if (on && (spring == 0f || springBottom != cardBottom)) {
            cardBottom = springBottom
            var top = 0
            var v: View = a.workspace
            while (v !== a.root) {
                top += v.top
                v = v.parent as View
            }
            // The cards' top lands just under the drop targets; they scale about the point that puts it there. Their
            // bottom stays 16 dp clear of the overview's buttons; without the dock the page is taller.
            val cardTop = a.insets.top + 76 * a.dp
            cardScale = springScale(a.workspace.height, cardTop, a.root.height - springBottom - 16 * a.dp)
            a.workspace.pivotX = a.workspace.width / 2f
            a.workspace.pivotY = (cardTop - cardScale * top) / (1 - cardScale) - top
            // The neighbours draw outside the shrunk page's bounds.
            a.workspace.clipChildren = false
            box.clipChildren = false
        }
        if (on)
            a.pages.forEach {
                if (it.background == null) it.background = pageCard().apply { alpha = (spring * 255).toInt() }
            }
        springAnim?.cancel()
        // Reads the current workspace: one running past a rebuild would shrink the new home's.
        val alive = a.lifetime.token()
        springAnim =
            ValueAnimator.ofFloat(spring, if (on) 1f else 0f).apply {
                duration = 300
                interpolator = EASE
                addUpdateListener {
                    if (!alive()) return@addUpdateListener
                    spring = it.animatedValue as Float
                    val s = 1 - (1 - cardScale) * spring
                    a.workspace.scaleX = s
                    a.workspace.scaleY = s
                    // 16 dp between the cards on screen.
                    a.workspace.gap = 16 * a.dp / cardScale * spring
                    a.pages.forEach { p -> p.background?.alpha = (spring * 255).toInt() }
                    dropBar.alpha = spring
                }
                if (!on)
                    addListener(
                        object : android.animation.AnimatorListenerAdapter() {
                            override fun onAnimationEnd(a: android.animation.Animator) {
                                if (spring != 0f || !alive()) return
                                dropBar.visibility = View.GONE
                                this@DragController.a.pages.forEach { it.background = null }
                                this@DragController.a.workspace.clipChildren = true
                                box.clipChildren = true
                            }
                        },
                    )
                start()
                if (!animate) end()
            }
    }

    /**
     * Launcher3's workspace accent: its light tone over a dark wallpaper (light labels), its dark tone otherwise. The
     * Appliance look keeps to its legends' colour.
     */
    private fun workspaceAccent(): Int {
        val label = a.looks.color("labelColor")
        return if (a.m3.housing) label else a.m3.ramps[0](if (luminance(label) > 0.5) 90 else 10)
    }

    /** A shrunk page's card: a light fill and an outline in the accent. */
    private fun pageCard(): Drawable =
        a.rounded(
            a.looks.color("labelColor") and 0xFFFFFF or 0x1F000000,
            28 * a.dp,
            workspaceAccent() and 0xFFFFFF or 0x99000000.toInt(),
            2 * a.dp,
        )

    /** Resets overview page-drag state so a cancelled, declined or single-page drop never leaves it stuck (#91). */
    private fun endPageDrag() {
        if (!pageDragging) return
        cancelEdgeFlip()
        pageDragging = false
        dropBar.visibility = View.GONE
        a.pages.forEach { it.alpha = 1f }
    }

    fun dragEnded() {
        cancelEdgeFlip()
        a.folderFx.clearHover()
        endPageDrag()
        val src = dragSource ?: return // ENDED can fan out to several listeners; first one wins
        dragSource = null
        dragGrabX = 0.5f
        dragGrabY = 0.5f
        wiggles.forEach { it.cancel() }
        a.iconViews.forEach { it.image.rotation = 0f }
        wiggles = emptyList()
        sway?.end()
        sway = null
        // A drag that never shrank home doesn't go through springLoad's cleanup: its last outline stayed (#106).
        (a.pages + a.dockPages).forEach { it.landing = null }
        setHomeState(HomeState.NORMAL)
        src.alpha = 1f
        val moved = dragMoved
        // Successful cell drops already mounted the result. Remove targets and cancellations still need cleanup.
        val rendered = dropped
        val payload = dragPayload
        // Posted: adding or removing views while ENDED is still being dispatched throws
        // ConcurrentModificationException in ViewGroup.dispatchDragEvent.
        // A drag that never moved already shows its menu (startDrag); it stays open.
        a.later {
            if (!moved && src.isAttachedToWindow) {
                if (a.homeMenus.menu == null) a.homeMenus.showPopup(src, payload)
            } else {
                val rebuilt = settleDragPages()
                if (!rendered && !rebuilt) a.render()
            }
        }
    }

    /** Home's one state; [setHomeState] changes it. */
    var homeState = HomeState.NORMAL
        private set

    /**
     * As Launcher3's state manager: one call puts home in [s], and everything follows from it. The page shrinks into
     * its outline for the hold-home buttons and for a drag; the buttons also take the dock's and page dots' place, and
     * a drag shows its drop targets (not for a drawer folder's app, which only reorders or copies to home).
     */
    fun setHomeState(s: HomeState, animate: Boolean = true) {
        if (s == homeState) return
        if (s != HomeState.OVERVIEW) endPageDrag()
        homeState = s
        if (s == HomeState.OVERVIEW) addPlusPage() else removePlusPage()
        springLoad(s != HomeState.NORMAL, animate)
        a.workspace.onPageTap = if (s == HomeState.OVERVIEW) ::overviewTap else null
        a.workspace.onPageHold = if (s == HomeState.OVERVIEW) ::overviewHold else null
        a.chrome.reconcile(animateOverviewChrome = animate)
        if (s == HomeState.DRAG && dragPayload !is GroupChild) dropBar.visibility = View.VISIBLE
    }

    /** The overview's last card: tapping its "+" adds a page there (up to the Pages setting's 9). */
    private var plusPage: CellLayout? = null

    private fun addPlusPage() {
        if (plusPage != null || a.locked || a.pages.size >= MAX_PAGES) return
        newPage(a.pages.size)
            .apply {
                setOnLongClickListener(null)
                isLongClickable = false
                foreground =
                    android.graphics.drawable
                        .LayerDrawable(arrayOf(a.symbol("add", a.looks.color("labelColor"), 48f)))
                        .apply { setLayerGravity(0, Gravity.CENTER) }
                contentDescription = a.getString(R.string.page_add)
            }
            .also {
                plusPage = it
                a.attachPage(it)
            }
    }

    private fun removePlusPage() {
        val p = plusPage ?: return
        plusPage = null
        a.detachPage(p)
        if (a.workspace.current >= a.pages.size) a.workspace.snapTo(a.pages.size - 1)
    }

    /** The overview: a tap opens the page under it, or adds one on "+"; off the pages it closes. */
    private fun overviewTap(i: Int) {
        val page = a.pages.getOrNull(i)
        when {
            page == null -> a.homeMenus.closeMenu()
            page === plusPage -> addPageInPlace(page)
            else -> {
                a.workspace.snapTo(i)
                a.homeMenus.closeMenu()
            }
        }
    }

    /**
     * "+" tapped: as on One UI, its card becomes the new empty page where it is (its "+" fades out) and a new "+" card
     * slides in after it, all without a rebuild, so nothing on screen blinks.
     */
    private fun addPageInPlace(page: CellLayout) {
        plusPage = null
        page.contentDescription = null
        page.onHold { a.homeMenus.homeOverview() }
        page.foreground?.let { plus ->
            ValueAnimator.ofInt(255, 0).apply {
                duration = 180
                addUpdateListener { plus.alpha = it.animatedValue as Int }
                addListener(
                    object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(a: android.animation.Animator) {
                            if (page.foreground === plus) page.foreground = null
                        }
                    },
                )
                start()
            }
        }
        a.editLayout(redraw = false) { it.addPage() } // the views are right already
        a.indicator.count = a.pages.size
        page.tick()
        addPlusPage()
        // Its card and "+" fade in; not the view's alpha, which the shrunk workspace sets on every layout.
        plusPage?.let { next ->
            val card = pageCard().also { next.background = it }
            val plus = next.foreground
            ValueAnimator.ofInt(0, 255).apply {
                duration = 260
                startDelay = 80
                addUpdateListener {
                    card.alpha = it.animatedValue as Int
                    plus?.alpha = it.animatedValue as Int
                }
                start()
            }
            card.alpha = 0
            plus?.alpha = 0
        }
    }

    private fun overviewHold(i: Int) {
        val page = a.pages.getOrNull(i)
        if (page == null || page === plusPage || a.locked) return
        page.holdBuzz()
        (dropBar.getChildAt(0) as TextView).text = a.getString(R.string.page_remove)
        dropBar.getChildAt(1).visibility = View.GONE
        dropBar.getChildAt(2).visibility = View.GONE
        dropBar.visibility = View.VISIBLE
        val s = a.workspace.scaleX
        val started =
            page.startDragAndDrop(
                null,
                object : View.DragShadowBuilder(page) {
                    override fun onProvideShadowMetrics(size: Point, touch: Point) {
                        size.set((page.width * s).toInt().coerceAtLeast(1), (page.height * s).toInt().coerceAtLeast(1))
                        touch.set(size.x / 2, size.y / 2)
                    }

                    override fun onDrawShadow(c: android.graphics.Canvas) {
                        c.scale(s, s)
                        drawPageSafe(page, c) { w, h -> drawWidgetPlaceholder(c, w, h) }
                    }
                },
                PageMove(i),
                View.DRAG_FLAG_OPAQUE,
            )
        if (started) {
            pageDragging = true
            page.alpha = 0.3f
        } else dropBar.visibility = View.GONE
    }

    /** A page's drag over [cell]: holding it near an edge turns the page; dropping it there moves it. */
    private fun pageDrag(cell: CellLayout, e: DragEvent, m: PageMove): Boolean {
        if (isDock(cell.page)) return false
        when (e.action) {
            DragEvent.ACTION_DRAG_LOCATION -> edgeFlip(a.workspace, e.x, cell.width)
            DragEvent.ACTION_DROP -> {
                cancelEdgeFlip()
                if (homeState == HomeState.OVERVIEW && cell !== plusPage && cell.page != m.index)
                    a.later { a.movePageTo(m.index, cell.page) { a.workspace.snapTo(cell.page) } }
            }
            DragEvent.ACTION_DRAG_ENDED -> endPageDrag()
        }
        return true
    }

    /** Gives a touch on the overview's shade to the shrunk pages, in their own coordinates. */
    fun toWorkspace(ev: MotionEvent) {
        val e = MotionEvent.obtain(ev)
        var x = 0
        var y = 0
        var v: View = a.workspace
        while (v !== a.root) {
            x += v.left
            y += v.top
            v = v.parent as View
        }
        e.offsetLocation(-x.toFloat(), -y.toFloat())
        e.transform(android.graphics.Matrix().also { a.workspace.matrix.invert(it) })
        a.workspace.dispatchTouchEvent(e)
        e.recycle()
    }

    fun newPage(i: Int) =
        CellLayout(a, a.looks.cols * a.sub, a.looks.rows * a.sub, i).apply {
            setOnDragListener(dropListener(this))
            onHold { a.homeMenus.homeOverview() }
            held = { a.items.filter { it !in a.views } }
        }

    /**
     * The empty page a drag adds after the last one ([addDragPage]), the home page it started on, and whether it landed
     * on home.
     */
    private var dragPage: CellLayout? = null
    private var dragFrom: Int? = null
    private var dropped = false
    private var removed = false

    /**
     * As Launcher3: while dragging, an empty page waits after the last one (up to the Pages setting's 9), unless the
     * last one is empty already. [settleDragPages] keeps it if something lands on it.
     */
    // ponytail: the page dots don't count it until the drop; Launcher3 shows it as one more dot while dragging.
    private fun addDragPage() {
        val last = a.pages.lastOrNull() ?: return
        if (
            dragPage != null ||
                a.pages.size >= MAX_PAGES ||
                (last.childCount == 0 && a.items.none { it.page == last.page })
        )
            return
        newPage(a.pages.size).also {
            it.outlineColor = workspaceAccent()
            it.background = pageCard().apply { alpha = (spring * 255).toInt() }
            dragPage = it
            a.attachPage(it)
        }
    }

    /** After a drag: [settlePages]'s rules, then a rebuild only when the page count changes. True when rebuilt. */
    private fun settleDragPages(): Boolean {
        val extra = dragPage
        dragPage = null
        val settleFrom = if (dropped || removed) dragFrom else null
        removed = false
        val (next, gone) = a.pageLayout.settleDrag(settleFrom)
        if (next.pages == a.pageLayout.pages && gone < 0 && (extra == null || extra.page >= next.pages)) {
            extra?.let {
                a.detachPage(it)
                a.workspace.snapTo(a.workspace.current.coerceAtMost(a.pages.size - 1))
            }
            return false
        }
        val show = (a.workspace.current - if (gone in 0 until a.workspace.current) 1 else 0).coerceIn(0, next.pages - 1)
        // Built again even when the count comes out the same (a page added and one removed): the drag's extra page
        // goes.
        a.editLayout(redraw = false) { next }
        a.rebuild()
        a.workspace.snapTo(show, animate = false)
        return true
    }

    /** Stops any pending edge-flip alarm when a drag leaves the edge zone or ends. */
    fun cancelEdgeFlip() {
        a.cancelLater(edgeTimer)
        edgeTimer = null
        edgeWs = null
        edgeDir = 0
    }

    /**
     * Holding a drag near the left/right edge flips to the neighbouring page after a dwell, and re-arms every 700 ms
     * while held still in the edge zone (as Launcher3's scroll alarm).
     */
    fun edgeFlip(ws: Workspace, x: Float, width: Int) {
        val dir = edgeFlipDirection(x, width, ws.current, ws.childCount, ws.infinite)
        if (dir == 0) {
            cancelEdgeFlip()
            return
        }
        if (edgeTimer != null && edgeWs === ws && edgeDir == dir) return
        cancelEdgeFlip()
        edgeWs = ws
        edgeDir = dir
        fun arm() {
            edgeTimer =
                a.later(EDGE_FLIP_MS) {
                    edgeTimer = null
                    if (!dragging || !ws.isAttachedToWindow || !ws.isShown) {
                        cancelEdgeFlip()
                        return@later
                    }
                    if (!ws.infinite && ws.current + dir !in 0 until ws.childCount) {
                        cancelEdgeFlip()
                        return@later
                    }
                    ws.snapTo(ws.current + dir)
                    if (ws.infinite || ws.current + dir in 0 until ws.childCount) arm() else cancelEdgeFlip()
                }
        }
        arm()
    }

    fun appOf(p: Any?): App? =
        when (p) {
            is App -> p
            is GroupChild -> p.app
            is Item -> if (p.isApp) a.repo.app(p) else null
            is FolderChild -> if (p.child.isApp) a.repo.app(p.child) else null
            else -> null
        }

    /**
     * Whose App info page a dragged payload opens: an app's, a shortcut's or an activity's app, a widget's provider.
     * Null for folders, launcher actions and the clock.
     */
    private fun infoOf(p: Any?): Pair<ComponentName, UserHandle>? {
        appOf(p)?.let {
            return it.info.componentName to it.info.user
        }
        val item = (p as? Item) ?: (p as? FolderChild)?.child ?: return null
        if (item.isWidget) {
            val shown = a.widgetFlow.shownWidget(item)
            if (shown <= 0) return null
            return a.awm.getAppWidgetInfo(shown)?.let { it.provider to it.profile }
        }
        if (item.pkg.isEmpty() || item.folder || item.isBlock) return null
        val info = a.repo.appInfo(item) ?: return null
        return ComponentName(info.packageName, info.packageName) to UserHandle.getUserHandleForUid(info.uid)
    }

    /** Non-system app package & profile that can be uninstalled from the drop bar (including a shown widget's app). */
    private fun uninstallOf(p: Any?): Pair<String, UserHandle>? {
        appOf(p)?.let { app ->
            val sys = app.info.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
            return if (sys) null else app.pkg to app.info.user
        }
        val item = p as? Item ?: return null
        if (!item.isWidget) return null
        val (comp, user) = infoOf(item) ?: return null
        val ai = runCatching { a.launcherApps.getApplicationInfo(comp.packageName, 0, user) }.getOrNull() ?: return null
        val sys = ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
        return if (sys) null else comp.packageName to user
    }

    /** The payload as a 1×1 item that can live in a folder, or null (widgets, folders). */
    fun asChild(p: Any?): Item? =
        when (p) {
            is Item -> if (p.isBlock || p.folder) null else p.copy(page = 0, x = 0, y = 0, w = 1, h = 1)
            is App -> Item(0, 0, 0, pkg = p.pkg, cls = p.cls, user = p.serial)
            is GroupChild -> asChild(p.app)
            is FolderChild -> p.child
            is ShortcutInfo ->
                Item(
                    0,
                    0,
                    0,
                    pkg = p.`package`,
                    shortcutId = p.id,
                    user = a.repo.serial(p.userHandle),
                    label = p.shortLabel?.toString() ?: "",
                )
            else -> null
        }

    /** A drawer folder as a new home folder with the same apps (a copy: the drawer keeps its own). */
    fun groupItem(g: Group): Item? {
        val apps =
            g.apps
                .mapNotNull { a.repo.app(it) }
                .map { Item(0, 0, 0, a.sub, a.sub, pkg = it.pkg, cls = it.cls, user = it.serial) }
        // As everywhere on home: a folder of one is that app, and there's no empty folder.
        return when (apps.size) {
            0 -> null
            1 -> apps[0]
            else -> Item(0, 0, 0, a.sub, a.sub, folder = true, label = g.name, children = apps)
        }
    }

    /** The payload as a home item, a drawer folder included. */
    private fun asItem(p: Any?) = if (p is Group) groupItem(p) else p as? Item

    /** True when [payload] is a folder's child and the folder under ([px], [py]) in [cell] is its own. */
    private fun ownFolder(cell: CellLayout, px: Float, py: Float, payload: Any?): Boolean {
        if (payload !is FolderChild || cell.page != payload.page) return false
        val (fx, fy) = cell.cellAt(px, py)
        val target = cell.viewAt(fx, fy)?.let { a.viewItems[it] } ?: return false
        return target.folder && target.page == payload.page && target.x == payload.x && target.y == payload.y
    }

    /** Where dropping [payload] at ([px], [py]) would place it (grid units), or null when it can't go there. */
    private fun landing(cell: CellLayout, px: Float, py: Float, payload: Any?): Rect? {
        if (ownFolder(cell, px, py, payload)) return null
        val moving = asItem(payload)
        if (moving == null && asChild(payload) == null) return null
        val toDock = isDock(cell.page)
        // Clocks stay on home pages; widgets and widget slots can live in the 1-row dock (#146).
        if (toDock && moving?.isClock == true) return null
        val spans =
            if (toDock || moving == null) listOf(dropSpan(moving, toDock, a.sub, cell.cols, cell.rows))
            else homeSpans(moving, a.sub, cell.cols, cell.rows)
        return spans.firstNotNullOfOrNull { (w, h) -> landing(cell, px, py, payload, w, h) }
    }

    /**
     * Same-size widget under the drop that [payload] should stack onto, or null when overlap mode is on (so same-size
     * widgets can overlap instead of auto-merging) or when the candidate is occluded by another item or hidden behind
     * [payload] itself (#93).
     */
    private fun stackTarget(cell: CellLayout, px: Float, py: Float, payload: Any?): Item? {
        if (a.looks.on("widgetOverlap")) return null
        val moving = payload as? Item ?: return null
        val onto = a.widgetFlow.stackTarget(cell, px, py, payload) ?: return null
        val ontoIdx = a.items.indexOf(onto)
        if (ontoIdx < 0) return null
        val movingIdx = a.items.indexOf(moving)
        val occluded =
            a.items.indices.any { i ->
                if (i <= ontoIdx) return@any false
                val o = a.items[i]
                o.page == onto.page &&
                    o.x <= onto.x &&
                    o.y <= onto.y &&
                    o.x + o.w >= onto.x + onto.w &&
                    o.y + o.h >= onto.y + onto.h &&
                    (i != movingIdx || (moving.page == cell.page && moving.x == onto.x && moving.y == onto.y))
            }
        return if (occluded) null else onto
    }

    private fun landing(cell: CellLayout, px: Float, py: Float, payload: Any?, w: Int, h: Int): Rect? {
        val moving = asItem(payload)
        val toDock = isDock(cell.page)
        val (gx, gy) = cell.toGrid(px, py)
        val grabX = if (moving?.isBlock == true) (if (cell.transposed) dragGrabY else dragGrabX) else 0.5f
        val grabY = if (moving?.isBlock == true) (if (cell.transposed) dragGrabX else dragGrabY) else 0.5f
        val x = kotlin.math.floor(gx - w * grabX + 0.5f).toInt().coerceIn(0, maxOf(0, cell.cols - w))
        val y = kotlin.math.floor(gy - h * grabY + 0.5f).toInt().coerceIn(0, maxOf(0, cell.rows - h))
        val overlap = a.looks.on("widgetOverlap") && moving?.isBlock == true
        if (!overlap && !cell.isFree(x, y, w, h, ignore = moving?.let { a.views[it] })) {
            val rest = a.detached(a.items, payload) ?: return null
            val visibleOnPage = rest.filter {
                it.page == cell.page && it.x + it.w <= cell.cols && it.y + it.h <= cell.rows && it in a.views
            }
            val step = if (toDock) 1 else a.sub
            if (solveReorder(visibleOnPage, cell.page, cell.cols, cell.rows, x, y, w, h, step) == null) return null
        }
        return Rect(x, y, x + w, y + h)
    }

    private fun drop(cell: CellLayout, px: Float, py: Float, payload: Any?): Boolean {
        if (!dragMoved) return false
        if (ownFolder(cell, px, py, payload)) return true
        val child = asChild(payload)
        val target = a.mergeTarget(cell, px, py, payload)
        if (child != null && target != null) {
            if (!a.mergeIntoFolder(target, child, payload)) return false
            dropped = true
            if (child.isShortcut)
                a.syncPins(child.pkg, child.user) // as the plain drop below: an unpinned shortcut stops resolving
            return true
        }
        stackTarget(cell, px, py, payload)?.let { onto ->
            val moving = payload as Item
            var stacked = false
            a.editItems(redraw = false) {
                val movingIdx = it.indexOf(moving)
                val ontoIdx = it.indexOf(onto)
                if (movingIdx < 0 || ontoIdx < 0 || movingIdx == ontoIdx) return@editItems
                val merged =
                    onto.withWidgets(onto.widgetIds + moving.widgetIds, onto.children + moving.stacked)
                        ?: return@editItems
                it[ontoIdx] = merged
                it.removeAt(movingIdx)
                stacked = true
            }
            if (!stacked) return false
            dropped = true
            a.root.confirm()
            a.renderEdit()
            return true
        }
        val spot = landing(cell, px, py, payload)
        if (spot == null) {
            a.toast(R.string.no_room)
            return false
        }
        val from = asItem(payload) ?: child ?: return false
        val docks = from.isBlock && isDock(cell.page) && !isDock(from.page)
        val placed =
            from.copy(
                page = cell.page,
                x = spot.left,
                y = spot.top,
                w = spot.width(),
                h = spot.height(),
                homeW = if (docks) from.w else from.homeW,
                homeH = if (docks) from.h else from.homeH,
            )
        val overlap = a.looks.on("widgetOverlap") && placed.isBlock
        val step = if (isDock(cell.page)) 1 else a.sub
        var placedOk = false
        var reorderFailed = false
        a.editLayout(redraw = false) { current ->
            if (!isDock(cell.page) && cell.page >= MAX_PAGES) return@editLayout current
            // Gone from where it came from (its app was removed, its folder changed) since the drag began: placing it
            // would make a second one.
            val rest = a.detached(current.items, payload) ?: return@editLayout current
            val (visibleOnPage, untouched) =
                rest.partition {
                    it.page == cell.page && it.x + it.w <= cell.cols && it.y + it.h <= cell.rows && it in a.views
                }
            val occupied =
                !overlap &&
                    visibleOnPage.any {
                        overlaps(it.x, it.y, it.w, it.h, spot.left, spot.top, spot.width(), spot.height())
                    }
            val finalRest =
                if (occupied) {
                    val moved =
                        solveReorder(
                            visibleOnPage,
                            cell.page,
                            cell.cols,
                            cell.rows,
                            spot.left,
                            spot.top,
                            spot.width(),
                            spot.height(),
                            step,
                        )
                            ?: run {
                                reorderFailed = true
                                return@editLayout current
                            }
                    untouched + moved
                } else rest
            // Where it was in the drawing order, so a widget sent to back stays behind what it overlaps; a new one goes
            // on top.
            val at = (payload as? Item)?.let(current.items::indexOf) ?: -1
            val nextItems = finalRest.toMutableList().apply { add(if (at in 0..size) at else size, placed) }
            val nextPages = if (!isDock(cell.page)) maxOf(current.pages, cell.page + 1) else current.pages
            placedOk = true
            current.copy(items = nextItems, pages = nextPages)
        }
        if (!placedOk) {
            if (reorderFailed) a.toast(R.string.no_room)
            return false
        }
        dropped = true
        a.root.tick()
        if (placed.isShortcut) a.syncPins(placed.pkg, placed.user)
        a.renderEdit()
        return true
    }
}

/**
 * Draws [page] onto [canvas], avoiding invoking live [WidgetFrame] children on a software canvas where a widget holding
 * hardware bitmaps would trip [WidgetHostView.failed] and swap the live widget to its error view (#92).
 */
internal fun drawPageSafe(page: ViewGroup, canvas: android.graphics.Canvas, placeholder: (Int, Int) -> Unit) {
    if (canvas.isHardwareAccelerated) {
        runCatching { page.draw(canvas) }
        return
    }
    page.background?.draw(canvas)
    for (i in 0 until page.childCount) {
        val c = page.getChildAt(i)
        if (c.visibility != View.VISIBLE) continue
        val save = canvas.save()
        canvas.translate(c.left + c.translationX, c.top + c.translationY)
        if (c is WidgetFrame) placeholder(c.width, c.height) else runCatching { c.draw(canvas) }
        canvas.restoreToCount(save)
    }
}

/**
 * Make-space reorder solver for occupied drops: relocates every item on [page] that overlaps the target rectangle
 * `([x], [y], [w], [h])` to the nearest free spot on the same page (snapping by [step]), returning the updated list or
 * null if the page has no room.
 */
fun solveReorder(
    items: List<Item>,
    page: Int,
    cols: Int,
    rows: Int,
    x: Int,
    y: Int,
    w: Int,
    h: Int,
    step: Int = 1,
): List<Item>? {
    fun hits(a: Item, bx: Int, by: Int, bw: Int, bh: Int) =
        a.x < bx + bw && a.x + a.w > bx && a.y < by + bh && a.y + a.h > by
    val out = items.toMutableList()
    val blockers = out.indices.filter { out[it].page == page && hits(out[it], x, y, w, h) }
    if (blockers.isEmpty()) return out
    val movedIndices = blockers.toSet()
    val fixed = out.filterIndexed { i, it -> it.page == page && i !in movedIndices }
    val placed =
        ArrayList<Item>(fixed.size + blockers.size + 1).apply {
            addAll(fixed)
            add(Item(page, x, y, w, h))
        }
    // Place larger blockers (widgets) first so icons can fill remaining single-cell gaps around them.
    val ordered = blockers.sortedByDescending { out[it].w * out[it].h }
    val s = step.coerceAtLeast(1)
    for (idx in ordered) {
        val b = out[idx]
        fun scan(range: Int): Pair<Int, Int>? {
            var bestX = -1
            var bestY = -1
            var bestDist = Int.MAX_VALUE
            var cy = 0
            while (cy + b.h <= rows) {
                var cx = 0
                while (cx + b.w <= cols) {
                    if (placed.none { hits(it, cx, cy, b.w, b.h) }) {
                        val dist = kotlin.math.abs(cx - b.x) + kotlin.math.abs(cy - b.y)
                        if (dist < bestDist) {
                            bestDist = dist
                            bestX = cx
                            bestY = cy
                        }
                    }
                    cx += range
                }
                cy += range
            }
            return if (bestX < 0) null else bestX to bestY
        }
        // On a subgrid, try aligned spots first and fall back to every sub-cell for odd-sized widgets.
        val spot = (if (s > 1) scan(s) else null) ?: scan(1) ?: return null
        val relocated = b.copy(x = spot.first, y = spot.second)
        out[idx] = relocated
        placed += relocated
    }
    return out
}

/** Sizes to try [item] at on home, best first: a dock widget goes back to the size it had there, else to one row. */
fun homeSpans(item: Item, sub: Int, cols: Int, rows: Int): List<Pair<Int, Int>> =
    listOf(item, item.copy(homeW = 0, homeH = 0)).map { dropSpan(it, toDock = false, sub, cols, rows) }.distinct()

/**
 * Target grid span (width, height) when dropping [moving] onto a dock or home cell layout. Widgets crossing between
 * home sub-cells and the 1-row dock convert cleanly between [sub]-cell units and whole dock columns (#146).
 */
fun dropSpan(moving: Item?, toDock: Boolean, sub: Int, cols: Int, rows: Int): Pair<Int, Int> {
    val unit = if (toDock) 1 else sub
    if (moving?.isBlock != true) return unit to unit
    val fromDock = isDock(moving.page)
    return when {
        toDock && !fromDock -> ((moving.w + sub - 1) / sub).coerceIn(1, cols) to 1
        toDock -> moving.w.coerceIn(1, cols) to 1
        fromDock -> {
            // Resized in the dock, its new width counts, and only the height it had on home comes back.
            val sameW = moving.homeW > 0 && (moving.homeW + sub - 1) / sub == moving.w
            val w = if (sameW) moving.homeW else moving.w * sub
            val h = moving.homeH.takeIf { it > 0 } ?: sub
            w.coerceIn(1, cols) to h.coerceIn(1, rows)
        }
        else -> moving.w.coerceIn(1, cols) to moving.h.coerceIn(1, rows)
    }
}
