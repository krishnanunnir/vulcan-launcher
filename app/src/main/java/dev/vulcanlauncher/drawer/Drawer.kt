package dev.vulcanlauncher.drawer

import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.LinearLayout
import dev.vulcanlauncher.GroupChild
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.home.CellLayout
import dev.vulcanlauncher.home.GlyphIcon
import dev.vulcanlauncher.home.HomeRoot
import dev.vulcanlauncher.home.HomeShows
import dev.vulcanlauncher.home.Indicator
import dev.vulcanlauncher.home.MAX_FOLDER_PREVIEW
import dev.vulcanlauncher.home.PullFrom
import dev.vulcanlauncher.home.Workspace
import dev.vulcanlauncher.home.closeOverlay
import dev.vulcanlauncher.home.drawerShortcutLabel
import dev.vulcanlauncher.home.drawerShortcutMenu
import dev.vulcanlauncher.home.folderFace
import dev.vulcanlauncher.home.folderLabelShadow
import dev.vulcanlauncher.home.folderPreview
import dev.vulcanlauncher.home.glassTint
import dev.vulcanlauncher.home.granted
import dev.vulcanlauncher.home.inBottomThird
import dev.vulcanlauncher.home.launch
import dev.vulcanlauncher.home.open
import dev.vulcanlauncher.home.openDrawerShortcut
import dev.vulcanlauncher.home.openFolderWindow
import dev.vulcanlauncher.home.refreshOverlay
import dev.vulcanlauncher.home.searchInk
import dev.vulcanlauncher.icons.IconStyle
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.icons.ShapePlaceholderDrawable
import dev.vulcanlauncher.icons.accessibleActions
import dev.vulcanlauncher.model.ALL_HIDDEN
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.DRAWER_FOLDERS
import dev.vulcanlauncher.model.DrawerSearchable
import dev.vulcanlauncher.model.DrawerSort
import dev.vulcanlauncher.model.DrawerStyle
import dev.vulcanlauncher.model.FolderPlace
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.PRIVATE_TAB
import dev.vulcanlauncher.model.ParsedQuery
import dev.vulcanlauncher.model.SEARCH_ENGINES
import dev.vulcanlauncher.model.SORT_NAMES
import dev.vulcanlauncher.model.SearchConfig
import dev.vulcanlauncher.model.SearchEngineDef
import dev.vulcanlauncher.model.SearchScope
import dev.vulcanlauncher.model.AutoLaunchCheck
import dev.vulcanlauncher.model.RankingSignals
import dev.vulcanlauncher.model.SearchRanker
import dev.vulcanlauncher.model.Section
import dev.vulcanlauncher.model.SortKey
import dev.vulcanlauncher.model.Surface
import dev.vulcanlauncher.model.TABS_GROUP
import dev.vulcanlauncher.model.allAt
import dev.vulcanlauncher.model.allTabColor
import dev.vulcanlauncher.model.allTabIcon
import dev.vulcanlauncher.model.allTabName
import dev.vulcanlauncher.model.drawerList
import dev.vulcanlauncher.model.drawerListWithShortcuts
import dev.vulcanlauncher.model.drawerOrdering
import dev.vulcanlauncher.model.drawerRanks
import dev.vulcanlauncher.model.drawerSearchables
import dev.vulcanlauncher.model.drawerSections
import dev.vulcanlauncher.model.drawerShortcutKey
import dev.vulcanlauncher.model.drawerShortcutSortKey
import dev.vulcanlauncher.model.drawerStyle
import dev.vulcanlauncher.model.folderOrderKey
import dev.vulcanlauncher.model.folderSortKey
import dev.vulcanlauncher.model.frequentApps
import dev.vulcanlauncher.model.frequentShortcuts
import dev.vulcanlauncher.model.groups
import dev.vulcanlauncher.model.indexHabitsByQuery
import dev.vulcanlauncher.model.matchTrigger
import dev.vulcanlauncher.model.name
import dev.vulcanlauncher.model.parseSearchQuery
import dev.vulcanlauncher.model.privateAtBottom
import dev.vulcanlauncher.model.privateTabInBar
import dev.vulcanlauncher.model.recentTabApps
import dev.vulcanlauncher.model.searchForm
import dev.vulcanlauncher.model.searchOrderRanked
import dev.vulcanlauncher.model.shouldAutoLaunchExact
import dev.vulcanlauncher.model.sectionAt
import dev.vulcanlauncher.model.setDrawerSort
import dev.vulcanlauncher.model.shows
import dev.vulcanlauncher.model.tabApps
import dev.vulcanlauncher.model.tabFolders
import dev.vulcanlauncher.model.workAt
import dev.vulcanlauncher.model.workTabShown
import dev.vulcanlauncher.settings.SEARCH_ENGINES_PAGE
import dev.vulcanlauncher.settings.arrangeTab
import dev.vulcanlauncher.settings.chooseFavourites
import dev.vulcanlauncher.settings.drawerTabFill
import dev.vulcanlauncher.settings.editAllTab
import dev.vulcanlauncher.settings.editGroup
import dev.vulcanlauncher.settings.hideAppsMenu
import dev.vulcanlauncher.settings.saveGroups
import dev.vulcanlauncher.settings.sortDrawerFolder
import dev.vulcanlauncher.settings.tabChipText
import dev.vulcanlauncher.showSettings
import dev.vulcanlauncher.ui.attachImeBottomAnimation
import dev.vulcanlauncher.ui.divider
import dev.vulcanlauncher.ui.holdBuzz
import dev.vulcanlauncher.ui.housingFace
import dev.vulcanlauncher.ui.iconButton
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.onHold
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.snackbar
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.tonalButton
import dev.vulcanlauncher.ui.topCornerRadiusPx
import dev.vulcanlauncher.ui.viewBlur
import dev.vulcanlauncher.ui.well
import dev.vulcanlauncher.ui.windowBlur
import kotlin.math.abs

internal data class TabChipBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

internal data class TabStripLayout(val width: Int, val height: Int, val chips: List<TabChipBounds>)

/**
 * Responsive typography and spacing for the drawer's tab strip across phones and tablets (#214): keeps breathing room
 * under the top search bar and scales tab labels up on tablet screens (`smallestWidthDp >= 600`) without adding a
 * setting.
 */
data class DrawerTabMetrics(val textSp: Float, val chipHeightDp: Int, val topPadDp: Int, val horizPadDp: Int)

fun drawerTabMetrics(smallestWidthDp: Int, drawerLabelSp: Float): DrawerTabMetrics =
    if (smallestWidthDp >= 600)
        DrawerTabMetrics(
            textSp = maxOf(16f, (drawerLabelSp + 3f).coerceAtMost(18f)),
            chipHeightDp = 38,
            topPadDp = 10,
            horizPadDp = 20,
        )
    else
        DrawerTabMetrics(
            textSp = maxOf(14f, (drawerLabelSp + 2f).coerceAtMost(16f)),
            chipHeightDp = 32,
            topPadDp = 8,
            horizPadDp = 16,
        )

/**
 * Places tab chips of fixed [chipWidths]: centered inside [availableWidth] when they fit on a line (in Scroll and Wrap
 * modes), start-aligned and scrollable when a single row overflows in Scroll mode, each wrapped line centered in Wrap
 * mode, or divided into equal-width columns filling [availableWidth] in [equal] mode (#214).
 */
internal fun layoutTabChips(
    chipWidths: List<Int>,
    availableWidth: Int,
    paddingStart: Int,
    paddingEnd: Int,
    paddingTop: Int,
    paddingBottom: Int,
    gap: Int,
    chipHeight: Int,
    wrap: Boolean,
    rtl: Boolean,
    rowGap: Int = gap,
    equal: Boolean = false,
    minEqualWidth: Int = 0,
): TabStripLayout {
    if (chipWidths.isEmpty()) {
        return TabStripLayout(maxOf(paddingStart + paddingEnd, availableWidth), paddingTop + paddingBottom, emptyList())
    }
    if (equal) {
        val count = chipWidths.size
        val totalGaps = gap * (count - 1)
        val availInner = (availableWidth - paddingStart - paddingEnd).coerceAtLeast(0)
        val baseSlot = ((availInner - totalGaps) / count).coerceAtLeast(minEqualWidth)
        val fits = baseSlot * count + totalGaps <= availInner
        val remainder = if (fits) (availInner - totalGaps - baseSlot * count).coerceAtLeast(0) else 0
        val contentWidth = baseSlot * count + remainder + totalGaps
        val width = maxOf(paddingStart + contentWidth + paddingEnd, availableWidth)
        var x = paddingStart
        val chips =
            List(count) { i ->
                val w = baseSlot + if (i < remainder) 1 else 0
                val left = if (rtl) width - x - w else x
                x += w + gap
                TabChipBounds(left, paddingTop, left + w, paddingTop + chipHeight)
            }
        return TabStripLayout(width, paddingTop + chipHeight + paddingBottom, chips)
    }
    if (!wrap) {
        val contentWidth = chipWidths.sum() + gap * (chipWidths.size - 1)
        val width = maxOf(paddingStart + contentWidth + paddingEnd, availableWidth)
        val innerWidth = (width - paddingStart - paddingEnd).coerceAtLeast(0)
        val offset = ((innerWidth - contentWidth) / 2).coerceAtLeast(0)
        var x = paddingStart + offset
        val chips = chipWidths.map { w ->
            val left = if (rtl) width - x - w else x
            x += w + gap
            TabChipBounds(left, paddingTop, left + w, paddingTop + chipHeight)
        }
        return TabStripLayout(width, paddingTop + chipHeight + paddingBottom, chips)
    }
    val width = maxOf(paddingStart + paddingEnd, availableWidth)
    val rowWidth = (width - paddingStart - paddingEnd).coerceAtLeast(0)
    val lines = mutableListOf<Pair<List<Int>, Int>>()
    var line = mutableListOf<Int>()
    var lineWidth = 0
    for (w in chipWidths) {
        val nextWidth = if (line.isEmpty()) w else lineWidth + gap + w
        if (line.isNotEmpty() && nextWidth > rowWidth) {
            lines += line to lineWidth
            line = mutableListOf(w)
            lineWidth = w
        } else {
            line += w
            lineWidth = nextWidth
        }
    }
    lines += line to lineWidth
    val chips = mutableListOf<TabChipBounds>()
    var y = paddingTop
    for ((rowChips, total) in lines) {
        val offset = ((rowWidth - total) / 2).coerceAtLeast(0)
        var x = paddingStart + offset
        for (w in rowChips) {
            val left = if (rtl) width - x - w else x
            chips += TabChipBounds(left, y, left + w, y + chipHeight)
            x += w + gap
        }
        y += chipHeight + rowGap
    }
    return TabStripLayout(width, y - rowGap + paddingBottom, chips)
}

/**
 * Lays out the drawer tabs. Scroll: one row, centered when the tabs fit on screen, scrolling sideways past the drawer's
 * width (inside a HorizontalScrollView) with the selected tab brought to the middle when it changes. [wrap]: M3 chips
 * centered per row and wrapping at the drawer's width (inside a capped vertical ScrollView).
 */
/** The narrowest an equal-width drawer tab gets before the strip scrolls; Settings' preview uses it too. */
const val MIN_EQUAL_TAB_DP = 72

/**
 * Height of the wrapped tab strip: whole rows only (a cut row hid its selected pill, L4-05), up to three, as many as
 * fit in a third of [available], and at least one.
 */
fun wrapTabStripHeight(available: Int, row: Int, gap: Int, padding: Int): Int {
    val rows = ((available / 3 - padding + gap) / maxOf(1, row + gap)).coerceIn(1, 3)
    return padding + rows * row + (rows - 1) * gap
}

internal class DrawerTabs(
    context: android.content.Context,
    private val gap: Int,
    private val chipHeight: Int,
    private val wrap: Boolean,
    private val rowGap: Int = gap,
    private val equal: Boolean = false,
    private val minEqualWidth: Int = 0,
) : ViewGroup(context) {
    private val positions = mutableListOf<android.graphics.Rect>()
    var chipToReveal: View? = null

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val availWidth = MeasureSpec.getSize(widthSpec)
        val childHeight = MeasureSpec.makeMeasureSpec(chipHeight, MeasureSpec.EXACTLY)
        val widths =
            if (equal && childCount > 0) {
                val totalGaps = gap * (childCount - 1)
                val availInner = (availWidth - paddingStart - paddingEnd).coerceAtLeast(0)
                val baseSlot = ((availInner - totalGaps) / childCount).coerceAtLeast(minEqualWidth)
                val fits = baseSlot * childCount + totalGaps <= availInner
                val remainder = if (fits) (availInner - totalGaps - baseSlot * childCount).coerceAtLeast(0) else 0
                (0 until childCount).map { i ->
                    val w = baseSlot + if (i < remainder) 1 else 0
                    getChildAt(i).measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), childHeight)
                    w
                }
            } else {
                val childWidth =
                    if (wrap)
                        MeasureSpec.makeMeasureSpec(
                            (availWidth - paddingStart - paddingEnd).coerceAtLeast(0),
                            MeasureSpec.AT_MOST,
                        )
                    else MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                (0 until childCount).map { i ->
                    val chip = getChildAt(i)
                    chip.measure(childWidth, childHeight)
                    chip.measuredWidth
                }
            }
        val layout =
            layoutTabChips(
                widths,
                availWidth,
                paddingStart,
                paddingEnd,
                paddingTop,
                paddingBottom,
                gap,
                chipHeight,
                wrap,
                layoutDirection == LAYOUT_DIRECTION_RTL,
                rowGap,
                equal,
                minEqualWidth,
            )
        positions.clear()
        layout.chips.forEach { b -> positions.add(android.graphics.Rect(b.left, b.top, b.right, b.bottom)) }
        setMeasuredDimension(layout.width, resolveSize(layout.height, heightSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        positions.forEachIndexed { i, bounds ->
            getChildAt(i).layout(bounds.left, bounds.top, bounds.right, bounds.bottom)
        }
        chipToReveal?.let { chip ->
            chipToReveal = null
            if (wrap) {
                chip.post { chip.requestRectangleOnScreen(android.graphics.Rect(0, 0, chip.width, chip.height), true) }
                return@let
            }
            // Centred, as a scrollable TabLayout keeps its selected tab; the scroll view clamps it at the ends.
            val scroll = parent as? android.widget.HorizontalScrollView ?: return@let
            scroll.post { scroll.smoothScrollTo(chip.left + chip.width / 2 - scroll.width / 2, 0) }
        }
    }

    override fun generateDefaultLayoutParams() = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
}

/**
 * The tab a sideways swipe lands on: the one after [current] in [keys] if [forward], else before, wrapping round at
 * either end when [wrap]; null with fewer than two, or at an end without [wrap].
 */
fun swipedTab(keys: List<String>, current: String, forward: Boolean, wrap: Boolean = true): String? {
    if (keys.size < 2) return null
    val i = keys.indexOf(current).coerceAtLeast(0) + if (forward) 1 else -1
    return if (wrap) keys[i.mod(keys.size)] else keys.getOrNull(i)
}

/**
 * In horizontal pages mode (#229), swiping past the last or first page switches to the neighbouring tab: `"swipeLeft"`
 * advances to the tab on the visual right (landing on its first page), `"swipeRight"` moves to the tab on the visual
 * left (landing on its last page). Returns `nextTab to landOnFirstPage`, or null if no tab change applies.
 */
fun pagedTabSwipe(
    keys: List<String>,
    current: String,
    gesture: String,
    rtl: Boolean = false,
    wrap: Boolean = true,
    isolated: Boolean = false,
): Pair<String, Boolean>? {
    if (isolated) return null
    val visualForward =
        when (gesture) {
            "swipeLeft" -> true
            "swipeRight" -> false
            else -> return null
        }
    val next = swipedTab(keys, current, visualForward != rtl, wrap) ?: return null
    return next to visualForward
}

/**
 * Page indicator style for horizontal drawer pages: follows the Home page indicator setting, falling back to signal
 * dots when Home's indicator is turned off so paged drawers always keep a visual cue.
 */
internal fun drawerPageIndicatorStyle(homeIndicator: String): String =
    if (homeIndicator == "none" || homeIndicator.isBlank()) "signal" else homeIndicator

/**
 * Pure pull-down rule for the drawer list: with [pullSearch] on and not actively [searching], starting in the bottom
 * third of the page ([screenHeight]) always opens search ([PullFrom.LIST_SEARCH]); anywhere above scrolls up if
 * [canScrollUp] else closes the drawer ([PullFrom.LIST]).
 */
internal fun drawerListPullTarget(
    y: Float,
    screenHeight: Float,
    pullSearch: Boolean,
    canScrollUp: Boolean,
    searching: Boolean,
): PullFrom =
    when {
        pullSearch && !searching && inBottomThird(y, screenHeight) -> PullFrom.LIST_SEARCH
        !canScrollUp -> PullFrom.LIST
        else -> PullFrom.NONE
    }

/**
 * Search results' apps in one row of [cols], as Nova: past that, the row's last cell is [more] (how many it holds
 * back), unless [all] asks for every one.
 */
fun <T> oneRow(apps: List<T>, cols: Int, all: Boolean, more: (Int) -> T): List<T> =
    if (all || apps.size <= cols) apps else apps.take(cols - 1) + more(apps.size - cols + 1)

/** The open tab under the Underline tab bar (Nova's Classic tabs): a bar along the chip's foot, no fill. */
internal fun underlineTab(color: Int, thickness: Int): android.graphics.drawable.Drawable =
    android.graphics.drawable
        .LayerDrawable(
            arrayOf(
                android.graphics.drawable.GradientDrawable().apply {
                    setColor(color)
                    cornerRadius = thickness / 2f
                },
            ),
        )
        .apply {
            setLayerGravity(0, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
            setLayerHeight(0, thickness)
        }

/** Tag on a drawer view that shows an app, so GridView can hand it back for another app. */
private const val APP_VIEW = "app"
/** Tag on a drawer view that shows a pinned shortcut or link (#243), recycled independently of [APP_VIEW]. */
private const val SHORTCUT_VIEW = "drawerShortcut"

private val shortcutFaceLoader =
    java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "vulcan-drawer-shortcuts").apply { isDaemon = true }
    }

/** Material "emphasized" easing: quick start, long soft landing. */
val EASE = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)

/** The app drawer overlay. Built once per activity; [refresh] rebuilds its contents. */
class Drawer(private val a: MainActivity) {
    internal sealed class Entry {
        class AppE(val app: App) : Entry()

        class FolderE(val group: Group) : Entry()

        /** A shortcut kept in the drawer rather than on home (#243), with the [label] it sorts and shows by. */
        class ShortcutE(val item: Item, val label: String) : Entry()

        class WebE(val query: String) : Entry()

        class ContactE(val name: String, val photo: android.graphics.drawable.Drawable?, val uri: android.net.Uri) :
            Entry()

        /**
         * A search result that does one thing when tapped: an app shortcut, a settings page, a sum, a timer. [spoken]:
         * what TalkBack reads, when the label alone leaves out what the icon shows.
         */
        class ActionE(
            val label: String,
            val icon: android.graphics.drawable.Drawable,
            val spoken: String? = null,
            val run: (View?) -> Unit,
        ) : Entry()
    }

    /** The drawer's own palette: its background and accent in Custom colors, else everything's (T2-LF-03, T2-DR-08). */
    internal val m3 = a.surfacePalette("drawer", "drawerAccent")
    /** Its own background in Custom colors, which tints the glass style too. */
    internal val ownBg = a.looks.colors(a.darkPanels)["drawer"]
    /** The selected tab's fill: the drawer's accent when it has one, else the legend ink. */
    private val tabMark = a.drawerTabFill(m3.onSurface)
    private val style = a.looks.drawerStyle()
    private val screen = a.resources.displayMetrics
    // Columns and rows are set for portrait; landscape gets more columns and fewer rows of the same-size cells.
    private val gridCols = drawerGridCols(a.looks, screen)
    private val cols = if (style == DrawerStyle.LIST) 1 else gridCols
    private val iconStyle =
        a.style("drawer").let {
            // Glass: quieter labels (smaller, slightly see-through) so the icons carry the screen.
            val quiet = style == DrawerStyle.GLASS
            val customLabelColor = a.looks.str("drawerLabelColor") != "system"
            val labelInk =
                if (customLabelColor) a.looks.color("drawerLabelColor")
                else if (quiet) m3.onSurface and 0xFFFFFF or 0xD9000000.toInt() else m3.onSurface
            IconStyle(
                it.sizePx,
                it.labels || style == DrawerStyle.LIST,
                if (quiet) it.labelSize - 1 else it.labelSize,
                labelInk,
                // Home's label shadow where the wallpaper shows through behind light labels, as in folders.
                folderLabelShadow(
                    a.looks.on("labelShadow"),
                    if (quiet) 0 else if (style == DrawerStyle.HOUSING) 100 else a.looks.int("drawerAlpha"),
                    labelInk,
                ),
                it.iconShadow,
                horizontal = style == DrawerStyle.LIST,
                font = it.font,
                lines = it.lines,
                exactSize = it.exactSize,
            )
        }
    /** The frequent row is icons over labels in every style, list included. */
    private val rowStyle = iconStyle.run {
        IconStyle(
            sizePx,
            labels,
            labelSize,
            labelColor,
            shadow,
            iconShadow,
            font = font,
            lines = lines,
            exactSize = exactSize,
        )
    }
    /** Cached per drawer instance (rebuilt on settings change) so recycled/new cells skip 5 pref lookups each. */
    private val badgeStyle = a.badgeStyle()
    private val showBadges = badgeStyle.style.shows
    private var entries = listOf<Entry>()
    private var tab = ""
    /** Whether the next [refresh] should land on [defaultTab] (initial open and after [forgetPosition], #261). */
    private var resetTab = true
    private var defaultTab = ""
    private var showHidden = false
    private var found: DrawerSearch? = null

    private fun searcher(): DrawerSearch = found ?: DrawerSearch(a, m3).also { found = it }

    private val adapter = Adapter({ entries }, { grid })
    /** The neighbouring tab's apps, shown beside the list while a sideways swipe moves it. */
    private var peekEntries = listOf<Entry>()
    private val peekAdapter = Adapter({ peekEntries }, { peek }, indexed = false)
    /** [peekEntries]' tab key, or null while no swipe shows one. */
    private var peekTab: String? = null

    /** The apps of any tab, as [refresh] last worked them out; a swipe asks it for the neighbouring tab's. */
    private fun entriesOf(tab: String) = cachedLists?.of(tab).orEmpty()

    /** The tab the drawer opens on: All apps, or the first tab when All apps is hidden. */
    private var homeTab = ""
    /** The query whose every matching app shows, after a tap on its More apps key; any other shows one row. */
    private var allAppsFor: String? = null
    /**
     * Tab bar mode: "wrap" wraps across rows, "equal" divides strip evenly (#214), "scroll" scrolls horizontally,
     * "underline" lays out as equal with a line under the open tab, "off" hides the bar.
     */
    private val tabBarMode = a.looks.str("tabBar")
    private val wrapTabs = tabBarMode == "wrap"
    private val equalTabs = tabBarMode == "equal" || tabBarMode == "underline"
    private val underlineTabs = tabBarMode == "underline"
    /** No tab bar (Nova's None): tabs change only by swiping, so Isolate tabs can't hold them still. */
    private val tabBarOff = tabBarMode == "off"
    private val isolated = a.looks.on("isolateTabs") && !tabBarOff
    /**
     * Private Space sits at the bottom of All apps instead of in the bar (#149), as Lawnchair and Supernova show it.
     * Not in the paged style, whose list is pages of the tab's own apps: there it stays a tab. Read as the drawer
     * refreshes, so turning it on in Settings shows at once.
     */
    private val privateAtBottom
        get() = a.store.data.privateAtBottom() && style != DrawerStyle.PAGES

    private val tabMetrics =
        drawerTabMetrics(
            a.resources.configuration.smallestScreenWidthDp,
            a.looks.labelSize("drawerLabelSize"),
        )
    private val tabVisualHeight = (tabMetrics.chipHeightDp * a.dp).toInt()
    /** Keep clickable tab chips at least 48 dp tall for accessibility while drawing the sleek visual pill inside. */
    private val tabTouchHeight = maxOf(tabVisualHeight, (48 * a.dp).toInt())
    private val tabInsetY = ((tabTouchHeight - tabVisualHeight) / 2).coerceAtLeast(0)
    private val tabRowGap = ((8 * a.dp).toInt() - tabInsetY * 2).coerceAtLeast(0)
    private val tabs =
        DrawerTabs(
            a,
            (8 * a.dp).toInt(),
            tabTouchHeight,
            wrapTabs,
            rowGap = tabRowGap,
            equal = equalTabs,
            minEqualWidth = (MIN_EQUAL_TAB_DP * a.dp).toInt(),
        )
    private val tabScroll: FrameLayout =
        if (wrapTabs)
            object : android.widget.ScrollView(a) {
                    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                        // Keep the grid usable even with dozens of tabs or in a short window.
                        val limit =
                            wrapTabStripHeight(
                                View.MeasureSpec.getSize(heightSpec),
                                tabTouchHeight,
                                tabRowGap,
                                tabs.paddingTop + tabs.paddingBottom,
                            )
                        super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST))
                    }
                }
                .apply {
                    isVerticalScrollBarEnabled = false
                    addView(tabs, FrameLayout.LayoutParams(-1, -2))
                }
        else
            android.widget.HorizontalScrollView(a).apply {
                isHorizontalScrollBarEnabled = false
                isFillViewport = true
                addView(tabs, FrameLayout.LayoutParams(-2, -2))
            }
    private val gridOverscroll =
        if (a.repo.memoryBudget.overscroll || android.os.Build.VERSION.SDK_INT < 31) View.OVER_SCROLL_IF_CONTENT_SCROLLS
        else View.OVER_SCROLL_NEVER
    private val grid =
        GridView(a).apply {
            // No scrollbar (the letter index scrolls); rows fade out at the edges instead of being cut by the tabs,
            // status bar or search bar. Keep native StretchEffect overscroll on high-RAM tiers (and glow on API < 31,
            // which uses no offscreen target); disable on API 31+ low/mid RAM to avoid the ~6.4 MB GL Scratch target.
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength((32 * a.dp).toInt())
            overScrollMode = gridOverscroll
        }
    private val peek =
        GridView(a).apply {
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength((32 * a.dp).toInt())
            overScrollMode = View.OVER_SCROLL_NEVER
        }
    /** Shown when a search matches no app or contact. */
    private val empty =
        a.text("", 15f, m3.onSurfaceVariant).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
    /** Glass style: a tint over the blurred home screen and a frosted search bar with a hairline edge. */
    internal val glass = style == DrawerStyle.GLASS
    /** Appliance housing: an opaque warm-grey body, a recessed search slot at the bottom and a letter index. */
    internal val housing = style == DrawerStyle.HOUSING
    /**
     * Our own letter index over the grid's end edge, as Nova's and Launcher3's: the grid keeps its full width, centred.
     * Android's fast scroller took taps on a 48 dp strip over the last column, visible or not, so the right edge of
     * those icons did nothing (#47); this one is 28 dp, and an icon under the finger takes the tap unless the letters
     * are showing. Horizontal pages have none.
     */
    private val letterIndex = a.looks.on("fastScroll") && style != DrawerStyle.PAGES
    private val searchPlace = a.looks.str("drawerSearch")
    /** Search bar under the thumb, results stacked above it: glass and housing put it there unless the user chose. */
    private val bottomBar = if (searchPlace == "style") glass || housing else searchPlace == "bottom"
    /** As Nova's "None": no search bar, except while searching (pull to search, show keyboard). */
    private val barOff = searchPlace == "off"
    /**
     * One-handed bottom controls (`controls` or `on`): tabs and frequent row sit below the app list, near the thumb.
     * [stackFromBottom] (`on` only) also fills the app list from the bottom up (#180). Neither applies to paged style.
     */
    private val bottomControls = a.looks.str("fillFromBottom") != "off" && style != DrawerStyle.PAGES
    private val stackFromBottom = a.looks.str("fillFromBottom") == "on" && style != DrawerStyle.PAGES
    /** As Nova: the grid's height holds this many rows; the icons shrink to fit if they must. */
    private val rows = drawerGridRows(a.looks, screen)
    /** A row's height, which neither the keyboard nor a search moves, and a column's width (DrawerCells.kt). */
    private val cells = DrawerCells(style, rows, cols)
    /** The least the list keeps at each side: the paged style's results none, as its pages have none. */
    private val gridSide = if (style == DrawerStyle.PAGES) 0 else ((if (bottomBar) 12 else 8) * a.dp).toInt()
    /**
     * The cells' area (px) as last laid out, inside the grid's side padding: 0 high until measured, and in the list
     * style, whose rows wrap. Settings divides it by the columns and rows it's about to save, for its size hint.
     */
    val cellArea
        get() = cols * cells.columnWidth to rows * cells.rowHeight

    /** How much of the bottom inset is the keyboard's: see [applyInsets]. */
    private var keyboard = 0
    private val index = LetterIndex()
    /** Search bar → Colour, when it sets one: the bar here wears it too, opacity and all, as the Now page's (#168). */
    private val barColor = if (a.looks.str("searchColor") == "system") null else a.looks.color("searchColor")
    private val barInk = barColor?.let { searchInk(it, m3.onSurface) } ?: m3.onSurface
    private val barInk2 = if (barColor == null) m3.onSurfaceVariant else barInk and 0xFFFFFF or 0xB3000000.toInt()
    /** Only a label now: the filter has its own button at the other end, so the glyph isn't a hidden control. */
    private val searchIcon =
        android.widget.ImageView(a).apply {
            setImageDrawable(a.symbol("search", barInk2, 20f))
            scaleType = android.widget.ImageView.ScaleType.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    private val filterButton =
        a.iconButton("filter", a.getString(R.string.search_filter), barInk2) { showScopeMenu() }
            .apply { visibility = View.GONE }
    /**
     * The pinned filter: a soft pill in sentence case with a round ×. It fills the bar's height, so the whole height is
     * its 48 dp target, and only its middle is drawn.
     */
    private val scopeChip =
        a.text("", 14f, barInk).apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setSingleLine()
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = (160 * a.dp).toInt()
            val tint = barInk and 0xFFFFFF or 0x1F000000
            val x =
                android.graphics.drawable
                    .LayerDrawable(
                        arrayOf(
                            a.rounded(barInk and 0xFFFFFF or 0x24000000, 10 * a.dp),
                            a.symbol("close", barInk, 14f),
                        ),
                    )
                    .apply {
                        val s = (20 * a.dp).toInt()
                        setLayerSize(0, s, s)
                        setLayerInset(1, (3 * a.dp).toInt(), (3 * a.dp).toInt(), 0, 0)
                        setBounds(0, 0, s, s)
                    }
            setCompoundDrawablesRelative(null, null, x, null)
            compoundDrawablePadding = (6 * a.dp).toInt()
            setPaddingRelative((12 * a.dp).toInt(), 0, (6 * a.dp).toInt(), 0)
            val inset = ((if (bottomBar) 8 else 12) * a.dp).toInt()
            background =
                android.graphics.drawable.InsetDrawable(
                    a.pressable(a.rounded(tint, 16 * a.dp), 16 * a.dp, barInk),
                    0,
                    inset,
                    0,
                    inset,
                )
            setOnClickListener { clearScope() }
        }
    private var explicitScope: SearchScope = SearchScope.ALL
    /** An engine alias typed at the start ("yt lo-fi") moves here and into the chip, leaving just the query typed. */
    private var explicitEngine: SearchEngineDef? = null

    private fun pinned() = explicitScope != SearchScope.ALL || explicitEngine != null

    private fun unpin() {
        explicitScope = SearchScope.ALL
        explicitEngine = null
    }

    private var lastParsed: ParsedQuery? = null
    private var lastAnswers: List<RichHit.Answer> = emptyList()
    private var dismissedClipHash: Int? = null
    private val searchPanel = SearchPanel(a, m3) { if (search.hasFocus()) hideKeyboard() }
    private lateinit var clearButton: View
    private lateinit var micButton: View
    private val pager = Workspace(a)
    /** Page to land on after a tab change in horizontal pages mode (`0` = first, `Int.MAX_VALUE` = last). */
    private var pendingPage: Int? = null
    /**
     * Bottom page indicator for horizontal drawer pages; follows Home's indicator style with signal dots as fallback.
     */
    private val pageIndicator: Indicator? =
        if (style == DrawerStyle.PAGES)
            Indicator(
                a,
                0,
                drawerPageIndicatorStyle(a.looks.str("indicator")),
                m3.onSurface,
                m3.signalInk,
                shadow = false,
                collapseWhenSingle = false,
            )
        else null
    private val search: EditText =
        EditText(a).apply {
            hint = a.getString(R.string.search_apps)
            textSize = if (style == DrawerStyle.GLASS || style == DrawerStyle.HOUSING) 15f else 16f
            setSingleLine()
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            setTextColor(barInk)
            setHintTextColor(barInk2)
            background = null
            setPadding(0, 0, 0, 0)
            imeOptions =
                android.view.inputmethod.EditorInfo.IME_ACTION_GO or
                    android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            addTextChangedListener(
                object : TextWatcher {
                    private var prevLen = 0

                    override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {
                        prevLen = s?.length ?: 0
                    }

                    override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}

                    override fun afterTextChanged(s: Editable?) {
                        if (clearing) return
                        val raw = s?.toString().orEmpty()
                        // Instant-launch trigger: only when typing forward with a trailing space.
                        if (raw.length > prevLen && !pinned()) {
                            matchTrigger(raw, a.store.nicknames())?.let { hit ->
                                if (searcher().launchTrigger(hit)) {
                                    clearing = true
                                    try {
                                        s?.clear()
                                    } finally {
                                        clearing = false
                                    }
                                    refresh()
                                    return
                                }
                            }
                        }
                        typedForward = raw.length > prevLen
                        refresh()
                        typedForward = false
                        if (raw.length > prevLen && !pinned()) pinTypedAlias(raw)
                    }
                },
            )
            // Physical keyboard navigation: Up/Down step through rich results, Escape clears or closes drawer.
            setOnKeyListener { _, keyCode, event ->
                if (event.action != android.view.KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> searchPanel.moveSelection(1)
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> searchPanel.moveSelection(-1)
                    // Backspace in an empty field takes the filter chip off, as in a browser's address bar.
                    android.view.KeyEvent.KEYCODE_DEL ->
                        if (text.isEmpty() && pinned()) {
                            clearScope()
                            true
                        } else false
                    android.view.KeyEvent.KEYCODE_ESCAPE -> {
                        if (a.overlays.menu != null) {
                            a.homeMenus.closeMenu()
                        } else if (text.isNotEmpty() || pinned()) {
                            unpin()
                            clearing = true
                            try {
                                text.clear()
                            } finally {
                                clearing = false
                            }
                            refresh()
                        } else hide()
                        true
                    }
                    else -> false
                }
            }
            // With nothing typed the list is the open tab, and Go must not launch its first app.
            setOnEditorActionListener { _, _, event ->
                if (event != null && event.action != android.view.KeyEvent.ACTION_DOWN)
                    return@setOnEditorActionListener true
                if (search.text.isNotBlank() || pinned()) {
                    val parsed = lastParsed
                    when {
                        searchPanel.activateSelected(fallbackFirst = false) -> {}
                        parsed?.engine != null && parsed.query.isNotEmpty() ->
                            searcher().launchEngine(parsed.engine, parsed.query)
                        lastAnswers.isNotEmpty() -> lastAnswers.first().primaryAction.run()
                        entries.firstOrNull() != null -> open(entries.first(), null)
                        searchPanel.activateSelected(fallbackFirst = true) -> {}
                        a.looks.on("webSearch") && search.text.isNotBlank() ->
                            a.webSearch(
                                parsed?.query?.ifEmpty { search.text.toString().trim() }
                                    ?: search.text.toString().trim(),
                            )
                    }
                }
                true
            }
            // Housing: a caret in the legend ink, so the search glyph stays the only signal.
            if (housing && android.os.Build.VERSION.SDK_INT >= 29)
                textCursorDrawable =
                    android.graphics.drawable.GradientDrawable().apply {
                        setColor(barInk)
                        setSize((2 * a.dp).toInt(), (20 * a.dp).toInt())
                    }
            // Housing: the search glyph lights in the signal colour while the field is live.
            // While it's live it holds the screen's one signal, so the letter index gives its dot up.
            setOnFocusChangeListener { _, f ->
                if (housing) {
                    searchIcon.setImageDrawable(a.symbol("search", if (f) m3.signalInk else barInk2, 20f))
                }
                if (plainBar) searchBar.background = plainBarBg(f)
                index.invalidate()
                updateBarChrome()
                updateHistoryStrip()
                if (!f && barOff && text.isBlank() && !pinned()) searchBar.visibility = View.GONE
            }
        }

    private lateinit var searchBar: View
    /** The plain styles' bar: a light field with a hairline that darkens while it's live. */
    private val plainBar
        get() = barColor == null && !housing && !glass

    private fun plainBarBg(live: Boolean) =
        if (live) a.rounded(m3.raised, 28 * a.dp, m3.onSurface, 1.5f * a.dp)
        else a.rounded(m3.raised, 28 * a.dp, m3.outlineVariant, a.dp)

    private var clearing = false

    /** Focuses search with the keyboard up, showing the bar first when it's turned off. */
    internal fun focusSearch() {
        searchBar.visibility = View.VISIBLE
        search.requestFocus()
        a.getSystemService(InputMethodManager::class.java).showSoftInput(search, 0)
    }

    private lateinit var menuButton: View

    /** On the Private tab: the space's name and state, and a lock/unlock button. */
    private val privateBar =
        LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
    /** On the Work tab: work profile status and a quick pause/resume toggle. */
    private val workBar =
        LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
    /** Floating magnified letter indicator shown beside the letter index while scrubbing. */
    private val letterBubble =
        a.text("", 24f, m3.onPrimary, medium = true).apply {
            gravity = Gravity.CENTER
            background = a.rounded(m3.primary, 28 * a.dp)
            elevation = 6 * a.dp
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    /** Previous async search results retained while the next keystroke's background query runs so hits don't flash. */
    private var lastAsyncHits = emptyList<Entry>()
    private var lastAsyncPeople = emptyList<Entry>()
    /** The locked Private tab: built only when a locked Private Space tab is opened. */
    private var privateLockedView: LinearLayout? = null

    private fun ensurePrivateLockedView(): LinearLayout =
        privateLockedView
            ?: LinearLayout(a)
                .apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    visibility = View.GONE
                    addView(
                        android.widget.ImageView(a).apply {
                            setImageDrawable(a.symbol("lock", m3.onSurfaceVariant, 48f))
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        },
                    )
                    addView(
                        a.text(a.getString(R.string.private_locked), 16f, m3.onSurface).apply {
                            gravity = Gravity.CENTER
                        },
                        LinearLayout.LayoutParams(-2, -2).apply {
                            topMargin = (16 * a.dp).toInt()
                            bottomMargin = (20 * a.dp).toInt()
                        },
                    )
                    addView(
                        a.tonalButton(a.getString(R.string.unlock), m3) { a.repo.spaces.setPrivateLocked(false) },
                        LinearLayout.LayoutParams(-2, -2),
                    )
                }
                .also {
                    privateLockedView = it
                    content.addView(it, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
                }

    /** As Nova: the most-launched apps in their own row above the list, in every style; they stay in the list too. */
    private val frequentRow =
        LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

    /** Private Space as a section under All apps (#149), built only while it shows. */
    private val privateSection =
        object : LinearLayout(a) {
                private val slop = android.view.ViewConfiguration.get(a).scaledTouchSlop.toFloat()
                private var downRawX = 0f
                private var downRawY = 0f
                private var lastRawY = 0f
                private var scrolling = false

                override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downRawX = e.rawX
                            downRawY = e.rawY
                            lastRawY = e.rawY
                            scrolling = false
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = abs(e.rawX - downRawX)
                            val dy = abs(e.rawY - downRawY)
                            if (dy > slop && dy > dx) {
                                scrolling = true
                                lastRawY = e.rawY
                                return true
                            }
                        }
                        MotionEvent.ACTION_UP,
                        MotionEvent.ACTION_CANCEL -> scrolling = false
                    }
                    return false
                }

                override fun onTouchEvent(e: MotionEvent): Boolean {
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downRawX = e.rawX
                            downRawY = e.rawY
                            lastRawY = e.rawY
                            return true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dy = lastRawY - e.rawY
                            if (!scrolling && abs(e.rawY - downRawY) > slop) scrolling = true
                            if (scrolling) {
                                val delta = kotlin.math.round(dy).toInt()
                                if (delta != 0) {
                                    grid.scrollListBy(delta)
                                    positionPrivateSection()
                                    lastRawY = e.rawY
                                }
                            }
                            return true
                        }
                        MotionEvent.ACTION_UP,
                        MotionEvent.ACTION_CANCEL -> {
                            scrolling = false
                            return true
                        }
                    }
                    return super.onTouchEvent(e)
                }
            }
            .apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
            }

    /** What the section shows, so a refresh's rebuild is skipped while it's the same. */
    private var lastSectionKeys: List<String>? = null

    /**
     * The app store inside Private Space, for Install: null without one, and on anything older than Android 15, which
     * has no space to open it in.
     */
    private fun privateMarketIntent(): android.content.IntentSender? {
        if (android.os.Build.VERSION.SDK_INT < 35) return null
        return a.repo.spaces.privateUser?.let { u ->
            runCatching { a.launcherApps.getAppMarketActivityIntent(null, u) }.getOrNull()
        }
    }

    /** The Install button's action: the app store, opened inside the space. */
    private fun installInPrivateSpace(market: android.content.IntentSender) {
        runCatching {
            val opts = dev.vulcanlauncher.home.balActivityOptions()
            if (opts != null) a.startIntentSender(market, null, 0, 0, 0, opts)
            else a.startIntentSender(market, null, 0, 0, 0)
        }
            .onFailure { android.util.Log.w("Vulcan", "can't open the app store in Private Space", it) }
    }

    /**
     * The Private Space section at the bottom of All apps, as Lawnchair and Supernova show it: a calm card with Unlock
     * while the space is locked, and once it's open, its name with Lock and Install over its own apps. [apps] are the
     * space's apps in the drawer's order; past two rows, the last cell opens the space's tab for the rest.
     */
    private fun buildPrivateSection(apps: List<App>) {
        val locked = a.repo.spaces.privateLocked
        // Rebuilt only when what it shows (or the model version) moved: the drawer refreshes on every open.
        val keys = listOf(a.repo.version.toString(), locked.toString()) + apps.map { it.key }
        if (keys == lastSectionKeys) return
        lastSectionKeys = keys
        privateSection.removeAllViews()
        val side = (8 * a.dp).toInt()
        val card =
            LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                background = a.rounded(m3.raised, 16 * a.dp, m3.outlineVariant, a.dp)
                setPaddingRelative((12 * a.dp).toInt(), 0, (4 * a.dp).toInt(), if (locked) 0 else side)
            }
        card.addView(
            LinearLayout(a).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (48 * a.dp).toInt()
                addView(
                    android.widget.ImageView(a).apply {
                        setImageDrawable(a.symbol(if (locked) "lock" else "unlock", m3.onSurfaceVariant, 16f))
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    LinearLayout.LayoutParams((16 * a.dp).toInt(), (16 * a.dp).toInt()),
                )
                addView(
                    a.text(a.getString(R.string.private_space), 14f, m3.onSurface, medium = true).apply {
                        setSingleLine()
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = side },
                )
                if (locked)
                    addView(
                        a.tonalButton(a.getString(R.string.unlock), m3) { a.repo.spaces.setPrivateLocked(false) },
                    )
                else {
                    privateMarketIntent()?.let { market ->
                        addView(
                            a.iconButton("download", a.getString(R.string.private_install), m3.onSurfaceVariant) {
                                installInPrivateSpace(market)
                            },
                        )
                    }
                    addView(
                        a.iconButton("lock", a.getString(R.string.private_lock), m3.onSurfaceVariant) {
                            a.repo.spaces.setPrivateLocked(true)
                        },
                    )
                }
            },
            LinearLayout.LayoutParams(-1, -2).apply { marginEnd = side },
        )
        if (!locked) {
            val shown =
                oneRow(apps.map { Entry.AppE(it) }, gridCols * 2, false) { more ->
                    Entry.ActionE(
                        a.getString(R.string.more_apps),
                        GlyphIcon(m3.primaryContainer, m3.onPrimaryContainer, text = "+$more"),
                        a.resources.getQuantityString(R.plurals.more_apps_count, more, more),
                    ) {
                        showTab(PRIVATE_TAB)
                    }
                }
            // Empty slots keep each icon in its grid column, as the frequent row does.
            for (row in shown.chunked(gridCols)) card.addView(
                LinearLayout(a).apply {
                    for (i in 0 until gridCols) addView(
                        row.getOrNull(i)?.let { e ->
                            entryView(e, style = rowStyle, persistAcrossTabs = true).apply {
                                setOnClickListener { v -> open(e, v) }
                                onHold { v -> longPress(e, v) }
                            }
                        } ?: View(a),
                        LinearLayout.LayoutParams(0, if (i < row.size) -2 else 0, 1f),
                    )
                },
            )
        }
        privateSection.addView(card, LinearLayout.LayoutParams(-1, -2))
    }

    /**
     * Whether this phone shows Private Space as the drawer's bottom section: asked for in Settings, All apps in the bar
     * for it to sit under, and a space visible on this phone (respecting Android 15/16's "Hide when locked", #149).
     */
    private fun privateSectionShown() = privateAtBottom && homeTab == "" && a.repo.spaces.privateTabShown

    /** Extra bottom padding currently added to [grid] so the scrollable [privateSection] footer has room below Z. */
    private var privateSectionPad = 0

    /** Keeps [grid]'s bottom padding matched to [privateSection]'s height while it shows (#149). */
    private fun syncPrivateSectionFooter() {
        val gap = (8 * a.dp).toInt()
        val want =
            if (privateSection.visibility == View.VISIBLE && privateSection.height > 0) privateSection.height + gap * 2
            else 0
        if (want != privateSectionPad) {
            val baseBottom = (grid.paddingBottom - privateSectionPad).coerceAtLeast(0)
            privateSectionPad = want
            grid.setPadding(grid.paddingLeft, grid.paddingTop, grid.paddingRight, baseBottom + want)
        }
        positionPrivateSection()
    }

    /** Anchors [privateSection] directly under [grid]'s last item so it scrolls naturally into view past Z (#149). */
    private fun positionPrivateSection() {
        if (privateSection.visibility != View.VISIBLE) return
        val gap = (8 * a.dp).toInt()
        val y =
            when {
                grid.adapter == null || grid.count == 0 -> grid.paddingTop + gap
                grid.lastVisiblePosition < grid.count - 1 -> content.height + gap
                grid.childCount > 0 -> grid.getChildAt(grid.childCount - 1).bottom + gap
                else -> content.height + gap
            }
        privateSection.translationY = y.toFloat()
    }

    private fun buildPrivateBar() {
        privateBar.removeAllViews()
        val locked = a.repo.spaces.privateLocked
        privateBar.addView(
            a.text(
                a.getString(if (locked) R.string.private_locked else R.string.private_space),
                14f,
                m3.onSurfaceVariant,
                medium = true,
            ),
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        // Install apps into the space: Android opens the app store inside it (null if no store is available there).
        val market = if (locked) null else privateMarketIntent()
        if (market != null)
            privateBar.addView(
                a.iconButton("download", a.getString(R.string.private_install), m3.onSurfaceVariant) {
                    installInPrivateSpace(market)
                },
            )
        privateBar.addView(
            a.iconButton(
                if (locked) "unlock" else "lock",
                a.getString(if (locked) R.string.private_unlock else R.string.private_lock),
                m3.onSurfaceVariant,
            ) {
                a.repo.spaces.setPrivateLocked(!locked)
            },
        )
    }

    private fun buildWorkBar() {
        workBar.removeAllViews()
        val paused = a.repo.spaces.workPaused
        workBar.addView(
            a.text(
                a.getString(if (paused) R.string.work_paused else R.string.work_resumed),
                14f,
                m3.onSurfaceVariant,
                medium = true,
            ),
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        workBar.addView(
            a.iconButton(
                if (paused) "play" else "pause",
                a.getString(R.string.action_work),
                m3.onSurfaceVariant,
            ) {
                a.homeMenus.perform("work")
            },
        )
    }

    private val motion = DrawerMotion(a, this)

    /** A search is under way: a query is typed, a filter scope is set, or the hidden bar is showing for one. */
    private fun searching() = search.text.isNotBlank() || pinned() || barOff && searchBar.visibility == View.VISIBLE

    /**
     * The list area: the grid, or the paged style's pager. The one place the cells are measured, before either measures
     * its rows, from the size and the keyboard's inset of the same pass: on every pass, so a new width re-centres the
     * columns.
     */
    /** The search split that waited for the first row height ([updateSearchSplit]), run once it's measured. */
    private var splitAgain: (() -> Unit)? = null

    private val content: FrameLayout =
        object : FrameLayout(a) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                if (MeasureSpec.getMode(heightSpec) != MeasureSpec.UNSPECIFIED) {
                    val list: View = if (style == DrawerStyle.PAGES) pager else grid
                    val had = cells.rowHeight > 0
                    val baseBottom =
                        if (list === grid) (list.paddingBottom - privateSectionPad).coerceAtLeast(0)
                        else list.paddingBottom
                    val area = MeasureSpec.getSize(heightSpec) - list.paddingTop - baseBottom
                    val column = cells.columnWidth
                    // The frequent row is persistent chrome, not a transient inset like the keyboard: it must not
                    // shrink the rows and the icons below their configured size (#335). Added back before the split;
                    // what doesn't fit scrolls. PAGES keeps its explicit pager height, so it passes none.
                    val chrome =
                        if (style != DrawerStyle.PAGES && frequentRow.visibility == View.VISIBLE)
                            frequentRow.measuredHeight
                        else 0
                    val changed =
                        cells.measure(MeasureSpec.getSize(widthSpec), gridSide, area, keyboard, searching(), chrome)
                    if (cells.columnWidth != column) {
                        grid.lay()
                        peek.lay()
                    }
                    // The pages keep their rows' height whatever the keyboard leaves; this area clips the rest.
                    if (style == DrawerStyle.PAGES && cells.rowHeight > 0)
                        pager.layoutParams.height = rows * cells.rowHeight
                    // Rows on show are laid out again without being bound again, and would keep the old height.
                    if (changed && had && grid.isShown) a.afterLayout(this) { grid.invalidateViews() }
                    if (!had && cells.rowHeight > 0) splitAgain?.let { again -> a.afterLayout(this) { again() } }
                    updateIndexVisibility(area)
                }
                super.onMeasure(widthSpec, heightSpec)
            }
        }

    /** Visible rows in [contentArea], accounting for [frequentRow] reducing viewport height (#335). */
    private fun visibleGridRows(
        contentArea: Int = content.height - grid.paddingTop - (grid.paddingBottom - privateSectionPad).coerceAtLeast(0),
    ) = if (cells.rowHeight > 0 && contentArea > 0) maxOf(1, contentArea / cells.rowHeight) else rows

    /**
     * Hides the A–Z index when every entry fits on one screen, accounting for [frequentRow] reducing visible rows
     * (#335), and on the recency-ordered Recent tab (#166).
     */
    private fun updateIndexVisibility(
        contentArea: Int = content.height - grid.paddingTop - (grid.paddingBottom - privateSectionPad).coerceAtLeast(0),
    ) {
        val visibleRows = visibleGridRows(contentArea)
        val q = search.text.toString().trim()
        index.visibility =
            if (q.isEmpty() && !pinned() && tab != "recent" && entries.size > cols * visibleRows) View.VISIBLE
            else View.GONE
    }

    val root =
        object : LinearLayout(a) {
                // Only a drawer that's fully open and at rest takes a new touch: home's root swallows one while it
                // opens or follows
                // a finger ([touchState]). While it closes the touch goes to home underneath.
                override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                    if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                        if (touchState == HomeShows.HOME) return false
                        // Land the previous swipe before hit testing a touch on the moving grids. Not elsewhere:
                        // landing rebuilds the
                        // chips and frequent row, and the new views aren't laid out yet, so a tap on them would hit
                        // nothing.
                        (grid.parent as? View)?.takeIf { ev.y >= it.top && ev.y < it.bottom }?.let { tabAnim?.end() }
                    }
                    return super.dispatchTouchEvent(ev)
                }
            }
            .apply {
                orientation = LinearLayout.VERTICAL
                // Glass: a tint over the blurred home screen, lighter where Samsung really blurs what's behind.
                background =
                    if (housing) Sheet()
                    else if (glass)
                        android.graphics.drawable.ColorDrawable(a.glassTint(a.viewBlur || a.windowBlur, m3.dark, ownBg))
                    else a.panelBg(a.looks.int("drawerAlpha"), 0f, m3.surface)
                visibility = View.GONE
                setOnDragListener(a.drag.passDrag)
                isClickable = true
                val pad = (16 * a.dp).toInt()
                /** The Private Space section sits inside [content] as a scrollable bottom footer (#149). */
                val sectionParams =
                    FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
                        setMargins((8 * a.dp).toInt(), 0, (8 * a.dp).toInt(), 0)
                    }
                // M3 search bar: a pill with a leading search icon and a trailing menu button. Glass puts it at the
                // bottom,
                // under the thumb; it rides up with the keyboard.
                val bar =
                    LinearLayout(a).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        background =
                            if (barColor != null)
                                // A bar too faint to see keeps a hairline, as home's.
                                a.rounded(
                                    barColor,
                                    (if (housing) 24 else 28) * a.dp,
                                    if (barColor ushr 24 < 40) barInk and 0xFFFFFF or 0x33000000 else 0,
                                    a.dp,
                                )
                            else if (housing) a.well(24 * a.dp, m3.well, m3.dark)
                            else if (glass)
                                a.rounded(
                                    if (m3.dark) 0x1FFFFFFF else 0x8CFFFFFF.toInt(),
                                    28 * a.dp,
                                    if (m3.dark) 0x1AFFFFFF else 0x14000000,
                                    a.dp / 2,
                                )
                            else plainBarBg(false)
                        setPaddingRelative((8 * a.dp).toInt(), 0, (4 * a.dp).toInt(), 0)
                        addView(
                            searchIcon,
                            LinearLayout.LayoutParams((32 * a.dp).toInt(), (40 * a.dp).toInt()).apply {
                                marginEnd = (6 * a.dp).toInt()
                            },
                        )
                        addView(
                            scopeChip,
                            LinearLayout.LayoutParams(-2, -1).apply { marginEnd = (8 * a.dp).toInt() },
                        )
                        // The bar's full height, so the field TalkBack focuses is a 48 dp target too.
                        addView(search, LinearLayout.LayoutParams(0, -1, 1f))
                        clearButton =
                            a.iconButton("close", a.getString(R.string.search_clear), barInk2) {
                                    unpin()
                                    allAppsFor = null
                                    search.text.clear()
                                    refresh()
                                }
                                .apply { visibility = View.GONE }
                        addView(clearButton)
                        micButton =
                            a.iconButton("mic", a.getString(R.string.voice_search), barInk2) {
                                    a.homeMenus.perform("voice")
                                }
                                .apply { visibility = View.GONE }
                        addView(micButton)
                        addView(filterButton)
                        menuButton = a.iconButton("more", a.getString(R.string.more_options), barInk2) { menu() }
                        addView(menuButton)
                        setOnClickListener { focusSearch() }
                        if (barOff) visibility = View.GONE
                    }
                searchBar = bar
                val barParams =
                    LinearLayout.LayoutParams(-1, ((if (bottomBar) 48 else 56) * a.dp).toInt()).apply {
                        setMargins(pad, pad / 2, pad, pad / 2)
                    }
                if (!bottomBar) {
                    addView(bar, barParams)
                    addView(searchPanel.clipboardBar, LinearLayout.LayoutParams(-1, -2))
                    addView(searchPanel.historyBar, LinearLayout.LayoutParams(-1, -2))
                }
                val tabTop = if (bottomBar || bottomControls) pad / 2 else (tabMetrics.topPadDp * a.dp).toInt()
                tabs.setPaddingRelative(
                    pad,
                    (tabTop - tabInsetY).coerceAtLeast(0),
                    pad,
                    ((8 * a.dp).toInt() - tabInsetY).coerceAtLeast(0),
                )
                if (style == DrawerStyle.PAGES) {
                    content.addView(pager)
                    // A typed query's results: a list that scrolls above the keyboard, as Nova's and Launcher3's.
                    grid.visibility = View.GONE
                    content.addView(grid)
                } else {
                    content.addView(peek)
                    content.addView(grid)
                }
                content.addView(
                    empty,
                    FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { setMargins(pad * 2, 0, pad * 2, 0) },
                )
                if (letterIndex) {
                    content.addView(index, FrameLayout.LayoutParams((28 * a.dp).toInt(), -1, Gravity.END))
                    val bubbleSize = (56 * a.dp).toInt()
                    content.addView(
                        letterBubble,
                        FrameLayout.LayoutParams(bubbleSize, bubbleSize, Gravity.TOP or Gravity.END).apply {
                            marginEnd = (40 * a.dp).toInt()
                        },
                    )
                }
                content.addView(privateSection, sectionParams)
                privateSection.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncPrivateSectionFooter() }
                if (bottomControls) {
                    addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
                    addView(searchPanel.appActionBar, LinearLayout.LayoutParams(-1, -2))
                    addView(searchPanel.richScroll, LinearLayout.LayoutParams(-1, 0, 1f))
                }
                // Nova: above the tabs, except horizontal pages, where it sits under them. A divider closes it off.
                if (style != DrawerStyle.PAGES) addView(frequentRow, LinearLayout.LayoutParams(-1, -2))
                addView(tabScroll, LinearLayout.LayoutParams(-1, -2))
                if (style == DrawerStyle.PAGES) addView(frequentRow, LinearLayout.LayoutParams(-1, -2))
                addView(privateBar, LinearLayout.LayoutParams(-1, -2).apply { setMargins(pad, 0, pad / 2, 0) })
                addView(workBar, LinearLayout.LayoutParams(-1, -2).apply { setMargins(pad, 0, pad / 2, 0) })
                if (!bottomControls) {
                    addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
                    addView(searchPanel.appActionBar, LinearLayout.LayoutParams(-1, -2))
                    addView(searchPanel.richScroll, LinearLayout.LayoutParams(-1, 0, 1f))
                }
                if (pageIndicator != null) addView(pageIndicator, LinearLayout.LayoutParams(-1, (18 * a.dp).toInt()))
                addView(searchPanel.engineBar, LinearLayout.LayoutParams(-1, -2))
                if (bottomBar) {
                    addView(searchPanel.historyBar, LinearLayout.LayoutParams(-1, -2))
                    addView(searchPanel.clipboardBar, LinearLayout.LayoutParams(-1, -2))
                    addView(bar, barParams)
                }
                // setProgress fades this sheet and each of its parts. Drawn as overlapping, every faded part would
                // render into its
                // own offscreen buffer (the sheet alone 10 MB at 1080×2340) that the GPU cache then holds for a minute
                // or two.
                forceHasOverlappingRendering(false)
                for (i in 0 until childCount) getChildAt(i).forceHasOverlappingRendering(false)
            }

    val visible
        get() = root.visibility == View.VISIBLE

    internal val closing
        get() = motion.closing

    internal val progress
        get() = motion.progress

    internal val handover
        get() = motion.handover

    /**
     * What home's touch arbiter ([HomeTouch]) sees: home (the drawer gone or closing), the drawer open, or moving under
     * a finger or an animation.
     */
    internal val touchState: HomeShows
        get() =
            when {
                !visible || motion.anim != null && !motion.settlingOpen -> HomeShows.HOME
                motion.progress < 1f || motion.held -> HomeShows.DRAWER_MOVING
                else -> HomeShows.DRAWER
            }

    /**
     * Where a pull down acts in the drawer: the bar, field and frequent row ([PullFrom.BAR]) always close wherever
     * the list is scrolled (#56). With `pullToSearch` on, pulling down in the bottom third of the page opens search
     * ([PullFrom.LIST_SEARCH]) at any scroll position; in the top two-thirds, a scrolled list scrolls back up
     * ([PullFrom.NONE]) and a list already at its top (or paged) closes the drawer ([PullFrom.LIST]). Points in
     * home's root's coordinates.
     */
    internal fun pullFrom(root: HomeRoot, x: Float, y: Float): PullFrom {
        val pullSearch = a.looks.on("pullToSearch")
        return when {
            root.hits(searchBar, x, y) || root.hits(frequentRow, x, y) -> PullFrom.BAR
            searchPanel.richScroll.isShown &&
                root.hits(searchPanel.richScroll, x, y) &&
                !searchPanel.richScroll.canScrollVertically(-1) -> PullFrom.LIST
            // Within the list area: the pager keeps its height under the keyboard and runs past it.
            style == DrawerStyle.PAGES &&
                (root.hits(content, x, y) && pager.isShown || pageIndicator?.let { root.hits(it, x, y) } == true) ->
                drawerListPullTarget(y, root.height.toFloat(), pullSearch, canScrollUp = false, searching = false)
            root.hits(content, x, y) && grid.isShown ->
                drawerListPullTarget(
                    y,
                    root.height.toFloat(),
                    pullSearch,
                    canScrollUp = grid.canScrollVertically(-1),
                    searching = searching(),
                )
            else -> PullFrom.NONE
        }
    }

    /**
     * Lands a settling tab-swipe animation before [HomeTouch] hit-tests a new touch inside the drawer list area (#242).
     * Touches outside [content] (tab chips, frequent row) are left alone so landing doesn't rebuild and drop their tap.
     */
    internal fun prepareTouch(root: HomeRoot, x: Float, y: Float) {
        if (!visible || !root.hits(content, x, y)) return
        tabAnim?.end()
        if (style == DrawerStyle.PAGES && (pager.translationX != 0f || pager.alpha != 1f)) {
            pager.animate().cancel()
            pager.translationX = 0f
            pager.alpha = 1f
        }
    }

    /**
     * Sideways on the list moves the tabs: the list follows the finger with the next or previous tab beside it, as
     * pages do. Kept active when Isolate tabs is on so a sideways swipe cancels GridView's tap instead of launching the
     * app under the finger, while [dragTabs] refuses to switch tabs.
     */
    internal fun tabsAt(root: HomeRoot, x: Float, y: Float) =
        style != DrawerStyle.PAGES && root.hits(content, x, y) && grid.isShown

    internal fun followClose(down: Float, vy: Float, end: Boolean) = motion.followClose(down, vy, end)

    internal fun followTabs(dx: Float, end: Boolean, vx: Float, cancelled: Boolean) {
        if (!cancelled) dragTabs(dx)
        if (end) releaseTabs(dx, vx, cancelled)
    }

    /** Where the housing sheet's top edge sits below the status bar, and the grip area under it. */
    private val sheetGap = 12 * a.dp
    private val gripArea = 28 * a.dp

    /**
     * System insets (ui/Insets.kt): the housing sheet starts below the status bar, over a dimmed home. The keyboard's
     * part of the bottom is kept apart, as the row height must not follow it. On API 30+, a WindowInsetsAnimation
     * callback glides the bottom padding in sync with the keyboard.
     */
    private var imeAnimWired = false
    private var imeAnimCount = 0
    private var restBottom = 0
    private var targetInsets: dev.vulcanlauncher.ui.SystemInsets? = null

    fun applyInsets(s: dev.vulcanlauncher.ui.SystemInsets) {
        targetInsets = s
        restBottom = (s.bottom - s.keyboard).coerceAtLeast(0)
        val topPad = s.top + if (housing) (sheetGap + gripArea).toInt() else 0
        if (!imeAnimWired) {
            imeAnimWired = true
            root.attachImeBottomAnimation(
                restBottom = { restBottom },
                onState = { starting ->
                    imeAnimCount = if (starting) imeAnimCount + 1 else (imeAnimCount - 1).coerceAtLeast(0)
                    if (!starting && imeAnimCount == 0) {
                        val end = targetInsets ?: return@attachImeBottomAnimation
                        val endTop = end.top + if (housing) (sheetGap + gripArea).toInt() else 0
                        keyboard = end.keyboard
                        if (
                            root.paddingLeft != end.left ||
                                root.paddingTop != endTop ||
                                root.paddingRight != end.right ||
                                root.paddingBottom != end.bottom
                        ) {
                            root.setPadding(end.left, endTop, end.right, end.bottom)
                        }
                    }
                },
            ) { bottom ->
                // Keep `keyboard` in lockstep with animated bottom padding so DrawerCells keeps the resting row
                // height throughout IME open/close animations instead of compressing and expanding each frame.
                if (root.paddingBottom != bottom) {
                    keyboard = (bottom - restBottom).coerceAtLeast(0)
                    root.setPadding(root.paddingLeft, root.paddingTop, root.paddingRight, bottom)
                }
            }
        }
        // On API 30+, onApplyWindowInsets reports the *final* IME height before the animation runs; keep the active
        // padding and `keyboard` until onProgress/onEnd advance them so rows never jump or squash during slide-down.
        if (imeAnimCount > 0) {
            if (root.paddingLeft != s.left || root.paddingTop != topPad || root.paddingRight != s.right) {
                root.setPadding(s.left, topPad, s.right, root.paddingBottom)
            }
        } else {
            keyboard = s.keyboard
            if (
                root.paddingLeft != s.left ||
                    root.paddingTop != topPad ||
                    root.paddingRight != s.right ||
                    root.paddingBottom != s.bottom
            ) {
                root.setPadding(s.left, topPad, s.right, s.bottom)
            }
        }
    }

    /**
     * The housing drawer's background: home dimmed behind, a soft shadow above the sheet, then the sheet itself with a
     * machined top edge and a recessed grip.
     */
    private inner class Sheet : android.graphics.drawable.Drawable() {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private var radius = 22 * a.dp
        private var face = a.housingFace(m3.surface, radius, m3.dark)
        private val grip = a.well(3 * a.dp, m3.well, m3.dark)
        private var shadeTop = Float.NaN

        private fun syncCornerRadius() {
            val rPx = root.topCornerRadiusPx() ?: return
            val target = rPx.toFloat().coerceIn(18 * a.dp, 36 * a.dp)
            if (kotlin.math.abs(target - radius) >= 1f) {
                radius = target
                face = a.housingFace(m3.surface, radius, m3.dark)
            }
        }

        override fun draw(c: android.graphics.Canvas) {
            syncCornerRadius()
            val b = bounds
            val top = root.paddingTop - gripArea
            c.drawColor(0x66000000)
            if (top != shadeTop) {
                shadeTop = top
                paint.shader =
                    android.graphics.LinearGradient(
                        0f,
                        top - 20 * a.dp,
                        0f,
                        top + 4 * a.dp,
                        0,
                        0x40000000,
                        android.graphics.Shader.TileMode.CLAMP,
                    )
            }
            c.drawRect(0f, top - 20 * a.dp, b.width().toFloat(), top + radius, paint)
            face.setBounds(b.left, top.toInt(), b.right, (b.bottom + radius).toInt())
            face.draw(c)
            val gw = 36 * a.dp
            grip.setBounds(
                ((b.width() - gw) / 2).toInt(),
                (top + 11 * a.dp).toInt(),
                ((b.width() + gw) / 2).toInt(),
                (top + 16 * a.dp).toInt(),
            )
            grip.draw(c)
        }

        override fun setAlpha(alpha: Int) {}

        override fun setColorFilter(f: android.graphics.ColorFilter?) {}

        @Deprecated("Required override") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    /**
     * The list's layout, shared by the swipe's neighbouring tab so the two line up. The columns are the cells' own
     * (DrawerCells.kt), not GridView's stretch, which kept the width of the first measure (#264).
     */
    private fun GridView.lay() {
        numColumns = cols
        stretchMode = GridView.NO_STRETCH
        horizontalSpacing = 0
        if (cells.columnWidth > 0) columnWidth = cells.columnWidth
        // Grid styles: the row height holds the air between rows.
        verticalSpacing = if (style == DrawerStyle.LIST) (16 * a.dp).toInt() else 0
        val (start, end) = if (cells.columnWidth > 0) cells.startPad to cells.endPad else gridSide to gridSide
        setPaddingRelative(
            start,
            (if (bottomBar) 16 * a.dp else 8 * a.dp).toInt(),
            end,
            (8 * a.dp).toInt() + if (this === grid) privateSectionPad else 0,
        )
        clipToPadding = false
    }

    init {
        if (style == DrawerStyle.PAGES) {
            pager.onScroll = {
                pageIndicator?.position = it.coerceIn(0f, (pager.childCount - 1).coerceAtLeast(0).toFloat())
            }
            // Pages turn as home's do (Nova's drawer scroll effect follows its own; one setting is enough here).
            pager.effect = a.looks.str("scrollEffect")
            pager.onGesture = { gesture ->
                val rtl = root.layoutDirection == View.LAYOUT_DIRECTION_RTL
                val hit =
                    pagedTabSwipe(
                        tabKeys,
                        tab,
                        gesture,
                        rtl,
                        a.looks.on("drawerInfinite"),
                        isolated = isolated,
                    )
                if (hit != null) {
                    val (next, landOnFirst) = hit
                    tab = next
                    pendingPage = if (landOnFirst) 0 else Int.MAX_VALUE
                    root.tick()
                    refresh()
                    val w = pager.width.toFloat()
                    if (w > 0f) {
                        pager.animate().cancel()
                        pager.translationX = if (landOnFirst) w * 0.2f else -w * 0.2f
                        pager.alpha = 0.65f
                        pager.animate().translationX(0f).alpha(1f).setDuration(160).setInterpolator(EASE).start()
                    }
                }
            }
            // Pass touches on the indicator strip to the pager so swipes starting near the bottom turn pages too.
            pageIndicator?.setOnTouchListener { v, e ->
                val at = IntArray(2).also(v::getLocationInWindow)
                val pages = IntArray(2).also(pager::getLocationInWindow)
                val ev =
                    MotionEvent.obtain(e).apply {
                        offsetLocation((at[0] - pages[0]).toFloat(), (at[1] - pages[1]).toFloat())
                    }
                pager.dispatchTouchEvent(ev).also { ev.recycle() }
            }
        }
        peek.apply {
            lay()
            adapter = peekAdapter
            selector = android.graphics.drawable.ColorDrawable(0)
        }
        grid.apply {
            lay()
            // The stock selector is a sharp full-cell rectangle that flashes on a long press; a rounded state layer
            // instead.
            selector = a.pressable(null, 16 * a.dp)
            adapter = this@Drawer.adapter
            setOnScrollListener(
                object : android.widget.AbsListView.OnScrollListener {
                    // As Launcher3: a finger scrolling the list puts the keyboard away (the query stays).
                    override fun onScrollStateChanged(v: android.widget.AbsListView, state: Int) {
                        val wasFlinging = flinging
                        flinging = state == android.widget.AbsListView.OnScrollListener.SCROLL_STATE_FLING
                        index.awake(state != android.widget.AbsListView.OnScrollListener.SCROLL_STATE_IDLE)
                        if (wasFlinging && !flinging && visible && entries.isNotEmpty()) {
                            val first = v.firstVisiblePosition
                            val last = v.lastVisiblePosition
                            val gen = prefetchGen
                            if (scrollDir < 0 && first > 0) prefetchAhead(maxOf(0, first - cols * 3), gen)
                            else if (last >= 0) prefetchAhead(last + 1, gen)
                            else if (first >= 0) prefetchAhead(first + cols * rows, gen)
                        }
                        // Only with the field focused: hiding is a call to the input method, on every scroll that
                        // starts.
                        if (
                            state == android.widget.AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL &&
                                search.hasFocus()
                        )
                            hideKeyboard()
                    }

                    // onScroll comes every frame; the letter changes only with the first row or the list (a new
                    // sections array).
                    var lastFirst = -1
                    var lastSections: Array<String>? = null

                    override fun onScroll(v: android.widget.AbsListView, first: Int, visibleCount: Int, total: Int) {
                        positionPrivateSection()
                        val secs = this@Drawer.adapter.getSections()
                        val moved = first != lastFirst || secs !== lastSections
                        if (moved) index.at = first / maxOf(1, total - visibleCount).toFloat()
                        if (index.dragging || !moved) return
                        if (lastFirst >= 0 && first != lastFirst) scrollDir = if (first > lastFirst) 1 else -1
                        lastFirst = first
                        lastSections = secs
                        index.current = this@Drawer.adapter.getSectionForPosition(first)
                        if (!flinging && visibleCount > 0 && visible) {
                            val gen = prefetchGen
                            if (scrollDir >= 0) prefetchAhead(first + visibleCount, gen)
                            else prefetchAhead(maxOf(0, first - cols * 3), gen)
                        }
                    }
                },
            )
            // The reset from [forgetPosition] or restore after [trimMemory] released hidden views, once laid out (a
            // selection during layout warns).
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                positionPrivateSection()
                if (forgetScroll) {
                    forgetScroll = false
                    restoreScroll = -1
                    // The end the list is stacked from: the paged style's results under a bottom bar start there too.
                    a.afterLayout(v) { setSelection(if (isStackFromBottom) this@Drawer.adapter.count - 1 else 0) }
                } else if (restoreScroll >= 0 && entries.isNotEmpty() && search.text.isEmpty()) {
                    val at = restoreScroll
                    restoreScroll = -1
                    a.afterLayout(v) { scrollToApp(at) }
                }
            }
            setOnItemClickListener { _, v, pos, _ -> this@Drawer.adapter.getItem(pos)?.let { open(it, v) } }
            // Suppress AbsListView's own long-press haptic (which OEM skins like One UI Core skip on ERM-motor
            // devices) and fire LONG_PRESS directly on the item view to match home icons without double-buzzing (#183).
            isHapticFeedbackEnabled = false
            setOnItemLongClickListener { _, v, pos, _ ->
                val e = this@Drawer.adapter.getItem(pos)
                if (e != null && settled && (e is Entry.AppE || e is Entry.FolderE || e is Entry.ShortcutE)) {
                    v.holdBuzz()
                    longPress(e, v)
                }
                true
            }
        }
    }

    /** [forgetPosition] waits for the list's next layout to send it to the top. */
    private var forgetScroll = false
    /**
     * The app to show again ([anchorApp]) once the list is back: after [trimMemory] released hidden drawer views with
     * `rememberPosition` on, or a recreate ([restore]).
     */
    private var restoreScroll = -1
    private var keyboardOnOpen = false
    /**
     * Bumped ONLY when drawer views are rebuilt ([refresh]) or dropped ([trimMemory] with `releaseViews = true`).
     * Closing the drawer does NOT bump [viewGen], so in-flight visible/off-page loads still land on kept views instead
     * of leaving cells stuck on the placeholder when `inputs() == shown` skips [refresh] on the next open.
     */
    @Volatile private var viewGen = 0
    /** Bumped on refresh, close, and memory trims so speculative off-screen prefetches cancel in O(1). */
    @Volatile private var prefetchGen = 0
    /** True during a fast fling; speculative prefetch pauses until the list settles so visible cells stay first. */
    @Volatile private var flinging = false
    /** Last scroll direction (+1 downward, -1 upward) so post-fling and scroll prefetches warm the right end. */
    private var scrollDir = if (stackFromBottom) -1 else 1

    /**
     * The app wholly in view at the end the list is stacked from (top, or bottom with fill from bottom), as an index in
     * [entries]: not a row peeking into the padding (the list doesn't clip to it), nor fill-from-bottom's blank lead
     * cells, whose number changes with the columns. [scrollToApp] puts it back at that end.
     */
    private fun anchorApp(): Int {
        val n = grid.childCount
        val i =
            if (grid.isStackFromBottom)
                (n - 1 downTo 0).firstOrNull { grid.getChildAt(it).bottom <= grid.height - grid.paddingBottom }
            else (0 until n).firstOrNull { grid.getChildAt(it).top >= grid.paddingTop }
        return maxOf(0, grid.firstVisiblePosition + (i ?: 0) - adapter.lead)
    }

    /** A selection in touch mode lays its row out at the end the list is stacked from: where [anchorApp] was. */
    private fun scrollToApp(app: Int) {
        grid.setSelection((adapter.lead + app).coerceIn(0, maxOf(0, adapter.count - 1)))
    }

    /**
     * 'Remember tab and scroll position' off: back to the home tab, and the list to the top (or the bottom,
     * one-handed). The scroll waits for a layout: a rebuild's data change lays the list out at its old place first and
     * a selection set before that is dropped, which is how a launch (the launch count changed) kept the old position
     * (#111).
     */
    private fun forgetPosition() {
        tab = defaultTab
        resetTab = true
        if (style == DrawerStyle.PAGES) {
            pager.snapTo(0, animate = false)
            pageIndicator?.position = 0f
        }
        forgetScroll = true
        grid.requestLayout()
    }

    /** Clears search and resets position, ready to open. */
    internal fun prepare() {
        // Not while it's open and at rest; a close still animating is fair game, so the next open lands at the top.
        if (visible && motion.progress >= 1f) return
        // A close cut short by this open never reached gone(): what it resets (including guarded search clear) is
        // reset here without triggering a duplicate refresh via TextWatcher.
        closed(release = false)
        if (!a.looks.on("rememberPosition")) forgetPosition()
        if (inputs() != shown) refresh()
        if (badgesStale) {
            badgesStale = false
            drawBadges()
        }
    }

    internal fun opened() {
        val hasKeyboardRoom = a.resources.configuration.screenHeightDp >= 480
        if (keyboardOnOpen || (a.looks.on("showKeyboard") && hasKeyboardRoom)) focusSearch()
        keyboardOnOpen = false
    }

    fun pull(up: Float, vy: Float, end: Boolean) = motion.pull(up, vy, end)

    fun show(keyboard: Boolean) {
        prepare()
        keyboardOnOpen = keyboard
        motion.settle(open = true)
    }

    /** Opens the drawer directly onto [targetTab] (e.g. `PRIVATE_TAB` from a gesture or action shortcut, #149). */
    fun showTab(targetTab: String) {
        restoreScroll = -1
        tab = targetTab
        resetTab = false
        search.setText("")
        prepare()
        if (tab != targetTab) {
            tab = targetTab
            resetTab = false
            refresh()
        }
        keyboardOnOpen = false
        motion.settle(open = true)
    }

    /**
     * Opens the drawer where Private Space is: its tab, or the All apps list whose last row the section sits under
     * (#149), brought into view so the space's Unlock or its apps are what the user lands on.
     */
    fun showPrivate() {
        if (!privateSectionShown()) return showTab(PRIVATE_TAB)
        showTab(homeTab)
        val gen = viewGen
        a.afterLayout(grid) { if (viewGen == gen) grid.setSelection(maxOf(0, adapter.count - 1)) }
    }

    /** Opens with [text] searched: what a speech-to-text app heard for the mic (#128). */
    fun searchFor(text: String) {
        restoreScroll = -1
        show(false)
        if (barOff) searchBar.visibility = View.VISIBLE
        // Text handed in from another app is a new search: a filter left pinned from the last one doesn't carry over.
        unpin()
        search.setText(text)
        search.setSelection(search.text.length)
    }

    /**
     * What a recreate (a rotation, a dark-mode switch) keeps of the open drawer, for [restore]: nothing once closing.
     */
    fun save(out: Bundle) {
        if (!visible || closing) return
        val text = search.text.toString()
        val at = if (style == DrawerStyle.PAGES) pager.current else anchorApp()
        out.putBundle(
            "drawer",
            Bundle().apply {
                putString("tab", tab)
                putString("search", text)
                putString("scope", explicitScope.key)
                putString("engine", explicitEngine?.id.orEmpty())
                putInt("scroll", at)
            },
        )
    }

    /** Opens the drawer [save] kept, at once, on its tab, search and scroll; the keyboard stays down. */
    fun restore(state: Bundle) {
        tab = state.getString("tab").orEmpty()
        resetTab = false
        val text = state.getString("search").orEmpty()
        explicitScope = SearchScope.of(state.getString("scope"))
        val engineId = state.getString("engine").orEmpty()
        explicitEngine =
            if (engineId.isNotEmpty()) a.store.searchConfig().allEngines().firstOrNull { it.id == engineId } else null
        val at = state.getInt("scroll", -1)
        // Applied once the apps are in: a refresh before that leaves the list empty.
        if (style == DrawerStyle.PAGES) pendingPage = at.takeIf { it >= 0 }
        else if (text.isEmpty() && !pinned()) restoreScroll = at
        if (text.isNotEmpty() || pinned()) {
            if (barOff) searchBar.visibility = View.VISIBLE
            clearing = true
            try {
                search.setText(text)
                search.setSelection(search.text.length)
            } finally {
                clearing = false
            }
        }
        refresh()
        motion.openNow()
    }

    /** Puts the keyboard away and takes the focus off search, as Launcher3's ExtendedEditText.hideKeyboard. */
    internal fun hideKeyboard() {
        a.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(search.windowToken, 0)
        search.clearFocus()
    }

    /** What every close resets, a pull down included: called from [DrawerMotion.gone]. */
    internal fun closed(release: Boolean = true) {
        prefetchGen++
        flinging = false
        // Nothing shows them, and each face holds its folder's preview icons: let them go with the drawer.
        folderFaces.clear()
        shortcutFaces.clear()
        found?.forget()
        lastAsyncHits = emptyList()
        lastAsyncPeople = emptyList()
        letterBubble.visibility = View.GONE
        showHidden = false
        unpin()
        allAppsFor = null
        lastParsed = null
        lastAnswers = emptyList()
        searchPanel.clear()
        updateSearchSplit(searching = false, hasApps = true, hasRich = false, expandedApps = false)
        // Here, once it's gone, not as the close starts: that rebuilt the list on the close's first frame, and the
        // results swapped to the tab's apps while the sheet faded. Clearing silently avoids a full refresh while GONE.
        if (search.text.isNotEmpty()) {
            clearing = true
            try {
                search.text.clear()
            } finally {
                clearing = false
            }
            shown = null
        }
        updateBarChrome()
        if (release) {
            // Release transient drawer search/tab caches when closed back to idle home; keep the icon cache warm so
            // reopening doesn't decode on the UI thread (only onTrimMemory's real memory pressure evicts icons).
            trimMemory()
        }
        // The focus goes before the text does on the way out, so the focus listener leaves the bar showing.
        if (barOff) searchBar.visibility = View.GONE
    }

    /**
     * Drops transient drawer caches and secondary peek grid entries when hidden or under memory pressure. With
     * [releaseViews], also clears the hidden grid/pager/frequent views so their `IconView`s don't pin drawer
     * `AHardwareBuffer` icons in GPU memory while home is in the background. Returns true if views or entries were
     * released.
     */
    fun trimMemory(releaseViews: Boolean = false): Boolean {
        var released = false
        found?.forget()
        if (peekEntries.isNotEmpty() || (releaseViews && peek.adapter != null)) {
            peekEntries = emptyList()
            peekTab = null
            // Detaching the adapter clears AbsListView's RecycleBin scrap views so hidden IconViews don't pin icons.
            if (releaseViews) peek.adapter = null else peekAdapter.notifyDataSetChanged()
            released = true
        }
        if (releaseViews && !visible) {
            viewGen++
            prefetchGen++
            flinging = false
            if (entries.isNotEmpty() && !forgetScroll && a.looks.on("rememberPosition")) {
                restoreScroll = anchorApp()
            }
            if (entries.isNotEmpty() || grid.adapter != null) {
                entries = emptyList()
                grid.adapter = null
                released = true
            }
            if (pager.childCount > 0) {
                pager.animate().cancel()
                pager.translationX = 0f
                pager.alpha = 1f
                pager.removeAllViews()
                released = true
            }
            if (frequentRow.childCount > 0) {
                frequentRow.removeAllViews()
                lastFrequentKeys = null
                released = true
            }
            if (privateSection.childCount > 0) {
                privateSection.removeAllViews()
                lastSectionKeys = null
                released = true
            }
            if (tabs.childCount > 0) {
                tabs.removeAllViews()
                released = true
            }
            cachedBaseInputs = null
            cachedLists = null
            folderFaces.clear()
            shortcutFaces.clear()
            bound.clear()
            shown = null
        }
        return released
    }

    /** [animate] false for a drag leaving the drawer: it must be out of the way at once. */
    fun hide(animate: Boolean = true) {
        if (!visible) return
        a.homeMenus.closeMenu()
        pager.animate().cancel()
        pager.translationX = 0f
        pager.alpha = 1f
        keyboardOnOpen = false // an open with the keyboard that's cancelled mid-way never reaches opened()
        hideKeyboard()
        if (animate) motion.settle(open = false)
        else {
            motion.stop()
            motion.gone()
        }
    }

    fun groups() = a.store.groups()

    /** What [Lists] reads; unchanged while typing search or switching tabs, so neither re-sorts or re-parses JSON. */
    private fun baseInputs() =
        listOf(
            // Apps, profiles, hidden apps, custom names and icons, the date (docs/ARCHITECTURE.md, Caches).
            a.repo.version,
            a.repo.apps,
            dev.vulcanlauncher.model.Store.dataRevision.get(),
            usage(),
            dev.vulcanlauncher.model.Store.looksRevision.get(),
            a.repo.spaces.privateUser,
            a.repo.spaces.privateLocked,
            showHidden,
        )

    /** What [refresh] reads; when it's unchanged, opening the drawer reuses what's already built. */
    private fun inputs() = baseInputs() + listOf(tab, search.text.toString(), explicitScope, explicitEngine?.id)

    /**
     * Launch counts matter to the most-used order, frequent row, and Recent tab (#166); otherwise every launch rebuilt
     * the drawer on its next pull.
     */
    private var typedForward = false
    private var lastActionKey: String? = null
    private var lastActionHidden = false
    private var lastActionShortcutCount = -1

    private fun usage(): Any? {
        if (a.looks.drawerOrdering().sort == DrawerSort.USED || a.looks.str("frequent") != "off" || a.store.recentTab) {
            return a.store.usageState
        }
        val cfg = a.store.searchConfig()
        return if (cfg.usageRanking || cfg.learnHabits) a.store.usageState else null
    }

    private var shown: List<Any?>? = null
    private var cachedBaseInputs: List<Any?>? = null
    private var cachedLists: Lists? = null

    /**
     * What the drawer shows, read fresh: each tab's list from [drawerList] (the one owner of the order), the groups
     * shown, and the tab the drawer opens on. [refresh] and the Folders page's preview both build from it.
     */
    private inner class Lists(val hidden: Set<String>, val launches: org.json.JSONObject) {
        // Lazily built tabs and search results must use the same keys as their sort facts, even after a profile change.
        private val snapshot = a.repo.apps
        private val o = a.looks.drawerOrdering()
        private val spaces = a.repo.spaces
        private val unlisted =
            snapshot.values.filterNot { spaces.shows(it, Surface.DRAWER, hidden, showHidden) }.map { it.key }.toSet()
        private val order = a.store.strings("drawerOrder").toList()
        // Each label once: a comparator's selector runs on every comparison. Skip firstInstallTime unless sorting by
        // install date (avoids one PackageManager binder call per app).
        private val facts =
            (o.sort == DrawerSort.INSTALLED).let { byInstall ->
                snapshot.values.associate {
                    it.key to
                        SortKey(
                            a.repo.label(it),
                            if (byInstall) it.info.firstInstallTime else 0L,
                            launches.optInt(it.key),
                        )
                }
            }
        /** Every group parsed once per Lists (including hidden tabs, so Work keeps its slot). */
        val allGroups: List<Group> = this@Drawer.groups()
        // Hidden tabs aren't in the drawer at all; their apps are back in All apps.
        val groups = allGroups.filterNot { it.type == GroupType.TAB && it.hidden }
        private val work = snapshot.values.filter { spaces.isWork(it) }.map { it.key }.toSet()
        val workTab = a.workTabShown() && work.isNotEmpty()
        private val private = snapshot.values.filter { spaces.isPrivate(it) }.map { it.key }.toSet()
        val privateTab = spaces.privateTabShown
        /** The built-in Recent tab (#166): off unless the user turned it on in Settings › App drawer › Tabs. */
        val recentTab = a.store.recentTab
        private val recentLimit = a.store.recentTabLimit
        private val recents = if (recentTab) a.store.recentLaunches() else emptyMap()
        private val installed = snapshot.keys
        val allShown = !a.store.data.getBoolean(ALL_HIDDEN, false) || groups.none { it.type == GroupType.TAB }
        // All apps can be hidden while there's a tab to show instead; unassigned folders then show on that tab.
        val homeTab = if (allShown) "" else groups.firstOrNull { it.type == GroupType.TAB }?.name ?: ""
        private val keepInAll = a.looks.on("keepInAll")
        private val keys = snapshot.keys.toList()
        /** Visible movable tabs in bar sequence (#261), without the context-dependent Private Space tab. */
        private val baseTabOrder: List<String> by
            lazy(LazyThreadSafetyMode.NONE) {
                val hiddenTabs = allGroups.filter { it.type == GroupType.TAB && it.hidden }.mapTo(HashSet()) { it.name }
                dev.vulcanlauncher.model.drawerVisibleTabs(
                    allUserTabs = allGroups.filter { it.type == GroupType.TAB }.map { it.name },
                    hiddenUserTabs = hiddenTabs,
                    allAt = a.store.data.allAt(),
                    workAt = a.store.data.workAt(),
                    allShown = allShown,
                    workShown = workTab,
                    recentShown = recentTab,
                    privateInBar = false,
                )
            }

        /** Full visible tab order in bar sequence for [currentTab]: movable tabs (#261) + Private Space when shown. */
        fun tabOrder(currentTab: String): List<String> =
            if (privateTabInBar(privateTab, privateAtBottom, allShown, currentTab)) baseTabOrder + PRIVATE_TAB
            else baseTabOrder

        /** First visible tab in the bar: opened by default when the drawer opens (#261). */
        val defaultTab: String
            get() = tabOrder(homeTab).firstOrNull() ?: homeTab

        val frequentList: List<App> by
            lazy(LazyThreadSafetyMode.NONE) {
                if (a.looks.str("frequent") == "off") emptyList()
                else
                    frequentApps(
                            a.store.strings("favourites").toList(),
                            snapshot.keys.associateWith { launches.optInt(it) },
                            { k -> a.repo.app(k)?.let { spaces.shows(it, Surface.SUGGEST, hidden) } == true },
                            gridCols,
                            a.store.unsuggested(),
                        )
                        .mapNotNull { a.repo.app(it) }
            }
        /** The shortcuts used most, for Apps and shortcuts: a few spare, for any its app no longer offers. */
        val shortcutList: List<String> by
            lazy(LazyThreadSafetyMode.NONE) {
                if (a.looks.str("frequent") != "shortcuts") emptyList()
                else
                    frequentShortcuts(
                            launches
                                .keys()
                                .asSequence()
                                .filter { it.startsWith("shortcut:") }
                                .associateWith {
                                    launches.optInt(it)
                                },
                            { pkg, user ->
                                snapshot.values.any {
                                    it.pkg == pkg && it.serial == user && spaces.shows(it, Surface.SUGGEST, hidden)
                                }
                            },
                            a.store.unsuggested(),
                        )
                        .take(6)
            }

        /** Every app in All apps' order, hidden ones too: search breaks ties by it. */
        val ordered: List<App> by
            lazy(LazyThreadSafetyMode.NONE) {
                val ranks = drawerRanks(groups, "", order)
                drawerList(snapshot.values.map { it to ranked(it.key, ranks) }, emptyList(), o)
            }

        /** The drawer's own shortcuts (#243), each with its name, as the tab the drawer opens on shows them. */
        val shortcuts: List<Pair<Item, String>> by
            lazy(LazyThreadSafetyMode.NONE) {
                a.store.drawerShortcuts().map { it to a.drawerShortcutLabel(it) }
            }

        /**
         * Searchable apps and drawer shortcuts, with pre-normalized [searchForm] names computed once when typing
         * starts: a shortcut is named and found as the apps beside it are.
         */
        val searchable: List<DrawerSearchable> by
            lazy(LazyThreadSafetyMode.NONE) {
                val reveal = showHidden || a.looks.on("hiddenSearch")
                drawerSearchables(
                    ordered
                        .filter { spaces.shows(it, Surface.SEARCH, hidden, reveal) }
                        .map { it.key to (facts[it.key]?.label ?: a.repo.label(it)) },
                    shortcuts,
                )
            }

        /** (pkg, user) pairs of the apps visible in search, cached once for shortcut filtering. */
        val shownInSearch: Set<Pair<String, android.os.UserHandle>> by
            lazy(LazyThreadSafetyMode.NONE) {
                searchable.mapNotNullTo(HashSet(searchable.size)) { s ->
                    a.repo.apps[s.key]?.let { it.pkg to it.info.user }
                }
            }

        val searchConfig: SearchConfig by lazy(LazyThreadSafetyMode.NONE) { a.store.searchConfig() }
        val nicknames by lazy(LazyThreadSafetyMode.NONE) { a.store.nicknames() }

        val nicknamesByApp: Map<String, List<String>> by
            lazy(LazyThreadSafetyMode.NONE) {
                nicknames
                    .filter { it.kind == "app" }
                    .associate { it.target to it.nicknames.map(::searchForm).filter(String::isNotEmpty) }
            }

        private val recencyByApp: Map<String, Int> by
            lazy(LazyThreadSafetyMode.NONE) {
                val recent = a.store.searchHistory().filter { it.kind == "app" }
                recent.mapIndexed { idx, entry -> entry.value to (recent.size - idx) }.toMap()
            }

        private val searchRecents: Map<String, Long> by
            lazy(LazyThreadSafetyMode.NONE) { if (recentTab) recents else a.store.recentLaunches() }

        private val habitsByQuery: Map<String, Map<String, Int>> by
            lazy(LazyThreadSafetyMode.NONE) { indexHabitsByQuery(a.store.searchHabits()) }

        fun launchCount(key: String): Int = facts[key]?.launches ?: launches.optInt(key)

        fun lastOpenedMs(key: String): Long = searchRecents[key] ?: 0L

        fun recencyRank(key: String): Int = recencyByApp[key] ?: 0

        fun habitCounts(normalizedQuery: String): Map<String, Int> = habitsByQuery[normalizedQuery].orEmpty()

        private fun ranked(k: String, ranks: Map<String, Int>) =
            facts[k]?.let { SortKey(it.label, it.installed, it.launches, ranks[k] ?: Int.MAX_VALUE) }
                ?: SortKey("", 0L, 0, ranks[k] ?: Int.MAX_VALUE)

        // Each tab sorted once: a tab swipe asks for the next tab's list mid-gesture. Lists is cached while inputs
        // stay.
        private val built = HashMap<String, List<Entry>>()

        /** Tab [t]'s apps, and on the home tab the folders, in the drawer's order. */
        fun of(t: String): List<Entry> = built.getOrPut(t) { build(t) }

        private fun build(t: String): List<Entry> {
            // Recent keeps its own order, most recently opened first: no sort by name, no folders (#166).
            if (t == "recent")
                return recentTabApps(recents, installed, unlisted, private, recentLimit).mapNotNull { k ->
                    snapshot[k]?.let { Entry.AppE(it) }
                }
            val ranks = drawerRanks(groups, t, order)
            val apps: List<Pair<Entry, SortKey>> =
                tabApps(keys, groups, t, unlisted, keepInAll, work, workTab, private, homeTab).mapNotNull { k ->
                    snapshot[k]?.let { Entry.AppE(it) to ranked(k, ranks) }
                }
            // The drawer's own shortcuts sit with the apps, on the tab that shows them all (#243).
            val shortcuts: List<Pair<Entry, SortKey>> =
                if (t == homeTab)
                    this@Lists.shortcuts.map { (item, label) ->
                        Entry.ShortcutE(item, label) to
                            drawerShortcutSortKey(label, launches.optInt(drawerShortcutKey(item)))
                    }
                else emptyList()
            val visibleTabs = baseTabOrder.filter { it.isNotEmpty() && it != PRIVATE_TAB && it != "recent" }.toSet()
            val folders =
                if (t == "private") emptyList()
                else
                    tabFolders(groups, t, homeTab, visibleTabs).map { g ->
                        val members = g.apps.filter { it !in unlisted }.mapNotNull { facts[it] }
                        Entry.FolderE(g) to
                            folderSortKey(g.name, members, ranks[folderOrderKey(g.name)] ?: Int.MAX_VALUE)
                    }
            return drawerListWithShortcuts(apps, shortcuts, folders, o)
        }
    }

    /** The home tab's list as the drawer would show it now, for the Folders page's preview. */
    internal fun homeList() = Lists(a.repo.spaces.hidden, a.launches()).let { it.of(it.homeTab) }

    private fun orderKeys(list: List<Entry>, withApps: Boolean) = list.mapNotNull {
        when (it) {
            is Entry.AppE -> it.app.key
            is Entry.FolderE -> if (withApps) folderOrderKey(it.group.name) else null
            else -> null
        }
    }

    /** Keys of tab [t] in the drawer's current order, including folders on the home tab when sorted with apps. */
    internal fun tabOrderKeys(t: String): List<String> =
        Lists(a.repo.spaces.hidden, a.launches()).let { lists ->
            orderKeys(lists.of(t), a.looks.drawerOrdering().place == FolderPlace.WITH_APPS)
        }

    /** The drawer entry of a searchable: its app, or its drawer shortcut (#243). */
    private fun DrawerSearchable.toEntry(): Entry? =
        item?.let { Entry.ShortcutE(it, label) } ?: a.repo.apps[key]?.let { Entry.AppE(it) }

    private fun contactsReady() = a.looks.on("contactSearch") && a.granted(android.Manifest.permission.READ_CONTACTS)

    private fun calendarReady() = a.looks.on("calendarSearch") && a.granted(android.Manifest.permission.READ_CALENDAR)

    private fun scopeName(scope: SearchScope): String =
        a.getString(
            when (scope) {
                SearchScope.ALL -> R.string.search_scope_all
                SearchScope.APPS -> R.string.search_scope_apps
                SearchScope.CONTACTS -> R.string.search_scope_contacts
                SearchScope.SETTINGS -> R.string.search_scope_settings
                SearchScope.CALENDAR -> R.string.search_scope_calendar
                SearchScope.BOOKMARKS -> R.string.search_scope_bookmarks
                SearchScope.NOTES -> R.string.search_scope_notes
                SearchScope.SHORTCUTS -> R.string.search_scope_shortcuts
                SearchScope.WORLD_CLOCK -> R.string.search_scope_clock
            },
        )

    private fun showScopeMenu() {
        val scopes =
            listOf(
                SearchScope.ALL to "search",
                SearchScope.APPS to "apps",
                SearchScope.CONTACTS to "person",
                SearchScope.SETTINGS to "settings",
                SearchScope.CALENDAR to "calendar",
                SearchScope.BOOKMARKS to "bookmark",
                SearchScope.NOTES to "note",
                SearchScope.SHORTCUTS to "bolt",
                SearchScope.WORLD_CLOCK to "clock",
            )
        a.homeMenus.showMenu(a.homeMenus.screenRect(filterButton), narrow = true) {
            for ((scope, sym) in scopes) {
                val selected = explicitScope == scope
                addView(
                    a.listItem(
                        a.symbol(if (selected) "check" else sym, if (selected) m3.signalInk else m3.onSurfaceVariant),
                        scopeName(scope),
                        dense = true,
                    ) {
                        a.homeMenus.closeMenu()
                        explicitScope = scope
                        explicitEngine = null
                        allAppsFor = null
                        focusSearch()
                        refresh()
                    },
                )
            }
        }
    }

    private fun clearScope() {
        val parsed = lastParsed
        if (pinned()) {
            unpin()
        } else if (parsed?.aliasUsed != null) {
            // Strip alias token from search text while preserving the actual query.
            clearing = true
            try {
                search.setText(parsed.query)
                search.setSelection(parsed.query.length)
            } finally {
                clearing = false
            }
        }
        allAppsFor = null
        refresh()
    }

    /** Whether a section's alias ("c ", "n ") is live: its search is on. A filter picked from the menu works anyway. */
    private fun sectionOn(scope: SearchScope, config: dev.vulcanlauncher.model.SearchConfig) =
        when (scope) {
            SearchScope.CONTACTS -> contactsReady()
            SearchScope.CALENDAR -> calendarReady()
            SearchScope.BOOKMARKS -> config.searchBookmarks
            SearchScope.NOTES -> config.searchNotes
            SearchScope.SETTINGS -> a.looks.on("searchSettings")
            SearchScope.SHORTCUTS -> a.looks.on("searchShortcuts")
            SearchScope.WORLD_CLOCK -> a.looks.on("quickAnswers")
            else -> true
        }

    private fun updateBarChrome(parsed: ParsedQuery? = lastParsed) {
        val hasText = search.text.isNotEmpty()
        val hasScope = pinned() || parsed?.aliasUsed != null
        val live = search.hasFocus()
        val chipName =
            when {
                explicitEngine != null -> explicitEngine!!.name
                explicitScope != SearchScope.ALL -> scopeName(explicitScope)
                parsed?.engine != null -> parsed.engine.name
                parsed != null && parsed.scope != SearchScope.ALL -> scopeName(parsed.scope)
                else -> null
            }
        // One × at a time: the chip's while a filter shows, else the field's once something's typed.
        clearButton.visibility = if (hasText && chipName == null) View.VISIBLE else View.GONE
        micButton.visibility = if (!hasText && !hasScope && live) View.VISIBLE else View.GONE
        filterButton.visibility = if (live || hasText || hasScope) View.VISIBLE else View.GONE
        menuButton.visibility = if (!hasText && !hasScope && !live) View.VISIBLE else View.GONE
        if (chipName != null) {
            scopeChip.text = chipName
            scopeChip.contentDescription = a.getString(R.string.search_clear_filter, chipName)
            scopeChip.visibility = View.VISIBLE
            searchIcon.visibility = View.GONE
        } else {
            scopeChip.visibility = View.GONE
            searchIcon.visibility = View.VISIBLE
        }
        // The empty field names what a pinned filter searches: "Search YouTube", "Search Notes".
        val pinnedName = explicitEngine?.name ?: explicitScope.takeIf { it != SearchScope.ALL }?.let(::scopeName)
        search.hint =
            if (pinnedName != null) a.getString(R.string.search_scope_hint, pinnedName)
            else if (live) a.getString(R.string.search_hint_live) else a.getString(R.string.search_apps)
    }

    /**
     * A section or engine alias typed at the start ("c mom", "yt lo-fi", "n ") moves into the chip, so the field holds
     * only the query and the alias isn't shown twice. A suffix alias ("lo-fi yt") stays typed: it's chosen late.
     */
    private fun pinTypedAlias(raw: String) {
        val p = lastParsed ?: return
        val alias = p.aliasUsed ?: return
        val head = raw.trimStart().lowercase()
        val colon = head.startsWith("$alias:")
        if (!colon && !head.startsWith("$alias ")) return
        // "c " alone could still become an app's name ("C Calc"): wait until the next word rules that out.
        if (!colon && p.query.isEmpty() && cachedLists?.searchable.orEmpty().any { it.form.startsWith("$alias ") })
            return
        if (p.engine != null) explicitEngine = p.engine
        else if (p.scope != SearchScope.ALL) explicitScope = p.scope else return
        clearing = true
        try {
            search.setText(p.query)
            search.setSelection(p.query.length)
        } finally {
            clearing = false
        }
        refresh()
    }

    private fun updateHistoryStrip() {
        updateClipboardStrip()
        if (search.text.isNotEmpty() || pinned() || !search.hasFocus()) {
            searchPanel.historyBar.visibility = View.GONE
            return
        }
        val config = a.store.searchConfig()
        val history = a.store.searchHistory()
        searchPanel.renderHistoryBar(
            config = config,
            entries = history,
            onSelect = { entry ->
                searcher().openHistoryEntry(entry) { q ->
                    search.setText(q)
                    search.setSelection(search.text.length)
                }
            },
            onRemove = { entry ->
                val remaining = a.store.searchHistory().filterNot { it == entry }
                a.store.saveSearchHistory(remaining)
                updateHistoryStrip()
            },
            onClearAll = {
                a.store.clearSearchHistory()
                a.toast(R.string.search_history_cleared)
                updateHistoryStrip()
            },
        )
    }

    private fun updateClipboardStrip() {
        if (
            !visible ||
                !a.store.searchConfig().clipboardSuggest ||
                !a.looks.on("quickAnswers") ||
                search.text.isNotEmpty() ||
                pinned()
        ) {
            searchPanel.clipboardBar.visibility = View.GONE
            return
        }
        val clipText = readSafeClipboardText()
        if (clipText == null || clipText.hashCode() == dismissedClipHash) {
            searchPanel.clipboardBar.visibility = View.GONE
            return
        }
        val hit = dev.vulcanlauncher.model.classifyClipboard(clipText)
        if (hit == null) {
            searchPanel.clipboardBar.visibility = View.GONE
            return
        }
        val copyResult: (String) -> Unit = { value -> searcher().copyText(value) }
        val inspectInSearch: (String) -> Unit = { raw ->
            search.setText(raw)
            search.setSelection(search.text.length)
            search.requestFocus()
        }
        searchPanel.renderClipboardBar(
            hit = hit,
            onPrimary = { h ->
                when (h) {
                    is dev.vulcanlauncher.model.ClipboardHit.ColorHit -> copyResult(h.preview.hex)
                    is dev.vulcanlauncher.model.ClipboardHit.UrlHit -> {
                        runCatching {
                            a.startActivity(
                                android.content
                                    .Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse(h.url),
                                    )
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                            .onFailure { a.toast(R.string.no_app_handles) }
                    }
                    is dev.vulcanlauncher.model.ClipboardHit.PhoneHit -> {
                        runCatching {
                            a.startActivity(
                                android.content
                                    .Intent(
                                        android.content.Intent.ACTION_DIAL,
                                        android.net.Uri.parse("tel:${h.number}"),
                                    )
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                            .onFailure { a.toast(R.string.no_app_handles) }
                    }
                    is dev.vulcanlauncher.model.ClipboardHit.UnitHit -> copyResult(h.conversion)
                    is dev.vulcanlauncher.model.ClipboardHit.CalcHit -> copyResult(h.result)
                    is dev.vulcanlauncher.model.ClipboardHit.DateHit -> copyResult(h.result.copyValue)
                    is dev.vulcanlauncher.model.ClipboardHit.ClockHit ->
                        copyResult("${h.result.city}: ${h.result.timeText}")
                }
            },
            onSecondary = { h ->
                when (h) {
                    is dev.vulcanlauncher.model.ClipboardHit.UrlHit ->
                        searcher().showBookmarkEditor(null, prefill = h.url) { refresh() }
                    is dev.vulcanlauncher.model.ClipboardHit.PhoneHit -> {
                        runCatching {
                            a.startActivity(
                                android.content
                                    .Intent(
                                        android.content.Intent.ACTION_SENDTO,
                                        android.net.Uri.parse("smsto:${h.number}"),
                                    )
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                            .onFailure { a.toast(R.string.no_app_handles) }
                    }
                    else -> inspectInSearch(h.rawText)
                }
            },
            onDismiss = {
                dismissedClipHash = clipText.hashCode()
                searchPanel.clipboardBar.visibility = View.GONE
            },
        )
    }

    private fun readSafeClipboardText(): String? = runCatching {
        val cm = a.getSystemService(android.content.ClipboardManager::class.java) ?: return@runCatching null
        if (!cm.hasPrimaryClip()) {
            clipStamp = -1L
            clipCache = null
            return@runCatching null
        }
        val desc =
            cm.primaryClipDescription
                ?: run {
                    clipStamp = -1L
                    clipCache = null
                    return@runCatching null
                }
        if (
            android.os.Build.VERSION.SDK_INT >= 33 &&
                desc.extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        ) {
            clipStamp = desc.timestamp
            clipCache = null
            return@runCatching null
        }
        // Reading the clip makes Android 12+ say "Vulcan pasted from your clipboard": read each copy once, not on every
        // drawer opening. The description, which carries the copy's time, is read without that notice.
        if (desc.timestamp > 0L && desc.timestamp == clipStamp) return@runCatching clipCache
        clipStamp = desc.timestamp
        clipCache = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(a)?.toString()
        clipCache
    }
        .getOrNull()

    /** The last clip read and its copy time ([readSafeClipboardText]). */
    private var clipStamp = -1L
    private var clipCache: String? = null

    private fun primaryEngineId(): String {
        val cur = a.looks.str("searchEngine")
        return if (cur in SEARCH_ENGINES && cur != "browser") cur else "google"
    }

    /**
     * Keeps [content] (`grid`) at exact [DrawerCells.rowHeight] while giving [searchPanel.richScroll] the remaining
     * vertical area whenever rich results exist, and collapses [content] cleanly when only rich results matched.
     */
    private fun buildAppActionPills(
        s: DrawerSearch,
        app: App,
        shortcutPills: List<QuickActionPill>,
    ): List<QuickActionPill> {
        val hidden = app.key in a.repo.spaces.hidden
        val actionPills = mutableListOf<QuickActionPill>()
        actionPills +=
            QuickActionPill(a.getString(R.string.app_info), a.symbol("info", m3.onSurfaceVariant, 16f)) {
                s.openAppInfo(app)
            }
        actionPills +=
            QuickActionPill(
                a.getString(if (hidden) R.string.unhide else R.string.hide),
                a.symbol(if (hidden) "show" else "hide", m3.onSurfaceVariant, 16f),
            ) {
                s.toggleAppHidden(app.key)
            }
        if (!s.isSystemApp(app)) {
            actionPills +=
                QuickActionPill(
                    a.getString(R.string.uninstall),
                    a.symbol("delete", m3.signal, 16f),
                    danger = true,
                ) {
                    a.uninstall(app)
                }
        }
        return shortcutPills + actionPills
    }

    private fun renderAppActionsIfNeeded(s: DrawerSearch, app: App?, shortcutPills: List<QuickActionPill>) {
        if (app == null) {
            if (lastActionKey != null) {
                lastActionKey = null
                lastActionShortcutCount = -1
                searchPanel.renderAppActionBar("", emptyList())
            }
            return
        }
        val hidden = app.key in a.repo.spaces.hidden
        if (
            app.key == lastActionKey &&
                hidden == lastActionHidden &&
                shortcutPills.size == lastActionShortcutCount
        ) {
            return
        }
        lastActionKey = app.key
        lastActionHidden = hidden
        lastActionShortcutCount = shortcutPills.size
        searchPanel.renderAppActionBar(a.repo.label(app), buildAppActionPills(s, app, shortcutPills))
    }

    private fun maybeAutoLaunchExact(
        config: SearchConfig,
        parsed: ParsedQuery,
        sq: String,
        ranked: List<DrawerSearchable>,
        lists: Lists,
        hasCompeting: Boolean,
    ): Boolean {
        if (!config.autoLaunchExact) return false
        val first = ranked.firstOrNull()
        val exact =
            first != null &&
                (first.form == sq || sq in lists.nicknamesByApp[first.key].orEmpty())
        val check =
            AutoLaunchCheck(
                enabled = true,
                typedForward = typedForward,
                pinned = pinned(),
                hasEngine = parsed.engine != null,
                inAppScope = parsed.scope == SearchScope.ALL || parsed.scope == SearchScope.APPS,
                normalizedQuery = sq,
                matchCount = ranked.size,
            )
        if (!shouldAutoLaunchExact(check, exact, hasCompeting)) return false
        val app = first?.let { a.repo.app(it.key) } ?: return false
        typedForward = false
        clearing = true
        try {
            search.setText("")
        } finally {
            clearing = false
        }
        lastActionKey = null
        lastActionShortcutCount = -1
        searchPanel.clear()
        searcher().recordAppPicked(sq, sq, app.key, a.repo.label(app))
        a.launch(app, null)
        return true
    }

    private fun updateSearchSplit(searching: Boolean, hasApps: Boolean, hasRich: Boolean, expandedApps: Boolean) {
        val contentLp = content.layoutParams as? LinearLayout.LayoutParams ?: return
        val richLp = searchPanel.richScroll.layoutParams as? LinearLayout.LayoutParams ?: return
        // The strip is one row high, so the row height must come from the full list area first (#151): until it's known
        // (a rebuilt drawer opened straight into a query), the apps get the whole area and the split waits for it.
        val rowUnknown = cells.rowHeight <= 0 && style != DrawerStyle.LIST
        splitAgain =
            if (rowUnknown && searching && hasApps && hasRich && !expandedApps) {
                { updateSearchSplit(searching, hasApps, hasRich, expandedApps) }
            } else null
        when {
            !searching || !hasRich -> {
                content.visibility = View.VISIBLE
                if (contentLp.height != 0 || contentLp.weight != 1f) {
                    contentLp.height = 0
                    contentLp.weight = 1f
                    content.layoutParams = contentLp
                }
                searchPanel.richScroll.visibility = View.GONE
            }
            !hasApps -> {
                content.visibility = View.GONE
                searchPanel.richScroll.visibility = View.VISIBLE
                if (richLp.height != 0 || richLp.weight != 1f) {
                    richLp.height = 0
                    richLp.weight = 1f
                    searchPanel.richScroll.layoutParams = richLp
                }
            }
            expandedApps || rowUnknown -> {
                content.visibility = View.VISIBLE
                if (contentLp.height != 0 || contentLp.weight != 1f) {
                    contentLp.height = 0
                    contentLp.weight = 1f
                    content.layoutParams = contentLp
                }
                searchPanel.richScroll.visibility = View.GONE
            }
            else -> {
                val rowH =
                    if (cells.rowHeight > 0) cells.rowHeight
                    else if (style == DrawerStyle.LIST)
                        maxOf(
                            iconStyle.sizePx,
                            (iconStyle.labelSize * a.resources.displayMetrics.scaledDensity * 1.6f).toInt(),
                            (48 * a.dp).toInt(),
                        )
                    else (104 * a.dp).toInt()
                val baseBottom = (grid.paddingBottom - privateSectionPad).coerceAtLeast(0)
                val stripH =
                    searchStripHeight(
                        style = style,
                        itemCount = entries.size,
                        rowHeight = rowH,
                        verticalSpacing = grid.verticalSpacing,
                        topPad = grid.paddingTop,
                        bottomPad = baseBottom,
                    )
                content.visibility = View.VISIBLE
                if (contentLp.height != stripH || contentLp.weight != 0f) {
                    contentLp.height = stripH
                    contentLp.weight = 0f
                    content.layoutParams = contentLp
                }
                searchPanel.richScroll.visibility = View.VISIBLE
                if (richLp.height != 0 || richLp.weight != 1f) {
                    richLp.height = 0
                    richLp.weight = 1f
                    searchPanel.richScroll.layoutParams = richLp
                }
            }
        }
    }

    fun refresh() {
        viewGen++
        val pGen = ++prefetchGen
        scrollDir = if (stackFromBottom) -1 else 1
        val base = baseInputs()
        val rawQ = search.text.toString()
        shown = base + listOf(tab, rawQ, explicitScope, explicitEngine?.id)
        val q = rawQ.trim()
        val lists =
            if (base == cachedBaseInputs && cachedLists != null) cachedLists!!
            else
                Lists(a.repo.spaces.hidden, a.launches()).also {
                    cachedBaseInputs = base
                    cachedLists = it
                    lastFrequentKeys = null
                }
        val groups = lists.groups
        homeTab = lists.homeTab
        defaultTab = lists.defaultTab
        if (resetTab) {
            tab = defaultTab
            resetTab = false
        }
        if (
            tab == "work" && !lists.workTab ||
                tab == PRIVATE_TAB && !lists.privateTab ||
                tab == "recent" && !lists.recentTab ||
                tab == "" && !lists.allShown ||
                tab.isNotEmpty() &&
                    tab != "work" &&
                    tab != PRIVATE_TAB &&
                    tab != "recent" &&
                    groups.none { it.name == tab && it.type == GroupType.TAB }
        )
            tab = defaultTab
        val activeSearch = q.isNotEmpty() || pinned()
        var expandedApps = false
        entries =
            if (activeSearch) {
                val s = searcher()
                val config = lists.searchConfig
                val parsed =
                    parseSearchQuery(
                        rawQ,
                        config,
                        explicitScope,
                        primaryEngineId(),
                        isAppName = { t ->
                            val k = searchForm(t).replace(" ", "")
                            lists.searchable.any { it.form.replace(" ", "").startsWith(k) }
                        },
                        explicitEngine = explicitEngine,
                        sectionOn = { sc -> sectionOn(sc, config) },
                    )
                lastParsed = parsed
                val pq = parsed.query
                val sq = searchForm(pq)
                val wantApps =
                    parsed.engine == null && (parsed.scope == SearchScope.ALL || parsed.scope == SearchScope.APPS)
                expandedApps = wantApps && (allAppsFor == pq || parsed.scope == SearchScope.APPS)
                val rankedSearchables =
                    if (wantApps && sq.isNotEmpty()) {
                        val habitMap = if (config.learnHabits) lists.habitCounts(sq) else emptyMap()
                        val nowMs = System.currentTimeMillis()
                        searchOrderRanked(
                            lists.searchable,
                            SearchRanker(
                                normalizedLabel = { it.form },
                                nicknames = { lists.nicknamesByApp[it.key].orEmpty() },
                                camelForm = { it.camel },
                                pkgForm = { it.pkgForm },
                                signals =
                                    RankingSignals(
                                        launches = { lists.launchCount(it.key) },
                                        lastOpenedMs = { lists.lastOpenedMs(it.key) },
                                        recencyRank = { lists.recencyRank(it.key) },
                                        habitCount = { habitMap[it.key] ?: 0 },
                                        nowMs = nowMs,
                                    ),
                            ),
                            sq,
                            boostUsage = config.usageRanking,
                            boostHabits = config.learnHabits,
                        )
                    } else emptyList()
                val matchedApps =
                    if (wantApps && sq.isNotEmpty()) rankedSearchables.mapNotNull { it.toEntry() }
                    else if (parsed.scope == SearchScope.APPS && sq.isEmpty())
                        lists.searchable.take(gridCols * 2).mapNotNull { it.toEntry() }
                    else emptyList()
                // As Nova: one row of apps, its last cell a key that shows the rest (T2-SE-03). In List style, cap at
                // 2 vertical items so the strip stays compact above rich results and the keyboard.
                val previewLimit = if (style == DrawerStyle.LIST) 2 else gridCols
                val apps =
                    oneRow(matchedApps, previewLimit, expandedApps) { more ->
                        Entry.ActionE(
                            a.getString(R.string.more_apps),
                            GlyphIcon(m3.primaryContainer, m3.onPrimaryContainer, text = "+$more"),
                            a.resources.getQuantityString(R.plurals.more_apps_count, more, more),
                        ) {
                            allAppsFor = pq
                            refresh()
                        }
                    }

                val answers = if (parsed.engine == null) s.quickAnswers(parsed) { invalidate() } else emptyList()
                lastAnswers = answers
                val engineRows = s.targetedEngineHit(parsed)
                // Pure operator math queries ("2+2", "1/0", "((1+1") strip symbols in searchForm ("22", "10", "11")
                // and would otherwise spuriously match numbered bookmarks/notes in All scope.
                val pureMathExpr =
                    parsed.scope == SearchScope.ALL &&
                        pq.isNotEmpty() &&
                        pq.none(Char::isLetter) &&
                        pq.any { it in "+*/^=()%" } &&
                        dev.vulcanlauncher.model.phoneNumber(pq) == null
                val placesRows =
                    if (parsed.engine == null && parsed.scope == SearchScope.ALL && !pureMathExpr) {
                        s.placesRich(
                            groups,
                            pq,
                            onOpenFolder = { g -> open(Entry.FolderE(g), null) },
                            onOpenTab = { t ->
                                tab = t
                                unpin()
                                search.setText("")
                            },
                        )
                    } else emptyList()
                val bookmarkRows =
                    if (
                        parsed.engine == null &&
                            !pureMathExpr &&
                            (parsed.scope == SearchScope.ALL || parsed.scope == SearchScope.BOOKMARKS)
                    ) {
                        s.bookmarksRich(pq, parsed.scope == SearchScope.BOOKMARKS, config) { invalidate() }
                    } else emptyList()
                val noteRows =
                    if (
                        parsed.engine == null &&
                            !pureMathExpr &&
                            (parsed.scope == SearchScope.ALL || parsed.scope == SearchScope.NOTES)
                    ) {
                        s.notesRich(
                            pq,
                            browse = parsed.scope == SearchScope.NOTES && pq.isEmpty(),
                            inNoteScope = parsed.scope == SearchScope.NOTES,
                            config = config,
                        ) {
                            invalidate()
                        }
                    } else emptyList()
                val settingRows =
                    if (
                        parsed.engine == null &&
                            (parsed.scope == SearchScope.ALL || parsed.scope == SearchScope.SETTINGS)
                    ) {
                        s.settingsRich(pq, parsed.scope == SearchScope.SETTINGS, lists.nicknames)
                    } else emptyList()
                val vulcanRows =
                    if (
                        parsed.engine == null &&
                            (parsed.scope == SearchScope.ALL || parsed.scope == SearchScope.SETTINGS)
                    ) {
                        s.vulcanRich(pq, parsed.scope == SearchScope.SETTINGS)
                    } else emptyList()

                val commandRows =
                    if (parsed.engine == null && parsed.scope == SearchScope.ALL) {
                        s.commandsRich(q, config) { invalidate() }
                    } else emptyList()

                if (
                    maybeAutoLaunchExact(
                        config = config,
                        parsed = parsed,
                        sq = sq,
                        ranked = rankedSearchables,
                        lists = lists,
                        hasCompeting = answers.isNotEmpty() || commandRows.isNotEmpty(),
                    )
                ) {
                    return
                }

                val topApp =
                    if (config.appQuickActions && wantApps && !expandedApps && sq.isNotEmpty())
                        (matchedApps.firstOrNull() as? Entry.AppE)?.app
                    else null
                val cachedShortcuts = topApp?.let { s.cachedTopAppShortcuts(it.key) }
                renderAppActionsIfNeeded(s, topApp, cachedShortcuts.orEmpty())

                val syncRows =
                    engineRows + commandRows + noteRows + bookmarkRows + placesRows + settingRows + vulcanRows
                searchPanel.renderRich(answers, emptyList(), syncRows)

                // Compact search engine bar above keyboard when Web search is enabled (or Store fallback when empty).
                val engineQuery = pq.ifEmpty { q }
                val barEngines =
                    if (a.looks.on("webSearch")) config.activeEngines(primaryEngineId())
                    else if (apps.isEmpty() && !searchPanel.hasRichContent)
                        config.allEngines().filter { it.id == "play" }
                    else emptyList()
                searchPanel.renderEngineBar(
                    query = engineQuery,
                    engines = barEngines,
                    highlightedId = parsed.engine?.id,
                    onTap = { eng -> s.launchEngine(eng, engineQuery, forceBrowser = false) },
                    onLongPress = { eng -> s.launchEngine(eng, engineQuery, forceBrowser = true) },
                    onManage = { settings(SEARCH_ENGINES_PAGE) },
                )

                // Slow sources (shortcuts, contacts, calendar) join asynchronously on the UI thread.
                val alive = a.lifetime.token()
                if (parsed.engine == null) {
                    s.laterRich(parsed, lists.shownInSearch, iconStyle.sizePx) { shortcuts, contacts, events ->
                        if (!alive() || (shortcuts.isEmpty() && contacts.isEmpty() && events.isEmpty()))
                            return@laterRich
                        val merged =
                            engineRows +
                                commandRows +
                                shortcuts +
                                noteRows +
                                bookmarkRows +
                                events +
                                placesRows +
                                settingRows +
                                vulcanRows
                        searchPanel.renderRich(answers, contacts, merged)
                        val nowHasRich = searchPanel.hasRichContent
                        empty.visibility = if (apps.isEmpty() && !nowHasRich) View.VISIBLE else View.GONE
                        updateSearchSplit(
                            searching = true,
                            hasApps = apps.isNotEmpty(),
                            hasRich = nowHasRich,
                            expandedApps = expandedApps,
                        )
                    }
                    if (topApp != null && cachedShortcuts == null) {
                        val targetKey = topApp.key
                        val shortcutIconPx = (18 * a.dp).toInt()
                        s.laterTopAppShortcuts(topApp, shortcutIconPx, alive) { shortcutPills ->
                            if (shortcutPills.isEmpty()) return@laterTopAppShortcuts
                            val curTop = (entries.firstOrNull() as? Entry.AppE)?.app
                            if (curTop?.key != targetKey) return@laterTopAppShortcuts
                            renderAppActionsIfNeeded(s, topApp, shortcutPills)
                        }
                    }
                } else {
                    s.cancel()
                }
                apps
            } else {
                lastParsed = null
                lastAnswers = emptyList()
                lastActionKey = null
                lastActionShortcutCount = -1
                found?.cancel()
                searchPanel.clear()
                entriesOf(tab)
            }
        updateBarChrome(lastParsed)
        updateHistoryStrip()
        // Update the Private Space bottom section and its grid bottom padding BEFORE updateSearchSplit and
        // updateIndexVisibility measure strip/viewport heights (#149, #331).
        val sectionShown = privateSectionShown() && !activeSearch && tab == ""
        privateSection.visibility = if (sectionShown) View.VISIBLE else View.GONE
        if (sectionShown) buildPrivateSection(entriesOf(PRIVATE_TAB).mapNotNull { (it as? Entry.AppE)?.app })
        syncPrivateSectionFooter()
        val hasRich = activeSearch && searchPanel.hasRichContent
        updateSearchSplit(activeSearch, entries.isNotEmpty(), hasRich, expandedApps)
        // As Nova: the row sits above the tabs and stays whichever tab is open.
        buildFrequent(
            if (!activeSearch) lists.frequentList else emptyList(),
            if (!activeSearch) lists.shortcutList else emptyList(),
        )
        // Glass and housing: search results sit just above the bottom search bar, under the thumb.
        grid.isStackFromBottom = stackFromBottom || bottomBar && activeSearch && !hasRich
        // No index for a list that fits on one screen: the bar would have nothing to jump to.
        updateIndexVisibility()
        val shown = lastParsed?.query?.ifEmpty { q } ?: q
        val scope = lastParsed?.scope ?: SearchScope.ALL
        val scopeOff =
            scope == SearchScope.CONTACTS && !contactsReady() || scope == SearchScope.CALENDAR && !calendarReady()
        // Its search is off: the message itself opens Settings › Search to turn it on.
        if (scopeOff) {
            val key = if (scope == SearchScope.CONTACTS) "contactSearch" else "calendarSearch"
            empty.setOnClickListener {
                a.showSettings(dev.vulcanlauncher.model.SEARCH_GROUP, key)
                closeOnStop = true
            }
        } else empty.setOnClickListener(null)
        empty.isClickable = scopeOff
        empty.text =
            when {
                // A filter with nothing found says why: its search is off or not allowed, or there's nothing in it.
                scopeOff -> a.getString(R.string.search_scope_off, scopeName(scope))
                scope != SearchScope.ALL && shown.isEmpty() ->
                    a.getString(R.string.search_scope_empty, scopeName(scope))
                else -> a.getString(R.string.no_apps_match, shown)
            }
        // Nothing opened here yet on the Recent tab: it says what the tab is for instead of standing empty (#166).
        val recentEmpty = !activeSearch && tab == "recent" && entries.isEmpty()
        if (recentEmpty) empty.text = a.getString(R.string.recent_empty)
        val awaitingEngineQuery = lastParsed?.engine != null && lastParsed?.query.isNullOrEmpty()
        empty.visibility =
            if (recentEmpty || activeSearch && !awaitingEngineQuery && entries.isEmpty() && !hasRich) View.VISIBLE
            else View.GONE
        // All visible tabs in bar order, including All apps, Work, Recent, Private, and custom tabs (#261, #166, #149).
        buildTabs(groups, lists.tabOrder(tab), !activeSearch)
        // Locked, the centred lock takes over; the bar (state, install, lock) is for the open space.
        val locked = a.repo.spaces.privateLocked
        if (!activeSearch && tab == PRIVATE_TAB && locked) ensurePrivateLockedView().visibility = View.VISIBLE
        else privateLockedView?.visibility = View.GONE
        privateBar.visibility = if (!activeSearch && tab == PRIVATE_TAB && !locked) View.VISIBLE else View.GONE
        if (privateBar.visibility == View.VISIBLE) buildPrivateBar()
        workBar.visibility = if (!activeSearch && tab == "work" && lists.workTab) View.VISIBLE else View.GONE
        if (workBar.visibility == View.VISIBLE) buildWorkBar()
        val prefetchStart =
            if (restoreScroll >= 0 && !activeSearch && !forgetScroll) adapter.lead + restoreScroll else 0
        showEntries()
        // Queue a modest lookahead only *after* GridView lays out and queues visible cells, so off-screen prefetches
        // never jump ahead of the visible viewport.
        if (style != DrawerStyle.PAGES || activeSearch) {
            a.afterLayout(grid) {
                if (prefetchGen == pGen && visible && !flinging) {
                    val start =
                        if (grid.isStackFromBottom) maxOf(0, grid.firstVisiblePosition - cols * 3)
                        else (grid.lastVisiblePosition + 1).takeIf { it > 0 } ?: (prefetchStart + cols * rows)
                    prefetchAhead(start, pGen)
                }
            }
        }
        index.invalidate() // its letters are the new list's
        a.refreshOverlay() // an open drawer folder shows what the drawer now has
    }

    /**
     * Prefetches up to 3 upcoming rows at [start] at low priority, cancelling automatically when [gen] or fling
     * changes.
     */
    private fun prefetchAhead(start: Int, gen: Int) {
        val from = (start - adapter.lead).coerceAtLeast(0)
        val end = minOf(from + cols * 3, entries.size)
        if (from >= end) return
        var missing: ArrayList<App>? = null
        for (i in from until end) {
            val e = entries[i] as? Entry.AppE ?: continue
            if (!a.repo.isIconCached(e.app.key)) {
                if (missing == null) missing = ArrayList()
                missing.add(e.app)
            }
        }
        if (missing != null) a.repo.prefetchIcons(missing) { prefetchGen == gen && !flinging }
    }

    /**
     * Something it shows changed: redrawn now if open, else on the next open. Its lists rebuild on their own when what
     * they read moved ([baseInputs], with the model's version), so they aren't dropped here.
     */
    fun invalidate() {
        if (visible) refresh()
        else {
            shown = null
            a.refreshOverlay()
        }
    }

    /** Badges changed while the drawer was hidden, where nothing redraws them: the next open does (#254). */
    private var badgesStale = false

    fun refreshBadges() {
        badgesStale = !visible
        if (visible) drawBadges()
    }

    private fun drawBadges() {
        fun walk(v: View) {
            if (v is IconView) a.badges.show(v.image, if (showBadges) v.badgeKey else "")
            else if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        // As showEntries: pages, or the list. Not isShown, which is false as the drawer opens, before its root shows.
        if (style == DrawerStyle.PAGES && pager.visibility == View.VISIBLE) walk(pager) else grid.invalidateViews()
        walk(frequentRow)
        walk(privateSection)
    }

    /** The tab keys in chip order, as [buildTabs] last laid them out; empty while the chips are hidden. */
    private var tabKeys = listOf<String>()

    private var tabAnim: android.animation.ValueAnimator? = null

    internal fun endTabSwipe() {
        tabAnim?.end()
    }

    /**
     * A sideways swipe [dx] px so far: the list follows the finger and the tab it's heading for slides in beside it. A
     * finger moving left brings the next tab (the previous one in right-to-left), wrapping round at the ends.
     */
    private fun dragTabs(dx: Float) {
        if (isolated) return
        tabAnim?.end()
        val w = grid.width.toFloat()
        val offset = dx.coerceIn(-w, w)
        val rtl = root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        // Tabs wrap round as home's pages do: with Infinite scroll (#97).
        val next = swipedTab(tabKeys, tab, (dx < 0) != rtl, a.looks.on("drawerInfinite"))
        if (next == null) {
            grid.translationX = dx / 4
            peek.visibility = View.GONE
            peekTab = null
            return
        } // nowhere to go: a little give
        if (next != peekTab) {
            peekTab = next
            peekEntries = entriesOf(next)
            peek.isStackFromBottom = stackFromBottom
            if (peek.adapter == null) peek.adapter = peekAdapter
            peekAdapter.notifyDataSetChanged()
            peek.setSelection(if (stackFromBottom) peekAdapter.count - 1 else 0)
            peek.visibility = View.VISIBLE
        }
        grid.translationX = offset
        peek.translationX = offset + if (dx < 0) w else -w
        index.alpha = 1 - minOf(1f, abs(offset) / (w / 3).coerceAtLeast(1f))
    }

    /**
     * Let go after [dragTabs]: on to the next tab if pulled a third of the way or flung that way ([vx] px/s), else
     * back.
     */
    private fun releaseTabs(dx: Float, vx: Float, cancelled: Boolean) {
        if (isolated) return
        val w = grid.width.toFloat()
        val fling = 500 * a.dp
        val flung = abs(vx) > fling
        val landed = peekTab?.takeIf { !cancelled && (if (flung) vx * dx > 0 else abs(dx) > w / 3) }
        val to = if (landed != null) (if (dx < 0) -w else w) else 0f
        val peekOffset = peek.translationX - grid.translationX
        // The chip and the tick come as the finger lets go, not after the slide: switching fast felt laggy (#97).
        if (landed != null) {
            tab = landed
            cachedLists?.let { buildTabs(it.groups, it.tabOrder(tab), search.text.isBlank()) }
            root.tick()
        }
        val alive = a.lifetime.token()
        val animation =
            android.animation.ValueAnimator.ofFloat(grid.translationX, to).apply {
                duration = (120 + 160 * abs(to - grid.translationX) / maxOf(1f, w)).toLong()
                interpolator = EASE
                addUpdateListener {
                    val x = it.animatedValue as Float
                    grid.translationX = x
                    if (peekTab != null) peek.translationX = x + peekOffset
                }
                addListener(
                    object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(x: android.animation.Animator) {
                            if (tabAnim === x) tabAnim = null
                            if (!alive()) return
                            if (landed != null && visible) {
                                refresh()
                                grid.setSelection(if (stackFromBottom) adapter.count - 1 else 0)
                            }
                            grid.translationX = 0f
                            peek.visibility = View.GONE
                            peekTab = null
                            index.alpha = 1f
                        }
                    },
                )
            }
        tabAnim = animation
        animation.start()
    }

    /** [order]: all visible tab keys in bar order ("", "private", "work", and user tab names). */
    private fun buildTabs(groups: List<Group>, order: List<String>, show: Boolean) {
        if (!show) {
            if (tabScroll.visibility != View.GONE) tabScroll.visibility = View.GONE
            if (tabKeys.isNotEmpty()) tabKeys = emptyList()
            return
        }
        tabs.removeAllViews()
        val names = order.map { key ->
            key to
                when (key) {
                    "" -> a.allTabName()
                    PRIVATE_TAB -> a.getString(R.string.tab_private)
                    "work" -> a.getString(R.string.tab_work)
                    "recent" -> a.getString(R.string.tab_recent)
                    else -> key
                }
        }
        tabScroll.visibility = if (names.size > 1 && !tabBarOff) View.VISIBLE else View.GONE
        tabKeys = if (names.size > 1) names.map { it.first } else emptyList()
        if (tabBarOff) return
        // The selected tab is a solid ink chip (a raised key in housing); the others are plain legends with no border.
        // Selected or not, a tab is the same width, so the rows never rewrap on a switch.
        for ((key, title) in names) {
            val on = key == tab
            // A tab's own colour (set in its editor, as Nova's) marks it while selected: the bar, or the housing key's
            // fill.
            val own =
                (if (key == "") a.allTabColor()
                    else groups.firstOrNull { it.name == key && it.type == GroupType.TAB }?.color)
                    ?.let(android.graphics.Color::parseColor)
            // A tab's own icon (#329), shown beside its name; the All apps tab's comes from its own data key.
            val iconName =
                if (key == "") a.allTabIcon()
                else if (key == "work" || key == PRIVATE_TAB || key == "recent") null
                else groups.firstOrNull { it.name == key && it.type == GroupType.TAB }?.icon
            val ink = if (underlineTabs) m3.onSurface else onColor(own ?: tabMark)
            val chipInk = if (on) ink else m3.onSurfaceVariant
            tabs.addView(
                a.tabChipText(title, iconName, chipInk, tabMetrics.textSp).apply {
                    gravity = Gravity.CENTER
                    isSelected = on
                    setSingleLine()
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    val p = ((if (equalTabs) 8 else tabMetrics.horizPadDp) * a.dp).toInt()
                    setPaddingRelative(p, 0, p, 0)
                    minWidth = (48 * a.dp).toInt()
                    val pill =
                        a.pressable(
                            if (!on) null
                            else if (underlineTabs) underlineTab(own ?: tabMark, (3 * a.dp).toInt())
                            else if (housing)
                                a.rounded(
                                    own ?: tabMark,
                                    16 * a.dp,
                                    if (m3.dark) 0x1FFFFFFF else 0x14000000,
                                    a.dp / 2,
                                )
                            else a.rounded(own ?: tabMark, 8 * a.dp),
                            if (housing) 16 * a.dp else 8 * a.dp,
                        )
                    background =
                        if (tabInsetY > 0) android.graphics.drawable.InsetDrawable(pill, 0, tabInsetY, 0, tabInsetY)
                        else pill
                    // A swipe still settling would otherwise land after this and take its tab back.
                    setOnClickListener {
                        tabAnim?.end()
                        if (key != tab && style == DrawerStyle.PAGES) pendingPage = 0
                        tab = key
                        refresh()
                    }
                    if (key == "") onHold { a.editAllTab() }
                    else if (key != "work" && key != PRIVATE_TAB && key != "recent")
                        onHold { groups.firstOrNull { it.name == key && it.type == GroupType.TAB }?.let(a::editGroup) }
                },
            )
        }
        // Keep the selected chip visible when a swipe lands beyond the visible rows.
        tabs.chipToReveal = tabs.getChildAt(tabKeys.indexOf(tab))
    }

    private var lastFrequentKeys: List<String>? = null

    /** Whether the frequent row shows [key] as a suggestion (not a favourite), so its menu offers "Don't suggest". */
    fun suggests(key: String) = lastFrequentKeys?.contains(key) == true && key !in a.store.strings("favourites")

    /** [shortcuts]: the codes of the shortcuts used most, shown as chips under the apps (Apps and shortcuts). */
    private fun buildFrequent(apps: List<App>, shortcuts: List<String> = emptyList()) {
        val keys = apps.map { it.key } + shortcuts
        if (keys == lastFrequentKeys) return
        lastFrequentKeys = keys
        frequentRow.removeAllViews()
        frequentRow.visibility = if (keys.isEmpty()) View.GONE else View.VISIBLE
        if (keys.isEmpty()) return
        val side = ((if (bottomBar) 12 else 8) * a.dp).toInt()
        frequentRow.addView(
            LinearLayout(a).apply {
                // Shortcuts alone still get their chips: a fresh install, or every app set to Don't suggest.
                if (apps.isEmpty()) visibility = View.GONE
                setPaddingRelative(side, (8 * a.dp).toInt(), side, (8 * a.dp).toInt())
                clipToPadding = false // a top badge pokes into the padding
                // Empty slots keep each icon in its grid column.
                for (i in 0 until gridCols) addView(
                    apps.getOrNull(i)?.let { app ->
                        val e = Entry.AppE(app)
                        entryView(e, style = rowStyle, persistAcrossTabs = true).apply {
                            setOnClickListener { v -> open(e, v) }
                            onHold { v -> longPress(e, v) }
                        }
                    } ?: View(a),
                    LinearLayout.LayoutParams(0, if (i < apps.size) -2 else 0, 1f),
                )
            },
        )
        if (shortcuts.isNotEmpty()) buildShortcutChips(shortcuts, keys, side, top = apps.isEmpty())
        // Every style: without it, the row reads as the first row of the list, its apps as duplicates.
        frequentRow.addView(a.divider(m3.outlineVariant))
    }

    /**
     * Up to three chips for the shortcuts used most, under the frequent apps (Nova's suggested shortcuts). The row
     * keeps its height while they load, so the grid's rows don't move when they come.
     */
    private fun buildShortcutChips(codes: List<String>, keys: List<String>, side: Int, top: Boolean) {
        val gap = (8 * a.dp).toInt()
        val chips =
            LinearLayout(a).apply {
                setPaddingRelative(side, if (top) gap else 0, side, gap)
                minimumHeight = (48 * a.dp).toInt() + gap * (if (top) 2 else 1)
                weightSum = 3f // a third each, so one or two chips don't stretch across the row
            }
        frequentRow.addView(chips)
        val alive = a.lifetime.token()
        searcher().suggestedShortcuts(codes, (20 * a.dp).toInt()) { found ->
            if (!alive() || lastFrequentKeys != keys) return@suggestedShortcuts
            if (found.isEmpty()) {
                chips.visibility = View.GONE
                // Nothing else in the row: no divider under an empty space.
                if (top) frequentRow.visibility = View.GONE
            }
            for ((code, e) in found) chips.addView(
                shortcutChip(code, e),
                LinearLayout.LayoutParams(0, (48 * a.dp).toInt(), 1f).apply {
                    if (chips.childCount < found.size - 1) marginEnd = gap
                },
            )
        }
    }

    private fun shortcutChip(code: String, e: Entry.ActionE): View =
        LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            val p = (10 * a.dp).toInt()
            setPaddingRelative(p, 0, p, 0)
            val chip = a.rounded(0, 18 * a.dp, m3.outlineVariant, a.dp)
            val inset = (6 * a.dp).toInt() // drawn 36 dp tall in a 48 dp target
            background = a.pressable(android.graphics.drawable.InsetDrawable(chip, 0, inset, 0, inset), 18 * a.dp)
            contentDescription = e.label
            addView(
                android.widget.ImageView(a).apply { setImageDrawable(e.icon) },
                LinearLayout.LayoutParams((20 * a.dp).toInt(), (20 * a.dp).toInt()).apply {
                    marginEnd = (8 * a.dp).toInt()
                },
            )
            addView(
                a.text(e.label, 13f, m3.onSurface).apply {
                    setSingleLine()
                    ellipsize = android.text.TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            setOnClickListener { v -> e.run(v) }
            // As the frequent apps' menu: keep it out of the row, with a way back.
            setOnLongClickListener { v ->
                a.homeMenus.showMenu(a.homeMenus.screenRect(v), narrow = true) {
                    addView(
                        a.listItem(a.symbol("close"), a.getString(R.string.dont_suggest), dense = true) {
                            a.homeMenus.closeMenu()
                            a.store.suggest(code, false)
                            refresh()
                            a.snackbar(a.getString(R.string.not_suggested, e.label)) {
                                a.store.suggest(code, true)
                                refresh()
                            }
                        },
                    )
                }
                true
            }
        }

    /** Puts [entries] on show. The paged style has pages for its apps and a scrolling list for a query's results. */
    private fun showEntries() {
        val list = style != DrawerStyle.PAGES || search.text.isNotBlank() || pinned()
        if (style == DrawerStyle.PAGES) {
            // Each search starts at its first result, not where the last one was left.
            if (list && grid.visibility != View.VISIBLE) forgetScroll = true
            grid.visibility = if (list) View.VISIBLE else View.GONE
            pager.visibility = if (list) View.GONE else View.VISIBLE
        }
        pageIndicator?.suppressed = list
        if (list) {
            if (grid.adapter == null) grid.adapter = adapter
            adapter.notifyDataSetChanged()
            if (restoreScroll >= 0 && entries.isNotEmpty() && search.text.isEmpty() && !forgetScroll) {
                scrollToApp(restoreScroll)
                restoreScroll = -1
            }
            positionPrivateSection()
        } else {
            buildPages()
        }
    }

    private fun buildPages() {
        val page =
            pendingPage?.also { pendingPage = null }
                ?: pager
                    .current // kept through a rebuild; forgetPosition() does the reset when positions aren't remembered
        pager.removeAllViews()
        val chunks = entries.chunked(cols * rows).ifEmpty { listOf(emptyList()) }
        val target = page.coerceIn(0, chunks.size - 1)
        val deferredLoads = ArrayList<Pair<IconView, App>>()
        chunks.forEachIndexed { pageIdx, chunk ->
            pager.addView(
                CellLayout(a, cols, rows, 0).apply {
                    chunk.forEachIndexed { i, e ->
                        addView(
                            entryView(e, deferLoad = if (pageIdx == target) null else deferredLoads).apply {
                                layoutParams = CellLayout.CellParams(i % cols, i / cols, 1, 1)
                                setOnClickListener { v -> open(e, v) }
                                onHold { v -> longPress(e, v) }
                            },
                        )
                    }
                },
            )
        }
        val gen = viewGen
        // Queue off-page decodes at prefetch priority after the visible page's views, using WeakReference + viewGen so
        // a tab switch or view release cancels detached pages in O(1) without cancelling loads on kept pages at close.
        for ((v, app) in deferredLoads) {
            val ref = java.lang.ref.WeakReference(v)
            val needed = { viewGen == gen && ref.get()?.let { bound[it]?.key == app.key } == true }
            a.repo
                .iconLater(app, stillNeeded = needed, prefetch = true) { d ->
                    ref.get()?.takeIf { viewGen == gen && bound[it]?.key == app.key }?.image?.icon = d
                }
                ?.let { v.image.icon = it }
        }
        // A lone tab's pages wrap round with Infinite scroll; with tabs to swipe to, the ends lead to the next tab.
        pager.infinite = a.looks.on("drawerInfinite") && (tabKeys.size < 2 || isolated)
        pager.snapTo(target, animate = false)
        pageIndicator?.count = pager.childCount
        pageIndicator?.position = target.toFloat()
    }

    /** [recycled]: a view GridView no longer shows; an app's view is rebound instead of built again. */
    /** The app each recycled cell shows now, so a late icon lands only where it still belongs (read off-thread). */
    private val bound = java.util.Collections.synchronizedMap(java.util.WeakHashMap<IconView, App>())
    private val placeholder =
        ShapePlaceholderDrawable(
            a.looks.str("shape"),
            (m3.onSurface and 0xFFFFFF) or (if (m3.dark) 0x1E000000 else 0x16000000),
        )

    private fun entryView(
        e: Entry,
        recycled: View? = null,
        style: IconStyle = iconStyle,
        deferLoad: MutableList<Pair<IconView, App>>? = null,
        persistAcrossTabs: Boolean = false,
    ): IconView =
        when (e) {
            is Entry.AppE -> {
                val badgeKey = a.repo.badgeKey(e.app.pkg, e.app.serial)
                val cached = a.repo.cachedIcon(e.app)
                // If this view already holds the same app's rendered drawable (evicted from cache while kept on
                // screen),
                // keep showing it instead of flashing back to the silhouette while the reload finishes.
                val reused =
                    if (cached != null) null
                    else
                        (recycled as? IconView)
                            ?.takeIf { it.tag == APP_VIEW && bound[it]?.key == e.app.key }
                            ?.image
                            ?.icon
                            ?.takeUnless { it is ShapePlaceholderDrawable }
                val icon = cached ?: reused ?: placeholder
                val v =
                    (recycled as? IconView)
                        ?.takeIf { it.tag == APP_VIEW }
                        ?.apply { bind(a.repo.label(e.app), icon, badgeKey) }
                        ?: IconView(a, a.repo.label(e.app), icon, style, badgeStyle, badgeKey).apply {
                            tag = APP_VIEW
                            // Installed once at view creation; reads the currently bound app so recycling allocates
                            // nothing.
                            accessibleActions(this, { bound[this]?.let { app -> a.homeMenus.showPopup(this, app) } })
                        }
                bound[v] = e.app
                if (showBadges) a.badges.show(v.image, badgeKey)
                // Always decode cache misses off the UI thread at visible priority so drawer open, tab switches and
                // search never stall a frame. Apply any synchronous hit immediately; reveal async hits with a short
                // fade only when the drawer is already settled open (avoids animating 25 icons during the open motion).
                if (cached == null) {
                    if (deferLoad != null) {
                        deferLoad += v to e.app
                    } else {
                        val gen = viewGen
                        val ref = java.lang.ref.WeakReference(v)
                        val needed = {
                            (persistAcrossTabs || viewGen == gen) &&
                                ref.get()?.let { bound[it]?.key == e.app.key } == true
                        }
                        val fadeIn = reused == null
                        a.repo
                            .iconLater(e.app, stillNeeded = needed) { d ->
                                ref.get()
                                    ?.takeIf { (persistAcrossTabs || viewGen == gen) && bound[it]?.key == e.app.key }
                                    ?.image
                                    ?.revealIcon(d, animate = fadeIn && motion.progress >= 1f)
                            }
                            ?.let { v.image.icon = it }
                    }
                }
                v
            }
            is Entry.FolderE -> folderView(e.group, prefetch = deferLoad != null)
            // A shortcut kept in the drawer (#243): cached and resolved off the UI thread so scrolling never blocks on
            // LauncherApps Binder IPC, recycling the IconView across cells.
            is Entry.ShortcutE -> {
                val baseBadge = a.repo.badgeKey(e.item.pkg, e.item.user)
                val badgeKey =
                    if (e.item.isShortcut && baseBadge.isNotEmpty()) "$baseBadge/${e.item.shortcutId}" else baseBadge
                val scKey =
                    "${a.repo.version}|${a.night}|${drawerShortcutKey(e.item)}|${e.item.icon}|${e.item.nightIcon}"
                val cached = shortcutFaces[scKey]
                val v =
                    (recycled as? IconView)
                        ?.takeIf { it.tag == SHORTCUT_VIEW && style === iconStyle }
                        ?.apply { bind(e.label, cached ?: placeholder, badgeKey) }
                        ?: IconView(a, e.label, cached ?: placeholder, style, badgeStyle, badgeKey).apply {
                            tag = SHORTCUT_VIEW
                            accessibleActions(
                                this,
                                {
                                    (getTag(R.id.tag_drawer_shortcut_item) as? Item)?.let { item ->
                                        a.drawerShortcutMenu(this, item)
                                    }
                                },
                            )
                        }
                v.setTag(R.id.tag_drawer_shortcut_key, scKey)
                v.setTag(R.id.tag_drawer_shortcut_item, e.item)
                if (showBadges) a.badges.show(v.image, badgeKey)
                if (cached == null) {
                    val gen = viewGen
                    val ref = java.lang.ref.WeakReference(v)
                    val item = e.item
                    val alive = a.lifetime.token()
                    shortcutFaceLoader.execute {
                        val face = runCatching { a.resolve(item)?.second }.getOrNull() ?: return@execute
                        a.later {
                            if (!alive() || (!persistAcrossTabs && viewGen != gen)) return@later
                            shortcutFaces[scKey] = face
                            ref.get()
                                ?.takeIf { it.tag == SHORTCUT_VIEW && it.getTag(R.id.tag_drawer_shortcut_key) == scKey }
                                ?.image
                                ?.revealIcon(face, animate = true)
                        }
                    }
                }
                v
            }
            // Short label so the query survives the one-line ellipsis; the globe says "web".
            is Entry.WebE ->
                IconView(
                    a,
                    a.getString(R.string.search_web_for, e.query),
                    GlyphIcon(m3.primaryContainer, m3.onPrimaryContainer, symbol = "globe"),
                    iconStyle,
                    badgeStyle,
                    "",
                )
            is Entry.ContactE ->
                IconView(
                    a,
                    e.name,
                    e.photo ?: GlyphIcon(m3.primaryContainer, m3.onPrimaryContainer, text = e.name.take(1).uppercase()),
                    iconStyle,
                    badgeStyle,
                    "",
                )
            is Entry.ActionE ->
                IconView(a, e.label, e.icon, iconStyle, badgeStyle, "").apply {
                    e.spoken?.let { contentDescription = it }
                }
        }

    private val previewLimit =
        folderPreview(a.looks.str("folderPreview"), MAX_FOLDER_PREVIEW, a.looks.on("folderFirstBig")).size

    /**
     * Each drawer folder's finished face, with the inputs it was drawn from. A folder's plate is a [FolderIcon] of its
     * own, and an icon's shadow and colour are cached by that drawable: a face minted per bind missed both on every
     * layout pass, so the plate drew bare and popped its shadow in a frame late, over and over (#336).
     */
    private val folderFaces = HashMap<String, Pair<String, Drawable>>()
    /** Resolved drawer shortcut icons by model version and shortcut key, avoiding Binder IPC in getView (#243). */
    private val shortcutFaces = HashMap<String, Drawable>()

    /** What a folder's face is drawn from: its previews, the folder look, and the model they were read at. */
    private fun folderStamp(apps: List<App>) =
        listOf(
                a.repo.version,
                apps.map { it.key },
                a.looks.str("folderPreview"),
                a.looks.str("folderBg"),
                a.looks.str("shape"),
                a.looks.str("folderIconColor"),
                a.looks.str("folderColor"),
                a.looks.int("folderAlpha"),
                a.looks.on("folderClip"),
                a.looks.on("folderFirstBig"),
                m3.surfaceHigh,
            )
            .joinToString("|")

    /** Bind only drawn slots, keeping every member for badges. Never open an APK or decode a bitmap during scroll. */
    private fun folderView(group: Group, prefetch: Boolean): IconView {
        val apps = folderApps(group, cachedLists?.hidden)
        val keys = apps.map { a.repo.badgeKey(it.pkg, it.serial) }.distinct().joinToString("|")
        val stamp = folderStamp(apps)
        val icons = MutableList(minOf(previewLimit, apps.size)) { a.repo.cachedIcon(apps[it]) ?: placeholder }
        val done = icons.none { it === placeholder }
        val kept = folderFaces[group.name]?.takeIf { done && it.first == stamp }?.second
        val view =
            IconView(
                    a,
                    group.name,
                    kept
                        ?: a.folderFace(
                            icons,
                            m3.surfaceHigh,
                            if (m3.dark) m3.onSurfaceVariant else m3.surfaceHigh,
                        ),
                    iconStyle,
                    badgeStyle,
                    keys,
                    showProfile = false,
                )
                .apply {
                    contentDescription =
                        if (group.name.isEmpty()) a.getString(R.string.folder)
                        else a.getString(R.string.a11y_folder_item, group.name)
                }
        if (showBadges) a.badges.show(view.image, keys)
        accessibleActions(view, { a.homeMenus.showPopup(view, group) })
        if (done) {
            folderFaces[group.name] = stamp to view.image.icon
            return view
        }

        // Folder views are never rebound. A tab change or a released view cancels outstanding work.
        val gen = viewGen
        val ref = java.lang.ref.WeakReference(view.image)
        val needed = { viewGen == gen && ref.get() != null }
        for (i in icons.indices) {
            if (icons[i] !== placeholder) continue
            val hit =
                a.repo.iconLater(apps[i], stillNeeded = needed, prefetch = prefetch) { icon ->
                    val image = ref.get() ?: return@iconLater
                    icons[i] = icon
                    // Refresh the drawable identity with an immutable snapshot so its off-thread shadow/colour reads
                    // never race with UI-thread updates.
                    if (icons.none { it === placeholder }) {
                        val face =
                            a.folderFace(
                                icons.toList(),
                                m3.surfaceHigh,
                                if (m3.dark) m3.onSurfaceVariant else m3.surfaceHigh,
                            )
                        image.icon = face
                        folderFaces[group.name] = stamp to face
                    } else image.invalidate()
                }
            if (hit != null) icons[i] = hit
        }
        return view
    }

    /** Hidden apps and Private Space apps stay out of a drawer folder as they do out of a tab. */
    private fun folderApps(g: Group, cachedHidden: Set<String>? = null) =
        a.repo.spaces.let { s ->
            val hidden = cachedHidden ?: s.hidden
            g.apps
                .mapNotNull { a.repo.app(it) }
                .filter { !s.isPrivate(it) && s.shows(it, Surface.DRAWER, hidden, showHidden) }
        }

    private fun folderItems(apps: List<App>) = apps.map { Item(0, 0, 0, pkg = it.pkg, cls = it.cls, user = it.serial) }

    /**
     * Fully open, at rest, no finger moving it. As Launcher3's item handlers: a tap or hold that lands any other way (a
     * long press that fires after the drawer started closing, say) is dropped rather than opening or lifting an app.
     */
    private val settled
        get() = motion.progress >= 1f && motion.anim == null && !motion.held

    private fun open(e: Entry, v: View?) {
        if (!settled) return
        when (e) {
            is Entry.AppE -> {
                if (search.text.isNotBlank()) {
                    val q = search.text.toString().trim()
                    val habitQ = lastParsed?.query?.ifBlank { q } ?: q
                    searcher().recordAppPicked(q, habitQ, e.app.key, a.repo.label(e.app))
                }
                a.launch(e.app, v)
            }
            is Entry.FolderE -> {
                var group = e.group
                // The apps the window shows, in its order: its positions index this list, so it must leave out what the
                // window does.
                var apps = folderApps(group)
                a.openFolderWindow(
                    group.name,
                    folderItems(apps),
                    null,
                    reorder = { from, to ->
                        // Uninstalled and hidden apps' keys aren't shown: they keep their place at the end.
                        val keys = apps.map { it.key }.toMutableList().apply { add(to, removeAt(from)) }
                        group = group.copy(apps = keys + (group.apps - keys.toSet()))
                        apps = folderApps(group)
                        a.saveGroups(groups().map { if (it.name == group.name) group else it })
                        folderItems(apps)
                    },
                    icon = (v as? IconView)?.image,
                    more = { anchorView ->
                        val actions = buildList {
                            if (apps.size > 1) {
                                add(
                                    Triple("sort", a.getString(R.string.folder_sort)) {
                                        a.sortDrawerFolder(group)
                                    },
                                )
                            }
                            add(
                                Triple("edit", a.getString(R.string.edit)) {
                                    a.closeOverlay()
                                    a.editGroup(group)
                                },
                            )
                        }
                        a.homeMenus.showMenu(a.homeMenus.screenRect(anchorView), narrow = true) {
                            with(a.homeMenus) { addActions(actions, 4, lead = setOf("sort", "edit")) }
                        }
                    },
                    reload = {
                        // None of its apps left (all uninstalled or hidden): it closes, as a home folder does, not an
                        // empty window.
                        groups()
                            .firstOrNull { it.name == group.name && it.type == GroupType.FOLDER }
                            ?.let {
                                group = it
                                apps = folderApps(it)
                                folderItems(apps)
                            }
                            ?.takeIf { it.isNotEmpty() }
                    },
                ) { i, item ->
                    (apps.getOrNull(i) ?: a.repo.app(item))?.let { GroupChild(group.name, it) }
                }
            }
            is Entry.WebE -> a.webSearch(e.query)
            is Entry.ContactE -> runCatching {
                    a.startActivity(Intent(Intent.ACTION_VIEW, e.uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                    .onFailure {
                        android.util.Log.w("Vulcan", "can't open contact", it)
                        a.toast(R.string.cant_open, e.name)
                    }
            is Entry.ActionE -> e.run(v)
            is Entry.ShortcutE -> {
                if (search.text.isNotBlank()) {
                    val q = search.text.toString().trim()
                    searcher().recordOpened("query", q, q)
                    searcher().recordOpened("shortcut", drawerShortcutKey(e.item), e.label)
                }
                a.openDrawerShortcut(e.item, v)
            }
        }
    }

    private fun longPress(e: Entry, v: View) {
        if (!settled) return
        when (e) {
            is Entry.AppE -> a.drag.startDrag(v, e.app)
            // As an app: drag to copy it to home; its menu (Add, Edit) shows if the finger stays.
            is Entry.FolderE -> a.drag.startDrag(v, e.group)
            // A drawer shortcut's own menu: Edit, Add to home, Remove (#243).
            is Entry.ShortcutE -> a.drawerShortcutMenu(v, e.item)
            is Entry.WebE,
            is Entry.ContactE,
            is Entry.ActionE -> {}
        }
    }

    /**
     * Arranges the open tab by hand, in the order it shows now; that switches the drawer to the manual sort. Folders
     * sorted in with the apps are arranged with them; folders shown first keep the Folders page's order.
     */
    private fun arrange() {
        if (search.text.isNotEmpty()) search.setText("") // the tab's apps, not search results
        val withApps = a.looks.drawerOrdering().place == FolderPlace.WITH_APPS
        a.arrangeTab(tab, orderKeys(entriesOf(tab), withApps))
    }

    private fun menu() {
        a.homeMenus.showMenu(a.homeMenus.screenRect(menuButton), narrow = true) {
            fun row(sym: String, title: String, act: () -> Unit) =
                addView(
                    a.listItem(a.symbol(sym), title, dense = true) {
                        a.homeMenus.closeMenu()
                        act()
                    },
                )
            row(
                if (showHidden) "hide" else "show",
                a.getString(if (showHidden) R.string.hidden_hide else R.string.hidden_show),
            ) {
                showHidden = !showHidden
                refresh()
            }
            row("sort", a.getString(R.string.set_drawerSort)) {
                a.sheet()
                    .setTitle(R.string.set_drawerSort)
                    .setSingleChoiceItems(
                        SORT_NAMES.map(a::getString).toTypedArray(),
                        a.looks.drawerOrdering().sort.ordinal,
                    ) { d, i ->
                        val sort = DrawerSort.entries[i]
                        a.looks.setDrawerSort(sort)
                        d.dismiss()
                        refresh()
                        if (sort == DrawerSort.MANUAL) arrange()
                    }
                    .show()
            }
            row("drag", a.getString(R.string.arrange_apps)) { arrange() }
            row("star", a.getString(R.string.favourites)) { a.chooseFavourites() }
            row("tabs", a.getString(R.string.group_tabs)) { settings(TABS_GROUP) }
            row("folder", a.getString(R.string.group_drawer_folders)) { settings(DRAWER_FOLDERS) }
            row("hide", a.getString(R.string.choose_hidden_apps)) { a.hideAppsMenu() }
            row("settings", a.getString(R.string.launcher_settings)) { settings() }
        }
    }

    /** Settings fades in over the open drawer, which closes unseen once home is hidden (MainActivity.onStop). */
    private fun settings(page: String = "") {
        a.showSettings(page)
        closeOnStop = true
    }

    var closeOnStop = false

    /**
     * The drawer's letter index over the grid's end edge. At rest a slim thumb shows where the list is; while it
     * scrolls or a finger is on the edge, the letters fade in on a panel, the section in view marked with the signal
     * dot, and fade out a second after. Touch or drag within 20 dp of the edge to jump.
     */
    private inner class LetterIndex : View(a) {
        var current = 0
            set(v) {
                if (field != v) {
                    field = v
                    invalidate()
                }
            }

        /** Where the list is: 0 at the top, 1 at the bottom. The resting thumb's place. */
        var at = 0f
            set(v) {
                val c = v.coerceIn(0f, 1f)
                if (field != c) {
                    field = c
                    if (shown < 1f) invalidate()
                }
            }

        var dragging = false
        /** 0 the thumb, 1 the letters, in between while one fades into the other. */
        private var shown = 0f
        private var target = 0f
        private var fade: android.animation.ValueAnimator? = null
        private var hideLater: Runnable? = null
        private val paint =
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = android.graphics.Paint.Align.CENTER
                textSize = 11 * a.resources.displayMetrics.scaledDensity
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            }
        private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

        init {
            contentDescription = context.getString(R.string.letter_index)
        }

        /** The letters in while the list scrolls ([on]) or a finger is on the edge, out a second after. */
        fun awake(on: Boolean) {
            a.cancelLater(hideLater)
            hideLater = null
            if (on || dragging) fadeTo(1f) else hideLater = a.later(1000) { fadeTo(0f) }
        }

        private fun fadeTo(to: Float) {
            if (target == to) return
            target = to
            fade?.cancel()
            fade =
                android.animation.ValueAnimator.ofFloat(shown, to).apply {
                    duration = if (to > 0f) 120 else 240
                    addUpdateListener {
                        shown = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
        }

        private var lastExclTop = -1
        private var lastExclBottom = -1
        private var lastExclW = -1

        private fun step(n: Int) = minOf(height / n.toFloat(), 20 * a.dp)

        private fun alpha(color: Int, f: Float) =
            (color and 0x00FFFFFF) or ((android.graphics.Color.alpha(color) * f).toInt() shl 24)

        override fun onDraw(c: android.graphics.Canvas) {
            val s = adapter.getSections()
            val hasLetters = s.size >= 2
            val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
            if (!hasLetters) {
                if (entries.size <= cols * visibleGridRows()) return
                val pad = 8 * a.dp
                val h = 44 * a.dp
                val y = pad + at * (height - 2 * pad - h).coerceAtLeast(0f)
                val x = if (rtl) 3 * a.dp else width - 7 * a.dp
                fill.color = alpha(if (dragging) m3.primary else m3.onSurfaceVariant, if (dragging) 0.9f else 0.55f)
                c.drawRoundRect(x, y, x + 4 * a.dp, y + h, 2 * a.dp, 2 * a.dp, fill)
                return
            }
            val step = step(s.size)
            val top = (height - step * s.size) / 2
            val bottom = top + step * s.size
            // It sits on the right edge: with gesture navigation a scrub starting there was read as Back and closed the
            // drawer. Android honours up to 200 dp of each edge; the whole strip is asked for, set again as it changes.
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val t = top.toInt()
                val b = bottom.toInt()
                if (t != lastExclTop || b != lastExclBottom || width != lastExclW) {
                    lastExclTop = t
                    lastExclBottom = b
                    lastExclW = width
                    systemGestureExclusionRects = listOf(android.graphics.Rect(0, t, width, b))
                }
            }
            // The thumb runs the list's height, as a scrollbar does; the letters sit centred in it.
            if (shown < 1f) {
                val pad = 8 * a.dp
                val h = 40 * a.dp
                val y = pad + at * (height - 2 * pad - h).coerceAtLeast(0f)
                val x = if (rtl) 3 * a.dp else width - 7 * a.dp
                fill.color = alpha(m3.onSurfaceVariant, 0.55f * (1 - shown))
                c.drawRoundRect(x, y, x + 4 * a.dp, y + h, 2 * a.dp, 2 * a.dp, fill)
            }
            if (shown <= 0f) return
            fill.color = alpha(m3.surfaceHighest, 0.92f * shown)
            c.drawRoundRect(2 * a.dp, top - 4 * a.dp, width - 2 * a.dp, bottom + 4 * a.dp, 10 * a.dp, 10 * a.dp, fill)
            val cx = width / 2f + (if (rtl) -3 else 3) * a.dp
            s.forEachIndexed { i, l ->
                val cy = top + step * i + step / 2
                paint.color = alpha(if (i == current) m3.onSurface else m3.onSurfaceVariant, shown)
                c.drawText(l, cx, cy - (paint.ascent() + paint.descent()) / 2, paint)
                if (i == current && !search.hasFocus()) {
                    paint.color = alpha(m3.signalInk, shown)
                    c.drawCircle(cx + (if (rtl) 10 else -10) * a.dp, cy, 2.5f * a.dp, paint)
                }
            }
        }

        private fun showBubble(letter: String, centerY: Float) {
            letterBubble.text = letter
            val bh = if (letterBubble.height > 0) letterBubble.height.toFloat() else 56 * a.dp
            letterBubble.translationY = (centerY - bh / 2f).coerceIn(0f, (height - bh).coerceAtLeast(0f))
            if (letterBubble.visibility != View.VISIBLE) letterBubble.visibility = View.VISIBLE
        }

        /** Whether [e] lands on the icon of a grid cell shown under this view. */
        private fun overIcon(e: MotionEvent): Boolean {
            val at = IntArray(2)
            for (i in 0 until grid.childCount) {
                val icon = (grid.getChildAt(i) as? IconView)?.takeIf { it.isShown }?.image ?: continue
                icon.getLocationOnScreen(at)
                if (e.rawX >= at[0] && e.rawX < at[0] + icon.width && e.rawY >= at[1] && e.rawY < at[1] + icon.height)
                    return true
            }
            return false
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val s = adapter.getSections()
            val hasLetters = s.size >= 2
            if (!hasLetters && entries.size <= cols * visibleGridRows()) return false
            // At rest the last column's icons keep their taps (#47): on a dense grid they reach under the strip.
            if (e.actionMasked == MotionEvent.ACTION_DOWN && (!hasLetters || shown < 0.5f) && overIcon(e)) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && hasLetters) awake(true)
                    dragging = true
                    parent.requestDisallowInterceptTouchEvent(true)
                    if (hasLetters) {
                        val step = step(s.size)
                        val top = (height - step * s.size) / 2
                        val i = ((e.y - top) / step).toInt().coerceIn(0, s.size - 1)
                        if (i != current) {
                            current = i
                            tick()
                        }
                        showBubble(s[i], top + step * i + step / 2)
                        grid.setSelection(adapter.getPositionForSection(i))
                    } else {
                        val pad = 8 * a.dp
                        val frac = ((e.y - pad) / (height - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
                        at = frac
                        val target = (frac * (adapter.count - 1).coerceAtLeast(0)).toInt()
                        grid.setSelection(target)
                        invalidate()
                    }
                }
                else -> {
                    if (dragging) {
                        dragging = false
                        letterBubble.visibility = View.GONE
                        if (hasLetters) awake(false) else invalidate()
                        if (visible && entries.isNotEmpty()) {
                            val gen = prefetchGen
                            val start =
                                if (grid.isStackFromBottom) maxOf(0, grid.firstVisiblePosition - cols * 3)
                                else (grid.lastVisiblePosition + 1).coerceAtLeast(0)
                            prefetchAhead(start, gen)
                        }
                    }
                }
            }
            return true
        }
    }

    /** A list of [source]'s entries in [host]: the drawer's own, or the neighbouring tab's during a swipe. */
    private inner class Adapter(
        private val source: () -> List<Entry>,
        private val host: () -> GridView,
        private val indexed: Boolean = true,
    ) : BaseAdapter() {
        private val entries
            get() = source()

        private val grid
            get() = host()

        private var sections = listOf<Section>()
        private var letters = arrayOf<String>()

        override fun notifyDataSetChanged() {
            // From the list itself (drawerSections), so the index can't disagree with it; search results have none.
            if (indexed) {
                sections =
                    if (search.text.isNotBlank() || tab == "recent") emptyList()
                    else
                        drawerSections(
                            entries,
                            { e ->
                                when (e) {
                                    is Entry.AppE -> a.repo.label(e.app)
                                    is Entry.FolderE -> e.group.name
                                    is Entry.ShortcutE -> e.label
                                    else -> ""
                                }
                            },
                            { it is Entry.FolderE },
                            a.looks.drawerOrdering(),
                        )
                letters = sections.map { it.letter }.toTypedArray()
            }
            super.notifyDataSetChanged()
        }

        // Stacked from the bottom, GridView right-aligns the short row; padding to whole rows keeps results reading
        // left to right.
        override fun getCount() = if (grid.isStackFromBottom) (entries.size + cols - 1) / cols * cols else entries.size

        /** Fill from bottom pads before the apps, so the short row is the top one and the bottom row is full (#33). */
        val lead
            get() = if (stackFromBottom) count - entries.size else 0

        override fun getItem(pos: Int) = entries.getOrNull(pos - lead)

        override fun getItemId(pos: Int) = pos.toLong()

        override fun isEnabled(pos: Int) = getItem(pos) != null

        override fun getViewTypeCount() = 2

        override fun getItemViewType(pos: Int) = if (getItem(pos) is Entry.AppE) 0 else 1

        override fun getView(pos: Int, convert: View?, parent: ViewGroup): View {
            return (getItem(pos)
                    ?.let { entryView(it, convert) }
                    ?.apply {
                        if (style == DrawerStyle.LIST) setPaddingRelative((8 * a.dp).toInt(), 0, 0, 0)
                        // A filler as tall as a real cell, or GridView misplaces the row. With the cell height known, a
                        // plain view will do:
                        // a real one (a folder, a contact) resolved icons or decoded a photo just to be hidden.
                    }
                    ?: (if (cells.rowHeight > 0) View(a) else entryView(entries[0])).apply {
                        visibility = View.INVISIBLE
                    })
                .apply {
                    if (style == DrawerStyle.LIST) return@apply
                    // Kept, not replaced: GridView marks the first cell it measures forceAdd, and new params lost that,
                    // so the
                    // cell was never attached to the window and accessibility skipped it.
                    (layoutParams as? android.widget.AbsListView.LayoutParams
                            ?: android.widget.AbsListView.LayoutParams(-1, -2).also { layoutParams = it })
                        .height = if (cells.rowHeight > 0) cells.rowHeight else -2
                }
        }

        fun getSections(): Array<String> = letters

        fun getPositionForSection(s: Int) = (sections.getOrNull(s)?.start ?: 0) + lead

        fun getSectionForPosition(p: Int) = sectionAt(sections, p - lead)
    }
}
