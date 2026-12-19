package dk.betterlectio.android.core.lectio.session

import dk.betterlectio.android.core.lectio.session.SessionLifetimePolicy.HeadsUp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionLifetimePolicyTest {
    private val now = 1_800_000_000_000L
    private val hour = 60 * 60 * 1000L

    private fun show(
        ageDays: Double? = 26.0,
        lastShownAtMs: Long? = null,
        secondsSinceOpen: Long? = 30,
        isDemo: Boolean = false,
    ) = SessionLifetimePolicy.shouldShow(
        sessionAgeDays = ageDays,
        lastShownAtMs = lastShownAtMs,
        nowMs = now,
        secondsSinceOpen = secondsSinceOpen,
        isDemo = isDemo,
    )

    @Test fun day_25_does_not_show() = assertFalse(show(ageDays = 25.9))

    @Test fun day_26_shows() = assertTrue(show(ageDays = 26.0))

    @Test fun shown_3_hours_ago_does_not_show() = assertFalse(show(lastShownAtMs = now - 3 * hour))

    @Test fun shown_more_than_20_hours_ago_shows_again() = assertTrue(show(lastShownAtMs = now - 21 * hour))

    @Test fun nineteen_seconds_after_open_does_not_show() = assertFalse(show(secondsSinceOpen = 19))

    @Test fun twenty_seconds_after_open_shows() = assertTrue(show(secondsSinceOpen = 20))

    @Test fun foreground_time_unknown_does_not_show() = assertFalse(show(secondsSinceOpen = null))

    @Test fun unknown_age_does_not_show() = assertFalse(show(ageDays = null))

    @Test fun demo_does_not_show() = assertFalse(show(isDemo = true))

    @Test fun age_from_start_time() {
        assertNull(SessionLifetimePolicy.ageDays(null, now))
        assertEquals(26.5, SessionLifetimePolicy.ageDays(now - (26.5 * 24 * hour).toLong(), now)!!, 1e-9)
        // A start time in the future (clock change) counts as a fresh login, not a negative age.
        assertEquals(0.0, SessionLifetimePolicy.ageDays(now + hour, now)!!, 0.0)
    }

    @Test fun heads_up_counts_days_until_day_29_then_says_soon() {
        assertEquals(HeadsUp.DaysLeft(4), SessionLifetimePolicy.headsUp(26.0))
        assertEquals(HeadsUp.DaysLeft(3), SessionLifetimePolicy.headsUp(27.9))
        assertEquals(HeadsUp.DaysLeft(2), SessionLifetimePolicy.headsUp(28.5))
        assertEquals(HeadsUp.Soon, SessionLifetimePolicy.headsUp(29.0))
        assertEquals(HeadsUp.Soon, SessionLifetimePolicy.headsUp(34.0))
    }
}
