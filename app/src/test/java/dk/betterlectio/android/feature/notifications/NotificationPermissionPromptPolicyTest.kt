package dk.betterlectio.android.feature.notifications

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPermissionPromptPolicyTest {
    private val now = 1_800_000_000_000L

    private fun show(
        sdk: Int = 34,
        granted: Boolean = false,
        launches: Int = 2,
        snoozedUntil: Long = 0L,
        declines: Int = 0,
    ) = NotificationPermissionPromptPolicy.shouldShow(sdk, granted, launches, snoozedUntil, declines, now)

    @Test
    fun shows_from_the_second_authenticated_launch_on_android_13_plus() {
        assertTrue(show())
        assertFalse(show(launches = 1))
        assertFalse(show(launches = 0))
    }

    @Test
    fun never_below_android_13_or_once_granted() {
        assertFalse(show(sdk = 32))
        assertTrue(show(sdk = 33))
        assertFalse(show(granted = true))
    }

    @Test
    fun not_now_snoozes_for_two_weeks_and_three_noes_end_it() {
        val snoozed = now - 1 + NotificationPermissionPromptPolicy.SNOOZE_MS
        assertFalse(show(snoozedUntil = snoozed))
        assertTrue(show(snoozedUntil = now))
        assertTrue(show(declines = 2))
        assertFalse(show(declines = 3))
        assertTrue(NotificationPermissionPromptPolicy.SNOOZE_MS == 14L * 24 * 60 * 60 * 1000)
    }

    @Test
    fun an_instant_denial_without_rationale_means_the_dialog_was_blocked() {
        assertTrue(NotificationPermissionPromptPolicy.deniedWithoutDialog(shouldShowRationale = false, answeredAfterMs = 80))
        assertFalse(NotificationPermissionPromptPolicy.deniedWithoutDialog(shouldShowRationale = false, answeredAfterMs = 4_000))
        assertFalse(NotificationPermissionPromptPolicy.deniedWithoutDialog(shouldShowRationale = true, answeredAfterMs = 80))
    }
}
