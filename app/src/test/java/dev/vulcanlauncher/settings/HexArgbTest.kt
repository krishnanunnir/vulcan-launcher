package dev.vulcanlauncher.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class HexArgbTest {
    @Test
    fun alphaIsPreservedEvenWhenOpaque() {
        assertEquals("#FF112233", hexArgb(0xFF112233.toInt(), allowAlpha = true))
        assertEquals("#80112233", hexArgb(0x80112233.toInt(), allowAlpha = true))
        assertEquals("#112233", hexArgb(0xFF112233.toInt(), allowAlpha = false))
    }
}
