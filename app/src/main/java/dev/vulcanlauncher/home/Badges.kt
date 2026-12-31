package dev.vulcanlauncher.home

import android.app.Notification
import android.app.Person
import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import dev.vulcanlauncher.AVATAR_EXTRA_KEYS
import dev.vulcanlauncher.BadgeService
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.badgeCount
import dev.vulcanlauncher.iconNeedsPackageContext
import dev.vulcanlauncher.icons.IconImage
import dev.vulcanlauncher.icons.IconView
import dev.vulcanlauncher.isSelfSender
import dev.vulcanlauncher.model.BadgeMode
import dev.vulcanlauncher.model.badgeMode

/** Maximum pixel size kept for a dynamic badge avatar in RAM (#277). */
internal const val MAX_BADGE_FACE_PX = 96

/** Maximum notifications per badged icon inspected when looking for a dynamic avatar face. */
private const val MAX_FACE_CANDIDATES = 5

/** Maximum badge face loads queued at once, so a hung provider can't grow the queue or `loading` forever. */
private const val MAX_PENDING_FACES = 8

/** Target `(w, h)` for downsampling a [w]×[h] badge bitmap to fit within [maxPx], or null when already small enough. */
internal fun badgeBitmapSize(w: Int, h: Int, maxPx: Int = MAX_BADGE_FACE_PX): Pair<Int, Int>? {
    if (w <= 0 || h <= 0 || (w <= maxPx && h <= maxPx)) return null
    val scale = maxPx.toFloat() / maxOf(w, h)
    return maxOf(1, (w * scale).toInt()) to maxOf(1, (h * scale).toInt())
}

/**
 * The face a dynamic badge shows, from the first of [tries] that has one, in order: who the notification is from (a
 * chat's sender), then its conversation, then its large icon. Null: the badge shows the count instead (#277).
 */
fun <T : Any> badgeFace(vararg tries: () -> T?): T? = tries.firstNotNullOfOrNull { runCatching(it).getOrNull() }

/** Notification badges on home's and the drawer's icons. Home keeps one, as `badges`. */
class Badges(private val a: MainActivity) {
    /** [pkgs]: redraw only icons badged by these packages; null redraws all. */
    fun update(pkgs: Set<String>? = null) {
        val on = a.looks.badgeMode().shows
        // Faces of notifications that are gone: their key and post time won't come back.
        val live = BadgeService.byPackage.values.flatMapTo(HashSet()) { list -> list.map(::faceKey) }
        icons.keys.retainAll(live)
        noFace.retainAll(live)
        for (v in a.iconViews) if (pkgs == null || v.badgeKey.split("|").any { it.substringBefore('/') in pkgs })
            show(v.image, if (on) v.badgeKey else "")
        // Open folder windows and the Now page build their own tiles, not through a.iconViews.
        a.overlays.panel
            ?.takeIf { it.kind == OverlayKind.FOLDER || it.kind == OverlayKind.NOW }
            ?.let {
                refreshIcons(it.view, pkgs, on)
            }
    }

    /** Re-badges every [IconView] inside [v], skipping keys from packages not in [pkgs]. */
    private fun refreshIcons(v: View, pkgs: Set<String>?, on: Boolean) {
        if (
            v is IconView &&
                v.badgeKey.isNotEmpty() &&
                (pkgs == null || v.badgeKey.split("|").any { it.substringBefore('/') in pkgs })
        )
            show(v.image, if (on) v.badgeKey else "")
        if (v is ViewGroup) for (i in 0 until v.childCount) refreshIcons(v.getChildAt(i), pkgs, on)
    }

    /**
     * Each notification's dynamic badge face, by [faceKey]: its key and when it was posted, the inputs of [face]. A new
     * message (a new sender) is a new post, so it is read again; anything else is read once, not on every bind.
     * Notifications with no face are tracked in [noFace] so failed lookups don't retry Binder IPC on every bind.
     */
    private val icons = HashMap<String, Drawable>()
    private val noFace = HashSet<String>()
    private val loading = HashSet<String>()
    private var loadGen = 0

    private fun faceKey(n: StatusBarNotification) = "${n.key}@${n.postTime}"

    fun show(image: IconImage, keys: String) {
        if (keys.isEmpty()) {
            image.badgeCount = 0
            image.badgeIcon = null
            return
        }
        val dynamic = a.looks.badgeMode() == BadgeMode.DYNAMIC
        val hidden = a.repo.hiddenBadges
        val distinct = keys.split("|").filterTo(LinkedHashSet()) { it.isNotEmpty() }
        val appKeys = distinct.filterTo(HashSet()) { '/' !in it }
        var count = 0
        // Every candidate notification paired with its profile-qualified pkgKey, newest first (#277): a newer
        // non-avatar
        // notification must not shadow a chat notification that carries an avatar, and work/Private profile faces must
        // redraw icons keyed as "$pkg#$serial".
        val candidates = ArrayList<Pair<String, StatusBarNotification>>()
        for (k in distinct) {
            val slash = k.indexOf('/')
            val pkgKey = if (slash >= 0) k.substring(0, slash) else k
            val shortcutId = if (slash >= 0) k.substring(slash + 1) else null
            // If a folder already holds the parent app, don't double-count its pinned shortcut too.
            if (shortcutId != null && pkgKey in appKeys) continue
            if (pkgKey in hidden) continue
            val all = BadgeService.byPackage[pkgKey] ?: continue
            val list = if (shortcutId != null) all.filter { it.notification?.shortcutId == shortcutId } else all
            if (list.isEmpty()) continue
            count += list.sumOf { it.badgeCount() }
            for (sbn in list) candidates.add(pkgKey to sbn)
        }
        candidates.sortByDescending { it.second.postTime }
        image.badgeCount = count
        image.badgeIcon =
            if (dynamic) {
                var face: Drawable? = null
                var toLoad: Pair<String, StatusBarNotification>? = null
                val limit = minOf(candidates.size, MAX_FACE_CANDIDATES)
                for (i in 0 until limit) {
                    val pair = candidates[i]
                    val fk = faceKey(pair.second)
                    val cached = icons[fk]
                    if (cached != null) {
                        face = cached
                        break
                    }
                    if (fk in noFace) continue
                    if (toLoad == null && fk !in loading) toLoad = pair
                }
                if (face == null && toLoad != null) loadFaceAsync(toLoad.second, toLoad.first)
                face
            } else null
    }

    /** Loads [sbn]'s badge face off the UI thread so drawer scroll and badge updates never block on IPC or decode. */
    private fun loadFaceAsync(sbn: StatusBarNotification, pkgKey: String) {
        val fk = faceKey(sbn)
        if (fk in loading || loading.size >= MAX_PENDING_FACES) return
        loading += fk
        val gen = loadGen
        val alive = a.lifetime.token()
        try {
            faceLoader.execute {
                if (!alive() || gen != loadGen) return@execute
                val loaded = runCatching { face(sbn) }.getOrNull()
                a.later {
                    if (!alive() || gen != loadGen) return@later
                    loading.remove(fk)
                    if (loaded != null) icons[fk] = loaded else noFace += fk
                    val touched = setOf(pkgKey)
                    update(touched)
                    a.drawerOrNull?.refreshBadges()
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            loading.remove(fk)
        }
    }

    private fun face(sbn: StatusBarNotification): Drawable? {
        val n = sbn.notification ?: return null
        // Lazily resolve the posting package's context only when an Icon actually needs it (personal profile only;
        // work-only packages cannot be opened via createPackageContext from the personal profile).
        var pkgContextResolved = false
        var pkgContext: Context? = null
        fun postingContext(): Context? {
            if (!pkgContextResolved) {
                pkgContextResolved = true
                if (sbn.user == Process.myUserHandle()) {
                    pkgContext = runCatching { a.createPackageContext(sbn.packageName, 0) }.getOrNull()
                }
            }
            return pkgContext
        }
        fun Icon.load(): Drawable? {
            fun loadWith(ctx: Context): Drawable? = runCatching { loadDrawable(ctx)?.let { shrink(it) } }.getOrNull()
            val needsPkg = Build.VERSION.SDK_INT >= 28 && iconNeedsPackageContext(type)
            if (!needsPkg) return loadWith(a)
            val ctx = postingContext() ?: a
            return loadWith(ctx) ?: if (ctx !== a) loadWith(a) else null
        }
        return badgeFace(
            { sender(n)?.load() },
            { conversation(sbn, n)?.let(::shrink) },
            { n.getLargeIcon()?.load() },
            { extraIcon(n, ::postingContext) },
        )
    }

    /** The newest incoming message's sender's picture, skipping the local user (`EXTRA_MESSAGING_PERSON`, #277). */
    @Suppress("DEPRECATION")
    private fun sender(n: Notification): Icon? {
        if (Build.VERSION.SDK_INT < 28) return null
        val extras = n.extras ?: return null
        val raw = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return null
        val self = runCatching { extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON) as? Person }.getOrNull()
        val selfKey = self?.key
        val selfName = self?.name?.toString()
        return raw.reversedArray().firstNotNullOfOrNull { item ->
            val p = (item as? Bundle)?.getParcelable("sender_person") as? Person ?: return@firstNotNullOfOrNull null
            if (isSelfSender(selfKey, selfName, p.key, p.name?.toString())) return@firstNotNullOfOrNull null
            p.icon
        }
    }

    /** The conversation shortcut's icon (a chat's avatar), which home may ask for as the default launcher. */
    private fun conversation(sbn: StatusBarNotification, n: Notification): Drawable? {
        val id = n.shortcutId ?: return null
        var flags =
            LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
        if (Build.VERSION.SDK_INT >= 30) flags = flags or LauncherApps.ShortcutQuery.FLAG_MATCH_CACHED
        val q = LauncherApps.ShortcutQuery().setPackage(sbn.packageName).setShortcutIds(listOf(id)).setQueryFlags(flags)
        val info = a.launcherApps.getShortcuts(q, sbn.user)?.firstOrNull() ?: return null
        return a.launcherApps.getShortcutIconDrawable(info, a.resources.displayMetrics.densityDpi)
    }

    /**
     * An avatar carried in the notification extras rather than through setLargeIcon (#277): Telegram forks such as
     * Forkgram set EXTRA_LARGE_ICON / EXTRA_LARGE_ICON_BIG directly, leaving getLargeIcon() null.
     */
    @Suppress("DEPRECATION")
    private fun extraIcon(n: Notification, postingContext: () -> Context?): Drawable? {
        val extras = n.extras ?: return null
        for (key in AVATAR_EXTRA_KEYS) {
            val obj = runCatching { extras.get(key) }.getOrNull() ?: continue
            when (obj) {
                is Icon -> {
                    val needsPkg = Build.VERSION.SDK_INT >= 28 && iconNeedsPackageContext(obj.type)
                    val ctx = if (needsPkg) postingContext() ?: a else a
                    val d =
                        runCatching { obj.loadDrawable(ctx)?.let { shrink(it) } }.getOrNull()
                            ?: if (ctx !== a) runCatching { obj.loadDrawable(a)?.let { shrink(it) } }.getOrNull()
                            else null
                    if (d != null) return d
                }
                is Bitmap -> return BitmapDrawable(a.resources, downscale(obj))
                is Drawable -> return shrink(obj)
            }
        }
        return null
    }

    /** Caps cached bitmap drawables to [MAX_BADGE_FACE_PX] so full-res avatars never bloat RAM (#277). */
    private fun shrink(d: Drawable): Drawable {
        val bmp = (d as? BitmapDrawable)?.bitmap
        if (bmp != null) {
            val scaled = downscale(bmp)
            return if (scaled === bmp) d else BitmapDrawable(a.resources, scaled)
        }
        val iw = d.intrinsicWidth.takeIf { it > 0 } ?: MAX_BADGE_FACE_PX
        val ih = d.intrinsicHeight.takeIf { it > 0 } ?: MAX_BADGE_FACE_PX
        val (w, h) = badgeBitmapSize(iw, ih) ?: (iw to ih)
        val out = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return d
        val old = Rect(d.bounds)
        return try {
            val ok = runCatching {
                d.setBounds(0, 0, w, h)
                d.draw(Canvas(out))
            }
                .isSuccess
            if (ok) BitmapDrawable(a.resources, out)
            else {
                out.recycle()
                d
            }
        } finally {
            d.bounds = old
        }
    }

    private fun downscale(bmp: Bitmap): Bitmap {
        val (w, h) = badgeBitmapSize(bmp.width, bmp.height) ?: return bmp
        return runCatching { Bitmap.createScaledBitmap(bmp, w, h, true) }.getOrDefault(bmp)
    }

    /** Drops badge face references held by existing views so trim actually releases badge bitmaps. */
    private fun clearFaces(v: View) {
        if (v is IconView) v.image.badgeIcon = null
        else if (v is ViewGroup) for (i in 0 until v.childCount) clearFaces(v.getChildAt(i))
    }

    /** Forgets the loaded badge faces, under memory pressure. */
    fun clear() {
        loadGen++
        icons.clear()
        noFace.clear()
        loading.clear()
        for (v in a.iconViews) v.image.badgeIcon = null
        a.overlays.panel?.view?.let(::clearFaces)
    }

    companion object {
        private val faceLoader =
            java.util.concurrent.ThreadPoolExecutor(
                1,
                1,
                0L,
                java.util.concurrent.TimeUnit.MILLISECONDS,
                java.util.concurrent.ArrayBlockingQueue(MAX_PENDING_FACES),
            ) { r ->
                Thread(r, "vulcan-badge-faces").apply { isDaemon = true }
            }
    }
}
