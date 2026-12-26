package dev.vulcanlauncher.model

import java.time.ZonedDateTime

/** Maximum single-line clipboard length inspected for contextual quick actions. */
const val MAX_CLIPBOARD_QUERY_CHARS = 240

/** Actionable classification of the user's current foreground clipboard text (never logged or persisted). */
sealed class ClipboardHit(val rawText: String) {
    data class ColorHit(val raw: String, val preview: ColorPreview) : ClipboardHit(raw)

    data class UrlHit(val raw: String, val url: String, val label: String) : ClipboardHit(raw)

    data class PhoneHit(val raw: String, val number: String) : ClipboardHit(raw)

    data class UnitHit(val raw: String, val conversion: String) : ClipboardHit(raw)

    data class CalcHit(val raw: String, val result: String) : ClipboardHit(raw)

    data class DateHit(val raw: String, val result: DateCalcResult) : ClipboardHit(raw)

    data class ClockHit(val raw: String, val result: WorldClockResult) : ClipboardHit(raw)
}

/**
 * Classifies short, single-line clipboard text [raw] into a contextual offline action, or null for ordinary prose,
 * blank text, multiline blocks, or strings exceeding [MAX_CLIPBOARD_QUERY_CHARS].
 */
fun classifyClipboard(raw: String?, now: ZonedDateTime = ZonedDateTime.now()): ClipboardHit? {
    val s = raw?.trim().orEmpty()
    if (s.isEmpty() || s.length > MAX_CLIPBOARD_QUERY_CHARS || '\n' in s || '\r' in s) return null

    colorQuery(s)?.let {
        return ClipboardHit.ColorHit(s, it)
    }
    // Copied text is rarely typed as a query: a date, an order number or a file name must not pass for a sum, a phone
    // number or a site.
    if (CLIP_DATE.matches(s)) return null
    webLink(s)
        ?.takeIf { clipLooksLikeUrl(s) }
        ?.let { url ->
            return ClipboardHit.UrlHit(s, url, urlLabel(url))
        }
    phoneNumber(s)
        ?.takeIf { clipLooksLikePhone(s) }
        ?.let { num ->
            return ClipboardHit.PhoneHit(s, num)
        }
    convert(s)?.let { conv ->
        return ClipboardHit.UnitHit(s, conv)
    }
    calc(s)
        ?.takeUnless { CLIP_SLASH_OR_DASH.matches(s) }
        ?.let { v ->
            return ClipboardHit.CalcHit(s, calcText(v))
        }
    dateCalc(s, now)?.let { res ->
        return ClipboardHit.DateHit(s, res)
    }
    worldClock(s, now.toInstant(), now.zone)?.let { res ->
        return ClipboardHit.ClockHit(s, res)
    }
    return null
}

private val CLIP_DATE = Regex("^\\d{1,4}[-/.]\\d{1,2}[-/.]\\d{1,4}$")

/** Numbers joined only by `/` or `-` ("3/4", "10-12"): a fraction, a range or a code more often than a sum. */
private val CLIP_SLASH_OR_DASH = Regex("^[\\d\\s]+([-/][\\d\\s]+)+$")

private val FILE_EXTENSIONS =
    setOf(
        "js",
        "ts",
        "kt",
        "py",
        "md",
        "txt",
        "pdf",
        "png",
        "jpg",
        "jpeg",
        "gif",
        "webp",
        "zip",
        "doc",
        "docx",
        "xls",
        "xlsx",
        "csv",
        "json",
        "html",
        "mp3",
        "mp4",
        "apk",
        "exe",
        "sh",
        "java",
        "log",
    )

/**
 * A scheme, `www.`, or a lower-case host whose ending isn't a file type: "example.com", not "report.pdf" or "Mr.Smith".
 */
internal fun clipLooksLikeUrl(s: String): Boolean {
    if ("://" in s || s.startsWith("www.", ignoreCase = true)) return true
    val host = s.substringBefore('/')
    return host == host.lowercase() && host.substringAfterLast('.') !in FILE_EXTENSIONS
}

/**
 * Formatted (`+`, a space, brackets or dashes) or 10 to 12 bare digits: not a 6-digit code or a 15-digit card number.
 */
internal fun clipLooksLikePhone(s: String): Boolean {
    if (s.any { it == '+' || it == ' ' || it == '(' || it == '-' }) return true
    return s.length in 10..12
}
