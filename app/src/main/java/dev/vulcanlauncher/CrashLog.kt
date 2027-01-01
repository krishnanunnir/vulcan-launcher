package dev.vulcanlauncher

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline local crash logger (`filesDir/vulcan-crash.log`, capped at 128 KB). Zero network access; lets users copy
 * diagnostic details and recent crashes from Settings → About when filing a bug report.
 */
object CrashLog {
    private const val FILE_NAME = "vulcan-crash.log"
    private const val MAX_BYTES = 128 * 1024
    private val installed = AtomicBoolean(false)

    fun file(context: Context): File = File(context.applicationContext.filesDir, FILE_NAME)

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { record(app, thread.name, throwable) }
            previous?.uncaughtException(thread, throwable)
        }
    }

    internal fun record(context: Context, threadName: String, throwable: Throwable) {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val version =
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val entry = buildString {
            append("--- ").append(ts).append(" | Vulcan ").append(version)
            append(" | Android ")
                .append(Build.VERSION.RELEASE)
                .append(" (API ")
                .append(Build.VERSION.SDK_INT)
                .append(")")
            append(" | ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            append(" | thread=").append(threadName).append(" ---\n")
            append(sw.toString())
            append('\n')
        }
        appendCapped(file(context), entry, MAX_BYTES)
    }

    internal fun appendCapped(target: File, text: String, maxBytes: Int = MAX_BYTES) {
        val existing =
            if (target.isFile) runCatching { Files.readAllBytes(target.toPath()) }.getOrDefault(ByteArray(0))
            else ByteArray(0)
        val added = text.toByteArray(Charsets.UTF_8)
        val combined = ByteArray(existing.size + added.size)
        System.arraycopy(existing, 0, combined, 0, existing.size)
        System.arraycopy(added, 0, combined, existing.size, added.size)
        val trimmed =
            if (combined.size <= maxBytes) combined else combined.copyOfRange(combined.size - maxBytes, combined.size)
        target.parentFile?.mkdirs()
        Files.write(target.toPath(), trimmed)
    }

    fun deviceDiagnostics(context: Context): String {
        val version =
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
        val dm = context.resources.displayMetrics
        val cfg = context.resources.configuration
        val logFile = file(context)
        val crashTail =
            if (logFile.isFile)
                runCatching { logFile.bufferedReader(Charsets.UTF_8).use { it.readText() }.takeLast(16_384) }
                    .getOrNull()
            else null
        return buildString {
            appendLine("Vulcan: $version")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine(
                "Display: ${dm.widthPixels}x${dm.heightPixels} (${cfg.smallestScreenWidthDp}dp sw, density ${dm.density})",
            )
            if (!crashTail.isNullOrBlank()) {
                appendLine()
                appendLine("Recent crash log:")
                append(crashTail)
            }
        }
    }
}
