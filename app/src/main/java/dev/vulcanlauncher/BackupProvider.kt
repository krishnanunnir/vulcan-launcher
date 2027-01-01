package dev.vulcanlauncher

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files

/** Shared read-only, unexported single-file provider mechanics for [BackupProvider] and [PersonaCardProvider]. */
abstract class SingleFileProvider(private val mimeType: String) : ContentProvider() {
    protected abstract fun file(uri: Uri): File?

    protected open fun displayName(file: File): String = file.name

    override fun onCreate() = true

    override fun getType(uri: Uri): String? = if (file(uri) != null) mimeType else null

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read only")
        val f = file(uri) ?: throw FileNotFoundException()
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val columns =
            (projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
                .filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }
                .toTypedArray()
        val f = file(uri) ?: return MatrixCursor(columns)
        return MatrixCursor(columns).apply {
            addRow(columns.map { if (it == OpenableColumns.DISPLAY_NAME) displayName(f) else f.length() })
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

/**
 * "Send a backup": read-only and unexported, as [PersonaCardProvider]. Android grants the chosen app read access to the
 * one backup file it was sent; each send replaces it, and home clears it when it starts.
 */
class BackupProvider : SingleFileProvider("application/json") {
    companion object {
        private val NAME = Regex("vulcan-backup-\\d{8}-\\d{4}\\.json")

        private fun dir(context: Context) = File(context.cacheDir, "backup-send")

        /** Writes [bytes] as [name] (a `vulcan-backup-yyyyMMdd-HHmm.json`), in place of the last one sent. */
        internal fun save(context: Context, name: String, bytes: ByteArray): Uri {
            require(NAME.matches(name))
            clear(context)
            File(dir(context).apply { mkdirs() }, name).also { Files.write(it.toPath(), bytes) }
            return Uri.Builder().scheme("content").authority("${context.packageName}.backups").appendPath(name).build()
        }

        private const val STALE_MS = 60 * 60_000L

        internal fun clear(context: Context) {
            dir(context).listFiles()?.forEach { it.delete() }
        }

        /** Drops old sent backups once a receiver has had ample time to read them, not on every Activity recreate. */
        internal fun clearStale(context: Context, now: Long = System.currentTimeMillis()) {
            val cutoff = now - STALE_MS
            dir(context).listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
        }
    }

    override fun file(uri: Uri): File? {
        val ctx = context ?: return null
        val name = uri.lastPathSegment.orEmpty()
        if (uri.authority != "${ctx.packageName}.backups" || uri.pathSegments.size != 1 || !NAME.matches(name))
            return null
        return File(dir(ctx), name).takeIf { it.isFile }
    }
}
