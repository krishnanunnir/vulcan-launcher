package dev.vulcanlauncher.settings

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.vulcanlauncher.BackupProvider
import dev.vulcanlauncher.EntryActivity
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.SettingsActivity
import dev.vulcanlauncher.home.nowCards
import dev.vulcanlauncher.home.showQuickStart
import dev.vulcanlauncher.importer.importLaunchers
import dev.vulcanlauncher.model.choiceName
import dev.vulcanlauncher.model.choiceOf
import dev.vulcanlauncher.panel
import dev.vulcanlauncher.restoreBackup
import dev.vulcanlauncher.toastMissing
import dev.vulcanlauncher.ui.field
import dev.vulcanlauncher.ui.housingFace
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.well
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Backup & restore page and its four zero-scroll visual bottom sheets (following docs/SETTINGS-PATTERNS.md and the Look
 * & feel visual language).
 *
 * - 4 sections · 8 scannable [thumbRow] entries with live [android.graphics.Canvas] thumbnails:
 *     1. Automatic backups: Daily backups (3-slot ring sheet) + Backup folder (Phone -> Folder status sheet)
 *     2. Manual backup: Save a backup (setup snapshot + 2-up File / Send cards) + Restore from a file (confirmed)
 *     3. Style & migration: Style links (2-tab fixed-height [sheetTabDeck] for Share / Import) + Import from another
 *        launcher (1-tap to picker -> existing Import review)
 *     4. Start over: Quick start + Reset to defaults (centered confirm dialog)
 */
private enum class FolderState {
    OFF,
    PENDING,
    SYNCED,
    ERROR,
}

private fun SettingsActivity.folderState(): Triple<FolderState, String?, Long> {
    val name = store.backupFolder?.let { store.backupFolderName ?: "" }
    val saved = store.backupFolderSaved
    val state =
        when {
            name == null -> FolderState.OFF
            saved < 0 -> FolderState.ERROR
            saved == 0L -> FolderState.PENDING
            else -> FolderState.SYNCED
        }
    return Triple(state, name, saved)
}

private fun formatBackupDate(ms: Long): String = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(ms))

private fun formatShortDay(ms: Long): String = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(ms))

private fun formatShortTime(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

@Suppress("DEPRECATION")
private fun SettingsActivity.pickFile(req: Int) = runCatching {
    startActivityForResult(
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
        req,
    )
}
    .onFailure { toast(R.string.no_app_handles) }

@Suppress("DEPRECATION")
private fun SettingsActivity.pickFolder() = runCatching {
    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), MainActivity.REQ_BACKUP_FOLDER)
}
    .onFailure { toast(R.string.no_app_handles) }

@Suppress("DEPRECATION")
private fun SettingsActivity.createBackupFile() = runCatching {
    startActivityForResult(
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json")
            .putExtra(
                Intent.EXTRA_TITLE,
                "vulcan-backup-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())}.json",
            ),
        MainActivity.REQ_BACKUP,
    )
}
    .onFailure { toast(R.string.no_app_handles) }

/** The backup "Send to an app" writes, handed to another app through Android's share sheet (BackupProvider). */
internal fun SettingsActivity.sendBackup() {
    val name = "vulcan-backup-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())}.json"
    runCatching { BackupProvider.save(this, name, store.export(home.repo.apps.values.toList()).toByteArray()) }
        .onSuccess { uri ->
            val send =
                Intent(Intent.ACTION_SEND)
                    .setType("application/json")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .apply { clipData = ClipData.newUri(contentResolver, name, uri) }
            // Not Vulcan's own "Restore in Vulcan": it refuses Vulcan's providers, this one included.
            val chooser =
                Intent.createChooser(send, getString(R.string.backup_send))
                    .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(this, EntryActivity::class.java)))
            runCatching { startActivity(chooser) }.onFailure { toast(R.string.no_app_handles) }
        }
        .onFailure { toast(R.string.backup_failed, it.message) }
}

/** Asks before replacing the current setup with a backup file chosen from Android's picker. */
internal fun SettingsActivity.confirmRestoreFile(uri: Uri) {
    val name = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }
        .getOrNull()
    val msg =
        if (name != null) getString(R.string.restore_file_confirm_named, name)
        else getString(R.string.restore_file_confirm)
    dialog()
        .setTitle(R.string.restore_from_file)
        .setMessage(msg)
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(R.string.restore) { _, _ -> restoreBackup(uri, ::restartHome) }
        .show()
}

// ---- Parent page: 4 panels · 8 live-thumbnail rows ----

internal fun SettingsActivity.backupPage(list: LinearLayout) {
    val autos = store.autoBackups.filter { it.exists() }
    val (fState, fName, fSaved) = folderState()
    val changedStyleCount = shareableStyleCount { looks[it] }

    val dailySummary =
        if (autos.isEmpty()) getString(R.string.backup_daily_none_summary)
        else
            resources.getQuantityString(
                R.plurals.backup_daily_summary,
                autos.size,
                autos.size,
                formatBackupDate(autos[0].lastModified()),
            )
    val folderSummary =
        when (fState) {
            FolderState.OFF -> getString(R.string.backup_folder_off_summary)
            FolderState.PENDING -> fName.orEmpty()
            FolderState.SYNCED -> getString(R.string.backup_folder_on_summary, fName, formatBackupDate(fSaved))
            FolderState.ERROR -> getString(R.string.backup_folder_err_summary, fName)
        }
    val folderRow =
        thumbRow(getString(R.string.backup_folder_title), folderSummary, folderThumbDrawable(fState)) {
                showBackupFolderSheet()
            }
            .apply { if (fState == FolderState.ERROR) tintRowSummary(m3.error) }

    panel(
        list,
        getString(R.string.backup_panel_auto),
        listOf(
            thumbRow(getString(R.string.backup_daily_title), dailySummary, dailyThumbDrawable(autos.size)) {
                showDailyBackupsSheet()
            },
            folderRow,
        ),
    )

    panel(
        list,
        getString(R.string.backup_panel_manual),
        listOf(
            thumbRow(getString(R.string.backup_to_file), getString(R.string.backup_save_summary), saveThumbDrawable()) {
                showSaveBackupSheet()
            },
            thumbRow(
                getString(R.string.restore_from_file),
                getString(R.string.backup_restore_file_summary),
                restoreThumbDrawable(),
            ) {
                pickFile(MainActivity.REQ_RESTORE)
            },
        ),
    )

    val styleSummary =
        if (changedStyleCount > 0)
            resources.getQuantityString(R.plurals.backup_style_summary, changedStyleCount, changedStyleCount)
        else getString(R.string.backup_style_default_summary)

    panel(
        list,
        getString(R.string.backup_panel_style_migration),
        listOf(
            thumbRow(getString(R.string.backup_style_links), styleSummary, styleLinksThumbDrawable()) {
                showStyleLinksSheet()
            },
            thumbRow(getString(R.string.import_launcher_backup), importLaunchers(), importLauncherThumbDrawable()) {
                pickFile(MainActivity.REQ_DOC)
            },
        ),
    )

    panel(
        list,
        getString(R.string.backup_panel_reset),
        listOf(
            thumbRow(
                getString(R.string.quick_start),
                getString(R.string.backup_quick_start_summary),
                quickStartThumbDrawable(),
            ) {
                home.showQuickStart()
                finish()
            },
            thumbRow(
                getString(R.string.reset_defaults),
                getString(R.string.backup_reset_summary),
                resetThumbDrawable(),
            ) {
                confirmReset()
            },
        ),
    )
}

private fun View.tintRowSummary(color: Int) {
    val row = this as? ViewGroup ?: return
    val textCol = row.getChildAt(0) as? ViewGroup ?: return
    (textCol.getChildAt(1) as? TextView)?.setTextColor(color)
}

private fun SettingsActivity.confirmReset() {
    dialog()
        .setTitle(R.string.reset_defaults)
        .setMessage(R.string.reset_confirm)
        .setPositiveButton(R.string.reset) { _, _ ->
            val h = MainActivity.running?.get()?.takeUnless { it.isDestroyed }
            if (h == null) {
                finish()
                return@setPositiveButton
            }
            val nowWidgetIds = h.nowCards().flatMap { it.widgetIds }
            store.reset() // first: its automatic backup notes each widget's provider, which goes with the ID
            (h.items.flatMap { it.widgetIds } + nowWidgetIds).forEach(h.host::deleteAppWidgetId)
            restartHome()
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

// ---- Sheet 1: Daily backups ----

private fun SettingsActivity.showDailyBackupsSheet() {
    val autos = store.autoBackups.filter { it.exists() }
    val (fState, fName, _) = folderState()
    var sheetDlg: AlertDialog? = null

    val slotsRow =
        LinearLayout(this).apply {
            isBaselineAligned = false
            val gap = (6 * dp).roundToInt()
            for (i in 0 until 3) {
                val file = autos.getOrNull(i)
                val latest = i == 0 && file != null
                val cardBg =
                    when {
                        latest -> rounded(m3.raised, 11 * dp, m3.on, 1.5f * dp)
                        file != null -> rounded(m3.raised, 11 * dp, m3.outlineVariant, dp)
                        else -> dashedCardDrawable(11 * dp, m3.outline)
                    }
                val slotLabel =
                    when {
                        latest -> getString(R.string.backup_slot_latest)
                        else -> getString(R.string.backup_slot_num, i + 1)
                    }
                val card =
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        background = cardBg
                        val p = (8 * dp).roundToInt()
                        setPadding(p, (7 * dp).roundToInt(), p, (7 * dp).roundToInt())
                        addView(
                            LinearLayout(context).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                addView(
                                    text(slotLabel.uppercase(Locale.getDefault()), 9.5f, m3.onSurfaceVariant, true),
                                    LinearLayout.LayoutParams(0, -2, 1f),
                                )
                                if (latest) {
                                    addView(
                                        View(context).apply {
                                            background =
                                                GradientDrawable().apply {
                                                    shape = GradientDrawable.OVAL
                                                    setColor(m3.on)
                                                }
                                        },
                                        LinearLayout.LayoutParams((6 * dp).roundToInt(), (6 * dp).roundToInt()),
                                    )
                                }
                            },
                        )
                        addView(
                            text(
                                    if (file != null) formatShortDay(file.lastModified())
                                    else if (i == 0) getString(R.string.backup_slot_waiting) else "—",
                                    12f,
                                    if (file != null) m3.onSurface else m3.onSurfaceVariant,
                                    medium = file != null,
                                )
                                .apply { setPadding(0, (3 * dp).roundToInt(), 0, 0) },
                        )
                        addView(
                            text(
                                if (file != null) formatShortTime(file.lastModified())
                                else getString(R.string.backup_slot_empty),
                                10.5f,
                                m3.onSurfaceVariant,
                            ),
                        )
                    }
                addView(
                    card,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                        if (i > 0) marginStart = gap
                    },
                )
            }
        }

    val folderNote =
        when (fState) {
            FolderState.SYNCED,
            FolderState.PENDING -> getString(R.string.backup_daily_mirrored, fName)
            FolderState.ERROR -> getString(R.string.backup_daily_folder_err)
            FolderState.OFF -> getString(R.string.backup_daily_phone_only)
        }
    val stageContent =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(slotsRow)
            addView(
                LinearLayout(context).apply {
                    setPadding(0, (8 * dp).roundToInt(), 0, 0)
                    addView(
                        text(getString(R.string.backup_daily_stage_policy), 11f, m3.onSurfaceVariant),
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                    addView(
                        text(folderNote, 11f, if (fState == FolderState.ERROR) m3.error else m3.onSurfaceVariant)
                            .apply {
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = (8 * dp).roundToInt() },
                    )
                },
            )
        }

    val listRows: List<View> =
        if (autos.isEmpty()) {
            listOf(
                actionPillRow(
                    title = getString(R.string.restore_auto_none),
                    summary = getString(R.string.restore_auto_none_info),
                    pill = null,
                    onClick = null,
                ),
            )
        } else {
            autos.mapIndexed { idx, file ->
                val saved = formatBackupDate(file.lastModified())
                val sub =
                    when (idx) {
                        0 -> getString(R.string.backup_copy_latest)
                        1 -> getString(R.string.backup_copy_previous)
                        else -> getString(R.string.backup_copy_oldest)
                    }
                actionPillRow(
                    title = saved,
                    summary = sub,
                    pill = getString(R.string.restore),
                    accentPill = idx == 0,
                ) {
                    confirmRestoreAuto(file, saved) { sheetDlg?.dismiss() }
                }
            }
        }

    val root =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(sheetPreviewStage(stageContent, wallpaper = false))
            addView(
                sheetPanel(listRows),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() },
            )
        }
    sheetDlg = compositeSheet(R.string.backup_daily_title, root, staged = false)
}

private fun SettingsActivity.confirmRestoreAuto(file: File, saved: String, onRestored: () -> Unit) {
    dialog()
        .setTitle(R.string.backup_daily_restore_title)
        .setMessage(getString(R.string.restore_auto_confirm, saved))
        .setPositiveButton(R.string.restore) { _, _ ->
            val h = MainActivity.running?.get()?.takeUnless { it.isDestroyed }
            if (h == null) {
                finish()
                return@setPositiveButton
            }
            runCatching { store.import(file.readText(), h.repo::mainActivity) }
                .onSuccess {
                    onRestored()
                    if (it.replacedLayout) {
                        h.widgetFlow.dropForeignWidgets()
                        toastMissing()
                    }
                    h.repinShortcuts()
                    restartHome()
                }
                .onFailure { toast(getString(R.string.restore_failed, it.message)) }
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}

// ---- Sheet 2: Backup folder ----

private fun SettingsActivity.showBackupFolderSheet() {
    val autos = store.autoBackups.filter { it.exists() }
    val (fState, fName, fSaved) = folderState()
    val encrypted = store.backupFolderEncrypted
    val keyLost = encrypted && store.backupFolderKeyLost
    var sheetDlg: AlertDialog? = null

    val phoneNode =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(m3.raised, 12 * dp, m3.outlineVariant, dp)
            val p = (10 * dp).roundToInt()
            setPadding(p, (8 * dp).roundToInt(), p, (8 * dp).roundToInt())
            addView(text(getString(R.string.backup_folder_node_phone), 12.5f, m3.onSurface, medium = true))
            addView(
                text(
                    resources.getQuantityString(R.plurals.backup_folder_node_copies, autos.size, autos.size),
                    11f,
                    m3.onSurfaceVariant,
                ),
            )
        }

    val arrowColor =
        when (fState) {
            FolderState.SYNCED -> m3.on
            FolderState.ERROR -> m3.error
            else -> m3.onSurfaceVariant
        }
    val arrow =
        text(if (fState == FolderState.ERROR) "✕" else "→", 16f, arrowColor, medium = true).apply {
            gravity = Gravity.CENTER
            setPadding((8 * dp).roundToInt(), 0, (8 * dp).roundToInt(), 0)
        }

    val folderNodeBg =
        when (fState) {
            FolderState.SYNCED -> rounded(m3.raised, 12 * dp, m3.on, 1.5f * dp)
            FolderState.ERROR -> rounded(m3.raised, 12 * dp, m3.error, 1.5f * dp)
            FolderState.PENDING -> rounded(m3.raised, 12 * dp, m3.outlineVariant, dp)
            FolderState.OFF -> dashedCardDrawable(12 * dp, m3.outline)
        }
    val folderMeta =
        when (fState) {
            FolderState.SYNCED -> getString(R.string.restore_auto_info, formatBackupDate(fSaved))
            FolderState.ERROR -> getString(R.string.backup_folder_stage_err)
            FolderState.PENDING -> getString(R.string.backup_folder_stage_pending)
            FolderState.OFF -> getString(R.string.backup_folder_stage_tap)
        }
    val folderNode =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = folderNodeBg
            val p = (10 * dp).roundToInt()
            setPadding(p, (8 * dp).roundToInt(), p, (8 * dp).roundToInt())
            addView(
                text(
                        if (fState == FolderState.OFF) getString(R.string.backup_folder_none) else fName.orEmpty(),
                        12.5f,
                        if (fState == FolderState.OFF) m3.onSurfaceVariant else m3.onSurface,
                        medium = true,
                    )
                    .apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
            )
            addView(
                text(folderMeta, 11f, if (fState == FolderState.ERROR) m3.error else m3.onSurfaceVariant).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
            )
        }

    val statusBadge =
        when (fState) {
            FolderState.SYNCED -> statusPill(getString(R.string.backup_status_synced), m3.on)
            FolderState.ERROR -> statusPill(getString(R.string.backup_status_reconnect), m3.error)
            FolderState.PENDING -> statusPill(getString(R.string.backup_status_ready), null)
            FolderState.OFF -> statusPill(getString(R.string.backup_status_off), null)
        }

    val stageContent =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    isBaselineAligned = false
                    addView(phoneNode, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
                    addView(arrow)
                    addView(folderNode, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
                },
            )
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, (8 * dp).roundToInt(), 0, 0)
                    addView(
                        text(
                            getString(
                                if (encrypted) R.string.backup_folder_stage_note_encrypted
                                else R.string.backup_folder_stage_note
                            ),
                            11f,
                            m3.onSurfaceVariant,
                        ),
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                    addView(
                        statusBadge,
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = (8 * dp).roundToInt() },
                    )
                },
            )
        }

    val rows =
        if (fState == FolderState.OFF) {
            listOf(
                actionPillRow(
                    title = getString(R.string.backup_folder_choose),
                    summary = getString(R.string.backup_folder_choose_info),
                    pill = getString(R.string.backup_action_choose),
                ) {
                    sheetDlg?.dismiss()
                    pickFolder()
                },
            )
        } else {
            listOf(
                actionPillRow(
                    title =
                        getString(
                            if (fState == FolderState.ERROR) R.string.backup_folder_reconnect
                            else R.string.backup_folder_change_title,
                        ),
                    summary = getString(R.string.backup_folder_change_info),
                    pill = getString(R.string.backup_action_change),
                ) {
                    sheetDlg?.dismiss()
                    pickFolder()
                },
                actionPillRow(
                        title = getString(R.string.backup_encrypt_title),
                        summary =
                            getString(
                                when {
                                    keyLost -> R.string.backup_encrypt_lost_info
                                    encrypted -> R.string.backup_encrypt_on_info
                                    else -> R.string.backup_encrypt_off_info
                                }
                            ),
                        pill =
                            getString(
                                if (encrypted && !keyLost) R.string.backup_action_change else R.string.backup_action_set
                            ),
                        accentPill = keyLost,
                    ) {
                        sheetDlg?.dismiss()
                        askFolderPassphrase()
                    }
                    .apply { if (keyLost) tintRowSummary(m3.error) },
            ) +
                listOfNotNull(
                    if (!encrypted) null
                    else
                        actionPillRow(
                            title = getString(R.string.backup_encrypt_stop_title),
                            summary = getString(R.string.backup_encrypt_stop_info),
                            pill = getString(R.string.backup_folder_stop),
                        ) {
                            sheetDlg?.dismiss()
                            confirmStopEncrypting(fName.orEmpty())
                        },
                    actionPillRow(
                        title = getString(R.string.backup_folder_stop_title),
                        summary = getString(R.string.backup_folder_stop_info, fName),
                        pill = getString(R.string.backup_folder_stop),
                    ) {
                        store.setBackupFolder(null)
                        sheetDlg?.dismiss()
                        refresh()
                    },
                )
        }

    val root =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(sheetPreviewStage(stageContent, wallpaper = false))
            addView(
                sheetPanel(rows),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() },
            )
        }
    sheetDlg = compositeSheet(R.string.backup_folder_title, root, staged = false)
}

/**
 * Asks for a new passphrase (twice) for the backup folder's copies, then writes them again encrypted with it (#256).
 * Deriving the key takes about a second, so it runs off the UI thread.
 */
private fun SettingsActivity.askFolderPassphrase() {
    fun passField(hint: Int) =
        field("", getString(hint)).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
    val first = passField(R.string.backup_passphrase)
    val again = passField(R.string.backup_passphrase_again)
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (24 * dp).roundToInt()
            setPadding(p, (12 * dp).roundToInt(), p, (4 * dp).roundToInt())
            addView(first, LinearLayout.LayoutParams(-1, -2))
            addView(again, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * dp).roundToInt() })
        }
    val d =
        dialog()
            .setTitle(R.string.backup_encrypt_title)
            .setMessage(R.string.backup_encrypt_message)
            .setView(box)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .show()
    d.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    val save = d.getButton(AlertDialog.BUTTON_POSITIVE)
    save.setOnClickListener {
        fun chars(f: android.widget.EditText) = CharArray(f.length()).also { f.text.getChars(0, f.length(), it, 0) }
        val pass = chars(first)
        val repeat = chars(again)
        val problem =
            when {
                pass.size < 8 -> R.string.backup_passphrase_short
                !pass.contentEquals(repeat) -> R.string.backup_passphrase_mismatch
                else -> null
            }
        repeat.fill(' ')
        if (problem != null) {
            pass.fill(' ')
            (if (problem == R.string.backup_passphrase_short) first else again).error = getString(problem)
            return@setOnClickListener
        }
        save.isEnabled = false
        d.setMessage(getString(R.string.backup_encrypt_saving))
        Thread {
            val set = runCatching { store.setBackupPassphrase(pass) }
            pass.fill(' ')
            val ok = set.isSuccess && store.copyAutoBackupsToFolder()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                d.dismiss()
                toast(if (ok) R.string.backup_encrypt_saved else R.string.backup_folder_failed)
                refresh()
            }
        }
            .start()
    }
}

/** Confirms, then writes the backup folder's copies plain again from now on. */
private fun SettingsActivity.confirmStopEncrypting(folder: String) {
    dialog()
        .setTitle(R.string.backup_encrypt_stop_title)
        .setMessage(getString(R.string.backup_encrypt_stop_confirm, folder))
        .setNegativeButton(R.string.cancel, null)
        .setPositiveButton(R.string.backup_folder_stop) { _, _ ->
            Thread {
                store.setBackupPassphrase(null)
                val ok = store.copyAutoBackupsToFolder()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    toast(if (ok) R.string.backup_folder_saved else R.string.backup_folder_failed)
                    refresh()
                }
            }
                .start()
        }
        .show()
}

// ---- Sheet 3: Save a backup ----

private fun SettingsActivity.showSaveBackupSheet() {
    val layout = store.load(looks.sub)
    val changedCount = shareableStyleCount { looks[it] }
    var sheetDlg: AlertDialog? = null

    val stageContent =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(getString(R.string.backup_save_stage_title), 14f, 0xFFFAF9F5.toInt(), medium = true))
            addView(
                text(getString(R.string.backup_save_stage_sub), 12f, withAlpha(0xFFF3F2EE.toInt(), 0xBF)).apply {
                    setPadding(0, (2 * dp).roundToInt(), 0, 0)
                },
            )
            addView(
                HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(
                        LinearLayout(context).apply {
                            setPadding(0, (8 * dp).roundToInt(), 0, 0)
                            val chips =
                                listOf(
                                    resources.getQuantityString(
                                        R.plurals.backup_chip_pages,
                                        layout.pages,
                                        layout.pages,
                                    ),
                                    resources.getQuantityString(
                                        R.plurals.backup_chip_items,
                                        layout.items.size,
                                        layout.items.size,
                                    ),
                                    resources.getQuantityString(
                                        R.plurals.backup_chip_settings,
                                        changedCount,
                                        changedCount,
                                    ),
                                )
                            chips.forEachIndexed { idx, label ->
                                addView(
                                    text(label, 11f, 0xFFF3F2EE.toInt(), medium = true).apply {
                                        background = rounded(withAlpha(Color.WHITE, 0x24), 99 * dp)
                                        setPaddingRelative(
                                            (8 * dp).roundToInt(),
                                            (3 * dp).roundToInt(),
                                            (8 * dp).roundToInt(),
                                            (3 * dp).roundToInt(),
                                        )
                                    },
                                    LinearLayout.LayoutParams(-2, -2).apply {
                                        if (idx > 0) marginStart = (6 * dp).roundToInt()
                                    },
                                )
                            }
                        },
                    )
                },
            )
        }

    val cards =
        twoUpActionCards(
            left =
                ActionCardSpec(
                    title = getString(R.string.backup_save_file_card),
                    summary = getString(R.string.backup_save_file_card_info),
                    graphic = saveCardGraphic(send = false),
                ) {
                    sheetDlg?.dismiss()
                    createBackupFile()
                },
            right =
                ActionCardSpec(
                    title = getString(R.string.backup_send_card),
                    summary = getString(R.string.backup_send_card_info),
                    graphic = saveCardGraphic(send = true),
                ) {
                    sheetDlg?.dismiss()
                    sendBackup()
                },
        )

    val root =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(sheetPreviewStage(stageContent, wallpaper = true))
            addView(cards, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() })
        }
    sheetDlg = compositeSheet(R.string.backup_to_file, root, staged = false)
}

// ---- Sheet 4: Style links (2-tab fixed-height sheetTabDeck) ----

private fun SettingsActivity.showStyleLinksSheet() {
    val url = styleLink { looks[it] }
    val changedCount = shareableStyleCount { looks[it] }
    var activeTab = 0
    var sheetDlg: AlertDialog? = null

    val themeChoice = choiceOf("accent")
    val shapeChoice = choiceOf("shape")
    val themeName =
        themeChoice?.let { c ->
            val idx = c.values.indexOf(looks[c])
            if (idx >= 0) choiceName(c, idx) else looks[c]
        } ?: ""
    val shapeName =
        shapeChoice?.let { c ->
            val idx = c.values.indexOf(looks[c])
            if (idx >= 0) choiceName(c, idx) else looks[c]
        } ?: ""
    val specimenLabel =
        listOf(themeName, "${looks.int("cols")}×${looks.int("rows")}", shapeName)
            .filter { it.isNotBlank() }
            .joinToString(" · ")

    val stageContent =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val dotSize = (13 * dp).roundToInt()
                    val dotGap = (4 * dp).roundToInt()
                    listOf(m3.signal to false, m3.onSurface to false, m3.raised to true).forEachIndexed { i, (col, ring)
                        ->
                        addView(
                            View(context).apply {
                                background =
                                    GradientDrawable().apply {
                                        shape = GradientDrawable.OVAL
                                        setColor(col)
                                        if (ring) setStroke(dp.roundToInt(), m3.outline)
                                    }
                            },
                            LinearLayout.LayoutParams(dotSize, dotSize).apply { if (i > 0) marginStart = dotGap },
                        )
                    }
                    addView(
                        text(specimenLabel, 12.5f, m3.onSurface, medium = true).apply {
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            setPaddingRelative((8 * dp).roundToInt(), 0, (6 * dp).roundToInt(), 0)
                        },
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                    addView(
                        statusPill(
                            if (changedCount > 0)
                                resources.getQuantityString(R.plurals.backup_chip_settings, changedCount, changedCount)
                            else getString(R.string.backup_style_default_pill),
                            null,
                        ),
                    )
                },
            )
            addView(
                LinearLayout(context).apply {
                    setPadding(0, (7 * dp).roundToInt(), 0, 0)
                    addView(
                        text(getString(R.string.backup_style_stage_note), 11f, m3.onSurfaceVariant),
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                    addView(text(getString(R.string.backup_style_offline), 11f, m3.onSurfaceVariant))
                },
            )
        }

    val sharePage =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                text(url, 11.5f, m3.onSurfaceVariant).apply {
                    typeface = Typeface.MONOSPACE
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    background = if (m3.housing) well(10 * dp) else rounded(m3.well, 10 * dp)
                    val h = (11 * dp).roundToInt()
                    val v = (10 * dp).roundToInt()
                    setPaddingRelative(h, v, h, v)
                },
                LinearLayout.LayoutParams(-1, -2),
            )
            addView(
                twoUpActionCards(
                    left =
                        ActionCardSpec(
                            title = getString(R.string.share_style_copy),
                            summary = getString(R.string.backup_style_copy_info),
                        ) {
                            copyStyleLink(url)
                            sheetDlg?.dismiss()
                        },
                    right =
                        ActionCardSpec(
                            title = getString(R.string.share_style_send),
                            summary = getString(R.string.backup_style_send_info),
                        ) {
                            sheetDlg?.dismiss()
                            sendStyleLink(url)
                        },
                ),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = (9 * dp).roundToInt() },
            )
        }

    val input =
        field("", getString(R.string.apply_style_hint)).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
    val importPage =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(input, LinearLayout.LayoutParams(-1, -2))
            addView(
                twoUpActionCards(
                    left =
                        ActionCardSpec(
                            title = getString(R.string.apply_style_paste),
                            summary = getString(R.string.backup_style_paste_info),
                        ) {
                            val clip = getSystemService(ClipboardManager::class.java).primaryClip
                            val pasted =
                                clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@showStyleLinksSheet)
                            if (pasted.isNullOrBlank()) input.error = getString(R.string.apply_style_empty_clipboard)
                            else {
                                input.error = null
                                input.setText(pasted)
                                input.setSelection(input.length())
                            }
                        },
                    right =
                        ActionCardSpec(
                            title = getString(R.string.backup_style_review_btn),
                            summary = getString(R.string.backup_style_review_info),
                            accentBorder = true,
                        ) {
                            reviewStyleLink(
                                raw = input.text.toString(),
                                onInvalid = { input.error = it },
                                onProceed = { sheetDlg?.dismiss() },
                            )
                        },
                ),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = (9 * dp).roundToInt() },
            )
        }

    val pages = listOf(sharePage, importPage)
    val tabHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val deck = sheetTabDeck(pages, activeTab)

    fun rebuildTabs() {
        tabHost.removeAllViews()
        tabHost.addView(
            sheetTabs(
                listOf(getString(R.string.backup_style_tab_share), getString(R.string.backup_style_tab_import)),
                activeTab,
            ) { idx ->
                activeTab = idx
                pages.forEachIndexed { i, p ->
                    val shown = i == activeTab
                    p.visibility = if (shown) View.VISIBLE else View.INVISIBLE
                    p.importantForAccessibility =
                        if (shown) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                        else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                }
                rebuildTabs()
            },
        )
    }
    rebuildTabs()

    val root =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(sheetPreviewStage(stageContent, wallpaper = false))
            addView(tabHost, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() })
            addView(deck, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (10 * dp).roundToInt() })
        }
    sheetDlg =
        compositeSheet(R.string.backup_style_links, root, staged = false).also { dlg ->
            // Import URL's EditText starts invisible on tab 0; keep IME input enabled once the user switches to tab 1.
            dlg.window?.clearFlags(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
            )
        }
}

// ---- Reusable sheet row & card builders ----

private data class ActionCardSpec(
    val title: String,
    val summary: String,
    val graphic: Drawable? = null,
    val accentBorder: Boolean = false,
    val onClick: () -> Unit,
)

private fun SettingsActivity.twoUpActionCards(left: ActionCardSpec, right: ActionCardSpec): View {
    val gap = (8 * dp).roundToInt()
    return LinearLayout(this).apply {
        isBaselineAligned = false
        listOf(left, right).forEachIndexed { idx, spec ->
            val bg =
                if (spec.accentBorder) rounded(m3.raised, 14 * dp, m3.on, 1.5f * dp)
                else if (m3.housing) housingFace(m3.raised, 14 * dp)
                else rounded(m3.raised, 14 * dp, m3.outlineVariant, dp)
            val card =
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    minimumHeight = (56 * dp).roundToInt()
                    val h = (10 * dp).roundToInt()
                    val v = (11 * dp).roundToInt()
                    setPadding(h, v, h, v)
                    background = pressable(bg, 14 * dp)
                    spec.graphic?.let { g ->
                        addView(
                            ImageView(context).apply {
                                setImageDrawable(g)
                                scaleType = ImageView.ScaleType.FIT_CENTER
                            },
                            LinearLayout.LayoutParams(g.intrinsicWidth, g.intrinsicHeight).apply {
                                bottomMargin = (6 * dp).roundToInt()
                            },
                        )
                    }
                    addView(
                        text(spec.title, 13.5f, m3.onSurface, medium = true).apply {
                            gravity = Gravity.CENTER
                        },
                    )
                    addView(
                        text(spec.summary, 11.5f, m3.onSurfaceVariant).apply {
                            gravity = Gravity.CENTER
                            setPadding(0, (2 * dp).roundToInt(), 0, 0)
                        },
                    )
                    setOnClickListener {
                        tick()
                        spec.onClick()
                    }
                }
            addView(
                card,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (idx > 0) marginStart = gap
                },
            )
        }
    }
}

private fun SettingsActivity.actionPillRow(
    title: CharSequence,
    summary: CharSequence?,
    pill: CharSequence?,
    accentPill: Boolean = false,
    onClick: (() -> Unit)?,
): View =
    LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = (54 * dp).roundToInt()
        setPaddingRelative((14 * dp).roundToInt(), (9 * dp).roundToInt(), (14 * dp).roundToInt(), (9 * dp).roundToInt())
        if (onClick != null) {
            background = pressable(null, 12 * dp)
            setOnClickListener {
                tick()
                onClick()
            }
        }
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(title, 14.5f, m3.onSurface, medium = true))
                if (!summary.isNullOrEmpty()) addView(text(summary, 12.5f, m3.onSurfaceVariant))
            },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        if (!pill.isNullOrEmpty()) {
            addView(
                statusPill(pill, if (accentPill) m3.on else null),
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = (10 * dp).roundToInt() },
            )
        }
    }

private fun SettingsActivity.statusPill(label: CharSequence, accent: Int?): TextView =
    text(label, 11f, accent ?: m3.onSurface, medium = true).apply {
        background = rounded(if (accent != null) withAlpha(accent, 0x24) else m3.well, 99 * dp)
        setPaddingRelative((9 * dp).roundToInt(), (4 * dp).roundToInt(), (9 * dp).roundToInt(), (4 * dp).roundToInt())
    }

private fun SettingsActivity.dashedCardDrawable(radiusPx: Float, strokeColor: Int): GradientDrawable =
    GradientDrawable().apply {
        cornerRadius = radiusPx
        setColor(Color.TRANSPARENT)
        setStroke((1.3f * dp).roundToInt().coerceAtLeast(1), strokeColor, 4f * dp, 3f * dp)
    }

// ---- Live 44x32 dp Canvas thumbnails (Pattern #13) ----

private fun SettingsActivity.dailyThumbDrawable(count: Int): Drawable =
    canvasDrawable(40f, 28f) { c, w, h ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val gap = 2.5f * dp
        val padX = 4f * dp
        val slotW = (w - padX * 2 - gap * 2) / 3f
        val dash = DashPathEffect(floatArrayOf(2.2f * dp, 1.8f * dp), 0f)
        for (i in 0 until 3) {
            // Rightmost slot represents newest (slot 0), matching the visual progression left -> right.
            val filled = (2 - i) < count
            val latest = i == 2 && count > 0
            val left = padX + i * (slotW + gap)
            val top = if (latest) 4.5f * dp else 6f * dp
            val bottom = if (latest) h - 4.5f * dp else h - 6f * dp
            val r = 2.6f * dp
            if (filled) {
                p.style = Paint.Style.FILL
                p.pathEffect = null
                p.color = m3.raised
                c.drawRoundRect(left, top, left + slotW, bottom, r, r, p)
            }
            p.style = Paint.Style.STROKE
            p.strokeWidth = (if (latest) 1.4f else 1.2f) * dp
            p.pathEffect = if (filled) null else dash
            p.color = if (latest) m3.on else m3.onSurfaceVariant
            c.drawRoundRect(left, top, left + slotW, bottom, r, r, p)
            if (latest) {
                p.style = Paint.Style.FILL
                p.pathEffect = null
                p.color = m3.on
                c.drawCircle(left + slotW / 2f, top + 5f * dp, 2f * dp, p)
                p.color = withAlpha(m3.onSurfaceVariant, 0xB0)
                c.drawRoundRect(
                    left + 2.2f * dp,
                    top + 9.5f * dp,
                    left + slotW - 2.2f * dp,
                    top + 11.1f * dp,
                    dp,
                    dp,
                    p,
                )
                p.color = withAlpha(m3.onSurfaceVariant, 0x70)
                c.drawRoundRect(
                    left + 2.2f * dp,
                    top + 12.8f * dp,
                    left + slotW - 3.5f * dp,
                    top + 14.4f * dp,
                    dp,
                    dp,
                    p,
                )
            }
        }
    }

private fun SettingsActivity.folderThumbDrawable(state: FolderState): Drawable =
    canvasDrawable(40f, 28f) { c, w, h ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val path =
            Path().apply {
                val l = 6f * dp
                val t = 7f * dp
                val r = w - 8f * dp
                val b = h - 6f * dp
                moveTo(l, t + 2f * dp)
                quadTo(l, t, l + 2f * dp, t)
                lineTo(l + 8f * dp, t)
                lineTo(l + 10.5f * dp, t + 2.5f * dp)
                lineTo(r - 2f * dp, t + 2.5f * dp)
                quadTo(r, t + 2.5f * dp, r, t + 4.5f * dp)
                lineTo(r, b - 2f * dp)
                quadTo(r, b, r - 2f * dp, b)
                lineTo(l + 2f * dp, b)
                quadTo(l, b, l, b - 2f * dp)
                close()
            }
        if (state != FolderState.OFF) {
            p.style = Paint.Style.FILL
            p.color = m3.raised
            c.drawPath(path, p)
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.35f * dp
        p.strokeJoin = Paint.Join.ROUND
        p.pathEffect = if (state == FolderState.OFF) DashPathEffect(floatArrayOf(2.4f * dp, 1.8f * dp), 0f) else null
        p.color =
            when (state) {
                FolderState.SYNCED,
                FolderState.PENDING -> m3.onSurface
                FolderState.ERROR -> m3.error
                FolderState.OFF -> m3.onSurfaceVariant
            }
        c.drawPath(path, p)
        p.pathEffect = null

        if (state == FolderState.SYNCED || state == FolderState.ERROR) {
            val cx = w - 9.5f * dp
            val cy = h - 8.5f * dp
            val br = 4.8f * dp
            p.style = Paint.Style.FILL
            p.color = if (state == FolderState.SYNCED) m3.on else m3.error
            c.drawCircle(cx, cy, br, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.2f * dp
            p.color = m3.well
            c.drawCircle(cx, cy, br, p)
            p.color = Color.WHITE
            p.strokeWidth = 1.45f * dp
            p.strokeCap = Paint.Cap.ROUND
            p.strokeJoin = Paint.Join.ROUND
            if (state == FolderState.SYNCED) {
                val ck =
                    Path().apply {
                        moveTo(cx - 2.1f * dp, cy)
                        lineTo(cx - 0.6f * dp, cy + 1.5f * dp)
                        lineTo(cx + 2.2f * dp, cy - 1.5f * dp)
                    }
                c.drawPath(ck, p)
            } else {
                c.drawLine(cx, cy - 2.1f * dp, cx, cy + 0.5f * dp, p)
                p.style = Paint.Style.FILL
                c.drawCircle(cx, cy + 2.1f * dp, 0.85f * dp, p)
            }
        }
    }

private fun SettingsActivity.saveThumbDrawable(): Drawable =
    canvasDrawable(40f, 28f) { c, w, h ->
        val p =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        drawDocWithBadge(c, p, w, h) { cx, cy ->
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.35f * dp
            p.color = m3.onSurface
            c.drawLine(cx, cy - 3.1f * dp, cx, cy + 2.9f * dp, p)
            c.drawLine(cx - 2.4f * dp, cy + 0.6f * dp, cx, cy + 3f * dp, p)
            c.drawLine(cx + 2.4f * dp, cy + 0.6f * dp, cx, cy + 3f * dp, p)
        }
    }

private fun SettingsActivity.restoreThumbDrawable(): Drawable =
    canvasDrawable(40f, 28f) { c, w, h ->
        val p =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        drawDocWithBadge(c, p, w, h) { cx, cy ->
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.3f * dp
            p.color = m3.onSurface
            val r = 2.8f * dp
            c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), 35f, 290f, false, p)
            c.drawLine(cx + r - 0.3f * dp, cy - 2.6f * dp, cx + r - 0.3f * dp, cy - 0.3f * dp, p)
            c.drawLine(cx + r - 2.4f * dp, cy - 0.3f * dp, cx + r - 0.3f * dp, cy - 0.3f * dp, p)
        }
    }

private fun SettingsActivity.drawDocWithBadge(
    c: android.graphics.Canvas,
    p: Paint,
    w: Float,
    h: Float,
    drawSymbol: (Float, Float) -> Unit,
) {
    val l = 9f * dp
    val t = 4.2f * dp
    val r = 23f * dp
    val b = h - 4.8f * dp
    p.style = Paint.Style.FILL
    p.color = m3.raised
    c.drawRoundRect(l, t, r, b, 2.5f * dp, 2.5f * dp, p)
    p.style = Paint.Style.STROKE
    p.strokeWidth = 1.3f * dp
    p.color = m3.onSurface
    c.drawRoundRect(l, t, r, b, 2.5f * dp, 2.5f * dp, p)
    p.color = m3.onSurfaceVariant
    c.drawLine(l + 3.5f * dp, t + 4.8f * dp, r - 3.5f * dp, t + 4.8f * dp, p)
    c.drawLine(l + 3.5f * dp, t + 8.3f * dp, r - 5.5f * dp, t + 8.3f * dp, p)

    val cx = w - 12.5f * dp
    val cy = h - 9.5f * dp
    val br = 5.8f * dp
    p.style = Paint.Style.FILL
    p.color = m3.raised
    c.drawCircle(cx, cy, br, p)
    p.style = Paint.Style.STROKE
    p.strokeWidth = 1.3f * dp
    p.color = m3.onSurface
    c.drawCircle(cx, cy, br, p)
    drawSymbol(cx, cy)
}

private fun SettingsActivity.styleLinksThumbDrawable(): Drawable =
    canvasDrawable(40f, 28f) { c, w, h ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val l = 4f * dp
        val t = 6.5f * dp
        val r = w - 4f * dp
        val b = h - 6.5f * dp
        val rad = (b - t) / 2f
        p.style = Paint.Style.FILL
        p.color = m3.raised
        c.drawRoundRect(l, t, r, b, rad, rad, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.2f * dp
        p.color = m3.onSurfaceVariant
        c.drawRoundRect(l, t, r, b, rad, rad, p)

        p.style = Paint.Style.FILL
        val cy = h / 2f
        val dr = 3.3f * dp
        p.color = m3.signal
        c.drawCircle(w * 0.29f, cy, dr, p)
        p.color = m3.onSurface
        c.drawCircle(w * 0.50f, cy, dr, p)
        p.color = m3.on
        c.drawCircle(w * 0.71f, cy, dr, p)
    }

private fun SettingsActivity.importLauncherThumbDrawable(): Drawable =
    canvasDrawable(40f, 28f) { c, w, h ->
        val p =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        p.style = Paint.Style.FILL
        p.color = m3.raised
        c.drawRoundRect(5f * dp, 7f * dp, 14f * dp, h - 7f * dp, 2.2f * dp, 2.2f * dp, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.2f * dp
        p.color = m3.onSurfaceVariant
        c.drawRoundRect(5f * dp, 7f * dp, 14f * dp, h - 7f * dp, 2.2f * dp, 2.2f * dp, p)

        p.style = Paint.Style.FILL
        p.color = m3.raised
        c.drawRoundRect(11f * dp, 5.5f * dp, 21f * dp, h - 5.5f * dp, 2.4f * dp, 2.4f * dp, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.3f * dp
        p.color = m3.onSurface
        c.drawRoundRect(11f * dp, 5.5f * dp, 21f * dp, h - 5.5f * dp, 2.4f * dp, 2.4f * dp, p)

        p.style = Paint.Style.FILL
        p.color = m3.signal
        c.drawCircle(16f * dp, 11f * dp, 1.7f * dp, p)
        p.color = m3.onSurfaceVariant
        c.drawRoundRect(13.5f * dp, 15f * dp, 18.5f * dp, 16.8f * dp, dp, dp, p)

        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.5f * dp
        p.color = m3.onSurface
        val cy = h / 2f
        c.drawLine(25f * dp, cy, w - 5.5f * dp, cy, p)
        c.drawLine(w - 9f * dp, cy - 3.3f * dp, w - 5.5f * dp, cy, p)
        c.drawLine(w - 9f * dp, cy + 3.3f * dp, w - 5.5f * dp, cy, p)
    }

private fun SettingsActivity.quickStartThumbDrawable(): Drawable =
    canvasDrawable(40f, 28f) { c, w, h ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.style = Paint.Style.FILL
        p.color = 0xFF2A2A28.toInt()
        c.drawRoundRect(5f * dp, 5f * dp, 18f * dp, h - 5f * dp, 3f * dp, 3f * dp, p)
        p.color = 0xFFE8721C.toInt()
        c.drawArc(RectF(8.5f * dp, 11f * dp, 14.5f * dp, 17f * dp), 180f, 180f, true, p)
        p.color = 0xFFF3F2EE.toInt()
        c.drawRoundRect(8.5f * dp, 15.5f * dp, 14.5f * dp, 16.8f * dp, 0.6f * dp, 0.6f * dp, p)

        p.color = m3.raised
        c.drawRoundRect(21f * dp, 5f * dp, w - 5f * dp, 13f * dp, 2.5f * dp, 2.5f * dp, p)
        c.drawRoundRect(21f * dp, 15f * dp, w - 5f * dp, h - 5f * dp, 2.5f * dp, 2.5f * dp, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.1f * dp
        p.color = m3.onSurfaceVariant
        c.drawRoundRect(21f * dp, 5f * dp, w - 5f * dp, 13f * dp, 2.5f * dp, 2.5f * dp, p)
        c.drawRoundRect(21f * dp, 15f * dp, w - 5f * dp, h - 5f * dp, 2.5f * dp, 2.5f * dp, p)
    }

private fun SettingsActivity.resetThumbDrawable(): Drawable =
    canvasDrawable(40f, 28f) { c, w, h ->
        val p =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.35f * dp
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = m3.onSurfaceVariant
            }
        val cx = w / 2f
        c.drawLine(cx - 6f * dp, 9f * dp, cx + 6f * dp, 9f * dp, p)
        c.drawRoundRect(cx - 3.5f * dp, 6.2f * dp, cx + 3.5f * dp, 9f * dp, 1.2f * dp, 1.2f * dp, p)
        val body =
            Path().apply {
                moveTo(cx - 4.4f * dp, 9f * dp)
                lineTo(cx - 3.6f * dp, h - 7f * dp)
                quadTo(cx - 3.5f * dp, h - 5.6f * dp, cx - 2.1f * dp, h - 5.6f * dp)
                lineTo(cx + 2.1f * dp, h - 5.6f * dp)
                quadTo(cx + 3.5f * dp, h - 5.6f * dp, cx + 3.6f * dp, h - 7f * dp)
                lineTo(cx + 4.4f * dp, 9f * dp)
            }
        c.drawPath(body, p)
        p.strokeWidth = 1.15f * dp
        c.drawLine(cx - 1.5f * dp, 12.5f * dp, cx - 1.2f * dp, h - 9.5f * dp, p)
        c.drawLine(cx + 1.5f * dp, 12.5f * dp, cx + 1.2f * dp, h - 9.5f * dp, p)
    }

private fun SettingsActivity.saveCardGraphic(send: Boolean): Drawable =
    canvasDrawable(36f, 28f) { c, w, h ->
        val p =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        val l = 6f * dp
        val t = 3f * dp
        val r = w - 6f * dp
        val b = h - 3f * dp
        p.style = Paint.Style.FILL
        p.color = m3.well
        c.drawRoundRect(l, t, r, b, 3.2f * dp, 3.2f * dp, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.35f * dp
        p.color = m3.onSurface
        c.drawRoundRect(l, t, r, b, 3.2f * dp, 3.2f * dp, p)

        val cx = w / 2f
        p.strokeWidth = 1.5f * dp
        if (!send) {
            p.color = m3.signalInk
            c.drawLine(cx, 8.5f * dp, cx, 16.5f * dp, p)
            c.drawLine(cx - 3.4f * dp, 13.5f * dp, cx, 16.8f * dp, p)
            c.drawLine(cx + 3.4f * dp, 13.5f * dp, cx, 16.8f * dp, p)
            p.color = m3.onSurfaceVariant
            c.drawLine(cx - 5f * dp, 20f * dp, cx + 5f * dp, 20f * dp, p)
        } else {
            p.color = m3.onSurface
            c.drawLine(cx, 17.5f * dp, cx, 9.2f * dp, p)
            c.drawLine(cx - 3.4f * dp, 12.4f * dp, cx, 9f * dp, p)
            c.drawLine(cx + 3.4f * dp, 12.4f * dp, cx, 9f * dp, p)
            p.style = Paint.Style.FILL
            p.color = m3.on
            c.drawCircle(r - 4.5f * dp, b - 5f * dp, 2.3f * dp, p)
        }
    }
