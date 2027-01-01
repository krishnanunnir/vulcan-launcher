package dev.vulcanlauncher.settings

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.VulcanActivity
import dev.vulcanlauncher.applyChoice
import dev.vulcanlauncher.model.Choice
import dev.vulcanlauncher.model.allTabName
import dev.vulcanlauncher.model.choiceOf
import dev.vulcanlauncher.model.chunks
import dev.vulcanlauncher.model.takesAlpha
import dev.vulcanlauncher.panel
import dev.vulcanlauncher.showPage
import dev.vulcanlauncher.ui.COLOR_ROLES
import dev.vulcanlauncher.ui.Palette
import dev.vulcanlauncher.ui.SURFACE_ROLES
import dev.vulcanlauncher.ui.blend
import dev.vulcanlauncher.ui.colorKey
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.lowContrast
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.palette
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.role
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.seedPalette
import dev.vulcanlauncher.ui.softInk
import dev.vulcanlauncher.ui.surfaceColors
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tone
import dev.vulcanlauncher.ui.well
import kotlin.math.roundToInt

// Custom colours: one row per colour role (COLOR_ROLES, SURFACE_ROLES), each opening a picker (swatches, HSV sliders,
// hex
// field). A colour is saved in looks by colorKey, for the light look or the dark one, and laid over the theme's
// palette;
// removing it brings the theme's colour back.

const val COLORS = "Colors"

fun hex(c: Int) = String.format("#%06X", c and 0xFFFFFF)

/** Formats [c] as `#RRGGBB` when [allowAlpha] is false, and always `#AARRGGBB` when true so 100% opacity persists. */
fun hexArgb(c: Int, allowAlpha: Boolean = false): String = if (allowAlpha) String.format("#%08X", c) else hex(c)

/**
 * Parses a `#RRGGBB` or `#AARRGGBB` hex string (with or without `#`). When [allowAlpha] is false, returns an opaque
 * ARGB int; when true, preserves the 2-digit alpha prefix (or `0xFF` for 6-digit hex).
 */
fun parseHexColor(raw: String, allowAlpha: Boolean = false): Int? {
    val m = Regex("#?([0-9a-fA-F]{6}|[0-9a-fA-F]{8})").matchEntire(raw.trim()) ?: return null
    val digits = m.groupValues[1]
    val v = digits.toLong(16).toInt()
    return if (allowAlpha && digits.length == 8) v else v or 0xFF000000.toInt()
}

/** Which set the custom colours page shows, kept while it refreshes: true for Night. */
private const val COLORS_NIGHT = "colorsNight"

/** The link to [colorsPage], with how many colours each set has. */
fun SettingsActivity.colorsLink(): View {
    val day = looks.colors(false).size
    val night = looks.colors(true).size
    return listItem(
        null,
        getString(R.string.custom_colors),
        if (day + night == 0) "\u2068${resources.getQuantityString(R.plurals.custom_colors_set, 0, 0)}\u2069"
        else "\u2068${getString(R.string.custom_colors_day_night, day, night)}\u2069",
        pageArrow(),
    ) {
        showPage(COLORS)
    }
}

/** The colour parts set by their own settings, one value by day and by night, listed on the custom colours page. */
private val PART_COLORS =
    listOf(
        "dockColor" to R.string.group_dock,
        "folderColor" to R.string.sec_window,
        "folderIconColor" to R.string.sec_folder_icon,
        "searchColor" to R.string.set_searchBar,
        "labelColor" to R.string.set_labels,
        "indicatorColor" to R.string.set_indicator,
        "badgeColor" to R.string.group_badges,
    )

/**
 * The custom colours page: Day | Night tabs for the light and dark sets, opening on the look showing, each with a row
 * per role (everywhere, then the surfaces) and a reset; then the part colours, the same by day and by night.
 */
fun SettingsActivity.colorsPage(list: LinearLayout, restoring: Boolean) {
    if (!restoring) intent.removeExtra(COLORS_NIGHT)
    val dark = intent.getBooleanExtra(COLORS_NIGHT, darkPanels)
    val set = looks.colors(dark)
    val shown = palette(this, dark, looks.str("accent"), set)
    val pad = (16 * dp).toInt()
    list.addView(
        sheetTabs(
            listOf(getString(R.string.night_day_label), getString(R.string.night_dark_label)),
            if (dark) 1 else 0,
        ) {
            intent.putExtra(COLORS_NIGHT, it == 1)
            refresh()
        },
        LinearLayout.LayoutParams(-1, -2).apply { setMargins(pad, pad / 2, pad, 0) },
    )
    list.addView(
        text(
                getString(if (dark) R.string.colors_night_info else R.string.colors_day_info),
                14f,
                m3.onSurfaceVariant,
            )
            .apply { setPadding(pad * 2, pad / 2, pad * 2, pad / 2) },
    )
    fun row(key: String, title: Int, now: Int, unset: Int) =
        listItem(
            null,
            getString(title),
            set[key]?.let { c ->
                val label = hexArgb(c, allowAlpha = key == "now")
                if (SURFACE_ROLES.none { it.first == key } || key == "drawerAccent") label
                else
                    getString(
                        if (onColor(c) == Color.WHITE) R.string.color_on_dark else R.string.color_on_light,
                        label,
                    )
            } ?: getString(unset),
            trailing = dot(now),
        ) {
            editColor(key, title, dark)
        }
    panel(
        list,
        getString(R.string.colors_everywhere),
        COLOR_ROLES.map { (key, title) -> row(key, title, shown.role(key), R.string.color_from_theme) },
    )
    panel(
        list,
        getString(R.string.colors_surfaces),
        SURFACE_ROLES.map { (key, title) ->
            if (key == "drawerAccent") row(key, title, set[key] ?: shown.signal, R.string.same_as_accent)
            else row(key, title, set[key] ?: shown.surface, R.string.color_from_theme)
        } +
            listOfNotNull(
                if (set.isEmpty()) null
                else
                    listItem(
                        null,
                        getString(if (dark) R.string.reset_night_colors else R.string.reset_day_colors),
                        null,
                    ) {
                        looks.remove((COLOR_ROLES + SURFACE_ROLES).map { colorKey(it.first, dark) })
                        changed()
                    },
            ),
    )
    panel(
        list,
        getString(R.string.colors_parts),
        PART_COLORS.map { (key, part) ->
            val c = choiceOf(key)!!
            // Named by the part: their own titles ("Background color", "Color") only make sense on their own sheets.
            colorLinkRow(c, looks[c], title = getString(part)) {
                applyChoice(c, it)
                changed(c.reload)
            }
        },
    )
}

private fun SettingsActivity.dot(color: Int) =
    View(this).apply {
        // The settings swatches' ring: the outline vanished on a dark card and matched the Dividers colour.
        background =
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke((1.5f * dp).toInt(), m3.onSurfaceVariant)
            }
        layoutParams = LinearLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt())
    }

/** Wallpaper tones and a few fixed hues, as Nova's swatches: rows of six from light to dark. */
private fun VulcanActivity.swatches(): List<List<Int>> {
    val tones = listOf(90, 80, 65, 50, 35, 20)
    val wallpaper = palette(this, darkPanels, "system").ramps.take(3)
    val hues = listOf(0xFFE53935, 0xFFFB8C00, 0xFFFDD835, 0xFF43A047, 0xFF1E88E5, 0xFF8E24AA).map { it.toInt() }
    return wallpaper.map { r -> tones.map(r) } +
        hues.map { h -> tones.map { tone(h, it, 1f, 1f) } } +
        listOf(listOf(100, 80, 60, 40, 20, 0).map { tone(0xFF808080.toInt(), it, 0f, 0f) })
}

/**
 * The scheme sample: a small home screen on a wallpaper washed with the accent, painted from a palette. App icons are
 * raised keys; a long-press menu shows the card, text, secondary text and divider; the page dot the accent; the dock
 * the background with a small search slot (the well) at its end. Text is drawn as bars, so nothing in it looks like it
 * can be tapped or typed in.
 */
private fun VulcanActivity.schemePreview(): Pair<View, (Palette) -> Unit> {
    val pad = (8 * dp).toInt()
    fun px(v: Int) = (v * dp).toInt()
    fun bar(w: Int, h: Float = 4f) =
        View(this).apply { layoutParams = LinearLayout.LayoutParams(px(w), (h * dp).toInt()) }
    fun key(size: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(px(size), px(size)) }
    fun dot(size: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(px(size), px(size)) }
    // Home row: four app keys, each with its name as a bar under it.
    val keys = List(4) { key(28) }
    val names = List(4) { bar(22, 3f).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = px(3) } }
    val apps =
        LinearLayout(this).apply {
            keys.zip(names).forEach { (k, n) ->
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        addView(k)
                        addView(n)
                    },
                    LinearLayout.LayoutParams(0, -2, 1f),
                )
            }
        }
    // The menu: rows with an icon well and a name, a hairline under the first.
    val wells = List(3) { dot(12) }
    val lines = listOf(bar(76), bar(52), bar(64))
    val rule = View(this)
    val menu =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, pad / 4, 0, pad / 4)
            wells.zip(lines).forEachIndexed { i, (w, l) ->
                addView(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(pad, pad / 3, pad, pad / 3)
                        addView(w)
                        addView(l.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = px(8) })
                    },
                )
                if (i == 0)
                    addView(
                        rule,
                        LinearLayout.LayoutParams(-1, maxOf(1, (dp).toInt())).apply { setMargins(pad, 0, pad, 0) },
                    )
            }
        }
    val dots = List(3) { dot(5) }
    val dockKeys = List(3) { key(22) }
    val slot = android.widget.ImageView(this).apply { scaleType = android.widget.ImageView.ScaleType.CENTER }
    val dock =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(px(8), px(4), px(4), px(4))
            dockKeys.forEach {
                addView(it, (it.layoutParams as LinearLayout.LayoutParams).apply { marginEnd = px(8) })
            }
            addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            addView(slot, LinearLayout.LayoutParams(px(52), px(22)))
        }
    val wall =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(apps, LinearLayout.LayoutParams(-1, -2))
            addView(menu, LinearLayout.LayoutParams(px(160), -2).apply { setMargins(pad / 2, pad / 2, 0, pad / 2) })
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER
                    dots.forEach {
                        addView(
                            it,
                            (it.layoutParams as LinearLayout.LayoutParams).apply { setMargins(px(4), 0, px(4), 0) },
                        )
                    }
                },
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = pad / 2 },
            )
            addView(dock, LinearLayout.LayoutParams(-1, -2))
        }
    fun oval(c: Int) =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(c)
        }
    fun paint(p: Palette) {
        // A stand-in wallpaper: the background washed with the accent, so picking a colour visibly tints the screen.
        wall.background = rounded(blend(p.surface, p.signal, 0.22f), 16 * dp)
        keys.forEach { it.background = rounded(p.raised, 11 * dp, p.outlineVariant, dp / 2) }
        names.forEach { it.background = rounded(blend(p.onSurface, 0, 0.45f), 2 * dp) }
        menu.background = rounded(p.raised, 14 * dp, p.outlineVariant, dp / 2)
        wells.forEach { it.background = oval(p.well) }
        lines[0].background = rounded(p.onSurface, 2 * dp)
        lines[2].background = rounded(p.onSurface, 2 * dp)
        lines[1].background = rounded(p.onSurfaceVariant, 2 * dp)
        rule.setBackgroundColor(p.outlineVariant)
        dots.forEachIndexed { i, d ->
            d.background = oval(if (i == 0) p.signal else blend(p.onSurfaceVariant, 0, 0.5f))
        }
        dock.background = rounded(p.surface, 21 * dp)
        // Keys stand out from the dock by their rim, as the dock is about their own colour.
        dockKeys.forEach { it.background = rounded(p.raised, 9 * dp, p.outlineVariant, dp) }
        slot.background = rounded(p.well, 15 * dp)
        slot.setImageDrawable(symbol("search", p.onSurfaceVariant, 16f))
    }
    return wall to ::paint
}

/**
 * Picks role [key]'s colour in the light set, or the dark one ([dark]), over a preview of the scheme with the colour in
 * it: for a surface, that surface's own palette, its text following its background. Saving checks that text stays
 * readable first, except for a surface background, whose text follows it.
 */
private fun SettingsActivity.editColor(key: String, title: Int, dark: Boolean) {
    val (preview, paintScheme) = schemePreview()
    val accent = looks.str("accent")
    val set = looks.colors(dark)
    val surface = SURFACE_ROLES.any { it.first == key }
    val allowAlpha = key == "now"
    val bg = if (key == "now") "now" else "drawer"
    /** The look being edited with role [key] in colour [c], or as the theme has it with null. */
    fun look(c: Int?): Palette {
        val edited = if (c == null) set - key else set + (key to c)
        val base = palette(this, dark, accent, edited)
        if (!surface) return base
        val day = if (dark) looks.colors(false) else edited
        val night = if (dark) edited else looks.colors(true)
        return surfaceColors(dark, day, night, bg, "drawerAccent".takeIf { bg == "drawer" })?.let(::ownPalette) ?: base
    }
    val themed = look(null)
    val rawTheme = if (key == "drawerAccent") themed.signal else if (surface) themed.surface else themed.role(key)
    val theme = if (allowAlpha) (rawTheme and 0xFFFFFF) or 0xF5000000.toInt() else rawTheme
    val storedRaw = looks.raw(colorKey(key, dark))?.trim().orEmpty()
    val start =
        set[key]?.let { c ->
            if (!allowAlpha || storedRaw.removePrefix("#").length == 8) c else (c and 0xFFFFFF) or 0xF5000000.toInt()
        } ?: theme
    val previewHost: View =
        if (!allowAlpha) preview
        else
            android.widget.FrameLayout(this).apply {
                background = rounded(blend(themed.surface, themed.signal, 0.22f), 16 * dp)
                addView(preview)
            }
    val sample =
        if (!surface || key == "drawerAccent") previewHost
        else
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(previewHost)
                addView(
                    text(getString(R.string.surface_text_follows), 13f, m3.onSurfaceVariant).apply {
                        setPadding(0, (8 * dp).toInt(), 0, 0)
                    },
                )
            }
    colorSheet(
        title,
        start,
        key !in set,
        theme,
        if (key == "drawerAccent") R.string.same_as_accent else R.string.color_from_theme,
        sample,
        { c ->
            paintScheme(look(c))
            if (allowAlpha) preview.background = rounded(c, 16 * dp)
        },
        allowAlpha = allowAlpha,
    ) { c ->
        fun save(c: Int) {
            looks[colorKey(key, dark)] = hexArgb(c, allowAlpha)
            changed()
        }
        // Following the theme, or picking its colour again: keep following it rather than pinning its current colour.
        if (c == null || hexArgb(c, allowAlpha) == hexArgb(theme, allowAlpha)) {
            looks.remove(listOf(colorKey(key, dark)))
            changed()
            return@colorSheet
        }
        val low = if (surface && key != "drawerAccent") null else look(c).lowContrast()
        if (low == null) save(c)
        else
            dialog()
                .setTitle(R.string.low_contrast)
                .setMessage(
                    getString(
                        R.string.low_contrast_info,
                        String.format("%.1f", low.first),
                        String.format("%.1f", low.second),
                    ),
                )
                .setPositiveButton(R.string.save_anyway) { _, _ -> save(c) }
                .setNegativeButton(R.string.cancel, null)
                .show()
    }
}

/** The open folder window's effective background colour when rendering folder previews. */
private fun SettingsActivity.folderSurfaceColor(): Int =
    if (looks.str("folderColor") == "system") m3.surfaceHigh else looks.color("folderColor")

/** What a part colour setting draws in while it follows its default ("system" or "window"), as home draws it. */
private fun SettingsActivity.partTheme(key: String) =
    when (key) {
        "folderColor" -> m3.surfaceHigh
        "folderIconColor" -> (folderSurfaceColor() and 0xFFFFFF) or ((0xE6 * looks.int("folderAlpha") / 100) shl 24)
        "folderLabelColor" -> softInk(folderSurfaceColor())
        "drawerLabelColor" -> surfacePalette("drawer", "drawerAccent").onSurface
        "indicatorColor" -> looks.color("labelColor")
        else -> m3.surface // dock and search bar
    }

/**
 * Picks a part's colour (folders, dock, search bar, labels, badges) in the same sheet as the theme's colours, over a
 * sample of that part. "From the theme" (or "Match open folder" / "Default") saves the setting's default back. Pass
 * [initial] from staged sheets so reopening the picker reflects the uncommitted colour.
 */
fun SettingsActivity.pickColor(c: Choice, initial: String = looks[c], save: (String) -> Unit) {
    val themed = "system" in c.values
    val matchesWindow = c.default == "window"
    val dynamicDefault = themed || matchesWindow
    val allowAlpha = c.takesAlpha
    val auto = if (dynamicDefault) partTheme(c.key) else Color.parseColor(c.default)
    val startColor =
        if (initial == "system" || initial == "window") auto
        else runCatching { Color.parseColor(initial) }.getOrDefault(auto)
    val (sample, paint) = partSample(c.key)
    colorSheet(
        c.title,
        startColor,
        initial == c.default,
        auto,
        when {
            matchesWindow -> R.string.folderIconColor_window
            c.key == "indicatorColor" -> R.string.indicatorColor_labels
            themed -> R.string.color_from_theme
            else -> R.string.color_default
        },
        sample,
        paint,
        allowAlpha = allowAlpha,
        // A value that isn't a colour, as "From the app icon" for badges: a second chip beside the first.
        extraName = if ("match" in c.values) R.string.badgeColor_icon else 0,
        extraOn = initial == "match",
        onExtra = { save("match") },
    ) { picked ->
        save(
            if (picked == null || (!dynamicDefault && hexArgb(picked, allowAlpha) == hexArgb(auto, allowAlpha)))
                c.default
            else hexArgb(picked, allowAlpha),
        )
    }
}

/** A small picture of the part [key] colours, on a stand-in wallpaper, and how to paint it in a colour. */
private fun SettingsActivity.partSample(key: String): Pair<View, (Int) -> Unit> {
    val pad = (12 * dp).toInt()
    val icons = List(4) { if (m3.dark) blend(m3.onSurface, m3.surfaceHigh, 0.72f) else m3.raised }
    // App keys, as in the scheme sample.
    fun icon(color: Int, size: Int = 36) =
        View(this).apply {
            background = rounded(color, size * dp * 0.3f)
            layoutParams =
                LinearLayout.LayoutParams((size * dp).toInt(), (size * dp).toInt()).apply {
                    setMargins(pad / 3, pad / 3, pad / 3, pad / 3)
                }
        }
    fun row(views: List<View>) =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER
            views.forEach(::addView)
        }
    fun ink(c: Int) = softInk(c)
    val wall =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = (128 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            // ponytail: one flat slate stands in for every wallpaper; dark enough for the default white labels.
            background = rounded(0xFF3A4656.toInt(), 16 * dp)
        }
    val paint: (Int) -> Unit =
        when (key) {
            "folderIconColor" -> {
                val preview =
                    android.widget.ImageView(this).apply {
                        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    }
                val name =
                    text(getString(R.string.folder_sample_name), 12f, Color.WHITE).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, (4 * dp).toInt(), 0, 0)
                    }
                val sampleColors =
                    intArrayOf(0xFFE8721C.toInt(), 0xFF4E8F3A.toInt(), 0xFF3B82F6.toInt(), 0xFFD97706.toInt())
                val miniIcons = sampleColors.map { tint ->
                    GradientDrawable().apply {
                        setColor(tint)
                        cornerRadius = 6 * dp
                    }
                }
                val bg =
                    looks.str("folderBg").let {
                        if (it == "icon" || it == "border") "$it:" + looks.str("shape") else it
                    }
                wall.addView(preview, LinearLayout.LayoutParams((64 * dp).toInt(), (64 * dp).toInt()))
                wall.addView(name);
                { c ->
                    preview.setImageDrawable(
                        dev.vulcanlauncher.home.FolderIcon(
                            miniIcons,
                            looks.str("folderPreview"),
                            if (bg == "none") "icon:" + looks.str("shape") else bg,
                            c,
                            looks.str("folderClip"),
                            looks.on("folderFirstBig"),
                        ),
                    )
                }
            }
            "folderColor" -> {
                val name = text(getString(R.string.app_name), 13f).apply { gravity = Gravity.CENTER }
                val window =
                    LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(pad, pad, pad, pad)
                        addView(row(icons.map { icon(it, 30) }))
                        addView(name)
                    }
                wall.addView(window, LinearLayout.LayoutParams(-2, -2));
                { c ->
                    window.background = rounded(c or 0xFF000000.toInt(), 20 * dp)
                    name.setTextColor(ink(c))
                }
            }
            "dockColor" -> {
                val bar = row(icons.map { icon(it) }).apply { setPadding(pad, pad / 2, pad, pad / 2) }
                wall.addView(bar, LinearLayout.LayoutParams(-1, -2));
                { c -> bar.background = rounded(c, 24 * dp) }
            }
            "searchColor" -> {
                val pill =
                    text(getString(R.string.color_preview_search), 15f).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPaddingRelative(pad * 3 / 2, 0, pad, 0)
                    }
                wall.addView(pill, LinearLayout.LayoutParams(-1, (48 * dp).toInt()));
                { c ->
                    pill.background = rounded(c, 24 * dp)
                    pill.setTextColor(
                        if (Color.alpha(c) < dev.vulcanlauncher.home.SEARCH_SEE_THROUGH) Color.WHITE else ink(c),
                    )
                }
            }
            "indicatorColor" -> {
                // Mirror the user's chosen indicator style and alignment rather than a hardcoded centred pill.
                val indStyle = looks.str("indicator")
                val indAlign = looks.str("indicatorAlign")
                val alignGravity =
                    when (indAlign) {
                        "left" -> Gravity.START or Gravity.CENTER_VERTICAL
                        "right" -> Gravity.END or Gravity.CENTER_VERTICAL
                        else -> Gravity.CENTER
                    }
                if (indStyle == "line") {
                    val track = View(this)
                    val seg = View(this)
                    val bar =
                        android.widget.FrameLayout(this).apply {
                            addView(track, android.widget.FrameLayout.LayoutParams((64 * dp).toInt(), (4 * dp).toInt()))
                            addView(seg, android.widget.FrameLayout.LayoutParams((22 * dp).toInt(), (4 * dp).toInt()))
                        }
                    wall.addView(
                        LinearLayout(this).apply {
                            gravity = alignGravity
                            setPaddingRelative(pad, 0, pad, 0)
                            addView(bar)
                        },
                        LinearLayout.LayoutParams(-1, -2),
                    );
                    { c ->
                        track.background = rounded(c and 0xFFFFFF or 0x4D000000, 2 * dp)
                        seg.background = rounded(c, 2 * dp)
                    }
                } else {
                    val pills = List(3) { View(this) }
                    val stretch = indStyle == "dots"
                    wall.addView(
                        LinearLayout(this).apply {
                            gravity = alignGravity
                            setPaddingRelative(pad, 0, pad, 0)
                            pills.forEachIndexed { i, v ->
                                addView(
                                    v,
                                    LinearLayout.LayoutParams(
                                            ((if (stretch && i == 0) 18 else 6) * dp).toInt(),
                                            (6 * dp).toInt(),
                                        )
                                        .apply { setMargins(pad / 4, 0, pad / 4, 0) },
                                )
                            }
                        },
                        LinearLayout.LayoutParams(-1, -2),
                    );
                    { c ->
                        pills.forEachIndexed { i, v ->
                            v.background = rounded(if (i == 0) c else c and 0xFFFFFF or 0x80000000.toInt(), 3 * dp)
                        }
                    }
                }
            }
            "badgeColor" -> {
                val badges = icons.map { View(this) }
                wall.addView(
                    row(
                        icons.zip(badges).map { (ic, b) ->
                            android.widget.FrameLayout(this).apply {
                                addView(
                                    icon(ic, 44).apply {
                                        layoutParams =
                                            android.widget.FrameLayout.LayoutParams(
                                                    (44 * dp).toInt(),
                                                    (44 * dp).toInt(),
                                                    Gravity.BOTTOM or Gravity.START,
                                                )
                                                .apply { setMargins(0, pad / 2, pad / 2, 0) }
                                    },
                                )
                                addView(
                                    b,
                                    android.widget.FrameLayout.LayoutParams(
                                        (14 * dp).toInt(),
                                        (14 * dp).toInt(),
                                        Gravity.TOP or Gravity.END,
                                    ),
                                )
                                layoutParams =
                                    LinearLayout.LayoutParams(-2, -2).apply { setMargins(pad / 2, 0, pad / 2, 0) }
                            }
                        },
                    ),
                );
                { c ->
                    badges.forEach {
                        it.background =
                            GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(c)
                            }
                    }
                }
            }
            "folderLabelColor",
            "drawerLabelColor" -> {
                val surface =
                    if (key == "drawerLabelColor") surfacePalette("drawer", "drawerAccent").surface
                    else folderSurfaceColor()
                val labelSp = 12f / (resources.configuration.fontScale / 1.3f).coerceAtLeast(1f)
                val names = icons.map {
                    text(getString(R.string.app_name), labelSp).apply {
                        gravity = Gravity.CENTER
                        setSingleLine()
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                }
                val window =
                    LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(pad, pad, pad, pad)
                        background = rounded(surface or 0xFF000000.toInt(), 20 * dp)
                        addView(
                            LinearLayout(context).apply {
                                gravity = Gravity.CENTER
                                icons.zip(names).forEach { (ic, n) ->
                                    addView(
                                        LinearLayout(context).apply {
                                            orientation = LinearLayout.VERTICAL
                                            gravity = Gravity.CENTER_HORIZONTAL
                                            addView(icon(ic, 34))
                                            addView(n, LinearLayout.LayoutParams(-1, -2))
                                        },
                                        LinearLayout.LayoutParams(0, -2, 1f),
                                    )
                                }
                            },
                            LinearLayout.LayoutParams(-1, -2),
                        )
                    }
                wall.addView(window, LinearLayout.LayoutParams(-1, -2));
                { c -> names.forEach { it.setTextColor(c) } }
            }
            else -> { // labelColor: icons with their names under them
                val labelSp = 12f / (resources.configuration.fontScale / 1.3f).coerceAtLeast(1f)
                val names = icons.map {
                    text(getString(R.string.app_name), labelSp).apply {
                        gravity = Gravity.CENTER
                        setSingleLine()
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                }
                wall.addView(
                    LinearLayout(this).apply {
                        gravity = Gravity.CENTER
                        icons.zip(names).forEach { (ic, n) ->
                            addView(
                                LinearLayout(context).apply {
                                    orientation = LinearLayout.VERTICAL
                                    gravity = Gravity.CENTER_HORIZONTAL
                                    addView(icon(ic, 44))
                                    addView(n, LinearLayout.LayoutParams(-1, -2))
                                },
                                LinearLayout.LayoutParams(0, -2, 1f),
                            )
                        }
                    },
                    LinearLayout.LayoutParams(-1, -2),
                );
                { c -> names.forEach { it.setTextColor(c) } }
            }
        }
    return wall to paint
}

/**
 * The one colour sheet: [sample] painted live in the colour being picked, a chip that follows the theme (or the
 * default), swatches, a hex field beside the chip, and hue/saturation/brightness sliders folded under "Exact color".
 * Done calls [save] with the colour, or null when following the theme. With [extraName], a second chip (on at the start
 * with [extraOn]) that Done reports through [onExtra] instead.
 */
private fun VulcanActivity.colorSheet(
    title: Int,
    start: Int,
    following: Boolean,
    auto: Int,
    autoName: Int,
    sample: View,
    paint: (Int) -> Unit,
    allowAlpha: Boolean = false,
    extraName: Int = 0,
    extraOn: Boolean = false,
    onExtra: () -> Unit = {},
    save: (Int?) -> Unit,
) {
    val pad = (20 * dp).toInt()
    val hsv = FloatArray(3).also { Color.colorToHSV(start, it) }
    var alpha = if (allowAlpha) Color.alpha(start) else 255
    var color = if (allowAlpha) start else start or 0xFF000000.toInt()
    var follow = following
    // The second chip: picked until anything else is ([update] clears it unless the chip set [extraNext]).
    var extra = extraOn
    var extraNext = extraOn
    var updating = false
    var saveButton: android.widget.Button? = null

    val chip =
        text(getString(autoName), 14f).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad * 3 / 5, 0, pad * 3 / 5, 0)
        }
    val extraChip =
        if (extraName == 0) null
        else
            text(getString(extraName), 14f).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(pad * 3 / 5, 0, pad * 3 / 5, 0)
            }
    val rings = ArrayList<Pair<View, Int>>()
    val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    // The hex, beside the chip: type or paste a colour.
    val field =
        EditText(this).apply {
            setSingleLine()
            setTextColor(m3.onSurface)
            setHintTextColor(m3.onSurfaceVariant)
            textSize = 14f
            hint = if (allowAlpha) "#AARRGGBB" else "#RRGGBB"
            typeface = android.graphics.Typeface.MONOSPACE
            inputType =
                android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                    android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(android.text.InputFilter.LengthFilter(11))
            contentDescription = getString(R.string.exact_color)
            // A slot pressed into the sheet, led by a dot in the colour it holds.
            background = rounded(m3.well, 16 * dp)
            setPaddingRelative((6 * dp).toInt(), 0, pad * 3 / 5, 0)
            compoundDrawablePadding = (8 * dp).toInt()
        }
    val hexHint =
        text(if (allowAlpha) "#AARRGGBB" else "#RRGGBB", 12f, m3.error).apply {
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPaddingRelative((6 * dp).toInt(), (2 * dp).toInt(), 0, 0)
        }
    fun setHexInvalid(invalid: Boolean) {
        field.background = rounded(m3.well, 16 * dp, if (invalid) m3.error else 0)
        hexHint.visibility = if (invalid) View.VISIBLE else View.GONE
        saveButton?.isEnabled = !invalid
    }
    val fieldDot =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setStroke(dp.toInt(), m3.outlineVariant)
            setSize((20 * dp).toInt(), (20 * dp).toInt())
        }
    field.setCompoundDrawablesRelative(
        fieldDot.apply { setBounds(0, 0, (20 * dp).toInt(), (20 * dp).toInt()) },
        null,
        null,
        null,
    )
    class Slider(val name: Int, val limit: Int, val unit: String, val get: () -> Int, val set: (Int) -> Unit) {
        val label = text("", 14f)
        val bar =
            android.widget.SeekBar(this@colorSheet).apply {
                max = limit
                contentDescription = getString(name)
            }
        val track =
            GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0, 0)).apply { cornerRadius = 4 * dp }
    }
    lateinit var update: (Int?, Boolean) -> Unit
    val alphaSlider =
        if (allowAlpha)
            Slider(
                R.string.color_opacity,
                100,
                "%",
                { (alpha * 100f / 255f).roundToInt() },
                { alpha = (it * 255f / 100f).roundToInt().coerceIn(0, 255) },
            )
        else null
    val sliders =
        listOf(
            Slider(R.string.hsv_hue, 359, "°", { hsv[0].roundToInt() % 360 }, { hsv[0] = it.toFloat() }),
            Slider(R.string.hsv_saturation, 100, "%", { (hsv[1] * 100f).roundToInt() }, { hsv[1] = it / 100f }),
            Slider(R.string.hsv_brightness, 100, "%", { (hsv[2] * 100f).roundToInt() }, { hsv[2] = it / 100f }),
        )
    sliders[0].track.colors = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f % 360, 1f, 1f)) }

    /**
     * Takes [c] (or the sliders' HSV when null) as the colour and brings every control but the hex field being typed in
     * up to date.
     */
    var updateFamilyRings: () -> Unit = {}
    update = { c, fromField ->
        extra = extraNext
        extraNext = false
        if (c != null) {
            alpha = if (allowAlpha) Color.alpha(c) else 255
            color = (c and 0xFFFFFF) or (alpha shl 24)
            Color.colorToHSV(color, hsv)
        } else color = Color.HSVToColor(alpha, hsv)
        updating = true
        for (s in sliders + listOfNotNull(alphaSlider)) {
            s.bar.progress = s.get()
            s.label.text = "${getString(s.name)}  ${s.get()}${s.unit}"
        }
        sliders[1].track.colors =
            intArrayOf(
                Color.HSVToColor(floatArrayOf(hsv[0], 0f, hsv[2])),
                Color.HSVToColor(floatArrayOf(hsv[0], 1f, hsv[2])),
            )
        sliders[2].track.colors = intArrayOf(Color.BLACK, Color.HSVToColor(floatArrayOf(hsv[0], hsv[1], 1f)))
        alphaSlider?.track?.colors = intArrayOf(color and 0x00FFFFFF, color or 0xFF000000.toInt())
        if (!fromField) field.setText(hexArgb(color, allowAlpha))
        fieldDot.setColor(color)
        // The picked swatch: a ring in ink a gap away from it, and a check in the colour's own readable ink.
        for ((v, sc) in rings) {
            val on = !follow && !extra && hex(sc) == hex(color)
            ((v.background as android.graphics.drawable.LayerDrawable).getDrawable(0) as GradientDrawable).setStroke(
                (2 * dp).toInt(),
                if (on) m3.onSurface else 0,
            )
            (v as android.widget.ImageView).setImageDrawable(if (on) symbol("check", onColor(sc), 18f) else null)
            v.isSelected = on // TalkBack hears the ring and check as "selected"
        }
        updateFamilyRings()
        chip.text = (if (follow) "✓  " else "") + getString(autoName)
        chip.isSelected = follow
        chip.contentDescription = getString(autoName)
        chip.setTextColor(if (follow) onColor(m3.onSurface) else m3.onSurface)
        chip.background = rounded(if (follow) m3.onSurface else 0, 16 * dp, if (follow) 0 else m3.outlineVariant)
        extraChip?.apply {
            text = (if (extra) "✓  " else "") + getString(extraName)
            isSelected = extra
            contentDescription = getString(extraName)
            setTextColor(if (extra) onColor(m3.onSurface) else m3.onSurface)
            background = rounded(if (extra) m3.onSurface else 0, 16 * dp, if (extra) 0 else m3.outlineVariant)
        }
        setHexInvalid(false)
        updating = false
        paint(color)
    }
    chip.setOnClickListener {
        follow = true
        update(auto, false)
    }
    extraChip?.setOnClickListener {
        follow = false
        extraNext = true
        update(color, false)
    }

    // Ten colour families (2 rows of 5), then the six shades of the picked one: every swatch in two taps, on one
    // screen.
    fun swatch(sc: Int, onTap: () -> Unit) =
        object : android.widget.ImageView(this) {
                override fun onMeasure(w: Int, h: Int) {
                    val s = minOf(MeasureSpec.getSize(w), (56 * dp).toInt())
                    setMeasuredDimension(s, s)
                }
            }
            .apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER
                isFocusable = true
                // Keep LayerDrawable as background (selection ring casts it); draw D-pad focus ring in foreground.
                foreground = pressable(null, 999 * dp)
                // Outer ring (shown when picked) around the swatch, inset to leave a gap.
                background =
                    android.graphics.drawable
                        .LayerDrawable(
                            arrayOf(
                                GradientDrawable().apply { shape = GradientDrawable.OVAL },
                                GradientDrawable().apply {
                                    shape = GradientDrawable.OVAL
                                    setColor(sc)
                                    // Every swatch keeps a hairline, so white and pale tones still read.
                                    setStroke(maxOf(1, dp.toInt()), m3.outlineVariant)
                                },
                            ),
                        )
                        .apply {
                            val inset = (5 * dp).toInt()
                            setLayerInset(1, inset, inset, inset, inset)
                        }
                contentDescription = hex(sc)
                setOnClickListener { onTap() }
            }
    fun swatchCell(v: View) =
        android.widget.FrameLayout(this).apply {
            addView(v, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
    fun cell() =
        LinearLayout.LayoutParams(0, -2, 1f).apply {
            setMargins((2 * dp).toInt(), (2 * dp).toInt(), (2 * dp).toInt(), (2 * dp).toInt())
        }
    val families = swatches()
    var family = families.indexOfFirst { f -> f.any { hex(it) == hex(color) } }.coerceAtLeast(0)
    val familyDots = ArrayList<View>()
    val shadeRow = LinearLayout(this)
    lateinit var showFamily: (Int) -> Unit
    families.chunks(5).forEachIndexed { r, five ->
        grid.addView(
            LinearLayout(this).apply {
                five.forEachIndexed { k, f ->
                    val index = r * 5 + k
                    val dot =
                        swatch(f[3]) {
                            follow = false
                            showFamily(index)
                            update((f[3] and 0xFFFFFF) or (alpha shl 24), false)
                        }
                    familyDots += dot
                    addView(swatchCell(dot), cell())
                }
            },
            LinearLayout.LayoutParams(-1, -2),
        )
    }
    grid.addView(
        View(this).apply { setBackgroundColor(m3.outlineVariant) },
        LinearLayout.LayoutParams(-1, maxOf(1, dp.toInt())).apply {
            setMargins((8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
        },
    )
    grid.addView(shadeRow, LinearLayout.LayoutParams(-1, -2))
    updateFamilyRings = {
        val showRing = !follow && !extra
        familyDots.forEachIndexed { i, v ->
            val on = showRing && i == family
            ((v.background as android.graphics.drawable.LayerDrawable).getDrawable(0) as GradientDrawable).setStroke(
                (2 * dp).toInt(),
                if (on) m3.onSurface else 0,
            )
            v.isSelected = on
        }
    }
    showFamily = { f ->
        family = f
        updateFamilyRings()
        rings.clear()
        shadeRow.removeAllViews()
        for (sc in families[f]) {
            val v =
                swatch(sc) {
                    follow = false
                    update((sc and 0xFFFFFF) or (alpha shl 24), false)
                }
            rings += v to sc
            shadeRow.addView(swatchCell(v), cell())
        }
    }
    showFamily(family)

    fun LinearLayout.addSliderRow(s: Slider) {
        addView(s.label.apply { setPadding(0, pad / 2, 0, 0) })
        s.bar.progressDrawable =
            android.graphics.drawable.LayerDrawable(arrayOf(s.track)).apply {
                setLayerGravity(0, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL)
                setLayerHeight(0, (8 * dp).toInt())
            }
        s.bar.thumbTintList = android.content.res.ColorStateList.valueOf(m3.onSurface)
        s.bar.setOnSeekBarChangeListener(
            object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: android.widget.SeekBar, v: Int, user: Boolean) {
                    if (!updating) {
                        s.set(v)
                        follow = false
                        update(null, false)
                    }
                }

                override fun onStartTrackingTouch(b: android.widget.SeekBar) {}

                override fun onStopTrackingTouch(b: android.widget.SeekBar) {}
            },
        )
        fun step(sign: Int, label: Int) =
            text(if (sign < 0) "−" else "+", 22f).apply {
                gravity = Gravity.CENTER
                background = pressable(null, 24 * dp)
                contentDescription = getString(label, getString(s.name))
                setOnClickListener {
                    s.set((s.get() + sign).coerceIn(0, s.limit))
                    follow = false
                    update(null, false)
                }
            }
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    step(-1, R.string.step_less),
                    LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt()),
                )
                addView(s.bar, LinearLayout.LayoutParams(0, (48 * dp).toInt(), 1f))
                addView(
                    step(1, R.string.step_more),
                    LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt()),
                )
            },
        )
    }

    // Exact color: folded away, as most picks are a swatch.
    val exact =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            for (s in sliders) addSliderRow(s)
        }
    fun exactChevron(open: Boolean) =
        symbol(if (open) "up" else "down", m3.onSurfaceVariant, 18f).apply {
            setBounds(0, 0, intrinsicWidth, intrinsicHeight)
        }
    val exactHeader =
        text(getString(R.string.exact_color), 15f).apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = (48 * dp).toInt()
            compoundDrawablePadding = (6 * dp).toInt()
            setCompoundDrawablesRelative(null, null, exactChevron(false), null)
            background = pressable(null, 8 * dp)
            setOnClickListener {
                val open = exact.visibility != View.VISIBLE
                exact.visibility = if (open) View.VISIBLE else View.GONE
                setCompoundDrawablesRelative(null, null, exactChevron(open), null)
            }
        }
    val fieldBox =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(field.apply { minHeight = (48 * dp).toInt() }, LinearLayout.LayoutParams(-1, -2))
            addView(hexHint, LinearLayout.LayoutParams(-1, -2))
        }
    val hexOwnRow = extraChip != null || resources.configuration.fontScale > 1.35f
    val controls =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                LinearLayout(context).apply {
                    // At least 48 dp touch target, not fixed: a large font scale expands cleanly.
                    gravity = Gravity.TOP
                    addView(chip.apply { minHeight = (48 * dp).toInt() }, LinearLayout.LayoutParams(-2, -2))
                    extraChip?.let {
                        it.minHeight = (48 * dp).toInt()
                        addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = pad / 2 })
                    }
                    // Two chips or large font scale leave the hex too little room: it gets its own row.
                    if (!hexOwnRow)
                        addView(
                            fieldBox,
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = pad / 2 },
                        )
                },
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = pad / 2 },
            )
            if (hexOwnRow)
                addView(
                    fieldBox,
                    LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = pad / 2 },
                )
            addView(grid)
            alphaSlider?.let { addSliderRow(it) }
            addView(exactHeader, LinearLayout.LayoutParams(-1, -2).apply { topMargin = pad / 2 })
            addView(exact)
            setPadding(0, 0, 0, pad / 2)
        }
    field.addTextChangedListener(
        object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

            override fun afterTextChanged(s: Editable) {
                if (updating) return
                val raw = s.toString()
                val c = parseHexColor(raw, allowAlpha)
                if (c == null) {
                    setHexInvalid(true)
                    return
                } // save only what the field shows
                // Non-alpha pickers strip any #AARRGGBB alpha prefix and normalize the field to #RRGGBB.
                if (!allowAlpha && raw.trim().removePrefix("#").length == 8) {
                    val normalized = hexArgb(c, false)
                    updating = true
                    field.setText(normalized)
                    field.setSelection(normalized.length)
                    updating = false
                }
                if (hexArgb(c, allowAlpha) != hexArgb(color, allowAlpha) || follow || extra) {
                    follow = false
                    extraNext = false
                    update(c, true)
                } else setHexInvalid(false)
            }
        },
    )
    update(color, false)

    // The controls scroll beside a fixed sample: under it in portrait, next to it in landscape, where there's no height
    // for both. Adapts dynamically on rotation/resize and clamps to the incoming MeasureSpec so tight screens
    // (e.g. 360x640 dp) never push the bottom of the scroll region under the Cancel/Done bar.
    fun isWide() = resources.displayMetrics.run { widthPixels > heightPixels }
    val scroll =
        object : android.widget.ScrollView(this) {
                override fun onMeasure(w: Int, h: Int) {
                    val cap = (resources.displayMetrics.heightPixels * if (isWide()) 0.5f else 0.45f).toInt()
                    val limit =
                        if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) cap
                        else minOf(cap, MeasureSpec.getSize(h))
                    super.onMeasure(w, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
                }
            }
            .apply { addView(controls) }
    val sampleHolder =
        object : android.widget.ScrollView(this) {
                override fun onMeasure(w: Int, h: Int) {
                    if (isWide()) {
                        val cap = (resources.displayMetrics.heightPixels * 0.5f).toInt()
                        val limit =
                            if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) cap
                            else minOf(cap, MeasureSpec.getSize(h))
                        super.onMeasure(w, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
                    } else super.onMeasure(w, h)
                }
            }
            .apply {
                isVerticalScrollBarEnabled = false
                addView(sample, android.widget.FrameLayout.LayoutParams(-1, -2))
            }
    val box =
        object : LinearLayout(this) {
                private var laidOutWide: Boolean? = null

                private fun syncLayout(wide: Boolean) {
                    if (laidOutWide == wide) return
                    laidOutWide = wide
                    orientation = if (wide) HORIZONTAL else VERTICAL
                    sampleHolder.layoutParams =
                        if (wide) LayoutParams(0, -2, 1f).apply { marginEnd = pad }
                        else LayoutParams(-1, -2).apply { bottomMargin = pad / 2 }
                    scroll.layoutParams = if (wide) LayoutParams(0, -2, 1f) else LayoutParams(-1, -2, 1f)
                }

                override fun onMeasure(w: Int, h: Int) {
                    syncLayout(isWide())
                    super.onMeasure(w, h)
                }
            }
            .apply {
                setPadding(pad, pad / 2, pad, 0)
                addView(sampleHolder)
                addView(scroll)
            }
    sheet()
        .setTitle(title)
        .setView(box)
        .setPositiveButton(R.string.done) { _, _ -> if (extra) onExtra() else save(if (follow) null else color) }
        .setNegativeButton(R.string.cancel, null)
        .show()
        .also { d ->
            saveButton = d.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            // Legend ink, not the accent: the accent is what's being picked here (DESIGN.md, the Ink Not Accent Rule).
            listOf(android.app.AlertDialog.BUTTON_POSITIVE, android.app.AlertDialog.BUTTON_NEGATIVE).forEach {
                d.getButton(it)
                    ?.setTextColor(
                        android.content.res.ColorStateList(
                            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                            intArrayOf(blend(m3.onSurface, m3.surfaceHigh, 0.55f), m3.onSurface),
                        ),
                    )
            }
        }
}

/**
 * Picks a drawer tab's colour ([current] null: from the theme), over a sample of the tab bar with the tab selected
 * beside [other] (none: the tab alone).
 */
fun VulcanActivity.pickTabColor(
    name: String,
    current: String?,
    other: String? = allTabName(),
    done: (String?) -> Unit,
) {
    val pad = (12 * dp).toInt()
    fun pill(label: String) =
        text(label, 14f).apply {
            gravity = Gravity.CENTER
            minHeight = (40 * dp).toInt()
            setPadding(pad * 3 / 2, 0, pad * 3 / 2, 0)
        }
    val all =
        pill(other.orEmpty()).apply {
            setTextColor(m3.onSurfaceVariant)
            if (other == null) visibility = View.GONE
        }
    val tab = pill(name)
    val bar =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
            background = rounded(m3.surface, 16 * dp, m3.outlineVariant)
            addView(all, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = pad })
            addView(tab, LinearLayout.LayoutParams(-2, -2))
        }
    val auto = drawerTabFill()
    colorSheet(
        R.string.tab_color,
        current?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: auto,
        current == null,
        auto,
        R.string.color_from_theme,
        bar,
        { c ->
            tab.background = rounded(c, 20 * dp)
            tab.setTextColor(onColor(c))
        },
    ) { c ->
        done(c?.let(::hex))
    }
}

/**
 * Picks a widget's own colour ([current] "" for the phone's), over a sample in the colours a widget takes from it. Done
 * gives the colour as #RRGGBB, or null for the phone's.
 */
fun VulcanActivity.pickWidgetColor(current: String, done: (String?) -> Unit) {
    val pad = (16 * dp).toInt()
    val sample =
        text(getString(R.string.widget_color_sample), 15f).apply {
            gravity = Gravity.CENTER
            minHeight = (64 * dp).toInt()
            setPadding(pad, pad, pad, pad)
        }
    val systemPalette = palette(this, m3.dark, "system")
    val auto =
        if (android.os.Build.VERSION.SDK_INT >= 31)
            runCatching { getColor(android.R.color.system_accent1_500) }.getOrDefault(systemPalette.primary)
        else systemPalette.primary
    colorSheet(
        R.string.widget_color,
        runCatching { Color.parseColor(current) }.getOrNull() ?: auto,
        current.isEmpty(),
        auto,
        R.string.widget_color_phone,
        sample,
        { c ->
            val p = if (hex(c) == hex(auto)) systemPalette else seedPalette(c, m3.dark)
            sample.background = rounded(p.primaryContainer, 20 * dp)
            sample.setTextColor(p.onPrimaryContainer)
        },
    ) { c ->
        // Following "Phone's colors", or picking its colour again: revert tint to "" rather than pinning a hex.
        done(if (c == null || hex(c) == hex(auto)) null else hex(c))
    }
}

/**
 * Theme color as cards, each a small picture of that look: Appliance, the system colours, the wallpaper's (Android 12+;
 * before, the system colours are the wallpaper's), AMOLED Black, and your own colour, which opens the colour sheet to
 * pick the colour the theme is built from. Saves "appliance", "system", "wallpaper", "amoled" or a hex.
 */
fun SettingsActivity.pickTheme(c: Choice, save: (String) -> Unit) {
    val pad = (12 * dp).toInt()
    // Android 12+ has system colours of its own, beside the wallpaper's; before, the system colours are the
    // wallpaper's, so a "wallpaper" restored from a newer phone is the same card as "system" (FW4A11-01).
    val twelve = android.os.Build.VERSION.SDK_INT >= 31
    val now = looks[c].let { if (!twelve && it == "wallpaper") "system" else it }
    val mine = now.takeIf { it.startsWith("#") }
    val cards =
        listOfNotNull(
            "appliance" to R.string.theme_appliance,
            "system" to if (twelve) R.string.theme_system else R.string.theme_wallpaper,
            ("wallpaper" to R.string.theme_wallpaper).takeIf { twelve },
            "amoled" to R.string.theme_amoled,
            (mine ?: "#1E88E5") to R.string.theme_yours,
        )
    lateinit var d: android.app.AlertDialog
    fun card(value: String, title: Int): View {
        val p = palette(this, darkPanels, value, looks.colors(darkPanels))
        val chosen = value == now || title == R.string.theme_yours && mine != null
        val picture =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
                background = rounded(p.surface, 14 * dp, m3.outlineVariant)
                addView(
                    View(context).apply { background = rounded(p.raised, 6 * dp) },
                    LinearLayout.LayoutParams(-1, (18 * dp).toInt()),
                )
                addView(
                    View(context).apply { background = rounded(p.onSurfaceVariant, 3 * dp) },
                    LinearLayout.LayoutParams((56 * dp).toInt(), (6 * dp).toInt()).apply { topMargin = pad * 2 / 3 },
                )
                addView(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            View(context).apply { background = rounded(p.well, 9 * dp) },
                            LinearLayout.LayoutParams(0, (18 * dp).toInt(), 1f).apply { marginEnd = pad / 2 },
                        )
                        addView(
                            View(context).apply { background = rounded(p.signal, 9 * dp) },
                            LinearLayout.LayoutParams((28 * dp).toInt(), (18 * dp).toInt()),
                        )
                    },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = pad * 2 / 3 },
                )
            }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad / 2, pad / 2, pad / 2, pad / 2)
            isFocusable = true
            // The shared picked-card look: an ink rim, the name in bold (#4), pressable so TV D-pad focuses it too.
            background =
                if (chosen) pressable(rounded(m3.raised, 18 * dp, m3.onSurface, 2f * dp), 18 * dp)
                else pressable(rounded(0, 18 * dp, m3.outlineVariant), 18 * dp)
            addView(picture)
            addView(
                text(getString(title), 14f, medium = chosen).apply {
                    setPaddingRelative(pad / 3, pad / 2, 0, pad / 3)
                },
            )
            contentDescription = getString(title)
            isSelected = chosen
            setOnClickListener {
                d.dismiss()
                if (title != R.string.theme_yours) return@setOnClickListener save(value)
                // Your color: the sheet's chip goes back to the wallpaper's colours ("system" before Android 12).
                val (preview, paintScheme) = schemePreview()
                val reset = if (android.os.Build.VERSION.SDK_INT >= 31) "wallpaper" else "system"
                val wallpaper = palette(this@pickTheme, darkPanels, reset).signal
                colorSheet(
                    R.string.theme_yours,
                    mine?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: wallpaper,
                    false,
                    wallpaper,
                    R.string.theme_wallpaper,
                    preview,
                    { paintScheme(palette(this@pickTheme, darkPanels, hex(it), looks.colors(darkPanels))) },
                ) { picked ->
                    save(picked?.let(::hex) ?: reset)
                }
            }
        }
    }
    val grid =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            cards.chunks(2).forEach { two ->
                addView(
                    LinearLayout(context).apply {
                        two.forEach { (v, t) -> addView(card(v, t), LinearLayout.LayoutParams(0, -2, 1f)) }
                    },
                )
            }
        }
    val scroll = android.widget.ScrollView(this).apply { addView(grid) }
    d = sheet().setTitle(c.title).setView(scroll).setNegativeButton(R.string.cancel, null).show()
}
