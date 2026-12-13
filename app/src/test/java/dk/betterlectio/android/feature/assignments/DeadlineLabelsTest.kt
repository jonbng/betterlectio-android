package dk.betterlectio.android.feature.assignments

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.util.Locale

class DeadlineLabelsTest {
    private val deadline = LocalDateTime.of(2026, 12, 18, 9, 5) // Friday

    @Test
    fun time_is_zero_padded_24_hour() {
        assertEquals("09:05", DeadlineLabels.time(deadline))
        assertEquals("23:59", DeadlineLabels.time(LocalDateTime.of(2026, 12, 18, 23, 59)))
    }

    @Test
    fun exact_label_in_danish_and_english() {
        assertEquals("fredag 18/12 kl. 09:05", DeadlineLabels.exact(deadline, Locale.forLanguageTag("da-DK")))
        assertEquals("Friday 18/12 09:05", DeadlineLabels.exact(deadline, Locale.ENGLISH))
    }

    @Test
    fun card_label_appends_the_time() {
        assertEquals("I morgen · 09:05", DeadlineLabels.withTime("I morgen", deadline))
    }
}
