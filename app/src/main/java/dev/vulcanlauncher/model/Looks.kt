package dev.vulcanlauncher.model

import android.content.Context
import dev.vulcanlauncher.S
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

/** What stored value [v] is called on screen; custom icon shapes map to [S.s.shape_custom]. */
fun Choice.valueLabel(v: String, text: (Int) -> String): String {
    if (key == "shape" && customCorners(v) != null) return text(S.s.shape_custom)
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
    if (c.key == "shape" && customCorners(v) != null) return getString(S.s.shape_custom)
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
        listOf(S.s.on, S.s.off),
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
            h.map { S.s.labelSize_home } + r.map { 0 },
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
            S.s.set_labelSize,
            "home",
            listOf("home") + extra + it,
            listOf(S.s.labelSize_home) + extra.map { S.s.off } + it.map { 0 },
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
        S.s.color_white,
        S.s.color_black,
        S.s.color_grey,
        S.s.color_charcoal,
        S.s.color_red,
        S.s.color_orange,
        S.s.color_yellow,
        S.s.color_green,
        S.s.color_teal,
        S.s.color_blue,
        S.s.color_indigo,
        S.s.color_purple,
        S.s.color_pink,
    )

/** With [themed], "system" (the wallpaper-based Material colour) is offered first. */
private fun color(group: String, key: String, title: Int, default: String, themed: Boolean = false) =
    if (themed)
        Choice(group, key, title, default, listOf("system") + COLOR_VALUES, listOf(S.s.color_system) + COLOR_NAMES)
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
        HOME to S.s.group_home,
        DOCK_GROUP to S.s.group_dock,
        DRAWER to S.s.group_drawer,
        FOLDERS to S.s.group_folders,
        LOOK to S.s.group_look,
        BADGES to S.s.group_badges,
        GESTURES to S.s.group_gestures,
        NOW to S.s.group_now,
        SEARCH_GROUP to S.s.group_search,
        TABS_GROUP to S.s.group_tabs,
        DRAWER_FOLDERS to S.s.group_drawer_folders,
    )

/**
 * Pages and Default page: rows in Settings, but stored with the layout (Store, layout version 3) so they change in the
 * same write as the items. Not in [LOOKS]; [SECTIONS] lists them as "@pages" and "@defaultPage".
 */
val PAGES_CHOICE = Choice(HOME, "pages", S.s.set_pages, "1", range(1, MAX_PAGES))
val DEFAULT_PAGE_CHOICE =
    Choice(HOME, "defaultPage", S.s.set_defaultPage, "0", range(0, MAX_PAGES - 1), shown = range(1, MAX_PAGES))
val PAGE_CHOICES = listOf(PAGES_CHOICE, DEFAULT_PAGE_CHOICE)

val LOOKS =
    listOf(
        Choice(HOME, "cols", S.s.set_drawerCols, "5", range(2, 12)),
        Choice(HOME, "rows", S.s.set_drawerRows, "6", range(3, 12)),
        onOff(HOME, "subgrid", S.s.set_subgrid, false, S.s.set_subgrid_info),
        sizes(HOME, "iconSize", S.s.set_iconSize, "64"),
        // #266, #227: keep the exact configured icon size on dense grids instead of letting fitIcon() shrink it.
        onOff(HOME, "exactIconSize", S.s.set_exactIconSize, false, S.s.set_exactIconSize_info),
        // As Nova's Padding: one row holding both, left and right x top and bottom (#96). SettingsUi.paddingRow edits
        // it.
        Choice(
            HOME,
            "pageMargin",
            S.s.set_pageMargin,
            "0x0",
            PADDING_VALUES,
            shown =
                PADDING_VALUES.map { v ->
                    paddingOf(v).let { (x, t, b) -> if (t == b) "$x × $t dp" else "$x × $t / $b dp" }
                },
        ),
        onOff(HOME, "labels", S.s.set_labels, true),
        Choice(HOME, "labelSize", S.s.set_labelSize, "12", range(8, 24), shown = range(8, 24).map { "$it sp" }),
        color(HOME, "labelColor", S.s.set_labelColor, "#FFFFFF"),
        Choice(
            HOME,
            "labelFont",
            S.s.set_labelFont,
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
                S.s.labelFont_system,
                S.s.labelFont_sans_serif,
                S.s.labelFont_sans_serif_medium,
                S.s.labelFont_sans_serif_light,
                S.s.labelFont_sans_serif_condensed,
                S.s.labelFont_serif,
                S.s.labelFont_monospace,
            ),
        ),
        Choice(
            HOME,
            "labelLines",
            S.s.set_labelLines,
            "1",
            listOf("1", "2"),
            listOf(S.s.labelLines_1, S.s.labelLines_2),
        ),
        onOff(HOME, "labelShadow", S.s.set_labelShadow, true),
        Choice(HOME, "scrollEffect", S.s.set_scrollEffect, "simple", EFFECTS, EFFECT_NAMES),
        Choice(
            HOME,
            "indicator",
            S.s.set_indicator,
            "plain",
            listOf("plain", "signal", "none", "dots", "line"),
            listOf(
                S.s.indicator_plain,
                S.s.indicator_signal,
                S.s.indicator_none,
                S.s.badges_dots,
                S.s.indicator_line,
            ),
        ),
        // Nova: Home screen › Page indicator › Indicator color (desktop_scroll_indicator_color). "system" follows
        // labels.
        Choice(
            HOME,
            "indicatorColor",
            S.s.set_indicatorColor,
            "system",
            listOf("system") + COLOR_VALUES,
            listOf(S.s.indicatorColor_labels) + COLOR_NAMES,
        ),
        // Where the indicator sits across the strip under the pages (#323); its own sheet holds all of these.
        Choice(
            HOME,
            "indicatorAlign",
            S.s.set_indicatorAlign,
            "center",
            listOf("center", "left", "right"),
            listOf(S.s.indicatorAlign_center, S.s.indicatorAlign_left, S.s.indicatorAlign_right),
        ),
        // Off, the indicator stays put; on, it shows while the pages move and fades out once they settle (#323).
        onOff(HOME, "indicatorAutoHide", S.s.set_indicatorAutoHide, false, S.s.set_indicatorAutoHide_info),
        onOff(HOME, "infiniteScroll", S.s.set_infiniteScroll, false),
        Choice(
            HOME,
            "wallpaperScroll",
            S.s.set_wallpaperScroll,
            "on",
            listOf("on", "off", "reverse"),
            listOf(S.s.wallpaperScroll_on, S.s.wallpaperScroll_off, S.s.wallpaperScroll_reverse),
        ),
        Choice(
            HOME,
            "searchBar",
            S.s.set_searchBar,
            "dockBelow",
            listOf("off", "top", "bottom", "dockAbove", "dockBelow"),
            listOf(
                S.s.searchBar_off,
                S.s.searchBar_top,
                S.s.searchBar_bottom,
                S.s.searchBar_dockabove,
                S.s.searchBar_dockbelow,
            ),
        ),
        Choice(
            HOME,
            "searchStyle",
            S.s.set_searchStyle,
            "pill",
            listOf("rect", "rounded", "pill"),
            listOf(S.s.searchStyle_rect, S.s.searchStyle_rounded, S.s.searchStyle_pill),
        ),
        // As Nova's search bar logo and its action slots (T1-10).
        Choice(HOME, "searchIcons", S.s.set_searchIcons, "search:voice", SEARCH_ICON_VALUES),
        color(HOME, "searchColor", S.s.set_searchColor, "system", themed = true),
        // The clock item (long-press home → Clock). "style": a big clock with the Appliance look, the date alone
        // otherwise.
        Choice(
            HOME,
            "glanceStyle",
            S.s.set_glanceStyle,
            "style",
            listOf("style", "clock", "date"),
            listOf(S.s.glanceStyle_theme, S.s.glanceStyle_clock, S.s.glanceStyle_date),
        ),
        onOff(HOME, "lockLayout", S.s.set_lockLayout, false),
        onOff(HOME, "widgetOverlap", S.s.set_widgetOverlap, false),
        // 0: the widget keeps its own corners.
        Choice(
            HOME,
            "widgetRadius",
            S.s.set_widgetRadius,
            "0",
            range(0, 32, 4),
            shown = range(0, 32, 4).map { "$it dp" },
        ),
        // Android's own padding around each widget, scaled as Lawnchair does: 0% for edge to edge (#121).
        Choice(
            HOME,
            "widgetPadding",
            S.s.set_widgetPadding,
            "100",
            range(0, 200, 25),
            shown = range(0, 200, 25).map { "$it%" },
        ),
        onOff(HOME, "autoAdd", S.s.set_autoAdd, false),
        // As Nova: on every page, or only the default one (where a clock widget usually sits).
        Choice(
            HOME,
            "hideClock",
            S.s.set_hideClock,
            "off",
            listOf("off", "page", "on"),
            listOf(S.s.off, S.s.action_defaultpage, S.s.hideClock_on),
            info = S.s.set_hideClock_info,
        ),
        // "solid": painted in the theme's background instead of showing the wallpaper, the navigation bar too.
        // "shadow": the wallpaper with a soft shade at the top and bottom edges, so the bars' icons read (Nova's Show
        // shadow).
        Choice(
            HOME,
            "statusBar",
            S.s.set_statusBar,
            "show",
            listOf("show", "shadow", "solid", "hide"),
            listOf(
                S.s.statusBar_show,
                S.s.statusBar_shadow,
                S.s.statusBar_solid,
                S.s.hide,
            ),
        ),
        // "auto": dark or light, whichever reads on the wallpaper (or the solid bar). "off" is Light, "on" Dark.
        Choice(
            HOME,
            "darkStatusIcons",
            S.s.set_darkStatusIcons,
            "auto",
            listOf("auto", "off", "on"),
            listOf(S.s.darkStatusIcons_auto, S.s.darkStatusIcons_off, S.s.darkStatusIcons_on),
        ),
        // Portrait by default: landscape is opt-in (a phone grid held sideways is cramped).
        Choice(
            HOME,
            "orientation",
            S.s.set_orientation,
            "portrait",
            listOf("portrait", "auto", "landscape"),
            listOf(S.s.orientation_portrait, S.s.orientation_auto, S.s.orientation_landscape),
        ),
        onOff(DOCK_GROUP, "dock", S.s.group_dock, true),
        Choice(DOCK_GROUP, "dockCols", S.s.set_dockCols, "5", range(2, 9)),
        Choice(DOCK_GROUP, "dockPages", S.s.set_dockPages, "1", range(1, 5)),
        sizes(DOCK_GROUP, "dockIconSize", S.s.set_iconSize, "home", home = true),
        // Off, the home screen's label size ("on", the old switch's value) or the dock's own (Nova's dock label size).
        range(8, 24).let {
            Choice(
                DOCK_GROUP,
                "dockLabels",
                S.s.set_labels,
                "off",
                listOf("off", "on") + it,
                listOf(S.s.off, S.s.labelSize_home) + it.map { 0 },
                shown = listOf("", "") + it.map { s -> "$s sp" },
            )
        },
        Choice(
            DOCK_GROUP,
            "dockPadding",
            S.s.set_dockPadding,
            "0x0",
            DOCK_PADDING_VALUES,
            shown = DOCK_PADDING_VALUES.map { v -> dockPaddingOf(v).let { (x, y) -> "$x × $y dp" } },
        ),
        Choice(
            DOCK_GROUP,
            "dockBg",
            S.s.set_dockBg,
            "none",
            listOf("housing", "glass", "none", "rect", "rounded", "card"),
            listOf(
                S.s.dockBg_housing,
                S.s.dockBg_glass,
                S.s.dockBg_none,
                S.s.dockBg_rect,
                S.s.dockBg_rounded,
                S.s.dockBg_card,
            ),
        ),
        color(DOCK_GROUP, "dockColor", S.s.set_dockColor, "system", themed = true),
        percent(DOCK_GROUP, "dockAlpha", S.s.set_drawerAlpha, "50"),
        onOff(DOCK_GROUP, "dockBehindNav", S.s.set_dockBehindNav, true),
        onOff(DOCK_GROUP, "swipeIndicator", S.s.set_swipeIndicator, false),
        onOff(DOCK_GROUP, "dockShadow", S.s.set_dockShadow, false),
        onOff(DOCK_GROUP, "dockOverlay", S.s.set_dockOverlay, false, S.s.set_dockOverlay_info),
        onOff(DOCK_GROUP, "dockInfinite", S.s.set_dockInfinite, false, S.s.set_dockInfinite_info),
        // Nova's Remember position (off: "first") and Automatically close ("close").
        Choice(
            DOCK_GROUP,
            "dockAfterLaunch",
            S.s.set_dockAfterLaunch,
            "stay",
            listOf("stay", "first", "close"),
            listOf(S.s.dockAfterLaunch_stay, S.s.dockAfterLaunch_first, S.s.dockAfterLaunch_close),
        ),
        Choice(
            DOCK_GROUP,
            "dockLandscape",
            S.s.set_dockLandscape,
            "auto",
            listOf("auto", "side", "bottom"),
            listOf(S.s.dockLandscape_auto, S.s.dockLandscape_side, S.s.dockLandscape_bottom),
        ),
        Choice(
            DRAWER,
            "drawerStyle",
            S.s.set_drawerStyle,
            "grid",
            listOf("housing", "glass", "grid", "list", "pages"),
            listOf(
                S.s.drawerStyle_housing,
                S.s.drawerStyle_glass,
                S.s.drawerStyle_grid,
                S.s.drawerStyle_list,
                S.s.drawerStyle_pages,
            ),
        ),
        // As Nova: None, Top or Bottom; "style" keeps the drawer style's own place (bottom for glass and housing).
        Choice(
            DRAWER,
            "drawerSearch",
            S.s.set_searchBar,
            "style",
            listOf("style", "off", "top", "bottom"),
            listOf(
                S.s.drawerSearch_style,
                S.s.searchBar_off,
                S.s.searchBar_top,
                S.s.searchBar_bottom,
            ),
        ),
        Choice(DRAWER, "drawerCols", S.s.set_drawerCols, "4", range(3, 12)),
        // As Nova: rows size the cells in every grid style, not just pages.
        Choice(DRAWER, "drawerRows", S.s.set_drawerRows, "6", range(3, 12)),
        // As Nova's landscape drawer grid (T2-TL-01).
        Choice(DRAWER, "drawerGridLand", S.s.set_drawerGridLand, "auto", DRAWER_LAND_VALUES),
        sizes(DRAWER, "drawerIconSize", S.s.set_iconSize, "60", home = true),
        onOff(DRAWER, "drawerLabels", S.s.set_labels, true),
        labelSize(DRAWER, "drawerLabelSize"),
        color(DRAWER, "drawerLabelColor", S.s.set_labelColor, "system", themed = true),
        Choice(
            DRAWER,
            "drawerTheme",
            S.s.set_drawerTheme,
            "auto",
            listOf("auto", "dark", "light"),
            listOf(S.s.drawerTheme_auto, S.s.drawerTheme_dark, S.s.drawerTheme_light),
        ),
        percent(DRAWER, "drawerAlpha", S.s.set_drawerAlpha, "100"),
        // As Nova's drawer animation (T1-16): how the drawer comes in when it opens.
        Choice(
            DRAWER,
            "drawerAnim",
            S.s.set_drawerAnim,
            "slide",
            listOf("slide", "zoom", "fade"),
            listOf(S.s.drawerAnim_slide, S.s.drawerAnim_zoom, S.s.drawerAnim_fade),
        ),
        Choice(DRAWER, "drawerSort", S.s.set_drawerSort, "az", SORTS, SORT_NAMES),
        Choice(
            DRAWER,
            "fillFromBottom",
            S.s.set_fillFromBottom,
            "off",
            listOf("off", "controls", "on"),
            listOf(S.s.fillFromBottom_off, S.s.fillFromBottom_controls, S.s.fillFromBottom_on),
            info = S.s.set_fillFromBottom_info,
        ),
        // "shortcuts" adds the shortcuts used most under the apps, as Nova's suggested shortcuts (T1-07).
        Choice(
            DRAWER,
            "frequent",
            S.s.set_frequent,
            "on",
            listOf("off", "on", "shortcuts"),
            listOf(S.s.off, S.s.frequent_apps, S.s.frequent_shortcuts),
        ),
        onOff(DRAWER, "showKeyboard", S.s.set_showKeyboard, false),
        onOff(DRAWER, "pullToSearch", S.s.set_pullToSearch, false, S.s.set_pullToSearch_info),
        onOff(DRAWER, "rememberPosition", S.s.set_rememberPosition, false, S.s.set_rememberPosition_info),
        onOff(DRAWER, "closeAfterLaunch", S.s.set_closeAfterLaunch, true, S.s.set_closeAfterLaunch_info),
        onOff(DRAWER, "fastScroll", S.s.set_fastScroll, true),
        // Its own, as Nova's: the drawer's tabs (and a lone tab's pages) wrap round, apart from home's pages
        // (T2-DR-01).
        onOff(DRAWER, "drawerInfinite", S.s.set_drawerInfinite, false, S.s.set_drawerInfinite_info),
        Choice(
            TABS_GROUP,
            "tabBar",
            S.s.set_tabBar,
            "wrap",
            // "underline": Nova's Classic tabs; "off": no bar, tabs change by swiping (Nova's tab bar None).
            listOf("scroll", "wrap", "equal", "underline", "off"),
            listOf(
                S.s.tab_bar_scroll,
                S.s.tab_bar_wrap,
                S.s.tab_bar_equal,
                S.s.tab_bar_underline,
                S.s.tab_bar_off,
            ),
        ),
        onOff(TABS_GROUP, "keepInAll", S.s.set_keepInAll, true),
        onOff(TABS_GROUP, "isolateTabs", S.s.set_isolateTabs, false, S.s.set_isolateTabs_info),
        onOff(DRAWER_FOLDERS, "foldersFirst", S.s.set_foldersFirst, true),
        onOff(SEARCH_GROUP, "webSearch", S.s.set_webSearch, true, S.s.set_webSearch_info),
        Choice(SEARCH_GROUP, "searchEngine", S.s.set_searchEngine, "browser", SEARCH_ENGINES, SEARCH_ENGINE_NAMES),
        onOff(SEARCH_GROUP, "contactSearch", S.s.set_contactSearch, false, S.s.set_nowContacts_info),
        onOff(SEARCH_GROUP, "searchShortcuts", S.s.set_searchShortcuts, true, S.s.set_searchShortcuts_info),
        onOff(SEARCH_GROUP, "searchSettings", S.s.set_searchSettings, true, S.s.set_searchSettings_info),
        onOff(SEARCH_GROUP, "quickAnswers", S.s.set_quickAnswers, true, S.s.set_quickAnswers_info),
        onOff(SEARCH_GROUP, "calendarSearch", S.s.set_calendarSearch, false, S.s.set_calendarSearch_info),
        onOff(SEARCH_GROUP, "hiddenSearch", S.s.set_hiddenSearch, false, S.s.set_hiddenSearch_info),
        Choice(FOLDERS, "folderPreview", S.s.set_folderPreview, "grid", PREVIEWS, PREVIEW_NAMES),
        Choice(FOLDERS, "folderBg", S.s.set_folderBg, "icon", FOLDER_BGS, FOLDER_BG_NAMES),
        Choice(
            FOLDERS,
            "folderIconColor",
            S.s.set_folderIconColor,
            "window",
            listOf("window") + COLOR_VALUES,
            listOf(S.s.folderIconColor_window) + COLOR_NAMES,
        ),
        color(FOLDERS, "folderColor", S.s.set_folderColor, "system", themed = true),
        // The open folder's window, as the drawer's Background opacity.
        percent(FOLDERS, "folderAlpha", S.s.set_drawerAlpha, "100"),
        Choice(
            FOLDERS,
            "folderClip",
            S.s.set_folderClip,
            "off",
            listOf("off", "on", "overhang"),
            listOf(S.s.folderClip_off, S.s.folderClip_on, S.s.folderClip_overhang),
        ),
        onOff(FOLDERS, "folderFirstBig", S.s.set_folderFirstBig, false),
        Choice(
            FOLDERS,
            "folderRadius",
            S.s.set_folderRadius,
            "28",
            range(0, 48, 4),
            shown = range(0, 48, 4).map { "$it dp" },
        ),
        Choice(
            FOLDERS,
            "folderWindow",
            S.s.set_folderWindow,
            "popup",
            listOf("popup", "bottom", "fullscreen"),
            listOf(S.s.folderWindow_popup, S.s.folderWindow_bottom, S.s.folderWindow_fullscreen),
        ),
        Choice(
            FOLDERS,
            "folderScroll",
            S.s.set_folderScroll,
            "vertical",
            listOf("vertical", "horizontal"),
            listOf(S.s.folderScroll_vertical, S.s.folderScroll_horizontal),
        ),
        sizes(FOLDERS, "folderIconSize", S.s.set_folderIconSize, "home", home = true),
        onOff(FOLDERS, "folderSwipe", S.s.set_folderSwipe, false, S.s.set_folderSwipe_info),
        Choice(
            FOLDERS,
            "folderNames",
            S.s.set_folderNames,
            "bottom",
            listOf("off", "top", "bottom"),
            listOf(S.s.none, S.s.padding_top, S.s.padding_bottom),
        ),
        labelSize(FOLDERS, "folderLabelSize", off = true),
        Choice(
            FOLDERS,
            "folderLabelFont",
            S.s.set_labelFont,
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
                S.s.labelSize_home,
                S.s.labelFont_system,
                S.s.labelFont_sans_serif,
                S.s.labelFont_sans_serif_medium,
                S.s.labelFont_sans_serif_light,
                S.s.labelFont_sans_serif_condensed,
                S.s.labelFont_serif,
                S.s.labelFont_monospace,
            ),
        ),
        color(FOLDERS, "folderLabelColor", S.s.set_labelColor, "system", themed = true),
        // Auto: sized to the contents (folderGrid); a number fixes the columns, or how many rows show before it
        // scrolls.
        Choice(
            FOLDERS,
            "folderCols",
            S.s.set_drawerCols,
            "auto",
            listOf("auto") + range(2, 6),
            listOf(S.s.folderGrid_auto),
            shown = listOf("") + range(2, 6),
        ),
        Choice(
            FOLDERS,
            "folderRows",
            S.s.set_drawerRows,
            "auto",
            listOf("auto") + range(1, 6),
            listOf(S.s.folderGrid_auto),
            shown = listOf("") + range(1, 6),
        ),
        Choice(LOOK, "shape", S.s.set_shape, "system", SHAPES, SHAPE_NAMES),
        Choice(
            LOOK,
            "reshape",
            S.s.set_reshape,
            "unthemed",
            listOf("off", "unthemed", "always"),
            listOf(S.s.reshape_off, S.s.reshape_unthemed, S.s.reshape_always),
        ),
        onOff(LOOK, "autogen", S.s.set_autogen, true),
        onOff(LOOK, "normalize", S.s.set_normalize, false),
        onOff(LOOK, "themedIcons", S.s.set_themedIcons, false, S.s.set_themedIcons_info),
        onOff(LOOK, "iconShadow", S.s.set_iconShadow, false),
        // Nova's Icon style › Android 7.1 icons: an app's older bitmap, where it ships one (icons/OlderIcons.kt).
        onOff(LOOK, "legacyIcons", S.s.set_legacyIcons, false, S.s.set_legacyIcons_info),
        // On, a work profile app's icon wears Android's briefcase badge; off, only that badge goes, its notifications
        // and Private Space's badge stay (#338).
        onOff(LOOK, "workBadge", S.s.set_workBadge, true, S.s.set_workBadge_info),
        // Subtle directional bars on icons that have a swipe-up or swipe-down action (#285).
        onOff(LOOK, "iconSwipeHints", S.s.set_iconSwipeHints, false, S.s.set_iconSwipeHints_info),
        // Vulcan's own ticks and its long-press buzz; Android's Touch feedback still wins when that is off.
        onOff(LOOK, "haptics", S.s.set_haptics, true, S.s.set_haptics_info, reload = Reload.LIVE),
        // Off; the held icon's picture sways in its shape (Nova's adaptive-icon animation, home/SwayShadow.kt); every
        // icon on the page rocks ("on", the old switch's value).
        Choice(
            LOOK,
            "wiggle",
            S.s.set_wiggle,
            "off",
            listOf("off", "held", "on"),
            listOf(S.s.off, S.s.wiggle_held, S.s.wiggle_all),
        ),
        Choice(
            LOOK,
            "launchAnim",
            S.s.set_launchAnim,
            "zoom",
            listOf("system", "zoom", "reveal", "circle", "fade", "slideUp", "slideLeft", "none"),
            listOf(
                S.s.launchAnim_system,
                S.s.launchAnim_zoom,
                S.s.launchAnim_reveal,
                S.s.launchAnim_circle,
                S.s.launchAnim_fade,
                S.s.launchAnim_slideup,
                S.s.launchAnim_slideleft,
                S.s.launchAnim_none,
            ),
        ),
        Choice(
            LOOK,
            "accent",
            S.s.set_accent,
            "appliance",
            listOf("appliance", "system", "wallpaper", "amoled") + COLOR_VALUES,
            // Android 12+ has system colours of its own, which may not follow the wallpaper; before, they are the
            // wallpaper's.
            listOf(
                S.s.accent_appliance,
                if (android.os.Build.VERSION.SDK_INT >= 31) S.s.theme_system else S.s.color_system,
                S.s.theme_wallpaper,
                S.s.accent_amoled,
            ) + COLOR_NAMES,
        ),
        // The note only where it applies: it read as a fault on Android 12 and later.
        onOff(
            LOOK,
            "blur",
            S.s.set_blur,
            false,
            if (android.os.Build.VERSION.SDK_INT < 31) S.s.set_blur_info else 0,
        ),
        onOff(LOOK, "popupShortcuts", S.s.set_popupShortcuts, true),
        onOff(LOOK, "popupNotifications", S.s.set_popupNotifications, true),
        // Nova's Card background off is "separate"; its 8 dp corners "square".
        Choice(
            LOOK,
            "popupStyle",
            S.s.set_popupStyle,
            "rounded",
            listOf("rounded", "separate", "square"),
            listOf(S.s.popupStyle_rounded, S.s.popupStyle_separate, S.s.popupStyle_square),
        ),
        // Any list of POPUP_ITEMS tokens (Choice.accepts): the one value here is the default.
        Choice(LOOK, "popupItems", S.s.set_popupItems, POPUP_ITEMS_DEFAULT, listOf(POPUP_ITEMS_DEFAULT)),
        onOff(LOOK, "dragZoom", S.s.set_dragZoom, false, S.s.set_dragZoom_info),
        onOff(LOOK, "undoBar", S.s.set_undoBar, true),
        Choice(LOOK, "nightMode", S.s.set_nightMode, "system", NIGHT_MODES, NIGHT_MODE_NAMES),
        Choice(LOOK, "nightStart", S.s.set_nightStart, "20", range(0, 23), shown = range(0, 23).map { "$it:00" }),
        Choice(LOOK, "nightEnd", S.s.set_nightEnd, "7", range(0, 23), shown = range(0, 23).map { "$it:00" }),
        Choice(
            BADGES,
            "badges",
            S.s.set_badges,
            "off",
            listOf("off", "dots", "numeric", "dynamic"),
            listOf(S.s.badges_off, S.s.badges_dots, S.s.badges_numeric, S.s.badges_dynamic),
        ),
        Choice(
            BADGES,
            "badgePos",
            S.s.set_badgePos,
            "topRight",
            listOf("topLeft", "topRight", "bottomLeft", "bottomRight"),
            listOf(
                S.s.badgePos_topleft,
                S.s.badgePos_topright,
                S.s.badgePos_bottomleft,
                S.s.badgePos_bottomright,
            ),
        ),
        Choice(
            BADGES,
            "badgeShape",
            S.s.set_badgeShape,
            "circle",
            listOf("circle", "teardrop", "squircle", "rounded"),
            listOf(S.s.shape_circle, S.s.shape_teardrop, S.s.shape_squircle, S.s.shape_rounded),
        ),
        Choice(
            BADGES,
            "badgeSize",
            S.s.sheet_tab_size,
            "medium",
            listOf("small", "medium", "large"),
            listOf(S.s.badgeSize_small, S.s.badgeSize_medium, S.s.badgeSize_large),
        ),
        // "match": each badge in its own app icon's main colour.
        Choice(
            BADGES,
            "badgeColor",
            S.s.tab_color,
            "#E53935",
            listOf("match") + COLOR_VALUES,
            listOf(S.s.badgeColor_icon) + COLOR_NAMES,
        ),
        onOff(NOW, "nowPage", S.s.group_now, true, S.s.set_nowPage_info),
        onOff(NOW, "nowClock", S.s.set_nowClock, true),
        onOff(NOW, "nowMedia", S.s.set_nowMedia, true, S.s.set_nowMedia_info),
        onOff(NOW, "nowCalendar", S.s.set_nowCalendar, false, S.s.set_nowCalendar_info),
        onOff(NOW, "nowContacts", S.s.set_nowContacts, false, S.s.set_nowContacts_info),
        onOff(NOW, "nowApps", S.s.set_nowApps, true),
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
                S.s.set_homeButton,
                "defaultpage",
                ACTIONS,
                ACTION_NAMES,
                action = true,
                reload = Reload.LIVE,
            ),
            onOff(GESTURES, "homeFirst", S.s.set_homeFirst, true, reload = Reload.LIVE),
            // A keyboard's Menu key held, as Nova's Long-press Menu (fresh default Search); a press opens the home
            // menu.
            Choice(
                GESTURES,
                "longMenu",
                S.s.set_longMenu,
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
                S.s.sec_layout_appearance to
                    listOf(
                        "cols+rows+subgrid+pageMargin",
                        "iconSize+exactIconSize+labels+labelSize+labelColor+labelFont+labelLines+labelShadow",
                        "searchBar+searchStyle+searchIcons+searchColor",
                        "@dock",
                    ),
                S.s.sec_pages_scrolling to
                    listOf(
                        "@pages",
                        "@defaultPage",
                        "indicator+indicatorColor+indicatorAlign+indicatorAutoHide",
                        "scrollEffect",
                        "wallpaperScroll",
                        "infiniteScroll",
                    ),
                S.s.sec_widgets_status to
                    listOf(
                        "widgetRadius+widgetPadding+widgetOverlap",
                        "glanceStyle",
                        "statusBar+darkStatusIcons+hideClock",
                    ),
                S.s.sec_behavior_orientation to listOf("autoAdd", "lockLayout", "orientation"),
            ),
        DOCK_GROUP to
            listOf(
                S.s.sec_layout_appearance to
                    listOf(
                        "dock",
                        "dockCols+dockPages+dockIconSize+dockLabels+dockPadding",
                        "dockBg+dockColor+dockAlpha+dockShadow",
                        "dockBehindNav",
                    ),
                S.s.sec_dock_behavior to
                    listOf("swipeIndicator", "dockOverlay", "dockInfinite", "dockAfterLaunch", "dockLandscape"),
            ),
        DRAWER to
            listOf(
                S.s.sec_drawer_appearance to
                    listOf(
                        "drawerStyle+drawerAlpha+drawerTheme",
                        "drawerCols+drawerRows+drawerGridLand",
                        "drawerIconSize+drawerLabels+drawerLabelSize+drawerLabelColor",
                        "drawerSearch+pullToSearch+showKeyboard",
                        "drawerAnim",
                    ),
                S.s.sec_drawer_browsing to
                    listOf("drawerSort", "frequent", "fillFromBottom", "fastScroll", "drawerInfinite"),
                S.s.sec_drawer_groups to listOf("@tabs", "@folders", "@hidden"),
                S.s.sec_advanced to listOf("closeAfterLaunch", "rememberPosition"),
            ),
        // Laid out by hand around the tabs and folders themselves; listed so search and the tests know where they live.
        TABS_GROUP to listOf(S.s.group_tabs to listOf("tabBar", "keepInAll", "isolateTabs")),
        DRAWER_FOLDERS to listOf(S.s.group_drawer_folders to listOf("foldersFirst")),
        FOLDERS to
            listOf(
                S.s.sec_folder_appearance to
                    listOf(
                        "folderPreview+folderBg+folderClip+folderFirstBig+folderIconColor",
                        "folderWindow+folderScroll+folderColor+folderAlpha+folderRadius",
                        "folderCols+folderRows",
                        "folderIconSize+folderNames+folderLabelSize+folderLabelFont+folderLabelColor",
                    ),
                S.s.sec_folder_interaction to listOf("folderSwipe"),
            ),
        SEARCH_GROUP to
            listOf(
                S.s.sec_on_device to
                    listOf(
                        "searchShortcuts",
                        "searchSettings",
                        "quickAnswers",
                        "contactSearch",
                        "calendarSearch",
                        "hiddenSearch",
                    ),
                S.s.sec_web_search to listOf("webSearch", "searchEngine", "@searchEnginesBar"),
                S.s.sec_search_power to listOf("@searchAliases", "@searchBookmarksNotes", "@searchCommands"),
            ),
        LOOK to
            listOf(
                S.s.sec_icons to
                    listOf(
                        "iconPack+nightIconPack+themedIcons+autogen",
                        "shape+reshape+normalize+iconShadow+legacyIcons",
                        "workBadge",
                        "iconSwipeHints",
                    ),
                S.s.sec_colors_night to listOf("accent", "@colors", "nightMode+nightStart+nightEnd"),
                S.s.sec_motion_blur to listOf("launchAnim", "wiggle", "blur", "haptics"),
                S.s.sec_popups to
                    listOf("popupShortcuts", "popupNotifications", "popupStyle", "popupItems", "dragZoom", "undoBar"),
            ),
        NOW to
            listOf(
                S.s.sec_general to listOf("nowPage", "@colors"),
                S.s.sec_cards to listOf("nowClock", "nowMedia", "nowCalendar", "nowContacts", "nowApps", "@nowCards"),
            ),
        GESTURES to
            listOf(
                S.s.sec_buttons to listOf("homeButton", "homeFirst", "longMenu"),
                S.s.sec_swipes to
                    listOf(
                        "g_swipeUp",
                        "g_swipeDown",
                        "g_swipeLeft",
                        "g_swipeRight",
                        "g_swipeUp2",
                        "g_swipeDown2",
                    ),
                S.s.sec_taps to listOf("g_doubleTap", "g_doubleTapUp", "g_doubleTapDown"),
                S.s.sec_pinch_rotate to listOf("g_pinchIn", "g_pinchOut", "g_rotateCw", "g_rotateCcw"),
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
    listOf("badgePos", "badgeShape", "badgeSize", "badgeColor").associateWith { "badges" }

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
        if (listOf("defaults", "defaults032", "defaults0362", "defaults0362Dock", "colors0362").all(prefs::contains))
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
    }

    operator fun get(c: Choice): String = prefs.getString(c.key, c.default)!!

    operator fun set(c: Choice, value: String) = app.editSaved { looks.putString(c.key, value) }

    operator fun set(key: String, value: String) = app.editSaved { looks.putString(key, value) }

    fun applyStyle(settings: Map<String, String>) = app.editSaved {
        settings.forEach { (k, v) -> looks.putString(k, v) }
    }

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

    /** Optional icon pack used while Night mode is active (#285); empty follows [iconPack]. */
    val nightIconPack
        get() = prefs.getString("nightIconPack", "")!!
}

/** Whether the dock sits vertically on the right edge in landscape (#347). */
fun dockOnSide(orientation: Int, smallestWidthDp: Int, mode: String): Boolean {
    if (orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE) return false
    return when (mode) {
        "side" -> true
        "bottom" -> false
        else -> smallestWidthDp < 600
    }
}
