package dev.vulcanlauncher.settings

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.applyChoice
import dev.vulcanlauncher.drawer.drawerGrid
import dev.vulcanlauncher.icons.IconStyle
import dev.vulcanlauncher.model.DRAWER_LAND_COLS
import dev.vulcanlauncher.model.DRAWER_LAND_ROWS
import dev.vulcanlauncher.model.DrawerSort
import dev.vulcanlauncher.model.DrawerStyle
import dev.vulcanlauncher.model.choiceName
import dev.vulcanlauncher.model.choiceOf
import dev.vulcanlauncher.model.drawerOrdering
import dev.vulcanlauncher.model.drawerStyle
import dev.vulcanlauncher.model.landGridOf
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.well
import dev.vulcanlauncher.valueName
import kotlin.math.roundToInt

/**
 * Consolidated App drawer settings rows & composite sheets:
 * - Drawer style, background opacity & panel theme
 * - Grid columns/rows, icon size, labels & label size
 * - Drawer search position, pull-to-search & auto keyboard
 * - Sort apps inline chips + contextual Arrange apps action under Manual
 * - Fast scrollbar toggle (AA-readable disabled note under Horizontal pages)
 */

/** Style, background opacity, and panel theme consolidated into one visual row + live wallpaper sheet. */
fun SettingsActivity.drawerStyleOpacityRow(): View {
    val styleChoice = choiceOf("drawerStyle")!!
    val alphaChoice = choiceOf("drawerAlpha")!!
    val themeChoice = choiceOf("drawerTheme")!!

    val currentStyle = looks.drawerStyle()
    val currentAlpha = looks.int("drawerAlpha")
    val currentTheme = looks.str("drawerTheme")
    val isAmoled = looks.str("accent") == "amoled"

    val styleIdxNow = styleChoice.values.indexOf(currentStyle.key).coerceAtLeast(0)
    val themeIdxNow = themeChoice.values.indexOf(currentTheme).coerceAtLeast(0)

    val summary =
        ArrayList<String>()
            .apply {
                add(choiceName(styleChoice, styleIdxNow))
                if (!currentStyle.hasFixedOpacity()) {
                    add("$currentAlpha%")
                }
                if (!isAmoled && currentTheme != "auto") {
                    add(choiceName(themeChoice, themeIdxNow))
                }
            }
            .joinToString(" · ")

    val thumb =
        canvasDrawable(44f, 34f) { c, w, h ->
            drawDrawerMiniThumb(c, w, h, currentStyle, currentAlpha, resolvedPanelDark(currentTheme, isAmoled))
        }

    return thumbRow(getString(R.string.sheet_drawer_style), summary, thumb) {
        var style = currentStyle
        var alphaIdx = alphaChoice.values.indexOf(looks[alphaChoice]).coerceAtLeast(0)
        var themeIdx = themeIdxNow

        val preview =
            DrawerStylePreviewView(this) {
                Triple(
                    style,
                    alphaChoice.values[alphaIdx].toIntOrNull() ?: 100,
                    resolvedPanelDark(themeChoice.values[themeIdx], isAmoled),
                )
            }

        val styleSlot = FrameLayout(this)
        val controlsSlot = FrameLayout(this)
        val themeOptions = themeChoice.values.indices.map { choiceName(themeChoice, it) }

        fun rebuildControls() {
            controlsSlot.removeAllViews()
            val fixedOpacity = style.hasFixedOpacity()
            val opacitySlider =
                sheetSlider(
                    title = getString(alphaChoice.title),
                    valueText = choiceName(alphaChoice, alphaIdx),
                    max = alphaChoice.values.lastIndex,
                    progress = alphaIdx,
                    enabled = !fixedOpacity,
                    disabledSummary = getString(R.string.drawer_opacity_fixed),
                ) { i, valView ->
                    alphaIdx = i
                    valView.text = choiceName(alphaChoice, i)
                    preview.invalidate()
                }

            val themeRow: View =
                if (isAmoled) {
                    wrappingChipsRow(
                        title = getString(themeChoice.title),
                        options = themeOptions,
                        chosen = themeChoice.values.indexOf("dark").coerceAtLeast(0),
                        enabled = false,
                        footer = text(getString(R.string.panels_amoled), 13f, m3.onSurfaceVariant),
                    ) {}
                } else {
                    wrappingChipsRow(
                        title = getString(themeChoice.title),
                        options = themeOptions,
                        chosen = themeIdx,
                        enabled = true,
                    ) { i ->
                        themeIdx = i
                        rebuildControls()
                        preview.invalidate()
                    }
                }

            controlsSlot.addView(sheetPanel(listOf(opacitySlider, themeRow)), FrameLayout.LayoutParams(-1, -2))
        }

        fun rebuildStyleGrid() {
            styleSlot.removeAllViews()
            val items =
                styleChoice.values.mapIndexed { i, key ->
                    val itemStyle = DrawerStyle.of(key)
                    VisualCardItem(
                        label = choiceName(styleChoice, i),
                        drawable = drawerStyleCardDrawable(itemStyle),
                    )
                }
            val chosenIdx = styleChoice.values.indexOf(style.key).coerceAtLeast(0)
            val grid =
                visualCardGrid(items, chosenIdx, columns = 3) { i ->
                    style = DrawerStyle.of(styleChoice.values[i])
                    rebuildStyleGrid()
                    rebuildControls()
                    preview.invalidate()
                }
            styleSlot.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(grid, LinearLayout.LayoutParams(-1, -2))
                    // The cards have no line of their own: the chosen one's goes under them.
                    if (style == DrawerStyle.PAGES)
                        addView(
                            text(getString(R.string.drawerStyle_pages_info), 13f, m3.onSurfaceVariant),
                            LinearLayout.LayoutParams(-1, -2).apply {
                                topMargin = (8 * dp).roundToInt()
                                marginStart = (16 * dp).roundToInt()
                                marginEnd = (16 * dp).roundToInt()
                            },
                        )
                },
                FrameLayout.LayoutParams(-1, -2),
            )
        }

        rebuildStyleGrid()
        rebuildControls()

        val body =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(sheetPreviewStage(preview, wallpaper = true), LinearLayout.LayoutParams(-1, -2))
                addView(
                    styleSlot,
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() },
                )
                addView(
                    controlsSlot,
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() },
                )
            }

        compositeSheet(R.string.sheet_drawer_style, body, staged = true) {
            applyChoice(styleChoice, style.key)
            applyChoice(alphaChoice, alphaChoice.values[alphaIdx])
            if (!isAmoled) {
                applyChoice(themeChoice, themeChoice.values[themeIdx])
            }
            changed()
        }
    }
}

/**
 * The drawer's Grid row (columns, rows, landscape grid) or, with [icons], its Icons & labels row (icon size, labels,
 * label size). Both share one live preview, since the grid decides how large icons can show.
 */
fun SettingsActivity.drawerGridIconsRow(icons: Boolean): View {
    val colsChoice = choiceOf("drawerCols")!!
    val rowsChoice = choiceOf("drawerRows")!!
    val iconChoice = choiceOf("drawerIconSize")!!
    val labelsChoice = choiceOf("drawerLabels")!!
    val labelSizeChoice = choiceOf("drawerLabelSize")!!
    val labelColorChoice = choiceOf("drawerLabelColor")!!
    val landChoice = choiceOf("drawerGridLand")!!

    val currentCols = looks.int("drawerCols")
    val currentRows = looks.int("drawerRows")
    val currentLand = landGridOf(looks[landChoice])
    val currentIconSize = looks.iconDp("drawerIconSize")
    val currentLabels = looks.on("drawerLabels")
    val currentLabelSizeVal = looks[labelSizeChoice]
    val currentLabelColorVal = looks[labelColorChoice]
    val homeLabelSp = looks.int("labelSize")

    val summary =
        ArrayList<String>()
            .apply {
                if (!icons) {
                    add("\u2066$currentCols × $currentRows\u2069")
                    currentLand?.let { (c, r) ->
                        add("${getString(R.string.drawer_grid_landscape)} \u2066$c × $r\u2069")
                    }
                    return@apply
                }
                add("$currentIconSize dp")
                if (!currentLabels) {
                    add("${getString(R.string.set_labels)}: ${getString(R.string.off)}")
                } else {
                    if (currentLabelSizeVal != "home") {
                        val idx = labelSizeChoice.values.indexOf(currentLabelSizeVal)
                        add(if (idx >= 0) choiceName(labelSizeChoice, idx) else "$currentLabelSizeVal sp")
                    }
                    if (currentLabelColorVal != "system") {
                        val idx = labelColorChoice.values.indexOf(currentLabelColorVal)
                        add(if (idx >= 0) choiceName(labelColorChoice, idx) else currentLabelColorVal)
                    }
                }
            }
            .joinToString(" · ")

    val thumb =
        canvasDrawable(44f, 34f) { c, w, h ->
            if (icons) drawDrawerIconThumb(c, w, h, currentIconSize, currentLabels)
            else drawDrawerGridThumb(c, w, h, currentCols, currentRows, currentLabels)
        }
    val title = if (icons) R.string.sheet_icons_labels else R.string.sheet_tab_grid

    return thumbRow(getString(title), summary, thumb) {
        var colsIdx = colsChoice.values.indexOf(looks[colsChoice]).coerceAtLeast(0)
        var rowsIdx = rowsChoice.values.indexOf(looks[rowsChoice]).coerceAtLeast(0)
        var iconIdx = iconChoice.values.indexOf(looks[iconChoice]).coerceAtLeast(0)
        var labelsOn = currentLabels
        var labelSizeIdx = labelSizeChoice.values.indexOf(currentLabelSizeVal).coerceAtLeast(0)
        var labelColorVal = currentLabelColorVal
        var tab = 0
        var landAuto = currentLand == null
        val drawerStyleNow = looks.drawerStyle()
        val listStyle = drawerStyleNow == DrawerStyle.LIST
        val glass = drawerStyleNow == DrawerStyle.GLASS

        fun labelsVisible() = labelsOn || listStyle

        fun resolveDrawerLabelInk(key: String): Int {
            val systemInk = if (glass) withAlpha(m3.onSurface, 0xD9) else m3.onSurface
            if (key == "system") return systemInk
            return runCatching { android.graphics.Color.parseColor(key) }.getOrDefault(systemInk)
        }

        fun labelSizeReadout(i: Int): String {
            val v = labelSizeChoice.values[i]
            return if (v == "home") getString(R.string.drawer_label_same_as_home) else choiceName(labelSizeChoice, i)
        }

        fun spec(): DrawerGridSpec {
            val cols = colsChoice.values[colsIdx].toIntOrNull() ?: currentCols
            val rows = rowsChoice.values[rowsIdx].toIntOrNull() ?: currentRows
            val iconDp = iconChoice.values[iconIdx].toIntOrNull() ?: looks.int("iconSize")
            val rawLabel = labelSizeChoice.values[labelSizeIdx]
            val labelSp = rawLabel.toIntOrNull() ?: homeLabelSp
            return DrawerGridSpec(cols, rows, iconDp, labelsVisible(), labelSp, resolveDrawerLabelInk(labelColorVal))
        }

        // The drawer's cells as they'll be: its grid area now, split by the columns and rows set here, as the drawer
        // splits it (DrawerCells.kt). Unknown (no hint) until the drawer has been opened.
        val (areaW, areaH) = home.drawerOrNull?.cellArea ?: (0 to 0)
        val screen = resources.displayMetrics
        val sizeHint = sizeHint()
        var shown = 0
        val long = maxOf(screen.widthPixels, screen.heightPixels)
        val short = minOf(screen.widthPixels, screen.heightPixels)

        fun clampLand(p: Pair<Int, Int>) =
            p.first.coerceIn(DRAWER_LAND_COLS.first, DRAWER_LAND_COLS.last) to
                p.second.coerceIn(DRAWER_LAND_ROWS.first, DRAWER_LAND_ROWS.last)

        // The landscape grid Automatic gives: the portrait one, scaled to the screen turned sideways.
        fun autoLand() = clampLand(spec().let { drawerGrid(it.cols, it.rows, "auto", long, short) })
        var land = clampLand(currentLand ?: autoLand())

        fun fitDrawer() {
            val s = spec()
            if (listStyle) {
                // List rows wrap their content and never shrink icons, so there is no fit cap to hint at.
                shown = 0
                sizeHint.visibility = View.GONE
                return
            }
            val (cols, rows) =
                if (tab == 1) (if (landAuto) autoLand() else land)
                else
                    drawerGrid(
                            s.cols,
                            s.rows,
                            if (landAuto) "auto" else "${land.first}x${land.second}",
                            screen.widthPixels,
                            screen.heightPixels,
                        )
                        .let { if (landAuto) clampLand(it) else it }
            // Glass draws its labels a size smaller (Drawer.iconStyle).
            val labelSp = s.labelSp - if (glass) 1f else 0f
            val style =
                IconStyle(
                    (s.iconDp * dp).toInt(),
                    s.labels,
                    labelSp,
                    0,
                    false,
                    false,
                    font = looks.str("labelFont"),
                    lines = looks.int("labelLines"),
                    exactSize = looks.on("exactIconSize"),
                )
            // On the landscape tab, show the cell area the screen has turned sideways.
            val cellW = (if (tab == 1) areaH else areaW) / cols
            val cellH = (if (tab == 1) areaW else areaH) / rows
            shown = shownIconDp(style, cellW, cellH)
            sizeHint.showFit(shown, s.iconDp) { getString(R.string.icon_size_fits, shown, cols, rows) }
        }
        fitDrawer()

        val preview =
            DrawerGridPreviewView(this) {
                // The icons as large as the drawer shows them, on the grid of the tab that's open.
                val s = spec()
                val iconDp = if (shown > 0) minOf(shown, s.iconDp) else s.iconDp
                if (tab == 0) DrawerGridSpec(s.cols, s.rows, iconDp, s.labels, s.labelSp, s.labelColor)
                else
                    (if (landAuto) autoLand() else land).let { (c, r) ->
                        DrawerGridSpec(c, r, iconDp, s.labels, s.labelSp, s.labelColor)
                    }
            }

        fun redraw() {
            fitDrawer()
            preview.invalidate()
        }

        val labelSizeSlot = FrameLayout(this)
        val labelColorSlot = FrameLayout(this)

        fun rebuildLabelColorRow() {
            labelColorSlot.removeAllViews()
            labelColorSlot.addView(
                colorLinkRow(
                    labelColorChoice,
                    labelColorVal,
                    enabled = labelsVisible(),
                    disabledSummary = getString(R.string.labels_off_unused),
                ) { picked ->
                    labelColorVal = picked
                    rebuildLabelColorRow()
                    redraw()
                },
                FrameLayout.LayoutParams(-1, -2),
            )
        }

        fun rebuildLabelSizeRow() {
            labelSizeSlot.removeAllViews()
            labelSizeSlot.addView(
                sameAsHomeSlider(
                    title = getString(labelSizeChoice.title),
                    values = labelSizeChoice.values,
                    homeValue = "home",
                    initial = labelSizeIdx,
                    ownStart = labelSizeChoice.values.indexOf(homeLabelSp.toString()).coerceAtLeast(1),
                    homeText = "$homeLabelSp sp",
                    readout = ::labelSizeReadout,
                    enabled = labelsVisible(),
                    disabledSummary = getString(R.string.labels_off_unused),
                ) { i ->
                    labelSizeIdx = i
                    redraw()
                },
                FrameLayout.LayoutParams(-1, -2),
            )
        }

        rebuildLabelSizeRow()
        rebuildLabelColorRow()

        val colsSlider =
            sheetSlider(
                title = getString(colsChoice.title),
                valueText = choiceName(colsChoice, colsIdx),
                max = colsChoice.values.lastIndex,
                progress = colsIdx,
            ) { i, valView ->
                colsIdx = i
                valView.text = choiceName(colsChoice, i)
                redraw()
            }

        val rowsSlider =
            sheetSlider(
                title = getString(rowsChoice.title),
                valueText = choiceName(rowsChoice, rowsIdx),
                max = rowsChoice.values.lastIndex,
                progress = rowsIdx,
            ) { i, valView ->
                rowsIdx = i
                valView.text = choiceName(rowsChoice, i)
                redraw()
            }

        val iconSlider =
            sameAsHomeSlider(
                title = getString(iconChoice.title),
                values = iconChoice.values,
                homeValue = "home",
                initial = iconIdx,
                ownStart = iconChoice.values.indexOf(looks.int("iconSize").toString()).coerceAtLeast(1),
                homeText = "${looks.int("iconSize")} dp",
                readout = { sizeName(iconChoice, it) },
                note = null,
            ) { i ->
                iconIdx = i
                redraw()
            }

        val labelsToggle =
            sheetToggle(
                title = getString(labelsChoice.title),
                checked = labelsVisible(),
                enabled = !listStyle,
            ) { on ->
                labelsOn = on
                rebuildLabelSizeRow()
                rebuildLabelColorRow()
                redraw()
            }

        // Landscape: Automatic (the portrait grid, scaled), or a grid of its own (Nova's landscape drawer grid).
        val landSlot = FrameLayout(this)

        fun rebuildLand() {
            landSlot.removeAllViews()
            val auto = autoLand()
            if (landAuto) land = auto
            val gridSlider = { title: Int, range: IntRange, value: Int, set: (Int) -> Unit ->
                sheetSlider(
                    title = getString(title),
                    valueText = value.toString(),
                    max = range.last - range.first,
                    progress = (value - range.first).coerceIn(0, range.last - range.first),
                    enabled = !landAuto,
                ) { i, valView ->
                    set(range.first + i)
                    valView.text = (range.first + i).toString()
                    redraw()
                }
            }
            landSlot.addView(
                sheetPanel(
                    listOf(
                        sheetToggle(
                            title = getString(R.string.drawer_grid_land_auto),
                            summary =
                                getString(R.string.drawer_grid_land_auto_info, auto.first, auto.second) +
                                    // Home is held upright: say why this tab changes nothing yet.
                                    (if (effectiveOrientation() == "portrait")
                                        "\n" + getString(R.string.drawer_grid_land_portrait)
                                    else ""),
                            checked = landAuto,
                        ) { on ->
                            landAuto = on
                            rebuildLand()
                            redraw()
                        },
                        gridSlider(R.string.set_drawerCols, DRAWER_LAND_COLS, land.first) { land = it to land.second },
                        gridSlider(R.string.set_drawerRows, DRAWER_LAND_ROWS, land.second) { land = land.first to it },
                    ),
                ),
                FrameLayout.LayoutParams(-1, -2),
            )
        }
        rebuildLand()

        val deck = sheetTabDeck(listOf(sheetPanel(listOf(colsSlider, rowsSlider)), landSlot), tab)
        val tabsHolder = FrameLayout(this)

        fun rebuildTabs() {
            tabsHolder.removeAllViews()
            tabsHolder.addView(
                sheetTabs(
                    listOf(getString(R.string.drawer_grid_portrait), getString(R.string.drawer_grid_landscape)),
                    tab,
                ) {
                    tab = it
                    if (it == 1) rebuildLand()
                    for (i in 0 until deck.childCount) deck.getChildAt(i).apply {
                        visibility = if (i == it) View.VISIBLE else View.INVISIBLE
                        importantForAccessibility =
                            if (i == it) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    }
                    rebuildTabs()
                    redraw()
                },
                FrameLayout.LayoutParams(-1, -2),
            )
        }
        rebuildTabs()

        val body =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(sheetPreviewStage(preview, wallpaper = false), LinearLayout.LayoutParams(-1, -2))
                val gap = { top: Float ->
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = (top * dp).roundToInt() }
                }
                if (icons) {
                    addView(sheetPanel(listOf(iconSlider, labelsToggle, labelSizeSlot, labelColorSlot)), gap(10f))
                    addView(sizeHint, gap(6f))
                } else {
                    addView(tabsHolder, gap(14f))
                    addView(deck, gap(10f))
                    // More columns or rows can shrink the icons: say so here too.
                    addView(sizeHint, gap(6f))
                }
            }

        compositeSheet(title, body, staged = true) {
            if (icons) {
                applyChoice(iconChoice, iconChoice.values[iconIdx])
                applyChoice(labelsChoice, if (labelsOn) "on" else "off")
                applyChoice(labelSizeChoice, labelSizeChoice.values[labelSizeIdx])
                applyChoice(labelColorChoice, labelColorVal)
            } else {
                applyChoice(colsChoice, colsChoice.values[colsIdx])
                applyChoice(rowsChoice, rowsChoice.values[rowsIdx])
                applyChoice(landChoice, if (landAuto) "auto" else "${land.first}x${land.second}")
            }
            changed()
        }
    }
}

/** Drawer search bar position, pull-down-to-search, and auto keyboard consolidated into one visual row + sheet. */
fun SettingsActivity.drawerSearchRow(): View {
    val searchChoice = choiceOf("drawerSearch")!!
    val pullChoice = choiceOf("pullToSearch")!!
    val keyboardChoice = choiceOf("showKeyboard")!!

    val currentSearch = looks.str("drawerSearch")
    val currentPull = looks.on("pullToSearch")
    val currentKeyboard = looks.on("showKeyboard")
    val currentStyle = looks.drawerStyle()

    val searchIdxNow = searchChoice.values.indexOf(currentSearch).coerceAtLeast(0)

    val summary =
        ArrayList<String>()
            .apply {
                add(choiceName(searchChoice, searchIdxNow))
                if (currentPull) add(getString(pullChoice.title))
                if (currentKeyboard && currentSearch != "off") add(getString(keyboardChoice.title))
            }
            .joinToString(" · ")

    val resolvedPos = resolveDrawerSearchPosition(currentSearch, currentStyle)
    val thumb =
        canvasDrawable(44f, 34f) { c, w, h ->
            drawDrawerSearchSchematic(c, w, h, resolvedPos, small = true)
        }

    return thumbRow(getString(R.string.sheet_drawer_search), summary, thumb) {
        var searchIdx = searchIdxNow
        var pullOn = currentPull
        var keyboardOn = currentKeyboard

        val cardsSlot = FrameLayout(this)
        val togglesSlot = FrameLayout(this)

        fun rebuildToggles() {
            togglesSlot.removeAllViews()
            val searchOff = searchChoice.values[searchIdx] == "off"
            val pullToggle =
                sheetToggle(
                    title = getString(pullChoice.title),
                    summary = if (pullChoice.info != 0) getString(pullChoice.info) else null,
                    checked = pullOn,
                ) { on ->
                    pullOn = on
                }
            val keyboardToggle =
                sheetToggle(
                    title = getString(keyboardChoice.title),
                    summary = if (searchOff) getString(R.string.search_bar_off_unused) else null,
                    checked = keyboardOn,
                    enabled = !searchOff,
                ) { on ->
                    keyboardOn = on
                }
            togglesSlot.addView(sheetPanel(listOf(pullToggle, keyboardToggle)), FrameLayout.LayoutParams(-1, -2))
        }

        fun rebuildCards() {
            cardsSlot.removeAllViews()
            val items =
                searchChoice.values.mapIndexed { i, value ->
                    val pos = resolveDrawerSearchPosition(value, currentStyle)
                    VisualCardItem(
                        label = choiceName(searchChoice, i),
                        drawable =
                            canvasDrawable(62f, 44f) { c, w, h ->
                                drawDrawerSearchSchematic(c, w, h, pos, small = false)
                            },
                    )
                }
            cardsSlot.addView(
                visualCardGrid(items, searchIdx, columns = 2) { i ->
                    searchIdx = i
                    rebuildCards()
                    rebuildToggles()
                },
                FrameLayout.LayoutParams(-1, -2),
            )
        }

        rebuildCards()
        rebuildToggles()

        val body =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(cardsSlot, LinearLayout.LayoutParams(-1, -2))
                addView(
                    togglesSlot,
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = (14 * dp).roundToInt() },
                )
            }

        compositeSheet(R.string.sheet_drawer_search, body, staged = true) {
            applyChoice(searchChoice, searchChoice.values[searchIdx])
            applyChoice(pullChoice, if (pullOn) "on" else "off")
            applyChoice(keyboardChoice, if (keyboardOn) "on" else "off")
            changed()
        }
    }
}

/** Sort apps inline wrapping chips + contextual Arrange apps tonal action row when Manual sort is active. */
fun SettingsActivity.drawerSortRow(): View {
    val sortChoice = choiceOf("drawerSort")!!
    val currentSort = looks.drawerOrdering().sort
    val chosen = sortChoice.values.indexOf(currentSort.key).coerceAtLeast(0)
    val options = sortChoice.values.indices.map { choiceName(sortChoice, it) }

    val footer: View? =
        if (currentSort == DrawerSort.MANUAL) {
            val bg = if (m3.housing) well(12 * dp) else rounded(m3.surfaceHigh, 12 * dp, m3.outlineVariant, dp)
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (52 * dp).roundToInt()
                val hPad = (12 * dp).roundToInt()
                val vPad = (8 * dp).roundToInt()
                setPaddingRelative(hPad, vPad, hPad, vPad)
                background = pressable(bg, 12 * dp)
                addView(
                    ImageView(context).apply {
                        setImageDrawable(symbol("drag", m3.onSurface))
                        scaleType = ImageView.ScaleType.CENTER
                    },
                    LinearLayout.LayoutParams((24 * dp).roundToInt(), (24 * dp).roundToInt()).apply {
                        marginEnd = (12 * dp).roundToInt()
                    },
                )
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(text(getString(R.string.arrange_apps), 14.5f, m3.onSurface, medium = true))
                        addView(text(getString(R.string.drawer_arrange_manual_hint), 13f, m3.onSurfaceVariant))
                    },
                    LinearLayout.LayoutParams(0, -2, 1f),
                )
                setOnClickListener {
                    tick()
                    arrangeTab("", home.drawer.tabOrderKeys(""))
                }
            }
        } else null

    return wrappingChipsRow(
        title = getString(sortChoice.title),
        options = options,
        chosen = chosen,
        footer = footer,
    ) { i ->
        applyChoice(sortChoice, sortChoice.values[i])
        changed()
    }
}

/** How the drawer comes in: slides up, zooms or fades (Nova's drawer animation). */
fun SettingsActivity.drawerAnimRow(): View {
    val c = choiceOf("drawerAnim")!!
    return segmentedRow(
        title = getString(c.title),
        options = c.values.indices.map { choiceName(c, it) },
        chosen = c.values.indexOf(looks[c]).coerceAtLeast(0),
    ) { i ->
        applyChoice(c, c.values[i])
        changed()
    }
}

/** The frequently used row: off, apps, or apps with the shortcuts used most under them (Nova's suggested shortcuts). */
fun SettingsActivity.drawerFrequentRow(): View {
    val c = choiceOf("frequent")!!
    return wrappingChipsRow(
        title = getString(c.title),
        options = c.values.indices.map { choiceName(c, it) },
        chosen = c.values.indexOf(looks[c]).coerceAtLeast(0),
    ) { i ->
        applyChoice(c, c.values[i])
        changed()
    }
}

/** Fast scrollbar toggle; explains clearly why it is inactive under Horizontal pages without dimming text. */
fun SettingsActivity.drawerFastScrollRow(): View {
    val c = choiceOf("fastScroll")!!
    val inPages = looks.drawerStyle() == DrawerStyle.PAGES
    return sheetToggle(
        title = getString(c.title),
        summary =
            when {
                inPages -> getString(R.string.drawer_fast_scroll_pages)
                c.info != 0 -> getString(c.info)
                else -> null
            },
        checked = looks.on("fastScroll"),
        enabled = !inPages,
    ) { on ->
        applyChoice(c, if (on) "on" else "off")
    }
}

// ---- Private drawing helpers & live preview views ----

private fun DrawerStyle.hasFixedOpacity(): Boolean = this == DrawerStyle.GLASS || this == DrawerStyle.HOUSING

private fun SettingsActivity.resolvedPanelDark(theme: String, amoled: Boolean): Boolean =
    when {
        amoled -> true
        theme == "dark" -> true
        theme == "light" -> false
        else -> m3.dark
    }

private fun resolveDrawerSearchPosition(search: String, style: DrawerStyle): String =
    when (search) {
        "style" -> if (style == DrawerStyle.GLASS || style == DrawerStyle.HOUSING) "bottom" else "top"
        else -> search
    }

/** Mini 44×34 dp row thumbnail showing the active drawer style schematic. */
private fun SettingsActivity.drawDrawerMiniThumb(
    c: Canvas,
    w: Float,
    h: Float,
    style: DrawerStyle,
    alphaPercent: Int,
    dark: Boolean,
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val r = RectF()
    val pad = 2f * dp
    val corner = 6f * dp
    val left = pad
    val top = pad
    val right = w - pad
    val bottom = h - pad
    val innerW = right - left
    val innerH = bottom - top

    // Subtle dusk wallpaper underlayer so Glass & low-opacity styles read clearly.
    paint.style = Paint.Style.FILL
    paint.shader =
        LinearGradient(
            left,
            top,
            right,
            bottom,
            0xFF394959.toInt(),
            0xFF1F2730.toInt(),
            Shader.TileMode.CLAMP,
        )
    r.set(left, top, right, bottom)
    c.drawRoundRect(r, corner, corner, paint)
    paint.shader = null

    val panelTop = if (style == DrawerStyle.HOUSING) top + innerH * 0.14f else top
    val panelBase =
        when (style) {
            DrawerStyle.HOUSING -> if (dark) 0xFF2B2B28.toInt() else 0xFFE8E5DF.toInt()
            DrawerStyle.GLASS -> if (dark) 0x9920262E.toInt() else 0xB8F3F5F8.toInt()
            DrawerStyle.GRID,
            DrawerStyle.LIST,
            DrawerStyle.PAGES -> {
                val base = if (dark) 0xFF1E1E20.toInt() else 0xFFF5F4F0.toInt()
                withAlpha(base, (alphaPercent * 255f / 100f).roundToInt())
            }
        }
    paint.color = panelBase
    r.set(left, panelTop, right, bottom)
    c.drawRoundRect(r, corner, corner, paint)

    val lightPanel =
        when (style) {
            DrawerStyle.HOUSING -> !dark
            DrawerStyle.GLASS -> !dark
            else -> !dark && alphaPercent >= 40
        }
    val tileColor = if (lightPanel) 0xCC4B4A46.toInt() else 0xCCE5E3DD.toInt()
    val barColor = if (lightPanel) 0x4D2A2A28 else 0x4DFFFFFF

    val gx = left + 4f * dp
    val gw = innerW - 8f * dp
    when (style) {
        DrawerStyle.HOUSING -> {
            drawMiniGridCells(c, paint, r, gx, panelTop + 3.5f * dp, gw, innerH * 0.50f, 3, 2, tileColor, 2f * dp)
            paint.color = if (dark) 0xFF1E1E1C.toInt() else 0xFFD2CFC8.toInt()
            val by = bottom - 6.5f * dp
            r.set(gx, by, gx + gw, by + 4f * dp)
            c.drawRoundRect(r, 2f * dp, 2f * dp, paint)
            paint.color = tileColor
            c.drawCircle(gx + 3f * dp, by + 2f * dp, 1.1f * dp, paint)
        }
        DrawerStyle.GLASS -> {
            drawMiniGridCells(c, paint, r, gx, top + 4f * dp, gw, innerH * 0.54f, 3, 2, tileColor, 2f * dp)
            paint.color = if (dark) 0x44FFFFFF else 0xAAFFFFFF.toInt()
            val by = bottom - 6.5f * dp
            r.set(gx, by, gx + gw, by + 4f * dp)
            c.drawRoundRect(r, 2f * dp, 2f * dp, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 0.8f * dp
            paint.color = if (dark) 0x55FFFFFF else 0xAAFFFFFF.toInt()
            r.set(left + 0.5f * dp, top + 0.5f * dp, right - 0.5f * dp, bottom - 0.5f * dp)
            c.drawRoundRect(r, corner, corner, paint)
            paint.style = Paint.Style.FILL
        }
        DrawerStyle.GRID -> {
            paint.color = barColor
            r.set(gx, top + 3f * dp, gx + gw - 3f * dp, top + 6.5f * dp)
            c.drawRoundRect(r, 1.8f * dp, 1.8f * dp, paint)
            drawMiniGridCells(
                c,
                paint,
                r,
                gx,
                top + 9f * dp,
                gw - 3.5f * dp,
                innerH - 12f * dp,
                3,
                2,
                tileColor,
                2f * dp,
            )
            paint.color = tileColor
            r.set(right - 3.5f * dp, top + 9f * dp, right - 2f * dp, top + 18f * dp)
            c.drawRoundRect(r, dp, dp, paint)
        }
        DrawerStyle.LIST -> {
            paint.color = barColor
            r.set(gx, top + 3f * dp, gx + gw, top + 6.5f * dp)
            c.drawRoundRect(r, 1.8f * dp, 1.8f * dp, paint)
            val rowH = (innerH - 11f * dp) / 3f
            for (row in 0 until 3) {
                val ry = top + 9f * dp + row * rowH
                paint.color = tileColor
                r.set(gx, ry, gx + 4.5f * dp, ry + 4.5f * dp)
                c.drawRoundRect(r, 1.4f * dp, 1.4f * dp, paint)
                paint.color = withAlpha(tileColor, 0xB0)
                r.set(gx + 7f * dp, ry + 1.2f * dp, gx + gw - 2f * dp, ry + 3.2f * dp)
                c.drawRoundRect(r, dp, dp, paint)
            }
        }
        DrawerStyle.PAGES -> {
            paint.color = barColor
            r.set(gx, top + 3f * dp, gx + gw, top + 6.5f * dp)
            c.drawRoundRect(r, 1.8f * dp, 1.8f * dp, paint)
            drawMiniGridCells(c, paint, r, gx, top + 8.5f * dp, gw, innerH - 15.5f * dp, 3, 2, tileColor, 2f * dp)
            val dotY = bottom - 3.2f * dp
            val cx = (left + right) / 2f
            for (d in -1..1) {
                paint.color = if (d == 0) m3.signal else withAlpha(tileColor, 0x70)
                c.drawCircle(cx + d * 4.5f * dp, dotY, if (d == 0) 1.5f * dp else 1.1f * dp, paint)
            }
        }
    }
}

/** Phone schematic card graphic for Pattern #06 visualCardGrid inside Drawer style sheet. */
private fun SettingsActivity.drawerStyleCardDrawable(style: DrawerStyle): Drawable =
    canvasDrawable(40f, 48f) { c, w, h ->
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = RectF()
        val pad = 2f * dp
        val corner = 8f * dp
        val left = pad
        val top = pad
        val right = w - pad
        val bottom = h - pad
        val innerW = right - left
        val innerH = bottom - top

        // Phone bezel backdrop
        paint.style = Paint.Style.FILL
        paint.color = m3.surfaceContainer
        r.set(left, top, right, bottom)
        c.drawRoundRect(r, corner, corner, paint)

        when (style) {
            DrawerStyle.HOUSING -> {
                // Wallpaper sliver at top
                paint.color = 0xFF33404E.toInt()
                r.set(left, top, right, top + innerH * 0.26f)
                c.drawRoundRect(r, corner, corner, paint)
                // Raised warm housing drawer sheet
                val st = top + innerH * 0.14f
                paint.color = if (m3.dark) 0xFF32322E.toInt() else 0xFFE9E7E2.toInt()
                r.set(left, st, right, bottom)
                c.drawRoundRect(r, corner, corner, paint)
                drawMiniGridCells(
                    c,
                    paint,
                    r,
                    left + 5f * dp,
                    st + 5f * dp,
                    innerW - 10f * dp,
                    bottom - st - 18f * dp,
                    3,
                    3,
                    if (m3.dark) 0xFF4B4B45.toInt() else 0xFFF7F6F2.toInt(),
                    2.4f * dp,
                )
                // Recessed bottom search well
                paint.color = if (m3.dark) 0xFF20201E.toInt() else 0xFFD2CFC8.toInt()
                r.set(left + 5f * dp, bottom - 10f * dp, right - 5f * dp, bottom - 4f * dp)
                c.drawRoundRect(r, 3f * dp, 3f * dp, paint)
                paint.color = m3.signal
                c.drawCircle(left + 8.5f * dp, bottom - 7f * dp, 1.3f * dp, paint)
            }
            DrawerStyle.GLASS -> {
                paint.shader =
                    LinearGradient(
                        left,
                        top,
                        right,
                        bottom,
                        0xFF3D5166.toInt(),
                        0xFF1F2731.toInt(),
                        Shader.TileMode.CLAMP,
                    )
                r.set(left, top, right, bottom)
                c.drawRoundRect(r, corner, corner, paint)
                paint.shader = null

                paint.color = 0x33FFFFFF
                r.set(left + 1.5f * dp, top + 1.5f * dp, right - 1.5f * dp, bottom - 1.5f * dp)
                c.drawRoundRect(r, corner - dp, corner - dp, paint)

                drawMiniGridCells(
                    c,
                    paint,
                    r,
                    left + 5f * dp,
                    top + 6f * dp,
                    innerW - 10f * dp,
                    innerH - 21f * dp,
                    3,
                    3,
                    0xDDF2F5F8.toInt(),
                    2.4f * dp,
                )
                // Frosted bottom search pill
                paint.color = 0x55FFFFFF
                r.set(left + 5f * dp, bottom - 10.5f * dp, right - 5f * dp, bottom - 4.5f * dp)
                c.drawRoundRect(r, 3f * dp, 3f * dp, paint)
            }
            DrawerStyle.GRID -> {
                paint.color = m3.surfaceHighest
                r.set(left + 5f * dp, top + 5f * dp, right - 5f * dp, top + 10.5f * dp)
                c.drawRoundRect(r, 2.8f * dp, 2.8f * dp, paint)
                drawMiniGridCells(
                    c,
                    paint,
                    r,
                    left + 5f * dp,
                    top + 14f * dp,
                    innerW - 13f * dp,
                    innerH - 19f * dp,
                    3,
                    3,
                    withAlpha(m3.onSurfaceVariant, 0xB8),
                    2.4f * dp,
                )
                // Vertical scrollbar track + thumb
                paint.color = m3.outlineVariant
                r.set(right - 5f * dp, top + 14f * dp, right - 3.5f * dp, bottom - 5f * dp)
                c.drawRoundRect(r, dp, dp, paint)
                paint.color = m3.signal
                r.set(right - 5f * dp, top + 17f * dp, right - 3.5f * dp, top + 28f * dp)
                c.drawRoundRect(r, dp, dp, paint)
            }
            DrawerStyle.LIST -> {
                paint.color = m3.surfaceHighest
                r.set(left + 5f * dp, top + 5f * dp, right - 5f * dp, top + 10.5f * dp)
                c.drawRoundRect(r, 2.8f * dp, 2.8f * dp, paint)
                val startY = top + 14.5f * dp
                val step = (bottom - startY - 4f * dp) / 4f
                for (row in 0 until 4) {
                    val y = startY + row * step
                    paint.color = withAlpha(m3.onSurfaceVariant, 0xC4)
                    r.set(left + 5f * dp, y, left + 11.5f * dp, y + 6.5f * dp)
                    c.drawRoundRect(r, 1.8f * dp, 1.8f * dp, paint)
                    paint.color = withAlpha(m3.onSurfaceVariant, 0x99)
                    r.set(left + 14f * dp, y + 1.2f * dp, right - 6f * dp, y + 3.2f * dp)
                    c.drawRoundRect(r, dp, dp, paint)
                    paint.color = withAlpha(m3.onSurfaceVariant, 0x55)
                    r.set(left + 14f * dp, y + 4.4f * dp, right - 12f * dp, y + 5.8f * dp)
                    c.drawRoundRect(r, dp, dp, paint)
                }
            }
            DrawerStyle.PAGES -> {
                paint.color = m3.surfaceHighest
                r.set(left + 5f * dp, top + 5f * dp, right - 5f * dp, top + 10.5f * dp)
                c.drawRoundRect(r, 2.8f * dp, 2.8f * dp, paint)
                drawMiniGridCells(
                    c,
                    paint,
                    r,
                    left + 5f * dp,
                    top + 14.5f * dp,
                    innerW - 10f * dp,
                    innerH - 25f * dp,
                    3,
                    3,
                    withAlpha(m3.onSurfaceVariant, 0xB8),
                    2.4f * dp,
                )
                val dotY = bottom - 6f * dp
                val cx = (left + right) / 2f
                for (d in -1..1) {
                    paint.color = if (d == 0) m3.signal else m3.outline
                    c.drawCircle(cx + d * 5.5f * dp, dotY, if (d == 0) 2f * dp else 1.3f * dp, paint)
                }
            }
        }

        // Subtle phone outline
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp
        paint.color = m3.outlineVariant
        r.set(left, top, right, bottom)
        c.drawRoundRect(r, corner, corner, paint)
    }

/** Draws a tidy cols × rows grid of rounded icon squares inside a rectangle. */
private fun drawMiniGridCells(
    c: Canvas,
    paint: Paint,
    r: RectF,
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    cols: Int,
    rows: Int,
    color: Int,
    radius: Float,
) {
    if (cols <= 0 || rows <= 0 || w <= 0f || h <= 0f) return
    val cw = w / cols
    val ch = h / rows
    val size = minOf(cw, ch) * 0.64f
    paint.style = Paint.Style.FILL
    paint.color = color
    for (row in 0 until rows) {
        val cy = y + (row + 0.5f) * ch
        for (col in 0 until cols) {
            val cx = x + (col + 0.5f) * cw
            r.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
            c.drawRoundRect(r, radius.coerceAtMost(size * 0.35f), radius.coerceAtMost(size * 0.35f), paint)
        }
    }
}

/** Mini 44×34 dp grid thumbnail reflecting current drawer columns, rows, and labels toggle. */
private fun SettingsActivity.drawDrawerGridThumb(
    c: Canvas,
    w: Float,
    h: Float,
    cols: Int,
    rows: Int,
    labels: Boolean,
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val r = RectF()
    val pad = 3.5f * dp
    val availW = w - pad * 2f
    val availH = h - pad * 2f
    val drawCols = cols.coerceIn(3, 5)
    val drawRows = rows.coerceIn(3, 4)
    val cw = availW / drawCols
    val ch = availH / drawRows
    val iconSize = minOf(cw * 0.66f, ch * if (labels) 0.56f else 0.72f).coerceAtLeast(3f * dp)

    paint.style = Paint.Style.FILL
    for (row in 0 until drawRows) {
        val cellTop = pad + row * ch
        for (col in 0 until drawCols) {
            val cx = pad + (col + 0.5f) * cw
            val iconTop = if (labels) cellTop + (ch - iconSize - 2.2f * dp) * 0.5f else cellTop + (ch - iconSize) * 0.5f
            paint.color = if (row == 0 && col == 0) m3.onSurface else withAlpha(m3.onSurfaceVariant, 0xA8)
            r.set(cx - iconSize / 2f, iconTop, cx + iconSize / 2f, iconTop + iconSize)
            val rad = (iconSize * 0.28f).coerceAtLeast(dp * 0.6f)
            c.drawRoundRect(r, rad, rad, paint)
            if (labels) {
                paint.color = withAlpha(m3.onSurfaceVariant, 0x6E)
                val lw = (iconSize * 0.92f).coerceAtMost(cw * 0.78f)
                val ly = iconTop + iconSize + 1.1f * dp
                r.set(cx - lw / 2f, ly, cx + lw / 2f, ly + 1.1f * dp)
                c.drawRoundRect(r, 0.5f * dp, 0.5f * dp, paint)
            }
        }
    }
}

/** Mini 44×34 dp thumbnail: one drawer icon at its size, with a label bar when labels are on. */
private fun SettingsActivity.drawDrawerIconThumb(c: Canvas, w: Float, h: Float, iconDp: Int, labels: Boolean) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = m3.onSurface }
    val size = (11f + ((iconDp - 32f) / 64f).coerceIn(0f, 1f) * 8f) * dp
    val cy = if (labels) h * 0.42f else h * 0.5f
    val rad = size * 0.28f
    c.drawRoundRect(w / 2f - size / 2f, cy - size / 2f, w / 2f + size / 2f, cy + size / 2f, rad, rad, paint)
    if (!labels) return
    paint.color = withAlpha(m3.onSurfaceVariant, 0x8C)
    val y = cy + size / 2f + 3f * dp
    c.drawRoundRect(w / 2f - 8 * dp, y, w / 2f + 8 * dp, y + 2f * dp, dp, dp, paint)
}

/** Mini drawer schematic showing the signal-orange search bar in its resolved position (top / bottom / off). */
private fun SettingsActivity.drawDrawerSearchSchematic(
    c: Canvas,
    w: Float,
    h: Float,
    resolvedPos: String,
    small: Boolean,
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val r = RectF()
    val pad = (if (small) 2f else 3f) * dp
    val corner = (if (small) 5.5f else 7.5f) * dp
    val left = pad
    val top = pad
    val right = w - pad
    val bottom = h - pad
    val innerW = right - left
    val innerH = bottom - top

    paint.style = Paint.Style.FILL
    paint.color = if (small) m3.surfaceContainer else m3.surface
    r.set(left, top, right, bottom)
    c.drawRoundRect(r, corner, corner, paint)

    val gx = left + (if (small) 4f else 6f) * dp
    val gw = innerW - (if (small) 8f else 12f) * dp
    val barH = (if (small) 5f else 7f) * dp
    val gap = (if (small) 2.5f else 3.5f) * dp
    val tileColor = withAlpha(m3.onSurfaceVariant, 0xA8)
    val tileRad = (if (small) 1.6f else 2.2f) * dp

    fun drawSearchPill(y: Float) {
        paint.color = if (small) m3.onSurface else m3.signal
        r.set(gx, y, gx + gw, y + barH)
        c.drawRoundRect(r, barH / 2f, barH / 2f, paint)
        paint.color = if (small) withAlpha(m3.surface, 0xE6) else withAlpha(0xFFFFFFFF.toInt(), 0xD8)
        c.drawCircle(gx + barH * 0.55f, y + barH / 2f, barH * 0.24f, paint)
    }

    when (resolvedPos) {
        "top" -> {
            val by = top + gap
            drawSearchPill(by)
            val gridTop = by + barH + gap
            drawMiniGridCells(c, paint, r, gx, gridTop, gw, bottom - gridTop - gap, 4, 2, tileColor, tileRad)
        }
        "bottom" -> {
            val by = bottom - gap - barH
            drawMiniGridCells(c, paint, r, gx, top + gap, gw, by - top - gap * 2f, 4, 2, tileColor, tileRad)
            drawSearchPill(by)
        }
        else -> {
            drawMiniGridCells(c, paint, r, gx, top + gap, gw, innerH - gap * 2f, 4, 3, tileColor, tileRad)
        }
    }

    paint.style = Paint.Style.STROKE
    paint.strokeWidth = dp
    paint.color = m3.outlineVariant
    r.set(left, top, right, bottom)
    c.drawRoundRect(r, corner, corner, paint)
}

/** Live wallpaper mini-drawer preview inside [drawerStyleOpacityRow] sheet. */
private class DrawerStylePreviewView(
    private val a: SettingsActivity,
    private val state: () -> Triple<DrawerStyle, Int, Boolean>,
) : View(a) {
    private val dp = a.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val clipPath = android.graphics.Path()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast((180 * dp).roundToInt())
        setMeasuredDimension(w, a.scaledPreviewHeight(fraction = 0.14f, minDp = 72f, maxDp = 104f))
    }

    override fun onDraw(canvas: Canvas) {
        val (style, alphaPercent, dark) = state()
        val cardW = minOf(width.toFloat() - 8 * dp, 196 * dp)
        val cardH = height.toFloat() - 4 * dp
        val left = (width - cardW) / 2f
        val top = (height - cardH) / 2f
        val right = left + cardW
        val bottom = top + cardH
        val corner = 14 * dp

        // Ambient wallpaper pattern behind the drawer so opacity & glass changes are unmistakably visible.
        canvas.save()
        paint.style = Paint.Style.FILL
        paint.shader =
            LinearGradient(
                left,
                top,
                right,
                bottom,
                0xFF3E5266.toInt(),
                0xFF1D242E.toInt(),
                Shader.TileMode.CLAMP,
            )
        r.set(left, top, right, bottom)
        canvas.drawRoundRect(r, corner, corner, paint)
        paint.shader = null

        clipPath.reset()
        clipPath.addRoundRect(r, corner, corner, android.graphics.Path.Direction.CW)
        canvas.clipPath(clipPath)

        // Two soft wallpaper color blooms to reveal transparency & frost clearly.
        paint.color = 0x55E07A3A
        canvas.drawCircle(left + cardW * 0.24f, top + cardH * 0.30f, cardH * 0.42f, paint)
        paint.color = 0x445BA3C9
        canvas.drawCircle(left + cardW * 0.78f, top + cardH * 0.72f, cardH * 0.46f, paint)

        // Drawer surface layer
        val panelTop = if (style == DrawerStyle.HOUSING) top + 12 * dp else top
        val panelFill =
            when (style) {
                DrawerStyle.HOUSING -> if (dark) 0xFF2A2A28.toInt() else 0xFFE9E7E2.toInt()
                DrawerStyle.GLASS -> if (dark) 0x8F1C222A.toInt() else 0x9EF4F6FA.toInt()
                DrawerStyle.GRID,
                DrawerStyle.LIST,
                DrawerStyle.PAGES -> {
                    val solid = if (dark) 0xFF1A1A1D.toInt() else 0xFFF7F6F3.toInt()
                    withAlpha(solid, (alphaPercent * 255f / 100f).roundToInt())
                }
            }
        paint.color = panelFill
        r.set(left, panelTop, right, bottom)
        canvas.drawRoundRect(r, if (style == DrawerStyle.HOUSING) 12 * dp else corner, corner, paint)

        val lightSurface =
            when (style) {
                DrawerStyle.HOUSING -> !dark
                DrawerStyle.GLASS -> !dark
                else -> !dark && alphaPercent >= 40
            }
        val tileColor =
            when {
                style == DrawerStyle.HOUSING && !dark -> 0xFFFCFBF8.toInt()
                style == DrawerStyle.HOUSING && dark -> 0xFF3A3A36.toInt()
                lightSurface -> 0xCC3C3B38.toInt()
                else -> 0xDDEEECE8.toInt()
            }
        val labelColor = if (lightSurface) 0x773C3B38 else 0x88FFFFFF.toInt()
        val searchFill =
            when (style) {
                DrawerStyle.HOUSING -> if (dark) 0xFF1E1E1C.toInt() else 0xFFD5D2CB.toInt()
                DrawerStyle.GLASS -> if (dark) 0x33FFFFFF else 0x99FFFFFF.toInt()
                else -> if (lightSurface) 0x24000000 else 0x26FFFFFF
            }

        val padX = 12 * dp
        val contentW = cardW - padX * 2f

        fun drawSearchBar(y: Float) {
            val bh = 14 * dp
            paint.color = searchFill
            r.set(left + padX, y, right - padX, y + bh)
            canvas.drawRoundRect(r, bh / 2f, bh / 2f, paint)
            paint.color = a.m3.signal
            canvas.drawCircle(left + padX + 7 * dp, y + bh / 2f, 2.5f * dp, paint)
            paint.color = labelColor
            r.set(left + padX + 14 * dp, y + bh / 2f - 1.5f * dp, left + padX + 54 * dp, y + bh / 2f + 1.5f * dp)
            canvas.drawRoundRect(r, 1.5f * dp, 1.5f * dp, paint)
        }

        fun drawLabeledIcons(gx: Float, gy: Float, gw: Float, gh: Float, cols: Int, rows: Int) {
            val cw = gw / cols
            val ch = gh / rows
            val iconSize = minOf(cw * 0.56f, ch * 0.54f)
            for (row in 0 until rows) {
                val cellTop = gy + row * ch
                for (col in 0 until cols) {
                    val cx = gx + (col + 0.5f) * cw
                    val itop = cellTop + (ch - iconSize - 6 * dp) / 2f
                    paint.color = if (row == 0 && col == 0) a.m3.signal else tileColor
                    r.set(cx - iconSize / 2f, itop, cx + iconSize / 2f, itop + iconSize)
                    canvas.drawRoundRect(r, iconSize * 0.28f, iconSize * 0.28f, paint)
                    paint.color = labelColor
                    val lw = iconSize * 0.9f
                    r.set(cx - lw / 2f, itop + iconSize + 3 * dp, cx + lw / 2f, itop + iconSize + 5.2f * dp)
                    canvas.drawRoundRect(r, dp, dp, paint)
                }
            }
        }

        when (style) {
            DrawerStyle.HOUSING -> {
                // Top grip bevel on housing sheet
                paint.color = if (dark) 0x33FFFFFF else 0x66FFFFFF
                r.set(
                    (left + right) / 2f - 14 * dp,
                    panelTop + 4 * dp,
                    (left + right) / 2f + 14 * dp,
                    panelTop + 6 * dp,
                )
                canvas.drawRoundRect(r, dp, dp, paint)
                drawLabeledIcons(left + padX, panelTop + 10 * dp, contentW, bottom - panelTop - 32 * dp, 4, 2)
                drawSearchBar(bottom - 20 * dp)
            }
            DrawerStyle.GLASS -> {
                drawLabeledIcons(left + padX, top + 10 * dp, contentW, cardH - 34 * dp, 4, 2)
                drawSearchBar(bottom - 20 * dp)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.2f * dp
                paint.color = if (dark) 0x44FFFFFF else 0xAAFFFFFF.toInt()
                r.set(left + 0.6f * dp, top + 0.6f * dp, right - 0.6f * dp, bottom - 0.6f * dp)
                canvas.drawRoundRect(r, corner, corner, paint)
                paint.style = Paint.Style.FILL
            }
            DrawerStyle.GRID -> {
                drawSearchBar(top + 8 * dp)
                drawLabeledIcons(left + padX, top + 27 * dp, contentW - 8 * dp, cardH - 33 * dp, 4, 2)
                // Right scrollbar
                paint.color = if (lightSurface) 0x26000000 else 0x33FFFFFF
                r.set(right - 7 * dp, top + 28 * dp, right - 4.5f * dp, bottom - 8 * dp)
                canvas.drawRoundRect(r, 1.5f * dp, 1.5f * dp, paint)
                paint.color = a.m3.signal
                r.set(right - 7 * dp, top + 32 * dp, right - 4.5f * dp, top + 54 * dp)
                canvas.drawRoundRect(r, 1.5f * dp, 1.5f * dp, paint)
            }
            DrawerStyle.LIST -> {
                drawSearchBar(top + 8 * dp)
                val listTop = top + 28 * dp
                val rowH = (bottom - listTop - 6 * dp) / 4f
                for (row in 0 until 4) {
                    val y = listTop + row * rowH
                    val iconS = minOf(rowH * 0.72f, 14 * dp)
                    paint.color = if (row == 0) a.m3.signal else tileColor
                    r.set(left + padX, y + (rowH - iconS) / 2f, left + padX + iconS, y + (rowH + iconS) / 2f)
                    canvas.drawRoundRect(r, iconS * 0.28f, iconS * 0.28f, paint)
                    paint.color = tileColor
                    val barLen = contentW * (if (row % 2 == 0) 0.56f else 0.42f)
                    r.set(
                        left + padX + iconS + 8 * dp,
                        y + rowH * 0.36f,
                        left + padX + iconS + 8 * dp + barLen,
                        y + rowH * 0.62f,
                    )
                    canvas.drawRoundRect(r, 2 * dp, 2 * dp, paint)
                }
            }
            DrawerStyle.PAGES -> {
                drawSearchBar(top + 8 * dp)
                drawLabeledIcons(left + padX, top + 26 * dp, contentW, cardH - 42 * dp, 4, 2)
                val dotY = bottom - 9 * dp
                val cx = (left + right) / 2f
                for (d in -1..1) {
                    paint.color = if (d == 0) a.m3.signal else labelColor
                    canvas.drawCircle(cx + d * 8 * dp, dotY, if (d == 0) 3 * dp else 2 * dp, paint)
                }
            }
        }

        canvas.restore()

        // Outer border
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp
        paint.color = 0x44FFFFFF
        r.set(left, top, right, bottom)
        canvas.drawRoundRect(r, corner, corner, paint)
    }
}

private class DrawerGridSpec(
    val cols: Int,
    val rows: Int,
    val iconDp: Int,
    val labels: Boolean,
    val labelSp: Int,
    val labelColor: Int,
)

/** Live miniature drawer grid preview inside [drawerGridIconsRow] sheet. */
private class DrawerGridPreviewView(
    private val a: SettingsActivity,
    private val spec: () -> DrawerGridSpec,
) : View(a) {
    private val dp = a.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast((180 * dp).roundToInt())
        setMeasuredDimension(w, a.scaledPreviewHeight(fraction = 0.18f, minDp = 76f, maxDp = 132f))
    }

    override fun onDraw(canvas: Canvas) {
        val sp = spec()
        val cols = sp.cols
        val rows = sp.rows
        val iconDp = sp.iconDp
        val labels = sp.labels
        val labelSp = sp.labelSp
        val labelColor = sp.labelColor
        val m3 = a.m3
        val frameW = minOf(width.toFloat() - 8 * dp, 200 * dp)
        val frameH = height.toFloat() - 4 * dp
        val left = (width - frameW) / 2f
        val top = (height - frameH) / 2f
        val right = left + frameW
        val bottom = top + frameH
        val corner = 12 * dp

        paint.style = Paint.Style.FILL
        paint.color = m3.surface
        r.set(left, top, right, bottom)
        canvas.drawRoundRect(r, corner, corner, paint)

        val padX = 8 * dp
        val padY = 8 * dp
        val gx = left + padX
        val gy = top + padY
        val gw = frameW - padX * 2f
        val gh = frameH - padY * 2f

        val cw = gw / cols.coerceAtLeast(1)
        val ch = gh / rows.coerceAtLeast(1)

        // Map iconDp (32..96) to a clear 0.42..0.82 fraction of cell fit.
        val iconScale = 0.42f + ((iconDp - 32f) / 64f).coerceIn(0f, 1f) * 0.40f
        // Map labelSp (8..24) to label bar height & width fraction.
        val labelFrac = ((labelSp - 8f) / 16f).coerceIn(0f, 1f)
        val labelH = if (labels) (1.6f + labelFrac * 2.4f) * dp else 0f
        val labelGap = if (labels) (1.2f + labelFrac * 1.0f) * dp else 0f

        val availForIconH = (ch - labelH - labelGap).coerceAtLeast(ch * 0.45f)
        val iconSize = (minOf(cw, availForIconH) * iconScale).coerceAtLeast(2.4f * dp)
        val iconRad = (iconSize * 0.28f).coerceAtLeast(dp * 0.8f)

        for (row in 0 until rows) {
            val cellTop = gy + row * ch
            for (col in 0 until cols) {
                val cx = gx + (col + 0.5f) * cw
                val totalH = iconSize + if (labels) labelGap + labelH else 0f
                val iconTop = cellTop + (ch - totalH) / 2f

                paint.color =
                    when {
                        row == 0 && col == 0 -> m3.signal
                        (row + col) % 3 == 0 -> withAlpha(m3.onSurface, 0xCC)
                        else -> withAlpha(m3.onSurfaceVariant, 0xB8)
                    }
                r.set(cx - iconSize / 2f, iconTop, cx + iconSize / 2f, iconTop + iconSize)
                canvas.drawRoundRect(r, iconRad, iconRad, paint)

                if (labels && ch >= 9 * dp) {
                    paint.color = labelColor
                    val lw = (cw * (0.50f + labelFrac * 0.34f)).coerceAtMost(cw - 2 * dp).coerceAtLeast(3 * dp)
                    val ly = iconTop + iconSize + labelGap
                    r.set(cx - lw / 2f, ly, cx + lw / 2f, (ly + labelH).coerceAtMost(cellTop + ch - 0.5f * dp))
                    canvas.drawRoundRect(r, labelH / 2f, labelH / 2f, paint)
                }
            }
        }

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp
        paint.color = m3.outlineVariant
        r.set(left, top, right, bottom)
        canvas.drawRoundRect(r, corner, corner, paint)
    }
}

// ---- Tabs & list position ----

/**
 * A tiny drawer: the ink strip is the tab bar, the light line the search, the dots apps. [mode] is "fillFromBottom":
 * "off" everything at the top, "controls" the tab bar at the bottom, "on" the apps packed above it too.
 */
private fun SettingsActivity.drawerLayoutGraphic(mode: String, wDp: Float, hDp: Float): Drawable =
    canvasDrawable(wDp, hDp) { c, w, h ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val small = wDp < 40
        p.color = m3.raised
        c.drawRoundRect(0f, 0f, w, h, 6 * dp, 6 * dp, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp
        p.color = m3.outline
        c.drawRoundRect(dp / 2, dp / 2, w - dp / 2, h - dp / 2, 6 * dp, 6 * dp, p)
        p.style = Paint.Style.FILL
        val pad = (if (small) 4 else 5) * dp
        val tabH = (if (small) 3.5f else 6f) * dp
        val top = mode == "off"
        val tabY = if (top) pad else h - pad - tabH
        p.color = m3.onSurface
        c.drawRoundRect(pad, tabY, w - pad, tabY + tabH, tabH / 2, tabH / 2, p)
        // The search line sits on the inner side of the tab bar; the thumbnail leaves it out.
        val searchY = if (top) tabY + tabH + 3 * dp else tabY - 3 * dp - 3 * dp
        if (!small) {
            p.color = m3.outlineVariant
            c.drawRoundRect(pad, searchY, w - pad, searchY + 3 * dp, 1.5f * dp, 1.5f * dp, p)
        }
        val rows = if (small) 2 else 3
        val cols = 4
        val r = (if (small) 1.8f else 3f) * dp
        val gap = (if (small) 5.5f else 9f) * dp
        val firstY =
            when (mode) {
                "on" -> (if (small) tabY - 4 * dp else searchY - 6 * dp) - (rows - 1) * gap - r
                "off" -> (if (small) tabY + tabH + 4.5f * dp else searchY + 3 * dp + 7 * dp)
                else -> pad + r + 2 * dp
            }
        val bw = w - 2 * pad
        for (j in 0 until rows) for (i in 0 until cols) {
            p.color = SAMPLE_ICON_COLORS[(i + j * cols) % SAMPLE_ICON_COLORS.size]
            c.drawCircle(pad + bw * (i + 0.5f) / cols, firstY + j * gap, r, p)
        }
    }

fun SettingsActivity.drawerTabsPositionRow(): View {
    val c = choiceOf("fillFromBottom")!!
    val cur = looks[c]
    fun info(key: String) =
        getString(
            when (key) {
                "off" -> R.string.fillFromBottom_off_info
                "controls" -> R.string.fillFromBottom_controls_info
                else -> R.string.fillFromBottom_on_info
            },
        )
    return thumbRow(getString(c.title), valueName(c), drawerLayoutGraphic(cur, 34f, 30f)) {
        var dlg: android.app.AlertDialog? = null
        val items =
            c.values.mapIndexed { i, key -> VisualCardItem(choiceName(c, i), drawerLayoutGraphic(key, 44f, 74f)) }
        val content =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(
                    visualCardGrid(items, c.values.indexOf(cur).coerceAtLeast(0)) { i ->
                        applyChoice(c, c.values[i])
                        dlg?.dismiss()
                        changed(c.reload)
                    },
                )
                // The picked option in a full sentence: the picture says where things go, this says why.
                addView(
                    text(info(cur), 13f, m3.onSurfaceVariant).apply {
                        setPadding((4 * dp).roundToInt(), (10 * dp).roundToInt(), (4 * dp).roundToInt(), 0)
                    },
                )
            }
        dlg = compositeSheet(c.title, content, staged = false)
    }
}
