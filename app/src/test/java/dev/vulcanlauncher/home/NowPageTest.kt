package dev.vulcanlauncher.home

import dev.vulcanlauncher.model.Item
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NowPageTest {
    private fun at(tz: TimeZone, day: Int, hour: Int, minute: Int = 0) =
        Calendar.getInstance(tz)
            .apply {
                clear()
                set(2026, Calendar.MARCH, day, hour, minute)
            }
            .timeInMillis

    private fun event(id: Long, begin: Long, end: Long, allDay: Boolean = false) =
        AgendaEvent(id, "e$id", begin, end, allDay)

    @Test
    fun allDayEventsStayOnTheirOwnDayInEveryTimeZone() {
        val utc = TimeZone.getTimeZone("UTC")
        val tenth = event(1, at(utc, 10, 0), at(utc, 11, 0), allDay = true)
        for (zone in listOf("America/Los_Angeles", "UTC", "Asia/Kolkata", "Pacific/Auckland")) {
            val tz = TimeZone.getTimeZone(zone)
            for (hour in listOf(0, 12, 23)) {
                val now = at(tz, 9, hour)
                val days = buildAgendaWeek(now, tz, Locale.US)
                val shown = bucketAgendaEvents(listOf(tenth), days, now).map { it.size }
                assertEquals("$zone at $hour", listOf(0, 1, 0, 0, 0, 0, 0), shown)
            }
        }
    }

    @Test
    fun aWeekWithAClockChangeStillHasSevenWholeDays() {
        // 8 March 2026 has 23 hours in New York.
        val tz = TimeZone.getTimeZone("America/New_York")
        val days = buildAgendaWeek(at(tz, 7, 15), tz, Locale.US)
        assertEquals((7..13).toList(), days.map { it.dayOfMonth })
        days.zipWithNext { a, b -> assertEquals(a.localEndMs, b.localStartMs) }
        assertEquals(23 * 3_600_000L, days[1].run { localEndMs - localStartMs })
    }

    @Test
    fun todayDropsWhatEndedAndUpNextPrefersATimedEvent() {
        val tz = TimeZone.getTimeZone("UTC")
        val now = at(tz, 9, 12)
        val days = buildAgendaWeek(now, tz, Locale.US)
        val allDay = event(1, at(tz, 9, 0), at(tz, 10, 0), allDay = true)
        val ended = event(2, at(tz, 9, 8), at(tz, 9, 12))
        val overnight = event(3, at(tz, 9, 22), at(tz, 10, 6))
        val buckets = bucketAgendaEvents(listOf(allDay, ended, overnight, overnight), days, now)
        assertEquals(listOf(3L, 1L), buckets[0].map { it.id })
        assertEquals(listOf(3L), buckets[1].map { it.id })
        assertEquals(overnight, pickUpNext(buckets[0]))
        assertEquals(allDay, pickUpNext(listOf(allDay)))
        assertNull(pickUpNext(emptyList()))
    }

    @Test
    fun theLeadCountsDownToNow() {
        val e = event(1, 10_000_000, 20_000_000)
        assertEquals(RelativeLead.Now, computeRelativeLead(10_000_000, e))
        assertEquals(RelativeLead.InMinutes(1), computeRelativeLead(9_999_999, e))
        assertEquals(RelativeLead.InMinutes(59), computeRelativeLead(10_000_000 - 59 * 60_000, e))
        assertEquals(RelativeLead.InHours(1, 0), computeRelativeLead(10_000_000 - 60 * 60_000, e))
        assertEquals(RelativeLead.AllDay, computeRelativeLead(0, e.copy(allDay = true)))
    }

    @Test
    fun widgetHeightsKeepToTheProvidersLimits() {
        // At 2 px a dp: 110 dp by default, 60 dp at least, 203 dp at most. The least rounds up a step, the most down.
        assertEquals(NowWidgetBounds(true, 8, 14, 25, 25), nowWidgetBounds(true, 220, 120, 406, 2f))
        // No greatest height: Large is 400 dp, and dragging goes on to 960.
        assertEquals(NowWidgetBounds(true, 8, 14, 50, 120), nowWidgetBounds(true, 220, 120, 0, 2f))
        // Taller than 400 dp by itself: Large isn't smaller than Default.
        assertEquals(63, nowWidgetBounds(true, 1000, 120, 0, 2f).large)
        // No room between the limits, limits the wrong way round, or no vertical resizing: one height.
        assertEquals(NowWidgetBounds(false, 14, 14, 14, 14), nowWidgetBounds(true, 220, 220, 222, 2f))
        assertFalse(nowWidgetBounds(true, 220, 400, 200, 2f).resizable)
        assertFalse(nowWidgetBounds(false, 220, 120, 0, 2f).resizable)
    }

    @Test
    fun aSavedHeightIsKeptAndDefaultIsStoredAsOne() {
        val b = nowWidgetBounds(true, 220, 120, 406, 2f)
        assertEquals(b.default, nowWidgetSteps(1, b))
        assertEquals(1, nowWidgetHeight(b.default, b))
        assertEquals(20, nowWidgetHeight(20, b))
        // From an older version, outside today's limits: it stays until it's changed.
        assertEquals(90, nowWidgetSteps(90, b))
        assertEquals(120, nowWidgetSteps(5000, b))
        assertEquals(30, nowWidgetSteps(30, nowWidgetBounds(false, 220, 120, 0, 2f)))
    }

    private fun widget(id: Int) = Item(0, 0, 0, widgetId = id)

    private val saved = listOf(widget(1), widget(2), widget(3))
    private val draft = NowWidgetDraft(saved, listOf("calendar", "w1", "media", "w2", "w3"))

    @Test
    fun aDraftFreesOnlyWhatNothingHolds() {
        val edited = draft.with(4).with(5).without(widget(5)).without(widget(2))
        // While it's open none of its IDs may be swept: Cancel still needs 2, Undo 5.
        assertTrue(edited.widgetIds.containsAll(listOf(1, 3, 4, 5)))
        assertEquals(setOf(2, 5), edited.freedOnSave(saved))
        assertEquals(setOf(4, 5), edited.added) // what Cancel frees
        assertEquals(emptySet<Int>(), draft.freedOnSave(saved))
    }

    @Test
    fun undoPutsAWidgetBackAndKeepsLaterEdits() {
        val back = draft.without(widget(2)).resized(1, 30).restored(widget(2))
        assertEquals(listOf(1, 2, 3), back.widgets { true }.map { it.widgetId })
        assertEquals(30, back.cards.first { it.widgetId == 1 }.h)
        assertEquals(back, back.restored(widget(2)))
        assertEquals(listOf("calendar", "w1", "media", "w2", "w3"), back.savedOrder().filter { it in draft.order })
    }

    @Test
    fun movingAWidgetLeavesTheOtherSectionsInPlace() {
        val order = reorderWithin(draft.order, listOf("w1", "w2", "w3"), 0, 2)
        assertEquals(listOf("calendar", "w2", "media", "w3", "w1"), order)
    }

    @Test
    fun aDraftSurvivesBeingStored() {
        val d = draft.with(9).resized(9, 40).copy(selected = 1)
        assertEquals(d, NowWidgetDraft.decode(d.encode()))
        assertNull(NowWidgetDraft.decode(null))
        assertNull(NowWidgetDraft.decode("{\"cards\":"))
        assertNull(NowWidgetDraft.decode("[]"))
    }
}
