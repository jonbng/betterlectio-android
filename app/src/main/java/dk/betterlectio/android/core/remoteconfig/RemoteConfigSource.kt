package dk.betterlectio.android.core.remoteconfig

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Outcome of one remote config fetch. Everything but [Ok] means "no new rules". */
sealed interface FetchResult {
    /** [body] is the raw payload, kept so it can be persisted and re-parsed on cold start. */
    data class Ok(val config: RemoteConfig, val body: String) : FetchResult

    /** The RPC does not exist (PostgREST 404 + `PGRST202`): definitely no rules. */
    data object Missing : FetchResult

    /** The server answered but the payload is unusable: no rules. */
    data class Malformed(val reason: String) : FetchResult

    /** Network error, timeout, HTTP error or not configured: keep a fresh last-good config, else no rules. */
    data class Failed(val reason: String) : FetchResult
}

fun interface RemoteConfigSource {
    suspend fun fetch(platform: String, appVersion: String): FetchResult
}

/**
 * Anonymous GET of `rest/v1/rpc/get_app_remote_config` with the public publishable key only:
 * no Supabase session, no Lectio cookies (own OkHttp client, no cookie jar), nothing about the
 * user in the request beyond platform and app version.
 */
class SupabaseRemoteConfigSource(
    private val supabaseUrl: String,
    private val publishableKey: String,
    private val client: OkHttpClient = defaultClient(),
) : RemoteConfigSource {

    override suspend fun fetch(platform: String, appVersion: String): FetchResult = withContext(Dispatchers.IO) {
        val base = supabaseUrl.trim().trimEnd('/').toHttpUrlOrNull()
        if (base == null || publishableKey.isBlank()) return@withContext FetchResult.Failed("not_configured")
        val url = base.newBuilder()
            .addPathSegments("rest/v1/rpc/$RPC")
            .addQueryParameter("p_platform", platform)
            .addQueryParameter("p_app_version", appVersion)
            .build()
        val request = Request.Builder()
            .url(url)
            .get()
            .header("apikey", publishableKey)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val body = response.body.let { readCapped(it.source(), RemoteConfigParser.MAX_BODY_CHARS + 1) }
                classify(response.code, body)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            FetchResult.Failed(if (e is java.io.InterruptedIOException) "timeout" else "network")
        } catch (e: Exception) {
            FetchResult.Failed("exception")
        }
    }

    companion object {
        const val RPC = "get_app_remote_config"
        const val TIMEOUT_SECONDS = 8L

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .cookieJar(okhttp3.CookieJar.NO_COOKIES)
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(TIMEOUT_SECONDS + 2, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()

        /**
         * Pure status/body classification (unit tested).
         * F9: a 404 is "missing" only when PostgREST says the function does not exist (PGRST202);
         * any other 404 (gateway, typo, outage page) is an ordinary failure.
         */
        fun classify(code: Int, body: String): FetchResult = when {
            code == 404 && body.contains("PGRST202") -> FetchResult.Missing
            code !in 200..299 -> FetchResult.Failed("http_$code")
            else -> when (val parsed = RemoteConfigParser.parse(body)) {
                is RemoteConfigParser.Result.Parsed -> FetchResult.Ok(parsed.config, body)
                is RemoteConfigParser.Result.Malformed -> FetchResult.Malformed(parsed.reason)
            }
        }

        private fun readCapped(source: okio.BufferedSource, maxChars: Int): String {
            val buffer = Buffer()
            var total = 0L
            val limit = maxChars.toLong() * 4 // UTF-8 upper bound; the parser re-checks chars.
            while (total < limit) {
                val read = source.read(buffer, minOf(8192L, limit - total))
                if (read == -1L) break
                total += read
            }
            return buffer.readUtf8()
        }
    }
}
