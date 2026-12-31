package dev.vulcanlauncher.home

import android.graphics.Rect
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.dockPaddingOf

internal data class HomePages(val box: LinearLayout, val arrow: View?, val searchBar: View?)

internal fun MainActivity.buildPagesBox(search: String, labelHeight: Int): HomePages {
    var arrowStrip: View? = null
    var pagesSearch: View? = null
    val dockPadY = dockPaddingOf(looks.str("dockPadding")).second
    val dockHeight = ((dockIconDp() + 28 + labelHeight + 2 * dockPadY) * dp).toInt()
    val overlay = looks.on("dockOverlay") && looks.dockOn && !landscape
    val arrowShown = looks.on("swipeIndicator") && looks.dockOn
    val arrowHeight = if (arrowShown) (20 * dp).toInt() else 0
    val indicatorHeight = if (looks.str("indicator") != "none") (14 * dp).toInt() else 0
    val searchInDock = !landscape && (search == "dockAbove" || search == "dockBelow")
    val dockBoxHeight =
        dockHeight +
            (if (searchInDock) ((SEARCH_BAR_HEIGHT_DP + 18) * dp).toInt() else 0) +
            (if (floatingDock) (14 * dp).toInt() else 0)
    val overlayExtra = if (overlay) dockBoxHeight + arrowHeight + indicatorHeight else 0
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (search == "top") addView(searchBar().also { pagesSearch = it })
            // As an overlay, later children (indicator, arrow, dock) are pulled up over the bottom of the pages.
            addView(workspace, LinearLayout.LayoutParams(-1, 0, 1f).apply { if (overlay) bottomMargin = -overlayExtra })
            // Even for one page (it's gone then): a page added in the overview brings it in without a rebuild.
            // The strips between pages and dock pass their touches on to the pages, so swipes and double taps start
            // there too (#68).
            val toPages = View.OnTouchListener { v, e ->
                val at = IntArray(2).also(v::getLocationInWindow)
                val pages = IntArray(2).also(workspace::getLocationInWindow)
                val ev =
                    MotionEvent.obtain(e).apply {
                        offsetLocation((at[0] - pages[0]).toFloat(), (at[1] - pages[1]).toFloat())
                    }
                workspace.dispatchTouchEvent(ev).also { ev.recycle() }
            }
            if (looks.str("indicator") != "none")
                addView(
                    indicator.apply {
                        val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
                        var downX = 0f
                        var downY = 0f
                        var moved = false
                        setOnTouchListener { v, e ->
                            when (e.actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    downX = e.x
                                    downY = e.y
                                    moved = false
                                }
                                MotionEvent.ACTION_MOVE -> {
                                    if (kotlin.math.hypot(e.x - downX, e.y - downY) > slop) moved = true
                                }
                            }
                            val handled = toPages.onTouch(v, e)
                            if (
                                e.actionMasked == MotionEvent.ACTION_UP &&
                                    !moved &&
                                    indicator.count > 1 &&
                                    indicator.alpha > 0f &&
                                    indicator.fade > 0f &&
                                    workspace.onPageTap == null
                            ) {
                                val target = indicator.pageAt(e.x)
                                if (target in 0 until pages.size && target != workspace.current) {
                                    workspace.snapTo(target)
                                }
                            }
                            handled
                        }
                    },
                    LinearLayout.LayoutParams(-1, (14 * dp).toInt()),
                )
            if (arrowShown)
                addView(
                    FrameLayout(context).apply {
                        arrowStrip = this
                        setOnTouchListener(toPages)
                        // Only the arrow itself opens the drawer; it passes its touches on as well, so a swipe can
                        // start on it.
                        addView(
                            TextView(context).apply {
                                text = "︿"
                                gravity = Gravity.CENTER
                                setTextColor(looks.color("labelColor"))
                                contentDescription = getString(R.string.action_drawer)
                                setOnClickListener { homeMenus.perform("drawer") }
                                setOnLongClickListener {
                                    // Hold the dock arrow to open a search bar alone (#345).
                                    val cancel = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
                                    workspace.dispatchTouchEvent(cancel)
                                    cancel.recycle()
                                    if (looks.on("haptics")) {
                                        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                                    }
                                    drawer.show(keyboard = true, searchOnly = true)
                                    true
                                }
                                setOnTouchListener { v, e ->
                                    toPages.onTouch(v, e)
                                    false
                                }
                            },
                            FrameLayout.LayoutParams((64 * dp).toInt(), -1, Gravity.CENTER),
                        )
                    },
                    LinearLayout.LayoutParams(-1, (20 * dp).toInt()),
                )
            if (landscape && search in listOf("dockAbove", "dockBelow")) addView(searchBar().also { pagesSearch = it })
            if (!landscape)
                addView(
                    dockBox,
                    LinearLayout.LayoutParams(-1, -2).apply {
                        if (floatingDock)
                            setMargins((14 * dp).toInt(), (4 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
                    },
                )
            if (search == "bottom") addView(searchBar().also { pagesSearch = it })
            // Spring-loaded, the page is a card: holding a drag beside it turns the page, as the edge of a full page
            // does.
            setOnDragListener { v, e ->
                if (e.localState !is PageMove) drag.trackDrag(v, e)
                when (e.action) {
                    DragEvent.ACTION_DRAG_LOCATION -> {
                        val r = Rect().also(workspace::getHitRect)
                        if (drag.spring > 0f && e.y >= r.top && e.y <= r.bottom && (e.x < r.left || e.x > r.right))
                            drag.edgeFlip(
                                workspace,
                                if (e.x < r.left) 0f else workspace.width.toFloat(),
                                workspace.width,
                            )
                        else drag.cancelEdgeFlip()
                    }
                    DragEvent.ACTION_DROP,
                    DragEvent.ACTION_DRAG_ENDED -> drag.cancelEdgeFlip()
                }
                e.action != DragEvent.ACTION_DROP
            }
        }
    return HomePages(box, arrowStrip, pagesSearch)
}

/** Remove, App info and Uninstall, shown at the top while an item is dragged. */
internal fun MainActivity.buildDropBar(): LinearLayout {
    val barPad = (12 * dp).toInt()
    val normalPadH = (16 * dp).toInt()
    val normalPadEnd = normalPadH * 5 / 4
    val normalGap = barPad / 2
    val compactPadH = (8 * dp).toInt()
    val compactPadEnd = (10 * dp).toInt()
    val compactGap = (4 * dp).toInt()
    val minTextPx = 11f * dp
    val normalTextPx = 14f * resources.displayMetrics.scaledDensity
    val pillH = (48 * dp).toInt()
    return object : LinearLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val avail = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
                val visible = (0 until childCount).map { getChildAt(it) }.filter { it.visibility == View.VISIBLE }
                if (avail > 0 && visible.isNotEmpty()) {
                    fun applyStyle(
                        textPx: Float,
                        padStart: Int,
                        padEnd: Int,
                        iconGap: Int,
                        marginH: Int,
                        weight: Float,
                    ) {
                        for (v in visible) {
                            val tv = v as TextView
                            tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textPx)
                            tv.setPaddingRelative(padStart, 0, padEnd, 0)
                            tv.compoundDrawablePadding = iconGap
                            val lp = tv.layoutParams as LayoutParams
                            lp.width = if (weight > 0f) 0 else -2
                            lp.weight = weight
                            lp.setMargins(marginH, 0, marginH, 0)
                        }
                    }
                    fun naturalTotal(): Int = visible.sumOf { v ->
                        v.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.makeMeasureSpec(pillH, MeasureSpec.EXACTLY))
                        val lp = v.layoutParams as LayoutParams
                        v.measuredWidth + lp.leftMargin + lp.rightMargin
                    }
                    // Keep the normal pill size when all visible targets fit; shrink padding and text smoothly on
                    // narrow screens or extreme font scales so labels stay readable instead of collapsing to "…".
                    applyStyle(normalTextPx, normalPadH, normalPadEnd, normalPadH / 2, normalGap, 0f)
                    if (naturalTotal() > avail) {
                        var size = minOf(normalTextPx, 14f * dp)
                        applyStyle(size, compactPadH, compactPadEnd, compactGap, compactGap, 0f)
                        while (size > minTextPx && naturalTotal() > avail) {
                            size = maxOf(minTextPx, size - dp)
                            applyStyle(size, compactPadH, compactPadEnd, compactGap, compactGap, 0f)
                        }
                        if (naturalTotal() > avail) {
                            applyStyle(minTextPx, compactPadH, compactPadEnd, compactGap, compactGap, 1f)
                        }
                    }
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }
        .apply {
            visibility = View.GONE
            gravity = Gravity.CENTER
            alpha = 0f
            elevation = 12 * dp
            setPadding(barPad, barPad, barPad, barPad)
            // As in Launcher3: Remove (Cancel from the drawer), App info for anything from an app, and Uninstall
            // for
            // apps that can be. Children are found by their place (DragController.startDrag).
            listOf("remove", "info", "uninstall").forEach {
                addView(
                    drag.dropTarget(it),
                    LinearLayout.LayoutParams(-2, pillH).apply { setMargins(normalGap, 0, normalGap, 0) },
                )
            }
        }
}
