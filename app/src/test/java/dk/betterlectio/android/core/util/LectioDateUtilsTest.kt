package dk.betterlectio.android.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.time.LocalDate

class LectioDateUtilsTest {
    @Test
    fun parseWeekdayPrefixed_homework_dates() {
        val d = LectioDateUtils.parseWeekdayPrefixedDate("fr 13/3", defaultYear = 2026)
        assertEquals(LocalDate.of(2026, 3, 13), d)
        assertEquals(
            LocalDate.of(2026, 3, 16),
            LectioDateUtils.parseWeekdayPrefixedDate("ma 16/3", 2026),
        )
    }

    @Test
    fun parseLectioDate_weekday_prefix_via_main_entry() {
        val dt = LectioDateUtils.parseLectioDate("fr 11/3", defaultYear = 2026)
        assertNotNull(dt)
        assertEquals(LocalDate.of(2026, 3, 11), dt!!.toLocalDate())
    }

    @Test
    fun parseLectioDate_message_timestamp() {
        val dt = LectioDateUtils.parseLectioDate("04-03-2026 11:05:41")
        assertNotNull(dt)
        assertEquals(11, dt!!.hour)
        assertEquals(5, dt.minute)
    }

    @Test
    fun december_viewing_january_homework_infers_next_year() {
        val dec = LocalDate.of(2026, 12, 12)
        assertEquals(
            LocalDate.of(2027, 1, 4),
            LectioDateUtils.parseWeekdayPrefixedDate("ma 4/1", reference = dec),
        )
        assertEquals(
            LocalDate.of(2027, 1, 5),
            LectioDateUtils.parseLectioDate("ti 5/1", reference = dec)!!.toLocalDate(),
        )
        assertEquals(
            LocalDate.of(2026, 12, 18),
            LectioDateUtils.parseLectioDate("fr 18/12", reference = dec)!!.toLocalDate(),
        )
    }

    @Test
    fun january_viewing_december_dates_infers_previous_year() {
        val jan = LocalDate.of(2027, 1, 3)
        assertEquals(
            LocalDate.of(2026, 12, 18),
            LectioDateUtils.parseWeekdayPrefixedDate("fr 18/12", reference = jan),
        )
        val msg = LectioDateUtils.parseLectioDate("28/12 14:30", reference = jan)!!
        assertEquals(LocalDate.of(2026, 12, 28), msg.toLocalDate())
        assertEquals(14, msg.hour)
        assertEquals(
            LocalDate.of(2027, 1, 8),
            LectioDateUtils.parseLectioDate("8/1", reference = jan)!!.toLocalDate(),
        )
    }

    @Test
    fun weekday_prefix_breaks_ties_and_explicit_years_win() {
        // 29/2 only exists in leap years; nearest valid candidate is used.
        assertEquals(
            LocalDate.of(2028, 2, 29),
            LectioDateUtils.parseWeekdayPrefixedDate("ti 29/2", reference = LocalDate.of(2028, 1, 10)),
        )
        // Explicit year in the text is never changed.
        assertEquals(
            LocalDate.of(2025, 1, 5),
            LectioDateUtils.parseWeekdayPrefixedDate("5/1-2025", reference = LocalDate.of(2026, 12, 12)),
        )
        // Mid-year: same year.
        assertEquals(
            LocalDate.of(2026, 6, 1),
            LectioDateUtils.parseWeekdayPrefixedDate("ma 1/6", reference = LocalDate.of(2026, 5, 20)),
        )
    }

    @Test
    fun lectio_week_param_is_zero_padded_ascii_regardless_of_locale() {
        val previous = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG"))
            assertEquals("012027", LectioDateUtils.lectioWeekParam(2027, 1))
            assertEquals("532026", LectioDateUtils.lectioWeekParam(2026, 53))
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }

    @Test
    fun parseTimeRange_til_and_dash() {
        val til = LectioDateUtils.parseTimeRange("10/3-2026 08:15 til 09:15")
        assertNotNull(til)
        assertEquals(8, til!!.first.hour)
        assertEquals(9, til.second.hour)

        val dash = LectioDateUtils.parseTimeRange("08:15-09:15")
        assertNotNull(dash)
    }
}
