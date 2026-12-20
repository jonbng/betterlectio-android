package dk.betterlectio.android.core.result

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

class StaleReasonTest {
    @Test
    fun `offline and plain IO failures are offline`() {
        assertEquals(StaleReason.OFFLINE, Stale.reasonFor(AppError.Offline))
        assertEquals(StaleReason.OFFLINE, Stale.reasonFor(AppError.Network("reset", IOException("reset"))))
    }

    @Test
    fun `5xx and timeouts mean Lectio is not answering`() {
        assertEquals(StaleReason.UNAVAILABLE, Stale.reasonFor(AppError.Network("HTTP 503")))
        assertEquals(StaleReason.UNAVAILABLE, Stale.reasonFor(AppError.Network("HTTP 500")))
        assertEquals(StaleReason.UNAVAILABLE, Stale.reasonFor(AppError.Network("timeout", SocketTimeoutException("timeout"))))
    }

    @Test
    fun `logged out, robot, parse and 4xx never show the cache`() {
        assertNull(Stale.reasonFor(AppError.SessionExpired))
        assertNull(Stale.reasonFor(AppError.Unauthorized))
        assertNull(Stale.reasonFor(AppError.RobotDetection))
        assertNull(Stale.reasonFor(AppError.Parsing("x")))
        assertNull(Stale.reasonFor(AppError.Network("HTTP 404")))
        assertNull(Stale.reasonFor(AppError.WriteOutcomeUnknown("timeout")))
    }

    @Test
    fun `map keeps the stale marker`() {
        val stale = Stale(1L, StaleReason.OFFLINE)
        assertEquals(stale, AppResult.Success(2, stale).map { it * 2 }.staleOrNull)
    }

    @Test
    fun `a saved copy that no longer parses keeps the failure`() {
        val failure = AppResult.Failure(AppError.Offline)
        assertEquals(failure, failure.orStaleCopy<Int>(5L) { error("broken") })
        assertEquals(failure, failure.orStaleCopy<Int>(null) { 1 })
    }
}
