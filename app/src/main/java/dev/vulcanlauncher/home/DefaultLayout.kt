package dev.vulcanlauncher.home

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.MediaStore
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.model.DOCK
import dev.vulcanlauncher.model.Item

// What a fresh install puts on home.

/**
 * Matches a resolved intent handler (`handlerPkg`, `handlerCls`, `handlerTargetCls`) against launchable [candidates],
 * preferring exact component/target activity matches over arbitrary package matches. Prevents multi-activity packages
 * like `com.android.contacts` (which exposes both Contacts and Phone/Dialer on Vivo/iQOO/MIUI) from picking the
 * Contacts tab for `ACTION_DIAL` (#179).
 */
internal fun <T> pickDefaultActivity(
    candidates: List<T>,
    handlerPkg: String,
    handlerCls: String?,
    handlerTargetCls: String? = null,
    pkgOf: (T) -> String,
    clsOf: (T) -> String,
    preferDialer: Boolean = false,
): T? {
    val inPkg = candidates.filter { pkgOf(it) == handlerPkg }
    if (inPkg.isEmpty()) return null
    if (inPkg.size == 1) return inPkg[0]
    if (!handlerCls.isNullOrEmpty()) {
        inPkg
            .firstOrNull { clsOf(it) == handlerCls }
            ?.let {
                return it
            }
    }
    if (!handlerTargetCls.isNullOrEmpty()) {
        inPkg
            .firstOrNull { clsOf(it) == handlerTargetCls }
            ?.let {
                return it
            }
    }
    if (preferDialer) {
        inPkg
            .firstOrNull {
                val simple = clsOf(it).substringAfterLast('.').lowercase()
                ("dial" in simple || "phone" in simple) && "contact" !in simple && "people" !in simple
            }
            ?.let {
                return it
            }
    }
    return inPkg[0]
}

/** A fresh install's layout, as Nova sets it up: a five-app dock, mail and photos above it, settings top right. */
fun MainActivity.defaultLayout(): MutableList<Item> {
    val me = repo.serial(Process.myUserHandle())
    val ownApps = repo.apps.values.filter { it.serial == me }
    fun role(category: String) = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, category)
    fun apps(vararg slots: List<Intent>) =
        slots
            .mapNotNull { intents ->
                intents.firstNotNullOfOrNull { intent ->
                    // The user's default first; with no default set, resolveActivity returns the chooser, so fall back
                    // to any handler.
                    val handlers =
                        listOfNotNull(packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)) +
                            packageManager.queryIntentActivities(intent, 0)
                    val dialer = intent.action == Intent.ACTION_DIAL
                    handlers.firstNotNullOfOrNull { r ->
                        pickDefaultActivity(
                            ownApps,
                            r.activityInfo.packageName,
                            r.activityInfo.name,
                            r.activityInfo.targetActivity,
                            pkgOf = { it.pkg },
                            clsOf = { it.cls },
                            preferDialer = dialer,
                        )
                    }
                }
            }
            .distinctBy { it.key }
    val smsPkg = runCatching { android.provider.Telephony.Sms.getDefaultSmsPackage(this) }.getOrNull()
    val smsSlot =
        listOfNotNull(smsPkg?.let { packageManager.getLaunchIntentForPackage(it) }) +
            listOf(role(Intent.CATEGORY_APP_MESSAGING))
    val browserSlot =
        listOf(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com")),
            role(Intent.CATEGORY_APP_BROWSER),
        )
    val dock =
        apps(
                listOf(Intent(Intent.ACTION_DIAL)),
                smsSlot,
                listOf(role(Intent.CATEGORY_APP_MAPS)),
                browserSlot,
                listOf(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)),
            )
            .take(looks.dockCols)
    val home =
        apps(listOf(role(Intent.CATEGORY_APP_EMAIL)), listOf(role(Intent.CATEGORY_APP_GALLERY))).filter { a ->
            dock.none { it.key == a.key }
        }
    return (dock.mapIndexed { i, a -> Item(DOCK, i, 0, pkg = a.pkg, cls = a.cls, user = a.serial) } +
            home.mapIndexed { i, a ->
                Item(0, i * sub, (looks.rows - 1) * sub, sub, sub, pkg = a.pkg, cls = a.cls, user = a.serial)
            } +
            Item(0, (looks.cols - 1) * sub, 0, sub, sub, action = "settings"))
        .toMutableList()
}
