package dev.vulcanlauncher

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import java.io.File
import java.util.UUID

/** Read-only, unexported provider. Android grants the chosen share target access to one random PNG URI. */
class PersonaCardProvider : SingleFileProvider("image/png") {
    companion object {
        private val CARD_NAME = Regex("[a-f0-9-]{36}\\.png")

        internal fun save(context: Context, bitmap: Bitmap): Uri {
            val dir = File(context.cacheDir, "persona-cards").apply { mkdirs() }
            // Retain recent cards so a second share never invalidates a recipient's first attachment.
            val cutoff = System.currentTimeMillis() - 7 * 86400000L
            dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
            val file = File(dir, "${UUID.randomUUID()}.png")
            file.outputStream().use {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    throw java.io.IOException("PNG encoding failed")
            }
            return Uri.Builder()
                .scheme("content")
                .authority("${context.packageName}.persona-cards")
                .appendPath("card")
                .appendPath(file.name)
                .build()
        }
    }

    override fun file(uri: Uri): File? {
        val ctx = context ?: return null
        val segments = uri.pathSegments
        val name = if (segments.size == 2 && segments[0] == "card") segments[1] else return null
        if (uri.authority != "${ctx.packageName}.persona-cards" || !CARD_NAME.matches(name)) return null
        return File(File(ctx.cacheDir, "persona-cards"), name).takeIf { it.isFile }
    }

    override fun displayName(file: File): String = "Vulcan-Persona.png"
}
