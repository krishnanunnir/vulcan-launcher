package dev.vulcanlauncher.home

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.PinActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.importer.RESTORING_WIDGETS
import dev.vulcanlauncher.importer.SKIPPED_WIDGETS
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.Profile
import dev.vulcanlauncher.model.SpaceState
import dev.vulcanlauncher.model.dockIndex
import dev.vulcanlauncher.model.fillSlot
import dev.vulcanlauncher.model.isDock
import dev.vulcanlauncher.model.itemsFromJson
import dev.vulcanlauncher.model.itemsToJson
import dev.vulcanlauncher.model.labelOrder
import dev.vulcanlauncher.model.matchScore
import dev.vulcanlauncher.model.restoredWidgets
import dev.vulcanlauncher.model.spots
import dev.vulcanlauncher.model.withWidgets
import dev.vulcanlauncher.ui.legend
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.onHold
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.searchField
import dev.vulcanlauncher.ui.seedWidgetColors
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.systemInsets
import dev.vulcanlauncher.ui.text
import kotlin.math.ceil
import kotlin.math.roundToInt
import org.json.JSONObject

/** Where a widget being added will land once Android's bind and setup screens return (#146, #185). */
enum class WidgetTarget(val key: String) {
    HOME("home"),
    NOW("now"),
    SEARCH_BAR("searchBar");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: HOME
    }
}

const val SEARCH_WIDGET_ID = "searchWidgetId"

/**
 * A widget being added: its [id], provider, where it lands (from home page [page] on), and the imported spot it fills
 * ([slot], during a restore).
 */
class WidgetSetup(
    val id: Int,
    val info: AppWidgetProviderInfo,
    val target: WidgetTarget,
    val slot: Item?,
    val page: Int,
)

/**
 * Home-screen widgets: their views and stacks, and the pick, bind, configure and place flow. Owns the state of a widget
 * mid-setup: [setup] while home holds it, the hand-off's payload while Android's bind or the widget's setup screen is
 * open, as the launcher can be killed meanwhile (#297).
 */
class WidgetFlow(private val a: MainActivity) {
    private var setup: WidgetSetup? = null
    private var pendingLayoutListener: android.view.ViewTreeObserver.OnGlobalLayoutListener? = null
    private var pendingLayoutView: View? = null
    private var restoringLoop = false

    /** A widget is between its steps here (waiting for home's first layout to be placed). */
    val settingUp
        get() = setup != null

    /** Kept across render(), so a widget isn't inflated again (and reset) whenever any item changes. */
    private val widgetFrames = HashMap<Int, WidgetFrame>()

    /**
     * Cached [AppWidgetProviderInfo] by widget id; dropped in [keepViews], [dropWidget] and [invalidateProviderCache].
     */
    private val providerInfos = HashMap<Int, AppWidgetProviderInfo>()

    /** Cached default widget padding by provider component; cleared on density change and [invalidateProviderCache]. */
    private val defaultPaddings = HashMap<ComponentName, Rect>()
    private var defaultPaddingDpi = 0

    /** Cached installed providers by profile serial for restored widget slots; cleared in [invalidateProviderCache]. */
    private val profileProviders = HashMap<Long, List<AppWidgetProviderInfo>>()

    /** Widget IDs waiting on an active Undo snackbar, so startup sweep doesn't free them prematurely. */
    val undoWidgetIds = HashSet<Int>()

    /** Shuts down picker background work and clears pending layout listeners when home is destroyed. */
    fun close() {
        replaceSetup(null)
        widgetPickerWorker.shutdownNow()
    }

    /** Cached/safe provider package lookup for [id], used on package updates and rendering. */
    fun providerPkg(id: Int): String? = providerInfo(id)?.provider?.packageName

    /** Drops cached provider metadata after package or profile changes. */
    fun invalidateProviderCache() {
        providerInfos.clear()
        defaultPaddings.clear()
        profileProviders.clear()
        withWidgetsVersion = -1L
        withWidgets = emptySet()
    }

    private fun providerInfo(id: Int): AppWidgetProviderInfo? {
        if (id <= 0) return null
        providerInfos[id]?.let {
            return it
        }
        val info = runCatching { a.awm.getAppWidgetInfo(id) }.getOrNull() ?: return null
        providerInfos[id] = info
        return info
    }

    private fun clearPendingLayoutListener() {
        val listener = pendingLayoutListener ?: return
        pendingLayoutView?.viewTreeObserver?.let { vto ->
            if (vto.isAlive) vto.removeOnGlobalLayoutListener(listener)
        }
        pendingLayoutListener = null
        pendingLayoutView = null
    }

    private fun replaceSetup(next: WidgetSetup?) {
        clearPendingLayoutListener()
        val old = setup
        if (old != null && old !== next && !widgetPlaced(old.id)) dropWidget(old.id)
        setup = next
    }

    private fun releaseFrame(frame: WidgetFrame) {
        (frame.getChildAt(0) as? WidgetHostView)?.let { hv ->
            hv.asyncExecutor = null
            hv.setExecutor(null)
        }
        (frame.parent as? ViewGroup)?.removeView(frame)
    }

    /** Avoid decoding Now cards on every edit when there is no widget state to prune. */
    fun pruneViews() {
        if (widgetFrames.isEmpty() && tints.isEmpty() && stackShown.isEmpty() && providerInfos.isEmpty()) return
        keepViews(
            LinkedHashSet<Int>().apply {
                for (item in a.items) addAll(item.widgetIds)
                for (card in a.nowCards()) addAll(card.widgetIds)
                addAll(undoWidgetIds)
                if (searchBarWidgetId > 0) add(searchBarWidgetId)
            },
        )
    }

    /** Forgets the kept views of every widget not in [ids]. */
    fun keepViews(ids: Set<Int>) {
        val it = widgetFrames.entries.iterator()
        while (it.hasNext()) {
            val (id, frame) = it.next()
            if (id !in ids) {
                releaseFrame(frame)
                it.remove()
            }
        }
        tints.keys.retainAll(ids)
        stackShown.keys.retainAll(ids)
        providerInfos.keys.retainAll(ids)
    }

    /** Evicts any kept view/state for [id] and frees the widget ID from Android's host. */
    fun dropWidget(id: Int) {
        if (id <= 0) return
        widgetFrames.remove(id)?.let(::releaseFrame)
        tints.remove(id)
        stackShown.remove(id)
        providerInfos.remove(id)
        runCatching { a.host.deleteAppWidgetId(id) }
    }

    @Suppress("DEPRECATION")
    private fun defaultPadding(info: AppWidgetProviderInfo): Rect {
        val dpi = a.resources.configuration.densityDpi
        if (dpi != defaultPaddingDpi) {
            defaultPaddings.clear()
            defaultPaddingDpi = dpi
        }
        defaultPaddings[info.provider]?.let {
            return it
        }
        val r = runCatching {
            AppWidgetHostView.getDefaultPaddingForWidget(a, info.provider, null)
        }
            .getOrElse { Rect() }
        defaultPaddings[info.provider] = r
        return r
    }

    /** The colour each kept widget view was last recoloured from ("" the phone's), so it's redrawn only on a change. */
    private val tints = HashMap<Int, String>()

    fun widgetView(item: Item): View? {
        val info = providerInfo(item.widgetId) ?: return null
        // Android's own widget padding, scaled by the widget's own Padding or else Widget padding (0–200%, as
        // Lawnchair; #121).
        val pad = if (item.pad >= 0) item.pad else a.looks.int("widgetPadding")
        return hostFrame(item.widgetId, info, pad / 100f, item.tint)
    }

    /**
     * The frame holding widget [id]'s view, made once and reused; [pad] scales Android's own widget padding, and [tint]
     * ("" for the phone's) recolours it on Android 12+.
     */
    @Suppress("DEPRECATION")
    private fun hostFrame(id: Int, info: AppWidgetProviderInfo, pad: Float, tint: String = ""): WidgetFrame? {
        // A frame that was in a stack still sits in it, moved aside or hidden.
        widgetFrames[id]?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            it.translationX = 0f
            it.visibility = View.VISIBLE
            (it.getChildAt(0) as? AppWidgetHostView)?.let { hv -> style(id, hv, info, pad, tint) }
            return it
        }
        // A widget whose view can't be made leaves its cells empty this time; it must not take home down.
        val hv: AppWidgetHostView =
            runCatching { a.host.createView(WidgetClickContext(a.applicationContext), id, info) }
                .onFailure {
                    android.util.Log.w("Vulcan", "widget ${info.provider.flattenToShortString()}: no view", it)
                }
                .getOrNull() ?: return null
        (hv as? WidgetHostView)?.asyncExecutor = WIDGET_INFLATOR
        hv.setExecutor(WIDGET_INFLATOR)
        tints.remove(id) // a new view has the phone's colours
        style(id, hv, info, pad, tint)
        var pendingSizeReport = false
        var reportedW = 0
        var reportedH = 0
        fun sendSize() {
            if (!hv.isAttachedToWindow || a.isDestroyed) {
                pendingSizeReport = true
                return
            }
            val w = hv.width
            val h = hv.height
            if (w <= 0 || h <= 0) return
            pendingSizeReport = false
            reportedW = w
            reportedH = h
            reportSize(hv, defaultPadding(info))
        }
        val debouncedSizeReport = Runnable { sendSize() }
        hv.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    if (pendingSizeReport && v.width > 0 && v.height > 0) v.post(debouncedSizeReport)
                }

                override fun onViewDetachedFromWindow(v: View) {
                    v.removeCallbacks(debouncedSizeReport)
                }
            },
        )
        hv.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            val nw = r - l
            val nh = b - t
            if (
                nw != or - ol ||
                    nh != ob - ot ||
                    (pendingSizeReport && (nw != reportedW || nh != reportedH || reportedW == 0))
            ) {
                // On initial layout (0 -> size), AppWidgetHostView already inflated its cached RemoteViews for the
                // saved size; posting reportSize avoids a redundant ~5 ms RemoteViews#applyActions during frame 1.
                // Coalescing rapid layout changes (e.g. live resize drags) avoids per-step IPC storms (#223).
                hv.removeCallbacks(debouncedSizeReport)
                pendingSizeReport = true
                if (ol == 0 && or == 0 && ot == 0 && ob == 0) hv.post(debouncedSizeReport)
                else hv.postDelayed(debouncedSizeReport, 48L)
            }
        }
        roundCorners(hv) { a.looks.int("widgetRadius") * hv.resources.displayMetrics.density }
        val label = runCatching { info.loadLabel(a.packageManager) }.getOrNull()
        return WidgetFrame(a)
            .apply {
                if (!label.isNullOrEmpty()) contentDescription = label
                addView(hv)
            }
            .also { widgetFrames[id] = it }
    }

    /**
     * Shows [item]'s widget with [pct] percent of Android's padding, before it is saved: every widget of a stack, which
     * has one look ([stackView]), so the one it shows changes too, not only its first (#303).
     */
    fun previewPadding(item: Item, pct: Int) {
        for (id in item.widgetIds) {
            val hv = widgetFrames[id]?.getChildAt(0) as? AppWidgetHostView ?: continue
            val info = providerInfo(id) ?: continue
            style(id, hv, info, pct / 100f, item.tint)
        }
    }

    /** [hv]'s padding, [pad] times Android's own, and on Android 12+ its colours from [tint] when that changed. */
    @Suppress("DEPRECATION")
    private fun style(id: Int, hv: AppWidgetHostView, info: AppWidgetProviderInfo, pad: Float, tint: String) {
        val d = defaultPadding(info)
        val pL = (d.left * pad).toInt()
        val pT = (d.top * pad).toInt()
        val pR = (d.right * pad).toInt()
        val pB = (d.bottom * pad).toInt()
        (hv as? WidgetHostView)?.let { whv ->
            val r = whv.pad
            if (r != null) r.set(pL, pT, pR, pB) else whv.pad = Rect(pL, pT, pR, pB)
        }
        if (hv.paddingLeft != pL || hv.paddingTop != pT || hv.paddingRight != pR || hv.paddingBottom != pB) {
            hv.setPadding(pL, pT, pR, pB)
            reportSize(hv, d) // the room inside changed, and the layout listener only sees the frame's size
        }
        // Android 17 refuses a launcher's widget colours (see HomeMenus' Color).
        if (Build.VERSION.SDK_INT < 31 || !supportsWidgetColors() || (tints[id] ?: "") == tint) return
        val seed = runCatching { Color.parseColor(tint) }.getOrNull()
        // Android writes the colours as a small overlay file, and only from the main thread.
        val policy = android.os.StrictMode.allowThreadDiskWrites()
        try {
            if (seed != null) hv.setColorResources(seedWidgetColors(seed)) else hv.resetColorResources()
            tints[id] = tint
        } catch (e: RuntimeException) {
            android.util.Log.w("Vulcan", "Widget $id rejected colours", e)
        } finally {
            android.os.StrictMode.setThreadPolicy(policy)
        }
    }

    /** Tells the widget the room it has inside its padding, in dp. [d]: Android's own widget padding. */
    @Suppress("DEPRECATION")
    private fun reportSize(hv: AppWidgetHostView, d: Rect) {
        // updateAppWidgetSize takes Android's own padding off what it is given, so that goes back on first.
        val w = ((hv.width - hv.paddingLeft - hv.paddingRight + d.left + d.right) / a.dp).roundToInt()
        val h = ((hv.height - hv.paddingTop - hv.paddingBottom + d.top + d.bottom) / a.dp).roundToInt()
        if (w <= 0 || h <= 0) return
        // Android 12+: the size list, which widgets with a layout per size choose from (the old call sends none).
        try {
            if (Build.VERSION.SDK_INT >= 31)
                hv.updateAppWidgetSize(android.os.Bundle(), listOf(android.util.SizeF(w.toFloat(), h.toFloat())))
            else hv.updateAppWidgetSize(null, w, h, w, h)
        } catch (e: RuntimeException) {
            android.util.Log.w("Vulcan", "Widget ${hv.appWidgetId} rejected size", e)
        }
    }

    /**
     * Rounds the card a widget draws, not its cell (#109): that card often sits inside the cell, so clipping the cell
     * missed its corners. As Launcher3's rounded-corner enforcement: the widget's own background view is rounded, and a
     * widget that already clips its background is left alone.
     */
    private fun roundCorners(hv: AppWidgetHostView, radiusPx: () -> Float) {
        if (a.looks.int("widgetRadius") <= 0) return
        val box = Rect()
        val was = Rect()
        val rectF = android.graphics.RectF()
        val provider =
            object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) =
                    o.setRoundRect(box, radiusPx().coerceAtLeast(0f))
            }
        val whv = hv as? WidgetHostView
        var locked = false
        fun clearOutline() {
            if (!locked) return
            locked = false
            box.setEmpty()
            if (whv != null) whv.setLockedOutline(null)
            else {
                hv.clipToOutline = false
                hv.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            }
        }
        // On each layout of the widget itself (its views come and go with its updates, and each change lays the host
        // out again), not of the whole window: that walked every widget's views on every layout pass.
        hv.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val radius = radiusPx()
            val bg = if (radius > 0f) widgetBackground(hv) else null
            if (bg == null || bg.width <= 0 || bg.height <= 0 || bg.clipToOutline) {
                clearOutline()
                return@addOnLayoutChangeListener
            }
            was.set(box)
            rectF.set(0f, 0f, bg.width.toFloat(), bg.height.toFloat())
            var v: View = bg
            while (v !== hv) {
                if (!v.matrix.isIdentity) v.matrix.mapRect(rectF)
                val p = v.parent as? View ?: return@addOnLayoutChangeListener
                rectF.offset((v.left - p.scrollX).toFloat(), (v.top - p.scrollY).toFloat())
                v = p
            }
            box.set(
                rectF.left.roundToInt(),
                rectF.top.roundToInt(),
                rectF.right.roundToInt(),
                rectF.bottom.roundToInt(),
            )
            if (box.width() <= 0 || box.height() <= 0) {
                clearOutline()
                return@addOnLayoutChangeListener
            }
            val needsInstall = !locked
            if (needsInstall) {
                locked = true
                if (whv != null) {
                    whv.setLockedOutline(provider)
                    whv.setLockedClip(true)
                } else {
                    hv.outlineProvider = provider
                    hv.clipToOutline = true
                }
            }
            if (needsInstall || box != was) hv.invalidateOutline()
        }
    }

    /**
     * The view that draws a widget's card: the one marked as its background, else the first view down with a
     * background. Only visible children that take up space count: Glance pads its views with hidden stubs and
     * zero-width sizers (#109), and hidden branches with `@android:id/background` must never clip the host to 0×0.
     */
    private fun widgetBackground(hv: ViewGroup): View? {
        val maxDepth = 32
        var marked: View? = null
        var markedCount = 0
        fun walk(v: View, depth: Int) {
            if (depth > maxDepth || markedCount > 1 || v.visibility != View.VISIBLE) return
            if (v.id == android.R.id.background && v.width > 0 && v.height > 0) {
                marked = v
                markedCount++
                return // stop descending so a nested @android:id/background never discards the outer card
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i), depth + 1)
                    if (markedCount > 1) return
                }
            }
        }
        for (i in 0 until hv.childCount) {
            walk(hv.getChildAt(i), 0)
            if (markedCount > 1) break
        }
        if (markedCount == 1) return marked
        if (markedCount > 1) return null

        fun isCard(v: View) = v.background != null || v.clipToOutline || (v is ImageView && v.drawable != null)
        var v: View? = null
        for (i in 0 until hv.childCount) {
            val c = hv.getChildAt(i)
            if (c.visibility == View.VISIBLE && c.width > 0 && c.height > 0) {
                v = c
                break
            }
        }
        var depth = 0
        while (v != null && !isCard(v) && v is ViewGroup && depth < maxDepth) {
            depth++
            val g: ViewGroup = v
            var visCount = 0
            var onlyVis: View? = null
            var bgCount = 0
            var onlyBg: View? = null
            for (i in 0 until g.childCount) {
                val c = g.getChildAt(i)
                if (c.visibility != View.VISIBLE || c.width <= 0 || c.height <= 0) continue
                visCount++
                onlyVis = c
                if (isCard(c)) {
                    bgCount++
                    onlyBg = c
                }
            }
            v =
                when {
                    visCount == 1 -> onlyVis
                    bgCount == 1 -> onlyBg
                    else -> break
                }
        }
        return v?.takeIf(::isCard)
    }

    /**
     * Which widget of each stack shows, mapping each member widget id to the shown widget's id (or a negative slot
     * token `-1 - index` for a restored spot); back to the first after a restart.
     */
    private val stackShown = HashMap<Int, Int>()

    private fun shownToken(item: Item): Int? = item.widgetIds.firstNotNullOfOrNull { stackShown[it] }

    /** The widget a stack shows now (a lone widget's own), or -1 while it shows a spot to add one again. */
    fun shownWidget(item: Item): Int {
        if (!item.isWidget) return -1
        val tok = shownToken(item) ?: return item.widgetId
        if (tok > 0) return if (tok in item.widgetIds) tok else item.widgetId
        val entries = listOf(item) + item.children
        val slotIdx = -1 - tok
        return if (entries.getOrNull(slotIdx)?.isWidgetSlot == true) -1 else item.widgetId
    }

    /**
     * A widget's stack, or a restored stack's spots (see [restoredWidgets]), one shown at a time. A stack has one look:
     * its padding and colour (the stack item's) style every widget in it, whichever shows. Each widget's own entry
     * ([Item.children]) is kept only for when it leaves the stack ([unstack]).
     */
    fun stackView(item: Item): View? {
        val shown =
            (listOf(item) + item.children).withIndex().mapNotNull { (n, e) ->
                val token = if (e.isWidget) e.widgetId else -1 - n
                when {
                    e.isWidgetSlot ->
                        widgetSlotView(e.copy(page = item.page, x = item.x, y = item.y, w = item.w, h = item.h))
                    else -> widgetView(Item(0, 0, 0, widgetId = e.widgetId, pad = item.pad, tint = item.tint))
                }?.let { token to it }
            }
        if (shown.isEmpty()) return null
        // Never overwrite stackShown during render: a temporarily unavailable widget must not reset the active page.
        if (shown.size == 1) return shown[0].second
        val wanted = if (item.isWidget) shownToken(item) else null
        val start = if (wanted != null) shown.indexOfFirst { it.first == wanted }.coerceAtLeast(0) else 0
        return WidgetStack(a, shown.map { it.second }, start, a.looks.color("labelColor")) { flippedIdx ->
            if (item.isWidget) {
                val tok = shown[flippedIdx].first
                for (wid in item.widgetIds) stackShown[wid] = tok
            }
        }
    }

    /** The widget a dragged widget is over, the size it would land at there: dropped there, they stack. */
    fun stackTarget(cell: CellLayout, px: Float, py: Float, payload: Any?): Item? {
        val moving = payload as? Item
        if (!a.drag.dragMoved || moving == null || !moving.isWidget) return null
        val spans =
            if (!isDock(cell.page) && isDock(moving.page)) homeSpans(moving, a.sub, cell.cols, cell.rows)
            else listOf(dropSpan(moving, isDock(cell.page), a.sub, cell.cols, cell.rows))
        val (fx, fy) = cell.cellAt(px, py)
        val ignore = a.views[moving]
        for (i in cell.childCount - 1 downTo 0) {
            val child = cell.getChildAt(i)
            if (child === ignore || child.visibility != View.VISIBLE) continue
            val p = child.layoutParams as? CellLayout.CellParams ?: continue
            if (!overlaps(fx, fy, 1, 1, p.x, p.y, p.w, p.h)) continue
            val target = a.viewItems[child] ?: continue
            if (target != moving && target.isWidget && (target.w to target.h) in spans) return target
        }
        return null
    }

    /** Takes the shown widget out of its stack to the first free spot (this page first), as a widget of its own. */
    fun unstack(item: Item) {
        val id = shownWidget(item).takeIf { it != -1 } ?: return // a spot stays in its stack
        val cols = a.looks.cols * a.sub
        val rows = a.looks.rows * a.sub
        // A dock stack counts whole dock columns: on home it tries its remembered home span, then the fallback.
        val spans =
            if (isDock(item.page)) homeSpans(item, a.sub, cols, rows)
            else listOf(dropSpan(item, toDock = false, a.sub, cols, rows))
        val overlapOk = a.looks.on("widgetOverlap")
        val dead = (item.widgetIds - id).filterNot { a.widgetAlive(it) }
        dead.forEach(::dropWidget)
        val liveRestIds = (item.widgetIds - id).filter { it !in dead }
        val previewRest = item.withWidgets(liveRestIds)
        // Its look from before it was stacked; one that always fronted it has no other than the stack's.
        val own = item.children.firstOrNull { it.widgetId == id } ?: item.own ?: item
        if (previewRest == null) {
            // Every other entry in the stack was dead: keep the live widget cleanly in place instead of leaving a dead
            // blocker behind.
            for (wid in item.widgetIds) stackShown.remove(wid)
            a.editLayout { l ->
                val idx = l.items.indexOf(item)
                if (idx < 0) l
                else {
                    val nextItems =
                        l.items.toMutableList().apply {
                            this[idx] =
                                item.copy(
                                    widgetId = id,
                                    children = emptyList(),
                                    pad = own.pad,
                                    tint = own.tint,
                                    own = null,
                                )
                        }
                    l.copy(items = nextItems)
                }
            }
            return
        }
        val hasVisibleRest = previewRest.widgetIds.any { providerInfo(it) != null } || previewRest.spots.isNotEmpty()
        if (!hasVisibleRest) {
            a.toast(R.string.review_widget_unavailable)
            return
        }
        var targetPage: Int? = null
        var noRoom = false
        a.editLayout { l ->
            val idx = l.items.indexOf(item)
            if (idx < 0) return@editLayout l
            val startPage =
                (if (isDock(item.page)) a.workspace.current else item.page).coerceIn(0, maxOf(0, l.pages - 1))
            var found: Triple<dev.vulcanlauncher.model.PageLayout, Item, Pair<Int, Int>>? = null
            for ((w, h) in spans) {
                val room = l.roomFor(w, h, cols, rows, startPage)
                if (room != null) {
                    found = Triple(room.first, room.second, w to h)
                    break
                }
            }
            if (found == null && overlapOk) {
                val fitSpan = spans.firstOrNull { (w, h) -> w <= cols && h <= rows }
                if (fitSpan != null) {
                    val (w, h) = fitSpan
                    val sx = if (isDock(item.page)) 0 else item.x.coerceIn(0, cols - w)
                    val sy = if (isDock(item.page)) 0 else item.y.coerceIn(0, rows - h)
                    found = Triple(l, Item(startPage, sx, sy, w, h), fitSpan)
                }
            }
            if (found == null) {
                noRoom = true
                return@editLayout l
            }
            val (roomy, spot, span) = found
            val rest = item.withWidgets(liveRestIds) ?: return@editLayout l
            targetPage = spot.page
            val nextItems =
                l.items.toMutableList().apply {
                    this[idx] = rest
                    add(
                        Item(
                            spot.page,
                            spot.x,
                            spot.y,
                            span.first,
                            span.second,
                            widgetId = id,
                            pad = own.pad,
                            tint = own.tint,
                        ),
                    )
                }
            l.copy(items = nextItems, pages = maxOf(l.pages, roomy.pages))
        }
        if (noRoom) {
            a.toast(R.string.no_room)
            return
        }
        targetPage?.let { p ->
            for (wid in item.widgetIds) {
                if (wid == id || stackShown[wid] == id) stackShown.remove(wid)
            }
            a.workspace.snapTo(p)
        }
    }

    /** Widget ID currently replacing the built-in home search bar, or -1 when using Vulcan's pill (#185). */
    val searchBarWidgetId: Int
        get() = a.store.data.getInt(SEARCH_WIDGET_ID, -1)

    /** Replaces the built-in home search bar with [id] (or restores Vulcan's pill for <= 0) and rebuilds home. */
    fun setSearchBarWidget(id: Int) {
        val old = searchBarWidgetId
        a.store.edit { data.apply { if (id > 0) putInt(SEARCH_WIDGET_ID, id) else remove(SEARCH_WIDGET_ID) } }
        if (old > 0 && old != id) dropWidget(old)
        a.rebuild()
    }

    /**
     * Inflates or reuses the replacement search bar widget inside a zero-padding [WidgetFrame] so it sits flush in the
     * persistent search bar slot without wasted vertical grid margin (#185). Returns null if unset or uninstalled.
     */
    fun searchBarWidgetView(): View? {
        val id = searchBarWidgetId
        if (id <= 0) return null
        val info = providerInfo(id) ?: return null
        return hostFrame(id, info, 0f)?.apply {
            onHold { a.searchBarMenu() }
        }
    }

    /** Every widget ID referenced anywhere in Vulcan, used by both view caching and orphan cleanup. */
    fun heldWidgetIds(): Set<Int> =
        LinkedHashSet<Int>().apply {
            a.items.forEach { addAll(it.widgetIds) }
            a.store.load(a.sub).items.forEach { addAll(it.widgetIds) }
            a.nowCards().forEach { addAll(it.widgetIds) }
            addAll(undoWidgetIds)
            addAll(PinActivity.binding)
            setup?.id?.let(::add)
            a.handOffs.current
                ?.takeIf { it.code == REQ_BIND || it.code == REQ_CONFIG }
                ?.let { h ->
                    runCatching { JSONObject(h.payload).getInt("id") }.getOrNull()?.let(::add)
                }
            searchBarWidgetId.takeIf { it > 0 }?.let(::add)
        }

    private fun isProfileAllowed(user: android.os.UserHandle): Boolean {
        val kind = a.repo.spaces.kind(user)
        return kind != Profile.PRIVATE && kind != Profile.UNKNOWN
    }

    /**
     * Every profile's widget providers: installedProviders lists only this user's, which leaves work-profile widgets
     * out.
     */
    private fun providers(): List<AppWidgetProviderInfo> = runCatching {
        a.launcherApps.profiles
    }
        .getOrDefault(emptyList())
        .flatMap { u -> runCatching { a.awm.getInstalledProvidersForProfile(u) }.getOrDefault(emptyList()) }

    /**
     * Providers offered in the picker and app menus: skips Private Space profiles and widgets flagged
     * [AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER].
     */
    private fun listableProviders(): List<AppWidgetProviderInfo> =
        providers().filter {
            isProfileAllowed(it.profile) &&
                a.repo.spaces.stateNow(it.profile) == SpaceState.ON &&
                (Build.VERSION.SDK_INT < 28 ||
                    it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0)
        }

    /** Personal-profile legacy `ACTION_CREATE_SHORTCUT` activities, excluding Vulcan's own [ActionShortcutActivity]. */
    private fun legacyShortcutActivities(): List<ActivityInfo> = runCatching {
        a.packageManager.queryIntentActivities(Intent(Intent.ACTION_CREATE_SHORTCUT), 0)
    }
        .getOrDefault(emptyList())
        .map { it.activityInfo }
        .filter { it.packageName != a.packageName }

    /** Apps that have widgets or legacy shortcuts, as "package serial", keyed by [AppRepo.version]. */
    private var withWidgetsVersion: Long = -1L
    private var withWidgets: Set<String> = emptySet()

    /** Whether [app] has widgets or legacy shortcuts. Asking Android lists every provider, too slow for each hold. */
    fun hasWidgets(app: App): Boolean {
        val v = a.repo.version
        if (withWidgetsVersion != v) {
            val meSerial = a.repo.serial(android.os.Process.myUserHandle())
            withWidgets =
                LinkedHashSet<String>().apply {
                    for (p in listableProviders()) {
                        add("${p.provider.packageName} ${a.um.getSerialNumberForUser(p.profile)}")
                    }
                    for (ai in legacyShortcutActivities()) {
                        add("${ai.packageName} $meSerial")
                    }
                }
            withWidgetsVersion = v
        }
        return "${app.pkg} ${app.serial}" in withWidgets
    }

    private val widgetPickerWorker =
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "vulcan-widget-picker").apply { isDaemon = true }
        }

    private fun dismissDrawerForWidgetFlow() {
        a.drawerOrNull?.let { d ->
            if (d.visible) d.hide(animate = false)
            d.closeOnStop = true
        }
    }

    /** [pkg] and [user]: only that app's widgets. [target]: where the picked widget lands. */
    fun pickWidget(
        pkg: String? = null,
        toNow: Boolean = false,
        user: android.os.UserHandle? = null,
        target: WidgetTarget = if (toNow) WidgetTarget.NOW else WidgetTarget.HOME,
    ) {
        // Here, not in each menu: a gesture or an action shortcut can ask for it too. A Now card isn't the home layout.
        if (a.locked && target != WidgetTarget.NOW) {
            a.layoutLock.ask { pickWidget(pkg, toNow, user, target) }
            return
        }
        dismissDrawerForWidgetFlow()
        if (widgetPickerWorker.isShutdown) return
        val appSnapshot = a.repo.apps
        val me = android.os.Process.myUserHandle()
        runCatching {
            widgetPickerWorker.execute {
                runCatching {
                    val order = labelOrder()
                    fun ownerOf(key: Pair<String, android.os.UserHandle>) =
                        appSnapshot.values.firstOrNull { it.pkg == key.first && it.info.user == key.second }
                    val appInfoByKey =
                        HashMap<Pair<String, android.os.UserHandle>, android.content.pm.ApplicationInfo?>()
                    fun appInfoOf(key: Pair<String, android.os.UserHandle>): android.content.pm.ApplicationInfo? {
                        if (key in appInfoByKey) return appInfoByKey[key]
                        val info =
                            runCatching { a.launcherApps.getApplicationInfo(key.first, 0, key.second) }.getOrNull()
                                ?: if (key.second == me)
                                    runCatching { a.packageManager.getApplicationInfo(key.first, 0) }.getOrNull()
                                else null
                        appInfoByKey[key] = info
                        return info
                    }
                    // Apps' own "add a shortcut" screens (Contacts' Direct dial) sit with their widgets; home only, as
                    // a Now card holds widgets. PackageManager sees the personal profile only.
                    val legacy =
                        if (target != WidgetTarget.HOME || user != null && user != me) emptyList()
                        else legacyShortcutActivities()
                    // One row per app and profile: a work app's widgets are a row of their own, with the work badge on
                    // its icon. Each entry is a widget's AppWidgetProviderInfo or a shortcut screen's ActivityInfo.
                    val groups =
                        (listableProviders().map { Triple(it.provider.packageName, it.profile, it as Any) } +
                                legacy.map { Triple(it.packageName, me, it as Any) })
                            .filter { (p, u, _) -> (pkg == null || p == pkg) && (user == null || u == user) }
                            .groupBy { (p, u, _) -> p to u }
                            .map { (key, list) ->
                                val p = key.first
                                val baseLabel =
                                    ownerOf(key)?.let(a.repo::label)
                                        ?: appInfoOf(key)?.let { ai ->
                                            runCatching { a.packageManager.getApplicationLabel(ai).toString() }
                                                .getOrNull()
                                        }
                                        ?: p
                                val title =
                                    if (key.second != me) a.getString(R.string.work_app, baseLabel) else baseLabel
                                Triple(
                                    key,
                                    title,
                                    list
                                        .map { (_, _, e) ->
                                            e to
                                                when (e) {
                                                    is AppWidgetProviderInfo ->
                                                        runCatching { e.loadLabel(a.packageManager) }.getOrNull()
                                                            ?: e.provider.className.substringAfterLast('.')
                                                    else ->
                                                        (e as ActivityInfo).let { ai ->
                                                            runCatching { ai.loadLabel(a.packageManager).toString() }
                                                                .getOrDefault(ai.name.substringAfterLast('.'))
                                                        }
                                                }
                                        }
                                        .sortedWith(
                                            compareBy<Pair<Any, String>> { it.first is ActivityInfo }
                                                .thenBy(order) { it.second },
                                        ),
                                )
                            }
                            .sortedWith(compareBy(order) { it.second })
                    val iconsByGroup = groups.associateWith { (key, _, entries) ->
                        val base =
                            ownerOf(key)?.let { runCatching { a.repo.icon(it) }.getOrNull() }
                                ?: appInfoOf(key)?.let { ai ->
                                    runCatching { a.packageManager.getApplicationIcon(ai) }.getOrNull()
                                }
                                ?: entries.firstNotNullOfOrNull { (e, _) ->
                                    (e as? AppWidgetProviderInfo)?.let { w ->
                                        runCatching { w.loadIcon(a, 0) }.getOrNull()
                                    }
                                }
                        base?.let {
                            runCatching {
                                    dev.vulcanlauncher.icons.withProfileBadge(
                                        a,
                                        it,
                                        a.repo.badgeKey(key.first, a.repo.serial(key.second)),
                                    )
                                }
                                .getOrDefault(it)
                        }
                    }
                    a.runOnUiThread {
                        if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                        val currentPage =
                            runCatching { a.pages.getOrElse(a.workspace.current) { a.pages.first() } }.getOrNull()
                                ?: return@runOnUiThread
                        showWidgetPicker(groups, iconsByGroup, currentPage, target)
                    }
                }
                    .onFailure { android.util.Log.w("Vulcan", "widget picker failed", it) }
            }
        }
            .onFailure { android.util.Log.w("Vulcan", "widget picker worker rejected task", it) }
    }

    private fun showWidgetPicker(
        groups: List<Triple<Pair<String, android.os.UserHandle>, String, List<Pair<Any, String>>>>,
        iconsByGroup:
            Map<
                Triple<Pair<String, android.os.UserHandle>, String, List<Pair<Any, String>>>,
                android.graphics.drawable.Drawable?,
            >,
        page: CellLayout,
        target: WidgetTarget,
    ) {
        fun counted(entries: List<Pair<Any, String>>): String {
            val w = entries.count { it.first is AppWidgetProviderInfo }
            val s = entries.size - w
            return listOfNotNull(
                    a.resources.getQuantityString(R.plurals.widget_count, w, w).takeIf { w > 0 },
                    a.resources.getQuantityString(R.plurals.shortcut_count, s, s).takeIf { s > 0 },
                )
                .joinToString(" · ")
        }
        val flat = groups.size <= 1
        val previewH = (120 * a.dp).toInt()
        val previewCache = HashMap<Pair<ComponentName, android.os.UserHandle>, android.graphics.drawable.Drawable?>()
        val pendingTasks = HashMap<Pair<ComponentName, android.os.UserHandle>, java.util.concurrent.Future<*>>()
        val queryGen = java.util.concurrent.atomic.AtomicInteger(0)
        var d: android.app.AlertDialog? = null
        fun cancelPendingPreviews() {
            queryGen.incrementAndGet()
            pendingTasks.values.forEach { it.cancel(false) }
            pendingTasks.clear()
        }
        // ponytail: a widget with only a previewLayout (Android 12+, no preview image) shows its app icon; inflating
        // the layout through an AppWidgetHostView would show the real thing.
        fun widgetRow(info: AppWidgetProviderInfo, label: String, appTitle: String) =
            LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                val pad = (16 * a.dp).toInt()
                setPadding(pad * 3 / 2, pad / 2, pad * 3 / 2, pad / 2)
                background = a.pressable(null)
                val key = info.provider to info.profile
                val rowGen = queryGen.get()
                val preview =
                    ImageView(context).apply {
                        adjustViewBounds = true
                        scaleType = ImageView.ScaleType.FIT_START
                        maxHeight = previewH
                        minimumHeight = (48 * a.dp).toInt()
                        tag = key
                        if (key in previewCache) setImageDrawable(previewCache[key])
                        else if (key !in pendingTasks && !widgetPickerWorker.isShutdown) {
                            val ivRef = java.lang.ref.WeakReference(this)
                            val future = runCatching {
                                widgetPickerWorker.submit {
                                    if (queryGen.get() != rowGen || Thread.currentThread().isInterrupted) return@submit
                                    val img = runCatching {
                                        info.loadPreviewImage(a, 0) ?: info.loadIcon(a, 0)
                                    }
                                        .getOrNull()
                                    a.runOnUiThread {
                                        if (queryGen.get() == rowGen) pendingTasks.remove(key)
                                        if (d?.isShowing != true) return@runOnUiThread
                                        previewCache[key] = img
                                        val iv = ivRef.get()
                                        if (iv != null && iv.tag == key) iv.setImageDrawable(img)
                                    }
                                }
                            }
                                .getOrNull()
                            if (future != null) pendingTasks[key] = future
                        }
                    }
                addView(preview, LinearLayout.LayoutParams(-2, -2))
                val (w, h) =
                    widgetSpan(
                        info.targetCells(),
                        info.minWidth,
                        info.minHeight,
                        page.cellW.toFloat(),
                        page.cellH.toFloat(),
                        page.cols,
                        page.rows,
                        a.sub,
                    )
                val size = "${cellCount(w, a.sub)}×${cellCount(h, a.sub)}"
                addView(
                    TextView(context).apply {
                        setTextColor(a.m3.onSurface)
                        textSize = 14f
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(0, pad / 4, 0, 0)
                        text = "$label ($size)"
                    },
                )
                contentDescription = if (flat) "$label ($size)" else "$appTitle, $label ($size)"
                // Once: a second tap before the sheet closes would allocate a second widget and open a second bind
                // screen.
                setOnClickListener {
                    if (d?.isShowing == true) {
                        d?.dismiss()
                        addWidget(info, target)
                    }
                }
            }
        // A shortcut screen: its own icon and name; a tap runs it, and its result lands as an added widget would.
        fun row(entry: Pair<Any, String>, appTitle: String): View =
            when (val e = entry.first) {
                is AppWidgetProviderInfo -> widgetRow(e, entry.second, appTitle)
                else -> {
                    val ai = e as ActivityInfo
                    val icon = runCatching { ai.loadIcon(a.packageManager) }.getOrNull()
                    a.listItem(icon, entry.second, appIcon = true) {
                        if (d?.isShowing == true) {
                            d?.dismiss()
                            createShortcut(ai)
                        }
                    }
                }
            }
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        // Clamp height to the live visible viewport (accounting for IME, system bars and rotation) instead of fixing a
        // one-time portrait pixel height.
        val scroll =
            object : android.widget.ScrollView(a) {
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                        val ins = systemInsets()
                        val screenH = resources.displayMetrics.heightPixels
                        val topInset = maxOf(ins.top, rootView?.paddingTop ?: 0)
                        val bottomInset = maxOf(ins.bottom, rootView?.paddingBottom ?: 0)
                        val chrome = (176 * a.dp).toInt()
                        val avail = (screenH - topInset - bottomInset - chrome).coerceAtLeast((96 * a.dp).toInt())
                        val maxH = minOf((screenH * 0.62f).toInt(), avail)
                        val specMode = MeasureSpec.getMode(heightMeasureSpec)
                        val specSize = MeasureSpec.getSize(heightMeasureSpec)
                        val targetH =
                            if (specMode != MeasureSpec.UNSPECIFIED && specSize > 0) minOf(maxH, specSize) else maxH
                        val mode = if (flat) MeasureSpec.AT_MOST else MeasureSpec.EXACTLY
                        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(targetH, mode))
                    }
                }
                .apply { addView(list) }
        var close = {}
        fun fill(query: String) {
            close()
            cancelPendingPreviews()
            list.removeAllViews()
            scroll.scrollTo(0, 0)
            val searching = query.isNotBlank()
            val matched = filterWidgets(groups, query, { it.second }, { it.third }, { it.second })
            if (matched.isEmpty()) {
                val pad = (24 * a.dp).toInt()
                list.addView(
                    a.text(a.getString(R.string.widgets_no_match), 14f, a.m3.onSurfaceVariant).apply {
                        gravity = Gravity.CENTER
                        setPadding(pad, pad, pad, pad)
                    },
                )
                return
            }
            for ((group, widgets) in matched) {
                val (_, app, _) = group
                if (flat) {
                    widgets.forEach { list.addView(row(it, app)) }
                    continue
                }
                val icon = iconsByGroup[group]
                if (searching) {
                    list.addView(
                        a.listItem(icon, app, counted(widgets), appIcon = true, onClick = null),
                    )
                    widgets.forEach { list.addView(row(it, app)) }
                    continue
                }
                val rows by lazy { widgets.map { row(it, app) } }
                val chevron =
                    ImageView(a).apply {
                        setImageDrawable(a.symbol("right"))
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        if (a.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) scaleX = -1f
                    }
                lateinit var header: View
                var open = false
                header =
                    a.listItem(icon, app, counted(widgets), chevron, appIcon = true) {
                        val opening = !open
                        close()
                        if (!opening) return@listItem
                        open = true
                        chevron.animate().rotation(90f * chevron.scaleX).setDuration(150).start()
                        val at = list.indexOfChild(header) + 1
                        rows.forEachIndexed { i, r -> list.addView(r, at + i) }
                        close = {
                            rows.forEach(list::removeView)
                            chevron.animate().rotation(0f).setDuration(150).start()
                            open = false
                            close = {}
                        }
                        header.post { scroll.smoothScrollTo(0, header.top) }
                    }
                header.accessibilityDelegate =
                    object : View.AccessibilityDelegate() {
                        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                            super.onInitializeAccessibilityNodeInfo(host, info)
                            info.addAction(
                                if (open) AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE
                                else AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND,
                            )
                        }

                        override fun performAccessibilityAction(
                            host: View,
                            action: Int,
                            args: android.os.Bundle?,
                        ): Boolean =
                            when {
                                action == AccessibilityNodeInfo.ACTION_EXPAND && !open -> {
                                    host.performClick()
                                    true
                                }
                                action == AccessibilityNodeInfo.ACTION_COLLAPSE && open -> {
                                    host.performClick()
                                    true
                                }
                                else -> super.performAccessibilityAction(host, action, args)
                            }
                    }
                list.addView(header)
            }
        }
        fill("")
        val content: View =
            if (flat) scroll
            else {
                val search =
                    a.searchField(a.getString(R.string.search_widgets)).apply {
                        addTextChangedListener(
                            object : android.text.TextWatcher {
                                override fun afterTextChanged(e: android.text.Editable?) = fill(e.toString().trim())

                                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}

                                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                            },
                        )
                    }
                LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        search,
                        LinearLayout.LayoutParams(-1, -2).apply {
                            setMargins((24 * a.dp).toInt(), (4 * a.dp).toInt(), (24 * a.dp).toInt(), (8 * a.dp).toInt())
                        },
                    )
                    addView(scroll, LinearLayout.LayoutParams(-1, -2))
                }
            }
        d =
            a.sheet()
                .setTitle(R.string.widgets)
                .setView(content)
                .setOnDismissListener {
                    cancelPendingPreviews()
                    previewCache.clear()
                }
                .create()
                .also { it.show() }
    }

    /** Runs an app's own "add a shortcut" screen; the shortcut it answers with comes back as REQ_SHORTCUT. */
    fun createShortcut(info: ActivityInfo) {
        if (!a.launcherApps.hasShortcutHostPermission()) return a.toast(R.string.shortcut_requires_home)
        dismissDrawerForWidgetFlow()
        val intent = Intent(Intent.ACTION_CREATE_SHORTCUT).setComponent(ComponentName(info.packageName, info.name))
        if (!a.handOffs.launch(a, REQ_SHORTCUT, intent)) a.toast(R.string.shortcut_unavailable)
    }

    /** The provider an imported widget's spot asks for, if its app is installed and its profile is allowed on home. */
    fun slotProvider(slot: Item): AppWidgetProviderInfo? {
        // Not repo.userOf: a removed work profile's spot must not add the personal app's widget.
        val user = a.um.getUserForSerialNumber(slot.user) ?: return null
        if (!isProfileAllowed(user)) return null
        val list =
            profileProviders[slot.user]
                ?: runCatching { a.awm.getInstalledProvidersForProfile(user) }
                    .getOrNull()
                    ?.also { profileProviders[slot.user] = it }
                ?: return null
        val c = ComponentName(slot.pkg, slot.cls)
        return list.firstOrNull { it.provider == c }
    }

    /** An imported widget's spot: dashed outline, the widget's app icon and name, and a tap to add it. */
    fun widgetSlotView(item: Item): View {
        val info = slotProvider(item)
        val name = info?.loadLabel(a.packageManager) ?: item.cls.substringAfterLast('.')
        val radius = maxOf(16f, a.looks.int("widgetRadius").toFloat()) * a.dp
        return LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val p = (8 * a.dp).toInt()
            setPadding(p, p, p, p)
            background =
                a.pressable(
                    GradientDrawable().apply {
                        cornerRadius = radius
                        setColor(0x40000000)
                        setStroke((1.5f * a.dp).toInt(), 0x99FFFFFF.toInt(), 6 * a.dp, 4 * a.dp)
                    },
                    radius,
                    Color.WHITE,
                )
            info?.loadIcon(a, resources.displayMetrics.densityDpi)?.let { d ->
                addView(
                    ImageView(context).apply { setImageDrawable(d) },
                    LinearLayout.LayoutParams((36 * a.dp).toInt(), (36 * a.dp).toInt()),
                )
            }
            addView(
                a.text(name, 13f, Color.WHITE).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setShadowLayer(4 * a.dp, 0f, a.dp, 0x66000000)
                    setPadding(0, (6 * a.dp).toInt(), 0, 0)
                },
            )
            addView(
                a.legend(
                        a.getString(if (info == null) R.string.widget_slot_missing else R.string.widget_slot_add),
                        10f,
                        0xCCFFFFFF.toInt(),
                    )
                    .apply {
                        maxLines = 1
                        gravity = Gravity.CENTER
                        setShadowLayer(4 * a.dp, 0f, a.dp, 0x66000000)
                    },
            )
            contentDescription =
                if (info == null) "$name, ${a.getString(R.string.widget_slot_missing)}"
                else a.getString(R.string.widget_slot_describe, name)
            setOnClickListener { restoreWidget(item) }
        }
    }

    /** Puts a new widget from the same provider into an imported widget's spot. */
    private fun restoreWidget(slot: Item) {
        if (a.locked && !a.store.data.getBoolean(RESTORING_WIDGETS, false)) {
            a.layoutLock.ask { restoreWidget(slot) }
            return
        }
        val info =
            slotProvider(slot)
                ?: run {
                    a.toast(R.string.widget_slot_missing_toast)
                    return
                }
        addWidget(info, WidgetTarget.HOME, slot)
    }

    /**
     * After an import: fills the widget spots one by one. Once the user allows Vulcan to add widgets ("Always allow"),
     * each binds without asking; widgets with a setup screen show it. Stops at the first "no" or cancel. Iterative so
     * large imports never recurse across synchronous placements.
     */
    fun restoreNextWidget() {
        if (restoringLoop) return
        restoringLoop = true
        try {
            while (a.store.data.getBoolean(RESTORING_WIDGETS, false)) {
                if (a.handOffs.current != null || setup != null) return
                val skipped = a.store.strings(SKIPPED_WIDGETS)
                val next = nextRestorableSlot(skipped)
                if (next == null) {
                    a.store.edit { data.remove(RESTORING_WIDGETS) }
                    a.refreshWelcome()
                    return
                }
                val info = slotProvider(next)
                if (info == null) {
                    markSlotSkipped(next, skipped)
                    continue
                }
                // True means parked on an async bind/config hand-off or deferred first layout.
                if (addWidget(info, WidgetTarget.HOME, next)) return
            }
        } finally {
            restoringLoop = false
        }
    }

    /**
     * Whether Android already lets Vulcan add widgets without asking ("Always allow" was ticked once): checks the
     * permission first, then falls back to a transient bind probe on the first restorable spot.
     */
    fun mayBindWidgets(slots: List<Item>): Boolean {
        val info = slots.flatMap { it.spots }.firstNotNullOfOrNull(::slotProvider) ?: return false
        if (
            a.packageManager.checkPermission(android.Manifest.permission.BIND_APPWIDGET, a.packageName) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return true
        }
        // ponytail: Android exposes no public non-binding hasBindAppWidgetPermission API, so probing with a transient
        // host ID is the only way to detect an existing "Always allow" grant.
        val id = runCatching { a.host.allocateAppWidgetId() }.getOrNull()?.takeIf { it > 0 } ?: return false
        return try {
            runCatching { a.awm.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null) }.getOrDefault(false)
        } finally {
            dropWidget(id)
        }
    }

    private fun slotBaseKey(slot: Item) = "${slot.page} ${slot.x} ${slot.y} ${slot.pkg}/${slot.cls} ${slot.user}"

    /** Disambiguates duplicate same-provider spots in one stack using occurrence count in [SKIPPED_WIDGETS]. */
    private fun nextRestorableSlot(skipped: Set<String>): Item? {
        val seen = HashMap<String, Int>()
        for (item in a.items) {
            for (spot in item.spots) {
                val base = slotBaseKey(spot)
                val occ = seen[base] ?: 0
                seen[base] = occ + 1
                if (base in skipped || "$base#$occ" in skipped) continue
                if (slotProvider(spot) != null) return spot
            }
        }
        return null
    }

    private fun markSlotSkipped(slot: Item, existing: Set<String> = a.store.strings(SKIPPED_WIDGETS)) {
        val base = slotBaseKey(slot)
        var occ = 0
        while ("$base#$occ" in existing) occ++
        a.store.putStrings(SKIPPED_WIDGETS, existing + "$base#$occ")
    }

    /** Backed out of a widget's setup screen: drop that widget, keep its spot ("Tap to add"), and go on to the next. */
    private fun skipWidget(s: WidgetSetup) {
        dropWidget(s.id)
        s.slot?.let(::markSlotSkipped)
        if (!restoringLoop) restoreNextWidget()
    }

    private fun initialBindOptions(
        info: AppWidgetProviderInfo,
        target: WidgetTarget,
        slot: Item?,
    ): android.os.Bundle {
        val page = a.pages.getOrElse(a.workspace.current) { a.pages.first() }
        val dockPage =
            if (slot != null && isDock(slot.page))
                runCatching { a.dockPages.getOrNull(dockIndex(slot.page)) ?: a.dockPages.firstOrNull() }.getOrNull()
            else null
        val dm = a.resources.displayMetrics
        val d = defaultPadding(info)
        val padPct =
            if (target == WidgetTarget.SEARCH_BAR) 0 else slot?.pad?.takeIf { it >= 0 } ?: a.looks.int("widgetPadding")
        val padScale = padPct / 100f
        val padPxW = (d.left * padScale).toInt() + (d.right * padScale).toInt()
        val padPxH = (d.top * padScale).toInt() + (d.bottom * padScale).toInt()
        val (wDp, hDp) =
            initialWidgetSizeDp(
                target,
                slot,
                info.targetCells(),
                info.minWidth,
                info.minHeight,
                page.cellW,
                page.cellH,
                page.cols,
                page.rows,
                a.sub,
                dm.widthPixels,
                dm.heightPixels,
                a.dp,
                padPxW = padPxW,
                padPxH = padPxH,
                dockCellW = dockPage?.cellW ?: 0,
                dockCellH = dockPage?.cellH ?: 0,
                dockCols = dockPage?.cols ?: a.looks.dockCols,
            )
        return android.os.Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, wDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, wDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, hDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, hDp)
        }
    }

    /** Returns true when waiting on an async bind/config hand-off or deferred layout, false when done synchronously. */
    private fun addWidget(info: AppWidgetProviderInfo, target: WidgetTarget, slot: Item? = null): Boolean {
        replaceSetup(null)
        if (slot == null) dismissDrawerForWidgetFlow()
        val id = runCatching {
            a.host.allocateAppWidgetId()
        }
            .onFailure { android.util.Log.w("Vulcan", "can't allocate widget ID", it) }
            .getOrNull()
            ?.takeIf { it > 0 }
        if (id == null) {
            if (slot != null) {
                a.store.edit { data.remove(RESTORING_WIDGETS) }
                a.refreshWelcome()
            } else {
                a.toast(R.string.review_widget_unavailable)
            }
            return false
        }
        val s = WidgetSetup(id, info, target, slot, a.workspace.current)
        val opts = initialBindOptions(info, target, slot)
        val bound = runCatching {
            a.awm.bindAppWidgetIdIfAllowed(s.id, info.profile, info.provider, opts)
        }
            .onFailure { android.util.Log.w("Vulcan", "can't bind widget ${info.provider}", it) }
            .getOrNull()
        if (bound == null) {
            if (s.slot != null) skipWidget(s)
            else {
                cancelWidget(s)
                a.toast(R.string.review_widget_unavailable)
            }
            return false
        }
        if (bound) return configureWidget(s)
        val launched =
            a.handOffs.launch(
                a,
                REQ_BIND,
                Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, s.id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, opts),
                encode(s),
            )
        if (!launched && s.slot == null) a.toast(R.string.review_widget_unavailable)
        return launched
    }

    private fun configureWidget(s: WidgetSetup): Boolean {
        // As Launcher3, a setup screen the widget marks optional is skipped when it can be opened later (Settings in
        // the widget's menu).
        val optional =
            Build.VERSION.SDK_INT >= 31 &&
                s.info.widgetFeatures.let { f ->
                    f and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0 &&
                        f and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
                }
        return if (s.info.configure == null || optional) {
            placeWidget(s)
            setup === s
        } else {
            a.handOffs.launchWidgetSetup(a, a.host, s.id, REQ_CONFIG, encode(s), s.info.configure, s.info.profile)
        }
    }

    /**
     * How a widget's bind or setup hand-off ([h]) ended. A setup screen that's missing or closed to us is skipped: the
     * widget is placed without it. One given up (no answer came) frees its ID; an imported spot then waits for a tap.
     */
    fun setupEnded(h: HandOff, end: HandOffEnd) {
        val s = decode(h.payload)
        if (s == null) {
            val raw = runCatching { JSONObject(h.payload) }.getOrNull()
            raw?.optInt("id", -1)?.takeIf { it > 0 && !widgetPlaced(it) }?.let(::dropWidget)
            val failedSlot =
                raw?.optString("slot")
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { runCatching { itemsFromJson(it).firstOrNull() }.getOrNull() }
            if (failedSlot != null) {
                markSlotSkipped(failedSlot)
                if (!restoringLoop) restoreNextWidget()
            } else if (a.store.data.getBoolean(RESTORING_WIDGETS, false) && !restoringLoop) {
                restoreNextWidget()
            }
            return
        }
        when {
            end == HandOffEnd.EXPIRED -> if (!widgetPlaced(s.id)) cancelWidget(s)
            h.code == REQ_BIND -> if (end == HandOffEnd.DELIVERED) configureWidget(s) else cancelWidget(s)
            end == HandOffEnd.CANCELLED -> if (s.slot != null) skipWidget(s) else cancelWidget(s)
            else -> placeWidget(s)
        }
    }

    /** Whether widget [id] is already on home, the Now page or the search bar, so its ID must not be freed. */
    private fun widgetPlaced(id: Int) =
        a.items.any { id in it.widgetIds } || a.nowCards().any { id in it.widgetIds } || searchBarWidgetId == id

    /** [s] as a hand-off's payload: it must outlive the process while Android's screen is open. */
    private fun encode(s: WidgetSetup) =
        JSONObject()
            .put("id", s.id)
            .put("provider", s.info.provider.flattenToString())
            .put("user", a.um.getSerialNumberForUser(s.info.profile))
            .put("target", s.target.key)
            .put("slot", s.slot?.let { itemsToJson(listOf(it)) } ?: "")
            .put("page", s.page)
            .toString()

    /** A hand-off's payload as the widget it was for; null when its provider or profile has gone meanwhile. */
    private fun decode(payload: String): WidgetSetup? = runCatching {
        val o = JSONObject(payload)
        val c = ComponentName.unflattenFromString(o.getString("provider"))!!
        // Do not fall back to all profiles: a removed work profile must not substitute the personal app's widget
        // (same rule as slotProvider), and Private Space / UNKNOWN profiles stay excluded from home.
        val profile = a.um.getUserForSerialNumber(o.getLong("user")) ?: return@runCatching null
        if (!isProfileAllowed(profile)) return@runCatching null
        val candidates = runCatching { a.awm.getInstalledProvidersForProfile(profile) }.getOrDefault(emptyList())
        WidgetSetup(
            o.getInt("id"),
            candidates.first { it.provider == c },
            WidgetTarget.of(o.getString("target")),
            o.getString("slot").takeIf { it.isNotEmpty() }?.let { itemsFromJson(it).firstOrNull() },
            o.optInt("page", a.workspace.current),
        )
    }
        .getOrNull()

    private fun placeWidget(s: WidgetSetup) {
        val (id, info) = s.id to s.info
        if (setup != null && setup !== s) replaceSetup(null)
        if (
            a.locked &&
                s.target != WidgetTarget.NOW &&
                !(s.slot != null && a.store.data.getBoolean(RESTORING_WIDGETS, false))
        ) {
            clearPendingLayoutListener()
            if (setup === s) setup = null
            dropWidget(id)
            a.toast(R.string.layout_locked)
            return
        }
        when (s.target) {
            WidgetTarget.NOW -> {
                clearPendingLayoutListener()
                setup = null
                a.saveNowCards(a.nowCards() + Item(0, 0, 0, widgetId = id))
                if (a.overlay?.kind == OverlayKind.NOW) a.reopenNow()
                return
            }
            WidgetTarget.SEARCH_BAR -> {
                clearPendingLayoutListener()
                setup = null
                setSearchBarWidget(id)
                return
            }
            WidgetTarget.HOME -> {}
        }
        s.slot?.let { slot ->
            clearPendingLayoutListener()
            setup = null
            var filled = false
            a.editItems { list ->
                var i = list.indexOfFirst {
                    it.page == slot.page && it.x == slot.x && it.y == slot.y && it.fillSlot(slot, id) != null
                }
                if (i < 0) {
                    // Page reorder/removal while away: match if a single spot on home still fits this slot.
                    val matches = list.indices.filter { list[it].fillSlot(slot, id) != null }
                    if (matches.size == 1) i = matches[0]
                }
                if (i >= 0) {
                    list[i] = list[i].fillSlot(slot, id)!!
                    filled = true
                }
            }
            if (!filled) {
                dropWidget(id)
                markSlotSkipped(slot)
            }
            if (!restoringLoop) restoreNextWidget()
            return
        }
        val page = a.pages.getOrElse(a.workspace.current) { a.pages.first() }
        // After a restart the result arrives before the first layout; with no cell size yet the widget would fill the
        // page.
        if (page.width == 0) {
            replaceSetup(s)
            // On the window, not the page: a rebuild before the first layout replaces the page, and its listener with
            // it.
            val window = a.window.decorView
            val listener =
                object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                    override fun onGlobalLayout() {
                        clearPendingLayoutListener()
                        // After this layout pass: views added during it (the widget, and render()'s dock) were never
                        // laid out.
                        window.post {
                            if (a.isDestroyed) {
                                if (setup === s) replaceSetup(null)
                            } else if (setup === s) {
                                placeWidget(s)
                            }
                        }
                    }
                }
            pendingLayoutView = window
            pendingLayoutListener = listener
            window.viewTreeObserver.addOnGlobalLayoutListener(listener)
            return
        }
        clearPendingLayoutListener()
        setup = null
        val (w, h) =
            widgetSpan(
                info.targetCells(),
                info.minWidth,
                info.minHeight,
                page.cellW.toFloat(),
                page.cellH.toFloat(),
                page.cols,
                page.rows,
                a.sub,
            )
        var placedSpot: Item? = null
        a.editLayout { current ->
            val targetPage = s.page.coerceIn(0, maxOf(0, current.pages - 1))
            val room = current.roomFor(w, h, a.looks.cols * a.sub, a.looks.rows * a.sub, targetPage)
            if (room == null) current
            else {
                val (roomy, spot) = room
                placedSpot = spot
                roomy.copy(items = roomy.items + Item(spot.page, spot.x, spot.y, w, h, widgetId = id))
            }
        }
        val spot = placedSpot
        if (spot == null) {
            dropWidget(id)
            a.toast(R.string.no_room)
            return
        }
        if (spot.page != a.workspace.current) a.workspace.snapTo(spot.page)
    }

    private fun cancelWidget(s: WidgetSetup) {
        dropWidget(s.id)
        if (s.slot != null) {
            a.store.edit { data.remove(RESTORING_WIDGETS) }
            a.refreshWelcome()
        }
    }

    fun resizeWidget(item: Item) {
        val v = a.views[item] ?: return
        val cell = v.parent as? CellLayout ?: return
        // The clock and imported widget slots resize directly; a gone widget with no live sibling has nothing to
        // resize.
        if (!item.isClock && !item.isWidgetSlot && item.widgetIds.none { providerInfo(it) != null }) return
        // As Nova, every widget resizes both ways and down to a single cell, whatever its resizeMode and minResize
        // say (#74, #115): the grid's half cells are finer than a widget declares, and the user sees what still fits.
        val minW = if (item.isClock) minOf(2 * a.sub, item.w) else 1
        val minH = if (item.isClock) minOf(a.sub, item.h) else 1
        if (a.touchExploring) resizeByList(cell, item, v, minW, minH) else a.showResize(cell, item, v, minW, minH)
    }

    /** TalkBack can't drag the resize handles: the sizes that fit (expanding in any direction), as a list. */
    private fun resizeByList(
        cell: CellLayout,
        item: Item,
        v: View,
        minW: Int,
        minH: Int,
    ) {
        val unit = if (isDock(item.page)) 1 else a.sub
        val overlapOk = a.looks.on("widgetOverlap")
        val choices =
            (minH..cell.rows).flatMap { h ->
                (minW..cell.cols).mapNotNull { w ->
                    if ((w != item.w && w % unit != 0) || (h != item.h && h % unit != 0)) return@mapNotNull null
                    if (w == item.w && h == item.h) return@mapNotNull intArrayOf(item.x, item.y, w, h)
                    val xStart = minOf(item.x, cell.cols - w)
                    val xEnd = maxOf(0, item.x + item.w - w)
                    val yStart = minOf(item.y, cell.rows - h)
                    val yEnd = maxOf(0, item.y + item.h - h)
                    for (ny in yStart downTo yEnd) {
                        for (nx in xStart downTo xEnd) {
                            if (overlapOk || cell.isFree(nx, ny, w, h, ignore = v)) {
                                return@mapNotNull intArrayOf(nx, ny, w, h)
                            }
                        }
                    }
                    null
                }
            }
        a.sheet()
            .setTitle(R.string.resize)
            .setItems(
                choices
                    .map { c ->
                        val w = c[2]
                        val h = c[3]
                        "${cellCount(w, unit)} × ${cellCount(h, unit)}"
                            .let { if (w == item.w && h == item.h) a.getString(R.string.resize_current, it) else it }
                    }
                    .toTypedArray(),
            ) { _, i ->
                val c = choices[i]
                a.editItems { list ->
                    val at = list.indexOfFirst { it === item }.takeIf { it >= 0 } ?: list.indexOf(item)
                    if (at >= 0) list[at] = list[at].copy(x = c[0], y = c[1], w = c[2], h = c[3])
                }
            }
            .show()
    }
}

/**
 * Initial `(widthDp, heightDp)` reported in `AppWidgetManager.OPTION_APPWIDGET_MIN/MAX_*` when binding a widget for
 * [target] (or imported [slot]), falling back to [screenWidthPx]/[screenHeightPx] before home's first layout pass.
 */
fun initialWidgetSizeDp(
    target: WidgetTarget,
    slot: Item?,
    targetCells: Pair<Int, Int>?,
    minWidthPx: Int,
    minHeightPx: Int,
    cellW: Int,
    cellH: Int,
    cols: Int,
    rows: Int,
    sub: Int,
    screenWidthPx: Int,
    screenHeightPx: Int,
    dp: Float,
    padPxW: Int = 0,
    padPxH: Int = 0,
    dockCellW: Int = 0,
    dockCellH: Int = 0,
    dockCols: Int = 0,
): Pair<Int, Int> {
    val safeDp = dp.takeIf { it > 0f } ?: 1f
    val fullWidthDp = ((screenWidthPx / safeDp).toInt() - 32).coerceAtLeast(1)
    return when (target) {
        WidgetTarget.SEARCH_BAR -> fullWidthDp to 52
        WidgetTarget.NOW -> {
            val hPx = nowWidgetDefaultHeightPx(minHeightPx, targetCells?.second ?: 0, safeDp)
            val wDp = ((fullWidthDp * safeDp - padPxW) / safeDp).roundToInt().coerceAtLeast(1)
            val hDp = ((hPx - padPxH) / safeDp).roundToInt().coerceAtLeast(1)
            wDp to hDp
        }
        WidgetTarget.HOME -> {
            val dockSlot = slot != null && isDock(slot.page)
            val safeSub = maxOf(1, sub)
            val homeCellW =
                if (cellW > 0) cellW.toFloat() else (screenWidthPx.toFloat() / maxOf(1, cols)).coerceAtLeast(1f)
            val homeCellH =
                if (cellH > 0) cellH.toFloat() else (screenHeightPx.toFloat() / maxOf(1, rows)).coerceAtLeast(1f)
            val effCellW =
                when {
                    dockSlot && dockCellW > 0 -> dockCellW.toFloat()
                    dockSlot && dockCols > 0 -> (screenWidthPx.toFloat() / dockCols).coerceAtLeast(1f)
                    dockSlot -> homeCellW * safeSub
                    else -> homeCellW
                }
            val effCellH =
                when {
                    dockSlot && dockCellH > 0 -> dockCellH.toFloat()
                    dockSlot -> homeCellH * safeSub
                    else -> homeCellH
                }
            val (w, h) =
                if (slot != null) slot.w to slot.h
                else widgetSpan(targetCells, minWidthPx, minHeightPx, effCellW, effCellH, cols, rows, sub)
            ((w * effCellW - padPxW) / safeDp).roundToInt().coerceAtLeast(1) to
                ((h * effCellH - padPxH) / safeDp).roundToInt().coerceAtLeast(1)
        }
    }
}

/**
 * Shared widget-reconfiguration rule across home, search bar and Now menus (#244): has a configure activity, and on API
 * 28+ declares [AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE].
 */
internal fun AppWidgetProviderInfo?.isReconfigurable(): Boolean =
    this?.configure != null &&
        (Build.VERSION.SDK_INT < 28 || widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0)

/**
 * Shared widget-colour support rule (#244): Android 12–16 support `AppWidgetHostView.setColorResources`; Android 17
 * currently refuses launcher-supplied widget colour overlays.
 */
internal fun supportsWidgetColors(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt in 31..36

/**
 * The sub-cells a new widget takes: its target cells if it gives them, else its minimum size over the cell size, within
 * the page. [cellW], [cellH], [cols] and [rows] are in sub-cells; the picker, placing and pinning all use this.
 */
fun widgetSpan(
    target: Pair<Int, Int>?,
    minW: Int,
    minH: Int,
    cellW: Float,
    cellH: Float,
    cols: Int,
    rows: Int,
    sub: Int,
): Pair<Int, Int> =
    (target?.first?.times(sub) ?: if (cellW > 0f) ceil(minW / cellW).toInt() else sub).coerceIn(1, cols) to
        (target?.second?.times(sub) ?: if (cellH > 0f) ceil(minH / cellH).toInt() else sub).coerceIn(1, rows)

/** [n] sub-cells as whole cells, with a ½ for an odd half cell: "2", "1½", "½". */
fun cellCount(n: Int, sub: Int) =
    if (n % sub == 0) "${n / sub}" else "${(n / sub).takeIf { it > 0 }?.toString().orEmpty()}½"

/**
 * Filters widget [groups] for search [query] (#184): an app whose name matches keeps all of its widgets; otherwise only
 * matching widgets stay, and groups with none are dropped. A blank query returns every group unchanged.
 */
fun <G, W> filterWidgets(
    groups: List<G>,
    query: String,
    appName: (G) -> String,
    widgetsOf: (G) -> List<W>,
    widgetLabel: (W) -> String,
): List<Pair<G, List<W>>> {
    val q = query.trim()
    if (q.isEmpty()) return groups.map { it to widgetsOf(it) }
    return groups.mapNotNull { g ->
        val all = widgetsOf(g)
        if (matchScore(appName(g), q) > 0) g to all
        else all.filter { matchScore(widgetLabel(it), q) > 0 }.takeIf { it.isNotEmpty() }?.let { g to it }
    }
}

private val WIDGET_INFLATOR_SEQ = java.util.concurrent.atomic.AtomicInteger(0)

private val WIDGET_INFLATOR =
    java.util.concurrent
        .ThreadPoolExecutor(
            2,
            2,
            30L,
            java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.LinkedBlockingQueue(),
        ) { r ->
            Thread(r, "vulcan-widget-inflate-${WIDGET_INFLATOR_SEQ.incrementAndGet()}").apply { isDaemon = true }
        }
        .apply { allowCoreThreadTimeOut(true) }

/**
 * Wraps the widget host view's [Context] so clicks on Android 14–17 widgets inherit Vulcan's foreground BAL grant while
 * keeping any display, transition or task options the framework passed.
 */
private class WidgetClickContext(base: Context) : android.content.ContextWrapper(base) {
    override fun startActivity(intent: Intent?) {
        startActivity(intent, null)
    }

    override fun startActivity(intent: Intent?, options: android.os.Bundle?) {
        super.startActivity(intent?.let { Intent(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }, options)
    }

    override fun startIntentSender(
        intent: android.content.IntentSender?,
        fillInIntent: Intent?,
        flagsMask: Int,
        flagsValues: Int,
        extraFlags: Int,
    ) {
        startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags, null)
    }

    override fun startIntentSender(
        intent: android.content.IntentSender?,
        fillInIntent: Intent?,
        flagsMask: Int,
        flagsValues: Int,
        extraFlags: Int,
        options: android.os.Bundle?,
    ) {
        val bal = balActivityOptions()
        val merged =
            if (bal != null)
                android.os.Bundle().apply {
                    if (options != null) putAll(options)
                    putAll(bal)
                }
            else options
        super.startIntentSender(intent, fillInIntent, flagsMask, flagsValues, extraFlags, merged)
    }
}

/**
 * A widget's view that keeps the padding and rounded-corner outline Vulcan gave it. Android puts its own padding back
 * whenever the widget's provider changes (#248), and Android 12+'s async RemoteViews rounded-corner enforcement can
 * overwrite the host view's outlineProvider without changing bounds.
 */
class WidgetHostView(context: Context) : AppWidgetHostView(context) {
    // RemoteViews can fail long after inflation. Keep Android's content attached for the next reapply.
    private var fallback: View? = null
    private val hidden = ArrayList<Pair<View, Int>>()
    private var fallbackRunnable: Runnable? = null
    private var updateGen = 0
    internal var asyncExecutor: java.util.concurrent.Executor? = null

    private fun clearFallback(restoreHidden: Boolean) {
        fallbackRunnable?.let(::removeCallbacks)
        fallbackRunnable = null
        val error = fallback
        fallback = null
        if (error != null && error.parent === this) super.removeView(error)
        if (restoreHidden) {
            hidden.forEach { (c, vis) -> if (c.parent === this) c.visibility = vis }
        }
        hidden.clear()
    }

    private fun failed(e: Throwable) {
        if (fallback != null) return
        android.util.Log.w("Vulcan", "Cannot display widget $appWidgetId", e)
        val error = runCatching { getErrorView() }.getOrNull() ?: return
        val gen = updateGen
        fallback = error
        fallbackRunnable?.let(::removeCallbacks)
        // Never change the child list during traversal. A newer provider update may win this race.
        val r = Runnable {
            if (fallback === error && updateGen == gen) {
                fallbackRunnable = null
                hidden.clear()
                for (i in 0 until childCount) {
                    val c = getChildAt(i)
                    if (c !== error && c.visibility != GONE) {
                        hidden += c to c.visibility
                        c.visibility = GONE
                    }
                }
                if (error.parent == null) super.addView(error, -1, generateDefaultLayoutParams())
            }
        }
        fallbackRunnable = r
        post(r)
    }

    private fun guard(e: Throwable) {
        if (e is Error && e !is StackOverflowError && e !is OutOfMemoryError) throw e
        failed(e)
    }

    override fun addView(child: View?, index: Int, params: ViewGroup.LayoutParams?) {
        if (child != null && child !== fallback && fallback != null) {
            // Async inflation or framework recovery delivered a new content view: drop our fallback cleanly.
            updateGen++
            clearFallback(restoreHidden = false)
        }
        super.addView(child, index, params)
    }

    override fun onDetachedFromWindow() {
        if (fallbackRunnable != null) {
            removeCallbacks(fallbackRunnable)
            fallbackRunnable = null
            if (fallback?.parent !== this) fallback = null
        }
        super.onDetachedFromWindow()
    }

    override fun updateAppWidget(views: android.widget.RemoteViews?) {
        updateGen++
        val recovering = fallback != null
        clearFallback(restoreHidden = true)
        // Apply recovery updates synchronously so the old broken view isn't measured/drawn on the next frame while
        // background inflation is still in flight.
        val exec = if (recovering) asyncExecutor else null
        if (exec != null) setExecutor(null)
        try {
            super.updateAppWidget(views)
        } catch (e: Throwable) {
            guard(e)
        } finally {
            if (exec != null) setExecutor(exec)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        try {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        } catch (e: Throwable) {
            guard(e)
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        try {
            super.onLayout(changed, left, top, right, bottom)
        } catch (e: Throwable) {
            guard(e)
        }
    }

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        val save = canvas.saveCount
        try {
            super.dispatchDraw(canvas)
        } catch (e: Throwable) {
            canvas.restoreToCount(save)
            guard(e)
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
        try {
            super.dispatchTouchEvent(ev)
        } catch (e: Throwable) {
            guard(e)
            false
        }

    var pad: Rect? = null
    private var lockedOutline: android.view.ViewOutlineProvider? = null

    fun setLockedOutline(provider: android.view.ViewOutlineProvider?) {
        lockedOutline = provider
        if (provider != null) {
            super.setOutlineProvider(provider)
        } else {
            super.setClipToOutline(false)
            super.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND)
        }
    }

    fun setLockedClip(clip: Boolean) {
        super.setClipToOutline(clip)
    }

    override fun setOutlineProvider(provider: android.view.ViewOutlineProvider?) {
        if (lockedOutline == null) super.setOutlineProvider(provider)
    }

    override fun setClipToOutline(clipToOutline: Boolean) {
        if (lockedOutline == null) super.setClipToOutline(clipToOutline)
    }

    override fun setAppWidget(appWidgetId: Int, info: AppWidgetProviderInfo?) {
        super.setAppWidget(appWidgetId, info)
        pad?.let { setPadding(it.left, it.top, it.right, it.bottom) }
    }
}
