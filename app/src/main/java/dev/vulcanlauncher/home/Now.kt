package dev.vulcanlauncher.home

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.provider.ContactsContract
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
import dev.vulcanlauncher.model.Store
import dev.vulcanlauncher.model.Surface
import dev.vulcanlauncher.model.badgeMode
import dev.vulcanlauncher.model.chunks
import dev.vulcanlauncher.model.itemsFromJson
import dev.vulcanlauncher.model.itemsToJson
import dev.vulcanlauncher.settings.Reorder
import dev.vulcanlauncher.settings.appSwitches
import dev.vulcanlauncher.settings.askName
import dev.vulcanlauncher.settings.moveItem
import dev.vulcanlauncher.ui.Palette
import dev.vulcanlauncher.ui.colorKey
import dev.vulcanlauncher.ui.holdBuzz
import dev.vulcanlauncher.ui.iconButton
import dev.vulcanlauncher.ui.onHold
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tonalButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// The Now page: feed cards that work offline (date, media controls, calendar, contacts, frequent apps).
// Weather, news and Google Discover need the network and aren't here.

private val nowWorker = java.util.concurrent.Executors.newSingleThreadExecutor()

fun VulcanActivity.granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/**
 * The locale's own pattern for a date skeleton ("EEEEdMMMM" is "Monday, 19 October" in English, "Montag, 19. Oktober"
 * in German).
 */
internal fun datePattern(skeleton: String) =
    android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton)

/** The Now page's cards, in their default order. The date and time always lead, above them. */
val NOW_CARDS = listOf("media", "calendar", "contacts", "notes", "apps")

/** data key: hides the Now page's Notes & bookmarks card when "on". */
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

/** data key: the media card shows one line ("on"). */
const val NOW_MEDIA_COMPACT = "nowMediaCompact"

/** data key: apps whose media the media card doesn't show, as "pkg,pkg". */
const val NOW_MEDIA_HIDDEN = "nowMediaHidden"

/** data key: apps pinned to the front of the Frequently used card, as "key,key" in their order. */
const val NOW_PINNED = "nowPinned"

/** How many apps the Frequently used card holds, pinned ones included. */
const val NOW_APPS_MAX = 8

/** A comma list as data keys keep them. */
fun csv(s: String?) = s.orEmpty().split(',').filter { it.isNotEmpty() }

/** The Frequently used card: the [pinned] apps first in their order, then the most used of [frequent], [max] in all. */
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
 * for Android 12+ widgets that declare `0×0` min dimensions and only target cells, floored at `64 dp` and clamped to
 * `[NOW_CARD_MIN, NOW_CARD_MAX]`.
 */
fun nowWidgetDefaultHeightPx(minHeightPx: Int, targetCellHeight: Int, dp: Float): Int {
    val safeDp = dp.takeIf { it > 0f && it.isFinite() } ?: 1f
    val minPx = (NOW_CARD_MIN * safeDp).roundToInt()
    val maxPx = (NOW_CARD_MAX * safeDp).roundToInt()
    val fromCells =
        if (minHeightPx <= 0 && targetCellHeight > 0) {
            val cellDp = (targetCellHeight.toLong() * 74L).coerceAtMost(NOW_CARD_MAX.toLong())
            (cellDp * safeDp).roundToInt()
        } else 0
    return maxOf(minHeightPx, fromCells, (64 * safeDp).toInt()).coerceIn(minPx, maxPx)
}

/**
 * Pixel height of a Now widget card from its persisted step count [savedSteps] (`<= 1` uses the provider default),
 * clamped to `[NOW_CARD_MIN, NOW_CARD_MAX]` so corrupted or oversized values never overflow.
 */
fun nowCardHeightPx(savedSteps: Int, minHeightPx: Int, targetCellHeight: Int, dp: Float): Int {
    val safeDp = dp.takeIf { it > 0f && it.isFinite() } ?: 1f
    if (savedSteps > 1) {
        val lo = (NOW_CARD_MIN + NOW_CARD_STEP - 1) / NOW_CARD_STEP
        val hi = NOW_CARD_MAX / NOW_CARD_STEP
        return (savedSteps.coerceIn(lo, hi) * NOW_CARD_STEP * safeDp).roundToInt()
    }
    return nowWidgetDefaultHeightPx(minHeightPx, targetCellHeight, safeDp)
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

/** The steps of a widget card [dp] tall: the nearest, clamped to [minDp]..[maxDp]. */
fun nowCardSteps(dp: Float, minDp: Int, maxDp: Int = NOW_CARD_MAX): Int {
    val lo =
        ((minDp.toLong().coerceAtLeast(0L) + NOW_CARD_STEP - 1L) / NOW_CARD_STEP)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
    val hi = maxOf(lo, maxDp / NOW_CARD_STEP)
    val raw = if (dp.isFinite()) (dp / NOW_CARD_STEP).roundToInt() else lo
    return raw.coerceIn(lo, hi)
}

/**
 * Adds a card of apps picked from a list, of a widget (through the widget picker, see placeWidget), or the search bar
 * (once).
 */
fun MainActivity.addNowCard() {
    val search = nowCards().none { it.action == NOW_SEARCH }
    val hiddenNotes =
        store.data.getString(NOW_NOTES_HIDDEN, null) == "on" &&
            (store.notes().isNotEmpty() || store.bookmarks().isNotEmpty())
    val choices =
        ArrayList<Pair<String, Int>>().apply {
            add("apps" to R.string.now_card_apps)
            add("widget" to R.string.now_card_widget)
            if (search) add("search" to R.string.set_searchBar)
            if (hiddenNotes) add("notes" to R.string.now_notes_bookmarks)
        }
    sheet()
        .setTitle(R.string.now_add_card)
        .setItems(choices.map { getString(it.second) }.toTypedArray()) { _, which ->
            when (choices[which].first) {
                "widget" -> {
                    widgetFlow.pickWidget(toNow = true)
                    return@setItems
                }
                // Under the clock, where Nova's sits; it moves as any card.
                "search" -> {
                    val order = nowOrder(store.data.getString(NOW_ORDER, null), nowCards().map(::nowCardId))
                    saveNowCards(nowCards() + Item(0, 0, 0, action = NOW_SEARCH))
                    store.edit { data.putString(NOW_ORDER, (listOf(NOW_SEARCH) + order).joinToString(",")) }
                    reopenNow()
                    return@setItems
                }
                "notes" -> {
                    store.edit { data.remove(NOW_NOTES_HIDDEN) }
                    reopenNow()
                    return@setItems
                }
            }
            // As Nova's new drawer tab: name it, then tick its apps in the same list (icons, search) drawer groups use.
            askName(getString(R.string.now_card_apps)) { name ->
                appSwitches(name, emptyList()) { keys ->
                    val picked =
                        keys.mapNotNull(repo.apps::get).map {
                            Item(0, 0, 0, pkg = it.pkg, cls = it.cls, user = it.serial)
                        }
                    val card = Item(0, 0, 0, children = picked, label = name)
                    // A card is named by its apps (nowCardId): a second one of the same apps would show once and be
                    // removed twice.
                    if (picked.isNotEmpty() && nowCards().none { nowCardId(it) == nowCardId(card) }) {
                        saveNowCards(nowCards() + card)
                        reopenNow()
                    }
                }
            }
        }
        .show()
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
fun nowStillFresh(
    builtAt: Long,
    builtVersion: Long,
    now: Long,
    version: Long,
    builtDataRevision: Long = 0L,
    dataRevision: Long = 0L,
) = builtVersion == version && builtDataRevision == dataRevision && now - builtAt < NOW_FRESH_MS

/**
 * Builds the Now page ahead, once home has been quiet for a moment, so the swipe that opens it only slides it in. Built
 * inside that swipe's first touch event, its widget, calendar, contacts and media calls took 12–21 ms: dropped frames.
 * Called when home resumes, after the page closes and when notifications (media) change; each call starts over. Home
 * keeps one, as `nowAhead`.
 */
class NowAhead(private val a: MainActivity) {
    /**
     * The page built ahead, when, and from which model [dev.vulcanlauncher.model.AppRepo.version] and data revision.
     */
    private class Ready(val at: Long, val version: Long, val dataRevision: Long, val panel: NowPanel)

    private var ready: Ready? = null
    private var scheduled = false
    private var building = false
    private val builder = Runnable {
        scheduled = false
        build()
    }

    private fun scheduleBuild() {
        if (building) return
        ready?.panel?.clearWidgetListeners()
        ready = null
        if (a.resumed && a.looks.on("nowPage") && a.looks.str("g_swipeRight") == "now") {
            // Do not cancel/re-post an already pending build: notification bursts would otherwise starve prebuilding.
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

    /** Schedules a prewarm if none is ready or pending (e.g. after a rebuild while resumed, #127). */
    internal fun ensurePrepared() {
        if (ready != null || scheduled || building || a.overlay?.kind == OverlayKind.NOW) return
        scheduleBuild()
    }

    /** Drops any prebuilt panel and cancels a pending build (called on rebuild/destroy). */
    fun clear() {
        ready?.panel?.clearWidgetListeners()
        ready = null
        scheduled = false
        a.root.removeCallbacks(builder)
    }

    /** [prepare]'s delayed build; not while the page is open (a widget's frame can only be in one page). */
    private fun build() {
        if (a.overlay?.kind == OverlayKind.NOW || a.isFinishing || a.isDestroyed || !a.looks.on("nowPage")) return
        val version = a.repo.version
        building = true
        val panel =
            try {
                a.buildNow()
            } finally {
                building = false
            }
        // Stamp dataRevision after buildNow() so dead-card pruning inside buildNow() doesn't immediately invalidate
        // the freshly prewarmed panel (#125).
        val revision = Store.dataRevision.get()
        ready = Ready(android.os.SystemClock.uptimeMillis(), version, revision, panel)
    }

    /** The page built ahead if it's still fresh ([nowStillFresh]), else null. Either way it's used up. */
    fun take(): NowPanel? {
        val prev = ready ?: return null
        ready = null
        val now = android.os.SystemClock.uptimeMillis()
        if (nowStillFresh(prev.at, prev.version, now, a.repo.version, prev.dataRevision, Store.dataRevision.get())) {
            return prev.panel
        }
        prev.panel.clearWidgetListeners()
        return null
    }
}

/**
 * Resolves the Now page's background fill (#168). An explicit `#AARRGGBB` custom Now colour keeps its alpha so the
 * wallpaper can show behind the cards; an opaque `#RRGGBB` or theme default stays 96% opaque (`0xF5`).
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

fun MainActivity.showNow(slide: Boolean = true) {
    drawerOrNull?.hide(animate = false)
    val panel = nowAhead.take() ?: buildNow()
    // No depth blur: home fades out behind the nearly opaque page anyway (NowPanel.progress).
    // Back slides it out the way it came.
    showOverlay(
        Overlay(
            OverlayKind.NOW,
            panel,
            exit = { done -> panel.exitOut(done) },
            refresh = {
                if (looks.on("nowPage")) {
                    reopenNow()
                    true
                } else false
            },
        ) {
            if (!panel.isExiting) panel.clearWidgetListeners()
            chrome.setNowProgress(0f)
            nowAhead.prepare()
        },
    )
    // Slides in from the left, the way the swipe right that opened it points; a live pull (pullNow) moves it itself.
    panel.progress = 0f
    if (slide) panel.settle(true)
}

@SuppressLint("SetTextI18n", "ClickableViewAccessibility")
private fun MainActivity.buildNow(): NowPanel {
    // The page's own palette when it has a background in Custom colors: its theme, light or dark (T2-NO-06).
    val m3 = surfacePalette("now")
    val panel = NowPanel(this, m3)
    val pad = (16 * dp).toInt()
    val list =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
    // M3 filled cards on a translucent surface.
    /**
     * Cards with a menu: held and let go without dragging, they offer it (Resize and Remove on your own cards, as
     * Nova's widgets).
     */
    val menus = HashMap<View, List<Triple<String, String, () -> Unit>>>()
    /**
     * A card's body that is a button itself (it opens something), which a hold should still move or open the menu of.
     */
    val holdsToo = HashSet<View>()
    fun entry(symbol: String, label: String, run: () -> Unit) = Triple(symbol, label, run)
    fun card(title: String?, body: View, menu: List<Triple<String, String, () -> Unit>> = emptyList()): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(m3.surfaceContainer, 24 * dp)
            if (title == null) setPadding(pad, pad / 2, pad, pad / 2)
            else {
                setPadding(pad + pad / 4, pad, pad + pad / 4, pad + pad / 4)
                addView(text(title, 14f, m3.primary, medium = true).apply { setPadding(0, 0, 0, pad * 3 / 4) })
            }
            addView(body)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = pad * 3 / 4 }
            if (menu.isNotEmpty()) menus[this] = menu
        }
    // At the finger, as home's hold menu: a card is as wide as the page, so its own rect put the menu at the left edge.
    fun menuAtFinger(menu: List<Triple<String, String, () -> Unit>>) {
        val x = lastDown.x.toInt()
        val y = lastDown.y.toInt()
        homeMenus.showMenu(android.graphics.Rect(x, y, x, y), narrow = true) {
            with(homeMenus) { addActions(menu, 4, emptySet()) }
        }
    }
    // TalkBack / keyboard long-click has no live touch stream: anchor at the view's center instead of stale lastDown.
    fun menuAtView(anchor: View, menu: List<Triple<String, String, () -> Unit>>) {
        val loc = IntArray(2).also(anchor::getLocationInWindow)
        val cx = loc[0] + anchor.width / 2
        val cy = loc[1] + anchor.height / 2
        homeMenus.showMenu(android.graphics.Rect(cx, cy, cx, cy), narrow = true) {
            with(homeMenus) { addActions(menu, 4, emptySet()) }
        }
    }
    fun text(s: CharSequence, size: Float = 15f) = text(s, size, m3.onSurface)
    fun action(label: String, onClick: () -> Unit) =
        LinearLayout(this).apply { addView(tonalButton(label, m3, onClick)) }
    fun ask(permission: String, why: String) = action(why) { requestPermissions(arrayOf(permission), REQ_PERMISSION) }

    if (looks.on("nowClock"))
        list.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPaddingRelative(pad / 2, pad, 0, pad * 3 / 2)
                addView(
                    TextClock(context).apply {
                        format12Hour = "h:mm"
                        format24Hour = "HH:mm"
                        textSize = 57f
                        setTextColor(m3.onSurface)
                        typeface =
                            android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)
                    },
                )
                addView(
                    TextClock(context).apply {
                        format12Hour = datePattern("EEEEdMMMM")
                        format24Hour = format12Hour
                        textSize = 16f
                        setTextColor(m3.onSurfaceVariant)
                    },
                )
            },
        )

    // As Nova's "show when media is playing": a card with nothing to show stays away, so the page keeps only what's
    // live.
    fun media(): View? {
        val picked = pickNowMedia()
        when (picked) {
            null -> return null
            NowMedia.NoAccess ->
                return card(
                    getString(R.string.now_media),
                    action(getString(R.string.now_notification_access)) {
                        runCatching {
                            startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }
                    },
                )
            is NowMedia.Active -> Unit
        }
        val c = picked.controller
        val hidden = csv(store.data.getString(NOW_MEDIA_HIDDEN, null))
        // One line, as Nova's compact card: the song, and play/pause only.
        val compact = store.data.getString(NOW_MEDIA_COMPACT, null) == "on"
        fun mediaTitle(m: android.media.MediaMetadata?): String? =
            m?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
        fun mediaArtist(m: android.media.MediaMetadata?): String =
            (m?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
                    ?: m?.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.takeIf { it.isNotBlank() })
                .orEmpty()
        fun mediaArt(m: android.media.MediaMetadata?): android.graphics.Bitmap? {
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
        val title = picked.title
        val artist = picked.artist
        val art = (if (compact) 32 * dp else 56 * dp).toInt()
        lateinit var artView: ImageView
        lateinit var titleView: TextView
        lateinit var artistView: TextView
        lateinit var playBtn: ImageView
        var on = c.playbackState?.state == PlaybackState.STATE_PLAYING
        fun updatePlayIcon() {
            playBtn.setImageDrawable(symbol(if (on) "pause" else "play", m3.onPrimary))
            playBtn.contentDescription = getString(if (on) R.string.media_pause else R.string.media_play)
        }
        val body =
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                artView =
                    ImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        background = rounded(m3.surfaceHigh, (if (compact) 8 else 12) * dp)
                        clipToOutline = true
                        val bmp = mediaArt(md)
                        setImageBitmap(bmp)
                        visibility = if (bmp != null) View.VISIBLE else View.GONE
                    }
                addView(
                    artView,
                    LinearLayout.LayoutParams(art, art).apply { marginEnd = if (compact) pad * 3 / 4 else pad },
                )
                addView(
                    LinearLayout(context).apply {
                        orientation = if (compact) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                        gravity = if (compact) Gravity.CENTER_VERTICAL else Gravity.NO_GRAVITY
                        titleView =
                            text(title ?: getString(R.string.now_playing), if (compact) 15f else 16f).apply {
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            }
                        addView(titleView)
                        artistView =
                            text(artist, 14f).apply {
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                setTextColor(m3.onSurfaceVariant)
                                if (compact) setPadding(pad / 2, 0, 0, 0)
                            }
                        addView(artistView)
                    },
                    LinearLayout.LayoutParams(0, -2, 1f),
                )
                if (!compact)
                    addView(
                        iconButton("prev", getString(R.string.media_previous), m3.onSurfaceVariant) {
                            c.transportControls.skipToPrevious()
                        },
                    )
                // The play/pause button is the card's filled primary action.
                val button = ((if (compact) 40 else 48) * dp).toInt()
                playBtn =
                    ImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER
                        background = pressable(rounded(m3.primary, button / 2f), button / 2f, m3.onPrimary)
                        setOnClickListener {
                            if (on) c.transportControls.pause() else c.transportControls.play()
                            on = !on
                            updatePlayIcon()
                        }
                    }
                updatePlayIcon()
                addView(playBtn, LinearLayout.LayoutParams(button, button))
                if (!compact)
                    addView(
                        iconButton("next", getString(R.string.media_next), m3.onSurfaceVariant) {
                            c.transportControls.skipToNext()
                        },
                    )
                setOnClickListener { c.sessionActivity?.let { runCatching { it.sendAllowed() } } }
                val cb =
                    object : android.media.session.MediaController.Callback() {
                        override fun onMetadataChanged(metadata: android.media.MediaMetadata?) {
                            val nextTitle = mediaTitle(metadata)
                            val nextArtist = mediaArtist(metadata)
                            titleView.text = nextTitle ?: getString(R.string.now_playing)
                            artistView.text = nextArtist
                            val bmp = mediaArt(metadata)
                            artView.setImageBitmap(bmp)
                            artView.visibility = if (bmp != null) View.VISIBLE else View.GONE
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
        holdsToo += body
        val song = listOfNotNull(title, artist.ifEmpty { null })
        val app = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(c.packageName, 0))
        }
            .getOrDefault(c.packageName)
        // Nova's Search and Share buttons, kept in the hold menu so the card keeps its three controls.
        val menu =
            ArrayList<Triple<String, String, () -> Unit>>().apply {
                add(
                    entry("resize", getString(if (compact) R.string.now_media_full else R.string.now_media_compact)) {
                        store.edit {
                            data.apply {
                                if (compact) remove(NOW_MEDIA_COMPACT) else putString(NOW_MEDIA_COMPACT, "on")
                            }
                        }
                        reopenNow()
                    },
                )
                if (title != null) {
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
        return card(if (compact) null else getString(R.string.now_media), body, menu)
    }

    fun calendar(): View? {
        if (!looks.on("nowCalendar")) return null
        if (!granted(Manifest.permission.READ_CALENDAR))
            return card(
                getString(R.string.now_upcoming),
                ask(Manifest.permission.READ_CALENDAR, getString(R.string.now_allow_calendar)),
            )
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val cardView = card(getString(R.string.now_upcoming), body).apply { visibility = View.GONE }
        val alive = lifetime.token()
        val app = applicationContext
        val allDayFmt = getString(R.string.now_all_day, "%s")
        nowWorker.execute {
            val now = System.currentTimeMillis()
            val uri =
                CalendarContract.Instances.CONTENT_URI.buildUpon()
                    .also {
                        // Start a day earlier so all-day events stored in UTC midnights don't vanish early west of UTC.
                        ContentUris.appendId(it, now - 86_400_000L)
                        ContentUris.appendId(it, now + 7 * 86_400_000L)
                    }
                    .build()
            val fmt = SimpleDateFormat(datePattern("EEEjmm"), Locale.getDefault())
            // All-day events are stored as UTC midnights, so they're compared and shown in UTC.
            val dayFmt =
                SimpleDateFormat("EEE", Locale.getDefault()).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            val todayUtc =
                java.util.Calendar.getInstance().let { l ->
                    java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
                        .apply {
                            clear()
                            set(
                                l.get(java.util.Calendar.YEAR),
                                l.get(java.util.Calendar.MONTH),
                                l.get(java.util.Calendar.DAY_OF_MONTH),
                            )
                        }
                        .timeInMillis
                }
            val items = ArrayList<Triple<Long, String, String>>()
            runCatching {
                app.contentResolver
                    .query(
                        uri,
                        arrayOf(
                            CalendarContract.Instances.EVENT_ID,
                            CalendarContract.Instances.TITLE,
                            CalendarContract.Instances.BEGIN,
                            CalendarContract.Instances.END,
                            CalendarContract.Instances.ALL_DAY,
                        ),
                        "${CalendarContract.Instances.VISIBLE}=1 AND ${CalendarContract.Instances.SELF_ATTENDEE_STATUS}!=${CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED}",
                        null,
                        "${CalendarContract.Instances.BEGIN} ASC",
                    )
                    ?.use { c ->
                        while (c.moveToNext() && items.size < 5) {
                            val id = c.getLong(0)
                            val allDay = c.getInt(4) == 1
                            val end = c.getLong(3)
                            if (allDay) {
                                if (end <= todayUtc) continue // ended before today
                            } else if (end <= now) continue // timed event from yesterday/earlier already ended
                            val whenText =
                                if (allDay) allDayFmt.format(dayFmt.format(Date(c.getLong(2))))
                                else fmt.format(Date(c.getLong(2)))
                            items += Triple(id, c.getString(1) ?: "", whenText)
                        }
                    }
            }
            if (items.isEmpty()) return@execute
            runOnUiThread {
                if (!alive() || isDestroyed) return@runOnUiThread
                for ((id, title, whenText) in items) {
                    body.addView(
                        LinearLayout(this).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(0, pad / 3, 0, pad / 3)
                            background = pressable(null, 8 * dp)
                            addView(
                                View(context).apply { background = rounded(m3.primary, 2 * dp) },
                                LinearLayout.LayoutParams((4 * dp).toInt(), (36 * dp).toInt()).apply {
                                    marginEnd = pad * 3 / 4
                                },
                            )
                            addView(
                                LinearLayout(context).apply {
                                    orientation = LinearLayout.VERTICAL
                                    addView(text(title, 16f).apply { maxLines = 1 })
                                    addView(text(whenText, 14f).apply { setTextColor(m3.onSurfaceVariant) })
                                },
                            )
                            setOnClickListener {
                                runCatching {
                                    startActivity(
                                        Intent(
                                            Intent.ACTION_VIEW,
                                            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id),
                                        ),
                                    )
                                }
                            }
                        },
                    )
                }
                cardView.visibility = View.VISIBLE
            }
        }
        return cardView
    }

    fun contacts(): View? {
        if (!looks.on("nowContacts")) return null
        if (!granted(Manifest.permission.READ_CONTACTS))
            return card(
                getString(R.string.now_favourites),
                ask(Manifest.permission.READ_CONTACTS, getString(R.string.now_allow_contacts)),
            )
        val row = LinearLayout(this)
        val cardView =
            card(getString(R.string.now_favourites), HorizontalScrollView(this).apply { addView(row) }).apply {
                visibility = View.GONE
            }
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
                cardView.visibility = View.VISIBLE
            }
        }
        return cardView
    }

    fun notesAndBookmarks(): View? {
        if (store.data.getString(NOW_NOTES_HIDDEN, null) == "on") return null
        val notes = store.notes().sortedByDescending { it.updatedAt }.take(3)
        val bookmarks = store.bookmarks().take(3)
        if (notes.isEmpty() && bookmarks.isEmpty()) return null
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (note in notes) {
            body.addView(
                LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, pad / 3, 0, pad / 3)
                    background = pressable(null, 8 * dp)
                    addView(
                        ImageView(context).apply { setImageDrawable(symbol("note", m3.onSurfaceVariant, 20f)) },
                        LinearLayout.LayoutParams((28 * dp).toInt(), (28 * dp).toInt()).apply {
                            marginEnd = pad * 3 / 4
                        },
                    )
                    addView(
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(
                                text(note.title.ifBlank { note.body }, 15f, m3.onSurface, medium = true).apply {
                                    maxLines = 1
                                    ellipsize = android.text.TextUtils.TruncateAt.END
                                },
                            )
                            if (note.body.isNotBlank() && note.title.isNotBlank())
                                addView(
                                    text(note.body, 13f, m3.onSurfaceVariant).apply {
                                        maxLines = 1
                                        ellipsize = android.text.TextUtils.TruncateAt.END
                                    },
                                )
                        },
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                    setOnClickListener {
                        val copyText = note.body.ifBlank { note.title }
                        getSystemService(android.content.ClipboardManager::class.java)
                            ?.setPrimaryClip(android.content.ClipData.newPlainText(note.title, copyText))
                        // Android 13+ confirms a copy itself.
                        if (android.os.Build.VERSION.SDK_INT < 33)
                            toast(R.string.clipboard_copied, note.title.ifBlank { copyText.take(24) })
                    }
                },
            )
        }
        for (bm in bookmarks) {
            body.addView(
                LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, pad / 3, 0, pad / 3)
                    background = pressable(null, 8 * dp)
                    addView(
                        ImageView(context).apply { setImageDrawable(symbol("bookmark", m3.onSurfaceVariant, 20f)) },
                        LinearLayout.LayoutParams((28 * dp).toInt(), (28 * dp).toInt()).apply {
                            marginEnd = pad * 3 / 4
                        },
                    )
                    addView(
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(
                                text(bm.title.ifBlank { bm.url }, 15f, m3.onSurface).apply {
                                    maxLines = 1
                                    ellipsize = android.text.TextUtils.TruncateAt.END
                                },
                            )
                            addView(
                                text(dev.vulcanlauncher.model.urlLabel(bm.url), 12f, m3.onSurfaceVariant).apply {
                                    maxLines = 1
                                    ellipsize = android.text.TextUtils.TruncateAt.END
                                },
                            )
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
        body.addView(
            action(getString(R.string.now_add_note)) {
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
                            reopenNow()
                        }
                    }
                }
                .apply { setPadding(0, pad / 2, 0, 0) },
        )
        val menu =
            listOf(
                entry("hide", getString(R.string.now_notes_hide)) {
                    store.edit { data.putString(NOW_NOTES_HIDDEN, "on") }
                    reopenNow()
                },
            )
        return card(getString(R.string.now_notes_bookmarks), body, menu)
    }

    fun apps(): View? {
        if (!looks.on("nowApps")) return null
        val counts = launches()
        val hidden = repo.spaces.hidden
        fun shows(key: String) = repo.apps[key]?.let { repo.spaces.shows(it, Surface.SUGGEST, hidden) } == true
        // Pins of apps since uninstalled or hidden drop out, here and at the next pin edit.
        val pins = csv(store.data.getString(NOW_PINNED, null)).filter(::shows)
        val frequent = repo.apps.keys.filter { counts.optInt(it) > 0 && shows(it) }.sortedByDescending(counts::optInt)
        val top = nowApps(pins, frequent).mapNotNull(repo.apps::get)
        if (top.isEmpty()) return null
        fun pin(keys: List<String>) {
            store.edit { data.putString(NOW_PINNED, keys.joinToString(",")) }
            reopenNow()
        }
        // As Nova's pinned row: pinned apps lead, in the order you give them; frequent ones fill the rest.
        fun appMenu(app: dev.vulcanlauncher.model.App) =
            ArrayList<Triple<String, String, () -> Unit>>().apply {
                val at = pins.indexOf(app.key)
                if (at < 0) {
                    if (pins.size < NOW_APPS_MAX) add(entry("pin", getString(R.string.now_pin)) { pin(pins + app.key) })
                } else {
                    // The row runs right to left in a right-to-left language: there, left is later in the list.
                    val left = if (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) 1 else -1
                    if (at + left in pins.indices)
                        add(entry("left", getString(R.string.move_left)) { pin(movedBy(pins, app.key, left)) })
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
        return card(
            getString(R.string.now_frequent),
            LinearLayout(this).apply {
                val st =
                    style("").let {
                        IconStyle(
                            it.sizePx * 3 / 4,
                            false,
                            it.labelSize,
                            m3.onSurface,
                            false,
                            false,
                        )
                    }
                top.forEach { app ->
                    val key = repo.badgeKey(app.pkg, app.serial)
                    val tile = IconView(context, repo.label(app), repo.icon(app), st, badgeStyle(), key)
                    if (looks.badgeMode().shows) badges.show(tile.image, key)
                    addView(
                        tile.apply {
                            setOnClickListener { v -> launch(app, v) }
                            onHold {
                                if (panel.touchActive) whenTouchEnds { up -> if (up) menuAtFinger(appMenu(app)) }
                                else menuAtView(this, appMenu(app))
                            }
                        },
                        LinearLayout.LayoutParams(0, (st.sizePx + 16 * dp).toInt(), 1f),
                    )
                }
            },
        )
    }

    // A widget card whose app was uninstalled goes (kept while any profile is paused or locked).
    val rawCards = nowCards()
    val (cards, deadCards) = rawCards.partition { !it.isWidget || widgetAlive(it.widgetId) }
    if (deadCards.isNotEmpty()) {
        saveNowCards(cards)
        deadCards.forEach { if (it.isWidget) widgetFlow.dropWidget(it.widgetId) }
    }
    fun custom(c: Item): View? {
        // Picked from the card's menu, so no second question: as Nova's, and as a home widget's Remove.
        val remove =
            entry("close", getString(R.string.remove)) {
                saveNowCards(nowCards().filter { nowCardId(it) != nowCardId(c) })
                if (c.isWidget) widgetFlow.dropWidget(c.widgetId)
                reopenNow()
            }
        // Home's search bar in the Now page's colours, without a card around it; a tap opens the drawer's search.
        if (c.action == NOW_SEARCH)
            return LinearLayout(this).apply {
                val searchHeight = SEARCH_BAR_HEIGHT_DP * dp
                val pill =
                    searchPill(searchHeight, palette = m3).apply {
                        setOnClickListener {
                            closeOverlay(animate = false)
                            homeMenus.perform("search")
                        }
                    }
                addView(pill, LinearLayout.LayoutParams(-1, searchHeight.toInt()))
                // Room for the pill's shadow, as home's bar: below it, and out into the page's side padding.
                setPadding(0, 0, 0, pad * 3 / 4)
                clipToPadding = false
                clipChildren = false
                list.clipChildren = false
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = pad / 4 }
                menus[this] = listOf(remove)
            }
        if (c.isWidget) {
            val info = awm.getAppWidgetInfo(c.widgetId) ?: return null
            val frame = widgetFlow.widgetView(c) ?: return null
            val targetRows = if (Build.VERSION.SDK_INT >= 31) info.targetCellHeight else 0
            frame.layoutParams = LinearLayout.LayoutParams(-1, nowCardHeightPx(c.h, info.minHeight, targetRows, dp))
            val reconfigurable = info.isReconfigurable()
            val cardMenu =
                ArrayList<Triple<String, String, () -> Unit>>().apply {
                    add(entry("resize", getString(R.string.resize)) { resizeNowCard(c, info, frame) })
                    if (reconfigurable)
                        add(
                            entry("settings", getString(R.string.settings)) {
                                if (!handOffs.launchWidgetSetup(this@buildNow, host, c.widgetId, REQ_RECONFIG))
                                    toast(R.string.cant_open, info.loadLabel(packageManager))
                            },
                        )
                    add(remove)
                }
            return card(
                runCatching { info.loadLabel(packageManager)?.toString() }
                    .getOrNull()
                    .orEmpty()
                    .ifEmpty { info.provider.className.substringAfterLast('.') },
                frame,
                cardMenu,
            )
        }
        val shownApps = c.children.mapNotNull { child -> resolve(child)?.let { child to it } }
        if (shownApps.isEmpty()) return null
        // Labels scaled with the icons: at full size, six to a row ran into each other.
        val st =
            style("").let {
                IconStyle(
                    it.sizePx * 3 / 4,
                    true,
                    it.labelSize * 3 / 4,
                    m3.onSurface,
                    false,
                    false,
                )
            }
        val rows =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                // Six to a row, as the frequent apps card; a short last row keeps the same spacing.
                shownApps.chunks(6).forEach { row ->
                    addView(
                        LinearLayout(context).apply {
                            row.forEach { (child, li) ->
                                val key = repo.badgeKey(child.pkg, child.user)
                                val tile = IconView(context, li.first, li.second, st, badgeStyle(), key)
                                if (looks.badgeMode().shows) badges.show(tile.image, key)
                                addView(
                                    tile.apply { setOnClickListener { v -> open(child, v) } },
                                    LinearLayout.LayoutParams(0, (st.sizePx + 40 * dp).toInt(), 1f),
                                )
                            }
                            repeat(6 - row.size) { addView(View(context), LinearLayout.LayoutParams(0, 0, 1f)) }
                        },
                    )
                }
            }
        // Cards from before they were named take their first app's name.
        return card(c.label.ifEmpty { shownApps[0].second.first.toString() }, rows, listOf(remove))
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
    shown.forEach { list.addView(it.second) }
    list.addView(
        action(getString(R.string.now_add_card)) { addNowCard() }.apply { gravity = Gravity.CENTER_HORIZONTAL },
    )
    // Hold a card (its title or any part that isn't a button) and drag it to a new place; the order is kept.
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
            if (!panel.touchActive) {
                val menu = menus[v] ?: return@OnLongClickListener false
                it.holdBuzz()
                menuAtView(v, menu)
                return@OnLongClickListener true
            }
            menuOnUp = v in menus
            if (shown.size > 1) reorder.begin(v, downY)
            // However the hold ends, even when the view that fired it never sees the release (a widget's frame, #105).
            whenTouchEnds { up ->
                reorder.release(up)
                if (up && menuOnUp) menus[v]?.let(::menuAtFinger)
                menuOnUp = false
            }
            (shown.size > 1 || menuOnUp).also { taken -> if (taken) it.holdBuzz() }
        }
        listOfNotNull(v, (v as LinearLayout).getChildAt(0), v.getChildAt(1)?.takeIf { it in holdsToo }).forEach {
            it.setOnTouchListener(hold)
            it.isHapticFeedbackEnabled = false // start buzzes, as Haptic feedback says
            it.setOnLongClickListener(start)
        }
        // Holding the widget itself, the obvious place, opens the same menu (#105): the widget takes the DOWN, so its
        // frame's long-press is the start, and the frame gets the rest of the touch (but the event it took) once it has
        // fired.
        (v.getChildAt(1) as? WidgetFrame)?.let { f ->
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
    val nowBg =
        resolveNowBackground(looks.raw(colorKey("now", darkPanels)), m3.surface) {
            runCatching { android.graphics.Color.parseColor(it) }.getOrNull()
        }
    return panel.apply {
        mediaKey = builtMediaKey
        this.widgetBindings.addAll(widgetBindings)
        setBackgroundColor(nowBg)
        isClickable = true
        // Clipped below the status bar and above the nav bar so cards/buttons never slip behind system bars.
        // Let vertically scrollable child widgets (ListView/StackView/RecyclerView) consume drags in a direction they
        // can still scroll (#129).
        val scroller =
            object : ScrollView(context) {
                    private var downX = 0f
                    private var downY = 0f
                    private var downId = -1

                    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                        when (ev.actionMasked) {
                            MotionEvent.ACTION_DOWN -> {
                                downId = ev.getPointerId(0)
                                downX = ev.x
                                downY = ev.y
                            }
                            MotionEvent.ACTION_MOVE -> {
                                val idx = ev.findPointerIndex(downId).takeIf { it >= 0 } ?: 0
                                val dy = ev.getY(idx) - downY
                                if (dy != 0f) {
                                    val dir = if (dy < 0f) 1 else -1
                                    val child = getChildAt(0)
                                    val px = downX + scrollX
                                    val py = downY + scrollY
                                    if (
                                        child != null &&
                                            px >= child.left &&
                                            px < child.right &&
                                            py >= child.top &&
                                            py < child.bottom &&
                                            scrollsAt(child, px - child.left, py - child.top, dir)
                                    ) {
                                        return false
                                    }
                                }
                            }
                            MotionEvent.ACTION_UP,
                            MotionEvent.ACTION_CANCEL -> downId = -1
                        }
                        return super.onInterceptTouchEvent(ev)
                    }
                }
                .apply {
                    setPadding(insets.left, insets.top, insets.right, insets.bottom)
                    addView(list)
                }
        scrollView = scroller
        addView(scroller)
    }
}

private sealed interface NowMedia {
    object NoAccess : NowMedia

    class Active(val controller: android.media.session.MediaController, val title: String?, val artist: String) :
        NowMedia
}

/** Single selection rule for the Now page's media card and [activeNowMediaKey] (#245). */
private fun MainActivity.pickNowMedia(): NowMedia? {
    if (!looks.on("nowMedia")) return null
    val sessions = runCatching {
        getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(this, BadgeService::class.java))
    }
        .getOrElse {
            return NowMedia.NoAccess
        }
    val hidden = csv(store.data.getString(NOW_MEDIA_HIDDEN, null))
    val active = sessions.filter { it.packageName !in hidden }
    val c =
        active.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: active.firstOrNull()
            ?: return null
    val md = c.metadata
    val title = md?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
    val artist =
        (md?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
                ?: md?.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.takeIf { it.isNotBlank() })
            .orEmpty()
    if (title == null && artist.isEmpty()) return null
    return NowMedia.Active(c, title, artist)
}

/** Identifies the currently active media session shown on Now, or null when none / access denied. */
private fun MainActivity.activeNowMediaKey(): String? =
    when (val m = pickNowMedia()) {
        null -> null
        NowMedia.NoAccess -> "no-access"
        is NowMedia.Active -> "${m.controller.packageName}:${m.controller.sessionToken}"
    }

/** Refreshes an open Now page in place when the active media session appears, disappears, or switches apps. */
fun MainActivity.refreshNowMedia() {
    val panel = overlay?.view as? NowPanel ?: return
    if (panel.isClosing) return
    if (activeNowMediaKey() != panel.mediaKey) reopenNow()
}

/** Builds the open Now page again in place (after play/pause or a card moved), keeping it open and scrolled. */
fun MainActivity.reopenNow() {
    val currentPanel = overlay?.view as? NowPanel ?: return
    if (overlay?.kind != OverlayKind.NOW || currentPanel.isClosing) return
    val savedY = currentPanel.scrollView?.scrollY ?: 0
    cutTouch()
    closeOverlay(animate = false)
    showNow(slide = false)
    (overlay?.view as? NowPanel)?.let { panel ->
        panel.progress = 1f
        if (savedY > 0) {
            afterLayout(panel) {
                if (overlay?.view === panel) panel.scrollView?.scrollTo(0, savedY)
            }
        }
    }
}

/** Tags a widget card's resize handle, so Resize again puts it away instead of adding another. */
private const val RESIZE_HANDLE = "nowResizeHandle"

/**
 * A widget card's height ([info]'s widget in [frame]): a handle under it that drags its bottom edge, saved in
 * [NOW_CARD_STEP]s when let go. TalkBack can't drag it: the heights, as a list.
 */
@SuppressLint("ClickableViewAccessibility")
private fun MainActivity.resizeNowCard(c: Item, info: android.appwidget.AppWidgetProviderInfo, frame: View) {
    val card = frame.parent as? LinearLayout ?: return
    val m3 = (overlay?.view as? NowPanel)?.m3 ?: this.m3
    card.findViewWithTag<View>(RESIZE_HANDLE)?.let {
        card.removeView(it)
        return
    }
    // As home: a widget that resizes vertically keeps its minResizeHeight (and API 31+ maxResizeHeight); one that
    // doesn't can shrink to NOW_CARD_MIN.
    val vertical = info.resizeMode and android.appwidget.AppWidgetProviderInfo.RESIZE_VERTICAL != 0
    val min =
        maxOf(
                NOW_CARD_MIN,
                if (vertical) ((info.minResizeHeight.takeIf { it > 0 } ?: info.minHeight) / dp).roundToInt() else 0,
            )
            .coerceAtMost(NOW_CARD_MAX)
    val max =
        if (vertical && Build.VERSION.SDK_INT >= 31 && info.maxResizeHeight > 0)
            (info.maxResizeHeight / dp).roundToInt().coerceIn(min, NOW_CARD_MAX)
        else NOW_CARD_MAX
    val save = { steps: Int ->
        saveNowCards(nowCards().map { if (nowCardId(it) == nowCardId(c)) it.copy(h = steps) else it })
    }
    if (touchExploring) {
        val now = nowCardSteps(frame.height / dp, min, max)
        // Twelve heights 48dp apart from the least, capped at the provider's maximum, and the current one.
        val first = nowCardSteps(0f, min, max)
        val last = nowCardSteps(max.toFloat(), min, max)
        val sizes = (List(12) { (first + it * 48 / NOW_CARD_STEP).coerceAtMost(last) } + now).distinct().sorted()
        val names = sizes.map { steps ->
            val s = getString(R.string.now_card_height, steps * NOW_CARD_STEP)
            if (steps == now) getString(R.string.resize_current, s) else s
        }
        sheet()
            .setTitle(R.string.resize)
            .setItems(names.toTypedArray()) { _, i ->
                save(sizes[i])
                reopenNow()
            }
            .show()
        return
    }
    var downY = 0f
    var start = 0
    var origLpHeight = frame.layoutParams.height
    var steps = -1
    card.addView(
        FrameLayout(this).apply {
            tag = RESIZE_HANDLE
            contentDescription = getString(R.string.resize)
            addView(
                View(context).apply { background = rounded(m3.onSurfaceVariant, 2 * dp) },
                FrameLayout.LayoutParams((32 * dp).toInt(), (4 * dp).toInt(), Gravity.CENTER),
            )
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    // The page scrolls, and closes on a sideways swipe: neither while the edge is held.
                    MotionEvent.ACTION_DOWN -> {
                        downY = ev.rawY
                        origLpHeight = frame.layoutParams.height
                        start = frame.height.takeIf { it > 0 } ?: origLpHeight.coerceAtLeast(0)
                        steps = -1
                        v.parent.requestDisallowInterceptTouchEvent(true)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        steps = nowCardSteps((start + ev.rawY - downY) / dp, min, max)
                        frame.layoutParams.height = (steps * NOW_CARD_STEP * dp).roundToInt()
                        frame.requestLayout()
                    }
                    // Removed once the touch is through: removing a view while it's handling the touch crashes.
                    MotionEvent.ACTION_UP -> {
                        later { if (v.parent === card) card.removeView(v) }
                        if (steps > 0) save(steps)
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (steps > 0) {
                            frame.layoutParams.height = origLpHeight
                            frame.requestLayout()
                            steps = -1
                        }
                        later { if (v.parent === card) card.removeView(v) }
                    }
                }
                true
            }
        },
        LinearLayout.LayoutParams(-1, (32 * dp).toInt()),
    )
}

/**
 * Swipe right on the first page: the Now page follows the finger in, as Launcher3's -1 screen does. [px]: pulled so
 * far; on [end] it opens when flung right, or let go past a quarter of the width without a fling back.
 */
fun MainActivity.pullNow(px: Float, vx: Float, end: Boolean): Boolean {
    if (!looks.on("nowPage")) return false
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
 * The Now page's frame: a leftward swipe anywhere (even over the scrolling cards) drags the page off to the left, home
 * sharpening behind it; let go past a third of the width, or fling, and it closes, otherwise it springs back.
 */
@SuppressLint("ViewConstructor")
/** The Now page; [m3] is its own palette (surfacePalette). */
class NowPanel(private val a: MainActivity, val m3: Palette) : FrameLayout(a) {
    private var anim: android.animation.ValueAnimator? = null
    private var settlingOpen = false
    internal var isExiting = false
        private set

    internal var touchActive = false
        private set

    internal var scrollView: ScrollView? = null
    internal var mediaKey: String? = null
    internal val widgetBindings = ArrayList<Pair<WidgetFrame, View>>()

    /**
     * Clears hold listeners attached to cached [WidgetFrame]s and detaches each frame from its card container when
     * still parented under this panel, so discarded panels are immediately eligible for GC (#124).
     */
    internal fun clearWidgetListeners() {
        for ((frame, card) in widgetBindings) {
            if (frame.parent === card) {
                frame.setOnTouchListener(null)
                frame.setOnLongClickListener(null)
                (frame.parent as? android.view.ViewGroup)?.removeView(frame)
            }
        }
        widgetBindings.clear()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchActive = true
                a.whenTouchEnds { touchActive = false }
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> touchActive = false
        }
        return super.dispatchTouchEvent(ev)
    }

    val isClosing
        get() = anim != null && !settlingOpen

    /** Cancels any active open/close animation and moves directly to [p] while a finger drags the panel (#299). */
    fun dragTo(p: Float) {
        if (anim != null) {
            anim?.cancel()
            anim = null
            settlingOpen = false
        }
        progress = p
    }

    /** 0: off to the left, 1: open. Home sinks back, shifts a little right and fades out with it while attached. */
    var progress = 1f
        set(p) {
            field = p
            val w = a.root.width
            translationX = (p - 1) * w
            if (a.overlay?.view === this) a.chrome.setNowProgress(p)
        }

    /** Animates to open or closed (then removes the page). */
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

    /** Slides this detached panel off-screen in the root overlay without writing back to home surfaces. */
    fun exitOut(done: () -> Unit) {
        anim?.cancel()
        settlingOpen = false
        if (progress <= 0f) {
            clearWidgetListeners()
            done()
            return
        }
        isExiting = true
        val alive = a.lifetime.token()
        var finished = false
        fun finish() {
            if (!finished) {
                finished = true
                isExiting = false
                clearWidgetListeners()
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
        touchActive = false
        // Clear listeners immediately; frame detachment happens in closed() / exitOut finish so a slide-out animation
        // keeps drawing the widget card without flashing blank, while destroyed activities detach at once.
        for ((frame, card) in widgetBindings) {
            if (frame.parent === card) {
                frame.setOnTouchListener(null)
                frame.setOnLongClickListener(null)
            }
        }
        if (a.isFinishing || a.isDestroyed) clearWidgetListeners()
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
                    parent?.requestDisallowInterceptTouchEvent(true) // a child claim on home's touch
                    downX = ev.rawX // follow from here, without jumping the slop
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
        val s = (52 * dp).toInt()
        setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
        addView(
            if (photo != null)
                ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(photo)
                    clipToOutline = true
                    background =
                        GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(m3.primaryContainer)
                        }
                }
            else
                TextView(context).apply {
                    text = name.take(1).uppercase()
                    textSize = 22f
                    gravity = Gravity.CENTER
                    setTextColor(m3.onPrimaryContainer)
                    background =
                        GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(m3.primaryContainer)
                        }
                },
            LinearLayout.LayoutParams(s, s),
        )
        addView(
            text(name.substringBefore(" "), 12f, m3.onSurfaceVariant).apply {
                maxLines = 1
                setPadding(0, (6 * dp).toInt(), 0, 0)
            },
        )
        setOnClickListener { onClick() }
    }
