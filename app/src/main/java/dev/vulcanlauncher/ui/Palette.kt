package dev.vulcanlauncher.ui

import android.R.color as SysColor
import android.annotation.TargetApi
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Color
import android.os.Build
import dev.vulcanlauncher.S
import kotlin.math.abs
import kotlin.math.roundToInt

// Material 3 colours built without a library: a colour scheme from the wallpaper's colours on Android 12+,
// otherwise generated from a seed colour. The components that use it are in Kit.kt.

/** Linear mix of two ARGB colours; [f] 0 gives [a], 1 gives [b]. */
fun blend(a: Int, b: Int, f: Float): Int {
    fun ch(s: Int) = ((a shr s and 255) * (1 - f) + (b shr s and 255) * f).roundToInt().coerceIn(0, 255) shl s
    return ch(24) or ch(16) or ch(8) or ch(0)
}

private fun hsl(h: Float, sat: Float, l: Float): Int {
    val c = (1 - abs(2 * l - 1)) * sat
    val x = c * (1 - abs((h / 60) % 2 - 1))
    val m = l - c / 2
    val (r, g, b) =
        when ((h / 60).toInt()) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
    fun ch(v: Float) = ((v + m) * 255).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
}

/** Relative luminance (sRGB, 0–1). */
fun luminance(c: Int): Double {
    fun ch(v: Int) = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
    return 0.2126 * ch(c shr 16 and 255) + 0.7152 * ch(c shr 8 and 255) + 0.0722 * ch(c and 255)
}

/**
 * [seed]'s hue at M3 tone [tone] (CIE L*: 0 black, 100 white), with its saturation scaled by [satScale] and capped at
 * [satMax]. Builds tonal palettes when the system doesn't provide them.
 */
// ponytail: HSL hue and saturation searched to the right L*, not M3's HCT; chroma differs a little, contrast doesn't.
fun tone(seed: Int, tone: Int, satScale: Float, satMax: Float): Int {
    val r = (seed shr 16 and 255) / 255f
    val g = (seed shr 8 and 255) / 255f
    val b = (seed and 255) / 255f
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val d = max - min
    val l0 = (max + min) / 2
    val s = if (d == 0f || l0 == 0f || l0 == 1f) 0f else d / (1 - abs(2 * l0 - 1))
    var h =
        when {
            d == 0f -> 0f
            max == r -> 60 * (((g - b) / d) % 6)
            max == g -> 60 * ((b - r) / d + 2)
            else -> 60 * ((r - g) / d + 4)
        }
    if (h < 0) h += 360
    val sat = minOf(s * satScale, satMax)
    if (tone <= 0) return 0xFF000000.toInt()
    if (tone >= 100) return 0xFFFFFFFF.toInt()
    val t = tone.toDouble()
    val y = if (t > 8) Math.pow((t + 16) / 116, 3.0) else t / 903.3
    // Luminance rises with HSL lightness for a fixed hue and saturation, so bisect for the target.
    var lo = 0f
    var hi = 1f
    repeat(24) {
        val mid = (lo + hi) / 2
        if (luminance(hsl(h, sat, mid)) < y) lo = mid else hi = mid
    }
    return hsl(h, sat, (lo + hi) / 2)
}

/**
 * M3 colour roles. Each ramp maps a tone (0–100) to a colour: primary, secondary, neutral, neutral variant. [housing]
 * is the Appliance look: warm-grey housing and wells from [n1], black legends where M3 puts the accent, and the accent
 * kept for [signal], the one live thing on screen. [ov] holds the user's colours by [COLOR_ROLES] key; they replace the
 * scheme's.
 */
class Palette(
    val dark: Boolean,
    a1: (Int) -> Int,
    a2: (Int) -> Int,
    n1: (Int) -> Int,
    n2: (Int) -> Int,
    val housing: Boolean = false,
    val ov: Map<String, Int> = emptyMap(),
) {
    val ramps = listOf(a1, a2, n1, n2)

    private fun t(light: Int, dark: Int) = if (this.dark) dark else light

    /** M3's tone pair from [ramp], or the housing's literal colours ([hl] light, [hd] dark). */
    private fun r(ramp: (Int) -> Int, light: Int, dark: Int, hl: Long, hd: Long) =
        if (housing) t(hl.toInt(), hd.toInt()) else ramp(t(light, dark))

    /** The housing's primary is its legends, the text colour; a custom accent only replaces M3's. */
    private val accent = if (housing) ov["onSurface"] else ov["accent"]
    val primary = accent ?: r(a1, 40, 80, 0xFF2A2A28, 0xFFE9E7E2)
    val onPrimary = accent?.let(::onColor) ?: r(a1, 100, 20, 0xFFE9E7E2, 0xFF2A2A28)
    val primaryContainer = r(a1, 90, 30, 0xFFD1CEC7, 0xFF3E3E3A)
    val onPrimaryContainer = r(a1, 10, 90, 0xFF2A2A28, 0xFFE9E7E2)
    val secondaryContainer = r(a2, 90, 30, 0xFFD1CEC7, 0xFF3E3E3A)
    val onSecondaryContainer = r(a2, 10, 90, 0xFF2A2A28, 0xFFE9E7E2)
    val onSurface = ov["onSurface"] ?: r(n1, 10, 90, 0xFF2A2A28, 0xFFE9E7E2)
    val surface = ov["surface"] ?: r(n1, 98, 6, 0xFFE9E7E2, 0xFF2A2A28)

    /** A container tone; under a custom background, that background stepped toward the text by [f]. */
    private fun step(f: Float, tone: Int) = ov["surface"]?.let { blend(it, onSurface, f) } ?: tone

    val surfaceContainer = step(0.05f, r(n1, 94, 12, 0xFFDEDBD5, 0xFF33332F))
    val surfaceHigh = step(0.08f, r(n1, 92, 17, 0xFFD8D5CE, 0xFF383834))
    val surfaceHighest = step(0.11f, r(n1, 90, 28, 0xFFD1CEC7, 0xFF3E3E3A))
    /** A raised key or card on the housing: menus and folder windows. */
    val raised = ov["raised"] ?: r(n1, 97, 22, 0xFFF3F2EE, 0xFF363632)
    /** A recessed well (search slot, dock channel): always darker than the housing around it. */
    val well = ov["well"] ?: r(n1, 90, 4, 0xFFDEDBD5, 0xFF222220)
    val onSurfaceVariant = ov["onSurfaceVariant"] ?: r(n2, 30, 80, 0xFF595752, 0xFFA9A69F)
    val outline = r(n2, 50, 60, 0xFF8C8A84, 0xFF8C8A84)
    val outlineVariant = ov["outlineVariant"] ?: r(n2, 80, 30, 0xFFC9C6BF, 0xFF4A4945)
    val inverseSurface = n1(t(20, 90))
    val inverseOnSurface = n1(t(95, 20))
    val inversePrimary = a1(t(80, 40))
    val error = t(0xFFA92018.toInt(), 0xFFF2B8B5.toInt())
    val onError = t(Color.WHITE, 0xFF601410.toInt())
    val errorContainer = t(0xFFF9DEDC.toInt(), 0xFF8C1D18.toInt())
    val onErrorContainer = t(0xFF410E0B.toInt(), 0xFFF9DEDC.toInt())
    /** The one live thing: current page, active index letter, focused search. Never text on the housing. */
    val signal = ov["accent"] ?: if (housing) SIGNAL else primary
    /** The signal drawn on the housing itself (index dot, search glyph): darker in light so it holds 3:1 there. */
    val signalInk = ov["accent"] ?: if (housing) t(0xFFB85410.toInt(), SIGNAL) else primary
    /** A switch that's on. */
    val on = if (housing) t(0xFF4E8F3A.toInt(), 0xFF7DB862.toInt()) else primary
    /** A slider's thumb and filled track: legend ink on the housing, since switch green is for toggles only. */
    val slider = if (housing) onSurface else primary
}

/** Black or white, whichever reads better on [bg]. */
fun onColor(bg: Int) =
    if (contrast(bg, 0xFF000000.toInt()) >= contrast(bg, Color.WHITE)) 0xFF000000.toInt() else Color.WHITE

/** Text on [bg] by [onColor]'s rule, in the softer near-black and near-white that stand in for pure black and white. */
fun softInk(bg: Int) = if (onColor(bg) == Color.WHITE) 0xFFF1F0F4.toInt() else 0xFF1B1B1F.toInt()

/** WCAG contrast ratio; M3 pairs text roles with their containers at 4.5:1 or more. */
fun contrast(a: Int, b: Int) = (maxOf(luminance(a), luminance(b)) + 0.05) / (minOf(luminance(a), luminance(b)) + 0.05)

/**
 * The colour roles a user can set everywhere, by [Palette.ov] key, with their names. Stored in looks by [colorKey], one
 * set for the light look and one for the dark.
 */
val COLOR_ROLES =
    listOf(
        "accent" to S.s.role_accent,
        "surface" to S.s.set_dockBg,
        "onSurface" to S.s.role_text,
        "onSurfaceVariant" to S.s.role_text2,
        "raised" to S.s.role_raised,
        "well" to S.s.role_well,
        "outlineVariant" to S.s.role_divider,
    )

/** Roles for one surface: its background, which gives it a palette of its own ([surfaceColors]), and its accent. */
val SURFACE_ROLES =
    listOf(
        "drawer" to S.s.role_drawer,
        "drawerAccent" to S.s.role_drawerAccent,
        "now" to S.s.role_now,
    )

/** Where role [role]'s colour for the light look, or the dark one ([dark]), is stored in looks. */
fun colorKey(role: String, dark: Boolean) = (if (dark) "cn_" else "c_") + role

/**
 * The one-time split of the custom colours into a light and a dark set (0.36.2): each colour set before it, used in
 * both looks, is copied to the dark set, so nothing changes until it's edited. [stored] is the looks file.
 */
fun nightColorCopy(stored: Map<String, *>) =
    (COLOR_ROLES + SURFACE_ROLES)
        .mapNotNull { (k, _) ->
            (stored[colorKey(k, false)] as? String)
                ?.takeIf { colorKey(k, true) !in stored }
                ?.let { colorKey(k, true) to it }
        }
        .toMap()

/**
 * Whether surface [bg] ("drawer", "now") is dark and the colours laid over its palette, or null when it has neither a
 * background nor an accent ([accent]) of its own in the colours of the look showing ([darkNow]): it then takes the
 * palette everything else has. A background picks light or dark by itself, with that look's colours ([day] or [night])
 * and its text to match, so a light drawer stays light at night.
 */
fun surfaceColors(
    darkNow: Boolean,
    day: Map<String, Int>,
    night: Map<String, Int>,
    bg: String,
    accent: String? = null,
): Pair<Boolean, Map<String, Int>>? {
    val now = if (darkNow) night else day
    val back = now[bg]
    val ink = accent?.let(now::get)
    if (back == null && ink == null) return null
    val dark = back?.let { onColor(it) == Color.WHITE } ?: darkNow
    val opaqueBack = back?.let { it or 0xFF000000.toInt() }
    return dark to
        ((if (dark) night else day) + listOfNotNull(opaqueBack?.let { "surface" to it }, ink?.let { "accent" to it }))
}

fun Palette.role(key: String) =
    when (key) {
        "accent" -> signal
        "surface" -> surface
        "onSurface" -> onSurface
        "onSurfaceVariant" -> onSurfaceVariant
        "raised" -> raised
        "well" -> well
        else -> outlineVariant
    }

/**
 * The worst contrast that falls short, as (ratio, minimum), or null when all read well: text on the backgrounds it's
 * drawn on needs 4.5:1, the accent (as text, buttons and glyphs) 3:1.
 */
fun Palette.lowContrast(): Pair<Double, Double>? {
    // surfaceContainer: the Now page's cards, titled in primary. The signal ink is also drawn as a glyph in a well.
    val bgs = listOf(surface, surfaceHigh, surfaceContainer, raised, well)
    return (listOf(onSurface, onSurfaceVariant).flatMap { fg -> bgs.map { contrast(fg, it) to 4.5 } } +
            listOf(primary, signalInk).flatMap { fg ->
                listOf(surface, surfaceHigh, surfaceContainer).map { contrast(fg, it) to 3.0 }
            } +
            (contrast(signalInk, well) to 3.0))
        .filter { it.first < it.second }
        .minByOrNull { it.first / it.second }
}

/** Appliance signal orange. */
const val SIGNAL = 0xFFE8721C.toInt()

/** The Appliance look: warm-grey housing with black legends and a signal orange. */
fun appliancePalette(dark: Boolean, ov: Map<String, Int> = emptyMap()) =
    0xFF8C8A84.toInt().let { grey ->
        Palette(
            dark,
            { tone(SIGNAL, it, 1f, 0.85f) },
            { tone(grey, it, 1.5f, 0.08f) },
            { tone(grey, it, 1.5f, 0.08f) },
            { tone(grey, it, 1.5f, 0.1f) },
            housing = true,
            ov = ov,
        )
    }

fun seedPalette(seed: Int, dark: Boolean, ov: Map<String, Int> = emptyMap()) =
    Palette(
        dark,
        { tone(seed, it, 1f, 0.85f) },
        { tone(seed, it, 0.4f, 0.3f) },
        { tone(seed, it, 0.15f, 0.05f) },
        { tone(seed, it, 0.3f, 0.12f) },
        ov = ov,
    )

/** The shades of each Android 12 system colour ramp: shade N is M3 tone 100 − N/10. */
private val SHADES = intArrayOf(0, 10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000)

/**
 * Android 12's system colour ids, one per shade (the platform's own constants: no name lookups on every recolor):
 * accent1, accent2, accent3, neutral1 and neutral2.
 */
@TargetApi(31)
private fun systemColorIds() =
    listOf(
        intArrayOf(
            SysColor.system_accent1_0,
            SysColor.system_accent1_10,
            SysColor.system_accent1_50,
            SysColor.system_accent1_100,
            SysColor.system_accent1_200,
            SysColor.system_accent1_300,
            SysColor.system_accent1_400,
            SysColor.system_accent1_500,
            SysColor.system_accent1_600,
            SysColor.system_accent1_700,
            SysColor.system_accent1_800,
            SysColor.system_accent1_900,
            SysColor.system_accent1_1000,
        ),
        intArrayOf(
            SysColor.system_accent2_0,
            SysColor.system_accent2_10,
            SysColor.system_accent2_50,
            SysColor.system_accent2_100,
            SysColor.system_accent2_200,
            SysColor.system_accent2_300,
            SysColor.system_accent2_400,
            SysColor.system_accent2_500,
            SysColor.system_accent2_600,
            SysColor.system_accent2_700,
            SysColor.system_accent2_800,
            SysColor.system_accent2_900,
            SysColor.system_accent2_1000,
        ),
        intArrayOf(
            SysColor.system_accent3_0,
            SysColor.system_accent3_10,
            SysColor.system_accent3_50,
            SysColor.system_accent3_100,
            SysColor.system_accent3_200,
            SysColor.system_accent3_300,
            SysColor.system_accent3_400,
            SysColor.system_accent3_500,
            SysColor.system_accent3_600,
            SysColor.system_accent3_700,
            SysColor.system_accent3_800,
            SysColor.system_accent3_900,
            SysColor.system_accent3_1000,
        ),
        intArrayOf(
            SysColor.system_neutral1_0,
            SysColor.system_neutral1_10,
            SysColor.system_neutral1_50,
            SysColor.system_neutral1_100,
            SysColor.system_neutral1_200,
            SysColor.system_neutral1_300,
            SysColor.system_neutral1_400,
            SysColor.system_neutral1_500,
            SysColor.system_neutral1_600,
            SysColor.system_neutral1_700,
            SysColor.system_neutral1_800,
            SysColor.system_neutral1_900,
            SysColor.system_neutral1_1000,
        ),
        intArrayOf(
            SysColor.system_neutral2_0,
            SysColor.system_neutral2_10,
            SysColor.system_neutral2_50,
            SysColor.system_neutral2_100,
            SysColor.system_neutral2_200,
            SysColor.system_neutral2_300,
            SysColor.system_neutral2_400,
            SysColor.system_neutral2_500,
            SysColor.system_neutral2_600,
            SysColor.system_neutral2_700,
            SysColor.system_neutral2_800,
            SysColor.system_neutral2_900,
            SysColor.system_neutral2_1000,
        ),
    )

/**
 * Android 12+ wallpaper ("Material You") palette. Shade N of a system ramp is tone 100 − N/10; tones in between are
 * mixed.
 */
@TargetApi(31)
private fun systemPalette(c: Context, dark: Boolean, ov: Map<String, Int>): Palette {
    val ids = systemColorIds()
    fun ramp(ids: IntArray): (Int) -> Int {
        val colors = ids.map(c::getColor)
        return { t ->
            val shade = (100 - t) * 10f
            val i = SHADES.indexOfLast { it <= shade }.coerceIn(0, SHADES.size - 2)
            blend(colors[i], colors[i + 1], ((shade - SHADES[i]) / (SHADES[i + 1] - SHADES[i])).coerceIn(0f, 1f))
        }
    }
    return Palette(dark, ramp(ids[0]), ramp(ids[1]), ramp(ids[3]), ramp(ids[4]), ov = ov)
}

/**
 * The colours of Android 12's five system ramps (as [systemColorIds] orders them) rebuilt around [seed] the way
 * [seedPalette] builds its ramps: what a widget recoloured from [seed] reads.
 */
fun seedWidgetTones(seed: Int): List<List<Int>> {
    val r = seedPalette(seed, false).ramps
    // shortcut: accent3 (tertiary) takes accent2's ramp, not M3's turned hue; upgrade if widgets' third colour looks
    // off.
    return listOf(r[0], r[1], r[1], r[2], r[3]).map { ramp -> SHADES.map { ramp(100 - it / 10) } }
}

/** A widget's Android 12 colour overrides from [seed], for AppWidgetHostView.setColorResources. */
@TargetApi(31)
fun seedWidgetColors(seed: Int) =
    android.util.SparseIntArray().apply {
        systemColorIds().zip(seedWidgetTones(seed)).forEach { (ids, tones) ->
            ids.zip(tones).forEach { (i, c) -> put(i, c) }
        }
    }

/**
 * AMOLED Black: always dark, the background pure black and cards a few tones above it, accents from [base] (the
 * wallpaper's colours). Dark surfaces sit at tones 6–28; shifting them down 6 puts the surface at 0, while recessed
 * wells stay at tone 4 so gated controls and inset slots remain distinct from the pure-black background.
 */
fun amoledPalette(base: Palette, neutral: (Int) -> Int = { tone(0xFF808080.toInt(), it, 0f, 0f) }) =
    Palette(
        true,
        base.ramps[0],
        base.ramps[1],
        { t -> neutral(if (t == 4) 4 else (t - 6).coerceAtLeast(0)) },
        base.ramps[3],
        ov = base.ov,
    )

/**
 * "appliance" is the default look; "system" means the wallpaper's colours: the system palette on Android 12+, else a
 * seed taken from the wallpaper. "wallpaper" is always that seed, also on phones whose system colours don't follow the
 * wallpaper. "amoled" is the wallpaper's accents on pure black. [ov] are the user's colours on top.
 */
fun palette(c: Context, dark: Boolean, accent: String, ov: Map<String, Int> = emptyMap()): Palette {
    if (accent == "appliance") return appliancePalette(dark, ov)
    if (accent == "amoled") return amoledPalette(palette(c, true, "system", ov))
    if (accent == "system" && Build.VERSION.SDK_INT >= 31) return systemPalette(c, dark, ov)
    val seed =
        parseColorOrNull(accent)
            ?: (if (Build.VERSION.SDK_INT >= 27)
                runCatching {
                    WallpaperManager.getInstance(c)
                        .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                        ?.primaryColor
                        ?.toArgb()
                }
                    .getOrNull()
            else null)
            ?: 0xFF6750A4.toInt()
    return seedPalette(seed, dark, ov)
}

/** Parses an Android `#RRGGBB` / `#AARRGGBB` colour string, or null when blank or invalid. */
fun parseColorOrNull(value: String?): Int? {
    if (value.isNullOrEmpty() || value[0] != '#') return null
    return try {
        Color.parseColor(value)
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** Parses a colour string, returning [fallback] for `"system"`, null, or invalid values. */
fun parseColorOr(value: String?, fallback: Int): Int = parseColorOrNull(value) ?: fallback

/** Theme colour [accent] is built from the wallpaper's own colours on Android [sdk], so it changes with them. */
fun followsWallpaper(accent: String, sdk: Int) =
    accent == "wallpaper" || sdk < 31 && accent in listOf("system", "amoled")

/** This colour with its alpha scaled to [percent]. */
fun Int.withAlpha(percent: Int) = this and 0xFFFFFF or (((this ushr 24) * percent.coerceIn(0, 100) / 100) shl 24)
