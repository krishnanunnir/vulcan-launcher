package dev.vulcanlauncher.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardBlocksTest {
    @Test
    fun sanitizeTextStripsControlBidiZalgoAndInvisibleFillersWhileKeepingZwnj() {
        val evil = "  Hello\u202E\u200B\u0007\n\n\tWorld\u2066!\uFEFF  "
        assertEquals("Hello World!", sanitizeText(evil, 48))
        assertEquals("Line one Line two", sanitizeText("Line one\r\nLine two", 48))
        assertEquals("", sanitizeText("\u0000\u202E\n\t   ", 48))
        assertEquals("", sanitizeText("\u2800\u3164\uFFA0", 48))
        assertEquals("می\u200Cخواهم", sanitizeText("می\u200C\u200Cخواهم", 48))
        val zalgo = "A" + "\u0301".repeat(20) + "B"
        assertEquals("A\u0301\u0301B", sanitizeText(zalgo, 48))
    }

    @Test
    fun sanitizeTextDoesNotSplitSurrogatePairs() {
        assertEquals("ab", sanitizeText("ab\uD83C\uDF08", 3))
        assertEquals("ab\uD83C\uDF08", sanitizeText("ab\uD83C\uDF08", 4))
        assertEquals("ok", sanitizeText("o\uD83Ck", 10))
        assertEquals("ok", sanitizeText("o\uDF08k", 10))
    }

    @Test
    fun sanitizeHexColorValidatesOpaqueRrggbbOnly() {
        assertEquals(0xFF1A2B3C.toInt(), sanitizeHexColor("#1a2b3c"))
        assertNull(sanitizeHexColor("#123"))
        assertNull(sanitizeHexColor("#801A2B3C"))
        assertNull(sanitizeHexColor("red"))
    }

    @Test
    fun localCardItemSurfaceValidation() {
        val item = Item(0, 0, 0, w = 4, h = 2, cls = "year-progress", action = LOCAL_CARD_ACTION, surface = "floating")
        assertTrue(item.isLocalCard)
        assertTrue(item.isBlock)
        assertFalse(item.isAction)
        assertEquals("floating", wellFormed(item)!!.surface)
        assertEquals("", wellFormed(item.copy(surface = "evil"))!!.surface)
    }
}
