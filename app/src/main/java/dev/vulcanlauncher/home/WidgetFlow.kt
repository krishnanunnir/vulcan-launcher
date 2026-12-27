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
import android.view.View
import android.view.ViewGroup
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
import dev.vulcanlauncher.ui.text
import kotlin.math.ceil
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

    /** A widget is between its steps here (waiting for home's first layout to be placed). */
    val settingUp
        get() = setup != null

    /** Kept across render(), so a widget isn't inflated again (and reset) whenever any item changes. */
    private val widgetFrames = HashMap<Int, WidgetFrame>()

    /** Widget IDs waiting on an active Undo snackbar, so startup sweep doesn't free them prematurely. */
    val undoWidgetIds = HashSet<Int>()

    /** Avoid decoding Now cards on every edit when there is no widget state to prune. */
    fun pruneViews() {
        if (widgetFrames.isEmpty() && tints.isEmpty() && stackShown.isEmpty()) return
        keepViews(
            buildSet {
                for (item in a.items) addAll(item.widgetIds)
                for (card in a.nowCards()) addAll(card.widgetIds)
                addAll(a.nowWidgetDraftIds())
                if (searchBarWidgetId > 0) add(searchBarWidgetId)
            },
        )
    }

    /** Forgets the kept views of every widget not in [ids]. */
    fun keepViews(ids: Set<Int>) {
        widgetFrames.keys.retainAll(ids)
        tints.keys.retainAll(ids)
        stackShown.keys.retainAll(ids)
    }

    /** Evicts any kept view/state for [id] and frees the widget ID from Android's host. */
    fun dropWidget(id: Int) {
        if (id <= 0) return
        widgetFrames.remove(id)
        tints.remove(id)
        stackShown.remove(id)
        runCatching { a.host.deleteAppWidgetId(id) }
    }

    @Suppress("DEPRECATION")
    private fun defaultPadding(info: AppWidgetProviderInfo): Rect = runCatching {
        AppWidgetHostView.getDefaultPaddingForWidget(a, info.provider, null)
    }
        .getOrElse { Rect() }

    /** The colour each kept widget view was last recoloured from ("" the phone's), so it's redrawn only on a change. */
    private val tints = HashMap<Int, String>()

    fun widgetView(item: Item): View? {
        val info = a.awm.getAppWidgetInfo(item.widgetId) ?: return null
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
        if (Build.VERSION.SDK_INT >= 28) {
            (hv as? WidgetHostView)?.asyncExecutor = WIDGET_INFLATOR
            hv.setExecutor(WIDGET_INFLATOR)
        }
        tints.remove(id) // a new view has the phone's colours
        style(id, hv, info, pad, tint)
        hv.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) {
                // On initial layout (0 -> size), AppWidgetHostView already inflated its cached RemoteViews for the
                // saved size; posting reportSize avoids a redundant ~5 ms RemoteViews#applyActions during frame 1.
                // The frame outlives a rebuild, so this is checked against the view and not home's lifetime.
                if (ol == 0 && or == 0 && ot == 0 && ob == 0)
                    hv.post { if (hv.isAttachedToWindow && !a.isDestroyed) reportSize(hv, defaultPadding(info)) }
                else reportSize(hv, defaultPadding(info))
            }
        }
        roundCorners(hv) { a.looks.int("widgetRadius") * hv.resources.displayMetrics.density }
        return WidgetFrame(a).apply { addView(hv) }.also { widgetFrames[id] = it }
    }

    /**
     * Shows [item]'s widget with [pct] percent of Android's padding, before it is saved: every widget of a stack, which
     * has one look ([stackView]), so the one it shows changes too, not only its first (#303).
     */
    fun previewPadding(item: Item, pct: Int) {
        for (id in item.widgetIds) {
            val hv = widgetFrames[id]?.getChildAt(0) as? AppWidgetHostView ?: continue
            val info = a.awm.getAppWidgetInfo(id) ?: continue
            style(id, hv, info, pct / 100f, item.tint)
        }
    }

    /** [hv]'s padding, [pad] times Android's own, and on Android 12+ its colours from [tint] when that changed. */
    @Suppress("DEPRECATION")
    private fun style(id: Int, hv: AppWidgetHostView, info: AppWidgetProviderInfo, pad: Float, tint: String) {
        val d = defaultPadding(info)
        val p = Rect((d.left * pad).toInt(), (d.top * pad).toInt(), (d.right * pad).toInt(), (d.bottom * pad).toInt())
        (hv as? WidgetHostView)?.pad = p
        if (p != Rect(hv.paddingLeft, hv.paddingTop, hv.paddingRight, hv.paddingBottom)) {
            hv.setPadding(p.left, p.top, p.right, p.bottom)
            reportSize(hv, d) // the room inside changed, and the layout listener only sees the frame's size
        }
        // Android 17 refuses a launcher's widget colours (see HomeMenus' Color).
        if (Build.VERSION.SDK_INT < 31 || Build.VERSION.SDK_INT > 36 || (tints[id] ?: "") == tint) return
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
        val w = ((hv.width - hv.paddingLeft - hv.paddingRight + d.left + d.right) / a.dp).toInt()
        val h = ((hv.height - hv.paddingTop - hv.paddingBottom + d.top + d.bottom) / a.dp).toInt()
        if (w <= 0 || h <= 0) return
        // Android 12+: the size list, which widgets with a layout per size choose from (the old call sends none).
        try {
            if (android.os.Build.VERSION.SDK_INT >= 31)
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
        val box = android.graphics.Rect()
        val provider =
            object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) =
                    o.setRoundRect(box, radiusPx().coerceAtLeast(0f))
            }
        val whv = hv as? WidgetHostView
        if (whv != null) whv.setLockedOutline(provider) else hv.outlineProvider = provider
        // On each layout of the widget itself (its views come and go with its updates, and each change lays the host
        // out again), not of the whole window: that walked every widget's views on every layout pass.
        hv.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val bg = widgetBackground(hv)
            if (
                bg == null || bg.width <= 0 || bg.height <= 0 || (bg.id == android.R.id.background && bg.clipToOutline)
            ) {
                if (whv != null) whv.setLockedClip(false) else hv.clipToOutline = false
                return@addOnLayoutChangeListener
            }
            val was = android.graphics.Rect(box)
            box.set(0, 0, bg.width, bg.height)
            var v: View = bg
            while (v !== hv) {
                box.offset(v.left, v.top)
                v = v.parent as? View ?: return@addOnLayoutChangeListener
            }
            if (whv != null) whv.setLockedClip(true) else hv.clipToOutline = true
            if (box != was) hv.invalidateOutline()
        }
    }

    /**
     * The view that draws a widget's card: the one marked as its background, else the first view down with a
     * background. Only visible children that take up space count: Glance pads its views with hidden stubs and
     * zero-width sizers (#109), and hidden branches with `@android:id/background` must never clip the host to 0×0.
     */
    private fun widgetBackground(hv: ViewGroup): View? {
        val marked = ArrayList<View>()
        fun walk(v: View) {
            if (v.visibility != View.VISIBLE) return
            if (v.id == android.R.id.background && v.width > 0 && v.height > 0) marked += v
            (v as? ViewGroup)?.let { g -> repeat(g.childCount) { walk(g.getChildAt(it)) } }
        }
        walk(hv)
        if (marked.size == 1) return marked[0]
        var v =
            (0 until hv.childCount).map(hv::getChildAt).firstOrNull {
                it.visibility == View.VISIBLE && it.width > 0 && it.height > 0
            } ?: return null
        while (v.background == null && v is ViewGroup) {
            val g: ViewGroup = v
            v =
                (0 until g.childCount).map(g::getChildAt).singleOrNull {
                    it.visibility == View.VISIBLE && it.width > 0 && it.height > 0
                } ?: break
        }
        return v
    }

    /** Which widget of each stack shows, by the stack's first widget id; back to the first after a restart. */
    private val stackShown = HashMap<Int, Int>()

    /** The widget a stack shows now (a lone widget's own), or -1 while it shows a spot to add one again. */
    fun shownWidget(item: Item) =
        (listOf(item) + item.children).getOrNull(stackShown[item.widgetId] ?: 0)?.widgetId ?: item.widgetId

    /**
     * A widget's stack, or a restored stack's spots (see [restoredWidgets]), one shown at a time. A stack has one look:
     * its padding and colour (the stack item's) style every widget in it, whichever shows. Each widget's own entry
     * ([Item.children]) is kept only for when it leaves the stack ([unstack]).
     */
    fun stackView(item: Item): View? {
        val shown =
            (listOf(item) + item.children).withIndex().mapNotNull { (n, e) ->
                when {
                    e.isWidgetSlot ->
                        widgetSlotView(e.copy(page = item.page, x = item.x, y = item.y, w = item.w, h = item.h))
                    else -> widgetView(Item(0, 0, 0, widgetId = e.widgetId, pad = item.pad, tint = item.tint))
                }?.let { n to it }
            }
        if (shown.isEmpty()) return null
        if (shown.size == 1) {
            if (item.isWidget) stackShown[item.widgetId] = shown[0].first
            return shown[0].second
        }
        val start =
            if (item.isWidget) shown.indexOfFirst { it.first == (stackShown[item.widgetId] ?: 0) }.coerceAtLeast(0)
            else 0
        if (item.isWidget) stackShown[item.widgetId] = shown[start].first
        return WidgetStack(a, shown.map { it.second }, start, a.looks.color("labelColor")) {
            if (item.isWidget) stackShown[item.widgetId] = shown[it].first
        }
    }

    /** The widget a dragged widget is over, the size it would land at there: dropped there, they stack. */
    fun stackTarget(cell: CellLayout, px: Float, py: Float, payload: Any?): Item? {
        val moving = payload as? Item
        if (!a.drag.dragMoved || moving == null || !moving.isWidget) return null
        val (w, h) = dropSpan(moving, isDock(cell.page), a.sub, cell.cols, cell.rows)
        val (fx, fy) = cell.cellAt(px, py)
        return cell
            .viewAt(fx, fy, ignore = a.views[moving])
            ?.let { a.viewItems[it] }
            ?.takeIf { it != moving && it.isWidget && it.w == w && it.h == h }
    }

    /** Takes the shown widget out of its stack to the first free spot (this page first), as a widget of its own. */
    fun unstack(item: Item) {
        val id = shownWidget(item).takeIf { it != -1 } ?: return // a spot stays in its stack
        val cols = a.looks.cols * a.sub
        val rows = a.looks.rows * a.sub
        // A dock stack counts whole dock columns: on home it takes sub-cells.
        val (w, h) = dropSpan(item, toDock = false, a.sub, cols, rows)
        val startPage = if (isDock(item.page)) a.workspace.current else item.page
        val room = a.pageLayout.roomFor(w, h, cols, rows, startPage)
        if (room == null) {
            a.toast(R.string.no_room)
            return
        }
        val (roomy, spot) = room
        val i = a.items.indexOf(item)
        if (i < 0) return // a second tap while the menu fades: the first already took it out
        stackShown.remove(item.widgetId)
        // Its look from before it was stacked; one that always fronted it has no other than the stack's.
        val own = item.children.firstOrNull { it.widgetId == id } ?: item.own ?: item
        a.editLayout { l ->
            val idx = l.items.indexOf(item)
            if (idx < 0) l
            else {
                val rest = item.withWidgets(item.widgetIds - id) ?: return@editLayout l
                val nextItems =
                    l.items.toMutableList().apply {
                        this[idx] = rest
                        add(Item(spot.page, spot.x, spot.y, w, h, widgetId = id, pad = own.pad, tint = own.tint))
                    }
                l.copy(items = nextItems, pages = maxOf(l.pages, roomy.pages))
            }
        }
        a.workspace.snapTo(spot.page)
    }

    /** Widget ID currently replacing the built-in home search bar, or -1 when using Vulcan's pill (#185). */
    val searchBarWidgetId: Int
        get() = a.store.data.getInt(SEARCH_WIDGET_ID, -1)

    /** Replaces the built-in home search bar with [id] (or restores Vulcan's pill for <= 0) and rebuilds home. */
    fun setSearchBarWidget(id: Int) {
        val old = searchBarWidgetId
        if (old > 0 && old != id) dropWidget(old)
        a.store.edit { data.apply { if (id > 0) putInt(SEARCH_WIDGET_ID, id) else remove(SEARCH_WIDGET_ID) } }
        a.rebuild()
    }

    /**
     * Inflates or reuses the replacement search bar widget inside a zero-padding [WidgetFrame] so it sits flush in the
     * persistent search bar slot without wasted vertical grid margin (#185). Returns null if unset or uninstalled.
     */
    fun searchBarWidgetView(): View? {
        val id = searchBarWidgetId
        if (id <= 0) return null
        val info = a.awm.getAppWidgetInfo(id) ?: return null
        return hostFrame(id, info, 0f)?.apply {
            onHold { a.searchBarMenu() }
        }
    }

    /** Every widget ID referenced anywhere in Vulcan, used by both view caching and orphan cleanup. */
    fun heldWidgetIds(): Set<Int> = buildSet {
        a.items.forEach { addAll(it.widgetIds) }
        a.store.load(a.sub).items.forEach { addAll(it.widgetIds) }
        a.nowCards().forEach { addAll(it.widgetIds) }
        addAll(a.nowWidgetDraftIds())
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

    /**
     * Every profile's widget providers: installedProviders lists only this user's, which leaves work-profile widgets
     * out.
     */
    private fun providers(): List<AppWidgetProviderInfo> =
        a.launcherApps.profiles.flatMap { u ->
            runCatching { a.awm.getInstalledProvidersForProfile(u) }.getOrDefault(emptyList())
        }

    /**
     * Providers offered in the picker and app menus: skips Private Space profiles and widgets flagged
     * [AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER].
     */
    private fun listableProviders(): List<AppWidgetProviderInfo> =
        providers().filter {
            val kind = a.repo.spaces.kind(it.profile)
            kind != Profile.PRIVATE &&
                kind != Profile.UNKNOWN &&
                (Build.VERSION.SDK_INT < 28 ||
                    it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0)
        }

    /** Apps that have widgets, as "package serial", for the app menu; listed again when the app list is reloaded. */
    private var withWidgets: Pair<Map<String, App>, Set<String>>? = null

    /** Whether [app] has widgets. Asking Android lists every provider on the device, too slow for each long-press. */
    fun hasWidgets(app: App): Boolean {
        val apps = a.repo.apps
        val known =
            withWidgets?.takeIf { it.first === apps }?.second
                ?: listableProviders()
                    .map { "${it.provider.packageName} ${a.um.getSerialNumberForUser(it.profile)}" }
                    .toSet()
                    .also { withWidgets = apps to it }
        return "${app.pkg} ${app.serial}" in known
    }

    private val widgetPickerWorker = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** [pkg] and [user]: only that app's widgets. [target]: where the picked widget lands. */
    fun pickWidget(
        pkg: String? = null,
        toNow: Boolean = false,
        user: android.os.UserHandle? = null,
        target: WidgetTarget = if (toNow) WidgetTarget.NOW else WidgetTarget.HOME,
    ) {
        // Here, not in each menu: a gesture or an action shortcut can ask for it too. A Now card isn't the home layout.
        if (a.locked && target != WidgetTarget.NOW) {
            a.layoutLock.ask()
            return
        }
        val alive = a.lifetime.token()
        val page = a.pages.getOrElse(a.workspace.current) { a.pages.first() }
        val appSnapshot = a.repo.apps
        val me = android.os.Process.myUserHandle()
        widgetPickerWorker.execute {
            val order = labelOrder()
            fun ownerOf(key: Pair<String, android.os.UserHandle>) =
                appSnapshot.values.firstOrNull { it.pkg == key.first && it.info.user == key.second }
            // Apps' own "add a shortcut" screens (Contacts' Direct dial) sit with their widgets; home only, as a Now
            // card holds widgets. PackageManager sees the personal profile only.
            val legacy =
                if (target != WidgetTarget.HOME || user != null && user != me) emptyList()
                else
                    a.packageManager.queryIntentActivities(Intent(Intent.ACTION_CREATE_SHORTCUT), 0).map {
                        it.activityInfo
                    }
            // One row per app and profile: a work app's widgets are a row of their own, with the work badge on its
            // icon. Each entry is a widget's AppWidgetProviderInfo or a shortcut screen's ActivityInfo, with its name.
            val groups =
                (listableProviders().map { Triple(it.provider.packageName, it.profile, it as Any) } +
                        legacy.map { Triple(it.packageName, me, it as Any) })
                    .filter { (p, u, _) -> (pkg == null || p == pkg) && (user == null || u == user) }
                    .groupBy { (p, u, _) -> p to u }
                    .map { (key, list) ->
                        val p = key.first
                        Triple(
                            key,
                            ownerOf(key)?.let(a.repo::label)
                                ?: runCatching {
                                        a.packageManager
                                            .getApplicationLabel(a.packageManager.getApplicationInfo(p, 0))
                                            .toString()
                                    }
                                    .getOrDefault(p),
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
            val iconsByGroup = groups.associateWith { (key, _, _) ->
                val base =
                    ownerOf(key)?.let(a.repo::icon)
                        ?: runCatching { a.packageManager.getApplicationIcon(key.first) }.getOrNull()
                base?.let {
                    dev.vulcanlauncher.icons.withProfileBadge(
                        a,
                        it,
                        a.repo.badgeKey(key.first, a.repo.serial(key.second)),
                    )
                }
            }
            a.runOnUiThread {
                if (!alive() || a.isFinishing || a.isDestroyed) return@runOnUiThread
                showWidgetPicker(groups, iconsByGroup, page, target)
            }
        }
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
        var d: android.app.AlertDialog? = null
        // ponytail: a widget with only a previewLayout (Android 12+, no preview image) shows its app icon; inflating
        // the layout through an AppWidgetHostView would show the real thing.
        fun widgetRow(info: AppWidgetProviderInfo, label: String) =
            LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                val pad = (16 * a.dp).toInt()
                setPadding(pad * 3 / 2, pad / 2, pad * 3 / 2, pad / 2)
                background = a.pressable(null)
                val key = info.provider to info.profile
                val preview =
                    ImageView(context).apply {
                        adjustViewBounds = true
                        scaleType = ImageView.ScaleType.FIT_START
                        maxHeight = previewH
                        minimumHeight = (48 * a.dp).toInt()
                        tag = key
                        if (key in previewCache) setImageDrawable(previewCache[key])
                        else {
                            widgetPickerWorker.execute {
                                val img = runCatching { info.loadPreviewImage(a, 0) ?: info.loadIcon(a, 0) }.getOrNull()
                                a.runOnUiThread {
                                    previewCache[key] = img
                                    if (tag == key && d?.isShowing == true) setImageDrawable(img)
                                }
                            }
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
                        setPadding(0, pad / 4, 0, 0)
                        text = "$label ($size)"
                    },
                )
                contentDescription = "$label ($size)"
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
        fun row(entry: Pair<Any, String>): View =
            when (val e = entry.first) {
                is AppWidgetProviderInfo -> widgetRow(e, entry.second)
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
        val scroll = android.widget.ScrollView(a).apply { addView(list) }
        var close = {}
        fun fill(query: String) {
            close()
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
                    widgets.forEach { list.addView(row(it)) }
                    continue
                }
                val icon = iconsByGroup[group]
                if (searching) {
                    list.addView(
                        a.listItem(icon, app, counted(widgets), appIcon = true, onClick = null),
                    )
                    widgets.forEach { list.addView(row(it)) }
                    continue
                }
                val rows by lazy { widgets.map(::row) }
                val chevron =
                    ImageView(a).apply {
                        setImageDrawable(a.symbol("right"))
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
                    // A fixed height, as in appSwitches: inside a dialog a weighted view can measure to nothing.
                    addView(
                        scroll,
                        LinearLayout.LayoutParams(-1, (a.resources.displayMetrics.heightPixels * 0.62f).toInt()),
                    )
                }
            }
        d = a.sheet().setTitle(R.string.widgets).setView(content).create().also { it.show() }
    }

    /** Runs an app's own "add a shortcut" screen; the shortcut it answers with comes back as REQ_SHORTCUT. */
    fun createShortcut(info: ActivityInfo) {
        if (!a.launcherApps.hasShortcutHostPermission()) return a.toast(R.string.shortcut_requires_home)
        val intent = Intent(Intent.ACTION_CREATE_SHORTCUT).setComponent(ComponentName(info.packageName, info.name))
        if (!a.handOffs.launch(a, REQ_SHORTCUT, intent)) a.toast(R.string.shortcut_unavailable)
    }

    /** The provider an imported widget's spot asks for, if its app is installed. */
    fun slotProvider(slot: Item): AppWidgetProviderInfo? {
        // Not repo.userOf: a removed work profile's spot must not add the personal app's widget.
        val user = a.um.getUserForSerialNumber(slot.user) ?: return null
        val c = ComponentName(slot.pkg, slot.cls)
        return runCatching { a.awm.getInstalledProvidersForProfile(user) }.getOrNull()?.firstOrNull { it.provider == c }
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
            contentDescription = a.getString(R.string.widget_slot_describe, name)
            setOnClickListener { restoreWidget(item) }
        }
    }

    /** Puts a new widget from the same provider into an imported widget's spot. */
    private fun restoreWidget(slot: Item) {
        if (a.locked && !a.store.data.getBoolean(RESTORING_WIDGETS, false)) {
            a.layoutLock.ask()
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
     * each binds without asking; widgets with a setup screen show it. Stops at the first "no" or cancel.
     */
    fun restoreNextWidget() {
        if (!a.store.data.getBoolean(RESTORING_WIDGETS, false)) return
        val skipped = a.store.strings(SKIPPED_WIDGETS)
        val next = a.items.flatMap { it.spots }.firstOrNull { slotKey(it) !in skipped && slotProvider(it) != null }
        if (next != null) {
            restoreWidget(next)
            return
        }
        a.store.edit { data.remove(RESTORING_WIDGETS) }
        a.refreshWelcome()
    }

    /**
     * Whether Android already lets Vulcan add widgets without asking ("Always allow" was ticked once): tried on the
     * first of [slots] whose app is here, with an ID handed back at once. False when none is.
     */
    fun mayBindWidgets(slots: List<Item>): Boolean {
        val info = slots.flatMap { it.spots }.firstNotNullOfOrNull(::slotProvider) ?: return false
        val id = runCatching { a.host.allocateAppWidgetId() }.getOrNull() ?: return false
        return runCatching { a.awm.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null) }
            .getOrDefault(false)
            .also { dropWidget(id) }
    }

    private fun slotKey(slot: Item) = "${slot.page} ${slot.x} ${slot.y} ${slot.pkg}/${slot.cls} ${slot.user}"

    /** Backed out of a widget's setup screen: drop that widget, keep its spot ("Tap to add"), and go on to the next. */
    private fun skipWidget(s: WidgetSetup) {
        dropWidget(s.id)
        s.slot?.let { a.store.putStrings(SKIPPED_WIDGETS, a.store.strings(SKIPPED_WIDGETS) + slotKey(it)) }
        restoreNextWidget()
    }

    private fun initialBindOptions(
        info: AppWidgetProviderInfo,
        target: WidgetTarget,
        slot: Item?,
    ): android.os.Bundle {
        val page = a.pages.getOrElse(a.workspace.current) { a.pages.first() }
        val dm = a.resources.displayMetrics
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
            )
        return android.os.Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, wDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, wDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, hDp)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, hDp)
        }
    }

    private fun addWidget(info: AppWidgetProviderInfo, target: WidgetTarget, slot: Item? = null) {
        setup?.let {
            dropWidget(it.id)
            setup = null
        }
        val id =
            runCatching { a.host.allocateAppWidgetId() }
                .onFailure { android.util.Log.w("Vulcan", "can't allocate widget ID", it) }
                .getOrNull() ?: return
        val s = WidgetSetup(id, info, target, slot, a.workspace.current)
        val opts = initialBindOptions(info, target, slot)
        val bound = runCatching {
            a.awm.bindAppWidgetIdIfAllowed(s.id, info.profile, info.provider, opts)
        }
            .onFailure { android.util.Log.w("Vulcan", "can't bind widget ${info.provider}", it) }
            .getOrNull()
        if (bound == null) {
            if (s.slot != null) skipWidget(s) else cancelWidget(s)
            return
        }
        if (bound) return configureWidget(s)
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
    }

    private fun configureWidget(s: WidgetSetup) {
        // As Launcher3, a setup screen the widget marks optional is skipped when it can be opened later (Settings in
        // the widget's menu).
        val optional =
            Build.VERSION.SDK_INT >= 31 &&
                s.info.widgetFeatures.let { f ->
                    f and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0 &&
                        f and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
                }
        if (s.info.configure == null || optional) placeWidget(s)
        else a.handOffs.launchWidgetSetup(a, a.host, s.id, REQ_CONFIG, encode(s), s.info.configure)
    }

    /**
     * How a widget's bind or setup hand-off ([h]) ended. A setup screen that's missing or closed to us is skipped: the
     * widget is placed without it. One given up (no answer came) frees its ID; an imported spot then waits for a tap.
     */
    fun setupEnded(h: HandOff, end: HandOffEnd) {
        val s =
            decode(h.payload)
                ?: return run {
                    runCatching { JSONObject(h.payload).getInt("id") }.getOrNull()?.let(::dropWidget)
                    a.store.edit { data.remove(RESTORING_WIDGETS) }
                    a.refreshWelcome()
                }
        when {
            // Given up long after: the Now editor doesn't pop open again for it.
            end == HandOffEnd.EXPIRED && s.target == WidgetTarget.NOW -> {
                dropWidget(s.id)
                a.dropStaleNowDraft()
            }
            end == HandOffEnd.EXPIRED -> cancelWidget(s)
            h.code == REQ_BIND -> if (end == HandOffEnd.DELIVERED) configureWidget(s) else cancelWidget(s)
            end == HandOffEnd.CANCELLED -> if (s.slot != null) skipWidget(s) else cancelWidget(s)
            else -> placeWidget(s)
        }
    }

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
        // (same rule as slotProvider).
        val profile = a.um.getUserForSerialNumber(o.getLong("user")) ?: return@runCatching null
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
        when (s.target) {
            WidgetTarget.NOW -> {
                setup = null
                if (a.addToNowDraft(id)) return
                a.saveNowCards(a.nowCards() + Item(0, 0, 0, widgetId = id))
                if (a.overlay?.kind == OverlayKind.NOW) a.reopenNow()
                return
            }
            WidgetTarget.SEARCH_BAR -> {
                setup = null
                setSearchBarWidget(id)
                return
            }
            WidgetTarget.HOME -> {}
        }
        s.slot?.let { slot ->
            setup = null
            var filled = false
            a.editItems { list ->
                val i = list.indexOfFirst {
                    it.page == slot.page && it.x == slot.x && it.y == slot.y && it.fillSlot(slot, id) != null
                }
                if (i >= 0) {
                    list[i] = list[i].fillSlot(slot, id)!!
                    filled = true
                }
            }
            if (!filled) dropWidget(id)
            restoreNextWidget()
            return
        }
        val page = a.pages.getOrElse(a.workspace.current) { a.pages.first() }
        // After a restart the result arrives before the first layout; with no cell size yet the widget would fill the
        // page.
        if (page.width == 0) {
            setup = s
            // On the window, not the page: a rebuild before the first layout replaces the page, and its listener with
            // it.
            val window = a.window.decorView
            window.viewTreeObserver.addOnGlobalLayoutListener(
                object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                    override fun onGlobalLayout() {
                        window.viewTreeObserver.removeOnGlobalLayoutListener(this)
                        // After this layout pass: views added during it (the widget, and render()'s dock) were never
                        // laid out.
                        window.post { if (!a.isDestroyed && setup === s) placeWidget(s) }
                    }
                },
            )
            return
        }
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
        val room = a.pageLayout.roomFor(w, h, a.looks.cols * a.sub, a.looks.rows * a.sub, s.page)
        if (room == null) {
            dropWidget(id)
            a.toast(R.string.no_room)
            return
        }
        val (roomy, spot) = room
        a.editLayout { roomy.copy(items = roomy.items + Item(spot.page, spot.x, spot.y, w, h, widgetId = id)) }
        if (spot.page != a.workspace.current) a.workspace.snapTo(spot.page)
    }

    private fun cancelWidget(s: WidgetSetup) {
        dropWidget(s.id)
        if (s.target == WidgetTarget.NOW) return a.resumeNowDraft()
        a.store.edit { data.remove(RESTORING_WIDGETS) }
        a.refreshWelcome()
    }

    fun resizeWidget(item: Item) {
        val v = a.views[item] ?: return
        val cell = v.parent as? CellLayout ?: return
        // The clock and imported widget slots resize directly; a gone widget with no live sibling has nothing to
        // resize.
        if (!item.isClock && !item.isWidgetSlot && item.widgetIds.none { a.awm.getAppWidgetInfo(it) != null }) return
        // As Nova, every widget resizes both ways and down to a single cell, whatever its resizeMode and minResize
        // say (#74, #115): the grid's half cells are finer than a widget declares, and the user sees what still fits.
        val minW = if (item.isClock) minOf(2 * a.sub, item.w) else 1
        val minH = if (item.isClock) minOf(a.sub, item.h) else 1
        if (a.touchExploring) resizeByList(cell, item, v, minW, minH) else a.showResize(cell, item, v, minW, minH)
    }

    /** TalkBack can't drag the resize handles: the sizes that fit from the widget's top corner, as a list. */
    private fun resizeByList(
        cell: CellLayout,
        item: Item,
        v: View,
        minW: Int,
        minH: Int,
    ) {
        val unit = if (isDock(item.page)) 1 else a.sub
        val sizes =
            widgetSizes(item.x, item.y, minW, minH, cell.cols, cell.rows)
                .filter { (w, h) ->
                    (w == item.w && h == item.h) ||
                        a.looks.on("widgetOverlap") ||
                        cell.isFree(item.x, item.y, w, h, ignore = v)
                }
                // Subgrid: whole-cell steps only, or the list runs to a hundred entries.
                .filter { (w, h) -> (w == item.w || w % unit == 0) && (h == item.h || h % unit == 0) }
        a.sheet()
            .setTitle(R.string.resize)
            .setItems(
                sizes
                    .map { (w, h) ->
                        "${cellCount(w, unit)} × ${cellCount(h, unit)}"
                            .let { if (w == item.w && h == item.h) a.getString(R.string.resize_current, it) else it }
                    }
                    .toTypedArray(),
            ) { _, i ->
                val (w, h) = sizes[i]
                a.editItems { list ->
                    val at = list.indexOf(item)
                    if (at >= 0) list[at] = list[at].copy(w = w, h = h)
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
): Pair<Int, Int> {
    val safeDp = dp.takeIf { it > 0f } ?: 1f
    val fullWidthDp = ((screenWidthPx / safeDp).toInt() - 32).coerceAtLeast(1)
    return when (target) {
        WidgetTarget.SEARCH_BAR -> fullWidthDp to 52
        WidgetTarget.NOW -> {
            val hPx = nowWidgetDefaultHeightPx(minHeightPx, targetCells?.second ?: 0, safeDp)
            fullWidthDp to (hPx / safeDp).toInt().coerceAtLeast(1)
        }
        WidgetTarget.HOME -> {
            val effCellW =
                if (cellW > 0) cellW.toFloat() else (screenWidthPx.toFloat() / maxOf(1, cols)).coerceAtLeast(1f)
            val effCellH =
                if (cellH > 0) cellH.toFloat() else (screenHeightPx.toFloat() / maxOf(1, rows)).coerceAtLeast(1f)
            val (w, h) =
                if (slot != null) slot.w to slot.h
                else widgetSpan(targetCells, minWidthPx, minHeightPx, effCellW, effCellH, cols, rows, sub)
            ((w * effCellW) / safeDp).toInt().coerceAtLeast(1) to ((h * effCellH) / safeDp).toInt().coerceAtLeast(1)
        }
    }
}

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

private val WIDGET_INFLATOR =
    java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "vulcan-widget-inflate").apply { isDaemon = true }
    }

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
    internal var asyncExecutor: java.util.concurrent.Executor? = null

    private fun failed(e: RuntimeException) {
        if (fallback != null) return
        android.util.Log.w("Vulcan", "Cannot display widget $appWidgetId", e)
        val error = getErrorView()
        fallback = error
        // Never change the child list during traversal. A newer provider update may win this race.
        post {
            if (fallback === error) {
                hidden.clear()
                for (i in 0 until childCount) {
                    val c = getChildAt(i)
                    if (c !== error && c.visibility != GONE) {
                        hidden += c to c.visibility
                        c.visibility = GONE
                    }
                }
                if (error.parent == null) addView(error)
            }
        }
    }

    override fun updateAppWidget(views: android.widget.RemoteViews?) {
        val recovering = fallback != null
        fallback?.let {
            fallback = null
            removeView(it)
            hidden.forEach { (c, vis) -> if (c.parent === this) c.visibility = vis }
            hidden.clear()
        }
        // Apply recovery updates synchronously so the old broken view isn't measured/drawn on the next frame while
        // background inflation is still in flight.
        val exec = if (recovering && Build.VERSION.SDK_INT >= 28) asyncExecutor else null
        if (exec != null && Build.VERSION.SDK_INT >= 28) setExecutor(null)
        try {
            super.updateAppWidget(views)
        } catch (e: RuntimeException) {
            failed(e)
        } finally {
            if (exec != null && Build.VERSION.SDK_INT >= 28) setExecutor(exec)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        try {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        } catch (e: RuntimeException) {
            failed(e)
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        try {
            super.onLayout(changed, left, top, right, bottom)
        } catch (e: RuntimeException) {
            failed(e)
        }
    }

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        val save = canvas.saveCount
        try {
            super.dispatchDraw(canvas)
        } catch (e: RuntimeException) {
            canvas.restoreToCount(save)
            failed(e)
        }
    }

    var pad: Rect? = null
    private var lockedOutline: android.view.ViewOutlineProvider? = null

    fun setLockedOutline(provider: android.view.ViewOutlineProvider) {
        lockedOutline = provider
        super.setOutlineProvider(provider)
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
