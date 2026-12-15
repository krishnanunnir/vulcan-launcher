package dev.vulcanlauncher.home

import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// Save APK from an app's popup (Nova's Save APK): a copy of the installed files, written where the system's save
// picker says. Readable without a permission: Android keeps installed APKs world-readable.

/** "Mail 4.2.1.apk", or ".apks" for an app installed as several files. */
fun apkFileName(label: String, version: String?, split: Boolean): String {
    val name =
        listOfNotNull(label.trim().ifEmpty { null }, version?.trim()?.ifEmpty { null })
            .joinToString(" ")
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .take(100)
            .ifEmpty { "app" }
    return name + if (split) ".apks" else ".apk"
}

/**
 * Writes the app to [out]: its one APK as it is, or, for a split app, whose base APK alone won't install, a zip of the
 * base (as base.apk) and its splits, the .apks that SAI and similar installers take. Leaves [out] open.
 */
fun writeApk(out: OutputStream, base: File, splits: List<File>) {
    if (splits.isEmpty()) {
        base.inputStream().use { it.copyTo(out) }
        return
    }
    val zip = ZipOutputStream(out)
    (listOf(base) + splits).forEachIndexed { i, f ->
        zip.putNextEntry(ZipEntry(if (i == 0) "base.apk" else f.name))
        f.inputStream().use { it.copyTo(zip) }
        zip.closeEntry()
    }
    zip.finish()
}
