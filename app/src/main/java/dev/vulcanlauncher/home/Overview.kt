package dev.vulcanlauncher.home

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.drawer.EASE
import dev.vulcanlauncher.icons.snapshot
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.MAX_PAGES
import dev.vulcanlauncher.ui.holdBuzz
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick

/** A stable snapshot of the held page; hovering Remove tints the drag shadow without fading it with its source. */
private class PageDrag(val index: Int, private val source: View, color: Int) : View.DragShadowBuilder(source) {
    private val preview = snapshot(source.width, source.height) { source.draw(it) }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tint = PorterDuffColorFilter(color and 0xFFFFFF or 0x99000000.toInt(), PorterDuff.Mode.SRC_ATOP)
    private var removing = false

    fun setRemoving(on: Boolean) {
        if (removing == on) return
        removing = on
        paint.colorFilter = if (on) tint else null
        source.updateDragShadow(this)
    }

    override fun onDrawShadow(canvas: Canvas) {
        canvas.drawBitmap(preview, 0f, 0f, paint)
    }
}

/**
 * Desktop previews: every page as a thumbnail. Tap to go there; hold and drag onto another page to move it, or onto
 * Remove; tap a page's name to make it the default; "+" adds a page. [enter]: opening it, its tiles rise in one after
 * another; false for a reopen after a change, which only grows the tile at [pop] (a page just added) in.
 */
@SuppressLint("SetTextI18n")
fun MainActivity.showOverview(enter: Boolean = true, pop: Int = -1) {
    flushDeferredRender()
    drawerOrNull?.hide(animate = false)
    // A reopen replaces it at once; only leaving fades it out.
    if (!enter) closeOverlay(animate = false)
    // Three tiles per row, each with 6 dp margins on both sides.
    val w = maxOf(1, ((workspace.width - 48 * dp) / 3).toInt())
    val h = maxOf(1, w * workspace.height / maxOf(1, workspace.width))
    val default = pageLayout.defaultPage
    val grid =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
    var row = LinearLayout(this)
    fun add(v: View) {
        if (row.childCount == 0) grid.addView(row, LinearLayout.LayoutParams(-2, -2)) // centred by the grid's gravity
        row.addView(
            v,
            LinearLayout.LayoutParams(w, -2).apply {
                setMargins((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
            },
        )
        if (row.childCount == 3) row = LinearLayout(this)
    }
    val hint =
        text(if (locked) "" else pagesHint(), 14f, 0xB3FFFFFF.toInt()).apply {
            gravity = Gravity.CENTER
        }
    val remove =
        text(getString(R.string.page_remove), 14f, medium = true).apply {
            gravity = Gravity.CENTER
            minHeight = (48 * dp).toInt()
            val p = (16 * dp).toInt()
            setPadding(p, 0, p, 0)
            compoundDrawablePadding = p / 2
            visibility = View.INVISIBLE
            fun look(hover: Boolean) {
                isSelected = hover
                val fg = if (hover) m3.onError else 0xFFFFFFFF.toInt()
                background =
                    if (hover) rounded(m3.error, 24 * dp) else rounded(0, 24 * dp, 0xFFFFFFFF.toInt(), 1.5f * dp)
                setTextColor(fg)
                setCompoundDrawablesRelative(
                    symbol("delete", fg, 20f).apply { setBounds(0, 0, intrinsicWidth, intrinsicHeight) },
                    null,
                    null,
                    null,
                )
            }
            look(false)
            setOnDragListener { _, e ->
                val drag = e.localState as? PageDrag ?: return@setOnDragListener false
                when (e.action) {
                    DragEvent.ACTION_DRAG_ENTERED -> {
                        val canRemove = pages.size > 1
                        look(canRemove)
                        drag.setRemoving(canRemove)
                        if (canRemove) tick()
                    }
                    DragEvent.ACTION_DRAG_EXITED -> {
                        look(false)
                        drag.setRemoving(false)
                    }
                    DragEvent.ACTION_DROP -> later { removePageAt(drag.index) }
                    DragEvent.ACTION_DRAG_ENDED -> look(false)
                }
                true
            }
        }
    fun showRemove(on: Boolean) {
        hint.visibility = if (on) View.INVISIBLE else View.VISIBLE
        remove.visibility = if (on) View.VISIBLE else View.INVISIBLE
    }
    pages.forEachIndexed { i, page ->
        // Without its overview card: opened from the hold-home buttons, the page still wears it while growing back,
        // and its outline drew a second border inside the thumbnail's.
        val card = page.background
        page.background = null
        // Before Android 15 some widgets hold hardware bitmaps a software canvas can't draw; draw a safe placeholder
        // for widget frames on software canvases so WidgetHostView.failed() is never tripped on live widgets (#92).
        val bmp = runCatching {
            snapshot(w, h) { c ->
                c.scale(w / maxOf(1f, page.width.toFloat()), h / maxOf(1f, page.height.toFloat()))
                drawPageSafe(page, c) { cw, ch ->
                    val box = rounded(0x2EFFFFFF, 16 * dp)
                    box.setBounds(0, 0, cw.coerceAtLeast(1), ch.coerceAtLeast(1))
                    box.draw(c)
                }
            }
        }
            .getOrElse { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }
        page.background = card
        val current = i == workspace.current
        val thumb =
            ImageView(this).apply {
                setImageBitmap(bmp)
                clipToOutline = true
                val p = (if (current) 3 * dp else dp).toInt()
                setPadding(p, p, p, p)
                foreground = pressable(null, 16 * dp)
                isDuplicateParentStateEnabled = true
            }
        fun outline(hover: Boolean) {
            thumb.background =
                rounded(
                    0x14FFFFFF,
                    16 * dp,
                    if (current || hover) 0xFFFFFFFF.toInt() else 0x80FFFFFF.toInt(),
                    (if (current || hover) 3 else 1) * dp,
                )
        }
        outline(false)
        add(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                contentDescription = getString(R.string.page_n, i + 1)
                addView(thumb, LinearLayout.LayoutParams(w, h))
                addView(
                    text(
                            getString(R.string.page_n, i + 1),
                            12f,
                            if (i == default) 0xFFFFFFFF.toInt() else 0xB3FFFFFF.toInt(),
                            medium = i == default,
                        )
                        .apply {
                            gravity = Gravity.CENTER
                            minHeight = (48 * dp).toInt()
                            setPadding((12 * dp).toInt(), (6 * dp).toInt(), (12 * dp).toInt(), (6 * dp).toInt())
                            compoundDrawablePadding = (4 * dp).toInt()
                            setCompoundDrawablesRelative(
                                symbol("home", if (i == default) 0xFFFFFFFF.toInt() else 0x80FFFFFF.toInt(), 14f)
                                    .apply { setBounds(0, 0, intrinsicWidth, intrinsicHeight) },
                                null,
                                null,
                                null,
                            )
                            contentDescription =
                                "${getString(R.string.page_n, i + 1)}, ${getString(R.string.page_set_default)}"
                            setOnClickListener {
                                if (locked) {
                                    layoutLock.ask { showOverview(enter = false) }
                                    return@setOnClickListener
                                }
                                editLayout { it.withDefault(i) }
                                showOverview(enter = false)
                            }
                        },
                    LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL },
                )
                setOnClickListener {
                    workspace.snapTo(i, animate = false)
                    closeOverlay()
                }
                if (!locked) {
                    accessibilityDelegate =
                        object : View.AccessibilityDelegate() {
                            override fun onInitializeAccessibilityNodeInfo(
                                host: View,
                                info: android.view.accessibility.AccessibilityNodeInfo,
                            ) {
                                super.onInitializeAccessibilityNodeInfo(host, info)
                                if (i > 0)
                                    info.addAction(
                                        android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                                            R.id.action_move_left,
                                            getString(R.string.move_left),
                                        ),
                                    )
                                if (i < pages.size - 1)
                                    info.addAction(
                                        android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                                            R.id.action_move_right,
                                            getString(R.string.move_right),
                                        ),
                                    )
                                if (pages.size > 1)
                                    info.addAction(
                                        android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                                            R.id.action_remove_page,
                                            getString(R.string.page_remove),
                                        ),
                                    )
                            }

                            override fun performAccessibilityAction(
                                host: View,
                                action: Int,
                                args: android.os.Bundle?,
                            ) =
                                when (action) {
                                    R.id.action_move_left -> {
                                        if (i > 0) movePageTo(i, i - 1)
                                        true
                                    }
                                    R.id.action_move_right -> {
                                        if (i < pages.size - 1) movePageTo(i, i + 1)
                                        true
                                    }
                                    R.id.action_remove_page -> {
                                        if (pages.size > 1) removePageAt(i)
                                        true
                                    }
                                    else -> super.performAccessibilityAction(host, action, args)
                                }
                        }
                }
                isHapticFeedbackEnabled = false // it buzzes as Haptic feedback says
                if (!locked)
                    setOnLongClickListener { v ->
                        holdBuzz()
                        // Android sends ACTION_DRAG_STARTED only to visible children. Reveal the drop target before
                        // starting, so it registers for the drag; showing it in the overlay's listener is too late.
                        showRemove(true)
                        val drag = PageDrag(i, v, m3.error)
                        v.startDragAndDrop(null, drag, drag, View.DRAG_FLAG_OPAQUE).also {
                            if (!it) showRemove(false)
                        }
                    }
                setOnDragListener { v, e ->
                    val from = (e.localState as? PageDrag)?.index ?: return@setOnDragListener false
                    when (e.action) {
                        DragEvent.ACTION_DRAG_STARTED -> if (from == i) v.alpha = 0.3f
                        DragEvent.ACTION_DRAG_ENTERED ->
                            if (from != i) {
                                outline(true)
                                tick()
                            }
                        DragEvent.ACTION_DRAG_EXITED -> outline(false)
                        DragEvent.ACTION_DROP -> if (from != i) later { movePageTo(from, i) }
                        DragEvent.ACTION_DRAG_ENDED -> {
                            v.alpha = 1f
                            outline(false)
                        }
                    }
                    true
                }
            },
        )
    }
    if (!locked && pages.size < MAX_PAGES)
        add(
            LinearLayout(this).apply {
                contentDescription = getString(R.string.page_add)
                addView(
                    ImageView(context).apply {
                        setImageDrawable(symbol("add", 0xFFFFFFFF.toInt(), 32f))
                        scaleType = ImageView.ScaleType.CENTER
                        background =
                            pressable(rounded(0x14FFFFFF, 16 * dp, 0x80FFFFFF.toInt(), dp), 16 * dp, 0xFFFFFFFF.toInt())
                        isDuplicateParentStateEnabled = true
                    },
                    LinearLayout.LayoutParams(w, h),
                )
                setOnClickListener {
                    val added = pages.size
                    editLayout { it.addPage() }
                    reopenOverview(pop = added)
                }
            },
        )
    val tiles =
        (0 until grid.childCount).flatMap { r ->
            (grid.getChildAt(r) as ViewGroup).let { row -> (0 until row.childCount).map(row::getChildAt) }
        }
    val panelView =
        FrameLayout(this).apply {
            // The wallpaper under a dark scrim, as an open folder's: the overview stays on home, not on a grey sheet.
            setBackgroundColor(0xB3000000.toInt())
            setOnClickListener { closeOverlay() }
            // Takes every page drag and its stray drops, so they never reach the home screen's drop targets underneath.
            setOnDragListener { _, e ->
                if (e.localState !is PageDrag) return@setOnDragListener false
                when (e.action) {
                    DragEvent.ACTION_DRAG_ENDED -> showRemove(false)
                }
                true
            }
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    // Locked, the pages end above the lock strip at the bottom (56 dp, its 16 dp margin and a gap),
                    // so no row or label is ever under it.
                    val strip = if (locked) (80 * dp).toInt() else 0
                    setPadding(0, insets.top + (24 * dp).toInt(), 0, insets.bottom + strip)
                    addView(text(getString(R.string.pages), 28f, 0xFFFFFFFF.toInt()).apply { gravity = Gravity.CENTER })
                    // The hint and the Remove target share one slot: Remove shows only while a page is held.
                    addView(
                        FrameLayout(context).apply {
                            minimumHeight = (48 * dp).toInt()
                            addView(hint, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
                            addView(remove, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                        },
                        LinearLayout.LayoutParams(-1, -2).apply {
                            setMargins(0, (16 * dp).toInt(), 0, (8 * dp).toInt())
                        },
                    )
                    addView(ScrollView(context).apply { addView(grid) }, LinearLayout.LayoutParams(-1, -2))
                    // At the top, not centred: a second row of pages would move every tile up.
                },
                FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { topMargin = (40 * dp).toInt() },
            )
            if (locked) addView(lockPeek(), lockPeekParams())
        }
    val panel = panelView
    // Leaving (a page tapped, a tap outside, Back): it fades out over home, its tiles growing a little, as they settle.
    // HomeChrome hides content behind OVERVIEW and restores it on close.
    showOverlay(
        Overlay(
            OverlayKind.OVERVIEW,
            panel,
            exit = { done ->
                tiles.forEach { it.animate().scaleX(1.04f).scaleY(1.04f).setStartDelay(0).setDuration(180).start() }
                panel.animate().alpha(0f).setDuration(180).withEndAction(done).start()
            },
        ),
    )
    if (enter) {
        panel.alpha = 0f
        panel.animate().alpha(1f).setDuration(180).start()
        tiles.forEachIndexed { i, t ->
            t.alpha = 0f
            t.scaleX = 0.92f
            t.scaleY = 0.92f
            t.translationY = 24 * dp
            t.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setStartDelay(40L + 30L * i)
                .setDuration(260)
                .setInterpolator(EASE)
                .start()
        }
    } else
        tiles.getOrNull(pop)?.apply {
            alpha = 0f
            scaleX = 0.7f
            scaleY = 0.7f
            animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(280).setInterpolator(EASE).start()
        }
}

/**
 * After a page is added or removed, the rebuilt home must be measured before its thumbnails can be drawn: the previews
 * reopen then, before its first frame, so the change stays in the previews rather than returning to home.
 */
private fun MainActivity.reopenOverview(pop: Int = -1) =
    afterLayout(workspace) { showOverview(enter = false, pop = pop) }

/** [then]: after the move; the previews reopen by default. */
fun MainActivity.movePageTo(from: Int, to: Int, then: () -> Unit = { reopenOverview() }) {
    if (locked) {
        layoutLock.ask()
        return
    }
    editLayout { it.movePageTo(from, to) }
    then()
}

/** [then]: after the rebuild that removing it takes; the previews reopen by default. */
fun MainActivity.removePageAt(i: Int, then: () -> Unit = { reopenOverview() }) {
    if (locked) {
        layoutLock.ask()
        return
    }
    val n = pageLayout.pages // not pages.size: in the hold-home overview that counts its "+" card
    if (n == 1) {
        toast(R.string.page_last)
        return
    }
    val doRemove = {
        if (locked) {
            layoutLock.ask()
        } else {
            var removed = false
            var gone: List<Item> = emptyList()
            editLayout { current ->
                if (current.pages <= 1 || i !in 0 until current.pages) return@editLayout current
                val (next, removedItems) = current.removePageAt(i)
                removed = true
                gone = removedItems
                next
            }
            if (removed) {
                gone.flatMap { it.widgetIds }.forEach(widgetFlow::dropWidget)
                // After the edit: syncPins reads the items to keep the pins they still use.
                (gone + gone.flatMap { it.children })
                    .filter { it.isShortcut }
                    .distinctBy { it.pkg to it.user }
                    .forEach { syncPins(it.pkg, it.user) }
                then()
            }
        }
    }
    if (items.none { it.page == i }) doRemove()
    else
        dialog()
            .setMessage(getString(R.string.page_remove_confirm, i + 1))
            .setPositiveButton(R.string.remove) { _, _ -> doRemove() }
            .setNegativeButton(R.string.cancel, null)
            .show()
}

/** As Nova's: the lock sheet folded under a locked layout's pages, a strip that opens it. */
private fun MainActivity.lockPeek() =
    LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        val p = (16 * dp).toInt()
        setPadding(p, 0, p / 2, 0)
        minimumHeight = (56 * dp).toInt()
        background = pressable(rounded(m3.raised, 28 * dp), 28 * dp)
        elevation = 6 * dp
        addView(ImageView(context).apply { setImageDrawable(symbol("lock", m3.onSurfaceVariant, 22f)) })
        addView(
            text(getString(R.string.layout_locked), 15f, m3.onSurface).apply { setPadding(p * 3 / 4, 0, 0, 0) },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        addView(
            text(getString(R.string.unlock), 14f, m3.primary, medium = true).apply {
                gravity = Gravity.CENTER
                setPadding(p, 0, p, 0)
            },
            LinearLayout.LayoutParams(-2, (40 * dp).toInt()),
        )
        setOnClickListener { layoutLock.ask { showOverview(enter = false) } }
    }

/** Clear of the system bars on every side: a landscape 3-button bar sits left or right. */
private fun MainActivity.lockPeekParams() =
    FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
        val m = (16 * dp).toInt()
        setMargins(insets.left + m, 0, insets.right + m, insets.bottom + m)
    }
