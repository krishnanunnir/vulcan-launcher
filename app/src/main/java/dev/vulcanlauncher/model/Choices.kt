package dev.vulcanlauncher.model

// Typed owners for the choice settings whose values mean something in more than one file, as DrawerOrder.kt is for the
// drawer's sort. Each enum lists its setting's stored values in LOOKS order (LooksTest pins them), each [of] reads a
// value nothing has (a hand-edited backup) as the setting's default, and each Looks reader below is the only place its
// key is read: a `when` over the enum has no else, so a new value makes every reader decide.

/** looks.dockBg: the dock's background. */
enum class DockBg(val key: String) {
    HOUSING("housing"),
    GLASS("glass"),
    NONE("none"),
    RECT("rect"),
    ROUNDED("rounded"),
    CARD("card");

    /** Housing, card and glass docks float above the bottom edge instead of running under the navigation bar. */
    val floats
        get() = this == HOUSING || this == CARD || this == GLASS

    /** Dock transparency only tints the plain shapes; the housing, glass and no background ignore it. */
    val usesAlpha
        get() = this != HOUSING && this != GLASS && this != NONE

    /** No background has no colour to use. */
    val usesColor
        get() = this != NONE

    /** The dock shadow: the housing has its own, and no background has none to cast. */
    val castsShadow
        get() = this != HOUSING && this != NONE

    companion object {
        fun of(key: String) =
            when (key) {
                "housing" -> HOUSING
                "glass" -> GLASS
                "none" -> NONE
                "rect" -> RECT
                "rounded" -> ROUNDED
                "card" -> CARD
                else -> NONE
            }
    }
}

/** looks.drawerStyle: how the drawer shows its apps. */
enum class DrawerStyle(val key: String) {
    HOUSING("housing"),
    GLASS("glass"),
    GRID("grid"),
    LIST("list"),
    PAGES("pages");

    companion object {
        fun of(key: String) =
            when (key) {
                "housing" -> HOUSING
                "glass" -> GLASS
                "grid" -> GRID
                "list" -> LIST
                "pages" -> PAGES
                else -> GRID
            }
    }
}

/** looks.badges: notification badges on icons. */
enum class BadgeMode(val key: String) {
    OFF("off"),
    DOTS("dots"),
    NUMERIC("numeric"),
    DYNAMIC("dynamic");

    val shows
        get() = this != OFF

    companion object {
        fun of(key: String) =
            when (key) {
                "off" -> OFF
                "dots" -> DOTS
                "numeric" -> NUMERIC
                "dynamic" -> DYNAMIC
                else -> OFF
            }
    }
}

/** looks.nightMode: when Vulcan's night colours apply. */
enum class NightMode(val key: String) {
    OFF("off"),
    ON("on"),
    SYSTEM("system"),
    SCHEDULE("schedule"),
    SUN("sun");

    /** Whether the schedule's hours are used: the schedule, and sunset to sunrise until a location is known. */
    val usesHours
        get() = this == SCHEDULE || this == SUN

    companion object {
        fun of(key: String) =
            when (key) {
                "off" -> OFF
                "on" -> ON
                "system" -> SYSTEM
                "schedule" -> SCHEDULE
                "sun" -> SUN
                else -> SYSTEM
            }
    }
}

fun Looks.dockBg() = DockBg.of(str("dockBg"))

fun Looks.drawerStyle() = DrawerStyle.of(str("drawerStyle"))

fun Looks.badgeMode() = BadgeMode.of(str("badges"))

fun Looks.nightMode() = NightMode.of(str("nightMode"))
