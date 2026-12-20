package dk.betterlectio.android.feature.forside

import dk.betterlectio.android.feature.forside.NeedsYouRanking.AbsenceCandidate
import dk.betterlectio.android.feature.forside.NeedsYouRanking.DeadlineCandidate
import dk.betterlectio.android.feature.forside.NeedsYouRanking.DeadlineStatus
import dk.betterlectio.android.feature.forside.NeedsYouRanking.Group
import dk.betterlectio.android.feature.forside.NeedsYouRanking.HomeworkCandidate
import dk.betterlectio.android.feature.forside.NeedsYouRanking.Kind
import dk.betterlectio.android.feature.forside.NeedsYouRanking.Target
import dk.betterlectio.android.feature.schedule.EventStatus
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class NeedsYouRankingTest {

    // Wednesday 16 Dec 2026, 10:00
    private val now = LocalDateTime.of(2026, 12, 16, 10, 0)
    private val today = now.toLocalDate()

    private fun deadline(id: String, at: LocalDateTime?, status: DeadlineStatus = DeadlineStatus.WAITING, hours: Double? = 2.0) =
        DeadlineCandidate(id = id, title = "Opgave $id", team = "2v Ma", deadline = at, status = status, studentHours = hours)

    private fun hw(id: String, date: LocalDate, start: LocalTime? = LocalTime.of(12, 25), done: Boolean = false) =
        HomeworkCandidate(id = id, team = "2v Da", text = "Læs s. $id", date = date, lessonStart = start?.let { date.atTime(it) }, done = done)

    @Test
    fun groups_rank_in_the_shared_order() {
        val items = NeedsYouRanking.build(
            NeedsYouRanking.Input(
                now = now,
                nextSchoolDay = today,
                absenceLessons = listOf(AbsenceCandidate("r1", now.minusDays(3), "2v En")),
                deadlines = listOf(
                    listOf(
                        deadline("week", now.plusDays(4)),
                        deadline("tomorrow", now.plusDays(1)),
                        deadline("today", now.plusHours(6)),
                        deadline("overdue", now.minusDays(2)),
                    ),
                ),
                homework = listOf(listOf(hw("h1", today))),
            ),
        )
        assertEquals(
            listOf(Group.MISSING_CAUSE, Group.OVERDUE, Group.TODAY, Group.TODAY, Group.TOMORROW, Group.NEXT_7_DAYS),
            items.map { it.group },
        )
        // Same group: soonest first (the 12:25 lesson before the 16:00 deadline).
        assertEquals(listOf("homework:h1", "assignment:today"), items.filter { it.group == Group.TODAY }.map { it.key })
        assertEquals(Target.Absence, items.first().target)
        assertEquals(Target.Assignment("overdue"), items[1].target)
    }

    @Test
    fun same_time_ties_break_absence_then_assignment_then_homework_then_title() {
        val at = now.plusHours(2)
        val ranked = NeedsYouRanking.rank(
            listOf(
                NeedsYouRanking.Item("h", Kind.HOMEWORK, Group.TODAY, at, "", "b", Target.Homework("h")),
                NeedsYouRanking.Item("a2", Kind.ASSIGNMENT, Group.TODAY, at, "", "Zebra", Target.Assignment("2")),
                NeedsYouRanking.Item("a1", Kind.ASSIGNMENT, Group.TODAY, at, "", "alfa", Target.Assignment("1")),
                NeedsYouRanking.Item("n", Kind.ASSIGNMENT, Group.TODAY, null, "", "no time", Target.Assignment("3")),
            ),
        )
        assertEquals(listOf("a1", "a2", "h", "n"), ranked.map { it.key })
    }

    @Test
    fun deadline_groups_by_calendar_day() {
        assertEquals(Group.OVERDUE, NeedsYouRanking.deadlineGroup(now, now))
        assertEquals(Group.TODAY, NeedsYouRanking.deadlineGroup(now.withHour(23).withMinute(59), now))
        assertEquals(Group.TOMORROW, NeedsYouRanking.deadlineGroup(today.plusDays(1).atTime(0, 30), now))
        assertEquals(Group.NEXT_7_DAYS, NeedsYouRanking.deadlineGroup(today.plusDays(7).atTime(23, 59), now))
        assertNull(NeedsYouRanking.deadlineGroup(today.plusDays(8).atTime(8, 0), now))
    }

    @Test
    fun handed_in_anywhere_removes_and_first_source_wins() {
        val cache = listOf(
            deadline("1", now.plusDays(2)).copy(title = "Fra Opgaver"),
            deadline("2", now.plusDays(3), status = DeadlineStatus.HANDED_IN),
        )
        val forside = listOf(
            deadline("1", now.plusDays(2)).copy(title = "Fra forsiden"),
            deadline("2", now.plusDays(3)),
            deadline("3", now.plusDays(5)),
        )
        val items = NeedsYouRanking.deadlineItems(listOf(cache, forside), now)
        assertEquals(listOf("assignment:1", "assignment:3"), items.map { it.key })
        assertEquals("Fra Opgaver", items.first().title)
    }

    @Test
    fun overdue_age_limits() {
        val items = NeedsYouRanking.deadlineItems(
            listOf(
                listOf(
                    deadline("recent", now.minusDays(59)),
                    deadline("ancient", now.minusDays(61)),
                    deadline("zeroRecent", now.minusDays(6), hours = 0.0),
                    deadline("zeroOld", now.minusDays(8), hours = 0.0),
                    deadline("unknownHours", now.minusDays(30), hours = null),
                    deadline("noDeadline", null),
                ),
            ),
            now,
        )
        assertEquals(setOf("assignment:recent", "assignment:zeroRecent", "assignment:unknownHours"), items.map { it.key }.toSet())
        assertTrue(items.all { it.group == Group.OVERDUE })
    }

    @Test
    fun absence_single_lessons_then_summary_from_three() {
        val two = NeedsYouRanking.absenceItems(
            listOf(AbsenceCandidate("a", now.minusDays(1), "2v Ma"), AbsenceCandidate("b", now.minusDays(2), "2v Da")),
            AbsenceIslandState.Absent,
        )
        assertEquals(2, two.size)
        assertTrue(two.all { it.count == 1 && it.kind == Kind.ABSENCE })

        val three = NeedsYouRanking.absenceItems(
            listOf(
                AbsenceCandidate("a", now.minusDays(1), "2v Ma"),
                AbsenceCandidate("b", now.minusDays(5), "2v Da"),
                AbsenceCandidate("c", null, "2v Ma"),
                AbsenceCandidate("c", null, "2v Ma"), // duplicate
            ),
            AbsenceIslandState.Missing("ignored when lessons are known"),
        )
        val summary = three.single()
        assertEquals(3, summary.count)
        assertEquals(now.minusDays(5), summary.at)
        assertEquals("2v Ma, 2v Da", summary.team)
    }

    @Test
    fun absence_falls_back_to_lectios_forside_signal() {
        val generic = NeedsYouRanking.absenceItems(null, AbsenceIslandState.Missing("Lektioner mangler fraværsårsag")).single()
        assertEquals(0, generic.count)
        assertEquals("Lektioner mangler fraværsårsag", generic.lectioText)
        assertEquals(Group.MISSING_CAUSE, generic.group)
        assertTrue(NeedsYouRanking.absenceItems(null, AbsenceIslandState.Clear).isEmpty())
        assertTrue(NeedsYouRanking.absenceItems(null, AbsenceIslandState.Absent).isEmpty())
        assertTrue(NeedsYouRanking.absenceItems(emptyList(), AbsenceIslandState.Missing("x")).isEmpty())
    }

    @Test
    fun homework_only_for_next_school_day_unticked_and_not_started() {
        val tomorrow = today.plusDays(1)
        val items = NeedsYouRanking.homeworkItems(
            listOf(
                listOf(
                    hw("tomorrow", tomorrow),
                    hw("ticked", tomorrow, done = true),
                    hw("later", today.plusDays(2)),
                    hw("blank", tomorrow).copy(text = "  "),
                ),
                // Same lesson from the forside: deduped; done anywhere wins.
                listOf(hw("tomorrow", tomorrow), hw("ticked", tomorrow, done = false)),
            ),
            now,
            nextSchoolDay = tomorrow,
        )
        assertEquals(listOf("homework:tomorrow"), items.map { it.key })
        assertEquals(Group.TOMORROW, items.single().group)
        assertEquals(Target.Homework("tomorrow"), items.single().target)

        val todayItems = NeedsYouRanking.homeworkItems(
            listOf(listOf(hw("started", today, LocalTime.of(8, 10)), hw("upcoming", today, LocalTime.of(12, 25)), hw("noTime", today, null))),
            now,
            nextSchoolDay = today,
        )
        assertEquals(setOf("homework:upcoming", "homework:noTime"), todayItems.map { it.key }.toSet())
        assertTrue(todayItems.all { it.group == Group.TODAY })
    }

    @Test
    fun monday_homework_on_friday_evening_is_this_week() {
        val friday = LocalDateTime.of(2026, 12, 18, 18, 0)
        val monday = LocalDate.of(2026, 12, 21)
        val item = NeedsYouRanking.homeworkItems(listOf(listOf(hw("m", monday))), friday, monday).single()
        assertEquals(Group.NEXT_7_DAYS, item.group)
    }

    // ── next school day ──────────────────────────────────────────────

    private fun lesson(date: LocalDate, start: Int, end: Int, status: EventStatus = EventStatus.NORMAL, id: String = "ABS$date$start") =
        ScheduleEvent(
            id = id,
            title = "Dansk",
            team = "2v Da",
            status = status,
            start = date.atTime(start, 0),
            end = date.atTime(end, 0),
            date = date,
        )

    @Test
    fun next_school_day_is_today_until_the_last_lesson_ends() {
        val events = mapOf(
            today to listOf(lesson(today, 8, 10), lesson(today, 12, 14)),
            today.plusDays(1) to listOf(lesson(today.plusDays(1), 8, 10)),
        )
        assertEquals(today, NeedsYouRanking.nextSchoolDay(events, now))
        assertEquals(today.plusDays(1), NeedsYouRanking.nextSchoolDay(events, today.atTime(14, 0)))
    }

    @Test
    fun next_school_day_skips_cancelled_private_and_empty_days() {
        val thu = today.plusDays(1)
        val fri = today.plusDays(2)
        val events = mapOf(
            today to emptyList(),
            thu to listOf(
                lesson(thu, 8, 10, EventStatus.CANCELLED),
                lesson(thu, 12, 13, id = "AFT123"),
            ),
            fri to listOf(lesson(fri, 8, 10)),
        )
        assertEquals(fri, NeedsYouRanking.nextSchoolDay(events, now))
    }

    @Test
    fun next_school_day_falls_back_to_next_weekday_when_not_loaded() {
        val friday = LocalDateTime.of(2026, 12, 18, 16, 0)
        assertEquals(LocalDate.of(2026, 12, 21), NeedsYouRanking.nextSchoolDay(emptyMap(), friday))
        assertEquals(today.plusDays(1), NeedsYouRanking.nextSchoolDay(emptyMap(), now))
    }

    @Test
    fun adapters() {
        assertEquals(DeadlineStatus.HANDED_IN, NeedsYouRanking.deadlineStatus("Afleveret"))
        assertEquals(DeadlineStatus.MISSING, NeedsYouRanking.deadlineStatus(" Mangler "))
        assertEquals(DeadlineStatus.WAITING, NeedsYouRanking.deadlineStatus("Venter"))
        assertEquals(DeadlineStatus.WAITING, NeedsYouRanking.deadlineStatus("Afventer"))
        assertEquals("123", NeedsYouRanking.absIdOf("ABS123"))
        assertEquals("demo-1", NeedsYouRanking.absIdOf("demo-1"))
        assertTrue(NeedsYouRanking.isUrgent(Group.OVERDUE))
        assertFalse(NeedsYouRanking.isUrgent(Group.TOMORROW))
    }

    @Test
    fun empty_input_is_empty() {
        assertTrue(NeedsYouRanking.build(NeedsYouRanking.Input(now = now, nextSchoolDay = today)).isEmpty())
    }

    @Test
    fun the_seven_day_group_is_labelled_naeste_7_dage() {
        // A hand-in 5 days out is often next week: the label must not say "Denne uge".
        val sunday = LocalDateTime.of(2026, 12, 20, 10, 0)
        val group = NeedsYouRanking.deadlineGroup(sunday.plusDays(5).withHour(23).withMinute(59), sunday)
        assertEquals(Group.NEXT_7_DAYS, group)
        assertEquals(dk.betterlectio.android.R.string.overview_group_next_7_days, NeedsYouRanking.groupLabelRes(Group.NEXT_7_DAYS))
        assertEquals("Næste 7 dage", dk.betterlectio.android.support.ResXml.string("overview_group_next_7_days"))
        assertEquals("Next 7 days", dk.betterlectio.android.support.ResXml.string("overview_group_next_7_days", "en"))
    }

    @Test
    fun every_group_has_its_own_label() {
        val labels = Group.entries.map { NeedsYouRanking.groupLabelRes(it) }
        assertEquals(Group.entries.size, labels.toSet().size)
        assertEquals(
            listOf(
                dk.betterlectio.android.R.string.overview_group_missing_cause,
                dk.betterlectio.android.R.string.overview_group_overdue,
                dk.betterlectio.android.R.string.overview_group_today,
                dk.betterlectio.android.R.string.overview_group_tomorrow,
                dk.betterlectio.android.R.string.overview_group_next_7_days,
            ),
            labels,
        )
    }
}
