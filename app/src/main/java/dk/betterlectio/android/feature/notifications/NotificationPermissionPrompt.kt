package dk.betterlectio.android.feature.notifications

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * When the "Få besked, når en time bliver aflyst eller flyttet" card may show (pure).
 *
 * Never below Android 13 (no runtime permission there), never once granted, never on the
 * first authenticated launch, never while snoozed by "Ikke nu", and never again after the
 * student has said no [MAX_DECLINES] times.
 */
object NotificationPermissionPromptPolicy {
    const val MIN_SDK = 33
    const val MIN_AUTHENTICATED_LAUNCHES = 2
    const val SNOOZE_DAYS = 14L
    const val MAX_DECLINES = 3
    const val SNOOZE_MS = SNOOZE_DAYS * 24L * 60L * 60L * 1000L

    fun shouldShow(
        sdkInt: Int,
        granted: Boolean,
        authenticatedLaunches: Int,
        snoozedUntilMs: Long,
        declines: Int,
        nowMs: Long,
    ): Boolean = sdkInt >= MIN_SDK &&
        !granted &&
        authenticatedLaunches >= MIN_AUTHENTICATED_LAUNCHES &&
        declines < MAX_DECLINES &&
        nowMs >= snoozedUntilMs

    /**
     * After a denied request: the system showed no dialog at all (the student blocked it
     * earlier, so Android answers at once) when the answer came back this fast and Android
     * offers no rationale. Then only the app's notification settings can turn it on.
     */
    fun deniedWithoutDialog(shouldShowRationale: Boolean, answeredAfterMs: Long): Boolean =
        !shouldShowRationale && answeredAfterMs in 0 until INSTANT_ANSWER_MS

    private const val INSTANT_ANSWER_MS = 600L
}

/** Local-only state for the permission card (launch count, snooze, declines). */
@Singleton
class NotificationPermissionPromptStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Counts one authenticated launch per process; returns the total. */
    fun recordAuthenticatedLaunch(): Int {
        val current = prefs.getInt(KEY_LAUNCHES, 0)
        if (!launchRecordedThisProcess.compareAndSet(false, true)) return current
        val next = current + 1
        prefs.edit { putInt(KEY_LAUNCHES, next) }
        return next
    }

    fun authenticatedLaunches(): Int = prefs.getInt(KEY_LAUNCHES, 0)

    fun snoozedUntilMs(): Long = prefs.getLong(KEY_SNOOZED_UNTIL, 0L)

    fun declines(): Int = prefs.getInt(KEY_DECLINES, 0)

    /** "Ikke nu", or a "no" in the system dialog: away for [NotificationPermissionPromptPolicy.SNOOZE_DAYS]. */
    fun recordDecline(nowMs: Long = System.currentTimeMillis()) {
        prefs.edit {
            putInt(KEY_DECLINES, declines() + 1)
            putLong(KEY_SNOOZED_UNTIL, nowMs + NotificationPermissionPromptPolicy.SNOOZE_MS)
        }
    }

    /** Times the system dialog (or Android, without showing it) answered "no". */
    fun systemDenials(): Int = prefs.getInt(KEY_SYSTEM_DENIALS, 0)

    fun recordSystemDenial() {
        prefs.edit { putInt(KEY_SYSTEM_DENIALS, systemDenials() + 1) }
    }

    private companion object {
        const val PREFS = "bl_notif_permission_prompt"
        const val KEY_LAUNCHES = "authenticated_launches"
        const val KEY_SNOOZED_UNTIL = "snoozed_until_ms"
        const val KEY_DECLINES = "declines"
        const val KEY_SYSTEM_DENIALS = "system_denials"

        /** Process-wide: an activity recreate is not another launch. */
        val launchRecordedThisProcess = AtomicBoolean(false)
    }
}
