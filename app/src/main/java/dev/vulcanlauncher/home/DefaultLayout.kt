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

/** A fresh install's layout, as Nova sets it up: a five-app dock, mail and photos above it, settings top right. */
fun MainActivity.defaultLayout(): MutableList<Item> {
    val me = repo.serial(Process.myUserHandle())
    fun role(category: String) = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, category)
    fun apps(vararg intents: Intent) =
        intents
            .mapNotNull { intent ->
                // The user's default first; with no default set, resolveActivity returns the chooser, so fall back
                // to any handler.
                val handlers =
                    listOfNotNull(packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)) +
                        packageManager.queryIntentActivities(intent, 0)
                handlers.firstNotNullOfOrNull { r ->
                    repo.apps.values.firstOrNull { it.pkg == r.activityInfo.packageName && it.serial == me }
                }
            }
            .distinctBy { it.key }
    val dock =
        apps(
                Intent(Intent.ACTION_DIAL),
                role(Intent.CATEGORY_APP_MESSAGING),
                role(Intent.CATEGORY_APP_MAPS),
                Intent(Intent.ACTION_VIEW, Uri.parse("https://")),
                Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
            )
            .take(looks.dockCols)
    val home =
        apps(role(Intent.CATEGORY_APP_EMAIL), role(Intent.CATEGORY_APP_GALLERY)).filter { a ->
            dock.none { it.key == a.key }
        }
    return (dock.mapIndexed { i, a -> Item(DOCK, i, 0, pkg = a.pkg, cls = a.cls, user = a.serial) } +
            home.mapIndexed { i, a ->
                Item(0, i * sub, (looks.rows - 1) * sub, sub, sub, pkg = a.pkg, cls = a.cls, user = a.serial)
            } +
            Item(0, (looks.cols - 1) * sub, 0, sub, sub, action = "settings"))
        .toMutableList()
}
