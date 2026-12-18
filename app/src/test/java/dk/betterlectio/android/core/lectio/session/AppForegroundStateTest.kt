package dk.betterlectio.android.core.lectio.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppForegroundStateTest {

    private var clock = 5_000L
    private val state = AppForegroundState(elapsedRealtime = { clock })

    @Test
    fun unregistered_state_reports_foreground() {
        assertTrue(state.isForeground)
        assertEquals(0, state.foregroundEntriesThisProcess)
    }

    @Test
    fun worker_only_process_is_background() {
        state.startObserving()
        assertFalse(state.isForeground)
        assertEquals(0, state.foregroundEntriesThisProcess)
        assertNull(state.lastForegroundEnteredAt)
        assertNull(state.secondsSinceOpen())
        assertEquals(5_000L, state.processStartedAt)
    }

    @Test
    fun counts_entries_and_ignores_configuration_changes() {
        state.startObserving()
        state.activityCreated(1) // MainActivity.onCreate starts the cold-start probe here
        assertTrue(state.isForeground)
        assertEquals(1, state.foregroundEntriesThisProcess)
        state.activityStarted(1)
        assertEquals(1, state.foregroundEntriesThisProcess)

        // Rotation: stop with isChangingConfigurations, then a new instance.
        state.activityStopped(isChangingConfigurations = true)
        assertTrue(state.isForeground)
        state.activityDestroyed(1)
        state.activityCreated(2)
        state.activityStarted(2)
        assertEquals("a recreate is not a new entry", 1, state.foregroundEntriesThisProcess)

        clock += 60_000
        state.activityStopped(isChangingConfigurations = false)
        assertFalse(state.isForeground)

        clock += 3_600_000
        state.activityStarted(2) // warm resume
        assertEquals(2, state.foregroundEntriesThisProcess)
        assertEquals(clock, state.lastForegroundEnteredAt)
        clock += 7_000
        assertEquals(7L, state.secondsSinceOpen())
    }

    @Test
    fun trampoline_activity_finishing_in_on_create_does_not_stick_in_foreground() {
        state.startObserving()
        state.activityCreated(9)
        state.activityDestroyed(9)
        assertFalse(state.isForeground)
    }
}
