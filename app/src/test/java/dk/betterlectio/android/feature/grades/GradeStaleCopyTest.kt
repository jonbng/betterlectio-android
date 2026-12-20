package dk.betterlectio.android.feature.grades

import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.StaleReason
import dk.betterlectio.android.core.result.StaleRepoHarness
import dk.betterlectio.android.core.result.StaleRepoHarness.Companion.NETWORK_DOWN
import dk.betterlectio.android.core.result.StaleRepoHarness.Companion.SERVICE_UNAVAILABLE
import dk.betterlectio.android.core.result.StaleRepoHarness.Companion.SESSION_EXPIRED
import dk.betterlectio.android.core.result.StaleRepoHarness.Companion.assertFailure
import dk.betterlectio.android.core.result.StaleRepoHarness.Companion.assertFresh
import dk.betterlectio.android.core.result.StaleRepoHarness.Companion.assertStale
import dk.betterlectio.android.core.result.StaleRepoHarness.Companion.ok
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * A saved copy stands in only when Lectio can't be reached (marked stale); a logged-out
 * session never shows it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GradeStaleCopyTest {
    private lateinit var h: StaleRepoHarness
    private lateinit var repo: GradeRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        h = StaleRepoHarness()
        repo = GradeRepository(h.client, h.cache, h.session)
    }

    @After
    fun tearDown() {
        h.cleanup()
        Dispatchers.resetMain()
    }

    private suspend fun load() = repo.load(forceRefresh = true)

    @Test
    fun `network failure with a saved copy gives it marked offline`() = runTest {
        h.seed("grades_s1")
        h.client.respond = { NETWORK_DOWN }
        assertStale(StaleReason.OFFLINE, load())
    }

    @Test
    fun `503 with a saved copy gives it marked unavailable`() = runTest {
        h.seed("grades_s1")
        h.client.respond = { SERVICE_UNAVAILABLE }
        assertStale(StaleReason.UNAVAILABLE, load())
    }

    @Test
    fun `expired session never shows the saved copy`() = runTest {
        h.seed("grades_s1")
        h.client.respond = { SESSION_EXPIRED }
        assertFailure(AppError.SessionExpired, load())
    }

    @Test
    fun `fresh page is not stale`() = runTest {
        h.seed("grades_s1")
        h.client.respond = { ok() }
        assertFresh(load())
    }

    @Test
    fun `no saved copy keeps the failure`() = runTest {
        h.client.respond = { NETWORK_DOWN }
        assertEquals(NETWORK_DOWN, load())
    }

    @Test
    fun `expired session on a later path still never shows the saved copy`() = runTest {
        h.seed("grades_s1")
        var calls = 0
        h.client.respond = { if (calls++ == 0) SERVICE_UNAVAILABLE else SESSION_EXPIRED }
        assertFailure(AppError.SessionExpired, load())
    }
}
