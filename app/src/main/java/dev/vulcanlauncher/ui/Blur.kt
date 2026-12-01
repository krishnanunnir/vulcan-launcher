package dev.vulcanlauncher.ui

import android.os.Build
import android.view.View
import dev.vulcanlauncher.MainActivity

/** Android's cross-window blur: Android 12+, the Blur setting on, and the system allowing it (not in battery saver). */
val MainActivity.windowBlur
    get() = Build.VERSION.SDK_INT >= 31 && looks.on("blur") && windowManager.isCrossWindowBlurEnabled

private var semFailed = false

/** True when panels get real frosted glass, from either Android's window blur or Samsung's view blur. */
val MainActivity.glassBlur
    get() = windowBlur || viewBlur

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
 * Frosts this view on Samsung phones: what's behind it, wallpaper included, blurred by [radius] px under a [tint],
 * clipped to [corner]. [radius] 0 removes it. Does nothing elsewhere.
 */
fun View.semBlur(radius: Int, tint: Int, corner: Float) {
    if (semFailed) return
    val s = SEM_BLUR ?: return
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
}

/** True when a single view (a menu card, the dock) can blur what's behind it: Samsung's view blur. */
val MainActivity.viewBlur
    get() =
        looks.on("blur") &&
            SEM_BLUR != null &&
            !semFailed &&
            !getSystemService(android.os.PowerManager::class.java).isPowerSaveMode
