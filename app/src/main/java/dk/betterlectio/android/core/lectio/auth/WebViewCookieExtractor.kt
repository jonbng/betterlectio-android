package dk.betterlectio.android.core.lectio.auth

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import dagger.hilt.android.qualifiers.ApplicationContext
import dk.betterlectio.android.BuildConfig
import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.core.lectio.model.LectioCredentials.Companion.COOKIE_AUTOLOGIN
import dk.betterlectio.android.core.lectio.model.LectioCredentials.Companion.COOKIE_SESSION_ID
import dk.betterlectio.android.core.lectio.model.LectioCredentials.Companion.PRIMARY_COOKIE_NAMES
import dk.betterlectio.android.core.lectio.model.LectioError
import dk.betterlectio.android.core.lectio.scrape.LectioUrls
import dk.betterlectio.android.core.result.AppResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.net.URI
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Pulls Lectio cookies after MitID/UniLogin WebView login and wipes WebView state on logout.
 * iOS parity: CookieManager.extractLectioCredentials / clearAllWebViewData.
 *
 * Android only exposes [CookieManager.getCookie] per URL, so we merge several Lectio URLs
 * (origin + /lectio/ paths) to approximate iOS's domain-wide `allCookies` filter.
 */
interface WebViewCookieExtractor {
    fun extractFromCookieManager(schoolId: String? = null): AppResult<LectioCredentials>

    /**
     * Best-effort sync clear (legacy). Prefer [clearAllWebViewData] on logout.
     */
    fun clearLectioCookies()

    /**
     * [clearLectioCookies], returning once the jar is empty. Use it before a WebView loads a
     * Lectio page that must not present a key the app has rotated since (the reuse detector
     * logs the student out everywhere).
     */
    suspend fun clearLectioCookiesAwaited() = clearLectioCookies()

    /**
     * iOS `CookieManager.clearAllWebViewData` — cookies + DOM storage + WebView HTTP cache.
     * Awaited so the next MitID login does not see a poisoned UniLogin jar.
     */
    suspend fun clearAllWebViewData()
}

/** How long [AndroidWebViewCookieExtractor.clearLectioCookiesAwaited] waits for CookieManager. */
private const val CLEAR_TIMEOUT_MS = 2_000L

@Singleton
class AndroidWebViewCookieExtractor @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
) : WebViewCookieExtractor {

    override fun extractFromCookieManager(schoolId: String?): AppResult<LectioCredentials> {
        val cm = CookieManager.getInstance()
        cm.flush()

        val probes = mutableListOf<Pair<String, String>>()
        for (url in cookieProbeUrls(schoolId)) {
            val raw = cm.getCookie(url) ?: continue
            if (BuildConfig.DEBUG) {
                val names = parseCookieHeader(raw).map { it.first }
                Timber.d(
                    "WebView cookie probe url=%s names=%s hasAutologin=%s hasSession=%s",
                    url,
                    names.sorted().joinToString(","),
                    COOKIE_AUTOLOGIN in names,
                    COOKIE_SESSION_ID in names,
                )
            }
            probes += url to raw
        }
        val map = mergeProbeCookies(probes)

        if (map.isEmpty()) {
            Timber.w("WebView CookieManager: no cookies for lectio.dk probes")
            return AppResult.Failure(LectioError.MissingCookies.toAppError())
        }

        Timber.d(
            "WebView cookies: names=%s hasAutologin=%s hasSession=%s",
            map.keys.sorted().joinToString(","),
            map.containsKey(COOKIE_AUTOLOGIN),
            map.containsKey(COOKIE_SESSION_ID),
        )

        val autologin = map[COOKIE_AUTOLOGIN]
        val sessionId = map[COOKIE_SESSION_ID]
        if (autologin.isNullOrEmpty() || sessionId.isNullOrEmpty()) {
            return AppResult.Failure(LectioError.MissingCookies.toAppError())
        }

        val additional = map
            .filterKeys { it !in PRIMARY_COOKIE_NAMES }
            .filterValues { it.isNotEmpty() }
            .toMutableMap()

        val creds = LectioCredentials(
            autologinkey = autologin,
            sessionId = sessionId,
            autologinkeyExpiresAt = Instant.now().plusSeconds(60L * 60 * 24 * 60),
            sessionIdExpiresAt = Instant.now().plusSeconds(60L * 60 * 24 * 60),
            additionalCookies = additional,
        ).seededIsLoggedIn()

        return AppResult.Success(creds)
    }

    override fun clearLectioCookies() {
        val cm = CookieManager.getInstance()
        cm.removeAllCookies(null)
        cm.removeSessionCookies(null)
        cm.flush()
    }

    override suspend fun clearLectioCookiesAwaited() {
        withContext(Dispatchers.Main) {
            val cm = CookieManager.getInstance()
            val done = withTimeoutOrNull(CLEAR_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    cm.removeAllCookies { _ ->
                        cm.removeSessionCookies { _ ->
                            cm.flush()
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }
                }
            }
            if (done == null) {
                // The callbacks never came back: fall back to the fire-and-forget clear.
                Timber.w("CookieManager did not confirm the cookie clear in time")
                clearLectioCookies()
            }
        }
    }

    override suspend fun clearAllWebViewData() {
        withContext(Dispatchers.Main) {
            val cm = CookieManager.getInstance()
            // Await cookie wipe (iOS awaits WKWebsiteDataStore.removeData).
            suspendCancellableCoroutine { cont ->
                cm.removeAllCookies { _ ->
                    cm.removeSessionCookies { _ ->
                        cm.flush()
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
            }
            runCatching { WebStorage.getInstance().deleteAllData() }
                .onFailure { Timber.w(it, "WebStorage.deleteAllData failed") }

            // Clear WebView HTTP disk/memory cache (needs a WebView instance).
            runCatching {
                WebView(appContext).apply {
                    clearCache(true)
                    clearFormData()
                    clearHistory()
                    destroy()
                }
            }.onFailure { Timber.w(it, "WebView cache clear failed") }

            Timber.i("WebView site data wiped (cookies + storage + cache)")
        }
    }

    companion object {
        private const val PREFERRED_HOST = "www.lectio.dk"

        /** `name=value` pairs of one `CookieManager.getCookie` string, in order and with repeats. */
        internal fun parseCookieHeader(header: String): List<Pair<String, String>> {
            return header.split(';')
                .map { it.trim() }
                .mapNotNull { part ->
                    val eq = part.indexOf('=')
                    if (eq <= 0) null
                    else part.substring(0, eq).trim() to part.substring(eq + 1).trim()
                }
        }

        /**
         * Merges the cookie strings of several probe URLs into one value per name.
         *
         * `CookieManager.getCookie` only says which cookies would be sent to a URL, not their
         * host or path, so both are inferred from where a value shows up:
         * 1. host: a value seen on `www.lectio.dk` beats one only seen on `lectio.dk`;
         * 2. path: a cookie is sent to every URL under its path, so its path is the common
         *    directory of all probes it appeared on. The longest such path wins, because
         *    Chromium sends the longest-path cookie first (RFC 6265) and ASP.NET reads the first
         *    occurrence, so that is the value Lectio honours and rotates;
         * 3. only at equal path: one seen only on www (a host-only cookie) beats one also seen on
         *    the apex (a Domain cookie). This must never outrank path, or a leftover host-only
         *    root key would beat the Domain key on the school path that Lectio actually reads;
         * 4. then the value from the later probe.
         */
        internal fun mergeProbeCookies(probes: List<Pair<String, String>>): LinkedHashMap<String, String> {
            val sightings = LinkedHashMap<Pair<String, String>, Sighting>()
            probes.forEachIndexed { order, (url, raw) ->
                val uri = runCatching { URI(url) }.getOrNull()
                val onWww = uri?.host.equals(PREFERRED_HOST, ignoreCase = true)
                val dir = probeDirectory(uri?.rawPath)
                for (pair in parseCookieHeader(raw)) {
                    val sighting = sightings.getOrPut(pair) { Sighting() }
                    if (onWww) sighting.wwwDirs += dir else sighting.otherDirs += dir
                    sighting.lastOrder = order
                }
            }
            val best = LinkedHashMap<String, Pair<String, Rank>>()
            for ((pair, sighting) in sightings) {
                val (name, value) = pair
                val onWww = sighting.wwwDirs.isNotEmpty()
                val rank = Rank(
                    onWww = if (onWww) 1 else 0,
                    hostOnly = if (onWww && sighting.otherDirs.isEmpty()) 1 else 0,
                    pathLength = commonDirectory(if (onWww) sighting.wwwDirs else sighting.otherDirs).length,
                    order = sighting.lastOrder,
                )
                val current = best[name]
                if (current == null || RANK_ORDER.compare(rank, current.second) >= 0) {
                    best[name] = value to rank
                }
            }
            return best.mapValuesTo(LinkedHashMap()) { it.value.first }
        }

        private class Sighting {
            val wwwDirs = mutableListOf<String>()
            val otherDirs = mutableListOf<String>()
            var lastOrder = 0
        }

        private class Rank(val onWww: Int, val hostOnly: Int, val pathLength: Int, val order: Int)

        /** Host, then path length, then host-only as a tie-break at equal path, then probe order. */
        private val RANK_ORDER: Comparator<Rank> =
            compareBy<Rank>({ it.onWww }, { it.pathLength }, { it.hostOnly }, { it.order })

        /** "/lectio/94/forside.aspx" → "/lectio/94/"; "" or null → "/". */
        private fun probeDirectory(path: String?): String {
            if (path.isNullOrEmpty()) return "/"
            return path.substring(0, path.lastIndexOf('/') + 1).ifEmpty { "/" }
        }

        /** Longest directory prefix shared by all [dirs] ("/lectio/94/" + "/lectio/" → "/lectio/"). */
        private fun commonDirectory(dirs: List<String>): String {
            if (dirs.isEmpty()) return "/"
            var prefix = dirs.first()
            for (dir in dirs.drop(1)) prefix = prefix.commonPrefixWith(dir)
            return prefix.substring(0, prefix.lastIndexOf('/') + 1).ifEmpty { "/" }
        }

        /**
         * Broad probe set — CookieManager only returns cookies that would be sent to each URL.
         * Include school-agnostic /lectio/ paths so path-scoped cookies still surface.
         */
        private val COOKIE_PROBE_URLS = listOf(
            LectioUrls.ORIGIN,
            "${LectioUrls.ORIGIN}/",
            "${LectioUrls.ORIGIN}/lectio/",
            "${LectioUrls.ORIGIN}/lectio/login.aspx",
            "${LectioUrls.ORIGIN}/lectio/forside.aspx",
            "${LectioUrls.ORIGIN}/lectio/integration/unilogin.aspx",
            "https://lectio.dk",
            "https://lectio.dk/",
            "https://lectio.dk/lectio/",
        )

        internal fun cookieProbeUrls(schoolId: String?): List<String> {
            val generic = COOKIE_PROBE_URLS
            val id = schoolId?.trim()?.takeIf { it.isNotEmpty() } ?: return generic
            val schoolSpecific = listOf(
                "${LectioUrls.ORIGIN}/lectio/$id/",
                "${LectioUrls.ORIGIN}/lectio/$id/login.aspx",
                "${LectioUrls.ORIGIN}/lectio/$id/forside.aspx",
                "${LectioUrls.ORIGIN}/lectio/$id/SkemaNy.aspx",
                "https://lectio.dk/lectio/$id/",
                "https://lectio.dk/lectio/$id/forside.aspx",
            )
            return schoolSpecific + generic
        }
    }
}
