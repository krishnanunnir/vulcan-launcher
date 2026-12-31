package dev.vulcanlauncher.home

import android.Manifest
import android.content.ComponentName
import android.content.ContentUris
import android.content.Intent
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.CalendarContract
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import dev.vulcanlauncher.BadgeService
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.ui.text
import java.util.Date

// The clock: a home item showing the time, date and one line of status (the glance).

/**
 * Formats a date string for a 2-line widget cell (#267): when [raw] doesn't fit on one line, splitting right after the
 * comma keeps "Friday,\nDecember 11" readable instead of orphaning the day number.
 */
internal fun formatClockDateForWrap(raw: String, fitsSingleLine: Boolean): String {
    if (fitsSingleLine) return raw
    val comma = raw.indexOf(", ")
    return if (comma > 0 && comma + 2 < raw.length) raw.substring(0, comma + 1) + "\n" + raw.substring(comma + 2)
    else raw
}

/**
 * Largest integer text size in [[minSp], [maxSp]] whose measured layout height fits in [maxHeightPx] within [maxLines]
 * lines without overflow (#267).
 */
internal fun fitClockDateSp(
    maxSp: Int,
    minSp: Int,
    maxHeightPx: Int,
    maxLines: Int = 2,
    measure: (Int) -> Pair<Int, Int>,
): Int {
    if (maxHeightPx <= 0) return minSp
    for (sp in maxSp downTo minSp) {
        val (lines, h) = measure(sp)
        if (lines <= maxLines && h <= maxHeightPx) return sp
    }
    return minSp
}

/**
 * Largest integer text size in [[minSp], [maxSp]] whose single-line big clock fits inside [maxWidthPx] × [maxHeightPx]
 * without clipping (#267).
 */
internal fun fitClockTimeSp(
    maxSp: Int,
    minSp: Int,
    maxWidthPx: Int,
    maxHeightPx: Int,
    measure: (Int) -> Pair<Int, Int>,
): Int {
    if (maxWidthPx <= 0 || maxHeightPx <= 0) return minSp
    var lo = minSp
    var hi = maxSp
    var best = minSp
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        val (w, h) = measure(mid)
        if (w <= maxWidthPx && h <= maxHeightPx) {
            best = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return best
}

/**
 * The clock item's view. Appliance: a large light clock over a printed legend (date · status); otherwise the date over
 * a status line ("glanceStyle" picks either). The big clock grows with the item, like a clock widget. The date or clock
 * opens the calendar or clock; the status line is filled by [Glance.update]. A long-press anywhere on it is the item's
 * own (move, resize, remove).
 */
fun MainActivity.clockView(): LinearLayout {
    val big =
        when (looks.str("glanceStyle")) {
            "clock" -> true
            "date" -> false
            else -> m3.housing
        }
    val color = looks.color("labelColor")
    fun TextView.look() = apply { if (looks.on("labelShadow")) setShadowLayer(4 * dp, 0f, dp, 0x66000000) }
    val calendar = {
        runCatching {
            startActivity(
                Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        Unit
    }
    var bigClock: TextClock? = null
    var legendRow: LinearLayout? = null
    var dateClock: TextClock? = null
    var statusView: TextView? = null
    return object : LinearLayout(this) {
            private val measurePaint = android.text.TextPaint()
            private var pendingBigSp = 0
            private var pendingBigApply: Runnable? = null
            private var pendingDateSp = 0
            private var pendingDateFormat: String? = null
            private var pendingDateApply: Runnable? = null

            private fun scheduleBigClockUpdate(sp: Int) {
                val bc = bigClock ?: return
                val targetPx =
                    android.util.TypedValue.applyDimension(
                        android.util.TypedValue.COMPLEX_UNIT_SP,
                        sp.toFloat(),
                        resources.displayMetrics,
                    )
                if (kotlin.math.abs(bc.textSize - targetPx) <= 0.5f) {
                    pendingBigApply?.let(::removeCallbacks)
                    pendingBigApply = null
                    return
                }
                pendingBigSp = sp
                if (pendingBigApply != null) return
                val apply = Runnable {
                    pendingBigApply = null
                    val clock = bigClock ?: return@Runnable
                    if (!isAttachedToWindow) return@Runnable
                    val nextPx =
                        android.util.TypedValue.applyDimension(
                            android.util.TypedValue.COMPLEX_UNIT_SP,
                            pendingBigSp.toFloat(),
                            resources.displayMetrics,
                        )
                    if (kotlin.math.abs(clock.textSize - nextPx) > 0.5f) {
                        clock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, pendingBigSp.toFloat())
                    }
                }
                pendingBigApply = apply
                post(apply)
            }

            private fun scheduleDateUpdate(sp: Int, formatted: String) {
                val dc = dateClock ?: return
                val targetPx =
                    android.util.TypedValue.applyDimension(
                        android.util.TypedValue.COMPLEX_UNIT_SP,
                        sp.toFloat(),
                        resources.displayMetrics,
                    )
                val sizeChanged = kotlin.math.abs(dc.textSize - targetPx) > 0.5f
                val formatChanged = dc.format12Hour != formatted || dc.format24Hour != formatted
                if (!sizeChanged && !formatChanged) {
                    pendingDateApply?.let(::removeCallbacks)
                    pendingDateApply = null
                    return
                }
                pendingDateSp = sp
                pendingDateFormat = formatted
                if (pendingDateApply != null) return
                val apply = Runnable {
                    pendingDateApply = null
                    val clock = dateClock ?: return@Runnable
                    if (!isAttachedToWindow) return@Runnable
                    val nextPx =
                        android.util.TypedValue.applyDimension(
                            android.util.TypedValue.COMPLEX_UNIT_SP,
                            pendingDateSp.toFloat(),
                            resources.displayMetrics,
                        )
                    if (kotlin.math.abs(clock.textSize - nextPx) > 0.5f) {
                        clock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, pendingDateSp.toFloat())
                    }
                    val nextFmt = pendingDateFormat
                    if (nextFmt != null && (clock.format12Hour != nextFmt || clock.format24Hour != nextFmt)) {
                        clock.format12Hour = nextFmt
                        clock.format24Hour = nextFmt
                    }
                }
                pendingDateApply = apply
                post(apply)
            }

            override fun onDetachedFromWindow() {
                pendingBigApply?.let(::removeCallbacks)
                pendingBigApply = null
                pendingDateApply?.let(::removeCallbacks)
                pendingDateApply = null
                super.onDetachedFromWindow()
            }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val bc = bigClock
                val lr = legendRow
                val dc = dateClock
                if (
                    big &&
                        bc != null &&
                        MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED &&
                        MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED
                ) {
                    val availW = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(1)
                    val availH = (MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom).coerceAtLeast(1)
                    val legendH =
                        if (lr != null) {
                            lr.measure(
                                MeasureSpec.makeMeasureSpec(availW, MeasureSpec.AT_MOST),
                                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                            )
                            lr.measuredHeight
                        } else 0
                    val timeMaxH = (availH - legendH).coerceAtLeast(1)
                    val raw = bc.text?.toString()?.takeIf { it.isNotEmpty() } ?: "00:00"
                    val sp =
                        fitClockTimeSp(200, 20, availW, timeMaxH) { candidateSp ->
                            measurePaint.set(bc.paint)
                            measurePaint.textSize =
                                android.util.TypedValue.applyDimension(
                                    android.util.TypedValue.COMPLEX_UNIT_SP,
                                    candidateSp.toFloat(),
                                    resources.displayMetrics,
                                )
                            val textW =
                                kotlin.math
                                    .ceil(
                                        maxOf(measurePaint.measureText(raw), measurePaint.measureText("00:00"))
                                            .toDouble(),
                                    )
                                    .toInt()
                            val fm = measurePaint.fontMetricsInt
                            val textH = (fm.descent - fm.ascent).coerceAtLeast(1)
                            textW to textH
                        }
                    scheduleBigClockUpdate(sp)
                }
                if (!big && dc != null && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
                    val availW = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(1)
                    val availH =
                        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE
                        else (MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom).coerceAtLeast(1)
                    val sv = statusView
                    val statusH =
                        if (sv != null && sv.visibility == View.VISIBLE) {
                            sv.measure(
                                MeasureSpec.makeMeasureSpec(availW, MeasureSpec.AT_MOST),
                                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                            )
                            sv.measuredHeight
                        } else 0
                    val dateAvailH = (availH - statusH).coerceAtLeast(1)
                    val raw = dc.text?.toString().orEmpty()
                    if (raw.isNotEmpty()) {
                        val unwrapped = raw.replace(",\n", ", ")
                        val sp =
                            fitClockDateSp(22, 11, dateAvailH, maxLines = 2) { candidateSp ->
                                val paint =
                                    android.text.TextPaint(dc.paint).apply {
                                        textSize =
                                            android.util.TypedValue.applyDimension(
                                                android.util.TypedValue.COMPLEX_UNIT_SP,
                                                candidateSp.toFloat(),
                                                resources.displayMetrics,
                                            )
                                    }
                                val single = paint.measureText(unwrapped) <= availW
                                val candidateText = formatClockDateForWrap(unwrapped, single)
                                val sl =
                                    android.text.StaticLayout.Builder.obtain(
                                            candidateText,
                                            0,
                                            candidateText.length,
                                            paint,
                                            availW,
                                        )
                                        .setIncludePad(false)
                                        .build()
                                sl.lineCount to sl.height
                            }
                        val targetPaint =
                            android.text.TextPaint(dc.paint).apply {
                                textSize =
                                    android.util.TypedValue.applyDimension(
                                        android.util.TypedValue.COMPLEX_UNIT_SP,
                                        sp.toFloat(),
                                        resources.displayMetrics,
                                    )
                            }
                        val singleLine = targetPaint.measureText(unwrapped) <= availW
                        val pattern = datePattern("EEEEdMMMM")
                        val formatted =
                            if (!singleLine && pattern.contains(", ")) pattern.replaceFirst(", ", ",\n") else pattern
                        scheduleDateUpdate(sp, formatted)
                    }
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }
        .apply {
            orientation = LinearLayout.VERTICAL
            // Big clock & date aligns cleanly to the top edge alongside adjacent icons; date-only centres vertically
            // (#267).
            gravity = if (big) Gravity.TOP else Gravity.CENTER_VERTICAL
            tag = big
            val box = this
            // A part held is the box held: the box buzzes as Haptic feedback says, so the part doesn't as well.
            fun View.holdsBox() {
                isHapticFeedbackEnabled = false
                setOnLongClickListener { box.performLongClick() }
            }
            val vPad = ((if (big) 4 else 8) * dp).toInt()
            setPadding((12 * dp).toInt(), vPad, (12 * dp).toInt(), vPad)
            if (big) {
                val tc =
                    TextClock(context).apply {
                        format12Hour = "h:mm"
                        format24Hour = "HH:mm"
                        textSize = 48f
                        gravity = Gravity.START or Gravity.TOP
                        maxLines = 1
                        letterSpacing = -0.02f
                        includeFontPadding = false
                        setTextColor(color)
                        typeface =
                            android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)
                        look()
                        setOnClickListener {
                            runCatching {
                                startActivity(
                                    Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        }
                        holdsBox()
                    }
                bigClock = tc
                addView(tc, LinearLayout.LayoutParams(-1, -2))
            }
            // Appliance: date and status on one printed legend line ("MON 19 OCT · CHARGED"); otherwise two lines.
            val legend = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            legendRow = legend
            val dc =
                TextClock(context).apply {
                    if (big) {
                        format12Hour = datePattern("EEEdMMM")
                        format24Hour = format12Hour
                        textSize = 13f
                        letterSpacing = 0.12f
                        isAllCaps = true
                        maxLines = 1
                        includeFontPadding = false
                        setPadding(0, (2 * dp).toInt(), 0, 0)
                    } else {
                        format12Hour = datePattern("EEEEdMMMM")
                        format24Hour = format12Hour
                        textSize = 22f
                        maxLines = 2
                        includeFontPadding = false
                    }
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(color)
                    typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                    look()
                    setOnClickListener { calendar() }
                    holdsBox()
                }
            dateClock = dc
            legend.addView(dc, LinearLayout.LayoutParams(if (big) -2 else -1, -2))
            if (big) addView(legend, LinearLayout.LayoutParams(-1, -2))
            else addView(legend.getChildAt(0).also { legend.removeAllViews() }, LinearLayout.LayoutParams(-1, -2))
            val sv =
                TextView(context).apply {
                    tag = "status"
                    textSize = if (big) 13f else 15f
                    if (big) {
                        letterSpacing = 0.12f
                        isAllCaps = true
                        typeface =
                            android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                        includeFontPadding = false
                        setPadding(0, (2 * dp).toInt(), 0, 0)
                    } else {
                        includeFontPadding = false
                        setPadding(0, (2 * dp).toInt(), 0, 0)
                    }
                    setTextColor(if (big) color else color and 0xFFFFFF or 0xD9000000.toInt())
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    look()
                    holdsBox()
                }
            statusView = sv
            (if (big) legend else this).addView(sv, LinearLayout.LayoutParams(-2, -2))
        }
}

/** The clock views on home, from [MainActivity.views]. */
val MainActivity.clocks
    get() = views.filterKeys { it.isClock }.values

/**
 * One worker for the glance line's lookups (a media-session and a calendar query), which are binder and provider calls.
 */
private val glanceWorker =
    java.util.concurrent
        .ThreadPoolExecutor(
            1,
            1,
            10L,
            java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.LinkedBlockingQueue(),
        ) { r ->
            Thread(r, "vulcan-glance").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
        }
        .apply { allowCoreThreadTimeOut(true) }

/** The clock's status line (the glance). Home keeps one, as `glance`. */
class Glance(private val a: MainActivity) {
    /** The last answer. */
    private var status: Pair<String, (() -> Unit)?>? = null

    /** The number of the latest lookup. */
    @Volatile private var asked = 0

    /**
     * Refreshes the glance status line: what's playing, else the next event today, else charging, else nothing. The
     * last answer is shown at once (a clock just rendered keeps its line), and the new one is looked up off the UI
     * thread.
     */
    fun update() {
        if (a.clocks.isEmpty()) return
        show(status)
        val mine = ++asked
        glanceWorker.execute {
            if (asked != mine) return@execute // a newer update is queued behind this one
            val s = runCatching { a.glanceStatus() }.getOrNull()
            a.runOnUiThread {
                if (asked == mine && !a.isDestroyed) {
                    status = s
                    show(s)
                }
            }
        }
    }

    private fun show(status: Pair<String, (() -> Unit)?>?) {
        val (text, tap) = status ?: (null to null)
        for (c in a.clocks) {
            val line = c.findViewWithTag<TextView>("status") ?: continue
            line.text = if (text != null && c.tag == true) " · $text" else text
            line.visibility = if (text == null) View.GONE else View.VISIBLE
            line.setOnClickListener(tap?.let { f -> View.OnClickListener { f() } })
        }
    }
}

private fun MainActivity.glanceStatus(): Pair<String, (() -> Unit)?>? {
    // Media sessions are readable only with notification access (the badge service).
    runCatching {
        getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(this, BadgeService::class.java))
            .firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
    }
        .getOrNull()
        ?.let { c ->
            val md = c.metadata
            val what =
                listOfNotNull(
                        md?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE),
                        md?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST),
                    )
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                    .ifEmpty { getString(R.string.now_playing) }
            val action = c.sessionActivity
            return "♪  $what" to
                {
                    action?.let { runCatching { it.sendAllowed() } }
                    Unit
                }
        }
    if (granted(Manifest.permission.READ_CALENDAR))
        runCatching {
            val now = System.currentTimeMillis()
            val endOfDay =
                java.util.Calendar.getInstance()
                    .apply {
                        set(java.util.Calendar.HOUR_OF_DAY, 23)
                        set(java.util.Calendar.MINUTE, 59)
                        set(java.util.Calendar.SECOND, 59)
                    }
                    .timeInMillis
            val uri =
                CalendarContract.Instances.CONTENT_URI.buildUpon()
                    .also {
                        ContentUris.appendId(it, now)
                        ContentUris.appendId(it, endOfDay)
                    }
                    .build()
            contentResolver
                .query(
                    uri,
                    arrayOf(
                        CalendarContract.Instances.EVENT_ID,
                        CalendarContract.Instances.TITLE,
                        CalendarContract.Instances.BEGIN,
                    ),
                    "${CalendarContract.Instances.ALL_DAY}=0 AND ${CalendarContract.Instances.VISIBLE}=1 AND ${CalendarContract.Instances.SELF_ATTENDEE_STATUS}!=${CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED} AND ${CalendarContract.Instances.END}>?",
                    arrayOf(now.toString()),
                    "${CalendarContract.Instances.BEGIN} ASC",
                )
                ?.use { c ->
                    if (c.moveToFirst()) {
                        val id = c.getLong(0)
                        val at =
                            if (c.getLong(2) <= now) getString(R.string.now_now)
                            else android.text.format.DateFormat.getTimeFormat(this).format(Date(c.getLong(2)))
                        return "$at  ${c.getString(1) ?: ""}" to
                            {
                                runCatching {
                                    startActivity(
                                        Intent(
                                                Intent.ACTION_VIEW,
                                                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id),
                                            )
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                                Unit
                            }
                    }
                }
        }
    val b = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
    val level =
        b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) * 100 /
            maxOf(1, b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100))
    return when (b.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)) {
        android.os.BatteryManager.BATTERY_STATUS_CHARGING -> getString(R.string.charging, level) to null
        android.os.BatteryManager.BATTERY_STATUS_FULL -> getString(R.string.charged) to null
        else -> null
    }
}
