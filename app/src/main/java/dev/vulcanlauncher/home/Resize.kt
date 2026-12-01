package dev.vulcanlauncher.home

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.model.Item
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Drag handles on a widget's edges: the widget follows them, and tapping outside keeps the new size. Home stays as it
 * is behind (#121).
 */
fun MainActivity.showResize(cell: CellLayout, item: Item, v: View, minW: Int, minH: Int, canW: Boolean, canH: Boolean) {
    val frame = ResizeFrame(this, cell, item, v, minW, minH, canW, canH)
    showOverlay(
        Overlay(
            OverlayKind.RESIZE,
            frame,
            refresh = {
                val live = views[item]
                if (live == null) false
                else {
                    frame.rebind(live)
                    true
                }
            },
        ) {
            val n = frame.result()
            val i = items.indexOf(item)
            if (n != item && i >= 0) replace(i, n) else frame.restore() // the live preview, undone
        },
    )
}

@SuppressLint("ViewConstructor")
class ResizeFrame(
    private val a: MainActivity,
    private val cell: CellLayout,
    private val item: Item,
    private var widget: View,
    private val minW: Int,
    private val minH: Int,
    private val canW: Boolean,
    private val canH: Boolean,
) : View(a) {
    fun rebind(v: View) {
        widget = v
        widget.layoutParams = CellLayout.CellParams(l, t, r - l, b - t)
    }

    fun restore() {
        widget.layoutParams = CellLayout.CellParams(item.x, item.y, item.w, item.h)
    }

    private var l = item.x
    private var t = item.y
    private var r = item.x + item.w
    private var b = item.y + item.h
    private var edge = -1
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 3 * a.dp }
    private val origin = IntArray(2)

    fun result() = item.copy(x = l, y = t, w = r - l, h = b - t)

    /** The grid's top-left corner in this view. */
    private fun cellOrigin(): Pair<Float, Float> {
        val c = IntArray(2).also { cell.getLocationInWindow(it) }
        getLocationInWindow(origin)
        return (c[0] - origin[0]).toFloat() to (c[1] - origin[1]).toFloat()
    }

    private fun rect(): RectF {
        val (ox, oy) = cellOrigin()
        val left = ox + cell.spanLeft(l, r - l)
        return RectF(
            left,
            oy + t * cell.cellH.toFloat(),
            left + (r - l) * cell.cellW.toFloat(),
            oy + b * cell.cellH.toFloat(),
        )
    }

    /** Right to left, the handle drawn on the left moves the grid's end column, and the one on the right its start. */
    private val rtl
        get() = cell.layoutDirection == LAYOUT_DIRECTION_RTL

    private fun handles(rc: RectF) =
        listOf(rc.left to rc.centerY(), rc.centerX() to rc.top, rc.right to rc.centerY(), rc.centerX() to rc.bottom)

    override fun onDraw(canvas: Canvas) {
        val rc = rect()
        paint.style = Paint.Style.STROKE
        paint.color = a.accent
        canvas.drawRoundRect(rc, 8 * a.dp, 8 * a.dp, paint)
        paint.style = Paint.Style.FILL
        handles(rc).forEachIndexed { i, (x, y) ->
            if (if (i % 2 == 0) canW else canH) canvas.drawCircle(x, y, 9 * a.dp, paint)
        }
        // A handle by the screen's edge is the frame's, not the back gesture's (#127). Here, not onLayout: resizing
        // moves
        // the handles without a layout. Set only on change, so no work on most frames.
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val reach = (32 * a.dp).toInt()
            val rects =
                handles(rc)
                    .filterIndexed { i, _ -> if (i % 2 == 0) canW else canH }
                    .map { (x, y) ->
                        android.graphics.Rect(
                            x.toInt() - reach,
                            y.toInt() - reach,
                            x.toInt() + reach,
                            y.toInt() + reach,
                        )
                    }
            if (rects != systemGestureExclusionRects) systemGestureExclusionRects = rects
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val rc = rect()
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                edge =
                    handles(rc)
                        .withIndex()
                        .firstOrNull { (i, p) ->
                            (if (i % 2 == 0) canW else canH) && hypot(ev.x - p.first, ev.y - p.second) < 32 * a.dp
                        }
                        ?.index ?: -1
                if (edge < 0 && !rc.contains(ev.x, ev.y)) a.closeOverlay()
            }
            MotionEvent.ACTION_MOVE ->
                if (edge >= 0 && cell.cellW > 0 && cell.cellH > 0) {
                    val (ox, oy) = cellOrigin()
                    val cx = cell.column(ev.x - ox).roundToInt()
                    val cy = ((ev.y - oy) / cell.cellH).roundToInt()
                    var nl = l
                    var nt = t
                    var nr = r
                    var nb = b
                    when (if (rtl && edge % 2 == 0) 2 - edge else edge) {
                        0 -> nl = cx.coerceIn(0, r - minW)
                        1 -> nt = cy.coerceIn(0, b - minH)
                        2 -> nr = cx.coerceIn(l + minW, cell.cols)
                        3 -> nb = cy.coerceIn(t + minH, cell.rows)
                    }
                    val moved = nl != l || nt != t || nr != r || nb != b
                    if (moved && (cell.isFree(nl, nt, nr - nl, nb - nt, widget) || a.looks.on("widgetOverlap"))) {
                        l = nl
                        t = nt
                        r = nr
                        b = nb
                        invalidate()
                        // Laid out at each new size, the widget tells its app, which redraws it for that size (#121).
                        widget.layoutParams = CellLayout.CellParams(l, t, r - l, b - t)
                    }
                }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> edge = -1
        }
        return true
    }
}
