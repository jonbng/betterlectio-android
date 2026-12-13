package dk.betterlectio.android.feature.notifications

import dk.betterlectio.android.feature.assignments.AssignmentItem
import dk.betterlectio.android.feature.homework.HomeworkItem
import dk.betterlectio.android.feature.schedule.EventStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class RemindersTest {
    private val now = LocalDateTime.of(2026, 12, 14, 10, 0)

    private fun assignment(id: String, deadline: LocalDateTime?, status: String = "Venter") = AssignmentItem(
        id = id,
        title = "Opgave $id",
        team = "1x DA",
        week = 51,
        deadline = deadline,
        status = status,
        studentTime = 1.0,
        awaits = "Elev",
        note = "",
    )

    @Test
    fun reminds_24h_and_2h_before_open_work_only() {
        val items = listOf(
            assignment("day", now.plusHours(20)),
            assignment("soon", now.plusMinutes(90)),
            assignment("exactly24", now.plusHours(24)),
            assignment("later", now.plusHours(30)),
            assignment("past", now.minusMinutes(1)),
            assignment("noDeadline", null),
            assignment("handedIn", now.plusHours(3), status = "Afleveret"),
            assignment("closed", now.plusHours(3), status = "Afsluttet"),
        )
        val due = DeadlineReminders.due(items, now)
        assertEquals(listOf("soon", "day", "exactly24"), due.map { it.item.id })
        assertEquals(DeadlineReminders.Window.SOON, due.first { it.item.id == "soon" }.window)
        assertEquals(DeadlineReminders.Window.DAY, due.first { it.item.id == "day" }.window)
    }

    @Test
    fun missing_and_not_handed_in_statuses_count_as_open() {
        assertFalse(DeadlineReminders.isHandedIn(assignment("a", null, status = "Mangler")))
        assertFalse(DeadlineReminders.isHandedIn(assignment("a", null, status = "Ikke afleveret")))
        assertFalse(DeadlineReminders.isHandedIn(assignment("a", null, status = "")))
        assertTrue(DeadlineReminders.isHandedIn(assignment("a", null, status = "Afleveret")))
    }

    @Test
    fun each_reminder_fires_once_then_the_2h_one_follows() {
        val item = assignment("x", now.plusHours(20))
        val firstDue = DeadlineReminders.due(listOf(item), now)
        val firstPending = DeadlineReminders.unfired(firstDue, emptySet())
        assertEquals(1, firstPending.size)
        var fired = DeadlineReminders.retainedKeys(firstDue, emptySet(), firstPending)

        // Next poll, still in the 24 h window: nothing new.
        val again = DeadlineReminders.due(listOf(item), now.plusMinutes(15))
        assertTrue(DeadlineReminders.unfired(again, fired).isEmpty())
        fired = DeadlineReminders.retainedKeys(again, fired, emptyList())

        // Inside the last 2 h: the 2 h reminder fires; the 24 h key is dropped.
        val late = DeadlineReminders.due(listOf(item), now.plusHours(18).plusMinutes(30))
        val latePending = DeadlineReminders.unfired(late, fired)
        assertEquals(DeadlineReminders.Window.SOON, latePending.single().window)
        fired = DeadlineReminders.retainedKeys(late, fired, latePending)
        assertEquals(setOf(latePending.single().key), fired)

        // After the deadline nothing is due and nothing is kept.
        val after = DeadlineReminders.due(listOf(item), now.plusHours(21))
        assertTrue(after.isEmpty())
        assertTrue(DeadlineReminders.retainedKeys(after, fired, emptyList()).isEmpty())
    }

    @Test
    fun a_moved_deadline_reminds_again() {
        val original = assignment("x", now.plusHours(20))
        val due = DeadlineReminders.due(listOf(original), now)
        val fired = DeadlineReminders.retainedKeys(due, emptySet(), due)

        val moved = original.copy(deadline = now.plusHours(22))
        assertEquals(1, DeadlineReminders.unfired(DeadlineReminders.due(listOf(moved), now), fired).size)
    }

    @Test
    fun first_seen_inside_two_hours_only_gets_the_2h_reminder() {
        val due = DeadlineReminders.due(listOf(assignment("x", now.plusMinutes(30))), now)
        assertEquals(listOf(DeadlineReminders.Window.SOON), due.map { it.window })
    }

    private fun homework(id: String, date: LocalDate?, done: Boolean = false, status: EventStatus = EventStatus.NORMAL) =
        HomeworkItem(id = id, note = "Læs s. 10-20", activityTitle = "Dansk", date = date, team = "1x DA", done = done, status = status)

    @Test
    fun homework_digest_only_in_the_evening_window_and_once_per_target_day() {
        val evening = LocalDateTime.of(2026, 12, 14, 18, 30)
        val tomorrow = LocalDate.of(2026, 12, 15)
        assertFalse(HomeworkReminder.isDue(evening.withHour(17), null))
        assertTrue(HomeworkReminder.isDue(evening, null))
        assertFalse(HomeworkReminder.isDue(evening.withHour(22), null))
        assertFalse(HomeworkReminder.isDue(evening, tomorrow))
        assertTrue(HomeworkReminder.isDue(evening, LocalDate.of(2026, 12, 14)))
    }

    @Test
    fun homework_digest_lists_tomorrows_open_homework() {
        val evening = LocalDateTime.of(2026, 12, 14, 19, 0)
        val tomorrow = LocalDate.of(2026, 12, 15)
        val items = listOf(
            homework("open", tomorrow),
            homework("done", tomorrow, done = true),
            homework("cancelled", tomorrow, status = EventStatus.CANCELLED),
            homework("later", tomorrow.plusDays(1)),
            homework("undated", null),
        )
        val digest = HomeworkReminder.digest(items, evening, lastFiredFor = null)!!
        assertEquals(tomorrow, digest.date)
        assertEquals(listOf("open"), digest.items.map { it.id })
        assertNull(HomeworkReminder.digest(items, evening, lastFiredFor = tomorrow))
    }
}
