package dev.vulcanlauncher.model

import org.json.JSONObject

// The drawer's Recent tab (#166): when each app was last opened here, and the apps that tab lists.

/** data key: whether the drawer shows its built-in Recent tab. Off unless the user turns it on. */
const val RECENT_TAB = "recentTab"

/** data key: how many apps the Recent tab shows, one of [RECENT_LIMITS]. */
const val RECENT_TAB_LIMIT = "recentTabLimit"

/** data key: app key to when it was last opened from Vulcan (epoch ms), kept as a JSON object. */
const val RECENT_LAUNCHES = "recentLaunches"

/** The caps the Recent tab offers, smallest first: a few rows of a drawer, up to a screenful. */
val RECENT_LIMITS = listOf(8, 12, 16, 20, 24, 30)

/** [RECENT_TAB_LIMIT] until the user picks one. */
const val RECENT_LIMIT_DEFAULT = 16

/** How many launches are remembered: more than the largest cap, so a raised cap fills at once. */
const val RECENT_KEEP = 100

/** [v] as a cap offered by [RECENT_LIMITS]; the nearest one, and the default when nothing was stored. */
fun recentLimit(v: Int?): Int =
    v?.let { n -> RECENT_LIMITS.minByOrNull { kotlin.math.abs(it - n) } } ?: RECENT_LIMIT_DEFAULT

/**
 * The recent launches [s] holds, each app key to when it was last opened. Anything a restored or hand-edited file can
 * hold that isn't a time is left out, never thrown, as the drawer reads this on every open.
 */
fun recentLaunches(s: String?): Map<String, Long> =
// fallback: a value that isn't a JSON object reads as none
runCatching {
    JSONObject(s ?: "{}")
}
    .getOrElse { JSONObject() }
    .let { o ->
        LinkedHashMap<String, Long>().apply {
            val ks = o.keys()
            while (ks.hasNext()) {
                val k = ks.next()
                val at = o.optLong(k)
                if (at > 0) put(k, at)
            }
        }
    }

fun recentLaunchesJson(recents: Map<String, Long>): String =
    JSONObject().apply { recents.forEach { (k, at) -> put(k, at) } }.toString()

/** [recents] with [key] opened at [at], keeping the newest [keep]. */
fun recordRecent(recents: Map<String, Long>, key: String, at: Long, keep: Int = RECENT_KEEP): Map<String, Long> =
    (recents + (key to at))
        .entries
        .sortedByDescending { it.value }
        .take(keep.coerceAtLeast(1))
        .associate {
            it.key to it.value
        }

/**
 * Opens [key] at [at] in `usage`'s [RECENT_LAUNCHES], from what is stored now, keeping the newest [RECENT_KEEP]. Stored
 * in `usage` alongside `"launches"` so [Store.countLaunch] stays a 1-file async `apply()` with zero `dataRevision`
 * churn (#166).
 */
fun SavedEdit.recordRecent(key: String, at: Long) =
    usage.putString(
        RECENT_LAUNCHES,
        recentLaunchesJson(recordRecent(recentLaunches(current("usage").getString(RECENT_LAUNCHES, null)), key, at)),
    )

/**
 * The apps the Recent tab shows: [recents]' app keys, most recently opened first, leaving out those no longer
 * [installed], those [hidden] and Private Space's ([private]), at most [limit] of them. Recency is the order, so no
 * sort by name is applied on top.
 */
fun recentTabApps(
    recents: Map<String, Long>,
    installed: Set<String>,
    hidden: Set<String>,
    private: Set<String>,
    limit: Int,
): List<String> =
    recents.entries
        .filter { (k, _) -> k in installed && k !in hidden && k !in private }
        .sortedByDescending { it.value }
        .map { it.key }
        .take(limit.coerceAtLeast(0))
