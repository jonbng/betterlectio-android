package dk.betterlectio.android.feature.schedule

import dk.betterlectio.android.feature.schedule.ScheduleQuickWins.NextSchoolDay
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class ScheduleQuickWinsTest {
    private val wed = LocalDate.of(2026, 12, 16)

    private fun lesson(
        id: String,
        date: LocalDate,
        start: String,
        end: String,
        status: EventStatus = EventStatus.NORMAL,
        hold: String? = "HE1",
        team: String = "2v ma",
        allDay: Boolean = false,
    ): ScheduleEvent {
        val (sh, sm) = start.split(":").map(String::toInt)
        val (eh, em) = end.split(":").map(String::toInt)
        return ScheduleEvent(
            id = id,
            title = "Matematik",
            team = team,
            holdId = hold,
            status = status,
            start = date.atTime(sh, sm),
            end = date.atTime(eh, em),
            date = date,
            isAllDay = allDay,
        )
    }

    private fun appointment(id: String, date: LocalDate, start: String, end: String) =
        lesson(id, date, start, end, hold = null, team = PRIVATE_EVENT_TEAM_TOKEN)

    private fun periods(events: List<ScheduleEvent>) =
        ScheduleQuickWins.freePeriods(events).map { "${it.start.toLocalTime()}-${it.end.toLocalTime()}" }

    // ── freePeriods ──────────────────────────────────────────────────────

    @Test
    fun free_period_between_two_lessons_with_minutes() {
        val free = ScheduleQuickWins.freePeriods(
            listOf(lesson("A", wed, "08:10", "10:05"), lesson("B", wed, "11:40", "13:10")),
        )
        assertEquals(1, free.size)
        assertEquals(wed.atTime(10, 5), free[0].start)
        assertEquals(wed.atTime(11, 40), free[0].end)
        assertEquals(95, free[0].minutes)
        assertEquals(1 to 35, ScheduleQuickWins.splitMinutes(free[0].minutes))
    }

    @Test
    fun thirty_minutes_is_free_twenty_nine_is_a_break() {
        assertEquals(
            listOf("09:50-10:20"),
            periods(listOf(lesson("A", wed, "08:10", "09:50"), lesson("B", wed, "10:20", "11:00"))),
        )
        assertEquals(
            emptyList<String>(),
            periods(listOf(lesson("A", wed, "08:10", "09:50"), lesson("B", wed, "10:19", "11:00"))),
        )
    }

    @Test
    fun overlapping_and_nested_lessons_merge_before_gaps_are_measured() {
        val events = listOf(
            lesson("A", wed, "08:10", "09:50"),
            lesson("B", wed, "09:00", "10:30"), // overlaps A, ends later
            lesson("C", wed, "09:10", "09:40"), // nested inside A
            lesson("D", wed, "11:30", "12:00"),
        )
        assertEquals(listOf("10:30-11:30"), periods(events))
    }

    @Test
    fun input_order_does_not_matter() {
        val events = listOf(
            lesson("D", wed, "13:00", "14:00"),
            lesson("A", wed, "08:10", "09:00"),
            lesson("B", wed, "10:00", "11:00"),
        )
        assertEquals(listOf("09:00-10:00", "11:00-13:00"), periods(events))
    }

    @Test
    fun cancelled_lesson_leaves_its_slot_free() {
        val events = listOf(
            lesson("A", wed, "08:10", "09:50"),
            lesson("B", wed, "10:05", "11:45", status = EventStatus.CANCELLED),
            lesson("C", wed, "12:25", "14:05"),
        )
        assertEquals(listOf("09:50-12:25"), periods(events))
    }

    @Test
    fun no_leading_or_trailing_gaps_even_with_cancelled_ends() {
        val events = listOf(
            lesson("X", wed, "08:10", "09:50", status = EventStatus.CANCELLED),
            lesson("A", wed, "10:05", "11:45"),
            lesson("B", wed, "11:55", "13:00"),
            lesson("Y", wed, "14:15", "15:55", status = EventStatus.CANCELLED),
        )
        assertEquals(emptyList<String>(), periods(events))
        assertEquals(emptyList<String>(), periods(listOf(lesson("A", wed, "10:05", "11:45"))))
        assertEquals(emptyList<String>(), periods(emptyList()))
    }

    @Test
    fun private_appointments_fill_time_but_never_stretch_the_day() {
        val events = listOf(
            lesson("A", wed, "08:10", "09:50"),
            appointment("P1", wed, "10:30", "11:00"), // inside the gap: splits it
            lesson("B", wed, "12:00", "13:00"),
            appointment("P2", wed, "17:00", "18:00"), // after school: no trailing 'Fri'
        )
        assertEquals(listOf("09:50-10:30", "11:00-12:00"), periods(events))
    }

    @Test
    fun all_day_and_multi_day_items_are_ignored() {
        val trip = ScheduleEvent(
            id = "T",
            title = "Studietur",
            start = wed.atTime(7, 0),
            end = wed.plusDays(2).atTime(18, 0),
            date = wed,
        )
        val events = listOf(
            lesson("A", wed, "08:10", "09:00"),
            lesson("ALL", wed, "00:00", "23:59", allDay = true),
            trip,
            lesson("B", wed, "10:00", "11:00"),
        )
        assertEquals(listOf("09:00-10:00"), periods(events))
    }

    // ── nextSchoolDay ────────────────────────────────────────────────────

    private fun loaded(from: LocalDate, days: Int, events: List<ScheduleEvent> = emptyList()) =
        (0 until days).associate { offset ->
            val d = from.plusDays(offset.toLong())
            d to events.filter { it.date == d }
        }

    @Test
    fun over_the_weekend_to_monday_first_real_lesson() {
        val fri = LocalDate.of(2026, 12, 18)
        val mon = LocalDate.of(2026, 12, 21)
        val monEvents = listOf(
            lesson("M0", mon, "08:10", "09:50", status = EventStatus.CANCELLED),
            lesson("M2", mon, "12:25", "14:05"),
            lesson("M1", mon, "10:05", "11:45"),
        )
        val result = ScheduleQuickWins.nextSchoolDay(loaded(fri, 7, monEvents), fri)
        assertEquals(NextSchoolDay.Found(mon, monEvents[2]), result)
    }

    @Test
    fun across_a_two_week_break() {
        val fri = LocalDate.of(2026, 12, 18)
        val jan4 = LocalDate.of(2027, 1, 4)
        val mat = lesson("J", jan4, "08:10", "09:50")
        val result = ScheduleQuickWins.nextSchoolDay(loaded(fri, 21, listOf(mat)), fri)
        assertEquals(NextSchoolDay.Found(jan4, mat), result)
    }

    @Test
    fun days_with_only_cancelled_private_or_all_day_items_are_not_school_days() {
        val sun = LocalDate.of(2026, 12, 20)
        val mon = sun.plusDays(1)
        val tue = sun.plusDays(2)
        val wed2 = sun.plusDays(3)
        val events = listOf(
            lesson("C", mon, "08:10", "09:50", status = EventStatus.CANCELLED),
            appointment("P", tue, "10:00", "11:00"),
            lesson("ALL", tue, "00:00", "23:59", allDay = true),
            lesson("W", wed2, "10:05", "11:45"),
        )
        val result = ScheduleQuickWins.nextSchoolDay(loaded(sun, 7, events), sun)
        assertEquals(NextSchoolDay.Found(wed2, events[3]), result)
    }

    @Test
    fun stops_at_the_first_unloaded_day() {
        val fri = LocalDate.of(2026, 12, 18)
        // Sat + Sun loaded empty, Monday's week isn't loaded.
        val result = ScheduleQuickWins.nextSchoolDay(loaded(fri, 3), fri)
        assertEquals(NextSchoolDay.NotLoaded(LocalDate.of(2026, 12, 21)), result)
    }

    @Test
    fun range_edges_day_21_found_day_22_none() {
        val start = LocalDate.of(2026, 12, 18)
        val day21 = start.plusDays(21)
        val day22 = start.plusDays(22)
        val onEdge = lesson("E", day21, "08:10", "09:50")
        assertEquals(
            NextSchoolDay.Found(day21, onEdge),
            ScheduleQuickWins.nextSchoolDay(loaded(start, 23, listOf(onEdge)), start),
        )
        val pastEdge = lesson("F", day22, "08:10", "09:50")
        assertEquals(
            NextSchoolDay.None,
            ScheduleQuickWins.nextSchoolDay(loaded(start, 23, listOf(pastEdge)), start),
        )
        // The start day itself never counts.
        val sameDay = lesson("S", start, "15:00", "16:00")
        assertEquals(NextSchoolDay.None, ScheduleQuickWins.nextSchoolDay(loaded(start, 22, listOf(sameDay)), start))
    }

    @Test
    fun shows_next_school_day_only_when_the_day_is_over_or_empty() {
        val day = listOf(lesson("A", wed, "08:10", "09:50"), lesson("B", wed, "10:05", "11:45"))
        assertFalse(ScheduleQuickWins.showsNextSchoolDay(day, wed, wed.atTime(11, 44)))
        assertTrue(ScheduleQuickWins.showsNextSchoolDay(day, wed, wed.atTime(11, 45)))
        assertFalse(ScheduleQuickWins.showsNextSchoolDay(day, wed, LocalDateTime.of(2026, 12, 15, 20, 0)))
        assertTrue(ScheduleQuickWins.showsNextSchoolDay(emptyList(), wed, wed.atTime(7, 0)))
        val cancelledOnly = listOf(lesson("C", wed, "08:10", "09:50", status = EventStatus.CANCELLED))
        assertTrue(ScheduleQuickWins.showsNextSchoolDay(cancelledOnly, wed, LocalDateTime.of(2026, 12, 15, 20, 0)))
    }

    // ── sameHoldNeighbours ───────────────────────────────────────────────

    @Test
    fun previous_and_next_on_the_same_hold_across_weeks() {
        val tue15 = LocalDate.of(2026, 12, 15)
        val fri18 = LocalDate.of(2026, 12, 18)
        val fri8 = LocalDate.of(2027, 1, 8)
        val prev = lesson("P", tue15, "10:05", "11:45")
        val current = lesson("C", fri18, "08:10", "09:50")
        val next = lesson("N", fri8, "08:10", "09:50")
        val older = lesson("O", tue15.minusDays(7), "10:05", "11:45")
        val other = lesson("X", fri18, "10:05", "11:45", hold = "HE2", team = "2v da")
        val n = ScheduleQuickWins.sameHoldNeighbours(listOf(next, other, older, current, prev), current)
        assertEquals(prev, n.previous)
        assertEquals(next, n.next)
    }

    @Test
    fun same_hold_name_with_a_different_id_is_not_a_neighbour() {
        val current = lesson("C", wed, "08:10", "09:50", hold = "HE1", team = "2v ma")
        val twin = lesson("T", wed.plusDays(1), "08:10", "09:50", hold = "HE9", team = "2v ma")
        val n = ScheduleQuickWins.sameHoldNeighbours(listOf(current, twin), current)
        assertNull(n.previous)
        assertNull(n.next)
    }

    @Test
    fun no_hold_id_means_no_neighbours() {
        val current = lesson("C", wed, "08:10", "09:50", hold = null)
        val other = lesson("D", wed.plusDays(1), "08:10", "09:50", hold = null)
        val n = ScheduleQuickWins.sameHoldNeighbours(listOf(current, other), current)
        assertNull(n.previous)
        assertNull(n.next)
    }

    @Test
    fun cancelled_lessons_and_duplicate_copies_are_skipped() {
        val current = lesson("C", wed, "08:10", "09:50")
        val cancelledNext = lesson("X", wed.plusDays(1), "08:10", "09:50", status = EventStatus.CANCELLED)
        val realNext = lesson("N", wed.plusDays(2), "08:10", "09:50")
        val copyOfCurrent = current.copy(date = wed.plusDays(1))
        val n = ScheduleQuickWins.sameHoldNeighbours(
            listOf(current, cancelledNext, copyOfCurrent, realNext, realNext),
            current,
        )
        assertNull(n.previous)
        assertEquals(realNext, n.next)
    }

    @Test
    fun first_and_last_lesson_edges_and_same_start_ties() {
        val a = lesson("A", wed, "08:10", "09:50")
        val b = lesson("B", wed, "08:10", "09:50") // same slot, sorted by id
        val c = lesson("C", wed, "10:05", "11:45")
        val all = listOf(c, b, a)
        assertNull(ScheduleQuickWins.sameHoldNeighbours(all, a).previous)
        assertEquals(b, ScheduleQuickWins.sameHoldNeighbours(all, a).next)
        assertEquals(a, ScheduleQuickWins.sameHoldNeighbours(all, b).previous)
        assertEquals(c, ScheduleQuickWins.sameHoldNeighbours(all, b).next)
        assertNull(ScheduleQuickWins.sameHoldNeighbours(all, c).next)
    }

    // ── firstUnloaded ────────────────────────────────────────────────────

    @Test
    fun first_unloaded_walks_towards_the_limit_inclusive() {
        val loadedDays = (0..6).map { wed.plusDays(it.toLong()) }.toSet()
        assertEquals(wed.plusDays(7), ScheduleQuickWins.firstUnloaded(loadedDays, wed, wed.plusDays(21)))
        assertNull(ScheduleQuickWins.firstUnloaded(loadedDays, wed, wed.plusDays(6)))
        assertEquals(wed.minusDays(1), ScheduleQuickWins.firstUnloaded(loadedDays, wed, wed.minusDays(21)))
        assertNull(ScheduleQuickWins.firstUnloaded(loadedDays, wed, wed))
    }

    // ── Parser: the hold id comes from the brick's context card ──────────

    @Test
    fun parser_reads_the_first_hold_context_card() {
        val html = """
            <a href="/lectio/999/aktivitet/aktivitetforside2.aspx?absid=77889734508" class="s2skemabrik s2bgbox s2normal s2brik"
               data-brikid="ABS77889734508"
               data-tooltip="Fællestime&#10;14/12-2026 09:50 til 10:05&#10;Hold: Alle elever 26/27, Alle Lærere&#10;Lokale: UV">
              <div class="s2skemabrikInnerContainer"><div class="s2skemabrikcontent">
                <span data-lectioContextCard="HE96739656096">Alle elever 26/27</span>
                <span data-lectioContextCard="HE57634430721">Alle Lærere</span> •
                <span data-lectioContextCard="T2635308364">OZ</span> • UV
              </div></div>
            </a>
        """.trimIndent()
        val brick = Jsoup.parse(html).selectFirst("a.s2skemabrik")!!
        val event = ScheduleParser.parseBrick(brick, LocalDate.of(2026, 12, 14))!!
        assertEquals("HE96739656096", event.holdId)
        assertEquals("2635308364", event.teacherId)
    }

    @Test
    fun parser_leaves_hold_id_empty_without_a_hold_card() {
        val html = """
            <a class="s2skemabrik s2bgbox s2normal" data-brikid="ABS1"
               data-tooltip="14/12-2026 08:10 til 09:50&#10;Hold: 2v ma">
              <div class="s2skemabrikcontent"><span>2v ma</span></div>
            </a>
        """.trimIndent()
        val brick = Jsoup.parse(html).selectFirst("a.s2skemabrik")!!
        assertNull(ScheduleParser.parseBrick(brick, LocalDate.of(2026, 12, 14))!!.holdId)
    }
}
