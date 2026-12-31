package dev.vulcanlauncher.settings

import android.content.Intent
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.vulcanlauncher.IconGridActivity
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.icons.iconPacks
import dev.vulcanlauncher.icons.imageIcon
import dev.vulcanlauncher.icons.loadIconPack
import dev.vulcanlauncher.model.App
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.NicknameEntry
import dev.vulcanlauncher.model.NightMode
import dev.vulcanlauncher.model.actionName
import dev.vulcanlauncher.model.appKey
import dev.vulcanlauncher.model.badgeMode
import dev.vulcanlauncher.model.nightMode
import dev.vulcanlauncher.ui.Toggle
import dev.vulcanlauncher.ui.field
import dev.vulcanlauncher.ui.legend
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.pickList
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.readAsSwitch
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import dev.vulcanlauncher.ui.text
import java.util.Locale
import org.json.JSONObject

// Editing one item or app: its label, icon, swipe actions, night icon and badge, and the icon pickers.

/** App icon code for [pkg]/[cls] in [user], carrying the profile serial only for a non-personal profile. */
private fun ownIconCode(pkg: String, cls: String, user: Long) = "app:$pkg/$cls" + if (user == 0L) "" else "/$user"

/** Removes day and night drawer icon overrides for [key], dropping the entry only when nothing is left. */
private fun MainActivity.clearDrawerIcons(key: String, pkg: String): Boolean {
    val changed =
        synchronized(repo.customs) {
            val c = repo.customs.optJSONObject(key) ?: return@synchronized false
            if (c.optString("icon").isEmpty() && c.optString("night").isEmpty()) return@synchronized false
            c.remove("icon")
            c.remove("night")
            if (c.length() == 0) repo.customs.remove(key)
            store.putObj("custom", repo.customs)
            true
        }
    if (changed) {
        repo.loadApps(listOf(pkg))
        drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
    }
    return changed
}

/** What the Edit sheet edits. A null field has no row there: the item doesn't take it. */
data class ItemEdit(
    val label: String,
    val icon: String,
    val swipe: String? = null,
    val swipeDown: String? = null,
    val nightIcon: String? = null,
    val badge: Boolean? = null,
    val nicknames: String? = null,
    val trigger: String? = null,
)

/**
 * Label, icon and whichever of [edit]'s other fields it has. Empty label or icon means "use the default", an empty
 * night icon the day one. [preview] draws an icon value ("" is the default icon). [pkg]: the app whose notification
 * settings the badge row links to.
 */
fun MainActivity.editDialog(
    title: String,
    edit: ItemEdit,
    defaultLabel: String,
    preview: (String) -> Drawable?,
    folder: Boolean = false,
    defaultIcon: String = "",
    pkg: String? = null,
    appComponent: Pair<String, String>? = null,
    onSave: (ItemEdit) -> Unit,
) {
    var iconV = edit.icon
    var swipeV = edit.swipe ?: ""
    var swipeDownV = edit.swipeDown ?: ""
    var nightV = edit.nightIcon ?: ""
    var badgeV = edit.badge ?: true
    var nickV = edit.nicknames ?: ""
    var trigV = edit.trigger ?: ""
    val pad = (24 * dp).toInt()
    val box =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, 0)
        }
    val name = field(edit.label, defaultLabel.ifEmpty { getString(R.string.label) })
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
    iconView.setOnClickListener { pickIcon(folder, appComponent = appComponent, onPicked = onIconPicked) }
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
    val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    lateinit var onNightPicked: (String) -> Unit
    fun fillRows() {
        rows.removeAllViews()
        if (edit.swipe != null) {
            // A folder keeps "none", so it can opt out of the global Swipe to open; "" follows that setting.
            val shown = swipeV.ifEmpty { if (folder && looks.on("folderSwipe")) "folder" else "none" }
            rows.addView(
                listItem(symbol("up"), getString(R.string.swipe_up_action), actionName(shown, repo::appLabel)) {
                    pickAction(getString(R.string.swipe_up_action), folder) {
                        swipeV = if (it == "none" && !folder) "" else it
                        fillRows()
                    }
                },
            )
        }
        if (edit.swipeDown != null)
            rows.addView(
                listItem(
                    symbol("down"),
                    getString(R.string.swipe_down_action),
                    actionName(swipeDownV.ifEmpty { "none" }, repo::appLabel),
                ) {
                    pickAction(getString(R.string.swipe_down_action), folder) {
                        swipeDownV = if (it == "none") "" else it
                        fillRows()
                    }
                },
            )
        // Only while night mode can come on; a night icon set before stays kept either way.
        if (edit.nightIcon != null && looks.nightMode() != NightMode.OFF)
            rows.addView(
                listItem(
                    symbol("moon"),
                    getString(R.string.night_icon),
                    if (nightV.isEmpty()) getString(R.string.night_icon_same) else iconSource(nightV),
                    trailing =
                        nightV
                            .takeIf { it.isNotEmpty() }
                            ?.let { v ->
                                ImageView(this).apply {
                                    setImageDrawable(preview(v))
                                    layoutParams = LinearLayout.LayoutParams((32 * dp).toInt(), (32 * dp).toInt())
                                }
                            },
                ) {
                    pickIcon(folder, getString(R.string.night_icon_same_option), appComponent, onNightPicked)
                },
            )
        if (edit.nightIcon != null && looks.nightMode() != NightMode.OFF) {
            imageIcon(nightV)?.let { (uri, reshape) ->
                rows.addView(
                    checkRow(getString(R.string.reshape_icon), reshape) { on ->
                        nightV = if (on) "uri:$uri" else "uriraw:$uri"
                        fillRows()
                    },
                )
            }
        }
        if (edit.nicknames != null) {
            val summary =
                listOfNotNull(
                        nickV.takeIf { it.isNotBlank() }?.let { getString(R.string.search_nickname_summary, it) },
                        trigV.takeIf { it.isNotBlank() }?.let { getString(R.string.search_trigger_summary, it) },
                    )
                    .joinToString(" · ")
                    .ifEmpty { getString(R.string.search_nickname_none) }
            rows.addView(
                listItem(symbol("tag"), getString(R.string.search_edit_nickname), summary) {
                    val p = (24 * dp).toInt()
                    val g = (12 * dp).toInt()
                    val nf = field(nickV, getString(R.string.search_nickname_hint))
                    val tf = field(trigV, getString(R.string.search_trigger_hint))
                    val form =
                        LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(p, g, p, 0)
                            addView(nf, LinearLayout.LayoutParams(-1, -2))
                            addView(tf, LinearLayout.LayoutParams(-1, -2).apply { topMargin = g })
                        }
                    sheet()
                        .setTitle(R.string.search_edit_nickname)
                        .setView(form)
                        .setPositiveButton(R.string.ok) { _, _ ->
                            nickV =
                                nf.text
                                    .toString()
                                    .split(',')
                                    .map { it.trim() }
                                    .filter { it.isNotEmpty() }
                                    .joinToString(", ")
                            trigV = tf.text.toString().trim().lowercase(Locale.ROOT).filter { !it.isWhitespace() }
                            fillRows()
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                },
            )
        }
        // Only while badges are on, as there is nothing to hide otherwise.
        if (edit.badge != null && looks.badgeMode().shows) {
            val who = { name.text.toString().trim().ifEmpty { defaultLabel } }
            fun summary() = getString(if (badgeV) R.string.badge_shown_for else R.string.badge_hidden_for, who())
            val toggle = Toggle(this, badgeV)
            rows.addView(
                listItem(symbol("badge"), getString(R.string.notification_badge), summary(), trailing = toggle) { row ->
                        badgeV = !badgeV
                        toggle.checked = badgeV
                        (((row as LinearLayout).getChildAt(1) as LinearLayout).getChildAt(1) as TextView).text =
                            summary()
                    }
                    .apply { readAsSwitch(toggle) },
            )
            if (pkg != null)
                rows.addView(
                    listItem(symbol("notifications"), getString(R.string.app_notification_settings)) {
                        runCatching {
                            startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, pkg),
                            )
                        }
                    },
                )
        }
    }
    onNightPicked = {
        nightV = it
        fillRows()
    }
    fillRows()
    // The rows' own 16 dp inset lines their icons up with the dialog's 24 dp edge.
    box.addView(
        rows,
        LinearLayout.LayoutParams(-1, -2).apply { setMargins((-16 * dp).toInt(), (8 * dp).toInt(), -pad, 0) },
    )
    sheet()
        .setTitle(title)
        .setView(ScrollView(this).apply { addView(box) })
        .setPositiveButton(R.string.save) { _, _ ->
            onSave(
                ItemEdit(
                    name.text.toString().trim(),
                    iconV,
                    swipeV.takeIf { edit.swipe != null },
                    swipeDownV.takeIf { edit.swipeDown != null },
                    nightV.takeIf { edit.nightIcon != null },
                    badgeV.takeIf { edit.badge != null },
                    nickV.takeIf { edit.nicknames != null },
                    trigV.takeIf { edit.trigger != null },
                ),
            )
        }
        .setNegativeButton(R.string.cancel, null)
        .setOnDismissListener {
            if (IconGridActivity.onPicked === onIconPicked || IconGridActivity.onPicked === onNightPicked)
                IconGridActivity.onPicked = null
        }
        .show()
}

/** Where an icon value comes from, for a row's summary. */
private fun MainActivity.iconSource(icon: String): String =
    when {
        icon.startsWith("pack:") ->
            icon.removePrefix("pack:").substringBefore(':').let { p ->
                getString(R.string.icon_from_pack, iconPacks(this).firstOrNull { it.first == p }?.second ?: p)
            }
        icon.startsWith("app:") -> getString(R.string.icon_from_app)
        icon == "first" -> getString(R.string.icon_first_app)
        else -> getString(R.string.icon_from_gallery)
    }

/** Whether [key]'s app shows its notification badge: on unless its Edit sheet turned it off. */
private fun MainActivity.badgeOn(key: String) =
    synchronized(repo.customs) { repo.customs.optJSONObject(key)?.optBoolean("badge", true) != false }

/** Turns [key]'s badge on or off everywhere the app shows (home, dock, drawer, folder totals). */
private fun MainActivity.setBadge(key: String, pkg: String, on: Boolean) {
    if (on == badgeOn(key)) return
    synchronized(repo.customs) {
        val c = repo.customs.optJSONObject(key) ?: JSONObject().also { repo.customs.put(key, it) }
        if (on) c.remove("badge") else c.put("badge", false)
        store.putObj("custom", repo.customs)
    }
    repo.loadApps(listOf(pkg))
    badges.update()
    drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
}

/**
 * [replace] puts the edited item back: on the home screen by default, or into its folder. [swipes] false hides the
 * swipe actions; its own settings are kept.
 */
fun MainActivity.editItem(
    item: Item,
    swipes: Boolean = true,
    replace: (Item) -> Unit = { new ->
        editItems { list ->
            val idx = list.indexOf(item)
            if (idx >= 0) list[idx] = new
        }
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
    val own = if (item.isApp) ownIconCode(item.pkg, item.cls, item.user) else ""
    editDialog(
        getString(if (item.folder) R.string.edit_folder else R.string.edit),
        ItemEdit(
            item.label,
            item.icon,
            item.swipe.takeIf { swipes },
            item.swipeDown.takeIf { swipes },
            item.nightIcon,
            badgeOn(item.appKey).takeIf { item.isApp },
        ),
        default,
        // The day icon, even at night: the night one has its own row.
        { ic ->
            resolve(item.copy(icon = ic, nightIcon = ""))?.second?.let { d ->
                if (item.folder) d
                else dev.vulcanlauncher.icons.withProfileBadge(this, d, repo.badgeKey(item.pkg, item.user))
            }
        },
        item.folder,
        own,
        item.pkg.takeIf { item.isApp },
        (item.pkg to item.cls).takeIf { item.isApp },
    ) { e ->
        val clearedDrawerCustom =
            if (own.isNotEmpty() && e.icon == own) clearDrawerIcons(item.appKey, item.pkg) else false
        e.badge?.let { setBadge(item.appKey, item.pkg, it) }
        val next =
            item.copy(
                label = e.label,
                icon = if (e.icon == own) "" else e.icon,
                swipe = e.swipe ?: item.swipe,
                swipeDown = e.swipeDown ?: item.swipeDown,
                nightIcon = e.nightIcon ?: item.nightIcon,
            )
        replace(next)
        if (clearedDrawerCustom && next == item) render()
    }
}

/** Drawer edits apply to the app everywhere it has no home-screen override. */
fun MainActivity.editApp(app: App) {
    val c = repo.customs.optJSONObject(app.key)
    val self = "app:${app.pkg}/${app.cls}"
    val own = ownIconCode(app.pkg, app.cls, app.serial)
    val existingNick = store.nicknames().firstOrNull { it.kind == "app" && it.target == app.key }
    editDialog(
        getString(R.string.edit_app),
        ItemEdit(
            c?.optString("label") ?: "",
            c?.optString("icon") ?: "",
            nightIcon = c?.optString("night") ?: "",
            badge = badgeOn(app.key),
            nicknames = existingNick?.nicknames?.joinToString(", ").orEmpty(),
            trigger = existingNick?.trigger.orEmpty(),
        ),
        app.info.label.toString(),
        { ic ->
            dev.vulcanlauncher.icons.withProfileBadge(
                this,
                icons.get(app.pkg, app.cls, ic, older = { repo.older(app) }) { app.info.getIcon(0) },
                repo.badgeKey(app.pkg, app.serial),
            )
        },
        pkg = app.pkg,
        appComponent = app.pkg to app.cls,
    ) { e ->
        val resetIcon = e.icon.isEmpty() || e.icon == self || e.icon == own
        synchronized(repo.customs) {
            val entry = repo.customs.optJSONObject(app.key) ?: JSONObject()
            if (e.label.isEmpty()) entry.remove("label") else entry.put("label", e.label)
            if (resetIcon) entry.remove("icon") else entry.put("icon", e.icon)
            if (e.nightIcon.isNullOrEmpty()) entry.remove("night") else entry.put("night", e.nightIcon)
            if (e.badge == false) entry.put("badge", false) else entry.remove("badge")
            if (entry.length() == 0) repo.customs.remove(app.key) else repo.customs.put(app.key, entry)
            store.putObj("custom", repo.customs)
        }
        if (e.nicknames != null || e.trigger != null) {
            val nicks = e.nicknames.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val trig = e.trigger.orEmpty().trim().lowercase(Locale.ROOT).filter { !it.isWhitespace() }
            val rest = store.nicknames().filterNot { it.kind == "app" && it.target == app.key }
            val updated =
                if (nicks.isEmpty() && trig.isEmpty()) rest
                else
                    listOf(NicknameEntry(app.key, "app", e.label.ifEmpty { app.info.label.toString() }, nicks, trig)) +
                        rest
            store.saveNicknames(updated)
        }
        repo.loadApps(listOf(app.pkg))
        drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
        render()
    }
}

/** Opens the icon picker directly for [item] (e.g. holding the Edit tile in a popup menu, #272). */
fun MainActivity.pickItemIcon(
    item: Item,
    replace: (Item) -> Unit = { new ->
        editItems { list ->
            val idx = list.indexOf(item)
            if (idx >= 0) list[idx] = new
        }
    },
) {
    val own = if (item.isApp) ownIconCode(item.pkg, item.cls, item.user) else ""
    pickIcon(item.folder, appComponent = (item.pkg to item.cls).takeIf { item.isApp }) { chosen ->
        val resolved = chosen.ifEmpty { own }
        val clearedDrawerCustom =
            if (own.isNotEmpty() && resolved == own) clearDrawerIcons(item.appKey, item.pkg) else false
        val next = item.copy(icon = if (resolved == own) "" else resolved)
        replace(next)
        if (clearedDrawerCustom && next == item) render()
    }
}

/** Opens the icon picker directly for drawer [app] (e.g. holding the Edit tile in a popup menu, #272). */
fun MainActivity.pickAppIcon(app: App) {
    val self = "app:${app.pkg}/${app.cls}"
    val own = ownIconCode(app.pkg, app.cls, app.serial)
    pickIcon(appComponent = app.pkg to app.cls) { chosen ->
        val reset = chosen.isEmpty() || chosen == self || chosen == own
        synchronized(repo.customs) {
            val existing = repo.customs.optJSONObject(app.key)
            if (reset) {
                if (existing != null) {
                    existing.remove("icon")
                    existing.remove("night")
                    if (existing.length() == 0) repo.customs.remove(app.key)
                    store.putObj("custom", repo.customs)
                }
            } else {
                val entry = existing ?: JSONObject().also { repo.customs.put(app.key, it) }
                entry.put("icon", chosen)
                store.putObj("custom", repo.customs)
            }
        }
        repo.loadApps(listOf(app.pkg))
        drawerOrNull?.let { d -> if (d.visible) d.refresh() else d.invalidate() }
        render()
    }
}

private val packMatchLoader =
    java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "vulcan-pack-match").apply { isDaemon = true }
    }

/**
 * [default] names the first choice, which picks "". When [appComponent] is set and icon packs are installed, a
 * horizontal strip at the top shows each pack's default icon for that app for 1-tap selection (#275).
 */
fun MainActivity.pickIcon(
    folder: Boolean = false,
    default: String = getString(R.string.icon_default_option),
    appComponent: Pair<String, String>? = null,
    onPicked: (String) -> Unit,
) {
    val packs = iconPacks(this)
    val firstApp = if (folder) 1 else 0
    val rows =
        listOf(symbol("refresh") to default) +
            (if (folder) listOf(symbol("folder") to getString(R.string.icon_first_app)) else emptyList()) +
            packs.map { (pkg, name) ->
                runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull() to
                    getString(R.string.icon_from_pack, name)
            } +
            (symbol("apps") to getString(R.string.icon_from_app)) +
            (symbol("image") to getString(R.string.icon_from_gallery))
    fun handlePick(i: Int) {
        when {
            i == 0 -> onPicked("")
            folder && i == 1 -> onPicked("first")
            i <= packs.size + firstApp -> pickPackIcon(packs[i - 1 - firstApp].first, onPicked)
            i == packs.size + 1 + firstApp ->
                pickApp(getString(R.string.icon_from_app)) { onPicked("app:${it.pkg}/${it.cls}") }
            else -> pickImage { onPicked("uri:$it") }
        }
    }
    if (appComponent == null || packs.isEmpty()) {
        pickList(getString(R.string.icon), rows, onPick = ::handlePick)
        return
    }
    val hPad = (24 * dp).toInt()
    val stripBox =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
    val stripRow =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(hPad, (4 * dp).toInt(), hPad, (8 * dp).toInt())
        }
    stripBox.addView(
        legend(getString(R.string.icon_pack_matches), 11f).apply {
            setPadding(hPad, (8 * dp).toInt(), hPad, (4 * dp).toInt())
        },
    )
    stripBox.addView(
        HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(stripRow)
        },
    )
    stripBox.addView(
        View(this).apply {
            setBackgroundColor(m3.outlineVariant)
            layoutParams =
                LinearLayout.LayoutParams(-1, maxOf(1, (dp / 2).toInt())).apply {
                    setMargins(hPad, (4 * dp).toInt(), hPad, (4 * dp).toInt())
                }
        },
    )
    val content =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(stripBox)
        }
    lateinit var dlg: android.app.AlertDialog
    rows.forEachIndexed { i, (icon, label) ->
        content.addView(
            listItem(icon, label, dense = true) {
                    dlg.dismiss()
                    handlePick(i)
                }
                .apply { setPadding(hPad, paddingTop, hPad, paddingBottom) },
        )
    }
    val dismissed = java.util.concurrent.atomic.AtomicBoolean(false)
    dlg =
        sheet()
            .setTitle(R.string.icon)
            .setView(ScrollView(this).apply { addView(content) })
            .setNegativeButton(R.string.cancel, null)
            .setOnDismissListener { dismissed.set(true) }
            .show()
    val alive = lifetime.token()
    val (targetPkg, targetCls) = appComponent
    packMatchLoader.execute {
        val matches = ArrayList<Triple<String, String, Drawable>>()
        for ((packPkg, packName) in packs) {
            if (!alive() || dismissed.get()) return@execute
            val pack = loadIconPack(applicationContext, packPkg, cache = false) ?: continue
            val drawableName = pack.matchDrawable(targetPkg, targetCls) ?: continue
            val icon = icons.previewPackIcon(pack, drawableName) ?: continue
            matches += Triple(packName, "pack:$packPkg:$drawableName", icon)
        }
        if (matches.isEmpty() || !alive() || dismissed.get()) return@execute
        later {
            if (!alive() || !dlg.isShowing) return@later
            val tileW = (72 * dp).toInt()
            val iconSize = (44 * dp).toInt()
            val tilePad = (6 * dp).toInt()
            matches.forEach { (packName, code, drawable) ->
                stripRow.addView(
                    LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(tilePad, tilePad, tilePad, tilePad)
                        background = pressable(rounded(m3.surfaceHighest, 14 * dp), 14 * dp)
                        addView(
                            ImageView(context).apply {
                                setImageDrawable(drawable)
                                scaleType = ImageView.ScaleType.FIT_CENTER
                            },
                            LinearLayout.LayoutParams(iconSize, iconSize),
                        )
                        addView(
                            text(packName, 11f, m3.onSurfaceVariant).apply {
                                gravity = Gravity.CENTER
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                setPadding(0, (4 * dp).toInt(), 0, 0)
                            },
                            LinearLayout.LayoutParams(-1, -2),
                        )
                        setOnClickListener {
                            dlg.dismiss()
                            onPicked(code)
                        }
                    },
                    LinearLayout.LayoutParams(tileW, -2).apply { marginEnd = (8 * dp).toInt() },
                )
            }
            stripBox.visibility = View.VISIBLE
        }
    }
}

/** Opens [pkg]'s icon grid; [onPicked] gets the icon chosen there. */
private fun MainActivity.pickPackIcon(pkg: String, onPicked: (String) -> Unit) {
    if (loadIconPack(this, pkg) == null) {
        toast(getString(R.string.icon_pack_unreadable))
        return
    }
    val token = IconGridActivity.setPick(onPicked)
    // Its own task, as settings: as a dialog in home's task, the Home gesture faded it out and back in together with
    // home before home was told to close it (#100).
    startActivity(
        Intent(this, IconGridActivity::class.java)
            .putExtra("pack", pkg)
            .putExtra("pickToken", token)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
    )
}
