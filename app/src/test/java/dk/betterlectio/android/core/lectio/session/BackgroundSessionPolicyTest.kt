package dk.betterlectio.android.core.lectio.session

import dk.betterlectio.android.core.lectio.session.BackgroundSessionPolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundSessionPolicyTest {

    private val now = 10_000_000_000L
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour

    private fun decide(
        foreground: Boolean = false,
        verifiedAgo: Long? = 3 * hour,
        rotatedAgo: Long? = 1 * day,
        budgetAgo: Long? = null,
    ) = BackgroundSessionPolicy.decide(
        isForeground = foreground,
        lastVerifiedAtMs = verifiedAgo?.let { now - it },
        lastRotationAtMs = rotatedAgo?.let { now - it },
        lastBudgetAttemptAtMs = budgetAgo?.let { now - it },
        nowMs = now,
    )

    @Test
    fun table() {
        data class Row(val name: String, val expected: Decision, val actual: Decision)
        val rows = listOf(
            Row("foreground, stale", Decision.Allow, decide(foreground = true)),
            Row("foreground, never verified", Decision.Allow, decide(foreground = true, verifiedAgo = null, rotatedAgo = null)),
            Row("background, fresh (10 min)", Decision.Allow, decide(verifiedAgo = 10 * minute)),
            Row("background, fresh at 49 min", Decision.Allow, decide(verifiedAgo = 49 * minute)),
            Row("background, stale at 51 min", Decision.Defer, decide(verifiedAgo = 51 * minute)),
            Row("stale, rotated 4.9 days ago", Decision.Defer, decide(rotatedAgo = (4.9 * day).toLong())),
            Row("stale, rotated 5.1 days ago", Decision.AllowBudgetRotation, decide(rotatedAgo = (5.1 * day).toLong())),
            Row("stale, rotated exactly 5 days ago", Decision.AllowBudgetRotation, decide(rotatedAgo = 5 * day)),
            Row("stale, rotation unknown", Decision.AllowBudgetRotation, decide(rotatedAgo = null)),
            Row("stale, never verified, rotation unknown", Decision.AllowBudgetRotation, decide(verifiedAgo = null, rotatedAgo = null)),
            Row("due, keep-alive tried 19 h ago", Decision.Defer, decide(rotatedAgo = 6 * day, budgetAgo = 19 * hour)),
            Row("due, keep-alive tried 21 h ago", Decision.AllowBudgetRotation, decide(rotatedAgo = 6 * day, budgetAgo = 21 * hour)),
            Row("due, keep-alive tried exactly 20 h ago", Decision.AllowBudgetRotation, decide(rotatedAgo = 6 * day, budgetAgo = 20 * hour)),
            Row("fresh ignores the budget", Decision.Allow, decide(verifiedAgo = 5 * minute, budgetAgo = 1 * hour)),
        )
        rows.forEach { assertEquals(it.name, it.expected, it.actual) }
    }

    @Test
    fun timings_are_the_documented_ones() {
        assertEquals(50 * minute, SessionTimings.STALE_AFTER_MS)
        assertEquals(5 * day, SessionTimings.BUDGET_ROTATION_AFTER_MS)
        assertEquals(20 * hour, SessionTimings.BUDGET_ATTEMPT_GUARD_MS)
        assertEquals(SessionTimings.STALE_AFTER_MS, SessionActivityStore.SESSION_STALE_AFTER_MS)
    }
}
