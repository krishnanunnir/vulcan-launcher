package dev.vulcanlauncher.home

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.icons.accessibleActions
import dev.vulcanlauncher.model.ACTION_SYMBOLS
import dev.vulcanlauncher.model.actionName
import dev.vulcanlauncher.model.searchIconsOf
import dev.vulcanlauncher.ui.Palette
import dev.vulcanlauncher.ui.SIGNAL
import dev.vulcanlauncher.ui.blend
import dev.vulcanlauncher.ui.housing
import dev.vulcanlauncher.ui.onHold
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.well

/**
 * A search bar colour under this alpha (half + 1) shows more wallpaper than colour: its text is white, as home's
 * labels. Strict `<` keeps the home bar, drawer bar and Settings preview on the same threshold (alpha 128 and below).
 */
const val SEARCH_SEE_THROUGH = 129

/** Inner height in dp of the home and Now search bar slot (used for both Vulcan's pill and replacement widgets). */
const val SEARCH_BAR_HEIGHT_DP = 52

/** Horizontal outer padding in dp around the home search bar slot. */
const val SEARCH_BAR_PAD_H_DP = 16

/**
 * Search bar on the home screen, an Appliance part: a raised housing pill with a machined rim, the glyph and label
 * printed on it, and the mic as a key sunk in a round well. Tap opens drawer search, the mic starts voice search.
 */
fun MainActivity.searchBar(): View {
    val height = SEARCH_BAR_HEIGHT_DP * dp
    val p = (SEARCH_BAR_PAD_H_DP * dp).toInt()
    val content =
        widgetFlow.searchBarWidgetView()?.also { hosted -> accessibleActions(hosted, menu = { searchBarMenu() }) }
            ?: searchPill(height).apply {
                onHold { searchBarMenu() }
            }
    // Swipe up from the bar is home's (HomeTouch pulls the drawer up); a tap or hold stays the bar's.
    return FrameLayout(this).apply {
        // Room under the bar for the pill's shadow; kept identical for replacement widgets so slot height stays steady.
        setPadding(p, p / 2, p, (10 * dp).toInt())
        clipToPadding = false
        addView(content, FrameLayout.LayoutParams(-1, height.toInt()))
    }
}

/** Ink that reads on a search bar of [color]: [behind]'s where the bar is mostly see-through, else dark on light. */
fun searchInk(color: Int, behind: Int): Int =
    if (color ushr 24 < SEARCH_SEE_THROUGH) behind else if (isLight(color)) 0xFF2A2A28.toInt() else Color.WHITE

private fun isLight(color: Int) =
    (color shr 16 and 0xFF) * 0.299 + (color shr 8 and 0xFF) * 0.587 + (color and 0xFF) * 0.114 > 150

/**
 * Vulcan's search pill, [height] tall, as Search bar's style and colour draw it: a tap opens the drawer's search, its
 * mic voice search. Home's bar and the Now page's search card.
 */
fun MainActivity.searchPill(height: Float, palette: Palette = m3): LinearLayout {
    val system = looks.str("searchColor") == "system"
    val color = themed("searchColor", palette.surface)
    val alpha = Color.alpha(color)
    val translucent = !system && alpha < 255
    val light = isLight(color)
    val ink = if (system) palette.onSurface else searchInk(color, Color.WHITE)
    val ink2 = if (system) palette.onSurfaceVariant else ink and 0xFFFFFF or 0xB3000000.toInt()
    val shadowed = translucent && (ink and 0xFFFFFF) == 0xFFFFFF
    val shadowColor = 0x99000000.toInt()
    fun icon(name: String, size: Float): Drawable {
        val d = symbol(name, ink, size)
        return if (shadowed) ShadowedDrawable(d, symbol(name, shadowColor, size), dp) else d
    }
    val radius =
        when (looks.str("searchStyle")) {
            "rect" -> 0f
            "rounded" -> 14 * dp
            else -> height / 2
        }
    val key = 40 * dp
    val hit = 48 * dp
    val hitInset = ((hit - key) / 2).toInt()
    // Keeping the search tap target as a sibling of the trailing buttons lets D-pad Left/Right move between them,
    // while delegating outer click/hold/touch listeners to it keeps Home long-press and Now card tap/reorder working.
    val (logo, buttons) = searchIconsOf(looks.str("searchIcons"))
    val searchTap =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative((18 * dp).toInt(), 0, ((if (buttons.isEmpty()) 18 else 4) * dp).toInt(), 0)
            background = pressable(null, radius, ink)
            isFocusable = true
            when (logo) {
                "search" -> icon("search", 22f)
                "vulcan" ->
                    VulcanMark(
                        ink,
                        (26 * dp).toInt(),
                        (18 * dp).toInt(),
                        if (shadowed) shadowColor else 0,
                        if (shadowed) dp else 0f,
                    )
                else -> null
            }?.let { mark ->
                addView(
                    ImageView(context).apply { setImageDrawable(mark) },
                    LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (14 * dp).toInt() },
                )
            }
            addView(
                text(getString(R.string.search), 15f, ink2).apply {
                    setSingleLine()
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    if (shadowed) setShadowLayer(2.5f * dp, 0f, dp, shadowColor)
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            setOnClickListener { homeMenus.perform("search") }
        }
    return object : LinearLayout(this) {
            override fun setOnClickListener(l: OnClickListener?) {
                searchTap.setOnClickListener(l)
            }

            override fun setOnLongClickListener(l: OnLongClickListener?) {
                searchTap.setOnLongClickListener(l)
            }

            override fun setOnTouchListener(l: OnTouchListener?) {
                searchTap.setOnTouchListener(l)
            }

            override fun setHapticFeedbackEnabled(hapticFeedbackEnabled: Boolean) {
                super.setHapticFeedbackEnabled(hapticFeedbackEnabled)
                searchTap.isHapticFeedbackEnabled = hapticFeedbackEnabled
            }
        }
        .apply {
            gravity = Gravity.CENTER_VERTICAL
            if (translucent) {
                background =
                    rounded(
                        color,
                        radius,
                        if (alpha < SEARCH_SEE_THROUGH) (ink and 0xFFFFFF) or 0x33000000 else 0,
                        dp,
                    )
                elevation = 0f
            } else {
                housing(this, radius, color)
                elevation = 6 * dp
            }
            // The logo and the buttons at the end, as Nova's search bar (searchIcons, T1-10).
            setPaddingRelative(0, 0, ((if (buttons.isEmpty()) 0 else 2) * dp).toInt(), 0)
            addView(searchTap, LinearLayout.LayoutParams(0, -1, 1f))
            val wellColor =
                when {
                    system -> palette.well
                    translucent -> (ink and 0xFFFFFF) or ((maxOf(alpha / 6, 28)) shl 24)
                    else -> blend(color, Color.BLACK, if (light) 0.07f else 0.3f)
                }
            for ((i, b) in buttons.withIndex()) addView(
                ImageView(context).apply {
                    setImageDrawable(icon(ACTION_SYMBOLS[b] ?: "bolt", 20f))
                    contentDescription = actionName(b)
                    scaleType = ImageView.ScaleType.CENTER
                    isFocusable = true
                    background =
                        android.graphics.drawable.InsetDrawable(
                            pressable(well(minOf(radius, key / 2), wellColor), minOf(radius, key / 2), ink),
                            hitInset,
                        )
                    setOnClickListener { homeMenus.perform(b) }
                },
                LinearLayout.LayoutParams(hit.toInt(), hit.toInt()).apply {
                    if (i > 0) marginStart = (2 * dp).toInt()
                },
            )
        }
}

/** Draws a subtle offset shadow copy of [main] under it, for white ink over a see-through bar. */
private class ShadowedDrawable(
    private val main: Drawable,
    private val shadow: Drawable,
    private val dy: Float,
) : Drawable() {
    override fun draw(canvas: Canvas) {
        main.setBounds(bounds)
        shadow.setBounds(bounds)
        canvas.save()
        canvas.translate(0f, dy)
        shadow.draw(canvas)
        canvas.restore()
        main.draw(canvas)
    }

    override fun getIntrinsicWidth() = main.intrinsicWidth

    override fun getIntrinsicHeight() = main.intrinsicHeight

    override fun setAlpha(alpha: Int) {
        main.alpha = alpha
        shadow.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        main.colorFilter = colorFilter
        shadow.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * Vulcan's mark for the search bar: the launcher icon's sun over its horizon (ic_launcher_foreground.xml), the sun in
 * the brand orange and the horizon in the bar's [ink], so it reads on a light bar too.
 */
private class VulcanMark(
    private val ink: Int,
    private val w: Int,
    private val h: Int,
    private val shadow: Int = 0,
    private val shadowDy: Float = 0f,
) : android.graphics.drawable.Drawable() {
    private val sun = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = SIGNAL }
    private val horizon =
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            style = android.graphics.Paint.Style.STROKE
            strokeCap = android.graphics.Paint.Cap.ROUND
        }

    override fun draw(canvas: android.graphics.Canvas) {
        // The icon's drawing spans x 29.4..78.6 and y 34.5..69.3 of its 108 units.
        val s = bounds.width() / 49.2f
        val x = bounds.left - 29.4f * s
        val y = bounds.top + (bounds.height() - 34.8f * s) / 2 - 34.5f * s
        val r = 23.92f * s
        canvas.drawArc(x + 54 * s - r, y + 58.44f * s - r, x + 54 * s + r, y + 58.44f * s + r, 180f, 180f, true, sun)
        horizon.strokeWidth = 5.06f * s
        if (shadow != 0) {
            horizon.color = shadow
            val dy = y + 66.72f * s + shadowDy
            canvas.drawLine(x + 31.92f * s, dy, x + 76.08f * s, dy, horizon)
            horizon.color = ink
        }
        canvas.drawLine(x + 31.92f * s, y + 66.72f * s, x + 76.08f * s, y + 66.72f * s, horizon)
    }

    override fun getIntrinsicWidth() = w

    override fun getIntrinsicHeight() = h

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}

    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/**
 * Long-press menu for the persistent home search bar: swap in any search widget, restore Vulcan's, or open home menu.
 */
internal fun MainActivity.searchBarMenu() {
    val searchId = widgetFlow.searchBarWidgetId
    val info = if (searchId > 0) awm.getAppWidgetInfo(searchId) else null
    val hasWidget = searchId > 0
    val reconfigurable = info.isReconfigurable()
    val items =
        ArrayList<Pair<String, () -> Unit>>().apply {
            if (reconfigurable)
                add(
                    getString(R.string.settings) to
                        {
                            if (!handOffs.launchWidgetSetup(this@searchBarMenu, host, searchId, REQ_RECONFIG))
                                toast(R.string.cant_open, info!!.loadLabel(packageManager))
                        },
                )
            add(
                getString(R.string.search_bar_replace) to
                    {
                        if (locked) layoutLock.ask { widgetFlow.pickWidget(target = WidgetTarget.SEARCH_BAR) }
                        else widgetFlow.pickWidget(target = WidgetTarget.SEARCH_BAR)
                    },
            )
            if (hasWidget)
                add(
                    getString(R.string.search_bar_restore) to
                        {
                            if (locked) layoutLock.ask { widgetFlow.setSearchBarWidget(-1) }
                            else widgetFlow.setSearchBarWidget(-1)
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
