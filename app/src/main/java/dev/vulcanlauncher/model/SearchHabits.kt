package dev.vulcanlauncher.model

import kotlin.math.pow
import org.json.JSONArray
import org.json.JSONObject

// ---- Sesame-style search habits, frecency decay, and exact-match auto-launch guards. Pure logic. ----

const val SEARCH_HABITS_KEY = "searchHabits"
const val MAX_SEARCH_HABITS = 200
const val HABIT_MIN_COUNT = 2
const val FRECENCY_HALF_LIFE_DAYS = 14.0
const val FRECENCY_UNKNOWN_AGE_FACTOR = 0.25
const val MAX_INLINE_SHORTCUTS = 3
const val MIN_SHORTCUT_QUERY_LEN = 2
const val MIN_AUTO_LAUNCH_QUERY_LEN = 2

private const val MS_PER_DAY = 86_400_000.0
private const val HABIT_KEY_MAX_LEN = 64
private const val HABIT_TARGET_MAX_LEN = 200
private const val DECAY_BASE = 0.5

/** One learned `(normalizedQuery → targetKey)` preference kept locally in `Store.usage`. */
data class SearchHabit(
    val query: String,
    val targetKey: String,
    val count: Int,
    val lastUsedMs: Long,
)

/** Parses locally stored habits, discarding malformed entries and keeping the newest [MAX_SEARCH_HABITS]. */
fun habitsFromJson(raw: String?): List<SearchHabit> {
    if (raw.isNullOrBlank()) return emptyList()
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    val out = ArrayList<SearchHabit>(minOf(arr.length(), MAX_SEARCH_HABITS))
    var sorted = true
    var prevTs = Long.MAX_VALUE
    for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val entry = parseHabitEntry(obj) ?: continue
        if (entry.lastUsedMs > prevTs) sorted = false
        prevTs = entry.lastUsedMs
        out.add(entry)
    }
    if (sorted) return if (out.size > MAX_SEARCH_HABITS) out.subList(0, MAX_SEARCH_HABITS) else out
    return out.sortedByDescending { it.lastUsedMs }.take(MAX_SEARCH_HABITS)
}

private fun parseHabitEntry(obj: JSONObject): SearchHabit? {
    val query = searchForm(obj.optString("q")).take(HABIT_KEY_MAX_LEN)
    val target = obj.optString("k").trim().take(HABIT_TARGET_MAX_LEN)
    val count = obj.optInt("c", 0)
    val lastUsedMs = obj.optLong("t", 0L).coerceAtLeast(0L)
    if (query.isEmpty() || target.isEmpty() || count <= 0) return null
    return SearchHabit(query, target, count, lastUsedMs)
}

fun habitsToJson(entries: List<SearchHabit>): String =
    JSONArray(
            entries.map { habit ->
                JSONObject()
                    .put("q", habit.query)
                    .put("k", habit.targetKey)
                    .put("c", habit.count)
                    .put("t", habit.lastUsedMs)
            },
        )
        .toString()

/**
 * Records that the user picked [targetKey] for [rawQuery] at [nowMs] in a single pass, incrementing existing count or
 * inserting a new entry and evicting least-recently-used entries past [limit].
 */
fun recordHabit(
    existing: List<SearchHabit>,
    rawQuery: String,
    targetKey: String,
    nowMs: Long,
    limit: Int = MAX_SEARCH_HABITS,
): List<SearchHabit> {
    val query = searchForm(rawQuery).take(HABIT_KEY_MAX_LEN)
    val target = targetKey.trim().take(HABIT_TARGET_MAX_LEN)
    if (query.isEmpty() || target.isEmpty()) return existing
    val cap = limit.coerceAtLeast(1)
    val ts = nowMs.coerceAtLeast(0L)
    var prevCount = 0
    val out = ArrayList<SearchHabit>(minOf(existing.size + 1, cap))
    out.add(SearchHabit(query, target, 1, ts))
    var sorted = true
    var prevTs = ts
    for (habit in existing) {
        if (habit.query == query && habit.targetKey == target) {
            prevCount = habit.count
            continue
        }
        if (out.size >= cap) continue
        if (habit.lastUsedMs > prevTs) sorted = false
        prevTs = habit.lastUsedMs
        out.add(habit)
    }
    if (prevCount > 0) out[0] = SearchHabit(query, target, prevCount + 1, ts)
    return if (sorted) out else out.sortedByDescending { it.lastUsedMs }.take(cap)
}

/**
 * Indexes [habits] into `normalizedQuery → (targetKey → count)` once for O(1) keystroke lookups, keeping only habits
 * meeting [minCount].
 */
fun indexHabitsByQuery(
    habits: List<SearchHabit>,
    minCount: Int = HABIT_MIN_COUNT,
): Map<String, Map<String, Int>> {
    if (habits.isEmpty()) return emptyMap()
    val index = HashMap<String, HashMap<String, Int>>()
    for (habit in habits) {
        if (habit.count < minCount) continue
        index.getOrPut(habit.query) { HashMap() }[habit.targetKey] = habit.count
    }
    return index
}

/** Returns `targetKey → count` for [normalizedQuery], keeping only habits with at least [minCount] picks. */
fun habitCountsForQuery(
    habits: List<SearchHabit>,
    normalizedQuery: String,
    minCount: Int = HABIT_MIN_COUNT,
): Map<String, Int> {
    if (normalizedQuery.isEmpty() || habits.isEmpty()) return emptyMap()
    val out = HashMap<String, Int>()
    for (habit in habits) {
        if (habit.query == normalizedQuery && habit.count >= minCount) {
            out[habit.targetKey] = habit.count
        }
    }
    return out
}

/**
 * Time-decayed frequency × recency score: halves every [halfLifeDays] since [lastOpenedMs]. Apps whose timestamp is
 * unknown (older than `Store.recentLaunches()`'s cap) or in the future fall back to [FRECENCY_UNKNOWN_AGE_FACTOR].
 */
fun frecencyScore(
    launches: Int,
    lastOpenedMs: Long,
    nowMs: Long,
    halfLifeDays: Double = FRECENCY_HALF_LIFE_DAYS,
): Double {
    if (launches <= 0) return 0.0
    if (lastOpenedMs <= 0L || lastOpenedMs > nowMs || halfLifeDays <= 0.0) {
        return launches * FRECENCY_UNKNOWN_AGE_FACTOR
    }
    val ageDays = (nowMs - lastOpenedMs) / MS_PER_DAY
    return launches * DECAY_BASE.pow(ageDays / halfLifeDays)
}

/** Inputs for [shouldAutoLaunchExact] (grouped for Sonar S107). */
data class AutoLaunchCheck(
    val enabled: Boolean,
    val typedForward: Boolean,
    val pinned: Boolean,
    val hasEngine: Boolean,
    val inAppScope: Boolean,
    val normalizedQuery: String,
    val matchCount: Int,
)

/**
 * Whether typing should auto-launch the single matched app: requires forward typing, no active scope/engine filter, a
 * unique exact label or nickname hit, and no competing quick answer or command.
 */
fun shouldAutoLaunchExact(check: AutoLaunchCheck, exactMatch: Boolean, hasCompetingHit: Boolean): Boolean =
    check.enabled &&
        check.typedForward &&
        !check.pinned &&
        !check.hasEngine &&
        check.inAppScope &&
        check.normalizedQuery.length >= MIN_AUTO_LAUNCH_QUERY_LEN &&
        check.matchCount == 1 &&
        exactMatch &&
        !hasCompetingHit
