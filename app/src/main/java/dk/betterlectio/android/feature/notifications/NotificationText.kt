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

    /**
     * The lesson in a "tilbage på skemaet" title: "Matematik kl. 10:15" today,
     * "Matematik i morgen kl. 10:15", otherwise "Matematik torsdag 17/12 kl. 10:15".
     * [timeWord] is "kl." in Danish and "at" in English; no time for all-day events.
     */
    fun lessonPhrase(
        title: String,
        date: LocalDate,
        start: LocalDateTime?,
        today: LocalDate,
        locale: Locale,
        tomorrowWord: String,
        timeWord: String,
        isAllDay: Boolean = false,
    ): String {
        val day = when (date) {
            today -> null
            today.plusDays(1) -> tomorrowWord
            else -> "${weekdayName(date, locale)} ${date.dayOfMonth}/${date.monthValue}"
        }
        val time = start?.takeUnless { isAllDay }?.let { "$timeWord %02d:%02d".format(Locale.ROOT, it.hour, it.minute) }
        return listOfNotNull(title.trim().ifEmpty { null }, day, time).joinToString(" ")
    }

    /** "i morgen" for tomorrow, otherwise the weekday ("mandag" after a Friday). */
    fun homeworkDayWord(target: LocalDate, today: LocalDate, locale: Locale, tomorrowWord: String): String =
        if (target == today.plusDays(1)) tomorrowWord else weekdayName(target, locale)

    /** "Dansk", "Dansk, Matematik", "Dansk, Matematik, Fysik +2". */
    fun subjectList(subjects: List<String>, max: Int = 3): String {
        val distinct = subjects.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val shown = distinct.take(max).joinToString(", ")
        val rest = distinct.size - max
        return if (rest > 0) "$shown +$rest" else shown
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
