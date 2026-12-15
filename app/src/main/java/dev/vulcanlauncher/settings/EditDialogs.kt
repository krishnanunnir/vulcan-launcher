package dev.vulcanlauncher.settings

import android.content.Intent
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import dev.vulcanlauncher.IconGridActivity
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.icons.iconPacks
import dev.vulcanlauncher.icons.imageIcon
import dev.vulcanlauncher.icons.loadIconPack
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.actionName
import dev.vulcanlauncher.model.appKey
import dev.vulcanlauncher.ui.field
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.pickList
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import org.json.JSONObject

// Editing one item or app: its label, icon and swipe action, and the icon pickers.

/**
 * Label, icon and (for home items) swipe-up action. Empty label or icon means "use the default". [preview] draws an
 * icon value ("" is the default icon).
 */
fun MainActivity.editDialog(
    title: String,
    label: String,
    defaultLabel: String,
    icon: String,
    swipe: String?,
    preview: (String) -> Drawable?,
    folder: Boolean = false,
    defaultIcon: String = "",
    onSave: (String, String, String) -> Unit,
) {
    var iconV = icon
    var swipeV = swipe ?: ""
    val pad = (24 * dp).toInt()
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, 0)
        }
    val name = field(label, defaultLabel.ifEmpty { getString(R.string.label) })
    // As Nova: the icon sits beside the name; tap it to change it.
    val iconView =
        ImageView(this).apply {
            contentDescription = getString(R.string.icon)
            val p = (8 * dp).toInt()
            setPadding(p, p, p, p)
            background = pressable(rounded(m3.surfaceHighest, 16 * dp), 16 * dp)
        }
    fun show() {
        iconView.setImageDrawable(preview(iconV))
    }
    // A picked image takes the icon shape; this one can opt out, as Nova offers (#92, #132).
    val reshapeBox = android.widget.FrameLayout(this)
    fun reshapeRow() {
        reshapeBox.removeAllViews()
        val (uri, reshape) = imageIcon(iconV) ?: return
        reshapeBox.addView(
            checkRow(getString(R.string.reshape_icon), reshape) { on ->
                iconV = if (on) "uri:$uri" else "uriraw:$uri"
                show()
            },
        )
    }
    show()
    reshapeRow()
    val onIconPicked: (String) -> Unit = {
        iconV = it.ifEmpty { defaultIcon }
        show()
        reshapeRow()
    }
    iconView.setOnClickListener { pickIcon(folder, onIconPicked) }
    box.addView(
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(
                iconView,
                LinearLayout.LayoutParams((56 * dp).toInt(), (56 * dp).toInt()).apply {
                    marginEnd = (16 * dp).toInt()
                },
            )
            addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        },
    )
    box.addView(reshapeBox)
    if (swipe != null) {
        val holder = android.widget.FrameLayout(this)
        fun row() {
            holder.removeAllViews()
            // A folder keeps "none", so it can opt out of the global Swipe to open; "" follows that setting.
            val shown = swipeV.ifEmpty { if (folder && looks.on("folderSwipe")) "folder" else "none" }
            holder.addView(
                listItem(symbol("gesture"), getString(R.string.swipe_up_action), actionName(shown, repo::appLabel)) {
                    pickAction(getString(R.string.swipe_up_action), folder) {
                        swipeV = if (it == "none" && !folder) "" else it
                        row()
                    }
                },
            )
        }
        row()
        // The row's own 16 dp inset lines its icon up with the dialog's 24 dp edge.
        box.addView(
            holder,
            LinearLayout.LayoutParams(-1, -2).apply { setMargins((-16 * dp).toInt(), (8 * dp).toInt(), -pad, 0) },
        )
    }
    sheet()
        .setTitle(title)
        .setView(box)
        .setPositiveButton(R.string.save) { _, _ -> onSave(name.text.toString().trim(), iconV, swipeV) }
        .setNegativeButton(R.string.cancel, null)
        .setOnDismissListener { if (IconGridActivity.onPicked === onIconPicked) IconGridActivity.onPicked = null }
        .show()
}

/**
 * [replace] puts the edited item back: on the home screen by default, or into its folder. [swipes] false hides the
 * swipe action, for an app in a folder, whose icons take no swipes; its own setting is kept.
 */
fun MainActivity.editItem(
    item: Item,
    swipes: Boolean = true,
    replace: (Item) -> Unit = { new ->
        items.indexOf(item).takeIf { it >= 0 }?.let { replace(it, new) }
    },
) {
    val default =
        when {
            item.folder -> getString(R.string.folder)
            item.isApp -> repo.appLabel(item.appKey) ?: ""
            else -> resolve(item.copy(label = ""))?.first?.toString() ?: ""
        }
    // An app's Default is its own icon: without it, Default here fell back to an icon set from the drawer's Edit, so
    // that one could never be undone from the home screen (#92). Saved as no override, the drawer's icon cleared.
    val own = if (item.isApp) "app:${item.pkg}/${item.cls}" else ""
    editDialog(
        getString(if (item.folder) R.string.edit_folder else R.string.edit),
        item.label,
        default,
        item.icon,
        item.swipe.takeIf { swipes },
        { ic -> resolve(item.copy(icon = ic))?.second },
        item.folder,
        own,
    ) { l, ic, sw ->
        if (own.isNotEmpty() && ic == own)
            synchronized(repo.customs) {
                    repo.customs
                        .optJSONObject(item.appKey)
                        ?.takeIf { it.optString("icon").isNotEmpty() }
                        ?.also {
                            it.put("icon", "")
                            store.putObj("custom", repo.customs)
                        }
                }
                ?.let {
                    repo.loadApps(listOf(item.pkg))
                    drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
                }
        replace(
            item.copy(
                label = l,
                icon = if (ic == own) "" else ic,
                swipe = if (swipes) sw else item.swipe,
            ),
        )
    }
}

/** Drawer edits apply to the app everywhere it has no home-screen override. */
fun MainActivity.editApp(app: App) {
    val c = repo.customs.optJSONObject(app.key)
    editDialog(
        getString(R.string.edit_app),
        c?.optString("label") ?: "",
        app.info.label.toString(),
        c?.optString("icon") ?: "",
        null,
        { ic -> icons.get(app.pkg, app.cls, ic, older = { repo.older(app) }) { app.info.getBadgedIcon(0) } },
    ) { l, ic, _ ->
        synchronized(repo.customs) {
            repo.customs.put(app.key, JSONObject().put("label", l).put("icon", ic))
            store.putObj("custom", repo.customs)
        }
        repo.loadApps(listOf(app.pkg))
        drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
        render()
    }
}

fun MainActivity.pickIcon(folder: Boolean = false, onPicked: (String) -> Unit) {
    val packs = iconPacks(this)
    val firstApp = if (folder) 1 else 0
    val rows =
        listOf(symbol("refresh") to getString(R.string.icon_default_option)) +
            (if (folder) listOf(symbol("folder") to getString(R.string.icon_first_app)) else emptyList()) +
            packs.map { (pkg, name) ->
                runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull() to
                    getString(R.string.icon_from_pack, name)
            } +
            (symbol("apps") to getString(R.string.icon_from_app)) +
            (symbol("image") to getString(R.string.icon_from_gallery))
    pickList(getString(R.string.icon), rows) { i ->
        when {
            i == 0 -> onPicked("")
            folder && i == 1 -> onPicked("first")
            i <= packs.size + firstApp -> pickPackIcon(packs[i - 1 - firstApp].first, onPicked)
            i == packs.size + 1 + firstApp ->
                pickApp(getString(R.string.icon_from_app)) { onPicked("app:${it.pkg}/${it.cls}") }
            else -> pickImage { onPicked("uri:$it") }
        }
    }
}

/** Opens [pkg]'s icon grid; [onPicked] gets the icon chosen there. */
private fun MainActivity.pickPackIcon(pkg: String, onPicked: (String) -> Unit) {
    if (loadIconPack(this, pkg) == null) {
        toast(getString(R.string.icon_pack_unreadable))
        return
    }
    IconGridActivity.onPicked = onPicked
    // Its own task, as settings: as a dialog in home's task, the Home gesture faded it out and back in together with
    // home before home was told to close it (#100).
    startActivity(
        Intent(this, IconGridActivity::class.java)
            .putExtra("pack", pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
    )
}
