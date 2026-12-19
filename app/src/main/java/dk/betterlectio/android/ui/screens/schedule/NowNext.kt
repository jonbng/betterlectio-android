package dk.betterlectio.android.ui.screens.schedule

import dk.betterlectio.android.feature.forside.NeedsYouRanking
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import java.time.Duration
import java.time.LocalDateTime

/**
 * The 'I dag' header's now/next card. Cancelled lessons, private appointments and
 * all-day items are skipped. Pure, unit-tested.
 */
sealed interface NowNext {
    /** A lesson is running. [next] is the following lesson today, if any. */
    data class Current(
        val event: ScheduleEvent,
        val minutesLeft: Int,
        val progress: Float,
        val next: ScheduleEvent?,
    ) : NowNext

    /** Nothing running; [event] is the next lesson today. */
    data class Upcoming(
        val event: ScheduleEvent,
        val minutesUntil: Int,
    ) : NowNext

    /** Today had lessons and they are over. */
    data object DoneForToday : NowNext

    /** No lessons today. */
    data object NoLessons : NowNext

    companion object {
        /** Up to this many minutes ahead we say 'om 12 min'; after that the clock time. */
        const val RELATIVE_MINUTES_LIMIT = 60

        fun compute(todayEvents: List<ScheduleEvent>, now: LocalDateTime): NowNext {
            val lessons = todayEvents
                .filter { NeedsYouRanking.isSchoolLesson(it) && it.end != null && it.start!!.toLocalDate() == now.toLocalDate() }
                .sortedBy { it.start }
            if (lessons.isEmpty()) return NoLessons

            val current = lessons.firstOrNull { !now.isBefore(it.start) && now.isBefore(it.end) }
            if (current != null) {
                val start = current.start!!
                val end = current.end!!
                val total = Duration.between(start, end).toMillis().coerceAtLeast(1L)
                val elapsed = Duration.between(start, now).toMillis().coerceAtLeast(0L)
                return Current(
                    event = current,
                    minutesLeft = minutesCeil(now, end),
                    progress = (elapsed.toFloat() / total).coerceIn(0f, 1f),
                    next = lessons.firstOrNull { it.id != current.id && !it.start!!.isBefore(end) },
                )
            }
            val upcoming = lessons.firstOrNull { it.start!!.isAfter(now) } ?: return DoneForToday
            return Upcoming(event = upcoming, minutesUntil = minutesCeil(now, upcoming.start!!))
        }

        private fun minutesCeil(from: LocalDateTime, to: LocalDateTime): Int {
            val seconds = Duration.between(from, to).seconds.coerceAtLeast(0L)
            return ((seconds + 59) / 60).toInt()
        }
    }
}
