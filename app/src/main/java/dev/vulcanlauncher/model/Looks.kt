package dev.vulcanlauncher.model

import android.content.Context
import dev.vulcanlauncher.R
import dev.vulcanlauncher.home.EFFECTS
import dev.vulcanlauncher.home.EFFECT_NAMES
import dev.vulcanlauncher.home.FOLDER_BGS
import dev.vulcanlauncher.home.FOLDER_BG_NAMES
import dev.vulcanlauncher.home.PREVIEWS
import dev.vulcanlauncher.home.PREVIEW_NAMES
import dev.vulcanlauncher.icons.SHAPES
import dev.vulcanlauncher.icons.SHAPE_NAMES
import dev.vulcanlauncher.icons.customCorners
import dev.vulcanlauncher.ui.COLOR_ROLES
import dev.vulcanlauncher.ui.SURFACE_ROLES
import dev.vulcanlauncher.ui.colorKey
import dev.vulcanlauncher.ui.nightColorCopy

/**
 * One setting: stored value strings in [values], shown to the user as the string resources [names], or as the
 * untranslated [shown] (numbers, sizes) when there are none. [title] is a string resource too. Gesture settings have
 * [action] set and are picked with the action picker instead.
 */
class Choice(
    val group: String,
    val key: String,
    val title: Int,
    val default: String,
    val values: List<String>,
    val names: List<Int> = emptyList(),
    val shown: List<String> = values,
    val action: Boolean = false,
    val info: Int = 0, // a toggle's summary line
    val reload: Reload = Reload.REBUILD,
) {
    internal val defaultInt: Int by lazy(LazyThreadSafetyMode.PUBLICATION) { default.toInt() }
    internal val intBounds: IntRange? by
        lazy(LazyThreadSafetyMode.PUBLICATION) {
            var min = Int.MAX_VALUE
            var max = Int.MIN_VALUE
            var found = false
            for (v in values) {
                val n = v.toIntOrNull() ?: continue
                if (n < min) min = n
                if (n > max) max = n
                found = true
            }
            if (found) min..max else null
        }
}

/**
 * What a changed setting needs from home. [LIVE]: home reads it each time it's used (a gesture's action), so nothing.
 * [REBUILD]: home read it while building its views, so it's built again when it next shows. The safe default.
 */
enum class Reload {
    LIVE,
    REBUILD,
}

/** Read at build time: the swipe-up drawer pull and the swipe-right Now page pull are wired only when chosen. */
private val GESTURES_BUILT = setOf("g_swipeUp", "g_swipeRight")

/**
 * Stored value [v] of this setting as a number: its default when unset or not a number, and held within the setting's
 * numbers, so a hand-edited or restored "pages": "100000" can't build 100000 pages.
 */
fun Choice.intOf(v: String?): Int {
    val n = v?.toIntOrNull() ?: defaultInt
    val bounds = intBounds
    return if (bounds == null) n else n.coerceIn(bounds.first, bounds.last)
}

/** Whether this colour setting takes a see-through #AARRGGBB in the colour editor (#168). */
val Choice.takesAlpha
    get() = key == "searchColor" || key == "folderIconColor"

/** What value [i] is called on screen; [text] reads a string resource. */
fun Choice.name(i: Int, text: (Int) -> String): String =
    names.getOrNull(i)?.takeIf { it != 0 }?.let(text) ?: shown.getOrElse(i) { "" }

/** What stored value [v] is called on screen; custom icon shapes map to [R.string.shape_custom]. */
fun Choice.valueLabel(v: String, text: (Int) -> String): String {
    if (key == "shape" && customCorners(v) != null) return text(R.string.shape_custom)
    val i = values.indexOf(v)
    return if (i >= 0) name(i, text) else v
}

/** The night schedule's start or end: a time of day, "22:30", or a whole hour, "22", as stored before 0.36.2. */
val Choice.isSchedule
    get() = key == "nightStart" || key == "nightEnd"

/** Minutes after midnight for schedule value [v] ("22:30", or the older whole hour "22"), or null when it's neither. */
fun scheduleMinutes(v: String?): Int? =
    v?.let(SCHEDULE::matchEntire)?.destructured?.let { (h, m) -> h.toInt() * 60 + (m.toIntOrNull() ?: 0) }

// The backup schema's pattern for nightStart/nightEnd: no sign, no leading zero on the hour.
private val SCHEDULE = Regex("([0-9]|1[0-9]|2[0-3])(?::([0-5][0-9]))?")

/** The schedule value stored for [minutes] after midnight: "22:30". */
fun scheduleTime(minutes: Int) = "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}"

// Schedule times in the phone's own 12- or 24-hour clock: "8:00" meant as 8 pm swapped the schedule (#52).
fun Context.scheduleName(v: String): String? =
    scheduleMinutes(v)?.let { m ->
        android.text.format.DateFormat.getTimeFormat(this)
            .format(
                java.util.Calendar.getInstance()
                    .apply {
                        set(java.util.Calendar.HOUR_OF_DAY, m / 60)
                        set(java.util.Calendar.MINUTE, m % 60)
                    }
                    .time,
            )
    }

fun Context.choiceName(c: Choice, i: Int) =
    (if (c.isSchedule) c.values.getOrNull(i)?.let(::scheduleName) else null) ?: c.name(i, ::getString)

/** What stored value [v] of [c] is called on screen (including custom icon shapes and locale-formatted hours). */
fun Context.choiceValueName(c: Choice, v: String): String {
    if (c.key == "shape" && customCorners(v) != null) return getString(R.string.shape_custom)
    val i = c.values.indexOf(v)
    return if (i >= 0) choiceName(c, i) else v
}

private fun range(from: Int, to: Int, step: Int = 1) = (from..to step step).map { it.toString() }

/** Page padding steps (dp), the same for left and right, for the top and for the bottom (#96). */
val PADDING_STEPS = (0..48 step 8).toList()
// "16x8x24": left and right x top x bottom. "16x8", from before top and bottom were split, stays valid for old installs
// and backups.
private val PADDING_VALUES =
    PADDING_STEPS.flatMap { w -> PADDING_STEPS.map { h -> "${w}x$h" } } +
        PADDING_STEPS.flatMap { w -> PADDING_STEPS.flatMap { t -> PADDING_STEPS.map { b -> "${w}x${t}x$b" } } }

/**
 * A page padding value in dp as (left and right, top, bottom); "16x8" has one number for top and bottom; anything else
 * is none.
 */
fun paddingOf(v: String): Triple<Int, Int, Int> {
    val n = v.split('x').map { it.toIntOrNull()?.coerceIn(0, PADDING_STEPS.last()) ?: return Triple(0, 0, 0) }
    return when (n.size) {
        2 -> Triple(n[0], n[1], n[1])
        3 -> Triple(n[0], n[1], n[2])
        else -> Triple(0, 0, 0)
    }
}

/** Dock padding steps (dp): horizontal (left & right) and vertical (top & bottom). */
val DOCK_PAD_X_STEPS = (0..32 step 8).toList()
val DOCK_PAD_Y_STEPS = (0..16 step 4).toList()
private val DOCK_PADDING_VALUES = DOCK_PAD_X_STEPS.flatMap { w -> DOCK_PAD_Y_STEPS.map { h -> "${w}x$h" } }

/** A dock padding value in dp as (left and right, top and bottom); anything else is none. */
fun dockPaddingOf(v: String): Pair<Int, Int> {
    val n = v.split('x').map { it.toIntOrNull() ?: return 0 to 0 }
    if (n.size != 2) return 0 to 0
    return n[0].coerceIn(0, DOCK_PAD_X_STEPS.last()) to n[1].coerceIn(0, DOCK_PAD_Y_STEPS.last())
}

/**
 * The long-press menu's optional actions (popupItems), each shown or not for icons on home and in the drawer, stored as
 * "uninstall.home,store.drawer".
 */
val POPUP_ITEMS = listOf("uninstall", "store", "hide", "widgets", "saveApk")
val POPUP_PLACES = listOf("home", "drawer")
private val POPUP_TOKENS = POPUP_ITEMS.flatMap { i -> POPUP_PLACES.map { "$i.$it" } }
const val POPUP_ITEMS_DEFAULT =
    "uninstall.home,uninstall.drawer,store.home,store.drawer,hide.drawer,widgets.home,widgets.drawer"

/** The actions a stored popupItems value shows; unknown tokens are skipped. */
fun popupItemsOf(v: String): Set<String> = v.split(',').filter { it in POPUP_TOKENS }.toSet()

/** [shown] as a popupItems value, in a fixed order. */
fun popupItemsValue(shown: Set<String>): String = POPUP_TOKENS.filter { it in shown }.joinToString(",")

/** Whether [v] is a popupItems value: tokens only (none at all is fine). */
fun popupItemsValid(v: String): Boolean = v.isEmpty() || v.split(',').all { it in POPUP_TOKENS }

/** The drawer's landscape grid: "auto" scales the portrait one; "6x3" is 6 columns by 3 rows. */
val DRAWER_LAND_COLS = 3..12
val DRAWER_LAND_ROWS = 2..12
private val DRAWER_LAND_VALUES =
    listOf("auto") + DRAWER_LAND_COLS.flatMap { c -> DRAWER_LAND_ROWS.map { r -> "${c}x$r" } }

/** A landscape grid value as (columns, rows), or null for "auto" and anything else. */
fun landGridOf(v: String): Pair<Int, Int>? {
    val n = v.split('x').map { it.toIntOrNull() ?: return null }
    return if (n.size == 2 && n[0] in DRAWER_LAND_COLS && n[1] in DRAWER_LAND_ROWS) n[0] to n[1] else null
}

/** The home search bar's logo, and the buttons a bar can hold at its end. */
val SEARCH_LOGOS = listOf("search", "vulcan", "none")
val SEARCH_BUTTONS = listOf("voice", "assistant", "drawer")

/** "logo:button,button": a logo, then up to two different buttons in the order they show. */
private val SEARCH_ICON_VALUES = SEARCH_LOGOS.flatMap { logo ->
    (listOf(emptyList<String>()) +
            SEARCH_BUTTONS.map { listOf(it) } +
            SEARCH_BUTTONS.flatMap { b -> SEARCH_BUTTONS.filter { it != b }.map { listOf(b, it) } })
        .map { "$logo:${it.joinToString(",")}" }
}

/** A search bar icons value as (logo, buttons); anything else is the default, a magnifier and the voice button. */
fun searchIconsOf(v: String): Pair<String, List<String>> =
    if (v in SEARCH_ICON_VALUES) v.substringBefore(':') to v.substringAfter(':').split(',').filter { it.isNotEmpty() }
    else "search" to listOf("voice")

/** [logo] and [buttons] as a search bar icons value; buttons past the second are dropped. */
fun searchIconsValue(logo: String, buttons: List<String>) = "$logo:${buttons.distinct().take(2).joinToString(",")}"

private fun onOff(
    group: String,
    key: String,
    title: Int,
    default: Boolean,
    info: Int = 0,
    reload: Reload = Reload.REBUILD,
) =
    Choice(
        group,
        key,
        title,
        if (default) "on" else "off",
        listOf("on", "off"),
        listOf(R.string.on, R.string.off),
        info = info,
        reload = reload,
    )

/** An icon size in dp; with [home], "Same as home screen" first, as the folder, dock and drawer sizes offer. */
private fun sizes(group: String, key: String, title: Int, default: String = "48", home: Boolean = false) =
    range(32, 96, 4).let { r ->
        val h = if (home) listOf("home") else emptyList()
        Choice(
            group,
            key,
            title,
            default,
            h + r,
            h.map { R.string.labelSize_home } + r.map { 0 },
            shown = h.map { "" } + r.map { "$it dp" },
        )
    }

/** As Nova, each icon layout has its own label size; "home" follows the home screen's. */
/** [off]: an "Off" value last, hiding the labels (folders, #94). */
private fun labelSize(group: String, key: String, off: Boolean = false) =
    range(8, 24).let {
        // Off right after "Same as home screen", not past the 17 sizes.
        val extra = if (off) listOf("off") else emptyList()
        Choice(
            group,
            key,
            R.string.set_labelSize,
            "home",
            listOf("home") + extra + it,
            listOf(R.string.labelSize_home) + extra.map { R.string.off } + it.map { 0 },
            shown = listOf("") + extra.map { "" } + it.map { s -> "$s sp" },
        )
    }

private fun percent(group: String, key: String, title: Int, default: String) =
    Choice(group, key, title, default, range(0, 100, 10), shown = range(0, 100, 10).map { "$it%" })

val COLOR_VALUES =
    listOf(
        "#FFFFFF",
        "#000000",
        "#9E9E9E",
        "#212121",
        "#E53935",
        "#FB8C00",
        "#FDD835",
        "#43A047",
        "#00897B",
        "#1E88E5",
        "#3949AB",
        "#8E24AA",
        "#D81B60",
    )
val COLOR_NAMES =
    listOf(
        R.string.color_white,
        R.string.color_black,
        R.string.color_grey,
        R.string.color_charcoal,
        R.string.color_red,
        R.string.color_orange,
        R.string.color_yellow,
        R.string.color_green,
        R.string.color_teal,
        R.string.color_blue,
        R.string.color_indigo,
        R.string.color_purple,
        R.string.color_pink,
    )

/** With [themed], "system" (the wallpaper-based Material colour) is offered first. */
private fun color(group: String, key: String, title: Int, default: String, themed: Boolean = false) =
    if (themed)
        Choice(group, key, title, default, listOf("system") + COLOR_VALUES, listOf(R.string.color_system) + COLOR_NAMES)
    else Choice(group, key, title, default, COLOR_VALUES, COLOR_NAMES)

const val HOME = "Home screen"
const val DOCK_GROUP = "Dock"
const val DRAWER = "App drawer"
const val FOLDERS = "Folders"
const val LOOK = "Look & feel"
const val BADGES = "Notification badges"
const val GESTURES = "Gestures & inputs"
const val NOW = "Now page"
const val SEARCH_GROUP = "Search"
/**
 * App drawer's own pages: each shows its groups and keeps the settings that shape them (SettingsUi.tabsPage,
 * foldersPage).
 */
const val TABS_GROUP = "Drawer tabs"
const val DRAWER_FOLDERS = "Drawer folders"
/** Settings groups are identified by their English names (kept in saved state and backups); these are their titles. */
val GROUP_TITLES =
    mapOf(
        HOME to R.string.group_home,
        DOCK_GROUP to R.string.group_dock,
        DRAWER to R.string.group_drawer,
        FOLDERS to R.string.group_folders,
        LOOK to R.string.group_look,
        BADGES to R.string.group_badges,
        GESTURES to R.string.group_gestures,
        NOW to R.string.group_now,
        SEARCH_GROUP to R.string.group_search,
        TABS_GROUP to R.string.group_tabs,
        DRAWER_FOLDERS to R.string.group_drawer_folders,
    )

/**
 * Pages and Default page: rows in Settings, but stored with the layout (Store, layout version 3) so they change in the
 * same write as the items. Not in [LOOKS]; [SECTIONS] lists them as "@pages" and "@defaultPage".
 */
val PAGES_CHOICE = Choice(HOME, "pages", R.string.set_pages, "1", range(1, MAX_PAGES))
val DEFAULT_PAGE_CHOICE =
    Choice(HOME, "defaultPage", R.string.set_defaultPage, "0", range(0, MAX_PAGES - 1), shown = range(1, MAX_PAGES))
val PAGE_CHOICES = listOf(PAGES_CHOICE, DEFAULT_PAGE_CHOICE)

val LOOKS =
    listOf(
        Choice(HOME, "cols", R.string.set_cols, "5", range(2, 12)),
        Choice(HOME, "rows", R.string.set_rows, "6", range(3, 12)),
        onOff(HOME, "subgrid", R.string.set_subgrid, false, R.string.set_subgrid_info),
        sizes(HOME, "iconSize", R.string.set_iconSize, "64"),
        // #266, #227: keep the exact configured icon size on dense grids instead of letting fitIcon() shrink it.
        onOff(HOME, "exactIconSize", R.string.set_exactIconSize, false, R.string.set_exactIconSize_info),
        // As Nova's Padding: one row holding both, left and right x top and bottom (#96). SettingsUi.paddingRow edits
        // it.
        Choice(
            HOME,
            "pageMargin",
            R.string.set_pageMargin,
            "0x0",
            PADDING_VALUES,
            shown =
                PADDING_VALUES.map { v ->
                    paddingOf(v).let { (x, t, b) -> if (t == b) "$x × $t dp" else "$x × $t / $b dp" }
                },
        ),
        onOff(HOME, "labels", R.string.set_labels, true),
        Choice(HOME, "labelSize", R.string.set_labelSize, "12", range(8, 24), shown = range(8, 24).map { "$it sp" }),
        color(HOME, "labelColor", R.string.set_labelColor, "#FFFFFF"),
        Choice(
            HOME,
            "labelFont",
            R.string.set_labelFont,
            "system",
            listOf(
                "system",
                "sans-serif",
                "sans-serif-medium",
                "sans-serif-light",
                "sans-serif-condensed",
                "serif",
                "monospace",
            ),
            listOf(
                R.string.labelFont_system,
                R.string.labelFont_sans_serif,
                R.string.labelFont_sans_serif_medium,
                R.string.labelFont_sans_serif_light,
                R.string.labelFont_sans_serif_condensed,
                R.string.labelFont_serif,
                R.string.labelFont_monospace,
            ),
        ),
        Choice(
            HOME,
            "labelLines",
            R.string.set_labelLines,
            "1",
            listOf("1", "2"),
            listOf(R.string.labelLines_1, R.string.labelLines_2),
        ),
        onOff(HOME, "labelShadow", R.string.set_labelShadow, true),
        Choice(HOME, "scrollEffect", R.string.set_scrollEffect, "simple", EFFECTS, EFFECT_NAMES),
        Choice(
            HOME,
            "indicator",
            R.string.set_indicator,
            "plain",
            listOf("plain", "signal", "none", "dots", "line"),
            listOf(
                R.string.indicator_plain,
                R.string.indicator_signal,
                R.string.indicator_none,
                R.string.indicator_dots,
                R.string.indicator_line,
            ),
        ),
        // Nova: Home screen › Page indicator › Indicator color (desktop_scroll_indicator_color). "system" follows
        // labels.
        Choice(
            HOME,
            "indicatorColor",
            R.string.set_indicatorColor,
            "system",
            listOf("system") + COLOR_VALUES,
            listOf(R.string.indicatorColor_labels) + COLOR_NAMES,
        ),
        // Where the indicator sits across the strip under the pages (#323); its own sheet holds all of these.
        Choice(
            HOME,
            "indicatorAlign",
            R.string.set_indicatorAlign,
            "center",
            listOf("center", "left", "right"),
            listOf(R.string.indicatorAlign_center, R.string.indicatorAlign_left, R.string.indicatorAlign_right),
        ),
        // Off, the indicator stays put; on, it shows while the pages move and fades out once they settle (#323).
        onOff(HOME, "indicatorAutoHide", R.string.set_indicatorAutoHide, false, R.string.set_indicatorAutoHide_info),
        onOff(HOME, "infiniteScroll", R.string.set_infiniteScroll, false),
        Choice(
            HOME,
            "wallpaperScroll",
            R.string.set_wallpaperScroll,
            "on",
            listOf("on", "off", "reverse"),
            listOf(R.string.wallpaperScroll_on, R.string.wallpaperScroll_off, R.string.wallpaperScroll_reverse),
        ),
        Choice(
            HOME,
            "searchBar",
            R.string.set_searchBar,
            "dockBelow",
            listOf("off", "top", "bottom", "dockAbove", "dockBelow"),
            listOf(
                R.string.searchBar_off,
                R.string.searchBar_top,
                R.string.searchBar_bottom,
                R.string.searchBar_dockabove,
                R.string.searchBar_dockbelow,
            ),
        ),
        Choice(
            HOME,
            "searchStyle",
            R.string.set_searchStyle,
            "pill",
            listOf("rect", "rounded", "pill"),
            listOf(R.string.searchStyle_rect, R.string.searchStyle_rounded, R.string.searchStyle_pill),
        ),
        // As Nova's search bar logo and its action slots (T1-10).
        Choice(HOME, "searchIcons", R.string.set_searchIcons, "search:voice", SEARCH_ICON_VALUES),
        color(HOME, "searchColor", R.string.set_searchColor, "system", themed = true),
        // The clock item (long-press home → Clock). "style": a big clock with the Appliance look, the date alone
        // otherwise.
        Choice(
            HOME,
            "glanceStyle",
            R.string.set_glanceStyle,
            "style",
            listOf("style", "clock", "date"),
            listOf(R.string.glanceStyle_theme, R.string.glanceStyle_clock, R.string.glanceStyle_date),
        ),
        onOff(HOME, "lockLayout", R.string.set_lockLayout, false),
        onOff(HOME, "widgetOverlap", R.string.set_widgetOverlap, false),
        // 0: the widget keeps its own corners.
        Choice(
            HOME,
            "widgetRadius",
            R.string.set_widgetRadius,
            "0",
            range(0, 32, 4),
            shown = range(0, 32, 4).map { "$it dp" },
        ),
        // Android's own padding around each widget, scaled as Lawnchair does: 0% for edge to edge (#121).
        Choice(
            HOME,
            "widgetPadding",
            R.string.set_widgetPadding,
            "100",
            range(0, 200, 25),
            shown = range(0, 200, 25).map { "$it%" },
        ),
        onOff(HOME, "autoAdd", R.string.set_autoAdd, false),
        // As Nova: on every page, or only the default one (where a clock widget usually sits).
        Choice(
            HOME,
            "hideClock",
            R.string.set_hideClock,
            "off",
            listOf("off", "page", "on"),
            listOf(R.string.off, R.string.action_defaultpage, R.string.hideClock_on),
            info = R.string.set_hideClock_info,
        ),
        // "solid": painted in the theme's background instead of showing the wallpaper, the navigation bar too.
        // "shadow": the wallpaper with a soft shade at the top and bottom edges, so the bars' icons read (Nova's Show
        // shadow).
        Choice(
            HOME,
            "statusBar",
            R.string.set_statusBar,
            "show",
            listOf("show", "shadow", "solid", "hide"),
            listOf(
                R.string.statusBar_show,
                R.string.statusBar_shadow,
                R.string.statusBar_solid,
                R.string.statusBar_hide,
            ),
        ),
        // "auto": dark or light, whichever reads on the wallpaper (or the solid bar). "off" is Light, "on" Dark.
        Choice(
            HOME,
            "darkStatusIcons",
            R.string.set_darkStatusIcons,
            "auto",
            listOf("auto", "off", "on"),
            listOf(R.string.darkStatusIcons_auto, R.string.darkStatusIcons_off, R.string.darkStatusIcons_on),
        ),
        // Portrait by default: landscape is opt-in (a phone grid held sideways is cramped).
        Choice(
            HOME,
            "orientation",
            R.string.set_orientation,
            "portrait",
            listOf("portrait", "auto", "landscape"),
            listOf(R.string.orientation_portrait, R.string.orientation_auto, R.string.orientation_landscape),
        ),
        onOff(DOCK_GROUP, "dock", R.string.set_dock, true),
        Choice(DOCK_GROUP, "dockCols", R.string.set_dockCols, "5", range(2, 9)),
        Choice(DOCK_GROUP, "dockPages", R.string.set_dockPages, "1", range(1, 5)),
        sizes(DOCK_GROUP, "dockIconSize", R.string.set_dockIconSize, "home", home = true),
        // Off, the home screen's label size ("on", the old switch's value) or the dock's own (Nova's dock label size).
        range(8, 24).let {
            Choice(
                DOCK_GROUP,
                "dockLabels",
                R.string.set_dockLabels,
                "off",
                listOf("off", "on") + it,
                listOf(R.string.off, R.string.labelSize_home) + it.map { 0 },
                shown = listOf("", "") + it.map { s -> "$s sp" },
            )
        },
        Choice(
            DOCK_GROUP,
            "dockPadding",
            R.string.set_dockPadding,
            "0x0",
            DOCK_PADDING_VALUES,
            shown = DOCK_PADDING_VALUES.map { v -> dockPaddingOf(v).let { (x, y) -> "$x × $y dp" } },
        ),
        Choice(
            DOCK_GROUP,
            "dockBg",
            R.string.set_dockBg,
            "none",
            listOf("housing", "glass", "none", "rect", "rounded", "card"),
            listOf(
                R.string.dockBg_housing,
                R.string.dockBg_glass,
                R.string.dockBg_none,
                R.string.dockBg_rect,
                R.string.dockBg_rounded,
                R.string.dockBg_card,
            ),
        ),
        color(DOCK_GROUP, "dockColor", R.string.set_dockColor, "system", themed = true),
        percent(DOCK_GROUP, "dockAlpha", R.string.set_dockAlpha, "50"),
        onOff(DOCK_GROUP, "dockBehindNav", R.string.set_dockBehindNav, true),
        onOff(DOCK_GROUP, "swipeIndicator", R.string.set_swipeIndicator, false),
        onOff(DOCK_GROUP, "dockShadow", R.string.set_dockShadow, false),
        onOff(DOCK_GROUP, "dockOverlay", R.string.set_dockOverlay, false, R.string.set_dockOverlay_info),
        onOff(DOCK_GROUP, "dockInfinite", R.string.set_dockInfinite, false, R.string.set_dockInfinite_info),
        // Nova's Remember position (off: "first") and Automatically close ("close").
        Choice(
            DOCK_GROUP,
            "dockAfterLaunch",
            R.string.set_dockAfterLaunch,
            "stay",
            listOf("stay", "first", "close"),
            listOf(R.string.dockAfterLaunch_stay, R.string.dockAfterLaunch_first, R.string.dockAfterLaunch_close),
        ),
        Choice(
            DRAWER,
            "drawerStyle",
            R.string.set_drawerStyle,
            "grid",
            listOf("housing", "glass", "grid", "list", "pages"),
            listOf(
                R.string.drawerStyle_housing,
                R.string.drawerStyle_glass,
                R.string.drawerStyle_grid,
                R.string.drawerStyle_list,
                R.string.drawerStyle_pages,
            ),
        ),
        // As Nova: None, Top or Bottom; "style" keeps the drawer style's own place (bottom for glass and housing).
        Choice(
            DRAWER,
            "drawerSearch",
            R.string.set_drawerSearch,
            "style",
            listOf("style", "off", "top", "bottom"),
            listOf(
                R.string.drawerSearch_style,
                R.string.searchBar_off,
                R.string.searchBar_top,
                R.string.searchBar_bottom,
            ),
        ),
        Choice(DRAWER, "drawerCols", R.string.set_drawerCols, "4", range(3, 12)),
        // As Nova: rows size the cells in every grid style, not just pages.
        Choice(DRAWER, "drawerRows", R.string.set_drawerRows, "6", range(3, 12)),
        // As Nova's landscape drawer grid (T2-TL-01).
        Choice(DRAWER, "drawerGridLand", R.string.set_drawerGridLand, "auto", DRAWER_LAND_VALUES),
        sizes(DRAWER, "drawerIconSize", R.string.set_drawerIconSize, "60", home = true),
        onOff(DRAWER, "drawerLabels", R.string.set_drawerLabels, true),
        labelSize(DRAWER, "drawerLabelSize"),
        color(DRAWER, "drawerLabelColor", R.string.set_labelColor, "system", themed = true),
        Choice(
            DRAWER,
            "drawerTheme",
            R.string.set_drawerTheme,
            "auto",
            listOf("auto", "dark", "light"),
            listOf(R.string.drawerTheme_auto, R.string.drawerTheme_dark, R.string.drawerTheme_light),
        ),
        percent(DRAWER, "drawerAlpha", R.string.set_drawerAlpha, "100"),
        // As Nova's drawer animation (T1-16): how the drawer comes in when it opens.
        Choice(
            DRAWER,
            "drawerAnim",
            R.string.set_drawerAnim,
            "slide",
            listOf("slide", "zoom", "fade"),
            listOf(R.string.drawerAnim_slide, R.string.drawerAnim_zoom, R.string.drawerAnim_fade),
        ),
        Choice(DRAWER, "drawerSort", R.string.set_drawerSort, "az", SORTS, SORT_NAMES),
        Choice(
            DRAWER,
            "fillFromBottom",
            R.string.set_fillFromBottom,
            "off",
            listOf("off", "controls", "on"),
            listOf(R.string.fillFromBottom_off, R.string.fillFromBottom_controls, R.string.fillFromBottom_on),
            info = R.string.set_fillFromBottom_info,
        ),
        // "shortcuts" adds the shortcuts used most under the apps, as Nova's suggested shortcuts (T1-07).
        Choice(
            DRAWER,
            "frequent",
            R.string.set_frequent,
            "on",
            listOf("off", "on", "shortcuts"),
            listOf(R.string.off, R.string.frequent_apps, R.string.frequent_shortcuts),
        ),
        onOff(DRAWER, "showKeyboard", R.string.set_showKeyboard, false),
        onOff(DRAWER, "pullToSearch", R.string.set_pullToSearch, false, R.string.set_pullToSearch_info),
        onOff(DRAWER, "rememberPosition", R.string.set_rememberPosition, false, R.string.set_rememberPosition_info),
        onOff(DRAWER, "closeAfterLaunch", R.string.set_closeAfterLaunch, true, R.string.set_closeAfterLaunch_info),
        onOff(DRAWER, "fastScroll", R.string.set_fastScroll, true),
        // Its own, as Nova's: the drawer's tabs (and a lone tab's pages) wrap round, apart from home's pages
        // (T2-DR-01).
        onOff(DRAWER, "drawerInfinite", R.string.set_drawerInfinite, false, R.string.set_drawerInfinite_info),
        Choice(
            TABS_GROUP,
            "tabBar",
            R.string.set_tabBar,
            "wrap",
            // "underline": Nova's Classic tabs; "off": no bar, tabs change by swiping (Nova's tab bar None).
            listOf("scroll", "wrap", "equal", "underline", "off"),
            listOf(
                R.string.tab_bar_scroll,
                R.string.tab_bar_wrap,
                R.string.tab_bar_equal,
                R.string.tab_bar_underline,
                R.string.tab_bar_off,
            ),
        ),
        onOff(TABS_GROUP, "keepInAll", R.string.set_keepInAll, true),
        onOff(TABS_GROUP, "isolateTabs", R.string.set_isolateTabs, false, R.string.set_isolateTabs_info),
        onOff(DRAWER_FOLDERS, "foldersFirst", R.string.set_foldersFirst, true),
        onOff(SEARCH_GROUP, "webSearch", R.string.set_webSearch, true, R.string.set_webSearch_info),
        Choice(SEARCH_GROUP, "searchEngine", R.string.set_searchEngine, "browser", SEARCH_ENGINES, SEARCH_ENGINE_NAMES),
        onOff(SEARCH_GROUP, "contactSearch", R.string.set_contactSearch, false, R.string.set_contactSearch_info),
        onOff(SEARCH_GROUP, "searchShortcuts", R.string.set_searchShortcuts, true, R.string.set_searchShortcuts_info),
        onOff(SEARCH_GROUP, "searchSettings", R.string.set_searchSettings, true, R.string.set_searchSettings_info),
        onOff(SEARCH_GROUP, "quickAnswers", R.string.set_quickAnswers, true, R.string.set_quickAnswers_info),
        onOff(SEARCH_GROUP, "calendarSearch", R.string.set_calendarSearch, false, R.string.set_calendarSearch_info),
        onOff(SEARCH_GROUP, "hiddenSearch", R.string.set_hiddenSearch, false, R.string.set_hiddenSearch_info),
        Choice(FOLDERS, "folderPreview", R.string.set_folderPreview, "grid", PREVIEWS, PREVIEW_NAMES),
        Choice(FOLDERS, "folderBg", R.string.set_folderBg, "icon", FOLDER_BGS, FOLDER_BG_NAMES),
        Choice(
            FOLDERS,
            "folderIconColor",
            R.string.set_folderIconColor,
            "window",
            listOf("window") + COLOR_VALUES,
            listOf(R.string.folderIconColor_window) + COLOR_NAMES,
        ),
        color(FOLDERS, "folderColor", R.string.set_folderColor, "system", themed = true),
        // The open folder's window, as the drawer's Background opacity.
        percent(FOLDERS, "folderAlpha", R.string.set_drawerAlpha, "100"),
        onOff(FOLDERS, "folderClip", R.string.set_folderClip, false),
        onOff(FOLDERS, "folderFirstBig", R.string.set_folderFirstBig, false),
        Choice(
            FOLDERS,
            "folderRadius",
            R.string.set_folderRadius,
            "28",
            range(0, 48, 4),
            shown = range(0, 48, 4).map { "$it dp" },
        ),
        Choice(
            FOLDERS,
            "folderWindow",
            R.string.set_folderWindow,
            "popup",
            listOf("popup", "bottom", "fullscreen"),
            listOf(R.string.folderWindow_popup, R.string.folderWindow_bottom, R.string.folderWindow_fullscreen),
        ),
        Choice(
            FOLDERS,
            "folderScroll",
            R.string.set_folderScroll,
            "vertical",
            listOf("vertical", "horizontal"),
            listOf(R.string.folderScroll_vertical, R.string.folderScroll_horizontal),
        ),
        sizes(FOLDERS, "folderIconSize", R.string.set_folderIconSize, "home", home = true),
        onOff(FOLDERS, "folderSwipe", R.string.set_folderSwipe, false, R.string.set_folderSwipe_info),
        Choice(
            FOLDERS,
            "folderNames",
            R.string.set_folderNames,
            "bottom",
            listOf("off", "top", "bottom"),
            listOf(R.string.none, R.string.padding_top, R.string.padding_bottom),
        ),
        labelSize(FOLDERS, "folderLabelSize", off = true),
        Choice(
            FOLDERS,
            "folderLabelFont",
            R.string.set_labelFont,
            "home",
            listOf(
                "home",
                "system",
                "sans-serif",
                "sans-serif-medium",
                "sans-serif-light",
                "sans-serif-condensed",
                "serif",
                "monospace",
            ),
            listOf(
                R.string.labelSize_home,
                R.string.labelFont_system,
                R.string.labelFont_sans_serif,
                R.string.labelFont_sans_serif_medium,
                R.string.labelFont_sans_serif_light,
                R.string.labelFont_sans_serif_condensed,
                R.string.labelFont_serif,
                R.string.labelFont_monospace,
            ),
        ),
        color(FOLDERS, "folderLabelColor", R.string.set_labelColor, "system", themed = true),
        // Auto: sized to the contents (folderGrid); a number fixes the columns, or how many rows show before it
        // scrolls.
        Choice(
            FOLDERS,
            "folderCols",
            R.string.set_folderCols,
            "auto",
            listOf("auto") + range(2, 6),
            listOf(R.string.folderGrid_auto),
            shown = listOf("") + range(2, 6),
        ),
        Choice(
            FOLDERS,
            "folderRows",
            R.string.set_folderRows,
            "auto",
            listOf("auto") + range(1, 6),
            listOf(R.string.folderGrid_auto),
            shown = listOf("") + range(1, 6),
        ),
        Choice(LOOK, "shape", R.string.set_shape, "system", SHAPES, SHAPE_NAMES),
        Choice(
            LOOK,
            "reshape",
            R.string.set_reshape,
            "unthemed",
            listOf("off", "unthemed", "always"),
            listOf(R.string.reshape_off, R.string.reshape_unthemed, R.string.reshape_always),
        ),
        onOff(LOOK, "autogen", R.string.set_autogen, true),
        onOff(LOOK, "normalize", R.string.set_normalize, false),
        onOff(LOOK, "themedIcons", R.string.set_themedIcons, false, R.string.set_themedIcons_info),
        onOff(LOOK, "iconShadow", R.string.set_iconShadow, false),
        // Nova's Icon style › Android 7.1 icons: an app's older bitmap, where it ships one (icons/OlderIcons.kt).
        onOff(LOOK, "legacyIcons", R.string.set_legacyIcons, false, R.string.set_legacyIcons_info),
        // On, a work profile app's icon wears Android's briefcase badge; off, only that badge goes, its notifications
        // and Private Space's badge stay (#338).
        onOff(LOOK, "workBadge", R.string.set_workBadge, true, R.string.set_workBadge_info),
        // Vulcan's own ticks and its long-press buzz; Android's Touch feedback still wins when that is off.
        onOff(LOOK, "haptics", R.string.set_haptics, true, R.string.set_haptics_info, reload = Reload.LIVE),
        // Off; the held icon's picture sways in its shape (Nova's adaptive-icon animation, home/SwayShadow.kt); every
        // icon on the page rocks ("on", the old switch's value).
        Choice(
            LOOK,
            "wiggle",
            R.string.set_wiggle,
            "off",
            listOf("off", "held", "on"),
            listOf(R.string.off, R.string.wiggle_held, R.string.wiggle_all),
        ),
        Choice(
            LOOK,
            "launchAnim",
            R.string.set_launchAnim,
            "zoom",
            listOf("system", "zoom", "reveal", "circle", "fade", "slideUp", "slideLeft", "none"),
            listOf(
                R.string.launchAnim_system,
                R.string.launchAnim_zoom,
                R.string.launchAnim_reveal,
                R.string.launchAnim_circle,
                R.string.launchAnim_fade,
                R.string.launchAnim_slideup,
                R.string.launchAnim_slideleft,
                R.string.launchAnim_none,
            ),
        ),
        Choice(
            LOOK,
            "accent",
            R.string.set_accent,
            "appliance",
            listOf("appliance", "system", "wallpaper", "amoled") + COLOR_VALUES,
            // Android 12+ has system colours of its own, which may not follow the wallpaper; before, they are the
            // wallpaper's.
            listOf(
                R.string.accent_appliance,
                if (android.os.Build.VERSION.SDK_INT >= 31) R.string.theme_system else R.string.color_system,
                R.string.theme_wallpaper,
                R.string.accent_amoled,
            ) + COLOR_NAMES,
        ),
        // The note only where it applies: it read as a fault on Android 12 and later.
        onOff(
            LOOK,
            "blur",
            R.string.set_blur,
            false,
            if (android.os.Build.VERSION.SDK_INT < 31) R.string.set_blur_info else 0,
        ),
        onOff(LOOK, "popupShortcuts", R.string.set_popupShortcuts, true),
        onOff(LOOK, "popupNotifications", R.string.set_popupNotifications, true),
        // Nova's Card background off is "separate"; its 8 dp corners "square".
        Choice(
            LOOK,
            "popupStyle",
            R.string.set_popupStyle,
            "rounded",
            listOf("rounded", "separate", "square"),
            listOf(R.string.popupStyle_rounded, R.string.popupStyle_separate, R.string.popupStyle_square),
        ),
        // Any list of POPUP_ITEMS tokens (Choice.accepts): the one value here is the default.
        Choice(LOOK, "popupItems", R.string.set_popupItems, POPUP_ITEMS_DEFAULT, listOf(POPUP_ITEMS_DEFAULT)),
        onOff(LOOK, "dragZoom", R.string.set_dragZoom, false, R.string.set_dragZoom_info),
        onOff(LOOK, "undoBar", R.string.set_undoBar, true),
        Choice(LOOK, "nightMode", R.string.set_nightMode, "system", NIGHT_MODES, NIGHT_MODE_NAMES),
        Choice(LOOK, "nightStart", R.string.set_nightStart, "20", range(0, 23), shown = range(0, 23).map { "$it:00" }),
        Choice(LOOK, "nightEnd", R.string.set_nightEnd, "7", range(0, 23), shown = range(0, 23).map { "$it:00" }),
        Choice(
            BADGES,
            "badges",
            R.string.set_badges,
            "off",
            listOf("off", "dots", "numeric", "dynamic"),
            listOf(R.string.badges_off, R.string.badges_dots, R.string.badges_numeric, R.string.badges_dynamic),
        ),
        Choice(
            BADGES,
            "badgePos",
            R.string.set_badgePos,
            "topRight",
            listOf("topLeft", "topRight", "bottomLeft", "bottomRight"),
            listOf(
                R.string.badgePos_topleft,
                R.string.badgePos_topright,
                R.string.badgePos_bottomleft,
                R.string.badgePos_bottomright,
            ),
        ),
        Choice(
            BADGES,
            "badgeShape",
            R.string.set_badgeShape,
            "circle",
            listOf("circle", "teardrop", "squircle", "rounded"),
            listOf(R.string.shape_circle, R.string.shape_teardrop, R.string.shape_squircle, R.string.shape_rounded),
        ),
        Choice(
            BADGES,
            "badgeSize",
            R.string.set_badgeSize,
            "medium",
            listOf("small", "medium", "large"),
            listOf(R.string.badgeSize_small, R.string.badgeSize_medium, R.string.badgeSize_large),
        ),
        // "match": each badge in its own app icon's main colour.
        Choice(
            BADGES,
            "badgeColor",
            R.string.set_badgeColor,
            "#E53935",
            listOf("match") + COLOR_VALUES,
            listOf(R.string.badgeColor_icon) + COLOR_NAMES,
        ),
        onOff(NOW, "nowPage", R.string.set_nowPage, true, R.string.set_nowPage_info),
        onOff(NOW, "nowClock", R.string.set_nowClock, false),
        onOff(NOW, "nowMedia", R.string.set_nowMedia, true, R.string.set_nowMedia_info),
        onOff(NOW, "nowCalendar", R.string.set_nowCalendar, false, R.string.set_nowCalendar_info),
        onOff(NOW, "nowAgendaStrip", R.string.set_nowAgendaStrip, true),
        Choice(
            NOW,
            "nowAgendaMax",
            R.string.set_nowAgendaMax,
            "3",
            listOf("1", "3", "5"),
            shown = listOf("1", "3", "5"),
        ),
        onOff(NOW, "nowContacts", R.string.set_nowContacts, false, R.string.set_nowContacts_info),
        onOff(NOW, "nowApps", R.string.set_nowApps, false),
        onOff(NOW, "nowPrivacy", R.string.set_nowPrivacy, false, R.string.set_nowPrivacy_info),
    ) +
        GESTURE_KEYS.indices.map {
            Choice(
                GESTURES,
                GESTURE_KEYS[it],
                GESTURE_NAMES[it],
                GESTURE_DEFAULTS[it],
                ACTIONS,
                ACTION_NAMES,
                action = true,
                reload = if (GESTURE_KEYS[it] in GESTURES_BUILT) Reload.REBUILD else Reload.LIVE,
            )
        } +
        listOf(
            Choice(
                GESTURES,
                "homeButton",
                R.string.set_homeButton,
                "defaultpage",
                ACTIONS,
                ACTION_NAMES,
                action = true,
                reload = Reload.LIVE,
            ),
            onOff(GESTURES, "homeFirst", R.string.set_homeFirst, true, reload = Reload.LIVE),
            // A keyboard's Menu key held, as Nova's Long-press Menu (fresh default Search); a press opens the home
            // menu.
            Choice(
                GESTURES,
                "longMenu",
                R.string.set_longMenu,
                "search",
                ACTIONS,
                ACTION_NAMES,
                action = true,
                reload = Reload.LIVE,
            ),
        )

/** O(1) lookup of [LOOKS] by setting key, avoiding a linear scan on every setting read. */
internal val LOOKS_BY_KEY: Map<String, Choice> = LOOKS.associateBy { it.key }

/**
 * How each settings page is laid out, as Nova 8.9.4's: titled sections of keys, in order. "@…" keys are links to other
 * pages (Dock, Hidden apps, Drawer groups, Custom colors). A group not listed shows its settings as one untitled panel.
 */
val SECTIONS: Map<String, List<Pair<Int, List<String>>>> =
    mapOf(
        HOME to
            listOf(
                R.string.sec_layout_appearance to
                    listOf(
                        "cols+rows+subgrid+pageMargin",
                        "iconSize+exactIconSize+labels+labelSize+labelColor+labelFont+labelLines+labelShadow",
                        "searchBar+searchStyle+searchIcons+searchColor",
                        "@dock",
                    ),
                R.string.sec_pages_scrolling to
                    listOf(
                        "@pages",
                        "@defaultPage",
                        "indicator+indicatorColor+indicatorAlign+indicatorAutoHide",
                        "scrollEffect",
                        "wallpaperScroll",
                        "infiniteScroll",
                    ),
                R.string.sec_widgets_status to
                    listOf(
                        "widgetRadius+widgetPadding+widgetOverlap",
                        "glanceStyle",
                        "statusBar+darkStatusIcons+hideClock",
                    ),
                R.string.sec_behavior_orientation to listOf("autoAdd", "lockLayout", "orientation"),
            ),
        DOCK_GROUP to
            listOf(
                R.string.sec_layout_appearance to
                    listOf(
                        "dock",
                        "dockCols+dockPages+dockIconSize+dockLabels+dockPadding",
                        "dockBg+dockColor+dockAlpha+dockShadow",
                        "dockBehindNav",
                    ),
                R.string.sec_dock_behavior to
                    listOf("swipeIndicator", "dockOverlay", "dockInfinite", "dockAfterLaunch"),
            ),
        DRAWER to
            listOf(
                R.string.sec_drawer_appearance to
                    listOf(
                        "drawerStyle+drawerAlpha+drawerTheme",
                        "drawerCols+drawerRows+drawerGridLand",
                        "drawerIconSize+drawerLabels+drawerLabelSize+drawerLabelColor",
                        "drawerSearch+pullToSearch+showKeyboard",
                        "drawerAnim",
                    ),
                R.string.sec_drawer_browsing to
                    listOf("drawerSort", "frequent", "fillFromBottom", "fastScroll", "drawerInfinite"),
                R.string.sec_drawer_groups to listOf("@tabs", "@folders", "@hidden"),
                R.string.sec_advanced to listOf("closeAfterLaunch", "rememberPosition"),
            ),
        // Laid out by hand around the tabs and folders themselves; listed so search and the tests know where they live.
        TABS_GROUP to listOf(R.string.group_tabs to listOf("tabBar", "keepInAll", "isolateTabs")),
        DRAWER_FOLDERS to listOf(R.string.group_drawer_folders to listOf("foldersFirst")),
        FOLDERS to
            listOf(
                R.string.sec_folder_appearance to
                    listOf(
                        "folderPreview+folderBg+folderClip+folderFirstBig+folderIconColor",
                        "folderWindow+folderScroll+folderColor+folderAlpha+folderRadius",
                        "folderCols+folderRows",
                        "folderIconSize+folderNames+folderLabelSize+folderLabelFont+folderLabelColor",
                    ),
                R.string.sec_folder_interaction to listOf("folderSwipe"),
            ),
        SEARCH_GROUP to
            listOf(
                R.string.sec_on_device to
                    listOf(
                        "searchShortcuts",
                        "searchSettings",
                        "quickAnswers",
                        "contactSearch",
                        "calendarSearch",
                        "hiddenSearch",
                    ),
                R.string.sec_web_search to listOf("webSearch", "searchEngine", "@searchEnginesBar"),
                R.string.sec_search_power to listOf("@searchAliases", "@searchBookmarksNotes", "@searchCommands"),
            ),
        LOOK to
            listOf(
                R.string.sec_icons to
                    listOf(
                        "iconPack+themedIcons+autogen",
                        "shape+reshape+normalize+iconShadow+legacyIcons",
                        "workBadge",
                    ),
                R.string.sec_colors_night to listOf("accent", "@colors", "nightMode+nightStart+nightEnd"),
                R.string.sec_motion_blur to listOf("launchAnim", "wiggle", "blur", "haptics"),
                R.string.sec_popups to
                    listOf("popupShortcuts", "popupNotifications", "popupStyle", "popupItems", "dragZoom", "undoBar"),
            ),
        NOW to
            listOf(
                R.string.group_now to listOf("nowPage", "@colors"),
                R.string.sec_now_on_page to
                    listOf(
                        "nowClock",
                        "nowCalendar",
                        "nowAgendaStrip",
                        "nowAgendaMax",
                        "nowMedia",
                        "nowContacts",
                        "nowApps",
                        "@nowCards",
                    ),
                R.string.sec_now_privacy to listOf("nowPrivacy"),
            ),
        GESTURES to
            listOf(
                R.string.sec_buttons to listOf("homeButton", "homeFirst", "longMenu"),
                R.string.sec_swipes to
                    listOf(
                        "g_swipeUp",
                        "g_swipeDown",
                        "g_swipeLeft",
                        "g_swipeRight",
                        "g_swipeUp2",
                        "g_swipeDown2",
                    ),
                R.string.sec_taps to listOf("g_doubleTap", "g_doubleTapUp", "g_doubleTapDown"),
                R.string.sec_pinch_rotate to listOf("g_pinchIn", "g_pinchOut", "g_rotateCw", "g_rotateCcw"),
            ),
    )

/**
 * Maps any setting key inside a consolidated `+`-joined [SECTIONS] token to its parent row tag, so Settings search
 * still scrolls to and highlights the right consolidated row.
 */
val FOCUS_TARGET: Map<String, String> =
    SECTIONS.values
        .flatten()
        .flatMap { it.second }
        .filter { '+' in it }
        .flatMap { token -> token.split('+').map { member -> member to token } }
        .toMap()

/** Rows that fold away while their master setting is off: search lands on the master row instead. */
val FOCUS_FALLBACK: Map<String, String> =
    listOf("badgePos", "badgeShape", "badgeSize", "badgeColor").associateWith { "badges" } +
        listOf(
                "nowClock",
                "nowCalendar",
                "nowAgendaStrip",
                "nowAgendaMax",
                "nowMedia",
                "nowContacts",
                "nowApps",
                "nowPrivacy",
                "@nowCards",
            )
            .associateWith { "nowPage" }

/**
 * Defaults before 0.16, for settings whose default changed then. "glance" on becomes a clock item
 * ([MainActivity.build]).
 */
val PRE_NOVA_DEFAULTS =
    mapOf(
        "cols" to "4",
        "pages" to "3",
        "searchBar" to "off",
        "glance" to "on",
        "dockCols" to "4",
        "drawerStyle" to "housing",
    )

/** Settings in their own SharedPreferences. Changing one rebuilds home (MainActivity.rebuild). */
class Looks(context: Context) {
    private val app = context.applicationContext ?: context
    /** Where the page settings live since layout version 3 ([Store.adoptPages]). */
    private val layout = context.getSharedPreferences("layout", Context.MODE_PRIVATE)
    private val prefs =
        context.getSharedPreferences("looks", Context.MODE_PRIVATE).apply {
            // Before 0.16 the home button had its own values; "default" is now the "defaultpage" action.
            if (getString("homeButton", null) == "default")
                app.editSaved { looks.putString("homeButton", "defaultpage") }
            // folderNames grew from on/off to off/top/bottom; legacy "on" sits at the bottom as before.
            if (getString("folderNames", null) == "on") app.editSaved { looks.putString("folderNames", "bottom") }
        }

    /**
     * 0.16 took Nova's fresh-install defaults. An install from before ([upgrade]) keeps the defaults it was set up
     * with, so its layout doesn't change under it. Runs once.
     */
    fun adoptDefaults(upgrade: Boolean) {
        if (
            listOf("defaults", "defaults032", "defaults0362", "defaults0362Dock", "colors0362", "defaults038Now")
                .all(prefs::contains)
        )
            return
        app.editSaved { adoptDefaults(looks, upgrade) }
    }

    private fun adoptDefaults(e: android.content.SharedPreferences.Editor, upgrade: Boolean) {
        if (!prefs.contains("defaults")) {
            e.putString("defaults", "nova")
            if (upgrade)
                PRE_NOVA_DEFAULTS.forEach { (k, v) -> if (!prefs.contains(k) && !layout.contains(k)) e.putString(k, v) }
        }
        // 0.32: folder icons follow the icon shape; an install from before keeps the square it had.
        if (!prefs.contains("defaults032")) {
            e.putString("defaults032", "on")
            if (upgrade && !prefs.contains("folderBg")) e.putString("folderBg", "square")
        }
        // 0.36.2: the dock and the drawer wrap with their own settings; before, they followed Home's infinite scroll,
        // so they keep that (L4-03, T2-DR-01).
        if (!prefs.contains("defaults0362")) {
            e.putString("defaults0362", "on")
            val wrapped = upgrade && prefs.getString("infiniteScroll", null) == "on"
            if (wrapped && !prefs.contains("dockInfinite")) e.putString("dockInfinite", "on")
            if (wrapped && !prefs.contains("drawerInfinite")) e.putString("drawerInfinite", "on")
        }
        // 0.36.2 (C): dock icons now follow home's size by default; an install from before (including 0.36.2 builds
        // without C, which already wrote defaults0362) keeps the 64 dp it had.
        if (!prefs.contains("defaults0362Dock")) {
            e.putString("defaults0362Dock", "on")
            if (upgrade && !prefs.contains("dockIconSize")) e.putString("dockIconSize", "64")
        }
        // 0.36.2: custom colours come in a light and a dark set; the one set from before is both. Also runs after
        // restoring a backup from before, which lacks the marker.
        if (!prefs.contains("colors0362")) {
            e.putString("colors0362", "on")
            nightColorCopy(prefs.all).forEach { (k, v) -> e.putString(k, v) }
        }
        // 0.38: Now defaults to compact Date only and Frequent apps off on fresh installs; upgraded installs keep
        // the clock and frequent apps they already had.
        if (!prefs.contains("defaults038Now")) {
            e.putString("defaults038Now", "on")
            if (upgrade) {
                if (!prefs.contains("nowClock")) e.putString("nowClock", "on")
                if (!prefs.contains("nowApps")) e.putString("nowApps", "on")
            }
        }
    }

    operator fun get(c: Choice): String = prefs.getString(c.key, c.default)!!

    operator fun set(c: Choice, value: String) = app.editSaved { looks.putString(c.key, value) }

    operator fun set(key: String, value: String) = app.editSaved { looks.putString(key, value) }

    fun applyStyle(settings: Map<String, String>) = app.editSaved {
        settings.forEach { (k, v) -> looks.putString(k, v) }
    }

    /** Every stored value, to tell whether any changed. */
    fun all(): Map<String, *> = prefs.all

    /** A stored value that isn't a [Choice] (cached location), or null. */
    fun raw(key: String): String? = prefs.getString(key, null)

    fun remove(keys: List<String>) = app.editSaved { keys.forEach(looks::remove) }

    /** The user's colours ([COLOR_ROLES], [SURFACE_ROLES]) set for the light look, or the dark one ([dark]). */
    fun colors(dark: Boolean) =
        (COLOR_ROLES + SURFACE_ROLES)
            .mapNotNull { (k, _) ->
                raw(colorKey(k, dark))
                    ?.let { runCatching { android.graphics.Color.parseColor(it) }.getOrNull() }
                    ?.let { k to it }
            }
            .toMap()

    fun str(key: String) = prefs.getString(key, null) ?: LOOKS_BY_KEY.getValue(key).default

    fun int(key: String) = LOOKS_BY_KEY.getValue(key).intOf(prefs.getString(key, null))

    /** A night schedule time ([Choice.isSchedule]) in minutes after midnight; its default when unset or unreadable. */
    fun minutes(key: String) =
        scheduleMinutes(prefs.getString(key, null)) ?: scheduleMinutes(LOOKS_BY_KEY.getValue(key).default)!!

    fun on(key: String) = str(key) == "on"

    /** An icon size setting in dp; "home" follows the home screen's. */
    fun iconDp(key: String) = str(key).toIntOrNull()?.coerceIn(32, 96) ?: int("iconSize")

    /** A label size setting in sp; "home" (or a missing key) is the home screen's. */
    fun labelSize(key: String) = prefs.getString(key, null)?.toFloatOrNull() ?: int("labelSize").toFloat()

    fun color(key: String) = runCatching {
        android.graphics.Color.parseColor(str(key))
    }
        .getOrDefault(android.graphics.Color.WHITE)

    val cols
        get() = int("cols")

    val rows
        get() = int("rows")

    val dockOn
        get() = on("dock")

    val dockCols
        get() = int("dockCols")

    val dockPages
        get() = int("dockPages")

    val sub
        get() = if (on("subgrid")) 2 else 1

    val iconPack
        get() = prefs.getString("iconPack", "")!!
}
