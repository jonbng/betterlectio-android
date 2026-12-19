package dk.betterlectio.android.feature.notifications

import java.time.Duration
import java.time.LocalDateTime

/**
 * Pure snapshot diff for the background notification poll (feedback 5972d861).
 *
 * The worker keeps one snapshot per category: every item's id with a small state (a lesson's
 * status, an assignment's status, the date of a homework entry) plus when and under which list
 * scope it was taken. A notification is only ever about something that changed *between two
 * runs that can be compared*:
 *
 * - A missing snapshot (first run, new install, category just switched on) is a baseline.
 * - A snapshot older than [MAX_GAP] is a baseline too. After a gap (the session died in the
 *   background, the phone was off, the poll was throttled) we cannot tell a change from this
 *   morning from one three weeks ago, so we stay quiet instead of posting weeks-old news.
 * - A changed list scope (another school year selected in Lectio, "Vis kun aktuelle" switched,
 *   another hold filter) is a baseline: the list changed, the items did not.
 * - A clock that went backwards is a baseline (we cannot trust the snapshot's age).
 *
 * Status changes only count for ids that were already in the previous snapshot. An id that
 * shows up for the first time is never announced as a "change"; it is just recorded.
 */
object NotificationSnapshotDiff {
    /** Older snapshots are not compared: everything in them could be old news. */
    val MAX_GAP: Duration = Duration.ofHours(12)

    /** Assignment changes only matter around their deadline. */
    val RELEVANCE_WINDOW: Duration = Duration.ofHours(48)

    data class Snapshot(
        /** Item id → state (for example a lesson's status name). */
        val states: Map<String, String>,
        val takenAtMs: Long,
        /** Fingerprint of the list scope the snapshot was taken under. */
        val scope: String,
    )

    enum class BaselineReason { FIRST_RUN, GAP, SCOPE_CHANGED, CLOCK_SKEW }

    data class Transition(val id: String, val from: String, val to: String)

    /** Why [previous] cannot be compared with a list taken now under [scope]; null when it can. */
    fun baselineReason(previous: Snapshot?, scope: String, nowMs: Long): BaselineReason? = when {
        previous == null -> BaselineReason.FIRST_RUN
        nowMs < previous.takenAtMs -> BaselineReason.CLOCK_SKEW
        nowMs - previous.takenAtMs > MAX_GAP.toMillis() -> BaselineReason.GAP
        previous.scope != scope -> BaselineReason.SCOPE_CHANGED
        else -> null
    }

    /** State changes of ids present in both lists; empty when the lists cannot be compared. */
    fun transitions(
        previous: Snapshot?,
        current: Map<String, String>,
        scope: String,
        nowMs: Long,
    ): List<Transition> {
        if (previous == null || baselineReason(previous, scope, nowMs) != null) return emptyList()
        return current.mapNotNull { (id, state) ->
            val before = previous.states[id] ?: return@mapNotNull null
            if (before == state) null else Transition(id, before, state)
        }
    }

    /** Ids that are new since [previous]; empty when the lists cannot be compared. */
    fun addedIds(
        previous: Snapshot?,
        current: Set<String>,
        scope: String,
        nowMs: Long,
    ): Set<String> {
        if (previous == null || baselineReason(previous, scope, nowMs) != null) return emptySet()
        return current - previous.states.keys
    }

    /** Whether [moment] (a deadline) lies within [RELEVANCE_WINDOW] before or after [now]. */
    fun isWithinRelevanceWindow(moment: LocalDateTime, now: LocalDateTime): Boolean =
        Duration.between(now, moment).abs() <= RELEVANCE_WINDOW

    // ── Persistence encoding (SharedPreferences string sets) ────────────────

    private const val SEP = '\u001F'

    fun encodeStates(states: Map<String, String>): Set<String> =
        states.mapTo(mutableSetOf()) { (id, state) -> "$id$SEP$state" }

    fun decodeStates(raw: Set<String>): Map<String, String> = raw.mapNotNull { entry ->
        val i = entry.indexOf(SEP)
        if (i <= 0) null else entry.substring(0, i) to entry.substring(i + 1)
    }.toMap()

    /** Stable across worker runs so one logical item updates its own notification. */
    fun notificationId(key: String): Int = key.hashCode() and Int.MAX_VALUE
}
