package dk.betterlectio.android.feature.notifications

import dk.betterlectio.android.feature.absence.AbsenceRegistration
import dk.betterlectio.android.feature.grades.GradeCellValue
import dk.betterlectio.android.feature.grades.GradeColumn
import dk.betterlectio.android.feature.grades.GradeRow
import dk.betterlectio.android.feature.grades.GradesReport
import dk.betterlectio.android.feature.messages.MessageThread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale

class GradeAbsenceNoticesTest {
    private val da = Locale.forLanguageTag("da-DK")

    private fun report(vararg rows: GradeRow) = GradesReport(
        columns = listOf(GradeColumn("s1", "1. standpunkt"), GradeColumn("year", "Årskarakter")),
        grades = rows.toList(),
    )

    private fun row(team: String, subject: String, vararg cells: Pair<String, String>) = GradeRow(
        team = team,
        subject = subject,
        teamId = "id-$team",
        grades = cells.associate { (k, v) -> k to GradeCellValue(v) },
    )

    // ── Grades ────────────────────────────────────────────────────────────

    @Test
    fun first_grade_read_is_a_silent_baseline() {
        val current = GradeNotices.states(report(row("1x MA", "Matematik", "s1" to "7")))
        val outcome = ItemDiff.diff(previous = null, current = current, trustEmpty = true)
        assertEquals(ItemDiff.Outcome.Baseline(current), outcome)
    }

    @Test
    fun a_new_grade_is_announced() {
        val before = GradeNotices.states(report(row("1x MA", "Matematik", "s1" to "7")))
        val nowReport = report(row("1x MA", "Matematik", "s1" to "7"), row("1x DA", "Dansk", "s1" to "10"))
        val outcome = ItemDiff.diff(before, GradeNotices.states(nowReport), trustEmpty = true) as ItemDiff.Outcome.Changes
        assertEquals(1, outcome.added.size)
        assertTrue(outcome.changed.isEmpty())
        assertEquals("Dansk", GradeNotices.subjectFor(outcome.added.single(), nowReport))
    }

    @Test
    fun a_filled_cell_in_a_known_subject_is_new_and_a_changed_value_is_changed() {
        val before = GradeNotices.states(report(row("1x MA", "Matematik", "s1" to "7")))
        val after = report(row("1x MA", "Matematik", "s1" to "10", "year" to "10"))
        val outcome = ItemDiff.diff(before, GradeNotices.states(after), trustEmpty = true) as ItemDiff.Outcome.Changes
        assertEquals(1, outcome.added.size)
        assertEquals(1, outcome.changed.size)
        outcome.all.forEach { key ->
            val subject = GradeNotices.subjectFor(key, after)
            assertEquals("Matematik", subject)
            assertFalse("the grade must never reach the notification text", subject.contains("10"))
        }
    }

    @Test
    fun the_same_grades_announce_nothing() {
        val states = GradeNotices.states(report(row("1x MA", "Matematik", "s1" to "7")))
        val outcome = ItemDiff.diff(states, states.toMap(), trustEmpty = true) as ItemDiff.Outcome.Changes
        assertTrue(outcome.all.isEmpty())
    }

    @Test
    fun a_failed_grade_read_keeps_the_baseline() {
        val before = GradeNotices.states(report(row("1x MA", "Matematik", "s1" to "7")))
        assertEquals(ItemDiff.Outcome.KeepBaseline, ItemDiff.diff(before, null, trustEmpty = true))
        assertEquals(ItemDiff.Outcome.KeepBaseline, ItemDiff.diff(null, null, trustEmpty = true))
        // A page that suddenly shows no grades at all is not trusted over a full baseline.
        assertEquals(ItemDiff.Outcome.KeepBaseline, ItemDiff.diff(before, emptyMap(), trustEmpty = true))
    }

    @Test
    fun a_student_without_grades_yet_gets_an_empty_baseline_so_the_first_grade_is_news() {
        val empty = GradeNotices.states(report())
        assertEquals(ItemDiff.Outcome.Baseline(emptyMap()), ItemDiff.diff(null, empty, trustEmpty = true))
        val first = GradeNotices.states(report(row("1x MA", "Matematik", "s1" to "4")))
        val outcome = ItemDiff.diff(empty, first, trustEmpty = true) as ItemDiff.Outcome.Changes
        assertEquals(1, outcome.added.size)
    }

    @Test
    fun blank_cells_are_not_grades() {
        val states = GradeNotices.states(report(row("1x MA", "Matematik", "s1" to " ", "year" to "")))
        assertTrue(states.isEmpty())
    }

    // ── Absence ───────────────────────────────────────────────────────────

    private fun reg(id: String, missing: Boolean = true, team: String = "1x DA", date: LocalDate? = LocalDate.of(2026, 12, 15)) =
        AbsenceRegistration(id = id, date = date, team = team, cause = "", status = "", missingCause = missing)

    @Test
    fun first_absence_read_is_a_silent_baseline() {
        val current = AbsenceNotices.states(listOf(reg("r1"), reg("r2")))
        assertEquals(ItemDiff.Outcome.Baseline(current), ItemDiff.diff(null, current, trustEmpty = false))
    }

    @Test
    fun a_new_registration_is_announced_once() {
        val before = AbsenceNotices.states(listOf(reg("r1")))
        val after = AbsenceNotices.states(listOf(reg("r1"), reg("r2")))
        val outcome = ItemDiff.diff(before, after, trustEmpty = false) as ItemDiff.Outcome.Changes
        assertEquals(listOf("r2"), outcome.added)
        val again = ItemDiff.diff(outcome.states, after, trustEmpty = false) as ItemDiff.Outcome.Changes
        assertTrue(again.added.isEmpty())
    }

    @Test
    fun a_failed_or_empty_absence_read_keeps_the_baseline() {
        val before = AbsenceNotices.states(listOf(reg("r1")))
        assertEquals(ItemDiff.Outcome.KeepBaseline, ItemDiff.diff(before, null, trustEmpty = false))
        // The repository answers a failed read with an empty list: never a new baseline.
        assertEquals(ItemDiff.Outcome.KeepBaseline, ItemDiff.diff(before, emptyMap(), trustEmpty = false))
        assertEquals(ItemDiff.Outcome.KeepBaseline, ItemDiff.diff(null, emptyMap(), trustEmpty = false))
    }

    @Test
    fun absence_title_names_subject_and_short_day() {
        assertEquals("Dansk tir. 15/12", AbsenceNotices.label(reg("r1"), "Dansk", da))
        assertEquals("Dansk Tue 15/12", AbsenceNotices.label(reg("r1"), "Dansk", Locale.ENGLISH))
        assertEquals("Dansk", AbsenceNotices.label(reg("r1", date = null), "Dansk", da))
    }

    // ── Gate, batching, message copy ──────────────────────────────────────

    @Test
    fun slow_reads_happen_at_most_every_six_hours() {
        val h = 60L * 60 * 1000
        assertTrue(SlowReadGate.isDue(null, 10 * h))
        assertFalse(SlowReadGate.isDue(10 * h, 15 * h))
        assertTrue(SlowReadGate.isDue(10 * h, 16 * h))
        assertTrue("a clock that went backwards must not block reads forever", SlowReadGate.isDue(10 * h, 9 * h))
    }

    @Test
    fun more_than_three_new_items_become_one_summary() {
        assertTrue(NotificationBatch.plan(listOf(1, 2, 3)) is NotificationBatch.Plan.Individual)
        val summary = NotificationBatch.plan(listOf(1, 2, 3, 4))
        assertTrue(summary is NotificationBatch.Plan.Summary)
        assertEquals("never a silent take(n)", 4, (summary as NotificationBatch.Plan.Summary).items.size)
        assertTrue(NotificationBatch.plan(emptyList<Int>()) is NotificationBatch.Plan.Individual)
    }

    private fun thread(id: String, sender: String, topic: String, at: LocalDateTime?) =
        MessageThread(id = id, topic = topic, sender = sender, dateChanged = at, folderId = "-70")

    @Test
    fun one_new_message_names_its_sender_and_subject() {
        val threads = listOf(
            thread("1", "Jens Jensen", "Ekskursion", LocalDateTime.of(2026, 12, 14, 9, 0)),
            thread("2", "Anne Hansen", "Gammel", LocalDateTime.of(2026, 12, 10, 9, 0)),
        )
        assertEquals(
            MessageNotices.Copy.Single("1", "Jens Jensen", "Ekskursion"),
            MessageNotices.copy(setOf("1"), threads),
        )
    }

    @Test
    fun several_new_messages_count_them_and_name_the_latest() {
        val threads = listOf(
            thread("1", "Anne Hansen", "Først", LocalDateTime.of(2026, 12, 14, 8, 0)),
            thread("2", "Jens Jensen", "Emne", LocalDateTime.of(2026, 12, 14, 10, 0)),
            thread("3", "Ole Olsen", "Uden dato", null),
        )
        assertEquals(
            MessageNotices.Copy.Several(3, "Jens Jensen", "Emne"),
            MessageNotices.copy(setOf("1", "2", "3"), threads),
        )
        assertEquals(null, MessageNotices.copy(emptySet(), threads))
    }
}
