package dev.vulcanlauncher.home

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.isDock
import dev.vulcanlauncher.ui.onColor
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Keeps a resize handle circle of [radius] fully inside safe bounds `[minX, maxX] × [minY, maxY]` (defaulting to the
 * full [width] × [height] view) when a widget sits at an edge or behind system bars (#71, #211).
 */
fun clampResizeHandle(
    x: Float,
    y: Float,
    radius: Float,
    width: Float,
    height: Float,
    minX: Float = 0f,
    minY: Float = 0f,
    maxX: Float = width,
    maxY: Float = height,
): Pair<Float, Float> {
    val loX = minX + radius
    val hiX = maxX - radius
    val loY = minY + radius
    val hiY = maxY - radius
    val cx = if (hiX >= loX) x.coerceIn(loX, hiX) else (minX + maxX) / 2f
    val cy = if (hiY >= loY) y.coerceIn(loY, hiY) else (minY + maxY) / 2f
    return cx to cy
}

/**
 * Insets a resize frame rectangle only where an edge lies within [pad] of the safe bounds `[minX, maxX] × [minY, maxY]`
 * so strokes don't clip or draw behind system bars (#71, #211).
 */
fun insetResizeEdges(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    pad: Float,
    width: Float,
    height: Float,
    minX: Float = 0f,
    minY: Float = 0f,
    maxX: Float = width,
    maxY: Float = height,
): FloatArray {
    val loX = minX + pad
    val hiX = maxX - pad
    val loY = minY + pad
    val hiY = maxY - pad
    val l = if (hiX > loX) left.coerceIn(loX, hiX) else left
    val t = if (hiY > loY) top.coerceIn(loY, hiY) else top
    val r = if (hiX > loX) right.coerceIn(loX, hiX) else right
    val b = if (hiY > loY) bottom.coerceIn(loY, hiY) else bottom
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
 * Resolves the dragged visual edge bitmask (`1`=left, `2`=top, `4`=right, `8`=bottom) for a touch at ([x], [y]). When a
 * handle was clamped inward (e.g. a narrow widget touching an edge), tapping the drawn clamped handle selects that
 * handle's edge instead of falling into the unclamped middle gap (#70).
 */
internal fun resizeEdgeMask(
    x: Float,
    y: Float,
    drawRc: RectF,
    drawnHandles: List<Pair<Int, Pair<Float, Float>>>,
    nominalHandles: List<Pair<Int, Pair<Float, Float>>>,
    band: Float,
    handleHitR: Float,
    allowHorizontal: Boolean,
    allowVertical: Boolean,
): Int {
    var nearestBit = 0
    var nearestDist = Float.MAX_VALUE
    var nearestClamped = false
    for (i in drawnHandles.indices) {
        val (bit, pos) = drawnHandles[i]
        val (_, nom) = nominalHandles[i]
        val d = hypot(x - pos.first, y - pos.second)
        if (d < nearestDist) {
            nearestDist = d
            nearestBit = bit
            nearestClamped = abs(pos.first - nom.first) > 0.5f || abs(pos.second - nom.second) > 0.5f
        }
    }
    if (nearestBit != 0 && nearestClamped && nearestDist <= handleHitR) return nearestBit

    val nearX = x >= drawRc.left - band && x <= drawRc.right + band
    val nearY = y >= drawRc.top - band && y <= drawRc.bottom + band
    var mask = 0
    if (allowHorizontal && nearY)
        when (resizeEdge(x, drawRc.left, drawRc.right, band)) {
            1 -> mask = mask or 1
            2 -> mask = mask or 4
        }
    if (allowVertical && nearX)
        when (resizeEdge(y, drawRc.top, drawRc.bottom, band)) {
            1 -> mask = mask or 2
            2 -> mask = mask or 8
        }
    if (mask == 0 && nearestBit != 0 && nearestDist <= maxOf(handleHitR, band)) return nearestBit
    return mask
}

/**
 * Computes system back-gesture exclusion rects covering the full draggable left/right edges of [drawRc] so edge drags
 * win over Android's edge Back gesture (#72). When [exemptFromCap] is false (not default home), each vertical edge
 * strip stays within [capPx] (Android's 200 dp per-edge limit), prioritizing the midpoint handle and top/bottom edges.
 */
internal fun resizeExclusionRects(
    drawRc: RectF,
    drawnHandles: List<Pair<Int, Pair<Float, Float>>>,
    reach: Int,
    width: Int,
    height: Int,
    capPx: Int,
    exemptFromCap: Boolean,
    allowHorizontal: Boolean,
): List<Rect> {
    if (width <= 0 || height <= 0) return emptyList()
    val out = ArrayList<Rect>(8)
    fun clampedRect(l: Int, t: Int, r: Int, b: Int): Rect? {
        val cl = l.coerceIn(0, width)
        val ct = t.coerceIn(0, height)
        val cr = r.coerceIn(cl, width)
        val cb = b.coerceIn(ct, height)
        return if (cr > cl && cb > ct) Rect(cl, ct, cr, cb) else null
    }
    fun addVerticalEdge(edgeX: Float, handleY: Float) {
        val xL = (edgeX - reach).roundToInt()
        val xR = (edgeX + reach).roundToInt()
        val yTop = (drawRc.top - reach).roundToInt().coerceIn(0, height)
        val yBot = (drawRc.bottom + reach).roundToInt().coerceIn(yTop, height)
        val span = yBot - yTop
        if (span <= 0) return
        if (exemptFromCap || span <= capPx) {
            clampedRect(xL, yTop, xR, yBot)?.let(out::add)
        } else {
            val cornerH = minOf(capPx / 4, 2 * reach).coerceAtLeast(1)
            val midH = (capPx - 2 * cornerH).coerceAtLeast(1)
            val topEnd = (yTop + cornerH).coerceAtMost(yBot)
            val botStart = (yBot - cornerH).coerceAtLeast(topEnd)
            val midTop = (handleY.roundToInt() - midH / 2).coerceIn(topEnd, (botStart - midH).coerceAtLeast(topEnd))
            val midBot = (midTop + midH).coerceAtMost(botStart)
            clampedRect(xL, yTop, xR, topEnd)?.let(out::add)
            if (midBot > midTop) clampedRect(xL, midTop, xR, midBot)?.let(out::add)
            clampedRect(xL, botStart, xR, yBot)?.let(out::add)
        }
    }
    if (allowHorizontal) {
        val leftHandleY = drawnHandles.firstOrNull { it.first == 1 }?.second?.second ?: drawRc.centerY()
        val rightHandleY = drawnHandles.firstOrNull { it.first == 4 }?.second?.second ?: drawRc.centerY()
        addVerticalEdge(drawRc.left, leftHandleY)
        addVerticalEdge(drawRc.right, rightHandleY)
    }
    for ((bit, pos) in drawnHandles) {
        if (allowHorizontal && (bit == 1 || bit == 4)) continue
        val (hx, hy) = pos
        val rect =
            clampedRect(
                hx.roundToInt() - reach,
                hy.roundToInt() - reach,
                hx.roundToInt() + reach,
                hy.roundToInt() + reach,
            )
        if (rect != null && out.none { it.contains(rect) }) out += rect
    }
    return out
}

/**
 * Computes candidate `(l, t, r, b)` bounds for a resize drag with [edgeMask] (`1`=left, `2`=top, `4`=right, `8`=bottom)
 * at grid coordinates `([cx], [cy])`, honoring [transposed] (vertical landscape dock), [mirrored] (RTL), and optional
 * provider maximum spans ([maxW], [maxH]) (#212), and falling back to single-axis progress during a corner drag when
 * only one axis hits an obstacle.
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
    maxW: Int = cols,
    maxH: Int = rows,
    canPlace: (nl: Int, nt: Int, nw: Int, nh: Int) -> Boolean,
): IntArray? {
    val effMinW = minW.coerceIn(1, maxOf(1, cols))
    val effMinH = minH.coerceIn(1, maxOf(1, rows))
    val capW = maxOf(effMinW, maxW, r - l).coerceAtMost(maxOf(effMinW, cols))
    val capH = maxOf(effMinH, maxH, b - t).coerceAtMost(maxOf(effMinH, rows))
    var nl = l
    var nt = t
    var nr = r
    var nb = b
    if (transposed) {
        if (edgeMask and 2 != 0) nl = cx.coerceIn(maxOf(0, r - capW), r - effMinW)
        if (edgeMask and 8 != 0) nr = cx.coerceIn(l + effMinW, minOf(cols, l + capW))
        if (edgeMask and 1 != 0) nt = cy.coerceIn(maxOf(0, b - capH), b - effMinH)
        if (edgeMask and 4 != 0) nb = cy.coerceIn(t + effMinH, minOf(rows, t + capH))
    } else {
        val leftBit = if (mirrored) 4 else 1
        val rightBit = if (mirrored) 1 else 4
        if (edgeMask and leftBit != 0) nl = cx.coerceIn(maxOf(0, r - capW), r - effMinW)
        if (edgeMask and 2 != 0) nt = cy.coerceIn(maxOf(0, b - capH), b - effMinH)
        if (edgeMask and rightBit != 0) nr = cx.coerceIn(l + effMinW, minOf(cols, l + capW))
        if (edgeMask and 8 != 0) nb = cy.coerceIn(t + effMinH, minOf(rows, t + capH))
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
fun MainActivity.showResize(
    cell: CellLayout,
    item: Item,
    v: View,
    minW: Int,
    minH: Int,
    maxW: Int = cell.cols,
    maxH: Int = cell.rows,
) {
    val frame = ResizeFrame(this, cell, item, v, minW, minH, maxW, maxH)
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
            val fitsGrid = n.x >= 0 && n.y >= 0 && n.x + n.w <= cell.cols && n.y + n.h <= cell.rows
            val overlapOk = looks.on("widgetOverlap")
            val canSave = fitsGrid && (overlapOk || cell.isFree(n.x, n.y, n.w, n.h, ignore = frame.currentWidget()))
            if (n == item || !canSave) frame.restore()
            else {
                var saved = false
                editItems { list ->
                    val i = list.indexOf(item)
                    val freeInList =
                        overlapOk ||
                            list.indices.none { j ->
                                j != i &&
                                    list[j].page == n.page &&
                                    overlaps(n.x, n.y, n.w, n.h, list[j].x, list[j].y, list[j].w, list[j].h)
                            }
                    if (i >= 0 && freeInList) {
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
    private val maxW: Int = cell.cols,
    private val maxH: Int = cell.rows,
) : View(a) {
    fun currentWidget(): View = widget

    fun rebind(v: View) {
        widget = v
        widget.layoutParams = CellLayout.CellParams(l, t, r - l, b - t)
    }

    fun restore() {
        widget.layoutParams = CellLayout.CellParams(item.x, item.y, item.w, item.h)
    }

    private fun revertToItem() {
        l = item.x
        t = item.y
        r = item.x + item.w
        b = item.y + item.h
        restore()
        updateDescription()
        invalidate()
    }

    private var l = item.x
    private var t = item.y
    private var r = item.x + item.w
    private var b = item.y + item.h
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 3 * a.dp }
    private val origin = IntArray(2)
    private val providerMaxPxW: Int?
    private val providerMaxPxH: Int?

    fun result() = item.copy(x = l, y = t, w = r - l, h = b - t)

    private fun effectiveMaxSpan(): Pair<Int, Int> {
        var mw = maxW.coerceIn(minW, cell.cols)
        var mh = maxH.coerceIn(minH, cell.rows)
        val maxForW = if (cell.transposed) providerMaxPxH else providerMaxPxW
        val maxForH = if (cell.transposed) providerMaxPxW else providerMaxPxH
        if (maxForW != null && cell.cellW > 0) mw = minOf(mw, maxOf(minW, maxForW / cell.cellW))
        if (maxForH != null && cell.cellH > 0) mh = minOf(mh, maxOf(minH, maxForH / cell.cellH))
        return mw to mh
    }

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

    /** Safe bounds inside system-bar insets so strokes and handles never sit under status or nav bars (#71, #211). */
    private fun safeBounds(): FloatArray {
        val minX = a.insets.left.toFloat().coerceIn(0f, width.toFloat())
        val minY = a.insets.top.toFloat().coerceIn(0f, height.toFloat())
        val maxX = (width - a.insets.right).toFloat().coerceIn(minX, width.toFloat())
        val maxY = (height - a.insets.bottom).toFloat().coerceIn(minY, height.toFloat())
        return floatArrayOf(minX, minY, maxX, maxY)
    }

    /**
     * Visual edge bits (`1`=left, `2`=top, `4`=right, `8`=bottom) and their nominal midpoint positions on [rc]. In a
     * 1-row dock, only the grid's x handles apply (#146).
     */
    private fun handles(rc: RectF): List<Pair<Int, Pair<Float, Float>>> {
        val side = cell.transposed
        val all =
            listOf(
                (if (side) 2 else 1) to if (side) rc.centerX() to rc.top else rc.left to rc.centerY(),
                (if (side) 1 else 2) to if (side) rc.left to rc.centerY() else rc.centerX() to rc.top,
                (if (side) 8 else 4) to if (side) rc.centerX() to rc.bottom else rc.right to rc.centerY(),
                (if (side) 4 else 8) to if (side) rc.right to rc.centerY() else rc.centerX() to rc.bottom,
            )
        return if (cell.rows <= 1) listOf(all[0], all[2]) else all
    }

    private fun drawGeometry(
        rc: RectF,
    ): Triple<RectF, List<Pair<Int, Pair<Float, Float>>>, List<Pair<Int, Pair<Float, Float>>>> {
        val safe = safeBounds()
        val strokePad = 3f * a.dp
        val e =
            insetResizeEdges(
                rc.left,
                rc.top,
                rc.right,
                rc.bottom,
                strokePad,
                width.toFloat(),
                height.toFloat(),
                safe[0],
                safe[1],
                safe[2],
                safe[3],
            )
        val drawRc = RectF(e[0], e[1], e[2], e[3])
        val haloR = 10.5f * a.dp
        val nominal = handles(drawRc)
        val clamped = nominal.map { (bit, p) ->
            bit to
                clampResizeHandle(
                    p.first,
                    p.second,
                    haloR,
                    width.toFloat(),
                    height.toFloat(),
                    safe[0],
                    safe[1],
                    safe[2],
                    safe[3],
                )
        }
        return Triple(drawRc, clamped, nominal)
    }

    override fun onDraw(canvas: Canvas) {
        val rc = rect()
        val halo = onColor(a.accent) and 0xFFFFFF or 0xD9000000.toInt()
        val (drawRc, drawnHandles, _) = drawGeometry(rc)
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
        drawnHandles.forEach { (_, pos) ->
            paint.color = halo
            canvas.drawCircle(pos.first, pos.second, haloR, paint)
            paint.color = a.accent
            canvas.drawCircle(pos.first, pos.second, fillR, paint)
        }
        // Protect the full vertical resize edges from Android's back gesture (#72, #127). Set only on change.
        if (Build.VERSION.SDK_INT >= 29) {
            val reach = (32 * a.dp).toInt()
            val capPx = (200 * a.dp).toInt()
            val exempt = (a.root as? HomeRoot)?.defaultHome == true
            val allowHorizontal = if (cell.transposed) cell.rows > 1 else cell.cols > 1
            val rects = resizeExclusionRects(drawRc, drawnHandles, reach, width, height, capPx, exempt, allowHorizontal)
            if (rects != systemGestureExclusionRects) systemGestureExclusionRects = rects
        }
    }

    // Bitmask of dragged visual edges: 1=left, 2=top, 4=right, 8=bottom. Allows both full-edge and 2-axis corner drags.
    private var edgeMask = 0
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    private fun sizeLabel(): String {
        val unit = if (isDock(item.page)) 1 else a.sub
        return "${cellCount(r - l, unit)} × ${cellCount(b - t, unit)}"
    }

    private fun updateDescription() {
        contentDescription = "${a.getString(R.string.resize)}, ${sizeLabel()}"
    }

    /**
     * Resizes by one visual step in ([dx], [dy]) for keyboard/D-pad and accessibility actions (#78). When
     * [moveNearEdge] is false (default), adjusts the far edge (right/bottom) and falls back to expanding the near edge
     * (left/top) when growing against a grid boundary. Returns true only when the bounds actually changed.
     */
    private fun stepResize(dx: Int, dy: Int, moveNearEdge: Boolean = false): Boolean {
        val step = if (cell.rows <= 1) 1 else a.sub
        val (mw, mh) = effectiveMaxSpan()
        val capW = maxOf(minW, mw, r - l).coerceAtMost(cell.cols)
        val capH = maxOf(minH, mh, b - t).coerceAtMost(cell.rows)
        val overlapOk = a.looks.on("widgetOverlap")
        fun tryApply(nl: Int, nt: Int, nr: Int, nb: Int): Boolean {
            if (nl == l && nt == t && nr == r && nb == b) return false
            if (nl < 0 || nt < 0 || nr > cell.cols || nb > cell.rows) return false
            val nw = nr - nl
            val nh = nb - nt
            if (nw < minW || nh < minH || nw > capW || nh > capH) return false
            if (!overlapOk && !cell.isFree(nl, nt, nw, nh, widget)) return false
            l = nl
            t = nt
            r = nr
            b = nb
            updateDescription()
            invalidate()
            widget.layoutParams = CellLayout.CellParams(l, t, r - l, b - t)
            announceForAccessibility(sizeLabel())
            return true
        }
        val candidates = ArrayList<IntArray>(2)
        if (cell.transposed) {
            if (dy != 0) {
                val d = dy * step
                if (moveNearEdge) candidates += intArrayOf((l + d).coerceIn(maxOf(0, r - capW), r - minW), t, r, b)
                else {
                    candidates += intArrayOf(l, t, (r + d).coerceIn(l + minW, minOf(cell.cols, l + capW)), b)
                    if (d > 0) candidates += intArrayOf((l - d).coerceIn(maxOf(0, r - capW), r - minW), t, r, b)
                }
            }
            if (dx != 0) {
                val d = dx * step
                if (moveNearEdge) candidates += intArrayOf(l, (t + d).coerceIn(maxOf(0, b - capH), b - minH), r, b)
                else {
                    candidates += intArrayOf(l, t, r, (b + d).coerceIn(t + minH, minOf(cell.rows, t + capH)))
                    if (d > 0) candidates += intArrayOf(l, (t - d).coerceIn(maxOf(0, b - capH), b - minH), r, b)
                }
            }
        } else {
            val mirrored = cell.mirrored
            if (dx != 0) {
                val d = dx * step
                if (mirrored) {
                    if (moveNearEdge)
                        candidates += intArrayOf(l, t, (r - d).coerceIn(l + minW, minOf(cell.cols, l + capW)), b)
                    else {
                        candidates += intArrayOf((l - d).coerceIn(maxOf(0, r - capW), r - minW), t, r, b)
                        if (d > 0)
                            candidates += intArrayOf(l, t, (r + d).coerceIn(l + minW, minOf(cell.cols, l + capW)), b)
                    }
                } else {
                    if (moveNearEdge) candidates += intArrayOf((l + d).coerceIn(maxOf(0, r - capW), r - minW), t, r, b)
                    else {
                        candidates += intArrayOf(l, t, (r + d).coerceIn(l + minW, minOf(cell.cols, l + capW)), b)
                        if (d > 0) candidates += intArrayOf((l - d).coerceIn(maxOf(0, r - capW), r - minW), t, r, b)
                    }
                }
            }
            if (dy != 0) {
                val d = dy * step
                if (moveNearEdge) candidates += intArrayOf(l, (t + d).coerceIn(maxOf(0, b - capH), b - minH), r, b)
                else {
                    candidates += intArrayOf(l, t, r, (b + d).coerceIn(t + minH, minOf(cell.rows, t + capH)))
                    if (d > 0) candidates += intArrayOf(l, (t - d).coerceIn(maxOf(0, b - capH), b - minH), r, b)
                }
            }
        }
        return candidates.any { c -> tryApply(c[0], c[1], c[2], c[3]) }
    }

    init {
        if (Build.VERSION.SDK_INT >= 31 && item.isWidget) {
            val infos = item.widgetIds.mapNotNull { id -> runCatching { a.awm.getAppWidgetInfo(id) }.getOrNull() }
            providerMaxPxW = infos.map { it.maxResizeWidth }.filter { it > 0 }.minOrNull()
            providerMaxPxH = infos.map { it.maxResizeHeight }.filter { it > 0 }.minOrNull()
        } else {
            providerMaxPxW = null
            providerMaxPxH = null
        }
        isFocusable = true
        isFocusableInTouchMode = true
        updateDescription()
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        accessibilityDelegate =
            object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.contentDescription = contentDescription
                    val prefix = host.context.getString(R.string.resize)
                    val allowHorizontal = if (cell.transposed) cell.rows > 1 else cell.cols > 1
                    val allowVertical = if (cell.transposed) cell.cols > 1 else cell.rows > 1
                    if (allowHorizontal) {
                        info.addAction(
                            AccessibilityNodeInfo.AccessibilityAction(
                                R.id.action_move_right,
                                "$prefix: ${host.context.getString(R.string.move_right)}",
                            ),
                        )
                        info.addAction(
                            AccessibilityNodeInfo.AccessibilityAction(
                                R.id.action_move_left,
                                "$prefix: ${host.context.getString(R.string.move_left)}",
                            ),
                        )
                    }
                    if (allowVertical) {
                        info.addAction(
                            AccessibilityNodeInfo.AccessibilityAction(
                                R.id.action_move_down,
                                "$prefix: ${host.context.getString(R.string.move_down)}",
                            ),
                        )
                        info.addAction(
                            AccessibilityNodeInfo.AccessibilityAction(
                                R.id.action_move_up,
                                "$prefix: ${host.context.getString(R.string.move_up)}",
                            ),
                        )
                    }
                }

                override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean =
                    when (action) {
                        R.id.action_move_right -> stepResize(dx = 1, dy = 0)
                        R.id.action_move_left -> stepResize(dx = -1, dy = 0)
                        R.id.action_move_down -> stepResize(dx = 0, dy = 1)
                        R.id.action_move_up -> stepResize(dx = 0, dy = -1)
                        else -> super.performAccessibilityAction(host, action, args)
                    }
            }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestFocus()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val near = event.isShiftPressed
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                stepResize(dx = 1, dy = 0, moveNearEdge = near)
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                stepResize(dx = -1, dy = 0, moveNearEdge = near)
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                stepResize(dx = 0, dy = 1, moveNearEdge = near)
                true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                stepResize(dx = 0, dy = -1, moveNearEdge = near)
                true
            }
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_SPACE -> {
                a.closeOverlay()
                true
            }
            KeyEvent.KEYCODE_ESCAPE -> {
                revertToItem()
                a.closeOverlay()
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val rc = rect()
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = ev.getPointerId(0)
                val band = 28 * a.dp
                val handleHitR = 10.5f * a.dp + 8f * a.dp
                val allowHorizontal = if (cell.transposed) cell.rows > 1 else cell.cols > 1
                val allowVertical = if (cell.transposed) cell.cols > 1 else cell.rows > 1
                val (drawRc, drawnHandles, nominalHandles) = drawGeometry(rc)
                edgeMask =
                    resizeEdgeMask(
                        ev.x,
                        ev.y,
                        drawRc,
                        drawnHandles,
                        nominalHandles,
                        band,
                        handleHitR,
                        allowHorizontal,
                        allowVertical,
                    )
                if (edgeMask == 0 && !rc.contains(ev.x, ev.y) && !drawRc.contains(ev.x, ev.y)) a.closeOverlay()
            }
            MotionEvent.ACTION_MOVE -> {
                val idx = ev.findPointerIndex(activePointerId)
                if (idx >= 0 && edgeMask != 0 && cell.cellW > 0 && cell.cellH > 0) {
                    val (ox, oy) = cellOrigin()
                    val (gx, gy) = cell.toGrid(ev.getX(idx) - ox, ev.getY(idx) - oy)
                    val overlapOk = a.looks.on("widgetOverlap")
                    val (mw, mh) = effectiveMaxSpan()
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
                            mw,
                            mh,
                        ) { nl, nt, nw, nh ->
                            overlapOk || cell.isFree(nl, nt, nw, nh, widget)
                        }
                    if (next != null) {
                        l = next[0]
                        t = next[1]
                        r = next[2]
                        b = next[3]
                        updateDescription()
                        invalidate()
                        // Laid out at each new size, the widget tells its app, which redraws it for that size (#121).
                        widget.layoutParams = CellLayout.CellParams(l, t, r - l, b - t)
                    }
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val liftedId = ev.getPointerId(ev.actionIndex)
                if (liftedId == activePointerId) {
                    // Active resizing finger lifted: stop dragging instead of jumping to another pointer (#75).
                    edgeMask = 0
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                }
            }
            MotionEvent.ACTION_UP -> {
                edgeMask = 0
                activePointerId = MotionEvent.INVALID_POINTER_ID
            }
            MotionEvent.ACTION_CANCEL -> {
                val wasDragging = edgeMask != 0
                edgeMask = 0
                activePointerId = MotionEvent.INVALID_POINTER_ID
                // Never commit an interrupted drag when HOME/BACK/rebuild/screen-off cancels the touch (#73).
                if (wasDragging) revertToItem()
            }
        }
        return true
    }
}
