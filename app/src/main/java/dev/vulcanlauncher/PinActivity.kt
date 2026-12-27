package dev.vulcanlauncher

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.UserManager
import android.widget.Toast
import dev.vulcanlauncher.home.HandOffEnd
import dev.vulcanlauncher.home.HandOffs
import dev.vulcanlauncher.home.REQ_BIND
import dev.vulcanlauncher.home.launch
import dev.vulcanlauncher.home.targetCells
import dev.vulcanlauncher.home.widgetSpan
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.Looks
import dev.vulcanlauncher.model.Store
import dev.vulcanlauncher.model.asDrawerShortcut
import dev.vulcanlauncher.model.withDrawerShortcut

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

    /** The widget request and the ID reserved for it, while Android asks whether Vulcan may add widgets. */
    private var binding: Pair<LauncherApps.PinItemRequest, Int>? = null
    private var handOff: String? = null
    private val handOffs =
        HandOffs(
            read = { handOff },
            write = { handOff = it },
            ended = { _, end, _ -> bound(end == HandOffEnd.DELIVERED) },
        )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val req = applicationContext.getSystemService(LauncherApps::class.java).getPinItemRequest(intent)
        if (req == null || !req.isValid) {
            finish()
            return
        }
        val looks = Looks(this)
        if (looks.on("lockLayout")) {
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
            }.orEmpty()
        // Vulcan's dialog style: this activity's translucent theme would otherwise give the pre-Material one.
        val night =
            resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        val builder =
            android.app.AlertDialog.Builder(this, if (night) R.style.VulcanDialogDark else R.style.VulcanDialog)
        // A shortcut can live in the app drawer instead of on home (#243): a web app, a contact, a task. A widget
        // can't.
        if (req.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT)
            builder
                .setTitle(label.ifEmpty { getString(R.string.app_shortcut) })
                .setItems(arrayOf(getString(R.string.add_to_home), getString(R.string.add_to_drawer))) { _, which ->
                    if (!req.isValid) finish() else if (which == 0) add(req) else addToDrawer(req)
                }
                .setNegativeButton(R.string.cancel) { _, _ -> finish() }
        else
            builder
                .setTitle(R.string.menu_add)
                .setMessage(label.ifEmpty { getString(R.string.app_name) })
                .setPositiveButton(R.string.menu_add) { _, _ ->
                    if (req.isValid) add(req) else finish()
                }
                .setNegativeButton(R.string.cancel) { _, _ -> finish() }
        builder.setOnCancelListener { finish() }.show()
    }

    /**
     * Accepting a widget request doesn't attach the widget: the launcher binds the ID first, as for one from its own
     * list, and Android asks the user when Vulcan isn't allowed to yet.
     */
    private fun add(req: LauncherApps.PinItemRequest) {
        val info =
            if (req.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET)
                req.getAppWidgetProviderInfo(this)
            else null
        if (info == null) {
            addPinned(this, req)
            finish()
            return
        }
        val host = AppWidgetHost(this, MainActivity.HOST_ID)
        val id = host.allocateAppWidgetId()
        if (AppWidgetManager.getInstance(this).bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)) {
            addPinned(this, req, id)
            finish()
            return
        }
        // ponytail: not kept across a restart of this activity under Android's question; the Add dialog then shows
        // again and home's sweep frees the ID.
        binding = req to id
        handOffs.launch(
            this,
            REQ_BIND,
            Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile),
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) =
        handOffs.result(requestCode, resultCode == RESULT_OK, data)

    /** Android's question was answered ([ok]: allowed), or couldn't be asked: the widget is added or its ID freed. */
    private fun bound(ok: Boolean) {
        val (req, id) = binding ?: return
        binding = null
        if (ok && req.isValid) addPinned(this, req, id)
        else AppWidgetHost(this, MainActivity.HOST_ID).deleteAppWidgetId(id)
        finish()
    }

    /** Accepts a pinned shortcut into the app drawer instead of home (#243): a web app, a contact, a task. */
    private fun addToDrawer(req: LauncherApps.PinItemRequest) {
        val item = accepted(this, req)?.let(::asDrawerShortcut)
        if (item != null) {
            val store = Store(this)
            store.saveDrawerShortcuts(withDrawerShortcut(store.drawerShortcuts(), item))
            Toast.makeText(this, R.string.added_to_drawer, Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}

/** The item of a pinned shortcut [req] this activity accepts, or null when Android no longer has the request (#243). */
private fun accepted(activity: Activity, req: LauncherApps.PinItemRequest): Item? {
    val s = req.shortcutInfo ?: return null
    if (!req.accept()) return null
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

/**
 * Shared with the "Add shortcut" flow in MainActivity. Returns true when something was added. A widget request comes
 * with [widgetId], already bound to its widget; it is freed here when the widget isn't added.
 */
fun addPinned(activity: Activity, req: LauncherApps.PinItemRequest, widgetId: Int = 0): Boolean {
    var added = false
    try {
        added = pin(activity, req, widgetId)
    } finally {
        if (!added && widgetId != 0) AppWidgetHost(activity, MainActivity.HOST_ID).deleteAppWidgetId(widgetId)
    }
    return added
}

private fun pin(activity: Activity, req: LauncherApps.PinItemRequest, widgetId: Int): Boolean {
    val store = Store(activity)
    val looks = Looks(activity)
    val sub = looks.sub
    val layout = store.load(sub)
    val (w, h) =
        when (req.requestType) {
            LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT -> sub to sub
            LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET -> {
                val info = req.getAppWidgetProviderInfo(activity) ?: return false
                // ponytail: square sub-cells estimated from the screen width (no page margins), exact once the widget
                // is resized
                val cell = activity.resources.displayMetrics.widthPixels / (looks.cols * sub).toFloat()
                widgetSpan(
                    info.targetCells(),
                    info.minWidth,
                    info.minHeight,
                    cell,
                    cell,
                    looks.cols * sub,
                    looks.rows * sub,
                    sub,
                )
            }
            else -> return false
        }
    // Room first: accepting tells the other app it was added, and Android pins it, whether or not it then fits.
    val room = layout.roomFor(w, h, looks.cols * sub, looks.rows * sub)
    if (room == null) {
        Toast.makeText(activity, R.string.no_room, Toast.LENGTH_SHORT).show()
        return false
    }
    val (roomy, spot) = room
    val added =
        if (req.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) {
            accepted(activity, req)?.copy(page = spot.page, x = spot.x, y = spot.y, w = w, h = h) ?: return false
        } else {
            if (widgetId == 0) return false
            if (!req.accept(Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId) })) return false
            Item(spot.page, spot.x, spot.y, w, h, widgetId = widgetId)
        }
    store.editLayout(sub) { it.copy(items = it.items + added, pages = maxOf(it.pages, roomy.pages)) }
    Toast.makeText(activity, R.string.added_to_home, Toast.LENGTH_SHORT).show()
    return true
}
