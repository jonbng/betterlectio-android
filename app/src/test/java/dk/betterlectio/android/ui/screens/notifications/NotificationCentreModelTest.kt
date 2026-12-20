package dk.betterlectio.android.ui.screens.notifications

import dk.betterlectio.android.feature.notifications.NotificationEntry
import dk.betterlectio.android.feature.notifications.NotificationKind
import dk.betterlectio.android.feature.notifications.NotificationTarget
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class NotificationCentreModelTest {
    private val zone = ZoneId.of("Europe/Copenhagen")
    private val today = LocalDate.of(2026, 12, 17) // Thursday

    private fun at(dateTime: LocalDateTime) = dateTime.atZone(zone).toInstant().toEpochMilli()

    private fun entry(id: String, dateTime: LocalDateTime) =
        NotificationEntry(id, "s1", NotificationKind.OTHER, id, "", NotificationTarget.None, at(dateTime))

    @Test
    fun rows_group_into_today_yesterday_and_earlier_newest_first() {
        val sections = NotificationCentreModel.sections(
            listOf(
                entry("older", today.minusDays(5).atTime(9, 0)),
                entry("today-early", today.atTime(0, 5)),
                entry("yesterday", today.minusDays(1).atTime(23, 59)),
                entry("today-late", today.atTime(14, 0)),
            ),
            today,
            zone,
        )
        assertEquals(
            listOf(NotificationCentreModel.Group.TODAY, NotificationCentreModel.Group.YESTERDAY, NotificationCentreModel.Group.EARLIER),
            sections.map { it.group },
        )
        assertEquals(listOf("today-late", "today-early"), sections[0].entries.map { it.id })
    }

    @Test
    fun empty_groups_are_left_out() {
        val sections = NotificationCentreModel.sections(listOf(entry("old", today.minusDays(3).atTime(8, 0))), today, zone)
        assertEquals(listOf(NotificationCentreModel.Group.EARLIER), sections.map { it.group })
    }

    @Test
    fun row_time_is_a_clock_for_recent_rows_and_a_day_otherwise() {
        val da = Locale.forLanguageTag("da-DK")
        assertEquals("14:05", NotificationCentreModel.timeLabel(at(today.atTime(14, 5)), today, zone, da))
        assertEquals("08:00", NotificationCentreModel.timeLabel(at(today.minusDays(1).atTime(8, 0)), today, zone, da))
        assertEquals("tir. 15/12", NotificationCentreModel.timeLabel(at(today.minusDays(2).atTime(8, 0)), today, zone, da))
    }

    @Test
    fun status_age_rounds_down_into_minutes_hours_and_days() {
        val now = 10_000_000_000L
        val m = 60_000L
        assertEquals(NotificationCentreModel.Ago.JustNow, NotificationCentreModel.ago(now - 30_000, now))
        assertEquals(NotificationCentreModel.Ago.Minutes(12), NotificationCentreModel.ago(now - 12 * m, now))
        assertEquals(NotificationCentreModel.Ago.Hours(3), NotificationCentreModel.ago(now - 200 * m, now))
        assertEquals(NotificationCentreModel.Ago.Days(2), NotificationCentreModel.ago(now - 2 * 24 * 60 * m - 5, now))
        assertEquals(NotificationCentreModel.Ago.JustNow, NotificationCentreModel.ago(now + 5 * m, now))
    }
}
