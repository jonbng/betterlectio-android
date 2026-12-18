package dk.betterlectio.android.feature.forside

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class OverviewStateTest {

    @Test
    fun collapse_lasts_for_the_rest_of_the_day_only() {
        val day = LocalDate.of(2026, 12, 18)
        assertTrue(OverviewPrefs.isCollapsedOn("2026-12-18", day))
        assertFalse(OverviewPrefs.isCollapsedOn("2026-12-18", day.plusDays(1)))
        assertFalse(OverviewPrefs.isCollapsedOn(null, day))
    }

    @Test
    fun pending_target_is_taken_only_by_its_owner_and_only_once() {
        val pending = PendingOverviewTarget()
        pending.offer(NeedsYouRanking.Target.Assignment("42"))

        assertNull(pending.consumeIf { it as? NeedsYouRanking.Target.Homework })
        assertEquals(NeedsYouRanking.Target.Assignment("42"), pending.pending.value)

        assertEquals(
            NeedsYouRanking.Target.Assignment("42"),
            pending.consumeIf { it as? NeedsYouRanking.Target.Assignment },
        )
        assertNull(pending.pending.value)
        assertNull(pending.consumeIf { it as? NeedsYouRanking.Target.Assignment })
    }

    @Test
    fun demo_forside_has_dated_announcements_and_no_real_links() {
        val page = DemoForside.page(LocalDate.of(2026, 12, 18))
        assertTrue(page.announcements.size > 3)
        assertEquals("Fredag den 18.12.26", page.announcements.first().dateLabel)
        assertTrue(page.announcements.all { it.links.isEmpty() })
    }
}
