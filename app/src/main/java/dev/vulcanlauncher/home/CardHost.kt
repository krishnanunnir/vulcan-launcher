package dev.vulcanlauncher.home

import android.Manifest
import android.app.ActivityManager
import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.provider.CalendarContract
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.vulcanlauncher.BadgeService
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.BUILTIN_CARDS
import dev.vulcanlauncher.model.CARDS_FILE_NAME
import dev.vulcanlauncher.model.CARD_DATA_KEY
import dev.vulcanlauncher.model.CARD_MAX_SAVED
import dev.vulcanlauncher.model.CARD_PARAMS_KEY
import dev.vulcanlauncher.model.CARD_STATE_KEY
import dev.vulcanlauncher.model.CardBlock
import dev.vulcanlauncher.model.CardParamType
import dev.vulcanlauncher.model.CardRefresh
import dev.vulcanlauncher.model.CardTemplate
import dev.vulcanlauncher.model.CardTimerState
import dev.vulcanlauncher.model.DecodeResult
import dev.vulcanlauncher.model.Item
import dev.vulcanlauncher.model.LocalCardEnv
import dev.vulcanlauncher.model.WORLD_TZ_PRESETS
import dev.vulcanlauncher.model.computeCounterHistory
import dev.vulcanlauncher.model.effectiveCardParams
import dev.vulcanlauncher.model.encodeCardLink
import dev.vulcanlauncher.model.evaluateDslCard
import dev.vulcanlauncher.model.parseCardTemplate
import dev.vulcanlauncher.model.resolveCardTokens
import dev.vulcanlauncher.model.sanitizeCardAction
import dev.vulcanlauncher.model.sanitizeCardId
import dev.vulcanlauncher.model.sanitizeCardsJson
import dev.vulcanlauncher.model.sanitizeText
import dev.vulcanlauncher.model.writeAtomically
import dev.vulcanlauncher.ui.Toggle
import dev.vulcanlauncher.ui.listItem
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.text
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/** Shared low-priority single-thread daemon worker for card storage/calendar queries and `.json` file imports. */
object CardBgWorker {
    private val exec =
        java.util.concurrent
            .ThreadPoolExecutor(
                1,
                1,
                10L,
                java.util.concurrent.TimeUnit.SECONDS,
                java.util.concurrent.LinkedBlockingQueue(),
            ) { r ->
                Thread(r, "vulcan-cards-bg").apply {
                    isDaemon = true
                    priority = Thread.NORM_PRIORITY - 1
                }
            }
            .apply { allowCoreThreadTimeOut(true) }

    fun execute(block: () -> Unit) {
        exec.execute(block)
    }
}

/**
 * File-backed storage for user-imported Vulcan Card templates (`filesDir/vulcan-cards.json`), keeping card definitions
 * out of `SharedPreferences("data")` so unrelated prefs edits never rewrite card JSON and Settings → Cards works even
 * if `MainActivity` is not currently alive.
 */
object CardStore {
    private val lock = Any()

    private fun file(context: Context): File = File(context.applicationContext.filesDir, CARDS_FILE_NAME)

    fun readRawJson(context: Context): String? =
        synchronized(lock) {
            val f = file(context)
            if (f.isFile) {
                return@synchronized runCatching { f.readText(Charsets.UTF_8) }.getOrNull()?.takeIf { it.isNotBlank() }
            }
            // One-time transparent migration if a prior build saved cards inside SharedPreferences("data").
            val prefs = context.applicationContext.getSharedPreferences("data", Context.MODE_PRIVATE)
            val legacy = prefs.getString(CARD_DATA_KEY, null) ?: return@synchronized null
            val cleaned = sanitizeCardsJson(legacy)
            if (cleaned != null) runCatching { f.writeAtomically(cleaned) }
            prefs.edit().remove(CARD_DATA_KEY).apply()
            cleaned
        }

    fun writeRawJson(context: Context, raw: String?) {
        synchronized(lock) {
            val cleaned = sanitizeCardsJson(raw)
            val f = file(context)
            if (cleaned == null) {
                runCatching { f.delete() }
            } else {
                runCatching { f.writeAtomically(cleaned) }
            }
        }
    }

    fun deleteAll(context: Context) {
        synchronized(lock) { runCatching { file(context).delete() } }
    }

    fun loadSaved(context: Context): List<CardTemplate> {
        val raw = readRawJson(context) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<CardTemplate>(arr.length())
        for (i in 0 until minOf(arr.length(), CARD_MAX_SAVED)) {
            val src = arr.optString(i)
            val parsed = parseCardTemplate(src, builtIn = false)
            if (parsed is DecodeResult.Ok) out += parsed.value
        }
        return out
    }

    fun saveCard(context: Context, card: CardTemplate): Boolean =
        synchronized(lock) {
            val existing = loadSaved(context).filter { it.id != card.id }.take(CARD_MAX_SAVED - 1)
            val arr = JSONArray()
            arr.put(card.rawSource)
            for (c in existing) arr.put(c.rawSource)
            runCatching { file(context).writeAtomically(arr.toString()) }.isSuccess
        }

    fun deleteCard(context: Context, id: String) {
        synchronized(lock) {
            val remaining = loadSaved(context).filter { it.id != id }
            if (remaining.isEmpty()) {
                runCatching { file(context).delete() }
            } else {
                val arr = JSONArray()
                for (c in remaining) arr.put(c.rawSource)
                runCatching { file(context).writeAtomically(arr.toString()) }
            }
        }
    }
}

/**
 * Manages offline Vulcan Cards (pure declarative JSON DSL cards rendered natively with zero WebViews), memoized
 * templates & per-instance params, local device telemetry, and resumed-only minute/battery updates.
 */
class CardHost(private val a: MainActivity) {
    private val app: Context
        get() = a.applicationContext

    private var tickReceiver: BroadcastReceiver? = null
    private var batteryReceiver: BroadcastReceiver? = null

    private var savedCache: List<CardTemplate>? = null
    private var allByIdCache: Map<String, CardTemplate>? = null
    private var paramsCache: MutableMap<String, Map<String, String>>? = null
    private var countersCache: MutableMap<String, Int>? = null
    private var counterDaysCache: MutableMap<String, MutableMap<String, Int>>? = null
    private var timersCache: MutableMap<String, CardTimerState>? = null

    private var lastPassUptimeMs = 0L
    private var lastPassEnv: LocalCardEnv? = null
    private var lastRenderedMinute = -1L
    private var lastBatterySignature: String? = null

    private val ramSamples = ArrayDeque<Float>(16)
    private val batterySamples = ArrayDeque<Float>(16)
    private var lastSampleMinute = -1L

    @Volatile private var storageFreeGb = 0f
    @Volatile private var storageTotalGb = 0f
    @Volatile private var storagePct = 0
    @Volatile private var storageLoaded = false
    @Volatile private var storageLoading = false
    @Volatile private var lastStorageRefreshMs = 0L

    @Volatile private var nextEventTitle = ""
    @Volatile private var nextEventBeginMs = 0L
    @Volatile private var eventsTodayCount = 0
    @Volatile private var calendarLoaded = false
    @Volatile private var calendarLoading = false
    @Volatile private var lastCalendarRefreshMs = 0L

    fun invalidateCache() {
        savedCache = null
        allByIdCache = null
        paramsCache = null
        countersCache = null
        counterDaysCache = null
        timersCache = null
        lastPassEnv = null
    }

    /** Returns all available cards: user-imported cards first (so custom overrides win), then built-in starters. */
    fun allCards(): List<CardTemplate> {
        val custom = savedCards()
        if (custom.isEmpty()) return BUILTIN_CARDS
        val customIds = custom.mapTo(HashSet()) { it.id }
        return custom + BUILTIN_CARDS.filter { it.id !in customIds }
    }

    fun savedCards(): List<CardTemplate> {
        savedCache?.let {
            return it
        }
        return CardStore.loadSaved(app).also { savedCache = it }
    }

    fun findCard(id: String): CardTemplate? {
        val map = allByIdCache ?: allCards().associateBy { it.id }.also { allByIdCache = it }
        return map[id]
    }

    /** Imports a `.json` DSL card or `#c=` share link into `CardStore`. */
    fun importCard(rawInput: String): DecodeResult<CardTemplate> {
        val parsed = parseCardTemplate(rawInput, builtIn = false)
        if (parsed !is DecodeResult.Ok) return parsed
        CardStore.saveCard(app, parsed.value)
        invalidateCache()
        return parsed
    }

    fun deleteCard(id: String) {
        CardStore.deleteCard(app, id)
        invalidateCache()
    }

    private fun allParamsMap(): MutableMap<String, Map<String, String>> {
        paramsCache?.let {
            return it
        }
        val out = LinkedHashMap<String, Map<String, String>>()
        val raw = a.store.data.getString(CARD_PARAMS_KEY, null)
        if (!raw.isNullOrBlank()) {
            val root = runCatching { JSONObject(raw) }.getOrNull()
            if (root != null) {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val instKey = keys.next()
                    val obj = root.optJSONObject(instKey) ?: continue
                    val map = LinkedHashMap<String, String>()
                    val pKeys = obj.keys()
                    while (pKeys.hasNext()) {
                        val pk = pKeys.next()
                        map[pk] = sanitizeText(obj.optString(pk), 64)
                    }
                    out[instKey] = map
                }
            }
        }
        paramsCache = out
        return out
    }

    /** Per-placed-instance parameter overrides keyed by `item.shortcutId` (or `item.cls` if empty). */
    fun paramOverrides(instanceKey: String): Map<String, String> = allParamsMap()[instanceKey].orEmpty()

    fun saveParamOverrides(instanceKey: String, overrides: Map<String, String>) {
        val clean =
            overrides.entries
                .associate { (k, v) -> sanitizeCardId(k) to sanitizeText(v, 64) }
                .filterKeys {
                    it.isNotEmpty()
                }
        val all = allParamsMap()
        all[instanceKey] = clean
        persistParams(all)
    }

    fun removeParamOverrides(instanceKey: String) {
        if (instanceKey.isEmpty()) return
        val all = allParamsMap()
        if (all.remove(instanceKey) != null) persistParams(all)
    }

    private fun persistParams(all: Map<String, Map<String, String>>) {
        val root = JSONObject()
        for ((instKey, map) in all) {
            val obj = JSONObject()
            for ((k, v) in map) obj.put(k, v)
            root.put(instKey, obj)
        }
        a.store.data.edit().putString(CARD_PARAMS_KEY, root.toString()).apply()
    }

    private fun loadStateIfNeeded() {
        if (countersCache != null && counterDaysCache != null && timersCache != null) return
        val counters = LinkedHashMap<String, Int>()
        val counterDays = LinkedHashMap<String, MutableMap<String, Int>>()
        val timers = LinkedHashMap<String, CardTimerState>()
        val raw = a.store.data.getString(CARD_STATE_KEY, null)
        if (!raw.isNullOrBlank()) {
            val stateObj = runCatching { JSONObject(raw) }.getOrNull()
            stateObj?.optJSONObject("counters")?.let { cObj ->
                val keys = cObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    counters[k] = cObj.optInt(k, 0).coerceIn(0, 99_999)
                }
            }
            stateObj?.optJSONObject("counterDays")?.let { dObj ->
                val keys = dObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val perDay = dObj.optJSONObject(k) ?: continue
                    val map = LinkedHashMap<String, Int>()
                    val dk = perDay.keys()
                    while (dk.hasNext()) {
                        val dateKey = dk.next()
                        map[dateKey] = perDay.optInt(dateKey, 0).coerceIn(0, 99_999)
                    }
                    counterDays[k] = map
                }
            }
            stateObj?.optJSONObject("timers")?.let { tObj ->
                val keys = tObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val entry = tObj.optJSONObject(k) ?: continue
                    timers[k] =
                        CardTimerState(
                            targetMs = entry.optLong("targetMs", 0L).coerceAtLeast(0L),
                            remainingMs = entry.optLong("remainingMs", 0L).coerceAtLeast(0L),
                            running = entry.optBoolean("running", false),
                        )
                }
            }
        }
        countersCache = counters
        counterDaysCache = counterDays
        timersCache = timers
    }

    private fun allCountersMap(): MutableMap<String, Int> {
        loadStateIfNeeded()
        return countersCache!!
    }

    private fun allCounterDaysMap(): MutableMap<String, MutableMap<String, Int>> {
        loadStateIfNeeded()
        return counterDaysCache!!
    }

    private fun allTimersMap(): MutableMap<String, CardTimerState> {
        loadStateIfNeeded()
        return timersCache!!
    }

    private fun persistCardState() {
        val root = JSONObject()
        val counters = allCountersMap()
        if (counters.isNotEmpty()) {
            val cObj = JSONObject()
            for ((k, v) in counters) cObj.put(k, v)
            root.put("counters", cObj)
        }
        val counterDays = allCounterDaysMap()
        if (counterDays.isNotEmpty()) {
            val dObj = JSONObject()
            for ((k, dayMap) in counterDays) {
                val perDay = JSONObject()
                for (dk in dayMap.keys.sortedDescending().take(14)) {
                    perDay.put(dk, dayMap[dk] ?: 0)
                }
                if (perDay.length() > 0) dObj.put(k, perDay)
            }
            if (dObj.length() > 0) root.put("counterDays", dObj)
        }
        val timers = allTimersMap()
        if (timers.isNotEmpty()) {
            val tObj = JSONObject()
            for ((k, t) in timers) {
                tObj.put(
                    k,
                    JSONObject()
                        .put("targetMs", t.targetMs)
                        .put("remainingMs", t.remainingMs)
                        .put("running", t.running),
                )
            }
            root.put("timers", tObj)
        }
        a.store.data.edit().putString(CARD_STATE_KEY, root.toString()).apply()
    }

    private fun todayIso(nowMs: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        return String.format(
            Locale.US,
            "%04d-%02d-%02d",
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH),
        )
    }

    /** Returns a cached pass [LocalCardEnv] (reused across all placed cards in one `render()` pass). */
    fun passEnv(
        needsStorage: Boolean = false,
        needsCalendar: Boolean = false,
        needsMedia: Boolean = false,
        needsAlarm: Boolean = false,
    ): LocalCardEnv {
        val uptime = SystemClock.uptimeMillis()
        val cached = lastPassEnv
        if (cached != null && uptime - lastPassUptimeMs < 400L) {
            if (needsStorage) maybeRefreshStorageAsync()
            if (needsCalendar) maybeRefreshCalendarAsync()
            if (!needsMedia || cached.mediaTitle.isNotEmpty() || cached.mediaPlaying) {
                if (!needsAlarm || cached.nextAlarmMs > 0L) return cached
            }
        }
        return readLocalEnv(
                needsStorage = needsStorage,
                needsCalendar = needsCalendar,
                needsMedia = needsMedia,
                needsAlarm = needsAlarm,
            )
            .also {
                lastPassEnv = it
                lastPassUptimeMs = uptime
            }
    }

    private fun maybeRefreshCalendarAsync() {
        val now = SystemClock.uptimeMillis()
        if (calendarLoading) return
        if (calendarLoaded && now - lastCalendarRefreshMs < 60_000L) return
        if (app.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            nextEventTitle = ""
            nextEventBeginMs = 0L
            eventsTodayCount = 0
            calendarLoaded = true
            lastCalendarRefreshMs = now
            return
        }
        calendarLoading = true
        val scheduled = runCatching {
            CardBgWorker.execute {
                try {
                    val nowMs = System.currentTimeMillis()
                    val endOfDay =
                        Calendar.getInstance()
                            .apply {
                                timeInMillis = nowMs
                                set(Calendar.HOUR_OF_DAY, 23)
                                set(Calendar.MINUTE, 59)
                                set(Calendar.SECOND, 59)
                                set(Calendar.MILLISECOND, 999)
                            }
                            .timeInMillis
                    val uri =
                        CalendarContract.Instances.CONTENT_URI.buildUpon()
                            .also {
                                ContentUris.appendId(it, nowMs)
                                ContentUris.appendId(it, nowMs + 7 * 86_400_000L)
                            }
                            .build()
                    var firstTitle = ""
                    var firstBegin = 0L
                    var todayCount = 0
                    runCatching {
                        app.contentResolver
                            .query(
                                uri,
                                arrayOf(
                                    CalendarContract.Instances.TITLE,
                                    CalendarContract.Instances.BEGIN,
                                    CalendarContract.Instances.END,
                                    CalendarContract.Instances.ALL_DAY,
                                ),
                                "${CalendarContract.Instances.VISIBLE}=1 AND ${CalendarContract.Instances.SELF_ATTENDEE_STATUS}!=${CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED}",
                                null,
                                "${CalendarContract.Instances.BEGIN} ASC",
                            )
                            ?.use { c ->
                                var scanned = 0
                                while (c.moveToNext() && scanned < 32) {
                                    scanned++
                                    val allDay = c.getInt(3) == 1
                                    val begin = c.getLong(1)
                                    val end = c.getLong(2)
                                    if (end <= nowMs) continue
                                    val title = sanitizeText(c.getString(0), 60)
                                    if (title.isEmpty()) continue
                                    if (firstTitle.isEmpty()) {
                                        firstTitle = title
                                        firstBegin = if (allDay) nowMs else begin
                                    }
                                    if (!allDay && begin <= endOfDay) todayCount++
                                }
                            }
                    }
                    val changed =
                        !calendarLoaded ||
                            firstTitle != nextEventTitle ||
                            firstBegin != nextEventBeginMs ||
                            todayCount != eventsTodayCount
                    nextEventTitle = firstTitle
                    nextEventBeginMs = firstBegin
                    eventsTodayCount = todayCount
                    calendarLoaded = true
                    lastCalendarRefreshMs = SystemClock.uptimeMillis()
                    if (changed) {
                        a.later(0) {
                            if (!a.isDestroyed && a.resumed) {
                                lastPassEnv = null
                                a.refreshLocalCards()
                            }
                        }
                    }
                } finally {
                    calendarLoading = false
                }
            }
        }
            .isSuccess
        if (!scheduled) calendarLoading = false
    }

    private fun activeMediaController(): MediaController? = runCatching {
        app.getSystemService(MediaSessionManager::class.java)
            ?.getActiveSessions(ComponentName(app, BadgeService::class.java))
            ?.firstOrNull()
    }
        .getOrNull()

    private fun maybeRefreshStorageAsync() {
        val now = SystemClock.uptimeMillis()
        if (storageLoading) return
        if (storageLoaded && now - lastStorageRefreshMs < 60_000L) return
        storageLoading = true
        val scheduled = runCatching {
            CardBgWorker.execute {
                try {
                    val stat = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
                    if (stat != null) {
                        val total = stat.totalBytes.coerceAtLeast(1L)
                        val free = stat.availableBytes.coerceIn(0L, total)
                        val nextPct = (((total - free) * 100.0) / total).roundToInt().coerceIn(0, 100)
                        val nextFree = (free / 1_000_000_000.0).toFloat()
                        val nextTotal = (total / 1_000_000_000.0).toFloat()
                        val changed =
                            !storageLoaded ||
                                nextPct != storagePct ||
                                kotlin.math.abs(nextFree - storageFreeGb) >= 0.05f ||
                                kotlin.math.abs(nextTotal - storageTotalGb) >= 0.05f
                        storagePct = nextPct
                        storageFreeGb = nextFree
                        storageTotalGb = nextTotal
                        storageLoaded = true
                        lastStorageRefreshMs = SystemClock.uptimeMillis()
                        if (changed) {
                            a.later(0) {
                                if (!a.isDestroyed && a.resumed) {
                                    lastPassEnv = null
                                    a.refreshLocalCards()
                                }
                            }
                        }
                    }
                } finally {
                    storageLoading = false
                }
            }
        }
            .isSuccess
        if (!scheduled) storageLoading = false
    }

    fun readLocalEnv(
        batteryIntent: Intent? = null,
        needsStorage: Boolean = false,
        needsCalendar: Boolean = false,
        needsMedia: Boolean = false,
        needsAlarm: Boolean = false,
    ): LocalCardEnv {
        val bat =
            batteryIntent
                ?: runCatching { app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val level = bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = bat?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        val batteryPct = if (level >= 0) ((level * 100f) / scale).roundToInt().coerceIn(0, 100) else 100
        val status = bat?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING
        val full = status == BatteryManager.BATTERY_STATUS_FULL
        val tempDeci = bat?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 250) ?: 250
        val tempC = tempDeci / 10f
        val volts = (bat?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 4200) ?: 4200) / 1000f
        lastBatterySignature = "$batteryPct:$charging:$full:$tempDeci"

        val am = app.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo()
        runCatching { am?.getMemoryInfo(mi) }
        val totalRam = mi.totalMem.coerceAtLeast(1L)
        val usedRam = (totalRam - mi.availMem).coerceIn(0L, totalRam)
        val ramPct = ((usedRam * 100.0) / totalRam).roundToInt().coerceIn(0, 100)
        val ramUsedGb = (usedRam / 1_073_741_824.0).toFloat()
        val ramTotalGb = (totalRam / 1_073_741_824.0).toFloat()

        val nowMs = System.currentTimeMillis()
        val curMin = nowMs / 60_000L
        if (curMin != lastSampleMinute) {
            lastSampleMinute = curMin
            if (ramSamples.size >= 16) ramSamples.removeFirst()
            ramSamples.addLast(ramPct.toFloat())
            if (batterySamples.size >= 16) batterySamples.removeFirst()
            batterySamples.addLast(batteryPct.toFloat())
        }

        if (needsStorage) maybeRefreshStorageAsync()
        if (needsCalendar) maybeRefreshCalendarAsync()

        val nextAlarmMs =
            if (needsAlarm) {
                runCatching { app.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime ?: 0L }
                    .getOrDefault(0L)
            } else 0L

        var mediaTitle = ""
        var mediaArtist = ""
        var mediaPlaying = false
        if (needsMedia) {
            activeMediaController()?.let { c ->
                val md = c.metadata
                mediaTitle = sanitizeText(md?.getString(MediaMetadata.METADATA_KEY_TITLE), 60)
                mediaArtist = sanitizeText(md?.getString(MediaMetadata.METADATA_KEY_ARTIST), 60)
                mediaPlaying = c.playbackState?.state == PlaybackState.STATE_PLAYING
            }
        }

        val notifCount = BadgeService.byPackage.values.sumOf { it.size }

        val counterDays = allCounterDaysMap()
        val streaks = LinkedHashMap<String, Int>(counterDays.size)
        val weeks = LinkedHashMap<String, List<Int>>(counterDays.size)
        for ((k, dayMap) in counterDays) {
            val (streak, week) = computeCounterHistory(dayMap, nowMs)
            streaks[k] = streak
            weeks[k] = week
        }

        val uptimeSec = SystemClock.elapsedRealtime() / 1000L
        val days = uptimeSec / 86_400L
        val hours = (uptimeSec % 86_400L) / 3600L
        val mins = (uptimeSec % 3600L) / 60L
        val uptimeShort =
            when {
                days > 0 -> "${days}d ${hours}h"
                hours > 0 -> "${hours}h ${mins}m"
                else -> "${mins}m"
            }

        return LocalCardEnv(
            nowMs = nowMs,
            batteryPct = batteryPct,
            batteryCharging = charging,
            batteryFull = full,
            batteryTempC = tempC,
            batteryVolts = volts,
            batteryHistory = batterySamples.toList(),
            ramUsedGb = ramUsedGb,
            ramTotalGb = ramTotalGb,
            ramPct = ramPct,
            ramHistory = ramSamples.toList(),
            storageFreeGb = storageFreeGb,
            storageTotalGb = storageTotalGb,
            storagePct = storagePct,
            uptimeShort = uptimeShort,
            deviceModel = Build.MODEL ?: "Android",
            androidRelease = Build.VERSION.RELEASE ?: "",
            counters = allCountersMap().toMap(),
            counterStreaks = streaks,
            counterWeeks = weeks,
            timers = allTimersMap().toMap(),
            nextAlarmMs = nextAlarmMs,
            mediaTitle = mediaTitle,
            mediaArtist = mediaArtist,
            mediaPlaying = mediaPlaying,
            nextEventTitle = nextEventTitle,
            nextEventBeginMs = nextEventBeginMs,
            eventsTodayCount = eventsTodayCount,
            notifCount = notifCount,
        )
    }

    /** Executes an allow-listed local card tap action (`counter:`, `timer:`, `media:`, `copy:`, `vulcan:`). */
    fun runCardAction(rawAction: String) {
        val action = sanitizeCardAction(rawAction)
        if (action.isEmpty()) return
        when {
            action.startsWith("copy:") -> {
                val txt = action.removePrefix("copy:")
                val cm = app.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("Vulcan Card", txt))
                if (Build.VERSION.SDK_INT < 33) a.toast(R.string.copied)
            }
            action.startsWith("vulcan:") -> {
                val cmd = action.removePrefix("vulcan:")
                if (cmd in setOf("search", "now", "settings", "notifications", "quicksettings")) {
                    a.homeMenus.perform(cmd)
                }
            }
            action.startsWith("counter:") -> {
                val parts = action.removePrefix("counter:").split(':')
                val key = sanitizeCardId(parts.getOrNull(0))
                val op = parts.getOrNull(1).orEmpty()
                if (key.isEmpty()) return
                val counters = allCountersMap()
                val cur = counters[key] ?: 0
                val next =
                    when (op) {
                        "reset" -> 0
                        else -> (cur + (op.toIntOrNull() ?: 1)).coerceIn(0, 99_999)
                    }
                counters[key] = next
                val dayMap = allCounterDaysMap().getOrPut(key) { LinkedHashMap() }
                dayMap[todayIso(System.currentTimeMillis())] = next
                persistCardState()
                lastPassEnv = null
                a.refreshLocalCards()
            }
            action.startsWith("timer:") -> {
                val parts = action.removePrefix("timer:").split(':')
                val key = sanitizeCardId(parts.getOrNull(0))
                val op = parts.getOrNull(1).orEmpty()
                if (key.isEmpty()) return
                val timers = allTimersMap()
                val nowMs = System.currentTimeMillis()
                if (op == "reset") {
                    timers.remove(key)
                } else if (op == "toggle") {
                    val cur = timers[key]
                    val active = cur != null && cur.running && cur.targetMs > nowMs
                    timers[key] =
                        when {
                            active ->
                                CardTimerState(
                                    targetMs = 0L,
                                    remainingMs = (cur!!.targetMs - nowMs).coerceAtLeast(0L),
                                    running = false,
                                )
                            cur != null && !cur.running && cur.remainingMs > 0L ->
                                CardTimerState(
                                    targetMs = nowMs + cur.remainingMs,
                                    remainingMs = cur.remainingMs,
                                    running = true,
                                )
                            else -> {
                                val mins = (parts.getOrNull(2)?.toIntOrNull() ?: 25).coerceIn(1, 180)
                                val dur = mins * 60_000L
                                CardTimerState(targetMs = nowMs + dur, remainingMs = dur, running = true)
                            }
                        }
                }
                persistCardState()
                lastPassEnv = null
                a.refreshLocalCards()
            }
            action.startsWith("media:") -> {
                val c = activeMediaController() ?: return
                runCatching {
                    when (action) {
                        "media:toggle" ->
                            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause()
                            else c.transportControls.play()
                        "media:next" -> c.transportControls.skipToNext()
                        "media:prev" -> c.transportControls.skipToPrevious()
                    }
                }
                a.later(250) {
                    if (!a.isDestroyed && a.resumed) {
                        lastPassEnv = null
                        a.refreshLocalCards()
                    }
                }
            }
        }
    }

    internal fun markRenderedMinute(nowMs: Long) {
        lastRenderedMinute = nowMs / 60_000L
    }

    /**
     * Registers `ACTION_TIME_TICK` (for `MINUTE` cards) and `ACTION_BATTERY_CHANGED` (for `BATTERY` cards) strictly
     * while Home is resumed, and immediately refreshes stale minute cards when returning to Home.
     */
    fun onHomeResumed() {
        if (!a.resumed || a.isDestroyed) {
            onHomePaused()
            return
        }
        var needsMinute = false
        var needsBattery = false
        for (item in a.items) {
            if (!item.isLocalCard) continue
            when (findCard(item.cls)?.refresh) {
                CardRefresh.MINUTE -> needsMinute = true
                CardRefresh.BATTERY -> needsBattery = true
                CardRefresh.STATIC,
                null -> Unit
            }
        }
        if (needsMinute) {
            if (tickReceiver == null) {
                val rx =
                    object : BroadcastReceiver() {
                        override fun onReceive(context: Context?, intent: Intent?) {
                            if (!a.isDestroyed && a.resumed) {
                                lastPassEnv = null
                                a.refreshLocalCards(onlyRefresh = CardRefresh.MINUTE)
                            }
                        }
                    }
                runCatching {
                    app.registerReceiver(rx, IntentFilter(Intent.ACTION_TIME_TICK))
                    tickReceiver = rx
                }
            }
            val nowMin = System.currentTimeMillis() / 60_000L
            if (lastRenderedMinute != -1L && nowMin != lastRenderedMinute) {
                lastPassEnv = null
                a.refreshLocalCards(onlyRefresh = CardRefresh.MINUTE)
            }
        } else {
            unregisterTick()
        }

        if (needsBattery) {
            if (batteryReceiver == null) {
                val rx =
                    object : BroadcastReceiver() {
                        override fun onReceive(context: Context?, intent: Intent?) {
                            if (a.isDestroyed || !a.resumed || intent == null) return
                            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).takeIf { it > 0 } ?: 100
                            val pct = if (level >= 0) ((level * 100f) / scale).roundToInt().coerceIn(0, 100) else 100
                            val st = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                            val tempDeci = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 250)
                            val sig =
                                "$pct:${st == BatteryManager.BATTERY_STATUS_CHARGING}:${st == BatteryManager.BATTERY_STATUS_FULL}:$tempDeci"
                            if (sig != lastBatterySignature) {
                                lastPassEnv = null
                                a.refreshLocalCards(onlyRefresh = CardRefresh.BATTERY, batteryIntent = intent)
                            }
                        }
                    }
                runCatching {
                    app.registerReceiver(rx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    batteryReceiver = rx
                }
            }
        } else {
            unregisterBattery()
        }
    }

    fun onHomePaused() {
        unregisterTick()
        unregisterBattery()
    }

    fun destroy() {
        unregisterTick()
        unregisterBattery()
        lastPassEnv = null
    }

    private fun unregisterTick() {
        tickReceiver?.let { runCatching { app.unregisterReceiver(it) } }
        tickReceiver = null
    }

    private fun unregisterBattery() {
        batteryReceiver?.let { runCatching { app.unregisterReceiver(it) } }
        batteryReceiver = null
    }

    fun shareCardLink(template: CardTemplate) {
        val link = encodeCardLink(template.rawSource)
        if (link == null) {
            a.toast(R.string.cards_share_too_large)
            return
        }
        val cm = app.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(template.name, link))
        a.toast(R.string.cards_share_copied)
    }
}

/**
 * Builds a placed Home-screen offline Vulcan Card (pure Native JSON DSL blocks) inside [WidgetFrame] with matching
 * `5dp` outer gutter and `Card` / `Translucent` / `Floating` surfaces. Never returns null.
 */
fun MainActivity.homeLocalCardView(item: Item): View {
    val surface = item.surface.ifEmpty { "card" }
    val inset = (5 * dp).toInt()
    val container =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background =
                when (surface) {
                    "floating" -> null
                    "tint" ->
                        rounded(
                            (m3.surfaceContainer and 0x00FFFFFF) or 0xB0000000.toInt(),
                            22 * dp,
                            (m3.outlineVariant and 0x00FFFFFF) or 0x99000000.toInt(),
                            dp,
                        )
                    else ->
                        rounded(
                            m3.surfaceContainer,
                            22 * dp,
                            (m3.outlineVariant and 0x00FFFFFF) or 0x55000000,
                            dp,
                        )
                }
            clipToOutline = surface != "floating"
        }
    val template = cards.findCard(item.cls)
    val src = template?.rawSource.orEmpty()
    val env =
        cards.passEnv(
            needsStorage = src.contains("{storage."),
            needsCalendar = src.contains("{next_event.") || src.contains("{events."),
            needsMedia = src.contains("{media."),
            needsAlarm = src.contains("{alarm."),
        )
    bindLocalCardContainer(container, item, env)
    return WidgetFrame(this).apply {
        addView(
            container,
            FrameLayout.LayoutParams(-1, -1).apply {
                setMargins(inset, inset, inset, inset)
            },
        )
    }
}

private fun MainActivity.bindLocalCardContainer(container: LinearLayout, item: Item, env: LocalCardEnv) {
    container.removeAllViews()
    container.setOnClickListener(null)
    val surface = item.surface.ifEmpty { "card" }
    val compact = item.h <= sub
    val snug = !compact && item.h <= 2 * sub
    val template = cards.findCard(item.cls)
    val instanceKey = item.shortcutId.ifEmpty { item.cls }

    if (template == null) {
        val pad = (14 * dp).toInt()
        container.setPadding(pad, pad, pad, pad)
        container.addView(
            text(item.label.ifEmpty { item.cls }, 14f, m3.onSurface, medium = true).apply { maxLines = 1 },
        )
        container.addView(text(getString(R.string.cards_missing), 12f, m3.onSurfaceVariant))
        return
    }

    cards.markRenderedMinute(env.nowMs)
    val overrides = cards.paramOverrides(instanceKey)
    val payload = evaluateDslCard(template, env, overrides)
    container.background = cardSurfaceBackground(surface, payload?.colors)
    val singleVisual =
        payload != null &&
            payload.blocks.size == 1 &&
            payload.footer.isEmpty() &&
            (payload.blocks[0] is CardBlock.Ring || payload.blocks[0] is CardBlock.Clock)
    val padH = ((if (singleVisual) 8 else if (compact) 14 else 16) * dp).toInt()
    val padV = ((if (singleVisual) 8 else if (compact || snug) 9 else 14) * dp).toInt()
    container.setPadding(padH, padV, padH, padV)

    if (payload != null) {
        val body =
            buildCardBody(
                payload,
                surface = surface,
                compact = compact,
                snug = snug,
                showSubtitle = !compact && !snug,
                onAction = { actionId, copyText ->
                    when {
                        actionId.isNotEmpty() -> cards.runCardAction(actionId)
                        copyText.isNotEmpty() -> cards.runCardAction("copy:$copyText")
                    }
                },
            )
        container.addView(body, LinearLayout.LayoutParams(-1, -1))
    }

    if (template.tapAction.isNotEmpty()) {
        val params = effectiveCardParams(template, overrides)
        val resolvedTap = resolveCardTokens(template.tapAction, env, params)
        if (resolvedTap.isNotEmpty()) {
            container.setOnClickListener { cards.runCardAction(resolvedTap) }
        }
    }
}

/**
 * Updates placed offline Vulcan Cards in place inside their existing [WidgetFrame]s (never calls `render()`, never
 * disturbs drags/resizes, and computes [LocalCardEnv] once per pass).
 */
fun MainActivity.refreshLocalCards(onlyRefresh: CardRefresh? = null, batteryIntent: Intent? = null) {
    val targets = items.filter { item ->
        item.isLocalCard && (onlyRefresh == null || cards.findCard(item.cls)?.refresh == onlyRefresh)
    }
    if (targets.isEmpty()) return
    val sources = targets.mapNotNull { cards.findCard(it.cls)?.rawSource }
    val env =
        cards.readLocalEnv(
            batteryIntent = batteryIntent,
            needsStorage = sources.any { it.contains("{storage.") },
            needsCalendar = sources.any { it.contains("{next_event.") || it.contains("{events.") },
            needsMedia = sources.any { it.contains("{media.") },
            needsAlarm = sources.any { it.contains("{alarm.") },
        )
    for (item in targets) {
        val frame = views[item] as? WidgetFrame ?: continue
        val container = frame.getChildAt(0) as? LinearLayout ?: continue
        bindLocalCardContainer(container, item, env)
    }
}

/** Auto-generated native M3 sheet for editing a placed Vulcan Card's declared `params` (zero WYSIWYG bloat). */
fun MainActivity.editLocalCardParams(item: Item) {
    val template = cards.findCard(item.cls) ?: return
    if (template.params.isEmpty()) return
    val instanceKey = item.shortcutId.ifEmpty { item.cls }
    val current = effectiveCardParams(template, cards.paramOverrides(instanceKey)).toMutableMap()
    val pad = (16 * dp).toInt()
    val body =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, (8 * dp).toInt())
        }
    val readers = ArrayList<() -> Unit>()

    for (p in template.params) {
        val value = current[p.key] ?: p.defaultValue
        when (p.type) {
            CardParamType.TOGGLE -> {
                val toggle = Toggle(this, value.equals("true", ignoreCase = true))
                body.addView(
                    listItem(null, p.label, null, trailing = toggle) {
                        toggle.checked = !toggle.checked
                        current[p.key] = toggle.checked.toString()
                    },
                )
            }
            CardParamType.TZ -> {
                val curPreset =
                    WORLD_TZ_PRESETS.firstOrNull { it.tzId == value || it.code.equals(value, true) }
                        ?: WORLD_TZ_PRESETS.first()
                var chosen = curPreset.tzId
                lateinit var row: View
                row =
                    listItem(null, p.label, curPreset.label) {
                        val labels = WORLD_TZ_PRESETS.map { it.label }.toTypedArray()
                        val idx = WORLD_TZ_PRESETS.indexOfFirst { it.tzId == chosen }.coerceAtLeast(0)
                        sheet()
                            .setTitle(p.label)
                            .setSingleChoiceItems(labels, idx) { d, which ->
                                d.dismiss()
                                val sel = WORLD_TZ_PRESETS[which]
                                chosen = sel.tzId
                                current[p.key] = chosen
                                (row as? LinearLayout)?.let {
                                    for (c in 0 until it.childCount) {
                                        val col = it.getChildAt(c) as? LinearLayout ?: continue
                                        if (col.childCount >= 2) {
                                            (col.getChildAt(1) as? android.widget.TextView)?.text = sel.label
                                        }
                                    }
                                }
                            }
                            .show()
                    }
                body.addView(row)
            }
            CardParamType.CHOICE -> {
                val opts = p.options.ifEmpty { listOf(value) }
                var chosen = value.ifEmpty { opts.first() }
                lateinit var row: View
                row =
                    listItem(null, p.label, chosen) {
                        val idx = opts.indexOf(chosen).coerceAtLeast(0)
                        sheet()
                            .setTitle(p.label)
                            .setSingleChoiceItems(opts.toTypedArray(), idx) { d, which ->
                                d.dismiss()
                                chosen = opts[which]
                                current[p.key] = chosen
                                (row as? LinearLayout)?.let {
                                    for (c in 0 until it.childCount) {
                                        val col = it.getChildAt(c) as? LinearLayout ?: continue
                                        if (col.childCount >= 2) {
                                            (col.getChildAt(1) as? android.widget.TextView)?.text = chosen
                                        }
                                    }
                                }
                            }
                            .show()
                    }
                body.addView(row)
            }
            CardParamType.TEXT,
            CardParamType.DATE,
            CardParamType.INT -> {
                body.addView(
                    text(p.label, 12f, m3.onSurfaceVariant, medium = true).apply {
                        setPadding((4 * dp).toInt(), (8 * dp).toInt(), 0, (4 * dp).toInt())
                    },
                )
                val edit =
                    EditText(this).apply {
                        setText(value)
                        setSingleLine()
                        setTextColor(m3.onSurface)
                        setHintTextColor(m3.onSurfaceVariant)
                        inputType =
                            when (p.type) {
                                CardParamType.INT -> InputType.TYPE_CLASS_NUMBER
                                else -> InputType.TYPE_CLASS_TEXT
                            }
                    }
                readers += {
                    val raw = edit.text.toString().trim()
                    current[p.key] =
                        if (p.type == CardParamType.INT) {
                            (raw.toIntOrNull()?.coerceIn(p.min, p.max) ?: p.defaultValue.toIntOrNull() ?: p.min)
                                .toString()
                        } else raw
                }
                body.addView(edit, LinearLayout.LayoutParams(-1, -2))
            }
        }
    }

    sheet()
        .setTitle(template.name)
        .setView(ScrollView(this).apply { addView(body) })
        .setPositiveButton(R.string.ok) { _, _ ->
            readers.forEach { it() }
            cards.saveParamOverrides(instanceKey, current)
            refreshLocalCards()
        }
        .setNegativeButton(R.string.cancel, null)
        .show()
}
