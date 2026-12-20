package dk.betterlectio.android.feature.schedule

import dk.betterlectio.android.feature.forside.NeedsYouRanking
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Small Skema helpers: free periods between lessons, the next school day after a date and
 * the previous/next lesson on the same hold. Pure, unit-tested; the UI only formats.
 */
object ScheduleQuickWins {
    /** Gaps shorter than this are breaks, not free periods. */
    const val MIN_FREE_MINUTES = 30

    /** How far ahead (and back, for hold neighbours) we look, in days. */
    const val LOOK_AHEAD_DAYS = 21L

    data class FreePeriod(val start: LocalDateTime, val end: LocalDateTime) {
        val minutes: Int get() = Duration.between(start, end).toMinutes().toInt()
    }

    /**
     * Free periods of one day: gaps of at least [minMinutes] between the day's first and last
     * lesson. Cancelled lessons don't count (their slot is free); private appointments and
     * overlapping lessons fill time but never stretch the day. Nothing before the first or
     * after the last lesson, and nothing for all-day or multi-day items.
     */
    fun freePeriods(
        events: List<ScheduleEvent>,
        minMinutes: Int = MIN_FREE_MINUTES,
    ): List<FreePeriod> {
        val timed = events.filter { e ->
            !e.isAllDay &&
                e.status != EventStatus.CANCELLED &&
                e.start != null && e.end != null &&
                e.end.isAfter(e.start) &&
                e.start.toLocalDate() == e.end.toLocalDate()
        }
        val lessons = timed.filter(NeedsYouRanking::isSchoolLesson)
        if (lessons.size < 2) return emptyList()
        val dayStart = lessons.minOf { it.start!! }
        val dayEnd = lessons.maxOf { it.end!! }

        val busy = timed
            .map { maxOf(it.start!!, dayStart) to minOf(it.end!!, dayEnd) }
            .filter { (s, e) -> e.isAfter(s) }
            .sortedBy { it.first }

        val out = mutableListOf<FreePeriod>()
        var cursor = busy.first().second
        for ((s, e) in busy.drop(1)) {
            if (s.isAfter(cursor)) {
                val gap = FreePeriod(cursor, s)
                if (gap.minutes >= minMinutes) out += gap
            }
            if (e.isAfter(cursor)) cursor = e
        }
        return out
    }

    sealed interface NextSchoolDay {
        /** [firstLesson] is the day's first real lesson. */
        data class Found(val date: LocalDate, val firstLesson: ScheduleEvent) : NextSchoolDay

        /** The schedule for [date] isn't loaded yet; load its week and ask again. */
        data class NotLoaded(val date: LocalDate) : NextSchoolDay

        /** Every day in the window is loaded and none has a lesson. */
        data object None : NextSchoolDay
    }

    /**
     * The first day after [after] (up to [horizonDays] days ahead) with a lesson that isn't
     * cancelled or private. A day missing from [eventsByDate] is not loaded (loaded empty
     * days are present with an empty list), so the search stops there and asks for it.
     */
    fun nextSchoolDay(
        eventsByDate: Map<LocalDate, List<ScheduleEvent>>,
        after: LocalDate,
        horizonDays: Long = LOOK_AHEAD_DAYS,
    ): NextSchoolDay {
        for (offset in 1..horizonDays) {
            val date = after.plusDays(offset)
            val events = eventsByDate[date] ?: return NextSchoolDay.NotLoaded(date)
            val first = events
                .filter { NeedsYouRanking.isSchoolLesson(it) && it.start!!.toLocalDate() == date }
                .minWithOrNull(compareBy<ScheduleEvent>({ it.start }, { it.id }))
            if (first != null) return NextSchoolDay.Found(date, first)
        }
        return NextSchoolDay.None
    }

    data class HoldNeighbours(val previous: ScheduleEvent?, val next: ScheduleEvent?)

    /**
     * The lessons right before and after [current] on the same hold (matched by Lectio's
     * hold id, never by name: two holds can both be called '2v ma'). Cancelled lessons are
     * skipped, and multi-day copies of one event count once.
     */
    fun sameHoldNeighbours(events: Collection<ScheduleEvent>, current: ScheduleEvent): HoldNeighbours {
        val holdId = current.holdId?.takeIf { it.isNotBlank() } ?: return HoldNeighbours(null, null)
        if (current.start == null) return HoldNeighbours(null, null)
        val order = compareBy<ScheduleEvent>({ it.start }, { it.id })
        val sameHold = events
            .filter {
                it.holdId == holdId &&
                    it.id != current.id &&
                    it.start != null &&
                    !it.isAllDay &&
                    it.status != EventStatus.CANCELLED
            }
            .distinctBy { it.id }
        return HoldNeighbours(
            previous = sameHold.filter { order.compare(it, current) < 0 }.maxWithOrNull(order),
            next = sameHold.filter { order.compare(it, current) > 0 }.minWithOrNull(order),
        )
    }

    /**
     * The nearest day between [from] (exclusive) and [limit] (inclusive), walking towards
     * [limit], that isn't in [loaded]. Null when the whole range is loaded.
     */
    fun firstUnloaded(loaded: Set<LocalDate>, from: LocalDate, limit: LocalDate): LocalDate? {
        val step = if (limit.isBefore(from)) -1L else 1L
        var date = from.plusDays(step)
        while (if (step > 0) !date.isAfter(limit) else !date.isBefore(limit)) {
            if (date !in loaded) return date
            date = date.plusDays(step)
        }
        return null
    }

    /**
     * Whether a day page shows 'Næste skoledag': today once its last lesson has ended (or it
     * has none), any other day without a lesson.
     */
    fun showsNextSchoolDay(dayEvents: List<ScheduleEvent>, date: LocalDate, now: LocalDateTime): Boolean {
        val lessons = dayEvents.filter { NeedsYouRanking.isSchoolLesson(it) && it.start!!.toLocalDate() == date }
        if (date != now.toLocalDate()) return lessons.isEmpty()
        return lessons.none { (it.end ?: it.start!!).isAfter(now) }
    }

    /** Hours and minutes of a free period, for '1 t 35 min'. */
    fun splitMinutes(minutes: Int): Pair<Int, Int> = (minutes / 60) to (minutes % 60)
}
