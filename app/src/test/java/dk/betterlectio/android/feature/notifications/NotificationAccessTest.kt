package dk.betterlectio.android.feature.notifications

import dk.betterlectio.android.feature.notifications.NotificationAccess.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationAccessTest {

    private fun decide(
        sdk: Int = 34,
        enabled: Boolean = false,
        granted: Boolean = false,
        rationale: Boolean = false,
        systemDenials: Int = 0,
    ) = NotificationAccess.decide(sdk, enabled, granted, rationale, systemDenials)

    @Test
    fun nothing_to_do_once_notifications_get_through() {
        assertEquals(Action.NONE, decide(enabled = true, granted = true))
        assertEquals(Action.NONE, decide(sdk = 30, enabled = true, granted = true))
        // Even with a stale denial count, enabled wins.
        assertEquals(Action.NONE, decide(enabled = true, granted = true, systemDenials = 2))
    }

    @Test
    fun asks_android_when_it_has_never_answered_no() {
        assertEquals(Action.REQUEST_PERMISSION, decide())
        assertEquals(Action.REQUEST_PERMISSION, decide(sdk = 33))
    }

    @Test
    fun asks_again_after_the_first_no_while_android_offers_a_rationale() {
        assertEquals(Action.REQUEST_PERMISSION, decide(rationale = true, systemDenials = 1))
        // A rationale means the dialog still shows, whatever the local count says.
        assertEquals(Action.REQUEST_PERMISSION, decide(rationale = true, systemDenials = 5))
    }

    @Test
    fun opens_settings_once_android_stops_showing_its_dialog() {
        assertEquals(Action.OPEN_SETTINGS, decide(rationale = false, systemDenials = 1))
        assertEquals(Action.OPEN_SETTINGS, decide(rationale = false, systemDenials = 2))
    }

    @Test
    fun opens_settings_below_android_13_where_there_is_no_dialog() {
        assertEquals(Action.OPEN_SETTINGS, decide(sdk = 32))
        assertEquals(Action.OPEN_SETTINGS, decide(sdk = 29, granted = true))
        assertEquals(Action.OPEN_SETTINGS, decide(sdk = 32, rationale = true))
    }

    @Test
    fun opens_settings_when_permission_is_granted_but_the_app_is_switched_off() {
        assertEquals(Action.OPEN_SETTINGS, decide(granted = true))
        assertEquals(Action.OPEN_SETTINGS, decide(granted = true, rationale = true))
    }

    @Test
    fun channel_block_only_counts_while_notifications_are_on_overall() {
        val blocked = setOf(NotificationAccess.CHANNEL_REMINDERS)
        val on = NotificationAccess.State(enabled = true, blockedChannels = blocked)
        assertTrue(on.channelBlocked(NotificationAccess.CHANNEL_REMINDERS))
        assertFalse(on.channelBlocked(NotificationAccess.CHANNEL_UPDATES))
        assertFalse(on.channelBlocked(NotificationAccess.CHANNEL_LIVE_LESSON))

        // The phone-wide banner covers it; no per-switch line on top.
        val off = NotificationAccess.State(enabled = false, blockedChannels = blocked)
        assertFalse(off.channelBlocked(NotificationAccess.CHANNEL_REMINDERS))
    }

    @Test
    fun channels_match_the_ones_the_app_posts_on() {
        assertEquals("betterlectio", NotificationAccess.CHANNEL_UPDATES)
        assertEquals("betterlectio_reminders", NotificationAccess.CHANNEL_REMINDERS)
        assertEquals("live_lesson", NotificationAccess.CHANNEL_LIVE_LESSON)
    }
}
