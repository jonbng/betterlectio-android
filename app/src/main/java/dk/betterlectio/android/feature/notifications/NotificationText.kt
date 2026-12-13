package dk.betterlectio.android.feature.notifications

import dk.betterlectio.android.feature.assignments.DeadlineLabels
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

/**
 * Pure text helpers for local notifications (no Android types, unit-tested).
 */
object NotificationText {
    /**
     * Day label for a schedule-change notification (feedback aaab5b10 / cf4392b4):
     * "i dag", "i morgen", otherwise weekday plus day/month ("tirsdag 15/12").
     * Changes are reported for the whole week, so a bare time is ambiguous.
     */
    fun eventDayLabel(
        date: LocalDate,
        today: LocalDate,
        locale: Locale,
        todayWord: String,
        tomorrowWord: String,
    ): String = when (date) {
        today -> todayWord
        today.plusDays(1) -> tomorrowWord
        else -> "${weekdayName(date, locale)} ${date.dayOfMonth}/${date.monthValue}"
    }

    /** "fredag 18/12 kl. 23:59" (Danish) / "Friday 18/12 23:59" (other locales). */
    fun deadlineLabel(deadline: LocalDateTime, locale: Locale): String =
        DeadlineLabels.exact(deadline, locale)

    /** Whole hours left, rounded up, never below 1 (extension `dueIn` parity). */
    fun hoursLeft(deadline: LocalDateTime, now: LocalDateTime): Int {
        val minutes = java.time.Duration.between(now, deadline).toMinutes()
        return ((minutes + 59) / 60).toInt().coerceAtLeast(1)
    }

    private fun weekdayName(date: LocalDate, locale: Locale): String =
        date.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
}

/**
 * Notification tap → schedule day. The date travels as an ISO string extra so a
 * stale or malformed value can never crash the activity.
 */
object NotificationDeepLink {
    const val EXTRA_SCHEDULE_DATE = "dk.betterlectio.android.notification.SCHEDULE_DATE"

    fun encodeDate(date: LocalDate): String = date.toString()

    fun decodeDate(raw: String?): LocalDate? =
        raw?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}
