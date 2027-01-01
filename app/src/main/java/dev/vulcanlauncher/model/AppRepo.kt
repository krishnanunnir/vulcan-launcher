package dev.vulcanlauncher.model

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import dev.vulcanlauncher.icons.AppCache
import dev.vulcanlauncher.icons.HARDWARE_ICONS
import dev.vulcanlauncher.icons.ICON_GREY_ALPHA
import dev.vulcanlauncher.icons.IconImage
import dev.vulcanlauncher.icons.Icons
import dev.vulcanlauncher.icons.clearParsedPacks
import dev.vulcanlauncher.icons.clearProfileCaches
import dev.vulcanlauncher.icons.customIconTarget
import dev.vulcanlauncher.icons.iconGreyFilter
import dev.vulcanlauncher.icons.markGreyedFace
import dev.vulcanlauncher.icons.olderIcon
import dev.vulcanlauncher.icons.themeParkOverlayDigest
import dev.vulcanlauncher.icons.today
import org.json.JSONObject

/** Parses a stored app key (`"<pkg>/<cls>/<serial>"`) into `(pkg, cls, serial)`, or null if malformed. */
fun parseAppKey(key: String): Triple<String, String, Long>? {
    val first = key.indexOf('/')
    if (first <= 0) return null
    val second = key.indexOf('/', first + 1)
    if (second <= first + 1 || second >= key.lastIndex) return null
    if (key.indexOf('/', second + 1) >= 0) return null
    val serial = key.substring(second + 1).toLongOrNull() ?: return null
    return Triple(key.substring(0, first), key.substring(first + 1, second), serial)
}

/**
 * A present key with a null value means several activities share this package and profile. It is installed, but a
 * renamed activity cannot safely be inferred.
 */
internal fun <T : Any> packageIndex(
    items: Iterable<T>,
    keyOf: (T) -> Pair<String, Long>?,
): Map<Pair<String, Long>, T?> {
    val seen = HashMap<Pair<String, Long>, T?>()
    for (item in items) {
        val k = keyOf(item) ?: continue
        seen[k] = if (k in seen) null else item
    }
    return seen
}

private fun packageKey(key: String) = parseAppKey(key)?.let { it.first to it.third }

/**
 * Resolves a stored app key against [activeKeys]: returns [key] if still active, or the sole active key for the same
 * `(pkg, serial)` when an app swapped its dynamic `<activity-alias>` (#187, #200). Returns null if uninstalled or
 * ambiguous (multiple active launcher activities in the same package/profile).
 */
fun resolveAppKey(key: String, activeKeys: Set<String>): String? {
    if (key in activeKeys) return key
    val (pkg, _, serial) = parseAppKey(key) ?: return null
    return packageIndex(activeKeys, ::packageKey)[pkg to serial]
}

/**
 * The profile serial an icon's badge key ([AppRepo.badgeKey]) names, or null for the user's own profile and for a
 * folder's joined keys: an icon shows its profile's badge from this, so no icon is loaded with one baked in (#320).
 */
fun badgeKeyProfile(key: String): Long? =
    if ('|' in key) null else key.substringAfter('#', "").substringBefore('/').toLongOrNull()

/** Rebinds stale `<activity-alias>` classes on home/dock items and folder children using [resolve]. */
fun rebindItems(items: List<Item>, resolve: (String) -> String?): Pair<List<Item>, Boolean> {
    var changed = false
    fun walk(item: Item): Item {
        val nextChildren = if (item.children.isEmpty()) item.children else item.children.map(::walk)
        var next = if (nextChildren !== item.children) item.copy(children = nextChildren) else item
        if (next.isApp) {
            val key = next.appKey
            val resolved = resolve(key)
            val newCls = if (resolved == null || resolved == key) null else parseAppKey(resolved)?.second
            if (newCls != null && newCls != next.cls) {
                next = next.copy(cls = newCls)
                changed = true
            }
        }
        return next
    }
    val out = items.map(::walk)
    return (if (changed) out else items) to changed
}

/** Rebinds stale `<activity-alias>` keys in a list (hidden, favourites, drawerOrder, group members/order). */
fun rebindKeys(keys: List<String>, resolve: (String) -> String?): Pair<List<String>, Boolean> {
    if (keys.isEmpty()) return keys to false
    var changed = false
    val seen = LinkedHashSet<String>(keys.size)
    val out = ArrayList<String>(keys.size)
    for (k in keys) {
        val r = resolve(k) ?: k
        if (r != k) changed = true
        if (seen.add(r)) out += r else changed = true
    }
    return (if (changed) out else keys) to changed
}

/** Rebinds stale `<activity-alias>` keys across drawer tabs and folders (`Group.apps` and `Group.order`). */
fun rebindGroups(groups: List<Group>, resolve: (String) -> String?): Pair<List<Group>, Boolean> {
    if (groups.isEmpty()) return groups to false
    var changed = false
    val out = groups.map { g ->
        val (apps, appsChanged) = rebindKeys(g.apps, resolve)
        val (order, orderChanged) = rebindKeys(g.order, resolve)
        if (appsChanged || orderChanged) {
            changed = true
            g.copy(apps = apps, order = order)
        } else g
    }
    return (if (changed) out else groups) to changed
}

/** Maps stale keys in [keys] to their rebound keys, skipping targets that already exist in [keys]. */
fun rebindKeyMap(keys: Set<String>, resolve: (String) -> String?): Map<String, String> {
    if (keys.isEmpty()) return emptyMap()
    val out = LinkedHashMap<String, String>()
    for (k in keys) {
        val r = resolve(k) ?: continue
        if (r != k && r !in keys && r !in out.values) out[k] = r
    }
    return out
}

/** A launchable app from any profile (personal or work). [serial] is the profile's UserManager serial number. */
class App(val info: LauncherActivityInfo, val serial: Long, labelOf: (App) -> String) {
    val pkg: String = info.componentName.packageName
    val cls: String = info.componentName.className
    val key = appKey(pkg, cls, serial)
    /**
     * The app's own label. Cached: each LauncherActivityInfo.getLabel() loads the app's resources, and sorting asks
     * often. Thread-safe so [AppRepo.warm] can warm labels off the UI thread before the first drawer open.
     */
    val title: String by lazy(LazyThreadSafetyMode.PUBLICATION) { labelOf(this) }
}

/** Device RAM tier used to size in-memory caches and background retention without adding a user toggle. */
enum class MemoryTier {
    LOW,
    MID,
    HIGH,
}

/** Budget for retained app bitmaps. Views, shadows and the icon pack have separate lifetimes. */
class MemoryBudget(val tier: MemoryTier, val iconBytes: Int, val overscroll: Boolean)

private const val MIB = 1024 * 1024

/** The logcat tag icon decodes are counted under. */
private const val ICON_LOG = "VulcanIcons"

/** The `data` keys that are model inputs, so writing one moves [AppRepo.version] on: hidden apps, custom edits. */
internal val MODEL_KEYS = setOf("hidden", "custom")

/**
 * The packages of the apps in [customs] whose custom icon, day or night, depends on one of [pkgs] (`app:` or `pack:`).
 */
internal fun drawnFrom(customs: org.json.JSONObject, pkgs: Set<String>): Set<String> =
    LinkedHashSet<String>().apply {
        val ks = customs.keys()
        while (ks.hasNext()) {
            val k = ks.next()
            val c = customs.optJSONObject(k)
            if (c != null && (customIconTarget(c.str("icon")) in pkgs || customIconTarget(c.str("night")) in pkgs))
                add(k.substringBefore('/'))
        }
    }

/** Reads a string field from JSON, treating explicit JSON `null` as empty instead of Android's literal `"null"`. */
private fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k, "")

/** About 1% of usable RAM, bounded on both small and large devices. Keep the existing stretch-effect policy. */
fun memoryBudget(totalMemBytes: Long, lowRam: Boolean): MemoryBudget {
    val tier =
        when {
            lowRam || totalMemBytes <= 3_200_000_000L -> MemoryTier.LOW
            totalMemBytes <= 6_200_000_000L -> MemoryTier.MID
            else -> MemoryTier.HIGH
        }
    val maxMiB = if (lowRam) 24 else 96
    val bytes = (totalMemBytes / 100).coerceIn(12L * MIB, maxMiB.toLong() * MIB)
    return MemoryBudget(tier, bytes.toInt(), tier == MemoryTier.HIGH)
}

internal const val ICON_PRIORITY_VISIBLE = 0
internal const val ICON_PRIORITY_PREFETCH = 1
internal const val ICON_PRIORITY_WARM = 2

/**
 * Whether [cached] is a greyed face of [base], so it can be handed out again instead of minted afresh: a face is only
 * good for the exact drawable it was made from (a restyle or a fresh decode needs a new one, #336).
 */
internal fun greyedFaceReusable(cached: Any?, base: Any?) = cached != null && cached === base

/**
 * Ordering for [AppRepo]'s icon decode queue: visible cells always preempt speculative prefetch; visible tasks run LIFO
 * (newest viewport/tab first) while prefetch tasks run FIFO (nearest upcoming rows first).
 */
internal fun compareIconTasks(p1: Int, seq1: Long, p2: Int, seq2: Long): Int =
    when {
        p1 != p2 -> p1.compareTo(p2)
        p1 == ICON_PRIORITY_VISIBLE -> seq2.compareTo(seq1)
        else -> seq1.compareTo(seq2)
    }

/**
 * The installed apps of every profile, with their labels, icons and shortcuts. Owns the icon caches. [context] is the
 * home activity: icons are drawn for its resources (density, night mode).
 */
class AppRepo(
    private val context: Context,
    private val store: Store,
    private val launcherApps: LauncherApps,
    private val um: UserManager,
) {
    private val resources
        get() = context.resources

    private val packageManager
        get() = context.packageManager

    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private lateinit var icons: Icons

    /**
     * Currently loaded parsed icon pack, if already in memory (reused by Icon pack settings without forcing a parse).
     */
    val activeIconPack: dev.vulcanlauncher.icons.IconPack?
        get() = if (::icons.isInitialized) icons.loadedPack else null

    /**
     * New settings: [icons] draws from now on. Follow with [loadApps]. Only a change that shapes icons
     * ([Icons.signature], system [Icons.uiNight], or [force] after an OEM theme event) drops the ones held: any other
     * setting keeps them, so home isn't drawn from disk again (#100, #270).
     */
    fun restyle(icons: Icons, force: Boolean = false) {
        var first = false
        val same =
            synchronized(this) {
                first = !::icons.isInitialized
                val same =
                    !force && !first && this.icons.signature == icons.signature && this.icons.uiNight == icons.uiNight
                if (same) this.icons = icons
                same
            }
        if (same) return
        val nextCache = AppCache(context, icons.signature, icons.uiNight)
        val clearUiCaches =
            synchronized(this) {
                this.icons = icons
                appCache = nextCache
                shortcutFaces.clear()
                generation++
                restyled = true
                changed()
                !first
            }
        if (clearUiCaches) {
            clearParsedPacks()
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                IconImage.clearShadows()
                clearProfileCaches()
            } else {
                ui.post {
                    IconImage.clearShadows()
                    clearProfileCaches()
                }
            }
        }
        if (icons.samsungThemePark) {
            maintenanceLoader.execute {
                if (!destroyed) lastThemeParkDigest = themeParkOverlayDigest()
            }
        } else {
            lastThemeParkDigest = null
        }
    }

    /** Last seen digest of Samsung Theme Park's `/data/overlays/themepark/` files, checked off-thread on resume. */
    @Volatile private var lastThemeParkDigest: String? = null

    /**
     * Checks off the UI thread whether Samsung Theme Park updated any PNG in `/data/overlays/themepark/icons/` in place
     * (even without changing `current_sec_appicon_theme_package` or sending a broadcast, #270).
     */
    fun checkThemeParkChanged(onChanged: () -> Unit) {
        if (destroyed || !::icons.isInitialized || !icons.samsungThemePark) return
        maintenanceLoader.execute {
            if (destroyed) return@execute
            val fresh = themeParkOverlayDigest()
            val prev = lastThemeParkDigest
            lastThemeParkDigest = fresh
            if (prev != null && fresh != prev) ui.post { if (!destroyed) onChanged() }
        }
    }

    /** Drops all cached icons from RAM and disk (used for opaque OEM theme broadcasts and manual restart, #270). */
    fun clearDiskIcons() {
        synchronized(this) {
            generation++
            iconCache.evictAll()
            shortcutFaces.clear()
        }
        synchronized(greyedFaces) { greyedFaces.clear() }
        if (::appCache.isInitialized) appCache.clearIcons()
        clearParsedPacks()
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            IconImage.clearShadows()
            clearProfileCaches()
        } else {
            ui.post {
                IconImage.clearShadows()
                clearProfileCaches()
            }
        }
    }

    /** Device RAM tier and cache retention ceilings, queried once at startup. */
    val memoryBudget: MemoryBudget = runCatching {
        val am = context.getSystemService(android.app.ActivityManager::class.java)
        val info = android.app.ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        memoryBudget(info.totalMem, am.isLowRamDevice)
    }
        .getOrElse { memoryBudget(4_000_000_000L, lowRam = false) }

    /** [restyle] changed how icons look, and [loadApps] hasn't dropped the old ones yet. */
    private var restyled = false
    /**
     * The icon cache's publication token: invalidation and publication share the same lock. Never hold it across disk
     * I/O or rendering. Moves with every [version] change that touches icons, and on memory pressure.
     */
    @Volatile private var generation = 0L

    /**
     * The model's one change signal. Every event that changes which apps show or how (packages, profiles and Private
     * Space, hidden apps, custom names and icons, icon style, night, the date) moves it on. A cache that outlives one
     * draw is stamped with it and drops what it holds when it differs (docs/ARCHITECTURE.md, Caches).
     */
    @Volatile
    var version = 0L
        private set

    /**
     * Moves [version] on. UI thread. [loadApps], [restyle], [night] and the stored inputs call it; the date from home.
     */
    fun changed() {
        version++
    }

    /**
     * Hidden apps and custom names or icons are model inputs however they're written: a menu, Settings, a restore. `key
     * == null` is Android 11+'s notice for `Editor.clear()` (reset or full restore).
     */
    private val storeListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in MODEL_KEYS) changed()
        }

    init {
        store.data.registerOnSharedPreferenceChangeListener(storeListener)
    }

    /** Also ends a [warm] pass: memory pressure calls this, so nothing loads again until home next comes forward. */
    fun evictAllIcons() {
        synchronized(this) {
            generation++
            iconCache.evictAll()
            shortcutFaces.clear()
        }
        synchronized(greyedFaces) { greyedFaces.clear() }
        if (::icons.isInitialized) icons.evictCaches()
    }

    private fun invalidatePackages(packages: Set<String>) {
        // An app showing another app's icon ("app:") or a secondary icon pack's icon ("pack:") changes with it.
        val all = packages + synchronized(customs) { drawnFrom(customs, packages) }
        synchronized(this) {
            generation++
            iconCache.snapshot().keys.filter { it.substringBefore('/') in all }.forEach(iconCache::remove)
            shortcutFaces.keys.removeAll { it.substringAfter('/').substringBefore('/') in packages }
        }
        appCache.forget(all)
        icons.forgetApps(packages)
        rewarm()
    }

    /** The launcher activities of [pkg] in profile [user]. */
    fun activities(pkg: String, user: UserHandle) = runCatching {
        launcherApps.getActivityList(pkg, user)
    }
        .getOrDefault(emptyList())
        .map { App(it, serial(user), appCache::label) }

    /** The packages whose icon shows today's date: their own, or the icon pack's. */
    val datedPackages
        get() =
            (dateIcons.keys.map { it.substringBefore('/') } +
                    apps.values.filter { "${it.pkg}/${it.cls}" in icons.calendars }.map { it.pkg })
                .distinct()

    @Volatile
    var apps = mapOf<String, App>()
        private set

    /** Built once per filtered app snapshot. Ambiguous aliases keep their package key. */
    @Volatile private var byPackage = mapOf<Pair<String, Long>, App?>()

    /**
     * Resolves [key] to an active app key: exact match first, otherwise the sole active activity for the same package
     * and profile. Returns null if uninstalled or ambiguous.
     */
    fun resolveKey(key: String): String? {
        if (key in apps) return key
        val (pkg, _, serial) = parseAppKey(key) ?: return null
        return byPackage[pkg to serial]?.key
    }

    /** Looks up an active [App] by stored key, falling back to a single active alias in the same package/profile. */
    fun app(key: String): App? = apps[key] ?: parseAppKey(key)?.let { (pkg, _, serial) -> byPackage[pkg to serial] }

    /** Looks up an active [App] for [item], falling back to a single active alias in the same package/profile. */
    fun app(item: Item): App? = apps[item.appKey] ?: byPackage[item.pkg to item.user]

    @Volatile
    var customs = JSONObject()
        private set

    /** The [badgeKey]s of apps whose badge is turned off in their Edit sheet (custom "badge": false). */
    @Volatile
    var hiddenBadges = emptySet<String>()
        private set

    /**
     * Night mode is on: an app with a night icon of its own (custom "night") shows it in place of its icon. Set before
     * [loadApps]. A change drops only the held icons of those apps; the rest look the same day and night.
     */
    var night = false
        set(v) {
            if (field == v) return
            field = v
            synchronized(this) {
                generation++
                for (k in customs.keys()) if (!customs.optJSONObject(k)?.str("night").isNullOrEmpty())
                    iconCache.remove(k)
            }
            changed()
            rewarm()
        }

    /** Bounded and thread-safe (LruCache locks internally), so prefetch can fill it off the UI thread. */
    private val iconCache =
        object : android.util.LruCache<String, BitmapDrawable>(memoryBudget.iconBytes) {
            override fun sizeOf(key: String, value: BitmapDrawable): Int = value.bitmap.allocationByteCount
        }
    /** Icons and labels kept on disk across starts, so loading them doesn't open every app's APK. Set with [icons]. */
    private lateinit var appCache: AppCache

    fun serial(user: UserHandle) = um.getSerialNumberForUser(user)

    private val ownSerial = um.getSerialNumberForUser(Process.myUserHandle())

    /**
     * What [BadgeService.byPackage] lists the notifications of [pkg] in profile [user] under, so a work app doesn't
     * badge its personal twin.
     */
    fun badgeKey(pkg: String, user: Long) = if (user == 0L || user == ownSerial) pkg else "$pkg#$user"

    fun userOf(serial: Long): UserHandle = um.getUserForSerialNumber(serial) ?: Process.myUserHandle()

    /** The profile for [serial], or null when unknown or removed (never substitutes personal, #179). */
    fun userOfOrNull(serial: Long): UserHandle? =
        um.getUserForSerialNumber(serial)?.takeIf { um.getSerialNumberForUser(it) == serial }

    /**
     * True when [user] is a locked Private Space or an unidentifiable Android 15+ profile, so none of its apps,
     * widgets, or pinned shortcuts may be shown or resolved (#176).
     */
    fun isProfileHidden(user: UserHandle): Boolean {
        if (user == Process.myUserHandle()) return false
        val kind = spaces.kind(user)
        return kind == Profile.UNKNOWN || (kind == Profile.PRIVATE && spaces.stateNow(user) != SpaceState.ON)
    }

    /** Profiles and hidden apps: what kind each profile is, whether it is on, and where an app may show. */
    val spaces = Spaces(um, launcherApps, store)

    private val dateIconsFile = java.io.File(java.io.File(context.cacheDir, "apps"), "date-icons.bin")
    private var dateIconsLoaded = false
    private var dateIconsVerify: Runnable? = null
    private var keepOnlyTask: Runnable? = null
    @Volatile private var destroyed = false
    /** Called on the UI thread when deferred date-icon verification discovers a changed calendar app. */
    var onDateIconsChanged: (() -> Unit)? = null

    fun destroy() {
        destroyed = true
        store.data.unregisterOnSharedPreferenceChangeListener(storeListener)
        pendingPrefetch.clear()
        dateIconsVerify?.let(ui::removeCallbacks)
        dateIconsVerify = null
        keepOnlyTask?.let(ui::removeCallbacks)
        keepOnlyTask = null
        onDateIconsChanged = null
    }

    private fun extractDateIcons(list: List<android.content.pm.ResolveInfo>): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (r in list) {
            val ai = r.activityInfo
            // Samsung's "LiveIconSupport" apps (Samsung Calendar) draw the date into their own icon: 0, no array.
            val v =
                ai.metaData?.getInt("${ai.packageName}.dynamic_icons")?.takeIf { it != 0 }
                    ?: if (ai.applicationInfo.metaData?.getBoolean("LiveIconSupport") == true) 0 else null
            if (v != null) out["${ai.packageName}/${ai.name}"] = v
        }
        return out
    }

    private fun queryAllDateIcons(): Map<String, Int> =
        extractDateIcons(
            packageManager.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
                PackageManager.GET_META_DATA,
            ),
        )

    private fun verifyDateIcons(delay: Long) {
        val task = Runnable {
            if (destroyed) return@Runnable
            val ver = dateIconsVersion
            maintenanceLoader.execute {
                if (destroyed) return@execute
                val fresh = runCatching { queryAllDateIcons() }.getOrNull() ?: return@execute
                ui.post {
                    if (destroyed) return@post
                    if (dateIconsVersion != ver) {
                        // A package changed during the scan. Re-query instead of publishing stale results.
                        verifyDateIcons(0L)
                        return@post
                    }
                    if (fresh != dateIcons) {
                        val diffPkgs =
                            (fresh.keys + dateIcons.keys)
                                .filter { fresh[it] != dateIcons[it] }
                                .mapTo(HashSet()) { it.substringBefore('/') }
                        dateIcons = fresh
                        dateIconsVersion++
                        invalidatePackages(diffPkgs)
                        changed()
                        onDateIconsChanged?.invoke()
                    } else if (delay != 0L) return@post
                    writeDateIconsCache(fresh)
                }
            }
        }
        dateIconsVerify = task
        ui.postDelayed(task, delay)
    }

    private fun readDateIconsCache(): Map<String, Int>? = runCatching {
        if (!dateIconsFile.exists()) return null
        java.io.DataInputStream(dateIconsFile.inputStream().buffered()).use { s ->
            if (s.readUTF() != android.os.Build.FINGERPRINT) return null
            val n = s.readInt()
            if (n < 0 || n > 10_000 || n.toLong() * 6L > dateIconsFile.length()) return null
            val out = HashMap<String, Int>(minOf(n, 256))
            repeat(n) { out[s.readUTF()] = s.readInt() }
            out
        }
    }
        .getOrNull()

    private fun writeDateIconsCache(map: Map<String, Int>) {
        val snap = map.entries.map { it.key to it.value }
        maintenanceLoader.execute {
            runCatching {
                dateIconsFile.parentFile?.mkdirs()
                val tmp = java.io.File(dateIconsFile.parentFile, "date-icons.${System.nanoTime()}.tmp")
                java.io.DataOutputStream(tmp.outputStream().buffered()).use { out ->
                    out.writeUTF(android.os.Build.FINGERPRINT)
                    out.writeInt(snap.size)
                    for ((k, v) in snap) {
                        out.writeUTF(k)
                        out.writeInt(v)
                    }
                }
                if (!tmp.renameTo(dateIconsFile)) tmp.delete()
            }
        }
    }

    /** Raw per-profile activity list fetched off the UI thread so cold-start Binder IPC overlaps with setup. */
    class PrefetchedApps(
        val profiles: List<UserHandle>,
        val byProfile: Map<UserHandle, Pair<Long, List<LauncherActivityInfo>>>,
    )

    /** [changed]: the only packages whose icons may have changed; null reconciles settings and restored edits. */
    fun loadApps(
        changed: Collection<String>? = null,
        prefetched: java.util.concurrent.Future<PrefetchedApps>? = null,
    ) {
        val pre = prefetched?.let {
            runCatching { it.get(500L, java.util.concurrent.TimeUnit.MILLISECONDS) }
                .onFailure { _ -> it.cancel(false) }
                .getOrNull()
        }
        val profiles =
            pre?.profiles ?: runCatching { launcherApps.profiles }.getOrElse { listOf(Process.myUserHandle()) }
        spaces.load(profiles)
        // Drop cached shortcut faces for locked Private Space, unknown, or removed profiles so icons never leak (#176).
        synchronized(this) {
            shortcutFaces.keys.removeAll { k ->
                val s = k.substringBefore('/').toLongOrNull() ?: return@removeAll true
                val u = userOfOrNull(s) ?: return@removeAll true
                isProfileHidden(u)
            }
        }
        // A locked Private Space (and any unidentifiable Android 15+ profile) shows none of its apps, anywhere.
        val loaded =
            profiles
                .filter { spaces.kind(it) != Profile.UNKNOWN && (it != spaces.privateUser || !spaces.privateLocked) }
                .flatMap { user ->
                    val pair = pre?.byProfile?.get(user)
                    val s = pair?.first ?: serial(user)
                    val list =
                        pair?.second
                            ?: runCatching { launcherApps.getActivityList(null, user) }.getOrDefault(emptyList())
                    list.map { App(it, s, appCache::label) }
                } // one binder call per profile, not per app
                .filter { it.pkg != context.packageName }
                .associateBy { it.key }
        val packages = packageIndex(loaded.values) { it.pkg to it.serial }
        val appeared = if (apps.isEmpty()) emptySet() else loaded.keys - apps.keys
        apps = loaded
        byPackage = packages
        val customsWere = customs.toString()
        customs = store.obj("custom")
        rebindStoredData(appeared)
        hiddenBadges =
            LinkedHashSet<String>().apply {
                val ks = customs.keys()
                while (ks.hasNext()) {
                    val k = ks.next()
                    if (customs.optJSONObject(k)?.optBoolean("badge", true) == false)
                        parseAppKey(k)?.let { (pkg, _, user) -> add(badgeKey(pkg, user)) }
                }
            }
        // ponytail: personal profile only (PackageManager sees one user); a work-profile calendar keeps its static
        // icon.
        if (changed != null && changed.isNotEmpty() && dateIconsLoaded) {
            val changedSet = if (changed is Set<String>) changed else changed.toSet()
            maintenanceLoader.execute {
                if (destroyed) return@execute
                val scanned = HashMap<String, Int>()
                for (pkg in changedSet) {
                    val res = runCatching {
                        packageManager.queryIntentActivities(
                            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg),
                            PackageManager.GET_META_DATA,
                        )
                    }
                        .getOrDefault(emptyList())
                    scanned.putAll(extractDateIcons(res))
                }
                ui.post {
                    if (destroyed) return@post
                    val updated = HashMap(dateIcons)
                    updated.keys.removeAll { it.substringBefore('/') in changedSet }
                    updated.putAll(scanned)
                    if (updated != dateIcons) {
                        val diffPkgs =
                            (updated.keys + dateIcons.keys)
                                .filter { updated[it] != dateIcons[it] }
                                .mapTo(HashSet()) { it.substringBefore('/') }
                        dateIcons = updated
                        dateIconsVersion++
                        invalidatePackages(diffPkgs)
                        changed()
                        onDateIconsChanged?.invoke()
                        writeDateIconsCache(updated)
                    }
                }
            }
        } else if (!dateIconsLoaded) {
            val cached = readDateIconsCache()
            dateIconsLoaded = true
            if (cached != null) dateIcons = cached
            // A miss uses ordinary icons until the scan completes. Never scan all packages during Home inflation.
            verifyDateIcons(if (cached == null) 0L else 4000L)
        }
        if (changed == null) {
            // Held icons stay good unless their style or a custom icon (a restored backup) changed.
            if (restyled || customs.toString() != customsWere) evictAllIcons()
            restyled = false
            // Defer disk-cache pruning past startup so cold start doesn't spawn the cache writer thread or scan
            // cacheDir/apps/ while home is decoding visible icons. Skip it while any profile is locked or unavailable,
            // since its apps are absent from `apps` and pruning would delete their cached disk icons and labels.
            val allProfilesAvailable = profiles.all {
                spaces.kind(it) != Profile.UNKNOWN && spaces.state(it) == SpaceState.ON
            }
            keepOnlyTask?.let(ui::removeCallbacks)
            val task = Runnable {
                keepOnlyTask = null
                if (!destroyed && allProfilesAvailable) appCache.keepOnly(apps.keys.toSet())
            }
            keepOnlyTask = task
            ui.postDelayed(task, 4000L)
        } else if (changed.isNotEmpty()) {
            val changedSet = if (changed is Set<String>) changed else changed.toSet()
            invalidatePackages(changedSet)
        }
        changed()
        rewarm()
    }

    /**
     * Rewrites stored drawer groups, hidden/favourite/order lists, custom edits, and launch counts whose
     * `<activity-alias>` changed (#187, #200). Writes nothing when no key changed. Hidden entries only follow a live
     * swap whose target key just appeared in this load so removing a secondary activity never hides its sibling.
     */
    private fun rebindStoredData(appeared: Set<String>) {
        val groups = store.groups()
        val (nextGroups, groupsChanged) = rebindGroups(groups, ::resolveKey)
        val hiddenResolve: (String) -> String? = { k -> resolveKey(k)?.takeIf { it == k || it in appeared } }
        val listUpdates = LinkedHashMap<String, List<String>>()
        for (listKey in listOf("hidden", "favourites", "drawerOrder")) {
            val current = store.strings(listKey).toList()
            val (next, changed) = rebindKeys(current, if (listKey == "hidden") hiddenResolve else ::resolveKey)
            if (changed) listUpdates[listKey] = next
        }
        val customKeys = customs.keyList().toSet()
        val customMoves = rebindKeyMap(customKeys, ::resolveKey)
        val nextCustom =
            if (customMoves.isNotEmpty()) {
                JSONObject(customs.toString()).also { o ->
                    for ((oldKey, newKey) in customMoves) o.put(newKey, o.remove(oldKey))
                }
            } else null
        val launches = store.launches()
        val launchKeys = launches.keyList().toSet()
        var launchesChanged = false
        for (k in launchKeys) {
            val r = resolveKey(k) ?: continue
            if (r == k) continue
            val count = launches.optInt(k)
            launches.remove(k)
            if (count > 0) launches.put(r, launches.optInt(r) + count)
            launchesChanged = true
        }
        val recents = store.recentLaunches()
        val nextRecents = LinkedHashMap<String, Long>(recents.size)
        var recentsChanged = false
        for ((k, at) in recents) {
            val r = resolveKey(k) ?: k
            if (r != k) recentsChanged = true
            nextRecents[r] = maxOf(nextRecents[r] ?: 0L, at)
        }
        val unsuggested = store.unsuggested().toList()
        val (nextUnsuggested, unsuggestedChanged) = rebindKeys(unsuggested, ::resolveKey)
        val nowPinned = dev.vulcanlauncher.home.csv(store.data.getString(dev.vulcanlauncher.home.NOW_PINNED, null))
        val (nextNowPinned, nowPinnedChanged) = rebindKeys(nowPinned, ::resolveKey)
        val nowCustomRaw = store.data.getString(dev.vulcanlauncher.home.NOW_CUSTOM, null)
        val nextNowCustom = nowCustomRaw?.let { raw ->
            runCatching {
                val cards = itemsFromJson(raw)
                val (rebound, changed) = rebindItems(cards, ::resolveKey)
                if (changed) itemsToJson(rebound) else null
            }
                .getOrNull()
        }
        if (
            !groupsChanged &&
                listUpdates.isEmpty() &&
                nextCustom == null &&
                !launchesChanged &&
                !recentsChanged &&
                !unsuggestedChanged &&
                !nowPinnedChanged &&
                nextNowCustom == null
        )
            return
        if (nextCustom != null) customs = nextCustom
        store.edit {
            if (groupsChanged) data.putString("groups", groupsToJson(nextGroups))
            listUpdates.forEach { (k, v) -> data.putString(k, org.json.JSONArray(v).toString()) }
            if (nextCustom != null) data.putString("custom", nextCustom.toString())
            if (launchesChanged) usage.putString("launches", launches.toString())
            if (recentsChanged) usage.putString(RECENT_LAUNCHES, recentLaunchesJson(nextRecents))
            if (unsuggestedChanged) usage.putStringSet("unsuggested", nextUnsuggested.toSet())
            if (nowPinnedChanged) data.putString(dev.vulcanlauncher.home.NOW_PINNED, nextNowPinned.joinToString(","))
            if (nextNowCustom != null) data.putString(dev.vulcanlauncher.home.NOW_CUSTOM, nextNowCustom)
        }
    }

    /**
     * Whether [item]'s package is gone for good: Android says it isn't installed for that profile, or the profile was
     * removed. Anything uncertain (on an unmounted SD card, mid-update, disabled, a paused or locked profile) counts as
     * there, so its icon comes back when the app does.
     */
    fun uninstalled(item: Item): Boolean {
        if ((item.pkg to item.user) in byPackage) return false
        val user = um.getUserForSerialNumber(item.user) ?: return true
        // A profile Vulcan can't ask about (Private Space while another launcher is the default home) answers "not
        // found" for everything.
        if (user !in launcherApps.profiles || spaces.stateNow(user) != SpaceState.ON) return false
        return try {
            val info = launcherApps.getApplicationInfo(item.pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES, user)
            info != null && info.flags and android.content.pm.ApplicationInfo.FLAG_INSTALLED == 0
        } catch (e: PackageManager.NameNotFoundException) {
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * [item]'s app as Android still has it although Vulcan can't open it (turned off, on an unmounted SD card, its
     * activity gone), or null: uninstalled, its profile gone, or in a locked Private Space, which stays hidden.
     */
    fun appInfo(item: Item): android.content.pm.ApplicationInfo? {
        val user = um.getUserForSerialNumber(item.user) ?: return null
        if (isProfileHidden(user)) return null
        return runCatching {
            launcherApps.getApplicationInfo(item.pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES, user)
        }
            .getOrNull()
            ?.takeIf { it.flags and android.content.pm.ApplicationInfo.FLAG_INSTALLED != 0 }
    }

    /**
     * Label and greyed icon for an item that can't open now (#173), so it is seen and can be moved or removed instead
     * of holding its cell unseen. [custom] is the item's own icon. Null where [appInfo] is.
     */
    // ponytail: not cached, so each render asks Android once and decodes the icon once per such item; cache it in
    // iconCache under appKey + "#off" if a page of them ever shows up slow.
    fun unavailableFace(item: Item, custom: String): Pair<CharSequence, Drawable>? {
        val info = appInfo(item) ?: return null
        val d = icons.get(item.pkg, item.cls, custom) { packageManager.getApplicationIcon(info) }
        return info.loadLabel(packageManager) to greyed(d)
    }

    fun label(a: App): String = customs.optJSONObject(a.key)?.str("label")?.takeIf { it.isNotEmpty() } ?: a.title

    private fun isGreyed(a: App): Boolean =
        iconGreyed(
            spaces.state(a.info.user),
            a.info.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SUSPENDED != 0,
        )

    /**
     * Each drawable's greyed copy, keyed weakly by the base drawable itself. Keying by drawable identity (not app key)
     * avoids thrashing when a paused work app uses a custom home icon and its default drawer icon at the same time, and
     * drops automatically when the base drawable is evicted (#336).
     */
    private val greyedFaces = java.util.WeakHashMap<Drawable, Drawable>()

    private fun maybeGreyed(a: App, d: Drawable): Drawable {
        if (!isGreyed(a)) return d
        synchronized(greyedFaces) {
            greyedFaces[d]?.let {
                return it
            }
            return greyed(d).also { greyedFaces[d] = it }
        }
    }

    /** Paused work-profile apps (#73) and suspended apps (#205) show greyed out, as in Launcher3. */
    fun icon(a: App, custom: String = ""): Drawable =
        maybeGreyed(
            a,
            if (custom == "app:${a.pkg}/${a.cls}") loadOwnIcon(a)
            else icons.custom(custom) ?: checkNotNull(loadIcon(a)),
        )

    /**
     * [a]'s own icon (with pack, shape and date icon), ignoring any drawer-level custom icon. Plain: IconImage draws
     * the profile badge over it.
     */
    private fun loadOwnIcon(a: App): Drawable {
        val dated = dateIcons["${a.pkg}/${a.cls}"]?.takeIf { a.info.user == Process.myUserHandle() }
        val day = if (dated != null || "${a.pkg}/${a.cls}" in icons.calendars) today() else 0
        return icons.get(a.pkg, a.cls, "", day, { older(a) }.takeIf { dated == null }) {
            dated?.takeIf { it != 0 }?.let { dateIcon(a, it, day) } ?: a.info.getIcon(0)
        }
    }

    /**
     * A greyed copy of [d]: desaturated and faded, and marked so the profile badge drawn over it greys with it (#337).
     * Never mutates [d] in place: when [d.constantState] is null it renders into a fresh [BitmapDrawable] so the cached
     * base icon stays un-greyed after the profile resumes.
     */
    private fun greyed(d: Drawable): Drawable {
        val copy =
            d.constantState?.newDrawable(resources)?.mutate()
                ?: run {
                    val fallback =
                        if (::icons.isInitialized) icons.size else (48 * resources.displayMetrics.density).toInt()
                    val w = d.intrinsicWidth.takeIf { it > 0 } ?: fallback
                    val h = d.intrinsicHeight.takeIf { it > 0 } ?: fallback
                    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                    val canvas = android.graphics.Canvas(bmp)
                    val old = android.graphics.Rect(d.bounds)
                    d.setBounds(0, 0, w, h)
                    d.draw(canvas)
                    d.bounds = old
                    BitmapDrawable(resources, bmp)
                }
        copy.colorFilter = iconGreyFilter
        copy.alpha = ICON_GREY_ALPHA
        return markGreyedFace(copy)
    }

    /**
     * Each pinned shortcut's last real icon: a paused profile can't be asked for it, and just after it resumes it still
     * can't (#103).
     */
    private val shortcutFaces = HashMap<String, Pair<Long, Drawable.ConstantState>>()

    fun shortcutFace(item: Item, s: ShortcutInfo?, custom: String = ""): Drawable? {
        val u = userOfOrNull(item.user) ?: return null
        if (isProfileHidden(u)) return null
        val grey =
            iconGreyed(
                spaces.state(u),
                apps.values.any {
                    it.pkg == item.pkg &&
                        it.info.user == u &&
                        it.info.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SUSPENDED != 0
                },
            )
        fun applyGrey(d: Drawable) = if (grey) greyed(d) else d
        val ic = synchronized(this) { icons }
        ic.custom(custom)?.let {
            return applyGrey(it)
        }
        val key = "${item.user}/${item.pkg}/${item.shortcutId}"
        val cached = synchronized(this) { shortcutFaces[key] }
        if (s == null) {
            val d =
                cached?.second?.newDrawable(resources)
                    ?: return apps.values.firstOrNull { it.pkg == item.pkg && it.info.user == u }?.let(::icon)
            return applyGrey(d)
        }
        val stamp = s.lastChangedTimestamp
        if (cached != null && cached.first == stamp) {
            cached.second.newDrawable(resources)?.let {
                return applyGrey(it)
            }
        }
        val live = runCatching {
            launcherApps.getShortcutIconDrawable(s, resources.displayMetrics.densityDpi)
        }
            .getOrNull()
        if (live != null) {
            val shaped = ic.finished(live, fromPack = false)
            shaped.constantState?.let { synchronized(this) { shortcutFaces[key] = stamp to it } }
            return applyGrey(shaped)
        }
        // Not seen since Vulcan started (#103): its app's icon, as Launcher3 shows it, not Android's generic one.
        val d =
            cached?.second?.newDrawable(resources)
                ?: return apps.values.firstOrNull { it.pkg == item.pkg && it.info.user == u }?.let(::icon)
        return applyGrey(d)
    }

    /**
     * [b] held by the GPU only, where [HARDWARE_ICONS]. Drawn as a plain bitmap an icon is held twice, in the heap and
     * as a texture: on a 55-app S23 this took 8 MB off the open drawer and off home in the background. Launcher3 does
     * the same.
     */
    private fun hardware(b: android.graphics.Bitmap) =
        if (HARDWARE_ICONS && b.config != android.graphics.Bitmap.Config.HARDWARE)
            b.copy(android.graphics.Bitmap.Config.HARDWARE, false) ?: b
        else b

    /**
     * [a]'s icon from memory, else from disk, else drawn afresh. One bitmap an app at the largest size any surface
     * shows, as Launcher3 keeps them. [expected]: a worker's generation; null when it has moved on.
     */
    private fun loadIcon(a: App, expected: Long? = null): Drawable? {
        iconCache.get(a.key)?.let {
            return it
        }
        val (gen, icons, appCache) =
            synchronized(this) {
                if (expected != null && expected != generation) return null
                Triple(generation, icons, appCache)
            }
        // `adb shell setprop log.tag.VulcanIcons DEBUG` counts decodes, and shows any left on the UI thread.
        if (android.util.Log.isLoggable(ICON_LOG, android.util.Log.DEBUG))
            android.util.Log.d(ICON_LOG, "${if (expected == null) "ui" else "bg"} ${a.key}")
        val custom =
            synchronized(customs) {
                customs.optJSONObject(a.key)?.let { c ->
                    c.str("night").takeIf { night && it.isNotEmpty() } ?: c.str("icon")
                }
            } ?: ""
        val dated = dateIcons["${a.pkg}/${a.cls}"]?.takeIf { a.info.user == Process.myUserHandle() }
        val day = if (dated != null || "${a.pkg}/${a.cls}" in icons.calendars) today() else 0
        // A date icon's disk entry also holds the day it shows, so tomorrow draws afresh.
        val d =
            BitmapDrawable(
                resources,
                hardware(
                    appCache.icon(a, if (day == 0) custom else "$custom|day$day") {
                        (icons.get(a.pkg, a.cls, custom, day, { older(a) }.takeIf { dated == null }) {
                                dated?.takeIf { it != 0 }?.let { dateIcon(a, it, day) } ?: a.info.getIcon(0)
                            } as BitmapDrawable)
                            .bitmap
                    },
                ),
            )
        return synchronized(this) {
            if (gen != generation || destroyed) return@synchronized if (expected == null) d else null
            iconCache.get(a.key) ?: d.also { iconCache.put(a.key, it) }
        }
    }

    /**
     * [a]'s icon for Android 7.1 and lower ([olderIcon]). shortcut: a work app keeps its modern icon (an older one
     * would lose the work badge); badge it when someone asks.
     */
    fun older(a: App): Drawable? = a.info.takeIf { it.user == Process.myUserHandle() }?.let { olderIcon(context, it) }

    // Only workers wait for another worker decoding the same app. Home rendering never waits on a worker lock.
    private fun workerIcon(app: App, gen: Long): Drawable? = synchronized(app) { loadIcon(app, gen) }

    @Volatile private var warmSeq = 0
    @Volatile private var warmNeeded: (() -> Boolean)? = null
    @Volatile private var warmedGen = -1L
    @Volatile private var warmedApps: Map<String, App>? = null

    /** The list or the icons held changed under a [warm] pass, which stops it: start it again, from any thread. */
    private fun rewarm() {
        ui.post { warmNeeded?.let(::warm) }
    }

    /**
     * Loads every app's icon behind visible cells and scroll lookahead, one at a time, drawing those not on disk: as
     * Launcher3 has every icon in memory before a list shows, so a scroll decodes nothing (#218). Call on the UI thread
     * when home comes to the front; a call with all held costs one pass. A reloaded app list or a changed package stops
     * the pass and starts it again with the same [stillNeeded]; memory pressure ([evictAllIcons]) only stops it. With
     * more apps than the budget holds it fills what fits and the rest load as they scroll in.
     */
    fun warm(stillNeeded: () -> Boolean) {
        warmNeeded = stillNeeded
        val gen = generation
        val list = apps
        if (gen == warmedGen && list === warmedApps) return
        val seq = ++warmSeq
        val remaining = list.values.iterator()
        // Stop short of full: hardware row padding can make an allocation larger than its pixels, and a put past the
        // limit would evict an icon loaded a moment ago.
        val minBytes = icons.size * icons.size * 5
        fun active() = !destroyed && generation == gen && apps === list && warmSeq == seq && stillNeeded()
        fun next() {
            if (!active()) return
            if (!remaining.hasNext()) {
                if (list.keys.all(::isIconCached)) {
                    warmedGen = gen
                    warmedApps = list
                }
                return
            }
            if (iconCache.maxSize() - iconCache.size() < minBytes) return
            iconLoader.execute(
                IconTask(ICON_PRIORITY_WARM, taskSeq.incrementAndGet()) {
                    if (!active()) return@IconTask
                    while (remaining.hasNext()) {
                        val app = remaining.next()
                        runCatching { app.title }
                        if (!isIconCached(app.key)) {
                            // One icon that can't be drawn doesn't end the pass.
                            runCatching { workerIcon(app, gen) }
                                .onFailure { android.util.Log.w("Vulcan", "icon ${app.key}: not drawn", it) }
                            break
                        }
                    }
                    next()
                },
            )
        }
        ui.postDelayed(
            {
                if (active()) {
                    // Warm every app's cached label in one fast background pass so the first drawer open never stalls
                    // sorting 100+ apps before icon warming reaches them.
                    maintenanceLoader.execute {
                        if (!active()) return@execute
                        for (app in list.values) {
                            if (destroyed || apps !== list) break
                            runCatching { app.title }
                        }
                    }
                    next()
                }
            },
            250L,
        )
    }

    /**
     * Launcher activities that draw today's date ("<pkg>.dynamic_icons" meta-data: 31 drawables), to their array; 0 for
     * a Samsung live icon.
     */
    @Volatile private var dateIcons: Map<String, Int> = emptyMap()
    private var dateIconsVersion = 0

    /** Day [day]'s drawable from [a]'s dynamic-icon [array], as Launcher3 picks it for Google Calendar. */
    private fun dateIcon(a: App, array: Int, day: Int): Drawable? = runCatching {
        val res = packageManager.getResourcesForApplication(a.info.applicationInfo)
        val ids = res.obtainTypedArray(array)
        val id =
            try {
                ids.getResourceId(day - 1, 0)
            } finally {
                ids.recycle()
            }
        res.getDrawableForDensity(id, resources.displayMetrics.densityDpi, null)
    }
        .getOrNull()

    /** Returns [a]'s icon from memory without decoding, applying paused/suspended greying, or null on a miss. */
    fun cachedIcon(a: App): Drawable? = iconCache.get(a.key)?.let { maybeGreyed(a, it) }

    private class PendingPrefetch(val gen: Long, val needed: () -> Boolean)

    private val pendingPrefetch = java.util.concurrent.ConcurrentHashMap<String, PendingPrefetch>()

    /**
     * [a]'s icon if it's in memory; else null, and [ready] gets it on the UI thread once decoded off it. Visible cells
     * ([prefetch] = false) jump ahead of speculative prefetch tasks on [iconLoader].
     */
    fun iconLater(
        a: App,
        stillNeeded: () -> Boolean = { true },
        prefetch: Boolean = false,
        ready: (Drawable) -> Unit,
    ): Drawable? =
        cachedIcon(a)
            ?: null.also {
                if (destroyed) return@also
                val prio = if (prefetch) ICON_PRIORITY_PREFETCH else ICON_PRIORITY_VISIBLE
                iconLoader.execute(
                    IconTask(prio, taskSeq.incrementAndGet()) {
                        if (destroyed || !stillNeeded()) return@IconTask
                        val gen = generation
                        val current = apps[a.key]
                        val d = current?.let { runCatching { workerIcon(it, gen) }.getOrNull() }
                        ui.post {
                            if (destroyed || !stillNeeded()) return@post
                            val latest = apps[a.key]
                            if (latest != null && gen != generation) {
                                iconLater(latest, stillNeeded, prefetch, ready)?.let(ready)
                                return@post
                            }
                            val target = latest ?: a
                            val face =
                                d?.let { maybeGreyed(target, it) }
                                    ?: runCatching { maybeGreyed(target, icon(target)) }.getOrNull()
                                    ?: packageManager.defaultActivityIcon
                            ready(face)
                        }
                    },
                )
            }

    fun isIconCached(key: String): Boolean = iconCache.get(key) != null

    /**
     * Warms uncached icons of [apps] at [ICON_PRIORITY_PREFETCH] (1 task per icon so visible cells can preempt between
     * icons and stale tab/scroll prefetches drop in O(1) via [stillNeeded]).
     */
    fun prefetchIcons(apps: Collection<App>, stillNeeded: () -> Boolean = { true }) {
        if (destroyed || apps.isEmpty()) return
        val gen = generation
        for (app in apps) {
            if (iconCache.get(app.key) != null) continue
            val prev = pendingPrefetch[app.key]
            if (prev != null && prev.gen == gen && prev.needed()) continue
            val entry = PendingPrefetch(gen, stillNeeded)
            pendingPrefetch[app.key] = entry
            iconLoader.execute(
                IconTask(ICON_PRIORITY_PREFETCH, taskSeq.incrementAndGet()) {
                    try {
                        if (!destroyed && gen == generation && stillNeeded()) workerIcon(app, gen)
                    } finally {
                        pendingPrefetch.remove(app.key, entry)
                    }
                },
            )
        }
    }

    companion object {
        private val taskSeq = java.util.concurrent.atomic.AtomicLong(0L)
        private val iconThreadCount = java.util.concurrent.atomic.AtomicInteger(0)

        private class IconTask(private val priority: Int, private val seq: Long, private val body: () -> Unit) :
            Runnable, Comparable<IconTask> {
            // An icon that can't be drawn (a broken pack drawable, no memory for a huge bitmap) costs that icon, not
            // the process: nothing else catches on these threads.
            override fun run() {
                try {
                    body()
                } catch (t: Throwable) {
                    android.util.Log.w("Vulcan", "icon task failed", t)
                }
            }

            override fun compareTo(other: IconTask): Int = compareIconTasks(priority, seq, other.priority, other.seq)
        }

        /**
         * Two expiring daemon threads backed by a [java.util.concurrent.PriorityBlockingQueue]: visible cells decode in
         * parallel at [ICON_PRIORITY_VISIBLE] (LIFO) ahead of speculative [ICON_PRIORITY_PREFETCH] tasks (FIFO), while
         * expiring to 0 threads after 10 s idle so background native thread arenas are reclaimed.
         */
        private val iconLoader =
            java.util.concurrent
                .ThreadPoolExecutor(
                    2,
                    2,
                    10L,
                    java.util.concurrent.TimeUnit.SECONDS,
                    java.util.concurrent.PriorityBlockingQueue(),
                ) { r ->
                    Thread(r, "vulcan-icons-${iconThreadCount.incrementAndGet()}").apply {
                        isDaemon = true
                        priority = Thread.NORM_PRIORITY - 1
                    }
                }
                .apply { allowCoreThreadTimeOut(true) }

        /**
         * Separate low-priority expiring thread for non-interactive maintenance (date-icon `GET_META_DATA` scans, cache
         * file writes) so heavy Binder/disk work can never stall visible drawer icons on [iconLoader].
         */
        private val maintenanceLoader =
            java.util.concurrent
                .ThreadPoolExecutor(
                    1,
                    1,
                    10L,
                    java.util.concurrent.TimeUnit.SECONDS,
                    java.util.concurrent.LinkedBlockingQueue(),
                ) { r ->
                    Thread(r, "vulcan-bg").apply {
                        isDaemon = true
                        priority = Thread.NORM_PRIORITY - 2
                    }
                }
                .apply { allowCoreThreadTimeOut(true) }

        /**
         * Kicks off per-profile `getActivityList` off the UI thread before `Store` / `Looks` / `AppRepo` are even
         * constructed, so cold start overlaps the PackageManagerService Binder round-trip with preference loading.
         */
        fun prefetchApps(launcherApps: LauncherApps, um: UserManager): java.util.concurrent.Future<PrefetchedApps> {
            val future = java.util.concurrent.CompletableFuture<PrefetchedApps>()
            iconLoader.execute(
                IconTask(ICON_PRIORITY_VISIBLE, taskSeq.incrementAndGet()) {
                    if (future.isCancelled) return@IconTask
                    try {
                        val profiles = launcherApps.profiles
                        val map = HashMap<UserHandle, Pair<Long, List<LauncherActivityInfo>>>(profiles.size)
                        for (user in profiles) {
                            runCatching { launcherApps.getActivityList(null, user) }
                                .getOrNull()
                                ?.let { list -> map[user] = um.getSerialNumberForUser(user) to list }
                        }
                        future.complete(PrefetchedApps(profiles, map))
                    } catch (t: Throwable) {
                        future.completeExceptionally(t)
                    }
                },
            )
            return future
        }
    }

    /** Main activity of [pkg] in profile [user], for apps a backup names by package only. */
    fun mainActivity(pkg: String, user: Long): String? {
        val mine = apps.values.filter { it.pkg == pkg && it.serial == user }
        // A package can have several launcher activities (Google: search and voice search); take the one Android
        // launches.
        val launch = packageManager.getLaunchIntentForPackage(pkg)?.component?.className
        return (mine.firstOrNull { it.cls == launch } ?: mine.firstOrNull())?.cls
    }

    /** An app's name by key, or a "shortcut:" action's shortcut name (see actionName). */
    fun appLabel(key: String): String? =
        shortcutAction(key)?.let { (p, id, u) ->
            pinnedShortcut(Item(0, 0, 0, pkg = p, shortcutId = id, user = u))?.shortLabel?.toString()
        } ?: app(key)?.let(::label)

    fun shortcutsFor(a: App): List<ShortcutInfo> = runCatching {
        launcherApps
            .getShortcuts(
                LauncherApps.ShortcutQuery()
                    .setPackage(a.pkg)
                    .setActivity(a.info.componentName)
                    .setQueryFlags(
                        LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST,
                    ),
                a.info.user,
            )
            .orEmpty()
            .sortedBy { it.rank }
            .take(4) // Launcher3's MAX_SHORTCUTS
    }
        .getOrDefault(emptyList())

    /**
     * Every app's shortcuts in every profile, for drawer search; none unless Vulcan is the default home (an Android
     * rule).
     */
    fun allShortcuts(): List<ShortcutInfo> {
        if (!runCatching { launcherApps.hasShortcutHostPermission() }.getOrDefault(false)) return emptyList()
        val query =
            LauncherApps.ShortcutQuery()
                .setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST,
                )
        // A locked or hidden profile is skipped so its shortcuts never leak into search (#176).
        return launcherApps.profiles.filterNot(::isProfileHidden).flatMap { u ->
            runCatching { launcherApps.getShortcuts(query, u).orEmpty() }.getOrDefault(emptyList())
        }
    }

    fun pinnedShortcut(item: Item): ShortcutInfo? {
        val u = userOfOrNull(item.user) ?: return null
        if (isProfileHidden(u)) return null
        return runCatching {
            launcherApps
                .getShortcuts(
                    LauncherApps.ShortcutQuery()
                        .setPackage(item.pkg)
                        .setShortcutIds(listOf(item.shortcutId))
                        .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED),
                    u,
                )
                ?.firstOrNull()
        }
            .getOrNull()
    }

    /** The shortcut a "shortcut:pkg/id/user" [code] opens, while its app still offers it; null otherwise. */
    fun shortcutOf(code: String): ShortcutInfo? {
        val (pkg, id, user) = shortcutAction(code) ?: return null
        val u = userOfOrNull(user) ?: return null
        if (isProfileHidden(u)) return null
        return runCatching {
            launcherApps.getShortcuts(
                LauncherApps.ShortcutQuery()
                    .setPackage(pkg)
                    .setShortcutIds(listOf(id))
                    .setQueryFlags(
                        LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                            LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                            LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED,
                    ),
                u,
            )
        }
            .getOrNull()
            ?.firstOrNull { it.isEnabled }
    }

    fun shortcutIcon(s: ShortcutInfo): Drawable =
        runCatching { launcherApps.getShortcutIconDrawable(s, resources.displayMetrics.densityDpi) }.getOrNull()
            ?: packageManager.defaultActivityIcon
}
