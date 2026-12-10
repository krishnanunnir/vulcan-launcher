package dev.vulcanlauncher.home

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import android.view.View
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.folderSwipeOpens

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
            } catch (e: Exception) {
                unavailableToast(item) ?: toast(R.string.cant_open_activity)
            }
        else -> repo.app(item)?.let { launch(it, v) } ?: unavailableToast(item) ?: toast(R.string.app_not_installed)
    }
}

/** For a greyed item (#173): Android still has its app, it just can't open now. Null when it doesn't. */
private fun MainActivity.unavailableToast(item: Item) =
    repo.appInfo(item)?.let { toast(R.string.app_unavailable, it.loadLabel(packageManager)) }

/**
 * Standard Launcher3/Nova main-launcher intent for a personal-profile app (`ACTION_MAIN` + `CATEGORY_LAUNCHER` +
 * `NEW_TASK | RESET_TASK_IF_NEEDED`). Launching personal apps directly via `startActivity` matches stock/Nova behavior
 * on OEM dialers (#179) while cross-profile apps still route through `LauncherApps.startMainActivity`.
 */
internal fun mainLaunchIntent(component: ComponentName, sourceBounds: Rect?): Intent =
    Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(component)
        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        .apply { if (sourceBounds != null) this.sourceBounds = sourceBounds }

fun MainActivity.launch(a: App, v: View?) {
    var target = a
    val opts = launchOptions(v)
    val rect = bounds(v)
    var err: Throwable? = null
    val myUser = Process.myUserHandle()
    fun startApp(app: App): Boolean {
        if (app.info.user == myUser) {
            val direct = runCatching {
                startActivity(mainLaunchIntent(app.info.componentName, rect), opts)
            }
                .onFailure { err = it }
            if (direct.isSuccess) return true
        }
        return runCatching { launcherApps.startMainActivity(app.info.componentName, app.info.user, rect, opts) }
            .onFailure { err = it }
            .isSuccess
    }
    var ok = startApp(target)
    // If an app switched its dynamic <activity-alias> before onPackageChanged arrived (#200), resolve live and retry.
    if (!ok) {
        val fresh = runCatching {
            repo.activities(a.pkg, a.info.user)
        }
            .getOrNull()
            ?.singleOrNull()
            ?.takeIf { it.cls != a.cls }
        if (fresh != null) {
            ok = startApp(fresh)
            if (ok) {
                target = fresh
                refreshSwappedPackage(a.pkg)
            }
        }
    }
    if (!ok) {
        android.util.Log.w("Vulcan", "can't launch ${a.key}", err)
        toast(R.string.cant_open, repo.label(a))
        return
    }
    store.countLaunch(target.key)
    if (drawerOrNull?.visible == true && looks.on("closeAfterLaunch")) drawerOrNull?.hide()
}

/**
 * ActivityOptions opting in to launching an activity from a PendingIntent / IntentSender while Vulcan is in the
 * foreground (required on Android 14–16 when targeting SDK 34+).
 */
fun balActivityOptions(): Bundle? =
    if (Build.VERSION.SDK_INT >= 34) {
        val mode =
            if (Build.VERSION.SDK_INT >= 36) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
            else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode).toBundle()
    } else null

/** Sends this [PendingIntent] with foreground BAL opt-in on Android 14+. */
fun PendingIntent.sendAllowed() {
    val opts = balActivityOptions()
    if (opts != null && Build.VERSION.SDK_INT >= 34) send(opts) else send()
}

fun MainActivity.startShortcut(pkg: String, id: String, user: UserHandle, v: View?) {
    runCatching { launcherApps.startShortcut(pkg, id, bounds(v), launchOptions(v), user) }
        .onFailure {
            android.util.Log.w("Vulcan", "can't start shortcut $pkg/$id", it)
            toast(R.string.shortcut_unavailable)
        }
}

fun MainActivity.launchOptions(v: View?): Bundle? =
    when (looks.str("launchAnim")) {
        "zoom" -> v?.let { ActivityOptions.makeScaleUpAnimation(it, 0, 0, it.width, it.height).toBundle() }
        "reveal" -> v?.let { ActivityOptions.makeClipRevealAnimation(it, 0, 0, it.width, it.height).toBundle() }
        "fade" -> ActivityOptions.makeCustomAnimation(this, android.R.anim.fade_in, android.R.anim.fade_out).toBundle()
        "slideUp" -> ActivityOptions.makeCustomAnimation(this, R.anim.slide_up_in, R.anim.stay).toBundle()
        "slideLeft" ->
            ActivityOptions.makeCustomAnimation(this, android.R.anim.slide_in_left, android.R.anim.slide_out_right)
                .toBundle()
        "none" -> ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle()
        else -> null
    }

private fun bounds(v: View?): Rect? = v?.let {
    val loc = IntArray(2).also { l -> it.getLocationOnScreen(l) }
    Rect(loc[0], loc[1], loc[0] + it.width, loc[1] + it.height)
}
