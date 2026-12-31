package dev.vulcanlauncher.drawer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import android.text.InputType
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.home.granted
import dev.vulcanlauncher.home.launch
import dev.vulcanlauncher.home.open
import dev.vulcanlauncher.home.openFolder
import dev.vulcanlauncher.home.startShortcut
import dev.vulcanlauncher.icons.flatIcon
import dev.vulcanlauncher.model.BookmarkItem
import dev.vulcanlauncher.model.Choice
import dev.vulcanlauncher.model.Command
import dev.vulcanlauncher.model.CommandKind
import dev.vulcanlauncher.model.GROUP_TITLES
import dev.vulcanlauncher.model.Group
import dev.vulcanlauncher.model.GroupType
import dev.vulcanlauncher.model.LOOK
import dev.vulcanlauncher.model.LOOKS
import dev.vulcanlauncher.model.MAX_INLINE_SHORTCUTS
import dev.vulcanlauncher.model.MIN_SHORTCUT_QUERY_LEN
import dev.vulcanlauncher.model.NicknameEntry
import dev.vulcanlauncher.model.NoteItem
import dev.vulcanlauncher.model.PAGE_CHOICES
import dev.vulcanlauncher.model.ParsedQuery
import dev.vulcanlauncher.model.SearchCommand
import dev.vulcanlauncher.model.SearchConfig
import dev.vulcanlauncher.model.SearchEngineDef
import dev.vulcanlauncher.model.SearchHistoryEntry
import dev.vulcanlauncher.model.SearchScope
import dev.vulcanlauncher.model.bareCommand
import dev.vulcanlauncher.model.calc
import dev.vulcanlauncher.model.calcText
import dev.vulcanlauncher.model.camelAcronym
import dev.vulcanlauncher.model.colorQuery
import dev.vulcanlauncher.model.command
import dev.vulcanlauncher.model.convert
import dev.vulcanlauncher.model.dateCalc
import dev.vulcanlauncher.model.dockIndex
import dev.vulcanlauncher.model.drawerShortcutKey
import dev.vulcanlauncher.model.engineSearchUrl
import dev.vulcanlauncher.model.isDock
import dev.vulcanlauncher.model.matchCustomCommands
import dev.vulcanlauncher.model.matchNormalized
import dev.vulcanlauncher.model.normalizeUrlInput
import dev.vulcanlauncher.model.parseActivityTarget
import dev.vulcanlauncher.model.phoneNumber
import dev.vulcanlauncher.model.recordHistory
import dev.vulcanlauncher.model.resolveCommandUri
import dev.vulcanlauncher.model.searchBookmarks
import dev.vulcanlauncher.model.searchForm
import dev.vulcanlauncher.model.searchGroups
import dev.vulcanlauncher.model.searchHomeFolders
import dev.vulcanlauncher.model.searchNotes
import dev.vulcanlauncher.model.takesArgument
import dev.vulcanlauncher.model.urlLabel
import dev.vulcanlauncher.model.validateCommandTarget
import dev.vulcanlauncher.model.webLink
import dev.vulcanlauncher.model.worldClock
import dev.vulcanlauncher.showSettings
import dev.vulcanlauncher.ui.field
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.symbol
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Category header grouping for rich search rows. */
internal enum class HitCategory(val titleRes: Int) {
    ENGINE(R.string.search_cat_engine),
    COMMAND(R.string.search_cat_commands),
    SHORTCUT(R.string.search_cat_shortcuts),
    NOTE(R.string.search_cat_notes),
    BOOKMARK(R.string.search_cat_bookmarks),
    CALENDAR(R.string.search_cat_calendar),
    FOLDER(R.string.search_cat_folders),
    SETTING(R.string.search_cat_settings),
    VULCAN_SETTING(R.string.search_cat_vulcan),
}

internal data class HitAction(val label: String, val symbol: String? = null, val run: () -> Unit)

internal data class ContactAction(
    val label: String,
    val symbol: String? = null,
    val badge: String? = null,
    val run: () -> Unit,
)

/** Structured Appliance-styled rich search results rendered in [SearchPanel]. */
internal sealed class RichHit {
    /** Hero quick-answer card: calculator, units, date/time, world clock, color preview, timer/alarm, phone, URL. */
    data class Answer(
        val headline: String,
        val detail: String,
        val badge: String,
        val symbol: String? = null,
        val swatchColor: Int? = null,
        val primaryAction: HitAction,
        val secondaryActions: List<HitAction> = emptyList(),
    ) : RichHit()

    /** Contact row with photo/initials and inline Call / SMS / WhatsApp / Telegram / Signal / Meet action buttons. */
    data class Contact(
        val id: Long,
        val name: String,
        val phone: String,
        val allPhones: List<String>,
        val photo: Drawable?,
        val lookupUri: Uri,
        val actions: List<ContactAction>,
        val onOpen: () -> Unit,
    ) : RichHit()

    /**
     * Categorized list row (shortcuts, bookmarks, notes, calendar, folders/tabs, Android & Vulcan settings, engines).
     */
    data class Row(
        val category: HitCategory,
        val title: String,
        val subtitle: String = "",
        val icon: Drawable? = null,
        val symbol: String? = null,
        val spoken: String? = null,
        val onClick: (View?) -> Unit,
        val onLongClick: ((View) -> Unit)? = null,
        val trailingAction: HitAction? = null,
    ) : RichHit()
}

private data class SettingTarget(
    val titleRes: Int,
    val action: String,
    val synonyms: List<String> = emptyList(),
    val minApi: Int = 0,
)

/** Curated Android settings pages searchable by localized title, English synonyms, and user nicknames. */
private val SETTINGS_PAGES: List<SettingTarget> =
    listOf(
        SettingTarget(R.string.page_wifi, Settings.ACTION_WIFI_SETTINGS, listOf("wlan", "internet", "wireless")),
        SettingTarget(
            R.string.page_bluetooth,
            Settings.ACTION_BLUETOOTH_SETTINGS,
            listOf("bt", "pair", "headphones", "earbuds"),
        ),
        SettingTarget(
            R.string.page_network,
            Settings.ACTION_WIRELESS_SETTINGS,
            listOf("mobile", "cellular", "sim", "hotspot", "tethering"),
        ),
        SettingTarget(R.string.page_data_usage, Settings.ACTION_DATA_USAGE_SETTINGS, listOf("mobile data", "sim"), 28),
        SettingTarget(R.string.page_vpn, Settings.ACTION_VPN_SETTINGS, listOf("proxy", "tunnel")),
        SettingTarget(R.string.page_nfc, Settings.ACTION_NFC_SETTINGS, listOf("tap to pay", "contactless")),
        SettingTarget(R.string.page_airplane, Settings.ACTION_AIRPLANE_MODE_SETTINGS, listOf("flight")),
        SettingTarget(R.string.page_cast, Settings.ACTION_CAST_SETTINGS, listOf("mirror", "chromecast", "tv")),
        SettingTarget(
            R.string.page_display,
            Settings.ACTION_DISPLAY_SETTINGS,
            listOf("brightness", "screen", "dark mode", "font size", "refresh rate", "timeout"),
        ),
        SettingTarget(R.string.page_night_light, Settings.ACTION_NIGHT_DISPLAY_SETTINGS, listOf("blue light", "warm")),
        SettingTarget(
            R.string.page_sound,
            Settings.ACTION_SOUND_SETTINGS,
            listOf("volume", "ringtone", "haptics", "vibrate", "audio"),
        ),
        SettingTarget(
            R.string.page_dnd,
            Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS,
            listOf("dnd", "silent", "mute", "quiet"),
        ),
        SettingTarget(
            R.string.page_notifications,
            if (Build.VERSION.SDK_INT >= 31) Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS
            else Settings.ACTION_SETTINGS,
            listOf("alerts", "app notifications"),
        ),
        SettingTarget(
            R.string.page_notification_history,
            "android.settings.NOTIFICATION_HISTORY",
            listOf("past notifications", "missed"),
            30,
        ),
        SettingTarget(R.string.page_battery, Intent.ACTION_POWER_USAGE_SUMMARY, listOf("power", "charging", "saver")),
        SettingTarget(
            R.string.page_battery_opt,
            Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
            listOf("background", "sleep", "unrestricted"),
        ),
        SettingTarget(
            R.string.page_storage,
            Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
            listOf("space", "disk", "memory"),
        ),
        SettingTarget(R.string.page_apps, Settings.ACTION_APPLICATION_SETTINGS, listOf("manage apps", "uninstall")),
        SettingTarget(
            R.string.page_default_apps,
            Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
            listOf("browser", "dialer", "sms"),
        ),
        SettingTarget(R.string.page_home_app, Settings.ACTION_HOME_SETTINGS, listOf("launcher", "default launcher")),
        SettingTarget(R.string.page_assistant, Settings.ACTION_VOICE_INPUT_SETTINGS, listOf("voice", "speech")),
        SettingTarget(R.string.page_location, Settings.ACTION_LOCATION_SOURCE_SETTINGS, listOf("gps")),
        SettingTarget(
            R.string.page_privacy,
            Settings.ACTION_PRIVACY_SETTINGS,
            listOf("permissions", "camera", "mic"),
            29,
        ),
        SettingTarget(
            R.string.page_security,
            Settings.ACTION_SECURITY_SETTINGS,
            listOf("lock screen", "pin", "password", "screen lock"),
        ),
        SettingTarget(
            R.string.page_biometrics,
            Settings.ACTION_BIOMETRIC_ENROLL,
            listOf("fingerprint", "face unlock"),
            30,
        ),
        SettingTarget(
            R.string.page_accounts,
            Settings.ACTION_SYNC_SETTINGS,
            listOf("sync", "google account", "autofill"),
        ),
        SettingTarget(
            R.string.page_accessibility,
            Settings.ACTION_ACCESSIBILITY_SETTINGS,
            listOf("talkback", "captions", "magnification", "font"),
        ),
        SettingTarget(R.string.page_language, Settings.ACTION_LOCALE_SETTINGS, listOf("languages", "locale")),
        SettingTarget(
            R.string.page_keyboard,
            Settings.ACTION_INPUT_METHOD_SETTINGS,
            listOf("ime", "typing", "gboard", "spell"),
        ),
        SettingTarget(R.string.page_date, Settings.ACTION_DATE_SETTINGS, listOf("clock", "timezone", "24 hour")),
        SettingTarget(
            R.string.page_system_update,
            "android.settings.SYSTEM_UPDATE_SETTINGS",
            listOf("ota", "android update", "patch"),
        ),
        SettingTarget(R.string.page_printing, Settings.ACTION_PRINT_SETTINGS, listOf("printer")),
        SettingTarget(
            R.string.page_usage_access,
            Settings.ACTION_USAGE_ACCESS_SETTINGS,
            listOf("screen time", "digital wellbeing"),
        ),
        SettingTarget(
            R.string.page_overlay,
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            listOf("draw over", "floating"),
        ),
        SettingTarget(
            R.string.page_unknown_apps,
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            listOf("sideload", "apk", "install"),
        ),
        SettingTarget(
            R.string.page_developer,
            Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
            listOf("adb", "usb debugging", "dev", "animator"),
        ),
        SettingTarget(
            R.string.page_about,
            Settings.ACTION_DEVICE_INFO_SETTINGS,
            listOf("model", "android version", "build number", "imei"),
        ),
        SettingTarget(
            R.string.page_android_settings,
            Settings.ACTION_SETTINGS,
            listOf("system settings", "preferences"),
        ),
    )

/** Expiring single-thread worker for drawer search: reclaims its native thread stack after 10 s idle (#198). */
private val searchWorker =
    java.util.concurrent
        .ThreadPoolExecutor(
            1,
            1,
            10L,
            java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.LinkedBlockingQueue(),
        ) { r ->
            Thread(r, "vulcan-search").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
        }
        .apply { allowCoreThreadTimeOut(true) }

/** Coalescing window for slow off-thread search providers while typing multi-character queries. */
private const val LATER_RICH_DELAY_MS = 48L

/** Subsample factor for a [width]×[height] contact photo rendered inside a [targetPx] avatar, or 0 if invalid. */
internal fun contactPhotoSampleSize(width: Int, height: Int, targetPx: Int): Int {
    if (width <= 0 || height <= 0) return 0
    return dev.vulcanlauncher.icons.sampleSize(minOf(width, height), targetPx.coerceAtLeast(1))
}

private val WHATSAPP_PKGS = listOf("com.whatsapp", "com.whatsapp.w4b")
private val TELEGRAM_PKGS = listOf("org.telegram.messenger", "org.thunderdog.challegram")
private val SIGNAL_PKGS = listOf("org.thoughtcrime.securesms")
private val MEET_PKGS = listOf("com.google.android.apps.meetings", "com.google.android.apps.tachyon")

/** Installed browsers (`packageName to label`), discovered via `ACTION_VIEW` on `https://`. */
fun installedBrowsers(pm: PackageManager): List<Pair<String, String>> {
    val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
    val resolved =
        if (Build.VERSION.SDK_INT >= 33)
            pm.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
        else @Suppress("DEPRECATION") pm.queryIntentActivities(probe, PackageManager.MATCH_ALL)
    val seen = HashSet<String>()
    return resolved
        .mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            if (!seen.add(pkg)) return@mapNotNull null
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
            pkg to label
        }
        .sortedBy { it.second.lowercase(Locale.ROOT) }
}

/**
 * What drawer search finds besides apps: tools, contacts, shortcuts, calendar, bookmarks, notes, settings & engines.
 */
internal class DrawerSearch(private val a: MainActivity, private val m3: dev.vulcanlauncher.ui.Palette) {
    /** Bumped on every query: work for an older one is skipped, and its results are dropped. */
    @Volatile private var asked = 0
    private val uiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingLater: Runnable? = null
    private var pendingTopShortcuts: Runnable? = null

    /** Drops what [laterRich] and [laterTopAppShortcuts] have under way; the next results come from a new query. */
    fun cancel() {
        asked++
        pendingLater?.let(uiHandler::removeCallbacks)
        pendingLater = null
        pendingTopShortcuts?.let(uiHandler::removeCallbacks)
        pendingTopShortcuts = null
    }

    /** Installed-package checks for messenger and engine apps, reset on [forget]; read on the worker and UI thread. */
    private val installedCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private fun isInstalled(pkg: String): Boolean {
        installedCache[pkg]?.let {
            return it
        }
        if (a.repo.apps.values.any { it.pkg == pkg }) {
            installedCache[pkg] = true
            return true
        }
        // Avoid main-thread PackageManager disk reads (StrictMode) while typing; launchable targets are in repo.apps.
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return false
        return installedCache.getOrPut(pkg) {
            runCatching { a.packageManager.getPackageInfo(pkg, 0) != null }.getOrDefault(false)
        }
    }

    private fun hasWhatsApp(): Boolean = WHATSAPP_PKGS.any(::isInstalled)

    /** Copies [text] to the system clipboard; Android 13+ confirms copies natively. */
    fun copyText(text: String) {
        a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(text, text))
        if (Build.VERSION.SDK_INT < 33) a.toast(R.string.copied)
    }

    /** Records an opened query or result in opt-in local search history when enabled in [SearchConfig]. */
    fun recordOpened(kind: String, value: String, label: String) {
        if (!a.store.searchConfig().saveHistory) return
        val v = value.trim()
        if (v.isEmpty()) return
        val next =
            recordHistory(a.store.searchHistory(), SearchHistoryEntry(kind, v, label, System.currentTimeMillis()))
        a.store.saveSearchHistory(next)
    }

    /** Records an opened app from search (history + learned habit) in a single batched prefs write. */
    fun recordAppPicked(historyQuery: String, habitQuery: String, appKey: String, appLabel: String) {
        val cfg = a.store.searchConfig()
        a.store.recordSearchAppPick(
            historyQuery = historyQuery,
            habitQuery = habitQuery,
            appKey = appKey,
            appLabel = appLabel,
            saveHistory = cfg.saveHistory,
            saveHabit = cfg.learnHabits,
        )
    }

    fun isSystemApp(app: dev.vulcanlauncher.model.App): Boolean =
        (app.info.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0

    fun openAppInfo(app: dev.vulcanlauncher.model.App) {
        runCatching { a.launcherApps.startAppDetailsActivity(app.info.componentName, app.info.user, null, null) }
    }

    fun toggleAppHidden(key: String) {
        val hidden = a.repo.spaces.hidden
        if (!hidden.remove(key)) hidden += key
        a.repo.spaces.setHidden(hidden)
        a.drawerOrNull?.refresh()
    }

    /**
     * Slow off-UI-thread sources: app shortcuts, richer contacts (with phone & messaging actions), and calendar events.
     */
    fun laterRich(
        parsed: ParsedQuery,
        shown: Set<Pair<String, android.os.UserHandle>>,
        iconPx: Int,
        done: (List<RichHit.Row>, List<RichHit.Contact>, List<RichHit.Row>) -> Unit,
    ) {
        val mine = ++asked
        pendingLater?.let(uiHandler::removeCallbacks)
        pendingLater = null
        val scope = parsed.scope
        val q = parsed.query
        val browse = parsed.browseSection
        val wantShortcuts = scope == SearchScope.ALL || scope == SearchScope.SHORTCUTS
        val wantContacts = scope == SearchScope.ALL || scope == SearchScope.CONTACTS
        val wantCalendar = scope == SearchScope.ALL || scope == SearchScope.CALENDAR
        if (!wantShortcuts && !wantContacts && !wantCalendar) return
        val dispatch = Runnable {
            pendingLater = null
            if (asked != mine) return@Runnable
            searchWorker.execute {
                if (asked != mine) return@execute
                val shortcuts =
                    if (wantShortcuts) runCatching { shortcutsRich(q, shown, iconPx, browse) }.getOrDefault(emptyList())
                    else emptyList()
                if (asked != mine) return@execute
                val contacts =
                    if (wantContacts) runCatching { contactsRich(q, browse) }.getOrDefault(emptyList()) else emptyList()
                if (asked != mine) return@execute
                val events =
                    if (wantCalendar) runCatching { eventsRich(q, browse) }.getOrDefault(emptyList()) else emptyList()
                a.runOnUiThread { if (asked == mine) done(shortcuts, contacts, events) }
            }
        }
        if (!browse && q.isNotEmpty()) {
            pendingLater = dispatch
            uiHandler.postDelayed(dispatch, LATER_RICH_DELAY_MS)
        } else {
            dispatch.run()
        }
    }

    /**
     * The frequent row's suggested shortcuts: [codes] best first, looked up off the UI thread (binder calls and icon
     * decoding). [done] gets, on the UI thread, up to three that their apps still offer, each with its code.
     */
    fun suggestedShortcuts(codes: List<String>, iconPx: Int, done: (List<Pair<String, Drawer.Entry.ActionE>>) -> Unit) {
        searchWorker.execute {
            val found = runCatching {
                codes
                    .asSequence()
                    .mapNotNull { code ->
                        runCatching { a.repo.shortcutOf(code)?.let { code to it } }.getOrNull()
                    }
                    .mapNotNull { (code, s) ->
                        runCatching {
                            code to
                                Drawer.Entry.ActionE(
                                    s.shortLabel?.toString().orEmpty(),
                                    flatIcon(a, a.repo.shortcutIcon(s), iconPx),
                                ) { v ->
                                    a.startShortcut(s.`package`, s.id, s.userHandle, v)
                                }
                        }
                            .getOrNull()
                    }
                    .take(3)
                    .toList()
            }
                .getOrDefault(emptyList())
            a.runOnUiThread { done(found) }
        }
    }

    /**
     * Richer contact search: searches both name and phone number, with multi-number & messaging actions. Off UI thread.
     */
    private fun contactsRich(q: String, browse: Boolean): List<RichHit.Contact> {
        if (!a.looks.on("contactSearch") || !a.granted(android.Manifest.permission.READ_CONTACTS)) return emptyList()
        if (!browse && q.length < 2) return emptyList()
        val limit = if (browse) 8 else 5
        val rawContacts = LinkedHashMap<Long, Triple<String, String?, Uri>>() // id -> (name, photoUri, lookupUri)
        val cr = a.contentResolver

        fun addRow(id: Long, lookup: String?, name: String?, photoUri: String?) {
            if (rawContacts.size >= limit || id in rawContacts) return
            val uri = if (lookup != null) ContactsContract.Contacts.getLookupUri(id, lookup) else null
            if (uri == null) return
            rawContacts[id] = Triple(name.orEmpty().ifBlank { "?" }, photoUri, uri)
        }

        if (browse) {
            // Favourites first, then alphabetical.
            runCatching {
                cr.query(
                        ContactsContract.Contacts.CONTENT_URI,
                        arrayOf(
                            ContactsContract.Contacts._ID,
                            ContactsContract.Contacts.LOOKUP_KEY,
                            ContactsContract.Contacts.DISPLAY_NAME,
                            ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
                        ),
                        "${ContactsContract.Contacts.HAS_PHONE_NUMBER} = 1",
                        null,
                        "${ContactsContract.Contacts.STARRED} DESC, ${ContactsContract.Contacts.DISPLAY_NAME} ASC",
                    )
                    ?.use { c ->
                        while (c.moveToNext() && rawContacts.size < limit) {
                            addRow(c.getLong(0), c.getString(1), c.getString(2), c.getString(3))
                        }
                    }
            }
        } else {
            // 1. Name filter
            runCatching {
                cr.query(
                        Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_FILTER_URI, Uri.encode(q)),
                        arrayOf("_id", "lookup", "display_name", "photo_thumb_uri"),
                        null,
                        null,
                        null,
                    )
                    ?.use { c ->
                        while (c.moveToNext() && rawContacts.size < limit) {
                            addRow(c.getLong(0), c.getString(1), c.getString(2), c.getString(3))
                        }
                    }
            }
            // 2. Phone number filter (finds contacts when typing digits!)
            if (rawContacts.size < limit && q.any(Char::isDigit)) {
                runCatching {
                    cr.query(
                            Uri.withAppendedPath(
                                ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI,
                                Uri.encode(q),
                            ),
                            arrayOf(
                                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                                ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
                                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                                ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI,
                            ),
                            null,
                            null,
                            null,
                        )
                        ?.use { c ->
                            while (c.moveToNext() && rawContacts.size < limit) {
                                addRow(c.getLong(0), c.getString(1), c.getString(2), c.getString(3))
                            }
                        }
                }
            }
        }
        if (rawContacts.isEmpty()) return emptyList()

        // Batch-fetch phone numbers and WhatsApp/Telegram/Signal/Meet MIME rows for matched contact IDs.
        val idsSql = rawContacts.keys.joinToString(",")
        val phonesById = HashMap<Long, MutableList<String>>()
        val mimeDataById = HashMap<Long, MutableMap<String, Long>>() // contactId -> (mime -> dataId)
        runCatching {
            cr.query(
                    ContactsContract.Data.CONTENT_URI,
                    arrayOf(
                        ContactsContract.Data._ID,
                        ContactsContract.Data.CONTACT_ID,
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ),
                    "${ContactsContract.Data.CONTACT_ID} IN ($idsSql)",
                    null,
                    null,
                )
                ?.use { c ->
                    while (c.moveToNext()) {
                        val dataId = c.getLong(0)
                        val cid = c.getLong(1)
                        val mime = c.getString(2) ?: continue
                        when (mime) {
                            ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE -> {
                                val num = c.getString(3)?.trim().orEmpty()
                                if (num.isNotEmpty()) {
                                    val list = phonesById.getOrPut(cid) { ArrayList() }
                                    val norm = num.filter { it.isDigit() || it == '+' }
                                    if (list.none { it.filter { ch -> ch.isDigit() || ch == '+' } == norm }) list += num
                                }
                            }
                            "vnd.android.cursor.item/vnd.com.whatsapp.profile",
                            "vnd.android.cursor.item/vnd.org.telegram.messenger.android.profile",
                            "vnd.android.cursor.item/vnd.org.thoughtcrime.securesms.contact",
                            "vnd.android.cursor.item/vnd.google.android.apps.tachyon.phone",
                            "vnd.android.cursor.item/vnd.google.android.apps.meetings.call" -> {
                                mimeDataById.getOrPut(cid) { HashMap() }.putIfAbsent(mime, dataId)
                            }
                        }
                    }
                }
        }

        val whatsappInstalled = hasWhatsApp()
        val telegramInstalled = TELEGRAM_PKGS.any(::isInstalled)
        val signalInstalled = SIGNAL_PKGS.any(::isInstalled)
        val meetInstalled = MEET_PKGS.any(::isInstalled)

        return rawContacts.map { (cid, triple) ->
            val (name, photoUri, lookupUri) = triple
            val phones = phonesById[cid].orEmpty()
            val primaryPhone = phones.firstOrNull().orEmpty()
            val mimes = mimeDataById[cid].orEmpty()
            val actions = ArrayList<ContactAction>()
            if (phones.isNotEmpty()) {
                actions +=
                    ContactAction(a.getString(R.string.search_action_call), symbol = "phone") {
                        pickPhoneOrRun(phones) { num ->
                            val tel = num.filter { it.isDigit() || it == '+' }
                            recordOpened("contact", lookupUri.toString(), name)
                            startSafe(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$tel")), name)
                        }
                    }
                actions +=
                    ContactAction(a.getString(R.string.search_action_sms), symbol = "message") {
                        pickPhoneOrRun(phones) { num ->
                            val tel = num.filter { it.isDigit() || it == '+' }
                            recordOpened("contact", lookupUri.toString(), name)
                            startSafe(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$tel")), name)
                        }
                    }
            }
            val waDataId = mimes["vnd.android.cursor.item/vnd.com.whatsapp.profile"]
            if (whatsappInstalled && (waDataId != null || phones.isNotEmpty())) {
                actions +=
                    ContactAction(a.getString(R.string.search_action_whatsapp), badge = "WA") {
                        recordOpened("contact", lookupUri.toString(), name)
                        if (waDataId != null) {
                            openContactMime(waDataId, "vnd.android.cursor.item/vnd.com.whatsapp.profile", name)
                        } else {
                            pickPhoneOrRun(phones) { num -> openWhatsAppNumber(num) }
                        }
                    }
            }
            val tgDataId = mimes["vnd.android.cursor.item/vnd.org.telegram.messenger.android.profile"]
            if (telegramInstalled && tgDataId != null) {
                actions +=
                    ContactAction(a.getString(R.string.search_action_telegram), badge = "TG") {
                        recordOpened("contact", lookupUri.toString(), name)
                        openContactMime(
                            tgDataId,
                            "vnd.android.cursor.item/vnd.org.telegram.messenger.android.profile",
                            name,
                        )
                    }
            }
            val sgDataId = mimes["vnd.android.cursor.item/vnd.org.thoughtcrime.securesms.contact"]
            if (signalInstalled && sgDataId != null) {
                actions +=
                    ContactAction(a.getString(R.string.search_action_signal), badge = "SG") {
                        recordOpened("contact", lookupUri.toString(), name)
                        openContactMime(
                            sgDataId,
                            "vnd.android.cursor.item/vnd.org.thoughtcrime.securesms.contact",
                            name,
                        )
                    }
            }
            val meetDataId =
                mimes["vnd.android.cursor.item/vnd.google.android.apps.meetings.call"]
                    ?: mimes["vnd.android.cursor.item/vnd.google.android.apps.tachyon.phone"]
            if (meetInstalled && meetDataId != null) {
                val meetMime =
                    if (mimes.containsKey("vnd.android.cursor.item/vnd.google.android.apps.meetings.call"))
                        "vnd.android.cursor.item/vnd.google.android.apps.meetings.call"
                    else "vnd.android.cursor.item/vnd.google.android.apps.tachyon.phone"
                actions +=
                    ContactAction(a.getString(R.string.search_action_meet), badge = "Mt") {
                        recordOpened("contact", lookupUri.toString(), name)
                        openContactMime(meetDataId, meetMime, name)
                    }
            }
            RichHit.Contact(
                id = cid,
                name = name,
                phone = primaryPhone,
                allPhones = phones,
                photo = photo(photoUri),
                lookupUri = lookupUri,
                actions = actions,
                onOpen = {
                    recordOpened("contact", lookupUri.toString(), name)
                    startSafe(Intent(Intent.ACTION_VIEW, lookupUri), name)
                },
            )
        }
    }

    private fun pickPhoneOrRun(phones: List<String>, action: (String) -> Unit) {
        if (phones.size <= 1) {
            phones.firstOrNull()?.let(action)
            return
        }
        a.sheet()
            .setTitle(R.string.search_choose_number)
            .setItems(phones.toTypedArray()) { _, i -> action(phones[i]) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun openContactMime(dataId: Long, mime: String, name: String) {
        val uri = ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, dataId)
        startSafe(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime), name)
    }

    private fun openWhatsAppNumber(rawNumber: String) {
        val digits = rawNumber.filter { it.isDigit() }
        if (digits.isEmpty()) return
        val pkg = WHATSAPP_PKGS.firstOrNull(::isInstalled)
        val uri = Uri.parse("https://api.whatsapp.com/send?phone=$digits")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply { if (pkg != null) setPackage(pkg) }
        startSafe(intent, a.getString(R.string.search_action_whatsapp))
    }

    /**
     * Upcoming calendar events (next 60 days); supports browse mode (`cal `) and fuzzy/substring query. Off UI thread.
     */
    private fun eventsRich(q: String, browse: Boolean): List<RichHit.Row> {
        if (!a.looks.on("calendarSearch") || !a.granted(android.Manifest.permission.READ_CALENDAR)) return emptyList()
        if (!browse && q.length < 2) return emptyList()
        val now = System.currentTimeMillis()
        val uri =
            CalendarContract.Instances.CONTENT_URI.buildUpon()
                .also {
                    ContentUris.appendId(it, now)
                    ContentUris.appendId(it, now + 60 * 86_400_000L)
                }
                .build()
        val fmt =
            SimpleDateFormat(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEdMMMjmm"), Locale.getDefault())
        val out = ArrayList<RichHit.Row>()
        val seen = HashSet<Long>()
        val limit = if (browse) 8 else 4
        val escaped = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val selection = if (browse) null else "${CalendarContract.Instances.TITLE} LIKE ? ESCAPE '\\'"
        val selArgs = if (browse) null else arrayOf("%$escaped%")
        runCatching {
            a.contentResolver
                .query(
                    uri,
                    arrayOf(
                        CalendarContract.Instances.EVENT_ID,
                        CalendarContract.Instances.TITLE,
                        CalendarContract.Instances.BEGIN,
                    ),
                    selection,
                    selArgs,
                    "${CalendarContract.Instances.BEGIN} ASC",
                )
                ?.use { c ->
                    while (c.moveToNext() && out.size < limit) {
                        val id = c.getLong(0)
                        if (!seen.add(id)) continue
                        val title = c.getString(1).orEmpty().ifBlank { "?" }
                        val begin = c.getLong(2)
                        val whenStr = fmt.format(Date(begin))
                        out +=
                            RichHit.Row(
                                category = HitCategory.CALENDAR,
                                title = title,
                                subtitle = whenStr,
                                symbol = "calendar",
                                onClick = {
                                    startSafe(
                                        Intent(
                                                Intent.ACTION_VIEW,
                                                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id),
                                            )
                                            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin),
                                        title,
                                    )
                                },
                            )
                    }
                }
        }
        return out
    }

    /** Launches [engine] for [q], using its native app when installed unless [forceBrowser] is true. */
    fun launchEngine(engine: SearchEngineDef, q: String, forceBrowser: Boolean = false) {
        val trimmed = q.trim()
        if (trimmed.isEmpty()) return
        recordOpened("query", trimmed, trimmed)
        val url = engineSearchUrl(engine, trimmed)
        if (!forceBrowser) {
            // Native video/music/store/maps app handoff
            if (url.startsWith("geo:") || url.startsWith("market:")) {
                startSafe(Intent(Intent.ACTION_VIEW, Uri.parse(url)), engine.name)
                return
            }
            val nativePkg = engine.appPackages.firstOrNull(::isInstalled)
            if (nativePkg != null && engine.browserPkg.isEmpty()) {
                // YouTube / ReVanced / NewPipe / LibreTube / Spotify / F-Droid take web URLs cleanly via ACTION_VIEW.
                val appIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(nativePkg)
                if (runCatching { a.startActivity(appIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
            }
        }
        // Web / forced-browser path
        val webUrl =
            when {
                url.startsWith("geo:") -> "https://www.google.com/maps/search/?api=1&query=${Uri.encode(trimmed)}"
                url.startsWith("market:") -> "https://play.google.com/store/search?q=${Uri.encode(trimmed)}&c=apps"
                else -> url
            }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)).addCategory(Intent.CATEGORY_BROWSABLE)
        if (engine.browserPkg.isNotEmpty()) {
            intent.setPackage(engine.browserPkg)
        } else if (forceBrowser) {
            // Pick the first installed browser explicitly so Android doesn't bounce back into the native app.
            installedBrowsers(a.packageManager).firstOrNull()?.first?.let { intent.setPackage(it) }
        }
        if (runCatching { a.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) {
            startSafe(Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)), engine.name)
        }
    }

    /** When user typed an engine alias (`yt lo-fi` or `lo-fi yt`), offers that engine as the top hero row. */
    fun targetedEngineHit(parsed: ParsedQuery): List<RichHit.Row> {
        val eng = parsed.engine ?: return emptyList()
        if (parsed.query.isEmpty()) return emptyList()
        val label = a.getString(R.string.search_engine_for, eng.name, parsed.query)
        // Say "Open in browser" only where a tap really goes there; where it opens the engine's app, the globe does.
        val url = engineSearchUrl(eng, parsed.query)
        val inApp =
            url.startsWith("geo:") ||
                url.startsWith("market:") ||
                eng.browserPkg.isEmpty() && eng.appPackages.any(::isInstalled)
        return listOf(
            RichHit.Row(
                category = HitCategory.ENGINE,
                title = label,
                subtitle = if (inApp) "" else a.getString(R.string.search_open_browser),
                symbol = eng.symbol,
                onClick = { launchEngine(eng, parsed.query, forceBrowser = false) },
                onLongClick = { launchEngine(eng, parsed.query, forceBrowser = true) },
                trailingAction =
                    if (!inApp) null
                    else
                        HitAction(a.getString(R.string.search_open_browser), symbol = "globe") {
                            launchEngine(eng, parsed.query, forceBrowser = true)
                        },
            ),
        )
    }

    /** Quick answers: color visualizer, unit conversion, date/time calc, world clock, phone, URL, calc, timer/alarm. */
    fun quickAnswers(parsed: ParsedQuery, onMutate: () -> Unit): List<RichHit.Answer> {
        if (!a.looks.on("quickAnswers")) return emptyList()
        val q = parsed.query
        if (q.isEmpty()) return emptyList()
        val scope = parsed.scope
        if (scope != SearchScope.ALL && scope != SearchScope.WORLD_CLOCK && scope != SearchScope.NOTES) {
            return emptyList()
        }

        // World Clock tool scope or natural `time in tokyo` / `london time`
        worldClock(q, force = scope == SearchScope.WORLD_CLOCK)?.let { wc ->
            return listOf(
                RichHit.Answer(
                    headline = "${wc.city} · ${wc.timeText}",
                    detail = wc.detail,
                    badge = a.getString(R.string.search_badge_clock),
                    symbol = "clock",
                    primaryAction =
                        HitAction(a.getString(R.string.search_action_copy), "copy") { copyText(wc.timeText) },
                ),
            )
        }
        if (scope == SearchScope.WORLD_CLOCK) return emptyList()
        if (scope == SearchScope.NOTES) return emptyList()

        // 1. Color visualizer (#E8721C, rgb(232,114,28), hsl(...))
        colorQuery(q)?.let { col ->
            return listOf(
                RichHit.Answer(
                    headline = col.hex,
                    detail = "${col.rgbText} · ${col.hslText}",
                    badge = a.getString(R.string.search_badge_color),
                    swatchColor = col.argb,
                    primaryAction =
                        HitAction(a.getString(R.string.search_action_copy_hex), "copy") { copyText(col.hex) },
                    secondaryActions =
                        listOf(
                            HitAction(a.getString(R.string.search_action_copy_rgb)) { copyText(col.rgbText) },
                            HitAction(a.getString(R.string.search_action_copy_hsl)) { copyText(col.hslText) },
                        ),
                ),
            )
        }

        // 2. Unit conversion
        convert(q)?.let { eq ->
            val resultOnly = eq.substringAfter("= ").substringBeforeLast(' ')
            val rhs = eq.substringAfter("= ")
            return listOf(
                RichHit.Answer(
                    headline = rhs,
                    detail = eq,
                    badge = a.getString(R.string.search_badge_convert),
                    symbol = "refresh",
                    primaryAction =
                        HitAction(a.getString(R.string.search_action_copy), "copy") { copyText(resultOnly) },
                    secondaryActions = listOf(HitAction(a.getString(R.string.search_action_copy_eq)) { copyText(eq) }),
                ),
            )
        }

        // 3. Date & time calculator
        dateCalc(q)?.let { dc ->
            return listOf(
                RichHit.Answer(
                    headline = dc.headline,
                    detail = dc.detail,
                    badge = a.getString(R.string.search_badge_date),
                    symbol = "calendar",
                    primaryAction =
                        HitAction(a.getString(R.string.search_action_copy), "copy") { copyText(dc.copyValue) },
                ),
            )
        }

        // 4. Phone number (before calc, so "555-123-4567" stays a phone number)
        phoneNumber(q)?.let { n ->
            val tel = n.filter { it.isDigit() || it == '+' }
            val extra = ArrayList<HitAction>()
            extra +=
                HitAction(a.getString(R.string.search_action_sms), "message") {
                    startSafe(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$tel")), n)
                }
            if (hasWhatsApp()) {
                extra += HitAction(a.getString(R.string.search_action_whatsapp)) { openWhatsAppNumber(n) }
            }
            extra += HitAction(a.getString(R.string.search_action_copy), "copy") { copyText(n) }
            return listOf(
                RichHit.Answer(
                    headline = n,
                    detail = a.getString(R.string.search_call, n),
                    badge = a.getString(R.string.search_badge_phone),
                    symbol = "phone",
                    primaryAction =
                        HitAction(a.getString(R.string.search_action_call), "phone") {
                            startSafe(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$tel")), n)
                        },
                    secondaryActions = extra,
                ),
            )
        }

        // 5. Web URL
        webLink(q)?.let { url ->
            val host = urlLabel(url)
            return listOf(
                RichHit.Answer(
                    headline = host,
                    detail = url,
                    badge = a.getString(R.string.search_badge_link),
                    symbol = "link",
                    primaryAction =
                        HitAction(a.getString(R.string.search_action_open), "globe") {
                            startSafe(Intent(Intent.ACTION_VIEW, Uri.parse(url)), host)
                        },
                    secondaryActions =
                        listOf(
                            HitAction(a.getString(R.string.search_action_save_bookmark), "bookmark") {
                                val existing = a.store.bookmarks()
                                if (existing.none { it.url.equals(url, ignoreCase = true) }) {
                                    val bm =
                                        BookmarkItem(
                                            id = "bm_${System.currentTimeMillis()}",
                                            title = host,
                                            url = url,
                                            createdAt = System.currentTimeMillis(),
                                        )
                                    a.store.saveBookmarks(listOf(bm) + existing)
                                }
                                a.toast(R.string.search_bookmark_saved)
                                onMutate()
                            },
                            HitAction(a.getString(R.string.search_action_copy), "copy") { copyText(url) },
                        ),
                ),
            )
        }

        // 6. Calculator
        calc(q)?.let { v ->
            val t = calcText(v)
            return listOf(
                RichHit.Answer(
                    headline = "= $t",
                    detail = q.trim(),
                    badge = a.getString(R.string.search_badge_calc),
                    primaryAction = HitAction(a.getString(R.string.search_action_copy), "copy") { copyText(t) },
                ),
            )
        }

        // 7. Explicit or bare Timer / Alarm
        val cmd = command(q) ?: bareCommand(q)
        return when (cmd) {
            is Command.Timer -> {
                val formatted = DateUtils.formatElapsedTime(cmd.seconds.toLong())
                listOf(
                    RichHit.Answer(
                        headline = a.getString(R.string.search_timer, formatted),
                        detail = q.trim(),
                        badge = a.getString(R.string.search_badge_timer),
                        symbol = "clock",
                        primaryAction =
                            HitAction(a.getString(R.string.search_action_start_timer), "clock") {
                                runCatching {
                                    a.startActivity(
                                        Intent(AlarmClock.ACTION_SET_TIMER)
                                            .putExtra(AlarmClock.EXTRA_LENGTH, cmd.seconds)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                                    .onFailure { a.toast(R.string.no_clock_app) }
                            },
                    ),
                )
            }
            is Command.Alarm -> {
                val formatted =
                    DateFormat.getTimeFormat(a)
                        .format(
                            Calendar.getInstance()
                                .apply {
                                    set(Calendar.HOUR_OF_DAY, cmd.hour)
                                    set(Calendar.MINUTE, cmd.minute)
                                }
                                .time,
                        )
                listOf(
                    RichHit.Answer(
                        headline = a.getString(R.string.search_alarm, formatted),
                        detail = q.trim(),
                        badge = a.getString(R.string.search_badge_alarm),
                        symbol = "clock",
                        primaryAction =
                            HitAction(a.getString(R.string.search_action_set_alarm), "clock") {
                                runCatching {
                                    a.startActivity(
                                        Intent(AlarmClock.ACTION_SET_ALARM)
                                            .putExtra(AlarmClock.EXTRA_HOUR, cmd.hour)
                                            .putExtra(AlarmClock.EXTRA_MINUTES, cmd.minute)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                                    .onFailure { a.toast(R.string.no_clock_app) }
                            },
                    ),
                )
            }
            null -> emptyList()
        }
    }

    /** Drawer folders, drawer tabs, and home/dock folders matching [q]. */
    fun placesRich(
        groups: List<Group>,
        q: String,
        onOpenFolder: (Group) -> Unit,
        onOpenTab: (String) -> Unit,
    ): List<RichHit.Row> {
        // One letter is enough, as before: folders and tabs are few, and named by the user.
        if (q.isEmpty()) return emptyList()
        val out = ArrayList<RichHit.Row>()
        for (g in searchGroups(groups, q)) {
            if (g.type == GroupType.FOLDER) {
                out +=
                    RichHit.Row(
                        category = HitCategory.FOLDER,
                        title = g.name,
                        subtitle = a.getString(R.string.group_drawer_folders),
                        symbol = "folder",
                        onClick = { onOpenFolder(g) },
                    )
            } else {
                out +=
                    RichHit.Row(
                        category = HitCategory.FOLDER,
                        title = a.getString(R.string.search_tab, g.name),
                        subtitle = a.getString(R.string.group_tabs),
                        symbol = "tabs",
                        onClick = { onOpenTab(g.name) },
                    )
            }
        }
        for (f in searchHomeFolders(a.items, q)) {
            out +=
                RichHit.Row(
                    category = HitCategory.FOLDER,
                    title = f.label,
                    subtitle = a.getString(R.string.group_home),
                    symbol = "folder",
                    onClick = {
                        if (isDock(f.page)) {
                            if (a.chrome.dockShown) a.dock.snapTo(dockIndex(f.page), animate = false)
                        } else a.workspace.snapTo(f.page, animate = false)
                        a.openFolder(f)
                    },
                )
        }
        return out
    }

    /** User-defined URI deep-link & exported Activity commands matching [rawQuery]. */
    fun commandsRich(rawQuery: String, config: SearchConfig, onMutate: () -> Unit): List<RichHit.Row> {
        val commands = a.store.searchCommands()
        if (commands.isEmpty()) return emptyList()
        val matches = matchCustomCommands(commands, rawQuery, config.suffixAliases).take(5)
        return matches.map { m ->
            val cmd = m.command
            val resolvedUri = if (cmd.kind == CommandKind.URI) resolveCommandUri(cmd.target, m.argument) else cmd.target
            val sub = buildString {
                if (m.argument.isNotEmpty() && cmd.takesArgument()) append(resolvedUri)
                else {
                    if (cmd.aliases.isNotEmpty()) append(cmd.aliases.joinToString(", ") + " · ")
                    append(cmd.target)
                }
            }
            val icon =
                if (cmd.kind == CommandKind.ACTIVITY) {
                    parseActivityTarget(cmd.target, a.packageName)?.first?.let { pkg ->
                        a.repo.apps.values.firstOrNull { it.pkg == pkg }?.let(a.repo::cachedIcon)
                    }
                } else null
            RichHit.Row(
                category = HitCategory.COMMAND,
                title = if (m.argument.isNotEmpty() && cmd.takesArgument()) "${cmd.name}: ${m.argument}" else cmd.name,
                subtitle = sub,
                icon = icon,
                symbol = if (icon == null) "bolt" else null,
                onClick = { launchCustomCommand(cmd, m.argument) },
                onLongClick = { v -> commandMenu(v, cmd, onMutate) },
            )
        }
    }

    private fun launchCustomCommand(cmd: SearchCommand, argument: String) {
        when (cmd.kind) {
            CommandKind.URI -> {
                val uriStr =
                    validateCommandTarget(CommandKind.URI, resolveCommandUri(cmd.target, argument))
                        ?: run {
                            a.toast(R.string.cant_open, cmd.name)
                            return
                        }
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriStr)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // Refuse URIs that resolve back into Vulcan's own package, matching #295's security boundary.
                if (intent.resolveActivity(a.packageManager)?.packageName == a.packageName) {
                    a.toast(R.string.cant_open, cmd.name)
                    return
                }
                recordOpened("command", uriStr, cmd.name)
                startSafe(intent, cmd.name)
            }
            CommandKind.ACTIVITY -> {
                val (pkg, cls) =
                    parseActivityTarget(cmd.target, a.packageName)
                        ?: run {
                            a.toast(R.string.cant_open_activity)
                            return
                        }
                recordOpened("command", cmd.target, cmd.name)
                startSafe(
                    Intent().setComponent(ComponentName(pkg, cls)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    cmd.name,
                )
            }
        }
    }

    private fun commandMenu(anchor: View, cmd: SearchCommand, onMutate: () -> Unit) {
        val entries =
            listOf(
                Triple("settings", a.getString(R.string.edit)) {
                    a.showSettings(dev.vulcanlauncher.settings.SEARCH_COMMANDS_PAGE)
                },
                Triple("delete", a.getString(R.string.remove)) {
                    a.store.saveSearchCommands(a.store.searchCommands().filterNot { it.id == cmd.id })
                    onMutate()
                },
            )
        a.homeMenus.showMenu(a.homeMenus.screenRect(anchor), narrow = true) {
            with(a.homeMenus) { addActions(entries, 4, emptySet()) }
        }
    }

    /** Local bookmarks search + quick-add in browse mode (`b `). */
    fun bookmarksRich(
        q: String,
        browse: Boolean,
        config: SearchConfig,
        onMutate: () -> Unit,
    ): List<RichHit.Row> {
        if (!config.searchBookmarks && !browse) return emptyList()
        val all = a.store.bookmarks()
        val matches =
            if (browse && q.isEmpty()) all.take(10)
            else if (q.length >= 2 || browse) searchBookmarks(all, q).take(if (browse) 12 else 4) else emptyList()
        val out = ArrayList<RichHit.Row>(matches.size + 1)
        for (bm in matches) {
            val subtitle = if (bm.folder.isNotEmpty()) "${bm.folder} · ${urlLabel(bm.url)}" else urlLabel(bm.url)
            out +=
                RichHit.Row(
                    category = HitCategory.BOOKMARK,
                    title = bm.title,
                    subtitle = subtitle,
                    symbol = "bookmark",
                    onClick = {
                        recordOpened("bookmark", bm.url, bm.title)
                        startSafe(Intent(Intent.ACTION_VIEW, Uri.parse(bm.url)), bm.title)
                    },
                    onLongClick = { v -> bookmarkMenu(v, bm, onMutate) },
                )
        }
        if (browse) {
            out +=
                RichHit.Row(
                    category = HitCategory.BOOKMARK,
                    title = a.getString(R.string.search_bookmark_new),
                    symbol = "add",
                    onClick = { showBookmarkEditor(null, q, onMutate) },
                )
        }
        return out
    }

    /** Local quick notes search + one-tap quick save when in Notes scope (`n buy milk`). */
    fun notesRich(
        q: String,
        browse: Boolean,
        inNoteScope: Boolean,
        config: SearchConfig,
        onMutate: () -> Unit,
    ): List<RichHit.Row> {
        if (!config.searchNotes && !inNoteScope) return emptyList()
        val all = a.store.notes()
        val matches =
            if (browse && q.isEmpty()) all.take(10)
            else if (q.length >= 2 || inNoteScope) searchNotes(all, q).take(if (inNoteScope) 12 else 4) else emptyList()
        val out = ArrayList<RichHit.Row>(matches.size + 1)
        if (inNoteScope && q.isNotEmpty()) {
            out +=
                RichHit.Row(
                    category = HitCategory.NOTE,
                    title = a.getString(R.string.search_note_quick_save, q),
                    subtitle = a.getString(R.string.search_badge_note),
                    symbol = "add",
                    onClick = {
                        val note = NoteItem("note_${System.currentTimeMillis()}", "", q, System.currentTimeMillis())
                        a.store.saveNotes(listOf(note) + a.store.notes())
                        a.toast(R.string.search_note_saved)
                        onMutate()
                    },
                )
        }
        for (note in matches) {
            val copyContent = if (note.body.isNotBlank()) note.body else note.title
            out +=
                RichHit.Row(
                    category = HitCategory.NOTE,
                    title = note.headline.ifBlank { a.getString(R.string.search_badge_note) },
                    subtitle = note.preview,
                    symbol = "note",
                    onClick = {
                        recordOpened("note", note.id, note.headline)
                        showNoteEditor(note, onMutate)
                    },
                    onLongClick = { v -> noteMenu(v, note, onMutate) },
                    trailingAction =
                        HitAction(a.getString(R.string.search_action_copy), "copy") { copyText(copyContent) },
                )
        }
        if (browse && q.isEmpty()) {
            out +=
                RichHit.Row(
                    category = HitCategory.NOTE,
                    title = a.getString(R.string.search_note_new),
                    symbol = "add",
                    onClick = { showNoteEditor(null, onMutate) },
                )
        }
        return out
    }

    private fun bookmarkMenu(anchor: View, bm: BookmarkItem, onMutate: () -> Unit) {
        a.homeMenus.showMenu(a.homeMenus.screenRect(anchor), narrow = true) {
            fun row(sym: String, title: String, act: () -> Unit) =
                addView(
                    a.listItem(a.symbol(sym), title, dense = true) {
                        a.homeMenus.closeMenu()
                        act()
                    },
                )
            row("copy", a.getString(R.string.search_copy_url)) { copyText(bm.url) }
            row("edit", a.getString(R.string.search_edit)) { showBookmarkEditor(bm, "", onMutate) }
            row("delete", a.getString(R.string.remove)) {
                a.store.saveBookmarks(a.store.bookmarks().filterNot { it.id == bm.id })
                onMutate()
            }
        }
    }

    private fun noteMenu(anchor: View, note: NoteItem, onMutate: () -> Unit) {
        a.homeMenus.showMenu(a.homeMenus.screenRect(anchor), narrow = true) {
            fun row(sym: String, title: String, act: () -> Unit) =
                addView(
                    a.listItem(a.symbol(sym), title, dense = true) {
                        a.homeMenus.closeMenu()
                        act()
                    },
                )
            row("copy", a.getString(R.string.search_action_copy)) {
                copyText(if (note.body.isNotBlank()) note.body else note.title)
            }
            row("edit", a.getString(R.string.search_edit)) { showNoteEditor(note, onMutate) }
            row("delete", a.getString(R.string.remove)) {
                a.store.saveNotes(a.store.notes().filterNot { it.id == note.id })
                onMutate()
            }
        }
    }

    fun showBookmarkEditor(existing: BookmarkItem?, prefill: String = "", onSaved: () -> Unit) {
        val pad = (24 * a.dp).roundToInt()
        val gap = (12 * a.dp).roundToInt()
        val titleField = a.field(existing?.title.orEmpty(), a.getString(R.string.search_bookmark_title_hint))
        val urlField =
            a.field(existing?.url ?: prefill, a.getString(R.string.search_bookmark_url_hint)).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            }
        val folderField = a.field(existing?.folder.orEmpty(), a.getString(R.string.search_bookmark_folder_hint))
        val box =
            LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, gap, pad, 0)
                addView(titleField, LinearLayout.LayoutParams(-1, -2))
                addView(urlField, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
                addView(folderField, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            }
        val d =
            a.sheet()
                .setTitle(if (existing == null) R.string.search_bookmark_new else R.string.search_edit)
                .setView(ScrollView(a).apply { addView(box) })
                .setPositiveButton(R.string.save, null)
                .setNegativeButton(R.string.cancel, null)
                .show()
        d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val url = normalizeUrlInput(urlField.text.toString())
            if (url == null) {
                a.toast(R.string.open_website_invalid)
                return@setOnClickListener
            }
            val title = titleField.text.toString().trim().ifEmpty { urlLabel(url) }
            val folder = folderField.text.toString().trim()
            val list = a.store.bookmarks().filterNot { existing != null && it.id == existing.id }
            val item =
                BookmarkItem(
                    id = existing?.id ?: "bm_${System.currentTimeMillis()}",
                    title = title,
                    url = url,
                    folder = folder,
                    createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                )
            a.store.saveBookmarks(listOf(item) + list.filterNot { it.url.equals(url, ignoreCase = true) })
            d.dismiss()
            onSaved()
        }
    }

    fun showNoteEditor(existing: NoteItem?, onSaved: () -> Unit) {
        val pad = (24 * a.dp).roundToInt()
        val gap = (12 * a.dp).roundToInt()
        val titleField = a.field(existing?.title.orEmpty(), a.getString(R.string.search_note_title_hint))
        val bodyField =
            EditText(a).apply {
                setText(existing?.body.orEmpty())
                hint = a.getString(R.string.search_note_body_hint)
                inputType =
                    InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                minLines = 4
                maxLines = 10
                textSize = 15f
                setTextColor(a.m3.onSurface)
                setHintTextColor(a.m3.onSurfaceVariant)
                val p = (14 * a.dp).roundToInt()
                setPadding(p, p, p, p)
                gravity = android.view.Gravity.TOP or android.view.Gravity.START
                background = a.rounded(0, 8 * a.dp, a.m3.outline, a.dp)
            }
        val box =
            LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, gap, pad, 0)
                addView(titleField, LinearLayout.LayoutParams(-1, -2))
                addView(bodyField, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            }
        val b =
            a.sheet()
                .setTitle(if (existing == null) R.string.search_note_new else R.string.search_badge_note)
                .setView(ScrollView(a).apply { addView(box) })
                .setPositiveButton(R.string.save) { _, _ ->
                    val title = titleField.text.toString().trim()
                    val body = bodyField.text.toString().trim()
                    if (title.isEmpty() && body.isEmpty()) return@setPositiveButton
                    val list = a.store.notes().filterNot { existing != null && it.id == existing.id }
                    val item =
                        NoteItem(
                            id = existing?.id ?: "note_${System.currentTimeMillis()}",
                            title = title,
                            body = body,
                            updatedAt = System.currentTimeMillis(),
                        )
                    a.store.saveNotes(listOf(item) + list)
                    onSaved()
                }
                .setNegativeButton(R.string.cancel, null)
        if (existing != null) {
            b.setNeutralButton(R.string.remove) { _, _ ->
                a.store.saveNotes(a.store.notes().filterNot { it.id == existing.id })
                onSaved()
            }
        }
        b.show()
    }

    /** Every app's shortcuts, read on the first search after the drawer opens and dropped when it closes. */
    @Volatile private var shortcuts: List<android.content.pm.ShortcutInfo>? = null
    /** Rendered shortcut icons for the current drawer opening (`user/pkg/id@px`), cleared in [forget] on close. */
    private val shortcutIcons = java.util.concurrent.ConcurrentHashMap<String, Drawable>()
    @Volatile private var cachedTopAppKey: String? = null
    @Volatile private var cachedTopAppPills: List<QuickActionPill> = emptyList()
    /** Bumped by [forget]: a read that was under way then is of the drawer's last opening, and isn't kept. */
    @Volatile private var opening = 0

    fun forget() {
        cancel()
        opening++
        shortcuts = null
        cachedTopAppKey = null
        cachedTopAppPills = emptyList()
        shortcutIcons.clear()
        installedCache.clear()
    }

    private fun cachedShortcutIcon(
        s: android.content.pm.ShortcutInfo,
        iconPx: Int,
        openToken: Int,
    ): Drawable {
        val key = "${s.userHandle.hashCode()}/${s.`package`}/${s.id}@$iconPx"
        shortcutIcons[key]?.let {
            return it
        }
        val rendered = flatIcon(a, a.repo.shortcutIcon(s), iconPx)
        if (opening == openToken && shortcutIcons.size < 32) shortcutIcons.putIfAbsent(key, rendered)
        return shortcutIcons[key] ?: rendered
    }

    private fun matchShortcutScore(shortLabel: String, longLabel: String, sq: String, hasSpace: Boolean): Int {
        val shortScore =
            if (shortLabel.isNotEmpty()) matchNormalized(searchForm(shortLabel), sq, hasSpace, camelAcronym(shortLabel))
            else 0
        if (shortScore == 5 || longLabel.isEmpty() || longLabel == shortLabel) return shortScore
        val longScore = matchNormalized(searchForm(longLabel), sq, hasSpace, camelAcronym(longLabel))
        return maxOf(shortScore, minOf(longScore, 4))
    }

    private fun insertTopShortcut(
        best: ArrayList<android.content.pm.ShortcutInfo>,
        candidate: android.content.pm.ShortcutInfo,
        limit: Int,
    ) {
        var pos = best.size
        while (pos > 0 && candidate.rank < best[pos - 1].rank) pos--
        if (pos >= limit) return
        if (best.size == limit) best.removeAt(limit - 1)
        best.add(pos, candidate)
    }

    private fun pickTopShortcutPills(
        all: List<android.content.pm.ShortcutInfo>,
        app: dev.vulcanlauncher.model.App,
        iconPx: Int,
        limit: Int,
        openToken: Int,
    ): List<QuickActionPill> {
        val top = ArrayList<android.content.pm.ShortcutInfo>(limit)
        for (shortcut in all) {
            if (
                shortcut.`package` == app.pkg &&
                    shortcut.userHandle == app.info.user &&
                    shortcut.isEnabled &&
                    !shortcut.shortLabel.isNullOrBlank()
            ) {
                insertTopShortcut(top, shortcut, limit)
            }
        }
        return top.map { s ->
            val title = s.shortLabel?.toString().orEmpty().trim()
            val icon = runCatching { cachedShortcutIcon(s, iconPx, openToken) }.getOrNull()
            QuickActionPill(title, icon) { v -> a.startShortcut(s.`package`, s.id, s.userHandle, v) }
        }
    }

    fun cachedTopAppShortcuts(appKey: String): List<QuickActionPill>? =
        if (cachedTopAppKey == appKey) cachedTopAppPills else null

    /** Up to [MAX_INLINE_SHORTCUTS] shortcuts for the #1 matched app, debounced and cached off the UI thread. */
    fun laterTopAppShortcuts(
        app: dev.vulcanlauncher.model.App,
        iconPx: Int,
        alive: () -> Boolean,
        done: (List<QuickActionPill>) -> Unit,
    ) {
        if (!a.looks.on("searchShortcuts")) return
        if (cachedTopAppKey == app.key) {
            done(cachedTopAppPills)
            return
        }
        pendingTopShortcuts?.let(uiHandler::removeCallbacks)
        val mine = asked
        val now = opening
        val dispatch = Runnable {
            pendingTopShortcuts = null
            if (!alive() || asked != mine || opening != now) return@Runnable
            searchWorker.execute {
                if (!alive() || asked != mine || opening != now) return@execute
                val all = shortcuts ?: a.repo.allShortcuts().also { if (opening == now) shortcuts = it }
                val pills = pickTopShortcutPills(all, app, iconPx, MAX_INLINE_SHORTCUTS, now)
                if (opening == now) {
                    cachedTopAppPills = pills
                    cachedTopAppKey = app.key
                }
                a.runOnUiThread { if (alive() && asked == mine && opening == now) done(pills) }
            }
        }
        pendingTopShortcuts = dispatch
        uiHandler.postDelayed(dispatch, LATER_RICH_DELAY_MS)
    }

    /** Up to 5 matching app shortcuts (up to 10 in Shortcuts scope), off the UI thread. */
    private fun shortcutsRich(
        q: String,
        shown: Set<Pair<String, android.os.UserHandle>>,
        iconPx: Int,
        browse: Boolean,
    ): List<RichHit.Row> {
        if (!a.looks.on("searchShortcuts") && !browse) return emptyList()
        if (!browse && q.length < MIN_SHORTCUT_QUERY_LEN) return emptyList()
        val sq = searchForm(q)
        val hasSpace = sq.any(Char::isWhitespace)
        val now = opening
        val all = shortcuts ?: a.repo.allShortcuts().also { if (opening == now) shortcuts = it }
        val visible = all.filter { (it.`package` to it.userHandle) in shown }
        val limit = if (browse) 10 else 5
        val picked =
            if (browse && sq.isEmpty()) visible.take(limit)
            else {
                if (sq.isEmpty()) return emptyList()
                visible
                    .mapNotNull { s ->
                        val shortLabel = s.shortLabel?.toString().orEmpty()
                        val longLabel = s.longLabel?.toString().orEmpty()
                        val score = matchShortcutScore(shortLabel, longLabel, sq, hasSpace)
                        if (score >= 2) s to score else null
                    }
                    .sortedByDescending { it.second }
                    .take(limit)
                    .map { it.first }
            }
        return picked.map { s ->
            val appName =
                a.repo.apps.values
                    .firstOrNull { it.pkg == s.`package` && it.info.user == s.userHandle }
                    ?.let(a.repo::label)
                    .orEmpty()
            RichHit.Row(
                category = HitCategory.SHORTCUT,
                title = s.shortLabel?.toString().orEmpty(),
                subtitle = appName,
                icon = cachedShortcutIcon(s, iconPx, now),
                onClick = { v -> a.startShortcut(s.`package`, s.id, s.userHandle, v) },
            )
        }
    }

    /** Pre-resolved Vulcan settings titles and their [searchForm]s, built once per drawer instead of per keystroke. */
    private val vulcanCatalog: List<Triple<Choice, String, String>> by
        lazy(LazyThreadSafetyMode.NONE) {
            (LOOKS + PAGE_CHOICES + Choice(LOOK, "iconPack", R.string.set_iconPack, "", listOf("")))
                .filter {
                    it.group in GROUP_TITLES && (it.key != "hideClock" || Build.VERSION.SDK_INT < 37)
                }
                .map { c ->
                    val title = a.getString(c.title)
                    Triple(c, title, searchForm(title))
                }
        }

    /** Pre-resolved Android settings targets, filtered by API level, with normalized title + synonyms. */
    private val settingsCatalog: List<Triple<String, String, List<String>>> by
        lazy(LazyThreadSafetyMode.NONE) {
            SETTINGS_PAGES.filter { Build.VERSION.SDK_INT >= it.minApi }
                .map { target ->
                    val title = a.getString(target.titleRes)
                    val terms = (listOf(title) + target.synonyms).map(::searchForm).filter { it.isNotEmpty() }
                    Triple(title, target.action, terms)
                }
        }

    /** Up to 3 Vulcan settings matching [q] (up to 6 in Settings scope). */
    fun vulcanRich(q: String, browse: Boolean): List<RichHit.Row> {
        if (!browse && q.length < 3) return emptyList()
        val sq = searchForm(q)
        if (sq.isEmpty()) return emptyList()
        val sHasSpace = sq.any { it.isWhitespace() }
        val limit = if (browse) 6 else 3
        val b5 = ArrayList<Pair<Choice, String>>()
        val b4 = ArrayList<Pair<Choice, String>>()
        for ((c, title, norm) in vulcanCatalog) {
            when (matchNormalized(norm, sq, sHasSpace)) {
                5 -> b5.add(c to title)
                4 -> b4.add(c to title)
            }
        }
        val hits = ArrayList<Pair<Choice, String>>(limit)
        for (h in b5) if (hits.size < limit) hits.add(h)
        for (h in b4) if (hits.size < limit) hits.add(h)
        return hits.map { (c, title) ->
            val groupName = GROUP_TITLES[c.group]?.let(a::getString).orEmpty()
            RichHit.Row(
                category = HitCategory.VULCAN_SETTING,
                title = title,
                subtitle = groupName,
                symbol = "settings",
                onClick = { a.showSettings(c.group, c.key) },
            )
        }
    }

    /**
     * Up to 4 Android device settings matching [q] (or top 10 in browse mode `s `), supporting synonyms & nicknames.
     */
    fun settingsRich(q: String, browse: Boolean, nicknames: List<NicknameEntry>): List<RichHit.Row> {
        if (!a.looks.on("searchSettings") && !browse) return emptyList()
        if (browse && q.isEmpty()) {
            return settingsCatalog.take(10).map { (title, action, _) ->
                RichHit.Row(
                    category = HitCategory.SETTING,
                    title = title,
                    symbol = "settings",
                    onClick = {
                        recordOpened("setting", action, title)
                        startSafe(Intent(action), title)
                    },
                )
            }
        }
        if (!browse && q.length < 2) return emptyList()
        val sq = searchForm(q)
        if (sq.isEmpty()) return emptyList()
        val sHasSpace = sq.any { it.isWhitespace() }
        val settingNicks =
            nicknames.filter { it.kind == "setting" }.associate { it.target to it.nicknames.map(::searchForm) }
        val scored = ArrayList<Pair<Pair<String, String>, Int>>()
        for ((title, action, terms) in settingsCatalog) {
            var best = 0
            for (t in terms) {
                val sc = matchNormalized(t, sq, sHasSpace)
                if (sc > best) best = sc
                if (best == 5) break
            }
            if (best < 5) {
                for (n in settingNicks[action].orEmpty()) {
                    val sc = matchNormalized(n, sq, sHasSpace)
                    if (sc > best) best = sc
                }
            }
            val minScore = if (q.length < 3) 4 else 1
            if (best >= minScore) scored.add((title to action) to best)
        }
        if (scored.isEmpty()) return emptyList()
        scored.sortByDescending { it.second }
        val limit = minOf(if (browse) 10 else 4, scored.size)
        return List(limit) { i ->
            val (title, action) = scored[i].first
            RichHit.Row(
                category = HitCategory.SETTING,
                title = title,
                symbol = "settings",
                onClick = {
                    recordOpened("setting", action, title)
                    startSafe(Intent(action), title)
                },
            )
        }
    }

    /** Executes an instant-launch [NicknameEntry] trigger (app, setting, bookmark, or shortcut). */
    fun launchTrigger(entry: NicknameEntry): Boolean =
        when (entry.kind) {
            "app" -> {
                val app = a.repo.app(entry.target) ?: return false
                a.launch(app, null)
                true
            }
            "setting" -> {
                startSafe(Intent(entry.target), entry.label.ifEmpty { entry.target })
                true
            }
            "bookmark" -> {
                val bm = a.store.bookmarks().firstOrNull { it.id == entry.target } ?: return false
                startSafe(Intent(Intent.ACTION_VIEW, Uri.parse(bm.url)), bm.title)
                true
            }
            "shortcut" -> {
                val s = a.repo.shortcutOf(entry.target) ?: return false
                a.startShortcut(s.`package`, s.id, s.userHandle, null)
                true
            }
            else -> false
        }

    /** Opens a saved [SearchHistoryEntry] when tapped from the history strip. */
    fun openHistoryEntry(entry: SearchHistoryEntry, onFillQuery: (String) -> Unit) {
        when (entry.kind) {
            "query" -> onFillQuery(entry.value)
            // The command's own row, found by its name, runs it: the saved target is checked again there.
            "command" -> onFillQuery(entry.label)
            "app" -> a.repo.app(entry.value)?.let { a.launch(it, null) }
            // A shortcut kept in the drawer (#243), found again by its key; one since removed does nothing.
            "shortcut" ->
                a.store.drawerShortcuts().firstOrNull { drawerShortcutKey(it) == entry.value }?.let { a.open(it, null) }
            "setting" -> startSafe(Intent(entry.value), entry.label)
            "bookmark" -> startSafe(Intent(Intent.ACTION_VIEW, Uri.parse(entry.value)), entry.label)
            "contact" -> startSafe(Intent(Intent.ACTION_VIEW, Uri.parse(entry.value)), entry.label)
            "note" -> a.store.notes().firstOrNull { it.id == entry.value }?.let { showNoteEditor(it) {} }
        }
    }

    private fun startSafe(intent: Intent, label: String) {
        runCatching { a.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { a.toast(R.string.cant_open, label) }
    }

    private fun photo(uri: String?) = uri?.let { p ->
        runCatching {
            val parsed = Uri.parse(p)
            val target = maxOf(1, (40 * a.dp).roundToInt())
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            a.contentResolver.openInputStream(parsed)?.use { BitmapFactory.decodeStream(it, null, opts) }
            val sample = contactPhotoSampleSize(opts.outWidth, opts.outHeight, target)
            if (sample <= 0) return@runCatching null
            opts.inSampleSize = sample
            opts.inJustDecodeBounds = false
            a.contentResolver.openInputStream(parsed)?.use {
                BitmapFactory.decodeStream(it, null, opts)?.let { b -> BitmapDrawable(a.resources, b) }
            }
        }
            .getOrNull()
    }
}
