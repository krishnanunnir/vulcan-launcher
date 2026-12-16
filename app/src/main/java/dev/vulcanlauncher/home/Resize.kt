package dev.vulcanlauncher.home

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.ui.onColor
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Keeps a resize handle circle of [radius] fully inside a [width] × [height] view when a widget sits at the edge. */
fun clampResizeHandle(x: Float, y: Float, radius: Float, width: Float, height: Float): Pair<Float, Float> {
    val cx = if (width >= 2f * radius) x.coerceIn(radius, width - radius) else width / 2f
    val cy = if (height >= 2f * radius) y.coerceIn(radius, height - radius) else height / 2f
    return cx to cy
}

/**
 * Insets a resize frame rectangle only where an edge lies within [pad] of the view's boundary so strokes don't clip.
 */
fun insetResizeEdges(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    pad: Float,
    width: Float,
    height: Float,
): FloatArray {
    val l = if (width > 2f * pad) left.coerceAtLeast(pad) else left
    val t = if (height > 2f * pad) top.coerceAtLeast(pad) else top
    val r = if (width > 2f * pad) right.coerceAtMost(width - pad) else right
    val b = if (height > 2f * pad) bottom.coerceAtMost(height - pad) else bottom
    return floatArrayOf(l, t, maxOf(l, r), maxOf(t, b))
}

/**
 * Drag handles on a widget's edges: the widget follows them, and tapping outside keeps the new size. Home stays as it
 * is behind (#121).
 */
fun MainActivity.showResize(cell: CellLayout, item: Item, v: View, minW: Int, minH: Int) {
    val frame = ResizeFrame(this, cell, item, v, minW, minH)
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
        return RectF(cell.cellRect(l, t, r - l, b - t)).apply { offset(ox, oy) }
    }

    /**
     * Edges 0 and 2 start and end the grid's x span, 1 and 3 its y span; the landscape dock is drawn on its side, x top
     * to bottom. In a 1-row dock, only the x handles apply (#146).
     */
    private fun handles(rc: RectF): List<Pair<Int, Pair<Float, Float>>> {
        val side = cell.transposed
        val all =
            listOf(
                0 to if (side) rc.centerX() to rc.top else rc.left to rc.centerY(),
                1 to if (side) rc.left to rc.centerY() else rc.centerX() to rc.top,
                2 to if (side) rc.centerX() to rc.bottom else rc.right to rc.centerY(),
                3 to if (side) rc.right to rc.centerY() else rc.centerX() to rc.bottom,
            )
        return if (cell.rows <= 1) all.filter { it.first % 2 == 0 } else all
    }

    override fun onDraw(canvas: Canvas) {
        val rc = rect()
        val halo = onColor(a.accent) and 0xFFFFFF or 0xD9000000.toInt()
        val strokePad = 3f * a.dp
        val e = insetResizeEdges(rc.left, rc.top, rc.right, rc.bottom, strokePad, width.toFloat(), height.toFloat())
        val drawRc = RectF(e[0], e[1], e[2], e[3])
        // Contrasting outer halo behind the accent frame and handles so both read clearly on dark and light wallpapers.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5.5f * a.dp
        paint.color = halo
        canvas.drawRoundRect(drawRc, 8 * a.dp, 8 * a.dp, paint)
        paint.strokeWidth = 3 * a.dp
        paint.color = a.accent
        canvas.drawRoundRect(drawRc, 8 * a.dp, 8 * a.dp, paint)
        paint.style = Paint.Style.FILL
        val haloR = 10.5f * a.dp
        val fillR = 8.5f * a.dp
        val drawnHandles =
            handles(rc).map { (_, p) -> clampResizeHandle(p.first, p.second, haloR, width.toFloat(), height.toFloat()) }
        drawnHandles.forEach { (hx, hy) ->
            paint.color = halo
            canvas.drawCircle(hx, hy, haloR, paint)
            paint.color = a.accent
            canvas.drawCircle(hx, hy, fillR, paint)
        }
        // A handle by the screen's edge is the frame's, not the back gesture's (#127). Here, not onLayout: resizing
        // moves
        // the handles without a layout. Set only on change, so no work on most frames.
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val reach = (32 * a.dp).toInt()
            val rects = drawnHandles.map { (x, y) ->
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
                val haloR = 10.5f * a.dp
                edge =
                    handles(rc)
                        .firstOrNull { (_, p) ->
                            val (hx, hy) =
                                clampResizeHandle(p.first, p.second, haloR, width.toFloat(), height.toFloat())
                            hypot(ev.x - hx, ev.y - hy) < 32 * a.dp
                        }
                        ?.first ?: -1
                if (edge < 0 && !rc.contains(ev.x, ev.y)) a.closeOverlay()
            }
            MotionEvent.ACTION_MOVE ->
                if (edge >= 0 && cell.cellW > 0 && cell.cellH > 0) {
                    val (ox, oy) = cellOrigin()
                    val (gx, gy) = cell.toGrid(ev.x - ox, ev.y - oy)
                    val cx = gx.roundToInt()
                    val cy = gy.roundToInt()
                    var nl = l
                    var nt = t
                    var nr = r
                    var nb = b
                    // Right to left, the handle drawn on the left moves the grid's end column, the right one its start.
                    when (if (cell.mirrored && edge % 2 == 0) 2 - edge else edge) {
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
