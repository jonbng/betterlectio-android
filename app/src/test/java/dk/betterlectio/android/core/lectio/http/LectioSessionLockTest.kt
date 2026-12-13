package dk.betterlectio.android.core.lectio.http

import dk.betterlectio.android.core.lectio.model.FetchPriority
import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.core.lectio.model.LectioError
import dk.betterlectio.android.core.lectio.model.LectioRequest
import dk.betterlectio.android.core.lectio.session.InMemoryCredentialStore
import dk.betterlectio.android.core.lectio.session.InMemorySessionActivityStore
import dk.betterlectio.android.core.lectio.session.SessionActivityStore
import dk.betterlectio.android.core.lectio.session.SessionEvents
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Simulated Lectio session semantics (reconstructed from all clients' code and comments):
 * - a request with a live `ASP.NET_SessionId` is served without touching the autologin key;
 * - a request with a dead/missing session but the *current* `autologinkeyV2` opens a new
 *   session and rotates the key (Set-Cookie for both), single use;
 * - presenting an already-consumed key trips the reuse detector: Lectio clears the key
 *   (`autologinkeyV2=`), revokes the whole login (the new key too) and redirects to UniLogin.
 */
class LectioSessionLockTest {

    private class FakeLectio : Dispatcher() {
        @Volatile var liveSession: String? = null
        @Volatile var currentKey: String? = "K0"
        val consumedKeys = CopyOnWriteArrayList<String>()
        @Volatile var revoked = false
        val rotations = AtomicInteger(0)
        val inFlight = AtomicInteger(0)
        @Volatile var maxInFlight = 0
        @Volatile var autologinDelayMs = 0L
        val presentedKeys = CopyOnWriteArrayList<String>()

        override fun dispatch(request: RecordedRequest): MockResponse {
            val now = inFlight.incrementAndGet()
            synchronized(this) { if (now > maxInFlight) maxInFlight = now }
            try {
                val cookies = parseCookies(request.getHeader("Cookie"))
                val session = cookies["ASP.NET_SessionId"]
                val key = cookies["autologinkeyV2"]
                key?.let { presentedKeys += it }
                if (!revoked && session != null && session == liveSession) {
                    return MockResponse().setResponseCode(200).setBody(PAGE)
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
                return MockResponse().setResponseCode(200).setBody(PAGE)
                    .addHeader("Set-Cookie", "ASP.NET_SessionId=$liveSession; path=/; secure; HttpOnly")
                    .addHeader("Set-Cookie", "autologinkeyV2=$currentKey; path=/; expires=Wed, 01 Jan 2031 00:00:00 GMT; secure; HttpOnly")
            } finally {
                inFlight.decrementAndGet()
            }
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

    private lateinit var server: MockWebServer
    private lateinit var lectio: FakeLectio
    private lateinit var store: InMemoryCredentialStore
    private lateinit var activity: InMemorySessionActivityStore
    private lateinit var events: SessionEvents
    private lateinit var engine: LectioHttpEngine

    private val student = "s1"

    @Before
    fun setUp() {
        lectio = FakeLectio()
        server = MockWebServer()
        server.dispatcher = lectio
        server.start()
        store = InMemoryCredentialStore()
        activity = InMemorySessionActivityStore()
        events = SessionEvents()
        engine = LectioHttpEngine(
            client = OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .readTimeout(10, TimeUnit.SECONDS)
                .cookieJar(okhttp3.CookieJar.NO_COOKIES)
                // Serve the fake from a lectio.dk host name: cookie merging is (correctly)
                // restricted to the Lectio realm.
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> =
                        listOf(InetAddress.getLoopbackAddress())
                })
                .build(),
            credentialStore = store,
            sessionEvents = events,
            limiter = PriorityRequestLimiter(minIntervalMs = 0),
            activityStore = activity,
        )
        // Device holds an idled-out session and the current autologin key.
        store.saveCredentials(LectioCredentials(autologinkey = "K0", sessionId = "S-dead"), student)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun request(path: String = "/lectio/1/SkemaNy.aspx", priority: FetchPriority = FetchPriority.Important) =
        LectioRequest(
            url = server.url(path).newBuilder().host("www.lectio.dk").build(),
            priority = priority,
            studentId = student,
        )

    @Test
    fun stale_session_is_reestablished_silently_and_rotation_persisted() = runBlocking {
        val result = engine.execute(request(), store.loadCredentials(student)!!)
        assertTrue(result.response.body.contains("skema"))
        val stored = store.loadCredentials(student)!!
        assertEquals("K1", stored.autologinkey)
        assertEquals("S1", stored.sessionId)
        assertNotNull(activity.lastVerifiedAtMs(student))
        assertNotNull(activity.lastAutologinRotationAtMs(student))
        // Follow-up uses the live session; no further rotation.
        engine.execute(request(), stored)
        assertEquals(1, lectio.rotations.get())
    }

    @Test
    fun parallel_requests_on_a_stale_session_never_replay_the_consumed_key() = runBlocking {
        lectio.autologinDelayMs = 150 // make the rotating request slow so a race would show
        // Every caller snapshots the same pre-rotation jar, like screens loading at app open.
        val snapshot = store.loadCredentials(student)!!
        val results = (1..8).map { i ->
            async(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                engine.execute(
                    request(
                        path = "/lectio/1/page$i.aspx",
                        priority = if (i % 2 == 0) FetchPriority.Opportunistic else FetchPriority.Important,
                    ),
                    snapshot,
                )
            }
        }.awaitAll()
        assertTrue(results.all { it.response.body.contains("skema") })
        assertFalse("reuse detector tripped", lectio.revoked)
        assertEquals("exactly one autologin rotation", 1, lectio.rotations.get())
        assertEquals("K0 presented once", 1, lectio.presentedKeys.count { it == "K0" })
        assertEquals("one request in flight at a time", 1, lectio.maxInFlight)
        assertEquals("K1", store.loadCredentials(student)!!.autologinkey)
    }

    @Test
    fun cancelled_caller_does_not_lose_the_rotated_key() = runBlocking {
        lectio.autologinDelayMs = 400
        val job = launch(Dispatchers.IO) {
            engine.execute(request(), store.loadCredentials(student)!!)
        }
        // Cancel while Lectio is processing the autologin (key already consumed server-side).
        withTimeout(5_000) { while (lectio.rotations.get() == 0) delay(5) }
        job.cancelAndJoin()
        // The response was still read and persisted inside the session lock.
        withTimeout(5_000) { while (store.loadCredentials(student)!!.autologinkey != "K1") delay(10) }
        lectio.autologinDelayMs = 0
        val next = engine.execute(request(), store.loadCredentials(student)!!)
        assertTrue(next.response.body.contains("skema"))
        assertFalse(lectio.revoked)
    }

    @Test
    fun replaying_a_consumed_key_is_reported_as_revoked_without_extra_recovery_request() = runBlocking {
        // Simulate a rotation whose response was lost (e.g. app suspended): Lectio consumed
        // K0 and issued K1, but the device still holds K0 and a dead session.
        lectio.consumedKeys += "K0"
        lectio.currentKey = "K1"
        lectio.liveSession = "S1"

        val expired = async(start = CoroutineStart.UNDISPATCHED) { events.sessionExpired.first() }
        try {
            engine.execute(request(), store.loadCredentials(student)!!)
            fail("expected SessionExpired")
        } catch (_: LectioError.SessionExpired) {
            // expected
        }
        val signal = withTimeout(2_000) { expired.await() }
        assertTrue(signal.detectionSource.endsWith("_recovery_failed"))
        val diagnostics = signal.diagnostics!!
        assertTrue(diagnostics.autologinRevoked)
        assertTrue(diagnostics.sessionLikelyStale)
        // Revocation is definitive: no second request presenting the dead key.
        assertEquals(1, server.requestCount)
        // Stored key is not blanked by the empty Set-Cookie (logout path decides what to wipe).
        assertEquals("K0", store.loadCredentials(student)!!.autologinkey)
    }

    @Test
    fun image_loads_in_parallel_with_a_rotating_request_never_present_the_key() = runBlocking {
        // Coil's client is outside the session lock and loads avatars in parallel with the
        // engine. At app open with an idled-out session that is exactly the moment the engine
        // rotates the key: the image requests must not present it (only the session id).
        lectio.autologinDelayMs = 300
        store.saveStudent(dk.betterlectio.android.core.model.Student(studentId = student, gymId = 1, name = "T"))
        val imageClient = OkHttpClient.Builder()
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .cookieJar(okhttp3.CookieJar.NO_COOKIES)
            .addInterceptor(LectioAuthInterceptor(store))
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    listOf(InetAddress.getLoopbackAddress())
            })
            .build()
        fun loadImage(i: Int): Int {
            val url = server.url("/lectio/1/GetImage.aspx?pictureid=$i").newBuilder().host("www.lectio.dk").build()
            return imageClient.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { it.code }
        }

        val rotating = async(Dispatchers.IO) { engine.execute(request(), store.loadCredentials(student)!!) }
        withTimeout(5_000) { while (lectio.presentedKeys.isEmpty()) delay(5) }
        // Images fired while the rotation is in flight (stale session in the jar).
        (1..6).map { i -> async(Dispatchers.IO) { loadImage(i) } }.awaitAll()
        assertTrue(rotating.await().response.body.contains("skema"))
        // Stale-session images just fail (no rotation); they never present K0 a second time.
        assertFalse("reuse detector tripped", lectio.revoked)
        assertEquals(1, lectio.rotations.get())
        assertEquals(listOf("K0"), lectio.presentedKeys.toList())
        // Once the engine stored the rotated session, images load with it.
        assertEquals(200, loadImage(99))
        assertFalse(lectio.revoked)
    }

    @Test
    fun control_unserialized_clients_trip_the_reuse_detector() {
        // What the session lock prevents: two clients (e.g. engine + an image loader outside
        // the gate) present the same pre-rotation jar after the session idled out.
        val raw = OkHttpClient.Builder().followRedirects(false).build()
        val cookie = "ASP.NET_SessionId=S-dead; autologinkeyV2=K0"
        repeat(2) {
            raw.newCall(
                okhttp3.Request.Builder().url(server.url("/lectio/1/forside.aspx")).header("Cookie", cookie).build(),
            ).execute().close()
        }
        assertTrue(lectio.revoked)
    }

    @Test
    fun recent_activity_marks_session_fresh() {
        assertTrue(SessionActivityStore.isLikelyStale(null))
        val now = System.currentTimeMillis()
        assertFalse(SessionActivityStore.isLikelyStale(now - 10 * 60_000, now))
        assertTrue(SessionActivityStore.isLikelyStale(now - 55 * 60_000, now))
    }
}
