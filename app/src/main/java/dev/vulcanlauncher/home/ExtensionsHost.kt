package dev.vulcanlauncher.home

import android.Manifest
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.model.BreakerStatus
import dev.vulcanlauncher.model.CardPayload
import dev.vulcanlauncher.model.CircuitBreaker
import dev.vulcanlauncher.model.DecodeResult
import dev.vulcanlauncher.model.EXT_ACTION
import dev.vulcanlauncher.model.EXT_ACTIVATE
import dev.vulcanlauncher.model.EXT_DATA_KEY
import dev.vulcanlauncher.model.EXT_EXTRA_DARK
import dev.vulcanlauncher.model.EXT_EXTRA_HEIGHT_DP
import dev.vulcanlauncher.model.EXT_EXTRA_PREFIXED
import dev.vulcanlauncher.model.EXT_EXTRA_PROTOCOL
import dev.vulcanlauncher.model.EXT_EXTRA_SURFACE
import dev.vulcanlauncher.model.EXT_EXTRA_WIDTH_DP
import dev.vulcanlauncher.model.EXT_KEY_CHIP_TAPS
import dev.vulcanlauncher.model.EXT_KEY_ITEM_TAPS
import dev.vulcanlauncher.model.EXT_KEY_JSON
import dev.vulcanlauncher.model.EXT_KEY_ROW_TAPS
import dev.vulcanlauncher.model.EXT_KEY_TAP
import dev.vulcanlauncher.model.EXT_MAX_JSON_BYTES
import dev.vulcanlauncher.model.EXT_MAX_SUMMARY_CHARS
import dev.vulcanlauncher.model.EXT_MAX_TITLE_CHARS
import dev.vulcanlauncher.model.EXT_MAX_TOTAL_SEARCH_RESULTS
import dev.vulcanlauncher.model.EXT_META_AUTHORITY
import dev.vulcanlauncher.model.EXT_META_CAPABILITIES
import dev.vulcanlauncher.model.EXT_META_CARDS
import dev.vulcanlauncher.model.EXT_META_HAS_SETTINGS
import dev.vulcanlauncher.model.EXT_META_PROTOCOL
import dev.vulcanlauncher.model.EXT_META_SEARCH_PREFIX
import dev.vulcanlauncher.model.EXT_META_SUMMARY
import dev.vulcanlauncher.model.EXT_METHOD_ACTION
import dev.vulcanlauncher.model.EXT_METHOD_CARD
import dev.vulcanlauncher.model.EXT_METHOD_GLANCE
import dev.vulcanlauncher.model.EXT_METHOD_NOW_CARD
import dev.vulcanlauncher.model.EXT_METHOD_SEARCH
import dev.vulcanlauncher.model.EXT_NOTIFY_PATH
import dev.vulcanlauncher.model.EXT_PROTOCOL
import dev.vulcanlauncher.model.EXT_PUSH_MIN_INTERVAL_MS
import dev.vulcanlauncher.model.EXT_TIMEOUT_CARD_MS
import dev.vulcanlauncher.model.EXT_TIMEOUT_GLANCE_MS
import dev.vulcanlauncher.model.EXT_TIMEOUT_SEARCH_MS
import dev.vulcanlauncher.model.EXT_TIMEOUT_SEARCH_PREFIXED_MS
import dev.vulcanlauncher.model.ExtCap
import dev.vulcanlauncher.model.ExtMeta
import dev.vulcanlauncher.model.ExtPref
import dev.vulcanlauncher.model.combineCertDigests
import dev.vulcanlauncher.model.decodeCardJson
import dev.vulcanlauncher.model.decodeGlanceJson
import dev.vulcanlauncher.model.decodeSearchJson
import dev.vulcanlauncher.model.effectivePrefixOnly
import dev.vulcanlauncher.model.effectiveSearchPrefix
import dev.vulcanlauncher.model.extPrefsFromJson
import dev.vulcanlauncher.model.extPrefsToJson
import dev.vulcanlauncher.model.isCapEnabled
import dev.vulcanlauncher.model.matchSearchQueryDetailed
import dev.vulcanlauncher.model.parseCapabilities
import dev.vulcanlauncher.model.parseCardSpecs
import dev.vulcanlauncher.model.reconcileTrust
import dev.vulcanlauncher.model.sanitizePrefix
import dev.vulcanlauncher.model.sanitizeText
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** One cached extension card snapshot (shared between Home cards and Now page cards). */
data class CachedExtCard(
    val pkg: String,
    val cardId: String,
    val label: String,
    val payload: CardPayload,
    val dark: Boolean,
    val headerTap: PendingIntent?,
    val rowTaps: Map<Int, PendingIntent>,
    val chipTaps: Map<Int, PendingIntent>,
    val fromDiskCache: Boolean = false,
)

/** One drawer search hit returned by an extension, always carrying extension attribution. */
data class ExtSearchHit(
    val pkg: String,
    val extLabel: String,
    val viaPrefix: Boolean,
    val title: String,
    val subtitle: String,
    val value: String,
    val symbol: String,
    val run: () -> Unit,
)

/**
 * Process-scoped runtime holding separated orchestration vs Binder thread pools (eliminating pool self-deadlock),
 * per-(pkg, cap) circuit breaker, per-package Binder permits, and card caches. Holds ZERO references to any Activity so
 * dark-mode/rotation recreates never leak [MainActivity] or wipe healthy caches/circuit-breaker state.
 */
object ExtensionsRuntime {
    private fun daemonFactory(name: String) = ThreadFactory { r ->
        Thread(r, name).apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }

    /** Orchestration pool (discovery, disk preload, fan-out waiters) — never runs direct Binder calls. */
    val orchestratorPool: ThreadPoolExecutor =
        ThreadPoolExecutor(
                4,
                4,
                30L,
                TimeUnit.SECONDS,
                LinkedBlockingQueue(64),
                daemonFactory("vulcan-ext-orch"),
                ThreadPoolExecutor.DiscardPolicy(),
            )
            .apply { allowCoreThreadTimeOut(true) }

    /** Dedicated Binder IPC pool — tasks here never wait on other pool tasks, preventing self-deadlock. */
    val binderPool: ThreadPoolExecutor =
        ThreadPoolExecutor(
                4,
                4,
                30L,
                TimeUnit.SECONDS,
                ArrayBlockingQueue(32),
                daemonFactory("vulcan-ext-ipc"),
            )
            .apply { allowCoreThreadTimeOut(true) }

    fun executeOrch(task: Runnable) {
        runCatching { orchestratorPool.execute(task) }
    }

    val breaker = CircuitBreaker()

    /**
     * Per-package 1-permit semaphore so 1 hanging extension can never occupy more than 1 Binder thread, while quick
     * concurrent calls (e.g. Glance + Card on resume) wait briefly instead of silently dropping work.
     */
    val pkgPermits = ConcurrentHashMap<String, Semaphore>()

    /** In-flight keys `"pkg:method:cardId"` -> active flag; cleared reliably on completion OR pre-start cancel. */
    val inFlight = ConcurrentHashMap<String, Boolean>()

    /** Cached extension cards keyed by `"pkg:cardId"`. */
    val cardCache = ConcurrentHashMap<String, CachedExtCard>()

    /** Cached discovery list, invalidated on package changes or explicit Settings refresh. */
    @Volatile var discovered: List<ExtMeta>? = null

    /** Cached fast flag indicating whether any extension is enabled (avoids fragile substring checks). */
    @Volatile var anyEnabled: Boolean? = null

    /** Serializes reads/writes of `store.data["extensions"]` across worker and UI threads. */
    val prefsLock = Any()

    /** Serializes PackageManager extension discovery so concurrent cold-start tasks never run it in duplicate. */
    val discoveryLock = Any()

    /** Packages whose ContentObserver fired while home was paused; flushed on next `onResume`. */
    val dirtyPkgs = ConcurrentHashMap.newKeySet<String>()

    /** Disk cache directory for last-good card JSON so cold starts draw placed Home cards quickly off-UI-thread. */
    private fun cacheFile(app: Context, pkg: String, cardId: String): File {
        val dir = File(app.cacheDir, "ext-cards").apply { mkdirs() }
        val safePkg = pkg.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val safeId = cardId.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifEmpty { "default" }
        return File(dir, "${safePkg}__${safeId}.json")
    }

    fun writeDiskCard(app: Context, pkg: String, cardId: String, json: String) {
        runCatching { cacheFile(app, pkg, cardId).writeText(json, Charsets.UTF_8) }
    }

    fun readDiskCard(app: Context, pkg: String, cardId: String): String? = runCatching {
        cacheFile(app, pkg, cardId).takeIf { it.isFile && it.length() <= EXT_MAX_JSON_BYTES }?.readText()
    }
        .getOrNull()

    fun deleteDiskCard(app: Context, pkg: String, cardId: String) {
        runCatching { cacheFile(app, pkg, cardId).delete() }
    }

    fun deleteDiskCards(app: Context, pkg: String) {
        runCatching {
            val safePkg = pkg.replace(Regex("[^a-zA-Z0-9._-]"), "_") + "__"
            File(app.cacheDir, "ext-cards").listFiles { _, name -> name.startsWith(safePkg) }?.forEach { it.delete() }
        }
    }

    fun cardKey(pkg: String, cardId: String) = "$pkg:${cardId.ifEmpty { "default" }}"
}

/**
 * Activity-facing facade over [ExtensionsRuntime]: handles discovery, allow-list grants, signing-cert verification,
 * crash-isolated IPC, leading+trailing push observers, and safe tap execution. Home holds one as `extensions`.
 */
class ExtensionsHost(private val a: MainActivity) {
    private val app: Context
        get() = a.applicationContext

    private val mainHandler = Handler(Looper.getMainLooper())

    /** Active ContentObservers keyed by authority, plus per-package leading+trailing throttle state. */
    private val observers = HashMap<String, ContentObserver>()
    private val lastPushMs = HashMap<String, Long>()
    private val trailingPush = HashMap<String, Runnable>()

    @Volatile private var lastRefreshSweepMs = 0L

    init {
        // Re-verify package permissions and signing certificates whenever a fresh MainActivity starts,
        // catching updates that occurred while no LauncherApps callback was registered.
        ExtensionsRuntime.discovered = null
    }

    /** Zero-cost fast check: true only if at least one extension is enabled in prefs (0 PackageManager IPCs). */
    fun hasAnyEnabled(): Boolean {
        ExtensionsRuntime.anyEnabled?.let {
            return it
        }
        val computed =
            synchronized(ExtensionsRuntime.prefsLock) {
                extPrefsFromJson(a.store.data.getString(EXT_DATA_KEY, null)).values.any { it.enabled }
            }
        ExtensionsRuntime.anyEnabled = computed
        return computed
    }

    /** Non-blocking memory-only snapshot of discovered extensions (safe on the UI thread; never calls PM). */
    fun installedCached(): List<ExtMeta>? = ExtensionsRuntime.discovered

    fun invalidateDiscovery() {
        ExtensionsRuntime.discovered = null
        mainHandler.post { if (!a.isDestroyed && hasAnyEnabled()) syncObserversAsync(refreshUiAfter = true) }
    }

    /**
     * Discovers installed extensions deterministically (sorted by component name), verifying provider ownership. Must
     * be called off the UI thread during normal home operation.
     */
    fun installed(fresh: Boolean = false): List<ExtMeta> =
        synchronized(ExtensionsRuntime.discoveryLock) {
            if (!fresh) {
                ExtensionsRuntime.discovered?.let {
                    return@synchronized it
                }
            }
            val pm = app.packageManager
            val found = LinkedHashMap<String, ExtMeta>()
            val queryResult = runCatching {
                pm.queryIntentActivities(Intent(EXT_ACTION), PackageManager.GET_META_DATA)
            }
            if (queryResult.isFailure) {
                // Fail closed without wiping persisted grants/caches on a transient PackageManager error.
                return@synchronized ExtensionsRuntime.discovered ?: emptyList()
            }
            val resolves =
                queryResult
                    .getOrDefault(emptyList())
                    .sortedWith(
                        compareBy({ it.activityInfo?.packageName.orEmpty() }, { it.activityInfo?.name.orEmpty() }),
                    )
            for (ri in resolves) {
                val ai = ri.activityInfo ?: continue
                val pkg = ai.packageName ?: continue
                if (pkg == app.packageName || pkg in found) continue
                val meta = ai.metaData ?: continue
                if (meta.getInt(EXT_META_PROTOCOL, 0) != EXT_PROTOCOL) continue
                val authority = meta.getString(EXT_META_AUTHORITY)?.trim().orEmpty()
                if (authority.isEmpty()) continue
                val pi = runCatching { pm.resolveContentProvider(authority, 0) }.getOrNull() ?: continue
                if (pi.packageName != pkg || !pi.exported || !pi.enabled || !pi.applicationInfo.enabled) continue
                val caps = parseCapabilities(meta.getString(EXT_META_CAPABILITIES))
                if (caps.isEmpty()) continue
                val cert = signingCertSha256(pm, pkg)
                if (cert.isEmpty()) continue
                val label =
                    sanitizeText(ri.loadLabel(pm)?.toString(), EXT_MAX_TITLE_CHARS).ifEmpty {
                        sanitizeText(pkg.substringAfterLast('.'), EXT_MAX_TITLE_CHARS)
                    }
                val summary = sanitizeText(meta.getString(EXT_META_SUMMARY), EXT_MAX_SUMMARY_CHARS)
                val prefix = sanitizePrefix(meta.getString(EXT_META_SEARCH_PREFIX))
                val hasSettings = meta.getBoolean(EXT_META_HAS_SETTINGS, true)
                val hasInternet = packageHasInternet(pm, pkg)
                val cards =
                    if (ExtCap.CARD in caps) parseCardSpecs(meta.getString(EXT_META_CARDS), label) else emptyList()
                found[pkg] =
                    ExtMeta(
                        pkg = pkg,
                        activity = ai.name,
                        label = label,
                        summary = summary,
                        authority = authority,
                        caps = caps,
                        defaultPrefix = prefix,
                        hasSettings = hasSettings,
                        hasInternet = hasInternet,
                        certSha256 = cert,
                        cards = cards,
                    )
            }
            val list = found.values.sortedBy { it.label.lowercase() }
            ExtensionsRuntime.discovered = list
            reconcileAndPrune(list)
            list
        }

    /**
     * Effective INTERNET permission check: verifies the package exists (failing closed to `true` on error) and uses
     * `PackageManager.checkPermission` so `sharedUserId` internet grants are caught too.
     */
    private fun packageHasInternet(pm: PackageManager, pkg: String): Boolean {
        val exists = runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION") pm.getPackageInfo(pkg, 0)
            }
        }
            .isSuccess
        if (!exists) return true
        return pm.checkPermission(Manifest.permission.INTERNET, pkg) == PackageManager.PERMISSION_GRANTED
    }

    /** Deterministic 64-char SHA-256 certificate pin (branches API 28+ vs 26–27; handles multi-signer/v3 rotation). */
    private fun signingCertSha256(pm: PackageManager, pkg: String): String = runCatching {
        val sigBytes: List<ByteArray> =
            if (Build.VERSION.SDK_INT >= 28) {
                val info =
                    if (Build.VERSION.SDK_INT >= 33) {
                        pm.getPackageInfo(
                            pkg,
                            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                        )
                    } else {
                        @Suppress("DEPRECATION") pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                    }
                val si = info.signingInfo ?: return ""
                val signers = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
                signers?.map { it.toByteArray() }.orEmpty()
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures?.map { it.toByteArray() }.orEmpty()
            }
        if (sigBytes.isEmpty()) return ""
        val md = MessageDigest.getInstance("SHA-256")
        val digests = sigBytes.map { bytes -> md.digest(bytes).joinToString("") { "%02x".format(it) } }
        combineCertDigests(digests)
    }
        .getOrDefault("")

    fun allPrefs(): Map<String, ExtPref> =
        synchronized(ExtensionsRuntime.prefsLock) { extPrefsFromJson(a.store.data.getString(EXT_DATA_KEY, null)) }

    fun pref(pkg: String): ExtPref = allPrefs()[pkg] ?: ExtPref()

    private fun updatePrefs(edit: (MutableMap<String, ExtPref>) -> Boolean) {
        synchronized(ExtensionsRuntime.prefsLock) {
            val prefs = extPrefsFromJson(a.store.data.getString(EXT_DATA_KEY, null)).toMutableMap()
            if (edit(prefs)) {
                ExtensionsRuntime.anyEnabled = prefs.values.any { it.enabled }
                a.store.data.edit().putString(EXT_DATA_KEY, extPrefsToJson(prefs)).apply()
            }
        }
    }

    /** Reconciles cert pin + network trust for installed extensions and prunes grants for uninstalled packages. */
    private fun reconcileAndPrune(list: List<ExtMeta>) {
        val byPkg = list.associateBy { it.pkg }
        updatePrefs { prefs ->
            var dirty = false
            val gone = prefs.keys.filter { it !in byPkg }
            for (pkg in gone) {
                prefs.remove(pkg)
                ExtensionsRuntime.cardCache.keys.removeAll { it.startsWith("$pkg:") }
                ExtensionsRuntime.deleteDiskCards(app, pkg)
                ExtensionsRuntime.breaker.reset(pkg)
                dirty = true
            }
            for (ext in list) {
                val cur = prefs[ext.pkg] ?: continue
                val (updated, revoked) = reconcileTrust(ext, cur)
                if (revoked != null) {
                    prefs[ext.pkg] = updated
                    ExtensionsRuntime.cardCache.keys.removeAll { it.startsWith("${ext.pkg}:") }
                    ExtensionsRuntime.deleteDiskCards(app, ext.pkg)
                    dirty = true
                }
            }
            dirty
        }
    }

    fun breakerStatus(pkg: String): BreakerStatus = ExtensionsRuntime.breaker.worstStatus(pkg)

    fun breakerStatus(pkg: String, cap: ExtCap): BreakerStatus = ExtensionsRuntime.breaker.status(pkg, cap)

    fun setEnabled(ext: ExtMeta, enabled: Boolean) {
        updatePrefs { prefs ->
            val prev = prefs[ext.pkg] ?: ExtPref()
            val certChanged = prev.revokedReason == dev.vulcanlauncher.model.EXT_REVOKE_CERT
            prefs[ext.pkg] =
                prev.copy(
                    enabled = enabled,
                    // Allow-list: grant only the capabilities currently declared; reset old grants on signer change.
                    grantedCaps =
                        if (enabled) {
                            if (certChanged) ext.caps else prev.grantedCaps.ifEmpty { ext.caps }
                        } else prev.grantedCaps,
                    trustedInternet = if (enabled) ext.hasInternet else prev.trustedInternet,
                    certSha256 = if (enabled) ext.certSha256 else prev.certSha256,
                    revokedReason = if (enabled) "" else prev.revokedReason,
                    allowAllQueries = if (ext.hasInternet || (enabled && certChanged)) false else prev.allowAllQueries,
                )
            true
        }
        if (enabled) {
            ExtensionsRuntime.breaker.reset(ext.pkg)
            if (ExtCap.CARD in ext.caps) refreshCards(force = true) { a.refreshHomeExtCards(ext.pkg) }
        } else {
            ExtensionsRuntime.cardCache.keys.removeAll { it.startsWith("${ext.pkg}:") }
            ExtensionsRuntime.deleteDiskCards(app, ext.pkg)
        }
        if (ExtCap.GLANCE in ext.caps) a.glance.update()
        if (ExtCap.CARD in ext.caps) {
            a.nowAhead.prepare()
            a.refreshHomeExtCards(ext.pkg)
        }
        syncObserversAsync()
    }

    fun setCapEnabled(ext: ExtMeta, cap: ExtCap, enabled: Boolean) {
        updatePrefs { prefs ->
            val prev = prefs[ext.pkg] ?: ExtPref()
            val nextGranted = if (enabled) prev.grantedCaps + cap else prev.grantedCaps - cap
            prefs[ext.pkg] = prev.copy(grantedCaps = nextGranted)
            true
        }
        if (cap == ExtCap.CARD) {
            if (enabled) refreshCards(force = true, onlyPkg = ext.pkg) { a.refreshHomeExtCards(ext.pkg) }
            else {
                ExtensionsRuntime.cardCache.keys.removeAll { it.startsWith("${ext.pkg}:") }
                ExtensionsRuntime.deleteDiskCards(app, ext.pkg)
            }
            a.nowAhead.prepare()
            a.refreshHomeExtCards(ext.pkg)
        }
        if (cap == ExtCap.GLANCE) a.glance.update()
        syncObserversAsync()
    }

    fun setAllowAllQueries(ext: ExtMeta, allow: Boolean) {
        if (ext.hasInternet) return // networked extensions are always prefix-only
        updatePrefs { prefs ->
            val prev = prefs[ext.pkg] ?: ExtPref()
            prefs[ext.pkg] = prev.copy(allowAllQueries = allow)
            true
        }
    }

    fun setSearchPrefix(pkg: String, rawPrefix: String) {
        updatePrefs { prefs ->
            val prev = prefs[pkg] ?: ExtPref()
            prefs[pkg] = prev.copy(searchPrefix = sanitizePrefix(rawPrefix))
            true
        }
    }

    fun retry(ext: ExtMeta) {
        ExtensionsRuntime.breaker.reset(ext.pkg)
        if (ExtCap.GLANCE in ext.caps) a.glance.update()
        if (ExtCap.CARD in ext.caps) {
            refreshCards(force = true, onlyPkg = ext.pkg) {
                a.nowAhead.prepare()
                a.refreshHomeExtCards(ext.pkg)
            }
        }
    }

    /** Opens an extension's own configuration activity, strictly scoped to its declared component. */
    fun openSettings(ext: ExtMeta, cardId: String = ""): Boolean {
        if (!ext.hasSettings) return false
        return runCatching {
            val intent =
                Intent(EXT_ACTION).setClassName(ext.pkg, ext.activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
                    if (cardId.isNotEmpty()) putExtra("vulcan.card_id", cardId)
                }
            if (Build.VERSION.SDK_INT >= 34) {
                val opts = ActivityOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
                a.startActivity(intent, opts)
            } else {
                a.startActivity(intent)
            }
        }
            .isSuccess
    }

    /**
     * Warms extension discovery and disk-cached cards strictly off the UI thread so cold starts never block `render()`,
     * then invokes [onReady] on the main thread if anything became available.
     */
    fun preloadColdStartAsync(extraCards: List<Triple<String, String, Triple<Int, Int, String>>>, onReady: () -> Unit) {
        if (!hasAnyEnabled()) return
        val dark = a.night
        ExtensionsRuntime.executeOrch {
            val enabled = enabledFor(ExtCap.CARD)
            val byPkg = enabled.associate { it.first.pkg to it.first }
            val nowMs = System.currentTimeMillis()
            var loadedAny = false
            val pairs = LinkedHashSet<Pair<String, String>>()
            for ((ext, _) in enabled) {
                pairs += ext.pkg to (ext.cards.firstOrNull()?.id ?: "default")
            }
            for ((pkg, cardId, _) in extraCards) {
                if (pkg in byPkg) pairs += pkg to cardId.ifEmpty { "default" }
            }
            for ((pkg, cardId) in pairs) {
                val key = ExtensionsRuntime.cardKey(pkg, cardId)
                if (ExtensionsRuntime.cardCache.containsKey(key)) continue
                val diskJson = ExtensionsRuntime.readDiskCard(app, pkg, cardId) ?: continue
                val label = byPkg[pkg]?.label ?: pkg.substringAfterLast('.')
                val decoded = decodeCardJson(diskJson, label, nowMs, allowExpired = true)
                val payload = (decoded as? DecodeResult.Ok)?.value ?: continue
                ExtensionsRuntime.cardCache[key] =
                    CachedExtCard(
                        pkg,
                        cardId,
                        label,
                        payload,
                        dark,
                        null,
                        emptyMap(),
                        emptyMap(),
                        fromDiskCache = true,
                    )
                loadedAny = true
            }
            if (loadedAny || enabled.isNotEmpty() || extraCards.isNotEmpty()) {
                mainHandler.post { if (!a.isDestroyed) onReady() }
            }
        }
    }

    /**
     * Called from MainActivity.onResume(): consolidates observer sync, disk preload, and card refreshes into 1 pass.
     */
    fun onHomeResumed() {
        if (!hasAnyEnabled()) return
        val extra = a.placedExtCardSpecs()
        syncObserversAsync()
        if (ExtensionsRuntime.discovered == null) {
            preloadColdStartAsync(extra) { a.refreshHomeExtCards() }
        }
        val dirty = ExtensionsRuntime.dirtyPkgs.toList().also { ExtensionsRuntime.dirtyPkgs.clear() }
        if (dirty.isNotEmpty()) {
            a.glance.update()
            for (pkg in dirty) {
                refreshCards(force = true, onlyPkg = pkg, extraCards = extra) {
                    if (a.overlay?.kind != OverlayKind.NOW) a.nowAhead.prepare()
                    a.refreshHomeExtCards(pkg)
                }
            }
        } else if (extra.isNotEmpty()) {
            refreshCards(force = false, extraCards = extra) {
                if (a.overlay?.kind != OverlayKind.NOW) a.nowAhead.prepare()
                a.refreshHomeExtCards()
            }
        }
    }

    /** Registers rate-limited per-extension ContentObservers off the main thread so cold start pays 0 ms. */
    fun syncObserversAsync(refreshUiAfter: Boolean = false) {
        if (!hasAnyEnabled()) {
            mainHandler.post { destroy() }
            return
        }
        ExtensionsRuntime.executeOrch {
            val wanted =
                installed()
                    .filter { ext ->
                        val p = pref(ext.pkg)
                        isCapEnabled(ext, p, ExtCap.GLANCE) || isCapEnabled(ext, p, ExtCap.CARD)
                    }
                    .associateBy { it.authority }
            mainHandler.post {
                if (a.isDestroyed) return@post
                val toRemove = observers.keys.filter { it !in wanted }
                for (auth in toRemove) {
                    observers.remove(auth)?.let { runCatching { app.contentResolver.unregisterContentObserver(it) } }
                }
                for ((auth, ext) in wanted) {
                    if (auth in observers) continue
                    val obs =
                        object : ContentObserver(mainHandler) {
                            override fun onChange(selfChange: Boolean) {
                                if (a.isDestroyed) return
                                if (!a.resumed) {
                                    ExtensionsRuntime.dirtyPkgs.add(ext.pkg)
                                    return
                                }
                                schedulePushRefresh(ext)
                            }
                        }
                    val uri = Uri.parse("content://$auth/$EXT_NOTIFY_PATH")
                    runCatching {
                        app.contentResolver.registerContentObserver(uri, true, obs)
                        observers[auth] = obs
                    }
                }
                if (refreshUiAfter) {
                    a.refreshHomeExtCards()
                    a.glance.update()
                }
            }
        }
    }

    /** Leading + trailing 30 s throttle per package so third-party apps can never hammer Home updates. */
    private fun schedulePushRefresh(ext: ExtMeta) {
        val now = SystemClock.uptimeMillis()
        val prev = lastPushMs[ext.pkg] ?: 0L
        val elapsed = now - prev
        fun runNow() {
            trailingPush.remove(ext.pkg)
            lastPushMs[ext.pkg] = SystemClock.uptimeMillis()
            val p = pref(ext.pkg)
            if (isCapEnabled(ext, p, ExtCap.GLANCE)) a.glance.update()
            if (isCapEnabled(ext, p, ExtCap.CARD)) {
                refreshCards(force = true, onlyPkg = ext.pkg) {
                    if (a.overlay?.kind != OverlayKind.NOW) a.nowAhead.prepare()
                    a.refreshHomeExtCards(ext.pkg)
                }
            }
        }
        if (elapsed >= EXT_PUSH_MIN_INTERVAL_MS) {
            trailingPush.remove(ext.pkg)?.let(mainHandler::removeCallbacks)
            runNow()
        } else if (ext.pkg !in trailingPush) {
            val r = Runnable { if (!a.isDestroyed && a.resumed) runNow() else ExtensionsRuntime.dirtyPkgs.add(ext.pkg) }
            trailingPush[ext.pkg] = r
            mainHandler.postDelayed(r, EXT_PUSH_MIN_INTERVAL_MS - elapsed)
        }
    }

    fun destroy() {
        for (obs in observers.values) runCatching { app.contentResolver.unregisterContentObserver(obs) }
        observers.clear()
        for (r in trailingPush.values) mainHandler.removeCallbacks(r)
        trailingPush.clear()
    }

    /** Returns enabled extensions that have [cap] in their allow-list and pass trust checks (worker-thread use). */
    private fun enabledFor(cap: ExtCap): List<Pair<ExtMeta, ExtPref>> {
        if (!hasAnyEnabled()) return emptyList()
        val list = installed()
        val prefs = allPrefs()
        return list.mapNotNull { ext ->
            val p = prefs[ext.pkg] ?: return@mapNotNull null
            if (!isCapEnabled(ext, p, cap)) return@mapNotNull null
            ext to p
        }
    }

    /** Memory-only variant of [enabledFor] safe to call on the UI thread (zero PackageManager IPC). */
    private fun enabledForCached(cap: ExtCap): List<Pair<ExtMeta, ExtPref>> {
        if (!hasAnyEnabled()) return emptyList()
        val list = installedCached() ?: return emptyList()
        val prefs = allPrefs()
        return list.mapNotNull { ext ->
            val p = prefs[ext.pkg] ?: return@mapNotNull null
            if (!isCapEnabled(ext, p, cap)) return@mapNotNull null
            ext to p
        }
    }

    /** All placeable cards offered by currently discovered enabled extensions (0 ms UI-thread read). */
    fun placeableCards(): List<Pair<ExtMeta, dev.vulcanlauncher.model.ExtCardSpec>> =
        enabledForCached(ExtCap.CARD).flatMap { (ext, _) -> ext.cards.map { ext to it } }

    /** Queries enabled Glance extensions off the UI thread; returns first non-empty, non-expired status. */
    fun fetchGlance(): Pair<String, (() -> Unit)?>? {
        val nowMs = System.currentTimeMillis()
        for ((ext, _) in enabledFor(ExtCap.GLANCE)) {
            val extras =
                Bundle().apply {
                    putInt(EXT_EXTRA_PROTOCOL, EXT_PROTOCOL)
                    putBoolean(EXT_EXTRA_DARK, a.night)
                }
            val outcome = callProvider(ext, ExtCap.GLANCE, EXT_METHOD_GLANCE, null, extras, EXT_TIMEOUT_GLANCE_MS)
            val res = (outcome as? CallOutcome.Ok)?.bundle ?: continue
            when (val decoded = decodeGlanceJson(res.getString(EXT_KEY_JSON), nowMs)) {
                is DecodeResult.Invalid ->
                    ExtensionsRuntime.breaker.recordFailure(
                        ext.pkg,
                        ExtCap.GLANCE,
                        decoded.reason,
                        SystemClock.uptimeMillis(),
                    )
                is DecodeResult.Ok -> {
                    ExtensionsRuntime.breaker.recordSuccess(ext.pkg, ExtCap.GLANCE)
                    val payload = decoded.value ?: continue
                    val tap = safePendingIntent(res, EXT_KEY_TAP, ext.pkg)
                    val onClick: (() -> Unit)? =
                        when {
                            tap != null -> ({ runTap(ext.pkg, tap, "", "") })
                            ext.hasSettings -> ({ openSettings(ext) })
                            else -> null
                        }
                    return payload.text to onClick
                }
            }
        }
        return null
    }

    /** Instant, strictly memory-only snapshot of one cached card (zero disk or PackageManager I/O on UI thread). */
    fun cachedCard(pkg: String, cardId: String, allowExpired: Boolean = true): CachedExtCard? {
        val id = cardId.ifEmpty { "default" }
        val key = ExtensionsRuntime.cardKey(pkg, id)
        val nowMs = System.currentTimeMillis()
        val c = ExtensionsRuntime.cardCache[key] ?: return null
        // Never mutate/evict expired entries here: placed Home cards intentionally keep expired snapshots dimmed with
        // a "Stale" badge when offline, while Now cards filter them out via allowExpired = false.
        if (!allowExpired && c.payload.expiresAt > 0L && c.payload.expiresAt <= nowMs) return null
        return c
    }

    /** Instant, strictly memory-only snapshot of Now page cards (zero PM IPC or disk reads on UI thread). */
    fun cachedNowCards(): List<CachedExtCard> {
        val enabled = enabledForCached(ExtCap.CARD)
        val out = ArrayList<CachedExtCard>(enabled.size)
        for ((ext, _) in enabled) {
            val primaryId = ext.cards.firstOrNull()?.id ?: "default"
            cachedCard(ext.pkg, primaryId, allowExpired = false)?.let(out::add)
        }
        return out
    }

    /**
     * Fans out async card refreshes across [ExtensionsRuntime.orchestratorPool] → [ExtensionsRuntime.binderPool] for
     * every distinct `(pkg, cardId)` needed by Now page and placed Home cards. Always refreshes PendingIntents even
     * when payload text is unchanged.
     */
    fun refreshCards(
        force: Boolean = false,
        onlyPkg: String? = null,
        extraCards: List<Triple<String, String, Triple<Int, Int, String>>>? = null,
        onChanged: () -> Unit = {},
    ) {
        if (!hasAnyEnabled()) return
        val uptime = SystemClock.uptimeMillis()
        if (!force && onlyPkg == null && uptime - lastRefreshSweepMs < 5_000L) return
        if (onlyPkg == null) lastRefreshSweepMs = uptime
        val specs = extraCards ?: a.placedExtCardSpecs()
        val dark = a.night
        ExtensionsRuntime.executeOrch {
            val enabled = enabledFor(ExtCap.CARD).filter { onlyPkg == null || it.first.pkg == onlyPkg }
            if (enabled.isEmpty()) return@executeOrch
            val byPkg = enabled.associate { it.first.pkg to it.first }
            // Deduplicate distinct (pkg, cardId) pairs across Now + placed Home cards (Home card geometry wins when
            // placed so Home tiles receive exact cell dimensions).
            val targets = LinkedHashMap<String, Triple<ExtMeta, String, Triple<Int, Int, String>>>()
            for ((ext, _) in enabled) {
                val primaryId = ext.cards.firstOrNull()?.id ?: "default"
                targets[ExtensionsRuntime.cardKey(ext.pkg, primaryId)] =
                    Triple(ext, primaryId, Triple(360, 220, "card"))
            }
            for ((pkg, cardId, spec) in specs) {
                val ext = byPkg[pkg] ?: continue
                val id = cardId.ifEmpty { ext.cards.firstOrNull()?.id ?: "default" }
                targets[ExtensionsRuntime.cardKey(pkg, id)] = Triple(ext, id, spec)
            }
            val byPackage = targets.values.groupBy { it.first.pkg }
            for ((_, pkgTargets) in byPackage) {
                ExtensionsRuntime.executeOrch {
                    var anyChanged = false
                    for ((ext, cardId, geom) in pkgTargets) {
                        if (fetchOneCard(ext, cardId, dark, geom.first, geom.second, geom.third)) anyChanged = true
                    }
                    if (anyChanged) mainHandler.post { if (!a.isDestroyed) onChanged() }
                }
            }
        }
    }

    /** Refreshes a single `(ext, cardId)` card; returns true if the visible payload, theme, or tap bindings changed. */
    private fun fetchOneCard(
        ext: ExtMeta,
        cardId: String,
        dark: Boolean,
        widthDp: Int,
        heightDp: Int,
        surface: String,
    ): Boolean {
        val extras =
            Bundle().apply {
                putInt(EXT_EXTRA_PROTOCOL, EXT_PROTOCOL)
                putBoolean(EXT_EXTRA_DARK, dark)
                putInt(EXT_EXTRA_WIDTH_DP, widthDp)
                putInt(EXT_EXTRA_HEIGHT_DP, heightDp)
                putString(EXT_EXTRA_SURFACE, surface)
            }
        val primaryId = ext.cards.firstOrNull()?.id ?: "default"
        val res =
            when (
                val first =
                    callProvider(
                        ext,
                        ExtCap.CARD,
                        EXT_METHOD_CARD,
                        cardId,
                        extras,
                        EXT_TIMEOUT_CARD_MS,
                        recordEmptyAsFailure = false,
                    )
            ) {
                is CallOutcome.Ok -> first.bundle
                // Only fall back to legacy `now_card` on an explicit null reply for the primary card (never on
                // in-flight/semaphore Skipped or secondary multi-card IDs), and never penalize card-only extensions.
                CallOutcome.NullReply ->
                    if (cardId == primaryId || cardId == "default") {
                        (callProvider(
                                ext,
                                ExtCap.CARD,
                                EXT_METHOD_NOW_CARD,
                                null,
                                extras,
                                EXT_TIMEOUT_CARD_MS,
                                recordEmptyAsFailure = false,
                            )
                                as? CallOutcome.Ok)
                            ?.bundle ?: return false
                    } else return false
                CallOutcome.Skipped,
                CallOutcome.Failed -> return false
            }
        val json = res.getString(EXT_KEY_JSON)
        val nowMs = System.currentTimeMillis()
        // Decode with allowExpired = true so an offline extension returning its last expired snapshot keeps the card
        // visible (dimmed with "Stale") instead of deleting cache and reverting to "Loading…".
        return when (val decoded = decodeCardJson(json, ext.label, nowMs, allowExpired = true)) {
            is DecodeResult.Invalid -> {
                ExtensionsRuntime.breaker.recordFailure(
                    ext.pkg,
                    ExtCap.CARD,
                    decoded.reason,
                    SystemClock.uptimeMillis(),
                )
                false
            }
            is DecodeResult.Ok -> {
                ExtensionsRuntime.breaker.recordSuccess(ext.pkg, ExtCap.CARD)
                val key = ExtensionsRuntime.cardKey(ext.pkg, cardId)
                val prev = ExtensionsRuntime.cardCache[key]
                val payload = decoded.value
                if (payload == null) {
                    ExtensionsRuntime.deleteDiskCard(app, ext.pkg, cardId)
                    if (prev != null) {
                        ExtensionsRuntime.cardCache.remove(key)
                        true
                    } else false
                } else {
                    val headerTap = safePendingIntent(res, EXT_KEY_TAP, ext.pkg)
                    val rowTaps = extractIndexedTaps(res, EXT_KEY_ROW_TAPS, ext.pkg, payload.rowSourceIndices())
                    val chipTaps = extractIndexedTaps(res, EXT_KEY_CHIP_TAPS, ext.pkg, payload.chipSourceIndices())
                    val next =
                        CachedExtCard(
                            ext.pkg,
                            cardId,
                            ext.label,
                            payload,
                            dark,
                            headerTap,
                            rowTaps,
                            chipTaps,
                            fromDiskCache = false,
                        )
                    ExtensionsRuntime.cardCache[key] = next
                    if (json != null) ExtensionsRuntime.writeDiskCard(app, ext.pkg, cardId, json)
                    prev == null ||
                        prev.fromDiskCache ||
                        prev.payload != next.payload ||
                        prev.dark != next.dark ||
                        prev.headerTap != next.headerTap ||
                        prev.rowTaps != next.rowTaps ||
                        prev.chipTaps != next.chipTaps
                }
            }
        }
    }

    /**
     * Runs enabled Search extensions matching [rawQuery] off the UI thread. All extensions are prefix-only by default;
     * extensions with INTERNET are strictly prefix-only. Prefixed queries get [EXT_TIMEOUT_SEARCH_PREFIXED_MS].
     */
    internal fun search(rawQuery: String): List<ExtSearchHit> {
        val enabled = enabledFor(ExtCap.SEARCH)
        if (enabled.isEmpty()) return emptyList()
        val out = ArrayList<ExtSearchHit>()
        for ((ext, pref) in enabled) {
            if (out.size >= EXT_MAX_TOTAL_SEARCH_RESULTS) break
            val prefixOnly = effectivePrefixOnly(ext, pref)
            val prefix = effectiveSearchPrefix(ext, pref)
            val match = matchSearchQueryDetailed(rawQuery, prefix, prefixOnly) ?: continue
            val extras =
                Bundle().apply {
                    putInt(EXT_EXTRA_PROTOCOL, EXT_PROTOCOL)
                    putBoolean(EXT_EXTRA_PREFIXED, match.viaPrefix)
                }
            val timeout = if (match.viaPrefix) EXT_TIMEOUT_SEARCH_PREFIXED_MS else EXT_TIMEOUT_SEARCH_MS
            val outcome = callProvider(ext, ExtCap.SEARCH, EXT_METHOD_SEARCH, match.query, extras, timeout)
            val res = (outcome as? CallOutcome.Ok)?.bundle ?: continue
            when (val decoded = decodeSearchJson(res.getString(EXT_KEY_JSON))) {
                is DecodeResult.Invalid ->
                    ExtensionsRuntime.breaker.recordFailure(
                        ext.pkg,
                        ExtCap.SEARCH,
                        decoded.reason,
                        SystemClock.uptimeMillis(),
                    )
                is DecodeResult.Ok -> {
                    ExtensionsRuntime.breaker.recordSuccess(ext.pkg, ExtCap.SEARCH)
                    val items = decoded.value
                    if (items.isEmpty()) continue
                    val taps = extractIndexedTaps(res, EXT_KEY_ITEM_TAPS, ext.pkg, items.map { it.sourceIndex })
                    for (item in items) {
                        if (out.size >= EXT_MAX_TOTAL_SEARCH_RESULTS) break
                        val pi = taps[item.sourceIndex]
                        out +=
                            ExtSearchHit(
                                pkg = ext.pkg,
                                extLabel = ext.label,
                                viaPrefix = match.viaPrefix,
                                title = item.title,
                                subtitle = item.subtitle,
                                value = item.value,
                                symbol = item.symbol ?: "sparkle",
                            ) {
                                runTap(ext.pkg, pi, item.actionId, item.copyText)
                            }
                    }
                }
            }
        }
        return out
    }

    /**
     * Executes an inline action via Binder-authenticated `ContentProvider.call("action", actionId)` off the UI thread.
     */
    fun runInlineAction(extPkg: String, actionId: String, onDone: () -> Unit = {}) {
        if (actionId.isEmpty()) return
        ExtensionsRuntime.executeOrch {
            val ext = installed().firstOrNull { it.pkg == extPkg } ?: return@executeOrch
            val p = pref(extPkg)
            if (!isCapEnabled(ext, p, ExtCap.CARD)) return@executeOrch
            val extras = Bundle().apply { putInt(EXT_EXTRA_PROTOCOL, EXT_PROTOCOL) }
            val outcome =
                callProvider(
                    ext,
                    ExtCap.CARD,
                    EXT_METHOD_ACTION,
                    actionId,
                    extras,
                    EXT_TIMEOUT_GLANCE_MS,
                    recordEmptyAsFailure = false,
                )
            if (outcome is CallOutcome.Ok || outcome is CallOutcome.NullReply) {
                ExtensionsRuntime.breaker.recordSuccess(ext.pkg, ExtCap.CARD)
            }
            mainHandler.post {
                if (!a.isDestroyed) {
                    if (isCapEnabled(ext, p, ExtCap.GLANCE)) a.glance.update()
                    refreshCards(force = true, onlyPkg = ext.pkg, extraCards = a.placedExtCardSpecs()) {
                        onDone()
                        a.refreshHomeExtCards(ext.pkg)
                    }
                }
            }
        }
    }

    /** Executes an extension tap safely: inline action, verified PendingIntent, package-scoped navigation, or copy. */
    fun runTap(
        extPkg: String,
        pi: PendingIntent?,
        actionId: String,
        copyText: String,
        inline: Boolean = false,
        onInlineRefresh: () -> Unit = {},
    ) {
        if (inline && actionId.isNotEmpty()) {
            runInlineAction(extPkg, actionId, onInlineRefresh)
            return
        }
        if (pi != null && pi.creatorPackage == extPkg) {
            runCatching { pi.sendAllowed() }.onFailure { a.toast(R.string.cant_open, extPkg) }
            return
        }
        if (actionId.isNotEmpty()) {
            runCatching {
                val intent =
                    Intent(EXT_ACTIVATE)
                        .setPackage(extPkg)
                        .putExtra("id", actionId)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (Build.VERSION.SDK_INT >= 34) {
                    a.startActivity(intent, ActivityOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
                } else {
                    a.startActivity(intent)
                }
            }
                .onFailure { a.toast(R.string.cant_open, extPkg) }
            return
        }
        if (copyText.isNotEmpty()) {
            app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(copyText, copyText))
            if (Build.VERSION.SDK_INT < 33) a.toast(R.string.copied)
        }
    }

    private sealed class CallOutcome {
        data class Ok(val bundle: Bundle) : CallOutcome()

        data object NullReply : CallOutcome()

        data object Skipped : CallOutcome()

        data object Failed : CallOutcome()
    }

    /**
     * Crash-isolated, timeout-bounded, hung-thread-capped ContentProvider call on [ExtensionsRuntime.binderPool].
     * - Runs strictly on `binderPool` (separate from `orchestratorPool` so waiters can never deadlock).
     * - Uses a per-package 1-permit Semaphore with short wait so concurrent Glance + Card resume calls serialize
     *   cleanly without dropping work, while a hung package still occupies at most 1 Binder thread.
     * - Sets `reply.classLoader` before unparceling any Bundle key.
     * - Clears `inFlight` and releases the permit reliably on completion OR pre-start cancellation.
     */
    private fun callProvider(
        ext: ExtMeta,
        cap: ExtCap,
        method: String,
        arg: String?,
        extras: Bundle,
        timeoutMs: Long,
        recordEmptyAsFailure: Boolean = true,
    ): CallOutcome {
        val nowUptime = SystemClock.uptimeMillis()
        if (!ExtensionsRuntime.breaker.allow(ext.pkg, cap, nowUptime)) return CallOutcome.Skipped
        val flightKey = "${ext.pkg}:$method:${if (method == EXT_METHOD_CARD) arg.orEmpty() else ""}"
        if (ExtensionsRuntime.inFlight.putIfAbsent(flightKey, true) != null) return CallOutcome.Skipped

        val permit = ExtensionsRuntime.pkgPermits.computeIfAbsent(ext.pkg) { Semaphore(1) }
        val acquired = runCatching {
            permit.tryAcquire(minOf(timeoutMs, 250L), TimeUnit.MILLISECONDS)
        }
            .getOrDefault(false)
        if (!acquired) {
            ExtensionsRuntime.inFlight.remove(flightKey)
            return CallOutcome.Skipped
        }

        val started = AtomicBoolean(false)
        val timedOut = AtomicBoolean(false)
        val ctx = app
        val authority = ext.authority
        val pkg = ext.pkg

        val future: Future<CallOutcome> =
            try {
                ExtensionsRuntime.binderPool.submit<CallOutcome> {
                    if (!started.compareAndSet(false, true)) return@submit CallOutcome.Skipped
                    try {
                        val client = ctx.contentResolver.acquireUnstableContentProviderClient(authority)
                        if (client == null) {
                            if (!timedOut.get()) {
                                ExtensionsRuntime.breaker.recordFailure(
                                    pkg,
                                    cap,
                                    "unavailable",
                                    SystemClock.uptimeMillis(),
                                )
                            }
                            return@submit CallOutcome.Failed
                        }
                        try {
                            val reply = client.call(method, arg, extras)
                            if (reply == null) {
                                if (recordEmptyAsFailure && !timedOut.get()) {
                                    ExtensionsRuntime.breaker.recordFailure(
                                        pkg,
                                        cap,
                                        "empty_reply",
                                        SystemClock.uptimeMillis(),
                                    )
                                }
                                return@submit CallOutcome.NullReply
                            }
                            reply.classLoader = PendingIntent::class.java.classLoader
                            val raw = reply.getString(EXT_KEY_JSON)
                            if (raw != null && raw.length > EXT_MAX_JSON_BYTES) {
                                if (!timedOut.get()) {
                                    ExtensionsRuntime.breaker.recordFailure(
                                        pkg,
                                        cap,
                                        "payload_too_large",
                                        SystemClock.uptimeMillis(),
                                    )
                                }
                                return@submit CallOutcome.Failed
                            }
                            CallOutcome.Ok(reply)
                        } finally {
                            runCatching { client.close() }
                        }
                    } catch (e: Throwable) {
                        if (e is Error && e !is OutOfMemoryError && e !is StackOverflowError) throw e
                        if (!timedOut.get()) {
                            ExtensionsRuntime.breaker.recordFailure(
                                pkg,
                                cap,
                                e.javaClass.simpleName,
                                SystemClock.uptimeMillis(),
                            )
                        }
                        CallOutcome.Failed
                    } finally {
                        permit.release()
                        ExtensionsRuntime.inFlight.remove(flightKey)
                    }
                }
            } catch (_: Throwable) {
                permit.release()
                ExtensionsRuntime.inFlight.remove(flightKey)
                return CallOutcome.Skipped
            }
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            timedOut.set(true)
            future.cancel(true)
            if (started.compareAndSet(false, true)) {
                // Never started executing on binderPool (e.g. pool busy with other extensions): don't penalize pkg.
                permit.release()
                ExtensionsRuntime.inFlight.remove(flightKey)
                CallOutcome.Skipped
            } else {
                ExtensionsRuntime.breaker.recordFailure(pkg, cap, "timeout", SystemClock.uptimeMillis())
                CallOutcome.Failed
            }
        } catch (e: Throwable) {
            timedOut.set(true)
            future.cancel(true)
            val neverStarted = started.compareAndSet(false, true)
            if (neverStarted) {
                permit.release()
                ExtensionsRuntime.inFlight.remove(flightKey)
            }
            if (e is Error && e !is OutOfMemoryError && e !is StackOverflowError) throw e
            if (!neverStarted) {
                ExtensionsRuntime.breaker.recordFailure(pkg, cap, e.javaClass.simpleName, SystemClock.uptimeMillis())
            }
            CallOutcome.Failed
        }
    }

    private fun safePendingIntent(bundle: Bundle?, key: String, expectedPkg: String): PendingIntent? {
        if (bundle == null) return null
        val pi =
            runCatching {
                bundle.classLoader = PendingIntent::class.java.classLoader
                if (Build.VERSION.SDK_INT >= 33) {
                    bundle.getParcelable(key, PendingIntent::class.java)
                } else {
                    @Suppress("DEPRECATION") bundle.getParcelable(key) as? PendingIntent
                }
            }
                .getOrNull() ?: return null
        return pi.takeIf { it.creatorPackage == expectedPkg }
    }

    private fun extractIndexedTaps(
        bundle: Bundle,
        mapKey: String,
        expectedPkg: String,
        indices: List<Int>,
    ): Map<Int, PendingIntent> {
        if (indices.isEmpty()) return emptyMap()
        val sub =
            runCatching {
                bundle.classLoader = PendingIntent::class.java.classLoader
                bundle.getBundle(mapKey)
            }
                .getOrNull() ?: return emptyMap()
        val out = HashMap<Int, PendingIntent>()
        for (idx in indices) {
            safePendingIntent(sub, idx.toString(), expectedPkg)?.let { out[idx] = it }
        }
        return out
    }
}
