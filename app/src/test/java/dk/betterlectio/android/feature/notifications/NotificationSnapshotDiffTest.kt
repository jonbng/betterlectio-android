package dk.betterlectio.android.feature.notifications

import dk.betterlectio.android.feature.notifications.NotificationSnapshotDiff.BaselineReason
import dk.betterlectio.android.feature.notifications.NotificationSnapshotDiff.Snapshot
import dk.betterlectio.android.feature.notifications.NotificationSnapshotDiff.Transition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class NotificationSnapshotDiffTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L
    private val hour = 60 * minute
    private val scope = "year=2026"

    private fun snapshot(states: Map<String, String>, ageMs: Long, scope: String = this.scope) =
        Snapshot(states, takenAtMs = now - ageMs, scope = scope)

    @Test
    fun first_run_is_a_silent_baseline() {
        val current = mapOf("1" to "CANCELLED", "2" to "CHANGED")
        assertEquals(BaselineReason.FIRST_RUN, NotificationSnapshotDiff.baselineReason(null, scope, now))
        assertTrue(NotificationSnapshotDiff.transitions(null, current, scope, now).isEmpty())
        assertTrue(NotificationSnapshotDiff.addedIds(null, current.keys, scope, now).isEmpty())
    }

    @Test
    fun normal_transition_between_two_close_runs_is_reported() {
        val previous = snapshot(mapOf("1" to "NORMAL", "2" to "NORMAL"), ageMs = 15 * minute)
        val current = mapOf("1" to "CANCELLED", "2" to "NORMAL")
        assertNull(NotificationSnapshotDiff.baselineReason(previous, scope, now))
        assertEquals(
            listOf(Transition("1", "NORMAL", "CANCELLED")),
            NotificationSnapshotDiff.transitions(previous, current, scope, now),
        )
    }

    @Test
    fun repeated_transitions_are_reported_each_time() {
        val cancelled = snapshot(mapOf("1" to "CANCELLED"), ageMs = 15 * minute)
        val restored = snapshot(mapOf("1" to "NORMAL"), ageMs = 15 * minute)
        assertEquals(
            listOf(Transition("1", "CANCELLED", "NORMAL")),
            NotificationSnapshotDiff.transitions(cancelled, mapOf("1" to "NORMAL"), scope, now),
        )
        assertEquals(
            listOf(Transition("1", "NORMAL", "CANCELLED")),
            NotificationSnapshotDiff.transitions(restored, mapOf("1" to "CANCELLED"), scope, now),
        )
    }

    @Test
    fun ids_seen_for_the_first_time_are_never_a_transition() {
        val previous = snapshot(mapOf("1" to "NORMAL"), ageMs = 15 * minute)
        val current = mapOf("1" to "NORMAL", "2" to "CANCELLED", "3" to "Afleveret")
        assertTrue(NotificationSnapshotDiff.transitions(previous, current, scope, now).isEmpty())
        assertEquals(setOf("2", "3"), NotificationSnapshotDiff.addedIds(previous, current.keys, scope, now))
    }

    @Test
    fun after_a_gap_nothing_is_reported_even_if_everything_changed() {
        // 5972d861: the background session died for days; the first good run must stay quiet.
        val previous = snapshot((1..40).associate { "$it" to "Venter" }, ageMs = 3 * 24 * hour)
        val current = (1..40).associate { "$it" to "Afleveret" } + ("new" to "Venter")
        assertEquals(BaselineReason.GAP, NotificationSnapshotDiff.baselineReason(previous, scope, now))
        assertTrue(NotificationSnapshotDiff.transitions(previous, current, scope, now).isEmpty())
        assertTrue(NotificationSnapshotDiff.addedIds(previous, current.keys, scope, now).isEmpty())
    }

    @Test
    fun the_gap_limit_is_twelve_hours() {
        val states = mapOf("1" to "NORMAL")
        val justInside = snapshot(states, ageMs = 12 * hour)
        val justOutside = snapshot(states, ageMs = 12 * hour + 1)
        assertEquals(1, NotificationSnapshotDiff.transitions(justInside, mapOf("1" to "CANCELLED"), scope, now).size)
        assertTrue(NotificationSnapshotDiff.transitions(justOutside, mapOf("1" to "CANCELLED"), scope, now).isEmpty())
    }

    @Test
    fun a_scope_change_re_baselines_silently() {
        // "Vis kun aktuelle" was switched off on Lectio: old hand-ins reappear with other statuses.
        val previous = snapshot(mapOf("1" to "Venter"), ageMs = 15 * minute, scope = "year=2026;current=1")
        val current = mapOf("1" to "Afleveret", "2" to "Afleveret")
        val newScope = "year=2026;current=0"
        assertEquals(
            BaselineReason.SCOPE_CHANGED,
            NotificationSnapshotDiff.baselineReason(previous, newScope, now),
        )
        assertTrue(NotificationSnapshotDiff.transitions(previous, current, newScope, now).isEmpty())
        assertTrue(NotificationSnapshotDiff.addedIds(previous, current.keys, newScope, now).isEmpty())
    }

    @Test
    fun a_clock_that_went_backwards_re_baselines() {
        val previous = Snapshot(mapOf("1" to "NORMAL"), takenAtMs = now + hour, scope = scope)
        assertEquals(BaselineReason.CLOCK_SKEW, NotificationSnapshotDiff.baselineReason(previous, scope, now))
        assertTrue(NotificationSnapshotDiff.transitions(previous, mapOf("1" to "CANCELLED"), scope, now).isEmpty())
    }

    @Test
    fun relevance_window_is_48_hours_either_side() {
        val t = LocalDateTime.of(2026, 12, 14, 10, 0)
        assertTrue(NotificationSnapshotDiff.isWithinRelevanceWindow(t.plusHours(48), t))
        assertTrue(NotificationSnapshotDiff.isWithinRelevanceWindow(t.minusHours(48), t))
        assertFalse(NotificationSnapshotDiff.isWithinRelevanceWindow(t.plusHours(49), t))
        assertFalse(NotificationSnapshotDiff.isWithinRelevanceWindow(t.minusDays(21), t))
    }

    @Test
    fun states_survive_the_preferences_round_trip() {
        val states = mapOf("1" to "NORMAL", "ABS 2" to "Ikke afleveret", "3" to "", "x:y" to "2026-12-15")
        assertEquals(states, NotificationSnapshotDiff.decodeStates(NotificationSnapshotDiff.encodeStates(states)))
        // Junk from an older format is dropped, never crashes.
        assertEquals(emptyMap<String, String>(), NotificationSnapshotDiff.decodeStates(setOf("event:1:CANCELLED")))
    }

    @Test
    fun notification_ids_are_stable_and_non_negative() {
        val id = NotificationSnapshotDiff.notificationId("event:1")
        assertEquals(id, NotificationSnapshotDiff.notificationId("event:1"))
        assertTrue(id >= 0)
    }
}
