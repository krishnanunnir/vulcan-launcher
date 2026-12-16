package dev.vulcanlauncher.home

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class SaveApkTest {
    @Test
    fun namesTheFileAfterTheAppAndVersion() {
        assertEquals("Mail 4.2.1.apk", apkFileName("Mail", "4.2.1", split = false))
        assertEquals("Mail 4.2.1.apks", apkFileName("Mail", "4.2.1", split = true))
        assertEquals("Mail.apk", apkFileName(" Mail ", null, split = false))
        assertEquals("A_B 1_2.apk", apkFileName("A/B", "1:2", split = false))
        assertEquals("app.apk", apkFileName("  ", "", split = false))
        assertEquals(100 + 4, apkFileName("x".repeat(300), "1", split = false).length)
    }

    @Test
    fun copiesOneApkAsItIs() {
        val base = temp("base", byteArrayOf(1, 2, 3))
        val out = ByteArrayOutputStream()
        writeApk(out, base, emptyList())
        assertArrayEquals(byteArrayOf(1, 2, 3), out.toByteArray())
    }

    @Test
    fun zipsASplitAppWithItsBaseFirst() {
        val base = temp("base", byteArrayOf(1))
        val split = temp("split_config.en", byteArrayOf(2, 2))
        val out = ByteArrayOutputStream()
        writeApk(out, base, listOf(split))
        val entries = mutableListOf<Pair<String, List<Byte>>>()
        ZipInputStream(out.toByteArray().inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                entries += e.name to z.readBytes().toList()
            }
        }
        assertEquals(listOf("base.apk" to listOf<Byte>(1), split.name to listOf<Byte>(2, 2)), entries)
    }

    private fun temp(name: String, bytes: ByteArray) =
        File.createTempFile(name, ".apk").apply {
            deleteOnExit()
            writeBytes(bytes)
        }
}
