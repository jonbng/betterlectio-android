package dk.betterlectio.android.ui.screens.more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Skema's 'Mangler årsag' → Fravær against the Mere tab's "back to the menu" reset. Whatever
 * order the shell runs them in, the request wins and is opened exactly once; later taps on
 * the Mere tab still reset as before.
 */
class MoreRequestsTest {

    /** Simulates the Mere host: the destination the requests and resets leave it on. */
    private class Host(val requests: MoreRequests) {
        var destination = MoreDestination.ROOT
        var opened = 0

        fun consumePending(token: Int) {
            val request = requests.pending ?: return
            if (requests.consume(request, token)) {
                opened++
                destination = MoreDestination.ABSENCE
            }
        }

        fun reset(token: Int) {
            if (token > 0 && requests.shouldReset(token)) destination = MoreDestination.ROOT
        }
    }

    @Test
    fun tabTapsResetOncePerTap() {
        val requests = MoreRequests()
        assertTrue(requests.shouldReset(1))
        // Re-entering Mere with the same token (e.g. back from another tab via a deep link) never resets.
        assertFalse(requests.shouldReset(1))
        assertTrue(requests.shouldReset(2))
    }

    @Test
    fun reEnteringMereForARequestDoesNotUndoIt() {
        val requests = MoreRequests()
        val host = Host(requests)
        host.reset(1) // the student visited Mere earlier
        requests.openAbsence()
        // Shell order: the host takes the request, then MoreScreen's entry effect sees the old token.
        host.consumePending(token = 1)
        host.reset(1)
        assertEquals(MoreDestination.ABSENCE, host.destination)
        assertEquals(1, host.opened)
    }

    @Test
    fun aTapWhileTheRequestIsPendingNeverUndoesIt_resetFirst() {
        val requests = MoreRequests()
        val host = Host(requests)
        requests.openAbsence()
        host.reset(1) // slow phone: the tab tap is handled before the request
        assertEquals(MoreDestination.ROOT, host.destination)
        host.consumePending(token = 1)
        host.reset(1)
        assertEquals(MoreDestination.ABSENCE, host.destination)
    }

    @Test
    fun aTapWhileTheRequestIsPendingNeverUndoesIt_requestFirst() {
        val requests = MoreRequests()
        val host = Host(requests)
        requests.openAbsence()
        host.consumePending(token = 1) // the same frame carries a bumped token
        host.reset(1)
        assertEquals(MoreDestination.ABSENCE, host.destination)
    }

    @Test
    fun aRequestIsTakenExactlyOnce() {
        val requests = MoreRequests()
        val request = requests.openAbsence()
        assertTrue(requests.consume(request, 0))
        assertFalse(requests.consume(request, 0))
        assertNull(requests.pending)
    }

    @Test
    fun aSecondFastTapReplacesTheFirstRequest() {
        val requests = MoreRequests()
        val host = Host(requests)
        val first = requests.openAbsence()
        val second = requests.openAbsence()
        assertTrue(second.id != first.id)
        assertFalse("a replaced request is stale", requests.consume(first, 0))
        host.consumePending(token = 0)
        assertEquals(MoreDestination.ABSENCE, host.destination)
        assertEquals(1, host.opened)
    }

    @Test
    fun theNextTapAfterARequestResetsAgain() {
        val requests = MoreRequests()
        val host = Host(requests)
        requests.openAbsence()
        host.consumePending(token = 3)
        host.reset(3)
        assertEquals(MoreDestination.ABSENCE, host.destination)
        host.reset(4) // the student taps Mere again: back to the menu
        assertEquals(MoreDestination.ROOT, host.destination)
    }
}
