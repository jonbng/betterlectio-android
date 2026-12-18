package dk.betterlectio.android.core.lectio.http

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Simulated Lectio session semantics (reconstructed from all clients' code and comments):
 * - a request with a live `ASP.NET_SessionId` is served without touching the autologin key;
 * - a request with a dead/missing session but the *current* `autologinkeyV2` opens a new
 *   session and rotates the key (Set-Cookie for both), single use;
 * - presenting an already-consumed key trips the reuse detector: Lectio clears the key
 *   (`autologinkeyV2=`), revokes the whole login (the new key too) and redirects to UniLogin.
 *
 * [routes] override the answer for a path prefix (a foreign school, a document handler …)
 * once the session check passed.
 */
internal class FakeLectio : Dispatcher() {
    @Volatile var liveSession: String? = null
    @Volatile var currentKey: String? = "K0"
    val consumedKeys = CopyOnWriteArrayList<String>()
    @Volatile var revoked = false
    val rotations = AtomicInteger(0)
    val inFlight = AtomicInteger(0)
    @Volatile var maxInFlight = 0
    @Volatile var autologinDelayMs = 0L

    /** Delay for every answer, rotating or not. */
    @Volatile var responseDelayMs = 0L
    val presentedKeys = CopyOnWriteArrayList<String>()
    val paths = CopyOnWriteArrayList<String>()
    val routes = ConcurrentHashMap<String, () -> MockResponse>()

    override fun dispatch(request: RecordedRequest): MockResponse {
        val now = inFlight.incrementAndGet()
        synchronized(this) { if (now > maxInFlight) maxInFlight = now }
        try {
            paths += request.path.orEmpty()
            if (responseDelayMs > 0) Thread.sleep(responseDelayMs)
            val cookies = parseCookies(request.getHeader("Cookie"))
            val session = cookies["ASP.NET_SessionId"]
            val key = cookies["autologinkeyV2"]
            key?.let { presentedKeys += it }
            if (!revoked && session != null && session == liveSession) {
                return routed(request) ?: MockResponse().setResponseCode(200).setBody(PAGE)
            }
            // Session missing/dead → autologin.
            if (key == null) return toUniLogin()
            synchronized(this) {
                if (revoked || key in consumedKeys || key != currentKey) {
                    // Reuse detector: kill the whole login.
                    revoked = true
                    currentKey = null
                    liveSession = null
                    return toUniLogin().addHeader("Set-Cookie", "autologinkeyV2=; path=/; secure; HttpOnly")
                }
                consumedKeys += key
                val n = rotations.incrementAndGet()
                currentKey = "K$n"
                liveSession = "S$n"
            }
            if (autologinDelayMs > 0) Thread.sleep(autologinDelayMs)
            return (routed(request) ?: MockResponse().setResponseCode(200).setBody(PAGE))
                .addHeader("Set-Cookie", "ASP.NET_SessionId=$liveSession; path=/; secure; HttpOnly")
                .addHeader("Set-Cookie", "autologinkeyV2=$currentKey; path=/; expires=Wed, 01 Jan 2031 00:00:00 GMT; secure; HttpOnly")
        } finally {
            inFlight.decrementAndGet()
        }
    }

    private fun routed(request: RecordedRequest): MockResponse? {
        val path = request.path.orEmpty()
        // Longest matching prefix wins.
        return routes.entries.filter { path.startsWith(it.key) }
            .maxByOrNull { it.key.length }?.value?.invoke()
    }

    private fun toUniLogin() = MockResponse().setResponseCode(302)
        .addHeader("Location", "https://broker.unilogin.dk/auth/realms/broker/protocol/openid-connect/auth")

    private fun parseCookies(header: String?): Map<String, String> =
        header.orEmpty().split(';').mapNotNull {
            val eq = it.indexOf('=')
            if (eq <= 0) null else it.substring(0, eq).trim() to it.substring(eq + 1).trim()
        }.toMap()

    companion object {
        const val PAGE = "<html><body>skema</body></html>"
    }
}
