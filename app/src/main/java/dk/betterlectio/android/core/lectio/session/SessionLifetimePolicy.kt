package dk.betterlectio.android.core.lectio.session

import kotlin.math.floor

/**
 * When to tell the student that Lectio is about to end their login.
 *
 * Lectio ends every autologin login after roughly 30 days, whatever the app does (18 % of
 * iOS losses, and on iOS the loss hazard climbs to 20-25 % a day on days 27-30). The client
 * cannot prevent it, but it can pick the moment: a heads-up from day 26 lets the student log in
 * again at home instead of being thrown out in the middle of a class.
 *
 * Pure, same rules as iOS `SessionLifetimePolicy.shouldShowBanner`.
 */
object SessionLifetimePolicy {
    private const val HOUR_MS = 60 * 60 * 1000L

    /** First day (age, whole days) the heads-up may show. */
    const val SHOW_FROM_DAYS = 26

    /** From this day the title stops counting days and says "snart". */
    const val SOON_FROM_DAYS = 29

    /** Lectio's absolute cap the day count is measured against (about a month). */
    const val LIFETIME_DAYS = 30

    /** Let the app settle (and the student read the screen they opened) before showing. */
    const val MIN_SECONDS_IN_FOREGROUND = 20L

    /** "Senere" means not again today. */
    const val RESHOW_AFTER_MS = 20 * HOUR_MS

    /**
     * @param sessionAgeDays days since this login was installed; null for logins that predate
     *   the build that records it (the age is unknown, so we never guess).
     * @param lastShownAtMs wall-clock time the heads-up was last shown, null if never.
     * @param secondsSinceOpen seconds since the app came to the foreground, null if unknown.
     */
    fun shouldShow(
        sessionAgeDays: Double?,
        lastShownAtMs: Long?,
        nowMs: Long,
        secondsSinceOpen: Long?,
        isDemo: Boolean,
    ): Boolean {
        if (isDemo) return false
        if (sessionAgeDays == null || sessionAgeDays < SHOW_FROM_DAYS) return false
        if (secondsSinceOpen == null || secondsSinceOpen < MIN_SECONDS_IN_FOREGROUND) return false
        if (lastShownAtMs != null && nowMs - lastShownAtMs in 0 until RESHOW_AFTER_MS) return false
        return true
    }

    /** Session age in days, or null when the login start is unknown. */
    fun ageDays(sessionStartedAtMs: Long?, nowMs: Long): Double? =
        sessionStartedAtMs?.let { (nowMs - it).coerceAtLeast(0L).toDouble() / SessionTimings.DAY_MILLIS }

    /** What the heads-up says for a given age. */
    sealed interface HeadsUp {
        /** Days 26-28: "Lectio logger dig ud om ca. {days} dage". */
        data class DaysLeft(val days: Int) : HeadsUp

        /** Day 29 and later: "Lectio logger dig snart ud". */
        data object Soon : HeadsUp
    }

    fun headsUp(sessionAgeDays: Double): HeadsUp {
        val whole = floor(sessionAgeDays).toInt()
        return if (whole >= SOON_FROM_DAYS) {
            HeadsUp.Soon
        } else {
            HeadsUp.DaysLeft((LIFETIME_DAYS - whole).coerceAtLeast(2))
        }
    }
}
