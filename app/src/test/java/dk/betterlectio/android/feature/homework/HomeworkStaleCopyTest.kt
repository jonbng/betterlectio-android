package dk.betterlectio.android.feature.homework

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
import dk.betterlectio.android.core.cache.EntityOfflineStore
import dk.betterlectio.android.core.result.PrefsOnlyContext
import dk.betterlectio.android.feature.supabase.SupabaseConfig
import dk.betterlectio.android.feature.supabase.SupabaseHomeworkService
import dk.betterlectio.android.feature.supabase.SupabaseManager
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
class HomeworkStaleCopyTest {
    private lateinit var h: StaleRepoHarness
    private lateinit var repo: HomeworkRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        h = StaleRepoHarness()
        repo = HomeworkRepository(
            client = h.client,
            cache = h.cache,
            session = h.session,
            supabaseManager = manager,
            supabaseHomework = SupabaseHomeworkService(manager),
            offline = EntityOfflineStore(),
            context = PrefsOnlyContext(),
        )
    }

    @After
    fun tearDown() {
        h.cleanup()
        Dispatchers.resetMain()
    }

    private suspend fun load() = repo.load(forceRefresh = true)

    @Test
    fun `network failure with a saved copy gives it marked offline`() = runTest {
        h.seed("homework_s1")
        h.client.respond = { NETWORK_DOWN }
        assertStale(StaleReason.OFFLINE, load())
    }

    @Test
    fun `503 with a saved copy gives it marked unavailable`() = runTest {
        h.seed("homework_s1")
        h.client.respond = { SERVICE_UNAVAILABLE }
        assertStale(StaleReason.UNAVAILABLE, load())
    }

    @Test
    fun `expired session never shows the saved copy`() = runTest {
        h.seed("homework_s1")
        h.client.respond = { SESSION_EXPIRED }
        assertFailure(AppError.SessionExpired, load())
    }

    @Test
    fun `fresh page is not stale`() = runTest {
        h.seed("homework_s1")
        h.client.respond = { ok() }
        assertFresh(load())
    }

    @Test
    fun `no saved copy keeps the failure`() = runTest {
        h.client.respond = { NETWORK_DOWN }
        assertEquals(NETWORK_DOWN, load())
    }

    private val manager get() = SupabaseManager(SupabaseConfig("", ""))

    private val item = HomeworkItem(id = "h1", note = "Læs s. 1-10", activityTitle = "Dansk", date = null, href = "aktivitet/aktivitetforside2.aspx?absid=1")

    @Test
    fun `detail without a saved page is a failure, not the summary row`() = runTest {
        h.client.respond = { NETWORK_DOWN }
        assertEquals(NETWORK_DOWN, repo.loadDetail(item, forceRefresh = true))
    }

    @Test
    fun `detail with a saved page is stale when Lectio is down`() = runTest {
        h.seed("homework_detail_h1", "<p>Hele lektien</p>")
        h.client.respond = { SERVICE_UNAVAILABLE }
        val result = repo.loadDetail(item, forceRefresh = true)
        assertStale(StaleReason.UNAVAILABLE, result)
        assertEquals("<p>Hele lektien</p>", result.getOrNull()!!.detailHtml)
    }

    @Test
    fun `detail after a logout is a failure even with a saved page`() = runTest {
        h.seed("homework_detail_h1", "<p>Hele lektien</p>")
        h.client.respond = { SESSION_EXPIRED }
        assertFailure(AppError.SessionExpired, repo.loadDetail(item, forceRefresh = true))
    }
}
