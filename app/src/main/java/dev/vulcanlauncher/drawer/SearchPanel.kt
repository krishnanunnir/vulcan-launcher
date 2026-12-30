package dev.vulcanlauncher.drawer

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.ClipboardHit
import dev.vulcanlauncher.model.SearchConfig
import dev.vulcanlauncher.model.SearchEngineDef
import dev.vulcanlauncher.model.SearchHistoryEntry
import dev.vulcanlauncher.ui.PANEL_REST
import dev.vulcanlauncher.ui.Palette
import dev.vulcanlauncher.ui.housingFace
import dev.vulcanlauncher.ui.legend
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.onHold
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.well
import kotlin.math.roundToInt

/** One compact pill inside [SearchPanel.appActionBar] under the #1 matched app. */
internal class QuickActionPill(
    val label: String,
    val icon: android.graphics.drawable.Drawable?,
    val danger: Boolean = false,
    val onClick: (View) -> Unit,
)

/**
 * Appliance-styled rich search surface for [Drawer]:
 * - [richScroll]: scrollable structured cards (Quick Answer hero cards, Contact cards with inline Call/SMS/WhatsApp/
 *   Telegram/Signal/Meet actions, and categorized raised panels for Shortcuts, Notes, Bookmarks, Calendar, Folders, and
 *   Settings).
 * - [engineBar]: compact horizontal search-engine strip right above the keyboard / search bar (tap to search,
 *   long-press to open in browser instead of app).
 * - [historyBar]: opt-in local recent queries & recently opened items strip shown while the search field is focused and
 *   empty.
 */
internal class SearchPanel(
    private val a: MainActivity,
    private val m3: Palette,
    private val onScrollDrag: () -> Unit,
) {
    private val dp = a.dp
    private val pad = (16 * dp).roundToInt()

    /** Actionable rich items in display order for Enter & physical keyboard Up/Down navigation. */
    private val rowViews = ArrayList<Pair<View, () -> Unit>>()
    var selectedIndex = -1
        private set

    private val richList =
        LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (6 * dp).roundToInt(), pad, (10 * dp).roundToInt())
            clipToPadding = false
        }

    val richScroll: ScrollView =
        object : ScrollView(a) {
                override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                    if (ev.actionMasked == MotionEvent.ACTION_MOVE) onScrollDrag()
                    return super.onInterceptTouchEvent(ev)
                }
            }
            .apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                visibility = View.GONE
                addView(richList, FrameLayout.LayoutParams(-1, -2))
            }

    private val engineRow =
        LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, (4 * dp).roundToInt(), pad, (4 * dp).roundToInt())
        }

    val engineBar: HorizontalScrollView =
        HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength((24 * dp).roundToInt())
            visibility = View.GONE
            addView(engineRow, FrameLayout.LayoutParams(-2, -2))
        }

    private var historyShowItems = false
    private val historyRow =
        LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, (4 * dp).roundToInt(), pad, (4 * dp).roundToInt())
        }

    val historyBar: HorizontalScrollView =
        HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(historyRow, FrameLayout.LayoutParams(-2, -2))
        }

    val clipboardBar: LinearLayout =
        LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, (4 * dp).roundToInt(), pad, (4 * dp).roundToInt())
            visibility = View.GONE
        }

    private val appActionRow =
        LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, (2 * dp).roundToInt(), pad, (4 * dp).roundToInt())
        }

    val appActionBar: HorizontalScrollView =
        HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength((24 * dp).roundToInt())
            visibility = View.GONE
            addView(appActionRow, FrameLayout.LayoutParams(-2, -2))
        }

    val hasRichContent: Boolean
        get() = richList.childCount > 0

    fun clear() {
        richList.removeAllViews()
        rowViews.clear()
        selectedIndex = -1
        richScroll.visibility = View.GONE
        engineBar.visibility = View.GONE
        historyBar.visibility = View.GONE
        clipboardBar.visibility = View.GONE
        appActionRow.removeAllViews()
        appActionBar.visibility = View.GONE
    }

    /** Renders inline shortcuts + quick-action pills for the #1 matched app beneath the search app row. */
    fun renderAppActionBar(appLabel: String, pills: List<QuickActionPill>) {
        appActionRow.removeAllViews()
        if (pills.isEmpty()) {
            appActionBar.visibility = View.GONE
            return
        }
        val gap = (8 * dp).roundToInt()
        appActionRow.addView(
            a.text("$appLabel:", 12f, m3.onSurfaceVariant, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = (100 * dp).roundToInt()
            },
            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = gap },
        )
        for (pill in pills) {
            appActionRow.addView(buildQuickActionPill(pill), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = gap })
        }
        appActionBar.visibility = View.VISIBLE
    }

    private fun buildQuickActionPill(pill: QuickActionPill): View {
        val fg = if (pill.danger) m3.signal else m3.onSurface
        val bg = a.well(20 * dp, m3.well, m3.dark)
        val iconSide = (18 * dp).roundToInt()
        return LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (48 * dp).roundToInt()
            setPadding((10 * dp).roundToInt(), (6 * dp).roundToInt(), (12 * dp).roundToInt(), (6 * dp).roundToInt())
            background = a.pressable(bg, 20 * dp, fg)
            if (pill.icon != null) {
                addView(
                    ImageView(a).apply {
                        setImageDrawable(pill.icon)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    },
                    LinearLayout.LayoutParams(iconSide, iconSide).apply { marginEnd = (6 * dp).roundToInt() },
                )
            }
            addView(
                a.text(pill.label, 12.5f, fg, medium = true).apply {
                    setSingleLine()
                    ellipsize = TextUtils.TruncateAt.END
                    maxWidth = (150 * dp).roundToInt()
                },
            )
            setOnClickListener {
                tick()
                pill.onClick(it)
            }
        }
    }

    /** Moves hardware-keyboard selection by [delta] (+1 down, -1 up); returns true if selection moved inside panel. */
    fun moveSelection(delta: Int): Boolean {
        if (rowViews.isEmpty()) return false
        val next = (selectedIndex + delta).coerceIn(0, rowViews.lastIndex)
        if (next == selectedIndex) return true
        select(next)
        return true
    }

    /** Activates the currently keyboard-highlighted rich item, or the first rich item if [fallbackFirst] is true. */
    fun activateSelected(fallbackFirst: Boolean = false): Boolean {
        val idx =
            if (selectedIndex in rowViews.indices) selectedIndex
            else if (fallbackFirst && rowViews.isNotEmpty()) 0 else -1
        if (idx < 0) return false
        rowViews[idx].second()
        return true
    }

    private fun select(index: Int) {
        if (selectedIndex in rowViews.indices) rowViews[selectedIndex].first.isActivated = false
        selectedIndex = index
        if (selectedIndex in rowViews.indices) {
            val v = rowViews[selectedIndex].first
            v.isActivated = true
            v.requestRectangleOnScreen(android.graphics.Rect(0, 0, v.width, v.height), false)
        }
    }

    /** Renders all structured search results cleanly grouped into Appliance hero cards and raised panels. */
    fun renderRich(
        answers: List<RichHit.Answer>,
        contacts: List<RichHit.Contact>,
        rows: List<RichHit.Row>,
    ) {
        richList.removeAllViews()
        rowViews.clear()
        selectedIndex = -1

        for (ans in answers) {
            richList.addView(
                answerCard(ans),
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (10 * dp).roundToInt() },
            )
        }

        if (contacts.isNotEmpty()) {
            addSectionPanel(a.getString(R.string.search_cat_contacts), contacts.map(::contactRow))
        }

        // Preserve category order defined in HitCategory.
        val byCat = rows.groupBy { it.category }
        for (cat in HitCategory.entries) {
            val catRows = byCat[cat].orEmpty()
            if (catRows.isEmpty()) continue
            addSectionPanel(a.getString(cat.titleRes), catRows.map(::standardRow))
        }

        richScroll.visibility = if (richList.childCount > 0) View.VISIBLE else View.GONE
    }

    /** Renders the compact horizontal search engine strip above the keyboard / next to the search bar. */
    fun renderEngineBar(
        query: String,
        engines: List<SearchEngineDef>,
        highlightedId: String?,
        onTap: (SearchEngineDef) -> Unit,
        onLongPress: (SearchEngineDef) -> Unit,
        onManage: () -> Unit,
    ) {
        engineRow.removeAllViews()
        if (query.isBlank() || engines.isEmpty()) {
            engineBar.visibility = View.GONE
            return
        }
        val gap = (8 * dp).roundToInt()
        var activeChip: View? = null
        for (eng in engines) {
            val active = eng.id == highlightedId
            val chipBg =
                if (active) a.rounded(m3.onSurface, 24 * dp)
                else if (m3.housing) a.housingFace(m3.raised, 24 * dp, m3.dark)
                else a.rounded(m3.surfaceHighest, 24 * dp)
            val fg = if (active) onColor(m3.onSurface) else m3.onSurface
            val chip =
                LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = (48 * dp).roundToInt()
                    setPaddingRelative(
                        (10 * dp).roundToInt(),
                        (6 * dp).roundToInt(),
                        (12 * dp).roundToInt(),
                        (6 * dp).roundToInt(),
                    )
                    background = a.pressable(chipBg, 24 * dp, fg)
                    val badge =
                        a.text(eng.badge, 11f, if (active) fg else m3.onSurfaceVariant, medium = true).apply {
                            gravity = Gravity.CENTER
                            minWidth = (20 * dp).roundToInt()
                            minHeight = (20 * dp).roundToInt()
                            setPadding(
                                (5 * dp).roundToInt(),
                                (2 * dp).roundToInt(),
                                (5 * dp).roundToInt(),
                                (2 * dp).roundToInt(),
                            )
                            background =
                                if (active) a.rounded((fg and 0xFFFFFF) or 0x22000000, 12 * dp)
                                else a.well(12 * dp, m3.well, m3.dark)
                        }
                    addView(
                        badge,
                        LinearLayout.LayoutParams(-2, -2).apply {
                            marginEnd = (6 * dp).roundToInt()
                        },
                    )
                    addView(
                        a.text(eng.name, 13f, fg, medium = true).apply {
                            setSingleLine()
                            ellipsize = TextUtils.TruncateAt.END
                        },
                    )
                    setOnClickListener { onTap(eng) }
                    onHold {
                        tick()
                        onLongPress(eng)
                    }
                }
            if (active) activeChip = chip
            engineRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = gap })
        }
        // Compact settings chip at the end of the strip to customize engines/aliases.
        val manage =
            ImageView(a).apply {
                setImageDrawable(a.symbol("settings", m3.onSurfaceVariant, 18f))
                contentDescription = a.getString(R.string.search_engines_page)
                scaleType = ImageView.ScaleType.CENTER
                background = a.pressable(a.well(24 * dp, m3.well, m3.dark), 24 * dp)
                setOnClickListener { onManage() }
            }
        engineRow.addView(manage, LinearLayout.LayoutParams((48 * dp).roundToInt(), (48 * dp).roundToInt()))
        engineBar.visibility = View.VISIBLE
        activeChip?.let { target ->
            a.afterLayout(engineBar) {
                if (!target.isAttachedToWindow || target.parent !== engineRow) return@afterLayout
                val x = (target.left - pad).coerceAtLeast(0)
                engineBar.smoothScrollTo(x, 0)
            }
        }
    }

    /** Renders the opt-in local search history strip while the search field is focused and empty. */
    fun renderHistoryBar(
        config: SearchConfig,
        entries: List<SearchHistoryEntry>,
        onSelect: (SearchHistoryEntry) -> Unit,
        onRemove: (SearchHistoryEntry) -> Unit,
        onClearAll: () -> Unit,
    ) {
        historyRow.removeAllViews()
        if (!config.saveHistory || entries.isEmpty()) {
            historyBar.visibility = View.GONE
            return
        }
        val queries = entries.filter { it.kind == "query" }
        val items = entries.filter { it.kind != "query" }
        if (historyShowItems && items.isEmpty()) historyShowItems = false
        if (!historyShowItems && queries.isEmpty() && items.isNotEmpty()) historyShowItems = true
        val shown = (if (historyShowItems) items else queries).take(12)
        val gap = (8 * dp).roundToInt()

        // Toggle pill between Queries and Recent opened items when both exist.
        if (queries.isNotEmpty() && items.isNotEmpty()) {
            val modeChip =
                a.text(
                        a.getString(
                            if (historyShowItems) R.string.search_history_recent else R.string.search_history_queries,
                        ),
                        12f,
                        onColor(m3.onSurface),
                        medium = true,
                    )
                    .apply {
                        gravity = Gravity.CENTER
                        minimumHeight = (48 * dp).roundToInt()
                        setPadding((12 * dp).roundToInt(), 0, (12 * dp).roundToInt(), 0)
                        background = a.pressable(a.rounded(m3.onSurface, 24 * dp), 24 * dp, onColor(m3.onSurface))
                        setOnClickListener {
                            historyShowItems = !historyShowItems
                            renderHistoryBar(config, entries, onSelect, onRemove, onClearAll)
                        }
                    }
            historyRow.addView(modeChip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = gap })
        }

        for (entry in shown) {
            val sym =
                when (entry.kind) {
                    "query" -> "history"
                    "app" -> "apps"
                    "contact" -> "person"
                    "setting" -> "settings"
                    "bookmark" -> "bookmark"
                    "note" -> "note"
                    else -> "history"
                }
            val bg =
                if (m3.housing) a.housingFace(m3.raised, 24 * dp, m3.dark) else a.rounded(m3.surfaceHighest, 24 * dp)
            val chip =
                LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = (48 * dp).roundToInt()
                    setPaddingRelative((10 * dp).roundToInt(), 0, (12 * dp).roundToInt(), 0)
                    background = a.pressable(bg, 24 * dp)
                    addView(
                        ImageView(a).apply { setImageDrawable(a.symbol(sym, m3.onSurfaceVariant, 15f)) },
                        LinearLayout.LayoutParams((16 * dp).roundToInt(), (16 * dp).roundToInt()).apply {
                            marginEnd = (6 * dp).roundToInt()
                        },
                    )
                    addView(
                        a.text(entry.label, 13f, m3.onSurface).apply {
                            setSingleLine()
                            maxWidth = (180 * dp).roundToInt()
                            ellipsize = TextUtils.TruncateAt.END
                            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                        },
                    )
                    setOnClickListener { onSelect(entry) }
                    onHold {
                        tick()
                        onRemove(entry)
                    }
                }
            historyRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = gap })
        }

        val clearBtn =
            a.text(a.getString(R.string.search_history_clear), 12f, m3.onSurfaceVariant, medium = true).apply {
                gravity = Gravity.CENTER
                minimumHeight = (48 * dp).roundToInt()
                setPadding((12 * dp).roundToInt(), 0, (12 * dp).roundToInt(), 0)
                background = a.pressable(a.well(24 * dp, m3.well, m3.dark), 24 * dp)
                setOnClickListener { onClearAll() }
            }
        historyRow.addView(clearBtn, LinearLayout.LayoutParams(-2, -2))
        historyBar.visibility = View.VISIBLE
    }

    /** Appliance Hero Card for Quick Answers (Calculator, Units, Date/Time, World Clock, Color, Phone, Link, Clock). */
    private fun answerCard(ans: RichHit.Answer): View {
        val cardRadius = 20 * dp
        val card =
            LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                background =
                    a.pressable(
                        if (m3.housing) a.housingFace(m3.raised, cardRadius, m3.dark)
                        else a.rounded(m3.surfaceContainer, cardRadius, m3.outlineVariant, dp / 2),
                        cardRadius,
                    )
                if (m3.housing) elevation = PANEL_REST * dp
                clipToOutline = true
                val p = (16 * dp).roundToInt()
                setPadding(p, (14 * dp).roundToInt(), p, (14 * dp).roundToInt())

                // Printed uppercase legend badge
                addView(
                    a.legend(ans.badge, 11f, m3.onSurfaceVariant).apply {
                        setPadding(0, 0, 0, (6 * dp).roundToInt())
                    },
                )

                // Headline row: optional color swatch or leading recessed well icon + big answer text
                addView(
                    LinearLayout(a).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        if (ans.swatchColor != null) {
                            addView(
                                View(a).apply {
                                    background =
                                        GradientDrawable().apply {
                                            setColor(ans.swatchColor)
                                            cornerRadius = 12 * dp
                                            setStroke(maxOf(1, dp.roundToInt()), m3.outlineVariant)
                                        }
                                },
                                LinearLayout.LayoutParams((42 * dp).roundToInt(), (42 * dp).roundToInt()).apply {
                                    marginEnd = (12 * dp).roundToInt()
                                },
                            )
                        } else if (ans.symbol != null) {
                            addView(
                                ImageView(a).apply {
                                    setImageDrawable(a.symbol(ans.symbol, m3.onSurface, 22f))
                                    scaleType = ImageView.ScaleType.CENTER
                                    background = a.well(20 * dp, m3.well, m3.dark)
                                },
                                LinearLayout.LayoutParams((40 * dp).roundToInt(), (40 * dp).roundToInt()).apply {
                                    marginEnd = (12 * dp).roundToInt()
                                },
                            )
                        }
                        addView(
                            LinearLayout(a).apply {
                                orientation = LinearLayout.VERTICAL
                                addView(
                                    a.text(ans.headline, 21f, m3.onSurface, medium = true).apply {
                                        maxLines = 2
                                        ellipsize = TextUtils.TruncateAt.END
                                        textDirection = View.TEXT_DIRECTION_LTR
                                        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                                    },
                                )
                                if (ans.detail.isNotEmpty()) {
                                    addView(
                                        a.text(ans.detail, 13f, m3.onSurfaceVariant).apply {
                                            maxLines = 2
                                            ellipsize = TextUtils.TruncateAt.END
                                            textDirection = View.TEXT_DIRECTION_LTR
                                            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                                            setPadding(0, (2 * dp).roundToInt(), 0, 0)
                                        },
                                    )
                                }
                            },
                            LinearLayout.LayoutParams(0, -2, 1f),
                        )
                    },
                )

                // Action pills row
                val allActions = listOf(ans.primaryAction) + ans.secondaryActions
                val actionsStrip =
                    HorizontalScrollView(a).apply {
                        isHorizontalScrollBarEnabled = false
                        val inner = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
                        allActions.forEachIndexed { idx, act ->
                            val primary = idx == 0
                            val pillBg =
                                if (primary) a.rounded(m3.onSurface, 24 * dp) else a.well(24 * dp, m3.well, m3.dark)
                            val fg = if (primary) onColor(m3.onSurface) else m3.onSurface
                            val pill =
                                LinearLayout(a).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                    minimumHeight = (48 * dp).roundToInt()
                                    setPadding((14 * dp).roundToInt(), 0, (14 * dp).roundToInt(), 0)
                                    background = a.pressable(pillBg, 24 * dp, fg)
                                    act.symbol?.let { sym ->
                                        addView(
                                            ImageView(a).apply { setImageDrawable(a.symbol(sym, fg, 16f)) },
                                            LinearLayout.LayoutParams((16 * dp).roundToInt(), (16 * dp).roundToInt())
                                                .apply {
                                                    marginEnd = (6 * dp).roundToInt()
                                                },
                                        )
                                    }
                                    addView(a.text(act.label, 13f, fg, medium = true))
                                    setOnClickListener { act.run() }
                                }
                            inner.addView(
                                pill,
                                LinearLayout.LayoutParams(-2, -2).apply {
                                    if (idx > 0) marginStart = (8 * dp).roundToInt()
                                },
                            )
                        }
                        addView(inner)
                    }
                addView(
                    actionsStrip,
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * dp).roundToInt() },
                )

                setOnClickListener { ans.primaryAction.run() }
            }
        rowViews += card to ans.primaryAction.run
        return card
    }

    private fun addSectionPanel(title: String, rows: List<View>) {
        richList.addView(
            a.legend(title, 11f, m3.onSurfaceVariant).apply {
                setPaddingRelative((12 * dp).roundToInt(), (6 * dp).roundToInt(), 0, (6 * dp).roundToInt())
            },
        )
        val radius = 20 * dp
        val panel =
            LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                background =
                    if (m3.housing) a.housingFace(m3.raised, radius, m3.dark)
                    else a.rounded(m3.surfaceContainer, radius, m3.outlineVariant, dp / 2)
                if (m3.housing) elevation = PANEL_REST * dp
                clipToOutline = true
                setPadding(0, (4 * dp).roundToInt(), 0, (4 * dp).roundToInt())
                rows.forEachIndexed { i, row ->
                    if (i > 0) {
                        addView(
                            View(a).apply { setBackgroundColor(m3.outlineVariant) },
                            LinearLayout.LayoutParams(-1, maxOf(1, (dp / 2).roundToInt())).apply {
                                marginStart = (64 * dp).roundToInt()
                                marginEnd = (16 * dp).roundToInt()
                            },
                        )
                    }
                    addView(row, LinearLayout.LayoutParams(-1, -2))
                }
            }
        richList.addView(
            panel,
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (10 * dp).roundToInt() },
        )
    }

    private fun contactRow(c: RichHit.Contact): View {
        val row =
            LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (60 * dp).roundToInt()
                setPaddingRelative(
                    (12 * dp).roundToInt(),
                    (8 * dp).roundToInt(),
                    (10 * dp).roundToInt(),
                    (8 * dp).roundToInt(),
                )
                background = rowBackground()

                // Avatar / initial well
                val avatarSize = (40 * dp).roundToInt()
                val avatar: View =
                    if (c.photo != null) {
                        ImageView(a).apply {
                            setImageDrawable(c.photo)
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            background = a.rounded(m3.well, 20 * dp)
                            clipToOutline = true
                        }
                    } else {
                        a.text(c.name.take(1).uppercase(), 16f, m3.onSurface, medium = true).apply {
                            gravity = Gravity.CENTER
                            background = a.well(20 * dp, m3.well, m3.dark)
                        }
                    }
                avatar.setOnClickListener { c.onOpen() }
                addView(
                    avatar,
                    LinearLayout.LayoutParams(avatarSize, avatarSize).apply { marginEnd = (12 * dp).roundToInt() },
                )

                // Name + phone subtitle
                addView(
                    LinearLayout(a).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(
                            a.text(c.name, 15f, m3.onSurface, medium = true).apply {
                                setSingleLine()
                                ellipsize = TextUtils.TruncateAt.END
                            },
                        )
                        if (c.phone.isNotEmpty()) {
                            val sub = if (c.allPhones.size > 1) "${c.phone} (+${c.allPhones.size - 1})" else c.phone
                            addView(
                                a.text(sub, 12.5f, m3.onSurfaceVariant).apply {
                                    setSingleLine()
                                    ellipsize = TextUtils.TruncateAt.END
                                },
                            )
                        }
                    },
                    LinearLayout.LayoutParams(0, -2, 1f),
                )

                // Inline quick action buttons (Call, SMS, WhatsApp, Telegram, Signal, Meet)
                val hitSize = (48 * dp).roundToInt()
                val btnInset = (5 * dp).roundToInt()
                for (act in c.actions.take(4)) {
                    val wellBg =
                        android.graphics.drawable.InsetDrawable(
                            a.pressable(a.well(19 * dp, m3.well, m3.dark), 19 * dp),
                            btnInset,
                        )
                    val btn: View =
                        if (act.symbol != null) {
                            ImageView(a).apply {
                                setImageDrawable(a.symbol(act.symbol, m3.onSurface, 18f))
                                scaleType = ImageView.ScaleType.CENTER
                                contentDescription = act.label
                                background = wellBg
                                setOnClickListener { act.run() }
                            }
                        } else {
                            a.text(act.badge.orEmpty(), 11f, m3.onSurface, medium = true).apply {
                                gravity = Gravity.CENTER
                                contentDescription = act.label
                                background = wellBg
                                setOnClickListener { act.run() }
                            }
                        }
                    addView(btn, LinearLayout.LayoutParams(hitSize, hitSize))
                }

                setOnClickListener { c.onOpen() }
            }
        rowViews += row to c.onOpen
        return row
    }

    private fun standardRow(r: RichHit.Row): View {
        val row =
            LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (54 * dp).roundToInt()
                setPaddingRelative(
                    (12 * dp).roundToInt(),
                    (8 * dp).roundToInt(),
                    (12 * dp).roundToInt(),
                    (8 * dp).roundToInt(),
                )
                background = rowBackground()
                r.spoken?.let { contentDescription = it }

                val iconSize = (38 * dp).roundToInt()
                val leading =
                    ImageView(a).apply {
                        if (r.icon != null) {
                            setImageDrawable(r.icon)
                            scaleType = ImageView.ScaleType.FIT_CENTER
                        } else {
                            setImageDrawable(a.symbol(r.symbol ?: "search", m3.onSurface, 20f))
                            scaleType = ImageView.ScaleType.CENTER
                            background = a.well(19 * dp, m3.well, m3.dark)
                        }
                    }
                addView(
                    leading,
                    LinearLayout.LayoutParams(iconSize, iconSize).apply { marginEnd = (14 * dp).roundToInt() },
                )

                addView(
                    LinearLayout(a).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(
                            a.text(r.title, 15f, m3.onSurface).apply {
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                            },
                        )
                        if (r.subtitle.isNotEmpty()) {
                            addView(
                                a.text(r.subtitle, 12.5f, m3.onSurfaceVariant).apply {
                                    maxLines = 1
                                    ellipsize = TextUtils.TruncateAt.END
                                    textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                                },
                            )
                        }
                    },
                    LinearLayout.LayoutParams(0, -2, 1f),
                )

                r.trailingAction?.let { act ->
                    val hitSize = (48 * dp).roundToInt()
                    val inset = (6 * dp).roundToInt()
                    val btn =
                        ImageView(a).apply {
                            setImageDrawable(a.symbol(act.symbol ?: "copy", m3.onSurfaceVariant, 18f))
                            scaleType = ImageView.ScaleType.CENTER
                            contentDescription = act.label
                            background =
                                android.graphics.drawable.InsetDrawable(
                                    a.pressable(a.well(18 * dp, m3.well, m3.dark), 18 * dp),
                                    inset,
                                )
                            setOnClickListener { act.run() }
                        }
                    addView(btn, LinearLayout.LayoutParams(hitSize, hitSize))
                }

                setOnClickListener { v -> r.onClick(v) }
                r.onLongClick?.let { long -> onHold { v -> long(v) } }
            }
        rowViews += row to { r.onClick(row) }
        return row
    }

    /** Renders a quiet dismissible Appliance contextual pill for an actionable foreground clipboard item. */
    fun renderClipboardBar(
        hit: ClipboardHit?,
        onPrimary: (ClipboardHit) -> Unit,
        onSecondary: ((ClipboardHit) -> Unit)?,
        onDismiss: () -> Unit,
    ) {
        clipboardBar.removeAllViews()
        if (hit == null) {
            clipboardBar.visibility = View.GONE
            return
        }
        val (titleText, subText, secondaryLabel, iconView) =
            when (hit) {
                is ClipboardHit.ColorHit ->
                    Quad(
                        hit.preview.hex,
                        "${a.getString(R.string.clipboard_label)} · ${hit.preview.rgbText}",
                        a.getString(R.string.clipboard_action_inspect),
                        View(a).apply {
                            background =
                                a.rounded(hit.preview.argb, 12 * dp, stroke = m3.outlineVariant, strokeWidth = dp)
                        },
                    )
                is ClipboardHit.UrlHit ->
                    Quad(
                        a.getString(R.string.clipboard_open_url, hit.label),
                        a.getString(R.string.clipboard_label),
                        a.getString(R.string.clipboard_action_save),
                        ImageView(a).apply {
                            setImageDrawable(a.symbol("globe", m3.onSurfaceVariant, 18f))
                            scaleType = ImageView.ScaleType.CENTER
                        },
                    )
                is ClipboardHit.PhoneHit ->
                    Quad(
                        a.getString(R.string.clipboard_call_number, hit.number),
                        a.getString(R.string.clipboard_label),
                        a.getString(R.string.clipboard_action_sms),
                        ImageView(a).apply {
                            setImageDrawable(a.symbol("phone", m3.onSurfaceVariant, 18f))
                            scaleType = ImageView.ScaleType.CENTER
                        },
                    )
                is ClipboardHit.UnitHit ->
                    Quad(
                        hit.conversion,
                        "${a.getString(R.string.clipboard_label)} · ${hit.raw}",
                        a.getString(R.string.clipboard_action_inspect),
                        ImageView(a).apply {
                            setImageDrawable(a.symbol("sparkle", m3.onSurfaceVariant, 18f))
                            scaleType = ImageView.ScaleType.CENTER
                        },
                    )
                is ClipboardHit.CalcHit ->
                    Quad(
                        "= ${hit.result}",
                        "${a.getString(R.string.clipboard_label)} · ${hit.raw}",
                        a.getString(R.string.clipboard_action_inspect),
                        ImageView(a).apply {
                            setImageDrawable(a.symbol("sparkle", m3.onSurfaceVariant, 18f))
                            scaleType = ImageView.ScaleType.CENTER
                        },
                    )
                is ClipboardHit.DateHit ->
                    Quad(
                        hit.result.headline,
                        "${a.getString(R.string.clipboard_label)} · ${hit.raw}",
                        a.getString(R.string.clipboard_action_inspect),
                        ImageView(a).apply {
                            setImageDrawable(a.symbol("calendar", m3.onSurfaceVariant, 18f))
                            scaleType = ImageView.ScaleType.CENTER
                        },
                    )
                is ClipboardHit.ClockHit ->
                    Quad(
                        "${hit.result.city} · ${hit.result.timeText}",
                        "${a.getString(R.string.clipboard_label)} · ${hit.result.detail}",
                        a.getString(R.string.clipboard_action_inspect),
                        ImageView(a).apply {
                            setImageDrawable(a.symbol("clock", m3.onSurfaceVariant, 18f))
                            scaleType = ImageView.ScaleType.CENTER
                        },
                    )
            }

        val ltrTitle =
            hit is ClipboardHit.ColorHit ||
                hit is ClipboardHit.UnitHit ||
                hit is ClipboardHit.CalcHit ||
                hit is ClipboardHit.ClockHit
        val pill =
            LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(
                    (12 * dp).roundToInt(),
                    (4 * dp).roundToInt(),
                    (2 * dp).roundToInt(),
                    (4 * dp).roundToInt(),
                )
                background =
                    a.pressable(
                        if (m3.housing) a.housingFace(m3.raised, 16 * dp, m3.dark)
                        else a.rounded(m3.raised, 16 * dp, stroke = m3.outlineVariant, strokeWidth = maxOf(1f, dp / 2)),
                        16 * dp,
                    )
                elevation = PANEL_REST * dp
                setOnClickListener { onPrimary(hit) }

                addView(
                    iconView,
                    LinearLayout.LayoutParams((24 * dp).roundToInt(), (24 * dp).roundToInt()).apply {
                        marginEnd = (10 * dp).roundToInt()
                    },
                )
                addView(
                    LinearLayout(a).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(0, (4 * dp).roundToInt(), 0, (4 * dp).roundToInt())
                        addView(
                            a.text(titleText, 14f, m3.onSurface, medium = true).apply {
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                textDirection =
                                    if (ltrTitle) View.TEXT_DIRECTION_LTR else View.TEXT_DIRECTION_FIRST_STRONG
                                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                            },
                        )
                        addView(
                            a.text(subText, 11f, m3.onSurfaceVariant).apply {
                                maxLines = 2
                                ellipsize = TextUtils.TruncateAt.END
                                textDirection =
                                    if (ltrTitle) View.TEXT_DIRECTION_LTR else View.TEXT_DIRECTION_FIRST_STRONG
                                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                            },
                        )
                    },
                    LinearLayout.LayoutParams(0, -2, 1f),
                )
                if (onSecondary != null && secondaryLabel != null) {
                    val vInset = (8 * dp).roundToInt()
                    val secBtn =
                        a.text(secondaryLabel, 12f, m3.onSurface, medium = true).apply {
                            val hp = (12 * dp).roundToInt()
                            gravity = Gravity.CENTER
                            minimumHeight = (48 * dp).roundToInt()
                            minimumWidth = (48 * dp).roundToInt()
                            setPadding(hp, vInset, hp, vInset)
                            background =
                                android.graphics.drawable.InsetDrawable(
                                    a.pressable(a.rounded(m3.well, 12 * dp), 12 * dp),
                                    0,
                                    vInset,
                                    0,
                                    vInset,
                                )
                            setOnClickListener { onSecondary(hit) }
                        }
                    addView(
                        secBtn,
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = (4 * dp).roundToInt() },
                    )
                }
                val dismissHit = (48 * dp).roundToInt()
                val dismissInset = (8 * dp).roundToInt()
                val dismissBtn =
                    ImageView(a).apply {
                        setImageDrawable(a.symbol("close", m3.onSurfaceVariant, 16f))
                        contentDescription = a.getString(R.string.clipboard_dismiss)
                        scaleType = ImageView.ScaleType.CENTER
                        background = android.graphics.drawable.InsetDrawable(a.pressable(null, 16 * dp), dismissInset)
                        setOnClickListener { onDismiss() }
                    }
                addView(dismissBtn, LinearLayout.LayoutParams(dismissHit, dismissHit))
            }
        clipboardBar.addView(pill, LinearLayout.LayoutParams(-1, -2))
        clipboardBar.visibility = View.VISIBLE
    }

    private data class Quad(val title: String, val sub: String, val secondary: String?, val icon: View)

    /** Pressable row background with a subtle highlight when selected via hardware keyboard. */
    private fun rowBackground(): android.graphics.drawable.Drawable {
        val states =
            android.graphics.drawable.StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_activated),
                    android.graphics.drawable.ColorDrawable((m3.onSurface and 0xFFFFFF) or 0x18000000),
                )
                addState(intArrayOf(), android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            }
        return a.pressable(states, 0f)
    }
}
