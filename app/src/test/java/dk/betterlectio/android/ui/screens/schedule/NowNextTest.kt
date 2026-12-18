package dk.betterlectio.android.ui.screens.schedule

import dk.betterlectio.android.feature.schedule.EventStatus
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class NowNextTest {
    private val day = LocalDate.of(2026, 12, 16)

    private fun lesson(
        id: String,
        startH: Int,
        startM: Int,
        endH: Int,
        endM: Int,
        status: EventStatus = EventStatus.NORMAL,
        allDay: Boolean = false,
    ) = ScheduleEvent(
        id = id,
        title = id,
        team = "2v $id",
        status = status,
        start = day.atTime(startH, startM),
        end = day.atTime(endH, endM),
        date = day,
        isAllDay = allDay,
    )

    private val dansk = lesson("ABS1", 8, 10, 9, 50)
    private val mat = lesson("ABS2", 10, 5, 11, 45)
    private val eng = lesson("ABS3", 12, 25, 14, 5)
    private val day3 = listOf(eng, dansk, mat)

    @Test
    fun running_lesson_with_minutes_left_progress_and_next() {
        val r = NowNext.compute(day3, day.atTime(9, 27)) as NowNext.Current
        assertEquals("ABS1", r.event.id)
        assertEquals(23, r.minutesLeft)
        assertEquals(77f / 100f, r.progress, 0.01f)
        assertEquals("ABS2", r.next?.id)
    }

    @Test
    fun minutes_round_up_so_it_never_says_0_while_running() {
        val r = NowNext.compute(day3, LocalDateTime.of(day, java.time.LocalTime.of(9, 49, 30))) as NowNext.Current
        assertEquals(1, r.minutesLeft)
    }

    @Test
    fun between_lessons_shows_upcoming() {
        val r = NowNext.compute(day3, day.atTime(9, 53)) as NowNext.Upcoming
        assertEquals("ABS2", r.event.id)
        assertEquals(12, r.minutesUntil)
    }

    @Test
    fun before_school_shows_first_lesson_even_far_ahead() {
        val r = NowNext.compute(day3, day.atTime(6, 0)) as NowNext.Upcoming
        assertEquals("ABS1", r.event.id)
        assertTrue(r.minutesUntil > NowNext.RELATIVE_MINUTES_LIMIT)
    }

    @Test
    fun last_lesson_has_no_next_and_after_school_is_done() {
        val r = NowNext.compute(day3, day.atTime(13, 0)) as NowNext.Current
        assertNull(r.next)
        assertEquals(NowNext.DoneForToday, NowNext.compute(day3, day.atTime(14, 5)))
    }

    @Test
    fun skips_cancelled_private_and_all_day() {
        val events = listOf(
            lesson("ABS9", 8, 10, 9, 50, status = EventStatus.CANCELLED),
            lesson("AFT77", 8, 10, 9, 50),
            lesson("ABS8", 0, 0, 23, 59, allDay = true),
            mat,
        )
        val r = NowNext.compute(events, day.atTime(8, 30)) as NowNext.Upcoming
        assertEquals("ABS2", r.event.id)
    }

    @Test
    fun no_lessons() {
        assertEquals(NowNext.NoLessons, NowNext.compute(emptyList(), day.atTime(9, 0)))
        assertEquals(
            NowNext.NoLessons,
            NowNext.compute(listOf(lesson("ABS9", 8, 10, 9, 50, status = EventStatus.CANCELLED)), day.atTime(7, 0)),
        )
    }
}
