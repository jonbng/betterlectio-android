package dk.betterlectio.android.feature.notifications

import dk.betterlectio.android.core.util.LectioDateUtils
import dk.betterlectio.android.feature.assignments.AssignmentItem
import dk.betterlectio.android.feature.homework.HomeworkItem
import dk.betterlectio.android.feature.schedule.EventStatus
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Which schedule changes become a notification (schedule-changes toggle).
 *
 * Only status transitions of lessons the previous run already knew count (see
 * [NotificationSnapshotDiff]). A lesson that is already over is never announced.
 *
 * The poll covers this week and next week, each with its own snapshot ([Week.snapshotKey]).
 * Next week is what makes Monday work: when the week rolls over, its lessons are already in
 * the snapshot taken as "next week" on Sunday, so a Monday lesson cancelled over the weekend
 * is a transition like any other instead of a silent new-week baseline.
 */
object ScheduleNotices {
    /** An ISO week, as Lectio's `week=` parameter and the schedule cache key use it. */
    data class Week(val year: Int, val week: Int) {
        /** Snapshot name for this week in the worker's snapshot store. */
        val snapshotKey: String get() = "events_w$year-$week"

        fun next(): Week = of(LectioDateUtils.weekStart(year, week).plusWeeks(1))

        companion object {
            fun of(date: LocalDate): Week = Week(LectioDateUtils.isoWeekYear(date), LectioDateUtils.isoWeek(date))
        }
    }

    /** Monday to Thursday, next week is checked at most this often. */
    val NEXT_WEEK_INTERVAL: Duration = Duration.ofMinutes(60)

    /**
     * Whether this run also fetches next week. From Friday on every run does, because a
     * change for Monday is urgent. Earlier in the week a change for next week is not, so an
     * hourly check keeps the extra Lectio requests down; that is well inside
     * [NotificationSnapshotDiff.MAX_GAP], so the snapshot stays comparable.
     */
    fun isNextWeekCheckDue(today: LocalDate, nowMs: Long, lastCheckMs: Long?): Boolean =
        lastCheckMs == null ||
            nowMs < lastCheckMs ||
            today.dayOfWeek >= DayOfWeek.FRIDAY ||
            nowMs - lastCheckMs >= NEXT_WEEK_INTERVAL.toMillis()

    /** Earliest lesson first; also used to merge this week's and next week's notices. */
    val order: Comparator<Notice> =
        compareBy<Notice>({ it.event.start ?: it.event.date.atStartOfDay() }, { it.event.id })

    sealed interface Notice {
        val event: ScheduleEvent

        /** Normal → changed/cancelled, or changed ↔ cancelled. */
        data class StatusChanged(override val event: ScheduleEvent, val from: EventStatus) : Notice

        /** Cancelled → normal: "Matematik kl. 10:15 er tilbage på skemaet". */
        data class BackOnSchedule(override val event: ScheduleEvent) : Notice
    }

    /** Local private events are never notified about (the student made them). */
    fun isTracked(event: ScheduleEvent): Boolean =
        event.id.isNotBlank() && !event.id.startsWith("local-private")

    fun state(event: ScheduleEvent): String = event.status.name

    fun states(events: List<ScheduleEvent>): Map<String, String> =
        events.filter(::isTracked).associate { it.id to state(it) }

    fun notices(
        transitions: List<NotificationSnapshotDiff.Transition>,
        events: List<ScheduleEvent>,
        now: LocalDateTime,
    ): List<Notice> {
        val byId = events.filter(::isTracked).associateBy { it.id }
        return transitions.mapNotNull { t ->
            val event = byId[t.id] ?: return@mapNotNull null
            if (isOver(event, now)) return@mapNotNull null
            val from = runCatching { EventStatus.valueOf(t.from) }.getOrNull() ?: return@mapNotNull null
            when {
                event.status == from -> null
                from == EventStatus.CANCELLED && event.status == EventStatus.NORMAL ->
                    Notice.BackOnSchedule(event)
                event.status != EventStatus.NORMAL -> Notice.StatusChanged(event, from)
                // A change that was undone (changed → normal) is not worth a buzz.
                else -> null
            }
        }.sortedWith(order)
    }

    private fun isOver(event: ScheduleEvent, now: LocalDateTime): Boolean {
        val end = event.end ?: event.start ?: event.date.plusDays(1).atStartOfDay()
        return !end.isAfter(now)
    }
}

/**
 * Which assignment status changes become a notification (assignments toggle): only for
 * assignments the previous run knew, and only when the deadline is within
 * [NotificationSnapshotDiff.RELEVANCE_WINDOW] of now. A status flip on work due weeks ago
 * (a teacher closing old hand-ins, a list that reappeared) stays quiet.
 */
object AssignmentNotices {
    fun states(items: List<AssignmentItem>): Map<String, String> =
        items.filter { it.id.isNotBlank() }.associate { it.id to it.status }

    fun notices(
        transitions: List<NotificationSnapshotDiff.Transition>,
        items: List<AssignmentItem>,
        now: LocalDateTime,
    ): List<AssignmentItem> {
        val byId = items.associateBy { it.id }
        return transitions.mapNotNull { t ->
            val item = byId[t.id] ?: return@mapNotNull null
            val deadline = item.deadline ?: return@mapNotNull null
            if (!NotificationSnapshotDiff.isWithinRelevanceWindow(deadline, now)) return@mapNotNull null
            item
        }.sortedBy { it.deadline }
    }
}

/**
 * "Ny lektie til i morgen: Dansk" (homework toggle): homework that appeared since the last run
 * for the next school day, not ticked off and not on a cancelled lesson.
 */
object HomeworkNotices {
    /** Earliest hour the poll looks for new homework; nothing is posted at night. */
    const val START_HOUR = 7

    /** The poll stops looking at this hour (exclusive). */
    const val END_HOUR = 22

    /** At most one lektieoversigt fetch per this many minutes for the new-homework check. */
    const val MIN_INTERVAL_MINUTES = 30L

    /** The state is the homework's date, so a moved entry is not "new". */
    fun states(items: List<HomeworkItem>): Map<String, String> =
        items.filter { it.id.isNotBlank() }.associate { it.id to (it.date?.toString() ?: "") }

    /** Monday after a Friday, Saturday or Sunday; otherwise tomorrow. */
    fun nextSchoolDay(today: LocalDate): LocalDate = when (today.dayOfWeek) {
        DayOfWeek.FRIDAY -> today.plusDays(3)
        DayOfWeek.SATURDAY -> today.plusDays(2)
        else -> today.plusDays(1)
    }

    /** Whether the new-homework check should fetch now ([lastCheckAtMs] = last snapshot). */
    fun isCheckDue(now: LocalDateTime, nowMs: Long, lastCheckAtMs: Long?): Boolean {
        if (now.hour < START_HOUR || now.hour >= END_HOUR) return false
        if (lastCheckAtMs == null || nowMs < lastCheckAtMs) return true
        return nowMs - lastCheckAtMs >= MIN_INTERVAL_MINUTES * 60_000L
    }

    fun added(addedIds: Set<String>, items: List<HomeworkItem>, today: LocalDate): List<HomeworkItem> {
        val target = nextSchoolDay(today)
        return items
            .filter { it.id in addedIds && it.date == target && !it.done && it.status != EventStatus.CANCELLED }
            .distinctBy { it.id }
    }

    /**
     * Subject in the notification title: the hold ("2v Ma"), like the evening digest. The
     * lesson's own title is often the teacher's topic ("Differentialregning"), so it goes in
     * the body instead.
     */
    fun subject(item: HomeworkItem): String = item.team.ifBlank { item.activityTitle }.trim()

    /** Body line: the lesson title (when it adds something) and the first line of the note. */
    fun detail(item: HomeworkItem): String {
        val title = item.activityTitle.trim().takeIf { it.isNotEmpty() && it != subject(item) }
        val note = (item.note.lineSequence().map { it.trim().trimStart('-', '•', ' ') }.firstOrNull { it.isNotEmpty() }
            ?: item.tasks.firstOrNull()?.text?.trim())
            ?.let { if (it.length > MAX_NOTE_CHARS) it.take(MAX_NOTE_CHARS - 1).trimEnd() + "…" else it }
        return listOfNotNull(title, note).joinToString(" · ")
    }

    private const val MAX_NOTE_CHARS = 90
}
