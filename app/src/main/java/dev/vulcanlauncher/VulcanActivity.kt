package dev.vulcanlauncher

import android.app.Activity
import android.app.AlertDialog
import android.app.WallpaperManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import dev.vulcanlauncher.home.HandOffEnd
import dev.vulcanlauncher.home.HandOffs
import dev.vulcanlauncher.home.REQ_ACTION_SHORTCUT
import dev.vulcanlauncher.home.launch
import dev.vulcanlauncher.home.legacyShortcut
import dev.vulcanlauncher.model.ACTIONS
import dev.vulcanlauncher.model.ACTION_NAMES
import dev.vulcanlauncher.model.ACTION_SYMBOLS
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.Looks
import dev.vulcanlauncher.model.NightMode
import dev.vulcanlauncher.model.Store
import dev.vulcanlauncher.model.URI_ACTION
import dev.vulcanlauncher.model.intentUriCode
import dev.vulcanlauncher.model.isNight
import dev.vulcanlauncher.model.isNightSun
import dev.vulcanlauncher.model.labelOrder
import dev.vulcanlauncher.model.nightMode
import dev.vulcanlauncher.model.normalizeUrlInput
import dev.vulcanlauncher.model.shortcutCode
import dev.vulcanlauncher.model.sunTimes
import dev.vulcanlauncher.ui.Palette
import dev.vulcanlauncher.ui.field
import dev.vulcanlauncher.ui.followsWallpaper
import dev.vulcanlauncher.ui.housing
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.palette
import dev.vulcanlauncher.ui.pickList
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.styleDialog
import dev.vulcanlauncher.ui.surfaceColors
import dev.vulcanlauncher.ui.symbol
import java.util.Calendar

/** What home (MainActivity) and the settings screen (SettingsActivity) share: settings, colours, dialogs. */
abstract class VulcanActivity : Activity() {
    private val l10n = L10n.Holder()
    private var localeOverride: String? = null

    override fun attachBaseContext(newBase: android.content.Context) {
        localeOverride = L10n.legacyOverride(newBase)
        super.attachBaseContext(L10n.applyLocaleContext(newBase))
    }

    override fun getResources(): android.content.res.Resources = l10n.get(super.getResources(), localeOverride)

    override fun onResume() {
        super.onResume()
        activeCount++
    }

    override fun onPause() {
        activeCount = (activeCount - 1).coerceAtLeast(0)
        super.onPause()
    }

    override fun onCreate(state: android.os.Bundle?) {
        super.onCreate(state)
        CrashLog.install(applicationContext)
        if (android.os.Build.VERSION.SDK_INT >= 27)
            WallpaperManager.getInstance(this).addOnColorsChangedListener(wallpaperColors!!, Handler(mainLooper))
        // Android 16 no longer dispatches onBackPressed for apps targeting API 36.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) {
                handleBack()
            }
        }
    }

    protected open fun handleBack() {
        finish()
    }

    @Deprecated("Legacy Android Back dispatch")
    @android.annotation.SuppressLint("GestureBackNavigation") // API 33+ uses the registered platform callback above.
    override fun onBackPressed() {
        handleBack()
    }

    /** Both gestures and the Permissions page show this before opening Android's grant screen. */
    fun requestActionAccess() {
        dialog()
            .setTitle(R.string.accessibility_title)
            .setMessage(R.string.accessibility_text)
            .setPositiveButton(R.string.agree_open_settings) { _, _ ->
                runCatching {
                    startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                    .onFailure { toast(R.string.no_app_handles) }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    fun showPrivacyPolicy() {
        val policy = resources.openRawResource(R.raw.privacy_policy).bufferedReader().use { it.readText() }
        dialog().setTitle(R.string.privacy_policy).setMessage(policy).setPositiveButton(R.string.ok, null).show()
    }

    lateinit var store: Store
    lateinit var looks: Looks
    lateinit var root: FrameLayout
    internal var activeSnackbar: (() -> Unit)? = null
    protected val hasRoot
        get() = ::root.isInitialized

    /** The launcher: this activity on home, the one under it in settings. */
    abstract val home: MainActivity
    var night = false
    val dp
        get() = resources.displayMetrics.density

    /** Material 3 colours for this activity, from the theme colour setting and the panel theme. */
    lateinit var m3: Palette
    /** Text and panel colours for drawer, folders, menus and settings. */
    val darkPanels
        get() =
            when (looks.str("drawerTheme")) {
                "dark" -> true
                "light" -> false
                else -> night
            }

    val panelText
        get() = m3.onSurface

    fun panelBg(alphaPercent: Int = 100, radius: Float = 16 * dp, color: Int = m3.surfaceContainer) =
        rounded(color and 0xFFFFFF or ((alphaPercent * 255 / 100) shl 24), radius)

    /** A colour setting; "system" gives [fallback], a Material colour role. */
    fun themed(key: String, fallback: Int) = if (looks.str(key) == "system") fallback else looks.color(key)

    /** System window insets, kept for overlays that draw edge to edge. */
    val insets = Rect()

    /** Effective "Screen orientation" value: natural landscape devices default to "auto" until explicitly set. */
    fun effectiveOrientation(): String {
        val choice = looks.str("orientation")
        val explicit = looks.raw("orientation") != null
        val uiModeType = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK
        val naturalLandscapeDevice =
            resources.configuration.smallestScreenWidthDp >= 600 ||
                uiModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
                uiModeType == android.content.res.Configuration.UI_MODE_TYPE_CAR
        return if (choice == "portrait" && !explicit && naturalLandscapeDevice) "auto" else choice
    }

    /** The "Screen orientation" setting. */
    fun applyOrientation() {
        requestedOrientation =
            when (effectiveOrientation()) {
                "portrait" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                "landscape" -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
    }

    /** A full-screen page (settings, the icon grid): the window and its system bars in the surface colour. */
    @Suppress("DEPRECATION")
    protected fun bars() {
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(m3.surface))
        window.statusBarColor = m3.surface
        window.navigationBarColor = m3.surface
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        val darkSurface = onColor(m3.surface) == Color.WHITE
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            // Ensure PhoneWindow has installed its DecorView before querying insetsController (API 35 NPE otherwise).
            window.decorView
            val light =
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (darkSurface) 0 else light, light)
        } else {
            val nav = if (android.os.Build.VERSION.SDK_INT >= 27) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
            window.decorView.systemUiVisibility = if (darkSurface) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or nav
        }
    }

    // shortcut: noticed on the next resume, so a live wallpaper that shifts colours while home shows doesn't recolour
    // it;
    // rebuild from the listener if that's ever wanted.
    private var wallpaperColorsChanged = false
    protected val wallpaperColorsDirty: Boolean
        get() = wallpaperColorsChanged

    private val wallpaperColors =
        if (android.os.Build.VERSION.SDK_INT >= 27)
            WallpaperManager.OnColorsChangedListener { _, which ->
                if (which and WallpaperManager.FLAG_SYSTEM != 0) wallpaperColorsChanged = true
            }
        else null

    /** Night mode and the palette, from the settings now. */
    fun recolor() {
        wallpaperColorsChanged = false
        night = computeNight()
        m3 = palette(this, darkPanels, looks.str("accent"), looks.colors(darkPanels))
    }

    /**
     * The palette of [surface] ("drawer", "now") with its accent role [accent]: its own when it has a background or
     * accent of its own ([surfaceColors]), else [m3].
     */
    fun surfacePalette(surface: String, accent: String? = null): Palette =
        surfaceColors(darkPanels, looks.colors(false), looks.colors(true), surface, accent)?.let(::ownPalette) ?: m3

    /** A surface's own palette, from [surfaceColors]: whether it's dark, and its colours. */
    fun ownPalette(own: Pair<Boolean, Map<String, Int>>): Palette {
        val theme = looks.str("accent")
        // AMOLED is black by definition; a light background of its own takes the wallpaper's colours instead.
        return palette(this, own.first, if (theme == "amoled" && !own.first) "system" else theme, own.second)
    }

    /** TalkBack (or another touch explorer) is on: it can't drag handles, so resizing offers a list instead. */
    val touchExploring
        get() = getSystemService(android.view.accessibility.AccessibilityManager::class.java).isTouchExplorationEnabled

    // Light or dark text by the dialog's own background (styleDialog), which custom colours can flip from the scheme's.
    /** A picker or form: [dialog] as a bottom sheet (see styleDialog). */
    fun sheet() = dialog(sheet = true)

    fun dialog(sheet: Boolean = false): AlertDialog.Builder =
        object :
            AlertDialog.Builder(
                this,
                (onColor(m3.surfaceHigh) == Color.WHITE).let { dark ->
                    when {
                        m3.housing -> if (dark) R.style.VulcanDialogApplianceDark else R.style.VulcanDialogAppliance
                        else -> if (dark) R.style.VulcanDialogDark else R.style.VulcanDialog
                    }
                },
            ) {
            // Styled before the first frame: built (buttons included) without showing, so it never flashes unstyled.
            override fun create(): AlertDialog =
                super.create().also { d ->
                    d.create()
                    styleDialog(d, sheet)
                    // The dim is this window's, not each dialog's: a dialog opened from another (a menu item, a
                    // picker's next
                    // step) then takes its place over a steady dim. With their own, the dim faded out and back in
                    // between them.
                    d.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    dialogs += d
                    d.window
                        ?.decorView
                        ?.addOnAttachStateChangeListener(
                            object : View.OnAttachStateChangeListener {
                                override fun onViewAttachedToWindow(v: View) {
                                    dialogScrim(true)
                                    if (sheet) {
                                        for (prev in sheets) {
                                            if (prev !== d) {
                                                prev.window?.decorView?.animate()?.alpha(0f)?.setDuration(100)?.start()
                                            }
                                        }
                                        if (d !in sheets) sheets += d
                                        v.alpha = 1f
                                    }
                                }

                                // Posted: a dialog opened from this one is already showing by then, but not attached
                                // yet.
                                override fun onViewDetachedFromWindow(v: View) {
                                    if (sheet) {
                                        sheets.remove(d)
                                        sheets.lastOrNull()?.window?.decorView?.let { under ->
                                            under.animate().cancel()
                                            under.animate().alpha(1f).setDuration(120).start()
                                        }
                                    }
                                    root.post {
                                        dialogs.removeAll { !it.isShowing }
                                        if (dialogs.isEmpty()) dialogScrim(false)
                                    }
                                }
                            },
                        )
                }
        }

    /** Open dialogs; full-screen ones built without [dialog] add and remove themselves. */
    val dialogs = mutableSetOf<android.app.Dialog>()

    /** Open bottom sheets in stack order; an underlying sheet fades out while a nested sheet sits above it. */
    private val sheets = ArrayList<AlertDialog>()

    /** Rotation or a theme change rebuilds the activity: its dialogs close with it, or their windows leak. */
    override fun onDestroy() {
        if (android.os.Build.VERSION.SDK_INT >= 27)
            WallpaperManager.getInstance(this).removeOnColorsChangedListener(wallpaperColors!!)
        sheets.clear()
        dialogs.toList().forEach { it.dismiss() }
        super.onDestroy()
    }

    private var scrim: View? = null

    /**
     * The dim behind open dialogs (50%, so a sheet's top edge stands out from the drawer behind it), faded in and out.
     */
    protected fun dialogScrim(on: Boolean) {
        val v = scrim ?: View(this).apply { setBackgroundColor(0x80000000.toInt()) }.also { scrim = it }
        if (on && v.parent !== root) {
            (v.parent as? ViewGroup)?.removeView(v)
            v.alpha = 0f
            root.addView(v, FrameLayout.LayoutParams(-1, -1))
        }
        v.animate().alpha(if (on) 1f else 0f).setDuration(150).withEndAction { if (!on) root.removeView(v) }.start()
    }

    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    fun toast(id: Int, vararg args: Any?) = toast(getString(id, *args))

    private fun computeNight(): Boolean {
        val sys = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val cal = Calendar.getInstance()
        if (looks.nightMode() == NightMode.SUN) {
            val lat = looks.raw("lat")?.toDoubleOrNull()
            val lon = looks.raw("lon")?.toDoubleOrNull()
            val offset = cal.timeZone.getOffset(cal.timeInMillis) / 3_600_000.0
            val sun =
                if (lat != null && lon != null) sunTimes(lat, lon, cal.get(Calendar.DAY_OF_YEAR), offset) else null
            // Without a location yet, fall back to the manual schedule.
            if (sun != null) return isNightSun(cal.get(Calendar.HOUR_OF_DAY) + cal.get(Calendar.MINUTE) / 60.0, sun)
        }
        val mode = looks.nightMode().takeIf { it != NightMode.SUN } ?: NightMode.SCHEDULE
        val minute = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return isNight(mode, minute, looks.minutes("nightStart"), looks.minutes("nightEnd"), sys)
    }

    fun pickApp(title: String, only: (App) -> Boolean = { true }, onPicked: (App) -> Unit) = home.run {
        val list = repo.apps.values.filter(only).sortedWith(compareBy(labelOrder()) { repo.label(it) })
        this@VulcanActivity.pickList(
            title,
            list.map {
                dev.vulcanlauncher.icons.withProfileBadge(
                    this@VulcanActivity,
                    repo.icon(it),
                    repo.badgeKey(it.pkg, it.serial),
                ) to if (repo.spaces.isWork(it)) getString(R.string.work_app, repo.label(it)) else repo.label(it)
            },
            appIcon = true,
        ) {
            onPicked(list[it])
        }
    }

    /**
     * [folder]: a folder's swipe, which may also open its first item ("first") or the folder itself (listed last,
     * "folder"). [shortcut]: offer app shortcuts.
     */
    fun pickAction(title: String, folder: Boolean = false, shortcut: Boolean = true, onPicked: (String) -> Unit) {
        val extra =
            listOfNotNull<Triple<String, Int, () -> Unit>>(
                Triple("carousel", R.string.jump_to_page_item) {
                    sheet()
                        .setTitle(R.string.page)
                        .setItems(Array(home.pageLayout.pages) { getString(R.string.page_n, it + 1) }) { _, p ->
                            onPicked("page:$p")
                        }
                        .show()
                },
                Triple("apps", R.string.open_app_item) {
                    pickApp(getString(R.string.open_app)) { onPicked("app:${it.key}") }
                },
                Triple("globe", R.string.open_website_item) { askWebsiteUrl(onPicked = onPicked) },
                Triple("bolt", R.string.intent_uri_item) { askIntentUri(onPicked = onPicked) },
                if (shortcut) Triple("link", R.string.app_shortcut_item) { pickShortcut(onPicked) } else null,
                if (folder) Triple("apps", R.string.action_first_in_folder) { onPicked("first") } else null,
                if (folder) Triple("folder", R.string.action_open_folder) { onPicked("folder") } else null,
            )
        val rows =
            ACTIONS.zip(ACTION_NAMES).map { (a, n) -> ACTION_SYMBOLS[a]?.let { symbol(it) } to getString(n) } +
                extra.map { symbol(it.first) to getString(it.second) }
        pickList(title, rows) { i -> if (i < ACTIONS.size) onPicked(ACTIONS[i]) else extra[i - ACTIONS.size].third() }
    }

    /**
     * Prompts for a website URL to open in the default browser on swipe/gesture (#165), starting from [current]. An
     * address that can't be used stays in the field to be corrected.
     */
    fun askWebsiteUrl(current: String = "", onPicked: (String) -> Unit) =
        askUri(
            R.string.open_website_item,
            R.string.open_website_hint,
            current,
            R.string.open_website_invalid,
            { normalizeUrlInput(it)?.let { url -> "url:$url" } },
            onPicked,
        )

    /**
     * Prompts for a custom Intent URI (#295), starting from [current] (a "uri:" action, or the URI itself): the way in
     * for an app with no launcher icon of its own. One that can't be used stays in the field to be corrected.
     */
    fun askIntentUri(current: String = "", onPicked: (String) -> Unit) =
        askUri(
            R.string.intent_uri_item,
            R.string.intent_uri_hint,
            current.removePrefix(URI_ACTION),
            R.string.intent_uri_invalid,
            { intentUriCode(it, packageName) },
            onPicked,
        )

    /**
     * A one-field prompt for a stored action code: [validate] reads what was typed, and null it refuses keeps the
     * field.
     */
    private fun askUri(
        title: Int,
        hint: Int,
        current: String,
        invalid: Int,
        validate: (String) -> String?,
        onPicked: (String) -> Unit,
    ) {
        val input =
            field(current, getString(hint)).apply {
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
                setSelection(length())
            }
        val box =
            android.widget.FrameLayout(this).apply {
                val p = (24 * dp).toInt()
                setPadding(p, (12 * dp).toInt(), p, (4 * dp).toInt())
                addView(input, android.widget.FrameLayout.LayoutParams(-1, -2))
            }
        val d =
            sheet()
                .setTitle(title)
                .setView(box)
                .setPositiveButton(R.string.save, null)
                .setNegativeButton(R.string.cancel, null)
                .show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val code = validate(input.text.toString())
            if (code == null) toast(invalid)
            else {
                d.dismiss()
                onPicked(code)
            }
        }
    }

    /** Waiting for the shortcut screen [pickShortcut] opened. */
    private var onShortcutMade: ((String) -> Unit)? = null

    /**
     * An app shortcut for an action: one the app lists ("New tab"), or one its shortcut screen makes ("Direct dial").
     * It's pinned, as home's are, so it keeps working. Android only lets the default home app open shortcuts.
     */
    fun pickShortcut(onPicked: (String) -> Unit) {
        if (!runCatching { home.launcherApps.hasShortcutHostPermission() }.getOrDefault(false)) {
            toast(R.string.shortcut_requires_home)
            return
        }
        pickApp(getString(R.string.app_shortcut)) { app ->
            val listed = home.repo.shortcutsFor(app)
            // PackageManager only queries the personal profile and startActivityForResult launches in it: skip
            // mismatched personal-profile shortcut makers for non-personal apps (#42) and Vulcan's own shortcut screen.
            val makers =
                if (app.info.user != android.os.Process.myUserHandle()) emptyList()
                else
                    packageManager
                        .queryIntentActivities(
                            android.content.Intent(android.content.Intent.ACTION_CREATE_SHORTCUT).setPackage(app.pkg),
                            0,
                        )
                        .filter { it.activityInfo.exported && it.activityInfo.packageName != packageName }
            if (listed.isEmpty() && makers.isEmpty()) {
                toast(R.string.no_app_shortcuts, home.repo.label(app))
                return@pickApp
            }
            val rows =
                listed.map { home.repo.shortcutIcon(it) to (it.shortLabel ?: "") } +
                    makers.map { it.loadIcon(packageManager) to it.loadLabel(packageManager) }
            pickList(home.repo.label(app), rows, appIcon = true) { i ->
                if (i < listed.size)
                    listed[i].let { s ->
                        home.syncPins(s.`package`, app.serial, also = s.id)
                        onPicked(shortcutCode(s.`package`, s.id, app.serial))
                    }
                else
                    makers[i - listed.size].activityInfo.let { a ->
                        onShortcutMade = onPicked
                        handOffs.launch(
                            this,
                            REQ_ACTION_SHORTCUT,
                            android.content
                                .Intent(android.content.Intent.ACTION_CREATE_SHORTCUT)
                                .setComponent(android.content.ComponentName(a.packageName, a.name)),
                        )
                    }
            }
        }
    }

    /** The hand-offs this activity waits on: home's outlive its process, Settings' its rotations. */
    abstract val handOffs: HandOffs

    /**
     * The end of the shortcut screen [pickShortcut] opened ([ok]: it answered). Accepting a pin request pins it; a
     * pre-Android 8 answer becomes an "intent:" action (#260); a failed launch says so. ponytail: the waiting callback
     * is lost if this activity is rebuilt meanwhile (rotation), so the pick is dropped.
     */
    fun shortcutMade(ok: Boolean, data: android.content.Intent?, end: HandOffEnd) {
        val done = onShortcutMade.also { onShortcutMade = null } ?: return
        if (end == HandOffEnd.FAILED) return toast(R.string.shortcut_unavailable)
        if (!ok || data == null) return
        val req = runCatching { home.launcherApps.getPinItemRequest(data) }.getOrNull()
        if (req == null) {
            legacyShortcut(data)?.let { done(it.code) }
            return
        }
        val s = req.shortcutInfo ?: return
        if (home.repo.isProfileHidden(s.userHandle)) {
            toast(R.string.shortcut_unavailable)
            return
        }
        // The default home app can change while the other app's screen is open.
        if (runCatching { req.accept() }.getOrDefault(false))
            done(shortcutCode(s.`package`, s.id, home.um.getSerialNumberForUser(s.userHandle)))
        else toast(R.string.shortcut_requires_home)
    }

    /**
     * True when the palette would change now: night mode (the time passed a boundary, the system theme flipped), or the
     * wallpaper's colours when the theme colour comes from them.
     */
    fun themeChanged() =
        computeNight() != night ||
            wallpaperColorsChanged && followsWallpaper(looks.str("accent"), android.os.Build.VERSION.SDK_INT)

    companion object {
        /** Count of resumed Vulcan activities; lets background trim/GC skip while Settings or IconGrid is open. */
        var activeCount = 0
            private set
    }
}
