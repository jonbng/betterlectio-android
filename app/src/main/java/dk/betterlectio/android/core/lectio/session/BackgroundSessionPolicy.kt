package dk.betterlectio.android.core.lectio.session

/**
 * Decides whether a Lectio request for a stored session may go out right now.
 *
 * Forensics (Dec 4-18): 59 % of Android session losses happened with no foreground event in
 * the previous 10 minutes, a median 3.7 h after the last use. In the background the only
 * risky request is the one that finds the ASP.NET session idled out, because it makes Lectio
 * rotate `autologinkeyV2`. So in the background:
 * - a fresh session (Lectio answered within [SessionTimings.STALE_AFTER_MS]) is fine;
 * - a stale one may rotate only as a rare keep-alive (last rotation unknown or at least
 *   [SessionTimings.BUDGET_ROTATION_AFTER_MS] old, and no keep-alive attempt within
 *   [SessionTimings.BUDGET_ATTEMPT_GUARD_MS]), so the key never reaches Lectio's ~7-day expiry;
 * - everything else waits until the student opens the app.
 *
 * Pure: no clocks, no storage. The caller records the keep-alive attempt (with `commit()`)
 * before it sends anything.
 */
object BackgroundSessionPolicy {

    sealed class Decision {
        /** Foreground, or a fresh session in the background. */
        data object Allow : Decision()

        /** Background keep-alive: this request may make Lectio rotate the key. */
        data object AllowBudgetRotation : Decision()

        /** Background on a stale session: do not touch the network. */
        data object Defer : Decision()
    }

    fun decide(
        isForeground: Boolean,
        lastVerifiedAtMs: Long?,
        lastRotationAtMs: Long?,
        lastBudgetAttemptAtMs: Long?,
        nowMs: Long,
    ): Decision {
        if (isForeground) return Decision.Allow
        if (!SessionActivityStore.isLikelyStale(lastVerifiedAtMs, nowMs)) return Decision.Allow
        val rotationDue = lastRotationAtMs == null ||
            nowMs - lastRotationAtMs >= SessionTimings.BUDGET_ROTATION_AFTER_MS
        val budgetFree = lastBudgetAttemptAtMs == null ||
            nowMs - lastBudgetAttemptAtMs >= SessionTimings.BUDGET_ATTEMPT_GUARD_MS
        return if (rotationDue && budgetFree) Decision.AllowBudgetRotation else Decision.Defer
    }
}
