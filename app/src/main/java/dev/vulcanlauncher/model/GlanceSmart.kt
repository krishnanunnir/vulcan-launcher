package dev.vulcanlauncher.model

import java.util.Locale

/** How long a detected verification code stays live on Glance and the Now page (in memory only, never saved). */
const val OTP_TTL_MS = 2 * 60_000L

/** Next alarm appears on Glance and the Now page when it rings within the next 24 hours. */
const val ALARM_WINDOW_MS = 24 * 60 * 60_000L

/** An active verification code held strictly in memory while its notification is fresh. */
data class LiveOtp(val code: String, val sender: String, val key: String, val postTime: Long)

private val OTP_KEYWORD =
    Regex(
        """(?i)(?:\b(?:otp|passcode|2fa|mfa|totp|verify|verification|authenticate|authentication|auth|sign[- ]?in|log[- ]?in|one[- ]?time|security\s+code|confirmation\s+code|confirm\s+code|access\s+code|login\s+code|pin\s+code|code|pin|token)\b|c[oó]digo|v[eé]rification|best[aä]tigung|код)""",
    )

private val EXPLICIT_CODE_AFTER_KEYWORD =
    Regex(
        """(?i)(?:otp|code|passcode|pin|token|c[oó]digo|код)\s*(?:is|:|#|-|–)?\s*(\d{3}[-\s]\d{3}|\d{4,8})\b""",
    )

private val CURRENCY_OR_DATE_NOISE =
    Regex(
        """(?i)(?:[$€£¥₹]\s*\d[\d,.\s]*|\b\d[\d,.]*\s*(?:usd|eur|gbp|inr|rs\.?|jpy|cad|aud)\b|\b\d{1,4}[/.]\d{1,2}[/.]\d{2,4}\b|\b\d{4}-\d{1,2}-\d{1,2}\b|\b\d{1,2}:\d{2}(?::\d{2})?\b|\+\d[\d\s-]{6,})""",
    )

private val STANDALONE_CANDIDATE = Regex("""(?<![\d#@/$€£¥₹+-])(\d{3}-\d{3}|\d{4,8})(?![\d])""")

private val TIMER_TEXT = Regex("""\b(\d{1,2}:\d{2}(?::\d{2})?)\b""")

private val TIMER_KEYWORD = Regex("""(?i)\b(?:timer|stopwatch|countdown|chronometer)\b""")

private val CLOCK_PKG_HINT = Regex("""(?i)(?:clock|timer|chrono|alarm)""")

/**
 * Extracts a 4–8 digit verification / OTP code from a notification's [title] and [body], or null when the text doesn't
 * look like a verification code. Rejects prices, dates, times, phone numbers and ordinary numbers without OTP wording.
 */
fun extractOtpCode(title: String, body: String): String? {
    val combined = listOf(title.trim(), body.trim()).filter { it.isNotEmpty() }.joinToString(" ")
    if (combined.length < 4 || !OTP_KEYWORD.containsMatchIn(combined)) return null
    val cleaned = CURRENCY_OR_DATE_NOISE.replace(combined, " ")

    EXPLICIT_CODE_AFTER_KEYWORD.find(cleaned)?.let { m ->
        val digits = m.groupValues[1].filter(Char::isDigit)
        if (digits.length in 4..8) return digits
    }

    val candidates =
        STANDALONE_CANDIDATE.findAll(cleaned)
            .mapNotNull { m ->
                val raw = m.groupValues[1]
                val digits = raw.filter(Char::isDigit)
                if (digits.length !in 4..8) return@mapNotNull null
                // Standalone 4-digit years ("2026") are skipped unless explicitly paired with a keyword above.
                val asInt = digits.toIntOrNull()
                if (digits.length == 4 && '-' !in raw && asInt != null && asInt in 1900..2099) return@mapNotNull null
                digits
            }
            .toList()
    // Prefer 6-digit codes (the standard TOTP/SMS OTP length), then 4/5/7/8-digit codes.
    return candidates.firstOrNull { it.length == 6 } ?: candidates.firstOrNull()
}

/**
 * Formats a verification code for visual legibility on a card ("482910" → "482 910"); copying still uses raw digits.
 */
fun formatOtpDisplay(code: String): String =
    when (code.length) {
        6 -> "${code.substring(0, 3)} ${code.substring(3)}"
        8 -> "${code.substring(0, 4)} ${code.substring(4)}"
        else -> code
    }

/** Whether [otp] is still fresh (within [OTP_TTL_MS]) and has not been dismissed or copied. */
fun isLiveOtp(otp: LiveOtp?, nowMs: Long, dismissedKeys: Set<String> = emptySet()): Boolean {
    if (otp == null || otp.key in dismissedKeys) return false
    val age = nowMs - otp.postTime
    return age in 0..OTP_TTL_MS
}

/** Formats a timer or stopwatch duration in milliseconds as `M:SS` or `H:MM:SS` (never negative). */
fun formatTimerCountdown(durationMs: Long): String {
    val totalSec = maxOf(0L, (durationMs + 500L) / 1000L)
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hours > 0) String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
    else String.format(Locale.US, "%02d:%02d", mins, secs)
}

/**
 * Extracts a short countdown or stopwatch reading from an ongoing clock/timer notification, or null when the
 * notification isn't an active timer.
 */
fun extractTimerText(
    pkg: String,
    title: String,
    body: String,
    chronometerBaseMs: Long,
    usesChronometer: Boolean,
    countDown: Boolean,
    elapsedRealtimeMs: Long,
): String? {
    val combined = "$title $body"
    val looksLikeTimer = CLOCK_PKG_HINT.containsMatchIn(pkg) || TIMER_KEYWORD.containsMatchIn(combined)
    if (!looksLikeTimer) return null
    if (usesChronometer && chronometerBaseMs > 0L) {
        if (countDown) {
            val remaining = chronometerBaseMs - elapsedRealtimeMs
            if (remaining > 0L) return formatTimerCountdown(remaining)
        } else {
            val elapsed = elapsedRealtimeMs - chronometerBaseMs
            if (elapsed in 0L until 24 * 60 * 60_000L) return formatTimerCountdown(elapsed)
        }
    }
    if (TIMER_KEYWORD.containsMatchIn(combined)) {
        TIMER_TEXT.find(combined)?.let {
            return it.groupValues[1]
        }
    }
    return null
}

/** Whether the next alarm at [triggerTimeMs] falls inside the upcoming [windowMs] window from [nowMs]. */
fun nextAlarmWithinWindow(triggerTimeMs: Long, nowMs: Long, windowMs: Long = ALARM_WINDOW_MS): Boolean =
    triggerTimeMs > nowMs && triggerTimeMs - nowMs <= windowMs
