package dk.betterlectio.android.ui.screens.messages

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale

class ThreadListTimeTest {
    private val da = Locale.forLanguageTag("da-DK")
    private val today = LocalDate.of(2026, 12, 18)

    private fun label(value: LocalDateTime) = formatThreadListTime(value, today, da, "i går")

    @Test
    fun today_shows_the_clock() {
        assertEquals("08:05", label(LocalDateTime.of(2026, 12, 18, 8, 5)))
        assertEquals("23:59", label(LocalDateTime.of(2026, 12, 18, 23, 59)))
    }

    @Test
    fun yesterday_says_i_gaar() {
        assertEquals("i går", label(LocalDateTime.of(2026, 12, 17, 0, 1)))
    }

    @Test
    fun older_shows_day_and_month() {
        assertEquals("16. dec.", label(LocalDateTime.of(2026, 12, 16, 12, 0)))
        assertEquals("3. jan.", label(LocalDateTime.of(2026, 1, 3, 12, 0)))
    }

    @Test
    fun yesterday_across_a_month_boundary() {
        val firstOfMonth = LocalDate.of(2027, 1, 1)
        assertEquals("i går", formatThreadListTime(LocalDateTime.of(2026, 12, 31, 22, 0), firstOfMonth, da, "i går"))
    }
}
