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
 * The edges of a widget from [start] to [end] on one axis that a touch at [at] grabs: `1` start, `2` end, `0` neither.
 * [band] px reach outside, but at most a third of the widget inside, so a small one keeps a middle for its other axis.
 */
fun resizeEdge(at: Float, start: Float, end: Float, band: Float): Int {
    val inside = minOf(band, (end - start) / 3)
    return when (at) {
        in start - band..start + inside -> 1
        in end - inside..end + band -> 2
        else -> 0
    }
}

/**
 * Computes candidate `(l, t, r, b)` bounds for a resize drag with [edgeMask] (`1`=left, `2`=top, `4`=right, `8`=bottom)
 * at grid coordinates `([cx], [cy])`, honoring [transposed] (vertical landscape dock) and [mirrored] (RTL), and falling
 * back to single-axis progress during a corner drag when only one axis hits an obstacle.
 */
fun resolveResizeBounds(
    l: Int,
    t: Int,
    r: Int,
    b: Int,
    cx: Int,
    cy: Int,
    edgeMask: Int,
    minW: Int,
    minH: Int,
    cols: Int,
    rows: Int,
    transposed: Boolean,
    mirrored: Boolean,
    canPlace: (nl: Int, nt: Int, nw: Int, nh: Int) -> Boolean,
): IntArray? {
    var nl = l
    var nt = t
    var nr = r
    var nb = b
    if (transposed) {
        if (edgeMask and 2 != 0) nl = cx.coerceIn(0, r - minW)
        if (edgeMask and 8 != 0) nr = cx.coerceIn(l + minW, cols)
        if (edgeMask and 1 != 0) nt = cy.coerceIn(0, b - minH)
        if (edgeMask and 4 != 0) nb = cy.coerceIn(t + minH, rows)
    } else {
        val leftBit = if (mirrored) 4 else 1
        val rightBit = if (mirrored) 1 else 4
        if (edgeMask and leftBit != 0) nl = cx.coerceIn(0, r - minW)
        if (edgeMask and 2 != 0) nt = cy.coerceIn(0, b - minH)
        if (edgeMask and rightBit != 0) nr = cx.coerceIn(l + minW, cols)
        if (edgeMask and 8 != 0) nb = cy.coerceIn(t + minH, rows)
    }
    val xMoved = nl != l || nr != r
    val yMoved = nt != t || nb != b
    if (!xMoved && !yMoved) return null
    if (canPlace(nl, nt, nr - nl, nb - nt)) return intArrayOf(nl, nt, nr, nb)
    if (xMoved && yMoved) {
        if (canPlace(nl, t, nr - nl, b - t)) return intArrayOf(nl, t, nr, b)
        if (canPlace(l, nt, r - l, nb - nt)) return intArrayOf(l, nt, r, nb)
    }
    return null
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
            if (n == item) frame.restore()
            else {
                var saved = false
                editItems { list ->
                    val i = list.indexOf(item)
                    if (i >= 0) {
                        list[i] = n
                        saved = true
                    }
                }
                if (!saved) frame.restore() // the live preview, undone
            }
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

    // Bitmask of dragged visual edges: 1=left, 2=top, 4=right, 8=bottom. Allows both full-edge and 2-axis corner drags.
    private var edgeMask = 0

    init {
        contentDescription = a.getString(dev.vulcanlauncher.R.string.resize)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        accessibilityDelegate =
            object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: android.view.accessibility.AccessibilityNodeInfo,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    val allowHorizontal = if (cell.transposed) cell.rows > 1 else cell.cols > 1
                    val allowVertical = if (cell.transposed) cell.cols > 1 else cell.rows > 1
                    if (allowHorizontal) {
                        info.addAction(
                            android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                                dev.vulcanlauncher.R.id.action_move_right,
                                host.context.getString(dev.vulcanlauncher.R.string.move_right),
                            ),
                        )
                        info.addAction(
                            android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                                dev.vulcanlauncher.R.id.action_move_left,
                                host.context.getString(dev.vulcanlauncher.R.string.move_left),
                            ),
                        )
                    }
                    if (allowVertical) {
                        info.addAction(
                            android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                                dev.vulcanlauncher.R.id.action_move_down,
                                host.context.getString(dev.vulcanlauncher.R.string.move_down),
                            ),
                        )
                        info.addAction(
                            android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                                dev.vulcanlauncher.R.id.action_move_up,
                                host.context.getString(dev.vulcanlauncher.R.string.move_up),
                            ),
                        )
                    }
                }

                override fun performAccessibilityAction(
                    host: View,
                    action: Int,
                    args: android.os.Bundle?,
                ): Boolean {
                    val step = if (cell.rows <= 1) 1 else a.sub
                    var nl = l
                    var nr = r
                    var nb = b
                    if (cell.transposed) {
                        when (action) {
                            dev.vulcanlauncher.R.id.action_move_down -> nr = (r + step).coerceIn(l + minW, cell.cols)
                            dev.vulcanlauncher.R.id.action_move_up -> nr = (r - step).coerceIn(l + minW, cell.cols)
                            dev.vulcanlauncher.R.id.action_move_right -> nb = (b + step).coerceIn(t + minH, cell.rows)
                            dev.vulcanlauncher.R.id.action_move_left -> nb = (b - step).coerceIn(t + minH, cell.rows)
                            else -> return super.performAccessibilityAction(host, action, args)
                        }
                    } else {
                        // RTL mirrors the grid's columns: the visual right edge is the grid's left one.
                        val mirrored = cell.mirrored
                        when (action) {
                            dev.vulcanlauncher.R.id.action_move_right ->
                                if (mirrored) nl = (l - step).coerceIn(0, r - minW)
                                else nr = (r + step).coerceIn(l + minW, cell.cols)
                            dev.vulcanlauncher.R.id.action_move_left ->
                                if (mirrored) nl = (l + step).coerceIn(0, r - minW)
                                else nr = (r - step).coerceIn(l + minW, cell.cols)
                            dev.vulcanlauncher.R.id.action_move_down -> nb = (b + step).coerceIn(t + minH, cell.rows)
                            dev.vulcanlauncher.R.id.action_move_up -> nb = (b - step).coerceIn(t + minH, cell.rows)
                            else -> return super.performAccessibilityAction(host, action, args)
                        }
                    }
                    if (
                        (nl != l || nr != r || nb != b) &&
                            (cell.isFree(nl, t, nr - nl, nb - t, widget) || a.looks.on("widgetOverlap"))
                    ) {
                        l = nl
                        r = nr
                        b = nb
                        invalidate()
                        widget.layoutParams = CellLayout.CellParams(l, t, r - l, b - t)
                    }
                    return true
                }
            }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val rc = rect()
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val band = 28 * a.dp
                val allowHorizontal = if (cell.transposed) cell.rows > 1 else cell.cols > 1
                val allowVertical = if (cell.transposed) cell.cols > 1 else cell.rows > 1
                val nearX = ev.x >= rc.left - band && ev.x <= rc.right + band
                val nearY = ev.y >= rc.top - band && ev.y <= rc.bottom + band
                var mask = 0
                if (allowHorizontal && nearY)
                    when (resizeEdge(ev.x, rc.left, rc.right, band)) {
                        1 -> mask = mask or 1
                        2 -> mask = mask or 4
                    }
                if (allowVertical && nearX)
                    when (resizeEdge(ev.y, rc.top, rc.bottom, band)) {
                        1 -> mask = mask or 2
                        2 -> mask = mask or 8
                    }
                edgeMask = mask
                if (edgeMask == 0 && !rc.contains(ev.x, ev.y)) a.closeOverlay()
            }
            MotionEvent.ACTION_MOVE ->
                if (edgeMask != 0 && cell.cellW > 0 && cell.cellH > 0) {
                    val (ox, oy) = cellOrigin()
                    val (gx, gy) = cell.toGrid(ev.x - ox, ev.y - oy)
                    val overlapOk = a.looks.on("widgetOverlap")
                    val next =
                        resolveResizeBounds(
                            l,
                            t,
                            r,
                            b,
                            gx.roundToInt(),
                            gy.roundToInt(),
                            edgeMask,
                            minW,
                            minH,
                            cell.cols,
                            cell.rows,
                            cell.transposed,
                            cell.mirrored,
                        ) { nl, nt, nw, nh ->
                            overlapOk || cell.isFree(nl, nt, nw, nh, widget)
                        }
                    if (next != null) {
                        l = next[0]
                        t = next[1]
                        r = next[2]
                        b = next[3]
                        invalidate()
                        // Laid out at each new size, the widget tells its app, which redraws it for that size (#121).
                        widget.layoutParams = CellLayout.CellParams(l, t, r - l, b - t)
                    }
                }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> edgeMask = 0
        }
        return true
    }
}
