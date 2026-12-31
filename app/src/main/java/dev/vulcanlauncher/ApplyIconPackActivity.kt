package dev.vulcanlauncher

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import dev.vulcanlauncher.icons.iconPacks
import dev.vulcanlauncher.model.Looks

/**
 * Handles one-tap "Apply icon pack" intents from icon pack companion apps (`dev.vulcanlauncher.APPLY_ICON_THEME`,
 * `com.anddoes.launcher.SET_THEME`, `org.adw.launcher.SET_THEME`). Validates the target package against installed icon
 * packs and always confirms with the user before applying.
 */
class ApplyIconPackActivity : Activity() {
    companion object {
        const val ACTION_APPLY = "dev.vulcanlauncher.APPLY_ICON_THEME"
        const val ACTION_APEX = "com.anddoes.launcher.SET_THEME"
        const val ACTION_ADW = "org.adw.launcher.SET_THEME"

        private val PKG_EXTRAS =
            listOf(
                "packageName",
                "com.anddoes.launcher.THEME_PACKAGE_NAME",
                "org.adw.launcher.THEME_PACKAGE_NAME",
                Intent.EXTRA_PACKAGE_NAME,
            )
    }

    private val l10n = L10n.Holder()
    private var localeOverride: String? = null
    private var dialog: AlertDialog? = null

    override fun attachBaseContext(newBase: Context) {
        localeOverride = L10n.legacyOverride(newBase)
        super.attachBaseContext(L10n.applyLocaleContext(newBase))
    }

    override fun getResources(): android.content.res.Resources = l10n.get(super.getResources(), localeOverride)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(applicationContext)
        if (savedInstanceState != null) {
            finish()
            return
        }
        val packs = iconPacks(this)
        val caller = callingPackage?.takeIf { p -> packs.any { it.first == p } }
        val requested =
            caller
                ?: PKG_EXTRAS.firstNotNullOfOrNull { k ->
                    intent?.getStringExtra(k)?.trim()?.takeIf { it.isNotEmpty() }
                }
                ?: callingPackage
                ?: referrer?.host
        if (requested.isNullOrBlank()) {
            finish()
            return
        }
        val match = packs.firstOrNull { it.first == requested }
        if (match == null) {
            Toast.makeText(applicationContext, getString(R.string.icon_pack_unreadable), Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val (pkg, label) = match
        dialog =
            AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.apply_icon_pack)
                .setMessage(getString(R.string.apply_icon_pack_confirm, label))
                .setNegativeButton(R.string.cancel) { _, _ -> finish() }
                .setPositiveButton(R.string.apply_style_apply) { _, _ ->
                    val stillInstalled = iconPacks(this).any { it.first == pkg }
                    if (stillInstalled) {
                        Looks(this)["iconPack"] = pkg
                        MainActivity.running?.get()?.takeUnless { it.isDestroyed }?.stale = true
                        Toast.makeText(
                                applicationContext,
                                getString(R.string.icon_pack_applied, label),
                                Toast.LENGTH_SHORT,
                            )
                            .show()
                    } else {
                        Toast.makeText(applicationContext, getString(R.string.icon_pack_unreadable), Toast.LENGTH_SHORT)
                            .show()
                    }
                    finish()
                }
                .setOnCancelListener { finish() }
                .show()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            dialog?.dismiss()
            dialog = null
            finish()
        }
    }

    override fun onDestroy() {
        dialog?.dismiss()
        dialog = null
        super.onDestroy()
    }
}
