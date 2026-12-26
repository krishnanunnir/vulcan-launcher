package dev.vulcanlauncher.model

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardSearchTest {
    private val fixedNow = ZonedDateTime.of(2026, 3, 1, 12, 0, 0, 0, ZoneId.of("UTC"))

    @Test
    fun classifiesActionableClipboardTypes() {
        val color = classifyClipboard("#E8721C", fixedNow) as ClipboardHit.ColorHit
        assertEquals("#E8721C", color.preview.hex)

        val rgb = classifyClipboard("rgb(232, 114, 28)", fixedNow) as ClipboardHit.ColorHit
        assertEquals("#E8721C", rgb.preview.hex)

        val url = classifyClipboard("https://vulcanlauncher.dev/guide", fixedNow) as ClipboardHit.UrlHit
        assertEquals("https://vulcanlauncher.dev/guide", url.url)
        assertEquals("vulcanlauncher.dev/guide", url.label)

        val phone = classifyClipboard("+1 (555) 234-5678", fixedNow) as ClipboardHit.PhoneHit
        assertTrue(phone.number.contains("555"))

        val unit = classifyClipboard("10 km in miles", fixedNow) as ClipboardHit.UnitHit
        assertTrue(unit.conversion.contains("6.21"))

        val math = classifyClipboard("149 * 1.18", fixedNow) as ClipboardHit.CalcHit
        assertEquals("175.82", math.result)

        val date = classifyClipboard("in 10 days", fixedNow) as ClipboardHit.DateHit
        assertTrue(date.result.headline, date.result.headline.contains("11") && date.result.headline.contains("2026"))

        val clock = classifyClipboard("time in tokyo", fixedNow) as ClipboardHit.ClockHit
        assertEquals("Tokyo", clock.result.city)
    }

    @Test
    fun ignoresPlainTextBareNumbersAndOversizedClips() {
        assertNull(classifyClipboard(null, fixedNow))
        assertNull(classifyClipboard("   ", fixedNow))
        assertNull(classifyClipboard("just a regular sentence copied from an article", fixedNow))
        assertNull(classifyClipboard("42", fixedNow))
        assertNull(classifyClipboard("line 1\nline 2", fixedNow))
        assertNull(classifyClipboard("https://example.com/" + "a".repeat(MAX_CLIPBOARD_QUERY_CHARS), fixedNow))
    }

    @Test
    fun copiedDatesCodesAndFileNamesStayQuiet() {
        for (clip in
            listOf(
                "12/25/2024",
                "2024-01-15",
                "12-05-2024",
                "1234567",
                "378282246310005",
                "node.js",
                "report.pdf",
                "Mr.Smith",
                "3/4",
            )) {
            assertNull(clip, classifyClipboard(clip, fixedNow))
        }
        assertTrue(classifyClipboard("9876543210", fixedNow) is ClipboardHit.PhoneHit)
        assertTrue(classifyClipboard("example.com", fixedNow) is ClipboardHit.UrlHit)
    }
}
