package dk.betterlectio.android.feature.demo

import dk.betterlectio.android.core.util.LectioDateUtils
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/** The demo must not contradict itself: reviewers and new users judge the app on it. */
class DemoDataConsistencyTest {

    @Test
    fun every_thread_opens_its_own_message() {
        val details = DemoData.messages.map { DemoData.messageDetail(it.id) }
        DemoData.messages.zip(details).forEach { (thread, detail) ->
            assertEquals(thread.id, detail.thread.id)
            val entry = detail.entries.single()
            assertEquals(thread.sender, entry.senderName)
            assertEquals(thread.topic, entry.topic)
            assertEquals(thread.dateChanged, entry.sentAt)
        }
        val bodies = details.map { it.entries.single().contentHtml }
        assertEquals("each thread has a different body", bodies.size, bodies.toSet().size)
    }

    @Test
    fun absence_lies_on_school_days_and_its_week_matches_its_date() {
        // Every weekday as "today", including the Sunday the audit saw.
        for (offset in 0L..13L) {
            val today = LocalDate.of(2026, 12, 14).plusDays(offset)
            val overview = DemoData.absence(today)
            for (reg in overview.registrations) {
                val date = reg.date!!
                assertTrue("$today: ${reg.id} on $date", date.dayOfWeek != DayOfWeek.SATURDAY && date.dayOfWeek != DayOfWeek.SUNDAY)
                assertTrue(date.isBefore(today))
                assertEquals("$today: ${reg.id}", LectioDateUtils.isoWeek(date).toString(), reg.week)
                assertTrue(reg.dateTimeLabel, reg.dateTimeLabel.startsWith("${date.dayOfMonth}/${date.monthValue}-${date.year} "))
                // The registration is a lesson the demo schedule really has that day.
                val week = DemoData.scheduleWeek(LectioDateUtils.isoWeekYear(date), LectioDateUtils.isoWeek(date))
                val lessons = week.days.first { it.date == date }.events
                assertTrue("$today: ${reg.id} ${reg.team}", lessons.any { it.team == reg.team && it.title == reg.lessonTitle && it.room == reg.room })
            }
            assertEquals(2, overview.registrations.count { it.missingCause })
        }
    }

    @Test
    fun assignment_week_is_the_week_of_its_deadline() {
        for (offset in 0L..13L) {
            val now = LocalDateTime.of(2026, 12, 14, 9, 0).plusDays(offset)
            for (a in DemoData.assignments(now)) {
                assertEquals("$now: ${a.id}", LectioDateUtils.isoWeek(a.deadline!!.toLocalDate()), a.week)
            }
        }
    }

    @Test
    fun skift_aargang_shows_the_current_school_year() {
        assertEquals(listOf("2026/27", "2025/26"), DemoData.schoolTerms(LocalDate.of(2026, 12, 20)).map { it.name })
        assertEquals("2026/27", DemoData.schoolTerms(LocalDate.of(2026, 12, 20)).single { it.selected }.name)
        assertEquals("2025/26", DemoData.schoolTerms(LocalDate.of(2026, 7, 31)).single { it.selected }.name)
        assertEquals("2026/27", DemoData.schoolTerms(LocalDate.of(2026, 8, 1)).single { it.selected }.name)
        assertEquals("2099/00", DemoData.schoolTerms(LocalDate.of(2099, 9, 1)).first().name)
    }

    @Test
    fun the_lesson_teacher_is_among_its_participants() {
        val week = DemoData.scheduleWeek(2026, 51)
        val events: List<ScheduleEvent> = week.days.flatMap { it.events }
        for (event in events) {
            val teachers = DemoData.lessonDetail(event).participants.filter { it.role == "Lærer" }
            assertEquals(event.title, listOf(event.teacher), teachers.map { it.name })
            // The teacher is in the demo directory under the same id.
            assertTrue(DemoData.directory.any { it.id == teachers.single().id && it.name == event.teacher })
        }
    }
}
