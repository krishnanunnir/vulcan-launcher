package dev.vulcanlauncher.home

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Legacy shortcut icon sizing and safe PNG persistence ([scaledShortcutSize], [writeShortcutPng], #260). */
class LaunchTest {
    @Test
    fun scaledShortcutSizeCapsLongerEdgeAndRejectsNonPositive() {
        assertNull(scaledShortcutSize(0, 100))
        assertNull(scaledShortcutSize(100, 0))
        assertNull(scaledShortcutSize(-4, 48))
        assertEquals(96 to 96, scaledShortcutSize(96, 96))
        assertEquals(192 to 192, scaledShortcutSize(192, 192))
        assertEquals(192 to 96, scaledShortcutSize(400, 200))
        assertEquals(96 to 192, scaledShortcutSize(200, 400))
        // Extreme aspect ratios never round down to 0, and large ints never overflow.
        assertEquals(192 to 1, scaledShortcutSize(20_000_000, 1))
    }

    @Test
    fun writeShortcutPngCleansUpOnFalseOrException() {
        val dir = Files.createTempDirectory("vulcan-shortcut-test").toFile()
        try {
            val ok =
                writeShortcutPng(dir) { out ->
                    out.write(byteArrayOf(1, 2, 3))
                    true
                }
            assertNotNull(ok)
            assertTrue(ok!!.exists())
            assertEquals(3L, ok.length())

            val beforeCount = dir.listFiles().orEmpty().size
            assertNull(writeShortcutPng(dir) { false })
            assertEquals("failed compress must not leak a 0-byte file", beforeCount, dir.listFiles().orEmpty().size)

            assertNull(writeShortcutPng(dir) { throw IllegalStateException("recycled") })
            assertEquals("thrown compress must not leak a 0-byte file", beforeCount, dir.listFiles().orEmpty().size)
        } finally {
            dir.deleteRecursively()
        }
    }
}
