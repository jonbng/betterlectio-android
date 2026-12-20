package dk.betterlectio.android.ui.screens.notifications

import dk.betterlectio.android.feature.notifications.AbsenceNotices
import dk.betterlectio.android.feature.notifications.NotificationEntry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** Pure grouping and time text for the notification centre (unit-tested). */
object NotificationCentreModel {
    enum class Group { TODAY, YESTERDAY, EARLIER }

    data class Section(val group: Group, val entries: List<NotificationEntry>)

    /** "I dag" / "I går" / "Tidligere", newest first inside each; empty groups are left out. */
    fun sections(entries: List<NotificationEntry>, today: LocalDate, zone: ZoneId): List<Section> {
        val byGroup = entries.sortedByDescending { it.postedAt }.groupBy { entry ->
            when (dateOf(entry.postedAt, zone)) {
                today -> Group.TODAY
                today.minusDays(1) -> Group.YESTERDAY
                else -> Group.EARLIER
            }
        }
        return Group.entries.mapNotNull { group -> byGroup[group]?.let { Section(group, it) } }
    }

    /** "14:05" for today and yesterday, otherwise "tir. 15/12". */
    fun timeLabel(postedAt: Long, today: LocalDate, zone: ZoneId, locale: Locale): String {
        val moment = Instant.ofEpochMilli(postedAt).atZone(zone)
        val date = moment.toLocalDate()
        return if (date == today || date == today.minusDays(1)) {
            "%02d:%02d".format(Locale.ROOT, moment.hour, moment.minute)
        } else {
            AbsenceNotices.dayLabel(date, locale)
        }
    }

    sealed interface Ago {
        data object JustNow : Ago
        data class Minutes(val n: Int) : Ago
        data class Hours(val n: Int) : Ago
        data class Days(val n: Int) : Ago
    }

    /** How long ago the poll last reached Lectio ("Tjekket for 12 min. siden"). */
    fun ago(thenMs: Long, nowMs: Long): Ago {
        val minutes = ((nowMs - thenMs).coerceAtLeast(0L) / 60_000L).toInt()
        return when {
            minutes < 1 -> Ago.JustNow
            minutes < 60 -> Ago.Minutes(minutes)
            minutes < 24 * 60 -> Ago.Hours(minutes / 60)
            else -> Ago.Days(minutes / (24 * 60))
        }
    }

    private fun dateOf(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
}
