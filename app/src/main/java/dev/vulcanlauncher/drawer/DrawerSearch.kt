package dev.vulcanlauncher.drawer

import android.content.Intent
import android.provider.Settings
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.home.ExtSearchHit
import dev.vulcanlauncher.home.GlyphIcon
import dev.vulcanlauncher.home.granted
import dev.vulcanlauncher.home.startShortcut
import dev.vulcanlauncher.icons.flatIcon
import dev.vulcanlauncher.model.Choice
import dev.vulcanlauncher.model.Command
import dev.vulcanlauncher.model.GROUP_TITLES
import dev.vulcanlauncher.model.LOOK
import dev.vulcanlauncher.model.LOOKS
import dev.vulcanlauncher.model.PAGE_CHOICES
import dev.vulcanlauncher.model.calc
import dev.vulcanlauncher.model.calcText
import dev.vulcanlauncher.model.command
import dev.vulcanlauncher.model.convert
import dev.vulcanlauncher.model.matchNormalized
import dev.vulcanlauncher.model.phoneNumber
import dev.vulcanlauncher.model.searchForm
import dev.vulcanlauncher.model.webLink
import dev.vulcanlauncher.showSettings

/** Android's settings pages that drawer search can open, by title. */
private val SETTINGS_PAGES =
    listOf(
        R.string.page_wifi to Settings.ACTION_WIFI_SETTINGS,
        R.string.page_bluetooth to Settings.ACTION_BLUETOOTH_SETTINGS,
        R.string.page_network to Settings.ACTION_WIRELESS_SETTINGS,
        R.string.page_airplane to Settings.ACTION_AIRPLANE_MODE_SETTINGS,
        R.string.page_display to Settings.ACTION_DISPLAY_SETTINGS,
        R.string.page_sound to Settings.ACTION_SOUND_SETTINGS,
        R.string.page_battery to Intent.ACTION_POWER_USAGE_SUMMARY,
        R.string.page_apps to Settings.ACTION_APPLICATION_SETTINGS,
        R.string.page_default_apps to Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
        R.string.page_storage to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
        R.string.page_location to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
        R.string.page_security to Settings.ACTION_SECURITY_SETTINGS,
        R.string.page_accessibility to Settings.ACTION_ACCESSIBILITY_SETTINGS,
        R.string.page_language to Settings.ACTION_LOCALE_SETTINGS,
        R.string.page_date to Settings.ACTION_DATE_SETTINGS,
        R.string.page_developer to Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
        R.string.page_about to Settings.ACTION_DEVICE_INFO_SETTINGS,
    )

/** One worker for the whole process: a drawer is built again on every rebuild, and a thread each would outlive it. */
private val searchWorker = java.util.concurrent.Executors.newSingleThreadExecutor()

/** Separate daemon worker for extension search so slow extensions can never delay local shortcuts or contacts. */
private val extSearchWorker =
    java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "vulcan-ext-search").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }

/** What drawer search finds besides apps: contacts, a sum or a timer, app shortcuts and Android's settings pages. */
internal class DrawerSearch(private val a: MainActivity) {
    /** Bumped on every query: work for an older one is skipped, and its results are dropped. */
    @Volatile private var asked = 0

    private val debounceHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingExt: Runnable? = null

    /** Drops what [later] has under way; the next results come from a new query. */
    fun cancel() {
        asked++
        pendingExt?.let(debounceHandler::removeCallbacks)
        pendingExt = null
    }

    /**
     * The slow sources (shortcuts, contacts and their icons: binder calls, a provider query and decoding) off the UI
     * thread, so each key only waits for the apps. [done] gets shortcut hits and contacts on the UI thread, unless
     * another key came first. Extension search debounces cleanly on the main looper (no serial worker sleeps) and
     * reports via [doneExt] so a slow extension never holds up local results.
     */
    fun later(
        q: String,
        shown: Set<Pair<String, android.os.UserHandle>>,
        iconPx: Int,
        done: (List<Drawer.Entry>, List<Drawer.Entry>) -> Unit,
        doneExt: (List<ExtSearchHit>) -> Unit = {},
    ) {
        val mine = ++asked
        pendingExt?.let(debounceHandler::removeCallbacks)
        pendingExt = null
        searchWorker.execute {
            if (asked != mine) return@execute // typed on meanwhile: this query's answer would be dropped anyway
            val hits = runCatching { shortcutHits(q, shown, iconPx) }.getOrDefault(emptyList())
            if (asked != mine) return@execute
            val people = contacts(q) + if (asked == mine) events(q) else emptyList()
            a.runOnUiThread { if (asked == mine) done(hits, people) }
        }
        if (!a.extensions.hasAnyEnabled()) return
        val fire = Runnable {
            pendingExt = null
            if (asked != mine) return@Runnable
            extSearchWorker.execute {
                if (asked != mine) return@execute
                val extHits = runCatching { a.extensions.search(q) }.getOrDefault(emptyList())
                if (asked != mine || extHits.isEmpty()) return@execute
                a.runOnUiThread { if (asked == mine) doneExt(extHits) }
            }
        }
        pendingExt = fire
        debounceHandler.postDelayed(fire, 120)
    }

    /** Up to four matching contacts, when contact search is on and the user granted access. Off the UI thread. */
    private fun contacts(q: String): List<Drawer.Entry> {
        if (!a.looks.on("contactSearch") || !a.granted(android.Manifest.permission.READ_CONTACTS)) return emptyList()
        val out = ArrayList<Drawer.Entry>()
        runCatching {
            a.contentResolver
                .query(
                    android.net.Uri.withAppendedPath(
                        android.provider.ContactsContract.Contacts.CONTENT_FILTER_URI,
                        android.net.Uri.encode(q),
                    ),
                    arrayOf("_id", "lookup", "display_name", "photo_thumb_uri"),
                    null,
                    null,
                    null,
                )
                ?.use { c ->
                    while (c.moveToNext() && out.size < 4) {
                        val uri =
                            android.provider.ContactsContract.Contacts.getLookupUri(c.getLong(0), c.getString(1))
                                ?: continue
                        out += Drawer.Entry.ContactE(c.getString(2) ?: "", photo(c.getString(3)), uri)
                    }
                }
        }
        return out
    }

    /**
     * Up to three coming events (the next 60 days) whose titles match, when calendar search is on and allowed. Off the
     * UI thread.
     */
    private fun events(q: String): List<Drawer.Entry> {
        if (q.length < 3 || !a.looks.on("calendarSearch") || !a.granted(android.Manifest.permission.READ_CALENDAR))
            return emptyList()
        val now = System.currentTimeMillis()
        val uri =
            android.provider.CalendarContract.Instances.CONTENT_URI.buildUpon()
                .also {
                    android.content.ContentUris.appendId(it, now)
                    android.content.ContentUris.appendId(it, now + 60 * 86_400_000L)
                }
                .build()
        val fmt =
            java.text.SimpleDateFormat(
                android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "EEEdMMMjmm"),
                java.util.Locale.getDefault(),
            )
        val out = ArrayList<Drawer.Entry>()
        val seen = HashSet<Long>()
        val escaped = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        runCatching {
            a.contentResolver
                .query(
                    uri,
                    arrayOf(
                        android.provider.CalendarContract.Instances.EVENT_ID,
                        android.provider.CalendarContract.Instances.TITLE,
                        android.provider.CalendarContract.Instances.BEGIN,
                    ),
                    "${android.provider.CalendarContract.Instances.TITLE} LIKE ? ESCAPE '\\'",
                    arrayOf("%$escaped%"),
                    "${android.provider.CalendarContract.Instances.BEGIN} ASC",
                )
                ?.use { c ->
                    while (c.moveToNext() && out.size < 3) {
                        val id = c.getLong(0)
                        if (!seen.add(id)) continue
                        val begin = c.getLong(2)
                        val label =
                            a.getString(
                                R.string.search_event,
                                c.getString(1) ?: "",
                                fmt.format(java.util.Date(begin)),
                            )
                        out +=
                            Drawer.Entry.ActionE(label, glyph("clock")) {
                                runCatching {
                                    a.startActivity(
                                        Intent(
                                                Intent.ACTION_VIEW,
                                                android.content.ContentUris.withAppendedId(
                                                    android.provider.CalendarContract.Events.CONTENT_URI,
                                                    id,
                                                ),
                                            )
                                            .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                                    .onFailure { a.toast(R.string.cant_open, label) }
                            }
                    }
                }
        }
        return out
    }

    /** Cached app-store lookup: avoids a PackageManager binder IPC on every keystroke with 0 app hits. */
    private var storeChecked = false
    private var storeName: String? = null

    /** "Search Play Store for …" (or F-Droid, or whichever app store is installed), for a query no app matched. */
    fun storeHit(q: String): List<Drawer.Entry> {
        val intent =
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://search?q=" + android.net.Uri.encode(q)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!storeChecked) {
            storeChecked = true
            val stores = a.packageManager.queryIntentActivities(intent, 0)
            storeName =
                if (stores.isEmpty()) null
                else
                    stores.singleOrNull()?.loadLabel(a.packageManager)?.toString()
                        ?: a.getString(R.string.search_store_any)
        }
        val name = storeName ?: return emptyList()
        return listOf(
            Drawer.Entry.ActionE(a.getString(R.string.search_store, name, q), glyph("download")) {
                runCatching { a.startActivity(intent) }.onFailure { a.toast(R.string.cant_open, name) }
            },
        )
    }

    private fun photo(uri: String?) = uri?.let { p ->
        runCatching {
            a.contentResolver.openInputStream(android.net.Uri.parse(p))!!.use {
                android.graphics.BitmapFactory.decodeStream(it)?.let { b ->
                    android.graphics.drawable.BitmapDrawable(a.resources, b)
                }
            }
        }
            .getOrNull()
    }

    private fun glyph(symbol: String? = null, text: String? = null) =
        GlyphIcon(a.m3.primaryContainer, a.m3.onPrimaryContainer, text, symbol)

    /**
     * A quick answer as the first result: a sum or a conversion (tap to copy it), a timer or alarm, a number to call, a
     * link.
     */
    fun quick(q: String): List<Drawer.Entry> {
        if (!a.looks.on("quickAnswers")) return emptyList()
        fun copy(t: String) {
            a.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText(t, t))
            // Android 13+ confirms a copy itself.
            if (android.os.Build.VERSION.SDK_INT < 33) a.toast(R.string.copied)
        }
        fun open(label: String, symbol: String, intent: Intent) =
            Drawer.Entry.ActionE(label, glyph(symbol)) {
                runCatching { a.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { a.toast(R.string.cant_open, label) }
            }
        convert(q)?.let { t ->
            return listOf(
                Drawer.Entry.ActionE(t, glyph(text = "=")) { copy(t.substringAfter("= ").substringBeforeLast(' ')) },
            )
        }
        // Before calc: "555-123-4567" and "+1 555 123 4567" also read as sums. phoneNumber turns down "1000000 -
        // 500000".
        phoneNumber(q)?.let { n ->
            val tel = n.filter { it.isDigit() || it == '+' }
            return listOf(
                open(
                    a.getString(R.string.search_call, n),
                    "person",
                    Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:$tel")),
                ),
                open(
                    a.getString(R.string.search_message, n),
                    "edit",
                    Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:$tel")),
                ),
            )
        }
        webLink(q)?.let { url ->
            return listOf(
                open(
                    a.getString(R.string.search_open, q.trim()),
                    "link",
                    Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)),
                ),
            )
        }
        calc(q)?.let { v ->
            val t = calcText(v)
            return listOf(Drawer.Entry.ActionE("= $t", glyph(text = "=")) { copy(t) })
        }
        fun clock(label: String, intent: Intent) =
            listOf(
                Drawer.Entry.ActionE(label, glyph("clock")) {
                    runCatching { a.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { a.toast(R.string.no_clock_app) }
                },
            )
        return when (val c = command(q)) {
            is Command.Timer ->
                clock(
                    a.getString(
                        R.string.search_timer,
                        android.text.format.DateUtils.formatElapsedTime(c.seconds.toLong()),
                    ),
                    Intent(android.provider.AlarmClock.ACTION_SET_TIMER)
                        .putExtra(android.provider.AlarmClock.EXTRA_LENGTH, c.seconds),
                )
            is Command.Alarm ->
                clock(
                    a.getString(
                        R.string.search_alarm,
                        android.text.format.DateFormat.getTimeFormat(a)
                            .format(
                                java.util.Calendar.getInstance()
                                    .apply {
                                        set(java.util.Calendar.HOUR_OF_DAY, c.hour)
                                        set(java.util.Calendar.MINUTE, c.minute)
                                    }
                                    .time,
                            ),
                    ),
                    Intent(android.provider.AlarmClock.ACTION_SET_ALARM)
                        .putExtra(android.provider.AlarmClock.EXTRA_HOUR, c.hour)
                        .putExtra(android.provider.AlarmClock.EXTRA_MINUTES, c.minute),
                )
            null -> emptyList()
        }
    }

    /** Every app's shortcuts, read on the first search after the drawer opens and dropped when it closes. */
    @Volatile private var shortcuts: List<android.content.pm.ShortcutInfo>? = null
    /** Bumped by [forget]: a read that was under way then is of the drawer's last opening, and isn't kept. */
    @Volatile private var opening = 0

    fun forget() {
        cancel()
        opening++
        shortcuts = null
        storeChecked = false
    }

    /**
     * Up to four app shortcuts ("New tab", "Compose") whose names match, from the apps the drawer [shown]. Off the UI
     * thread.
     */
    private fun shortcutHits(
        q: String,
        shown: Set<Pair<String, android.os.UserHandle>>,
        iconPx: Int,
    ): List<Drawer.Entry> {
        if (q.length < 3 || !a.looks.on("searchShortcuts")) return emptyList()
        val sq = searchForm(q)
        if (sq.isEmpty()) return emptyList()
        val now = opening
        val all = shortcuts ?: a.repo.allShortcuts().also { if (opening == now) shortcuts = it }
        return all.filter { (it.`package` to it.userHandle) in shown }
            .mapNotNull { s ->
                val score = matchNormalized(searchForm(s.shortLabel?.toString() ?: ""), sq)
                if (score >= 2) s to score else null
            }
            .sortedByDescending { it.second }
            .take(4)
            .map { (s, _) ->
                // Drawn once at cell size: a shortcut's own icon can be a 108 dp adaptive one.
                Drawer.Entry.ActionE(s.shortLabel.toString(), flatIcon(a, a.repo.shortcutIcon(s), iconPx)) { v ->
                    a.startShortcut(s.`package`, s.id, s.userHandle, v)
                }
            }
    }

    /** Pre-resolved Vulcan settings titles and their [searchForm]s, built once per drawer instead of per keystroke. */
    private val vulcanCatalog: List<Triple<Choice, String, String>> by
        lazy(LazyThreadSafetyMode.NONE) {
            (LOOKS + PAGE_CHOICES + Choice(LOOK, "iconPack", R.string.set_iconPack, "", listOf("")))
                .filter { it.group in GROUP_TITLES }
                .map { c ->
                    val title = a.getString(c.title)
                    Triple(c, title, searchForm(title))
                }
        }

    /** Pre-resolved Android settings page titles and their [searchForm]s. */
    private val settingsCatalog: List<Triple<String, String, String>> by
        lazy(LazyThreadSafetyMode.NONE) {
            SETTINGS_PAGES.map { (res, action) ->
                val title = a.getString(res)
                Triple(title, action, searchForm(title))
            }
        }

    /**
     * Up to three of Vulcan's own settings ("Icon pack", "Dock") whose names match: a tap opens settings at that one.
     */
    fun vulcanHits(q: String): List<Drawer.Entry> {
        if (q.length < 3) return emptyList()
        val sq = searchForm(q)
        if (sq.isEmpty()) return emptyList()
        val sHasSpace = sq.any { it.isWhitespace() }
        val b5 = ArrayList<Pair<Choice, String>>()
        val b4 = ArrayList<Pair<Choice, String>>()
        for ((c, title, norm) in vulcanCatalog) {
            when (matchNormalized(norm, sq, sHasSpace)) {
                5 -> b5.add(c to title)
                4 -> b4.add(c to title)
            }
        }
        val hits = ArrayList<Pair<Choice, String>>(3)
        for (h in b5) if (hits.size < 3) hits.add(h)
        for (h in b4) if (hits.size < 3) hits.add(h)
        return hits.map { (c, title) ->
            Drawer.Entry.ActionE(a.getString(R.string.search_vulcan_setting, title), glyph("settings")) {
                a.showSettings(c.group, c.key)
            }
        }
    }

    /** Up to three of Android's settings pages ("Wi-Fi settings", "Battery settings") whose names match. */
    fun settingsHits(q: String): List<Drawer.Entry> {
        if (q.length < 3 || !a.looks.on("searchSettings")) return emptyList()
        val sq = searchForm(q)
        if (sq.isEmpty()) return emptyList()
        val sHasSpace = sq.any { it.isWhitespace() }
        val scored = ArrayList<Pair<Pair<String, String>, Int>>()
        for ((title, action, norm) in settingsCatalog) {
            val sc = matchNormalized(norm, sq, sHasSpace)
            if (sc >= 2) scored.add((title to action) to sc)
        }
        if (scored.isEmpty()) return emptyList()
        scored.sortByDescending { it.second }
        val limit = minOf(3, scored.size)
        return List(limit) { i ->
            val (title, action) = scored[i].first
            Drawer.Entry.ActionE(title, glyph("settings")) {
                runCatching { a.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { a.toast(R.string.cant_open, title) }
            }
        }
    }
}
