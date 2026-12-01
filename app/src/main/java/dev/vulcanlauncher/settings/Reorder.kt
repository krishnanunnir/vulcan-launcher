package dev.vulcanlauncher.settings

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import dev.vulcanlauncher.R
import dev.vulcanlauncher.VulcanActivity
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.name
import dev.vulcanlauncher.ui.iconButton
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.tick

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

/** The tab names in bar order, with the Work profile tab after the first [workAt] of [tabs]. */
fun withWorkSlot(tabs: List<String>, workAt: Int): List<String> =
    tabs.toMutableList().apply { add(workAt.coerceIn(0, size), WORK_SLOT) }

/** Row [from] of [withWorkSlot] dragged to [to]: the tabs' new order and how many now come before Work. */
fun moveWithWork(tabs: List<String>, workAt: Int, from: Int, to: Int): Pair<List<String>, Int> =
    moveItem(withWorkSlot(tabs, workAt), from, to).let { m -> m.filter { it != WORK_SLOT } to m.indexOf(WORK_SLOT) }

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
    val dragging
        get() = from >= 0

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
