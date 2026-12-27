package dev.vulcanlauncher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryActivityTest {
    @Test
    fun plainTextMimeIgnoresParametersAndCase() {
        assertTrue(isPlainTextMime("text/plain"))
        assertTrue(isPlainTextMime("text/plain; charset=utf-8"))
        assertTrue(isPlainTextMime("TEXT/PLAIN;charset=UTF-8"))
        assertTrue(isPlainTextMime(" text/plain ; format=flowed"))
        assertFalse(isPlainTextMime(null))
        assertFalse(isPlainTextMime(""))
        assertFalse(isPlainTextMime("text/plainx"))
        assertFalse(isPlainTextMime("application/json"))
        assertFalse(isPlainTextMime("application/octet-stream"))
    }
}
