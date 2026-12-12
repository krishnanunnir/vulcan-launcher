package dev.vulcanlauncher

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.UserManager
import android.widget.Toast
import dev.vulcanlauncher.home.firstFreeSpot
import dev.vulcanlauncher.home.targetCells
import dev.vulcanlauncher.home.widgetSpan
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.Looks
import dev.vulcanlauncher.model.Store
import dev.vulcanlauncher.model.editLayout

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
        android.app.AlertDialog.Builder(this, if (night) R.style.VulcanDialogDark else R.style.VulcanDialog)
            .setTitle(R.string.menu_add)
            .setMessage(label.ifEmpty { getString(R.string.app_name) })
            .setPositiveButton(R.string.menu_add) { _, _ ->
                if (req.isValid) addPinned(this, req)
                finish()
            }
            .setNegativeButton(R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }
}

/** Shared with the "Add shortcut" flow in MainActivity. Returns true when something was added. */
fun addPinned(activity: Activity, req: LauncherApps.PinItemRequest): Boolean {
    val store = Store(activity)
    val looks = Looks(activity)
    val sub = looks.sub
    val layout = store.load(sub)
    val items = layout.items
    val serial = { h: android.os.UserHandle ->
        activity.getSystemService(UserManager::class.java).getSerialNumberForUser(h)
    }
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
    val spot = firstFreeSpot(items, layout.pages, looks.cols * sub, looks.rows * sub, w, h)
    if (spot == null) {
        Toast.makeText(activity, R.string.no_room, Toast.LENGTH_SHORT).show()
        return false
    }
    val added =
        if (req.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) {
            val s = req.shortcutInfo ?: return false
            if (!req.accept()) return false
            Item(
                spot.page,
                spot.x,
                spot.y,
                w,
                h,
                pkg = s.`package`,
                shortcutId = s.id,
                user = serial(s.userHandle),
                label = s.shortLabel?.toString() ?: "",
            )
        } else {
            val host = AppWidgetHost(activity, MainActivity.HOST_ID)
            val id = host.allocateAppWidgetId()
            if (!req.accept(Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, id) })) {
                host.deleteAppWidgetId(id)
                return false
            }
            Item(spot.page, spot.x, spot.y, w, h, widgetId = id)
        }
    store.editLayout(sub) { it.copy(items = it.items + added) }
    Toast.makeText(activity, R.string.added_to_home, Toast.LENGTH_SHORT).show()
    return true
}
