package dev.vulcanlauncher.home

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.provider.CalendarContract
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import dev.vulcanlauncher.MainActivity
import dev.vulcanlauncher.R
import dev.vulcanlauncher.ui.Palette
import dev.vulcanlauncher.ui.housingFace
import dev.vulcanlauncher.ui.legend
import dev.vulcanlauncher.ui.onColor
import dev.vulcanlauncher.ui.pressable
import dev.vulcanlauncher.ui.rounded
import dev.vulcanlauncher.ui.text
import dev.vulcanlauncher.ui.tick
import dev.vulcanlauncher.ui.well
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * One calendar day in Now's 7-day agenda strip, holding both local boundaries and UTC midnight bounds for all-day
 * events.
 */
data class AgendaDay(
    val index: Int,
    val localStartMs: Long,
    val localEndMs: Long,
    val utcStartMs: Long,
    val utcEndMs: Long,
    val dayOfWeekShort: String,
    val dayOfMonth: Int,
    val dayLabel: String,
    val isToday: Boolean,
)

/** One calendar instance shown inside Now's Agenda section. */
data class AgendaEvent(
    val id: Long,
    val title: String,
    val beginMs: Long,
    val endMs: Long,
    val allDay: Boolean,
    val location: String = "",
)

/** Relative timing pill for the live `Up next` hero event. */
sealed class RelativeLead {
    data object Now : RelativeLead()

    data class InMinutes(val minutes: Int) : RelativeLead()

    data class InHours(val hours: Int, val minutes: Int) : RelativeLead()

    data object AllDay : RelativeLead()

    data object Later : RelativeLead()
}

private const val DAY_MS = 86_400_000L

/** Builds 7 consecutive local calendar days starting from [nowMs]'s date in [tz]. */
fun buildAgendaWeek(
    nowMs: Long,
    tz: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault(),
): List<AgendaDay> {
    val cal =
        Calendar.getInstance(tz, locale).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
    val dowFmt = SimpleDateFormat("EEE", locale).apply { timeZone = tz }
    val fullFmt = SimpleDateFormat("EEEE", locale).apply { timeZone = tz }
    val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC"), locale)
    return List(7) { idx ->
        val start = cal.timeInMillis
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH)
        val dom = cal.get(Calendar.DAY_OF_MONTH)
        val d = Date(start)
        val dow = dowFmt.format(d).take(3)
        val label = fullFmt.format(d)
        cal.add(Calendar.DAY_OF_MONTH, 1)
        val end = cal.timeInMillis
        utcCal.clear()
        utcCal.set(year, month, dom, 0, 0, 0)
        val utcStart = utcCal.timeInMillis
        val utcEnd = utcStart + DAY_MS
        AgendaDay(
            index = idx,
            localStartMs = start,
            localEndMs = end,
            utcStartMs = utcStart,
            utcEndMs = utcEnd,
            dayOfWeekShort = dow,
            dayOfMonth = dom,
            dayLabel = label,
            isToday = idx == 0,
        )
    }
}

/**
 * Buckets [events] into each of the 7 [days]. Timed events use local day boundaries (filtering out events already ended
 * on Today); all-day events use UTC midnight bounds so they never vanish early west of UTC or bleed east of UTC.
 */
fun bucketAgendaEvents(events: List<AgendaEvent>, days: List<AgendaDay>, nowMs: Long): List<List<AgendaEvent>> =
    days.map { day ->
        events
            .filter { ev ->
                if (ev.allDay) {
                    ev.beginMs < day.utcEndMs && ev.endMs > day.utcStartMs
                } else {
                    val overlaps = ev.beginMs < day.localEndMs && ev.endMs > day.localStartMs
                    overlaps && (!day.isToday || ev.endMs > nowMs)
                }
            }
            .distinctBy { Triple(it.id, it.beginMs, it.allDay) }
            .sortedWith(compareBy<AgendaEvent> { it.allDay }.thenBy { it.beginMs }.thenBy { it.endMs })
    }

/**
 * Picks the primary `Up next` event for Today: prefers the first active/upcoming timed event, else the first all-day
 * event.
 */
fun pickUpNext(todayEvents: List<AgendaEvent>): AgendaEvent? =
    todayEvents.firstOrNull { !it.allDay } ?: todayEvents.firstOrNull()

/** Computes the relative lead indicator for an `Up next` event on Today. */
fun computeRelativeLead(nowMs: Long, event: AgendaEvent): RelativeLead {
    if (event.allDay) return RelativeLead.AllDay
    if (event.beginMs <= nowMs && event.endMs > nowMs) return RelativeLead.Now
    val diffMs = event.beginMs - nowMs
    if (diffMs <= 0L) return RelativeLead.Now
    val mins = ((diffMs + 59_999L) / 60_000L).toInt()
    return when {
        mins < 60 -> RelativeLead.InMinutes(mins)
        mins < 24 * 60 -> RelativeLead.InHours(mins / 60, mins % 60)
        else -> RelativeLead.Later
    }
}

/**
 * Builds the Now page's unified Agenda section (7-day strip + conditional raised `Up next` faceplate + ruled timeline).
 * Moves as one reorderable section. Returns null when Calendar is off or calendar permission hasn't been granted.
 */
@SuppressLint("SetTextI18n")
internal fun MainActivity.buildNowAgenda(
    m3: Palette,
    translucentBg: Boolean,
    showStrip: Boolean,
    maxPerDay: Int,
    privacy: Boolean,
    worker: java.util.concurrent.Executor,
): View? {
    if (!looks.on("nowCalendar") || !granted(Manifest.permission.READ_CALENDAR)) return null
    val pad = (16 * dp).toInt()
    val days = buildAgendaWeek(System.currentTimeMillis())
    var selectedDay = 0
    var buckets: List<List<AgendaEvent>> = List(7) { emptyList() }
    var events = emptyList<AgendaEvent>()
    var loaded = false

    val timeFmt = SimpleDateFormat(datePattern("jmm"), Locale.getDefault())
    val root =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (20 * dp).toInt() }
        }
    val headerRow =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (8 * dp).toInt())
        }
    val titleLegend = legend(getString(R.string.set_nowCalendar), 11.5f, m3.onSurfaceVariant)
    val todayBtn =
        text(getString(R.string.now_today), 12.5f, m3.onSurface, medium = true).apply {
            gravity = Gravity.CENTER
            minHeight = (36 * dp).toInt()
            setPadding((12 * dp).toInt(), (4 * dp).toInt(), (12 * dp).toInt(), (4 * dp).toInt())
            background = pressable(rounded(m3.surfaceHigh, 18 * dp), 18 * dp, m3.onSurface)
            visibility = View.GONE
        }
    headerRow.addView(titleLegend, LinearLayout.LayoutParams(0, -2, 1f))
    headerRow.addView(todayBtn)
    root.addView(headerRow)

    val stripRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val stripWrap =
        if (showStrip) {
            HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                isFillViewport = true
                background =
                    if (m3.housing) well(16 * dp, m3.well, m3.dark)
                    else rounded(m3.well, 16 * dp, m3.outlineVariant, dp)
                val p = (4 * dp).roundToInt()
                setPadding(p, p, p, p)
                addView(stripRow, LinearLayout.LayoutParams(-1, -2))
            }
        } else null
    if (stripWrap != null) {
        root.addView(stripWrap, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (12 * dp).toInt() })
    }

    val eventsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    root.addView(eventsBox, LinearLayout.LayoutParams(-1, -2))

    fun leadText(lead: RelativeLead): String? =
        when (lead) {
            RelativeLead.Now -> getString(R.string.now_now)
            is RelativeLead.InMinutes -> getString(R.string.now_in_minutes, lead.minutes)
            is RelativeLead.InHours ->
                if (lead.minutes > 0) getString(R.string.now_in_hours_mins, lead.hours, lead.minutes)
                else getString(R.string.now_in_hours, lead.hours)
            RelativeLead.AllDay -> getString(R.string.now_all_day_short)
            RelativeLead.Later -> null
        }

    fun openEvent(id: Long) {
        runCatching {
            startActivity(
                Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)),
            )
        }
    }

    fun eventTimeRange(ev: AgendaEvent): String =
        if (ev.allDay) getString(R.string.now_all_day_short)
        else "${timeFmt.format(Date(ev.beginMs))} – ${timeFmt.format(Date(ev.endMs))}"

    fun eventTimeStart(ev: AgendaEvent): String =
        if (ev.allDay) getString(R.string.now_all_day_short) else timeFmt.format(Date(ev.beginMs))

    lateinit var renderDay: () -> Unit

    fun renderStrip() {
        if (!showStrip) return
        stripRow.removeAllViews()
        val selectedFill = m3.onSurface
        val selectedInk = onColor(selectedFill)
        val cellMinW = (48 * dp).roundToInt()
        val cellMinH = (52 * dp).roundToInt()
        for (day in days) {
            val isSel = day.index == selectedDay
            val hasEvents = buckets.getOrNull(day.index)?.isNotEmpty() == true
            val cell =
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    minimumWidth = cellMinW
                    minimumHeight = cellMinH
                    setPadding(
                        (4 * dp).roundToInt(),
                        (6 * dp).roundToInt(),
                        (4 * dp).roundToInt(),
                        (6 * dp).roundToInt(),
                    )
                    background =
                        pressable(
                            if (isSel) rounded(selectedFill, 12 * dp) else null,
                            12 * dp,
                            if (isSel) selectedInk else m3.onSurface,
                        )
                    isSelected = isSel
                    contentDescription = "${day.dayLabel} ${day.dayOfMonth}"
                    addView(
                        text(
                                day.dayOfWeekShort.uppercase(Locale.getDefault()),
                                10.5f,
                                if (isSel) selectedInk else m3.onSurfaceVariant,
                                medium = true,
                            )
                            .apply {
                                gravity = Gravity.CENTER
                                letterSpacing = 0.06f
                                alpha = if (isSel) 0.85f else 1f
                            },
                    )
                    addView(
                        text(
                                day.dayOfMonth.toString(),
                                15f,
                                if (isSel) selectedInk else m3.onSurface,
                                medium = isSel || day.isToday,
                            )
                            .apply {
                                gravity = Gravity.CENTER
                                fontFeatureSettings = "tnum"
                                setPadding(0, (2 * dp).roundToInt(), 0, (3 * dp).roundToInt())
                            },
                    )
                    addView(
                        View(context).apply {
                            val dotSize = (4 * dp).roundToInt()
                            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize)
                            background =
                                if (hasEvents) {
                                    GradientDrawable().apply {
                                        shape = GradientDrawable.OVAL
                                        setColor(if (isSel) selectedInk else m3.onSurfaceVariant)
                                    }
                                } else null
                        },
                    )
                    setOnClickListener {
                        if (selectedDay != day.index) {
                            selectedDay = day.index
                            tick()
                            renderDay()
                        }
                    }
                }
            stripRow.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    renderDay = {
        renderStrip()
        val day = days[selectedDay]
        titleLegend.text =
            if (day.isToday) getString(R.string.set_nowCalendar).uppercase(Locale.getDefault())
            else "${day.dayLabel} ${day.dayOfMonth}".uppercase(Locale.getDefault())
        todayBtn.visibility = if (day.isToday) View.GONE else View.VISIBLE
        eventsBox.removeAllViews()
        val dayEvents = buckets.getOrNull(selectedDay).orEmpty()
        if (!loaded) {
            // Keep quiet until the initial calendar query finishes so nothing flashes empty then jumps.
        } else if (dayEvents.isEmpty()) {
            // Quiet day: unboxed, calm single line — never manufacture an empty hero card.
            eventsBox.addView(
                text(
                        if (day.isToday) getString(R.string.now_agenda_empty_today)
                        else getString(R.string.now_agenda_empty_day, day.dayLabel),
                        14f,
                        m3.onSurfaceVariant,
                    )
                    .apply {
                        setPadding(
                            (2 * dp).roundToInt(),
                            (6 * dp).roundToInt(),
                            (2 * dp).roundToInt(),
                            (6 * dp).roundToInt(),
                        )
                    },
            )
        } else {
            val nowMs = System.currentTimeMillis()
            val upNext = if (day.isToday) pickUpNext(dayEvents) else null
            val limit = maxPerDay
            val rest =
                if (upNext != null) dayEvents.filter { it !== upNext }.take((limit - 1).coerceAtLeast(0))
                else dayEvents.take(limit)

            // Conditional raised faceplate: only raised when there is an active/upcoming event on Today.
            if (upNext != null) {
                val heroBg =
                    if (m3.housing) housingFace(m3.raised, 18 * dp, m3.dark)
                    else rounded(m3.surfaceContainer, 18 * dp, m3.outlineVariant, dp)
                val hero =
                    LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = pressable(heroBg, 18 * dp, m3.onSurface)
                        if (m3.housing) elevation = 1.5f * dp
                        setPadding(pad, (14 * dp).roundToInt(), pad, (14 * dp).roundToInt())
                        addView(
                            LinearLayout(context).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                addView(
                                    View(context).apply {
                                        background =
                                            GradientDrawable().apply {
                                                shape = GradientDrawable.OVAL
                                                setColor(m3.signal)
                                            }
                                    },
                                    LinearLayout.LayoutParams((7 * dp).roundToInt(), (7 * dp).roundToInt()).apply {
                                        marginEnd = (7 * dp).roundToInt()
                                    },
                                )
                                addView(
                                    legend(getString(R.string.now_up_next), 11f, m3.onSurfaceVariant),
                                    LinearLayout.LayoutParams(0, -2, 1f),
                                )
                                leadText(computeRelativeLead(nowMs, upNext))?.let { pillText ->
                                    addView(
                                        text(pillText, 12f, m3.onSurface, medium = true).apply {
                                            fontFeatureSettings = "tnum"
                                            setPadding(
                                                (9 * dp).roundToInt(),
                                                (3 * dp).roundToInt(),
                                                (9 * dp).roundToInt(),
                                                (3 * dp).roundToInt(),
                                            )
                                            background = rounded(m3.well, 10 * dp)
                                        },
                                    )
                                }
                            },
                            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (8 * dp).roundToInt() },
                        )
                        val titleStr =
                            if (privacy) getString(R.string.now_event_hidden)
                            else upNext.title.ifBlank { getString(R.string.now_upcoming) }
                        addView(
                            text(titleStr, 17f, m3.onSurface, medium = true).apply {
                                maxLines = 2
                                ellipsize = TextUtils.TruncateAt.END
                            },
                        )
                        val meta =
                            if (!privacy && upNext.location.isNotBlank()) {
                                "${eventTimeRange(upNext)} · ${upNext.location}"
                            } else eventTimeRange(upNext)
                        addView(
                            text(meta, 13.5f, m3.onSurfaceVariant).apply {
                                fontFeatureSettings = "tnum"
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                setPadding(0, (4 * dp).roundToInt(), 0, 0)
                            },
                        )
                        setOnClickListener { openEvent(upNext.id) }
                    }
                eventsBox.addView(
                    hero,
                    LinearLayout.LayoutParams(-1, -2).apply {
                        if (rest.isNotEmpty()) bottomMargin = (8 * dp).roundToInt()
                    },
                )
            }

            if (rest.isNotEmpty()) {
                val listBox =
                    LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        if (translucentBg) {
                            background = rounded((m3.surface and 0xFFFFFF) or 0xCC000000.toInt(), 14 * dp)
                            setPadding(
                                (12 * dp).roundToInt(),
                                (4 * dp).roundToInt(),
                                (12 * dp).roundToInt(),
                                (4 * dp).roundToInt(),
                            )
                        }
                    }
                rest.forEachIndexed { idx, ev ->
                    if (idx > 0) {
                        listBox.addView(
                            View(this).apply { setBackgroundColor(m3.outlineVariant) },
                            LinearLayout.LayoutParams(-1, maxOf(1, (dp * 0.75f).roundToInt())),
                        )
                    }
                    listBox.addView(
                        LinearLayout(this).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            minimumHeight = (48 * dp).roundToInt()
                            setPadding(
                                (2 * dp).roundToInt(),
                                (8 * dp).roundToInt(),
                                (2 * dp).roundToInt(),
                                (8 * dp).roundToInt(),
                            )
                            background = pressable(null, 10 * dp, m3.onSurface)
                            addView(
                                text(eventTimeStart(ev), 13f, m3.onSurfaceVariant, medium = true).apply {
                                    fontFeatureSettings = "tnum"
                                    maxLines = 2 // "All day" is longer in other languages
                                    ellipsize = TextUtils.TruncateAt.END
                                },
                                LinearLayout.LayoutParams(
                                        (68 * dp * resources.configuration.fontScale.coerceIn(1f, 1.5f)).roundToInt(),
                                        -2,
                                    )
                                    .apply {
                                        marginEnd = (10 * dp).roundToInt()
                                    },
                            )
                            addView(
                                View(context).apply { background = rounded(m3.outlineVariant, dp) },
                                LinearLayout.LayoutParams((2 * dp).roundToInt(), (22 * dp).roundToInt()).apply {
                                    marginEnd = (10 * dp).roundToInt()
                                },
                            )
                            val evTitle =
                                if (privacy) getString(R.string.now_event_hidden)
                                else ev.title.ifBlank { getString(R.string.now_upcoming) }
                            addView(
                                text(evTitle, 15f, m3.onSurface).apply {
                                    maxLines = 1
                                    ellipsize = TextUtils.TruncateAt.END
                                },
                                LinearLayout.LayoutParams(0, -2, 1f),
                            )
                            setOnClickListener { openEvent(ev.id) }
                        },
                    )
                }
                eventsBox.addView(listBox, LinearLayout.LayoutParams(-1, -2))
            }
        }
    }

    todayBtn.setOnClickListener {
        if (selectedDay != 0) {
            selectedDay = 0
            it.tick()
            renderDay()
        }
    }

    renderDay()
    // The page is built ahead of the swipe that shows it: "in 5 min" is worked out again when it does.
    // shortcut: an open page doesn't count down; add a minute tick if people keep it open.
    root.addOnAttachStateChangeListener(
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (!loaded) return
                buckets = bucketAgendaEvents(events, days, System.currentTimeMillis())
                renderDay()
            }

            override fun onViewDetachedFromWindow(v: View) = Unit
        },
    )

    val alive = lifetime.token()
    val app = applicationContext
    worker.execute {
        val uri =
            CalendarContract.Instances.CONTENT_URI.buildUpon()
                .also {
                    ContentUris.appendId(it, days.first().localStartMs - DAY_MS)
                    ContentUris.appendId(it, days.last().localEndMs + DAY_MS)
                }
                .build()
        val fetched = ArrayList<AgendaEvent>()
        runCatching {
            app.contentResolver
                .query(
                    uri,
                    arrayOf(
                        CalendarContract.Instances.EVENT_ID,
                        CalendarContract.Instances.TITLE,
                        CalendarContract.Instances.BEGIN,
                        CalendarContract.Instances.END,
                        CalendarContract.Instances.ALL_DAY,
                        CalendarContract.Instances.EVENT_LOCATION,
                    ),
                    "${CalendarContract.Instances.VISIBLE}=1 AND ${CalendarContract.Instances.SELF_ATTENDEE_STATUS}!=${CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED}",
                    null,
                    "${CalendarContract.Instances.BEGIN} ASC",
                )
                ?.use { c ->
                    while (c.moveToNext() && fetched.size < 80) {
                        fetched +=
                            AgendaEvent(
                                id = c.getLong(0),
                                title = c.getString(1).orEmpty(),
                                beginMs = c.getLong(2),
                                endMs = c.getLong(3),
                                allDay = c.getInt(4) == 1,
                                location = c.getString(5).orEmpty(),
                            )
                    }
                }
        }
        runOnUiThread {
            if (!alive() || isDestroyed) return@runOnUiThread
            events = fetched
            buckets = bucketAgendaEvents(events, days, System.currentTimeMillis())
            loaded = true
            renderDay()
        }
    }

    return root
}
