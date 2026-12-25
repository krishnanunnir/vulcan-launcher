package dev.vulcanlauncher.home

import dev.vulcanlauncher.model.Item
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Normalized rectangle (`0f..1f`) inside Reach Deck's recessed blueprint field. */
data class ReachBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float
        get() = right - left

    val height: Float
        get() = bottom - top

    val cx: Float
        get() = (left + right) * 0.5f

    val cy: Float
        get() = (top + bottom) * 0.5f

    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom
}

/** Semantic role of a mapped item inside Reach Deck. */
enum class ReachSlotKind {
    APP,
    FOLDER,
    WIDGET,
    WIDGET_STACK,
    CLOCK,
    ACTION,
    SHORTCUT,
    ACTIVITY,
}

/** One occupied slot in Reach Deck's miniature map. [id] uniquely identifies the slot within the current view. */
data class ReachSlot(
    val id: Int,
    val item: Item,
    val kind: ReachSlotKind,
    val box: ReachBox,
    val isDock: Boolean = false,
    val zOrder: Int = 0,
)

/** Complete normalized layout for one home page + optional dock inside Reach Deck's blueprint well. */
data class ReachHomeLayout(
    val slots: List<ReachSlot>,
    val gridCols: Int,
    val gridRows: Int,
    val dockCols: Int,
    val homeArea: ReachBox,
    val dockArea: ReachBox?,
    val separatorY: Float?,
)

/** Complete normalized layout for one page of a folder opened inside Reach Deck's blueprint well. */
data class ReachFolderLayout(
    val slots: List<ReachSlot>,
    val cols: Int,
    val rows: Int,
    val page: Int,
    val pageCount: Int,
)

/** Screen-space placement (in `HomeRoot` px) for Reach Deck's housing plate and its recessed well height. */
data class ReachDeckBounds(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val wellHeight: Int,
)

/** Screen-space floating rectangle (px), pure JVM replacement for Android `RectF`. */
data class ReachRect(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** Maximum items shown simultaneously per page when diving into a folder inside Reach Deck. */
const val REACH_FOLDER_PAGE_MAX = 16

/** Classifies [item] for miniature rendering, readout telemetry, and tap/release behaviour. */
fun reachSlotKind(item: Item): ReachSlotKind =
    when {
        item.folder -> ReachSlotKind.FOLDER
        item.isWidget && item.children.isNotEmpty() -> ReachSlotKind.WIDGET_STACK
        item.isWidget || item.isWidgetSlot -> ReachSlotKind.WIDGET
        item.isClock -> ReachSlotKind.CLOCK
        item.isAction -> ReachSlotKind.ACTION
        item.isShortcut -> ReachSlotKind.SHORTCUT
        item.action == "activity" -> ReachSlotKind.ACTIVITY
        else -> ReachSlotKind.APP
    }

/**
 * Maps the current home page's [pageItems] and optional [dockItems] into normalized `0f..1f` coordinates inside Reach
 * Deck's recessed blueprint well. Handles subgrid cells (`cols * sub`, `rows * sub`), multi-cell widgets/clocks, RTL
 * horizontal mirroring (matching `CellLayout`), and an engraved dock divider band when [showDock] is true.
 */
fun layoutHomeSlots(
    pageItems: List<Item>,
    dockItems: List<Item>,
    cols: Int,
    rows: Int,
    sub: Int,
    dockCols: Int,
    showDock: Boolean,
    rtl: Boolean,
    pad: Float = 0.014f,
): ReachHomeLayout {
    val safeCols = cols.coerceAtLeast(1)
    val safeRows = rows.coerceAtLeast(1)
    val safeSub = sub.coerceAtLeast(1)
    val safeDockCols = dockCols.coerceAtLeast(1)
    val totalCols = safeCols * safeSub
    val totalRows = safeRows * safeSub

    val hasDockBand = showDock && safeDockCols > 0
    val dockBand = if (hasDockBand) 0.175f else 0f
    val dockGap = if (hasDockBand) 0.036f else 0f
    val homeBottom = 1f - dockBand - dockGap
    val homeArea = ReachBox(0f, 0f, 1f, homeBottom)
    val separatorY = if (hasDockBand) homeBottom + dockGap * 0.5f else null
    val dockArea = if (hasDockBand) ReachBox(0f, 1f - dockBand, 1f, 1f) else null

    val slots = ArrayList<ReachSlot>(pageItems.size + dockItems.size)
    var nextId = 0

    for ((idx, item) in pageItems.withIndex()) {
        val iw = item.w.coerceIn(1, totalCols)
        val ih = item.h.coerceIn(1, totalRows)
        val ix = item.x.coerceIn(0, totalCols - iw)
        val iy = item.y.coerceIn(0, totalRows - ih)
        val colStart = if (rtl) totalCols - ix - iw else ix

        val rawL = colStart.toFloat() / totalCols
        val rawR = (colStart + iw).toFloat() / totalCols
        val rawT = (iy.toFloat() / totalRows) * homeBottom
        val rawB = ((iy + ih).toFloat() / totalRows) * homeBottom
        val insetX = minOf(pad, (rawR - rawL) * 0.16f)
        val insetY = minOf(pad, (rawB - rawT) * 0.16f)

        slots +=
            ReachSlot(
                id = nextId++,
                item = item,
                kind = reachSlotKind(item),
                box = ReachBox(rawL + insetX, rawT + insetY, rawR - insetX, rawB - insetY),
                isDock = false,
                zOrder = idx,
            )
    }

    if (dockArea != null) {
        val bandTop = dockArea.top
        val bandH = dockArea.height
        for ((idx, item) in dockItems.withIndex()) {
            val iw = item.w.coerceIn(1, safeDockCols)
            val ix = item.x.coerceIn(0, safeDockCols - iw)
            val colStart = if (rtl) safeDockCols - ix - iw else ix

            val rawL = colStart.toFloat() / safeDockCols
            val rawR = (colStart + iw).toFloat() / safeDockCols
            val insetX = minOf(pad, (rawR - rawL) * 0.16f)
            val insetY = minOf(pad * 0.7f, bandH * 0.12f)

            slots +=
                ReachSlot(
                    id = nextId++,
                    item = item,
                    kind = reachSlotKind(item),
                    box = ReachBox(rawL + insetX, bandTop + insetY, rawR - insetX, 1f - insetY),
                    isDock = true,
                    zOrder = pageItems.size + idx,
                )
        }
    }

    return ReachHomeLayout(
        slots = slots,
        gridCols = safeCols,
        gridRows = safeRows,
        dockCols = safeDockCols,
        homeArea = homeArea,
        dockArea = dockArea,
        separatorY = separatorY,
    )
}

/**
 * Lays out a folder's [children] inside Reach Deck's blueprint well in thumb-sized tiles. Large folders (>16 apps)
 * paginate cleanly in 4×4 pages so both tap mode and continuous hold-glide work without scroll conflicts.
 */
fun layoutFolderSlots(
    children: List<Item>,
    page: Int = 0,
    rtl: Boolean = false,
    pad: Float = 0.024f,
    wellAspect: Float = 1f,
): ReachFolderLayout {
    if (children.isEmpty()) return ReachFolderLayout(emptyList(), 1, 1, 0, 1)
    val pageCount = (children.size + REACH_FOLDER_PAGE_MAX - 1) / REACH_FOLDER_PAGE_MAX
    val safePage = page.coerceIn(0, pageCount - 1)
    val start = safePage * REACH_FOLDER_PAGE_MAX
    val slice = children.subList(start, minOf(children.size, start + REACH_FOLDER_PAGE_MAX))
    val n = slice.size
    val cols =
        when {
            n <= 1 -> 1
            n <= 4 -> 2
            n <= 9 -> 3
            else -> 4
        }
    val rows = (n + cols - 1) / cols
    // Keep folder keycaps visually square across portrait and landscape wells instead of stretching vertically.
    val safeAspect = wellAspect.coerceIn(0.45f, 2.2f)
    val cellW = minOf(1f / cols, (1f / rows) / safeAspect)
    val cellH = (cellW * safeAspect).coerceAtMost(1f / rows)
    val totalGridH = cellH * rows
    val topOffset = ((1f - totalGridH) * 0.5f).coerceAtLeast(0f)

    val slots = ArrayList<ReachSlot>(n)
    for ((i, child) in slice.withIndex()) {
        val r = i / cols
        val rawC = i % cols
        val inRow = if (r == rows - 1) n - r * cols else cols
        val rowW = cellW * inRow
        val rowLeft = ((1f - rowW) * 0.5f).coerceAtLeast(0f)
        val cVisual = if (rtl) (inRow - 1 - rawC) else rawC

        val rawL = rowLeft + cVisual * cellW
        val rawR = rawL + cellW
        val rawT = topOffset + r * cellH
        val rawB = rawT + cellH
        val insetX = minOf(pad, (rawR - rawL) * 0.11f)
        val insetY = minOf(pad * safeAspect, (rawB - rawT) * 0.11f)

        slots +=
            ReachSlot(
                id = start + i,
                item = child,
                kind = reachSlotKind(child),
                box = ReachBox(rawL + insetX, rawT + insetY, rawR - insetX, rawB - insetY),
                isDock = false,
                zOrder = i,
            )
    }

    return ReachFolderLayout(slots = slots, cols = cols, rows = rows, page = safePage, pageCount = pageCount)
}

/**
 * Magnetic slot resolver for Reach Deck:
 * 1. If the pointer is outside the well beyond [maxOutDist] (in isotropic aspect-corrected space), returns `null` so
 *    pulling a thumb clearly off the Deck disarms the target and lets the user cancel a continuous glide cleanly.
 * 2. Direct hit inside any slot's box immediately returns the highest-[ReachSlot.zOrder] hit (no lag on direct touch).
 * 3. Otherwise (pointer in empty drafting space), magnetically snaps to the nearest occupied slot's box edge, applying
 *    [hysteresis] (`0.78f`) against [currentId] so resting near a Voronoi midpoint never chatters between two items.
 */
fun nearestReachSlot(
    slots: List<ReachSlot>,
    nx: Float,
    ny: Float,
    currentId: Int?,
    aspect: Float,
    hysteresis: Float = 0.78f,
    maxOutDist: Float = 0.38f,
    maxSnapDist: Float = Float.MAX_VALUE,
): ReachSlot? {
    if (slots.isEmpty()) return null
    val sx = aspect.coerceIn(0.35f, 3f)

    // Distance from pointer to the well [0..1]x[0..1] in isotropic units.
    val outDx = (if (nx < 0f) -nx else if (nx > 1f) nx - 1f else 0f) * sx
    val outDy = if (ny < 0f) -ny else if (ny > 1f) ny - 1f else 0f
    if (hypot(outDx, outDy) > maxOutDist) return null

    // Direct hit wins immediately (reverse z-order so top-most overlapping item wins).
    var direct: ReachSlot? = null
    for (s in slots) {
        if (s.box.contains(nx, ny) && (direct == null || s.zOrder >= direct.zOrder)) direct = s
    }
    if (direct != null) return direct

    fun boxDist(b: ReachBox): Float {
        val dx = (if (nx < b.left) b.left - nx else if (nx > b.right) nx - b.right else 0f) * sx
        val dy = if (ny < b.top) b.top - ny else if (ny > b.bottom) ny - b.bottom else 0f
        return hypot(dx, dy)
    }

    var best: ReachSlot? = null
    var bestDist = Float.MAX_VALUE
    var cur: ReachSlot? = null
    var curDist = Float.MAX_VALUE

    for (s in slots) {
        val d = boxDist(s.box)
        if (s.id == currentId) {
            cur = s
            curDist = d
        }
        if (
            d < bestDist - 1e-5f || (kotlin.math.abs(d - bestDist) <= 1e-5f && (best == null || s.zOrder > best.zOrder))
        ) {
            best = s
            bestDist = d
        }
    }

    if (bestDist > maxSnapDist) return null
    if (cur != null && best != null && cur.id != best.id && bestDist > curDist * hysteresis && curDist <= maxSnapDist) {
        return cur
    }
    return best
}

/**
 * Computes Reach Deck's corner-console bounds in `HomeRoot` px, staying clear of system bars, display cutouts, and edge
 * margins across portrait, landscape, tiny phones, and tablets.
 */
fun reachDeckBounds(
    rootW: Int,
    rootH: Int,
    insetLeft: Int,
    insetTop: Int,
    insetRight: Int,
    insetBottom: Int,
    dp: Float,
    rightHand: Boolean,
    landscape: Boolean,
    gridAspect: Float,
    chromeHeightDp: Float = 114f,
): ReachDeckBounds {
    val safeL = insetLeft.coerceIn(0, maxOf(0, rootW))
    val safeR = (rootW - insetRight).coerceIn(safeL, maxOf(safeL, rootW))
    val safeT = insetTop.coerceIn(0, maxOf(0, rootH))
    val safeB = (rootH - insetBottom).coerceIn(safeT, maxOf(safeT, rootH))

    val availW = (safeR - safeL).coerceAtLeast(1)
    val availH = (safeB - safeT).coerceAtLeast(1)
    val edgeMargin = (14 * dp).roundToInt().coerceAtMost(availW / 12)
    val bottomMargin = (12 * dp).roundToInt().coerceAtMost(availH / 12)

    val desiredW = (if (landscape) 236f else 244f) * dp
    val maxW = (availW - 2 * edgeMargin).coerceAtLeast(1)
    val minW = minOf((196 * dp).roundToInt(), maxW)
    var width = desiredW.roundToInt().coerceIn(minW, minOf((268 * dp).roundToInt(), maxW))

    val chromePx = (chromeHeightDp * dp).roundToInt()
    val shortPortrait = !landscape && availH / dp < 560f
    val heightShare =
        when {
            landscape -> 0.86f
            shortPortrait -> 0.66f
            else -> 0.58f
        }
    val maxTotalH =
        minOf(
                (availH * heightShare).roundToInt(),
                availH - bottomMargin - (12 * dp).roundToInt(),
            )
            .coerceAtLeast((160 * dp).roundToInt().coerceAtMost(availH))
    val minWellH = (108 * dp).roundToInt().coerceAtMost(maxOf(1, maxTotalH - chromePx))
    val clampedAspect = gridAspect.coerceIn(0.66f, 1.08f)
    val wellW0 = (width - (20 * dp).roundToInt()).coerceAtLeast((80 * dp).roundToInt())
    val targetWellH = (wellW0 / clampedAspect).roundToInt()
    val wellH = targetWellH.coerceIn(minWellH, maxOf(minWellH, maxTotalH - chromePx))
    // On short displays where height was clamped below the grid's natural aspect, narrow width proportionally so
    // miniature keycaps stay square-ish instead of flattening into horizontal pills.
    val maxWellAspect = (clampedAspect * 1.25f).coerceIn(0.85f, 1.35f)
    val maxPropW = (wellH * maxWellAspect).roundToInt() + (20 * dp).roundToInt()
    if (width > maxPropW) {
        width = maxPropW.coerceIn(minW, maxW)
    }
    val totalH = (chromePx + wellH).coerceAtMost(availH)

    val left =
        if (rightHand) (safeR - edgeMargin - width).coerceAtLeast(safeL)
        else (safeL + edgeMargin).coerceAtMost(maxOf(safeL, safeR - width))
    val top = (safeB - bottomMargin - totalH).coerceAtLeast(safeT)

    return ReachDeckBounds(left = left, top = top, width = width, height = totalH, wellHeight = wellH)
}

/**
 * Decides which side Reach Deck anchors to when opened:
 * - If opened with an explicit touch [anchorX] (continuous double-tap-hold), rises directly under that thumb!
 * - Otherwise honours the user's persisted [savedHand] (`"left"` / `"right"`), defaulting to right in LTR and left in
 *   RTL.
 */
fun reachInitialHand(anchorX: Float?, rootW: Int, savedHand: String?, rtl: Boolean): Boolean =
    when {
        anchorX != null && rootW > 0 -> anchorX >= rootW * 0.5f
        savedHand == "left" -> false
        savedHand == "right" -> true
        else -> !rtl
    }

/**
 * Edge-dwell page direction during continuous glide: holding near the left (`nx < edgeZone`) or right (`nx > 1 -
 * edgeZone`) edge of the blueprint well turns to the adjacent page (`-1` or `+1`), or `0` when not at a valid edge.
 */
fun reachEdgePageDir(
    nx: Float,
    ny: Float,
    page: Int,
    pageCount: Int,
    infinite: Boolean,
    edgeZone: Float = 0.06f,
): Int {
    if (pageCount <= 1 || ny !in -0.05f..1.05f) return 0
    return when {
        nx in -0.18f..edgeZone && (infinite || page > 0) -> -1
        nx in (1f - edgeZone)..1.18f && (infinite || page < pageCount - 1) -> 1
        else -> 0
    }
}

/** Computes the next page index after stepping by [dir] (`-1` or `+1`), wrapping when [infinite] is true. */
fun reachStepPage(page: Int, dir: Int, pageCount: Int, infinite: Boolean): Int {
    if (pageCount <= 1 || dir == 0) return page.coerceIn(0, maxOf(0, pageCount - 1))
    val next = page + dir
    return if (infinite) ((next % pageCount) + pageCount) % pageCount else next.coerceIn(0, pageCount - 1)
}

/**
 * Resolves a tap at horizontal pixel [x] inside the Braun speaker-grille page strip of width [width]:
 * - Tapping directly on a drawn dot jumps to that page (or steps +1/-1 if tapping the already-current dot).
 * - Tapping in the open zone to the left or right of the clustered dots steps cleanly by `-1` or `+1` instead of
 *   skipping middle pages.
 */
fun grilleTapTarget(x: Float, width: Float, count: Int, current: Int, gapPx: Float, infinite: Boolean): Int {
    if (count <= 1 || width <= 0f) return current.coerceIn(0, maxOf(0, count - 1))
    val x0 = width * 0.5f - (count - 1) * gapPx * 0.5f
    val xEnd = x0 + (count - 1) * gapPx
    val half = gapPx * 0.5f
    return when {
        x < x0 - half -> reachStepPage(current, -1, count, infinite)
        x > xEnd + half -> reachStepPage(current, 1, count, infinite)
        else -> {
            val idx = ((x - x0) / gapPx.coerceAtLeast(1f)).roundToInt().coerceIn(0, count - 1)
            if (idx == current) reachStepPage(current, if (x >= width * 0.5f) 1 else -1, count, infinite) else idx
        }
    }
}

/**
 * Expands a real home/dock view's bounds by [padPx] for the Signal Orange optical reticle and clamps inside the safe
 * viewport so corner brackets never clip past screen edges or status bar.
 */
fun reticleRect(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    padPx: Float,
    strokeHalfPx: Float,
    rootW: Int,
    rootH: Int,
    insetTop: Int,
    insetBottom: Int,
): ReachRect {
    val minX = strokeHalfPx
    val maxX = maxOf(minX + 1f, rootW - strokeHalfPx)
    val minY = maxOf(strokeHalfPx, insetTop + strokeHalfPx)
    val maxY = maxOf(minY + 1f, rootH - insetBottom - strokeHalfPx)
    val l = (left - padPx).coerceIn(minX, maxX - 1f)
    val t = (top - padPx).coerceIn(minY, maxY - 1f)
    val r = (right + padPx).coerceIn(l + 1f, maxX)
    val b = (bottom + padPx).coerceIn(t + 1f, maxY)
    return ReachRect(l, t, r, b)
}
