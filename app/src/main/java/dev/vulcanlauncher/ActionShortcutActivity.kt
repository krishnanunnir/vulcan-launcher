package dev.vulcanlauncher

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import dev.vulcanlauncher.icons.Symbol
import dev.vulcanlauncher.model.ACTION_LIST
import kotlin.math.roundToInt

/**
 * Exposes Vulcan's built-in launcher actions via `ACTION_CREATE_SHORTCUT` so external tools (KWGT, Tasker, macro apps)
 * can trigger safe launcher actions (App drawer, Search, Lock screen, Toggle dock, etc.).
 */
class ActionShortcutActivity : Activity() {
    companion object {
        const val ACTION_RUN = "dev.vulcanlauncher.action.RUN_ACTION"
        const val EXTRA_ACTION = "action"
    }

    private val l10n = L10n.Holder()
    private var localeOverride: String? = null
    private var dialog: AlertDialog? = null

    override fun attachBaseContext(newBase: Context) {
        localeOverride = L10n.legacyOverride(newBase)
        super.attachBaseContext(L10n.applyLocaleContext(newBase))
    }

    override fun getResources(): android.content.res.Resources = l10n.get(super.getResources(), localeOverride)

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(applicationContext)
        if (savedInstanceState != null) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        val actions = ACTION_LIST.filter { it.code != "none" }
        val labels = actions.map { getString(it.name) }.toTypedArray()
        dialog =
            AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.launcher_action)
                .setItems(labels) { _, which ->
                    val picked = actions[which]
                    val launch =
                        Intent(this, MainActivity::class.java)
                            .setAction(ACTION_RUN)
                            .putExtra(EXTRA_ACTION, picked.code)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    val size = (48 * resources.displayMetrics.density).roundToInt().coerceAtLeast(48)
                    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                    val c = Canvas(bmp)
                    val bg =
                        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                            color = 0xFF2A2A28.toInt()
                        }
                    c.drawCircle(size / 2f, size / 2f, size / 2f, bg)
                    val symSize = (size * 0.55f).roundToInt()
                    val sym = Symbol(picked.symbol, Color.WHITE, symSize)
                    val pad = (size - symSize) / 2
                    sym.setBounds(pad, pad, pad + symSize, pad + symSize)
                    sym.draw(c)
                    val result =
                        Intent()
                            .putExtra(Intent.EXTRA_SHORTCUT_INTENT, launch)
                            .putExtra(Intent.EXTRA_SHORTCUT_NAME, labels[which])
                            .putExtra(Intent.EXTRA_SHORTCUT_ICON, bmp)
                    setResult(RESULT_OK, result)
                    finish()
                }
                .setOnCancelListener {
                    setResult(RESULT_CANCELED)
                    finish()
                }
                .show()
    }

    override fun onDestroy() {
        dialog?.dismiss()
        dialog = null
        super.onDestroy()
    }
}
