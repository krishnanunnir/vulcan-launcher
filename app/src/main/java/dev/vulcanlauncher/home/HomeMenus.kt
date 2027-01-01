package dev.vulcanlauncher.home

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Process
import android.speech.RecognizerIntent
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.vulcanlauncher.ActionService
import dev.vulcanlauncher.BadgeService
import dev.vulcanlauncher.FolderChild
import dev.vulcanlauncher.GroupChild
import dev.vulcanlauncher.HomeState
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.activityName
import dev.vulcanlauncher.drawer.EASE
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.menuX
import dev.vulcanlauncher.menuY
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.LEGACY_INTENT
import dev.vulcanlauncher.model.Outcome
import dev.vulcanlauncher.model.URI_ACTION
import dev.vulcanlauncher.model.chunks
import dev.vulcanlauncher.model.folderSwipeOpens
import dev.vulcanlauncher.model.isDrawerShortcut
import dev.vulcanlauncher.model.labelOrder
import dev.vulcanlauncher.model.name
import dev.vulcanlauncher.model.popupItemsOf
import dev.vulcanlauncher.model.shortcutAction
import dev.vulcanlauncher.model.urlAction
import dev.vulcanlauncher.settings.addToGroup
import dev.vulcanlauncher.settings.appSwitches
import dev.vulcanlauncher.settings.editApp
import dev.vulcanlauncher.settings.editGroup
import dev.vulcanlauncher.settings.editItem
import dev.vulcanlauncher.settings.pickAppIcon
import dev.vulcanlauncher.settings.pickItemIcon
import dev.vulcanlauncher.settings.sortDrawerFolder
import dev.vulcanlauncher.showSettings
import dev.vulcanlauncher.ui.legend
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.onHold
import dev.vulcanlauncher.ui.pickList
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.snackbar
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.viewBlur
import java.io.File
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Background loader for menu/shortcut/activity icons, so opening a menu never inflates drawables on the UI thread. */
private val menuIconLoader =
    java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "vulcan-menu-icons").apply { isDaemon = true }
    }

/** Shortcut drawable constant states, bounded as the drawer's faces are; shared across popup opens. */
private val shortcutIconStates = java.util.concurrent.ConcurrentHashMap<String, Drawable.ConstantState>()

private fun putShortcutIconState(key: String, d: Drawable) {
    if (shortcutIconStates.size >= 128) shortcutIconStates.clear()
    d.constantState?.let { shortcutIconStates[key] = it }
}

/** A Drawable slot that starts blank and receives its icon from [menuIconLoader] without changing menu layout. */
private class AsyncIconDrawable : Drawable() {
    @Volatile private var inner: Drawable? = null

    fun set(d: Drawable) {
        inner = d
        d.setBounds(bounds)
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        inner?.let {
            it.setBounds(bounds)
            it.draw(canvas)
        }
    }

    override fun getIntrinsicWidth() = inner?.intrinsicWidth ?: -1

    override fun getIntrinsicHeight() = inner?.intrinsicHeight ?: -1

    override fun setAlpha(alpha: Int) {
        inner?.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        inner?.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** The long-press menu, the home overview and menu, and the actions a gesture or a menu row can run. */
class HomeMenus(private val a: MainActivity) {
    // ---- Long-press menu ----

    /** One popup action tile, with an optional long-press shortcut (e.g. holding Edit opens the icon picker, #272). */
    private class PopupTile(
        val sym: String,
        val title: String,
        val click: () -> Unit,
        val onLong: (() -> Unit)? = null,
    )

    fun showPopup(anchor: View, payload: Any?) {
        val rows = ArrayList<View>()
        val tiles = ArrayList<PopupTile>()
        fun row(
            icon: Drawable,
            text: String,
            summary: String? = null,
            long: ((View) -> Unit)? = null,
            click: () -> Unit,
        ): View {
            // As Nova: a draggable row (a shortcut) shows a grip at its end.
            val grip =
                if (long != null && summary == null)
                    ImageView(a).apply { setImageDrawable(a.symbol("drag", a.m3.onSurfaceVariant, 20f)) }
                else null
            val view =
                a.listItem(icon, text, summary, trailing = grip, dense = true, summaryLines = 2) {
                        closeMenu()
                        click()
                    }
                    .apply {
                        // A drag that starts here closes the menu once it moves (see trackDrag).
                        if (long != null)
                            onHold { v ->
                                long(v)
                                if (a.drag.dragSource !== v) closeMenu()
                            }
                    }
            rows += view
            return view
        }
        fun tile(sym: String, title: String, onLong: (() -> Unit)? = null, click: () -> Unit) {
            tiles += PopupTile(sym, title, click, onLong)
        }
        val item = payload as? Item
        val app = a.drag.appOf(payload)
        // A "hidden" swipe-to-open folder wearing its first app's icon shows that app's shortcuts on hold (#276).
        val swipeFolderApp =
            item
                ?.takeIf {
                    it.folder && it.icon == "first" && folderSwipeOpens(it.swipe, a.looks.on("folderSwipe"))
                }
                ?.children
                ?.firstOrNull { it.isApp }
                ?.let { a.repo.app(it) }
        val shortcutApp = app ?: swipeFolderApp
        // Popup actions (popupItems): the optional tiles each show on home, in the drawer, or both.
        val place = if (payload is App || payload is GroupChild) "drawer" else "home"
        val chosen = popupItemsOf(a.looks.str("popupItems"))
        fun shown(action: String) = "$action.$place" in chosen
        // A pinned shortcut has no app item of its own: the app owning its package gives it the info tile and
        // notification
        // row (not that app's shortcuts, widgets or uninstall). A shortcut inside a folder is the folder's child at its
        // index.
        val shortcut = item?.takeIf { it.isShortcut } ?: (payload as? FolderChild)?.child?.takeIf { it.isShortcut }
        val owner =
            app ?: shortcut?.let { s -> a.repo.apps.values.firstOrNull { it.pkg == s.pkg && it.serial == s.user } }
        if (shortcutApp != null && a.looks.on("popupShortcuts"))
            a.repo.shortcutsFor(shortcutApp).forEach { s ->
                val key = "${s.`package`}/${s.id}/${s.userHandle?.hashCode() ?: 0}"
                val cached = shortcutIconStates[key]?.newDrawable(a.resources)
                val icon: Drawable = cached ?: AsyncIconDrawable()
                row(
                    icon,
                    s.shortLabel?.toString() ?: "",
                    long = if (a.locked) null else { v -> a.drag.startDrag(v, s) },
                ) {
                    a.startShortcut(s.`package`, s.id, s.userHandle, anchor)
                }
                if (cached == null) {
                    val holder = icon as AsyncIconDrawable
                    menuIconLoader.execute {
                        val loaded = runCatching { a.repo.shortcutIcon(s) }.getOrNull()
                        if (loaded != null) {
                            putShortcutIconState(key, loaded)
                            a.runOnUiThread {
                                if (!a.isDestroyed) holder.set(loaded.constantState?.newDrawable(a.resources) ?: loaded)
                            }
                        }
                    }
                }
            }
        if (owner != null && a.looks.on("popupNotifications")) {
            // The newest only, as Launcher3 shows one notification at a time.
            BadgeService.byPackage[a.repo.badgeKey(owner.pkg, owner.serial)].orEmpty()
                .sortedByDescending { it.postTime }
                .take(1)
                .forEach { n ->
                    val extras = n.notification.extras
                    val title = runCatching { extras?.getCharSequence("android.title") }.getOrNull() ?: ""
                    val body = runCatching { extras?.getCharSequence("android.text") }.getOrNull() ?: ""
                    row(
                        a.symbol("notifications"),
                        title.toString(),
                        body.toString(),
                        long = { BadgeService.instance?.cancelNotification(n.key) },
                    ) {
                        n.notification.contentIntent?.let { ci ->
                            runCatching { ci.sendAllowed() }
                                .onSuccess {
                                    a.leftForApp()
                                    if (a.drawerOrNull?.visible == true && a.looks.on("closeAfterLaunch"))
                                        a.drawerOrNull?.hide(animate = false)
                                    if (a.overlays.panel?.kind == OverlayKind.FOLDER) a.closeOverlay(animate = false)
                                }
                        }
                    }
                }
        }
        when {
            app != null && (payload is App || payload is GroupChild) -> {
                if (!a.locked) tile("add", a.getString(R.string.menu_add)) { a.addToHome(app) }
                tile("edit", a.getString(R.string.edit), onLong = { a.pickAppIcon(app) }) { a.editApp(app) }
                val hidden = app.key in a.repo.spaces.hidden
                if (hidden || shown("hide"))
                    tile(if (hidden) "show" else "hide", a.getString(if (hidden) R.string.unhide else R.string.hide)) {
                        toggleHidden(app.key)
                    }
                tile("tabs", a.getString(R.string.menu_group)) { a.addToGroup(app.key) }
                if (payload is GroupChild) tile("close", a.getString(R.string.remove)) { a.removeFromGroup(payload) }
                // From the frequent row: keep it out of it. Anywhere else, while it's kept out: the way back.
                val kept = app.key in a.store.unsuggested()
                if (kept || a.drawerOrNull?.suggests(app.key) == true)
                    tile(
                        if (kept) "star" else "close",
                        a.getString(if (kept) R.string.suggest_again else R.string.dont_suggest),
                    ) {
                        suggest(app, kept)
                    }
            }
            item != null -> {
                val locked = a.locked
                if (!locked && !item.isBlock)
                    tile("edit", a.getString(R.string.edit), onLong = { a.pickItemIcon(item) }) { a.editItem(item) }
                // A shortcut or link can leave home for the app drawer, where the drawer's own menu brings it back
                // (#243).
                if (!locked && isDrawerShortcut(item))
                    tile("apps", a.getString(R.string.move_to_drawer)) { a.moveToDrawer(item) }
                if (!locked && item.folder)
                    a.folderActions(item).forEach { (sym, title, click) -> tile(sym, title, click = click) }
                if (!locked && item.isBlock)
                    tile("resize", a.getString(R.string.resize)) { a.widgetFlow.resizeWidget(item) }
                // A widget's own settings change what it shows, not where it is, so a locked layout keeps them.
                val widget = if (item.isWidget) a.awm.getAppWidgetInfo(a.widgetFlow.shownWidget(item)) else null
                if (widget.isReconfigurable())
                    tile("settings", a.getString(R.string.settings)) {
                        if (
                            !a.handOffs.launchWidgetSetup(
                                a,
                                a.host,
                                a.widgetFlow.shownWidget(item),
                                REQ_RECONFIG,
                                profile = widget?.profile,
                            )
                        )
                            a.toast(R.string.cant_open, widget!!.loadLabel(a.packageManager))
                    }
                if (!locked && item.isWidget && item.children.isNotEmpty() && a.widgetFlow.shownWidget(item) != -1)
                    tile("widgets", a.getString(R.string.unstack)) { a.widgetFlow.unstack(item) }
                if (!locked && item.isWidget) {
                    tile("padding", a.getString(R.string.widget_padding)) { a.padWidget(item) }
                    // Below Android 12 there's no way to recolour another app's widget.
                    // shortcut: Android 17 refuses a launcher's widget colours ("no resources were overlaid"), so
                    // Color is left off there; open it to 37 once a recoloured widget changes on it.
                    if (supportsWidgetColors()) tile("palette", a.getString(R.string.tab_color)) { a.tintWidget(item) }
                }
                // Only where it shows: overlap on, and another item sharing its cells.
                if (!locked && item.isBlock && a.looks.on("widgetOverlap"))
                    drawnUnder(a.items, item)?.let { under ->
                        tile("layers", a.getString(if (under) R.string.bring_to_front else R.string.send_to_back)) {
                            a.restack(item, front = under)
                        }
                    }
                if (!locked && item.isClock) {
                    val big = a.views[item]?.tag == true
                    tile("clock", a.getString(if (big) R.string.glanceStyle_date else R.string.glanceStyle_clock)) {
                        a.looks["glanceStyle"] = if (big) "date" else "clock"
                        a.rebuild()
                    }
                }
                if (locked) tile("unlock", a.getString(R.string.unlock)) { a.layoutLock.ask() }
                else
                    tile("close", a.getString(R.string.remove)) {
                        a.removeItem(item)
                        a.render()
                    }
            }
            payload is Group -> {
                if (!a.locked)
                    tile("add", a.getString(R.string.menu_add)) { a.drag.groupItem(payload)?.let(a::addItem) }
                if (payload.type == GroupType.FOLDER && payload.apps.size > 1)
                    tile("sort", a.getString(R.string.folder_sort)) { a.sortDrawerFolder(payload) }
                tile("edit", a.getString(R.string.edit)) { a.editGroup(payload) }
            }
            payload is FolderChild && !a.locked -> {
                val child = payload.child
                if (!child.isBlock) {
                    val replaceChild: (Item) -> Unit = { new ->
                        // Into the folder as it is now, at the place the child holds now.
                        a.folderOf(payload)?.let { f ->
                            f.children
                                .indexOf(child)
                                .takeIf { it >= 0 }
                                ?.let { j ->
                                    a.setFolderChildren(f, f.children.toMutableList().apply { set(j, new) })
                                }
                        }
                    }
                    tile(
                        "edit",
                        a.getString(R.string.edit),
                        onLong = { a.pickItemIcon(child, replace = replaceChild) },
                    ) {
                        a.editItem(child, swipes = true, replace = replaceChild)
                    }
                }
                tile("close", a.getString(R.string.remove)) { a.removeFromFolder(payload) }
            }
            payload is FolderChild -> tile("unlock", a.getString(R.string.unlock)) { a.layoutLock.ask() }
        }
        if (owner != null) {
            tile("info", a.getString(R.string.app_info)) {
                runCatching {
                    a.launcherApps.startAppDetailsActivity(owner.info.componentName, owner.info.user, null, null)
                }
            }
            // The optional ones last, so every app's other tiles keep their places.
            if (app != null && place == "home" && shown("hide")) {
                val hidden = app.key in a.repo.spaces.hidden
                tile(if (hidden) "show" else "hide", a.getString(if (hidden) R.string.unhide else R.string.hide)) {
                    toggleHidden(app.key)
                }
            }
            app?.takeIf { shown("store") }
                ?.let(::storePage)
                ?.let { page ->
                    tile("download", a.getString(R.string.tile_store)) { startAny(page) }
                }
            if (app != null && shown("widgets") && a.widgetFlow.hasWidgets(app))
                tile("widgets", a.getString(R.string.widgets)) {
                    val open = {
                        a.drawerOrNull?.let { d ->
                            d.closeOnStop = true
                            if (d.visible) d.hide(animate = false)
                        }
                        a.widgetFlow.pickWidget(app.pkg, user = app.info.user)
                    }
                    if (a.locked) a.layoutLock.ask(open) else open()
                }
            if (app != null && shown("saveApk")) tile("archive", a.getString(R.string.save_apk)) { saveApk(app) }
            if (app != null && shown("uninstall") && !isSystemApp(app))
                tile("delete", a.getString(R.string.uninstall)) { a.uninstall(app) }
        } else {
            // A greyed app (#173): its info page is where it is turned back on.
            (item ?: (payload as? FolderChild)?.child)
                ?.takeIf { !it.folder && !it.isBlock && it.pkg.isNotEmpty() }
                ?.let { i -> a.repo.appInfo(i)?.let { i to it } }
                ?.let { (i, info) ->
                    tile("info", a.getString(R.string.app_info)) {
                        runCatching {
                            a.launcherApps.startAppDetailsActivity(
                                ComponentName(info.packageName, i.cls.ifEmpty { info.packageName }),
                                android.os.UserHandle.getUserHandleForUid(info.uid),
                                null,
                                null,
                            )
                        }
                    }
                }
        }
        if (rows.isEmpty() && tiles.isEmpty()) return
        // Lined up with the icon itself, not its cell; clear of its label.
        val at =
            screenRect(anchor).apply {
                screenRect((anchor as? IconView)?.image ?: anchor).let {
                    left = it.left
                    right = it.right
                }
            }
        // An app's menu is always tiles, so it has the same shape for every app and the hand learns where each one is.
        // Others (folders, widgets) are rarer and vary: four or fewer read as rows (addActions).
        showMenu(at, narrow = app == null && tiles.size <= 4) {
            rows.forEachIndexed { i, r ->
                // Separate (popupStyle): each shortcut and the notification are panels of their own.
                if (i > 0 && a.looks.str("popupStyle") == "separate") addView(hairline())
                addView(r)
            }
            if (rows.isNotEmpty() && tiles.isNotEmpty()) addView(hairline())
            if (app != null) addPopupTiles(tiles, 4) else addPopupActions(tiles, 4, lead = emptySet())
        }
    }

    /** The open long-press or home menu, an overlay inside this window. */
    val menu
        get() = a.overlays.menu

    /** Touches go through at once; it only fades out. */
    fun closeMenu() = a.overlays.close(menu)

    /** [v]'s bounds in this window. */
    fun screenRect(v: View): Rect {
        val a = IntArray(2).also { v.getLocationInWindow(it) }
        val r = IntArray(2).also { this@HomeMenus.a.root.getLocationInWindow(it) }
        return Rect(a[0] - r[0], a[1] - r[1], a[0] - r[0] + v.width, a[1] - r[1] + v.height)
    }

    /**
     * A glass popover menu next to [anchor] (window coordinates): above it if there's room, else below. It reveals out
     * of the anchor. Drawn inside this window rather than as a PopupWindow: a drag started from another window never
     * delivers its end event here. A [narrow] menu (rows only) is Launcher3's 216dp; tiles need 264dp for their
     * legends. As Nova's: it lines up with the anchor's left edge (its right edge when that doesn't fit), and an arrow
     * points at it.
     */
    fun showMenu(anchor: Rect, narrow: Boolean = false, build: LinearLayout.() -> Unit) {
        // Wider with a larger system font size, so the tracked tile legends don't clip.
        val margin = (8 * a.dp).toInt()
        val w =
            minOf(
                ((if (narrow) 216 else 264) * a.dp * maxOf(1f, a.resources.configuration.fontScale)).toInt(),
                a.root.width - 2 * margin,
            )
        menuWidth = w
        // popupStyle: one panel with round (Nova's off: 24 dp) or square (8 dp) corners, or each section its own panel.
        val look = a.looks.str("popupStyle")
        val separate = look == "separate"
        val box =
            LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                val p = (6 * a.dp).toInt()
                setPadding(0, p, 0, p)
                build()
            }
        val content = if (separate) panels(box) else box
        val card =
            android.widget.ScrollView(a).apply {
                isVerticalScrollBarEnabled = false
                if (!separate) {
                    a.frost(this, (if (look == "square") 8 else 24) * a.dp)
                    clipToOutline = true
                }
                addView(content)
            }
        content.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val maxH = maxOf((120 * a.dp).toInt(), a.root.height - a.insets.top - a.insets.bottom - 2 * margin)
        val x = menuX(anchor.left, anchor.right, w, a.root.width, margin)
        // As Launcher3: above the anchor if there's room, else below.
        val (y, h) =
            menuY(
                anchor.top,
                anchor.bottom,
                minOf(content.measuredHeight, maxH),
                a.insets.top,
                a.root.height - a.insets.bottom,
                margin,
            )
        if (content.measuredHeight > h) {
            card.isVerticalScrollBarEnabled = true
            card.isVerticalFadingEdgeEnabled = true
            card.setFadingEdgeLength((24 * a.dp).toInt())
        }
        val up = y >= anchor.bottom
        // When menuY falls back to overlapping a tall/full-height anchor, hide the arrow so it never floats over the
        // card (#100).
        val overlapsAnchor = y < anchor.bottom && y + h > anchor.top
        // As Nova: an arrow joins the menu to its anchor, in the menu's own glass (or housing) with its hairline edge.
        // Its base overlaps the panel by the edge's width, covering the edge there so the two read as one shape.
        // ponytail: on Samsung's blur the arrow is the glass tint without the blur behind it; close, not identical.
        val glass = a.viewBlur
        val fill = if (glass) a.frostTint() else a.m3.raised
        // The seam covers the glass's hairline, or the housing's 1 dp rim (housingFace).
        val aw = (20 * a.dp).toInt()
        val ah = (10 * a.dp).toInt()
        val seam = if (glass) maxOf(1, (a.dp / 2).roundToInt()) else a.dp.roundToInt() + 1
        val inset = (24 * a.dp).toInt() // clear of the panel's rounded corners
        val ax = (anchor.centerX() - aw / 2).coerceIn(x + inset, maxOf(x + inset, x + w - aw - inset))
        val arrow =
            object : View(a) {
                    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = fill }
                    val edge =
                        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                            color = a.frostEdge()
                            style = android.graphics.Paint.Style.STROKE
                            strokeWidth = a.dp / 2
                        }

                    override fun onDraw(c: android.graphics.Canvas) {
                        val wd = width.toFloat()
                        val tip = if (up) 0f else height.toFloat()
                        val base = if (up) ah.toFloat() else seam.toFloat()
                        c.drawPath(
                            android.graphics.Path().apply {
                                moveTo(0f, base)
                                lineTo(wd / 2, tip)
                                lineTo(wd, base)
                                close()
                            },
                            paint,
                        )
                        if (up) c.drawRect(0f, base, wd, height.toFloat(), paint)
                        else c.drawRect(0f, 0f, wd, base, paint)
                        if (glass) {
                            c.drawLine(0f, base, wd / 2, tip, edge)
                            c.drawLine(wd / 2, tip, wd, base, edge)
                        }
                    }
                }
                .apply {
                    elevation = card.elevation
                    outlineProvider = null
                    if (overlapsAnchor) visibility = View.GONE
                }
        val shade =
            FrameLayout(a).apply {
                // Separate panels cast their shadows past the card's edges; a menu that scrolls keeps its clip.
                if (separate && content.measuredHeight <= h) {
                    clipChildren = false
                    card.clipChildren = false
                }
                setOnClickListener { closeMenu() }
                // No drag listener: a drag goes to the view under the finger, so a folder window reordering its icons
                // keeps
                // itself open (trackDrag's keepOverlay) instead of this full-screen shade closing it on the first move
                // (#1).
                // LEFT, not the default START: x is measured from the left edge in right-to-left languages too.
                addView(
                    card,
                    FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.LEFT).apply {
                        leftMargin = x
                        topMargin = y
                    },
                )
                addView(
                    arrow,
                    FrameLayout.LayoutParams(aw, ah + seam, Gravity.TOP or Gravity.LEFT).apply {
                        leftMargin = ax
                        topMargin = if (up) y - ah else y + h - seam
                    },
                )
            }
        a.showOverlay(
            Overlay(
                OverlayKind.MENU,
                shade,
                exit = { done -> shade.animate().alpha(0f).setDuration(120).withEndAction(done).start() },
            ) {
                if (a.drag.homeState == HomeState.OVERVIEW) a.drag.setHomeState(HomeState.NORMAL)
            },
        )
        // As Nova: the panel reveals out of the anchor, then its contents fade in.
        // ponytail: a circular reveal; Launcher3 reveals a growing rounded rectangle.
        card.visibility = View.INVISIBLE
        if (!overlapsAnchor) {
            arrow.alpha = 0f
            arrow.animate().alpha(1f).setDuration(100).start()
        }
        for (i in 0 until content.childCount) content.getChildAt(i).apply {
            alpha = 0f
            animate().alpha(1f).setStartDelay(90).setDuration(150).start()
        }
        a.afterLayout(card) {
            if (!card.isAttachedToWindow) return@afterLayout
            card.visibility = View.VISIBLE
            android.view.ViewAnimationUtils.createCircularReveal(
                    card,
                    if (overlapsAnchor) card.width / 2 else ax - x + aw / 2,
                    if (overlapsAnchor) card.height / 2 else if (up) 0 else card.height,
                    0f,
                    hypot(card.width.toFloat(), card.height.toFloat()),
                )
                .apply {
                    duration = 220
                    interpolator = EASE
                }
                .start()
        }
    }

    /** Width of the menu being built by [showMenu]. */
    private var menuWidth = 0

    /** Separate (popupStyle): [box]'s sections, split at its hairlines, as panels of their own 6 dp apart. */
    private fun panels(box: LinearLayout): LinearLayout {
        val kids = (0 until box.childCount).map(box::getChildAt)
        box.removeAllViews()
        val sections =
            kids.fold(ArrayList<MutableList<View>>().apply { add(ArrayList()) }) { acc, v ->
                if (v.tag === HAIRLINE) acc += ArrayList<View>() else acc.last() += v
                acc
            }
        val gap = (6 * a.dp).toInt()
        return LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            sections
                .filter { it.isNotEmpty() }
                .forEachIndexed { i, views ->
                    addView(
                        LinearLayout(a).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(0, gap, 0, gap)
                            a.frost(this, 20 * a.dp)
                            views.forEach { addView(it) }
                        },
                        LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = gap },
                    )
                }
        }
    }

    /**
     * A menu's actions, combining Launcher3 and Nova: the [lead] ones (by symbol, Launcher3's own picks) as labelled
     * rows, the power extras as icon tiles under them. Four or fewer are all rows: a few tiles in a wide panel looked
     * unfinished.
     */
    fun LinearLayout.addActions(actions: List<Triple<String, String, () -> Unit>>, maxCols: Int, lead: Set<String>) =
        addPopupActions(actions.map { (sym, title, click) -> PopupTile(sym, title, click) }, maxCols, lead)

    private fun LinearLayout.addPopupActions(actions: List<PopupTile>, maxCols: Int, lead: Set<String>) {
        val (rows, tiles) = if (actions.size <= 4) actions to emptyList() else actions.partition { it.sym in lead }
        rows.forEach { t ->
            addView(
                a.listItem(a.symbol(t.sym, actionInk(t.sym, a.m3.onSurfaceVariant)), t.title, dense = true) {
                        closeMenu()
                        t.click()
                    }
                    .apply {
                        if (t.onLong != null)
                            onHold {
                                closeMenu()
                                t.onLong.invoke()
                            }
                    },
            )
        }
        if (rows.isNotEmpty() && tiles.isNotEmpty()) addView(hairline())
        addPopupTiles(tiles, maxCols)
    }

    /** Removing and uninstalling read as destructive at a glance. */
    private fun actionInk(sym: String, normal: Int) = if (sym == "close" || sym == "delete") a.m3.error else normal

    /**
     * Icon-over-label action tiles for a menu: up to [maxCols] to a row, fewer when a large font makes the legends
     * wide.
     */
    private fun LinearLayout.addPopupTiles(tiles: List<PopupTile>, maxCols: Int) {
        if (tiles.isEmpty()) return
        val pad = (6 * a.dp).toInt()
        val views = tiles.map { t ->
            (if (a.m3.housing) a.legend(t.title, 10f) else a.text(t.title, 11f, a.m3.onSurfaceVariant)).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                compoundDrawablePadding = (6 * a.dp).toInt()
                setCompoundDrawablesWithIntrinsicBounds(
                    null,
                    a.symbol(t.sym, actionInk(t.sym, a.m3.onSurface), 22f),
                    null,
                    null,
                )
                setPadding(0, (12 * a.dp).toInt(), 0, (10 * a.dp).toInt())
                background = a.pressable(null, 16 * a.dp)
                setOnClickListener {
                    closeMenu()
                    t.click()
                }
                if (t.onLong != null)
                    onHold {
                        closeMenu()
                        t.onLong.invoke()
                    }
            }
        }
        val widest =
            views.maxOfOrNull {
                it.measure(0, 0)
                it.measuredWidth
            } ?: 1
        // Balanced lines (5 tiles as 3 + 2, not 4 + 1), so no tile sits alone under a full row.
        val fit = ((menuWidth - 2 * pad) / maxOf(1, widest)).coerceIn(1, maxCols)
        val lines = (tiles.size + fit - 1) / fit
        val cols = (tiles.size + lines - 1) / lines
        views.chunks(cols).forEach { chunk ->
            addView(
                LinearLayout(context).apply {
                    setPadding(pad, 0, pad, 0)
                    chunk.forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
                    // Keep tiles the same width in a short last row.
                    repeat(cols - chunk.size) { addView(View(context), LinearLayout.LayoutParams(0, 0, 1f)) }
                },
            )
        }
    }

    /** A hairline between menu sections. */
    private fun hairline() =
        View(a).apply {
            tag = HAIRLINE
            setBackgroundColor(a.m3.onSurface and 0xFFFFFF or 0x1F000000)
            layoutParams =
                LinearLayout.LayoutParams(-1, maxOf(1, (a.dp / 2).toInt())).apply {
                    setMargins(0, (6 * a.dp).toInt(), 0, (6 * a.dp).toInt())
                }
        }

    /**
     * [app]'s listing in the store that installed it, for the popup's Store tile. Null when no store did (sideloaded,
     * preinstalled, another profile's) or that store can't open market: links.
     */
    // ponytail: a store without market: links (Galaxy Store) gets no tile; fall back to the default store if asked.
    private fun storePage(app: App): Intent? {
        val pm = a.packageManager
        val installer =
            runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(app.pkg).installingPackageName
                else @Suppress("DEPRECATION") pm.getInstallerPackageName(app.pkg)
            }
                .getOrNull() ?: return null
        val page =
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=${app.pkg}")).setPackage(installer)
        return page.takeIf { pm.resolveActivity(it, 0) != null }
    }

    /**
     * Save APK: Android's own "Save to" picker with the name filled in, so no storage permission; [apkPicked] writes.
     * The hand-off holds the app (package, user serial) and the name, so a home restarted meanwhile still saves it.
     */
    private fun saveApk(app: App) {
        val split = !app.info.applicationInfo.splitSourceDirs.isNullOrEmpty()
        val version = runCatching { a.packageManager.getPackageInfo(app.pkg, 0).versionName }.getOrNull()
        val name = apkFileName(a.repo.label(app), version, split)
        // An .apks under the APK type would get ".apk" added by the picker; a plain binary keeps its name.
        val type = if (split) "application/octet-stream" else "application/vnd.android.package-archive"
        a.handOffs.launch(
            a,
            REQ_SAVE_APK,
            Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type)
                .putExtra(Intent.EXTRA_TITLE, name),
            "${app.pkg} ${app.serial} $name",
        )
    }

    /**
     * The picker's answer for Save APK's [payload]: copies the app's installed files to [uri] off the main thread. The
     * app is looked up again (it may have gone, or home restarted before its apps loaded); any failure removes the
     * empty file and says so.
     */
    fun apkPicked(payload: String, uri: android.net.Uri?, end: HandOffEnd) {
        val (pkg, serial, name) = payload.split(" ", limit = 3).takeIf { it.size == 3 } ?: return
        if (end == HandOffEnd.FAILED) return a.toast(R.string.apk_not_saved, name)
        if (uri == null) return
        val user = a.repo.userOfOrNull(serial.toLongOrNull() ?: 0L) ?: return a.toast(R.string.apk_not_saved, name)
        val resolver = a.contentResolver
        Thread {
            val ok = runCatching {
                val info = a.launcherApps.getApplicationInfo(pkg, 0, user)
                val base = info.sourceDir ?: info.publicSourceDir ?: error("missing sourceDir")
                resolver.openOutputStream(uri, "wt")!!.use {
                    writeApk(it, File(base), info.splitSourceDirs.orEmpty().filterNotNull().map(::File))
                }
            }
                .isSuccess
            if (!ok) runCatching { android.provider.DocumentsContract.deleteDocument(resolver, uri) }
            a.runOnUiThread { a.toast(if (ok) R.string.apk_saved else R.string.apk_not_saved, name) }
        }
            .start()
    }

    private fun suggest(app: App, on: Boolean) {
        a.store.suggest(app.key, on)
        a.drawerOrNull?.refresh()
        if (!on) a.snackbar(a.getString(R.string.not_suggested, a.repo.label(app))) { suggest(app, true) }
    }

    private fun isSystemApp(a: App) =
        a.info.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0

    private fun toggleHidden(key: String) {
        val hidden = a.repo.spaces.hidden
        if (!hidden.remove(key)) hidden += key
        a.repo.spaces.setHidden(hidden)
        a.drawerOrNull?.refresh()
    }

    // ---- Home menu, widgets and shortcuts ----

    /**
     * Nova's hold on empty space: the page shrinks into its outline (as while dragging), the dock steps aside, and the
     * main home actions sit at the bottom as large buttons; More has the rest ([homeMore]). Tap anywhere or Back to
     * leave.
     */
    fun homeOverview(animate: Boolean = true) {
        closeMenu()
        val row = LinearLayout(a)
        homeButtons(row)
        val shade =
            FrameLayout(a).apply {
                // Off the buttons, touches go to the shrunk pages: swipe between them, tap one to open it, hold one to
                // move it.
                @SuppressLint("ClickableViewAccessibility")
                setOnTouchListener { _, ev ->
                    a.drag.toWorkspace(ev)
                    true
                }
                addView(
                    row,
                    FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                        val p = (16 * a.dp).toInt()
                        setMargins(p, 0, p, a.insets.bottom + (24 * a.dp).toInt())
                    },
                )
            }
        a.showOverlay(
            Overlay(
                OverlayKind.MENU,
                shade,
                exit = { done -> shade.animate().alpha(0f).setDuration(120).withEndAction(done).start() },
            ) {
                if (a.drag.homeState == HomeState.OVERVIEW) a.drag.setHomeState(HomeState.NORMAL)
            },
        )
        row.measure(
            View.MeasureSpec.makeMeasureSpec(a.root.width - (32 * a.dp).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.UNSPECIFIED,
        )
        a.drag.springBottom = row.measuredHeight + a.insets.bottom + (24 * a.dp).toInt()
        a.root.tick()
        a.drag.setHomeState(HomeState.OVERVIEW, animate)
        a.drag.springBottom = 0
    }

    /** [homeOverview]'s main buttons, into [row]. */
    private fun homeButtons(row: LinearLayout): Unit =
        fillHomeRow(
            row,
            listOf(
                    Triple("image", a.getString(R.string.wallpaper)) {
                        closeMenu()
                        perform("wallpaper")
                    },
                    Triple("widgets", a.getString(R.string.widgets)) {
                        closeMenu()
                        a.widgetFlow.pickWidget()
                    },
                    Triple("carousel", a.getString(R.string.pages)) {
                        closeMenu()
                        a.showOverview()
                    },
                    Triple("settings", a.getString(R.string.settings)) {
                        closeMenu()
                        a.showSettings()
                    },
                    Triple("more", a.getString(R.string.home_more)) { homeMore(row) },
                )
                .filter { !a.locked || it.first != "widgets" },
        )

    /**
     * More: the same row turns into Back, Shortcuts, Clock and Lock, in the same style and place, so nothing new lands
     * on the page. Back turns it into the main buttons again; an action, a tap outside or the Back key closes it all.
     */
    private fun homeMore(row: LinearLayout): Unit =
        fillHomeRow(
            row,
            ArrayList<Triple<String, String, () -> Unit>>().apply {
                add(Triple("back", a.getString(R.string.back)) { homeButtons(row) })
                if (!a.locked) {
                    add(
                        Triple("add", a.getString(R.string.menu_add)) {
                            closeMenu()
                            addShortcutMenu()
                        },
                    )
                    add(
                        Triple("clock", a.getString(R.string.clock)) {
                            closeMenu()
                            addClock()
                        },
                    )
                }
                add(
                    Triple(
                        if (a.locked) "unlock" else "lock",
                        a.getString(if (a.locked) R.string.unlock else R.string.lock),
                    ) {
                        closeMenu()
                        perform("locklayout")
                    },
                )
                // Android's own Settings: it changes nothing on home, so a locked layout shows it too.
                add(
                    Triple("settings", a.getString(R.string.system_settings)) {
                        closeMenu()
                        startAny(Intent(android.provider.Settings.ACTION_SETTINGS))
                    },
                )
            },
        )

    /** Fills [row] with [entries] as large buttons: fading in when it's new, cross-fading when it had some. */
    private fun fillHomeRow(row: LinearLayout, entries: List<Triple<String, String, () -> Unit>>) {
        val ink = a.looks.color("labelColor")
        val fill = {
            row.removeAllViews()
            entries.forEach { (sym, title, click) ->
                row.addView(homeButton(sym, title, ink, click), LinearLayout.LayoutParams(0, -2, 1f))
            }
            // One size for every label, small enough for the longest (German cut "Einstellungen", L4-07); sizing each
            // button on its own mixed sizes across the row (d0dd2fc).
            a.afterLayout(row) {
                val labels = (0 until row.childCount).mapNotNull { row.getChildAt(it) as? TextView }
                if (labels.isEmpty()) return@afterLayout
                val sp =
                    sharedLabelSp(
                        labels.map { it.paint.measureText(it.text.toString()) },
                        labels.minOf { it.width - it.compoundPaddingLeft - it.compoundPaddingRight }.toFloat(),
                        HOME_BUTTON_SP,
                    )
                if (sp < HOME_BUTTON_SP) labels.forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp) }
            }
            row.animate().alpha(1f).setDuration(150).start()
        }
        if (row.childCount == 0) {
            row.alpha = 0f
            fill()
        } else row.animate().alpha(0f).setDuration(100).withEndAction(fill).start()
    }

    /** One of [homeOverview]'s buttons: its symbol over its title, in the labels' colour. */
    private fun homeButton(sym: String, title: String, ink: Int, click: () -> Unit) =
        a.text(title, HOME_BUTTON_SP, ink).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            compoundDrawablePadding = (8 * a.dp).toInt()
            setCompoundDrawablesWithIntrinsicBounds(null, a.symbol(sym, ink, 32f), null, null)
            setPadding(0, (12 * a.dp).toInt(), 0, (12 * a.dp).toInt())
            background = a.pressable(null, 16 * a.dp, ink)
            setOnClickListener { click() }
        }

    /** As a clock widget: one row across the page, sized and moved like one. */
    private fun addClock() {
        a.addItem(Item(0, 0, 0, a.looks.cols * a.sub, a.sub, action = "clock"))
    }

    /** Home's own menu at [at]: the finger, or the middle of the screen for the Menu key, which has no place. */
    fun homeMenu(
        at: Rect = Rect(a.lastDown.x.toInt(), a.lastDown.y.toInt(), a.lastDown.x.toInt(), a.lastDown.y.toInt()),
    ) {
        val entries =
            listOf(
                    Triple("image", a.getString(R.string.wallpaper)) { perform("wallpaper") },
                    Triple("widgets", a.getString(R.string.widgets)) { a.widgetFlow.pickWidget() },
                    Triple("add", a.getString(R.string.menu_add)) { addShortcutMenu() },
                    Triple("carousel", a.getString(R.string.pages)) { a.showOverview() },
                    Triple("clock", a.getString(R.string.clock)) { addClock() },
                    Triple(
                        if (a.locked) "unlock" else "lock",
                        a.getString(if (a.locked) R.string.unlock else R.string.lock),
                    ) {
                        perform("locklayout")
                    },
                    Triple("settings", a.getString(R.string.settings)) { a.showSettings() },
                )
                .filter { !a.locked || it.first !in listOf("widgets", "add", "clock") }
        showMenu(at, narrow = entries.size <= 4) {
            addActions(entries, 4, lead = setOf("image", "widgets", "settings"))
        }
    }

    /**
     * The widget picker, as Launcher3's: a row per app (icon, name, how many widgets), A to Z; tapping one opens its
     * widgets under it, A to Z, and closes the last one opened (#18). For one app ([pkg], or only one has widgets), its
     * widgets alone.
     */
    private fun addShortcutMenu() {
        val options =
            listOf(
                    R.string.now_card_apps,
                    R.string.launcher_action,
                    R.string.app_shortcut,
                    R.string.activity,
                    R.string.intent_uri_item,
                )
                .map(a::getString)
                .toTypedArray()
        a.sheet()
            .setTitle(R.string.add_to_home)
            .setItems(options) { _, which ->
                when (which) {
                    // Several apps at once, ticked in the list a folder's Select apps uses.
                    0 -> a.appSwitches(a.getString(R.string.add_to_home), emptyList()) { a.addApps(it) }
                    1 ->
                        a.pickAction(a.getString(R.string.launcher_action), shortcut = false) {
                            a.addItem(Item(0, 0, 0, a.sub, a.sub, action = it))
                        }
                    2 -> {
                        if (!a.launcherApps.hasShortcutHostPermission()) {
                            a.toast(R.string.shortcut_requires_home)
                            return@setItems
                        }
                        val pm = a.packageManager
                        val list =
                            pm.queryIntentActivities(Intent(Intent.ACTION_CREATE_SHORTCUT), 0)
                                .filter { it.activityInfo.packageName != a.packageName }
                                .sortedWith(compareBy(labelOrder()) { it.loadLabel(pm).toString() })
                        // Each with its app's icon and name: shortcut names alone ("Contact", "Direct dial") don't say
                        // whose they are. Icons inflate off the UI thread into the shown rows.
                        val rows: List<Pair<Drawable?, CharSequence>> = list.map { info ->
                            val slot = AsyncIconDrawable()
                            menuIconLoader.execute {
                                val loaded = runCatching { info.loadIcon(pm) }.getOrNull()
                                if (loaded != null)
                                    a.runOnUiThread {
                                        if (!a.isDestroyed)
                                            slot.set(loaded.constantState?.newDrawable(a.resources) ?: loaded)
                                    }
                            }
                            (slot as Drawable) to info.loadLabel(pm)
                        }
                        a.pickList(
                            a.getString(R.string.app_shortcut),
                            rows,
                            appIcon = true,
                            summaries = list.map { it.activityInfo.applicationInfo.loadLabel(pm) },
                        ) { i ->
                            a.widgetFlow.createShortcut(list[i].activityInfo)
                        }
                    }
                    // PackageManager sees the personal profile only: a work app would offer no activities (#103).
                    3 ->
                        a.pickApp(a.getString(R.string.activity), { it.info.user == Process.myUserHandle() }) { app ->
                            val acts = runCatching {
                                a.packageManager.getPackageInfo(app.pkg, PackageManager.GET_ACTIVITIES).activities
                            }
                                .getOrNull()
                                .orEmpty()
                                .filter { it.exported && it.isEnabled }
                            // An activity without a label of its own shows the app's ("Settings" a hundred times): name
                            // it from its class.
                            val appLabel = acts.firstOrNull()?.applicationInfo?.loadLabel(a.packageManager)?.toString()
                            val named =
                                acts
                                    .map { a ->
                                        a to
                                            a.loadLabel(this@HomeMenus.a.packageManager).toString().trim().let {
                                                if (it.isEmpty() || it == appLabel) activityName(a.name) else it
                                            }
                                    }
                                    .sortedWith(compareBy(labelOrder()) { it.second })
                            // Only an activity's own icon: without one (or naming the app's again) the header's app
                            // icon says it.
                            // Loaded directly, in the activity's theme, so one that fails comes back null: loadIcon
                            // would quietly
                            // give the app's icon instead. ponytail: icons built from the app's own drawable classes
                            // (Settings'
                            // homepage ones) can't inflate without loading its code into ours, which we won't; they get
                            // a blank slot.
                            val pm = a.packageManager
                            val res = runCatching { pm.getResourcesForApplication(app.pkg) }.getOrNull()
                            val hasOwn = named.map { (act, _) ->
                                act.icon != 0 && act.icon != act.applicationInfo.icon && res != null
                            }
                            // An empty slot keeps the names lined up; no slot at all when no row has an icon.
                            val anyIcon = hasOwn.any { it }
                            val icons = named.mapIndexed { i, (act, _) ->
                                if (!hasOwn[i] || res == null) null
                                else {
                                    val slot = AsyncIconDrawable()
                                    menuIconLoader.execute {
                                        val loaded = runCatching {
                                            res.getDrawable(
                                                act.icon,
                                                res.newTheme().apply {
                                                    applyStyle(act.applicationInfo.theme, true)
                                                    applyStyle(act.themeResource, true)
                                                },
                                            )
                                        }
                                            .getOrNull()
                                        if (loaded != null)
                                            a.runOnUiThread {
                                                if (!a.isDestroyed)
                                                    slot.set(
                                                        loaded.constantState?.newDrawable(a.resources) ?: loaded,
                                                    )
                                            }
                                    }
                                    slot as Drawable
                                }
                            }
                            val rows: List<Pair<Drawable?, CharSequence>> = named.mapIndexed { i, (_, name) ->
                                (icons[i] ?: if (anyIcon) android.graphics.drawable.ColorDrawable(0) else null) to name
                            }
                            a.pickList(
                                a.repo.label(app),
                                rows,
                                appIcon = anyIcon,
                                summaries = named.map { it.first.name.substringAfterLast('.').substringAfterLast('$') },
                                search = true,
                                keys = named.map { it.first.name },
                                headerIcon =
                                    dev.vulcanlauncher.icons.withProfileBadge(
                                        a,
                                        a.repo.icon(app),
                                        a.repo.badgeKey(app.pkg, app.serial),
                                    ),
                                count = { n ->
                                    if (n == rows.size) a.resources.getQuantityString(R.plurals.screens, n, n)
                                    else
                                        a.resources.getQuantityString(
                                            R.plurals.screens_matching,
                                            rows.size,
                                            n,
                                            rows.size,
                                        )
                                },
                            ) { i ->
                                a.addItem(
                                    Item(
                                        0,
                                        0,
                                        0,
                                        a.sub,
                                        a.sub,
                                        pkg = app.pkg,
                                        cls = named[i].first.name,
                                        action = "activity",
                                    ),
                                )
                            }
                        }
                    // The way in for an app with no launcher icon of its own (#295): an action icon as any other, so
                    // its label and icon are edited the same way.
                    else -> a.askIntentUri { a.addItem(Item(0, 0, 0, a.sub, a.sub, action = it)) }
                }
            }
            .show()
    }

    // ---- Actions ----

    fun perform(action: String) {
        when {
            action.startsWith("page:") -> a.workspace.snapTo(action.removePrefix("page:").toIntOrNull() ?: 0)
            action.startsWith("app:") ->
                a.repo.app(action.removePrefix("app:"))?.let { a.launch(it, null) }
                    ?: a.toast(R.string.app_not_installed)
            action.startsWith("shortcut:") ->
                shortcutAction(action)?.let { (p, id, u) ->
                    a.repo.userOfOrNull(u)?.let { user -> a.startShortcut(p, id, user, null) }
                }
            action.startsWith(LEGACY_INTENT) -> a.startLegacyShortcut(action)
            action.startsWith(URI_ACTION) -> a.startIntentUri(action)
            action.startsWith("url:") ->
                urlAction(action)?.let { url ->
                    runCatching {
                        a.startActivity(
                            Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                        .onSuccess {
                            if (a.looks.on("closeAfterLaunch")) a.drawerOrNull?.hide(animate = false)
                            a.leftForApp()
                        }
                        .onFailure { a.toast(R.string.no_app_handles) }
                }
            else ->
                when (action) {
                    "drawer" -> a.drawer.show(false)
                    "private" ->
                        if (a.repo.spaces.privateUser == null) a.toast(R.string.private_not_set_up)
                        else a.drawer.showPrivate()
                    "now" -> if (a.looks.on("nowPage")) a.showNow()
                    "search" -> a.drawer.show(keyboard = true, searchOnly = a.drawer.searchBarOff)
                    "notifications" ->
                        statusBar("expandNotificationsPanel", AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                    "quicksettings" ->
                        statusBar("expandSettingsPanel", AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
                    "togglebar" -> a.toggleBar()
                    "recents" -> global(AccessibilityService.GLOBAL_ACTION_RECENTS)
                    "lock" ->
                        if (android.os.Build.VERSION.SDK_INT >= 28)
                            global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                        else a.toast(R.string.lock_needs_9)
                    "power" -> global(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
                    "defaultpage" -> a.goDefaultPages()
                    "previews" -> a.showOverview()
                    // Keep an enabled dock's space when the gesture hides it so the home grid doesn't move (#84).
                    "toggledock" -> a.chrome.toggleDock()
                    "voice" -> voice()
                    "assistant" -> startAny(Intent(Intent.ACTION_ASSIST), Intent(Intent.ACTION_VOICE_COMMAND))
                    "settings" -> a.showSettings()
                    "homemenu" ->
                        homeMenu(Rect(a.root.width / 2, a.root.height / 2, a.root.width / 2, a.root.height / 2))
                    "widgets" -> {
                        a.drawerOrNull?.let { d ->
                            d.closeOnStop = true
                            if (d.visible) d.hide(animate = false)
                        }
                        a.widgetFlow.pickWidget()
                    }
                    "wallpaper" -> runCatching {
                            a.startActivity(
                                Intent.createChooser(
                                    Intent(Intent.ACTION_SET_WALLPAPER),
                                    a.getString(R.string.wallpaper),
                                ),
                            )
                        }
                            .onFailure { a.toast(R.string.no_app_handles) }
                    "torch" -> toggleTorch()
                    // Locking is one tap; unlocking asks, as Nova's lock sheet, with the choice to lock again.
                    "locklayout" ->
                        if (a.locked) a.layoutLock.ask()
                        else {
                            a.layoutLock.lock()
                            a.toast(R.string.layout_locked)
                        }
                    "work" -> toggleWork()
                    "homesettings" -> startAny(*homeSettingsIntents())
                }
        }
    }

    /**
     * Pauses or resumes every work profile, with a word on what happened: the switch has no other sign until an app is
     * opened (#73).
     */
    private fun toggleWork() {
        val (pause, outcome) = a.repo.spaces.toggleWork() ?: return a.toast(R.string.no_work_profile)
        when (outcome) {
            Outcome.DONE -> a.toast(if (pause) R.string.work_paused else R.string.work_resumed)
            Outcome.NOT_HOME -> a.toast(R.string.work_needs_home)
            Outcome.FAILED -> a.toast(R.string.work_refused)
            Outcome.ASKED -> {} // Android's own unlock prompt is on screen
        }
    }

    private var torchOn = false
    private var torchReady = false
    private var torchPending = 0
    /** Keeps [torchOn] current, also when the torch is switched elsewhere (quick settings). Registered on first use. */
    var torchWatch: android.hardware.camera2.CameraManager.TorchCallback? = null

    /** Needs no permission: setTorchMode doesn't open the camera. */
    private fun toggleTorch() {
        val cm = a.getSystemService(android.hardware.camera2.CameraManager::class.java)
        val id =
            runCatching {
                cm.cameraIdList.firstOrNull {
                    cm.getCameraCharacteristics(it)
                        .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                }
            }
                .getOrNull() ?: return a.toast(R.string.no_flashlight)
        // A camera app holding the camera makes this fail.
        fun switch() {
            runCatching { cm.setTorchMode(id, !torchOn) }
                .onSuccess { torchOn = !torchOn }
                .onFailure { a.toast(R.string.no_flashlight) }
        }
        if (torchWatch != null) {
            if (torchReady) switch() else torchPending++
            return
        }
        // The first report after registering is the torch as it is now, perhaps already on (quick settings): the first
        // switch waits for it.
        torchReady = false
        torchPending = 1
        torchWatch =
            object : android.hardware.camera2.CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                        if (cameraId != id) return
                        torchOn = enabled
                        if (!torchReady) {
                            torchReady = true
                            val pending = torchPending
                            torchPending = 0
                            if (pending % 2 == 1) switch()
                        }
                    }

                    override fun onTorchModeUnavailable(cameraId: String) {
                        if (cameraId == id && !torchReady) {
                            torchReady = true
                            torchPending = 0
                            a.toast(R.string.no_flashlight)
                        }
                    }
                }
                .also { cm.registerTorchCallback(it, null) }
    }

    private fun startAny(vararg intents: Intent) {
        if (!started(*intents)) a.toast(R.string.no_app_handles)
    }

    private fun started(vararg intents: Intent) = a.startFirst(*intents)

    /**
     * Voice search, else a speech-to-text app (FUTO Voice Input, Whisper+ on a phone without Google) whose words are
     * searched here, else the assistant, as Nova tries them (#128).
     */
    private fun voice() {
        if (started(Intent(RecognizerIntent.ACTION_WEB_SEARCH), Intent(Intent.ACTION_VOICE_COMMAND))) return
        val speech =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        if (a.handOffs.launch(a, REQ_VOICE, speech)) return
        if (!started(Intent("android.intent.action.VOICE_ASSIST"), Intent(Intent.ACTION_ASSIST)))
            a.toast(R.string.no_voice_app)
    }

    /** Hidden StatusBarManager API (needs EXPAND_STATUS_BAR); falls back to the accessibility service. */
    @SuppressLint("WrongConstant")
    private fun statusBar(method: String, fallback: Int) {
        val ok = runCatching {
            val sbm = a.getSystemService("statusbar")
            sbm.javaClass.getMethod(method).invoke(sbm)
        }
            .onFailure {
                android.util.Log.w("Vulcan", "StatusBarManager.$method blocked, using the accessibility service", it)
            }
            .isSuccess
        if (!ok) global(fallback)
    }

    private fun global(action: Int) {
        val svc = ActionService.instance
        if (svc != null) {
            svc.performGlobalAction(action)
            return
        }
        a.requestActionAccess()
    }
}

private const val HOME_BUTTON_SP = 13f

/**
 * One text size for a row of labels: [sp], or less until the widest of [widths] (measured at [sp]) fits [avail], in
 * half steps and no smaller than [minSp] (below it, the label ellipsizes).
 */
fun sharedLabelSp(widths: List<Float>, avail: Float, sp: Float, minSp: Float = 9f): Float {
    val widest = widths.maxOrNull() ?: return sp
    if (widest <= avail || avail <= 0f) return sp
    return (kotlin.math.floor(sp * avail / widest * 2) / 2).coerceIn(minSp, sp)
}

/** Android's default home app picker, or the nearest page a phone has: the action and Vulcan's icon shortcut. */
fun homeSettingsIntents() =
    arrayOf(
        Intent(android.provider.Settings.ACTION_HOME_SETTINGS),
        Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
        Intent(android.provider.Settings.ACTION_SETTINGS),
    )

/** Starts the first of [intents] some app handles, in a task of its own; false when none is. */
fun android.content.Context.startFirst(vararg intents: Intent): Boolean {
    for (i in intents) try {
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    } catch (_: ActivityNotFoundException) {}
    return false
}

/** Tags [HomeMenus.hairline]'s section breaks, where a Separate menu splits into panels. */
private val HAIRLINE = Any()
