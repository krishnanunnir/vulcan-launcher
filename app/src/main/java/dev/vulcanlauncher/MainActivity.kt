package dev.vulcanlauncher

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import dev.vulcanlauncher.drawer.Drawer
import dev.vulcanlauncher.home.Badges
import dev.vulcanlauncher.home.CellLayout
import dev.vulcanlauncher.home.Depth
import dev.vulcanlauncher.home.DragController
import dev.vulcanlauncher.home.FolderFx
import dev.vulcanlauncher.home.Glance
import dev.vulcanlauncher.home.HAND_OFF
import dev.vulcanlauncher.home.HandOff
import dev.vulcanlauncher.home.HandOffEnd
import dev.vulcanlauncher.home.HandOffs
import dev.vulcanlauncher.home.HomeChrome
import dev.vulcanlauncher.home.HomeMenus
import dev.vulcanlauncher.home.HomeRenderer
import dev.vulcanlauncher.home.HomeRoot
import dev.vulcanlauncher.home.Indicator
import dev.vulcanlauncher.home.LayoutLock
import dev.vulcanlauncher.home.Lifetime
import dev.vulcanlauncher.home.NowAhead
import dev.vulcanlauncher.home.NowPanel
import dev.vulcanlauncher.home.OverlayHost
import dev.vulcanlauncher.home.OverlayKind
import dev.vulcanlauncher.home.REQ_ACTION_SHORTCUT
import dev.vulcanlauncher.home.REQ_BIND
import dev.vulcanlauncher.home.REQ_CONFIG
import dev.vulcanlauncher.home.REQ_DOC
import dev.vulcanlauncher.home.REQ_ICON
import dev.vulcanlauncher.home.REQ_PERMISSION
import dev.vulcanlauncher.home.REQ_SAVE_APK
import dev.vulcanlauncher.home.REQ_SHORTCUT
import dev.vulcanlauncher.home.REQ_VOICE
import dev.vulcanlauncher.home.WidgetFlow
import dev.vulcanlauncher.home.WidgetFrame
import dev.vulcanlauncher.home.WidgetHostView
import dev.vulcanlauncher.home.Workspace
import dev.vulcanlauncher.home.answerClose
import dev.vulcanlauncher.home.buildDropBar
import dev.vulcanlauncher.home.buildPagesBox
import dev.vulcanlauncher.home.clockView
import dev.vulcanlauncher.home.closeOverlay
import dev.vulcanlauncher.home.defaultLayout
import dev.vulcanlauncher.home.endCircle
import dev.vulcanlauncher.home.firstFreeSpot
import dev.vulcanlauncher.home.fitItems
import dev.vulcanlauncher.home.folderIcon
import dev.vulcanlauncher.home.granted
import dev.vulcanlauncher.home.homeSpans
import dev.vulcanlauncher.home.launch
import dev.vulcanlauncher.home.legacyShortcut
import dev.vulcanlauncher.home.markWelcome
import dev.vulcanlauncher.home.nowCards
import dev.vulcanlauncher.home.open
import dev.vulcanlauncher.home.openFolder
import dev.vulcanlauncher.home.pullNow
import dev.vulcanlauncher.home.refreshNowMedia
import dev.vulcanlauncher.home.refreshWelcome
import dev.vulcanlauncher.home.reopenNow
import dev.vulcanlauncher.home.saveNowCards
import dev.vulcanlauncher.home.searchBar
import dev.vulcanlauncher.home.showImport
import dev.vulcanlauncher.home.showUndo
import dev.vulcanlauncher.home.showWelcome
import dev.vulcanlauncher.home.takeCloseContract
import dev.vulcanlauncher.home.wallpaperOffset
import dev.vulcanlauncher.home.wallpaperStep
import dev.vulcanlauncher.home.welcome
import dev.vulcanlauncher.home.welcomeBack
import dev.vulcanlauncher.home.welcoming
import dev.vulcanlauncher.home.withoutFolderChild
import dev.vulcanlauncher.icons.ACTION_OVERLAY_CHANGED
import dev.vulcanlauncher.icons.ACTION_SAMSUNG_THEME_APPLY
import dev.vulcanlauncher.icons.AOSP_THEME_CUSTOMIZATION_KEY
import dev.vulcanlauncher.icons.BadgeStyle
import dev.vulcanlauncher.icons.IconStyle
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.icons.Icons
import dev.vulcanlauncher.icons.OPAQUE_OEM_THEME_ACTIONS
import dev.vulcanlauncher.icons.SAMSUNG_APPICON_THEME_KEY
import dev.vulcanlauncher.icons.SAMSUNG_COLORTHEME_APP_ICON_KEY
import dev.vulcanlauncher.icons.configThemeToken
import dev.vulcanlauncher.icons.customIconTarget
import dev.vulcanlauncher.icons.isOpaqueOemThemeBroadcast
import dev.vulcanlauncher.icons.samsungAppIconThemePackage
import dev.vulcanlauncher.icons.samsungColorThemeAppIcons
import dev.vulcanlauncher.icons.systemIconTheme
import dev.vulcanlauncher.importer.REPIN_SHORTCUTS
import dev.vulcanlauncher.model.ACTIONS
import dev.vulcanlauncher.model.ACTION_SYMBOLS
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.AppRepo
import dev.vulcanlauncher.model.DockBg
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.LEGACY_INTENT
import dev.vulcanlauncher.model.LOOKS
import dev.vulcanlauncher.model.Looks
import dev.vulcanlauncher.model.NightMode
import dev.vulcanlauncher.model.PageLayout
import dev.vulcanlauncher.model.Store
import dev.vulcanlauncher.model.URI_ACTION
import dev.vulcanlauncher.model.actionName
import dev.vulcanlauncher.model.badgeMode
import dev.vulcanlauncher.model.checked
import dev.vulcanlauncher.model.dockBg
import dev.vulcanlauncher.model.dockIndex
import dev.vulcanlauncher.model.dockPaddingOf
import dev.vulcanlauncher.model.folderSwipeOpens
import dev.vulcanlauncher.model.groups
import dev.vulcanlauncher.model.isDock
import dev.vulcanlauncher.model.keepWidgets
import dev.vulcanlauncher.model.name
import dev.vulcanlauncher.model.nightMode
import dev.vulcanlauncher.model.paddingOf
import dev.vulcanlauncher.model.pinsByApp
import dev.vulcanlauncher.model.rebindItems
import dev.vulcanlauncher.model.removeApps
import dev.vulcanlauncher.model.removePackage
import dev.vulcanlauncher.model.savesNow
import dev.vulcanlauncher.model.searchUrl
import dev.vulcanlauncher.settings.saveGroups
import dev.vulcanlauncher.ui.blend
import dev.vulcanlauncher.ui.housing
import dev.vulcanlauncher.ui.housingFace
import dev.vulcanlauncher.ui.setSemBlurWithAlpha
import dev.vulcanlauncher.ui.systemInsets
import dev.vulcanlauncher.ui.viewBlur
import dev.vulcanlauncher.ui.well

/**
 * Drag payload for an item dragged out of a home-screen folder: an item inside the home folder on cell ([page], [x],
 * [y]). The child itself and the folder's cell, not a copy of the folder and a position in it: a rename, sort or
 * uninstall since would leave those pointing at the wrong thing.
 */
class FolderChild(val page: Int, val x: Int, val y: Int, val child: Item)

/** Drag payload for an app in the drawer folder named [group]: it reorders there; dropped on home, it's a copy. */
class GroupChild(val group: String, val app: App)

/** How far the page shrinks while dragging (Launcher3's spring-loaded state is about 0.8). */
const val SPRING_SCALE = 0.8f

/**
 * The shrunk page's scale: [SPRING_SCALE], or less so a [height]-tall page whose top lands at [top] ends by [bottom].
 */
fun springScale(height: Int, top: Float, bottom: Float) =
    if (height <= 0) SPRING_SCALE else ((bottom - top) / height).coerceIn(0.5f, SPRING_SCALE)

/** What home shows: itself, the hold-home buttons over the shrunk page, or a drag over the shrunk page. */
enum class HomeState {
    NORMAL,
    OVERVIEW,
    DRAG,
}

/**
 * A [w]-wide menu's left edge: on the anchor's left edge, or its right edge when that runs off a [width]-wide screen.
 */
fun menuX(left: Int, right: Int, w: Int, width: Int, margin: Int) =
    (if (left + w <= width - margin) left else right - w).coerceIn(margin, maxOf(margin, width - w - margin))

/**
 * A menu's top and height between [top] and [bottom]: above its anchor if it fits, else below, else on the roomier side
 * cut to fit (it scrolls) when at least `minOf(h, 160)` px is available, otherwise centered inside `top..bottom` so
 * full-height widgets always show a usable menu (#100).
 */
fun menuY(anchorTop: Int, anchorBottom: Int, h: Int, top: Int, bottom: Int, margin: Int): Pair<Int, Int> {
    val above = anchorTop - margin - top
    val below = bottom - anchorBottom - margin
    val avail = (bottom - top).coerceAtLeast(0)
    val usable = minOf(h.coerceAtLeast(0), 160)
    return when {
        h <= above -> anchorTop - margin - h to h
        h <= below -> anchorBottom + margin to h
        maxOf(above, below) >= usable ->
            if (above >= below) top to above.coerceAtLeast(0) else anchorBottom + margin to below.coerceAtLeast(0)
        else -> {
            val mh = minOf(h.coerceAtLeast(0), avail)
            (top + (avail - mh) / 2) to mh
        }
    }
}

/**
 * Corner radius in dp for the Housing dock: a full pill for a single-row (or side-column) dock, or a 32 dp rounded
 * housing when the home search bar is stacked inside the dock box so outer icons and search bar corners never clip past
 * semicircular ends.
 */
fun dockHousingRadiusDp(hasSearchInDock: Boolean): Float = if (hasSearchInDock) 32f else 1000f

class MainActivity : VulcanActivity() {
    companion object {
        const val HOST_ID = 1024
        /** The live launcher activity, for the on-device check (androidTest/DeviceCheck). */
        var running: java.lang.ref.WeakReference<MainActivity>? = null
        /** Safe built-in launcher action requested via ActionShortcutActivity before hand-off to home. */
        @Volatile private var pendingShortcutAction: String? = null
        private val autoBackupWorker =
            java.util.concurrent
                .ThreadPoolExecutor(
                    1,
                    1,
                    10L,
                    java.util.concurrent.TimeUnit.SECONDS,
                    java.util.concurrent.LinkedBlockingQueue(),
                ) { r ->
                    Thread(r, "vulcan-backup").apply {
                        isDaemon = true
                        priority = Thread.NORM_PRIORITY - 1
                    }
                }
                .apply { allowCoreThreadTimeOut(true) }
        /**
         * Broadcast, LauncherApps and settings registrations ([BackgroundRegistration]): Binder calls into
         * system_server, kept off the UI thread so its lock contention can't freeze home (an ANR on 0.37.1).
         */
        private val listenWorker =
            java.util.concurrent
                .ThreadPoolExecutor(
                    1,
                    1,
                    10L,
                    java.util.concurrent.TimeUnit.SECONDS,
                    java.util.concurrent.LinkedBlockingQueue(),
                ) { r ->
                    Thread(r, "vulcan-listen").apply { isDaemon = true }
                }
                .apply { allowCoreThreadTimeOut(true) }
        private val wallpaperThread = android.os.HandlerThread("vulcan-wallpaper").apply { start() }
        private val wallpaperWorker = android.os.Handler(wallpaperThread.looper)
        @Volatile private var wallpaperZoomBroken = false
        private val wallpaperZoomMethod: java.lang.reflect.Method? by lazy {
            if (android.os.Build.VERSION.SDK_INT < 30) null
            else
                runCatching {
                    WallpaperManager::class
                        .java
                        .getMethod(
                            "setWallpaperZoomOut",
                            android.os.IBinder::class.java,
                            Float::class.javaPrimitiveType,
                        )
                }
                    .getOrNull()
        }
    }

    internal fun runWallpaperTask(task: Runnable) {
        wallpaperWorker.post(task)
    }

    override val home
        get() = this

    /**
     * A setting changed in SettingsActivity: home is built again a moment later, while settings still covers it, so
     * pressing Home doesn't wait for it (#100: ~200 ms in onStart). onStart still catches one that hasn't run yet.
     */
    var stale = false
        set(v) {
            field = v
            mainHandler.removeCallbacks(rebuildStale)
            if (v) mainHandler.postDelayed(rebuildStale, 400)
        }

    /**
     * Pending rebuild must force icon restyle (fresh `AppCache` file stats and RAM eviction) after an OEM theme event.
     */
    private var forceIconRefresh = false
    private var lastConfigThemeToken = ""

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val rebuildStale = Runnable {
        if (stale && !isDestroyed) {
            stale = false
            val force = forceIconRefresh
            forceIconRefresh = false
            rebuild(forceIcons = force)
        }
    }
    lateinit var icons: Icons
        private set

    /** Home's layout, the single source of truth: changed only through [editLayout]. */
    var pageLayout = PageLayout(emptyList(), 1, 0)
        private set

    val items: List<Item>
        get() = pageLayout.items

    lateinit var host: AppWidgetHost
        private set

    lateinit var awm: AppWidgetManager
        private set

    lateinit var launcherApps: LauncherApps
        private set

    lateinit var um: UserManager
        private set

    /** Apps, labels, icons and shortcuts. */
    lateinit var repo: AppRepo
        private set

    /** Home pages, indicator and dock: blurred while a panel is open. */
    lateinit var content: LinearLayout
        private set

    lateinit var workspace: Workspace
        private set

    lateinit var pages: List<CellLayout>
        private set

    lateinit var dock: Workspace
        private set

    lateinit var dockPages: List<CellLayout>
        private set

    lateinit var dockBox: LinearLayout
        private set

    lateinit var indicator: Indicator
        private set

    /** Search bar sitting directly in pagesBox (top/bottom or landscape dock search), faded with chrome in overview. */
    var homeSearchBar: View? = null
        private set

    /** Optional swipe-up arrow strip above the dock, faded with chrome in overview. */
    var homeArrowStrip: View? = null
        private set

    /** Where a tap or double tap is home's (not an item's): the pages, the dock and the strips between them. */
    var homeTaps = listOf<View>()
        private set

    private var _drawer: Drawer? = null
    /** Home's window insets as last applied (ui/Insets.kt), for a drawer built after them. */
    private var lastInsets: dev.vulcanlauncher.ui.SystemInsets? = null

    /** The drawer if already built for the current home, or null while home hasn't needed it yet. */
    val drawerOrNull: Drawer?
        get() = _drawer

    /** Lazily built on first open/pull/settings access so cold start skips constructing ~25 hidden drawer views. */
    val drawer: Drawer
        get() = _drawer ?: ensureDrawer()

    private fun ensureDrawer(): Drawer {
        _drawer?.let {
            return it
        }
        val d = Drawer(this)
        _drawer = d
        if (hasRoot && ::content.isInitialized) {
            // Sit above content and any opaque solid bar overlays, but below dropBar and overlays.
            val dropIdx = root.indexOfChild(drag.dropBar)
            val idx =
                if (dropIdx >= 0) dropIdx
                else root.indexOfChild(content).let { if (it >= 0) it + 1 else root.childCount }
            root.addView(d.root, idx.coerceAtMost(root.childCount))
            lastInsets?.let(d::applyInsets)
        }
        return d
    }

    /** What is open over home: the folder window, desktop previews, resize frame or Now page, and a menu. */
    val overlays = OverlayHost(this)
    val overlay
        get() = overlays.panel

    val views = HashMap<Item, View>()
    val viewItems = HashMap<View, Item>()
    val folderFx = FolderFx(this)
    val homeMenus = HomeMenus(this)
    val layoutLock = LayoutLock(this)

    /** The other app's screen home waits on (a widget's setup, a picker), kept in data across a process death. */
    override val handOffs =
        HandOffs(
            read = { store.data.getString(HAND_OFF, null) },
            write = { v ->
                dev.vulcanlauncher.home.persistHandOff(
                    v,
                    syncWrite = { encoded ->
                        // Deliberate main-thread sync commit so the record survives a process kill right after
                        // launching the other app (#297).
                        val policy = android.os.StrictMode.allowThreadDiskWrites()
                        try {
                            store.edit(sync = true) { data.putString(HAND_OFF, encoded) }
                        } finally {
                            android.os.StrictMode.setThreadPolicy(policy)
                        }
                    },
                    asyncWrite = { next ->
                        store.edit { if (next == null) data.remove(HAND_OFF) else data.putString(HAND_OFF, next) }
                    },
                    onSyncFailure = { e -> android.util.Log.w("Vulcan", "hand-off not saved", e) },
                )
            },
            ended = ::handedBack,
        )
    val drag = DragController(this)
    val barHidden
        get() = chrome.barHidden

    val widgetFlow = WidgetFlow(this)
    val iconViews = ArrayList<IconView>()
    /** Gets the gallery picker's image for the open edit dialog, which a restart closes (see [restarted]). */
    private var onPickedImage: ((Uri) -> Unit)? = null

    /**
     * Opens the document picker for the welcome's [key] (the hand-off's payload); the file comes back in [handedBack].
     */
    fun pickDocument(key: String) {
        handOffs.launch(
            this,
            REQ_DOC,
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
            key,
        )
    }

    /** Opens the gallery picker; [onPicked] gets the image. */
    fun pickImage(onPicked: (Uri) -> Unit) {
        onPickedImage = onPicked
        handOffs.launch(
            this,
            REQ_ICON,
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),
        )
    }

    /** Adds a page that isn't in the layout: the extra ones a drag shows. [detachPage] takes it away. */
    fun attachPage(p: CellLayout) {
        pages = pages + p
        workspace.addView(p)
    }

    fun detachPage(p: CellLayout) {
        pages = pages - p
        workspace.removeView(p)
    }

    fun toggleBar() = chrome.toggleBar()

    internal val viewsReady
        get() =
            hasRoot &&
                ::content.isInitialized &&
                ::dockBox.isInitialized &&
                ::dock.isInitialized &&
                ::indicator.isInitialized &&
                ::workspace.isInitialized

    /** Subgrid factor of the grid, set when home is built (onCreate, [rebuild]). */
    var sub = 1
        private set

    val accent
        get() = m3.primary

    val locked
        get() = layoutLock.locked

    /** True when the dock sits vertically on the right edge (landscape phones, or tablets when set to side, #347). */
    val landscape
        get() =
            dev.vulcanlauncher.model.dockOnSide(
                resources.configuration.orientation,
                resources.configuration.smallestScreenWidthDp,
                looks.str("dockLandscape"),
            )

    /** Housing, card and glass docks float above the bottom edge instead of running under the navigation bar. */
    val floatingDock
        get() = looks.dockBg().floats

    val depth = Depth(this)
    val chrome = HomeChrome(this)
    val nowAhead = NowAhead(this)
    val glance = Glance(this)
    val badges = Badges(this)
    /** Notifications come in bursts (a busy chat): the glance line and the Now page follow once the burst settles. */
    private var notifyQueued = false
    private val notified = Runnable {
        notifyQueued = false
        if (!isDestroyed) {
            glance.update()
            if (overlay?.kind == OverlayKind.NOW) refreshNowMedia() else nowAhead.prepare()
        }
    }

    /**
     * Whether widget [id] should stay in saved state. Android removes an uninstalled app's widgets from the host
     * (`host.appWidgetIds`), while keeping IDs whose provider is transiently unavailable (paused/locked profile,
     * disabled app, update window, unmounted media, post-resume race). Never permanently delete an ID the host still
     * owns (#172).
     */
    fun widgetAlive(id: Int, hostIds: Set<Int>? = null): Boolean {
        if (id <= 0) return false
        if (hostIds != null && id !in hostIds) return false
        if (runCatching { awm.getAppWidgetInfo(id) }.getOrNull() != null) return true
        val owned = hostIds ?: runCatching { host.appWidgetIds.toSet() }.getOrNull()
        return owned == null || id in owned
    }

    /** [pkg] was removed for [user]: also gone while the widget service, told separately, still has its provider. */
    private fun widgetLeft(id: Int, pkg: String, user: UserHandle, hostIds: Set<Int>? = null) =
        !widgetAlive(id, hostIds) ||
            runCatching { awm.getAppWidgetInfo(id) }
                .getOrNull()
                .let { it != null && it.provider.packageName == pkg && it.profile == user }

    private val sweepWidgets = Runnable {
        if (!isDestroyed && store.layoutReadable)
            runCatching { host.appWidgetIds.toSet() }
                .onFailure { android.util.Log.w("Vulcan", "can't list widget IDs", it) }
                .getOrNull()
                ?.let { ids ->
                    // An ID with no widget bound to it (a pin before 0.36 accepted without binding) draws nothing and
                    // only holds its cells.
                    val live = { id: Int -> widgetAlive(id, ids) }
                    val kept = keepWidgets(items, live)
                    if (kept != items) {
                        cutTouch()
                        editLayout(automatic = true) { l -> l.copy(items = keepWidgets(l.items, live)) }
                    }
                    val cards = nowCards()
                    val keptCards = cards.filter { !it.isWidget || live(it.widgetId) }
                    if (keptCards.size != cards.size) saveNowCards(keptCards)
                    val searchId = widgetFlow.searchBarWidgetId
                    if (searchId > 0 && !live(searchId)) {
                        store.edit { data.remove(dev.vulcanlauncher.home.SEARCH_WIDGET_ID) }
                        rebuild()
                    }
                    // Widget IDs no item holds (the process died mid-flow, a pin failed, an undo bar was cut short)
                    // still get updates from their providers: free them.
                    val held = widgetFlow.heldWidgetIds() + listOfNotNull(PinActivity.pendingWidgetId(store))
                    ids.filter { it !in held }.forEach(widgetFlow::dropWidget)
                }
    }
    /** Where the last touch went down, in window coordinates; menus opened by a long-press appear there. */
    val lastDown = PointF()

    /** A picker's result reached a launcher that was restarted meanwhile, so what it was for is gone. */
    private fun restarted() = toast(S.s.picker_restarted)

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(applicationContext)
        stashShortcutAction(intent)
        layoutLock.restore(savedInstanceState)
        if (handOffToHome()) return
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            // Debug builds only: log main-thread disk and network access, and leaked activities and registrations.
            android.os.StrictMode.setThreadPolicy(
                android.os.StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build(),
            )
            android.os.StrictMode.setVmPolicy(
                android.os.StrictMode.VmPolicy.Builder()
                    .detectActivityLeaks()
                    .detectLeakedRegistrationObjects()
                    .detectLeakedClosableObjects()
                    .penaltyLog()
                    .build(),
            )
        }
        running = java.lang.ref.WeakReference(this)
        // The application's LauncherApps, not this activity's: the system keeps its listener binder (and so its
        // context)
        // alive after unregisterCallback, which leaked every recreated activity (~20 MB each).
        launcherApps = applicationContext.getSystemService(LauncherApps::class.java)
        um = getSystemService(UserManager::class.java)
        // Overlap PackageManagerService getActivityList Binder IPC with Store/Looks/widget host initialization.
        val prefetchedApps = AppRepo.prefetchApps(launcherApps, um)
        store = Store(this)
        // Clean up old sent backups (not freshly shared ones) and any leftover incoming opens from a prior process.
        val app = applicationContext
        autoBackupWorker.execute {
            runCatching { BackupProvider.clearStale(app) }
            runCatching { EntryActivity.clearStaleOnStart(app) }
        }
        repo = AppRepo(this, store, launcherApps, um)
        looks = Looks(this)
        looks.adoptDefaults(upgrade = !store.isNew)
        store.adoptPages() // an install from before 0.16 has just had its page count written to looks
        markWelcome()
        awm = AppWidgetManager.getInstance(this)
        host =
            object : AppWidgetHost(this, HOST_ID) {
                override fun onCreateView(context: Context, id: Int, info: AppWidgetProviderInfo?) =
                    WidgetHostView(context)
            }
        repo.onDateIconsChanged = {
            if (!isDestroyed) {
                cutTouch()
                drawerOrNull?.invalidate()
                render()
            }
        }
        build(savedInstanceState?.getInt("page", -1)?.takeIf { it >= 0 }, prefetchedApps, deferOffscreen = true)
        // Cold-start HOME intent may carry a gesture-nav close contract; answer it once laid out (#86).
        takeCloseContract(intent)?.let { c -> afterLayout(root) { answerClose(c) } }
        // A recreate (a rotation, a dark-mode switch) puts back the drawer that was open.
        savedInstanceState?.getBundle("drawer")?.let { if (!welcoming) drawer.restore(it) }
        // On the window, once: it outlives every root a rebuild puts in it, and coverDock reads the current views.
        window.decorView.viewTreeObserver.addOnGlobalLayoutListener(coverDockListener)
        // A widget whose ID is gone (its app uninstalled while Vulcan wasn't running) has no view, but would hold its
        // cells. Deferred past the first frame so cold start skips the AppWidgetService binder round-trip and JSON
        // parse of Now cards. Not tied to home's lifetime so an early rebuild can't drop it.
        mainHandler.postDelayed(sweepWidgets, 500L)
        BadgeService.onChange = { pkgs ->
            runOnUiThread {
                if (pkgs.isNotEmpty()) {
                    badges.update(pkgs)
                    drawerOrNull?.refreshBadges()
                }
                // Also with no badge change: a player whose channel shows no dot still changes the glance line. Not
                // pushed
                // back by each one: a download's progress, posted several times a second, would hold the line still.
                if (!notifyQueued) {
                    notifyQueued = true
                    mainHandler.postDelayed(notified, 500)
                }
            }
        }
        // Defer broadcast and LauncherApps callback Binder registrations past frame 1 on decorView (which outlives
        // any root swap if first onResume triggers rebuild()).
        window.decorView.post {
            registerListeners()
            // Just imported: put the widgets back (not when a restore was already under way and this is its restart).
            // While the welcome shows, its widgets step starts this instead, after saying what Android will ask.
            if (!isDestroyed && handOffs.current == null && !widgetFlow.settingUp && !welcoming)
                widgetFlow.restoreNextWidget()
        }
    }

    /** [registerListeners]'s receivers, LauncherApps callback and settings observers, registered off the UI thread. */
    private val listening = dev.vulcanlauncher.home.BackgroundRegistration(listenWorker)
    private var alloyObserverRegistered = false

    private val alloyObserver =
        object : android.database.ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                if (looks.iconPack == dev.vulcanlauncher.icons.ALLOY_PKG && !isDestroyed) {
                    stale = true
                    if (hasWindowFocus()) {
                        mainHandler.removeCallbacks(rebuildStale)
                        mainHandler.post(rebuildStale)
                    }
                }
            }
        }

    private fun ensureAlloyObserver() {
        if (alloyObserverRegistered || isDestroyed) return
        if (packageManager.resolveContentProvider(dev.vulcanlauncher.icons.ALLOY_ICONS_AUTHORITY, 0) == null) return
        runCatching {
            contentResolver.registerContentObserver(dev.vulcanlauncher.icons.alloyIconsInfoUri(), false, alloyObserver)
            alloyObserverRegistered = true
        }
    }

    private fun stashShortcutAction(i: Intent?): String? {
        if (i?.action != ActionShortcutActivity.ACTION_RUN) return null
        val code = i.getStringExtra(ActionShortcutActivity.EXTRA_ACTION)?.takeIf { it in ACTIONS && it != "none" }
        if (code != null) pendingShortcutAction = code
        return code
    }

    /**
     * Fallback package broadcast receiver when running inside a secondary/private user profile where
     * LauncherApps.Callback may be suppressed.
     */
    private val packageFallbackReceiver =
        object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (isDestroyed) return
                val pkg = i.data?.schemeSpecificPart?.takeIf { it.isNotEmpty() } ?: return
                val user = android.os.Process.myUserHandle()
                when (i.action) {
                    Intent.ACTION_PACKAGE_ADDED ->
                        if (!i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) appsCallback.onPackageAdded(pkg, user)
                    Intent.ACTION_PACKAGE_REMOVED ->
                        if (!i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) appsCallback.onPackageRemoved(pkg, user)
                    Intent.ACTION_PACKAGE_CHANGED,
                    Intent.ACTION_PACKAGE_REPLACED -> appsCallback.onPackageChanged(pkg, user)
                }
            }
        }

    private val themeSettingsObserver =
        object : android.database.ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                if (isDestroyed) return
                forceIconRefresh = true
                stale = true
                if (resumed) {
                    mainHandler.removeCallbacks(rebuildStale)
                    mainHandler.post(rebuildStale)
                }
            }
        }

    /** AOSP RRO overlay changes (`android.intent.action.OVERLAY_CHANGED` with `package:<target>` URI). */
    private val overlayReceiver =
        object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (isDestroyed) return
                val pkg = i.data?.schemeSpecificPart.orEmpty()
                if (pkg.isEmpty() || pkg == "android" || pkg == packageName || pkg == looks.iconPack) {
                    forceIconRefresh = true
                    stale = true
                    if (resumed) {
                        mainHandler.removeCallbacks(rebuildStale)
                        mainHandler.post(rebuildStale)
                    }
                } else {
                    cutTouch()
                    repo.loadApps(listOf(pkg))
                    drawerOrNull?.invalidate()
                    render()
                }
            }
        }

    /** Uptime of the last accepted external OEM theme broadcast, to rate-limit bursts/spoofed floods. */
    private var lastThemeBroadcast = 0L

    private val themeReceiver =
        object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (isDestroyed) return
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastThemeBroadcast < 2000L) return
                val action = i.action
                val samsung = android.os.Build.MANUFACTURER.equals("samsung", ignoreCase = true)
                when {
                    action == ACTION_SAMSUNG_THEME_APPLY -> {
                        if (!samsung) return
                        forceIconRefresh = true
                        stale = true
                    }
                    isOpaqueOemThemeBroadcast(action, android.os.Build.MANUFACTURER) -> {
                        repo.clearDiskIcons()
                        forceIconRefresh = true
                        stale = true
                    }
                    else -> return
                }
                lastThemeBroadcast = now
                if (resumed) {
                    mainHandler.removeCallbacks(rebuildStale)
                    mainHandler.post(rebuildStale)
                }
            }
        }

    /**
     * Registers home's receivers, LauncherApps callback and settings observers, once, off the UI thread
     * ([addListeners]).
     */
    private fun registerListeners() {
        if (isDestroyed) return
        if (listening.start(register = ::addListeners, undo = ::removeListeners)) ensureAlloyObserver()
    }

    /**
     * Whether home runs in a secondary or private user, where LauncherApps callbacks may not come and package
     * broadcasts stand in for them.
     */
    private val inOtherUser
        get() = android.os.Process.myUserHandle().hashCode() != 0

    /**
     * [registerListeners]'s work, on [listenWorker]: every call here is a Binder call into system_server. Receivers and
     * observers still run on the UI thread (a receiver registered with no scheduler runs on the main thread; the
     * observers and the LauncherApps callback get [mainHandler]).
     */
    @SuppressLint(
        "UnspecifiedRegisterReceiverFlag",
    ) // API 33+ passes RECEIVER_EXPORTED / RECEIVER_NOT_EXPORTED; older APIs have no flags overload.
    private fun addListeners() {
        // With no handler, LauncherApps posts to the calling thread's looper, which this worker hasn't got.
        launcherApps.registerCallback(appsCallback, mainHandler)
        val dateFilter =
            android.content.IntentFilter(Intent.ACTION_DATE_CHANGED).apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(dateReceiver, dateFilter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(dateReceiver, dateFilter)
        // 34 and later report every kind of profile; before that only the work profile's own broadcasts exist.
        // PROFILE_AVAILABLE and _UNAVAILABLE exist from 35, not 34: asked for from 34, Android 14 heard of no pause or
        // resume at all. ACCESSIBLE / UNLOCKED: the profile's storage is open, so it answers shortcut queries again
        // (#103).
        val profileFilter =
            android.content.IntentFilter().apply {
                (if (android.os.Build.VERSION.SDK_INT >= 35)
                        listOf(
                            Intent.ACTION_PROFILE_ADDED,
                            Intent.ACTION_PROFILE_REMOVED,
                            Intent.ACTION_PROFILE_AVAILABLE,
                            Intent.ACTION_PROFILE_UNAVAILABLE,
                            Intent.ACTION_PROFILE_ACCESSIBLE,
                        )
                    else
                        listOf(
                            Intent.ACTION_MANAGED_PROFILE_ADDED,
                            Intent.ACTION_MANAGED_PROFILE_REMOVED,
                            Intent.ACTION_MANAGED_PROFILE_AVAILABLE,
                            Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE,
                            Intent.ACTION_MANAGED_PROFILE_UNLOCKED,
                        ))
                    .forEach(::addAction)
            }
        if (android.os.Build.VERSION.SDK_INT >= 33)
            registerReceiver(profileReceiver, profileFilter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(profileReceiver, profileFilter)
        // AOSP RRO overlay changes carry a `package:<target>` data URI, so they need their own IntentFilter.
        val overlayFilter = android.content.IntentFilter(ACTION_OVERLAY_CHANGED).apply { addDataScheme("package") }
        if (android.os.Build.VERSION.SDK_INT >= 33)
            registerReceiver(overlayReceiver, overlayFilter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(overlayReceiver, overlayFilter)
        // OEM theme broadcasts (Samsung ThemeCenter's THEME_APPLY, MIUI/Huawei/ColorOS) come from system theme apps,
        // so Android 14+ requires RECEIVER_EXPORTED to deliver them (#270).
        val themeFilter =
            android.content.IntentFilter(ACTION_SAMSUNG_THEME_APPLY).apply {
                OPAQUE_OEM_THEME_ACTIONS.forEach(::addAction)
            }
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(themeReceiver, themeFilter, RECEIVER_EXPORTED)
        else registerReceiver(themeReceiver, themeFilter)
        val screenOffFilter = android.content.IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (android.os.Build.VERSION.SDK_INT >= 33)
            registerReceiver(screenOffReceiver, screenOffFilter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(screenOffReceiver, screenOffFilter)
        if (inOtherUser) {
            val pkgFilter =
                android.content.IntentFilter().apply {
                    addAction(Intent.ACTION_PACKAGE_ADDED)
                    addAction(Intent.ACTION_PACKAGE_REMOVED)
                    addAction(Intent.ACTION_PACKAGE_CHANGED)
                    addAction(Intent.ACTION_PACKAGE_REPLACED)
                    addDataScheme("package")
                }
            if (android.os.Build.VERSION.SDK_INT >= 33)
                registerReceiver(packageFallbackReceiver, pkgFilter, RECEIVER_NOT_EXPORTED)
            else registerReceiver(packageFallbackReceiver, pkgFilter)
        }
        val cr = contentResolver
        for (uri in
            listOf(
                Settings.System.getUriFor(SAMSUNG_APPICON_THEME_KEY),
                Settings.Global.getUriFor(SAMSUNG_COLORTHEME_APP_ICON_KEY),
                Settings.System.getUriFor(SAMSUNG_COLORTHEME_APP_ICON_KEY),
                Settings.Secure.getUriFor(AOSP_THEME_CUSTOMIZATION_KEY),
            )) {
            if (uri == null) continue
            runCatching { cr.registerContentObserver(uri, false, themeSettingsObserver) }
        }
    }

    /**
     * Undoes [addListeners]: from [onDestroy] once it has finished, or on [listenWorker] if home was destroyed while it
     * ran. Each step stands alone, so one that was never registered doesn't skip the rest.
     */
    private fun removeListeners() {
        runCatching { launcherApps.unregisterCallback(appsCallback) }
        runCatching { unregisterReceiver(dateReceiver) }
        runCatching { unregisterReceiver(profileReceiver) }
        runCatching { unregisterReceiver(overlayReceiver) }
        runCatching { unregisterReceiver(themeReceiver) }
        runCatching { unregisterReceiver(screenOffReceiver) }
        if (inOtherUser) runCatching { unregisterReceiver(packageFallbackReceiver) }
        runCatching { contentResolver.unregisterContentObserver(themeSettingsObserver) }
    }

    private val screenOffReceiver =
        object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!viewsReady || isDestroyed) return
                cutTouch()
                overlays.closeAll()
                drawerOrNull?.hide(animate = false)
                if (::workspace.isInitialized && workspace.current != pageLayout.defaultPage) {
                    workspace.snapTo(pageLayout.defaultPage, animate = false)
                }
            }
        }

    private var builtOrientation = Configuration.ORIENTATION_UNDEFINED
    private var builtLandscape = false
    private var builtScreenW = 0
    private var builtScreenH = 0
    private var builtSw = 0
    private var builtUiMode = 0
    private var builtDensity = 0
    private var builtFontScale = 0f
    private var builtLayoutDir = View.LAYOUT_DIRECTION_LTR
    private val rebuildConfig = Runnable {
        if (!viewsReady || isDestroyed) return@Runnable
        val drawerState = drawerOrNull?.takeIf { it.visible }?.let { Bundle().also(it::save).getBundle("drawer") }
        rebuild(keepWidgets = true)
        drawerState?.let { if (!welcoming) drawer.restore(it) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!viewsReady || isDestroyed) return
        val newLandscape =
            dev.vulcanlauncher.model.dockOnSide(
                newConfig.orientation,
                newConfig.smallestScreenWidthDp,
                looks.str("dockLandscape"),
            )
        val structural =
            newLandscape != builtLandscape ||
                newConfig.orientation != builtOrientation ||
                newConfig.uiMode != builtUiMode ||
                newConfig.densityDpi != builtDensity ||
                newConfig.fontScale != builtFontScale ||
                newConfig.layoutDirection != builtLayoutDir ||
                configThemeToken(newConfig.toString()) != lastConfigThemeToken
        val resized =
            newConfig.screenWidthDp != builtScreenW ||
                newConfig.screenHeightDp != builtScreenH ||
                newConfig.smallestScreenWidthDp != builtSw
        mainHandler.removeCallbacks(rebuildConfig)
        if (structural) {
            rebuildConfig.run()
        } else if (resized) {
            // Coalesce live multi-window / freeform resize callbacks so dragging a window border does not tear down
            // and rebuild home on every frame (#184).
            mainHandler.postDelayed(rebuildConfig, 180L)
        }
    }

    /**
     * Applies changed settings by building home again in this window, as Launcher3 does for a grid change
     * (onIdpChanged). recreate() tears the window down, and on older Android versions the wallpaper or a blank frame
     * showed in between. Settings changed in SettingsActivity only mark home [stale]; it's built once, before it shows
     * again.
     */
    fun rebuild(forceIcons: Boolean = false, keepWidgets: Boolean = false) {
        registerListeners()
        val page = workspace.current
        val pendingImport = welcome?.pendingImport
        teardown(keepWidgets = keepWidgets)
        build(page, forceIcons = forceIcons)
        if (pendingImport != null) showImport(pendingImport)
        if (dialogs.any { it.isShowing }) dialogScrim(true)
    }

    /** Home's lifetime: [rebuild] ends one. See [later] and [afterLayout]. */
    val lifetime = Lifetime()

    /**
     * Ends this home before it's built again. Everything below belongs to the old views, and none of it is shown again:
     * what's open closes (its closed callback runs), the drag and depth stop, and work scheduled against it ([later],
     * [afterLayout], bound animators) does nothing from here on.
     */
    private fun teardown(keepWidgets: Boolean = false) {
        mainHandler.removeCallbacks(rebuildConfig)
        cutTouch()
        activeSnackbar?.invoke()
        activeSnackbar = null
        overlays.closeAll()
        folderFx.clearOpenFolder()
        drag.reset()
        // Its open or close animator would go on writing the new home's alpha until it ended.
        drawerOrNull?.hide(animate = false)
        _drawer = null
        lastInsets = null
        renderer.reset()
        depth.reset()
        chrome.reset()
        badges.clear()
        nowAhead.clear()
        if (!keepWidgets) widgetFlow.keepViews(emptySet()) // build() reloads the apps, which drops the cached icons
        lifetime.end()
    }

    /** [block] after [delayMs], unless home is rebuilt first; cancel with [cancelLater]. */
    fun later(delayMs: Long = 0, block: () -> Unit): Runnable =
        lifetime.bind(block).let { Runnable(it) }.also { mainHandler.postDelayed(it, delayMs) }

    fun cancelLater(r: Runnable?) {
        r?.let(mainHandler::removeCallbacks)
    }

    /**
     * [block] once [v] is laid out: now if it is and nothing asked for a new layout, else after the next layout pass,
     * before its first frame. Unless home is rebuilt first: then its listener goes too.
     */
    fun afterLayout(v: View, block: () -> Unit) {
        if (v.isLaidOut && !v.isLayoutRequested) {
            block()
            return
        }
        val alive = lifetime.token()
        // The window's observer once attached, which outlives the view: the listener must remove itself.
        val observer = v.viewTreeObserver
        observer.addOnGlobalLayoutListener(
            object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    (if (observer.isAlive) observer else v.viewTreeObserver).removeOnGlobalLayoutListener(this)
                    if (alive() && !isDestroyed) block()
                }
            },
        )
    }

    private var loadedRevision = -1L

    /** Everything the settings shape: palette, icons, layout and the views. At creation, and again in [rebuild]. */
    @Suppress("DEPRECATION")
    /** Keeps [IconView]'s hidden work-profile badge serials in sync with [Looks] + [Spaces] (#338). */
    private fun syncHiddenProfileBadges() {
        dev.vulcanlauncher.icons.hiddenProfileBadgeSerials =
            if (looks.on("workBadge")) emptySet() else repo.spaces.work.mapTo(HashSet()) { repo.serial(it) }
    }

    private fun build(
        initialPage: Int? = null,
        prefetchedApps: java.util.concurrent.Future<dev.vulcanlauncher.model.AppRepo.PrefetchedApps>? = null,
        deferOffscreen: Boolean = false,
        forceIcons: Boolean = false,
    ) {
        loadItems(prefetchedApps, forceIcons = forceIcons)
        resources.configuration.let { cfg ->
            builtOrientation = cfg.orientation
            builtLandscape = landscape
            builtScreenW = cfg.screenWidthDp
            builtScreenH = cfg.screenHeightDp
            builtSw = cfg.smallestScreenWidthDp
            builtUiMode = cfg.uiMode
            builtDensity = cfg.densityDpi
            builtFontScale = cfg.fontScale
            builtLayoutDir = cfg.layoutDirection
        }
        syncHiddenProfileBadges()
        val startPage = (initialPage ?: pageLayout.defaultPage).coerceIn(0, pageLayout.pages - 1)
        val startDock = defaultDockPage()
        // Warm only the visible start page and selected dock icons (reversed so worker and forward render() don't
        // collide on the same first items, plus folder previews) while window styling and views build (~8 ms).
        val visibleApps = ArrayList<App>()
        val seenVisible = HashSet<String>()
        for (item in items) {
            if (item.page != startPage && !(isDock(item.page) && dockIndex(item.page) == startDock)) continue
            when {
                item.folder && item.icon.isEmpty() -> {
                    val limit = minOf(dev.vulcanlauncher.home.MAX_FOLDER_PREVIEW, item.children.size)
                    for (i in 0 until limit) {
                        val c = item.children[i]
                        if (c.isApp && c.icon.isEmpty())
                            repo.app(c)?.let { if (seenVisible.add(it.key)) visibleApps += it }
                    }
                }
                item.folder && item.icon == "first" -> {
                    val c = item.children.firstOrNull()
                    if (c != null && c.isApp && c.icon.isEmpty())
                        repo.app(c)?.let { if (seenVisible.add(it.key)) visibleApps += it }
                }
                item.isApp && item.icon.isEmpty() ->
                    repo.app(item)?.let { if (seenVisible.add(it.key)) visibleApps += it }
            }
        }
        visibleApps.reverse()
        if (visibleApps.isNotEmpty()) repo.prefetchIcons(visibleApps)
        styleWindow()

        val gesture = { g: String -> homeMenus.perform(looks.str("g_$g")) }
        pages = List(pageLayout.pages) { drag.newPage(it) }
        // A colour of its own draws the whole indicator in it; else it's the labels' with the accent for this page.
        val own = looks.str("indicatorColor").takeIf { it != "system" }?.let { looks.color("indicatorColor") }
        indicator =
            Indicator(
                this,
                pageLayout.pages,
                looks.str("indicator"),
                own ?: looks.color("labelColor"),
                own ?: m3.signal,
                align = looks.str("indicatorAlign"),
            )
        workspace =
            Workspace(this).apply {
                paddingOf(looks.str("pageMargin")).let { (x, t, b) ->
                    marginX = (x * dp).toInt()
                    marginTop = (t * dp).toInt()
                    marginBottom = (b * dp).toInt()
                }
                pages.forEach { addView(it) }
                onGesture = gesture
                effect = looks.str("scrollEffect")
                infinite = looks.on("infiniteScroll")
                onScroll = {
                    // Initial layout on a non-zero startPage scrolls straight to workspace.current; only flush on real
                    // movement away from the landing page so frame 1 keeps off-screen items deferred.
                    if (it != workspace.current.toFloat()) flushDeferredRender()
                    chrome.pagesMoved()
                    val last = (workspace.childCount - 1).coerceAtLeast(0)
                    val wrapping = workspace.infinite && last > 0 && (it < 0f || it > last)
                    if (wrapping) {
                        // Keep the active dot on an endpoint while the wallpaper moves across its full range.
                        val position = if (it < 0f) -it * last else (last + 1 - it) * last
                        indicator.position = if (position > last / 2f) last.toFloat() else 0f
                        wallpaperScroll(position)
                    } else {
                        indicator.position = it
                        wallpaperScroll(it)
                        clockPage(it)
                    }
                }
                snapTo(startPage, animate = false)
            }
        val search = looks.str("searchBar")
        buildDock(gesture, search)
        val homePages = buildPagesBox(search, dockLabelDp())
        val pagesBox = homePages.box
        val arrowStrip = homePages.arrow
        homeArrowStrip = arrowStrip
        homeSearchBar = homePages.searchBar
        homeTaps = listOfNotNull(workspace, dock, indicator, arrowStrip)
        content =
            if (!landscape) pagesBox
            else
                LinearLayout(this).apply {
                    addView(pagesBox, LinearLayout.LayoutParams(0, -1, 1f))
                    addView(
                        dockBox,
                        LinearLayout.LayoutParams(-2, -1).apply {
                            if (floatingDock)
                                setMargins((4 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt())
                        },
                    )
                }
        content.forceHasOverlappingRendering(
            false,
        ) // faded as the drawer opens: no full-screen offscreen buffer (see Drawer.root)
        _drawer = null
        lastInsets = null
        // Likewise swipe right on the first page pulls the Now page in under the finger.
        if (looks.str("g_swipeRight") == "now") workspace.onEdgePull = ::pullNow
        drag.dropBar = buildDropBar()
        root = homeRoot()
        setContentView(root)
        render(deferOffscreen = deferOffscreen)
        // Arriving on a page counts as a move: with auto-hide on, the indicator says which page you're on, then fades.
        chrome.pagesMoved()
        showWelcome()
    }

    /** Rebinds home/dock/folder items whose app swapped its dynamic `<activity-alias>` (#187, #200). */
    fun rebindLayoutAliases(): Boolean {
        if (loadedRevision != Store.layoutRevision.get()) reloadItems()
        val (rebound, changed) = rebindItems(items, repo::resolveKey)
        if (!changed) return false
        editLayout(redraw = false, automatic = true) { it.copy(items = rebound) }
        return true
    }

    /** Refreshes a package whose alias swapped before `onPackageChanged` arrived (#200). */
    fun refreshSwappedPackage(pkg: String) {
        cutTouch()
        repo.loadApps(listOf(pkg))
        rebindLayoutAliases()
        drawerOrNull?.invalidate()
        render()
    }

    /** The stored items, fitted to the grid the settings give. */
    private fun loadItems(
        prefetchedApps: java.util.concurrent.Future<dev.vulcanlauncher.model.AppRepo.PrefetchedApps>? = null,
        forceIcons: Boolean = false,
    ) {
        sub = looks.sub
        lastConfigThemeToken = configThemeToken(resources.configuration.toString())
        recolor()
        icons = Icons(this, looks, isNight = night)
        repo.restyle(icons, force = forceIcons)
        if (
            looks.iconPack == dev.vulcanlauncher.icons.ALLOY_PKG ||
                looks.nightIconPack == dev.vulcanlauncher.icons.ALLOY_PKG
        )
            ensureAlloyObserver()
        repo.night = night
        applyOrientation()
        repo.loadApps(prefetched = prefetchedApps)
        if (looks.str("searchBar") == "off" && widgetFlow.searchBarWidgetId > 0) {
            widgetFlow.setSearchBarWidget(-1)
        }
        // Items of apps uninstalled while the launcher wasn't running (no callback came) would hold their cells unseen.
        var next =
            fit(
                if (store.isNew) PageLayout(defaultLayout(), 1, 0)
                else
                    store.load(sub).let {
                        it.copy(items = rebindItems(removeApps(it.items, repo::uninstalled), repo::resolveKey).first)
                    },
            )
        // Before 0.24 the clock was a strip fixed above the first page ("glance"); now it's an item on the first free
        // row.
        if (looks.raw("glance") == "on") {
            firstFreeSpot(
                    next.items.filter { !isDock(it.page) },
                    next.pages,
                    looks.cols * sub,
                    looks.rows * sub,
                    looks.cols * sub,
                    sub,
                )
                ?.let {
                    looks["glance"] = "item"
                    next = next.copy(items = next.items + it.copy(action = "clock"))
                }
        }
        editLayout(redraw = false, automatic = true) { next }
    }

    /** Transparent system bars, home drawn behind them and into the notch. */
    @Suppress("DEPRECATION")
    private fun styleWindow() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        // No grey scrim behind three-button navigation, and a hidden status bar gives its space (notch included) to
        // home.
        // After decorView: installing the decor resets these from the theme.
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        if (android.os.Build.VERSION.SDK_INT >= 28)
            window.attributes =
                window.attributes.apply {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        }
        chrome.initBar(looks.str("statusBar") == "hide")
        depth.applySystemBarAppearance(force = true)
    }

    /** The dock's pages and the box around them, with its background and its search bar. */
    private fun buildDock(gesture: (String) -> Unit, search: String) {
        dockPages =
            List(looks.dockPages) {
                CellLayout(this, looks.dockCols, 1, -1 - it, landscape).apply {
                    setOnDragListener(drag.dropListener(this))
                    held = {
                        items.filter { it !in views }
                    } // as home pages: an app that's missing for now keeps its cell
                }
            }
        val (dockPadX, dockPadY) = dockPaddingOf(looks.str("dockPadding"))
        dock =
            Workspace(this).apply {
                dockPages.forEach { addView(it) }
                marginX = (dockPadX * dp).toInt()
                marginTop = (dockPadY * dp).toInt()
                marginBottom = (dockPadY * dp).toInt()
                infinite = looks.on("dockInfinite") && looks.dockPages > 1
                snapTo(defaultDockPage(), animate = false)
                onGesture = gesture
                onScroll = { if (it != dock.current.toFloat()) flushDeferredRender() }
            }
        dockBox =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (looks.dockOn) View.VISIBLE else View.GONE
                // Landscape: the dock is a column down the right edge; its search bar moves under the pages.
                if (search == "dockAbove" && !landscape) addView(searchBar())
                val labels = dockLabelDp()
                addView(
                    dock,
                    if (landscape) LinearLayout.LayoutParams(((dockIconDp() + 28 + 2 * dockPadX) * dp).toInt(), -1)
                    else LinearLayout.LayoutParams(-1, ((dockIconDp() + 28 + labels + 2 * dockPadY) * dp).toInt()),
                )
                if (search == "dockBelow" && !landscape) addView(searchBar())
                val bg = looks.dockBg()
                // Glass: a light frost that's a little brighter at the top, with a hairline edge; on Samsung it really
                // blurs the wallpaper behind it.
                // Housing: an Appliance body standing off the wallpaper, a pill in the housing colour (or the chosen
                // one)
                // with a recessed channel that the icons sit in.
                if (bg == DockBg.HOUSING) {
                    val c = themed("dockColor", m3.surface)
                    val hasSearchInDock = !landscape && (search == "dockAbove" || search == "dockBelow")
                    val r = dockHousingRadiusDp(hasSearchInDock) * dp
                    val wellInset = (5 * dp).toInt()
                    val wellR = if (hasSearchInDock) maxOf(0f, r - wellInset) else r
                    housing(this, r, c)
                    background =
                        android.graphics.drawable
                            .LayerDrawable(
                                arrayOf(
                                    housingFace(c, r),
                                    well(wellR, blend(c, Color.BLACK, if (m3.dark) 0.3f else 0.06f)),
                                ),
                            )
                            .apply { setLayerInset(1, wellInset, wellInset, wellInset, wellInset) }
                } else if (bg == DockBg.GLASS) {
                    val c = if (looks.str("dockColor") == "system") 0xFFFFFF else looks.color("dockColor") and 0xFFFFFF
                    background =
                        GradientDrawable(
                                GradientDrawable.Orientation.TOP_BOTTOM,
                                intArrayOf(c or 0x3D000000, c or 0x24000000),
                            )
                            .apply {
                                cornerRadius = 32 * dp
                                setStroke(maxOf(1, (dp / 2).toInt()), 0x2EFFFFFF)
                            }
                    if (viewBlur) setSemBlurWithAlpha((24 * dp).toInt(), c or 0x33000000, 32 * dp)
                } else if (bg != DockBg.NONE)
                    background =
                        GradientDrawable().apply {
                            setColor(
                                themed("dockColor", m3.surfaceContainer) and
                                    0xFFFFFF or
                                    ((looks.int("dockAlpha") * 255 / 100) shl 24),
                            )
                            cornerRadius = if (bg == DockBg.RECT) 0f else 28 * dp
                        }
                if (bg.castsShadow && looks.on("dockShadow")) {
                    elevation = 8 * dp
                    outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
                }
            }
    }

    /**
     * The dock's icon size as it shows, in dp: no more than fits across one of [cols] dock cells ([fitIcon]'s air), so
     * a large size on a full dock doesn't leave the dock taller than its icons. Settings asks it for a size not saved
     * yet.
     */
    fun dockIconDp(
        size: Int = looks.iconDp("dockIconSize"),
        cols: Int = looks.dockCols,
        padX: Int = dockPaddingOf(looks.str("dockPadding")).first,
        padY: Int = dockPaddingOf(looks.str("dockPadding")).second,
    ): Int {
        val m = resources.displayMetrics
        val density = m.density.coerceAtLeast(1f)
        val floatMargin = if (floatingDock) 14f else 0f
        val avail =
            (if (landscape)
                    m.heightPixels / density - (insets.top + insets.bottom) / density - 2 * padY - 2 * floatMargin
                else m.widthPixels / density - (insets.left + insets.right) / density - 2 * padX - 2 * floatMargin)
                .coerceAtLeast(cols * 24f)
        val cell = avail / cols
        return minOf(size, (cell * 10 / 11).toInt())
    }

    /** Home, the drawer and the drop bar stacked, each kept clear of the system bars. */
    @Suppress("DEPRECATION")
    private fun homeRoot(): FrameLayout {
        // "Solid": plain views over the status and navigation bars' insets, since Android 15+ ignores window bar
        // colours
        // for an app targeting it. Under the drawer and the panels, which are added above.
        // ponytail: a navigation bar at the side (landscape, three buttons) stays see-through; paint the side insets
        // too
        // if anyone uses solid bars in landscape.
        val solid =
            if (looks.str("statusBar") == "solid")
                listOf(Gravity.TOP, Gravity.BOTTOM).map { View(this).apply { setBackgroundColor(m3.surface) } to it }
            else emptyList()
        fun padDropBar() {
            val base = drag.dropBar.paddingBottom
            val dockReserve =
                if (landscape && chrome.dockShown) dockBox.width + if (floatingDock) (14 * dp).toInt() else 0 else 0
            drag.dropBar.setPadding(insets.left + base, insets.top + base, insets.right + base + dockReserve, base)
        }
        if (landscape) {
            dockBox.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> padDropBar() }
        }
        // "Shadow" (Nova's Show shadow): a shade fading in from the top and bottom edges, under home's icons.
        val shade =
            if (looks.str("statusBar") == "shadow")
                listOf(Gravity.TOP, Gravity.BOTTOM).map { g ->
                    View(this).apply {
                        background =
                            android.graphics.drawable.GradientDrawable(
                                if (g == Gravity.TOP) android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM
                                else android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                                intArrayOf(0x66000000, 0),
                            )
                    } to g
                }
            else emptyList()
        return HomeRoot(this).apply {
            shade.forEach { (v, g) -> addView(v, FrameLayout.LayoutParams(-1, 0, g)) }
            addView(content)
            solid.forEach { (v, g) -> addView(v, FrameLayout.LayoutParams(-1, 0, g)) }
            addView(drag.dropBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            setOnApplyWindowInsetsListener { r, ins ->
                val s = r.systemInsets(ins, statusHidden = barHidden)
                val dockBehind = looks.on("dockBehindNav") && looks.dockOn
                val behind =
                    dockBehind && !floatingDock && !landscape && solid.isEmpty() && looks.str("searchBar") != "bottom"
                // The keyboard (renaming a folder) mustn't squash home: only the drawer and the folder card move for
                // it.
                content.setPadding(s.left, s.top, s.right, if (behind) 0 else s.bars)
                solid.forEach { (v, g) ->
                    v.layoutParams = v.layoutParams.apply { height = if (g == Gravity.TOP) s.top else s.bars }
                }
                shade.forEach { (v, g) ->
                    v.layoutParams =
                        v.layoutParams.apply {
                            height = if (g == Gravity.TOP) s.top + (64 * dp).toInt() else s.bars + (96 * dp).toInt()
                        }
                }
                dockBox.setPadding(0, 0, 0, if (behind) s.bars else 0)
                lastInsets = s
                drawerOrNull?.applyInsets(s)
                insets.set(s.left, s.top, s.right, s.bottom)
                welcome?.applyInsets(s.top, s.bottom)
                padDropBar()
                ins
            }
        }
    }

    /**
     * As an overlay the grid runs behind the dock: home icons under the shown dock hide so the two never draw over each
     * other, and come back when the dock is toggled off. Widgets stay, they're what the space behind is for. Layout
     * positions, not screen ones, so a shrunk page in the overview doesn't change the answer.
     */
    fun coverDock() {
        if (!viewsReady) return
        val laidOut = dockBox.isLaidOut && dock.isLaidOut && workspace.isLaidOut
        var dockTop =
            dev.vulcanlauncher.home.dockCoverTop(
                looks.on("dockOverlay"),
                landscape,
                dockBox.visibility == View.VISIBLE,
                laidOut,
                dockBox.top,
                dock.top,
            ) ?: return
        if (dockTop != Int.MAX_VALUE) {
            val search = looks.str("searchBar")
            // A search bar above the dock sits inside dockBox; cover it as part of the dock too.
            if (search == "dockAbove" || search == "dockBelow") dockTop = minOf(dockTop, dockBox.top)
        }
        for (cell in pages) for (i in 0 until cell.childCount) {
            val child = cell.getChildAt(i)
            if (child is WidgetFrame || viewItems[child]?.let { it.isWidget || it.isWidgetSlot } == true) continue
            if (dockTop == Int.MAX_VALUE || (cell.isLaidOut && child.isLaidOut)) {
                val want =
                    if (
                        dev.vulcanlauncher.home.isIconCoveredByDock(
                            workspace.top + cell.top + child.top + child.height / 2,
                            dockTop,
                        )
                    )
                        View.INVISIBLE
                    else View.VISIBLE
                if (child.visibility != want) child.visibility = want
            }
        }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        // Before lastDown moves: a new DOWN must drop a pending drag measured from the old one.
        drag.onTouch(ev)
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) lastDown.set(ev.x, ev.y)
        return super.dispatchTouchEvent(ev)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("page", workspace.current)
        // Only for a recreate: after a process death, Home lands on home, as it does when the drawer was left open.
        if (isChangingConfigurations) drawerOrNull?.save(outState)
        layoutLock.save(outState)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!::launcherApps.isInitialized) return // handed off to home in onCreate
        lifetime.end()
        repo.destroy()
        widgetFlow.close()
        widgetFlow.undoWidgetIds.clear()
        chrome.cancel()
        nowAhead.clear()
        if (window.decorView.viewTreeObserver.isAlive)
            window.decorView.viewTreeObserver.removeOnGlobalLayoutListener(coverDockListener)
        onPickedImage = null
        // Not yet registered: the queued registration is dropped, or undoes itself on its worker when it ends.
        if (listening.cancel()) removeListeners()
        if (alloyObserverRegistered) {
            alloyObserverRegistered = false
            runCatching { contentResolver.unregisterContentObserver(alloyObserver) }
        }
        appsCallback.cancel()
        // A copy left over from before Vulcan became the home app must not take the live one's badge updates away.
        if (running?.get() === this) {
            BadgeService.onChange = {}
            running = null
        }
        mainHandler.removeCallbacks(rebuildStale)
        mainHandler.removeCallbacks(rebuildConfig)
        mainHandler.removeCallbacks(notified)
        mainHandler.removeCallbacks(sweepWidgets)
        mainHandler.removeCallbacks(listenAgain)
        window.decorView.removeCallbacks(checkHomeRole)
        depth.watchWallpaper(false)
        homeMenus.torchWatch?.let {
            getSystemService(android.hardware.camera2.CameraManager::class.java).unregisterTorchCallback(it)
        }
    }

    override fun onStart() {
        super.onStart()
        if (stale) {
            stale = false
            val force = forceIconRefresh
            forceIconRefresh = false
            rebuild(forceIcons = force)
        }
        chrome.reconcile(snapAnimations = true)
        BadgeService.rebindIfDropped(this)
        // The system answers with every widget's waiting update at once; too big a reply throws, and home must still
        // open. Once more a moment later, or widgets would stay frozen until the next start. Only the live copy may
        // listen on HOST_ID so a duplicate non-live instance never hijacks callbacks (#168).
        if (running?.get() === this) {
            runCatching { host.startListening() }
                .onFailure {
                    android.util.Log.w("Vulcan", "widget host: can't start listening, retrying", it)
                    mainHandler.postDelayed(listenAgain, 1000)
                }
        }
    }

    private val listenAgain = Runnable {
        if (!isDestroyed && running?.get() === this)
            runCatching { host.startListening() }
                .onFailure { android.util.Log.w("Vulcan", "widget host: can't start listening", it) }
    }

    override fun onStop() {
        super.onStop()
        endCircle()
        // Stops the host id for the whole process: only the live copy may (see onDestroy). Guard against binder
        // failures so the rest of onStop cleanup still runs (#170).
        mainHandler.removeCallbacks(listenAgain)
        if (running?.get() === this) {
            runCatching { host.stopListening() }
                .onFailure { android.util.Log.w("Vulcan", "widget host: can't stop listening", it) }
        }
        drawerOrNull?.let { d ->
            if (d.closeOnStop || d.closing) {
                d.closeOnStop = false
                d.hide(animate = false)
            }
        }
        if ((overlay?.view as? NowPanel)?.isClosing == true) closeOverlay(animate = false)
        layoutLock.leftHome(rotating = isChangingConfigurations)
        depth.watchWallpaper(false)
        chrome.leftHome()
        chrome.reconcile(snapAnimations = true)
        // An ordinary app switch keeps every icon, the icon pack and the drawer as they are, so coming back and opening
        // the drawer decodes nothing (#218); the Now page is built afresh on resume anyway. Eviction waits for
        // onTrimMemory(TRIM_MEMORY_BACKGROUND).
        nowAhead.clear()
        // Daily automatic backup, kept privately on the device and offered in Backup & restore.
        // Once a day (not on every stop) so a reset or bad change can't overwrite the last good copy straight away.
        // Runs off the UI thread so disk reads, writes and fsync never stall onStop.
        val s = store
        autoBackupWorker.execute {
            // The age is checked under the lock the write takes, so a restore or reset meanwhile can't slip between.
            runCatching { s.rotateAutoBackup(olderThan = 24 * 3600_000L) }
                .onFailure { android.util.Log.w("Vulcan", "automatic backup failed", it) }
            s.copyAutoBackupsToFolder() // only when the folder's copies are the older ones
        }
    }

    /**
     * Cleanup when Android signals real memory pressure (`TRIM_MEMORY_BACKGROUND`, legacy `TRIM_MEMORY_COMPLETE`):
     * release the retained bitmaps and hidden views. Let Android schedule collection.
     */
    private fun trimForPressure(complete: Boolean) {
        repo.evictAllIcons()
        if (::icons.isInitialized) icons.trim(all = complete || activeCount == 0)
        nowAhead.clear()
        dev.vulcanlauncher.icons.IconImage.clearShadows()
        dev.vulcanlauncher.icons.clearProfileCaches()
        badges.clear()
        drawerOrNull?.let { it.trimMemory(releaseViews = !it.visible) }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!::repo.isInitialized) return // handed off to home in onCreate
        when {
            level >= TRIM_MEMORY_BACKGROUND -> trimForPressure(complete = level >= TRIM_MEMORY_COMPLETE)
            // Every app switch: nothing to drop, see onStop (#218).
            level >= TRIM_MEMORY_UI_HIDDEN -> Unit
            // Android 8–13 foreground pressure (not delivered on API 34+).
            level >= TRIM_MEMORY_RUNNING_CRITICAL -> {
                repo.evictAllIcons()
                if (::icons.isInitialized && activeCount == 0) icons.dropPacks()
                dev.vulcanlauncher.icons.IconImage.clearShadows()
                dev.vulcanlauncher.icons.clearProfileCaches()
                badges.clear()
                nowAhead.clear()
            }
            level >= TRIM_MEMORY_RUNNING_LOW -> {
                if (::icons.isInitialized && activeCount == 0) icons.dropPacks()
                nowAhead.clear()
            }
        }
    }

    /** Between onResume and onPause: home is what the user sees. */
    @Volatile
    var resumed = false
        private set

    private var coldResumed = false

    private val checkHomeRole = Runnable {
        if (!isDestroyed) (root as? HomeRoot)?.checkDefaultHome()
    }

    override fun onResume() {
        super.onResume()
        val firstResume = !coldResumed
        coldResumed = true
        resumed = true
        chrome.backHome()
        endCircle()
        // A copy opened from another launcher before Vulcan became the default one.
        if (handOffToHome()) return
        handOffs.expire() // after onActivityResult, which a restarted home gets before this
        updateLocation()
        val iconsStale = iconThemeChanged()
        if (themeChanged() || iconsStale) {
            forceIconRefresh = false
            rebuild(forceIcons = iconsStale)
        } else if (!firstResume && icons.samsungThemePark) {
            repo.checkThemeParkChanged { if (!isDestroyed) rebuild(forceIcons = true) }
        }
        refreshWelcome()
        setClockHidden(true)
        depth.watchWallpaper(true)
        glance.update()
        window.decorView.removeCallbacks(checkHomeRole)
        window.decorView.post(checkHomeRole)
        // PinActivity may have added an item while we were in the background or recreating; skip only when the stored
        // layout revision hasn't changed since we last loaded or saved it.
        if (loadedRevision != Store.layoutRevision.get()) reloadItems()
        // Shortcuts restored before Vulcan was the default home app: pinned now that it is, and drawn with their icons.
        if (store.data.getBoolean(REPIN_SHORTCUTS, false)) {
            repinShortcuts()
            if (!store.data.getBoolean(REPIN_SHORTCUTS, false)) render()
        }
        // Calendar, media and the apps' launch counts may have changed while away; not while the page is open.
        if (overlay?.kind != OverlayKind.NOW) nowAhead.prepare()
        chrome.reconcile(snapAnimations = true)
        depth.applySystemBarAppearance(force = true)
        // Re-sync system/IME insets after returning from another app so stale keyboard padding never lingers (#363).
        if (viewsReady) window.decorView.requestApplyInsets()
        // Every resume, not only the first: a restyle or memory pressure may have emptied the cache since. Last, so a
        // rebuild above can't drop it with the views it replaced.
        afterLayout(root) { repo.warm { resumed } }
        // Settings or search asked for from outside: App info, icon shortcuts, backups, QS tile, Assistant or text
        // share.
        EntryActivity.take()?.let { showSettings(it.page, opened = it.name, openedFile = it.file) }
        EntryActivity.takeSearch()?.let { req ->
            if (!welcoming) {
                if (req.query.isNotEmpty()) drawer.searchFor(req.query) else drawer.show(true)
            }
        }
        pendingShortcutAction
            ?.also { pendingShortcutAction = null }
            ?.let { action ->
                if (!welcoming && viewsReady)
                    later {
                        if (!isDestroyed && !welcoming) {
                            cutTouch()
                            homeMenus.perform(action)
                        }
                    }
            }
    }

    /**
     * True when any system or OEM icon theme input changed since [icons] was built: Samsung Theme Park / Galaxy Themes
     * / Color Palette app icons, AOSP `theme_customization_overlay_packages`, Monet colours (even when Vulcan's own UI
     * accent isn't `"system"`), adaptive-icon mask, or boot-lifetime `assetsSeq`/`themeSeq` (#270).
     */
    private fun iconThemeChanged(): Boolean {
        if (!::icons.isInitialized) return false
        if (systemIconTheme(this) != icons.systemTheme) return true
        if (configThemeToken(resources.configuration.toString()) != lastConfigThemeToken) return true
        if (
            wallpaperColorsDirty &&
                (looks.on("themedIcons") || looks.iconPack.isNotEmpty() || samsungColorThemeAppIcons(this))
        )
            return true
        return false
    }

    /** Takes [items] from the store, where PinActivity may have added something meanwhile ([editLayout] reads it). */
    private fun reloadItems() {
        editLayout(automatic = true) { it }
    }

    /**
     * Started outside the home task (another launcher's icon, Settings → Open, `am start -n`) while Vulcan is the
     * default home: hands over to the home copy and finishes, so only one activity ever edits the layout. Two copies
     * each saved their own [items], and the one in the background overwrote the other's changes.
     */
    private fun handOffToHome(): Boolean {
        if (intent.hasCategory(Intent.CATEGORY_HOME)) return false
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        if (
            packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName !=
                packageName
        )
            return false
        // Task removed first: on Android 11 this singleTask copy otherwise took the home intent itself and then
        // finished, leaving the previous app in front.
        finishAndRemoveTask()
        startActivity(home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        setClockHidden(false)
        cutTouch()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!viewsReady) return
        if (!hasFocus) cutTouch(cancelDrag = false)
        else {
            chrome.reconcile(snapAnimations = true)
            depth.applySystemBarAppearance(force = true)
            window.decorView.requestApplyInsets()
            // The first build scrolls to its page before the window has a token, so that offset was dropped, and a
            // home that never scrolls (one page) sent none until something rebuilt it: the wallpaper sat wherever it
            // was left (#253). Here rather than on attach: Android passes on only what a window on screen sends.
            wallpaperScroll(workspace.current.toFloat())
        }
    }

    /** The page home last came to rest on, so "Hide the clock on the default page" switches once per page. */
    private var clockPage = -1

    private fun clockPage(position: Float) {
        val page = position.toInt()
        if (page.toFloat() != position || page == clockPage) return
        clockPage = page
        if (resumed && looks.str("hideClock") == "page") setClockHidden(true, page)
    }

    /** Persisted, so a launcher killed while showing (no onPause) still puts the clock back on its next start. */
    private var addedClock: Boolean
        get() = looks.raw("clockHiddenByUs") == "1"
        set(v) {
            looks["clockHiddenByUs"] = if (v) "1" else "0"
        }

    /**
     * "Hide clock": hides the status-bar clock while the home screen is showing. Needs WRITE_SECURE_SETTINGS (granted
     * over adb).
     */
    private fun setClockHidden(hide: Boolean, page: Int = if (viewsReady) workspace.current else -1) {
        val mode = looks.str("hideClock")
        if (mode == "off" && !addedClock) return
        if (!granted(android.Manifest.permission.WRITE_SECURE_SETTINGS)) return
        // Only our own "clock" token is added or removed; the rest of the system's list is left exactly as it was.
        val list =
            Settings.Secure.getString(contentResolver, "icon_blacklist")
                .orEmpty()
                .split(",")
                .filter { it.isNotBlank() }
                .toMutableList()
        // "page": only while the default page shows ([clockPage] calls this again as home settles on a page).
        // Android 17 ignores icon_blacklist's "clock" token; stop adding it there while still removing any leftover.
        val want =
            hide &&
                android.os.Build.VERSION.SDK_INT < 37 &&
                (mode == "on" || mode == "page" && page == pageLayout.defaultPage.coerceAtMost(pageLayout.pages - 1))
        if (want && "clock" !in list) {
            list += "clock"
            addedClock = true
        } else if (!want && addedClock) {
            list.remove("clock")
            addedClock = false
        } else return
        runCatching { Settings.Secure.putString(contentResolver, "icon_blacklist", list.joinToString(",")) }
            .onFailure { android.util.Log.w("Vulcan", "hide clock: can't write icon_blacklist", it) }
    }

    /** For sunset-to-sunrise night mode: the last location Android already knows. No new fix is requested. */
    @SuppressLint("MissingPermission")
    private fun updateLocation() {
        if (looks.nightMode() != NightMode.SUN || !granted(android.Manifest.permission.ACCESS_COARSE_LOCATION)) return
        val lm = getSystemService(android.location.LocationManager::class.java)
        val loc =
            lm.getProviders(true)
                .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time } ?: return
        val lat = loc.latitude.toString()
        val lon = loc.longitude.toString()
        if (looks.raw("lat") != lat) looks["lat"] = lat
        if (looks.raw("lon") != lon) looks["lon"] = lon
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // The Now page asked: fill its card in place. rebuild() would close the page and reload every home widget.
        if (requestCode == REQ_PERMISSION) {
            if (overlay?.kind == OverlayKind.NOW) reopenNow() else rebuild()
        }
    }

    /** Sends a query to the chosen search engine (in the browser) or to the default web search app. */
    fun webSearch(q: String) {
        val url = searchUrl(looks.str("searchEngine"), q)
        val intent =
            if (url != null) Intent(Intent.ACTION_VIEW, Uri.parse(url))
            else Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, q)
        runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { toast(S.s.no_web_search_app) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Preserve CATEGORY_HOME once this activity owns the home task: EntryActivity and action shortcuts deliver
        // non-HOME intents here, and dropping CATEGORY_HOME would make handOffToHome() kill and restart home.
        if (this.intent?.hasCategory(Intent.CATEGORY_HOME) != true || intent.hasCategory(Intent.CATEGORY_HOME)) {
            setIntent(intent)
        }
        if (!viewsReady) {
            takeCloseContract(intent)
            return // handed off to home in onCreate; Android 11 still delivers that home intent here
        }
        stashShortcutAction(intent)?.let { code ->
            pendingShortcutAction = null
            if (!welcoming) {
                cutTouch()
                homeMenus.perform(code)
            }
            return
        }
        // Without focus an app was in front: coming home only closes what was open, the action is for a second press.
        val onHome = hasWindowFocus()
        // Swiping home from an app: the system may ask where that app's icon is, to shrink the app into it. First, as
        // it only steers toward an answer that comes while its window animation still runs.
        if (!onHome) takeCloseContract(intent)?.let(::answerClose)
        cutTouch()
        // Home leaves pickers and dialogs too (#99: the icon pack grid kept it), at once: their slide-outs, one per
        // open
        // dialog, ran while the activity paused and resumed under them, and stuttered (#100).
        dialogs.toList().forEach {
            it.window?.setWindowAnimations(0)
            it.dismiss()
        }
        when {
            // The welcome (or an import's review) covers home: a panel opened now would sit over it, and Back would
            // step the hidden welcome.
            welcoming -> {}
            // A search asked for from outside (tile, assistant, shared text) opens the drawer in onResume: only close
            // what would sit over it.
            EntryActivity.hasPendingSearch() -> {
                if (homeMenus.menu != null) homeMenus.closeMenu()
                if (overlay != null) closeOverlay()
            }
            // Home returns to the workspace in one step. Only Back peels off a single layer.
            intent.hasCategory(Intent.CATEGORY_HOME) &&
                (overlay != null || homeMenus.menu != null || drawerOrNull?.visible == true) -> {
                if (drawerOrNull?.visible == true) {
                    overlays.closeAll()
                    drawerOrNull?.hide()
                } else if (overlay != null) closeOverlay() else homeMenus.closeMenu()
            }
            homeMenus.menu != null -> homeMenus.closeMenu()
            overlay != null -> closeOverlay()
            drawerOrNull?.visible == true -> drawerOrNull?.hide()
            onHome -> {
                val action = looks.str("homeButton")
                val main = pageLayout.defaultPage.coerceAtMost(pageLayout.pages - 1)
                val dockDefault = defaultDockPage()
                val offHome = workspace.current != main
                // A dock that isn't showing (Toggle dock flips the setting) isn't seen to move: it doesn't take the
                // press.
                val offDock = chrome.dockShown && looks.dockPages > 1 && dock.current != dockDefault
                if (looks.on("homeFirst") && (offHome || offDock)) goDefaultPages() else homeMenus.perform(action)
            }
        }
        chrome.reconcile()
    }

    /** A keyboard's Menu key on home: a press opens the home menu, held it runs Long-press Menu. */
    private fun menuKey(keyCode: Int) =
        keyCode == KeyEvent.KEYCODE_MENU && viewsReady && !welcoming && overlay == null && drawerOrNull?.visible != true

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!menuKey(keyCode)) return super.onKeyDown(keyCode, event)
        event.startTracking()
        return true
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        if (!menuKey(keyCode)) return super.onKeyLongPress(keyCode, event)
        cutTouch()
        homeMenus.closeMenu()
        homeMenus.perform(looks.str("longMenu"))
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        // The up after a long press is marked FLAG_CANCELED_LONG_PRESS, which isCanceled doesn't report.
        val press = event.isTracking && !event.isCanceled && event.flags and KeyEvent.FLAG_CANCELED_LONG_PRESS == 0
        if (!menuKey(keyCode) || !press) return super.onKeyUp(keyCode, event)
        cutTouch()
        if (homeMenus.menu != null) homeMenus.closeMenu()
        else homeMenus.homeMenu(android.graphics.Rect(root.width / 2, root.height / 2, root.width / 2, root.height / 2))
        return true
    }

    /** 0-based default dock page, clamped to the current dock page count (#203). */
    fun defaultDockPage(): Int =
        store.data.getInt(dev.vulcanlauncher.model.DEFAULT_DOCK_PAGE, 0).coerceIn(0, maxOf(0, looks.dockPages - 1))

    /** Snaps both the home workspace and multi-page dock back to their default pages (#203). */
    fun goDefaultPages() {
        val main = pageLayout.defaultPage.coerceAtMost(pageLayout.pages - 1)
        workspace.snapTo(main)
        if (chrome.dockShown && looks.dockPages > 1) dock.snapTo(defaultDockPage())
    }

    /**
     * HOME or BACK with a finger still down: that touch and any drag end first, so what they close stays closed and a
     * dragged icon goes back instead of landing where HOME took the page. A rebuild does the same in [teardown].
     */
    internal fun cutTouch(cancelDrag: Boolean = true) {
        if (viewsReady) (root as? HomeRoot)?.cutTouch()
        drag.cancelPending()
        if (cancelDrag && drag.dragging && viewsReady) root.cancelDragAndDrop()
    }

    override fun handleBack() {
        cutTouch()
        when {
            welcoming -> welcomeBack()
            homeMenus.menu != null -> homeMenus.closeMenu()
            overlay != null -> overlay?.onBack()
            drawerOrNull?.visible == true -> drawerOrNull?.hide()
            else -> {
                val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                val isDefault =
                    packageManager
                        .resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
                        ?.activityInfo
                        ?.packageName == packageName
                if (!isDefault) finish()
            }
        }
    }

    fun fit(l: PageLayout) =
        l.copy(
            items =
                fitItems(
                    l.items,
                    l.pages,
                    looks.cols * sub,
                    looks.rows * sub,
                    looks.dockCols,
                    looks.dockPages,
                    sub,
                    overlapOk = true,
                ),
        )

    /**
     * The one way home's layout changes: [edit] turns it into the next, which is checked ([checked]), stored in one
     * write, then home is built again if the page count changed or redrawn if only the items did. [redraw] false: the
     * caller puts the views right itself. Returns the layout now.
     *
     * [automatic]: a tidy nobody asked for (the load on start, a package change). While home shows a stand-in for a
     * stored layout it can't read ([Store.layoutReadable]), that changes home only; the first edit the user makes is
     * the one that saves the stand-in over the stored text.
     */
    fun editLayout(redraw: Boolean = true, automatic: Boolean = false, edit: (PageLayout) -> PageLayout): PageLayout {
        val was = pageLayout
        val next = store.edit {
            // Another activity (PinActivity, a restore) wrote since home last read it: the edit applies to what is
            // stored now, never to the copy held here.
            val base = if (loadedRevision != Store.layoutRevision.get()) fit(store.load(sub)) else was
            val n = edit(base).checked()
            val saves = n != base && savesNow(automatic, store::layoutReadable)
            if (saves) saveLayout(n, sub)
            // Under the lock, so nobody writes between: the commit bumps the revision once, for this save.
            loadedRevision = Store.layoutRevision.get() + if (saves) 1 else 0
            n
        }
        if (next == was) return was
        pageLayout = next
        if (redraw) {
            if (next.pages != was.pages) rebuild(keepWidgets = true) else if (next.items != was.items) renderEdit()
        }
        return next
    }

    /** [editLayout] of the items alone. */
    fun editItems(redraw: Boolean = true, edit: (MutableList<Item>) -> Unit) =
        editLayout(redraw) { it.copy(items = it.items.toMutableList().apply(edit)) }

    /** Puts [item] in place of the one at [i], saves and redraws. */
    fun replace(i: Int, item: Item) = editItems { it[i] = item }

    private val appsCallback =
        object : LauncherApps.Callback() {
            // Both write the layout: start from the stored one, which PinActivity may have changed while we were in the
            // background.
            override fun onPackageAdded(pkg: String, user: UserHandle) {
                cutTouch()
                widgetFlow.invalidateProviderCache()
                reloadItems()
                reload(listOf(pkg))
                // Personal profile only: never leak Private Space or Work installs onto the public home screen.
                // Not twice: a second MainActivity, or an app that was removed and came back, already has its icon.
                if (looks.on("autoAdd") && store.layoutReadable && user == android.os.Process.myUserHandle()) {
                    val acts = repo.activities(pkg, user)
                    val primary =
                        packageManager.getLaunchIntentForPackage(pkg)?.component?.className?.let { mainCls ->
                            acts.firstOrNull { it.cls == mainCls }
                        } ?: acts.firstOrNull()
                    if (
                        primary != null &&
                            items.none { i ->
                                (i.children + i).any { it.pkg == primary.pkg && it.user == primary.serial }
                            }
                    )
                        addToHome(primary, quiet = true)
                }
            }

            // Uninstalled (an update is onPackageChanged): its icons go too, or they'd hold their cells invisibly.
            // Free every removed widget ID from the host immediately so neither IDs nor cached views leak (#2, #175).
            override fun onPackageRemoved(pkg: String, user: UserHandle) {
                cutTouch()
                widgetFlow.invalidateProviderCache()
                reloadItems()
                val droppedWidgets = HashSet<Int>()
                val hostIds = runCatching { host.appWidgetIds.toSet() }.getOrNull()
                val isGone = { id: Int -> widgetLeft(id, pkg, user, hostIds) }
                editLayout(redraw = false, automatic = true) { l ->
                    val before = l.items.flatMapTo(HashSet()) { it.widgetIds }
                    val nextItems = keepWidgets(removePackage(l.items, pkg, repo.serial(user))) { !isGone(it) }
                    val after = nextItems.flatMapTo(HashSet()) { it.widgetIds }
                    droppedWidgets += (before - after)
                    l.copy(items = nextItems)
                }
                // Its shortcuts kept in the app drawer go with it, as home's do (#243).
                val gone = repo.serial(user)
                store
                    .drawerShortcuts()
                    .takeIf { list -> list.any { it.pkg == pkg && it.user == gone } }
                    ?.let { list ->
                        store.saveDrawerShortcuts(list.filterNot { it.pkg == pkg && it.user == gone })
                    }
                val cards = nowCards()
                val keptCards = cards.filter { card ->
                    if (!card.isWidget || !isGone(card.widgetId)) true
                    else {
                        droppedWidgets += card.widgetIds
                        false
                    }
                }
                if (keptCards.size != cards.size) saveNowCards(keptCards)
                widgetFlow.undoWidgetIds.filter(isGone).forEach { id ->
                    widgetFlow.undoWidgetIds.remove(id)
                    droppedWidgets += id
                }
                // The widget replacing the search bar went with it: Vulcan's bar comes back.
                widgetFlow.searchBarWidgetId.let { id ->
                    if (id > 0 && isGone(id)) {
                        droppedWidgets -= id // setSearchBarWidget drops it
                        widgetFlow.setSearchBarWidget(-1)
                    }
                }
                droppedWidgets.forEach(widgetFlow::dropWidget)
                reload(listOf(pkg))
            }

            // An update or a component switched on or off (including disabling an app): only clear the search widget
            // when the host actually dropped it; a disabled app keeps its widget ID so re-enabling restores it (#173).
            override fun onPackageChanged(pkg: String, user: UserHandle) {
                widgetFlow.searchBarWidgetId.let { id ->
                    if (id > 0 && !widgetAlive(id)) widgetFlow.setSearchBarWidget(-1)
                }
                reload(listOf(pkg), homeOnly = true)
            }

            // A profile paused or resumed, or a volume coming and going: the same apps, still drawn from the same
            // APKs, so only their greying moves. Passing them as icon changes dropped every one of them from the icon
            // cache (RAM and disk), so each pause and resume re-decoded a whole work profile, and every drawer folder
            // preview holding one of its apps, over and over (#336, as suspend/unsuspend #205).
            override fun onPackagesAvailable(pkgs: Array<out String>, user: UserHandle, replacing: Boolean) =
                reload(pkgs.asList(), homeOnly = true, iconsChanged = replacing)

            override fun onPackagesUnavailable(pkgs: Array<out String>, user: UserHandle, replacing: Boolean) =
                reload(pkgs.asList(), homeOnly = true, iconsChanged = false)

            override fun onPackagesSuspended(pkgs: Array<out String>, user: UserHandle) =
                reload(pkgs.asList(), homeOnly = true, iconsChanged = false)

            override fun onPackagesUnsuspended(pkgs: Array<out String>, user: UserHandle) =
                reload(pkgs.asList(), homeOnly = true, iconsChanged = false)

            // Apps republish their shortcuts often (messaging apps on every message): redraw only for one pinned on
            // home or kept in the app drawer (#243).
            override fun onShortcutsChanged(pkg: String, shortcuts: MutableList<ShortcutInfo>, user: UserHandle) {
                val s = repo.serial(user)
                val homeHit =
                    (items + items.flatMap { it.children }).any { it.isShortcut && it.pkg == pkg && it.user == s }
                val drawerHit = store.drawerShortcuts().any { it.isShortcut && it.pkg == pkg && it.user == s }
                if (homeHit) reload(emptyList())
                if (drawerHit) {
                    repo.changed()
                    drawerOrNull?.invalidate()
                }
            }

            /**
             * Changes come in storms (the Play Store updating 40 apps, an SD card mounting, a chat republishing
             * shortcuts): the apps are listed and home is drawn once for all that came within 100 ms, not once each.
             */
            private val changed = HashSet<String>()
            private val stateOnly = HashSet<String>()
            private var redraw = false
            private var queued = false
            private val reloadNow = Runnable {
                queued = false
                if (isDestroyed) return@Runnable
                val iconPkgs = changed.toList().also { changed.clear() }
                val statePkgs = stateOnly.toList().also { stateOnly.clear() }
                // The icon pack itself was updated, removed or put back: build home again, as after choosing it, so
                // every icon re-resolves against the pack as it is now (its version is part of Icons.signature) instead
                // of the map parsed from the old one, which is otherwise held until memory pressure.
                if (looks.iconPack.let { it.isNotEmpty() && it in iconPkgs }) stale = true
                if (samsungAppIconThemePackage(this@MainActivity).let { it.isNotEmpty() && it in iconPkgs }) {
                    forceIconRefresh = true
                    stale = true
                }
                val allPkgs = if (statePkgs.isEmpty()) iconPkgs else iconPkgs + statePkgs
                val widgetIdsToCheck =
                    if (allPkgs.isEmpty()) emptySet()
                    else
                        LinkedHashSet<Int>().apply {
                            items.forEach { addAll(it.widgetIds) }
                            nowCards().forEach { addAll(it.widgetIds) }
                            widgetFlow.searchBarWidgetId.takeIf { it > 0 }?.let(::add)
                        }
                // Check widget providers both before and after invalidating the provider cache so both disables
                // (info just became null) and updates/re-enables (info just came back) refresh cached views (#1).
                val affectedWidgets =
                    if (widgetIdsToCheck.isEmpty()) emptySet()
                    else {
                        val before = widgetIdsToCheck.filterTo(HashSet()) { widgetFlow.providerPkg(it) in allPkgs }
                        widgetFlow.invalidateProviderCache()
                        val after = widgetIdsToCheck.filterTo(HashSet()) { widgetFlow.providerPkg(it) in allPkgs }
                        before + after
                    }
                if (allPkgs.isNotEmpty() && widgetIdsToCheck.isEmpty()) widgetFlow.invalidateProviderCache()
                val searchWidgetAffected = widgetFlow.searchBarWidgetId.let { it > 0 && it in affectedWidgets }
                val nowWidgetAffected =
                    affectedWidgets.isNotEmpty() && nowCards().any { c -> c.widgetIds.any { it in affectedWidgets } }
                if (nowWidgetAffected) nowAhead.clear()
                if (affectedWidgets.isNotEmpty() && iconPkgs.isNotEmpty()) {
                    widgetFlow.keepViews(widgetFlow.heldWidgetIds() - affectedWidgets)
                }
                var homeAffected =
                    redraw ||
                        affectedWidgets.isNotEmpty() ||
                        (items + items.flatMap { it.children }).any {
                            it.pkg in allPkgs ||
                                customIconTarget(it.icon) in iconPkgs ||
                                customIconTarget(it.nightIcon) in iconPkgs
                        }
                if (homeAffected) cutTouch()
                if (allPkgs.isNotEmpty()) {
                    // Suspend/unsuspend only flips FLAG_SUSPENDED; passing iconPkgs (empty for state-only batches)
                    // avoids evicting cached icons or re-scanning date-icon metadata on Focus-mode toggles (#205).
                    repo.loadApps(iconPkgs)
                    if (rebindLayoutAliases()) {
                        if (!homeAffected) cutTouch()
                        homeAffected = true
                    }
                    drawerOrNull?.invalidate()
                }
                if (searchWidgetAffected && viewsReady) {
                    rebuild(keepWidgets = true)
                } else if (homeAffected) {
                    render()
                    if (nowWidgetAffected && overlay?.kind == OverlayKind.NOW) reopenNow()
                }
                redraw = false
            }

            private fun reload(pkgs: List<String>, homeOnly: Boolean = false, iconsChanged: Boolean = true) {
                if (iconsChanged) changed += pkgs else stateOnly += pkgs
                if (!homeOnly) redraw = true
                // Not pushed back by each new change: a steady stream still redraws every 100 ms.
                if (!queued) {
                    queued = true
                    mainHandler.postDelayed(reloadNow, 100)
                }
            }

            fun cancel() {
                mainHandler.removeCallbacks(reloadNow)
                queued = false
            }
        }

    /** Midnight or a clock/time-zone change: date icons redraw with the new day/zone. */
    private val dateReceiver =
        object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) {
                repo.changed() // the date is a model input (the Now page's day), with or without dated icons
                val dated = repo.datedPackages
                if (dated.isEmpty()) return
                cutTouch()
                repo.loadApps(dated)
                drawerOrNull?.invalidate()
                render()
            }
        }

    /** Private Space (or a work profile) locked, unlocked, paused or resumed. */
    private val coverDockListener = android.view.ViewTreeObserver.OnGlobalLayoutListener { coverDock() }

    private val profileReceiver =
        object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) {
                cutTouch()
                widgetFlow.invalidateProviderCache()
                repo.loadApps()
                syncHiddenProfileBadges()
                drawerOrNull?.invalidate()
                render()
                mainHandler.removeCallbacks(sweepWidgets)
                mainHandler.postDelayed(sweepWidgets, 500L)
            }
        }

    fun launches() = store.launches()

    /** Gesture and home button actions, the ones settings hold. */
    fun settingActions() = LOOKS.filter { it.action }.map { looks[it] }

    /**
     * Pins exactly the shortcuts of [pkg] that home, the app drawer or an action uses (plus [also], about to be), so
     * removed ones are released.
     */
    // ponytail: runs when a shortcut is picked, placed or removed, not when a gesture is cleared, so that one stays
    // pinned until the next sync
    fun syncPins(pkg: String, user: Long, also: String? = null) {
        val ids =
            pinsByApp(items, settingActions(), store.drawerShortcuts())[pkg to user].orEmpty() + listOfNotNull(also)
        // A profile that's gone: userOf would fall back to the personal one, and pinning there unpins that app's own
        // shortcuts.
        val u = um.getUserForSerialNumber(user) ?: return
        runCatching { launcherApps.pinShortcuts(pkg, ids.distinct(), u) }
            .onFailure { android.util.Log.w("Vulcan", "can't pin shortcuts of $pkg", it) }
    }

    // ---- Home screen ----

    fun style(surface: String): IconStyle {
        val size =
            if (surface == "dock") dockIconDp()
            else looks.iconDp(if (surface == "") "iconSize" else "${surface}IconSize")
        val labels = looks.str(if (surface == "") "labels" else "${surface}Labels") != "off"
        return IconStyle(
            (size * dp).toInt(),
            labels,
            // The dock's labels setting holds its size: "on" is the home screen's.
            looks.labelSize(if (surface == "dock") "dockLabels" else "${surface}LabelSize"),
            looks.color("labelColor"),
            looks.on("labelShadow"),
            looks.on("iconShadow"),
            font = looks.str("labelFont"),
            lines = looks.int("labelLines"),
            exactSize = looks.on("exactIconSize"),
            swipeHints = surface != "drawer" && looks.on("iconSwipeHints"),
        )
    }

    /** The height the dock's labels take, in dp: 22 at the default 12 sp, more or less as their size. */
    private fun dockLabelDp() =
        if (looks.str("dockLabels") == "off") 0 else Math.round(22 * looks.labelSize("dockLabels") / 12)

    fun badgeStyle() =
        BadgeStyle(
            looks.badgeMode(),
            looks.str("badgePos"),
            when (looks.str("badgeSize")) {
                "small" -> 0.8f
                "large" -> 1.3f
                else -> 1f
            },
            looks.color("badgeColor"),
            looks.str("badgeShape"),
            fromIcon = looks.str("badgeColor") == "match",
        )

    private val renderer = HomeRenderer(this)

    fun render(deferOffscreen: Boolean = false) = renderer.render(deferOffscreen)

    internal fun refreshAccessibility() = renderer.refreshAccessibility()

    internal fun renderEdit() = renderer.edited()

    fun flushDeferredRender() = renderer.flush()

    /**
     * Label and icon for any non-widget item, or null when its app is gone. An app or activity Android still has but
     * Vulcan can't open (turned off, say) comes greyed, so it doesn't hold its cell unseen (#173); [orUnavailable]
     * false leaves those out too, as an import does. In night mode an item's [Item.nightIcon] stands in for its icon.
     */
    fun resolve(item: Item, orUnavailable: Boolean = true): Pair<CharSequence, Drawable>? =
        face(if (night && item.nightIcon.isNotEmpty()) item.copy(icon = item.nightIcon) else item, orUnavailable)

    private fun face(item: Item, orUnavailable: Boolean): Pair<CharSequence, Drawable>? =
        when {
            item.folder ->
                item.label to
                    ((if (item.icon == "first") item.children.firstOrNull()?.let { resolve(it)?.second }
                    else icons.custom(item.icon)) ?: folderIcon(item.children))
            // The settings shortcut wears the app icon, so it takes the app's short name; "Launcher settings" didn't
            // fit.
            item.isAction ->
                item.label.ifEmpty {
                    if (item.action == "settings") getString(S.s.app_name) else actionName(item.action, repo::appLabel)
                } to
                    (icons.custom(item.icon)
                        ?: if (item.action == "settings")
                            icons.shaped("settings") { packageManager.getApplicationIcon(applicationInfo) }
                        else
                            icons.action(
                                m3.primaryContainer,
                                m3.onPrimaryContainer,
                                when {
                                    item.action.startsWith("page:") -> "carousel"
                                    item.action.startsWith("app:") -> "apps"
                                    item.action.startsWith("url:") -> "globe"
                                    item.action.startsWith(LEGACY_INTENT) -> "link"
                                    item.action.startsWith(URI_ACTION) -> "bolt"
                                    else -> ACTION_SYMBOLS[item.action] ?: "bolt"
                                },
                            ))
            item.isShortcut -> {
                val u = repo.userOfOrNull(item.user)
                if ((u == null && item.user != 0L) || (u != null && repo.isProfileHidden(u))) null
                else
                    repo.pinnedShortcut(item).let { s ->
                        item.label.ifEmpty { s?.shortLabel?.toString() ?: "" } to
                            (repo.shortcutFace(item, s, item.icon) ?: packageManager.defaultActivityIcon)
                    }
            }
            item.action == "activity" ->
                runCatching { packageManager.getActivityInfo(ComponentName(item.pkg, item.cls), 0) }
                    .getOrNull()
                    ?.let {
                        item.label.ifEmpty { it.loadLabel(packageManager).toString() } to
                            (icons.custom(item.icon)
                                ?: icons.shaped("act:${item.pkg}/${item.cls}") { it.loadIcon(packageManager) })
                    } ?: unavailable(item, orUnavailable)
            else ->
                repo.app(item)?.let { a ->
                    item.label.ifEmpty { repo.label(a) } to repo.icon(a, item.icon)
                } ?: unavailable(item, orUnavailable)
        }

    private fun unavailable(item: Item, wanted: Boolean) =
        if (!wanted) null
        else repo.unavailableFace(item, item.icon)?.let { (label, icon) -> item.label.ifEmpty { label } to icon }

    fun itemView(item: Item, style: IconStyle, badge: BadgeStyle = badgeStyle()): View? {
        if (item.isWidget)
            return if (item.children.isEmpty()) widgetFlow.widgetView(item) else widgetFlow.stackView(item)
        if (item.isWidgetSlot)
            return if (item.children.isEmpty()) widgetFlow.widgetSlotView(item) else widgetFlow.stackView(item)
        if (item.isClock) return clockView()
        val (label, icon) = resolve(item) ?: return null
        fun badgeKeyOf(it: Item): String {
            val base = repo.badgeKey(it.pkg, it.user)
            return if (it.isShortcut && base.isNotEmpty()) "$base/${it.shortcutId}" else base
        }
        val key =
            if (item.folder)
                item.children.mapNotNull { badgeKeyOf(it).takeIf(String::isNotEmpty) }.distinct().joinToString("|")
            else badgeKeyOf(item)
        return IconView(this, label, icon, style, badge, key, showProfile = !item.folder).apply {
            if (item.folder)
                contentDescription =
                    if (label.isEmpty()) getString(S.s.folder) else getString(S.s.a11y_folder_item, label)
            setOnClickListener { open(item, it) }
            onSwipe =
                when {
                    item.folder && folderSwipeOpens(item.swipe, looks.on("folderSwipe")) -> {
                        { openFolder(item) }
                    }
                    item.folder && item.swipe == "first" -> {
                        { item.children.firstOrNull()?.let { open(it, this) } }
                    }
                    // A folder's "none" only opts out of Swipe to open; like an app with no action, the swipe goes to
                    // home (#71).
                    item.swipe.isNotEmpty() && item.swipe != "none" -> {
                        { homeMenus.perform(item.swipe) }
                    }
                    else -> null
                }
            onSwipeDown =
                when {
                    item.folder && item.swipeDown == "folder" -> {
                        { openFolder(item) }
                    }
                    item.folder && item.swipeDown == "first" -> {
                        { item.children.firstOrNull()?.let { open(it, this) } }
                    }
                    item.swipeDown.isNotEmpty() && item.swipeDown != "none" -> {
                        { homeMenus.perform(item.swipeDown) }
                    }
                    else -> null
                }
            iconViews += this
        }
    }

    /**
     * Directional TalkBack move actions for a home or dock item: steps one cell (or dock slot) in the chosen direction,
     * swapping with a same-sized occupant or moving into a free cell and announcing the new position.
     */
    internal fun accessibleMoveDirs(item: Item): Map<Int, () -> Boolean> {
        val dockItem = isDock(item.page)
        val cols = if (dockItem) looks.dockCols else looks.cols * sub
        val rows = if (dockItem) 1 else looks.rows * sub
        val step = if (dockItem) 1 else sub
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val dxLeft = if (rtl) step else -step
        val dxRight = if (rtl) -step else step
        fun canStep(dx: Int, dy: Int): Boolean {
            val nx = item.x + dx
            val ny = item.y + dy
            return nx >= 0 && ny >= 0 && nx + item.w <= cols && ny + item.h <= rows
        }
        fun doStep(dx: Int, dy: Int): Boolean {
            if (locked) return false
            val nx = item.x + dx
            val ny = item.y + dy
            if (nx < 0 || ny < 0 || nx + item.w > cols || ny + item.h > rows) return false
            var moved = false
            editItems { list ->
                val idx = list.indexOf(item)
                if (idx < 0) return@editItems
                val blockers = list.filterIndexed { i, o ->
                    i != idx &&
                        o.page == item.page &&
                        nx < o.x + o.w &&
                        nx + item.w > o.x &&
                        ny < o.y + o.h &&
                        ny + item.h > o.y
                }
                val next = item.copy(x = nx, y = ny)
                when {
                    blockers.isEmpty() || (item.isBlock && looks.on("widgetOverlap")) -> {
                        list[idx] = next
                        moved = true
                    }
                    blockers.size == 1 && blockers[0].w == item.w && blockers[0].h == item.h -> {
                        val other = blockers[0]
                        val otherIdx = list.indexOf(other)
                        if (otherIdx >= 0) {
                            list[idx] = next
                            list[otherIdx] = other.copy(x = item.x, y = item.y)
                            moved = true
                        }
                    }
                }
            }
            if (!moved) return false
            val msg =
                if (dockItem) getString(S.s.moved_to_slot, nx + 1)
                else getString(S.s.moved_to_grid, ny / sub + 1, nx / sub + 1)
            root.announceForAccessibility(msg)
            return true
        }
        return LinkedHashMap<Int, () -> Boolean>().apply {
            if (!dockItem && canStep(0, -step)) put(R.id.action_move_up) { doStep(0, -step) }
            if (!dockItem && canStep(0, step)) put(R.id.action_move_down) { doStep(0, step) }
            if (canStep(dxLeft, 0)) put(R.id.action_move_left) { doStep(dxLeft, 0) }
            if (canStep(dxRight, 0)) put(R.id.action_move_right) { doStep(dxRight, 0) }
        }
    }

    /** Moves a home or dock item to the first free spot on a page picked from a list: the TalkBack way to move it. */
    fun moveToPage(item: Item) {
        if (locked) return
        val spans =
            if (isDock(item.page)) homeSpans(item, sub, looks.cols * sub, looks.rows * sub)
            else listOf(item.w to item.h)
        sheet()
            .setTitle(S.s.move_to_page)
            .setItems(Array(pages.size) { getString(S.s.page_n, it + 1) }) { _, p ->
                if (locked) return@setItems
                var spot: Item? = null
                var found = false
                editLayout { current ->
                    val idx = current.items.indexOf(item)
                    if (idx < 0) return@editLayout current // gone while the list was open
                    found = true
                    val others = current.items.filterIndexed { i, o -> i != idx && !isDock(o.page) }
                    val dest =
                        spans.firstNotNullOfOrNull { (w, h) ->
                            firstFreeSpot(others, current.pages, looks.cols * sub, looks.rows * sub, w, h, p)
                        } ?: return@editLayout current
                    spot = dest
                    val nextItems = current.items.toMutableList()
                    nextItems[idx] = item.copy(page = dest.page, x = dest.x, y = dest.y, w = dest.w, h = dest.h)
                    current.copy(items = nextItems)
                }
                if (!found) return@setItems
                val dest = spot
                if (dest == null) {
                    toast(S.s.no_room)
                    return@setItems
                }
                workspace.snapTo(dest.page)
            }
            .show()
    }

    // ---- Drag and drop ----
    /**
     * [list] with a dragged item taken out of where it came from. Null when it's no longer there: the drop must then do
     * nothing.
     */
    fun detached(list: List<Item>, p: Any?): List<Item>? =
        when (p) {
            is Item -> list.toMutableList().takeIf { it.remove(p) }
            is FolderChild -> withoutFolderChild(list, p)
            else -> list // from the drawer: a copy, with nothing to take out
        }

    /**
     * Takes an app out of its drawer folder (from its menu: a drag only copies it to home); a folder left empty goes.
     */
    fun removeFromGroup(p: GroupChild) =
        saveGroups(
            store.groups().mapNotNull { g ->
                if (g.name != p.group) g else g.copy(apps = g.apps - p.app.key).takeIf { it.apps.isNotEmpty() }
            },
        )

    fun removeItem(item: Item) {
        if (item !in items) return // a second tap on Remove while the menu fades
        editItems(redraw = false) { it.remove(item) }
        showUndo(item) {
            item.widgetIds.forEach(widgetFlow::dropWidget)
            if (item.isShortcut) syncPins(item.pkg, item.user)
        }
    }

    fun uninstall(a: App) {
        runCatching {
            startActivity(
                Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.pkg}")).putExtra(Intent.EXTRA_USER, a.info.user),
            )
        }
            .onFailure { toast(S.s.no_app_handles) }
    }

    /** Puts an item on the first free spot, starting at the current page; on a new last page when they are all full. */
    fun addItem(item: Item, quiet: Boolean = false): Boolean {
        var added = false
        editLayout { current ->
            val room =
                current.roomFor(item.w, item.h, looks.cols * sub, looks.rows * sub, workspace.current)
                    ?: return@editLayout current
            val (roomy, spot) = room
            added = true
            roomy.copy(items = roomy.items + item.copy(page = spot.page, x = spot.x, y = spot.y))
        }
        if (!added) {
            if (!quiet) toast(S.s.no_room)
            return false
        }
        if (!quiet) toast(S.s.added_to_home)
        return true
    }

    // ponytail: a locked Private Space's icons vanish but keep their cells (like an app on an unmounted SD card).
    fun addToHome(a: App, quiet: Boolean = false) =
        addItem(Item(0, 0, 0, sub, sub, pkg = a.pkg, cls = a.cls, user = a.serial), quiet)

    /** Apps ticked in one list ([keys]), each on the next free spot from the current page on, in one layout edit. */
    fun addApps(keys: List<String>) {
        val apps =
            keys.mapNotNull(repo.apps::get).map {
                Item(0, 0, 0, sub, sub, pkg = it.pkg, cls = it.cls, user = it.serial)
            }
        if (apps.isEmpty()) return
        // ponytail: apps past the last possible page (MAX_PAGES) are left out with no word; add a count if it happens.
        var addedCount = 0
        editLayout { current ->
            val (next, n) = current.withAll(apps, looks.cols * sub, looks.rows * sub, workspace.current)
            addedCount = n
            if (n == 0) current else next
        }
        if (addedCount == 0) return toast(S.s.no_room)
        toast(resources.getQuantityString(S.p.apps_added, addedCount, addedCount))
    }

    @Suppress("DEPRECATION")
    fun applyBar() {
        if (barHidden) window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.decorView.requestApplyInsets()
    }

    @Suppress("DEPRECATION")
    fun syncBar() {
        val hasFlag = window.attributes.flags and WindowManager.LayoutParams.FLAG_FULLSCREEN != 0
        if (hasFlag != barHidden) applyBar()
        coverDock()
    }

    @Volatile private var wallpaperPages = -1
    private val wallpaperManager by lazy(LazyThreadSafetyMode.NONE) { WallpaperManager.getInstance(applicationContext) }

    private class WallpaperReq(val token: android.os.IBinder, val pages: Int, val offset: Float)

    private val pendingWallpaper = java.util.concurrent.atomic.AtomicReference<WallpaperReq?>(null)
    private val sendWallpaper = Runnable {
        val req = pendingWallpaper.getAndSet(null) ?: return@Runnable
        val wm = wallpaperManager
        if (req.pages != wallpaperPages) {
            runCatching { wm.setWallpaperOffsetSteps(wallpaperStep(req.pages), 1f) }
            wallpaperPages = req.pages
        }
        runCatching { wm.setWallpaperOffsets(req.token, req.offset, 0.5f) }
    }

    private class WallpaperZoomReq(val token: android.os.IBinder, val zoom: Float)

    private val pendingWallpaperZoom = java.util.concurrent.atomic.AtomicReference<WallpaperZoomReq?>(null)
    private val sendWallpaperZoom = Runnable {
        val req = pendingWallpaperZoom.getAndSet(null) ?: return@Runnable
        val method = wallpaperZoomMethod ?: return@Runnable
        if (wallpaperZoomBroken) return@Runnable
        runCatching { method.invoke(wallpaperManager, req.token, req.zoom) }.onFailure { wallpaperZoomBroken = true }
    }

    /** Sends an Android 11+ wallpaper zoom-out off the UI thread; no-op when unsupported or blocked. */
    fun wallpaperZoom(zoom: Float) {
        if (android.os.Build.VERSION.SDK_INT < 30 || wallpaperZoomBroken || wallpaperZoomMethod == null) return
        val token = window.decorView.windowToken ?: return
        val clamped = zoom.coerceIn(0f, 1f)
        if (pendingWallpaperZoom.getAndSet(WallpaperZoomReq(token, clamped)) == null) {
            wallpaperWorker.post(sendWallpaperZoom)
        }
    }

    /** Forwards empty-home taps to interactive live wallpapers (e.g. KLWP) off the UI thread. */
    fun wallpaperTap(x: Int, y: Int) {
        val token = window.decorView.windowToken ?: return
        wallpaperWorker.post {
            runCatching { wallpaperManager.sendWallpaperCommand(token, WallpaperManager.COMMAND_TAP, x, y, 0, null) }
        }
    }

    private fun wallpaperScroll(pos: Float) {
        val n = pageLayout.pages
        val token = window.decorView.windowToken ?: return
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val offset = wallpaperOffset(pos, n, looks.str("wallpaperScroll"), rtl)
        if (pendingWallpaper.getAndSet(WallpaperReq(token, n, offset)) == null) {
            wallpaperWorker.post(sendWallpaper)
        }
    }

    /**
     * Pins every shortcut the stored layout, the app drawer and actions use: a restored backup's, which this install
     * never pinned (#103). Android pins only for the default home app, so a restore made before Vulcan is one waits
     * here for onResume.
     */
    fun repinShortcuts() {
        if (!runCatching { launcherApps.hasShortcutHostPermission() }.getOrDefault(false)) {
            if (!store.data.getBoolean(REPIN_SHORTCUTS, false)) {
                store.edit { data.putBoolean(REPIN_SHORTCUTS, true) }
            }
            return
        }
        store.edit { data.remove(REPIN_SHORTCUTS) }
        pinsByApp(store.load(looks.sub).items, settingActions(), store.drawerShortcuts()).forEach { (key, ids) ->
            um.getUserForSerialNumber(key.second)?.let { u ->
                runCatching { launcherApps.pinShortcuts(key.first, ids, u) }
                    .onFailure { android.util.Log.w("Vulcan", "can't pin shortcuts of ${key.first}", it) }
            }
        }
    }

    // ---- Activity results ----

    @Deprecated("Plain Activity result API is fine without androidx")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) =
        handOffs.result(requestCode, resultCode == RESULT_OK, data)

    /** Every way one of home's hand-offs ends, once each: answered, said no, never opened, or given up. */
    private fun handedBack(h: HandOff, end: HandOffEnd, data: Intent?) {
        val ok = end == HandOffEnd.DELIVERED
        when (h.code) {
            REQ_BIND,
            REQ_CONFIG -> widgetFlow.setupEnded(h, end)
            REQ_ACTION_SHORTCUT -> shortcutMade(ok, data, end)
            REQ_SHORTCUT -> if (ok && data != null) addShortcut(data)
            REQ_DOC ->
                data?.data?.takeIf { ok }?.let { uri -> if (welcome?.picked(h.payload, uri) != true) restarted() }
            REQ_SAVE_APK -> homeMenus.apkPicked(h.payload, data?.data?.takeIf { ok }, end)
            REQ_VOICE ->
                data
                    ?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()
                    ?.takeIf { ok && it.isNotBlank() }
                    ?.let(drawer::searchFor)
            REQ_ICON -> {
                val callback = onPickedImage.also { onPickedImage = null }
                data
                    ?.data
                    ?.takeIf { ok }
                    ?.let { uri ->
                        if (callback == null) {
                            runCatching {
                                contentResolver.releasePersistableUriPermission(
                                    uri,
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                                )
                            }
                            restarted()
                        } else {
                            val local = importPickedIcon(this, uri)
                            if (local != null) {
                                runCatching {
                                    contentResolver.releasePersistableUriPermission(
                                        uri,
                                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                                    )
                                }
                                callback(local)
                            } else {
                                // Fallback when the copy fails: keep the original URI readable across restarts.
                                runCatching {
                                    contentResolver.takePersistableUriPermission(
                                        uri,
                                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                                    )
                                }
                                callback(uri)
                            }
                        }
                    }
            }
        // REQ_RECONFIG and REQ_HOME: the answer changes nothing here; the widget redraws itself, onResume checks home.
        }
    }

    /** An app's own "add a shortcut" screen answered: with a pin request, or as before Android 8 (#260). */
    private fun addShortcut(data: Intent) {
        if (locked) {
            toast(S.s.layout_locked)
            return
        }
        val req =
            try {
                launcherApps.getPinItemRequest(data)
            } catch (_: SecurityException) {
                toast(S.s.shortcut_requires_home)
                return
            } catch (_: Exception) {
                null
            }
        if (req == null) {
            val legacy = legacyShortcut(data)
            if (legacy != null) {
                addItem(Item(0, 0, 0, sub, sub, action = legacy.code, label = legacy.label, icon = legacy.icon))
            } else if (data.hasExtra(LauncherApps.EXTRA_PIN_ITEM_REQUEST)) {
                toast(S.s.shortcut_unavailable)
            }
            return
        }
        // The user can change the default Home app while the external picker is open.
        val added =
            try {
                addPinned(this, req)
            } catch (_: SecurityException) {
                toast(S.s.shortcut_requires_home)
                false
            }
        if (added) reloadItems()
    }
}

/**
 * Copies a gallery-picked icon image into app-private storage as an EXIF-rotated PNG bounded to 512 px, so custom icons
 * survive reboot, reinstalls and backup restore instead of depending on a volatile `content://` URI or persisted grant.
 */
private fun importPickedIcon(context: Context, uri: Uri): Uri? = runCatching {
    val cr = context.contentResolver
    val orientation = runCatching {
        cr.openInputStream(uri)?.use {
            android.media
                .ExifInterface(it)
                .getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION,
                    android.media.ExifInterface.ORIENTATION_NORMAL,
                )
        } ?: android.media.ExifInterface.ORIENTATION_NORMAL
    }
        .getOrDefault(android.media.ExifInterface.ORIENTATION_NORMAL)
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    cr.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
    val side = maxOf(bounds.outWidth, bounds.outHeight)
    if (side <= 0) return@runCatching null
    val opts =
        android.graphics.BitmapFactory.Options().apply {
            inSampleSize = dev.vulcanlauncher.icons.sampleSize(side, 512)
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
    val decoded =
        cr.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
            ?: return@runCatching null
    val matrix = android.graphics.Matrix()
    when (orientation) {
        android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        android.media.ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        android.media.ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(270f)
            matrix.postScale(-1f, 1f)
        }
        android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
    }
    val oriented =
        if (matrix.isIdentity) decoded
        else android.graphics.Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    val maxSide = maxOf(oriented.width, oriented.height)
    val scaled =
        if (maxSide > 512) {
            val ratio = 512f / maxSide
            android.graphics.Bitmap.createScaledBitmap(
                oriented,
                (oriented.width * ratio).toInt().coerceAtLeast(1),
                (oriented.height * ratio).toInt().coerceAtLeast(1),
                true,
            )
        } else oriented
    val dir = java.io.File(context.filesDir, "custom-icons").apply { mkdirs() }
    val tmp = java.io.File.createTempFile("icon-", ".png", dir)
    try {
        java.io.FileOutputStream(tmp).use { scaled.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        val digest =
            java.security.MessageDigest.getInstance("SHA-256").digest(java.nio.file.Files.readAllBytes(tmp.toPath()))
        val name = digest.joinToString("") { String.format(java.util.Locale.US, "%02x", it) } + ".png"
        val out = java.io.File(dir, name)
        if (!out.exists() && !tmp.renameTo(out)) {
            tmp.inputStream().use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        }
        Uri.fromFile(out)
    } finally {
        if (tmp.exists()) tmp.delete()
    }
}
    .getOrNull()

/**
 * A readable name from an activity's class: "a.b.FaceEnrollConfirmationActivity" → "Face enroll confirmation"; acronyms
 * stay.
 */
fun activityName(cls: String): String {
    val simple =
        cls.substringAfterLast('.').substringAfterLast('$').let {
            if (it.length > 8) it.removeSuffix("Activity") else it
        }
    val words = simple.split(Regex("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")).filter { it.isNotEmpty() }
    return words
        .mapIndexed { i, w -> if (i == 0 || w.all { it.isUpperCase() || it.isDigit() }) w else w.lowercase() }
        .joinToString(" ")
}
