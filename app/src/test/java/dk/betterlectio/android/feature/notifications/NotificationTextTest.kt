package dk.betterlectio.android.feature.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale

class NotificationTextTest {
    private val da = Locale.forLanguageTag("da-DK")
    private val today = LocalDate.of(2026, 12, 14) // Monday

    private fun label(date: LocalDate, locale: Locale = da) =
        NotificationText.eventDayLabel(date, today, locale, todayWord = "i dag", tomorrowWord = "i morgen")

    @Test
    fun schedule_change_notifications_name_the_day() {
        assertEquals("i dag", label(today))
        assertEquals("i morgen", label(today.plusDays(1)))
        assertEquals("onsdag 16/12", label(today.plusDays(2)))
        assertEquals("Friday 18/12", label(today.plusDays(4), Locale.ENGLISH))
        // A past day in the same week is still named explicitly, never "i dag".
        assertEquals("søndag 13/12", label(today.minusDays(1)))
    }

    @Test
    fun hours_left_rounds_up_and_never_drops_below_one() {
        val now = LocalDateTime.of(2026, 12, 14, 10, 0)
        assertEquals(1, NotificationText.hoursLeft(now.plusMinutes(20), now))
        assertEquals(1, NotificationText.hoursLeft(now.plusMinutes(60), now))
        assertEquals(2, NotificationText.hoursLeft(now.plusMinutes(61), now))
        assertEquals(24, NotificationText.hoursLeft(now.plusHours(24), now))
        assertEquals(1, NotificationText.hoursLeft(now.minusMinutes(5), now))
    }

    @Test
    fun deadline_label_uses_the_assignment_format() {
        assertEquals(
            "fredag 18/12 kl. 23:59",
            NotificationText.deadlineLabel(LocalDateTime.of(2026, 12, 18, 23, 59), da),
        )
    }

    @Test
    fun deep_link_date_round_trips_and_rejects_garbage() {
        val date = LocalDate.of(2027, 1, 4)
        assertEquals(date, NotificationDeepLink.decodeDate(NotificationDeepLink.encodeDate(date)))
        assertNull(NotificationDeepLink.decodeDate(null))
        assertNull(NotificationDeepLink.decodeDate(""))
        assertNull(NotificationDeepLink.decodeDate("4/1-2027"))
        assertNull(NotificationDeepLink.decodeDate("2027-13-40"))
    }

    @Test
    fun back_on_schedule_names_the_lesson_day_and_time() {
        fun phrase(date: LocalDate, locale: Locale = da, timeWord: String = "kl.", allDay: Boolean = false) =
            NotificationText.lessonPhrase(
                title = "Matematik",
                date = date,
                start = date.atTime(10, 15),
                today = today,
                locale = locale,
                tomorrowWord = if (locale == da) "i morgen" else "tomorrow",
                timeWord = timeWord,
                isAllDay = allDay,
            )
        assertEquals("Matematik kl. 10:15", phrase(today))
        assertEquals("Matematik i morgen kl. 10:15", phrase(today.plusDays(1)))
        assertEquals("Matematik torsdag 17/12 kl. 10:15", phrase(today.plusDays(3)))
        assertEquals("Matematik tomorrow at 10:15", phrase(today.plusDays(1), Locale.ENGLISH, "at"))
        assertEquals("Matematik i morgen", phrase(today.plusDays(1), allDay = true))
    }

    @Test
    fun new_homework_says_tomorrow_or_the_weekday() {
        val friday = LocalDate.of(2026, 12, 18)
        assertEquals("i morgen", NotificationText.homeworkDayWord(today.plusDays(1), today, da, "i morgen"))
        assertEquals("mandag", NotificationText.homeworkDayWord(LocalDate.of(2026, 12, 21), friday, da, "i morgen"))
        assertEquals("Monday", NotificationText.homeworkDayWord(LocalDate.of(2026, 12, 21), friday, Locale.ENGLISH, "tomorrow"))
    }

    @Test
    fun subject_list_is_short_and_deduplicated() {
        assertEquals("Dansk", NotificationText.subjectList(listOf("Dansk", "Dansk ")))
        assertEquals("Dansk, Matematik", NotificationText.subjectList(listOf("Dansk", "", "Matematik")))
        assertEquals("A, B, C +2", NotificationText.subjectList(listOf("A", "B", "C", "D", "E")))
    }
}
