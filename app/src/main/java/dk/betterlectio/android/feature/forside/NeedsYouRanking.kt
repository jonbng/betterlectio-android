package dk.betterlectio.android.feature.forside

import androidx.annotation.StringRes
import dk.betterlectio.android.R
import dk.betterlectio.android.feature.schedule.EventStatus
import dk.betterlectio.android.feature.schedule.PrivateEventIds
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * 'Brug for dig': one ranked list of what needs the student now — lessons without an
 * absence cause, overdue and upcoming hand-ins, and unticked homework for the next
 * school day. Pure (no Android, no I/O) so every rule is unit-tested.
 *
 * Ranking: group (Mangler årsag → Overskredet → I dag → I morgen → Næste 7 dage), then the
 * due time (oldest/soonest first), then absence → hand-in → homework, then the title.
 * The extension and iOS use the same groups and Danish words.
 */
object NeedsYouRanking {

    /** Rows shown in the header before 'Se alle (n)'. */
    const val VISIBLE_ROWS = 4

    /** Hand-ins further out than this many calendar days don't need you yet. */
    const val DEADLINE_LOOKAHEAD_DAYS = 7L

    /** Overdue hand-ins older than this are dropped (Lectio keeps 'Mangler' forever). */
    const val OVERDUE_MAX_AGE_DAYS = 60L

    /** …and sooner for hand-ins worth 0 elevtimer. */
    const val OVERDUE_MAX_AGE_ZERO_TIME_DAYS = 7L

    /** From this many lessons without a cause they collapse into one row. */
    const val ABSENCE_SUMMARY_THRESHOLD = 3

    /**
     * [NEXT_7_DAYS] is the rest of the 7-day lookahead, which often crosses into next week,
     * so its label says "Næste 7 dage" rather than "Denne uge".
     */
    enum class Group { MISSING_CAUSE, OVERDUE, TODAY, TOMORROW, NEXT_7_DAYS }

    /** The group heading shown in the header (string resource id). */
    @StringRes
    fun groupLabelRes(group: Group): Int = when (group) {
        Group.MISSING_CAUSE -> R.string.overview_group_missing_cause
        Group.OVERDUE -> R.string.overview_group_overdue
        Group.TODAY -> R.string.overview_group_today
        Group.TOMORROW -> R.string.overview_group_tomorrow
        Group.NEXT_7_DAYS -> R.string.overview_group_next_7_days
    }

    enum class Kind { ABSENCE, ASSIGNMENT, HOMEWORK }

    /** Where a row leads. The UI maps these to the Fravær / Opgaver / Lektier screens. */
    sealed interface Target {
        data object Absence : Target
        data class Assignment(val id: String) : Target
        data class Homework(val id: String) : Target
    }

    data class Item(
        val key: String,
        val kind: Kind,
        val group: Group,
        /** Due time used for ranking (lesson, deadline); null sorts last in its group. */
        val at: LocalDateTime?,
        val team: String,
        /** Assignment title or homework text; empty for absence rows. */
        val title: String,
        val target: Target,
        /** Absence: number of lessons (1 = single lesson, 0 = unknown/Lectio's generic row). */
        val count: Int = 1,
        /** Absence generic row: Lectio's own wording. */
        val lectioText: String? = null,
    )

    // ── Inputs ───────────────────────────────────────────────────────────

    data class AbsenceCandidate(
        val id: String,
        val at: LocalDateTime?,
        val team: String,
    )

    enum class DeadlineStatus { WAITING, MISSING, HANDED_IN }

    data class DeadlineCandidate(
        val id: String,
        val title: String,
        val team: String,
        val deadline: LocalDateTime?,
        val status: DeadlineStatus = DeadlineStatus.WAITING,
        /** Elevtimer; null when unknown. */
        val studentHours: Double? = null,
    )

    data class HomeworkCandidate(
        /** Lectio absid when known (matches the Lektier tab and the done flags). */
        val id: String,
        val team: String,
        val text: String,
        val date: LocalDate,
        /** Lesson start when known; homework for a lesson that already started is dropped. */
        val lessonStart: LocalDateTime? = null,
        val done: Boolean = false,
    )

    data class Input(
        val now: LocalDateTime,
        val nextSchoolDay: LocalDate,
        /** Known lessons without a cause (demo / cached registrations). Null = unknown. */
        val absenceLessons: List<AbsenceCandidate>? = null,
        /** Lectio's forside signal; used when [absenceLessons] is unknown. */
        val absenceIsland: AbsenceIslandState = AbsenceIslandState.Absent,
        /** Several sources (Opgaver cache, forside island…); the first one wins per id. */
        val deadlines: List<List<DeadlineCandidate>> = emptyList(),
        /** Several sources; the first one wins per id. */
        val homework: List<List<HomeworkCandidate>> = emptyList(),
    )

    // ── Building ─────────────────────────────────────────────────────────

    fun build(input: Input): List<Item> = rank(
        absenceItems(input.absenceLessons, input.absenceIsland) +
            deadlineItems(input.deadlines, input.now) +
            homeworkItems(input.homework, input.now, input.nextSchoolDay),
    )

    /** Stable ranking (pure; does not mutate). */
    fun rank(items: List<Item>): List<Item> = items.sortedWith(
        compareBy<Item> { it.group.ordinal }
            .thenBy(nullsLast()) { it.at }
            .thenBy { it.kind.ordinal }
            .thenBy { it.title.lowercase() },
    )

    fun absenceItems(lessons: List<AbsenceCandidate>?, island: AbsenceIslandState): List<Item> {
        if (lessons == null) {
            return if (island is AbsenceIslandState.Missing) {
                listOf(
                    Item(
                        key = "absence:generic",
                        kind = Kind.ABSENCE,
                        group = Group.MISSING_CAUSE,
                        at = null,
                        team = "",
                        title = "",
                        target = Target.Absence,
                        count = 0,
                        lectioText = island.text,
                    ),
                )
            } else {
                emptyList()
            }
        }
        val unique = lessons.distinctBy { it.id }
        if (unique.isEmpty()) return emptyList()
        if (unique.size >= ABSENCE_SUMMARY_THRESHOLD) {
            return listOf(
                Item(
                    key = "absence:summary",
                    kind = Kind.ABSENCE,
                    group = Group.MISSING_CAUSE,
                    at = unique.mapNotNull { it.at }.minOrNull(),
                    team = unique.map { it.team.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(", "),
                    title = "",
                    target = Target.Absence,
                    count = unique.size,
                ),
            )
        }
        return unique.map { lesson ->
            Item(
                key = "absence:${lesson.id}",
                kind = Kind.ABSENCE,
                group = Group.MISSING_CAUSE,
                at = lesson.at,
                team = lesson.team,
                title = "",
                target = Target.Absence,
            )
        }
    }

    fun deadlineGroup(deadline: LocalDateTime, now: LocalDateTime): Group? {
        if (!deadline.isAfter(now)) return Group.OVERDUE
        val days = ChronoUnit.DAYS.between(now.toLocalDate(), deadline.toLocalDate())
        return when {
            days <= 0L -> Group.TODAY
            days == 1L -> Group.TOMORROW
            days <= DEADLINE_LOOKAHEAD_DAYS -> Group.NEXT_7_DAYS
            else -> null
        }
    }

    /**
     * Open hand-ins merged over several sources: the first source wins for the row's data,
     * a hand-in marked handed in anywhere removes it.
     */
    fun deadlineItems(sources: List<List<DeadlineCandidate>>, now: LocalDateTime): List<Item> {
        val handedIn = mutableSetOf<String>()
        val byId = linkedMapOf<String, DeadlineCandidate>()
        for (source in sources) {
            for (row in source) {
                if (row.status == DeadlineStatus.HANDED_IN) {
                    handedIn += row.id
                    continue
                }
                val existing = byId[row.id]
                if (existing == null) {
                    byId[row.id] = row
                } else if (existing.studentHours == null && row.studentHours != null) {
                    byId[row.id] = existing.copy(studentHours = row.studentHours)
                }
            }
        }
        return byId.values.mapNotNull { row ->
            if (row.id in handedIn) return@mapNotNull null
            val deadline = row.deadline ?: return@mapNotNull null
            val group = deadlineGroup(deadline, now) ?: return@mapNotNull null
            if (group == Group.OVERDUE) {
                val maxAge = if (row.studentHours != null && row.studentHours <= 0.0) {
                    OVERDUE_MAX_AGE_ZERO_TIME_DAYS
                } else {
                    OVERDUE_MAX_AGE_DAYS
                }
                if (Duration.between(deadline, now) > Duration.ofDays(maxAge)) return@mapNotNull null
            }
            Item(
                key = "assignment:${row.id}",
                kind = Kind.ASSIGNMENT,
                group = group,
                at = deadline,
                team = row.team,
                title = row.title,
                target = Target.Assignment(row.id),
            )
        }
    }

    fun homeworkGroup(date: LocalDate, today: LocalDate): Group {
        val days = ChronoUnit.DAYS.between(today, date)
        return when {
            days <= 0L -> Group.TODAY
            days == 1L -> Group.TOMORROW
            else -> Group.NEXT_7_DAYS
        }
    }

    /** Unticked homework for [nextSchoolDay] only (Friday evening → Monday). */
    fun homeworkItems(
        sources: List<List<HomeworkCandidate>>,
        now: LocalDateTime,
        nextSchoolDay: LocalDate,
    ): List<Item> {
        val seen = mutableSetOf<String>()
        val done = sources.flatten().filter { it.done }.map { it.id }.toSet()
        val out = mutableListOf<Item>()
        for (source in sources) {
            for (hw in source) {
                if (hw.id in done || hw.id in seen) continue
                if (hw.date != nextSchoolDay) continue
                if (hw.text.isBlank()) continue
                if (hw.lessonStart != null && !hw.lessonStart.isAfter(now)) continue
                seen += hw.id
                out += Item(
                    key = "homework:${hw.id}",
                    kind = Kind.HOMEWORK,
                    group = homeworkGroup(hw.date, now.toLocalDate()),
                    at = hw.lessonStart ?: hw.date.atStartOfDay(),
                    team = hw.team,
                    title = hw.text.trim(),
                    target = Target.Homework(hw.id),
                )
            }
        }
        return out
    }

    // ── Next school day ──────────────────────────────────────────────────

    /** Lessons that count for 'the school day': timed, not cancelled, not private. */
    fun isSchoolLesson(event: ScheduleEvent): Boolean =
        !event.isAllDay &&
            event.start != null &&
            event.status != EventStatus.CANCELLED &&
            !PrivateEventIds.isPrivateEvent(event)

    /**
     * Today while today's last lesson hasn't ended, else the next day with lessons in the
     * loaded schedule. When the schedule for the coming days isn't loaded, the next weekday.
     */
    fun nextSchoolDay(
        eventsByDate: Map<LocalDate, List<ScheduleEvent>>,
        now: LocalDateTime,
    ): LocalDate {
        val today = now.toLocalDate()
        val todayLessons = eventsByDate[today].orEmpty().filter(::isSchoolLesson)
        val lastEnd = todayLessons.mapNotNull { it.end ?: it.start }.maxOrNull()
        if (lastEnd != null && now.isBefore(lastEnd)) return today
        for (offset in 1L..14L) {
            val day = today.plusDays(offset)
            val events = eventsByDate[day] ?: break // not loaded: stop and fall back
            if (events.any(::isSchoolLesson)) return day
        }
        var day = today.plusDays(1)
        while (day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY) {
            day = day.plusDays(1)
        }
        return day
    }

    // ── Source adapters ──────────────────────────────────────────────────

    /** Lectio's Opgaver status text → [DeadlineStatus]. */
    fun deadlineStatus(lectioStatus: String): DeadlineStatus {
        val s = lectioStatus.trim().lowercase()
        return when {
            s.startsWith("afleveret") -> DeadlineStatus.HANDED_IN
            s.startsWith("mangler") -> DeadlineStatus.MISSING
            else -> DeadlineStatus.WAITING
        }
    }

    /** Lectio absid from a schedule event id (`ABS123` → `123`), else the id itself. */
    fun absIdOf(eventId: String): String = eventId.removePrefix("ABS")

    /** True when an item asks for action right now (drives the collapsed badge colour). */
    fun isUrgent(group: Group): Boolean = group == Group.MISSING_CAUSE || group == Group.OVERDUE
}
