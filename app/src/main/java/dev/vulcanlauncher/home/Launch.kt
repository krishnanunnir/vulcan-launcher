package dev.vulcanlauncher.home

import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.OvalShape
import android.os.Build
import android.os.Bundle
import android.os.UserHandle
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.icons.IconImage
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.LEGACY_INTENT
import dev.vulcanlauncher.model.folderSwipeOpens
import dev.vulcanlauncher.model.intentUriAction
import dev.vulcanlauncher.model.shortcutCode
import kotlin.math.hypot

// Starting what a home or drawer icon stands for: an app, a shortcut, an activity, an action or a folder.

fun MainActivity.open(item: Item, v: View?) {
    when {
        item.folder ->
            if (folderSwipeOpens(item.swipe, looks.on("folderSwipe"))) item.children.firstOrNull()?.let { open(it, v) }
            else openFolder(item)
        item.isAction -> homeMenus.perform(item.action)
        item.isShortcut -> startShortcut(item.pkg, item.shortcutId, repo.userOf(item.user), v)
        item.action == "activity" ->
            try {
                startActivity(
                    Intent().setComponent(ComponentName(item.pkg, item.cls)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    launchOptions(v),
                )
                leftForApp()
            } catch (e: Exception) {
                endCircle()
                unavailableToast(item) ?: toast(R.string.cant_open_activity)
            }
        else -> repo.app(item)?.let { launch(it, v) } ?: unavailableToast(item) ?: toast(R.string.app_not_installed)
    }
}

/** For a greyed item (#173): Android still has its app, it just can't open now. Null when it doesn't. */
private fun MainActivity.unavailableToast(item: Item) =
    repo.appInfo(item)?.let { toast(R.string.app_unavailable, it.loadLabel(packageManager)) }

fun MainActivity.launch(a: App, v: View?) {
    var target = a
    val opts = launchOptions(v)
    val rect = bounds(v)
    var err: Throwable? = null
    var ok = runCatching {
        launcherApps.startMainActivity(target.info.componentName, target.info.user, rect, opts)
    }
        .onFailure { err = it }
        .isSuccess
    // If an app switched its dynamic <activity-alias> before onPackageChanged arrived (#200), resolve live and retry.
    if (!ok) {
        val activities = runCatching { repo.activities(a.pkg, a.info.user) }.getOrNull().orEmpty()
        val main = packageManager.getLaunchIntentForPackage(a.pkg)?.component?.className
        val fresh =
            activities.firstOrNull { it.cls == main && it.cls != a.cls } ?: activities.firstOrNull { it.cls != a.cls }
        if (fresh != null) {
            ok =
                runCatching { launcherApps.startMainActivity(fresh.info.componentName, fresh.info.user, rect, opts) }
                    .onFailure { err = it }
                    .isSuccess
            if (ok) {
                target = fresh
                refreshSwappedPackage(a.pkg)
            }
        }
    }
    if (!ok) {
        endCircle()
        android.util.Log.w("Vulcan", "can't launch ${a.key}", err)
        toast(R.string.cant_open, repo.label(a))
        return
    }
    store.countLaunch(target.key)
    if (drawerOrNull?.visible == true && looks.on("closeAfterLaunch")) drawerOrNull?.hide()
    leftForApp()
}

/**
 * An app or shortcut opened from home or the drawer: the dock follows dockAfterLaunch once home is gone (HomeChrome).
 */
internal fun MainActivity.leftForApp() = chrome.launched()

/**
 * ActivityOptions opting in to launching an activity from a PendingIntent / IntentSender while Vulcan is in the
 * foreground (required on Android 14–16 when targeting SDK 34+).
 */
fun balActivityOptions(): Bundle? =
    if (Build.VERSION.SDK_INT >= 34) {
        val mode =
            if (Build.VERSION.SDK_INT >= 36) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
            else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode).toBundle()
    } else null

/** Sends this [PendingIntent] with foreground BAL opt-in on Android 14+. */
fun PendingIntent.sendAllowed() {
    val opts = balActivityOptions()
    if (opts != null && Build.VERSION.SDK_INT >= 34) send(opts) else send()
}

fun MainActivity.startShortcut(pkg: String, id: String, user: UserHandle, v: View?): Boolean = runCatching {
    launcherApps.startShortcut(pkg, id, bounds(v), launchOptions(v), user)
}
    .onSuccess {
        // Counted as apps are, for the drawer's suggested shortcuts.
        store.countLaunch(shortcutCode(pkg, id, repo.serial(user)))
        if (overlays.panel?.kind == OverlayKind.FOLDER) closeOverlay(animate = false)
        if (drawerOrNull?.visible == true && looks.on("closeAfterLaunch")) drawerOrNull?.hide(animate = false)
        leftForApp()
    }
    .onFailure {
        endCircle()
        android.util.Log.w("Vulcan", "can't start shortcut $pkg/$id", it)
        toast(R.string.shortcut_unavailable)
    }
    .isSuccess

fun MainActivity.launchOptions(v: View?): Bundle? =
    when (looks.str("launchAnim")) {
        "zoom" -> v?.let { ActivityOptions.makeScaleUpAnimation(it, 0, 0, it.width, it.height).toBundle() }
        "reveal" -> v?.let { ActivityOptions.makeClipRevealAnimation(it, 0, 0, it.width, it.height).toBundle() }
        "circle" -> {
            v?.let(::circleFrom)
            ActivityOptions.makeCustomAnimation(this, R.anim.circle_in, R.anim.stay).toBundle()
        }
        "fade" -> ActivityOptions.makeCustomAnimation(this, android.R.anim.fade_in, android.R.anim.fade_out).toBundle()
        "slideUp" -> ActivityOptions.makeCustomAnimation(this, R.anim.slide_up_in, R.anim.stay).toBundle()
        "slideLeft" ->
            ActivityOptions.makeCustomAnimation(this, android.R.anim.slide_in_left, android.R.anim.slide_out_right)
                .toBundle()
        "none" -> ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle()
        else -> null
    }

/** Active Circle launch overlay cleanup (cancels the expand animator and removes the disc). */
private var clearCircle: (() -> Unit)? = null

/** Home is covered (stopped) or back (resumed): the Circle disc comes off. */
fun endCircle() {
    clearCircle?.invoke()
}

/**
 * Circle (Nova's CIRCLE): a disc in the colour of [v]'s icon grows from it over home while the app fades in on top
 * ([R.anim.circle_in]). Runs a 250 ms expand animator and holds via a zero-cost delayed cleanup until [endCircle] or
 * [CIRCLE_HOLD_MS] so it never spins a 4-second per-frame animator.
 */
private fun MainActivity.circleFrom(v: View) {
    endCircle()
    val icon = (v as? IconView)?.image ?: v
    val root = window.decorView as ViewGroup
    val at = IntArray(2).also(icon::getLocationInWindow)
    val cx = at[0] + icon.width / 2
    val cy = at[1] + icon.height / 2
    val from = minOf(icon.width, icon.height) / 2f
    val to = hypot(maxOf(cx, root.width - cx).toFloat(), maxOf(cy, root.height - cy).toFloat())
    val disc = ShapeDrawable(OvalShape()).apply { paint.color = (icon as? IconImage)?.iconColor() ?: m3.signal }
    root.overlay.add(disc)
    val grow = DecelerateInterpolator()
    lateinit var cleanup: () -> Unit
    val timeout = Runnable { cleanup() }
    val anim =
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 250L
            interpolator = grow
            addUpdateListener {
                val r = (from + (to - from) * (it.animatedValue as Float)).toInt()
                disc.setBounds(cx - r, cy - r, cx + r, cy + r)
            }
            start()
        }
    cleanup = {
        root.removeCallbacks(timeout)
        anim.cancel()
        root.overlay.remove(disc)
        if (clearCircle === cleanup) clearCircle = null
    }
    clearCircle = cleanup
    root.postDelayed(timeout, CIRCLE_HOLD_MS)
}

private const val CIRCLE_HOLD_MS = 4000L

private fun bounds(v: View?): Rect? = v?.let {
    val loc = IntArray(2).also { l -> it.getLocationOnScreen(l) }
    Rect(loc[0], loc[1], loc[0] + it.width, loc[1] + it.height)
}

/** A shortcut made the way apps did before Android 8 (Tasker's tasks): its "intent:" action, name and icon (#260). */
data class LegacyShortcut(val code: String, val label: String, val icon: String)

/**
 * The pre-Android 8 shortcut in an "add a shortcut" screen's answer [data]: EXTRA_SHORTCUT_INTENT, its name and its
 * icon, which is copied into Vulcan's files. Null without one, or when it would open one of Vulcan's own screens.
 */
@Suppress("DEPRECATION")
fun android.content.Context.legacyShortcut(data: Intent): LegacyShortcut? {
    val target =
        runCatching { data.getParcelableExtra<Intent>(Intent.EXTRA_SHORTCUT_INTENT) }.getOrNull()?.let(::untrusted)
            ?: return null
    if (target.component?.packageName == packageName || target.`package` == packageName) return null
    val name = runCatching { data.getStringExtra(Intent.EXTRA_SHORTCUT_NAME) }.getOrNull().orEmpty().take(200)
    val icon = runCatching {
        data.getParcelableExtra<android.graphics.Bitmap>(Intent.EXTRA_SHORTCUT_ICON)
            ?: data.getParcelableExtra<Intent.ShortcutIconResource>(Intent.EXTRA_SHORTCUT_ICON_RESOURCE)?.let {
                val res = packageManager.getResourcesForApplication(it.packageName)
                res.getDrawable(res.getIdentifier(it.resourceName, null, null), null).toBitmap()
            }
    }
        .getOrNull()
        ?.let(::saveShortcutIcon)
    return LegacyShortcut(
        LEGACY_INTENT + target.toUri(0),
        name.ifEmpty { getString(R.string.app_shortcut) },
        icon.orEmpty(),
    )
}

/**
 * [i] as it may be started: what the other app returned and nothing more, so no URI grants, selector or clip data ride
 * along, and it starts in a task of its own.
 */
private fun untrusted(i: Intent) =
    Intent(i).apply {
        selector = null
        clipData = null
        flags = Intent.FLAG_ACTIVITY_NEW_TASK
    }

private const val SHORTCUT_ICON_MAX_PX = 192

/**
 * Target `(width, height)` for a saved shortcut icon capped at [maxPx] on its longer side while preserving aspect
 * ratio; null for non-positive dimensions.
 */
fun scaledShortcutSize(width: Int, height: Int, maxPx: Int = SHORTCUT_ICON_MAX_PX): Pair<Int, Int>? {
    if (width <= 0 || height <= 0 || maxPx <= 0) return null
    val max = maxOf(width, height)
    if (max <= maxPx) return width to height
    val w = (width.toLong() * maxPx / max).toInt().coerceAtLeast(1)
    val h = (height.toLong() * maxPx / max).toInt().coerceAtLeast(1)
    return w to h
}

/**
 * Writes a shortcut PNG into [dir] using [write], deleting the file and returning null if [write] returns false or
 * throws so failed saves never leave 0-byte orphan PNGs behind.
 */
fun writeShortcutPng(dir: java.io.File, write: (java.io.OutputStream) -> Boolean): java.io.File? {
    dir.mkdirs()
    val f = java.io.File(dir, "${java.util.UUID.randomUUID()}.png")
    return try {
        val ok = f.outputStream().use(write)
        if (!ok) {
            f.delete()
            null
        } else f
    } catch (_: Exception) {
        f.delete()
        null
    }
}

private fun android.graphics.drawable.Drawable.toBitmap(): android.graphics.Bitmap {
    val side = SHORTCUT_ICON_MAX_PX
    val b = android.graphics.Bitmap.createBitmap(side, side, android.graphics.Bitmap.Config.ARGB_8888)
    setBounds(0, 0, side, side)
    draw(android.graphics.Canvas(b))
    return b
}

/** Writes a legacy shortcut's icon into Vulcan's files, as a custom icon ("uri:file://…") the item wears. */
// ponytail: the file stays when its shortcut is removed (a few KB each); sweep files/shortcut-icons against the
// layout if people add many.
private fun android.content.Context.saveShortcutIcon(b: android.graphics.Bitmap): String? = runCatching {
    if (b.isRecycled) return@runCatching null
    val (w, h) = scaledShortcutSize(b.width, b.height) ?: return@runCatching null
    val sw =
        if (b.config == android.graphics.Bitmap.Config.HARDWARE)
            b.copy(android.graphics.Bitmap.Config.ARGB_8888, false) ?: return@runCatching null
        else b
    try {
        val out =
            if (w != sw.width || h != sw.height) android.graphics.Bitmap.createScaledBitmap(sw, w, h, true) else sw
        try {
            writeShortcutPng(java.io.File(filesDir, "shortcut-icons")) {
                    out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                ?.let { "uri:" + android.net.Uri.fromFile(it) }
        } finally {
            if (out !== sw) out.recycle()
        }
    } finally {
        if (sw !== b) sw.recycle()
    }
}
    .getOrNull()

/** Opens a legacy shortcut's "intent:" [code], read again as untrusted (it may come from a backup). */
fun MainActivity.startLegacyShortcut(code: String): Boolean {
    val i =
        runCatching { Intent.parseUri(code.removePrefix(LEGACY_INTENT), 0) }.getOrNull()?.let(::untrusted)
            ?: run {
                toast(R.string.shortcut_unavailable)
                return false
            }
    val target = i.component?.packageName ?: i.`package` ?: i.resolveActivity(packageManager)?.packageName
    if (target == null || target == packageName) {
        toast(R.string.shortcut_unavailable)
        return false
    }
    return runCatching { startActivity(i) }
        .onSuccess { leftForApp() }
        .onFailure {
            android.util.Log.w("Vulcan", "can't start legacy shortcut", it)
            toast(R.string.shortcut_unavailable)
        }
        .isSuccess
}

/**
 * Opens a "uri:" action's custom Intent URI (#295), read again as untrusted: no selector, no URI grant, and never one
 * of Vulcan's own screens (see [dev.vulcanlauncher.model.parseIntentUri]). Its flags say only how the app opens,
 * NEW_TASK puts it in a task of its own as a launcher's start is, and an activity its app doesn't share is refused
 * rather than left for Android to refuse.
 */
fun MainActivity.startIntentUri(code: String): Boolean {
    val uri =
        intentUriAction(code, packageName)
            ?: run {
                toast(R.string.intent_uri_invalid)
                return false
            }
    val i =
        Intent().apply {
            if (uri.action.isNotEmpty()) action = uri.action
            if (uri.data.isNotEmpty()) setDataAndType(android.net.Uri.parse(uri.data), uri.type.ifEmpty { null })
            else if (uri.type.isNotEmpty()) type = uri.type
            if (uri.packageName.isNotEmpty()) `package` = uri.packageName
            uri.component?.let { setComponent(ComponentName(it.packageName, it.className)) }
            uri.categories.forEach { addCategory(it) }
            for (e in uri.extras) {
                when (e.kind) {
                    'S' -> putExtra(e.name, e.value)
                    'B' -> putExtra(e.name, e.value.toBoolean())
                    'i' -> putExtra(e.name, e.value.toIntOrNull() ?: 0)
                    'l' -> putExtra(e.name, e.value.toLongOrNull() ?: 0L)
                }
            }
            flags = uri.flags
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    // Never let an implicit or explicit custom intent resolve back to Vulcan's own activities (#295). Do not pre-check
    // getActivityInfo(...).exported: under Android 11+ package visibility without QUERY_ALL_PACKAGES, launcherless
    // third-party apps throw NameNotFoundException there even though startActivity() launches exported activities fine
    // and Android's AMS rejects non-exported activities with SecurityException.
    if (i.resolveActivity(packageManager)?.packageName == packageName) {
        toast(R.string.intent_uri_invalid)
        return false
    }
    return runCatching { startActivity(i) }
        .onSuccess {
            if (looks.on("closeAfterLaunch")) drawerOrNull?.hide(animate = false)
            leftForApp()
        }
        .onFailure {
            android.util.Log.w("Vulcan", "can't start custom intent uri", it)
            toast(R.string.no_app_handles)
        }
        .isSuccess
}
