package dk.betterlectio.android.feature.absence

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
class AbsenceStaleCopyTest {
    private lateinit var h: StaleRepoHarness
    private lateinit var repo: AbsenceRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        h = StaleRepoHarness()
        repo = AbsenceRepository(h.client, h.cache, h.session, DemoAbsenceState())
    }

    @After
    fun tearDown() {
        h.cleanup()
        Dispatchers.resetMain()
    }

    private suspend fun load() = repo.loadOverview(forceRefresh = true)

    @Test
    fun `network failure with a saved copy gives it marked offline`() = runTest {
        h.seed("absence_s1")
        h.client.respond = { NETWORK_DOWN }
        assertStale(StaleReason.OFFLINE, load())
    }

    @Test
    fun `503 with a saved copy gives it marked unavailable`() = runTest {
        h.seed("absence_s1")
        h.client.respond = { SERVICE_UNAVAILABLE }
        assertStale(StaleReason.UNAVAILABLE, load())
    }

    @Test
    fun `expired session never shows the saved copy`() = runTest {
        h.seed("absence_s1")
        h.client.respond = { SESSION_EXPIRED }
        assertFailure(AppError.SessionExpired, load())
    }

    @Test
    fun `fresh page is not stale`() = runTest {
        h.seed("absence_s1")
        h.client.respond = { ok() }
        assertFresh(load())
    }

    @Test
    fun `no saved copy keeps the failure`() = runTest {
        h.client.respond = { NETWORK_DOWN }
        assertEquals(NETWORK_DOWN, load())
    }

    @Test
    fun `normal cache-first read is not stale`() = runTest {
        h.seed("absence_s1")
        assertFresh(repo.loadOverview(forceRefresh = false))
        assertEquals(emptyList<String>(), h.client.gets)
    }

    @Test
    fun `saved registrations come back with the saved overview`() = runTest {
        h.seed("absence_s1")
        h.seed("absence_s1_registrations", REGISTRATIONS_PAGE)
        h.client.respond = { NETWORK_DOWN }
        val result = repo.loadOverview(forceRefresh = true)
        assertStale(StaleReason.OFFLINE, result)
        assertEquals(listOf("7788"), result.getOrNull()!!.registrations.map { it.id })
    }

    private companion object {
        val REGISTRATIONS_PAGE = """
            <table id="s_m_Content_Content_FatabAbsenceFravaerGV">
              <tr><th>Uge</th><th>Aktivitet</th><th>%</th><th>Type</th><th>Reg</th><th>Bem</th><th>Årsag</th><th>Edit</th></tr>
              <tr>
                <td>11</td>
                <td><a class="s2skemabrik" href="?absid=9">fr 10/10 1. modul - 1g4 da • Ka • 24</a></td>
                <td>100%</td>
                <td>Fravær</td>
                <td>01/07-2026 10:00</td>
                <td></td>
                <td>Sygdom</td>
                <td><a href="fravaer_aarsag.aspx?id=7788&amp;atype=aa">ret</a></td>
              </tr>
            </table>
        """.trimIndent()
    }
}
