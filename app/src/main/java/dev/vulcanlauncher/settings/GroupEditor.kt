package dev.vulcanlauncher.settings

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.VulcanActivity
import dev.vulcanlauncher.drawer.Drawer
import dev.vulcanlauncher.drawer.DrawerTabs
import dev.vulcanlauncher.drawer.MIN_EQUAL_TAB_DP
import dev.vulcanlauncher.drawer.drawerGridCols
import dev.vulcanlauncher.drawer.drawerGridRows
import dev.vulcanlauncher.drawer.underlineTab
import dev.vulcanlauncher.home.FolderIcon
import dev.vulcanlauncher.home.MAX_FOLDER_PREVIEW
import dev.vulcanlauncher.home.resolveFolderIconTint
import dev.vulcanlauncher.icons.BadgeStyle
import dev.vulcanlauncher.icons.IconStyle
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.icons.TAB_ICONS
import dev.vulcanlauncher.model.ALL_AT
import dev.vulcanlauncher.model.ALL_COLOR
import dev.vulcanlauncher.model.ALL_HIDDEN
import dev.vulcanlauncher.model.ALL_ICON
import dev.vulcanlauncher.model.ALL_NAME
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.BadgeMode
import dev.vulcanlauncher.model.CAT_FINANCE
import dev.vulcanlauncher.model.CAT_HEALTH
import dev.vulcanlauncher.model.CAT_SHOPPING
import dev.vulcanlauncher.model.CAT_TOOLS
import dev.vulcanlauncher.model.Choice
import dev.vulcanlauncher.model.DRAWER_FOLDERS
import dev.vulcanlauncher.model.DrawerSort
import dev.vulcanlauncher.model.DrawerStyle
import dev.vulcanlauncher.model.FolderPlace
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.LOOKS
import dev.vulcanlauncher.model.PRIVATE_AT_BOTTOM
import dev.vulcanlauncher.model.RECENT_LIMITS
import dev.vulcanlauncher.model.RECENT_TAB
import dev.vulcanlauncher.model.RECENT_TAB_LIMIT
import dev.vulcanlauncher.model.Surface
import dev.vulcanlauncher.model.TABS_GROUP
import dev.vulcanlauncher.model.WORK_AT
import dev.vulcanlauncher.model.WORK_HIDDEN
import dev.vulcanlauncher.model.allAt
import dev.vulcanlauncher.model.allAtAfter
import dev.vulcanlauncher.model.allTabColor
import dev.vulcanlauncher.model.allTabIcon
import dev.vulcanlauncher.model.allTabName
import dev.vulcanlauncher.model.arranged
import dev.vulcanlauncher.model.choiceName
import dev.vulcanlauncher.model.chunks
import dev.vulcanlauncher.model.drawerOrdering
import dev.vulcanlauncher.model.drawerStyle
import dev.vulcanlauncher.model.folderOrderKey
import dev.vulcanlauncher.model.foldersInOrder
import dev.vulcanlauncher.model.groups
import dev.vulcanlauncher.model.groupsOfApps
import dev.vulcanlauncher.model.groupsToJson
import dev.vulcanlauncher.model.isFolderKey
import dev.vulcanlauncher.model.labelOrder
import dev.vulcanlauncher.model.matchScore
import dev.vulcanlauncher.model.name
import dev.vulcanlauncher.model.nameTaken
import dev.vulcanlauncher.model.normalizeFolderTabs
import dev.vulcanlauncher.model.previewSlice
import dev.vulcanlauncher.model.privateAtBottom
import dev.vulcanlauncher.model.putData
import dev.vulcanlauncher.model.setDrawerSort
import dev.vulcanlauncher.model.setFolderPlace
import dev.vulcanlauncher.model.smartCategory
import dev.vulcanlauncher.model.smartGroups
import dev.vulcanlauncher.model.sortGroupApps
import dev.vulcanlauncher.model.tabsInOrder
import dev.vulcanlauncher.model.workAt
import dev.vulcanlauncher.model.workAtAfter
import dev.vulcanlauncher.model.workTabShown
import dev.vulcanlauncher.panel
import dev.vulcanlauncher.showPage
import dev.vulcanlauncher.ui.Toggle
import dev.vulcanlauncher.ui.field
import dev.vulcanlauncher.ui.iconButton
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.pickList
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.readAsSwitch
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.searchField
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import kotlin.math.roundToInt

// Picking and arranging apps, and the drawer tabs and folders built from them.

/**
 * What an app picker saves: the ticked apps in [shown] order, then ticked ones that aren't shown right now (a locked
 * Private Space, an app mid-update), which nobody could untick and so stay chosen.
 */
fun pickerResult(shown: List<String>, chosen: Set<String>) = shown.filter { it in chosen } + (chosen - shown.toSet())

/**
 * [others]: each app's other groups, shown under its name so a tab's apps can be picked from those not yet sorted
 * (#55).
 */
fun VulcanActivity.appSwitches(
    title: String,
    on: Collection<String>,
    others: Map<String, List<String>> = emptyMap(),
    includePrivate: Boolean = false,
    onSave: (List<String>) -> Unit,
) {
    // Ticked apps first, as Supernova's app checklist: what's chosen is in view without searching.
    val all =
        home.repo.apps.values
            .filter { includePrivate || !home.repo.spaces.isPrivate(it) }
            .sortedWith(compareBy<App> { it.key !in on }.thenBy(labelOrder()) { home.repo.label(it) })
    var list = all
    val chosen = on.toMutableSet()
    val adapter =
        object : BaseAdapter() {
            override fun getCount() = list.size

            override fun getItem(p: Int) = list[p]

            override fun getItemId(p: Int) = p.toLong()

            override fun getView(p: Int, convert: View?, parent: ViewGroup): View {
                val app = list[p]
                // M3: checkboxes, not switches, for picking several from a list. The row takes the tap.
                val box =
                    android.widget.CheckBox(this@appSwitches).apply {
                        isChecked = app.key in chosen
                        isClickable = false
                        isFocusable = false
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        buttonTintList =
                            android.content.res.ColorStateList(
                                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                                intArrayOf(m3.on, m3.onSurfaceVariant),
                            )
                    }
                return listItem(
                        dev.vulcanlauncher.icons.withProfileBadge(
                            this@appSwitches,
                            home.repo.icon(app),
                            home.repo.badgeKey(app.pkg, app.serial),
                        ),
                        if (home.repo.spaces.isWork(app)) getString(R.string.work_app, home.repo.label(app))
                        else home.repo.label(app),
                        others[app.key]?.let { getString(R.string.in_groups, it.joinToString()) },
                        trailing = box,
                        appIcon = true,
                    ) {
                        box.isChecked = !box.isChecked
                        if (box.isChecked) chosen += app.key else chosen -= app.key
                    }
                    .apply {
                        accessibilityDelegate =
                            object : View.AccessibilityDelegate() {
                                override fun onInitializeAccessibilityNodeInfo(
                                    v: View,
                                    info: android.view.accessibility.AccessibilityNodeInfo,
                                ) {
                                    super.onInitializeAccessibilityNodeInfo(v, info)
                                    info.className = android.widget.CheckBox::class.java.name
                                    info.isCheckable = true
                                    info.isChecked = box.isChecked
                                }
                            }
                    }
                    .apply {
                        setPaddingRelative((24 * dp).toInt(), paddingTop, (24 * dp).toInt(), paddingBottom)
                    } // in line with the title
            }
        }
    val lv =
        object : android.widget.ListView(this) {
                override fun onMeasure(w: Int, h: Int) {
                    val want = (resources.displayMetrics.heightPixels * 0.62f).toInt()
                    val limit =
                        (if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) want
                            else minOf(want, MeasureSpec.getSize(h)))
                            .coerceAtLeast(0)
                    super.onMeasure(w, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.EXACTLY))
                }
            }
            .apply {
                this.adapter = adapter
                divider = null
            }
    // A long app list is quicker to search than to scroll. Ticks survive the filter: they're kept by app, not by row.
    val search =
        searchField(getString(R.string.search_apps)).apply {
            addTextChangedListener(
                object : android.text.TextWatcher {
                    override fun afterTextChanged(e: android.text.Editable?) {
                        val q = e.toString().trim()
                        list = if (q.isEmpty()) all else all.filter { matchScore(home.repo.label(it), q) > 0 }
                        adapter.notifyDataSetChanged()
                    }

                    override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}

                    override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                },
            )
        }
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                search,
                LinearLayout.LayoutParams(-1, -2).apply {
                    setMargins((24 * dp).toInt(), (4 * dp).toInt(), (24 * dp).toInt(), (8 * dp).toInt())
                },
            )
            // Height caps dynamically in lv.onMeasure so rotation/resize keeps dialog buttons on screen.
            addView(lv, LinearLayout.LayoutParams(-1, -2, 1f))
        }
    sheet()
        .setTitle(title)
        .setView(box)
        .setPositiveButton(R.string.save) { _, _ -> onSave(pickerResult(all.map { it.key }, chosen)) }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

/**
 * Drawer folder icon matching the drawer's own `FolderIcon` settings, raised slightly above the sheet's `surfaceHigh`
 * when using the system folder colour.
 */
private fun VulcanActivity.drawerFolderIcon(g: Group): Drawable {
    val hidden = home.repo.spaces.hidden
    val apps =
        g.apps
            .mapNotNull { home.repo.app(it) }
            .filter { home.repo.spaces.shows(it, Surface.DRAWER, hidden) }
            .ifEmpty { g.apps.mapNotNull { home.repo.app(it) } }
    val icons =
        apps.take(MAX_FOLDER_PREVIEW).map { app ->
            home.repo.icon(app).let { d -> d.constantState?.newDrawable(resources)?.mutate() ?: d }
        }
    val base = if (looks.str("folderColor") == "system") m3.surfaceHighest else looks.color("folderColor")
    val tint =
        resolveFolderIconTint(looks.str("folderIconColor"), base, looks.int("folderAlpha")) {
            runCatching { Color.parseColor(it) }.getOrNull()
        }
    return FolderIcon(
        icons,
        looks.str("folderPreview"),
        looks.str("folderBg").let { if (it == "icon" || it == "border") "$it:" + looks.str("shape") else it },
        tint,
        looks.str("folderClip"),
        looks.on("folderFirstBig"),
    )
}

/**
 * Puts [keys] in order using a 2D grid matching the drawer's column count (or a 1-column list when [DrawerStyle.LIST]
 * is active, unless [columns] overrides it); Save hands back the new order.
 */
fun VulcanActivity.arrangeApps(
    title: String,
    keys: List<String>,
    columns: Int? = null,
    onSave: (List<String>) -> Unit,
) {
    // A folder sorted in with the apps has a slot too, by its key in data.drawerOrder / Group.order (folderOrderKey).
    val folders = store.groups().filter { it.type == GroupType.FOLDER }.associateBy { folderOrderKey(it.name) }
    var order = keys.filter { home.repo.app(it) != null || it in folders }
    if (order.isEmpty()) {
        toast(R.string.arrange_empty)
        return
    }
    val style = looks.drawerStyle()
    val dm = resources.displayMetrics
    val cols = (columns ?: if (style == DrawerStyle.LIST) 1 else drawerGridCols(looks, dm)).coerceAtLeast(1)
    val listMode = cols == 1
    val pageRows = if (style == DrawerStyle.PAGES && !listMode) drawerGridRows(looks, dm) else 0
    val baseStyle = home.style("drawer")
    val iconStyle =
        IconStyle(
            sizePx = if (listMode) minOf(baseStyle.sizePx, (44 * dp).toInt()) else baseStyle.sizePx,
            labels = true,
            labelSize = baseStyle.labelSize,
            labelColor = m3.onSurface,
            shadow = false,
            iconShadow = baseStyle.iconShadow,
            horizontal = listMode,
            font = baseStyle.font,
            lines = if (listMode) 1 else baseStyle.lines,
            exactSize = baseStyle.exactSize,
        )
    val offBadges = BadgeStyle(BadgeMode.OFF, "topRight", 1f, 0)
    val blank = android.graphics.drawable.ColorDrawable(0)
    var open = true

    val grid =
        ReorderGrid(
                this,
                cols = cols,
                gapX = if (listMode) 0 else (4 * dp).toInt(),
                gapY = if (listMode) (2 * dp).toInt() else (6 * dp).toInt(),
                pageRows = pageRows,
            ) { from, to ->
                order = moveItem(order, from, to)
            }
            .apply {
                val hPad = (if (listMode) 8 else 12) * dp
                setPadding(hPad.toInt(), (4 * dp).toInt(), hPad.toInt(), (12 * dp).toInt())
            }

    val views = order.map { k ->
        val app = home.repo.app(k)
        val g = folders[k]
        var iv: IconView? = null
        val label: String
        val a11yLabel: String
        val icon: Drawable
        if (app != null) {
            label = home.repo.label(app)
            a11yLabel = label
            icon =
                home.repo.iconLater(app, stillNeeded = { open && !isDestroyed }) { d -> iv?.image?.icon = d } ?: blank
        } else {
            label = g!!.name
            a11yLabel = getString(R.string.a11y_folder_item, label)
            icon = drawerFolderIcon(g)
        }
        iv =
            IconView(
                this,
                label,
                icon,
                iconStyle,
                offBadges,
                app?.let { home.repo.badgeKey(it.pkg, it.serial) } ?: "",
                showProfile = app != null,
            )
        if (listMode) {
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (56 * dp).toInt()
                setPaddingRelative((16 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt())
                isFocusable = true
                contentDescription = if (app != null) iv.contentDescription else a11yLabel
                iv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                addView(iv, LinearLayout.LayoutParams(0, -2, 1f))
                if (order.size > 1) {
                    val handle = iconButton("drag", getString(R.string.drag_to_reorder)) {}
                    grid.attachHandle(handle, this)
                    addView(handle)
                }
            }
        } else {
            iv.apply {
                setPadding((4 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt())
                isFocusable = true
                if (app == null) contentDescription = a11yLabel
            }
        }
    }
    grid.setItems(views)

    val container =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                text(
                        getString(if (listMode) R.string.arrange_list_hint else R.string.arrange_grid_hint),
                        13f,
                        m3.onSurfaceVariant,
                    )
                    .apply {
                        setPaddingRelative((24 * dp).toInt(), (2 * dp).toInt(), (24 * dp).toInt(), (8 * dp).toInt())
                    },
            )
            addView(grid, LinearLayout.LayoutParams(-1, -2))
        }
    val scroll =
        ScrollView(this).apply {
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength((24 * dp).toInt())
            addView(container, ViewGroup.LayoutParams(-1, -2))
        }
    val d =
        sheet()
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton(R.string.save) { _, _ ->
                grid.finishPendingMove()
                onSave(order)
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
    d.setOnDismissListener { open = false }
    d.show()
}

/**
 * Arranges [shown], the apps of drawer tab [tab] ("" for all apps) and its folders' places ([folderOrderKey]): a tab
 * group keeps the order in its own [Group.order], the other tabs share data.drawerOrder. Saving switches the drawer to
 * the manual sort, where that order shows.
 */
fun VulcanActivity.arrangeTab(tab: String, shown: List<String>) {
    arrangeApps(getString(R.string.arrange_apps), shown) { order ->
        looks.setDrawerSort(DrawerSort.MANUAL)
        val groups = store.groups()
        val group = groups.firstOrNull { it.name == tab && it.type == GroupType.TAB }
        // A tab group keeps its members in apps and the arranged order, folders' places too, in order (drawerRanks).
        if (group != null)
            saveGroups(
                groups.map {
                    if (it === group)
                        it.copy(
                            apps = arranged(it.apps, order.filterNot(::isFolderKey)),
                            order = arranged(it.order, order),
                        )
                    else it
                },
            )
        else {
            store.putStrings("drawerOrder", arranged(store.strings("drawerOrder").toList(), order))
            home.drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
        }
    }
}

/** Picks the apps pinned above the drawer's tabs, then their order; none pinned, the row shows the most used apps. */
fun VulcanActivity.chooseFavourites() {
    val pinned = store.strings("favourites").toList()
    appSwitches(getString(R.string.favourites), pinned) { chosen ->
        val keep = pinned.filter { it in chosen } + chosen.filter { it !in pinned }
        fun save(keys: List<String>) {
            // Preserve unshown keys (e.g. locked Private Space apps) that arrangeApps filters out.
            val merged = keys + keep.filter { it !in keys && it !in home.repo.apps }
            store.putStrings("favourites", merged)
            home.drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
        }
        val favCols = drawerGridCols(looks, resources.displayMetrics)
        if (keep.size > 1) arrangeApps(getString(R.string.favourites), keep, columns = favCols, onSave = ::save)
        else save(keep)
    }
}

fun VulcanActivity.hideAppsMenu() =
    appSwitches(getString(R.string.hide_apps), home.repo.spaces.hidden) {
        home.repo.spaces.setHidden(it)
        home.drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
    }

// ---- Drawer groups (tabs and folders) ----

/**
 * The one writer of data.groups. Folders' places in the arranged order move with them: a [renamed] folder (old to new
 * name) keeps its place, a deleted one's is dropped.
 */
fun VulcanActivity.saveGroups(saved: List<Group>, renamed: Pair<String, String>? = null) {
    val groups = normalizeFolderTabs(tabsInOrder(saved, renamed), renamed)
    fun tabs(l: List<Group>) = l.filter { it.type == GroupType.TAB }.map { it.name }
    val oldTabs = tabs(store.groups())
    val newTabs = tabs(groups)
    val at = store.data.workAt()
    val newAt = workAtAfter(oldTabs, newTabs, at)
    val allAt = store.data.allAt()
    val newAllAt = allAtAfter(oldTabs, newTabs, allAt, at, renamed)
    val order = store.strings("drawerOrder").toList()
    val newOrder = foldersInOrder(order, groups, renamed)
    store.edit {
        data
            .putString("groups", groupsToJson(groups))
            .apply { if (newAt != at) putInt(WORK_AT, newAt) }
            .apply { if (newAllAt != allAt) putInt(ALL_AT, newAllAt) }
            .apply { if (newOrder != order) putString("drawerOrder", org.json.JSONArray(newOrder).toString()) }
            .apply { if (groups.none { it.type == GroupType.TAB && !it.hidden }) remove(ALL_HIDDEN) }
    }
    home.drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
    (this as? SettingsActivity)?.takeIf { it.page == TABS_GROUP || it.page == DRAWER_FOLDERS }?.refresh()
}

/** "Gmail, Drive, Calendar and 5 more": [keys]' names, as many as read well on one line. */
private fun VulcanActivity.appNames(keys: List<String>, shown: Int = 3): String {
    val names = keys.mapNotNull { home.repo.app(it) }.map { home.repo.label(it) }
    return if (names.size <= shown) names.joinToString()
    else getString(R.string.names_and_more, names.take(shown).joinToString(), names.size - shown)
}

/**
 * A group's icon: its first four apps on a rounded tile, 40 dp. Copies of the icons, so the drawer's keep their bounds.
 */
fun VulcanActivity.groupIcon(keys: List<String>): Drawable {
    val icons =
        keys
            .mapNotNull { home.repo.app(it) }
            .take(4)
            .map { home.repo.icon(it).let { d -> d.constantState?.newDrawable(resources)?.mutate() ?: d } }
    val size = (40 * dp).toInt()
    val cell = (15 * dp).toInt()
    val pad = (4 * dp).toInt()
    val gap = size - 2 * pad - 2 * cell
    return android.graphics.drawable
        .LayerDrawable((listOf(rounded(m3.surfaceHighest, 12 * dp)) + icons).toTypedArray())
        .apply {
            setLayerSize(0, size, size)
            icons.indices.forEach { i ->
                setLayerSize(i + 1, cell, cell)
                setLayerInsetLeft(i + 1, pad + (i % 2) * (cell + gap))
                setLayerInsetTop(i + 1, pad + (i / 2) * (cell + gap))
                setLayerGravity(i + 1, Gravity.START or Gravity.TOP)
            }
        }
}

/** M3 segmented buttons: one choice of a few, the chosen one filled. */
private fun SettingsActivity.segmented(options: List<String>, chosen: Int, onPick: (Int) -> Unit) =
    LinearLayout(this).apply {
        background = rounded(0, 20 * dp, m3.outline)
        setPadding(dp.toInt(), dp.toInt(), dp.toInt(), dp.toInt())
        // A label that wraps grows its segment instead of being clipped, and no baseline shift pushes the others off
        // (#85).
        isBaselineAligned = false
        gravity = Gravity.CENTER_VERTICAL
        options.forEachIndexed { i, label ->
            // Filled as the drawer's selected tab chip: secondaryContainer barely stood out on the Appliance panels.
            addView(
                text(label, 14f, if (i == chosen) onColor(tabFill()) else m3.onSurface, medium = true).apply {
                    gravity = Gravity.CENTER
                    minimumHeight = (40 * dp).toInt()
                    setPaddingRelative((4 * dp).toInt(), (2 * dp).toInt(), (4 * dp).toInt(), (2 * dp).toInt())
                    background = pressable(if (i == chosen) rounded(tabFill(), 20 * dp) else null, 20 * dp)
                    accessibilityDelegate =
                        object : View.AccessibilityDelegate() {
                            override fun onInitializeAccessibilityNodeInfo(
                                v: View,
                                info: android.view.accessibility.AccessibilityNodeInfo,
                            ) {
                                super.onInitializeAccessibilityNodeInfo(v, info)
                                info.className = android.widget.RadioButton::class.java.name
                                info.isCheckable = true
                                info.isChecked = i == chosen
                            }
                        }
                    setOnClickListener { if (i != chosen) onPick(i) }
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
    }

/** A checkbox row inside a panel, indented under the row it belongs to. */
fun VulcanActivity.checkRow(title: String, on: Boolean, onChange: (Boolean) -> Unit): View {
    val box =
        android.widget.CheckBox(this).apply {
            isChecked = on
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            buttonTintList =
                android.content.res.ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(m3.on, m3.onSurfaceVariant),
                )
        }
    return LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = (48 * dp).toInt()
        setPaddingRelative((8 * dp).toInt(), 0, (24 * dp).toInt(), 0)
        background = pressable(null)
        addView(box)
        addView(text(title, 14f, m3.onSurfaceVariant), LinearLayout.LayoutParams(0, -2, 1f))
        accessibilityDelegate =
            object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    v: View,
                    info: android.view.accessibility.AccessibilityNodeInfo,
                ) {
                    super.onInitializeAccessibilityNodeInfo(v, info)
                    info.className = android.widget.CheckBox::class.java.name
                    info.isCheckable = true
                    info.isChecked = box.isChecked
                }
            }
        setOnClickListener {
            box.isChecked = !box.isChecked
            onChange(box.isChecked)
        }
    }
}

/** An eye button: shows or hides [name] in the drawer's tab bar. */
private fun SettingsActivity.eye(name: String, shown: Boolean, onToggle: () -> Unit) =
    iconButton(
        if (shown) "show" else "hide",
        getString(if (shown) R.string.tab_hide else R.string.tab_show, name),
        if (shown) m3.onSurfaceVariant else m3.outline,
    ) {
        onToggle()
    }

/** Slide a row toward the start edge to delete it; a short slide springs back. A tap still taps. */
@android.annotation.SuppressLint("ClickableViewAccessibility")
private fun VulcanActivity.swipeToDelete(row: View, onDelete: () -> Unit) {
    val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
    val toward = if (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) 1 else -1
    var x0 = 0f
    var y0 = 0f
    var swiping = false
    var anim: android.animation.ValueAnimator? = null
    // The row stays put: its content slides and a red Delete area fills the gap it leaves.
    val icon = symbol("delete", m3.onErrorContainer)
    val red =
        object : android.graphics.drawable.Drawable() {
            val paint = android.graphics.Paint().apply { color = m3.errorContainer }
            var shown = 0f

            override fun draw(c: android.graphics.Canvas) {
                if (shown <= 0f) return
                val w = row.width.toFloat()
                val h = row.height.toFloat()
                val l = if (toward < 0) w - shown else 0f
                c.drawRect(l, 0f, l + shown, h, paint)
                val s = icon.intrinsicWidth
                val pad = (24 * dp).toInt()
                if (shown < s + 2 * pad) return
                val x = if (toward < 0) (w - pad - s).toInt() else pad
                icon.setBounds(x, ((h - s) / 2).toInt(), x + s, ((h + s) / 2).toInt())
                icon.draw(c)
            }

            override fun setAlpha(a: Int) {}

            override fun setColorFilter(f: android.graphics.ColorFilter?) {}

            @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        }
    fun slide(v: View, by: Float) {
        red.shown = by
        red.setBounds(0, 0, v.width, v.height)
        red.invalidateSelf()
        v.invalidate()
        (v as ViewGroup).let { g -> for (i in 0 until g.childCount) g.getChildAt(i).translationX = by * toward }
    }
    row.overlay.add(red)
    row.addOnAttachStateChangeListener(
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}

            override fun onViewDetachedFromWindow(v: View) {
                anim?.cancel()
                anim = null
            }
        },
    )
    row.setOnTouchListener { v, ev ->
        val dx = (ev.rawX - x0) * toward // how far toward the start, positive
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                anim?.cancel()
                anim = null
                x0 = ev.rawX
                y0 = ev.rawY
                swiping = false
                false
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (!swiping && dx > slop && dx > 2 * kotlin.math.abs(ev.rawY - y0)) {
                    swiping = true
                    v.parent.requestDisallowInterceptTouchEvent(true)
                    v.isPressed = false
                    v.cancelLongPress()
                }
                if (swiping) slide(v, maxOf(0f, dx))
                swiping
            }
            android.view.MotionEvent.ACTION_UP,
            android.view.MotionEvent.ACTION_CANCEL ->
                swiping.also {
                    if (!swiping) return@also
                    swiping = false
                    val del = ev.actionMasked == android.view.MotionEvent.ACTION_UP && dx > v.width * 0.35f
                    var cancelled = false
                    anim?.cancel()
                    anim =
                        android.animation.ValueAnimator.ofFloat(maxOf(0f, dx), if (del) v.width.toFloat() else 0f)
                            .apply {
                                duration = 150
                                addUpdateListener { slide(v, it.animatedValue as Float) }
                                if (del)
                                    addListener(
                                        object : android.animation.AnimatorListenerAdapter() {
                                            override fun onAnimationCancel(a: android.animation.Animator) {
                                                cancelled = true
                                            }

                                            override fun onAnimationEnd(a: android.animation.Animator) {
                                                if (!cancelled && !isFinishing && !isDestroyed) onDelete()
                                            }
                                        },
                                    )
                                start()
                            }
                }
            else -> swiping
        }
    }
}

/**
 * Resolves a tab icon code ([TAB_ICONS] symbol name or custom `pack:`/`app:`/`uri:`/`uriraw:` code, #348) into a
 * drawable. Built-in symbols tint with [ink]; custom pack/app/photo icons stay untinted in their own colours.
 */
internal fun VulcanActivity.tabIconDrawable(iconCode: String, ink: Int, sizeDp: Float): Drawable? =
    if (iconCode in TAB_ICONS) symbol(iconCode, ink, sizeDp)
    else home.icons.custom(iconCode)?.let { d -> d.constantState?.newDrawable(resources)?.mutate() ?: d }

/**
 * Renders a drawer tab chip label, centering [iconName] beside [label] via ImageSpan so equal/underline tabs stay
 * balanced (#329, #348).
 */
internal fun VulcanActivity.tabChipText(
    label: String,
    iconName: String?,
    ink: Int,
    textSp: Float = 13f,
): android.widget.TextView {
    val drawable = iconName?.let { tabIconDrawable(it, ink, 16f) }
    val content: CharSequence =
        if (drawable == null) label
        else
            android.text.SpannableStringBuilder("\u200b  ").append(label).apply {
                val s = (16 * dp).roundToInt()
                setSpan(
                    android.text.style.ImageSpan(
                        drawable.apply { setBounds(0, 0, s, s) },
                        if (android.os.Build.VERSION.SDK_INT >= 29) android.text.style.DynamicDrawableSpan.ALIGN_CENTER
                        else android.text.style.DynamicDrawableSpan.ALIGN_BOTTOM,
                    ),
                    0,
                    1,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
    return text(content, textSp, ink, medium = true)
}

/** App drawer › Apps: Tabs and Folders, each saying what's in it. */
fun SettingsActivity.tabsLink(): View {
    val tabs = store.groups().filter { it.type == GroupType.TAB }
    val hasVisibleTab = tabs.any { !it.hidden }
    val allShown = !store.data.getBoolean(ALL_HIDDEN, false) || !hasVisibleTab
    val hasWork = home.repo.apps.values.any { home.repo.spaces.isWork(it) } && workTabShown()
    val hasPrivate = home.repo.spaces.privateTabShown
    val privateInBar =
        dev.vulcanlauncher.model.privateTabInBar(
            hasPrivate,
            store.data.privateAtBottom() && looks.drawerStyle() != dev.vulcanlauncher.model.DrawerStyle.PAGES,
            allShown,
            "",
        )
    val hiddenTabNames = tabs.filter { it.hidden }.mapTo(HashSet()) { it.name }
    val names =
        dev.vulcanlauncher.model
            .drawerVisibleTabs(
                allUserTabs = tabs.map { it.name },
                hiddenUserTabs = hiddenTabNames,
                allAt = store.data.allAt(),
                workAt = store.data.workAt(),
                allShown = allShown,
                workShown = hasWork,
                recentShown = store.recentTab,
                privateInBar = privateInBar,
            )
            .map { key ->
                when (key) {
                    "" -> allTabName()
                    "work" -> getString(R.string.tab_work)
                    "recent" -> getString(R.string.tab_recent)
                    dev.vulcanlauncher.model.PRIVATE_TAB -> getString(R.string.tab_private)
                    else -> key
                }
            }
    val summary =
        if (names.size <= 3) names.joinToString()
        else getString(R.string.names_and_more, names.take(3).joinToString(), names.size - 3)
    return listItem(
        symbol("tabs", m3.onPrimaryContainer),
        getString(R.string.group_tabs),
        summary,
        pageArrow(),
        tonalIcon = true,
    ) {
        showPage(TABS_GROUP)
    }
}

fun SettingsActivity.foldersLink(): View {
    val folders = store.groups().filter { it.type == GroupType.FOLDER }
    return listItem(
        folders.firstOrNull()?.let { groupIcon(it.apps) } ?: symbol("folder", m3.onPrimaryContainer),
        getString(R.string.group_drawer_folders),
        if (folders.isEmpty()) getString(R.string.folders_none)
        else resources.getQuantityString(R.plurals.folders_count, folders.size, folders.size),
        pageArrow(),
        tonalIcon = folders.isEmpty(),
        appIcon = folders.isNotEmpty(),
    ) {
        showPage(DRAWER_FOLDERS)
    }
}

/** The tab bar's styles, each with a line on what it does and a small drawing of the bar. */
private fun SettingsActivity.tabBarSheet(c: Choice) {
    val infos =
        mapOf(
            "scroll" to R.string.tab_bar_scroll_info,
            "wrap" to R.string.tab_bar_wrap_info,
            "equal" to R.string.tab_bar_equal_info,
            "underline" to R.string.tab_bar_underline_info,
            "off" to R.string.tab_bar_off_info,
        )
    var dlg: android.app.AlertDialog? = null
    val items =
        c.values.mapIndexed { i, v ->
            VisualRadioItem(
                choiceName(c, i),
                infos[v]?.let(::getString),
                canvasDrawable(44f, 28f) { canvas, w, h -> drawTabBarThumb(canvas, w, h, v) },
            )
        }
    val list =
        visualRadioList(items, c.values.indexOf(looks[c]).coerceAtLeast(0)) { i ->
            looks[c] = c.values[i]
            dlg?.dismiss()
            changed()
        }
    dlg = compositeSheet(c.title, list, staged = false)
}

/** How many apps the Recent tab shows (#166): one of [RECENT_LIMITS], from the row's tap. */
private fun SettingsActivity.recentLimitSheet() {
    val current = store.recentTabLimit
    var dlg: android.app.AlertDialog? = null
    val items = RECENT_LIMITS.map { VisualRadioItem(getString(R.string.recent_apps_count, it)) }
    val list =
        visualRadioList(items, RECENT_LIMITS.indexOf(current).coerceAtLeast(0)) { i ->
            dlg?.dismiss()
            store.edit { data.putInt(RECENT_TAB_LIMIT, RECENT_LIMITS[i]) }
            home.drawerOrNull?.let { drawer -> if (drawer.visible) drawer.refresh() else drawer.invalidate() }
            refresh()
        }
    dlg = compositeSheet(R.string.recent_max_apps_title, list, staged = false)
}

/** A tab bar in miniature: names as short bars, the open one filled (or underlined), over a few rows of apps. */
private fun SettingsActivity.drawTabBarThumb(canvas: android.graphics.Canvas, w: Float, h: Float, mode: String) {
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    val r = android.graphics.RectF()
    val pad = 4 * dp
    val chipH = 6 * dp
    val gap = 2 * dp
    // Chip widths as fractions of the bar: names of different lengths, or equal shares.
    val widths =
        when (mode) {
            "equal",
            "underline" -> List(3) { (w - 2 * pad - 2 * gap) / 3 }
            "wrap" -> listOf(0.34f, 0.26f, 0.3f, 0.4f).map { it * (w - 2 * pad) }
            else -> listOf(0.34f, 0.3f, 0.4f).map { it * (w - 2 * pad) }
        }
    var x = pad
    var y = pad
    if (mode != "off")
        widths.forEachIndexed { i, cw ->
            if (x > pad && x + cw > w - pad && mode == "wrap") {
                x = pad
                y += chipH + gap
            }
            r.set(x, y, x + cw, y + chipH)
            when {
                i == 0 && mode == "underline" -> {
                    p.color = m3.onSurface
                    canvas.drawRect(r.left, r.bottom - 1.5f * dp, r.right, r.bottom, p)
                    p.color = m3.onSurfaceVariant
                    canvas.drawRoundRect(
                        r.left + 3 * dp,
                        r.top + 2 * dp,
                        r.right - 3 * dp,
                        r.top + 3.5f * dp,
                        dp,
                        dp,
                        p,
                    )
                }
                i == 0 -> {
                    p.color = m3.on
                    canvas.drawRoundRect(r, 3 * dp, 3 * dp, p)
                }
                else -> {
                    p.color = m3.outline
                    canvas.drawRoundRect(
                        r.left + 3 * dp,
                        r.top + 2 * dp,
                        r.right - 3 * dp,
                        r.top + 3.5f * dp,
                        dp,
                        dp,
                        p,
                    )
                }
            }
            x += cw + gap
        }
    // The apps below: a row or two of dots.
    p.color = m3.outlineVariant
    val top = if (mode == "off") pad else y + chipH + 3 * dp
    var rowY = top
    while (rowY + 3 * dp <= h - pad / 2) {
        for (c in 0 until 4) canvas.drawCircle(pad + (c + 0.5f) * (w - 2 * pad) / 4, rowY + 1.5f * dp, 1.6f * dp, p)
        rowY += 6 * dp
    }
}

/**
 * The drawer's tabs: a preview of the tab bar, its style and Isolate tabs, then every tab in bar order. Each can be
 * shown or hidden and opens its editor; user tabs drag to reorder and slide away to delete.
 */
fun SettingsActivity.tabsPage(list: LinearLayout) {
    val groups = store.groups()
    val tabs = groups.filter { it.type == GroupType.TAB }
    val hasVisibleTab = tabs.any { !it.hidden }
    val allShown = !store.data.getBoolean(ALL_HIDDEN, false) || !hasVisibleTab
    val hasWork = home.repo.apps.values.any { home.repo.spaces.isWork(it) }
    val workShown = workTabShown()
    val recentShown = store.recentTab
    val tabBarMode = looks.str("tabBar")
    val wrap = tabBarMode == "wrap"
    val equal = tabBarMode == "equal" || tabBarMode == "underline"
    val underline = tabBarMode == "underline"
    fun choice(key: String) = LOOKS.first { it.key == key }

    // The bar as the drawer will show it, selected tab first. Each entry is (key, label, iconName) (#261, #329, #149).
    val allAt = store.data.allAt()
    val workAt = store.data.workAt()
    val atBottom = store.data.privateAtBottom()
    val hasPrivate = home.repo.spaces.privateTabShown
    val privateInBar =
        dev.vulcanlauncher.model.privateTabInBar(
            hasPrivate,
            atBottom && looks.drawerStyle() != dev.vulcanlauncher.model.DrawerStyle.PAGES,
            allShown,
            "",
        )
    val hiddenTabNames = tabs.filter { it.hidden }.mapTo(HashSet()) { it.name }
    val shownEntries: List<Triple<String, String, String?>> =
        dev.vulcanlauncher.model
            .drawerVisibleTabs(
                allUserTabs = tabs.map { it.name },
                hiddenUserTabs = hiddenTabNames,
                allAt = allAt,
                workAt = workAt,
                allShown = allShown,
                workShown = hasWork && workShown,
                recentShown = recentShown,
                privateInBar = privateInBar,
            )
            .map { key ->
                when (key) {
                    "" -> Triple("", allTabName(), allTabIcon())
                    "work" -> Triple("work", getString(R.string.tab_work), null)
                    "recent" -> Triple("recent", getString(R.string.tab_recent), null)
                    dev.vulcanlauncher.model.PRIVATE_TAB ->
                        Triple(dev.vulcanlauncher.model.PRIVATE_TAB, getString(R.string.tab_private), null)
                    else -> Triple(key, key, tabs.firstOrNull { it.name == key }?.icon)
                }
            }
    val bar =
        DrawerTabs(
                this,
                (6 * dp).toInt(),
                (32 * dp).toInt(),
                wrap,
                equal = equal,
                minEqualWidth = (MIN_EQUAL_TAB_DP * dp).toInt(),
            )
            .apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                // On the drawer's own surface: the card's tone can match the selected chip's fill.
                background = rounded(m3.surface, 12 * dp)
                val p = (8 * dp).toInt()
                setPadding(p, p, p, p)
                val firstKey = shownEntries.firstOrNull()?.first
                val ownHex =
                    when (firstKey) {
                        "" -> allTabColor()
                        null,
                        "work",
                        "private" -> null
                        else -> tabs.firstOrNull { it.name == firstKey }?.color
                    }
                val own = ownHex?.let { runCatching { Color.parseColor(it) }.getOrNull() }
                val fill = own ?: drawerTabFill()
                shownEntries.forEachIndexed { i, (_, n, iconName) ->
                    val on = i == 0
                    val ink = if (underline) m3.onSurface else onColor(fill)
                    val chipInk = if (on) ink else m3.onSurfaceVariant
                    addView(
                        tabChipText(n, iconName, chipInk).apply {
                            gravity = Gravity.CENTER
                            setSingleLine()
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            val hPad = ((if (equal) 6 else 12) * dp).toInt()
                            setPadding(hPad, 0, hPad, 0)
                            background =
                                when {
                                    !on -> null
                                    underline -> underlineTab(own ?: m3.onSurface, (2 * dp).toInt())
                                    else -> rounded(fill, 8 * dp)
                                }
                        },
                    )
                }
            }
    val tabBarChoice = choice("tabBar")
    val preview =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt(), (8 * dp).toInt())
            // Scroll / Equal / Underline: one row inside HorizontalScrollView; wrap: every tab; hidden: no bar.
            addView(
                when {
                    tabBarMode == "off" ->
                        text(getString(R.string.tab_bar_off_info), 13f, m3.onSurfaceVariant).apply {
                            gravity = Gravity.CENTER
                            minHeight = (48 * dp).toInt()
                            background = rounded(m3.surface, 12 * dp)
                        }
                    wrap -> bar
                    else ->
                        android.widget.HorizontalScrollView(context).apply {
                            isHorizontalScrollBarEnabled = false
                            isFillViewport = true
                            addView(bar)
                        }
                },
                LinearLayout.LayoutParams(-1, -2),
            )
        }
    val tabBarRow =
        listItem(
                null,
                getString(tabBarChoice.title),
                choiceName(tabBarChoice, tabBarChoice.values.indexOf(tabBarMode).coerceAtLeast(0)),
            ) {
                tabBarSheet(tabBarChoice)
            }
            .apply { tag = "tabBar" }
    val isolateChoice = choice("isolateTabs")
    // With no tab bar, swiping is the only way between tabs, so isolating them is off and says why.
    val isolateRow =
        sheetToggle(
                title = getString(isolateChoice.title),
                summary = getString(if (tabBarMode == "off") R.string.isolate_tabs_bar_hidden else isolateChoice.info),
                checked = looks.on("isolateTabs") && tabBarMode != "off",
                enabled = tabBarMode != "off",
            ) { on ->
                looks[isolateChoice] = if (on) "on" else "off"
                changed()
            }
            .apply { tag = "isolateTabs" }
    panel(list, null, listOf(preview, tabBarRow, isolateRow))

    fun row(title: CharSequence, summary: String?, shown: Boolean, onEye: () -> Unit, onClick: ((View) -> Unit)?) =
        listItem(
                null,
                title,
                if (shown) summary else getString(R.string.tab_hidden),
                trailing = eye(title.toString(), shown, onEye),
                onClick = onClick,
            )
            .apply { if (!shown) (getChildAt(0) as? LinearLayout)?.alpha = 0.6f }
    // Opens its sheet (name, colour, Keep in all, #131); tagged so a search for Keep in all lands on it.
    val allRow =
        row(
                allTabName(),
                getString(
                    if (looks.on("keepInAll")) R.string.tab_all_includes_grouped else R.string.tab_all_uncategorized,
                ),
                allShown,
                {
                    if (allShown && !hasVisibleTab) toast(getString(R.string.tab_all_needs_tab))
                    else {
                        store.edit { data.putBoolean(ALL_HIDDEN, allShown) }
                        home.drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
                        refresh()
                    }
                },
            ) {
                editAllTab()
            }
            .apply { tag = "keepInAll" }
    // Work profile: a briefcase after its name marks it as the system's, not a tab of your own.
    val workTitle =
        android.text.SpannableString(getString(R.string.tab_work) + "  \u200b").apply {
            val s = (16 * dp).roundToInt()
            setSpan(
                android.text.style.ImageSpan(
                    symbol("briefcase", m3.onSurfaceVariant, 16f).apply { setBounds(0, 0, s, s) },
                    if (android.os.Build.VERSION.SDK_INT >= 29) android.text.style.DynamicDrawableSpan.ALIGN_CENTER
                    else android.text.style.DynamicDrawableSpan.ALIGN_BOTTOM,
                ),
                length - 1,
                length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    val workRow =
        if (hasWork)
            row(
                workTitle,
                null,
                workShown,
                {
                    store.edit { data.putBoolean(WORK_HIDDEN, workShown) }
                    home.drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
                    refresh()
                },
                null,
            )
        else null
    val tabRows = tabs.map { g ->
        val countText = resources.getQuantityString(R.plurals.group_apps, g.apps.size, g.apps.size)
        val tabSummary = if (g.catchAll) "$countText · ${getString(R.string.tab_catch_new_short)}" else countText
        row(
                g.name,
                tabSummary,
                !g.hidden,
                {
                    saveGroups(
                        store.groups().map {
                            if (it.name == g.name && it.type == GroupType.TAB) it.copy(hidden = !g.hidden) else it
                        },
                    )
                },
            ) {
                editGroup(g)
            }
            .also { swipeToDelete(it) { deleteGroup(g) } }
    }
    // All apps and Work move among your tabs like any other tab: whichever sits first opens by default (#261).
    val tabRowByName = tabs.map { it.name }.zip(tabRows).toMap()
    val movable =
        withBuiltInTabs(tabs.map { it.name }, allAt, workAt).mapNotNull { slot ->
            when (slot) {
                ALL_SLOT -> allRow
                WORK_SLOT -> workRow
                else -> tabRowByName[slot]
            }
        }
    val reorder =
        Reorder(this, movable) { from, to ->
            val now = store.groups()
            moveBuiltInTabs(
                    now.filter { it.type == GroupType.TAB }.map { it.name },
                    allAt,
                    workAt,
                    workRow != null,
                    from,
                    to,
                )
                .let { (order, nextAllAt, nextWorkAt) ->
                    store.edit {
                        data.putInt(ALL_AT, nextAllAt)
                        if (workRow != null) data.putInt(WORK_AT, nextWorkAt)
                    }
                    saveGroups(withTabOrder(now, order))
                }
        }
    if (movable.size > 1) movable.forEach { (it as LinearLayout).addView(reorder.handle(it)) }
    val newTab = listItem(symbol("add", m3.primary), getString(R.string.new_tab)) { newGroup(GroupType.TAB) }
    // Explicit toggle for merging Work apps into All apps vs keeping them on their own tab (#321, backed by
    // WORK_HIDDEN).
    val separateWorkRow =
        if (hasWork)
            sheetToggle(
                title = getString(R.string.drawer_work_tab),
                summary =
                    getString(
                        if (workShown) R.string.drawer_work_tab_separate else R.string.drawer_work_tab_merged,
                    ),
                checked = workShown,
            ) { on ->
                store.edit { data.putBoolean(WORK_HIDDEN, !on) }
                home.drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
                refresh()
            }
        else null
    // Private Space is the system's, kept fixed outside the draggable list. It is a tab in the bar, or,
    // as Lawnchair and Supernova show it, a section at the bottom of All apps (#149); only a phone with a space has it.
    val privateRow =
        if (home.repo.spaces.privateUser != null)
            sheetToggle(
                title = getString(R.string.private_space),
                summary =
                    getString(
                        if (atBottom) R.string.private_at_bottom_section else R.string.private_at_bottom_tab,
                    ),
                checked = atBottom,
            ) { on ->
                store.edit { data.putBoolean(PRIVATE_AT_BOTTOM, on) }
                home.drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
                refresh()
            }
        else null
    // Recent apps (#166): a built-in tab of what was opened here, most recent first. The eye shows or hides it; a tap
    // picks how many apps it holds.
    val recentRow =
        row(
                getString(R.string.tab_recent),
                getString(R.string.recent_max_apps, store.recentTabLimit),
                recentShown,
                {
                    store.edit { data.putBoolean(RECENT_TAB, !recentShown) }
                    home.drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
                    refresh()
                },
            ) {
                recentLimitSheet()
            }
            .apply { tag = RECENT_TAB }
    panel(
        list,
        getString(R.string.tabs_in_bar),
        movable + listOfNotNull(recentRow, separateWorkRow, privateRow) + newTab,
    )
    if (tabs.isNotEmpty())
        list.addView(
            text(getString(R.string.tabs_hint), 13f, m3.onSurfaceVariant).apply {
                setPadding((32 * dp).toInt(), (12 * dp).toInt(), (32 * dp).toInt(), 0)
            },
        )
}

/**
 * The drawer's folders: a preview of where they sit in the grid with its First or Sorted with apps choice, then each
 * folder (tap to edit, drag to reorder, slide away to delete), and New folder or Suggest folders.
 */
fun SettingsActivity.foldersPage(list: LinearLayout) {
    val folders = store.groups().filter { it.type == GroupType.FOLDER }
    val first = looks.drawerOrdering().place == FolderPlace.FIRST
    // A real stretch of the drawer, around its first folder: the same list the drawer shows, never sorted here.
    class Cell(val name: String, val icon: Drawable)
    val cells =
        previewSlice(home.drawer.homeList(), { it is Drawer.Entry.FolderE }, 4, 2).mapNotNull {
            when (it) {
                is Drawer.Entry.AppE ->
                    Cell(
                        home.repo.label(it.app),
                        dev.vulcanlauncher.icons.withProfileBadge(
                            this,
                            home.repo.icon(it.app),
                            home.repo.badgeKey(it.app.pkg, it.app.serial),
                        ),
                    )
                is Drawer.Entry.FolderE -> Cell(it.group.name, groupIcon(it.group.apps))
                // A shortcut kept in the drawer (#243) shows as it does there.
                is Drawer.Entry.ShortcutE -> Cell(it.label, home.resolve(it.item)?.second ?: return@mapNotNull null)
                else -> null
            }
        }
    val grid =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            cells.chunks(4).forEach { rowCells ->
                addView(
                    LinearLayout(context).apply {
                        (0 until 4).forEach { i ->
                            addView(
                                LinearLayout(context).apply {
                                    orientation = LinearLayout.VERTICAL
                                    gravity = Gravity.CENTER_HORIZONTAL
                                    rowCells.getOrNull(i)?.let { c ->
                                        addView(
                                            ImageView(context).apply { setImageDrawable(c.icon) },
                                            LinearLayout.LayoutParams((40 * dp).toInt(), (40 * dp).toInt()),
                                        )
                                        addView(
                                            text(c.name, 11f, m3.onSurfaceVariant).apply {
                                                setSingleLine()
                                                ellipsize = android.text.TextUtils.TruncateAt.END
                                                gravity = Gravity.CENTER
                                            },
                                        )
                                    }
                                },
                                LinearLayout.LayoutParams(0, -2, 1f).apply { bottomMargin = (8 * dp).toInt() },
                            )
                        }
                    },
                )
            }
        }
    panel(
        list,
        getString(R.string.sec_preview),
        listOf(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                tag = "foldersFirst"
                setPadding((16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
                if (cells.isNotEmpty()) addView(grid)
                addView(
                    text(getString(R.string.folders_in_grid), 14f, m3.onSurfaceVariant).apply {
                        setPadding(0, if (cells.isNotEmpty()) (8 * dp).toInt() else 0, 0, (8 * dp).toInt())
                    },
                )
                addView(
                    segmented(
                            listOf(getString(R.string.folders_first), getString(R.string.folders_sorted)),
                            if (first) 0 else 1,
                        ) {
                            looks.setFolderPlace(if (it == 0) FolderPlace.FIRST else FolderPlace.WITH_APPS)
                            changed()
                        }
                        .apply { contentDescription = getString(R.string.folders_in_grid) },
                )
            },
        ),
    )

    val rows = folders.map { g ->
        val count = resources.getQuantityString(R.plurals.group_apps, g.apps.size, g.apps.size)
        val base = if (g.keepInDrawer) count else getString(R.string.folder_apps_only_folder, count)
        val tabLabel = g.tab?.let { t -> if (t == "work") getString(R.string.tab_work) else t }
        listItem(
                groupIcon(g.apps),
                g.name,
                if (tabLabel != null) getString(R.string.folder_in_tab, base, tabLabel) else base,
                appIcon = true,
            ) {
                editGroup(g)
            }
            .also { swipeToDelete(it) { deleteGroup(g) } }
    }
    val canDrag = rows.size > 1 && looks.drawerOrdering().sort == dev.vulcanlauncher.model.DrawerSort.MANUAL
    if (canDrag) {
        val reorder =
            Reorder(this, rows) { from, to -> saveGroups(reorderGroups(store.groups(), GroupType.FOLDER, from, to)) }
        rows.forEach { (it as LinearLayout).addView(reorder.handle(it)) }
    }
    // Two ways to add, side by side.
    fun add(icon: String, label: Int, onClick: () -> Unit) =
        text(getString(label), 14f, m3.primary, medium = true).apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = (56 * dp).toInt()
            val vPad = (8 * dp).toInt()
            setPaddingRelative((16 * dp).toInt(), vPad, (8 * dp).toInt(), vPad)
            compoundDrawablePadding = (12 * dp).toInt()
            setCompoundDrawablesRelative(
                symbol(icon, m3.primary, 20f).apply { setBounds(0, 0, intrinsicWidth, intrinsicHeight) },
                null,
                null,
                null,
            )
            background = pressable(null, 16 * dp)
            setOnClickListener { onClick() }
        }
    val adds =
        LinearLayout(this).apply {
            addView(
                add("add", R.string.new_folder) { newGroup(GroupType.FOLDER) },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            addView(
                View(context).apply { setBackgroundColor(m3.outlineVariant) },
                LinearLayout.LayoutParams(maxOf(1, (dp / 2).roundToInt()), (32 * dp).toInt()).apply {
                    gravity = Gravity.CENTER_VERTICAL
                },
            )
            addView(add("sparkle", R.string.suggest_folders) { suggestFolders() }, LinearLayout.LayoutParams(0, -2, 1f))
        }
    panel(list, getString(R.string.your_folders), rows + adds)
    list.addView(
        text(
                getString(
                    when {
                        folders.isEmpty() -> R.string.folders_empty
                        canDrag -> R.string.folders_hint
                        else -> R.string.folders_hint_sorted
                    },
                ),
                13f,
                m3.onSurfaceVariant,
            )
            .apply {
                setPadding((32 * dp).toInt(), (12 * dp).toInt(), (32 * dp).toInt(), 0)
            },
    )
}

fun VulcanActivity.askName(title: String, extra: View? = null, onName: (String) -> Unit) {
    val input = field("", getString(R.string.name))
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * dp).toInt(), (8 * dp).toInt(), (24 * dp).toInt(), 0)
            addView(input)
            extra?.let {
                addView(
                    it,
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = (8 * dp).toInt() },
                )
            }
        }
    sheet()
        .setTitle(title)
        .setView(box)
        .setPositiveButton(R.string.ok) { _, _ -> input.text.toString().trim().takeIf { it.isNotEmpty() }?.let(onName) }
        .setNegativeButton(R.string.cancel, null)
        .show()
    // Ready to type, as Nova's name dialogs: the field focused and the keyboard up.
    input.requestFocus()
    input.postDelayed(
        { getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(input, 0) },
        150,
    )
}

private fun VulcanActivity.askFolderName(onCreate: (String, Boolean) -> Unit) {
    var keep = false
    val check =
        checkRow(getString(R.string.folder_keep_in_drawer), false) { keep = it }
            .apply {
                setPaddingRelative(0, 0, 0, 0)
            }
    askName(getString(R.string.new_folder), extra = check) { name -> onCreate(name, keep) }
}

private fun SettingsActivity.newGroup(type: GroupType) {
    fun create(name: String, keepInDrawer: Boolean) {
        val groups = store.groups()
        if (nameTaken(groups, name)) {
            toast(getString(R.string.group_exists))
            return
        }
        chooseApps(name, emptyList(), groups, name) { apps, rest ->
            saveGroups(rest + Group(name, type, apps, keepInDrawer = keepInDrawer))
        }
    }
    if (type == GroupType.FOLDER) askFolderName(::create)
    else askName(getString(R.string.new_tab)) { create(it, false) }
}

/**
 * Group [name]'s apps: those still ticked keep their place (a tab's arranged order), new ones go at the end. New ones
 * that are in other groups too can be moved here in one go, leaving those groups ([onDone] gets [groups] with them
 * taken out).
 */
private fun VulcanActivity.chooseApps(
    title: String,
    current: List<String>,
    groups: List<Group>,
    name: String,
    onDone: (List<String>, List<Group>) -> Unit,
) {
    val others = groupsOfApps(groups, name)
    appSwitches(title, current, others) { chosen ->
        val apps = current.filter { it in chosen } + chosen.filter { it !in current }
        val shared = chosen.filter { it !in current && it in others }.toSet()
        if (shared.isEmpty()) return@appSwitches onDone(apps, groups)
        sheet()
            .setTitle(R.string.move_apps_title)
            .setMessage(resources.getQuantityString(R.plurals.move_apps_message, shared.size, shared.size))
            .setPositiveButton(R.string.move_apps_move) { _, _ -> onDone(apps, withoutApps(groups, shared, name)) }
            .setNegativeButton(R.string.move_apps_keep) { _, _ -> onDone(apps, groups) }
            .setOnCancelListener { onDone(apps, groups) }
            .show()
    }
}

/** Sorts a drawer folder's apps A–Z by their current labels and saves the updated groups (#269). */
fun VulcanActivity.sortDrawerFolder(g: Group) {
    val groups = store.groups()
    val cur = groups.firstOrNull { it.name == g.name && it.type == GroupType.FOLDER } ?: return
    val sorted = sortGroupApps(cur, labelOf = { k -> home.repo.app(k)?.let(home.repo::label) })
    if (sorted.apps != cur.apps) {
        saveGroups(groups.map { if (it.name == cur.name && it.type == GroupType.FOLDER) sorted else it })
    }
}

/**
 * Picks a tab's icon (#329, #348): searchable grid of built-in symbols plus None, and custom icon pickers (installed
 * icon packs, app icons, and gallery image when opened from Home). Done gives the symbol name / custom icon code, or
 * null for no icon.
 */
fun VulcanActivity.pickTabIcon(current: String?, done: (String?) -> Unit) {
    val none = getString(R.string.tab_icon_none)
    val choices: List<Pair<String?, String>> =
        listOf(null to none) +
            TAB_ICONS.map { name ->
                name to
                    getString(
                        when (name) {
                            "apps" -> R.string.tab_icon_apps
                            "star" -> R.string.tab_icon_star
                            "home" -> R.string.tab_icon_home
                            "briefcase" -> R.string.folder_sample_name
                            "folder" -> R.string.tab_icon_folder
                            "globe" -> R.string.tab_icon_globe
                            "music" -> R.string.tab_icon_music
                            "camera" -> R.string.sample_app_camera
                            "message" -> R.string.tab_icon_chat
                            "phone" -> R.string.tab_icon_phone
                            "mail" -> R.string.tab_icon_mail
                            "cart" -> R.string.tab_icon_cart
                            "gamepad" -> R.string.tab_icon_gamepad
                            "heart" -> R.string.tab_icon_heart
                            "bolt" -> R.string.tab_icon_bolt
                            "palette" -> R.string.tab_icon_palette
                            "book" -> R.string.tab_icon_book
                            "tool" -> R.string.tab_icon_tool
                            "settings" -> R.string.settings
                            "lock" -> R.string.tab_icon_lock
                            "calendar" -> R.string.tab_icon_calendar
                            "clock" -> R.string.clock
                            "search" -> R.string.tab_icon_search
                            "mic" -> R.string.tab_icon_mic
                            "person" -> R.string.tab_icon_person
                            "play" -> R.string.tab_icon_play
                            "download" -> R.string.tab_icon_download
                            "link" -> R.string.tab_icon_link
                            "pin" -> R.string.tab_icon_pin
                            "tag" -> R.string.tab_icon_tag
                            "archive" -> R.string.tab_icon_archive
                            "shield" -> R.string.tab_icon_shield
                            "refresh" -> R.string.tab_icon_refresh
                            "history" -> R.string.tab_icon_history
                            "bookmark" -> R.string.tab_icon_bookmark
                            "note" -> R.string.tab_icon_note
                            "image" -> R.string.tab_icon_image
                            "sun" -> R.string.tab_icon_sun
                            "moon" -> R.string.night_dark_label
                            "sparkle" -> R.string.tab_icon_sparkle
                            "widgets" -> R.string.tab_icon_widgets
                            "layers" -> R.string.tab_icon_layers
                            "cloud" -> R.string.tab_icon_cloud
                            "plane" -> R.string.tab_icon_plane
                            "car" -> R.string.tab_icon_car
                            "wallet" -> R.string.tab_icon_wallet
                            "gift" -> R.string.tab_icon_gift
                            "film" -> R.string.tab_icon_film
                            "headphones" -> R.string.tab_icon_headphones
                            "code" -> R.string.tab_icon_code
                            "flag" -> R.string.tab_icon_flag
                            "coffee" -> R.string.tab_icon_coffee
                            "map" -> R.string.tab_icon_map
                            "paw" -> R.string.tab_icon_paw
                            else -> R.string.tab_icon_none
                        },
                    )
            }
    var picked = current
    val columns = 4
    val gap = (8 * dp).toInt()
    val cellSize = (64 * dp).toInt()
    lateinit var dlg: android.app.AlertDialog
    val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val scroll = ScrollView(this).apply { addView(grid) }

    fun renderGrid(query: String) {
        grid.removeAllViews()
        val shown = dev.vulcanlauncher.icons.filterTabIcons(choices, query)
        val cards = mutableListOf<Pair<String?, LinearLayout>>()
        shown.chunks(columns).forEachIndexed { rowIndex, rowItems ->
            val row =
                LinearLayout(this).apply {
                    isBaselineAligned = false
                    for (c in 0 until columns) {
                        val lp =
                            LinearLayout.LayoutParams(0, cellSize, 1f).apply {
                                if (c > 0) marginStart = gap
                            }
                        if (c >= rowItems.size) {
                            addView(View(context), lp)
                            continue
                        }
                        val (key, label) = rowItems[c]
                        val card =
                            LinearLayout(context).apply {
                                orientation = LinearLayout.VERTICAL
                                gravity = Gravity.CENTER
                                contentDescription = label
                                setOnClickListener {
                                    picked = key
                                    cards.forEach { (k, cardView) ->
                                        val sel = k == picked
                                        cardView.background =
                                            pressable(
                                                if (sel) rounded(m3.raised, 14 * dp, m3.on, 2 * dp)
                                                else rounded(m3.surface, 14 * dp, m3.outlineVariant, dp),
                                                14 * dp,
                                            )
                                        (cardView.getChildAt(0) as ImageView).apply {
                                            if (k != null) {
                                                visibility = View.VISIBLE
                                                setImageDrawable(
                                                    symbol(k, if (sel) m3.onSurface else m3.onSurfaceVariant, 28f),
                                                )
                                            } else {
                                                visibility = View.GONE
                                            }
                                        }
                                        (cardView.getChildAt(1) as android.widget.TextView).setTextColor(
                                            if (sel) m3.onSurface else m3.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        val sel = key == picked
                        card.background =
                            pressable(
                                if (sel) rounded(m3.raised, 14 * dp, m3.on, 2 * dp)
                                else rounded(m3.surface, 14 * dp, m3.outlineVariant, dp),
                                14 * dp,
                            )
                        card.addView(
                            ImageView(context).apply {
                                if (key != null) {
                                    setImageDrawable(symbol(key, if (sel) m3.onSurface else m3.onSurfaceVariant, 28f))
                                } else {
                                    visibility = View.GONE
                                }
                            },
                            LinearLayout.LayoutParams((28 * dp).toInt(), (28 * dp).toInt()),
                        )
                        card.addView(
                            text(label, 11f, if (sel) m3.onSurface else m3.onSurfaceVariant).apply {
                                gravity = Gravity.CENTER
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                setPadding(0, (2 * dp).toInt(), 0, 0)
                            },
                        )
                        cards += key to card
                        addView(card, lp)
                    }
                }
            grid.addView(row, LinearLayout.LayoutParams(-1, -2).apply { if (rowIndex > 0) topMargin = gap })
        }
        scroll.scrollTo(0, 0)
    }

    val searchField =
        field("", getString(R.string.search_icons)).apply {
            addTextChangedListener(
                object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

                    override fun afterTextChanged(s: android.text.Editable?) {
                        renderGrid(s?.toString().orEmpty())
                    }
                },
            )
        }

    fun customChip(icon: String, label: String, onClick: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val hp = (12 * dp).toInt()
            val vp = (7 * dp).toInt()
            setPadding(hp, vp, hp, vp)
            background = pressable(rounded(m3.surface, 20 * dp, m3.outlineVariant, dp), 20 * dp)
            addView(
                ImageView(context).apply { setImageDrawable(symbol(icon, m3.onSurfaceVariant, 16f)) },
                LinearLayout.LayoutParams((16 * dp).toInt(), (16 * dp).toInt()).apply { marginEnd = (6 * dp).toInt() },
            )
            addView(text(label, 12.5f, m3.onSurface, medium = true))
            setOnClickListener { onClick() }
        }

    val packs = dev.vulcanlauncher.icons.iconPacks(this)
    val customRow =
        android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    if (packs.isNotEmpty()) {
                        addView(
                            customChip("palette", getString(R.string.set_iconPack)) {
                                val packRows = packs.map { (pkg, name) ->
                                    runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull() to name
                                }
                                pickList(getString(R.string.set_iconPack), packRows) { idx ->
                                    val pkg = packs[idx].first
                                    if (dev.vulcanlauncher.icons.loadIconPack(this@pickTabIcon, pkg) == null) {
                                        toast(getString(R.string.icon_pack_unreadable))
                                    } else {
                                        val token =
                                            dev.vulcanlauncher.IconGridActivity.setPick { code ->
                                                dlg.dismiss()
                                                done(code)
                                            }
                                        startActivity(
                                            android.content
                                                .Intent(
                                                    this@pickTabIcon,
                                                    dev.vulcanlauncher.IconGridActivity::class.java,
                                                )
                                                .putExtra("pack", pkg)
                                                .putExtra("pickToken", token)
                                                .addFlags(
                                                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                                                        android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK,
                                                ),
                                        )
                                    }
                                }
                            },
                            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = gap },
                        )
                    }
                    addView(
                        customChip("apps", getString(R.string.icon_from_app)) {
                            pickApp(getString(R.string.icon_from_app)) { app ->
                                dlg.dismiss()
                                done("app:${app.pkg}/${app.cls}")
                            }
                        },
                        LinearLayout.LayoutParams(-2, -2).apply { marginEnd = gap },
                    )
                    (this@pickTabIcon as? dev.vulcanlauncher.MainActivity)?.let { main ->
                        addView(
                            customChip("image", getString(R.string.icon_from_gallery)) {
                                dlg.dismiss()
                                main.pickImage { uri -> done("uri:$uri") }
                            },
                            LinearLayout.LayoutParams(-2, -2),
                        )
                    }
                },
            )
        }

    renderGrid("")
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * dp).toInt()
            setPadding(p, (8 * dp).toInt(), p, (8 * dp).toInt())
            addView(searchField, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (10 * dp).toInt() })
            addView(customRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (10 * dp).toInt() })
            addView(scroll, LinearLayout.LayoutParams(-1, (280 * dp).toInt()))
        }
    dlg =
        sheet()
            .setTitle(R.string.tab_icon)
            .setView(box)
            .setPositiveButton(R.string.done) { _, _ -> done(picked) }
            .setNegativeButton(R.string.cancel, null)
            .show()
}

/**
 * A tab's or folder's sheet: its name (saved when the sheet closes), its apps, a tab's order, colour and icon, turning
 * it into the other kind, and Delete beside Done.
 */
fun VulcanActivity.editGroup(g: Group) {
    val name = field(g.name, getString(R.string.name))
    var color = g.color
    var icon = g.icon
    var keepInDrawer = g.keepInDrawer
    var folderTab = g.tab
    var catchAll = g.catchAll
    lateinit var d: android.app.AlertDialog
    /** The group's name now: the typed one once [keep] has saved it. */
    var now = g.name
    var kept = false
    fun current() = store.groups().firstOrNull { it.name == now && it.type == g.type }
    /**
     * Saves the typed name, colour and drawer-list visibility. Run before anything else reads the groups, and when the
     * sheet closes.
     */
    fun keep() {
        if (kept) return
        kept = true
        val groups = store.groups()
        val cur = groups.firstOrNull { it.name == now && it.type == g.type } ?: return
        val typed = name.text.toString().trim()
        val newName =
            when {
                typed.isEmpty() || typed == cur.name -> cur.name
                nameTaken(groups, typed) -> {
                    toast(getString(R.string.group_exists))
                    cur.name
                }
                else -> typed
            }
        if (
            newName != cur.name ||
                color != cur.color ||
                icon != cur.icon ||
                keepInDrawer != cur.keepInDrawer ||
                folderTab != cur.tab ||
                catchAll != cur.catchAll
        )
            saveGroups(
                groups.map {
                    if (it.name == now && it.type == g.type)
                        it.copy(
                            name = newName,
                            color = color,
                            icon = icon,
                            keepInDrawer = keepInDrawer,
                            tab = folderTab,
                            catchAll = catchAll,
                        )
                    else if (catchAll && it.type == GroupType.TAB && it.catchAll) it.copy(catchAll = false) else it
                },
                renamed = cur.name to newName,
            )
        now = newName
    }
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (20 * dp).toInt(), (16 * dp).toInt(), (8 * dp).toInt())
        }
    box.addView(
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), (12 * dp).toInt())
            addView(
                ImageView(context).apply { setImageDrawable(groupIcon(g.apps)) },
                LinearLayout.LayoutParams((52 * dp).toInt(), (52 * dp).toInt()).apply { marginEnd = (16 * dp).toInt() },
            )
            addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        },
    )
    val rows =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(m3.surfaceHighest, 18 * dp)
            clipToOutline = true
        }
    rows.addView(
        listItem(symbol("apps"), getString(R.string.choose_apps), appNames(g.apps).ifEmpty { null }) {
            d.dismiss()
            keep()
            chooseApps(now, g.apps, store.groups(), now) { apps, rest ->
                saveGroups(rest.map { if (it.name == now && it.type == g.type) it.copy(apps = apps) else it })
            }
        },
    )
    if (g.type == GroupType.FOLDER && g.apps.size > 1) {
        rows.addView(
            listItem(symbol("sort"), getString(R.string.folder_sort)) {
                d.dismiss()
                keep()
                current()?.let(::sortDrawerFolder)
            },
        )
    }
    if (g.type == GroupType.FOLDER) {
        val allGroups = store.groups()
        val hasWork = home.repo.apps.values.any { home.repo.spaces.isWork(it) } && workTabShown()
        val tabChoices: List<Pair<String?, String>> =
            ArrayList<Pair<String?, String>>().apply {
                add(null to getString(R.string.folder_tab_default, allTabName()))
                allGroups.filter { it.type == GroupType.TAB }.forEach { t -> add(t.name to t.name) }
                if (hasWork) add("work" to getString(R.string.tab_work))
            }
        if (tabChoices.size > 1) {
            fun labelOf(t: String?) = tabChoices.firstOrNull { it.first == t }?.second ?: tabChoices.first().second
            lateinit var tabRow: View
            tabRow =
                listItem(symbol("tabs"), getString(R.string.folder_tab), labelOf(folderTab)) {
                    val chosen = tabChoices.indexOfFirst { it.first == folderTab }.coerceAtLeast(0)
                    sheet()
                        .setTitle(R.string.folder_tab)
                        .setSingleChoiceItems(tabChoices.map { it.second }.toTypedArray(), chosen) { dlg, i ->
                            dlg.dismiss()
                            folderTab = tabChoices[i].first
                            ((tabRow as? LinearLayout)?.getChildAt(1) as? LinearLayout)
                                ?.getChildAt(1)
                                ?.let { it as? android.widget.TextView }
                                ?.text = labelOf(folderTab)
                        }
                        .show()
                }
            rows.addView(tabRow)
        }
        val toggle = Toggle(this, keepInDrawer)
        rows.addView(
            listItem(
                    symbol("show"),
                    getString(R.string.folder_keep_in_drawer),
                    getString(R.string.folder_keep_in_drawer_info),
                    trailing = toggle,
                ) {
                    keepInDrawer = !keepInDrawer
                    toggle.checked = keepInDrawer
                }
                .apply { readAsSwitch(toggle) },
        )
    }
    if (g.type == GroupType.TAB)
        rows.addView(
            listItem(symbol("drag"), getString(R.string.arrange_apps)) {
                d.dismiss()
                keep()
                val cur = current()
                val keys =
                    if (cur == null || cur.hidden)
                        cur?.let { c ->
                            val valid = c.apps.toSet()
                            c.order.filter { it in valid } + c.apps.filter { it !in c.order }
                        } ?: g.apps
                    else home.drawer.tabOrderKeys(now)
                arrangeTab(now, keys)
            },
        )
    // A tab's own colour, as Nova's: it marks the tab while it's selected (Drawer.buildTabs). No setting of its own
    // (#49).
    // It opens the same colour sheet as every other colour, with the tab bar as its sample; saved when this sheet
    // closes.
    if (g.type == GroupType.TAB) {
        val dot = View(this).apply { layoutParams = LinearLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt()) }
        fun show() {
            dot.background =
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: drawerTabFill())
                    setStroke(dp.toInt(), m3.outlineVariant)
                }
        }
        show()
        rows.addView(
            listItem(symbol("palette"), getString(R.string.tab_color), trailing = dot) {
                pickTabColor(g.name, color) {
                    color = it
                    show()
                }
            },
        )
        // A tab's own icon (#329), shown beside its name in the drawer's tab bar; saved when this sheet closes.
        val iconPreview =
            ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt())
                scaleType = ImageView.ScaleType.CENTER
            }
        fun showIcon() {
            iconPreview.setImageDrawable(
                icon?.let { tabIconDrawable(it, m3.onSurfaceVariant, 20f) } ?: symbol("close", m3.outline, 20f),
            )
        }
        showIcon()
        rows.addView(
            listItem(symbol("star"), getString(R.string.tab_icon), trailing = iconPreview) {
                pickTabIcon(icon) {
                    icon = it
                    showIcon()
                }
            },
        )
        // Catch new / uncategorized apps in this tab so hiding All apps never strands new installs (#258).
        val catchToggle = Toggle(this, catchAll)
        rows.addView(
            listItem(
                    symbol("download"),
                    getString(R.string.tab_catch_new),
                    getString(R.string.tab_catch_new_info),
                    trailing = catchToggle,
                ) {
                    catchAll = !catchAll
                    catchToggle.checked = catchAll
                }
                .apply { readAsSwitch(catchToggle) },
        )
    }
    val other = if (g.type == GroupType.TAB) GroupType.FOLDER else GroupType.TAB
    rows.addView(
        listItem(
            symbol(if (other == GroupType.TAB) "tabs" else "folder"),
            getString(if (other == GroupType.TAB) R.string.convert_to_tab else R.string.convert_to_folder),
        ) {
            keep()
            current()?.let { cur ->
                saveGroups(
                    store.groups().map {
                        if (it === cur || (it.name == cur.name && it.type == cur.type))
                            if (other == GroupType.FOLDER)
                                it.copy(
                                    type = other,
                                    hidden = false,
                                    color = null,
                                    icon = null,
                                    catchAll = false,
                                    order = emptyList(),
                                    keepInDrawer = false,
                                )
                            else it.copy(type = other, keepInDrawer = true, tab = null, icon = null, catchAll = false)
                        else it
                    },
                )
            }
            d.dismiss()
        },
    )
    box.addView(rows)
    // Delete is quiet text on the left, away from Done.
    box.addView(
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (16 * dp).toInt(), 0, 0)
            addView(
                text(getString(R.string.delete), 14f, m3.error, medium = true).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minHeight = (44 * dp).toInt()
                    setPadding((12 * dp).toInt(), 0, (16 * dp).toInt(), 0)
                    compoundDrawablePadding = (8 * dp).toInt()
                    setCompoundDrawablesRelative(
                        symbol("delete", m3.error, 20f).apply { setBounds(0, 0, intrinsicWidth, intrinsicHeight) },
                        null,
                        null,
                        null,
                    )
                    background = pressable(null, 22 * dp, m3.error)
                    // Saved first: Delete can still be cancelled, and it deletes by the name as saved.
                    setOnClickListener {
                        keep()
                        d.dismiss()
                        current()?.let { deleteGroup(it) }
                    }
                },
            )
            addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            addView(
                text(getString(R.string.done), 14f, m3.onPrimary, medium = true).apply {
                    gravity = Gravity.CENTER
                    minHeight = (44 * dp).toInt()
                    setPadding((24 * dp).toInt(), 0, (24 * dp).toInt(), 0)
                    background = pressable(rounded(m3.primary, 22 * dp), 22 * dp, m3.onPrimary)
                    setOnClickListener { d.dismiss() }
                },
            )
        },
    )
    d = sheet().setView(ScrollView(this).apply { addView(box) }).create()
    // Closing the sheet any way keeps the new name and colour.
    d.setOnDismissListener { if (!isDestroyed) keep() }
    d.show()
}

/**
 * All apps' sheet (#131, #145): its name and colour, saved when the sheet closes (blank or the default name: unset),
 * Keep in all, and Hide this tab when another user tab is shown. Shared between the drawer and Settings › Tabs.
 */
fun VulcanActivity.editAllTab() {
    val name = field(allTabName(), getString(R.string.name))
    var color = allTabColor()
    var icon = allTabIcon()
    lateinit var d: android.app.AlertDialog
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (20 * dp).toInt(), (16 * dp).toInt(), (8 * dp).toInt())
        }
    box.addView(
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), (12 * dp).toInt())
            addView(
                ImageView(context).apply {
                    setImageDrawable(symbol("apps"))
                    scaleType = ImageView.ScaleType.CENTER
                    background = rounded(m3.surfaceHighest, 16 * dp)
                },
                LinearLayout.LayoutParams((52 * dp).toInt(), (52 * dp).toInt()).apply { marginEnd = (16 * dp).toInt() },
            )
            addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        },
    )
    val rows =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(m3.surfaceHighest, 18 * dp)
            clipToOutline = true
        }
    val dot = View(this).apply { layoutParams = LinearLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt()) }
    fun show() {
        dot.background =
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: drawerTabFill())
                setStroke(dp.toInt(), m3.outlineVariant)
            }
    }
    show()
    val otherTab =
        store.groups().firstOrNull { it.type == GroupType.TAB && !it.hidden }?.name
            ?: getString(R.string.tab_work).takeIf {
                home.repo.apps.values.any { home.repo.spaces.isWork(it) } && workTabShown()
            }
            ?: getString(R.string.tab_private).takeIf { home.repo.spaces.privateUser != null }
    rows.addView(
        listItem(symbol("palette"), getString(R.string.tab_color), trailing = dot) {
            pickTabColor(
                name.text.toString().trim().ifEmpty { getString(R.string.tab_all) },
                color,
                otherTab,
            ) {
                color = it
                show()
            }
        },
    )
    // All apps' own icon (#329), shown beside its name in the drawer's tab bar; saved when this sheet closes.
    val iconPreview =
        ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt())
            scaleType = ImageView.ScaleType.CENTER
        }
    fun showIcon() {
        iconPreview.setImageDrawable(
            icon?.let { symbol(it, m3.onSurfaceVariant, 20f) } ?: symbol("close", m3.outline, 20f),
        )
    }
    showIcon()
    rows.addView(
        listItem(symbol("star"), getString(R.string.tab_icon), trailing = iconPreview) {
            pickTabIcon(icon) {
                icon = it
                showIcon()
            }
        },
    )
    rows.addView(
        checkRow(getString(R.string.set_keepInAll), looks.on("keepInAll")) {
            looks[LOOKS.first { c -> c.key == "keepInAll" }] = if (it) "on" else "off"
            home.drawerOrNull?.invalidate()
            (this as? SettingsActivity)?.changed()
        },
    )
    val allHidden = store.data.getBoolean(ALL_HIDDEN, false)
    val hasVisibleTab = store.groups().any { it.type == GroupType.TAB && !it.hidden }
    if (!allHidden && hasVisibleTab)
        rows.addView(
            listItem(symbol("hide"), getString(R.string.tab_all_hide), getString(R.string.tab_all_hide_info)) {
                store.edit { data.putBoolean(ALL_HIDDEN, true) }
                d.dismiss()
            },
        )
    box.addView(rows)
    box.addView(
        LinearLayout(this).apply {
            gravity = Gravity.END
            setPadding(0, (16 * dp).toInt(), 0, 0)
            addView(
                text(getString(R.string.done), 14f, m3.onPrimary, medium = true).apply {
                    gravity = Gravity.CENTER
                    minHeight = (44 * dp).toInt()
                    setPadding((24 * dp).toInt(), 0, (24 * dp).toInt(), 0)
                    background = pressable(rounded(m3.primary, 22 * dp), 22 * dp, m3.onPrimary)
                    setOnClickListener { d.dismiss() }
                },
            )
        },
    )
    d = sheet().setView(ScrollView(this).apply { addView(box) }).create()
    // Closing the sheet any way keeps the name and colour.
    d.setOnDismissListener {
        if (isDestroyed) return@setOnDismissListener
        val typed = name.text.toString().trim()
        store.edit {
            data.also {
                it.putData(ALL_NAME, typed.takeIf { t -> t.isNotEmpty() && t != getString(R.string.tab_all) })
                it.putData(ALL_COLOR, color)
                it.putData(ALL_ICON, icon)
            }
        }
        home.drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
        (this as? SettingsActivity)?.refresh()
    }
    d.show()
}

/** Asks, showing what's in [g], then deletes it and puts its apps back in the drawer. */
fun VulcanActivity.deleteGroup(g: Group) {
    fun go() = saveGroups(store.groups().filterNot { it.name == g.name && it.type == g.type })
    val icons =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (16 * dp).toInt(), 0, 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            g.apps
                .mapNotNull { home.repo.app(it) }
                .take(6)
                .forEach { app ->
                    addView(
                        ImageView(context).apply {
                            setImageDrawable(
                                dev.vulcanlauncher.icons.withProfileBadge(
                                    context,
                                    home.repo.icon(app),
                                    home.repo.badgeKey(app.pkg, app.serial),
                                ),
                            )
                        },
                        LinearLayout.LayoutParams((28 * dp).toInt(), (28 * dp).toInt()).apply {
                            marginEnd = (6 * dp).toInt()
                        },
                    )
                }
            if (g.apps.size > 6)
                addView(
                    text("+${g.apps.size - 6}", 12f, m3.onSurfaceVariant).apply {
                        gravity = Gravity.CENTER
                        setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), 0)
                        background = rounded(m3.surfaceHigh, 14 * dp)
                    },
                    LinearLayout.LayoutParams(-2, (28 * dp).toInt()),
                )
        }
    val body =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * dp).toInt(), (8 * dp).toInt(), (24 * dp).toInt(), 0)
            addView(
                text(
                    resources.getQuantityString(
                        if (g.type == GroupType.TAB) R.plurals.delete_tab_message else R.plurals.delete_folder_message,
                        g.apps.size,
                        g.apps.size,
                    ),
                    14f,
                    m3.onSurfaceVariant,
                ),
            )
            addView(icons)
        }
    // Cancelled from a slide, the row springs back with the page.
    val back = {
        (this as? SettingsActivity)?.refresh()
        Unit
    }
    val d =
        dialog()
            .setIcon(symbol("delete", m3.error))
            .setTitle(getString(R.string.delete_group_title, g.name))
            .setView(body)
            .setPositiveButton(R.string.delete) { _, _ -> go() }
            .setNegativeButton(R.string.cancel) { _, _ -> back() }
            .setOnCancelListener { back() }
            .show()
    d.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.setTextColor(m3.error)
}

/**
 * The selected tab's fill when the tab has no colour of its own: solid ink, so it stands out from the plain ones
 * (0.32).
 */
fun VulcanActivity.tabFill() = m3.onSurface

/** A drawer tab's fill when it has no colour of its own: the drawer accent in Custom colors, else [fallback]. */
fun VulcanActivity.drawerTabFill(fallback: Int = tabFill()) = looks.colors(darkPanels)["drawerAccent"] ?: fallback

fun VulcanActivity.addToGroup(key: String) {
    val groups = store.groups()
    // A checklist: the app's groups start ticked, so unticking one takes it out.
    val checked = BooleanArray(groups.size) { key in groups[it].apps }
    fun save(extra: List<Group> = emptyList()) =
        saveGroups(
            groups.mapIndexed { i, g ->
                when {
                    checked[i] && key !in g.apps -> g.copy(apps = g.apps + key)
                    !checked[i] -> g.copy(apps = g.apps - key)
                    else -> g
                }
            } + extra,
        )
    sheet()
        .setTitle(R.string.add_to_group)
        .setMultiChoiceItems(groups.map { it.name }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
        .setPositiveButton(R.string.ok) { _, _ -> save() }
        .setNegativeButton(R.string.cancel, null)
        .setNeutralButton(R.string.new_folder) { _, _ ->
            askFolderName { name, keepInDrawer ->
                // Groups are found by name: a second one of the same name would be edited and deleted along with the
                // first.
                if (nameTaken(groups, name)) toast(R.string.group_exists)
                else save(listOf(Group(name, GroupType.FOLDER, listOf(key), keepInDrawer = keepInDrawer)))
            }
        }
        .show()
}

/**
 * Suggested folders, one per app category: each ticked to start, with the apps it would take. Create makes the ticked
 * ones.
 */
private fun SettingsActivity.suggestFolders() {
    val byName = smartCategories()
    val groups = store.groups()
    val foldered = groups.filter { it.type == GroupType.FOLDER }.flatMap { it.apps }.toSet()
    // Only what Create would change: a new folder of two or more, or apps for a folder of that name.
    val ideas =
        byName
            .filter { (n, keys) -> smartGroups(groups, mapOf(n to keys)).let { it.second + it.third > 0 } }
            .entries
            .sortedByDescending { (_, keys) -> keys.count { it !in foldered } }
    if (ideas.isEmpty()) {
        toast(getString(R.string.no_new_categories))
        return
    }
    val on = ideas.map { it.key }.toMutableSet()
    var keepInDrawer = false
    lateinit var d: android.app.AlertDialog
    fun cta() =
        d.getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.apply {
            text = if (on.isEmpty()) getString(R.string.create) else getString(R.string.create_n, on.size)
            isEnabled = on.isNotEmpty()
        }
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
            addView(
                text(getString(R.string.suggest_info), 14f, m3.onSurfaceVariant).apply {
                    setPadding((16 * dp).toInt(), 0, (16 * dp).toInt(), (8 * dp).toInt())
                },
            )
            for ((n, keys) in ideas) {
                val fresh = keys.filter { it !in foldered }
                val check =
                    android.widget.CheckBox(context).apply {
                        isChecked = true
                        isClickable = false
                        isFocusable = false
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        buttonTintList =
                            android.content.res.ColorStateList(
                                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                                intArrayOf(m3.on, m3.onSurfaceVariant),
                            )
                    }
                addView(
                    listItem(
                            groupIcon(fresh),
                            n,
                            appNames(fresh, 4),
                            trailing = check,
                            appIcon = true,
                            summaryLines = 1,
                        ) {
                            check.isChecked = !check.isChecked
                            if (check.isChecked) on += n else on -= n
                            cta()
                        }
                        .apply {
                            accessibilityDelegate =
                                object : View.AccessibilityDelegate() {
                                    override fun onInitializeAccessibilityNodeInfo(
                                        v: View,
                                        info: android.view.accessibility.AccessibilityNodeInfo,
                                    ) {
                                        super.onInitializeAccessibilityNodeInfo(v, info)
                                        info.className = android.widget.CheckBox::class.java.name
                                        info.isCheckable = true
                                        info.isChecked = check.isChecked
                                    }
                                }
                        },
                )
            }
            if (ideas.any { (n, _) -> groups.none { it.name == n && it.type == GroupType.FOLDER } })
                addView(
                    checkRow(getString(R.string.folder_keep_in_drawer), false) { keepInDrawer = it }
                        .apply {
                            setPaddingRelative((8 * dp).toInt(), (4 * dp).toInt(), (16 * dp).toInt(), 0)
                        },
                )
        }
    d =
        sheet()
            .setTitle(R.string.suggest_title)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.create) { _, _ ->
                val (out, count, added) = smartGroups(store.groups(), byName.filterKeys { it in on }, keepInDrawer)
                if (count > 0) toast(resources.getQuantityString(R.plurals.created_folders, count, count))
                else if (added > 0) toast(resources.getQuantityString(R.plurals.added_to_folders, added, added))
                saveGroups(out)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    cta()
}

/** Each app category's folder name and its apps' keys (see [smartCategory]), A to Z. */
private fun SettingsActivity.smartCategories(): Map<String, List<String>> {
    // Apps whose intent filters say what they are, for those that declare no category.
    fun role(cat: Int, vararg intents: Intent) =
        intents.flatMap { packageManager.queryIntentActivities(it, 0) }.map { it.activityInfo.packageName to cat }
    fun main(c: String) = Intent(Intent.ACTION_MAIN).addCategory(c)
    val roles =
        (role(CAT_TOOLS, main(Intent.CATEGORY_APP_CALCULATOR), main(Intent.CATEGORY_APP_FILES)) +
                role(ApplicationInfo.CATEGORY_NEWS, main(Intent.CATEGORY_APP_WEATHER)) +
                role(
                    ApplicationInfo.CATEGORY_PRODUCTIVITY,
                    main(Intent.CATEGORY_APP_CALENDAR),
                    main(Intent.CATEGORY_APP_EMAIL),
                    Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:")),
                ) +
                role(
                    ApplicationInfo.CATEGORY_SOCIAL,
                    main(Intent.CATEGORY_APP_MESSAGING),
                    main(Intent.CATEGORY_APP_CONTACTS),
                    Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:")),
                    Intent(Intent.ACTION_DIAL),
                ) +
                role(ApplicationInfo.CATEGORY_MAPS, main(Intent.CATEGORY_APP_MAPS)) +
                role(ApplicationInfo.CATEGORY_AUDIO, main(Intent.CATEGORY_APP_MUSIC)) +
                role(CAT_HEALTH, main(Intent.CATEGORY_APP_FITNESS)) +
                role(
                    ApplicationInfo.CATEGORY_IMAGE,
                    main(Intent.CATEGORY_APP_GALLERY),
                    Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE),
                ))
            .reversed()
            .toMap() // the first role listed wins
    val names =
        mapOf(
            CAT_FINANCE to R.string.cat_finance,
            CAT_SHOPPING to R.string.cat_shopping,
            CAT_HEALTH to R.string.cat_health,
            CAT_TOOLS to R.string.cat_tools,
        )
    // Hidden and Private Space apps stay out of suggested folders, as they do out of All apps.
    val hidden = home.repo.spaces.hidden
    @Suppress("DEPRECATION")
    val byName =
        home.repo.apps.values
            .filter { home.repo.spaces.shows(it, Surface.SUGGEST, hidden) }
            .mapNotNull { a ->
                val ai = a.info.applicationInfo
                val cat =
                    smartCategory(
                        ai.category,
                        ai.flags and ApplicationInfo.FLAG_IS_GAME != 0,
                        roles[a.pkg],
                        a.pkg,
                        a.title,
                        ai.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                    ) ?: return@mapNotNull null
                val name =
                    names[cat]?.let(::getString)
                        ?: ApplicationInfo.getCategoryTitle(this, cat)?.toString()
                        ?: return@mapNotNull null
                name to a
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, l) -> l.sortedBy { it.title.lowercase() }.map { it.key } }
    return byName.toSortedMap()
}
