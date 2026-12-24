package dev.vulcanlauncher.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** Store.data key holding Mindful Pause & Focus Mode settings as JSON. */
const val MINDFUL_CONFIG_KEY = "mindfulConfig"

/** Store.usage key holding today's per-app local launch counts as JSON (`{"day":"YYYY-MM-DD","counts":{...}}`). */
const val DAILY_LAUNCHES_KEY = "dailyLaunches"

/** Supported pause countdown durations in seconds. */
val MINDFUL_DELAY_STEPS = listOf(3, 5, 10)

/** How Focus Mode visually treats selected distracting apps on home and in the drawer. */
enum class FocusStyle(val key: String) {
    DIM("dim"),
    HIDE("hide");

    companion object {
        fun of(v: String?): FocusStyle = entries.firstOrNull { it.key == v } ?: DIM
    }
}

/**
 * Local-only Mindful Pause & Focus Mode configuration (zero network, zero UsageStats permission).
 *
 * - [pauseEnabled]: whether [pausedApps] pause briefly before opening.
 * - [delaySec]: countdown length in seconds (3, 5, or 10).
 * - [pausedApps]: app keys (`pkg/cls/user`) that trigger the mindful pause sheet.
 * - [focusActive]: whether Focus Mode is currently switched on.
 * - [focusStyle]: whether [focusApps] are dimmed monochrome ([FocusStyle.DIM]) or hidden ([FocusStyle.HIDE]) while
 *   Focus Mode is active.
 * - [focusApps]: app keys treated as distracting during Focus Mode (also paused if opened via search).
 */
data class MindfulConfig(
    val pauseEnabled: Boolean = true,
    val delaySec: Int = 5,
    val pausedApps: Set<String> = emptySet(),
    val focusActive: Boolean = false,
    val focusStyle: FocusStyle = FocusStyle.DIM,
    val focusApps: Set<String> = emptySet(),
)

/** Snaps [sec] to the nearest supported duration in [MINDFUL_DELAY_STEPS]. */
fun normalizeMindfulDelay(sec: Int): Int =
    when {
        sec <= 3 -> 3
        sec >= 10 -> 10
        sec <= 7 -> 5
        else -> 10
    }

/** Encodes [config] into compact JSON for [MINDFUL_CONFIG_KEY]. */
fun encodeMindfulConfig(config: MindfulConfig): String =
    JSONObject()
        .put("pauseEnabled", config.pauseEnabled)
        .put("delaySec", normalizeMindfulDelay(config.delaySec))
        .put("pausedApps", JSONArray(config.pausedApps.sorted()))
        .put("focusActive", config.focusActive)
        .put("focusStyle", config.focusStyle.key)
        .put("focusApps", JSONArray(config.focusApps.sorted()))
        .toString()

/** Decodes [raw] JSON into a bounded [MindfulConfig]; returns defaults on null or corrupt input. */
fun decodeMindfulConfig(raw: String?): MindfulConfig {
    if (raw.isNullOrBlank()) return MindfulConfig()
    return runCatching {
            val o = JSONObject(raw)
            fun readSet(name: String): Set<String> {
                val arr = o.optJSONArray(name) ?: return emptySet()
                val out = LinkedHashSet<String>()
                for (i in 0 until minOf(arr.length(), 500)) {
                    val v = arr.opt(i)
                    if (v is String && v.isNotBlank()) out.add(v.take(256))
                }
                return out
            }
            MindfulConfig(
                pauseEnabled = o.optBoolean("pauseEnabled", true),
                delaySec = normalizeMindfulDelay(o.optInt("delaySec", 5)),
                pausedApps = readSet("pausedApps"),
                focusActive = o.optBoolean("focusActive", false),
                focusStyle = FocusStyle.of(o.optString("focusStyle", "dim")),
                focusApps = readSet("focusApps"),
            )
        }
        .getOrDefault(MindfulConfig())
}

/** Whether opening [appKey] should show the mindful pause countdown before launching. */
fun shouldPauseApp(config: MindfulConfig, appKey: String): Boolean =
    (config.pauseEnabled && appKey in config.pausedApps) || (config.focusActive && appKey in config.focusApps)

/** Whether [appKey] is hidden from home and drawer browsing while Focus Mode is active. */
fun isFocusHidden(config: MindfulConfig, appKey: String): Boolean =
    config.focusActive && config.focusStyle == FocusStyle.HIDE && appKey in config.focusApps

/** Whether [appKey] should appear dimmed monochrome while Focus Mode is active. */
fun isFocusDimmed(config: MindfulConfig, appKey: String): Boolean =
    config.focusActive && config.focusStyle == FocusStyle.DIM && appKey in config.focusApps

/** Today's local date key (`YYYY-MM-DD`) for resetting daily local launch counts without extra permissions. */
fun localDayKey(nowMs: Long = System.currentTimeMillis()): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))

/** Returns how many times [appKey] was launched via Vulcan on [day] from stored [raw] JSON. */
fun dailyLaunchCount(raw: String?, day: String, appKey: String): Int {
    if (raw.isNullOrBlank() || appKey.isEmpty()) return 0
    return runCatching {
            val o = JSONObject(raw)
            if (o.optString("day") != day) 0 else o.optJSONObject("counts")?.optInt(appKey, 0)?.coerceAtLeast(0) ?: 0
        }
        .getOrDefault(0)
}

/** Increments [appKey]'s launch count for [day] (resetting prior days automatically); returns `(newJson, newCount)`. */
fun incrementDailyLaunch(raw: String?, day: String, appKey: String): Pair<String, Int> {
    val counts = runCatching {
        val o = JSONObject(raw ?: "")
        if (o.optString("day") == day) o.optJSONObject("counts") ?: JSONObject() else JSONObject()
    }
        .getOrElse { JSONObject() }
    val next = counts.optInt(appKey, 0).coerceAtLeast(0) + 1
    counts.put(appKey, next)
    val encoded = JSONObject().put("day", day).put("counts", counts).toString()
    return encoded to next
}
