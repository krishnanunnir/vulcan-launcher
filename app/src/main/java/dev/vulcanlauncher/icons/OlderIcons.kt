package dev.vulcanlauncher.icons

import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.ZipFile

/*
 * Android 7.1 icons (Nova's "adaptive_icon_prefer_legacy"): an app that ships an adaptive icon often ships its older
 * square or round bitmap too, for Android 7 and lower. Android only hands a launcher the adaptive one, so the older
 * file is found in the app's own resource table (resources.arsc), read here with no hidden API.
 */

/** An app's own pre-Android 8 icon: shown as drawn, reshaped only by Reshape "Always" ([Icons.get]). */
class OlderIcon(res: Resources, b: Bitmap) : BitmapDrawable(res, b)

/**
 * [info]'s older icon, or null when its app ships none. Reads the resource table of the app's base APK and of each
 * split (Play puts the bitmaps of each density in a split), mapped rather than read, so only the pages touched load.
 */
fun olderIcon(context: Context, info: LauncherActivityInfo): Drawable? = runCatching {
    val app = info.applicationInfo ?: return null
    val id = if (android.os.Build.VERSION.SDK_INT >= 31) info.activityInfo.iconResource else app.icon
    if (id == 0) return null
    var best: Triple<String, String, Int>? = null
    for (apk in listOfNotNull(app.sourceDir ?: app.publicSourceDir) + app.splitSourceDirs.orEmpty().filterNotNull()) {
        val table = resourceTable(apk) ?: continue
        val (file, density) = olderIconFile(table, id) ?: continue
        if (best == null || density > best.third) best = Triple(apk, file, density)
    }
    val (apk, file, density) = best ?: return null
    val bmp =
        ZipFile(apk).use { z ->
            z.getEntry(file)?.let { e -> z.getInputStream(e).use(BitmapFactory::decodeStream) }
        } ?: return null
    bmp.density = density
    OlderIcon(context.resources, bmp)
}
    .getOrNull()

/** The APK's resources.arsc, mapped when stored as is (any app for Android 11 and later must), else read. */
private fun resourceTable(apk: String): ByteBuffer? =
    RandomAccessFile(apk, "r").use { f ->
        zipStored(f.channel.map(FileChannel.MapMode.READ_ONLY, 0, f.length()), "resources.arsc")
    }
        ?: ZipFile(apk).use { z ->
            z.getEntry("resources.arsc")?.let { ByteBuffer.wrap(z.getInputStream(it).use { s -> s.readBytes() }) }
        }

/** Zip [z]'s entry [name] as a slice of it, when stored uncompressed; null when absent or compressed. */
fun zipStored(z: ByteBuffer, name: String): ByteBuffer? = runCatching {
    val b = z.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    val n = b.limit()
    // The end record: in the last 22 bytes, or before a comment of up to 64 KB.
    var end = n - 22
    val stop = maxOf(0, n - 22 - 0xFFFF)
    while (end >= stop && b.getInt(end) != 0x06054b50) end--
    if (end < stop) return null
    val want = name.toByteArray(Charsets.UTF_8)
    var p = b.getInt(end + 16)
    repeat(b.u16(end + 10)) {
        if (b.getInt(p) != 0x02014b50) return null
        val nameLen = b.u16(p + 28)
        if (nameLen == want.size && want.indices.all { b.get(p + 46 + it) == want[it] }) {
            if (b.u16(p + 10) != 0) return null
            val local = b.getInt(p + 42)
            if (b.getInt(local) != 0x04034b50) return null
            val start = local + 30 + b.u16(local + 26) + b.u16(local + 28)
            val len = b.getInt(p + 20)
            if (start < 0 || len < 0 || start + len > n) return null
            b.limit(start + len)
            b.position(start)
            return b.slice().order(ByteOrder.LITTLE_ENDIAN)
        }
        p += 46 + nameLen + b.u16(p + 30) + b.u16(p + 32)
    }
    null
}
    .getOrNull()

private fun ByteBuffer.u16(at: Int) = getShort(at).toInt() and 0xFFFF

private fun ByteBuffer.u8(at: Int) = get(at).toInt() and 0xFF

private const val TYPE_REFERENCE = 0x01
private const val TYPE_STRING = 0x03
private const val TYPE_DYNAMIC_REFERENCE = 0x07

/** A resource value in one configuration of the table. */
private class ResValue(val density: Int, val sdk: Int, val plain: Boolean, val type: Int, val data: Int)

/**
 * In resource table [table] (a resources.arsc), the file and density of the densest bitmap resource [id] has for
 * Android 7.1 and lower: a config with no qualifier but density and an SDK level under 26, following references. Null
 * when there is none, or only a drawable XML (which can't be drawn without the app's resources resolving it to the
 * adaptive one).
 */
fun olderIconFile(table: ByteBuffer, id: Int): Pair<String, Int>? = runCatching {
    val b = table.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    if (b.u16(0) != 0x0002) return null
    var strings = -1
    val packages = mutableListOf<Int>()
    forChunks(b, b.u16(2), b.limit()) { at, type ->
        if (type == 0x0001 && strings < 0) strings = at
        if (type == 0x0200) packages += at
    }
    if (strings < 0) return null
    fun files(id: Int, depth: Int): List<Pair<String, Int>> =
        packages
            .flatMap { values(b, it, id) }
            .filter { it.plain && it.sdk < 26 }
            .flatMap { v ->
                when (v.type) {
                    TYPE_STRING ->
                        listOfNotNull(
                            poolString(b, strings, v.data)
                                ?.takeIf { f -> BITMAP_FILES.any { f.endsWith(it, ignoreCase = true) } }
                                ?.let { it to v.density },
                        )
                    TYPE_REFERENCE,
                    TYPE_DYNAMIC_REFERENCE -> if (depth < 3) files(v.data, depth + 1) else emptyList()
                    else -> emptyList()
                }
            }
    files(id, 0).maxByOrNull { it.second }
}
    .getOrNull()

private val BITMAP_FILES = listOf(".png", ".webp", ".jpg", ".jpeg")

/** Calls [each] with the offset and type of every chunk from [from] to [to], stopping at a malformed one. */
private inline fun forChunks(b: ByteBuffer, from: Int, to: Int, each: (Int, Int) -> Unit) {
    var at = from
    while (at + 8 <= to) {
        val size = b.getInt(at + 4)
        if (size < 8 || size > to - at) return
        each(at, b.u16(at))
        at += size
    }
}

/** Every value resource [id] has in the package chunk at [pkg], one a configuration. */
private fun values(b: ByteBuffer, pkg: Int, id: Int): List<ResValue> {
    if (b.getInt(pkg + 8) != id ushr 24) return emptyList()
    val header = b.u16(pkg + 2)
    val typeIdOffset = if (header >= 288) b.getInt(pkg + 284) else 0
    val out = mutableListOf<ResValue>()
    forChunks(b, pkg + header, pkg + b.getInt(pkg + 4)) { at, type ->
        if (type == 0x0201 && b.u8(at + 8) + typeIdOffset == (id ushr 16 and 0xFF))
            typeValue(b, at, id and 0xFFFF)?.let { out += it }
    }
    return out
}

/** Entry [entry]'s value in the type chunk at [at] (a ResTable_type), or null when it has none there. */
private fun typeValue(b: ByteBuffer, at: Int, entry: Int): ResValue? {
    val flags = b.u8(at + 9)
    val count = b.getInt(at + 12)
    val entries = at + b.getInt(at + 16)
    val offsets = at + b.u16(at + 2)
    val offset =
        when {
            flags and 0x01 != 0 -> // sparse: (index, offset / 4) pairs, sorted by index
            (0 until count).firstOrNull { b.u16(offsets + it * 4) == entry }?.let { b.u16(offsets + it * 4 + 2) * 4 }
                    ?: return null
            entry >= count -> return null
            flags and 0x02 != 0 -> b.u16(offsets + entry * 2).takeIf { it != 0xFFFF }?.let { it * 4 } ?: return null
            else -> b.getInt(offsets + entry * 4).takeIf { it != -1 } ?: return null
        }
    val e = entries + offset
    val entryFlags = b.u16(e + 2)
    if (entryFlags and 0x0001 != 0) return null // a bag (style, array), never a drawable
    val (type, data) =
        if (entryFlags and 0x0008 != 0) (entryFlags ushr 8) to b.getInt(e + 4) // compact
        else (b.u8(e + b.u16(e) + 3)) to b.getInt(e + b.u16(e) + 4)
    // ResTable_config: everything but its size, the density (14) and the SDK level (24, minor 26) must be unset.
    val c = at + 20
    val size = b.getInt(c)
    val plain = (4 until size).all { it in 14..15 || it in 24..27 || b.get(c + it).toInt() == 0 }
    val density = b.u16(c + 14).let { if (it == 0 || it >= 0xFFFE) 160 else it }
    return ResValue(density, b.u16(c + 24), plain, type, data)
}

/** String [index] of the string pool chunk at [at], UTF-8 or UTF-16. */
private fun poolString(b: ByteBuffer, at: Int, index: Int): String? {
    if (index < 0 || index >= b.getInt(at + 8)) return null
    val utf8 = b.getInt(at + 16) and 0x100 != 0
    var p = at + b.getInt(at + 20) + b.getInt(at + b.u16(at + 2) + index * 4)
    if (utf8) {
        p += if (b.u8(p) and 0x80 != 0) 2 else 1 // length in characters
        val len = if (b.u8(p) and 0x80 != 0) ((b.u8(p) and 0x7F) shl 8 or b.u8(p + 1)).also { p += 2 } else b.u8(p++)
        return ByteArray(len) { b.get(p + it) }.toString(Charsets.UTF_8)
    }
    val len =
        if (b.u16(p) and 0x8000 != 0) ((b.u16(p) and 0x7FFF) shl 16 or b.u16(p + 2)).also { p += 4 }
        else b.u16(p).also { p += 2 }
    return String(CharArray(len) { b.getChar(p + it * 2) })
}
