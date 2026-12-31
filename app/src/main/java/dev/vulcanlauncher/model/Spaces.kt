package dev.vulcanlauncher.model

import android.content.pm.LauncherApps
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager

// The one owner of profiles (work, Private Space, clones) and hidden apps: what kind each profile is, whether it is
// on, and where an app may show. Lists ask here instead of deciding for themselves.

/**
 * CLONE: any second space that isn't work or private. Its apps show with the personal ones and it is never paused.
 * UNKNOWN: Android 15+ profile whose userType could not be queried (e.g. Private Space when not default home); kept
 * hidden so locked Private Space apps never leak into Work or suggestions.
 */
enum class Profile {
    PERSONAL,
    WORK,
    PRIVATE,
    CLONE,
    UNKNOWN,
}

/** OFF: paused (work) or locked (Private Space). CHANGING: switched on, its storage not unlocked yet. */
enum class SpaceState {
    ON,
    OFF,
    CHANGING,
}

/**
 * Where an app may show: the drawer's lists, search results, and what Vulcan offers unasked (most used, Now page,
 * suggested folders).
 */
enum class Surface {
    DRAWER,
    SEARCH,
    SUGGEST,
}

/** The drawer's tab key for Private Space, as a gesture's action and the drawer's own tab use it. */
const val PRIVATE_TAB = "private"

/**
 * Whether the drawer's tab bar shows the Private Space tab (#149). Kept as a section at the bottom of All apps (as
 * Lawnchair and Supernova do) the tab is hidden, unless All apps is hidden too and the section has nothing to sit
 * under, or that tab is the one open (reached from a gesture), so it can still be left.
 */
fun privateTabInBar(hasPrivate: Boolean, atBottom: Boolean, allApps: Boolean, current: String) =
    hasPrivate && !(atBottom && allApps && current != PRIVATE_TAB)

/** What asking Android to pause or resume came to, best first. ASKED: Android shows its own unlock prompt. */
enum class Outcome {
    DONE,
    NOT_HOME,
    FAILED,
    ASKED,
}

/**
 * The kind of a profile. [type] is Android's user type (LauncherUserInfo.userType, Android 15+; null before), [id] the
 * user id. A clone profile (Dual Messenger, Dual apps) holds second copies of personal apps: it isn't work. On Android
 * 15+ ([typedApi] = true), a missing [type] never falls back to [Profile.WORK] so a locked Private Space cannot leak.
 */
fun profileOf(own: Boolean, type: String?, id: Int, typedApi: Boolean = false): Profile =
    when {
        own -> Profile.PERSONAL
        type == "android.os.usertype.profile.PRIVATE" -> Profile.PRIVATE
        type == "android.os.usertype.profile.MANAGED" -> Profile.WORK
        // Android named a type and it isn't work: never guessed to be (#130).
        type != null -> Profile.CLONE
        typedApi -> Profile.UNKNOWN
        // ponytail: before Android 15 nothing tells a launcher a profile's type, so clones are known by the ids their
        // makers use (Samsung 95-99, Xiaomi and OnePlus 999); another maker's clone counts as work until Android
        // refuses
        // to pause it ([Spaces.toggleWork]).
        id in 95..99 || id == 999 -> Profile.CLONE
        else -> Profile.WORK
    }

fun spaceState(quiet: Boolean, unlocked: Boolean) =
    if (quiet) SpaceState.OFF else if (!unlocked) SpaceState.CHANGING else SpaceState.ON

/**
 * Whether an app in a space in [state] draws greyed out: a paused space's apps (#73) and a suspended app's (#205) do,
 * and the profile badge drawn over such an icon greys with it (#337). CHANGING (a space switching on, its storage not
 * open yet) is not paused, so it doesn't.
 */
fun iconGreyed(state: SpaceState, suspended: Boolean) = state == SpaceState.OFF || suspended

/**
 * Which way the work switch goes and for which profiles: pause while any is on, and only those not already as wanted,
 * so one press never pauses one profile and resumes another. Null: no work profile.
 */
fun <U> workSwitch(states: Map<U, SpaceState>): Pair<Boolean, List<U>>? {
    if (states.isEmpty()) return null
    val pause = states.values.any { it != SpaceState.OFF }
    return pause to states.filterValues { (it != SpaceState.OFF) == pause }.keys.toList()
}

/**
 * Whether an app shows on [surface]. [hidden]: the user hid it; [reveal]: the drawer's "Show hidden apps" is on. Home
 * shows every loaded app, and a locked Private Space's apps aren't loaded at all, so neither is asked here.
 */
fun shows(surface: Surface, kind: Profile, hidden: Boolean, reveal: Boolean = false) =
    when (surface) {
        Surface.SUGGEST -> !hidden && kind != Profile.PRIVATE && kind != Profile.UNKNOWN
        Surface.DRAWER,
        Surface.SEARCH -> kind != Profile.UNKNOWN && (!hidden || reveal)
    }

class Spaces(private val um: UserManager, private val launcherApps: LauncherApps, private val store: Store) {
    @Volatile private var kinds = emptyMap<UserHandle, Profile>()
    @Volatile private var states = emptyMap<UserHandle, SpaceState>()
    @Volatile
    var privateEntryHidden = false
        private set

    // ponytail: kept in memory only, so after a restart the first press of the work switch learns it again.
    private val refused = HashSet<UserHandle>()

    private fun classify(u: UserHandle, samsung: Boolean, typedApi: Boolean): Profile {
        val type =
            if (typedApi)
                runCatching { launcherApps.getLauncherUserInfo(u)?.userType }
                    .onFailure { android.util.Log.w("Vulcan", "profile type", it) }
                    .getOrNull()
            else null
        if (type == null && u in refused) return Profile.CLONE
        val kind = profileOf(u == Process.myUserHandle(), type, u.hashCode(), typedApi = typedApi)
        // Samsung One UI 8 exposes Secure Folder as USER_TYPE_PROFILE_PRIVATE with zero apps to third-party
        // launchers; treat an unlocked empty Samsung private profile as CLONE so no dead Private tab appears.
        return if (
            kind == Profile.PRIVATE &&
                samsung &&
                !um.isQuietModeEnabled(u) &&
                runCatching { launcherApps.getActivityList(null, u).isEmpty() }.getOrDefault(false)
        )
            Profile.CLONE
        else kind
    }

    /** Reads every profile's kind and state; [AppRepo.loadApps] calls it, so both are as of the app list on screen. */
    fun load(profiles: List<UserHandle>) {
        val samsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
        val typedApi = Build.VERSION.SDK_INT >= 35
        // Drop stale entries when a profile is removed so recreated work profiles are never stuck as CLONE.
        refused.retainAll(profiles.toSet())
        // hashCode is the user id: UserHandle has no public getter for it.
        kinds = profiles.associateWith { u -> classify(u, samsung, typedApi) }
        states = profiles.associateWith(::stateNow)
        privateEntryHidden =
            Build.VERSION.SDK_INT >= 36 &&
                privateUser?.let { u ->
                    runCatching {
                            launcherApps
                                .getLauncherUserInfo(u)
                                ?.userConfig
                                ?.getBoolean(android.content.pm.LauncherUserInfo.PRIVATE_SPACE_ENTRYPOINT_HIDDEN) ==
                                true
                        }
                        .getOrDefault(false)
                } ?: false
    }

    /** Asked of Android now, for a profile [load] may not have seen. */
    fun stateNow(u: UserHandle) = spaceState(um.isQuietModeEnabled(u), um.isUserUnlocked(u))

    fun kind(u: UserHandle): Profile =
        kinds[u] ?: classify(u, Build.MANUFACTURER.equals("samsung", ignoreCase = true), Build.VERSION.SDK_INT >= 35)

    fun state(u: UserHandle) = states[u] ?: SpaceState.ON

    /**
     * The Private Space profile (Android 15+), or null. Android lists it only to the home app holding
     * ACCESS_HIDDEN_PROFILES.
     */
    val privateUser
        get() = kinds.entries.firstOrNull { it.value == Profile.PRIVATE }?.key

    /** A locked Private Space shows none of its apps, anywhere. */
    val privateLocked
        get() = privateUser?.let { state(it) != SpaceState.ON } ?: false

    /**
     * Whether Private Space's entry point should be shown in the drawer (hidden on Android 16 when locked & hidden).
     */
    val privateTabShown
        get() = privateUser != null && !(privateLocked && privateEntryHidden)

    val work
        get() = kinds.filterValues { it == Profile.WORK }.keys

    /** True when every work profile is currently paused (quiet mode). */
    val workPaused
        get() = work.isNotEmpty() && work.all { state(it) == SpaceState.OFF }

    fun isWork(a: App) = kind(a.info.user) == Profile.WORK

    fun isPrivate(a: App) = kind(a.info.user) == Profile.PRIVATE

    /**
     * Pauses or resumes the work profiles; Android lets the default home app do this (API 28+). Returns which way it
     * went and how it came out, or null when there is no work profile to switch. The profile broadcast reloads the
     * apps.
     */
    fun toggleWork(): Pair<Boolean, Outcome>? {
        if (Build.VERSION.SDK_INT < 28) return null
        val (pause, users) = workSwitch(work.associateWith(::stateNow)) ?: return null
        return pause to
            users
                .map { u ->
                    try {
                        // Pausing never asks for anything: a "no" means this profile can't be paused.
                        if (um.requestQuietModeEnabled(pause, u)) Outcome.DONE
                        else if (pause) refuse(u) else Outcome.ASKED
                    } catch (e: SecurityException) {
                        Outcome.NOT_HOME
                    } catch (e: Exception) {
                        if (pause) refuse(u) else Outcome.FAILED
                    }
                }
                .minBy { it.ordinal }
    }

    /** A profile Android won't pause isn't work: left counted as one, it kept the switch on "pause" for good (#130). */
    private fun refuse(u: UserHandle): Outcome {
        refused += u
        kinds = kinds + (u to Profile.CLONE)
        return Outcome.FAILED
    }

    /**
     * Locks or unlocks Private Space; unlocking asks for the screen lock first. The profile broadcast then reloads the
     * apps.
     */
    fun setPrivateLocked(lock: Boolean) {
        if (Build.VERSION.SDK_INT >= 35) privateUser?.let { runCatching { um.requestQuietModeEnabled(lock, it) } }
    }

    /** The keys of the apps the user hid. Read once per list, not per app. */
    val hidden: MutableSet<String>
        get() = store.strings("hidden")

    fun setHidden(keys: Collection<String>) = store.putStrings("hidden", keys)

    fun shows(a: App, surface: Surface, hidden: Set<String>, reveal: Boolean = false) =
        shows(surface, kind(a.info.user), a.key in hidden, reveal)
}
