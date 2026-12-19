package dk.betterlectio.android.feature.notifications

import dk.betterlectio.android.feature.assignments.AssignmentParser
import dk.betterlectio.android.feature.homework.HomeworkParser
import dk.betterlectio.android.feature.notifications.NotificationSnapshotDiff.Snapshot
import dk.betterlectio.android.feature.schedule.EventStatus
import dk.betterlectio.android.feature.schedule.ScheduleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The notification types run end to end on real (anonymized) Lectio pages from the shared
 * corpus: parse the page, compare with a previous snapshot, decide what gets posted.
 */
class ChangeNoticesTest {
    private fun fixture(path: String): String =
        requireNotNull(javaClass.classLoader!!.getResourceAsStream(path)) { "missing $path" }
            .bufferedReader().use { it.readText() }

    private fun ms(t: LocalDateTime): Long = t.atZone(ZoneId.of("Europe/Copenhagen")).toInstant().toEpochMilli()

    // ── Schedule (week 51 2026, Mon 14/12 – Fri 18/12) ────────────────────

    private val weekHtml by lazy { fixture("test-corpus/fixtures/schedule-week/24.092-real-w51.html") }
    private val week by lazy { ScheduleParser.parseWeek(weekHtml, 2026, 51) }
    private val events by lazy { week.days.flatMap { it.events } }

    /** Tuesday 15/12 07:00, before the first lesson. */
    private val tuesdayMorning = LocalDateTime.of(2026, 12, 15, 7, 0)

    private fun lesson(date: String, hour: Int, minute: Int) = events.first {
        it.date == LocalDate.parse(date) && it.start?.hour == hour && it.start?.minute == minute
    }

    private fun scheduleNotices(previousStates: Map<String, String>, ageMinutes: Long = 15): List<ScheduleNotices.Notice> {
        val now = tuesdayMorning
        val scope = (NotificationScope.schedule(weekHtml, 2026, 51, now.toLocalDate()) as NotificationScope.Verdict.Compare).scope
        val previous = Snapshot(previousStates, ms(now) - ageMinutes * 60_000, scope)
        val transitions = NotificationSnapshotDiff.transitions(previous, ScheduleNotices.states(events), scope, ms(now))
        return ScheduleNotices.notices(transitions, events, now)
    }

    @Test
    fun cancelled_lesson_back_to_normal_is_back_on_schedule() {
        val ke = lesson("2026-12-15", 8, 10)
        assertEquals(EventStatus.NORMAL, ke.status)
        val previous = ScheduleNotices.states(events) + (ke.id to EventStatus.CANCELLED.name)

        val notices = scheduleNotices(previous)

        assertEquals(1, notices.size)
        val notice = notices.single()
        assertTrue(notice is ScheduleNotices.Notice.BackOnSchedule)
        assertEquals(ke.id, notice.event.id)
    }

    @Test
    fun newly_cancelled_upcoming_lesson_is_a_status_change() {
        val hi = lesson("2026-12-15", 12, 25)
        assertEquals(EventStatus.CANCELLED, hi.status)
        val previous = ScheduleNotices.states(events) + (hi.id to EventStatus.NORMAL.name)

        val notice = scheduleNotices(previous).single()

        assertTrue(notice is ScheduleNotices.Notice.StatusChanged)
        assertEquals(hi.id, notice.event.id)
        assertEquals(EventStatus.NORMAL, (notice as ScheduleNotices.Notice.StatusChanged).from)
    }

    @Test
    fun changes_to_lessons_that_are_already_over_stay_quiet() {
        val mondayCancelled = lesson("2026-12-14", 8, 10)
        assertEquals(EventStatus.CANCELLED, mondayCancelled.status)
        val previous = ScheduleNotices.states(events) + (mondayCancelled.id to EventStatus.NORMAL.name)
        assertTrue(scheduleNotices(previous).isEmpty())
    }

    @Test
    fun an_undone_change_is_not_announced() {
        val fy = lesson("2026-12-16", 12, 25)
        assertEquals(EventStatus.NORMAL, fy.status)
        val previous = ScheduleNotices.states(events) + (fy.id to EventStatus.CHANGED.name)
        assertTrue(scheduleNotices(previous).isEmpty())
    }

    @Test
    fun a_week_without_a_snapshot_or_after_a_gap_announces_none_of_its_existing_changes() {
        // No snapshot for this week (first run, or a week we never polled): every id is new,
        // and the week's cancellations are not news to us.
        assertTrue(scheduleNotices(emptyMap()).isEmpty())
        // Same ids, but the last good run was yesterday morning.
        val stale = ScheduleNotices.states(events).mapValues { EventStatus.NORMAL.name }
        assertTrue(scheduleNotices(stale, ageMinutes = 24 * 60).isEmpty())
    }

    @Test
    fun a_monday_lesson_cancelled_over_the_weekend_is_announced_on_monday() {
        // Sunday 13/12 23:45: the poll fetched next week (week 51) as well and kept it under
        // that week's own snapshot. Monday's first lesson was still on.
        val sunday = LocalDateTime.of(2026, 12, 13, 23, 45)
        val mondayEarly = LocalDateTime.of(2026, 12, 14, 7, 0)
        val firstLesson = lesson("2026-12-14", 8, 10)
        assertEquals(EventStatus.CANCELLED, firstLesson.status)
        val sundayWeek = ScheduleNotices.Week.of(sunday.toLocalDate())
        assertEquals(ScheduleNotices.Week(2026, 50), sundayWeek)
        val polledOnSunday = sundayWeek.next()
        val sundayScope = (NotificationScope.schedule(weekHtml, polledOnSunday.year, polledOnSunday.week, sunday.toLocalDate()) as NotificationScope.Verdict.Compare).scope
        val snapshot = Snapshot(
            ScheduleNotices.states(events) + (firstLesson.id to EventStatus.NORMAL.name),
            ms(sunday),
            sundayScope,
        )

        // Monday 07:00: the week rolled over, and this week's snapshot is the one from Sunday.
        val mondayWeek = ScheduleNotices.Week.of(mondayEarly.toLocalDate())
        assertEquals(polledOnSunday.snapshotKey, mondayWeek.snapshotKey)
        val scope = (NotificationScope.schedule(weekHtml, mondayWeek.year, mondayWeek.week, mondayEarly.toLocalDate()) as NotificationScope.Verdict.Compare).scope
        val transitions = NotificationSnapshotDiff.transitions(snapshot, ScheduleNotices.states(events), scope, ms(mondayEarly))
        val notice = ScheduleNotices.notices(transitions, events, mondayEarly).single()

        assertTrue(notice is ScheduleNotices.Notice.StatusChanged)
        assertEquals(firstLesson.id, notice.event.id)
        assertEquals(EventStatus.NORMAL, (notice as ScheduleNotices.Notice.StatusChanged).from)
    }

    @Test
    fun next_week_is_checked_every_run_from_friday_and_hourly_before() {
        val hour = 60 * 60_000L
        val tuesday = LocalDate.of(2026, 12, 15)
        val nowMs = ms(tuesday.atTime(12, 0))
        assertTrue(ScheduleNotices.isNextWeekCheckDue(tuesday, nowMs, null))
        assertTrue(!ScheduleNotices.isNextWeekCheckDue(tuesday, nowMs, nowMs - 15 * 60_000))
        assertTrue(ScheduleNotices.isNextWeekCheckDue(tuesday, nowMs, nowMs - hour))
        assertTrue(ScheduleNotices.isNextWeekCheckDue(tuesday, nowMs, nowMs + 60_000)) // clock went back
        for (day in listOf(18, 19, 20)) { // Friday, Saturday, Sunday
            val date = LocalDate.of(2026, 12, day)
            val at = ms(date.atTime(12, 0))
            assertTrue(ScheduleNotices.isNextWeekCheckDue(date, at, at - 15 * 60_000))
        }
        // An hourly check always leaves a comparable snapshot.
        assertTrue(ScheduleNotices.NEXT_WEEK_INTERVAL < NotificationSnapshotDiff.MAX_GAP)
    }

    @Test
    fun next_week_crosses_the_year() {
        assertEquals(ScheduleNotices.Week(2026, 52), ScheduleNotices.Week(2026, 51).next())
        // 2026 has 53 ISO weeks; Monday 28/12/2026 is week 53, and the next is week 1 of 2027.
        assertEquals(ScheduleNotices.Week(2026, 53), ScheduleNotices.Week.of(LocalDate.of(2026, 12, 28)))
        assertEquals(ScheduleNotices.Week(2027, 1), ScheduleNotices.Week(2026, 53).next())
        assertEquals(ScheduleNotices.Week(2027, 1), ScheduleNotices.Week.of(LocalDate.of(2027, 1, 3)).next())
    }

    @Test
    fun other_school_year_or_another_week_is_skipped() {
        val otherYear = weekHtml
            .replace("<option selected=\"selected\" value=\"2026\">", "<option value=\"2026\">")
            .replace("<option value=\"2025\">", "<option selected=\"selected\" value=\"2025\">")
        assertTrue(NotificationScope.schedule(otherYear, 2026, 51, tuesdayMorning.toLocalDate()) is NotificationScope.Verdict.Skip)
        assertTrue(NotificationScope.schedule(weekHtml, 2026, 52, tuesdayMorning.toLocalDate()) is NotificationScope.Verdict.Skip)
    }

    // ── Assignments ────────────────────────────────────────────────────────

    private val assignmentsHtml by lazy { fixture("test-corpus/fixtures/opgaver-list/24.092-real.html") }
    private val assignments by lazy { AssignmentParser.parseList(assignmentsHtml) }

    @Test
    fun weeks_old_hand_ins_after_a_gap_or_scope_change_stay_quiet() {
        val withDeadline = assignments.filter { it.deadline != null }
        assertTrue(withDeadline.size > 10)
        val latest = withDeadline.maxOf { it.deadline!! }
        val now = latest.plusDays(21)
        val scope = (NotificationScope.assignments(assignmentsHtml, now.toLocalDate()) as NotificationScope.Verdict.Compare).scope
        val pretendOpen = AssignmentNotices.states(assignments).mapValues { "Venter" }

        // Gap: the snapshot is from four days ago.
        val gap = Snapshot(pretendOpen, ms(now) - 4L * 24 * 3_600_000, scope)
        assertTrue(NotificationSnapshotDiff.transitions(gap, AssignmentNotices.states(assignments), scope, ms(now)).isEmpty())

        // Scope change: a quarter of an hour ago, but under another filter.
        val otherScope = Snapshot(pretendOpen, ms(now) - 15 * 60_000, "$scope;x")
        assertTrue(NotificationSnapshotDiff.transitions(otherScope, AssignmentNotices.states(assignments), scope, ms(now)).isEmpty())

        // Comparable snapshot, but every deadline is weeks old: still nothing to post.
        val recent = Snapshot(pretendOpen, ms(now) - 15 * 60_000, scope)
        val transitions = NotificationSnapshotDiff.transitions(recent, AssignmentNotices.states(assignments), scope, ms(now))
        assertTrue(transitions.isNotEmpty())
        assertTrue(AssignmentNotices.notices(transitions, assignments, now).isEmpty())
    }

    @Test
    fun a_status_change_near_the_deadline_is_announced() {
        val item = assignments.filter { it.deadline != null }.maxBy { it.deadline!! }
        val now = item.deadline!!.plusHours(3)
        val scope = (NotificationScope.assignments(assignmentsHtml, now.toLocalDate()) as NotificationScope.Verdict.Compare).scope
        val before = if (item.status == "Venter") "Mangler" else "Venter"
        val previousStates = AssignmentNotices.states(assignments) + (item.id to before)
        val previous = Snapshot(previousStates, ms(now) - 15 * 60_000, scope)

        val transitions = NotificationSnapshotDiff.transitions(previous, AssignmentNotices.states(assignments), scope, ms(now))
        val notices = AssignmentNotices.notices(transitions, assignments, now)

        assertEquals(listOf(item.id), notices.map { it.id })
    }

    @Test
    fun assignment_scope_follows_the_lectio_filters() {
        val today = LocalDate.of(2026, 12, 15)
        val base = NotificationScope.assignments(assignmentsHtml, today) as NotificationScope.Verdict.Compare
        assertEquals("year=2026;current=1;term=1;hold=", base.scope)

        val allExercises = assignmentsHtml.replace(
            Regex("""(id="s_m_Content_Content_CurrentExerciseFilterCB"[^>]*?)\s*checked="checked""""),
            "$1",
        )
        val changed = NotificationScope.assignments(allExercises, today) as NotificationScope.Verdict.Compare
        assertTrue(changed.scope != base.scope)

        val otherYear = assignmentsHtml
            .replace("<option selected=\"selected\" value=\"2026\">", "<option value=\"2026\">")
            .replace("<option value=\"2025\">", "<option selected=\"selected\" value=\"2025\">")
        assertTrue(NotificationScope.assignments(otherYear, today) is NotificationScope.Verdict.Skip)
    }

    // ── Homework ("Ny lektie til i morgen") ───────────────────────────────

    private val homeworkHtml by lazy { fixture("test-corpus/fixtures/lektier/24.092-real.html") }
    private val monday = LocalDate.of(2026, 12, 14)
    private val homework by lazy { HomeworkParser.parse(homeworkHtml, monday) }

    @Test
    fun homework_added_for_the_next_school_day_is_announced() {
        val tomorrows = homework.filter { it.date == monday.plusDays(1) }
        assertEquals(1, tomorrows.size)
        val now = monday.atTime(16, 0)
        val scope = (NotificationScope.homework(homeworkHtml, monday) as NotificationScope.Verdict.Compare).scope
        val previous = Snapshot(HomeworkNotices.states(homework) - tomorrows.single().id, ms(now) - 30 * 60_000, scope)

        val added = NotificationSnapshotDiff.addedIds(previous, HomeworkNotices.states(homework).keys, scope, ms(now))
        val notices = HomeworkNotices.added(added, homework, monday)

        assertEquals(tomorrows.map { it.id }, notices.map { it.id })
        assertEquals("2v Ke", HomeworkNotices.subject(notices.single()))
    }

    @Test
    fun homework_for_later_days_done_or_after_a_gap_stays_quiet() {
        val now = monday.atTime(16, 0)
        val scope = (NotificationScope.homework(homeworkHtml, monday) as NotificationScope.Verdict.Compare).scope
        val later = homework.first { it.date == monday.plusDays(2) }
        val tomorrows = homework.first { it.date == monday.plusDays(1) }

        val recent = Snapshot(HomeworkNotices.states(homework) - later.id, ms(now) - 30 * 60_000, scope)
        val addedLater = NotificationSnapshotDiff.addedIds(recent, HomeworkNotices.states(homework).keys, scope, ms(now))
        assertTrue(HomeworkNotices.added(addedLater, homework, monday).isEmpty())

        val ticked = homework.map { if (it.id == tomorrows.id) it.copy(done = true) else it }
        assertTrue(HomeworkNotices.added(setOf(tomorrows.id), ticked, monday).isEmpty())

        val stale = Snapshot(HomeworkNotices.states(homework) - tomorrows.id, ms(now) - 13 * 3_600_000, scope)
        assertTrue(NotificationSnapshotDiff.addedIds(stale, HomeworkNotices.states(homework).keys, scope, ms(now)).isEmpty())
    }

    @Test
    fun next_school_day_skips_the_weekend() {
        assertEquals(LocalDate.of(2026, 12, 15), HomeworkNotices.nextSchoolDay(LocalDate.of(2026, 12, 14))) // Mon → Tue
        assertEquals(LocalDate.of(2026, 12, 21), HomeworkNotices.nextSchoolDay(LocalDate.of(2026, 12, 18))) // Fri → Mon
        assertEquals(LocalDate.of(2026, 12, 21), HomeworkNotices.nextSchoolDay(LocalDate.of(2026, 12, 19))) // Sat → Mon
        assertEquals(LocalDate.of(2026, 12, 21), HomeworkNotices.nextSchoolDay(LocalDate.of(2026, 12, 20))) // Sun → Mon
    }

    @Test
    fun homework_check_runs_in_the_daytime_at_most_every_half_hour() {
        val noon = monday.atTime(12, 0)
        val nowMs = ms(noon)
        assertTrue(HomeworkNotices.isCheckDue(noon, nowMs, null))
        assertTrue(HomeworkNotices.isCheckDue(noon, nowMs, nowMs - 30 * 60_000))
        assertTrue(!HomeworkNotices.isCheckDue(noon, nowMs, nowMs - 10 * 60_000))
        assertTrue(!HomeworkNotices.isCheckDue(monday.atTime(23, 0), nowMs, null))
        assertTrue(!HomeworkNotices.isCheckDue(monday.atTime(6, 59), nowMs, null))
    }

    @Test
    fun homework_detail_is_short_and_skips_bullets() {
        val item = homework.first().copy(activityTitle = "Differentialregning", team = "2v Ma", note = "- Læs s. 12-20\n- Lav opg. 3")
        assertEquals("Differentialregning · Læs s. 12-20", HomeworkNotices.detail(item))
        val long = item.copy(activityTitle = "", note = "x".repeat(200))
        assertEquals(90, HomeworkNotices.detail(long).length)
    }
}
