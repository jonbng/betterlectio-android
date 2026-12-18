package dk.betterlectio.android.feature.auth

import dk.betterlectio.android.core.cache.CacheFreshness
import dk.betterlectio.android.core.cache.CachePolicy
import dk.betterlectio.android.core.cache.SimpleCache
import dk.betterlectio.android.core.cache.freshness
import dk.betterlectio.android.core.model.School
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.supabase.SupabaseManager
import dk.betterlectio.android.feature.supabase.SupabaseSchoolService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

@Singleton
class SchoolRepository @Inject constructor(
    @Named("lectio") private val client: OkHttpClient,
    private val cache: SimpleCache,
    private val supabaseManager: SupabaseManager,
    private val supabaseSchools: SupabaseSchoolService,
) {
    /**
     * Real schools only: Supabase catalog, then a fresh cached Lectio page, then a live fetch,
     * then any cached page. Fails (usually [dk.betterlectio.android.core.result.AppError.Offline])
     * when none of those has schools; see [SchoolListPolicy].
     */
    suspend fun loadSchools(forceRefresh: Boolean = false): AppResult<List<School>> =
        withContext(Dispatchers.IO) {
            // Prefer remote catalog when Supabase is configured (iOS: SupabaseSchoolService)
            if (supabaseManager.isConfigured) {
                val remote = supabaseSchools.fetchAllSchools()
                if (remote.isNotEmpty()) {
                    return@withContext AppResult.Success(remote)
                }
            }
            if (!forceRefresh) {
                cache.getWithMeta(CACHE_KEY)
                    ?.takeIf { it.freshness(CachePolicy.DIRECTORY) == CacheFreshness.FRESH }
                    ?.let { cached ->
                        val parsed = SchoolListPolicy.parseSchools(cached.value)
                        if (parsed.isNotEmpty()) return@withContext AppResult.Success(parsed)
                    }
            }
            val fetch = fetchSchoolPage()
            if (fetch is SchoolPageFetch.Page &&
                SchoolListPolicy.parseSchools(fetch.html).isNotEmpty()
            ) {
                // Only cache a page that actually lists schools (not a robot/error page).
                cache.put(CACHE_KEY, fetch.html)
            }
            SchoolListPolicy.resolve(fetch, staleCachedHtml = cache.get(CACHE_KEY))
                .onFailure { Timber.w("School list unavailable: %s", it) }
        }

    private fun fetchSchoolPage(): SchoolPageFetch = try {
        val req = Request.Builder()
            .url("https://www.lectio.dk")
            .header("User-Agent", "Mozilla/5.0 BetterLectio/1.0")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) SchoolPageFetch.HttpError(resp.code)
            else SchoolPageFetch.Page(body)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SchoolPageFetch.Error(e)
    }

    companion object {
        private const val CACHE_KEY = "schools_list_html"
    }
}
