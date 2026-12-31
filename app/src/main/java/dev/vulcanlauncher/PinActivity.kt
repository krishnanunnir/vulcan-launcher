package dev.vulcanlauncher

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.UserHandle
import android.os.UserManager
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import dev.vulcanlauncher.home.HANDOFF_MAX_AGE
import dev.vulcanlauncher.home.HandOff
import dev.vulcanlauncher.home.HandOffEnd
import dev.vulcanlauncher.home.HandOffs
import dev.vulcanlauncher.home.REQ_BIND
import dev.vulcanlauncher.home.REQ_CONFIG
import dev.vulcanlauncher.home.launch
import dev.vulcanlauncher.home.launchWidgetSetup
import dev.vulcanlauncher.home.persistHandOff
import dev.vulcanlauncher.home.targetCells
import dev.vulcanlauncher.home.widgetSpan
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.Looks
import dev.vulcanlauncher.model.Profile
import dev.vulcanlauncher.model.Store
import dev.vulcanlauncher.model.asDrawerShortcut
import dev.vulcanlauncher.model.checked
import dev.vulcanlauncher.model.profileOf
import dev.vulcanlauncher.model.withDrawerShortcut
import org.json.JSONObject

/**
 * Accepts "add to home screen" requests from other apps (pinned shortcuts and widgets) and places them on the first
 * free spot.
 */
class PinActivity : Activity() {
    private val l10n = L10n.Holder()
    private var localeOverride: String? = null

    // As VulcanActivity: Android 12 and older keep the app language in Vulcan's own data.
    override fun attachBaseContext(newBase: android.content.Context) {
        localeOverride = L10n.legacyOverride(newBase)
        super.attachBaseContext(L10n.applyLocaleContext(newBase))
    }

    override fun getResources(): android.content.res.Resources = l10n.get(super.getResources(), localeOverride)

    /** The widget request and the ID reserved for it, while Android asks to bind or configure it. */
    private var binding: Pair<LauncherApps.PinItemRequest, Int>? = null
    private var dialog: android.app.AlertDialog? = null
    private var handOff: String? = null
    private val store by lazy(LazyThreadSafetyMode.NONE) { Store(this) }
    private val handOffs =
        HandOffs(
            read = { handOff ?: store.data.getString(PIN_HAND_OFF, null) },
            write = { v ->
                handOff = v
                persistHandOff(
                    v,
                    syncWrite = { encoded ->
                        val policy = android.os.StrictMode.allowThreadDiskWrites()
                        try {
                            store.edit(sync = true) { data.putString(PIN_HAND_OFF, encoded) }
                        } finally {
                            android.os.StrictMode.setThreadPolicy(policy)
                        }
                    },
                    asyncWrite = { next ->
                        store.edit {
                            if (next == null) data.remove(PIN_HAND_OFF) else data.putString(PIN_HAND_OFF, next)
                        }
                    },
                    onSyncFailure = { e -> android.util.Log.w("Vulcan", "pin hand-off not saved", e) },
                )
            },
            ended = { h, end, _ -> handedBack(h, end) },
        )

    /** Edge-to-edge transparent system bars so Android 15–17 never paints opaque black bars over the caller (#209). */
    @Suppress("DEPRECATION")
    private fun stylePinWindow() {
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.attributes = window.attributes.apply { fitInsetsTypes = 0 }
        } else {
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes =
                window.attributes.apply {
                    layoutInDisplayCutoutMode =
                        if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                        else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        stylePinWindow()
        CrashLog.install(applicationContext)
        if (savedInstanceState != null && savedInstanceState.containsKey(STATE_HAND_OFF)) {
            val savedId = savedInstanceState.getInt(STATE_BINDING_ID, 0)
            val savedReq =
                if (Build.VERSION.SDK_INT >= 33)
                    savedInstanceState.getParcelable(STATE_BINDING_REQ, LauncherApps.PinItemRequest::class.java)
                else @Suppress("DEPRECATION") savedInstanceState.getParcelable(STATE_BINDING_REQ)
            val savedHandOff = savedInstanceState.getString(STATE_HAND_OFF)
            val reqValid =
                savedReq != null &&
                    runCatching { savedReq.isValid }.getOrDefault(false) &&
                    !isPinRequestBlocked(this, savedReq)
            if (savedId > 0 && reqValid && savedHandOff != null) {
                binding = savedReq!! to savedId
                handOff = savedHandOff
                Companion.binding += savedId
                return
            }
            if (savedId > 0) {
                Companion.binding -= savedId
                runCatching { pinHost(this).deleteAppWidgetId(savedId) }
            }
            store.edit { data.remove(PIN_HAND_OFF) }
            finish()
            return
        }
        val req = runCatching {
            applicationContext.getSystemService(LauncherApps::class.java).getPinItemRequest(intent)
        }
            .getOrNull()
        if (req == null || !runCatching { req.isValid }.getOrDefault(false) || isPinRequestBlocked(this, req)) {
            finish()
            return
        }
        val looks = Looks(this)
        val isShortcut = req.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT
        // Widgets can only go on home; shortcuts can still be added to the app drawer when home layout is locked
        // (#116).
        if (!isShortcut && looks.on("lockLayout")) {
            Toast.makeText(this, R.string.layout_locked, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val label =
            when (req.requestType) {
                    LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT -> req.shortcutInfo?.shortLabel?.toString()
                    LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET ->
                        req.getAppWidgetProviderInfo(this)?.loadLabel(packageManager)
                    else -> null
                }
                .orEmpty()
                .take(256)
        // Vulcan's dialog style: this activity's translucent theme would otherwise give the pre-Material one.
        val night =
            resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        val builder =
            android.app.AlertDialog.Builder(this, if (night) R.style.VulcanDialogDark else R.style.VulcanDialog)
        // A shortcut can live in the app drawer instead of on home (#243): a web app, a contact, a task. A widget
        // can't.
        if (isShortcut)
            builder
                .setTitle(label.ifEmpty { getString(R.string.app_shortcut) })
                .setItems(arrayOf(getString(R.string.add_to_home), getString(R.string.add_to_drawer))) { _, which ->
                    if (!runCatching { req.isValid }.getOrDefault(false)) finish()
                    else if (which == 0) {
                        if (Looks(this).on("lockLayout")) {
                            Toast.makeText(this, R.string.layout_locked, Toast.LENGTH_SHORT).show()
                            finish()
                        } else add(req)
                    } else addToDrawer(req)
                }
                .setNegativeButton(R.string.cancel) { _, _ -> finish() }
        else
            builder
                .setTitle(R.string.menu_add)
                .setMessage(label.ifEmpty { getString(R.string.app_name) })
                .setPositiveButton(R.string.menu_add) { _, _ ->
                    if (runCatching { req.isValid }.getOrDefault(false)) add(req) else finish()
                }
                .setNegativeButton(R.string.cancel) { _, _ -> finish() }
        dialog = builder.setOnCancelListener { finish() }.show()
    }

    override fun onResume() {
        super.onResume()
        // Expire a pending bind/configure hand-off that never returned (#112). When a fresh pin dialog is showing,
        // only expire stale persisted state without closing the active dialog.
        if (binding != null) handOffs.expire() else pendingWidgetId(store)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val pending = binding
        val openHandOff = handOff
        if (pending != null && openHandOff != null) {
            outState.putParcelable(STATE_BINDING_REQ, pending.first)
            outState.putInt(STATE_BINDING_ID, pending.second)
            outState.putString(STATE_HAND_OFF, openHandOff)
        }
    }

    override fun onDestroy() {
        dialog?.dismiss()
        dialog = null
        if (isFinishing) {
            binding?.second?.let { id ->
                Companion.binding -= id
                runCatching { pinHost(this).deleteAppWidgetId(id) }
                if (handOff != null) {
                    handOff = null
                    store.edit { data.remove(PIN_HAND_OFF) }
                }
            }
            binding = null
        }
        super.onDestroy()
    }

    /**
     * Accepting a widget request doesn't attach the widget: the launcher binds the ID first, runs its configuration
     * screen if required (#118), and then places it on home.
     */
    private fun add(req: LauncherApps.PinItemRequest) {
        if (isPinRequestBlocked(this, req)) {
            finish()
            return
        }
        if (req.requestType != LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET) {
            addPinned(this, req)
            finish()
            return
        }
        val info = req.getAppWidgetProviderInfo(this)
        if (info == null || isPinProfileBlocked(this, info.profile)) {
            if (info == null) Toast.makeText(this, R.string.review_widget_unavailable, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val looks = Looks(this)
        if (looks.on("lockLayout")) {
            Toast.makeText(this, R.string.layout_locked, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val sub = looks.sub
        val cols = looks.cols * sub
        val rows = looks.rows * sub
        val (cellW, cellH) = pinCellSizeFor(this, cols, rows)
        val (w, h) = widgetSpan(info.targetCells(), info.minWidth, info.minHeight, cellW, cellH, cols, rows, sub)
        if (store.load(sub).roomFor(w, h, cols, rows) == null) {
            Toast.makeText(this, R.string.no_room, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val host = pinHost(this)
        val id = runCatching { host.allocateAppWidgetId() }.getOrNull()?.takeIf { it > 0 }
        if (id == null) {
            Toast.makeText(this, R.string.review_widget_unavailable, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val density = resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
        val opts =
            pinBindOptions(
                runCatching { req.extras }.getOrNull(),
                ((w * cellW) / density).toInt().coerceAtLeast(1),
                ((h * cellH) / density).toInt().coerceAtLeast(1),
            )
        val bound = runCatching {
            AppWidgetManager.getInstance(this).bindAppWidgetIdIfAllowed(id, info.profile, info.provider, opts)
        }
            .getOrNull()
        if (bound == null) {
            runCatching { host.deleteAppWidgetId(id) }
            Toast.makeText(this, R.string.review_widget_unavailable, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        if (bound) {
            configureOrPin(req, id, info)
            return
        }
        binding = req to id
        Companion.binding += id
        handOffs.launch(
            this,
            REQ_BIND,
            Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, opts),
            pinPayload(id),
        )
    }

    /** Launches the widget's configuration screen when required before accepting and placing the pin (#118). */
    private fun configureOrPin(req: LauncherApps.PinItemRequest, id: Int, info: AppWidgetProviderInfo) {
        val optional =
            Build.VERSION.SDK_INT >= 31 &&
                info.widgetFeatures.let { f ->
                    f and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0 &&
                        f and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
                }
        if (info.configure == null || optional) {
            finishPin(req, id)
            return
        }
        binding = req to id
        Companion.binding += id
        handOffs.launchWidgetSetup(
            this,
            pinHost(this),
            id,
            REQ_CONFIG,
            pinPayload(id),
            info.configure,
            info.profile,
        )
    }

    private fun finishPin(req: LauncherApps.PinItemRequest, id: Int) {
        if (Looks(this).on("lockLayout")) {
            Toast.makeText(this, R.string.layout_locked, Toast.LENGTH_SHORT).show()
            Companion.binding -= id
            runCatching { pinHost(this).deleteAppWidgetId(id) }
            finish()
            return
        }
        addPinned(this, req, id)
        Companion.binding -= id
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) =
        handOffs.result(requestCode, resultCode == RESULT_OK, data)

    /** Handles both REQ_BIND and REQ_CONFIG hand-off completions (#112, #118). */
    private fun handedBack(h: HandOff, end: HandOffEnd) {
        val pair = binding
        val id = pair?.second ?: pinPayloadId(h.payload) ?: 0
        val req = pair?.first
        binding = null
        val ok = end == HandOffEnd.DELIVERED
        when {
            req == null || id <= 0 -> {
                if (id > 0) {
                    Companion.binding -= id
                    runCatching { pinHost(this).deleteAppWidgetId(id) }
                }
                if (end == HandOffEnd.FAILED) {
                    Toast.makeText(this, R.string.review_widget_unavailable, Toast.LENGTH_SHORT).show()
                }
                if (pair != null || dialog == null) finish()
            }
            h.code == REQ_BIND -> {
                if (ok && runCatching { req.isValid }.getOrDefault(false)) {
                    val info = req.getAppWidgetProviderInfo(this)
                    if (info != null && !isPinProfileBlocked(this, info.profile)) {
                        configureOrPin(req, id, info)
                        return
                    }
                }
                Companion.binding -= id
                runCatching { pinHost(this).deleteAppWidgetId(id) }
                if (end == HandOffEnd.FAILED) {
                    Toast.makeText(this, R.string.review_widget_unavailable, Toast.LENGTH_SHORT).show()
                }
                finish()
            }
            h.code == REQ_CONFIG -> {
                // Matches WidgetFlow.setupEnded: a missing/unlaunchable config screen still places the widget; cancel
                // or expiry drops it.
                if ((ok || end == HandOffEnd.FAILED) && runCatching { req.isValid }.getOrDefault(false)) {
                    finishPin(req, id)
                } else {
                    Companion.binding -= id
                    runCatching { pinHost(this).deleteAppWidgetId(id) }
                    finish()
                }
            }
            else -> {
                Companion.binding -= id
                runCatching { pinHost(this).deleteAppWidgetId(id) }
                finish()
            }
        }
    }

    /** Accepts a pinned shortcut into the app drawer instead of home (#243): a web app, a contact, a task. */
    private fun addToDrawer(req: LauncherApps.PinItemRequest) {
        if (isPinRequestBlocked(this, req)) {
            finish()
            return
        }
        val item = accepted(this, req)?.let(::asDrawerShortcut)
        if (item != null) {
            store.saveDrawerShortcuts(withDrawerShortcut(store.drawerShortcuts(), item))
            Toast.makeText(this, R.string.added_to_drawer, Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, R.string.shortcut_unavailable, Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    companion object {
        private const val STATE_BINDING_REQ = "bindingReq"
        private const val STATE_BINDING_ID = "bindingId"
        private const val STATE_HAND_OFF = "handOff"
        private const val PIN_HAND_OFF = "pendingWidget"

        /** IDs reserved while Android asks whether Vulcan may add widgets: home's sweep leaves them. */
        val binding = HashSet<Int>()

        /**
         * Persisted pin widget ID while bind or configure is open across process death, or null if none/expired (#112).
         */
        fun pendingWidgetId(store: Store, now: Long = System.currentTimeMillis()): Int? {
            val h = HandOff.decode(store.data.getString(PIN_HAND_OFF, null)) ?: return null
            if (h.code != REQ_BIND && h.code != REQ_CONFIG) return null
            if (now - h.at > HANDOFF_MAX_AGE) {
                store.edit { data.remove(PIN_HAND_OFF) }
                return null
            }
            return pinPayloadId(h.payload)
        }
    }
}

private fun pinPayload(id: Int): String = JSONObject().put("id", id).toString()

private fun pinPayloadId(payload: String): Int? = runCatching {
    JSONObject(payload).getInt("id")
}
    .getOrNull()
    ?.takeIf { it > 0 }

/** Rejects pin requests belonging to Private Space or unidentifiable profiles so labels never leak onto home (#111). */
private fun isPinRequestBlocked(activity: Activity, req: LauncherApps.PinItemRequest): Boolean =
    when (req.requestType) {
        LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT ->
            req.shortcutInfo?.userHandle?.let { isPinProfileBlocked(activity, it) } ?: true
        LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET ->
            req.getAppWidgetProviderInfo(activity)?.profile?.let { isPinProfileBlocked(activity, it) } ?: true
        else -> true
    }

private fun isPinProfileBlocked(activity: Activity, user: UserHandle): Boolean {
    if (user == android.os.Process.myUserHandle()) return false
    val runningHome = MainActivity.running?.get()?.takeIf { !it.isDestroyed }
    if (runningHome != null) {
        val kind = runningHome.repo.spaces.kind(user)
        if (kind == Profile.PRIVATE || kind == Profile.UNKNOWN || runningHome.repo.isProfileHidden(user)) return true
    }
    val launcherApps = activity.applicationContext.getSystemService(LauncherApps::class.java)
    val typedApi = Build.VERSION.SDK_INT >= 35
    val type = if (typedApi) runCatching { launcherApps.getLauncherUserInfo(user)?.userType }.getOrNull() else null
    val kind = profileOf(own = false, type = type, id = user.hashCode(), typedApi = typedApi)
    return kind == Profile.PRIVATE || kind == Profile.UNKNOWN
}

/**
 * Estimates home sub-cell `(widthPx, heightPx)` from the display when no laid-out workspace page is available (#14):
 * adjusts height for system bars/chrome rather than reusing square width-derived cells.
 */
fun pinCellSize(widthPx: Int, heightPx: Int, cols: Int, rows: Int, dp: Float): Pair<Float, Float> {
    val safeCols = cols.coerceAtLeast(1)
    val safeRows = rows.coerceAtLeast(1)
    val safeDp = dp.takeIf { it > 0f } ?: 1f
    val cellW = (widthPx / safeCols.toFloat()).coerceAtLeast(1f)
    val usableH = (heightPx - 96f * safeDp).coerceAtLeast(heightPx * 0.7f)
    val cellH = (usableH / safeRows.toFloat()).coerceAtLeast(1f)
    return cellW to cellH
}

private fun pinCellSizeFor(activity: Activity, cols: Int, rows: Int): Pair<Float, Float> {
    MainActivity.running
        ?.get()
        ?.takeIf { !it.isDestroyed && it.viewsReady }
        ?.pages
        ?.firstOrNull()
        ?.takeIf { it.cellW > 0 && it.cellH > 0 }
        ?.let {
            return it.cellW.toFloat() to it.cellH.toFloat()
        }
    val dm = activity.resources.displayMetrics
    return pinCellSize(dm.widthPixels, dm.heightPixels, cols, rows, dm.density)
}

/** The item of a pinned shortcut [req] this activity accepts, or null when Android no longer has the request (#243). */
private fun accepted(activity: Activity, req: LauncherApps.PinItemRequest): Item? {
    val s = req.shortcutInfo ?: return null
    if (!runCatching { req.accept() }.getOrDefault(false)) return null
    return Item(
        0,
        0,
        0,
        pkg = s.`package`,
        shortcutId = s.id,
        user = activity.getSystemService(UserManager::class.java).getSerialNumberForUser(s.userHandle),
        label = s.shortLabel?.toString() ?: "",
    )
}

private fun pinHost(activity: Activity): AppWidgetHost =
    MainActivity.running?.get()?.takeIf { !it.isDestroyed }?.host ?: AppWidgetHost(activity, MainActivity.HOST_ID)

/** Merges app-supplied [extras] from `requestPinAppWidget` with initial size and category options for widget bind. */
fun pinBindOptions(extras: Bundle?, wDp: Int, hDp: Int): Bundle =
    (extras?.let { runCatching { Bundle(it) }.getOrNull() } ?: Bundle()).apply {
        // Always overwrite category and size after copying caller extras so a pinning app cannot spoof them (#13).
        putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, wDp)
        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, wDp)
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, hDp)
        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, hDp)
    }

private fun isHomeLocked(activity: Activity, looks: Looks): Boolean =
    if (activity is MainActivity) activity.locked else looks.on("lockLayout")

/**
 * Shared with the "Add shortcut" flow in MainActivity. Returns true when something was added. A widget request comes
 * with [widgetId], already bound to its widget; it is freed here when the widget isn't added.
 */
fun addPinned(activity: Activity, req: LauncherApps.PinItemRequest, widgetId: Int = 0): Boolean {
    var added = false
    try {
        added = pin(activity, req, widgetId)
    } finally {
        if (!added && widgetId != 0) runCatching { pinHost(activity).deleteAppWidgetId(widgetId) }
    }
    return added
}

private fun pin(activity: Activity, req: LauncherApps.PinItemRequest, widgetId: Int): Boolean {
    if (isPinRequestBlocked(activity, req)) return false
    val store = Store(activity)
    val looks = Looks(activity)
    if (isHomeLocked(activity, looks)) {
        Toast.makeText(activity, R.string.layout_locked, Toast.LENGTH_SHORT).show()
        return false
    }
    val sub = looks.sub
    val cols = looks.cols * sub
    val rows = looks.rows * sub
    val (w, h) =
        when (req.requestType) {
            LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT -> sub to sub
            LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET -> {
                val info =
                    req.getAppWidgetProviderInfo(activity)
                        ?: run {
                            Toast.makeText(activity, R.string.review_widget_unavailable, Toast.LENGTH_SHORT).show()
                            return false
                        }
                val (cellW, cellH) = pinCellSizeFor(activity, cols, rows)
                widgetSpan(info.targetCells(), info.minWidth, info.minHeight, cellW, cellH, cols, rows, sub)
            }
            else -> return false
        }
    if (req.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET && widgetId <= 0) {
        Toast.makeText(activity, R.string.review_widget_unavailable, Toast.LENGTH_SHORT).show()
        return false
    }
    // Check room and accept under Store's lock so a concurrent layout change cannot steal the spot after accept (#115).
    var noRoom = false
    var acceptFailed = false
    var saved = false
    store.edit {
        val current = store.load(sub)
        val (roomy, spot) =
            current.roomFor(w, h, cols, rows)
                ?: run {
                    noRoom = true
                    return@edit
                }
        val added =
            if (req.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) {
                accepted(activity, req)?.copy(w = w, h = h)
            } else {
                val ok = runCatching {
                    req.accept(Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId) })
                }
                    .getOrDefault(false)
                if (ok) Item(0, 0, 0, w, h, widgetId = widgetId) else null
            }
        if (added == null) {
            acceptFailed = true
            return@edit
        }
        saved = true
        saveLayout(
            current
                .copy(
                    items = current.items + added.copy(page = spot.page, x = spot.x, y = spot.y),
                    pages = maxOf(current.pages, roomy.pages),
                )
                .checked(),
            sub,
        )
    }
    if (noRoom) {
        Toast.makeText(activity, R.string.no_room, Toast.LENGTH_SHORT).show()
        return false
    }
    if (acceptFailed || !saved) {
        val msg =
            if (req.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) R.string.shortcut_unavailable
            else R.string.review_widget_unavailable
        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
        return false
    }
    Toast.makeText(activity, R.string.added_to_home, Toast.LENGTH_SHORT).show()
    return true
}
