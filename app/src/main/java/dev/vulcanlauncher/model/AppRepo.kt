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
import dev.vulcanlauncher.icons.Icons
import org.json.JSONObject

/** A launchable app from any profile (personal or work). [serial] is the profile's UserManager serial number. */
class App(val info: LauncherActivityInfo, val serial: Long, labelOf: (App) -> String) {
    val pkg: String = info.componentName.packageName
    val cls: String = info.componentName.className
    val key = appKey(pkg, cls, serial)
    /**
     * The app's own label. Cached: each LauncherActivityInfo.getLabel() loads the app's resources, and sorting asks
     * often.
     */
    val title: String by lazy(LazyThreadSafetyMode.NONE) { labelOf(this) }
}

/** Device RAM tier used to size in-memory caches and background retention without adding a user toggle. */
enum class MemoryTier {
    LOW,
    MID,
    HIGH,
}

/**
 * Memory and visual-continuity budget derived from the device's physical RAM ([memoryBudget]).
 *
 * Treated as a ceiling rather than a race to zero: keeping one to two drawer screens warm across ordinary app switches
 * costs ~4–16 MB of GPU/RAM while making returning to home and opening the drawer instant.
 */
data class MemoryBudget(
    val tier: MemoryTier,
    val iconCacheActive: Int,
    val iconCacheHidden: Int,
    val iconCacheBackground: Int,
    val overscroll: Boolean,
)

/**
 * Picks a [MemoryBudget] from total physical RAM ([totalMemBytes]) and `ActivityManager.isLowRamDevice`. Thresholds
 * account for kernel/modem DRAM carveouts (an 8 GB phone reports ~6.9–7.2 GB usable `totalMem`, a 4 GB phone ~3.6 GB).
 *
 * On Android 14+, `TRIM_MEMORY_BACKGROUND` is the only background pressure callback the OS delivers (`COMPLETE` is
 * gone), and `releaseViews = true` already tears down hidden drawer views while home/dock `IconView`s keep strong
 * references to their own drawables — so `iconCacheBackground = 0` frees all drawer GPU buffers on real pressure
 * without slowing return to home.
 */
fun memoryBudget(totalMemBytes: Long, lowRam: Boolean): MemoryBudget =
    when {
        lowRam || totalMemBytes <= 3_200_000_000L ->
            MemoryBudget(
                tier = MemoryTier.LOW,
                iconCacheActive = 48,
                iconCacheHidden = 16,
                iconCacheBackground = 0,
                overscroll = false,
            )
        totalMemBytes <= 6_200_000_000L ->
            MemoryBudget(
                tier = MemoryTier.MID,
                iconCacheActive = 128,
                iconCacheHidden = 48,
                iconCacheBackground = 0,
                overscroll = false,
            )
        else ->
            MemoryBudget(
                tier = MemoryTier.HIGH,
                iconCacheActive = 200,
                iconCacheHidden = 64,
                iconCacheBackground = 0,
                overscroll = true,
            )
    }

internal const val ICON_PRIORITY_VISIBLE = 0
internal const val ICON_PRIORITY_PREFETCH = 1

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
     * ([Icons.signature]) drops the ones held: any other setting keeps them, so home isn't drawn from disk again
     * (#100).
     */
    fun restyle(icons: Icons) =
        synchronized(this) {
            val same = ::icons.isInitialized && this.icons.signature == icons.signature
            this.icons = icons
            if (same) return@synchronized
            if (::appCache.isInitialized) appCache.cancel()
            appCache =
                AppCache(context, icons.signature) { synchronized(this@AppRepo) { this@AppRepo.icons }.dropPacks() }
            generation++
            restyled = true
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
    /** Counts [restyle]s: an icon the worker thread began in the old style must not land in the new style's cache. */
    private var generation = 0

    /** Trims [iconCache] to the warm-return ceiling for ordinary app switches (`onStop` / `TRIM_MEMORY_UI_HIDDEN`). */
    fun trimHidden(): Boolean = trimTo(memoryBudget.iconCacheHidden)

    /** Trims [iconCache] to the lower background floor when the OS signals real memory pressure. */
    fun trimBackground(): Boolean = trimTo(memoryBudget.iconCacheBackground)

    /** Evicts every icon from [iconCache] (critical/complete memory pressure). */
    fun evictAllIcons(): Boolean = trimTo(0)

    private fun trimTo(limit: Int): Boolean {
        val had = iconCache.size()
        if (limit <= 0) iconCache.evictAll() else iconCache.trimToSize(limit)
        return iconCache.size() < had
    }

    /** The launcher activities of [pkg] in profile [user]. */
    fun activities(pkg: String, user: UserHandle) =
        launcherApps.getActivityList(pkg, user).map { App(it, serial(user), appCache::label) }

    /** The packages whose icon shows today's date. */
    val datedPackages
        get() = dateIcons.keys.map { it.substringBefore('/') }.distinct()

    @Volatile
    var apps = mapOf<String, App>()
        private set

    @Volatile
    var customs = JSONObject()
        private set

    /** Bounded and thread-safe (LruCache locks internally), so prefetch can fill it off the UI thread. */
    private val iconCache = android.util.LruCache<String, Drawable>(memoryBudget.iconCacheActive)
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
        pendingPrefetch.clear()
        dateIconsVerify?.let(ui::removeCallbacks)
        dateIconsVerify = null
        keepOnlyTask?.let(ui::removeCallbacks)
        keepOnlyTask = null
        if (::appCache.isInitialized) appCache.cancel()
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

    private fun readDateIconsCache(): Map<String, Int>? = runCatching {
        if (!dateIconsFile.exists()) return null
        java.io.DataInputStream(dateIconsFile.inputStream().buffered()).use { s ->
            if (s.readUTF() != android.os.Build.FINGERPRINT) return null
            val n = s.readInt()
            val out = HashMap<String, Int>(n)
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

    /** [changed]: the only packages whose icons may have changed; null drops every cached icon. */
    fun loadApps(
        changed: Collection<String>? = null,
        prefetched: java.util.concurrent.Future<PrefetchedApps>? = null,
    ) {
        val pre = prefetched?.let {
            runCatching { it.get(500L, java.util.concurrent.TimeUnit.MILLISECONDS) }
                .onFailure { _ -> it.cancel(false) }
                .getOrNull()
        }
        val profiles = pre?.profiles ?: launcherApps.profiles
        spaces.load(profiles)
        // A locked Private Space shows none of its apps, anywhere.
        apps =
            profiles
                .filter { it != spaces.privateUser || !spaces.privateLocked }
                .flatMap { user ->
                    val pair = pre?.byProfile?.get(user)
                    val s = pair?.first ?: serial(user)
                    val list = pair?.second ?: launcherApps.getActivityList(null, user)
                    list.map { App(it, s, appCache::label) }
                } // one binder call per profile, not per app
                .filter { it.pkg != context.packageName }
                .associateBy { it.key }
        val customsWere = customs.toString()
        customs = store.obj("custom")
        // ponytail: personal profile only (PackageManager sees one user); a work-profile calendar keeps its static
        // icon.
        if (changed != null && changed.isNotEmpty() && dateIconsLoaded) {
            val changedSet = if (changed is Set<String>) changed else changed.toSet()
            val updated = HashMap(dateIcons)
            updated.keys.removeAll { it.substringBefore('/') in changedSet }
            for (pkg in changedSet) {
                val res =
                    packageManager.queryIntentActivities(
                        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg),
                        PackageManager.GET_META_DATA,
                    )
                updated.putAll(extractDateIcons(res))
            }
            if (updated != dateIcons) {
                dateIcons = updated
                dateIconsVersion++
                writeDateIconsCache(updated)
            }
        } else if (!dateIconsLoaded) {
            val cached = readDateIconsCache()
            if (cached != null) {
                dateIcons = cached
                dateIconsLoaded = true
                val ver = dateIconsVersion
                // Verify off the UI thread on the background maintenance lane so cold start skips the full
                // GET_META_DATA binder scan and visible drawer icon decodes can never stall behind it.
                val task = Runnable {
                    if (destroyed) return@Runnable
                    maintenanceLoader.execute {
                        if (destroyed) return@execute
                        val fresh = runCatching { queryAllDateIcons() }.getOrNull() ?: return@execute
                        ui.post {
                            if (destroyed || dateIconsVersion != ver || fresh == dateIcons) return@post
                            val diffPkgs = HashSet<String>()
                            for (k in dateIcons.keys) if (fresh[k] != dateIcons[k]) diffPkgs.add(k.substringBefore('/'))
                            for (k in fresh.keys) if (dateIcons[k] != fresh[k]) diffPkgs.add(k.substringBefore('/'))
                            dateIcons = fresh
                            dateIconsVersion++
                            if (diffPkgs.isNotEmpty()) {
                                synchronized(this) { generation++ }
                                iconCache
                                    .snapshot()
                                    .keys
                                    .filter { it.substringBefore('/') in diffPkgs }
                                    .forEach(iconCache::remove)
                                appCache.forget(diffPkgs)
                                onDateIconsChanged?.invoke()
                            }
                            writeDateIconsCache(fresh)
                        }
                    }
                }
                dateIconsVerify = task
                ui.postDelayed(task, 4000L)
            } else {
                dateIcons = queryAllDateIcons()
                dateIconsLoaded = true
                dateIconsVersion++
                writeDateIconsCache(dateIcons)
            }
        }
        if (changed == null) {
            // Held icons stay good unless their style or a custom icon (a restored backup) changed.
            if (restyled || customs.toString() != customsWere) iconCache.evictAll()
            restyled = false
            // Defer disk-cache pruning past startup so cold start doesn't spawn the cache writer thread or scan
            // cacheDir/apps/ while home is decoding visible icons.
            keepOnlyTask?.let(ui::removeCallbacks)
            val task = Runnable {
                keepOnlyTask = null
                if (!destroyed) appCache.keepOnly(apps.keys.toSet())
            }
            keepOnlyTask = task
            ui.postDelayed(task, 4000L)
        } else {
            val changedSet = if (changed is Set<String>) changed else changed.toSet()
            iconCache.snapshot().keys.filter { it.substringBefore('/') in changedSet }.forEach(iconCache::remove)
            appCache.forget(changedSet)
        }
    }

    /**
     * Whether [item]'s package is gone for good: Android says it isn't installed for that profile, or the profile was
     * removed. Anything uncertain (on an unmounted SD card, mid-update, disabled, a paused or locked profile) counts as
     * there, so its icon comes back when the app does.
     */
    fun uninstalled(item: Item): Boolean {
        if (apps.values.any { it.pkg == item.pkg && it.serial == item.user }) return false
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
        if (user == spaces.privateUser && spaces.privateLocked) return null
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
        val d =
            icons.get(item.pkg, item.cls, custom) {
                packageManager.getUserBadgedIcon(packageManager.getApplicationIcon(info), userOf(item.user))
            }
        // A custom icon is one drawable shared by every item that wears it: grey a copy.
        return info.loadLabel(packageManager) to greyed(d.constantState?.newDrawable(resources) ?: d)
    }

    fun label(a: App): String = customs.optJSONObject(a.key)?.optString("label")?.takeIf { it.isNotEmpty() } ?: a.title

    /** A paused work profile's apps show greyed out, as in Launcher3 (#73). */
    fun icon(a: App): Drawable =
        baseIcon(a).let { d ->
            if (spaces.state(a.info.user) != SpaceState.OFF) d else greyed(d.constantState!!.newDrawable(resources))
        }

    private fun greyed(d: Drawable) =
        d.mutate().apply {
            colorFilter = greyFilter
            alpha = 140
        }

    /**
     * Each pinned shortcut's last real icon: a paused profile can't be asked for it, and just after it resumes it still
     * can't (#103).
     */
    private val shortcutFaces = HashMap<String, Drawable.ConstantState>()

    fun shortcutFace(item: Item, s: ShortcutInfo?): Drawable? {
        val key = "${item.user}/${item.pkg}/${item.shortcutId}"
        s?.let {
                runCatching { launcherApps.getShortcutBadgedIconDrawable(it, resources.displayMetrics.densityDpi) }
                    .getOrNull()
            }
            ?.let { d -> d.constantState?.let { shortcutFaces[key] = it } ?: return d }
        // Not seen since Vulcan started (#103): its app's icon, as Launcher3 shows it, not Android's generic one.
        val d =
            shortcutFaces[key]?.newDrawable(resources)
                ?: return userOf(item.user)
                    .let { u -> apps.values.firstOrNull { it.pkg == item.pkg && it.info.user == u } }
                    ?.let(::icon)
        return if (spaces.state(userOf(item.user)) == SpaceState.OFF) greyed(d) else d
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

    private fun baseIcon(a: App): Drawable =
        iconCache.get(a.key)
            ?: run {
                val custom = synchronized(customs) { customs.optJSONObject(a.key)?.optString("icon") } ?: ""
                // Icons.get always ends in a flat bitmap. Decoded outside any lock: prefetch runs this on a worker
                // thread
                // while the UI thread may decode the same icon, so a duplicate decode is merged by the put below.
                val dated = dateIcons["${a.pkg}/${a.cls}"]?.takeIf { a.info.user == Process.myUserHandle() }
                val day =
                    if (dated != null) java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_MONTH) else 0
                // A date icon's disk entry also holds the day it shows, so tomorrow draws afresh.
                val (gen, icons, appCache) = synchronized(this) { Triple(generation, icons, appCache) }
                val d =
                    BitmapDrawable(
                        resources,
                        hardware(
                            appCache.icon(
                                a,
                                if (dated == null) custom else "$custom|day$day",
                                ownsBitmap = custom.isEmpty(),
                            ) {
                                (icons.get(a.pkg, a.cls, custom) {
                                        dated?.takeIf { it != 0 }?.let { dateIcon(a, it, day) }
                                            ?: a.info.getBadgedIcon(0)
                                    } as BitmapDrawable)
                                    .bitmap
                            },
                        ),
                    )
                if (gen == synchronized(this) { generation }) iconCache.put(a.key, d)
                d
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

    /** Returns [a]'s icon from memory without decoding, applying work-profile greying if paused, or null on a miss. */
    fun cachedIcon(a: App): Drawable? =
        iconCache.get(a.key)?.let { d ->
            if (spaces.state(a.info.user) != SpaceState.OFF) d else greyed(d.constantState!!.newDrawable(resources))
        }

    private val pendingPrefetch = java.util.concurrent.ConcurrentHashMap<String, () -> Boolean>()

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
                        val d = icon(a)
                        ui.post { if (!destroyed && stillNeeded()) ready(d) }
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
        for (app in apps) {
            if (iconCache.get(app.key) != null) continue
            val prev = pendingPrefetch[app.key]
            if (prev != null && prev()) continue
            pendingPrefetch[app.key] = stillNeeded
            iconLoader.execute(
                IconTask(ICON_PRIORITY_PREFETCH, taskSeq.incrementAndGet()) {
                    try {
                        if (!destroyed && stillNeeded() && iconCache.get(app.key) == null) icon(app)
                    } finally {
                        pendingPrefetch.remove(app.key, stillNeeded)
                    }
                },
            )
        }
    }

    companion object {
        private val greyFilter =
            android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })

        private val taskSeq = java.util.concurrent.atomic.AtomicLong(0L)
        private val iconThreadCount = java.util.concurrent.atomic.AtomicInteger(0)

        private class IconTask(private val priority: Int, private val seq: Long, private val body: () -> Unit) :
            Runnable, Comparable<IconTask> {
            override fun run() = body()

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
        } ?: apps[key]?.let(::label)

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
        // A locked profile throws; its shortcuts are left out.
        return launcherApps.profiles.flatMap { u ->
            runCatching { launcherApps.getShortcuts(query, u).orEmpty() }.getOrDefault(emptyList())
        }
    }

    fun pinnedShortcut(item: Item): ShortcutInfo? = runCatching {
        launcherApps
            .getShortcuts(
                LauncherApps.ShortcutQuery()
                    .setPackage(item.pkg)
                    .setShortcutIds(listOf(item.shortcutId))
                    .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED),
                userOf(item.user),
            )
            ?.firstOrNull()
    }
        .getOrNull()

    fun shortcutIcon(s: ShortcutInfo): Drawable =
        runCatching { launcherApps.getShortcutIconDrawable(s, resources.displayMetrics.densityDpi) }.getOrNull()
            ?: packageManager.defaultActivityIcon
}
