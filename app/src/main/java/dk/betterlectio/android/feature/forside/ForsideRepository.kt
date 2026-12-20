package dk.betterlectio.android.feature.forside

import dk.betterlectio.android.core.cache.CacheFreshness
import dk.betterlectio.android.core.cache.SimpleCache
import dk.betterlectio.android.core.lectio.LectioClient
import dk.betterlectio.android.core.lectio.model.FetchPriority
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.radar.ParserRadar
import dk.betterlectio.android.core.radar.RadarInputs
import dk.betterlectio.android.core.radar.RadarLayout
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.core.result.orStaleCopy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton

/** A parsed forside plus when it was fetched (epoch ms; 0 for demo). */
data class ForsideSnapshot(
    val page: ForsidePage,
    val fetchedAtMs: Long,
)

/**
 * Lectio forside.aspx for the Skema 'I dag' header.
 *
 * One GET, at [FetchPriority.Opportunistic] so it always queues behind the schedule and
 * anything the student is waiting for, and at most every [MAX_AGE] (30 min). Reads never
 * write to Lectio. The last page is kept on disk so the header works offline.
 *
 * Each fresh page goes through the change radar (page contract `forside_*` and the Aktuelt
 * was-non-empty guard, see [RadarInputs.forside]). When a fresh page clearly lost content
 * Lectio shows, the earlier page is kept (see [ForsideRefreshPolicy]) and the caller gets a
 * failure, so the header shows the last good list with its "couldn't update" note instead
 * of an empty Aktuelt.
 */
@Singleton
class ForsideRepository @Inject constructor(
    private val client: LectioClient,
    private val cache: SimpleCache,
    private val session: SessionController,
) {
    private val fetchLock = Mutex()

    @Volatile
    private var memo: Pair<String, ForsideSnapshot>? = null

    /** cache key → when a fresh page was last refused as broken (epoch ms). */
    @Volatile
    private var refusedAt: Pair<String, Long>? = null

    private fun cacheKey(studentId: String) = "forside_$studentId"

    /** The last page we have, whatever its age, without touching the network. */
    fun cached(): ForsideSnapshot? {
        val student = session.currentStudent ?: return null
        if (student.isDemo) return ForsideSnapshot(DemoForside.page(), 0L)
        val key = cacheKey(student.studentId)
        val value = cache.getWithMeta(key) ?: return null
        memo?.let { (memoKey, snap) ->
            if (memoKey == key && snap.fetchedAtMs == value.updatedAtMs) return snap
        }
        val page = try {
            ForsideParser.parse(value.value)
        } catch (e: Exception) {
            // Never let an old cached page break Skema.
            return null
        }
        val snap = ForsideSnapshot(page, value.updatedAtMs)
        memo = key to snap
        return snap
    }

    fun freshness(): CacheFreshness {
        val student = session.currentStudent ?: return CacheFreshness.MISSING
        if (student.isDemo) return CacheFreshness.FRESH
        return cache.freshness(cacheKey(student.studentId), MAX_AGE)
    }

    /**
     * Fetch forside.aspx when the cached copy is older than 30 min (or [force]).
     * When Lectio can't be reached (offline, timeout, 5xx) the saved page comes back marked
     * stale; other failures (logged out, a refused broken page) stay failures and leave the
     * cached copy in place.
     */
    suspend fun refreshIfStale(force: Boolean = false): AppResult<ForsideSnapshot> {
        val student = session.currentStudent ?: return AppResult.Failure(AppError.Unauthorized)
        if (student.isDemo) return AppResult.Success(ForsideSnapshot(DemoForside.page(), 0L))
        val key = cacheKey(student.studentId)
        return fetchLock.withLock {
            // Another caller may have refreshed while we waited for the lock.
            if (!force && freshness() == CacheFreshness.FRESH) {
                cached()?.let { return@withLock AppResult.Success(it) }
            }
            // A broken page was refused recently: don't ask Lectio again before MAX_AGE.
            refusedAt?.let { (refusedKey, at) ->
                if (!force && refusedKey == key && System.currentTimeMillis() - at in 0 until MAX_AGE.toMillis()) {
                    return@withLock AppResult.Failure(BROKEN_PAGE)
                }
            }
            when (val res = client.get("forside.aspx", priority = FetchPriority.Opportunistic)) {
                // Lectio unreachable: the saved page, marked stale. Logged out: the failure.
                is AppResult.Failure -> res.orStaleCopy(cache.getWithMeta(key)?.updatedAtMs) { cached() }
                is AppResult.Success -> withContext(Dispatchers.Default) {
                    val html = res.data.body
                    val previous = cached()
                    val parsed = ParserRadar.parse(
                        RadarLayout.FORSIDE,
                        html,
                        student,
                        input = { page: ForsidePage -> RadarInputs.forside(page, previous?.page?.announcements?.size) },
                        judge = false,
                    ) { ForsideParser.parse(it) }
                    val page = when (parsed) {
                        is AppResult.Failure -> return@withContext parsed
                        is AppResult.Success -> parsed.data
                    }
                    val verdict = ParserRadar.judge(
                        html,
                        student,
                        RadarInputs.forside(page, previous?.page?.announcements?.size),
                    )
                    val now = System.currentTimeMillis()
                    if (ForsideRefreshPolicy.keepPrevious(verdict.missesContent, previous?.fetchedAtMs, now)) {
                        refusedAt = key to now
                        return@withContext AppResult.Failure(BROKEN_PAGE)
                    }
                    refusedAt = null
                    cache.put(key, html)
                    AppResult.Success(cached() ?: ForsideSnapshot(page, now))
                }
            }
        }
    }

    companion object {
        val MAX_AGE: Duration = Duration.ofMinutes(30)

        private val BROKEN_PAGE = AppError.Parsing("Kunne ikke læse forsiden fra Lectio")
    }
}

/** When a fresh forside that looks broken may be refused in favour of the page we have. */
object ForsideRefreshPolicy {
    /** Keep an earlier good page at most this long; after that a broken page is the new normal. */
    val KEEP_PREVIOUS_MAX: Duration = Duration.ofDays(3)

    /**
     * True when the fresh page clearly misses content Lectio shows ([missesContent]) and the
     * page we have is younger than [KEEP_PREVIOUS_MAX]. With no earlier page, the fresh one is
     * still better than nothing.
     */
    fun keepPrevious(missesContent: Boolean, previousFetchedAtMs: Long?, nowMs: Long): Boolean {
        if (!missesContent || previousFetchedAtMs == null || previousFetchedAtMs <= 0L) return false
        val age = nowMs - previousFetchedAtMs
        return age in 0..KEEP_PREVIOUS_MAX.toMillis()
    }
}
