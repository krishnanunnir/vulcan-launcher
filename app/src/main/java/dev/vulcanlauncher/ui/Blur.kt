package dev.vulcanlauncher.ui

import android.graphics.drawable.Drawable
import android.provider.Settings
import android.view.View
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R

private var semFailed = false

/** Samsung's view blur: SemBlurInfo.Builder(mode), its setters and build(), and View.semSetBlurInfo. */
private class SemBlur(
    val builder: java.lang.reflect.Constructor<*>,
    val mode: Int,
    val radius: java.lang.reflect.Method,
    val color: java.lang.reflect.Method,
    val corner: java.lang.reflect.Method,
    val build: java.lang.reflect.Method,
    val set: java.lang.reflect.Method,
)

// ponytail: One UI's private API through reflection (One UI turns Android's own cross-window blur off). If an update
// renames it, SEM_BLUR is null and panels fall back to the denser tint.
private val SEM_BLUR: SemBlur? by lazy {
    runCatching {
        val info = Class.forName("android.view.SemBlurInfo")
        val b = Class.forName("android.view.SemBlurInfo\$Builder")
        SemBlur(
            b.getConstructor(Int::class.javaPrimitiveType),
            info.getField("BLUR_MODE_WINDOW").getInt(null),
            b.getMethod("setRadius", Int::class.javaPrimitiveType),
            b.getMethod("setBackgroundColor", Int::class.javaPrimitiveType),
            b.getMethod("setBackgroundCornerRadius", Float::class.javaPrimitiveType),
            b.getMethod("build"),
            View::class.java.getMethod("semSetBlurInfo", info),
        )
    }
        .getOrNull()
}

/**
 * Whether this Samsung model actually renders BLUR_MODE_WINDOW. Midrange models (e.g. Galaxy A32) expose SemBlurInfo
 * via reflection but silently refuse window blur, leaving translucent glass tints over an unblurred wallpaper.
 */
private val SEM_MODEL_BLURS: Boolean by lazy {
    runCatching {
            val features = Class.forName("com.samsung.android.feature.SemFloatingFeature")
            val instance = features.getMethod("getInstance").invoke(null)
            features
                .getMethod("getBoolean", String::class.java)
                .invoke(instance, "SEC_FLOATING_FEATURE_GRAPHICS_SUPPORT_3D_SURFACE_TRANSITION_FLAG") as Boolean
        }
        .getOrDefault(false)
}

/** Quantizes a One UI blur radius to 8 px steps (keeping >0 at least 1) so swipes don't spam semSetBlurInfo. */
fun semBlurStep(radiusPx: Int): Int = if (radiusPx <= 0) 0 else (radiusPx / 8 * 8).coerceAtLeast(1)

/**
 * Frosts this view on Samsung phones: what's behind it, wallpaper included, blurred by [radius] px under a [tint],
 * clipped to [corner]. [radius] 0 removes it and restores the view's non-blur background (One UI's
 * `semSetBlurInfo(null)` wipes `background` to null). Does nothing elsewhere.
 */
fun View.semBlur(radius: Int, tint: Int, corner: Float) {
    if (semFailed) return
    val s = SEM_BLUR ?: return
    if (radius > 0 && getTag(R.id.tag_blur_bg) == null && background != null) {
        setTag(R.id.tag_blur_bg, background)
    }
    runCatching {
        s.set.invoke(
            this,
            if (radius <= 0) null
            else
                s.builder.newInstance(s.mode).let {
                    s.radius.invoke(it, radius)
                    s.color.invoke(it, tint)
                    s.corner.invoke(it, corner)
                    s.build.invoke(it)
                },
        )
    }
        .onFailure { semFailed = true }
    if (radius <= 0) {
        (getTag(R.id.tag_blur_bg) as? Drawable)?.let { bg -> if (background == null) background = bg }
    }
}

private class BlurSpec(val radius: Int, val tint: Int, val corner: Float, var lastRadius: Int = radius)

/** Records the base Samsung blur spec on this view so [syncSemBlurAlpha] can fade blur in step with view alpha. */
fun View.setSemBlurWithAlpha(radius: Int, tint: Int, corner: Float) {
    val r = semBlurStep(radius)
    setTag(R.id.tag_blur_spec, BlurSpec(r, tint, corner, r))
    semBlur(r, tint, corner)
}

/**
 * Keeps One UI's BackgroundBlurDrawable in step with [alpha] (it otherwise draws at full strength while fading out).
 */
fun View.syncSemBlurAlpha(alpha: Float) {
    val spec = getTag(R.id.tag_blur_spec) as? BlurSpec ?: return
    val a = alpha.coerceIn(0f, 1f)
    val r = if (a <= 0.02f) 0 else semBlurStep((spec.radius * a).toInt())
    if (r == spec.lastRadius) return
    spec.lastRadius = r
    val baseA = spec.tint ushr 24
    val tint = (spec.tint and 0xFFFFFF) or (((baseA * a).toInt().coerceIn(0, 255)) shl 24)
    semBlur(r, tint, spec.corner)
}

/** True when a single view (a menu card, the dock) can blur what's behind it: Samsung's view blur. */
val MainActivity.viewBlur
    get() =
        looks.on("blur") &&
            SEM_BLUR != null &&
            SEM_MODEL_BLURS &&
            !semFailed &&
            !getSystemService(android.os.PowerManager::class.java).isPowerSaveMode &&
            runCatching { Settings.System.getInt(contentResolver, "accessibility_reduce_transparency", 0) }
                .getOrDefault(0) == 0

/** True when Android 12+ cross-window blur behind the launcher window is available (Pixel / AOSP). */
val MainActivity.windowBlur
    get() =
        android.os.Build.VERSION.SDK_INT >= 31 &&
            looks.on("blur") &&
            !viewBlur &&
            !getSystemService(android.os.PowerManager::class.java).isPowerSaveMode &&
            runCatching { windowManager.isCrossWindowBlurEnabled }.getOrDefault(false)

/** Quantizes window blur radius to 4 px steps (keeping >0 at least 1). */
fun windowBlurStep(radiusPx: Int): Int = if (radiusPx <= 0) 0 else (radiusPx / 4 * 4).coerceAtLeast(1)

/**
 * Applies Android 12+ [android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND] to blur the wallpaper behind
 * full-screen overlays (drawer, Now page, overview) on non-Samsung devices. A 1% dim ensures Android's compositor
 * renders the blur live during gesture pulls.
 */
fun MainActivity.applyWindowBlur(radiusPx: Int) {
    if (android.os.Build.VERSION.SDK_INT < 31) return
    val r = windowBlurStep(radiusPx)
    val attrs = window.attributes
    val wasBlur = (attrs.flags and android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND) != 0
    if (r <= 0) {
        if (!wasBlur && attrs.blurBehindRadius == 0) return
        attrs.flags =
            attrs.flags and
                (android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND or
                        android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    .inv()
        attrs.blurBehindRadius = 0
        attrs.dimAmount = 0f
        window.attributes = attrs
    } else {
        if (wasBlur && attrs.blurBehindRadius == r) return
        attrs.flags =
            attrs.flags or
                android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND or
                android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND
        attrs.blurBehindRadius = r
        attrs.dimAmount = 0.01f
        window.attributes = attrs
    }
}
