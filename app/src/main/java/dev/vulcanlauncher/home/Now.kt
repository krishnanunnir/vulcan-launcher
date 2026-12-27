package dev.vulcanlauncher.home

import android.Manifest
import android.annotation.SuppressLint
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import dev.vulcanlauncher.BadgeService
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.VulcanActivity
import dev.vulcanlauncher.drawer.EASE
import dev.vulcanlauncher.icons.IconStyle
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.NOW
import dev.vulcanlauncher.model.Surface
import dev.vulcanlauncher.model.itemsFromJson
import dev.vulcanlauncher.model.itemsToJson
import dev.vulcanlauncher.settings.Reorder
import dev.vulcanlauncher.settings.appSwitches
import dev.vulcanlauncher.settings.askName
import dev.vulcanlauncher.settings.moveItem
import dev.vulcanlauncher.settings.sheetToggle
import dev.vulcanlauncher.showSettings
import dev.vulcanlauncher.ui.Palette
import dev.vulcanlauncher.ui.colorKey
import dev.vulcanlauncher.ui.holdBuzz
import dev.vulcanlauncher.ui.housingFace
import dev.vulcanlauncher.ui.iconButton
import dev.vulcanlauncher.ui.legend
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.onHold
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.snackbar
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.well
import java.util.Locale
import kotlin.math.roundToInt

// The Now page: a calm, offline briefing surface (date/clock, 7-day agenda, active media, notes & bookmarks,
// Android widgets, and optional apps/contacts). No fixed bottom chrome; no network access.

private val nowWorker = java.util.concurrent.Executors.newSingleThreadExecutor()

fun VulcanActivity.granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/**
 * The locale's own pattern for a date skeleton ("EEEEdMMMM" is "Monday, 19 October" in English, "Montag, 19. Oktober"
 * in German).
 */
internal fun datePattern(skeleton: String) =
    android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton)

/** The Now page's built-in sections, in their default order. The date/clock header always leads above them. */
val NOW_CARDS = listOf("media", "calendar", "contacts", "notes", "apps")

/** data key: hides the Now page's Notes & bookmarks section when "on". */
const val NOW_NOTES_HIDDEN = "nowNotesHidden"

/**
 * The card order saved as "a,b,c" over the built-in and [custom] cards: unknown ids dropped, cards it doesn't name
 * (added since) at the end.
 */
fun nowOrder(saved: String?, custom: List<String> = emptyList()): List<String> =
    (NOW_CARDS + custom).let { all -> (saved.orEmpty().split(',').filter { it in all } + all).distinct() }

/** data key: the Now page's own cards, as items: one widget, or an item holding a row of apps as its children. */
const val NOW_CUSTOM = "nowCustom"

/** [Item.action] of the search bar card in [NOW_CUSTOM], and its id in the card order: there's only ever one. */
const val NOW_SEARCH = "search"

/** data key: the media deck shows one line ("on"). */
const val NOW_MEDIA_COMPACT = "nowMediaCompact"

/** data key: apps whose media the media deck doesn't show, as "pkg,pkg". */
const val NOW_MEDIA_HIDDEN = "nowMediaHidden"

/** data key: apps pinned to the front of the Frequently used row, as "key,key" in their order. */
const val NOW_PINNED = "nowPinned"

/** How many apps the Frequently used row holds, pinned ones included. */
const val NOW_APPS_MAX = 8

/** A comma list as data keys keep them. */
fun csv(s: String?) = s.orEmpty().split(',').filter { it.isNotEmpty() }

/** The Frequently used row: the [pinned] apps first in their order, then the most used of [frequent], [max] in all. */
fun <T> nowApps(pinned: List<T>, frequent: List<T>, max: Int = NOW_APPS_MAX) = (pinned + frequent).distinct().take(max)

/** [list] with [key] moved [by] places (-1 left, 1 right); as it was when that's past an end. */
fun <T> movedBy(list: List<T>, key: T, by: Int): List<T> = list.indexOf(key).let { moveItem(list, it, it + by) }

/** A card's id in the card order. Cards aren't edited, only added and removed, so their content names them. */
fun nowCardId(card: Item) =
    when {
        card.action == NOW_SEARCH -> NOW_SEARCH
        card.isWidget -> "w${card.widgetId}"
        else -> "a" + card.children.joinToString(",") { it.appKey }.hashCode()
    }

fun MainActivity.nowCards(): List<Item> = runCatching {
    itemsFromJson(store.data.getString(NOW_CUSTOM, null) ?: "[]")
}
    .getOrDefault(emptyList())

fun MainActivity.saveNowCards(cards: List<Item>) {
    store.edit { data.putString(NOW_CUSTOM, itemsToJson(cards)) }
    if (overlay?.kind != OverlayKind.NOW) nowAhead.prepare() else nowAhead.clear()
}

/**
 * Default pixel height of a Now widget card before the user resizes it: [minHeightPx], or `targetCellHeight * 74 dp`
 * for Android 12+ widgets that declare `0×0` min dimensions and only target cells, floored at `64 dp`.
 */
fun nowWidgetDefaultHeightPx(minHeightPx: Int, targetCellHeight: Int, dp: Float): Int {
    val fromCells = if (minHeightPx <= 0 && targetCellHeight > 0) (targetCellHeight * 74 * dp).toInt() else 0
    return maxOf(minHeightPx, fromCells, (64 * dp).toInt())
}

/**
 * A widget card's height is saved as its item's h, in steps of this many dp. 1, the default, is the widget's own
 * height.
 */
const val NOW_CARD_STEP = 8

/** The least height of a widget card, in dp, when the widget doesn't resize vertically. */
const val NOW_CARD_MIN = 48

/** The greatest height of a widget card, in dp, so dragging can't produce runaway cards. */
const val NOW_CARD_MAX = 960

/** Adds a custom app row card picked from the installed apps list. */
private fun MainActivity.addNowAppRowCard() {
    askName(getString(R.string.now_card_apps)) { name ->
        appSwitches(name, emptyList()) { keys ->
            val picked =
                keys.mapNotNull(repo.apps::get).map {
                    Item(0, 0, 0, pkg = it.pkg, cls = it.cls, user = it.serial)
                }
            val card = Item(0, 0, 0, children = picked, label = name)
            if (picked.isNotEmpty() && nowCards().none { nowCardId(it) == nowCardId(card) }) {
                saveNowCards(nowCards() + card)
                reopenNow()
            }
        }
    }
}

/** Prompts for a quick note, unhides Notes & bookmarks if hidden, and refreshes Now. */
private fun MainActivity.addNowQuickNote() {
    askName(getString(R.string.now_add_note)) { bodyText ->
        val trimmed = bodyText.trim()
        if (trimmed.isNotEmpty()) {
            val next =
                listOf(
                    dev.vulcanlauncher.model.NoteItem(
                        id = "n-${System.currentTimeMillis()}",
                        title = trimmed.take(40),
                        body = trimmed,
                        updatedAt = System.currentTimeMillis(),
                    ),
                ) + store.notes()
            store.saveNotes(next)
            if (store.data.getString(NOW_NOTES_HIDDEN, null) == "on") {
                store.edit { data.remove(NOW_NOTES_HIDDEN) }
            }
            reopenNow()
        }
    }
}

/**
 * [all] with the [shown] items (a subset, in [all]'s order) reordered, the one at [from] moved to [to]; the rest keep
 * their places.
 */
fun <T> reorderWithin(all: List<T>, shown: List<T>, from: Int, to: Int): List<T> {
    val order = moveItem(shown, from, to).iterator()
    val set = shown.toSet()
    return all.map { if (it in set) order.next() else it }
}

/** data key: the Now page's card order. */
const val NOW_ORDER = "nowOrder"

/** How long a Now page built ahead stays good to show: its calendar and media drift after that. */
private const val NOW_FRESH_MS = 5 * 60_000L

/**
 * Whether a Now page built at [builtAt] (uptime ms) from model [builtVersion] may still be shown at [now] with the
 * model at [version]: its apps, profiles, hidden apps, names and date are the model's, its calendar and media drift
 * with time.
 */
fun nowStillFresh(builtAt: Long, builtVersion: Long, now: Long, version: Long) =
    builtVersion == version && now - builtAt < NOW_FRESH_MS

/**
 * Builds the Now page ahead, once home has been quiet for a moment, so the swipe that opens it only slides it in. Also
 * holds the active [widgetDraft] while the inline widget editor is open (keeping feature state out of MainActivity).
 */
class NowAhead(private val a: MainActivity) {
    /** The page built ahead, when, and from which model [dev.vulcanlauncher.model.AppRepo.version]. */
    private var ready: Triple<Long, Long, NowPanel>? = null
    private var scheduled = false

    /** Unsaved widget-editor session while [editNowWidgets] is active. */
    internal var widgetDraft: NowWidgetDraft? = null

    private val builder = Runnable {
        scheduled = false
        build()
    }

    private fun scheduleBuild() {
        ready?.third?.clearWidgetListeners()
        ready = null
        if (a.resumed && a.looks.on("nowPage") && a.looks.str("g_swipeRight") == "now" && widgetDraft == null) {
            if (!scheduled) {
                scheduled = true
                a.root.postDelayed(builder, 800)
            }
        } else if (scheduled) {
            scheduled = false
            a.root.removeCallbacks(builder)
        }
    }

    fun prepare() {
        scheduleBuild()
    }

    /** Drops any prebuilt panel and cancels a pending build (called on rebuild/destroy). */
    fun clear() {
        ready?.third?.clearWidgetListeners()
        ready = null
        scheduled = false
        a.root.removeCallbacks(builder)
    }

    /** [prepare]'s delayed build; not while the page or widget editor is open. */
    private fun build() {
        if (
            a.overlay?.kind == OverlayKind.NOW ||
                widgetDraft != null ||
                a.isFinishing ||
                a.isDestroyed ||
                !a.looks.on("nowPage")
        )
            return
        val version = a.repo.version
        ready = Triple(android.os.SystemClock.uptimeMillis(), version, a.buildNow())
    }

    /** The page built ahead if it's still fresh ([nowStillFresh]), else null. Either way it's used up. */
    fun take(): NowPanel? {
        val prev = ready ?: return null
        ready = null
        if (nowStillFresh(prev.first, prev.second, android.os.SystemClock.uptimeMillis(), a.repo.version)) {
            return prev.third
        }
        prev.third.clearWidgetListeners()
        return null
    }
}

/**
 * Resolves the Now page's background fill (#168). An explicit `#AARRGGBB` custom Now colour keeps its alpha so the
 * wallpaper can show behind the sections; an opaque `#RRGGBB` or theme default stays 96% opaque (`0xF5`).
 */
fun resolveNowBackground(rawHex: String?, themeSurface: Int, parse: (String) -> Int?): Int {
    val trimmed = rawHex?.trim().orEmpty()
    if (trimmed.isNotEmpty()) {
        val parsed = parse(trimmed)
        if (parsed != null) {
            return if (trimmed.removePrefix("#").length == 8) parsed else (parsed and 0xFFFFFF) or 0xF5000000.toInt()
        }
    }
    return (themeSurface and 0xFFFFFF) or 0xF5000000.toInt()
}

/** The Now page's fill, its widget editor's too. */
internal fun MainActivity.nowBackground(m3: Palette) =
    resolveNowBackground(looks.raw(colorKey("now", darkPanels)), m3.surface) {
        runCatching { android.graphics.Color.parseColor(it) }.getOrNull()
    }

internal fun MainActivity.nowWidgetLabel(info: AppWidgetProviderInfo) = runCatching {
    info.loadLabel(packageManager)?.toString()
}
    .getOrNull()
    .orEmpty()
    .ifEmpty { info.provider.className.substringAfterLast('.') }

/** True when the widget's own setup screen can be opened again. */
internal fun reconfigurable(info: AppWidgetProviderInfo) =
    info.configure != null &&
        (Build.VERSION.SDK_INT < 28 || info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0)

fun MainActivity.showNow(slide: Boolean = true) {
    drawerOrNull?.hide(animate = false)
    val panel = nowAhead.take() ?: buildNow()
    showOverlay(
        Overlay(OverlayKind.NOW, panel, exit = { done -> panel.exitOut(done) }) {
            panel.clearWidgetListeners()
            chrome.setNowProgress(0f)
            nowAhead.prepare()
        },
    )
    panel.progress = 0f
    if (slide) panel.settle(true)
}

/** Removes a custom Now card or widget, offering Undo for widgets before freeing the widget ID. */
private fun MainActivity.removeNowCardWithUndo(c: Item, label: String) {
    saveNowCards(nowCards().filter { nowCardId(it) != nowCardId(c) })
    reopenNow()
    if (!c.isWidget) return
    val id = c.widgetId
    if (!looks.on("undoBar")) {
        widgetFlow.dropWidget(id)
        return
    }
    widgetFlow.undoWidgetIds += id
    snackbar(
        getString(R.string.now_widget_removed, label),
        onTimeout = {
            widgetFlow.undoWidgetIds -= id
            if (nowCards().none { it.isWidget && it.widgetId == id }) widgetFlow.dropWidget(id)
        },
    ) {
        widgetFlow.undoWidgetIds -= id
        saveNowCards(nowCards() + c) // its place in the order stayed
        if (overlay?.kind == OverlayKind.NOW) reopenNow()
    }
}

/**
 * Unified Customize sheet opened from Now's header `Customize` key or the first-visit `Choose what to show` button.
 * Lets users toggle built-in sections, launch inline widget editing, add a widget/note/app row, or jump to Now
 * Settings.
 */
private fun MainActivity.showNowCustomizeSheet(m3: Palette) {
    val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val pad = (16 * dp).roundToInt()
    val hPad = pad
    var dlg: android.app.AlertDialog? = null

    fun sectionLabel(title: String) =
        legend(title, 11.5f, m3.onSurfaceVariant).apply {
            setPaddingRelative(hPad, (14 * dp).roundToInt(), hPad, (4 * dp).roundToInt())
        }

    fun hasNotificationAccess(): Boolean = runCatching {
        getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(this, BadgeService::class.java))
        true
    }
        .getOrDefault(false)

    content.addView(sectionLabel(getString(R.string.now_sections_heading)))

    // Agenda
    content.addView(
        sheetToggle(
            title = getString(R.string.set_nowCalendar),
            summary =
                if (looks.on("nowCalendar") && !granted(Manifest.permission.READ_CALENDAR))
                    getString(R.string.now_agenda_summary_perm)
                else null,
            checked = looks.on("nowCalendar"),
        ) { on ->
            looks["nowCalendar"] = if (on) "on" else "off"
            if (on && !granted(Manifest.permission.READ_CALENDAR)) {
                dlg?.dismiss()
                requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), REQ_PERMISSION)
            } else reopenNow()
        },
    )

    // Clock & date
    content.addView(
        sheetToggle(
            title = getString(R.string.set_nowClock),
            summary = getString(R.string.now_clock_date_summary),
            checked = looks.on("nowClock"),
        ) { on ->
            looks["nowClock"] = if (on) "on" else "off"
            reopenNow()
        },
    )

    // Media controls
    content.addView(
        sheetToggle(
            title = getString(R.string.set_nowMedia),
            summary =
                if (looks.on("nowMedia") && !hasNotificationAccess()) getString(R.string.now_media_perm_missing)
                else null,
            checked = looks.on("nowMedia"),
        ) { on ->
            looks["nowMedia"] = if (on) "on" else "off"
            if (on && !hasNotificationAccess()) {
                dlg?.dismiss()
                runCatching { startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            } else reopenNow()
        },
    )

    // Notes & bookmarks
    val notesOn = store.data.getString(NOW_NOTES_HIDDEN, null) != "on"
    content.addView(
        sheetToggle(
            title = getString(R.string.now_notes_bookmarks),
            summary = getString(R.string.now_notes_summary_on),
            checked = notesOn,
        ) { on ->
            store.edit {
                data.apply { if (on) remove(NOW_NOTES_HIDDEN) else putString(NOW_NOTES_HIDDEN, "on") }
            }
            reopenNow()
        },
    )

    // Frequently used apps
    content.addView(
        sheetToggle(
            title = getString(R.string.set_nowApps),
            checked = looks.on("nowApps"),
        ) { on ->
            looks["nowApps"] = if (on) "on" else "off"
            reopenNow()
        },
    )

    // Favourite contacts
    content.addView(
        sheetToggle(
            title = getString(R.string.set_nowContacts),
            summary =
                if (looks.on("nowContacts") && !granted(Manifest.permission.READ_CONTACTS))
                    getString(R.string.now_contacts_perm_missing)
                else null,
            checked = looks.on("nowContacts"),
        ) { on ->
            looks["nowContacts"] = if (on) "on" else "off"
            if (on && !granted(Manifest.permission.READ_CONTACTS)) {
                dlg?.dismiss()
                requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_PERMISSION)
            } else reopenNow()
        },
    )

    // Privacy (Hide details)
    content.addView(
        sheetToggle(
            title = getString(R.string.set_nowPrivacy),
            summary = getString(R.string.set_nowPrivacy_info),
            checked = looks.on("nowPrivacy"),
        ) { on ->
            looks["nowPrivacy"] = if (on) "on" else "off"
            reopenNow()
        },
    )

    content.addView(sectionLabel(getString(R.string.now_actions_heading)))

    val hasWidgets = nowCards().any { it.isWidget && widgetAlive(it.widgetId) }
    if (hasWidgets) {
        content.addView(
            listItem(symbol("resize", m3.onSurface), getString(R.string.now_edit_widgets), dense = true) {
                dlg?.dismiss()
                editNowWidgets()
            },
        )
    }
    content.addView(
        listItem(symbol("widgets", m3.onSurface), getString(R.string.now_add_widget), dense = true) {
            dlg?.dismiss()
            widgetFlow.pickWidget(toNow = true)
        },
    )
    content.addView(
        listItem(symbol("note", m3.onSurface), getString(R.string.now_add_note), dense = true) {
            dlg?.dismiss()
            addNowQuickNote()
        },
    )
    content.addView(
        listItem(symbol("apps", m3.onSurface), getString(R.string.now_card_apps), dense = true) {
            dlg?.dismiss()
            addNowAppRowCard()
        },
    )
    if (nowCards().none { it.action == NOW_SEARCH })
        content.addView(
            listItem(symbol("search", m3.onSurface), getString(R.string.sec_search_bar), dense = true) {
                dlg?.dismiss()
                val order = nowOrder(store.data.getString(NOW_ORDER, null), nowCards().map(::nowCardId))
                saveNowCards(nowCards() + Item(0, 0, 0, action = NOW_SEARCH))
                store.edit { data.putString(NOW_ORDER, (listOf(NOW_SEARCH) + order).joinToString(",")) }
                reopenNow()
            },
        )
    content.addView(
        listItem(symbol("settings", m3.onSurface), getString(R.string.now_open_settings), dense = true) {
            dlg?.dismiss()
            closeOverlay(animate = false)
            showSettings(NOW)
        },
    )

    content.addView(
        text(getString(R.string.now_reorder_hint), 12.5f, m3.onSurfaceVariant).apply {
            setPadding(hPad, (10 * dp).roundToInt(), hPad, pad)
        },
    )

    val scroller = ScrollView(this).apply { addView(content, FrameLayout.LayoutParams(-1, -2)) }
    dlg = sheet().setTitle(R.string.now_customize).setView(scroller).setPositiveButton(R.string.done, null).show()
}

@SuppressLint("SetTextI18n", "ClickableViewAccessibility")
private fun MainActivity.buildNow(): NowPanel {
    // The page's own palette when it has a background in Custom colors: its theme, light or dark (T2-NO-06).
    val m3 = surfacePalette("now")
    val nowBg = nowBackground(m3)
    val translucentBg = (nowBg ushr 24) < 0xE6
    val privacy = looks.on("nowPrivacy")
    val pad = (18 * dp).roundToInt()
    val sectionGap = (20 * dp).roundToInt()

    val list =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (12 * dp).roundToInt(), pad, insets.bottom + (24 * dp).roundToInt())
        }

    val menus = HashMap<View, List<Triple<String, String, () -> Unit>>>()
    val holdsToo = HashSet<View>()
    fun entry(symbol: String, label: String, run: () -> Unit) = Triple(symbol, label, run)

    /** Subtle contrast veil for unboxed text sections when Now uses a translucent custom background over wallpaper. */
    fun maybeScrim(v: View) {
        if (!translucentBg) return
        v.background = rounded((m3.surface and 0xFFFFFF) or 0xCC000000.toInt(), 16 * dp)
        val p = (12 * dp).roundToInt()
        v.setPadding(p, p, p, p)
    }

    /** Unboxed Appliance section with an uppercase tracked legend (and optional trailing inline action). */
    fun section(
        title: String,
        body: View,
        trailing: View? = null,
        menu: List<Triple<String, String, () -> Unit>> = emptyList(),
    ): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, (8 * dp).roundToInt())
                    addView(legend(title, 11.5f, m3.onSurfaceVariant), LinearLayout.LayoutParams(0, -2, 1f))
                    trailing?.let { addView(it) }
                },
            )
            addView(body)
            maybeScrim(this)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = sectionGap }
            if (menu.isNotEmpty()) menus[this] = menu
        }

    fun menuAtFinger(menu: List<Triple<String, String, () -> Unit>>) {
        val x = lastDown.x.toInt()
        val y = lastDown.y.toInt()
        homeMenus.showMenu(android.graphics.Rect(x, y, x, y), narrow = true) {
            with(homeMenus) { addActions(menu, 4, emptySet()) }
        }
    }

    // ---- Precision Instrument Header (unboxed Date anchor or optional Clock + Date, Customize key on trailing edge)
    // ----
    val header =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val topRow =
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val dateCol =
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            if (looks.on("nowClock")) {
                                addView(
                                    TextClock(context).apply {
                                        format12Hour = "h:mm"
                                        format24Hour = "HH:mm"
                                        textSize = 52f
                                        fontFeatureSettings = "tnum"
                                        setTextColor(m3.onSurface)
                                        typeface =
                                            android.graphics.Typeface.create(
                                                "sans-serif-light",
                                                android.graphics.Typeface.NORMAL,
                                            )
                                    },
                                )
                                addView(
                                    TextClock(context).apply {
                                        format12Hour = datePattern("EEEEdMMMM")
                                        format24Hour = format12Hour
                                        textSize = 15f
                                        setTextColor(m3.onSurfaceVariant)
                                    },
                                )
                            } else {
                                addView(
                                    TextClock(context).apply {
                                        format12Hour = datePattern("EEEEdMMMM")
                                        format24Hour = format12Hour
                                        textSize = 23f
                                        setTextColor(m3.onSurface)
                                        typeface =
                                            android.graphics.Typeface.create(
                                                "sans-serif-medium",
                                                android.graphics.Typeface.NORMAL,
                                            )
                                        maxLines = 2
                                    },
                                )
                            }
                            if (privacy) {
                                addView(
                                    text(
                                            getString(R.string.now_privacy_active),
                                            11.5f,
                                            m3.onSurfaceVariant,
                                            medium = true,
                                        )
                                        .apply {
                                            setPadding(
                                                (9 * dp).roundToInt(),
                                                (3 * dp).roundToInt(),
                                                (9 * dp).roundToInt(),
                                                (3 * dp).roundToInt(),
                                            )
                                            background = rounded(m3.well, 10 * dp)
                                            setOnClickListener { showNowCustomizeSheet(m3) }
                                        },
                                    LinearLayout.LayoutParams(-2, -2).apply { topMargin = (6 * dp).roundToInt() },
                                )
                            }
                        }
                    addView(dateCol, LinearLayout.LayoutParams(0, -2, 1f))
                    val customizeBg =
                        if (m3.housing) well(20 * dp, m3.well, m3.dark)
                        else rounded(m3.well, 20 * dp, m3.outlineVariant, dp)
                    addView(
                        text(getString(R.string.now_customize), 13f, m3.onSurface, medium = true).apply {
                            gravity = Gravity.CENTER
                            minHeight = (44 * dp).roundToInt()
                            setPadding(
                                (14 * dp).roundToInt(),
                                (6 * dp).roundToInt(),
                                (14 * dp).roundToInt(),
                                (6 * dp).roundToInt(),
                            )
                            background = pressable(customizeBg, 20 * dp, m3.onSurface)
                            setOnClickListener {
                                tick()
                                showNowCustomizeSheet(m3)
                            }
                        },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = (10 * dp).roundToInt() },
                    )
                }
            addView(topRow, LinearLayout.LayoutParams(-1, -2))
            maybeScrim(this)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (14 * dp).roundToInt() }
        }
    list.addView(header)
    // Machined 1 dp instrument hairline below header
    list.addView(
        View(this).apply { setBackgroundColor(m3.outlineVariant) },
        LinearLayout.LayoutParams(-1, maxOf(1, dp.roundToInt())).apply { bottomMargin = (18 * dp).roundToInt() },
    )

    // ---- Media transport (recessed well; completely absent when idle or unpermitted) ----
    fun media(): View? {
        if (!looks.on("nowMedia")) return null
        val sessions = runCatching {
            getSystemService(MediaSessionManager::class.java)
                .getActiveSessions(ComponentName(this, BadgeService::class.java))
        }
        if (sessions.isFailure) return null
        val hidden = csv(store.data.getString(NOW_MEDIA_HIDDEN, null))
        val active = sessions.getOrNull()?.filter { it.packageName !in hidden }.orEmpty()
        val c =
            active.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?: active.firstOrNull()
                ?: return null
        val compact = store.data.getString(NOW_MEDIA_COMPACT, null) != "off"
        fun mediaTitle(m: android.media.MediaMetadata?): String? =
            m?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
        fun mediaArtist(m: android.media.MediaMetadata?): String =
            (m?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
                    ?: m?.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.takeIf { it.isNotBlank() })
                .orEmpty()
        fun mediaArt(m: android.media.MediaMetadata?): android.graphics.Bitmap? {
            if (privacy) return null
            val raw =
                m?.getBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: m?.getBitmap(android.media.MediaMetadata.METADATA_KEY_ART)
                    ?: return null
            val side = maxOf(raw.width, raw.height)
            if (side <= 256) return raw
            val scale = 256f / side
            return android.graphics.Bitmap.createScaledBitmap(
                raw,
                maxOf(1, (raw.width * scale).toInt()),
                maxOf(1, (raw.height * scale).toInt()),
                true,
            )
        }
        val md = c.metadata
        val rawTitle = mediaTitle(md)
        val rawArtist = mediaArtist(md)
        if (rawTitle == null && rawArtist.isEmpty()) return null
        val shownTitle =
            if (privacy) getString(R.string.now_media_hidden_title) else (rawTitle ?: getString(R.string.now_playing))
        val shownArtist = if (privacy) getString(R.string.now_privacy_active) else rawArtist

        val artSize = ((if (compact) 40 else 52) * dp).roundToInt()
        lateinit var artView: ImageView
        lateinit var titleView: TextView
        lateinit var artistView: TextView
        lateinit var playBtn: ImageView
        var on = c.playbackState?.state == PlaybackState.STATE_PLAYING
        val inkFill = m3.onSurface
        val inkOn = onColor(inkFill)

        fun updatePlayIcon() {
            playBtn.setImageDrawable(symbol(if (on) "pause" else "play", inkOn, 20f))
            playBtn.contentDescription = getString(if (on) R.string.media_pause else R.string.media_play)
        }

        val deck =
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                val deckBg =
                    if (m3.housing) well(16 * dp, m3.well, m3.dark)
                    else rounded(m3.well, 16 * dp, m3.outlineVariant, dp)
                background = pressable(deckBg, 16 * dp, m3.onSurface)
                setPadding(
                    (12 * dp).roundToInt(),
                    (10 * dp).roundToInt(),
                    (12 * dp).roundToInt(),
                    (10 * dp).roundToInt(),
                )
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = sectionGap }

                artView =
                    ImageView(context).apply {
                        val bmp = mediaArt(md)
                        if (bmp != null) {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            setImageBitmap(bmp)
                        } else {
                            scaleType = ImageView.ScaleType.CENTER
                            setImageDrawable(symbol("music", m3.onSurfaceVariant, 20f))
                        }
                        background = rounded(m3.surfaceHigh, 10 * dp)
                        clipToOutline = true
                    }
                addView(
                    artView,
                    LinearLayout.LayoutParams(artSize, artSize).apply { marginEnd = (12 * dp).roundToInt() },
                )

                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        titleView =
                            text(shownTitle, 14.5f, m3.onSurface, medium = true).apply {
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            }
                        addView(titleView)
                        artistView =
                            text(shownArtist, 13f, m3.onSurfaceVariant).apply {
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                visibility = if (shownArtist.isEmpty()) View.GONE else View.VISIBLE
                            }
                        addView(artistView)
                    },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = (8 * dp).roundToInt() },
                )

                if (!compact) {
                    addView(
                        iconButton("prev", getString(R.string.media_previous), m3.onSurfaceVariant) {
                            c.transportControls.skipToPrevious()
                        },
                    )
                }
                val btnSize = (42 * dp).roundToInt()
                playBtn =
                    ImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER
                        background = pressable(rounded(inkFill, btnSize / 2f), btnSize / 2f, inkOn)
                        setOnClickListener {
                            tick()
                            if (on) c.transportControls.pause() else c.transportControls.play()
                            on = !on
                            updatePlayIcon()
                        }
                    }
                updatePlayIcon()
                addView(playBtn, LinearLayout.LayoutParams(btnSize, btnSize))
                if (!compact) {
                    addView(
                        iconButton("next", getString(R.string.media_next), m3.onSurfaceVariant) {
                            c.transportControls.skipToNext()
                        },
                    )
                }

                setOnClickListener { c.sessionActivity?.let { runCatching { it.sendAllowed() } } }
                val cb =
                    object : android.media.session.MediaController.Callback() {
                        override fun onMetadataChanged(metadata: android.media.MediaMetadata?) {
                            if (privacy) return
                            val nt = mediaTitle(metadata)
                            val na = mediaArtist(metadata)
                            titleView.text = nt ?: getString(R.string.now_playing)
                            artistView.text = na
                            artistView.visibility = if (na.isEmpty()) View.GONE else View.VISIBLE
                            val bmp = mediaArt(metadata)
                            if (bmp != null) {
                                artView.scaleType = ImageView.ScaleType.CENTER_CROP
                                artView.setImageBitmap(bmp)
                            } else {
                                artView.scaleType = ImageView.ScaleType.CENTER
                                artView.setImageDrawable(symbol("music", m3.onSurfaceVariant, 20f))
                            }
                        }

                        override fun onPlaybackStateChanged(state: PlaybackState?) {
                            on = state?.state == PlaybackState.STATE_PLAYING
                            updatePlayIcon()
                        }
                    }
                addOnAttachStateChangeListener(
                    object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(v: View) {
                            runCatching { c.registerCallback(cb) }
                        }

                        override fun onViewDetachedFromWindow(v: View) {
                            runCatching { c.unregisterCallback(cb) }
                        }
                    },
                )
            }
        holdsToo += deck
        val song = listOfNotNull(rawTitle, rawArtist.ifEmpty { null })
        val app = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(c.packageName, 0))
        }
            .getOrDefault(c.packageName)
        val menu = buildList {
            add(
                entry("resize", getString(if (compact) R.string.now_media_full else R.string.now_media_compact)) {
                    store.edit { data.putString(NOW_MEDIA_COMPACT, if (compact) "off" else "on") }
                    reopenNow()
                },
            )
            if (rawTitle != null && !privacy) {
                add(entry("search", getString(R.string.search)) { webSearch(song.joinToString(" ")) })
                add(
                    entry("share", getString(R.string.share)) {
                        val send =
                            Intent(Intent.ACTION_SEND)
                                .setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, song.joinToString(" – "))
                        runCatching { startActivity(Intent.createChooser(send, null)) }
                    },
                )
            }
            add(
                entry("hide", getString(R.string.now_media_hide, app)) {
                    store.edit { data.putString(NOW_MEDIA_HIDDEN, (hidden + c.packageName).joinToString(",")) }
                    reopenNow()
                },
            )
        }
        menus[deck] = menu
        return deck
    }

    // ---- Agenda (unified 7-day strip + conditional Up next hero + timeline) ----
    fun calendar(): View? =
        buildNowAgenda(
            m3 = m3,
            translucentBg = translucentBg,
            showStrip = looks.on("nowAgendaStrip"),
            maxPerDay = looks.int("nowAgendaMax"),
            privacy = privacy,
            worker = nowWorker,
        )

    // ---- Favourite contacts (optional; disappears quietly without permission or starred contacts) ----
    fun contacts(): View? {
        if (!looks.on("nowContacts") || !granted(Manifest.permission.READ_CONTACTS)) return null
        val row = LinearLayout(this)
        val body =
            HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            }
        val sec = section(getString(R.string.now_favourites), body).apply { visibility = View.GONE }
        val alive = lifetime.token()
        val app = applicationContext
        nowWorker.execute {
            val loaded = ArrayList<Triple<Uri, String, android.graphics.Bitmap?>>()
            runCatching {
                app.contentResolver
                    .query(
                        ContactsContract.Contacts.CONTENT_URI,
                        arrayOf(
                            ContactsContract.Contacts._ID,
                            ContactsContract.Contacts.LOOKUP_KEY,
                            ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
                            ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
                        ),
                        "${ContactsContract.Contacts.STARRED}=1",
                        null,
                        ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
                    )
                    ?.use { c ->
                        while (c.moveToNext() && loaded.size < 12) {
                            val look = ContactsContract.Contacts.getLookupUri(c.getLong(0), c.getString(1)) ?: continue
                            val name = c.getString(2) ?: ""
                            val bmp =
                                c.getString(3)?.let { photoUri ->
                                    runCatching {
                                        app.contentResolver.openInputStream(Uri.parse(photoUri))?.use {
                                            android.graphics.BitmapFactory.decodeStream(it)
                                        }
                                    }
                                        .getOrNull()
                                }
                            loaded += Triple(look, name, bmp)
                        }
                    }
            }
            if (loaded.isEmpty()) return@execute
            runOnUiThread {
                if (!alive() || isDestroyed) return@runOnUiThread
                for ((look, name, bmp) in loaded) {
                    row.addView(
                        contactView(m3, name, bmp) {
                            runCatching { startActivity(Intent(Intent.ACTION_VIEW, look)) }
                        },
                    )
                }
                sec.visibility = View.VISIBLE
            }
        }
        return sec
    }

    // ---- Notes & bookmarks (unboxed hairline ledger with inline `+ Note` beside heading) ----
    fun notesAndBookmarks(): View? {
        if (store.data.getString(NOW_NOTES_HIDDEN, null) == "on") return null
        val notes = store.notes().sortedByDescending { it.updatedAt }.take(3)
        val bookmarks = store.bookmarks().take(3)
        if (notes.isEmpty() && bookmarks.isEmpty()) return null
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var rowCount = 0
        fun addRuleIfNeeded() {
            if (rowCount++ > 0) {
                body.addView(
                    View(this).apply { setBackgroundColor(m3.outlineVariant) },
                    LinearLayout.LayoutParams(-1, maxOf(1, (dp * 0.75f).roundToInt())),
                )
            }
        }
        for (note in notes) {
            addRuleIfNeeded()
            body.addView(
                LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = (48 * dp).roundToInt()
                    setPadding(0, (8 * dp).roundToInt(), 0, (8 * dp).roundToInt())
                    background = pressable(null, 10 * dp, m3.onSurface)
                    addView(
                        ImageView(context).apply { setImageDrawable(symbol("note", m3.onSurfaceVariant, 18f)) },
                        LinearLayout.LayoutParams((24 * dp).roundToInt(), (24 * dp).roundToInt()).apply {
                            marginEnd = (12 * dp).roundToInt()
                        },
                    )
                    addView(
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            val titleText =
                                if (privacy) getString(R.string.now_note_hidden) else note.title.ifBlank { note.body }
                            addView(
                                text(titleText, 15f, m3.onSurface, medium = true).apply {
                                    maxLines = 1
                                    ellipsize = TextUtils.TruncateAt.END
                                },
                            )
                            if (
                                !privacy && note.body.isNotBlank() && note.title.isNotBlank() && note.body != note.title
                            ) {
                                addView(
                                    text(note.body, 13f, m3.onSurfaceVariant).apply {
                                        maxLines = 1
                                        ellipsize = TextUtils.TruncateAt.END
                                    },
                                )
                            }
                        },
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                    setOnClickListener {
                        val copyText = note.body.ifBlank { note.title }
                        getSystemService(android.content.ClipboardManager::class.java)
                            ?.setPrimaryClip(android.content.ClipData.newPlainText(note.title, copyText))
                        if (Build.VERSION.SDK_INT < 33) {
                            toast(R.string.clipboard_copied, note.title.ifBlank { copyText.take(24) })
                        }
                    }
                },
            )
        }
        for (bm in bookmarks) {
            addRuleIfNeeded()
            body.addView(
                LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = (48 * dp).roundToInt()
                    setPadding(0, (8 * dp).roundToInt(), 0, (8 * dp).roundToInt())
                    background = pressable(null, 10 * dp, m3.onSurface)
                    addView(
                        ImageView(context).apply { setImageDrawable(symbol("bookmark", m3.onSurfaceVariant, 18f)) },
                        LinearLayout.LayoutParams((24 * dp).roundToInt(), (24 * dp).roundToInt()).apply {
                            marginEnd = (12 * dp).roundToInt()
                        },
                    )
                    addView(
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            val titleText =
                                if (privacy) getString(R.string.now_note_hidden) else bm.title.ifBlank { bm.url }
                            addView(
                                text(titleText, 15f, m3.onSurface).apply {
                                    maxLines = 1
                                    ellipsize = TextUtils.TruncateAt.END
                                },
                            )
                            if (!privacy) {
                                addView(
                                    text(dev.vulcanlauncher.model.urlLabel(bm.url), 12.5f, m3.onSurfaceVariant).apply {
                                        maxLines = 1
                                        ellipsize = TextUtils.TruncateAt.END
                                    },
                                )
                            }
                        },
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                    setOnClickListener {
                        runCatching {
                            startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(bm.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                            .onFailure { toast(R.string.no_app_handles) }
                    }
                },
            )
        }
        val addInline =
            text(getString(R.string.now_notes_add_inline), 12.5f, m3.onSurface, medium = true).apply {
                gravity = Gravity.CENTER
                minHeight = (36 * dp).roundToInt()
                setPadding((10 * dp).roundToInt(), (4 * dp).roundToInt(), (10 * dp).roundToInt(), (4 * dp).roundToInt())
                background = pressable(rounded(m3.well, 16 * dp), 16 * dp, m3.onSurface)
                setOnClickListener {
                    tick()
                    addNowQuickNote()
                }
            }
        val menu =
            listOf(
                entry("hide", getString(R.string.now_notes_hide)) {
                    store.edit { data.putString(NOW_NOTES_HIDDEN, "on") }
                    reopenNow()
                },
            )
        return section(getString(R.string.now_notes_bookmarks), body, trailing = addInline, menu = menu)
    }

    // ---- Frequently used apps (optional; off by default on fresh installs, preserved on upgrade) ----
    fun apps(): View? {
        if (!looks.on("nowApps")) return null
        val counts = launches()
        val hidden = repo.spaces.hidden
        fun shows(key: String) = repo.apps[key]?.let { repo.spaces.shows(it, Surface.SUGGEST, hidden) } == true
        val pins = csv(store.data.getString(NOW_PINNED, null)).filter(::shows)
        val frequent = repo.apps.keys.filter { counts.optInt(it) > 0 && shows(it) }.sortedByDescending(counts::optInt)
        val top = nowApps(pins, frequent).mapNotNull(repo.apps::get)
        if (top.isEmpty()) return null
        fun pin(keys: List<String>) {
            store.edit { data.putString(NOW_PINNED, keys.joinToString(",")) }
            reopenNow()
        }
        fun appMenu(app: dev.vulcanlauncher.model.App) = buildList {
            val at = pins.indexOf(app.key)
            if (at < 0) {
                if (pins.size < NOW_APPS_MAX) add(entry("pin", getString(R.string.now_pin)) { pin(pins + app.key) })
            } else {
                val left = if (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) 1 else -1
                if (at + left in pins.indices)
                    add(entry("back", getString(R.string.move_left)) { pin(movedBy(pins, app.key, left)) })
                if (at - left in pins.indices)
                    add(entry("right", getString(R.string.move_right)) { pin(movedBy(pins, app.key, -left)) })
                add(entry("pin", getString(R.string.now_unpin)) { pin(pins - app.key) })
            }
            add(
                entry("info", getString(R.string.app_info)) {
                    runCatching {
                        launcherApps.startAppDetailsActivity(app.info.componentName, app.info.user, null, null)
                    }
                },
            )
        }
        val row =
            LinearLayout(this).apply {
                val st =
                    style("").let {
                        IconStyle(it.sizePx * 3 / 4, false, it.labelSize, m3.onSurface, false, false)
                    }
                top.forEach { app ->
                    addView(
                        IconView(
                                context,
                                repo.label(app),
                                repo.icon(app),
                                st,
                                badgeStyle(),
                                repo.badgeKey(app.pkg, app.serial),
                            )
                            .apply {
                                setOnClickListener { v -> launch(app, v) }
                                onHold { whenTouchEnds { up -> if (up) menuAtFinger(appMenu(app)) } }
                            },
                        LinearLayout.LayoutParams(0, (st.sizePx + 16 * dp).toInt(), 1f),
                    )
                }
            }
        return section(getString(R.string.now_frequent), row)
    }

    // ---- Custom cards: Android widgets (frameless neutral host!), custom app rows, legacy search bar ----
    val rawCards = nowCards()
    val cards =
        rawCards
            .filter { !it.isWidget || widgetAlive(it.widgetId) }
            .also { if (it.size != rawCards.size) saveNowCards(it) }
    val widgetFramesBySection = HashMap<View, WidgetFrame>()

    fun custom(c: Item): View? {
        val label =
            when {
                c.isWidget ->
                    awm.getAppWidgetInfo(c.widgetId)?.let(::nowWidgetLabel) ?: getString(R.string.now_card_widget)
                else -> c.label.ifEmpty { getString(R.string.now_card_apps) }
            }
        val remove = entry("close", getString(R.string.remove)) { removeNowCardWithUndo(c, label) }

        if (c.action == NOW_SEARCH) {
            return LinearLayout(this).apply {
                val pill =
                    searchPill(52 * dp, palette = m3).apply {
                        setOnClickListener {
                            closeOverlay(animate = false)
                            homeMenus.perform("search")
                        }
                    }
                addView(pill, LinearLayout.LayoutParams(-1, (52 * dp).toInt()))
                setPadding(0, 0, 0, (8 * dp).roundToInt())
                clipToPadding = false
                clipChildren = false
                list.clipChildren = false
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (12 * dp).roundToInt() }
                menus[this] = listOf(remove)
            }
        }

        // Android widget: neutral, frameless host in normal mode (no double boxing!).
        if (c.isWidget) {
            val info = awm.getAppWidgetInfo(c.widgetId) ?: return null
            val frame = widgetFlow.widgetView(c) ?: return null
            val bounds = nowWidgetBounds(info, dp)
            val heightPx = (nowWidgetSteps(c.h, bounds) * NOW_CARD_STEP * dp).roundToInt()
            frame.layoutParams = LinearLayout.LayoutParams(-1, heightPx)
            val cardMenu = buildList {
                add(entry("resize", getString(R.string.now_edit_widgets)) { editNowWidgets(c.widgetId) })
                if (reconfigurable(info)) {
                    add(
                        entry("settings", getString(R.string.now_configure)) {
                            if (!handOffs.launchWidgetSetup(this@buildNow, host, c.widgetId, REQ_RECONFIG))
                                toast(R.string.cant_open, label)
                        },
                    )
                }
                add(remove)
            }
            return LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(frame)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = sectionGap }
                menus[this] = cardMenu
                widgetFramesBySection[this] = frame as WidgetFrame
            }
        }

        // Custom app row card (retained for existing users / optional addition)
        val shownApps = c.children.mapNotNull { child -> resolve(child)?.let { child to it } }
        if (shownApps.isEmpty()) return null
        val st =
            style("").let {
                IconStyle(it.sizePx * 3 / 4, true, it.labelSize * 3 / 4, m3.onSurface, false, false)
            }
        val rows =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                shownApps.chunked(6).forEach { row ->
                    addView(
                        LinearLayout(context).apply {
                            row.forEach { (child, li) ->
                                addView(
                                    IconView(
                                            context,
                                            li.first,
                                            li.second,
                                            st,
                                            badgeStyle(),
                                            repo.badgeKey(child.pkg, child.user),
                                        )
                                        .apply { setOnClickListener { v -> open(child, v) } },
                                    LinearLayout.LayoutParams(0, (st.sizePx + 40 * dp).toInt(), 1f),
                                )
                            }
                            repeat(6 - row.size) { addView(View(context), LinearLayout.LayoutParams(0, 0, 1f)) }
                        },
                    )
                }
            }
        return section(c.label.ifEmpty { shownApps[0].second.first.toString() }, rows, menu = listOf(remove))
    }

    val order = nowOrder(store.data.getString(NOW_ORDER, null), cards.map(::nowCardId))
    val shown = order.mapNotNull { id ->
        when {
            id == "media" -> media()
            id == "calendar" -> calendar()
            id == "contacts" -> contacts()
            id == "notes" -> notesAndBookmarks()
            id == "apps" -> apps()
            else -> cards.firstOrNull { nowCardId(it) == id }?.let(::custom)
        }?.let { id to it }
    }

    if (shown.isEmpty()) {
        // Calm First Visit state: "Make Now yours" — zero offline pitch, zero permission cards.
        val heroBg =
            if (m3.housing) housingFace(m3.raised, 20 * dp, m3.dark)
            else rounded(m3.surfaceContainer, 20 * dp, m3.outlineVariant, dp)
        val primaryFill = m3.onSurface
        val primaryInk = onColor(primaryFill)
        list.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = heroBg
                if (m3.housing) elevation = 1.5f * dp
                setPadding(
                    (20 * dp).roundToInt(),
                    (22 * dp).roundToInt(),
                    (20 * dp).roundToInt(),
                    (20 * dp).roundToInt(),
                )
                addView(text(getString(R.string.now_first_title), 19f, m3.onSurface, medium = true))
                addView(
                    text(getString(R.string.now_first_body), 14.5f, m3.onSurfaceVariant).apply {
                        setPadding(0, (6 * dp).roundToInt(), 0, (18 * dp).roundToInt())
                    },
                )
                addView(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            text(getString(R.string.now_first_choose), 13.5f, primaryInk, medium = true).apply {
                                gravity = Gravity.CENTER
                                minHeight = (48 * dp).roundToInt()
                                setPadding(
                                    (18 * dp).roundToInt(),
                                    (8 * dp).roundToInt(),
                                    (18 * dp).roundToInt(),
                                    (8 * dp).roundToInt(),
                                )
                                background = pressable(rounded(primaryFill, 24 * dp), 24 * dp, primaryInk)
                                setOnClickListener {
                                    tick()
                                    showNowCustomizeSheet(m3)
                                }
                            },
                            LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (10 * dp).roundToInt() },
                        )
                        addView(
                            text("+ ${getString(R.string.now_add_widget)}", 13.5f, m3.onSurface, medium = true).apply {
                                gravity = Gravity.CENTER
                                minHeight = (48 * dp).roundToInt()
                                setPadding(
                                    (14 * dp).roundToInt(),
                                    (8 * dp).roundToInt(),
                                    (14 * dp).roundToInt(),
                                    (8 * dp).roundToInt(),
                                )
                                background = pressable(rounded(0, 24 * dp, m3.outline, dp), 24 * dp, m3.onSurface)
                                setOnClickListener {
                                    tick()
                                    widgetFlow.pickWidget(toNow = true)
                                }
                            },
                        )
                    },
                )
            },
            LinearLayout.LayoutParams(-1, -2),
        )
    } else {
        shown.forEach { list.addView(it.second) }
        // Quiet end-of-scroll "+ Add widget" button (zero fixed bottom chrome).
        list.addView(
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, (4 * dp).roundToInt(), 0, (4 * dp).roundToInt())
                addView(
                    text("+ ${getString(R.string.now_add_widget)}", 13.5f, m3.onSurfaceVariant, medium = true).apply {
                        gravity = Gravity.CENTER
                        minHeight = (44 * dp).roundToInt()
                        setPadding(
                            (18 * dp).roundToInt(),
                            (8 * dp).roundToInt(),
                            (18 * dp).roundToInt(),
                            (8 * dp).roundToInt(),
                        )
                        background = pressable(rounded(0, 22 * dp, m3.outlineVariant, dp), 22 * dp, m3.onSurface)
                        setOnClickListener {
                            tick()
                            widgetFlow.pickWidget(toNow = true)
                        }
                    },
                )
            },
            LinearLayout.LayoutParams(-1, -2),
        )
    }

    // Hold any section (or widget) to drag-reorder; release without dragging opens its context menu.
    val reorder =
        Reorder(this, shown.map { it.second }) { from, to ->
            store.edit {
                data.putString(NOW_ORDER, reorderWithin(order, shown.map { it.first }, from, to).joinToString(","))
            }
            reopenNow()
        }
    val widgetBindings = ArrayList<Pair<WidgetFrame, View>>()
    val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
    for ((_, v) in shown) {
        var downY = 0f
        var menuOnUp = false
        val hold = View.OnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = ev.rawY
                    menuOnUp = false
                }
                MotionEvent.ACTION_MOVE -> if (kotlin.math.abs(ev.rawY - downY) > slop) menuOnUp = false
            }
            reorder.onTouch(ev)
        }
        val start = View.OnLongClickListener {
            menuOnUp = v in menus
            if (shown.size > 1) reorder.begin(v, downY)
            whenTouchEnds { up ->
                reorder.release(up)
                if (up && menuOnUp) menus[v]?.let(::menuAtFinger)
                menuOnUp = false
            }
            (shown.size > 1 || menuOnUp).also { taken -> if (taken) it.holdBuzz() }
        }
        val headerChild = (v as? LinearLayout)?.getChildAt(0)
        listOfNotNull(v, headerChild?.takeIf { it !is WidgetFrame }, v.takeIf { it in holdsToo }).distinct().forEach {
            it.setOnTouchListener(hold)
            it.isHapticFeedbackEnabled = false
            it.setOnLongClickListener(start)
        }
        widgetFramesBySection[v]?.let { f ->
            f.setOnTouchListener(hold)
            f.isHapticFeedbackEnabled = false
            f.setOnLongClickListener {
                downY = f.downRawY
                start.onLongClick(it)
            }
            widgetBindings += f to v
        }
    }

    val builtMediaKey = activeNowMediaKey()
    return NowPanel(this, m3).apply {
        mediaKey = builtMediaKey
        this.widgetBindings.addAll(widgetBindings)
        setBackgroundColor(nowBg)
        isClickable = true
        val scroller =
            ScrollView(context).apply {
                setPadding(0, insets.top, 0, 0)
                addView(list)
            }
        scrollView = scroller
        addView(scroller)
    }
}

/** Identifies the currently active media session shown on Now, or null when none / access denied. */
private fun MainActivity.activeNowMediaKey(): String? {
    if (!looks.on("nowMedia")) return null
    val sessions =
        runCatching {
            getSystemService(MediaSessionManager::class.java)
                .getActiveSessions(ComponentName(this, BadgeService::class.java))
        }
            .getOrNull() ?: return "no-access"
    val hidden = csv(store.data.getString(NOW_MEDIA_HIDDEN, null))
    val active = sessions.filter { it.packageName !in hidden }
    val c = active.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: active.firstOrNull()
    if (c == null) return null
    val md = c.metadata
    val hasTitle = !md?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank()
    val hasArtist =
        !md?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST).isNullOrBlank() ||
            !md?.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM_ARTIST).isNullOrBlank()
    if (!hasTitle && !hasArtist) return null
    return "${c.packageName}:${c.sessionToken}"
}

/** Refreshes an open Now page in place when the active media session appears, disappears, or switches apps. */
fun MainActivity.refreshNowMedia() {
    if (nowAhead.widgetDraft != null) return
    val panel = overlay?.view as? NowPanel ?: return
    if (panel.isClosing) return
    if (activeNowMediaKey() != panel.mediaKey) reopenNow()
}

/** Builds the open Now page again in place, keeping it open and scrolled (preserving active widget editor if open). */
fun MainActivity.reopenNow() {
    val activeDraft = nowAhead.widgetDraft
    if (activeDraft != null) {
        editNowWidgets(activeDraft)
        return
    }
    val savedY = (overlay?.view as? NowPanel)?.scrollView?.scrollY ?: 0
    closeOverlay(animate = false)
    showNow(slide = false)
    (overlay?.view as? NowPanel)?.let { panel ->
        panel.progress = 1f
        if (savedY > 0) panel.scrollView?.post { panel.scrollView?.scrollTo(0, savedY) }
    }
}

/**
 * Swipe right on the first page: the Now page follows the finger in, as Launcher3's -1 screen does. [px]: pulled so
 * far; on [end] it opens when flung right, or let go past a quarter of the width without a fling back.
 */
fun MainActivity.pullNow(px: Float, vx: Float, end: Boolean): Boolean {
    if (!looks.on("nowPage")) return false
    if (nowAhead.widgetDraft != null) return true
    val panel =
        overlay?.view as? NowPanel
            ?: if (end) return true
            else {
                showNow(slide = false)
                overlay!!.view as NowPanel
            }
    val w = maxOf(1, root.width).toFloat()
    val fling = 500 * dp
    if (!end) panel.dragTo(minOf(1f, px / w)) else panel.settle(vx > fling || vx > -fling && px > w / 4)
    return true
}

/**
 * The Now page's frame: a leftward swipe anywhere (even over the scrolling sections) drags the page off to the left,
 * home sharpening behind it; let go past a third of the width, or fling, and it closes, otherwise it springs back.
 */
@SuppressLint("ViewConstructor")
class NowPanel(private val a: MainActivity, val m3: Palette) : FrameLayout(a) {
    private var anim: android.animation.ValueAnimator? = null
    private var settlingOpen = false
    internal var scrollView: ScrollView? = null
    internal var mediaKey: String? = null
    internal val widgetBindings = ArrayList<Pair<WidgetFrame, View>>()

    internal fun clearWidgetListeners() {
        for ((frame, card) in widgetBindings) {
            if (frame.parent === card) {
                frame.setOnTouchListener(null)
                frame.setOnLongClickListener(null)
            }
        }
        widgetBindings.clear()
    }

    val isClosing
        get() = anim != null && !settlingOpen

    fun dragTo(p: Float) {
        if (anim != null) {
            anim?.cancel()
            anim = null
            settlingOpen = false
        }
        progress = p
    }

    var progress = 1f
        set(p) {
            field = p
            val w = a.root.width
            translationX = (p - 1) * w
            if (a.overlay?.view === this) a.chrome.setNowProgress(p)
        }

    fun settle(open: Boolean) {
        anim?.cancel()
        settlingOpen = open
        val alive = a.lifetime.token()
        anim =
            android.animation.ValueAnimator.ofFloat(progress, if (open) 1f else 0f).apply {
                duration = (120 + 200 * kotlin.math.abs((if (open) 1f else 0f) - progress)).toLong()
                interpolator = EASE
                addUpdateListener { if (alive()) progress = it.animatedValue as Float }
                addListener(
                    object : android.animation.AnimatorListenerAdapter() {
                        var cancelled = false

                        override fun onAnimationCancel(animation: android.animation.Animator) {
                            cancelled = true
                            if (anim === animation) {
                                anim = null
                                settlingOpen = false
                            }
                        }

                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            if (anim === animation) {
                                anim = null
                                settlingOpen = false
                            }
                            if (cancelled || !alive()) return
                            if (!open && a.overlay?.view === this@NowPanel) a.closeOverlay(animate = false)
                        }
                    },
                )
                start()
            }
    }

    fun exitOut(done: () -> Unit) {
        anim?.cancel()
        settlingOpen = false
        if (progress <= 0f) {
            done()
            return
        }
        val alive = a.lifetime.token()
        var finished = false
        fun finish() {
            if (!finished) {
                finished = true
                done()
            }
        }
        anim =
            android.animation.ValueAnimator.ofFloat(progress, 0f).apply {
                duration = (120 + 200 * kotlin.math.abs(progress)).toLong()
                interpolator = EASE
                addUpdateListener {
                    if (!alive()) return@addUpdateListener
                    val p = it.animatedValue as Float
                    translationX = (p - 1) * a.root.width
                }
                addListener(
                    object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationCancel(animation: android.animation.Animator) {
                            if (anim === animation) anim = null
                            finish()
                        }

                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            if (anim === animation) anim = null
                            finish()
                        }
                    },
                )
                start()
            }
    }

    private val slop = android.view.ViewConfiguration.get(a).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var velocity: android.view.VelocityTracker? = null

    override fun onDetachedFromWindow() {
        anim?.cancel()
        anim = null
        velocity?.recycle()
        velocity = null
        clearWidgetListeners()
        super.onDetachedFromWindow()
    }

    private fun childCanScrollRight(v: View, rawX: Float, rawY: Float): Boolean {
        val loc = IntArray(2).also(v::getLocationOnScreen)
        if (rawX < loc[0] || rawX > loc[0] + v.width || rawY < loc[1] || rawY > loc[1] + v.height) return false
        if (v !== this && v.canScrollHorizontally(1)) return true
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) {
                if (childCanScrollRight(v.getChildAt(i), rawX, rawY)) return true
            }
        }
        return false
    }

    private var dragStart = 1f

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = downX - ev.rawX
                if (
                    dx > slop && dx > 2 * kotlin.math.abs(ev.rawY - downY) && !childCanScrollRight(this, downX, downY)
                ) {
                    anim?.cancel()
                    parent?.requestDisallowInterceptTouchEvent(true)
                    downX = ev.rawX
                    dragStart = progress
                    velocity = android.view.VelocityTracker.obtain()
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val v = velocity ?: return super.onTouchEvent(ev)
        v.addMovement(ev)
        val x = ev.rawX - downX
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> progress = (dragStart + x / maxOf(1, width)).coerceIn(0f, 1f)
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                v.computeCurrentVelocity(1000)
                val fling = 1000 * a.dp
                val close =
                    ev.actionMasked == MotionEvent.ACTION_UP &&
                        (v.xVelocity < -fling || v.xVelocity < fling && -x > width / 3f)
                v.recycle()
                velocity = null
                settle(!close)
            }
        }
        return true
    }
}

private fun MainActivity.contactView(m3: Palette, name: String, photo: android.graphics.Bitmap?, onClick: () -> Unit) =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val s = (48 * dp).roundToInt()
        setPadding((6 * dp).roundToInt(), 0, (6 * dp).roundToInt(), 0)
        addView(
            if (photo != null)
                ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(photo)
                    clipToOutline = true
                    background =
                        GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(m3.well)
                        }
                }
            else
                TextView(context).apply {
                    text = name.take(1).uppercase()
                    textSize = 19f
                    gravity = Gravity.CENTER
                    setTextColor(m3.onSurface)
                    background =
                        GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(m3.well)
                        }
                },
            LinearLayout.LayoutParams(s, s),
        )
        addView(
            text(name.substringBefore(" "), 12f, m3.onSurfaceVariant).apply {
                maxLines = 1
                setPadding(0, (5 * dp).roundToInt(), 0, 0)
            },
        )
        setOnClickListener { onClick() }
    }
