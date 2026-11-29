package dev.vulcanlauncher.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.VulcanActivity
import dev.vulcanlauncher.drawer.EASE
import dev.vulcanlauncher.icons.snapshot
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.MAX_PAGES
import dev.vulcanlauncher.model.editLayout
import dev.vulcanlauncher.model.isDock
import dev.vulcanlauncher.ui.blend
import dev.vulcanlauncher.ui.blurHome
import dev.vulcanlauncher.ui.housing
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.well
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Page indicator under the home pages: signal dots, dots or a sliding line. */
class Indicator(
    context: Context,
    count: Int,
    private val style: String,
    private val color: Int,
    private val signal: Int = color,
) : View(context) {
    /** Pages shown; with one there's nothing to show, and it takes no room. */
    var count = count
        set(v) {
            field = v
            visibility = if (v > 1) VISIBLE else GONE
            invalidate()
        }

    init {
        visibility = if (count > 1) VISIBLE else GONE
    }

    var position = 0f
        set(v) {
            field = v
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = context.resources.displayMetrics.density
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        if (count < 2) return
        val cy = height / 2f
        if (style == "line") {
            val seg = 24 * d
            val left = (width - seg * count) / 2
            paint.color = color and 0x55FFFFFF
            canvas.drawRoundRect(rect.apply { set(left, cy - d, left + seg * count, cy + d) }, d, d, paint)
            paint.color = color
            canvas.drawRoundRect(
                rect.apply { set(left + seg * position, cy - 1.5f * d, left + seg * (position + 1), cy + 1.5f * d) },
                d,
                d,
                paint,
            )
            return
        }
        if (style == "plain" || style == "signal") {
            // A row of equal dots like a speaker grille; the current page's dot lights up: in full label colour, or in
            // the signal colour. A soft
            // shadow under each keeps them crisp on any wallpaper, as it does for the labels.
            val r = 3 * d
            val step = 14 * d
            val left = width / 2f - step * (count - 1) / 2
            paint.setShadowLayer(2 * d, 0f, 0.75f * d, 0x4D000000)
            for (i in 0 until count) {
                val near = (1 - kotlin.math.abs(position - i)).coerceIn(0f, 1f)
                paint.color =
                    blend(color and 0xFFFFFF or 0x80000000.toInt(), if (style == "plain") color else signal, near)
                canvas.drawCircle(left + step * i, cy, r, paint)
            }
            paint.clearShadowLayer()
            return
        }
        // M3-style dots: the current page stretches into a pill.
        val dot = 6 * d
        val gap = 6 * d
        val widths = List(count) { i -> dot + 12 * d * (1 - kotlin.math.abs(position - i)).coerceIn(0f, 1f) }
        var x = (width - widths.sum() - gap * (count - 1)) / 2
        for (i in 0 until count) {
            val near = (widths[i] - dot) / (12 * d)
            paint.color = color
            paint.alpha = (110 + 145 * near).toInt()
            canvas.drawRoundRect(RectF(x, cy - dot / 2, x + widths[i], cy + dot / 2), dot / 2, dot / 2, paint)
            x += widths[i] + gap
        }
    }
}

/**
 * Search bar on the home screen, an Appliance part: a raised housing pill with a machined rim, the glyph and label
 * printed on it, and the mic as a key sunk in a round well. Tap opens drawer search, the mic starts voice search.
 */
fun MainActivity.searchBar(): View {
    val system = looks.str("searchColor") == "system"
    val color = themed("searchColor", m3.surface)
    val light = Color.red(color) * 0.299 + Color.green(color) * 0.587 + Color.blue(color) * 0.114 > 150
    val ink = if (system) m3.onSurface else if (light) 0xFF2A2A28.toInt() else Color.WHITE
    val ink2 = if (system) m3.onSurfaceVariant else ink and 0xFFFFFF or 0xB3000000.toInt()
    val height = 52 * dp
    val radius =
        when (looks.str("searchStyle")) {
            "rect" -> 0f
            "rounded" -> 14 * dp
            else -> height / 2
        }
    val key = 40 * dp
    val pill =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            housing(this, radius, color)
            elevation = 6 * dp
            background = pressable(background, radius, ink)
            setPadding((18 * dp).toInt(), 0, (6 * dp).toInt(), 0)
            addView(
                ImageView(context).apply { setImageDrawable(symbol("search", ink, 22f)) },
                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (14 * dp).toInt() },
            )
            addView(
                text(getString(R.string.search), 15f, ink2).apply {
                    setSingleLine()
                    ellipsize = android.text.TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            addView(
                ImageView(context).apply {
                    setImageDrawable(symbol("mic", ink, 20f))
                    contentDescription = getString(R.string.voice_search)
                    scaleType = ImageView.ScaleType.CENTER
                    val wellColor = if (system) m3.well else blend(color, Color.BLACK, if (light) 0.07f else 0.3f)
                    background = pressable(well(minOf(radius, key / 2), wellColor), minOf(radius, key / 2), ink)
                    setOnClickListener { homeMenus.perform("voice") }
                },
                LinearLayout.LayoutParams(key.toInt(), key.toInt()),
            )
            setOnClickListener { homeMenus.perform("search") }
            setOnLongClickListener {
                homeMenus.homeMenu()
                true
            }
        }
    // Swipe up from the bar is home's (HomeTouch pulls the drawer up); a tap or hold stays the pill's.
    return FrameLayout(this).apply {
        val p = (16 * dp).toInt()
        // Room under the pill for its shadow.
        setPadding(p, p / 2, p, (10 * dp).toInt())
        clipToPadding = false
        addView(pill, FrameLayout.LayoutParams(-1, height.toInt()))
    }
}

/**
 * The Pages hint on two lines, broken at its last " · " rather than mid-phrase, with ⌂ drawn as the same house icon
 * that marks the home page under its thumbnail.
 */
private fun MainActivity.pagesHint(): CharSequence {
    val raw = getString(R.string.pages_hint)
    val cut = raw.lastIndexOf(" · ")
    val text =
        if (cut < 0) raw
        else
            raw.substring(0, cut) +
                "\n" +
                raw.substring(cut + 3).replaceFirstChar { it.titlecase(java.util.Locale.getDefault()) }
    return android.text.SpannableString(text).apply {
        val at = text.indexOf('⌂')
        if (at >= 0) {
            val s = (16 * dp).toInt()
            setSpan(
                android.text.style.ImageSpan(
                    symbol("home", 0xB3FFFFFF.toInt(), 16f).apply { setBounds(0, 0, s, s) },
                    android.text.style.DynamicDrawableSpan.ALIGN_CENTER,
                ),
                at,
                at + 1,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }
}

/**
 * What can be open over home. Panels (all but [MENU]) take one slot, a menu its own slot above them, so a folder's ⋮
 * menu opens over its folder. [depth]: home recedes (blur, scale) behind it; folders keep home as it is, as in
 * Launcher3. [darkScrim]: it sits on a dark scrim, which keeps light status bar icons over it.
 */
enum class OverlayKind(val depth: Boolean = false, val darkScrim: Boolean = false) {
    FOLDER,
    OVERVIEW(depth = true, darkScrim = true),
    RESIZE,
    NOW,
    MENU,
}

/**
 * One thing open over home: its [view] in the root, and its one way to close ([close]): [exit] plays its exit animation
 * (null: it just goes), then [closed] runs. [refresh] shows home's data again after it changed (see refreshOverlay);
 * false means what it showed is gone, and it closes. Opened and closed only through [OverlayHost].
 */
class Overlay(
    val kind: OverlayKind,
    val view: View,
    private val exit: ((done: () -> Unit) -> Unit)? = null,
    val refresh: (() -> Boolean)? = null,
    val closed: () -> Unit = {},
) {
    internal var host: OverlayHost? = null

    fun close(animate: Boolean = true) {
        host?.close(this, animate)
    }

    /** Back inside it closes it, with its exit animation. */
    fun onBack() = close()

    internal fun playExit(done: () -> Unit) =
        exit?.let {
            it(done)
            true
        } ?: false
}

/** Home's open panel and menu: the only code that sets or clears them. */
class OverlayHost(private val a: MainActivity) {
    var panel: Overlay? = null
        private set

    var menu: Overlay? = null
        private set

    /** Opens [o], closing the panel (or menu) it replaces. */
    fun show(o: Overlay) {
        if (o.kind == OverlayKind.MENU) close(menu) else close(panel)
        a.root.addView(o.view)
        o.host = this
        if (o.kind == OverlayKind.MENU) menu = o else panel = o
        if (o.kind.depth) a.blurHome(true)
    }

    /** [animate] false: it goes at once (a reopen in place, a rebuild, its view already removed). */
    fun close(o: Overlay?, animate: Boolean = true) {
        when {
            o == null -> return
            o === panel -> panel = null
            o === menu -> menu = null
            else -> return // closed already
        }
        // Cleared first, so the root's onViewRemoved doesn't close it a second time.
        a.root.removeView(o.view)
        // An exit animation plays in the root's overlay layer: drawn, but already gone for touch, drags and Back.
        if (animate) {
            a.root.overlay.add(o.view)
            if (!o.playExit { a.root.overlay.remove(o.view) }) a.root.overlay.remove(o.view)
        }
        if (o.kind != OverlayKind.MENU && !a.drawer.visible) a.blurHome(false)
        o.closed()
    }

    /** Everything open, without animation: home is about to be built again. */
    fun closeAll() {
        close(menu, animate = false)
        close(panel, animate = false)
    }

    /**
     * The root lost [v]: an overlay whose view it was is closed, so the state never says open for a view that's gone.
     */
    fun removed(v: View) {
        listOfNotNull(menu, panel).firstOrNull { it.view === v }?.let { close(it, animate = false) }
    }
}

fun MainActivity.showOverlay(o: Overlay) = overlays.show(o)

/** Closes the open panel (not a menu over it). */
fun MainActivity.closeOverlay(animate: Boolean = true) = overlays.close(overlay, animate)

/**
 * Home's data changed (items, apps, labels, icons): the open panel shows it again, or closes when what it showed is
 * gone. The one call after a change; render() and the app callbacks make it.
 */
fun MainActivity.refreshOverlay() {
    overlay?.let { o -> if (o.refresh?.invoke() == false) o.close() }
}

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
    drawer.hide()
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
            LinearLayout.LayoutParams(w, h + (24 * dp).toInt()).apply {
                setMargins((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
            },
        )
        if (row.childCount == 3) row = LinearLayout(this)
    }
    val hint =
        text(if (locked) getString(R.string.layout_locked) else pagesHint(), 14f, 0xB3FFFFFF.toInt()).apply {
            gravity = Gravity.CENTER
        }
    val remove =
        text(getString(R.string.page_remove), 14f, medium = true).apply {
            gravity = Gravity.CENTER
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
                        if (canRemove) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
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
        // Before Android 15 some widgets hold hardware bitmaps a software canvas can't draw; the thumbnail is then left
        // blank.
        val bmp = runCatching {
            snapshot(w, h) {
                it.scale(w / maxOf(1f, page.width.toFloat()), h / maxOf(1f, page.height.toFloat()))
                page.draw(it)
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
                            setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), 0)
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
                if (!locked)
                    setOnLongClickListener { v ->
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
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
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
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
                    setPadding(0, insets.top + (24 * dp).toInt(), 0, insets.bottom)
                    addView(text(getString(R.string.pages), 28f, 0xFFFFFFFF.toInt()).apply { gravity = Gravity.CENTER })
                    // The hint and the Remove target share one slot: Remove shows only while a page is held.
                    addView(
                        FrameLayout(context).apply {
                            addView(hint, FrameLayout.LayoutParams(-1, -1))
                            addView(remove, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
                        },
                        LinearLayout.LayoutParams(-1, (48 * dp).toInt()).apply {
                            setMargins(0, (16 * dp).toInt(), 0, (8 * dp).toInt())
                        },
                    )
                    addView(ScrollView(context).apply { addView(grid) }, LinearLayout.LayoutParams(-1, -2))
                    // At the top, not centred: a second row of pages would move every tile up.
                },
                FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { topMargin = (40 * dp).toInt() },
            )
        }
    val panel = panelView
    // Leaving (a page tapped, a tap outside, Back): it fades out over home, its tiles growing a little, as they settle.
    showOverlay(
        Overlay(
            OverlayKind.OVERVIEW,
            panel,
            exit = { done ->
                tiles.forEach { it.animate().scaleX(1.04f).scaleY(1.04f).setStartDelay(0).setDuration(180).start() }
                panel.animate().alpha(0f).setDuration(180).withEndAction(done).start()
            },
        ) {
            content.alpha = 1f
        },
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
    // The wallpaper alone behind it: home's icons read through the scrim and crowded the previews. Set after
    // showOverlay, whose closing of an earlier overview (reopened after "+") brings home back.
    content.alpha = 0f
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
        toast(R.string.layout_locked)
        return
    }
    editLayout { it.movePageTo(from, to) }
    then()
}

/** [then]: after the rebuild that removing it takes; the previews reopen by default. */
fun MainActivity.removePageAt(i: Int, then: () -> Unit = { reopenOverview() }) {
    if (locked) {
        toast(R.string.layout_locked)
        return
    }
    val n = pageLayout.pages // not pages.size: in the hold-home overview that counts its "+" card
    if (n == 1) {
        toast(R.string.page_last)
        return
    }
    val doRemove = {
        val (next, gone) = pageLayout.removePageAt(i)
        gone.flatMap { it.widgetIds }.forEach(host::deleteAppWidgetId)
        editLayout { next }
        // After the edit: syncPins reads the items to keep the pins they still use.
        gone.filter { it.isShortcut }.forEach { syncPins(it.pkg, it.user) }
        then()
    }
    if (items.none { it.page == i }) doRemove()
    else
        dialog()
            .setMessage(getString(R.string.page_remove_confirm, i + 1))
            .setPositiveButton(R.string.remove) { _, _ -> doRemove() }
            .setNegativeButton(R.string.cancel, null)
            .show()
}

/**
 * Drag handles on a widget's edges: the widget follows them, and tapping outside keeps the new size. Home stays as it
 * is behind (#121).
 */
fun MainActivity.showResize(cell: CellLayout, item: Item, v: View, minW: Int, minH: Int, canW: Boolean, canH: Boolean) {
    val frame = ResizeFrame(this, cell, item, v, minW, minH, canW, canH)
    showOverlay(
        Overlay(OverlayKind.RESIZE, frame) {
            val n = frame.result()
            val i = items.indexOf(item)
            if (n != item && i >= 0) replace(i, n)
            else v.layoutParams = CellLayout.CellParams(item.x, item.y, item.w, item.h) // the live preview, undone
        },
    )
}

@SuppressLint("ViewConstructor")
class ResizeFrame(
    private val a: MainActivity,
    private val cell: CellLayout,
    private val item: Item,
    private val widget: View,
    private val minW: Int,
    private val minH: Int,
    private val canW: Boolean,
    private val canH: Boolean,
) : View(a) {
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
                edge = handles(rc).indexOfFirst { (x, y) -> hypot(ev.x - x, ev.y - y) < 32 * a.dp }
                if (edge >= 0 && !(if (edge % 2 == 0) canW else canH)) edge = -1
                if (edge < 0 && !rc.contains(ev.x, ev.y)) a.closeOverlay()
            }
            MotionEvent.ACTION_MOVE ->
                if (edge >= 0) {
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

/** "Item removed · Undo" for 2.5 seconds, just above the navigation bar; [finalize] runs if it wasn't undone. */
// Finalize is skipped if the activity is destroyed within the 2.5 s; the next start frees that widget ID
// (MainActivity.onCreate).
fun MainActivity.showUndo(item: Item, finalize: () -> Unit) {
    if (!looks.on("undoBar")) {
        finalize()
        return
    }
    snackbar(getString(R.string.item_removed), onTimeout = finalize) {
        // Its cells may have been taken in the meantime: it then goes to the first free spot.
        if (items.any { it.page == item.page && overlaps(item.x, item.y, item.w, item.h, it.x, it.y, it.w, it.h) })
            addItem(
                if (isDock(item.page)) item.copy(w = sub, h = sub) else item,
                quiet = true,
            ) // a dock cell is one home icon
        else editItems { it += item }
    }
}

/** An M3 snackbar with Undo, just above the navigation bar, for [millis]; [onTimeout] runs if it wasn't undone. */
@SuppressLint("SetTextI18n")
fun VulcanActivity.snackbar(message: String, millis: Long = 2500, onTimeout: () -> Unit = {}, onUndo: () -> Unit) {
    // M3 snackbar: inverse surface with an inverse-primary action.
    val bar =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (48 * dp).toInt()
            val p = (16 * dp).toInt()
            setPadding(p, 0, p / 2, 0)
            background = rounded(m3.inverseSurface, 8 * dp)
            elevation = 6 * dp
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(text(message, 14f, m3.inverseOnSurface), LinearLayout.LayoutParams(0, -2, 1f))
            addView(
                text(getString(R.string.undo), 14f, m3.inversePrimary, medium = true).apply {
                    gravity = Gravity.CENTER
                    setPadding(p * 3 / 4, 0, p * 3 / 4, 0)
                    background = pressable(null, 20 * dp, m3.inversePrimary)
                },
                LinearLayout.LayoutParams(-2, (40 * dp).toInt()),
            )
        }
    bar.getChildAt(1).setOnClickListener {
        root.removeView(bar)
        onUndo()
    }
    root.addView(
        bar,
        FrameLayout.LayoutParams(
                minOf(root.width - (32 * dp).toInt(), (560 * dp).toInt()),
                -2,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            )
            .apply {
                // Settings doesn't keep [insets]; the window's own say where the navigation bar is.
                @Suppress("DEPRECATION")
                val nav = maxOf(insets.bottom, root.rootWindowInsets?.systemWindowInsetBottom ?: 0)
                bottomMargin = nav + (16 * dp).toInt()
            },
    )
    bar.translationY = 24 * dp
    bar.alpha = 0f
    bar.animate().translationY(0f).alpha(1f).setDuration(200).start()
    bar.postDelayed(
        {
            if (bar.parent != null) {
                root.removeView(bar)
                onTimeout()
            }
        },
        millis,
    )
}
