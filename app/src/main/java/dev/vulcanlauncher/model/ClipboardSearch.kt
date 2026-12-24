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
    webLink(s)?.let { url ->
        return ClipboardHit.UrlHit(s, url, urlLabel(url))
    }
    phoneNumber(s)?.let { num ->
        return ClipboardHit.PhoneHit(s, num)
    }
    convert(s)?.let { conv ->
        return ClipboardHit.UnitHit(s, conv)
    }
    calc(s)?.let { v ->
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
