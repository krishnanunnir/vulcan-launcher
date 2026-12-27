package dev.vulcanlauncher.home

import android.annotation.SuppressLint
import android.appwidget.AppWidgetProviderInfo
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.itemsFromJson
import dev.vulcanlauncher.model.itemsToJson
import dev.vulcanlauncher.ui.Palette
import dev.vulcanlauncher.ui.confirm
import dev.vulcanlauncher.ui.iconButton
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.snackbar
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.well
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/** data key: the widget editor's unsaved draft while Android's picker, bind or setup screen may outlive the process. */
const val NOW_WIDGET_DRAFT = "nowWidgetDraft"

/** The Large preset, in dp, of a widget that sets no greatest height; dragging and + still reach [NOW_CARD_MAX]. */
const val NOW_WIDGET_LARGE = 400

private const val MIN_STEPS = NOW_CARD_MIN / NOW_CARD_STEP
private const val MAX_STEPS = NOW_CARD_MAX / NOW_CARD_STEP

/** The heights a Now widget can take, in [NOW_CARD_STEP]s. Small is [min]; one height only when not [resizable]. */
data class NowWidgetBounds(val resizable: Boolean, val min: Int, val default: Int, val large: Int, val max: Int)

/**
 * A widget's heights from what its provider says, in px: the least rounds up to a step and the greatest down, both
 * within [NOW_CARD_MIN]..[NOW_CARD_MAX]. One that doesn't resize vertically, or whose limits leave no choice, is fixed.
 */
fun nowWidgetBounds(vertical: Boolean, defaultPx: Int, minPx: Int, maxPx: Int, dp: Float): NowWidgetBounds {
    fun up(px: Int) = ceil(px / dp / NOW_CARD_STEP).toInt().coerceIn(MIN_STEPS, MAX_STEPS)
    val default = up(defaultPx)
    val min = up(minPx)
    val max = if (maxPx > 0) floor(maxPx / dp / NOW_CARD_STEP).toInt().coerceAtMost(MAX_STEPS) else MAX_STEPS
    if (!vertical || max <= min) return NowWidgetBounds(false, default, default, default, default)
    val start = default.coerceIn(min, max)
    val large = if (maxPx > 0) max else maxOf(start, min, NOW_WIDGET_LARGE / NOW_CARD_STEP)
    return NowWidgetBounds(true, min, start, large, max)
}

fun nowWidgetBounds(info: AppWidgetProviderInfo, dp: Float) =
    nowWidgetBounds(
        info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0,
        nowWidgetDefaultHeightPx(info.minHeight, if (Build.VERSION.SDK_INT >= 31) info.targetCellHeight else 0, dp),
        info.minResizeHeight.takeIf { it > 0 } ?: info.minHeight,
        if (Build.VERSION.SDK_INT >= 31) info.maxResizeHeight else 0,
        dp,
    )

/**
 * A card's height in steps: a saved one stays as it was, also outside [b] (before 0.38 any widget could be dragged).
 */
fun nowWidgetSteps(h: Int, b: NowWidgetBounds) = if (h <= 1) b.default else h.coerceIn(MIN_STEPS, MAX_STEPS)

/** [steps] as [Item.h] keeps it: 1 for the widget's own height. */
fun nowWidgetHeight(steps: Int, b: NowWidgetBounds) = if (steps == b.default) 1 else steps

/** The widget editor's unsaved session: every card of the page, their order, and the widget IDs [added] meanwhile. */
data class NowWidgetDraft(
    val cards: List<Item>,
    val order: List<String>,
    val selected: Int = -1,
    val added: Set<Int> = emptySet(),
) {
    /** IDs that must not be freed while this is open. One removed in it is still in the saved cards, or in [added]. */
    val widgetIds
        get() = added + cards.flatMap { it.widgetIds }

    fun with(id: Int) =
        Item(0, 0, 0, widgetId = id).let {
            copy(cards = cards + it, order = (order + nowCardId(it)).distinct(), selected = id, added = added + id)
        }

    fun resized(id: Int, h: Int) =
        copy(cards = cards.map { if (it.isWidget && it.widgetId == id) it.copy(h = h) else it })

    /** Its place in [order] stays, so [restored] puts it back where it was. */
    fun without(card: Item) = copy(cards = cards.filter { nowCardId(it) != nowCardId(card) })

    fun restored(card: Item) =
        if (cards.any { nowCardId(it) == nowCardId(card) }) this
        else copy(cards = cards + card, selected = card.widgetId)

    /** Its widgets among [live] in page order. */
    fun widgets(live: (Int) -> Boolean) =
        cards.filter { it.isWidget && live(it.widgetId) }.sortedBy { order.indexOf(nowCardId(it)) }

    /** The order to save: only cards still here; the built-in ones keep their places among them. */
    fun savedOrder() = nowOrder(order.joinToString(","), cards.map(::nowCardId))

    /** The IDs Done frees, [saved] being the cards it replaces. */
    fun freedOnSave(saved: List<Item>) = added + saved.flatMap { it.widgetIds } - cards.flatMap { it.widgetIds }.toSet()

    fun encode(): String =
        JSONObject()
            .put("cards", itemsToJson(cards))
            .put("order", JSONArray(order))
            .put("selected", selected)
            .put("added", JSONArray(added))
            .toString()

    companion object {
        fun decode(raw: String?): NowWidgetDraft? = raw?.let {
            runCatching {
                val o = JSONObject(it)
                val order = o.getJSONArray("order")
                val added = o.getJSONArray("added")
                NowWidgetDraft(
                    itemsFromJson(o.getString("cards")),
                    List(order.length(), order::getString),
                    o.getInt("selected"),
                    List(added.length(), added::getInt).toSet(),
                )
            }
                .getOrNull()
        }
    }
}

private fun MainActivity.storedNowDraft() = NowWidgetDraft.decode(store.data.getString(NOW_WIDGET_DRAFT, null))

/** The widget IDs of the open draft, and of one waiting on another app's screen. */
internal fun MainActivity.nowWidgetDraftIds(): Set<Int> =
    nowAhead.widgetDraft?.widgetIds.orEmpty() + storedNowDraft()?.widgetIds.orEmpty()

private fun MainActivity.storeNowDraft(draft: NowWidgetDraft?) {
    if (draft == null && !store.data.contains(NOW_WIDGET_DRAFT)) return
    store.edit {
        data.apply { if (draft == null) remove(NOW_WIDGET_DRAFT) else putString(NOW_WIDGET_DRAFT, draft.encode()) }
    }
}

/** A draft left by a process that died with no other app's screen open: forgotten, so the sweep frees its new IDs. */
internal fun MainActivity.dropStaleNowDraft() {
    if (nowAhead.widgetDraft == null && handOffs.current == null) storeNowDraft(null)
}

/** A widget picked from the editor joins its draft. False when it wasn't picked there. */
internal fun MainActivity.addToNowDraft(widgetId: Int): Boolean {
    val draft = nowAhead.widgetDraft ?: storedNowDraft() ?: return false
    editNowWidgets(draft.with(widgetId))
    return true
}

/** Back from another app's screen: the editor opens again if this process was killed meanwhile. */
internal fun MainActivity.resumeNowDraft() {
    val stored = storedNowDraft() ?: return
    if (nowAhead.widgetDraft == null) editNowWidgets(stored) else storeNowDraft(null)
}

/** Edit widgets on the Now page, with [selected]'s controls open. */
fun MainActivity.editNowWidgets(selected: Int = -1) {
    val cards = nowCards().filter { !it.isWidget || widgetAlive(it.widgetId) }
    editNowWidgets(
        NowWidgetDraft(cards, nowOrder(store.data.getString(NOW_ORDER, null), cards.map(::nowCardId)), selected),
    )
}

/** Ends the session: [save] writes the cards and their order at once; either way frees the IDs nothing holds then. */
private fun MainActivity.endNowDraft(save: Boolean) {
    val draft = nowAhead.widgetDraft ?: return
    val saved = nowCards()
    nowAhead.widgetDraft = null
    storeNowDraft(null)
    if (save)
        store.edit {
            data.putString(NOW_CUSTOM, itemsToJson(draft.cards))
            data.putString(NOW_ORDER, draft.savedOrder().joinToString(","))
        }
    (if (save) draft.freedOnSave(saved) else draft.added).forEach(widgetFlow::dropWidget)
}

/**
 * The Now page's widget editor, on [start]: every widget at the page's own width, the selected one with a drag handle
 * and height buttons. Nothing is saved before Done; Cancel, Back and Home leave the page as it was.
 */
@SuppressLint("ClickableViewAccessibility")
internal fun MainActivity.editNowWidgets(start: NowWidgetDraft) {
    // The page (or an older editor) goes first: it takes its touch listeners off the widget frames shown here.
    nowAhead.widgetDraft = null
    closeOverlay(animate = false)
    storeNowDraft(null)
    nowAhead.widgetDraft = start
    val m3 = surfacePalette("now")
    val pad = (16 * dp).roundToInt()
    fun draft() = nowAhead.widgetDraft ?: start
    fun hairline() = View(this).apply { setBackgroundColor(m3.outlineVariant) }
    fun finish(save: Boolean) {
        activeSnackbar?.invoke()
        endNowDraft(save)
        reopenNow()
    }
    fun pill(label: String, fill: Int?, onClick: () -> Unit) =
        text(label, 14f, fill?.let(::onColor) ?: m3.onSurface, medium = true).apply {
            gravity = Gravity.CENTER
            minHeight = (48 * dp).roundToInt()
            setPadding(pad, 0, pad, 0)
            background =
                pressable(
                    if (fill != null) rounded(fill, 24 * dp) else rounded(0, 24 * dp, m3.outline, dp),
                    24 * dp,
                    fill?.let(::onColor) ?: m3.onSurface,
                )
            setOnClickListener { onClick() }
        }

    val list =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // With the shell's 12 dp, a widget is as wide here as on the page.
            val side = (18 * dp).roundToInt() - (12 * dp).roundToInt()
            setPadding(side, pad, side, pad)
        }
    val scroller = ScrollView(this).apply { addView(list, FrameLayout.LayoutParams(-1, -2)) }
    val dock =
        LinearLayout(this).apply {
            setBackgroundColor(if (m3.housing) m3.raised else m3.surfaceContainer)
            setPadding(pad, (10 * dp).roundToInt(), pad, insets.bottom + (10 * dp).roundToInt())
            addView(
                pill(getString(R.string.cancel), null) { finish(save = false) },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (10 * dp).roundToInt() },
            )
            addView(
                pill(getString(R.string.done), m3.onSurface) {
                    root.confirm()
                    finish(save = true)
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
        }

    lateinit var render: () -> Unit

    fun select(id: Int) {
        if (draft().selected == id) return
        list.tick()
        nowAhead.widgetDraft = draft().copy(selected = id)
        render()
    }

    fun move(shown: List<Item>, from: Int, to: Int) {
        val ids = shown.map(::nowCardId)
        nowAhead.widgetDraft = draft().copy(order = reorderWithin(draft().order, ids, from, to))
        list.tick()
        render()
        // Built again, so TalkBack would start over at the top: back to the widget that moved.
        list
            .findViewWithTag<View>(ids[from])
            ?.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
    }

    fun remove(card: Item, label: String) {
        nowAhead.widgetDraft = draft().without(card)
        render()
        // Above Cancel and Done, which stay in reach.
        snackbar(getString(R.string.now_widget_removed, label), lift = dock.height - insets.bottom) {
            nowAhead.widgetDraft?.let {
                nowAhead.widgetDraft = it.restored(card)
                render()
            }
        }
    }

    render = {
        list.removeAllViews()
        val shown = draft().widgets(::widgetAlive)
        val selected = (shown.firstOrNull { it.widgetId == draft().selected } ?: shown.firstOrNull())?.widgetId
        if (shown.isEmpty())
            list.addView(
                text(getString(R.string.now_widget_empty_edit), 14.5f, m3.onSurfaceVariant).apply {
                    gravity = Gravity.CENTER
                    background =
                        if (m3.housing) well(18 * dp, m3.well, m3.dark)
                        else rounded(m3.well, 18 * dp, m3.outlineVariant, dp)
                    val p = (24 * dp).roundToInt()
                    setPadding(p, p, p, p)
                },
                LinearLayout.LayoutParams(-1, -2),
            )
        shown.forEachIndexed { i, card ->
            val id = card.widgetId
            val info = awm.getAppWidgetInfo(id) ?: return@forEachIndexed
            val frame = widgetFlow.widgetView(card) ?: return@forEachIndexed
            val bounds = nowWidgetBounds(info, dp)
            val label = nowWidgetLabel(info)
            val chosen = id == selected
            fun heightPx(steps: Int) = (steps * NOW_CARD_STEP * dp).roundToInt()

            val bar =
                LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(
                        text(label, 14.5f, m3.onSurface, medium = true).apply {
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        },
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                    fun arrow(symbol: String, name: Int, to: Int) =
                        iconButton(symbol, getString(name), if (to in shown.indices) m3.onSurface else m3.outline) {
                                move(shown, i, to)
                            }
                            .apply { isEnabled = to in shown.indices }
                    if (shown.size > 1) {
                        addView(arrow("up", R.string.move_up, i - 1))
                        addView(arrow("down", R.string.move_down, i + 1))
                    }
                    if (reconfigurable(info))
                        addView(
                            iconButton("settings", getString(R.string.now_configure), m3.onSurfaceVariant) {
                                storeNowDraft(draft())
                                if (!handOffs.launchWidgetSetup(this@editNowWidgets, host, id, REQ_RECONFIG)) {
                                    storeNowDraft(null)
                                    toast(R.string.cant_open, label)
                                }
                            },
                        )
                    addView(
                        iconButton("close", getString(R.string.remove), m3.onSurfaceVariant) { remove(card, label) },
                    )
                }

            // Its touches select it and scroll the page: a widget under edit takes none, and TalkBack skips its inside.
            val stage =
                FrameLayout(this).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    addView(frame, FrameLayout.LayoutParams(-1, heightPx(nowWidgetSteps(card.h, bounds))))
                    addView(
                        View(context).apply { setOnClickListener { select(id) } },
                        FrameLayout.LayoutParams(-1, -1),
                    )
                }
            list.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    tag = nowCardId(card)
                    contentDescription = label
                    isSelected = chosen
                    background =
                        rounded(
                            if (m3.housing) m3.raised else m3.surfaceContainer,
                            18 * dp,
                            if (chosen) m3.onSurface else m3.outlineVariant,
                            if (chosen) 2 * dp else dp,
                        )
                    val p = (12 * dp).roundToInt()
                    setPadding(p, p / 3, p, p)
                    setOnClickListener { select(id) }
                    addView(bar, LinearLayout.LayoutParams(-1, -2))
                    addView(stage, LinearLayout.LayoutParams(-1, -2))
                    if (chosen)
                        addView(
                            if (bounds.resizable)
                                nowHeightControls(m3, scroller, label, bounds, nowWidgetSteps(card.h, bounds)) {
                                    steps,
                                    done ->
                                    frame.layoutParams.height = heightPx(steps)
                                    frame.requestLayout()
                                    if (done) nowAhead.widgetDraft = draft().resized(id, nowWidgetHeight(steps, bounds))
                                }
                            else
                                text(getString(R.string.now_widget_fixed_height), 12.5f, m3.onSurfaceVariant).apply {
                                    gravity = Gravity.CENTER
                                    setPadding(p, p, p, 0)
                                },
                            LinearLayout.LayoutParams(-1, -2),
                        )
                },
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (14 * dp).roundToInt() },
            )
        }
    }

    val panel =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(nowBackground(m3))
            isClickable = true
            tag = m3 // the status bar's icons follow it (Depth)
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(pad, insets.top + (12 * dp).roundToInt(), pad, (10 * dp).roundToInt())
                    addView(
                        text(getString(R.string.now_edit_widgets), 20f, m3.onSurface, medium = true),
                        LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (10 * dp).roundToInt() },
                    )
                    addView(
                        pill("+ ${getString(R.string.now_add_widget)}", null) {
                            storeNowDraft(draft())
                            widgetFlow.pickWidget(toNow = true)
                        },
                    )
                },
            )
            addView(hairline(), LinearLayout.LayoutParams(-1, dp.roundToInt()))
            addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(hairline(), LinearLayout.LayoutParams(-1, dp.roundToInt()))
            addView(dock, LinearLayout.LayoutParams(-1, -2))
        }
    render()
    showOverlay(
        // Home, or anything else that closes it, is a Cancel; a reopen took the draft first.
        Overlay(OverlayKind.NOW, panel, back = { finish(save = false) }) {
            endNowDraft(save = false)
            chrome.setNowProgress(0f)
            nowAhead.prepare()
        },
    )
    chrome.setNowProgress(1f)
    afterLayout(list) {
        list.findViewWithTag<View>("w${draft().selected}")?.let { scroller.scrollTo(0, it.top) }
    }
}

/**
 * The selected widget's height controls: a handle to drag, − and + by a step, and the presets. [show] gets each new
 * height in steps, with done false while the finger is still down.
 */
@SuppressLint("ClickableViewAccessibility")
private fun MainActivity.nowHeightControls(
    m3: Palette,
    scroller: ScrollView,
    label: String,
    bounds: NowWidgetBounds,
    start: Int,
    show: (steps: Int, done: Boolean) -> Unit,
): View {
    var steps = start
    val readout =
        text("", 14f, m3.onSurface, medium = true).apply {
            gravity = Gravity.CENTER
            fontFeatureSettings = "tnum"
        }
    fun button(name: String, onClick: () -> Unit) =
        text(name, 13f, m3.onSurface, medium = true).apply {
            gravity = Gravity.CENTER
            minHeight = (48 * dp).roundToInt()
            minWidth = (48 * dp).roundToInt()
            setPadding((6 * dp).roundToInt(), 0, (6 * dp).roundToInt(), 0)
            setOnClickListener { onClick() }
        }
    lateinit var update: () -> Unit
    fun set(to: Int, done: Boolean = true) {
        val changed = to != steps
        steps = to
        if (changed) scroller.tick()
        show(steps, done)
        update()
    }
    val less = button("−") { set((steps - 1).coerceIn(bounds.min, bounds.max)) }
    val more = button("+") { set((steps + 1).coerceIn(bounds.min, bounds.max)) }
    less.contentDescription = getString(R.string.now_widget_shorter)
    more.contentDescription = getString(R.string.now_widget_taller)
    less.textSize = 20f
    more.textSize = 20f
    // A preset at the same height as Default says nothing, so it isn't there.
    val presets =
        listOf(
                R.string.now_widget_small to bounds.min,
                R.string.now_widget_default to bounds.default,
                R.string.now_widget_large to bounds.large,
            )
            .filter { (name, at) -> name == R.string.now_widget_default || at != bounds.default }
            .map { (name, at) -> button(getString(name)) { set(at) } to at }
    fun face(b: android.widget.TextView, on: Boolean, enabled: Boolean = true) {
        val ink = if (on) onColor(m3.onSurface) else if (enabled) m3.onSurface else m3.outline
        b.setTextColor(ink)
        b.isSelected = on
        b.isEnabled = enabled
        b.background =
            pressable(
                if (on) rounded(m3.onSurface, 12 * dp) else rounded(m3.well, 12 * dp, m3.outlineVariant, dp),
                12 * dp,
                ink,
            )
    }

    val handle =
        FrameLayout(this).apply {
            contentDescription = getString(R.string.now_widget_drag_handle, label)
            addView(
                View(context).apply { background = rounded(m3.onSurface, 2.5f * dp) },
                FrameLayout.LayoutParams((44 * dp).roundToInt(), (5 * dp).roundToInt(), Gravity.CENTER),
            )
            // TalkBack changes it as it does a slider, by swiping up and down.
            accessibilityDelegate =
                object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = android.widget.SeekBar::class.java.name
                        info.rangeInfo =
                            AccessibilityNodeInfo.RangeInfo.obtain(
                                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT,
                                (bounds.min * NOW_CARD_STEP).toFloat(),
                                (bounds.max * NOW_CARD_STEP).toFloat(),
                                (steps * NOW_CARD_STEP).toFloat(),
                            )
                        if (steps < bounds.max)
                            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
                        if (steps > bounds.min)
                            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
                    }

                    override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                        val by =
                            when (action) {
                                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 1
                                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -1
                                else -> return super.performAccessibilityAction(host, action, args)
                            }
                        set((steps + by).coerceIn(bounds.min, bounds.max))
                        return true
                    }
                }
        }
    var before = 0
    var downY = 0f
    var y = 0f
    var edge: Runnable? = null
    // Measured against the page's content, so a page that scrolls under a still finger goes on resizing.
    fun follow() {
        val dy = (y + scroller.scrollY - downY) / dp
        val to = (before + dy / NOW_CARD_STEP).roundToInt().coerceIn(bounds.min, bounds.max)
        if (to != steps) set(to, done = false)
    }
    fun edgeScroll() {
        val top = IntArray(2).also(scroller::getLocationOnScreen)[1]
        val zone = 56 * dp
        val by = if (y > top + scroller.height - zone) 8 * dp else if (y < top + zone) -8 * dp else 0f
        if (by != 0f) {
            scroller.scrollBy(0, by.roundToInt())
            follow()
        }
        edge = later(16) { edgeScroll() }
    }
    handle.setOnTouchListener { v, ev ->
        y = ev.rawY
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                before = steps
                downY = y + scroller.scrollY
                v.parent.requestDisallowInterceptTouchEvent(true)
                edgeScroll()
            }
            MotionEvent.ACTION_MOVE -> follow()
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                cancelLater(edge)
                set(if (ev.actionMasked == MotionEvent.ACTION_UP) steps else before)
            }
        }
        true
    }

    update = {
        val height = getString(R.string.now_card_height, steps * NOW_CARD_STEP)
        if (readout.text.toString() != height) readout.text = height
        face(less, false, steps > bounds.min)
        face(more, false, steps < bounds.max)
        presets.forEach { (b, at) -> face(b, steps == at) }
    }
    update()
    readout.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(handle, LinearLayout.LayoutParams(-1, (48 * dp).roundToInt()))
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(less, LinearLayout.LayoutParams((64 * dp).roundToInt(), -2))
                addView(readout, LinearLayout.LayoutParams(0, -2, 1f))
                addView(more, LinearLayout.LayoutParams((64 * dp).roundToInt(), -2))
            },
        )
        if (presets.size > 1)
            addView(
                LinearLayout(context).apply {
                    setPadding(0, (8 * dp).roundToInt(), 0, 0)
                    presets.forEachIndexed { i, (b, _) ->
                        addView(
                            b,
                            LinearLayout.LayoutParams(0, -1, 1f).apply {
                                if (i > 0) marginStart = (6 * dp).roundToInt()
                            },
                        )
                    }
                },
            )
    }
}
