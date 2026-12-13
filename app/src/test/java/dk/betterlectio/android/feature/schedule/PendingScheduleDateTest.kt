package dk.betterlectio.android.feature.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class PendingScheduleDateTest {
    @Test
    fun offered_date_is_consumed_exactly_once() {
        val pending = PendingScheduleDate()
        val date = LocalDate.of(2026, 12, 17)
        pending.offer(date)
        assertEquals(date, pending.pending.value)
        assertEquals(date, pending.consume())
        assertNull(pending.consume())
        assertNull(pending.pending.value)
    }

    @Test
    fun a_newer_tap_replaces_an_unconsumed_one() {
        val pending = PendingScheduleDate()
        pending.offer(LocalDate.of(2026, 12, 15))
        pending.offer(LocalDate.of(2026, 12, 18))
        assertEquals(LocalDate.of(2026, 12, 18), pending.consume())
    }
}
