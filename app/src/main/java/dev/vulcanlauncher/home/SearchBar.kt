package dev.vulcanlauncher.home

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.ui.blend
import dev.vulcanlauncher.ui.housing
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.well

/**
 * A search bar colour under this alpha (half) shows more wallpaper than colour: its text is white, as home's labels.
 */
const val SEARCH_SEE_THROUGH = 128

/**
 * Search bar on the home screen, an Appliance part: a raised housing pill with a machined rim, the glyph and label
 * printed on it, and the mic as a key sunk in a round well. Tap opens drawer search, the mic starts voice search.
 */
fun MainActivity.searchBar(): View {
    val height = 52 * dp
    widgetFlow.searchBarWidgetView()?.let { hosted ->
        return FrameLayout(this).apply {
            val p = (16 * dp).toInt()
            val v = (4 * dp).toInt()
            setPadding(p, v, p, v)
            clipToPadding = false
            addView(hosted, FrameLayout.LayoutParams(-1, height.toInt()))
        }
    }
    val pill =
        searchPill(height).apply {
            setOnLongClickListener {
                searchBarMenu()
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
 * Vulcan's search pill, [height] tall, as Search bar's style and colour draw it: a tap opens the drawer's search, its
 * mic voice search. Home's bar and the Now page's search card.
 */
fun MainActivity.searchPill(height: Float): LinearLayout {
    val system = looks.str("searchColor") == "system"
    val color = themed("searchColor", m3.surface)
    val alpha = Color.alpha(color)
    val translucent = !system && alpha < 255
    val light = Color.red(color) * 0.299 + Color.green(color) * 0.587 + Color.blue(color) * 0.114 > 150
    val ink =
        when {
            system -> m3.onSurface
            alpha < SEARCH_SEE_THROUGH -> Color.WHITE
            light -> 0xFF2A2A28.toInt()
            else -> Color.WHITE
        }
    val ink2 = if (system) m3.onSurfaceVariant else ink and 0xFFFFFF or 0xB3000000.toInt()
    val radius =
        when (looks.str("searchStyle")) {
            "rect" -> 0f
            "rounded" -> 14 * dp
            else -> height / 2
        }
    val key = 40 * dp
    return LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        if (translucent) {
            background = rounded(color, radius, if (alpha < 40) 0x33FFFFFF else 0, dp)
            elevation = 0f
        } else {
            housing(this, radius, color)
            elevation = 6 * dp
        }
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
                val wellColor =
                    when {
                        system -> m3.well
                        translucent -> (ink and 0xFFFFFF) or ((maxOf(alpha / 6, 28)) shl 24)
                        else -> blend(color, Color.BLACK, if (light) 0.07f else 0.3f)
                    }
                background = pressable(well(minOf(radius, key / 2), wellColor), minOf(radius, key / 2), ink)
                setOnClickListener { homeMenus.perform("voice") }
            },
            LinearLayout.LayoutParams(key.toInt(), key.toInt()),
        )
        setOnClickListener { homeMenus.perform("search") }
    }
}

/**
 * Long-press menu for the persistent home search bar: swap in any search widget, restore Vulcan's, or open home menu.
 */
internal fun MainActivity.searchBarMenu() {
    val hasWidget = widgetFlow.searchBarWidgetId.let { it > 0 && awm.getAppWidgetInfo(it) != null }
    val items =
        buildList<Pair<String, () -> Unit>> {
            add(getString(R.string.search_bar_replace) to { widgetFlow.pickWidget(target = WidgetTarget.SEARCH_BAR) })
            if (hasWidget)
                add(
                    getString(R.string.search_bar_restore) to
                        {
                            if (locked) toast(R.string.layout_locked) else widgetFlow.setSearchBarWidget(-1)
                        },
                )
            add(getString(R.string.search_bar_home_menu) to { homeMenus.homeMenu() })
        }
    sheet()
        .setTitle(R.string.set_searchBar)
        .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
        .show()
}

/**
 * The Pages hint on two lines, broken at its last " · " rather than mid-phrase, with ⌂ drawn as the same house icon
 * that marks the home page under its thumbnail.
 */
internal fun MainActivity.pagesHint(): CharSequence {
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
                    if (android.os.Build.VERSION.SDK_INT >= 29) android.text.style.DynamicDrawableSpan.ALIGN_CENTER
                    else android.text.style.DynamicDrawableSpan.ALIGN_BOTTOM,
                ),
                at,
                at + 1,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }
}
