package dev.vulcanlauncher.home

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.dockIndex
import dev.vulcanlauncher.model.isDock

/** Do two cell rectangles share at least one cell? Edges touching is not overlap. */
fun overlaps(ax: Int, ay: Int, aw: Int, ah: Int, bx: Int, by: Int, bw: Int, bh: Int) =
    ax < bx + bw && bx < ax + aw && ay < by + bh && by < ay + ah

/**
 * Whether another item on [item]'s page that shares its cells draws over it (true) or under it (false); null when
 * [item] isn't in [items] or nothing shares its cells (#84). Home draws a page's items in list order, the last on top.
 */
fun drawnUnder(items: List<Item>, item: Item): Boolean? {
    val at = items.indexOf(item)
    if (at < 0) return null
    val sharing =
        items.indices.filter { i ->
            val o = items[i]
            i != at && o.page == item.page && overlaps(item.x, item.y, item.w, item.h, o.x, o.y, o.w, o.h)
        }
    return if (sharing.isEmpty()) null else sharing.any { it > at }
}

/**
 * Pixel coordinate of cell boundary [index] out of [count] across [spanPx] px, distributing integer remainder pixels
 * cleanly so adjacent cells stay flush and the grid fills the full width/height without a dead edge strip (#83).
 */
fun cellEdge(index: Int, count: Int, spanPx: Int): Int =
    if (count <= 0) 0 else ((index.toLong() * spanPx) / count).toInt()

/** [items] with [item] moved last, so it draws over the others ([front]), or first, under them. */
fun restacked(items: List<Item>, item: Item, front: Boolean): List<Item> =
    if (item !in items) items else (items - item).let { if (front) it + item else listOf(item) + it }

/**
 * A grid span set up for portrait, scaled to the screen's current length [now] along that axis ([portrait] is that
 * axis's length in portrait), so landscape cells keep their portrait size instead of stretching.
 */
fun scaleSpan(n: Int, portrait: Int, now: Int) = maxOf(1, Math.round(n * now / portrait.toFloat()))

/**
 * After a grid, page-count or dock change: keeps items that still fit and moves the rest to the first free spot (own
 * page first; dock items try the dock first, then take a [sub]×[sub] home cell). Oversized widgets shrink to the grid.
 */
// ponytail: items with no room anywhere keep their old spot and stay hidden until the grid grows back
fun fitItems(
    items: List<Item>,
    pages: Int,
    cols: Int,
    rows: Int,
    dockCols: Int,
    dockPages: Int = 1,
    sub: Int = 1,
    overlapOk: Boolean = true,
): List<Item> {
    // Items are wellFormed (cells 0 to MAX_CELL, sizes from 1): what was read from outside was checked there.
    fun fits(i: Item) =
        if (isDock(i.page)) dockIndex(i.page) < dockPages && i.x + i.w <= dockCols && i.y == 0
        else i.page in 0 until pages && i.x + i.w <= cols && i.y + i.h <= rows
    // An item hidden by a smaller grid keeps its cells on paper, and one moved since may sit in them: once both fit
    // again
    // they would stack. Unless overlap is the user's choice ([overlapOk]), the bigger one stays and the other moves.
    val kept = ArrayList<Item>()
    if (!overlapOk)
        for (i in items.filter(::fits).sortedByDescending { it.w * it.h }) if (
            kept.none { it.page == i.page && overlaps(i.x, i.y, i.w, i.h, it.x, it.y, it.w, it.h) }
        )
            kept += i
    fun stays(i: Item) = fits(i) && (overlapOk || kept.any { it === i })
    val placed = items.filter(::stays).toMutableList()
    fun free(i: Item) =
        fits(i) && placed.none { it.page == i.page && overlaps(i.x, i.y, i.w, i.h, it.x, it.y, it.w, it.h) }
    for (item in items.filterNot(::stays)) {
        val homeSizes =
            if (isDock(item.page)) homeSpans(item, sub, cols, rows)
            else listOf(item.w.coerceIn(1, cols) to item.h.coerceIn(1, rows))
        val dockW = item.w.coerceIn(1, maxOf(1, dockCols))
        val dockSpots =
            if (isDock(item.page) && dockCols > 0)
                (0 until dockPages).flatMap { p ->
                    (0..dockCols - dockW).map { item.copy(page = -1 - p, x = it, y = 0, w = dockW, h = 1) }
                }
            else emptyList()
        val pageOrder = (listOf(item.page) + (0 until pages)).filter { it in 0 until pages }.distinct()
        val homeSpots =
            homeSizes.asSequence().flatMap { (w, h) ->
                pageOrder.asSequence().flatMap { p ->
                    (0 until rows).asSequence().flatMap { y ->
                        (0 until cols).asSequence().map { x -> item.copy(page = p, x = x, y = y, w = w, h = h) }
                    }
                }
            }
        placed += (dockSpots.asSequence() + homeSpots).firstOrNull(::free) ?: item
    }
    return placed
}

/** First free cell rectangle of size [w]x[h] on [page] (or any page from it onward), or null. */
fun firstFreeSpot(items: List<Item>, pages: Int, cols: Int, rows: Int, w: Int, h: Int, page: Int = 0): Item? {
    if (pages <= 0) return null
    val start = page.coerceIn(0, pages - 1)
    for (p in (start until pages) + (0 until start)) for (y in 0..rows - h) for (x in 0..cols - w) if (
        items.none { it.page == p && overlaps(x, y, w, h, it.x, it.y, it.w, it.h) }
    )
        return Item(p, x, y, w, h)
    return null
}

/**
 * The size in whole cells a widget asks to be placed at (Android 12's targetCellWidth/Height), or null to size it from
 * minWidth/minHeight. Samsung's clock and calendar widgets declare a 0×0 minimum and only this.
 */
fun android.appwidget.AppWidgetProviderInfo.targetCells(): Pair<Int, Int>? =
    if (android.os.Build.VERSION.SDK_INT >= 31 && targetCellWidth > 0 && targetCellHeight > 0)
        targetCellWidth to targetCellHeight
    else null

/** Widget sizes (w to h, in cells) reachable from its top corner at ([x], [y]) inside a [cols]×[rows] grid. */
fun widgetSizes(x: Int, y: Int, minW: Int, minH: Int, cols: Int, rows: Int): List<Pair<Int, Int>> =
    (minH..rows - y).flatMap { hh -> (minW..cols - x).map { ww -> ww to hh } }

/** Deletes home page [page]: its items are dropped and later pages shift left. Returns kept items and dropped ones. */
fun removePage(items: List<Item>, page: Int): Pair<List<Item>, List<Item>> {
    val (gone, kept) = items.partition { it.page == page }
    return kept.map { if (it.page > page) it.copy(page = it.page - 1) else it } to gone
}

/**
 * Launcher3's page rules after a home drag. The empty page added after the last ones for the drag (index [count]) stays
 * only if something landed on it; the page the drag came from ([from]) goes if the drop left it empty. Pages that were
 * already empty stay. Returns the items with pages renumbered, the page count, and the removed page (-1 for none).
 */
fun settlePages(items: List<Item>, count: Int, from: Int?): Triple<List<Item>, Int, Int> {
    val n = if (items.any { it.page == count }) count + 1 else count
    if (from == null || from !in 0 until n || n == 1 || items.any { it.page == from }) return Triple(items, n, -1)
    return Triple(removePage(items, from).first, n - 1, from)
}

/** Moves home page [from] to position [to], shifting the pages between. */
fun movePage(items: List<Item>, from: Int, to: Int): List<Item> = items.map {
    val p = it.page
    when {
        isDock(p) -> it
        p == from -> it.copy(page = to)
        from < to && p in from + 1..to -> it.copy(page = p - 1)
        to < from && p in to until from -> it.copy(page = p + 1)
        else -> it
    }
}

/** Converts home items between normal and subgrid (half-cell) coordinates. [factor] is 2 to enable, -2 to disable. */
fun scaleItems(items: List<Item>, factor: Int): List<Item> {
    if (factor > 0)
        return items.map {
            if (isDock(it.page)) it.copy(homeW = it.homeW * factor, homeH = it.homeH * factor)
            else it.copy(x = it.x * factor, y = it.y * factor, w = it.w * factor, h = it.h * factor)
        }
    val f = -factor
    val out = ArrayList<Item>(items.size)
    for (it in items) {
        if (isDock(it.page)) {
            // Rounded up: a size that was set stays set.
            out += it.copy(homeW = (it.homeW + f - 1) / f, homeH = (it.homeH + f - 1) / f)
            continue
        }
        val (w, h) = maxOf(1, it.w / f) to maxOf(1, it.h / f)
        // Rounding down can stack two items that shared one big cell; one that would rounds up instead. An overlap that
        // was already there (widget overlap) stays, and a spot rounded off the grid is moved by fitItems.
        fun clash(c: Item) =
            out.indices.any { j ->
                val o = out[j]
                val was = items[j]
                o.page == c.page &&
                    overlaps(c.x, c.y, w, h, o.x, o.y, o.w, o.h) &&
                    !overlaps(it.x, it.y, it.w, it.h, was.x, was.y, was.w, was.h)
            }
        val (fx, fy, cx, cy) = listOf(it.x / f, it.y / f, (it.x + f - 1) / f, (it.y + f - 1) / f)
        val spots = listOf(fx to fy, cx to fy, fx to cy, cx to cy).map { (x, y) -> it.copy(x = x, y = y, w = w, h = h) }
        out += spots.firstOrNull { c -> !clash(c) } ?: spots[0]
    }
    return out
}

/**
 * Fixed grid; each child carries its cell rectangle in [CellParams]. [transposed] stands the grid on its side (the
 * landscape dock): cell (x, y) is drawn at column y, row x. [cellW]/[cellH] are always along x/y. The cells split
 * whatever size this view has: home's doesn't follow the keyboard, and a caller whose height does must hold it itself,
 * as the drawer's pages do (#151, DrawerCells.kt).
 */
class CellLayout(context: Context, val cols: Int, val rows: Int, val page: Int, val transposed: Boolean = false) :
    ViewGroup(context) {

    class CellParams(val x: Int, val y: Int, val w: Int, val h: Int) : LayoutParams(0, 0)

    /**
     * Folder-create disc drawn behind the icons while a drag hovers on one: centre and radius (px); radius 0 hides it.
     */
    var ringX = 0f
    var ringY = 0f
    var ringR = 0f
        set(v) {
            field = v
            invalidate()
        }

    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /**
     * Launcher3's drop outline: where a drop would land (grid units, null for nowhere), stroked in [outlineColor]. Each
     * new spot fades in over 500 ms while the last one fades out, so a moving drag leaves a short trail.
     */
    var landing: Rect? = null
        set(v) {
            if (field == v) return
            field = v
            outlines.lastOrNull()?.let { o -> if (o.r != v) o.fade(0f) }
            if (v != null) outlines += Outline(Rect(v)).also { it.fade(1f) }
        }

    var outlineColor = 0
    private val outlinePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 8f
        }
    private val outlines = ArrayList<Outline>()

    private inner class Outline(val r: Rect) {
        var alpha = 0f
        private var anim: ValueAnimator? = null

        fun fade(to: Float) {
            anim?.cancel()
            anim =
                ValueAnimator.ofFloat(alpha, to).apply {
                    duration = 500
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        alpha = it.animatedValue as Float
                        if (alpha == 0f && to == 0f) outlines.remove(this@Outline)
                        invalidate()
                    }
                    start()
                }
        }
    }

    private val tmpRect = RectF()

    /** Where the [w]×[h] span at ([x], [y]) is drawn, in px from this view's corner. Shared: copy it to keep it. */
    fun cellRect(x: Int, y: Int, w: Int, h: Int, inset: Float = 0f): RectF {
        if (transposed)
            tmpRect.set(
                cellEdge(y, rows, width).toFloat(),
                cellEdge(x, cols, height).toFloat(),
                cellEdge(y + h, rows, width).toFloat(),
                cellEdge(x + w, cols, height).toFloat(),
            )
        else {
            val colStart = if (mirrored) cols - x - w else x
            tmpRect.set(
                cellEdge(colStart, cols, width).toFloat(),
                cellEdge(y, rows, height).toFloat(),
                cellEdge(colStart + w, cols, width).toFloat(),
                cellEdge(y + h, rows, height).toFloat(),
            )
        }
        tmpRect.inset(inset, inset)
        return tmpRect
    }

    override fun dispatchDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        for (o in outlines) {
            outlinePaint.color = outlineColor and 0xFFFFFF or ((o.alpha * 255).toInt() shl 24)
            canvas.drawRoundRect(
                cellRect(o.r.left, o.r.top, o.r.width(), o.r.height(), 6 * d),
                16 * d,
                16 * d,
                outlinePaint,
            )
        }
        if (ringR > 0) canvas.drawCircle(ringX, ringY, ringR, ringPaint)
        super.dispatchDraw(canvas)
    }

    val cellW
        get() = (if (transposed) height else width) / cols

    val cellH
        get() = (if (transposed) width else height) / rows

    /** Right to left: column 0 is on the right. Not the transposed dock, which runs top to bottom. */
    val mirrored
        get() = !transposed && layoutDirection == LAYOUT_DIRECTION_RTL

    /** Left edge (px) of a [w]-column span starting at column [x]. */
    fun spanLeft(x: Int, w: Int) = cellEdge(if (mirrored) cols - x - w else x, cols, width)

    /** Grid column under [px] (px from this view's left edge), fractional. */
    fun column(px: Float): Float {
        if (width <= 0) return 0f
        val c = px * cols / width
        return if (mirrored) cols - c else c
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        // Inside a ScrollView the height is unspecified: use the explicit layout height instead.
        val h =
            if (MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED)
                layoutParams?.height?.takeIf { it > 0 } ?: MeasureSpec.getSize(heightSpec)
            else MeasureSpec.getSize(heightSpec)
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            val p = c.layoutParams as CellParams
            val cw: Int
            val ch: Int
            if (transposed) {
                cw = cellEdge(p.y + p.h, rows, w) - cellEdge(p.y, rows, w)
                ch = cellEdge(p.x + p.w, cols, h) - cellEdge(p.x, cols, h)
            } else {
                val colStart = if (mirrored) cols - p.x - p.w else p.x
                cw = cellEdge(colStart + p.w, cols, w) - cellEdge(colStart, cols, w)
                ch = cellEdge(p.y + p.h, rows, h) - cellEdge(p.y, rows, h)
            }
            c.measure(
                MeasureSpec.makeMeasureSpec(cw.coerceAtLeast(0), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(ch.coerceAtLeast(0), MeasureSpec.EXACTLY),
            )
        }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            val p = c.layoutParams as CellParams
            if (transposed) {
                c.layout(
                    cellEdge(p.y, rows, w),
                    cellEdge(p.x, cols, h),
                    cellEdge(p.y + p.h, rows, w),
                    cellEdge(p.x + p.w, cols, h),
                )
            } else {
                val colStart = if (mirrored) cols - p.x - p.w else p.x
                c.layout(
                    cellEdge(colStart, cols, w),
                    cellEdge(p.y, rows, h),
                    cellEdge(colStart + p.w, cols, w),
                    cellEdge(p.y + p.h, rows, h),
                )
            }
        }
    }

    /** Touch point (px, relative to this view) in grid units along x and y. */
    fun toGrid(px: Float, py: Float): Pair<Float, Float> =
        if (transposed) {
            (if (height > 0) py * cols / height else 0f) to (if (width > 0) px * rows / width else 0f)
        } else {
            column(px) to (if (height > 0) py * rows / height else 0f)
        }

    fun cellAt(px: Float, py: Float) =
        toGrid(px, py).let { (gx, gy) ->
            gx.toInt().coerceIn(0, cols - 1) to gy.toInt().coerceIn(0, rows - 1)
        }

    /**
     * Items stored but not drawn (no room after a grid shrink, an app missing for now). Their cells stay taken, so
     * nothing lands under them and overlaps them once they come back.
     */
    var held: () -> List<Item> = { emptyList() }

    /** True when the rectangle is inside the grid and overlaps no child except [ignore], nor a [held] item. */
    fun isFree(x: Int, y: Int, w: Int, h: Int, ignore: View? = null): Boolean {
        if (x < 0 || y < 0 || x + w > cols || y + h > rows) return false
        if (held().any { it.page == page && overlaps(x, y, w, h, it.x, it.y, it.w, it.h) }) return false
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c === ignore) continue
            val p = c.layoutParams as CellParams
            if (overlaps(x, y, w, h, p.x, p.y, p.w, p.h)) return false
        }
        return true
    }

    /** The top-most visible child covering cell ([x], [y]), skipping [ignore], if any. */
    fun viewAt(x: Int, y: Int, ignore: View? = null): View? =
        (childCount - 1 downTo 0).map(::getChildAt).firstOrNull {
            if (it === ignore || it.visibility != View.VISIBLE) false
            else {
                val p = it.layoutParams as CellParams
                overlaps(x, y, 1, 1, p.x, p.y, p.w, p.h)
            }
        }
}
