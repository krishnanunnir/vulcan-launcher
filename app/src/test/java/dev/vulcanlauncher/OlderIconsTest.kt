package dev.vulcanlauncher

import dev.vulcanlauncher.icons.olderIconFile
import dev.vulcanlauncher.icons.zipStored
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OlderIconsTest {
    /** One value of entry [entry] in a config: [density], [sdk], night mode when [night]; a file or a reference. */
    private class V(
        val entry: Int,
        val density: Int,
        val sdk: Int,
        val file: String? = null,
        val ref: Int = 0,
        val night: Boolean = false,
    )

    private class Out {
        val b = ByteArrayOutputStream()

        fun u8(v: Int) = apply { b.write(v) }

        fun u16(v: Int) = apply { b.write(v and 0xFF).also { b.write(v ushr 8 and 0xFF) } }

        fun u32(v: Int) = apply { u16(v and 0xFFFF).u16(v ushr 16) }

        fun bytes(a: ByteArray) = apply { b.write(a) }

        fun pad4() = apply { while (b.size() % 4 != 0) b.write(0) }

        fun size() = b.size()

        fun get(): ByteArray = b.toByteArray()
    }

    private fun chunk(type: Int, header: ByteArray, body: ByteArray) =
        Out().u16(type).u16(header.size + 8).u32(8 + header.size + body.size).bytes(header).bytes(body).get()

    private fun pool(strings: List<String>, utf8: Boolean): ByteArray {
        val data = Out()
        val offsets = strings.map { s ->
            data.size().also {
                if (utf8) {
                    val bytes = s.toByteArray()
                    data.u8(s.length).u8(bytes.size).bytes(bytes).u8(0)
                } else {
                    data.u16(s.length)
                    s.forEach { c -> data.u16(c.code) }
                    data.u16(0)
                }
            }
        }
        data.pad4()
        val header = Out().u32(strings.size).u32(0).u32(if (utf8) 0x100 else 0).u32(28 + 4 * strings.size).u32(0).get()
        val offs = Out().apply { offsets.forEach { u32(it) } }.get()
        return chunk(0x0001, header, offs + data.get())
    }

    /** A type chunk for one config, entries 0 until [count]; [sparse] or [offset16] offsets, [compact] entries. */
    private fun type(
        values: List<V>,
        count: Int,
        strings: List<String>,
        sparse: Boolean,
        offset16: Boolean,
        compact: Boolean,
    ): ByteArray {
        val c = values.first()
        val config = ByteArray(64).also { it[0] = 64 }
        ByteBuffer.wrap(config).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(14, c.density.toShort())
            putShort(24, c.sdk.toShort())
            if (c.night) put(29, 0x20)
        }
        val entries = Out()
        val at = mutableMapOf<Int, Int>()
        for (v in values) {
            at[v.entry] = entries.size()
            val (t, data) = if (v.file != null) 0x03 to strings.indexOf(v.file) else 0x01 to v.ref
            if (compact) entries.u16(0).u16(0x0008 or (t shl 8)).u32(data)
            else entries.u16(8).u16(0).u32(0).u16(8).u8(0).u8(t).u32(data)
        }
        val offsets =
            Out().apply {
                when {
                    sparse -> at.toSortedMap().forEach { (i, o) -> u16(i).u16(o / 4) }
                    offset16 -> (0 until count).forEach { u16(at[it]?.div(4) ?: 0xFFFF) }
                    else -> (0 until count).forEach { u32(at[it] ?: -1) }
                }
            }
        val flags = (if (sparse) 0x01 else 0) or (if (offset16) 0x02 else 0)
        val n = if (sparse) at.size else count
        val headerLen = 8 + 12 + config.size
        val header = Out().u8(1).u8(flags).u16(0).u32(n).u32(headerLen + offsets.size()).bytes(config).get()
        return chunk(0x0201, header, offsets.get() + entries.get())
    }

    private fun table(
        values: List<V>,
        utf8: Boolean = true,
        sparse: Boolean = false,
        offset16: Boolean = false,
        compact: Boolean = false,
    ): ByteBuffer {
        val strings = values.mapNotNull { it.file }.distinct()
        val count = values.maxOf { it.entry } + 1
        val types =
            values
                .groupBy { Triple(it.density, it.sdk, it.night) }
                .values
                .map { type(it, count, strings, sparse, offset16, compact) }
                .fold(ByteArray(0)) { a, t -> a + t }
        val pkgHeader = Out().u32(0x7f).bytes(ByteArray(256)).u32(0).u32(0).u32(0).u32(0).u32(0).get()
        val pkg = chunk(0x0200, pkgHeader, pool(listOf("mipmap"), utf8) + pool(listOf("ic_launcher"), utf8) + types)
        return ByteBuffer.wrap(chunk(0x0002, Out().u32(1).get(), pool(strings, utf8) + pkg))
    }

    private val icon = 0x7f010000

    private val launcherIcon =
        listOf(
            V(0, 0xFFFE, 26, "res/a.xml"),
            V(0, 160, 4, "res/m.png"),
            V(0, 480, 4, "res/x.png"),
            V(0, 640, 4, "res/n.png", night = true),
        )

    @Test
    fun picksTheDensestPlainOlderBitmap() {
        assertEquals("res/x.png" to 480, olderIconFile(table(launcherIcon), icon))
        assertEquals("res/x.png" to 480, olderIconFile(table(launcherIcon, utf8 = false), icon))
        assertEquals("res/x.png" to 480, olderIconFile(table(launcherIcon, sparse = true, compact = true), icon))
        assertEquals("res/x.png" to 480, olderIconFile(table(launcherIcon, offset16 = true), icon))
    }

    @Test
    fun followsAReference() {
        val t = table(listOf(V(0, 0xFFFE, 26, "res/a.xml"), V(0, 0, 0, ref = 0x7f010001), V(1, 320, 4, "res/l.webp")))
        assertEquals("res/l.webp" to 320, olderIconFile(t, icon))
    }

    @Test
    fun noneWhenOnlyAdaptiveOrDrawableXml() {
        assertNull(olderIconFile(table(listOf(V(0, 0xFFFE, 26, "res/a.xml"), V(0, 0, 0, "res/v.xml"))), icon))
        assertNull(olderIconFile(table(launcherIcon), 0x7f010003)) // past the entries
        assertNull(olderIconFile(table(launcherIcon), 0x7f020000)) // another type
        assertNull(olderIconFile(table(launcherIcon), 0x01010000)) // another package
        assertNull(olderIconFile(ByteBuffer.wrap(ByteArray(40)), icon))
        // Cut short anywhere, it reads nothing rather than throwing.
        val whole = table(launcherIcon).array()
        for (n in listOf(10, 100, whole.size / 2, whole.size - 4)) assertNull(
            olderIconFile(ByteBuffer.wrap(whole.copyOf(n)), icon),
        )
    }

    @Test
    fun referenceCyclesAndDagsTerminateFast() {
        // Mutual cycle + multi-branch DAG in TYPE_REFERENCE must not hang or blow up exponentially.
        val dag =
            (0 until 32).flatMap { d ->
                listOf(
                    V(0, density = 160 + d, sdk = 4, ref = 0x7f010001),
                    V(1, density = 160 + d, sdk = 4, ref = 0x7f010000),
                )
            }
        assertNull(olderIconFile(table(dag), icon))
    }

    @Test
    fun storedZipEntry() {
        val arsc = ByteArray(300) { it.toByte() }
        val zip =
            ByteArrayOutputStream().also { o ->
                ZipOutputStream(o).use { z ->
                    z.putNextEntry(ZipEntry("classes.dex"))
                    z.write(ByteArray(500))
                    z.putNextEntry(
                        ZipEntry("resources.arsc").apply {
                            method = ZipEntry.STORED
                            size = arsc.size.toLong()
                            crc = CRC32().apply { update(arsc) }.value
                        },
                    )
                    z.write(arsc)
                    z.setComment("a comment")
                }
            }
        val z = ByteBuffer.wrap(zip.toByteArray())
        val got = checkNotNull(zipStored(z, "resources.arsc"))
        assertArrayEquals(arsc, ByteArray(got.remaining()).also { got.get(it) })
        assertNull(zipStored(z, "classes.dex")) // compressed
        assertNull(zipStored(z, "missing"))
        assertNull(zipStored(ByteBuffer.wrap(ByteArray(10)), "resources.arsc"))
    }
}
