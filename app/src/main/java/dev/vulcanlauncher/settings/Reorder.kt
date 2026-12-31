package dev.vulcanlauncher.settings

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.ScrollView
import dev.vulcanlauncher.R
import dev.vulcanlauncher.VulcanActivity
import dev.vulcanlauncher.drawer.EASE
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.name
import dev.vulcanlauncher.ui.iconButton
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.tick
import kotlin.math.floor
import kotlin.math.hypot

/** [list] with the item at [from] taken out and put back at [to]. */
fun <T> moveItem(list: List<T>, from: Int, to: Int): List<T> =
    if (from !in list.indices || to !in list.indices) list else list.toMutableList().apply { add(to, removeAt(from)) }

/**
 * Where a row dragged from slot [from] lands, moved [dy] px: it takes a row's place once its leading edge (the bottom
 * going down, the top going up) passes that row's middle. [tops] and [heights] are the rows' places before the drag.
 */
fun reorderTarget(tops: List<Int>, heights: List<Int>, from: Int, dy: Float): Int {
    val top = tops[from] + dy
    val bottom = top + heights[from]
    var to = from
    while (to + 1 < tops.size && bottom > tops[to + 1] + heights[to + 1] / 2f) to++
    while (to - 1 >= 0 && top < tops[to - 1] + heights[to - 1] / 2f) to--
    return to
}

/**
 * [groups] with the [type] groups ("tab" or "folder") reordered, the one at [from] moved to [to]; the other type keeps
 * its places.
 */
fun reorderGroups(groups: List<Group>, type: GroupType, from: Int, to: Int): List<Group> {
    val order = moveItem(groups.filter { it.type == type }, from, to).iterator()
    return groups.map { if (it.type == type) order.next() else it }
}

/** Stands for the Work profile tab among the user's tab names; no typed name can be this. */
const val WORK_SLOT = "\u0000work"

/** Stands for the All apps tab among the user's tab names; no typed name can be this (#261). */
const val ALL_SLOT = "\u0000all"

/** The tab names in bar order, with the Work profile tab after the first [workAt] of [tabs]. */
fun withWorkSlot(tabs: List<String>, workAt: Int): List<String> =
    tabs.toMutableList().apply { add(workAt.coerceIn(0, size), WORK_SLOT) }

/** The tab names in bar order, with Work at [workAt] and All apps at [allAt] (#261). */
fun withBuiltInTabs(tabs: List<String>, allAt: Int, workAt: Int): List<String> =
    withWorkSlot(tabs, workAt).toMutableList().apply { add(allAt.coerceIn(0, size), ALL_SLOT) }

/** Row [from] of [withWorkSlot] dragged to [to]: the tabs' new order and how many now come before Work. */
fun moveWithWork(tabs: List<String>, workAt: Int, from: Int, to: Int): Pair<List<String>, Int> =
    moveItem(withWorkSlot(tabs, workAt), from, to).let { m -> m.filter { it != WORK_SLOT } to m.indexOf(WORK_SLOT) }

/**
 * Row [from] dragged to [to] in the Settings Tabs list (which holds All apps, Work when [hasWork], and user [tabs]).
 * Returns the new user tab order, [allAt], and [workAt] (#261).
 */
fun moveBuiltInTabs(
    tabs: List<String>,
    allAt: Int,
    workAt: Int,
    hasWork: Boolean,
    from: Int,
    to: Int,
): Triple<List<String>, Int, Int> {
    val full = withBuiltInTabs(tabs, allAt, workAt)
    if (hasWork) {
        val moved = moveItem(full, from, to)
        val newTabs = moved.filter { it != ALL_SLOT && it != WORK_SLOT }
        val newWorkAt = moved.filter { it != ALL_SLOT }.indexOf(WORK_SLOT)
        val newAllAt = moved.indexOf(ALL_SLOT)
        return Triple(newTabs, newAllAt, newWorkAt)
    }
    val shown = full.filter { it != WORK_SLOT }
    val movedShown = moveItem(shown, from, to)
    val newTabs = movedShown.filter { it != ALL_SLOT }
    val newWorkAt = workAt.coerceIn(0, newTabs.size)
    val posAll = movedShown.indexOf(ALL_SLOT)
    val newAllAt = if (posAll == 0) 0 else posAll + if (newWorkAt <= posAll) 1 else 0
    return Triple(newTabs, newAllAt, newWorkAt)
}

/** [groups] with their tabs put in [order] (tab names); folders keep their places. */
fun withTabOrder(groups: List<Group>, order: List<String>): List<Group> {
    val byName = groups.filter { it.type == GroupType.TAB }.associateBy { it.name }
    val next = order.mapNotNull { byName[it] }.iterator()
    return groups.map { if (it.type == GroupType.TAB && next.hasNext()) next.next() else it }
}

/** [groups] with [keys] taken out of every group but [keep]: picking apps for one group moves them there. */
fun withoutApps(groups: List<Group>, keys: Set<String>, keep: String): List<Group> = groups.map {
    if (it.name == keep) it else it.copy(apps = it.apps.filter { k -> k !in keys })
}

/**
 * Drag to reorder: [rows] (children of one vertical parent, top to bottom, maybe with dividers between) follow the
 * finger once [begin] is called from a touch on one of them, the rows it passes making room. Let go, and [onDrop] gets
 * the old and new index. Each row also offers Move up and Move down to accessibility services.
 */
class Reorder(
    private val a: VulcanActivity,
    private val rows: List<View>,
    private val onDrop: (from: Int, to: Int) -> Unit,
) {
    private var from = -1
    private var to = -1
    private var startY = 0f
    private var tops = listOf<Int>()
    private var heights = listOf<Int>()
    /** How far the rows that make room move: the dragged row's slot, including the gap to the next row. */
    private var slot = 0
    /** The row given a surface for the drag, which goes again on drop. */
    private var lifted: View? = null
    /**
     * A dropped row still settling: [onDrop] then rebuilds the rows, so a drag begun meanwhile would use the old ones.
     */
    private var settling = false

    init {
        rows.forEachIndexed { i, row ->
            row.accessibilityDelegate =
                object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(v: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(v, info)
                        if (i > 0)
                            info.addAction(
                                AccessibilityNodeInfo.AccessibilityAction(
                                    R.id.action_move_up,
                                    a.getString(R.string.move_up),
                                ),
                            )
                        if (i < rows.size - 1)
                            info.addAction(
                                AccessibilityNodeInfo.AccessibilityAction(
                                    R.id.action_move_down,
                                    a.getString(R.string.move_down),
                                ),
                            )
                    }

                    override fun performAccessibilityAction(v: View, action: Int, args: android.os.Bundle?): Boolean =
                        when (action) {
                            R.id.action_move_up -> {
                                onDrop(i, i - 1)
                                true
                            }
                            R.id.action_move_down -> {
                                onDrop(i, i + 1)
                                true
                            }
                            else -> super.performAccessibilityAction(v, action, args)
                        }
                }
        }
    }

    /** Starts dragging [row] from the finger at [rawY]. */
    fun begin(row: View, rawY: Float) {
        if (settling) return
        from = rows.indexOf(row).takeIf { it >= 0 } ?: return
        to = from
        startY = rawY
        tops = rows.map { it.top }
        heights = rows.map { it.height }
        val gap =
            if (from + 1 < rows.size) tops[from + 1] - tops[from] - heights[from]
            else if (from > 0) tops[from] - tops[from - 1] - heights[from - 1] else 0
        slot = heights[from] + gap
        row.parent?.requestDisallowInterceptTouchEvent(true)
        // A bare row (Arrange apps) gets a surface while lifted: without one it casts no shadow and its text shows
        // through.
        if (row.background == null) {
            row.background = a.rounded(a.m3.surfaceHighest, 12 * a.dp)
            lifted = row
        }
        row.animate().scaleX(1.03f).scaleY(1.03f).translationZ(8 * a.dp).setDuration(120).start()
        row.tick()
    }

    /** Feeds the rest of the touch; true while a drag takes it. */
    fun onTouch(ev: MotionEvent): Boolean {
        if (from < 0) return false
        val row = rows[from]
        // Kept within the first and last rows' span.
        val dy =
            (ev.rawY - startY).coerceIn(
                (tops.first() - tops[from]).toFloat(),
                (tops.last() + heights.last() - tops[from] - heights[from]).toFloat(),
            )
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                row.translationY = dy
                val t = reorderTarget(tops, heights, from, dy)
                if (t != to) {
                    to = t
                    row.tick()
                }
                rows.forEachIndexed { i, r ->
                    if (i == from) return@forEachIndexed
                    val shift =
                        when {
                            i in (from + 1)..to -> -slot
                            i in to until from -> slot
                            else -> 0
                        }
                    if (r.translationY != shift.toFloat())
                        r.animate().translationY(shift.toFloat()).setDuration(150).start()
                }
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> release(ev.actionMasked == MotionEvent.ACTION_UP)
        }
        return true
    }

    /** The touch ended ([up]: let go, else taken away): the row settles, once however often this is called. */
    fun release(up: Boolean) {
        if (from < 0) return
        val row = rows[from]
        // A cancelled drag (the system took the touch) goes back to where it started.
        val f = from
        val t = if (up) to else from
        from = -1
        settling = true
        // Settle into the slot it was dropped on, then hand the new order over (which rebuilds the rows).
        if (!up) rows.forEachIndexed { i, r -> if (i != f) r.animate().translationY(0f).setDuration(150).start() }
        val land = (tops[t] - tops[f] + if (t > f) heights[t] - heights[f] else 0).toFloat()
        row.animate()
            .translationY(land)
            .scaleX(1f)
            .scaleY(1f)
            .translationZ(0f)
            .setDuration(150)
            .withEndAction {
                if (!row.isAttachedToWindow) return@withEndAction
                settling = false
                rows.forEach {
                    it.animate().cancel()
                    it.translationY = 0f
                }
                if (lifted === row) {
                    row.background = null
                    lifted = null
                }
                if (t != f) onDrop(f, t)
            }
            .start()
    }

    /** A drag handle for [row]: touching it starts the drag at once. */
    @SuppressLint("ClickableViewAccessibility")
    fun handle(row: View): View =
        a.iconButton("drag", a.getString(R.string.drag_to_reorder)) {}
            .apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO // the row carries Move up/down
                setOnTouchListener { _, ev ->
                    if (ev.actionMasked == MotionEvent.ACTION_DOWN) begin(row, ev.rawY)
                    onTouch(ev)
                }
            }
}

// ---- 2D grid geometry and drag-reorder container ----

/** Visual direction for moving an item one step inside a 2D reorder grid (or 1-column list). */
enum class GridDirection {
    LEFT,
    RIGHT,
    UP,
    DOWN,
}

/** Number of rows needed for [count] items in a [cols]-column grid (`cols >= 1`). */
fun gridRows(count: Int, cols: Int): Int = if (count <= 0 || cols <= 0) 0 else (count + cols - 1) / cols

/** Zero-based `(col, row)` of item [index] in a [cols]-column grid (`cols >= 1`). */
fun slotCoords(index: Int, cols: Int): Pair<Int, Int> {
    val c = cols.coerceAtLeast(1)
    return (index % c) to (index / c)
}

/**
 * Top-left `(x, y)` px of slot [index] in a [cols]-column grid with cell size [cellW]×[cellH], gutters [gapX]/[gapY]
 * and origin ([padLeft], [padTop]). In [rtl], column 0 sits at the right edge.
 */
fun slotPosition(
    index: Int,
    cols: Int,
    cellW: Int,
    cellH: Int,
    gapX: Int = 0,
    gapY: Int = 0,
    padLeft: Int = 0,
    padTop: Int = 0,
    rtl: Boolean = false,
): Pair<Int, Int> {
    val c = cols.coerceAtLeast(1)
    val (col, row) = slotCoords(index, c)
    val vc = if (rtl) c - 1 - col else col
    return (padLeft + vc * (cellW + gapX)) to (padTop + row * (cellH + gapY))
}

/**
 * Visual slot for the item originally at [index] while the item from [from] hovers over [to]: items between slide by
 * one slot in reading order (wrapping across row ends), and [from] maps to [to].
 */
fun shiftedSlot(index: Int, from: Int, to: Int): Int =
    when {
        from < 0 || to < 0 -> index
        index == from -> to
        from < to && index in (from + 1)..to -> index - 1
        to < from && index in to until from -> index + 1
        else -> index
    }

/**
 * Slot index (`0 until count`, or `-1` if [count] <= 0) under center ([cx], [cy]) px in a [cols]-column grid. Points
 * outside the grid clamp to the nearest edge cell, the empty tail of an incomplete last row clamps to `count - 1`, and
 * gutters split evenly at their midpoint. When [current] is valid and [hysteresisX] / [hysteresisY] > 0, the center
 * must leave [current]'s cell extended by that margin before switching slots.
 */
fun gridTargetSlot(
    cx: Float,
    cy: Float,
    count: Int,
    cols: Int,
    cellW: Int,
    cellH: Int,
    gapX: Int = 0,
    gapY: Int = 0,
    padLeft: Int = 0,
    padTop: Int = 0,
    rtl: Boolean = false,
    current: Int = -1,
    hysteresisX: Float = 0f,
    hysteresisY: Float = 0f,
): Int {
    if (count <= 0) return -1
    val c = cols.coerceAtLeast(1)
    val w = cellW.coerceAtLeast(1)
    val h = cellH.coerceAtLeast(1)
    val stepX = (w + gapX).coerceAtLeast(1)
    val stepY = (h + gapY).coerceAtLeast(1)
    if (current in 0 until count && (hysteresisX > 0f || hysteresisY > 0f)) {
        val (curLeft, curTop) = slotPosition(current, c, w, h, gapX, gapY, padLeft, padTop, rtl)
        if (
            cx >= curLeft - hysteresisX &&
                cx <= curLeft + w + hysteresisX &&
                cy >= curTop - hysteresisY &&
                cy <= curTop + h + hysteresisY
        )
            return current
    }
    val vc = floor((cx - padLeft + gapX / 2f) / stepX).toInt().coerceIn(0, c - 1)
    val col = if (rtl) c - 1 - vc else vc
    val maxRow = (count - 1) / c
    val row = floor((cy - padTop + gapY / 2f) / stepY).toInt().coerceIn(0, maxRow)
    return minOf(row * c + col, count - 1)
}

/**
 * Vertical scroll delta (px) for a pointer at [pointerY] within a [viewportHeight]-tall scroll container. Scrolls up
 * (negative) near the top edge and down (positive) near the bottom edge, ramping quadratically up to [maxStepPx] and
 * clamping to `[0, maxScrollY]` from [scrollY].
 */
fun autoScrollStep(
    pointerY: Float,
    viewportHeight: Int,
    edgeZone: Float,
    maxStepPx: Float,
    scrollY: Int,
    maxScrollY: Int,
): Float {
    if (viewportHeight <= 0 || edgeZone <= 0f || maxStepPx <= 0f || maxScrollY <= 0) return 0f
    val zone = minOf(edgeZone, viewportHeight / 2f)
    val bottomEdge = viewportHeight - zone
    return when {
        pointerY < zone && scrollY > 0 -> {
            val t = ((zone - pointerY) / zone).coerceIn(0f, 1f)
            -minOf(maxStepPx * t * t, scrollY.toFloat())
        }
        pointerY > bottomEdge && scrollY < maxScrollY -> {
            val t = ((pointerY - bottomEdge) / zone).coerceIn(0f, 1f)
            minOf(maxStepPx * t * t, (maxScrollY - scrollY).toFloat())
        }
        else -> 0f
    }
}

/**
 * Destination slot when moving item [index] one step in [direction] inside a [cols]-column grid of [count] items, or
 * null if already at that edge. Moving [GridDirection.DOWN] from a column past an incomplete last row lands on the last
 * slot (`count - 1`). In [rtl], [GridDirection.LEFT] and [GridDirection.RIGHT] swap index step signs to match screen
 * direction.
 */
fun gridMoveTarget(
    index: Int,
    count: Int,
    cols: Int,
    direction: GridDirection,
    rtl: Boolean = false,
): Int? {
    if (index !in 0 until count || cols <= 0) return null
    val (col, row) = slotCoords(index, cols)
    val lastRow = (count - 1) / cols
    return when (direction) {
        GridDirection.UP -> if (row > 0) index - cols else null
        GridDirection.DOWN -> if (row < lastRow) minOf(index + cols, count - 1) else null
        GridDirection.LEFT ->
            if (rtl) {
                if (col < cols - 1 && index + 1 < count) index + 1 else null
            } else {
                if (col > 0) index - 1 else null
            }
        GridDirection.RIGHT ->
            if (rtl) {
                if (col > 0) index - 1 else null
            } else {
                if (col < cols - 1 && index + 1 < count) index + 1 else null
            }
    }
}

/**
 * Plain-View 2D grid (and 1-column list when [cols] == 1) supporting smooth drag-and-drop reorder across rows and
 * columns, edge auto-scroll inside an ancestor [ScrollView], animated drop-slot highlight, zero-relayout sibling
 * reflow, haptic feedback on slot changes, and directional accessibility actions.
 */
@SuppressLint("ViewConstructor")
class ReorderGrid(
    private val a: VulcanActivity,
    private val cols: Int,
    private val gapX: Int = 0,
    private val gapY: Int = 0,
    private val pageRows: Int = 0,
    private val onMove: (from: Int, to: Int) -> Unit,
) : ViewGroup(a) {
    private val touchSlop = ViewConfiguration.get(a).scaledTouchSlop
    private var cellW = 0
    private var cellH = 0
    private var gridLeft = 0

    private var pressedIndex = -1
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f

    private var from = -1
    private var to = -1
    private var pendingFrom = -1
    private var pendingTo = -1
    private var activeChild = -1
    private var settling = false
    private var grabOffsetX = 0f
    private var grabOffsetY = 0f
    private var lifted: View? = null
    private var liftedRestoreBg: Drawable? = null
    private val siblingTargets = HashMap<View, Pair<Float, Float>>()

    private val tmpLoc = IntArray(2)
    private var scrollingLoopActive = false
    private var lastFrameNs = 0L
    private var scrollAccum = 0f

    private var highlightSlot = -1
    private val outlines = ArrayList<SlotOutline>()
    private val highlightRect = RectF()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2 * a.dp
        }
    private val dividerPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = a.m3.outlineVariant
            strokeWidth = maxOf(1f, a.dp)
        }

    private inner class SlotOutline(val slot: Int) {
        var alpha = 0f
        private var anim: ValueAnimator? = null

        fun fade(target: Float) {
            anim?.cancel()
            anim =
                ValueAnimator.ofFloat(alpha, target).apply {
                    duration = 160
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        alpha = it.animatedValue as Float
                        if (alpha == 0f && target == 0f) outlines.remove(this@SlotOutline)
                        invalidate()
                    }
                    start()
                }
        }

        fun cancel() {
            anim?.cancel()
            anim = null
        }
    }

    private val holdRunnable = Runnable {
        if (!isAttachedToWindow || settling || from >= 0) return@Runnable
        val idx = pressedIndex
        if (idx !in 0 until childCount) return@Runnable
        clearPressed()
        beginDragAt(idx, lastRawX, lastRawY)
    }

    private val scrollTick = Runnable { stepAutoScroll() }

    init {
        clipChildren = false
        clipToPadding = false
        isChildrenDrawingOrderEnabled = true
        accessibilityDelegate =
            object : AccessibilityDelegate() {
                @Suppress("DEPRECATION")
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    val rows = gridRows(childCount, cols)
                    if (rows > 0) info.collectionInfo = AccessibilityNodeInfo.CollectionInfo.obtain(rows, cols, false)
                }
            }
    }

    fun setItems(views: List<View>) {
        cancelHold()
        stopAutoScroll()
        clearOutlines()
        from = -1
        to = -1
        pendingFrom = -1
        pendingTo = -1
        activeChild = -1
        settling = false
        siblingTargets.clear()
        removeAllViews()
        views.forEachIndexed { idx, v ->
            addView(v)
            bindAccessibility(v, idx)
        }
    }

    /** Attaches an immediate drag handle to [row] (used in 1-column list mode). */
    @SuppressLint("ClickableViewAccessibility")
    fun attachHandle(handle: View, row: View) {
        handle.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        handle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val idx = indexOfChild(row)
                    if (idx < 0 || settling || from >= 0) return@setOnTouchListener false
                    beginDragAt(idx, ev.rawX, ev.rawY)
                    from >= 0
                }
                else -> handleDragTouch(ev)
            }
        }
    }

    override fun getChildDrawingOrder(childCount: Int, drawingPosition: Int): Int {
        val f = activeChild
        if (f !in 0 until childCount) return drawingPosition
        return when {
            drawingPosition == childCount - 1 -> f
            drawingPosition >= f -> drawingPosition + 1
            else -> drawingPosition
        }
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val totalW = MeasureSpec.getSize(widthSpec)
        val availW = (totalW - paddingLeft - paddingRight).coerceAtLeast(1)
        val c = cols.coerceAtLeast(1)
        val cw = ((availW - (c - 1) * gapX) / c).coerceAtLeast(1)
        gridLeft = paddingLeft + (availW - (c * cw + (c - 1) * gapX)) / 2
        val childWSpec = MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY)
        val childHMeasure = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        var maxH = (48 * a.dp).toInt()
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            child.measure(childWSpec, childHMeasure)
            if (child.measuredHeight > maxH) maxH = child.measuredHeight
        }
        val ch = maxH
        val childHExact = MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).measure(childWSpec, childHExact)
        cellW = cw
        cellH = ch
        val rows = gridRows(childCount, c)
        val contentH = if (rows == 0) 0 else rows * ch + (rows - 1) * gapY
        setMeasuredDimension(totalW, resolveSize(paddingTop + contentH + paddingBottom, heightSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val c = cols.coerceAtLeast(1)
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val (left, top) = slotPosition(i, c, cellW, cellH, gapX, gapY, gridLeft, paddingTop, rtl)
            child.layout(left, top, left + cellW, top + cellH)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        val c = cols.coerceAtLeast(1)
        val rows = gridRows(childCount, c)
        if (pageRows > 0 && c > 1 && rows > pageRows) {
            val left = gridLeft.toFloat()
            val right = (gridLeft + c * cellW + (c - 1) * gapX).toFloat()
            var r = pageRows
            while (r < rows) {
                val y = paddingTop + r * (cellH + gapY) - gapY / 2f
                canvas.drawLine(left, y, right, y, dividerPaint)
                r += pageRows
            }
        }
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val radius = 14 * a.dp
        val inset = 2 * a.dp
        val signal = a.m3.signal
        for (i in outlines.indices) {
            val o = outlines[i]
            if (o.slot !in 0 until childCount) continue
            val (sl, st) = slotPosition(o.slot, c, cellW, cellH, gapX, gapY, gridLeft, paddingTop, rtl)
            highlightRect.set(sl + inset, st + inset, sl + cellW - inset, st + cellH - inset)
            fillPaint.color = signal and 0xFFFFFF or ((o.alpha * 0x24).toInt() shl 24)
            canvas.drawRoundRect(highlightRect, radius, radius, fillPaint)
            strokePaint.color = signal and 0xFFFFFF or ((o.alpha * 0xCC).toInt() shl 24)
            canvas.drawRoundRect(highlightRect, radius, radius, strokePaint)
        }
        super.dispatchDraw(canvas)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (from >= 0) return handleDragTouch(ev)
        if (settling || childCount <= 1) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val idx = hitChildIndex(ev.x, ev.y)
                if (idx < 0) return false
                pressedIndex = idx
                downRawX = ev.rawX
                downRawY = ev.rawY
                lastRawX = ev.rawX
                lastRawY = ev.rawY
                getChildAt(idx).isPressed = true
                postDelayed(holdRunnable, HOLD_MS)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (pressedIndex < 0) return false
                lastRawX = ev.rawX
                lastRawY = ev.rawY
                if (hypot(ev.rawX - downRawX, ev.rawY - downRawY) > touchSlop) cancelHold()
                return true
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                cancelHold()
                return false
            }
        }
        return false
    }

    override fun onDetachedFromWindow() {
        cancelHold()
        stopAutoScroll()
        clearOutlines()
        for (i in 0 until childCount) getChildAt(i).animate().cancel()
        lifted?.let {
            it.background = liftedRestoreBg
            liftedRestoreBg = null
            lifted = null
        }
        from = -1
        to = -1
        pendingFrom = -1
        pendingTo = -1
        activeChild = -1
        settling = false
        super.onDetachedFromWindow()
    }

    private fun hitChildIndex(x: Float, y: Float): Int {
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (x >= child.left && x < child.right && y >= child.top && y < child.bottom) return i
        }
        return -1
    }

    private fun clearPressed() {
        if (pressedIndex in 0 until childCount) getChildAt(pressedIndex).isPressed = false
        pressedIndex = -1
    }

    private fun cancelHold() {
        removeCallbacks(holdRunnable)
        clearPressed()
    }

    private fun beginDragAt(idx: Int, rawX: Float, rawY: Float) {
        if (settling || from >= 0 || childCount <= 1 || cellW <= 0 || cellH <= 0 || idx !in 0 until childCount) return
        from = idx
        to = idx
        activeChild = idx
        lastRawX = rawX
        lastRawY = rawY
        siblingTargets.clear()
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val c = cols.coerceAtLeast(1)
        val (baseL, baseT) = slotPosition(idx, c, cellW, cellH, gapX, gapY, gridLeft, paddingTop, rtl)
        getLocationOnScreen(tmpLoc)
        grabOffsetX = (rawX - tmpLoc[0]) - (baseL + cellW / 2f)
        grabOffsetY = (rawY - tmpLoc[1]) - (baseT + cellH / 2f)
        parent?.requestDisallowInterceptTouchEvent(true)
        val v = getChildAt(idx)
        liftedRestoreBg = v.background
        lifted = v
        v.background = a.rounded(a.m3.surfaceHighest, 14 * a.dp, a.m3.outlineVariant, a.dp)
        v.animate()
            .scaleX(1.08f)
            .scaleY(1.08f)
            .translationZ(8 * a.dp)
            .alpha(0.95f)
            .setDuration(120)
            .setInterpolator(EASE)
            .start()
        setDropHighlight(idx)
        invalidate()
        tick()
    }

    private fun handleDragTouch(ev: MotionEvent): Boolean {
        if (from < 0) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> updateDragPosition(ev.rawX, ev.rawY)
            MotionEvent.ACTION_UP -> releaseDrag(up = true)
            MotionEvent.ACTION_CANCEL -> releaseDrag(up = false)
        }
        return true
    }

    private fun updateDragPosition(rawX: Float, rawY: Float) {
        val f = from
        if (f !in 0 until childCount) return
        lastRawX = rawX
        lastRawY = rawY
        getLocationOnScreen(tmpLoc)
        val gridX = rawX - tmpLoc[0]
        val gridY = rawY - tmpLoc[1]
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val c = cols.coerceAtLeast(1)
        val rows = gridRows(childCount, c)
        val (baseL, baseT) = slotPosition(f, c, cellW, cellH, gapX, gapY, gridLeft, paddingTop, rtl)
        val baseCx = baseL + cellW / 2f
        val baseCy = baseT + cellH / 2f
        val minCx = gridLeft + cellW / 2f
        val maxCx = gridLeft + (c - 1) * (cellW + gapX) + cellW / 2f
        val minCy = paddingTop + cellH / 2f
        val maxCy = paddingTop + (rows - 1) * (cellH + gapY) + cellH / 2f
        val cx = (gridX - grabOffsetX).coerceIn(minCx, maxCx)
        val cy = (gridY - grabOffsetY).coerceIn(minCy, maxCy)
        val dragged = getChildAt(f)
        dragged.translationX = cx - baseCx
        dragged.translationY = cy - baseCy
        val t =
            gridTargetSlot(
                cx,
                cy,
                childCount,
                c,
                cellW,
                cellH,
                gapX,
                gapY,
                gridLeft,
                paddingTop,
                rtl,
                current = to,
                hysteresisX = cellW * 0.1f,
                hysteresisY = cellH * 0.1f,
            )
        if (t != to && t in 0 until childCount) {
            to = t
            setDropHighlight(t)
            tick()
            reflowSiblings(f, t)
        }
        maybeStartAutoScroll()
    }

    private fun reflowSiblings(f: Int, t: Int) {
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val c = cols.coerceAtLeast(1)
        for (i in 0 until childCount) {
            if (i == f) continue
            val v = getChildAt(i)
            val visualSlot = shiftedSlot(i, f, t)
            val (baseL, baseT) = slotPosition(i, c, cellW, cellH, gapX, gapY, gridLeft, paddingTop, rtl)
            val (targetL, targetT) = slotPosition(visualSlot, c, cellW, cellH, gapX, gapY, gridLeft, paddingTop, rtl)
            val target = (targetL - baseL).toFloat() to (targetT - baseT).toFloat()
            if (siblingTargets[v] != target) {
                siblingTargets[v] = target
                v.animate()
                    .translationX(target.first)
                    .translationY(target.second)
                    .setDuration(160)
                    .setInterpolator(EASE)
                    .start()
            }
        }
    }

    private fun releaseDrag(up: Boolean) {
        val f = from
        if (f < 0) return
        val t = if (up) to else f
        from = -1
        to = -1
        pendingFrom = f
        pendingTo = t
        stopAutoScroll()
        setDropHighlight(-1)
        settling = true
        val dragged = getChildAt(f)
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val c = cols.coerceAtLeast(1)
        if (!up) {
            for (i in 0 until childCount) {
                if (i != f)
                    getChildAt(i)
                        .animate()
                        .translationX(0f)
                        .translationY(0f)
                        .setDuration(160)
                        .setInterpolator(EASE)
                        .start()
            }
        }
        val (baseL, baseT) = slotPosition(f, c, cellW, cellH, gapX, gapY, gridLeft, paddingTop, rtl)
        val (landL, landT) = slotPosition(t, c, cellW, cellH, gapX, gapY, gridLeft, paddingTop, rtl)
        dragged
            .animate()
            .translationX((landL - baseL).toFloat())
            .translationY((landT - baseT).toFloat())
            .scaleX(1f)
            .scaleY(1f)
            .translationZ(0f)
            .alpha(1f)
            .setDuration(160)
            .setInterpolator(EASE)
            .withEndAction {
                if (!isAttachedToWindow || pendingFrom < 0) return@withEndAction
                val pf = pendingFrom
                val pt = pendingTo
                pendingFrom = -1
                pendingTo = -1
                settling = false
                activeChild = -1
                siblingTargets.clear()
                for (i in 0 until childCount) {
                    getChildAt(i).apply {
                        animate().cancel()
                        translationX = 0f
                        translationY = 0f
                        scaleX = 1f
                        scaleY = 1f
                        translationZ = 0f
                        alpha = 1f
                    }
                }
                if (lifted === dragged) {
                    dragged.background = liftedRestoreBg
                    liftedRestoreBg = null
                    lifted = null
                }
                if (pt != pf) commitMove(pf, pt) else invalidate()
            }
            .start()
    }

    /** Commits a still-settling drop right away so a Save tap never reads the pre-drop order. */
    fun finishPendingMove() {
        if (!settling || pendingFrom < 0 || pendingTo < 0 || pendingFrom == pendingTo) return
        val f = pendingFrom
        val t = pendingTo
        pendingFrom = -1
        pendingTo = -1
        settling = false
        activeChild = -1
        siblingTargets.clear()
        val dragged = getChildAt(f)
        dragged?.animate()?.cancel()
        for (i in 0 until childCount) {
            getChildAt(i).apply {
                animate().cancel()
                translationX = 0f
                translationY = 0f
                scaleX = 1f
                scaleY = 1f
                translationZ = 0f
                alpha = 1f
            }
        }
        if (lifted != null && lifted === dragged) {
            dragged.background = liftedRestoreBg
            liftedRestoreBg = null
            lifted = null
        }
        commitMove(f, t)
    }

    private fun commitMove(f: Int, t: Int) {
        val sv = findScrollView()
        val savedY = sv?.scrollY ?: 0
        val reordered = moveItem((0 until childCount).map(::getChildAt), f, t)
        removeAllViews()
        reordered.forEachIndexed { idx, child ->
            addView(child)
            bindAccessibility(child, idx)
        }
        onMove(f, t)
        if (sv != null) post { if (sv.isAttachedToWindow && sv.scrollY != savedY) sv.scrollTo(0, savedY) }
    }

    private fun bindAccessibility(v: View, i: Int) {
        v.accessibilityDelegate =
            object : AccessibilityDelegate() {
                @Suppress("DEPRECATION")
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
                    val c = cols.coerceAtLeast(1)
                    val (col, row) = slotCoords(i, c)
                    info.collectionItemInfo = AccessibilityNodeInfo.CollectionItemInfo.obtain(row, 1, col, 1, false)
                    val actions =
                        listOf(
                            Triple(GridDirection.UP, R.id.action_move_up, R.string.move_up),
                            Triple(GridDirection.DOWN, R.id.action_move_down, R.string.move_down),
                            Triple(GridDirection.LEFT, R.id.action_move_left, R.string.move_left),
                            Triple(GridDirection.RIGHT, R.id.action_move_right, R.string.move_right),
                        )
                    for ((dir, id, label) in actions) {
                        if (gridMoveTarget(i, childCount, c, dir, rtl) != null) {
                            info.addAction(AccessibilityNodeInfo.AccessibilityAction(id, a.getString(label)))
                        }
                    }
                }

                override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                    val dir =
                        when (action) {
                            R.id.action_move_up -> GridDirection.UP
                            R.id.action_move_down -> GridDirection.DOWN
                            R.id.action_move_left -> GridDirection.LEFT
                            R.id.action_move_right -> GridDirection.RIGHT
                            else -> return super.performAccessibilityAction(host, action, args)
                        }
                    val c = cols.coerceAtLeast(1)
                    val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
                    val target = gridMoveTarget(i, childCount, c, dir, rtl) ?: return false
                    if (settling || from >= 0) return false
                    commitMove(i, target)
                    val movedView = getChildAt(target)
                    val (newCol, newRow) = slotCoords(target, c)
                    movedView?.let { mv ->
                        val msg =
                            if (c > 1) a.getString(R.string.moved_to_grid, newRow + 1, newCol + 1)
                            else a.getString(R.string.moved_to_slot, target + 1)
                        mv.post {
                            if (!mv.isAttachedToWindow) return@post
                            mv.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
                            @Suppress("DEPRECATION") mv.announceForAccessibility(msg)
                        }
                    }
                    tick()
                    return true
                }
            }
    }

    private fun setDropHighlight(slot: Int) {
        if (slot == highlightSlot) return
        highlightSlot = slot
        outlines.lastOrNull()?.let { o -> if (o.slot != slot) o.fade(0f) }
        if (slot >= 0) outlines += SlotOutline(slot).also { it.fade(1f) }
    }

    private fun clearOutlines() {
        highlightSlot = -1
        outlines.forEach { it.cancel() }
        outlines.clear()
    }

    private fun findScrollView(): ScrollView? {
        var p = parent
        while (p != null) {
            if (p is ScrollView) return p
            p = p.parent
        }
        return null
    }

    private fun maxScrollOf(sv: ScrollView): Int {
        val content = sv.getChildAt(0) ?: return 0
        return (content.height - (sv.height - sv.paddingTop - sv.paddingBottom)).coerceAtLeast(0)
    }

    private fun maybeStartAutoScroll() {
        if (scrollingLoopActive || from < 0) return
        val sv = findScrollView() ?: return
        val maxScroll = maxScrollOf(sv)
        if (maxScroll <= 0) return
        sv.getLocationOnScreen(tmpLoc)
        val pointerY = lastRawY - tmpLoc[1]
        val edgeZone = minOf(64 * a.dp, sv.height * 0.22f)
        if (autoScrollStep(pointerY, sv.height, edgeZone, 1f, sv.scrollY, maxScroll) != 0f) {
            scrollingLoopActive = true
            lastFrameNs = System.nanoTime()
            scrollAccum = 0f
            postOnAnimation(scrollTick)
        }
    }

    private fun stepAutoScroll() {
        if (from < 0 || !isAttachedToWindow) {
            scrollingLoopActive = false
            return
        }
        val sv = findScrollView()
        if (sv == null) {
            scrollingLoopActive = false
            return
        }
        val now = System.nanoTime()
        val dtSec = (now - lastFrameNs).coerceIn(1_000_000L, 50_000_000L) / 1_000_000_000f
        lastFrameNs = now
        sv.getLocationOnScreen(tmpLoc)
        val pointerY = lastRawY - tmpLoc[1]
        val maxScroll = maxScrollOf(sv)
        val edgeZone = minOf(64 * a.dp, sv.height * 0.22f)
        val step = autoScrollStep(pointerY, sv.height, edgeZone, 520 * a.dp * dtSec, sv.scrollY, maxScroll)
        if (step != 0f) {
            scrollAccum += step
            val dy = scrollAccum.toInt()
            scrollAccum -= dy
            if (dy != 0) {
                sv.scrollBy(0, dy)
                updateDragPosition(lastRawX, lastRawY)
            }
            postOnAnimation(scrollTick)
        } else {
            scrollAccum = 0f
            scrollingLoopActive = false
        }
    }

    private fun stopAutoScroll() {
        removeCallbacks(scrollTick)
        scrollingLoopActive = false
        scrollAccum = 0f
    }

    private companion object {
        const val HOLD_MS = 220L
    }
}
