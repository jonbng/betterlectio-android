package dk.betterlectio.android.feature.forside

import dk.betterlectio.android.core.cache.CacheFreshness
import dk.betterlectio.android.core.cache.SimpleCache
import dk.betterlectio.android.core.lectio.LectioClient
import dk.betterlectio.android.core.lectio.model.FetchPriority
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
        val snap = ForsideSnapshot(ForsideParser.parse(value.value), value.updatedAtMs)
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
     * A failure leaves the cached copy in place; callers keep showing [cached].
     */
    suspend fun refreshIfStale(force: Boolean = false): AppResult<ForsideSnapshot> {
        val student = session.currentStudent ?: return AppResult.Failure(AppError.Unauthorized)
        if (student.isDemo) return AppResult.Success(ForsideSnapshot(DemoForside.page(), 0L))
        return fetchLock.withLock {
            // Another caller may have refreshed while we waited for the lock.
            if (!force && freshness() == CacheFreshness.FRESH) {
                cached()?.let { return@withLock AppResult.Success(it) }
            }
            when (val res = client.get("forside.aspx", priority = FetchPriority.Opportunistic)) {
                is AppResult.Failure -> res
                is AppResult.Success -> {
                    val html = res.data.body
                    val page = ForsideParser.parse(html)
                    cache.put(cacheKey(student.studentId), html)
                    val snap = cached() ?: ForsideSnapshot(page, System.currentTimeMillis())
                    AppResult.Success(snap)
                }
            }
        }
    }

    companion object {
        val MAX_AGE: Duration = Duration.ofMinutes(30)
    }
}
