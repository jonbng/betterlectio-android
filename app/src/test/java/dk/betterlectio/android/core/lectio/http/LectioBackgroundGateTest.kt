package dk.betterlectio.android.core.lectio.http

import dk.betterlectio.android.core.analytics.SessionTelemetry
import dk.betterlectio.android.core.lectio.model.FetchPriority
import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.core.lectio.model.LectioError
import dk.betterlectio.android.core.lectio.model.LectioRequest
import dk.betterlectio.android.core.lectio.session.AppForegroundState
import dk.betterlectio.android.core.lectio.session.InMemoryCredentialStore
import dk.betterlectio.android.core.lectio.session.InMemorySessionActivityStore
import dk.betterlectio.android.core.lectio.session.SessionEvents
import dk.betterlectio.android.core.lectio.session.SessionTimings
import dk.betterlectio.android.core.model.Student
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * The engine's background gate, the never-send-a-stale-snapshot rules, the rotation in-flight
 * marker and the canonical-page death verdicts, all against [FakeLectio].
 */
class LectioBackgroundGateTest {

    private class RecordingTelemetry : SessionTelemetry(SessionTelemetry.InMemoryRateStore(), random = { 0.0 }) {
        val events = CopyOnWriteArrayList<Map<String, Any>>()
        override fun send(event: String, properties: Map<String, Any>) {
            events += properties + ("event" to event)
        }
    }

    private lateinit var server: MockWebServer
    private lateinit var lectio: FakeLectio
    private lateinit var store: InMemoryCredentialStore
    private lateinit var activity: InMemorySessionActivityStore
    private lateinit var events: SessionEvents
    private lateinit var foreground: AppForegroundState
    private lateinit var telemetry: RecordingTelemetry
    private lateinit var engine: LectioHttpEngine

    private val student = "s1"
    private val hour = 60 * 60_000L
    private val day = 24 * hour

    @Before
    fun setUp() {
        lectio = FakeLectio()
        server = MockWebServer()
        server.dispatcher = lectio
        server.start()
        store = InMemoryCredentialStore()
        activity = InMemorySessionActivityStore()
        events = SessionEvents()
        foreground = AppForegroundState(elapsedRealtime = { System.nanoTime() / 1_000_000 })
        telemetry = RecordingTelemetry()
        engine = LectioHttpEngine(
            client = OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .readTimeout(10, TimeUnit.SECONDS)
                .cookieJar(okhttp3.CookieJar.NO_COOKIES)
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> =
                        listOf(InetAddress.getLoopbackAddress())
                })
                .build(),
            credentialStore = store,
            sessionEvents = events,
            limiter = PriorityRequestLimiter(minIntervalMs = 0),
            activityStore = activity,
            foregroundState = foreground,
            telemetry = telemetry,
        )
        store.saveStudent(Student(studentId = student, gymId = 1, name = "T"))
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

    private fun goBackground() = foreground.startObserving() // observing, no activity started

    /** The device holds a live session (Lectio answered recently): no rotation needed. */
    private fun liveSession() {
        lectio.liveSession = "S0"
        store.saveCredentials(LectioCredentials(autologinkey = "K0", sessionId = "S0"), student)
        activity.markVerified(student, System.currentTimeMillis() - 5 * 60_000)
    }

    private suspend fun expect(type: Class<out Throwable>, block: suspend () -> Unit): Throwable {
        try {
            block()
        } catch (e: Throwable) {
            if (type.isInstance(e)) return e
            throw AssertionError("expected ${type.simpleName}, got $e", e)
        }
        fail("expected ${type.simpleName}")
        error("unreachable")
    }

    // --- background gate -------------------------------------------------------------------

    @Test
    fun background_stale_request_is_deferred_without_touching_the_network() = runBlocking {
        goBackground()
        val now = System.currentTimeMillis()
        activity.markVerified(student, now - 3 * hour)
        activity.markAutologinRotated(student, now - 1 * day)

        expect(LectioError.BackgroundDeferred::class.java) {
            engine.execute(request(), store.loadCredentials(student)!!)
        }
        assertEquals(0, server.requestCount)
        assertEquals("K0", store.loadCredentials(student)!!.autologinkey)
        assertTrue(LectioError.BackgroundDeferred.toAppError() is dk.betterlectio.android.core.result.AppError.Offline)
    }

    @Test
    fun background_fresh_request_is_sent() = runBlocking {
        goBackground()
        liveSession()
        val result = engine.execute(request(), store.loadCredentials(student)!!)
        assertTrue(result.response.body.contains("skema"))
        assertEquals(1, server.requestCount)
        assertEquals(0, lectio.rotations.get())
        assertEquals("allow_fresh", telemetry.events.single()["decision"])
        assertEquals("ok", telemetry.events.single()["outcome"])
    }

    @Test
    fun one_budget_rotation_in_five_days_then_the_next_stale_request_is_deferred() = runBlocking {
        goBackground()
        val now = System.currentTimeMillis()
        activity.markVerified(student, now - 3 * hour)
        activity.markAutologinRotated(student, now - (5.1 * day).toLong())

        val kept = engine.execute(request(), store.loadCredentials(student)!!)
        assertTrue(kept.response.body.contains("skema"))
        assertEquals("keep-alive rotated the key once", 1, lectio.rotations.get())
        assertEquals("K1", store.loadCredentials(student)!!.autologinkey)
        assertNotNull("attempt recorded before sending", activity.lastBudgetAttemptAtMs(student))
        assertNull("marker cleared after persist", activity.rotationInFlight(student))
        assertEquals("budget_rotation", telemetry.events.single()["decision"])
        assertEquals("ok", telemetry.events.single()["outcome"])

        // Hours later the session has idled out again; the last rotation is now recent.
        activity.markVerified(student, System.currentTimeMillis() - 3 * hour)
        expect(LectioError.BackgroundDeferred::class.java) {
            engine.execute(request(), store.loadCredentials(student)!!)
        }
        assertEquals(1, server.requestCount)
        assertFalse(lectio.revoked)
    }

    @Test
    fun failed_budget_attempt_blocks_another_for_twenty_hours() = runBlocking {
        goBackground()
        val now = System.currentTimeMillis()
        activity.markVerified(student, now - 3 * hour)
        activity.markAutologinRotated(student, now - 6 * day)
        lectio.routes["/lectio/1/SkemaNy.aspx"] = { MockResponse().setResponseCode(500) }

        expect(LectioError.Http::class.java) { engine.execute(request(), store.loadCredentials(student)!!) }
        val sent = server.requestCount
        assertTrue(sent >= 1)
        // The rotation itself happened server-side but the page failed: the key was stored.
        assertEquals("K1", store.loadCredentials(student)!!.autologinkey)

        // Pretend nothing rotated (e.g. the attempt died) — the 20 h guard alone defers.
        activity.markAutologinRotated(student, now - 6 * day)
        activity.markVerified(student, now - 3 * hour)
        expect(LectioError.BackgroundDeferred::class.java) {
            engine.execute(request(), store.loadCredentials(student)!!)
        }
        assertEquals(sent, server.requestCount)
    }

    @Test
    fun foreground_stale_request_rotates_as_before() = runBlocking {
        // Unregistered foreground state reports foreground (historic behaviour).
        val result = engine.execute(request(), store.loadCredentials(student)!!)
        assertTrue(result.response.body.contains("skema"))
        assertEquals(1, lectio.rotations.get())
        assertTrue("no gate events in the foreground", telemetry.events.isEmpty())
    }

    // --- never send a stale snapshot -------------------------------------------------------

    @Test
    fun store_emptied_while_a_request_waits_in_the_queue_means_it_is_never_sent() = runBlocking {
        liveSession()
        lectio.responseDelayMs = 300
        val snapshot = store.loadCredentials(student)!!
        val first = async(Dispatchers.IO) { engine.execute(request("/lectio/1/a.aspx"), snapshot) }
        withTimeout(5_000) { while (lectio.paths.isEmpty()) delay(5) }
        val queued = async(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            runCatching { engine.execute(request("/lectio/1/b.aspx"), snapshot) }
        }
        delay(100) // b is now waiting for the session lock
        store.deleteCredentials(student)
        assertTrue(first.await().response.body.contains("skema"))
        assertTrue(queued.await().exceptionOrNull() is LectioError.MissingCookies)
        assertEquals(listOf("/lectio/1/a.aspx"), lectio.paths.toList())
    }

    @Test
    fun generation_bump_means_the_queued_request_is_never_sent() = runBlocking {
        liveSession()
        lectio.responseDelayMs = 300
        val snapshot = store.loadCredentials(student)!!
        val first = async(Dispatchers.IO) { engine.execute(request("/lectio/1/a.aspx"), snapshot) }
        withTimeout(5_000) { while (lectio.paths.isEmpty()) delay(5) }
        val queued = async(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            runCatching { engine.execute(request("/lectio/1/b.aspx"), snapshot) }
        }
        delay(100) // b is now waiting for the session lock
        events.bumpSessionGeneration() // logout / expiry / new login while b waits
        first.await()
        assertTrue(queued.await().exceptionOrNull() is LectioError.MissingCookies)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun rotation_answer_after_a_session_change_is_not_persisted() = runBlocking {
        lectio.autologinDelayMs = 300
        val rotating = async(Dispatchers.IO) { runCatching { engine.execute(request(), store.loadCredentials(student)!!) } }
        withTimeout(5_000) { while (lectio.rotations.get() == 0) delay(5) }
        // Logged out mid-request.
        store.deleteCredentials(student)
        events.bumpSessionGeneration()
        rotating.await()
        assertNull("the old session's cookies must not come back", store.loadCredentials(student))
    }

    // --- rotation in-flight marker ---------------------------------------------------------

    @Test
    fun marker_is_set_while_a_rotating_request_is_in_flight_and_cleared_after() = runBlocking {
        lectio.autologinDelayMs = 300
        val rotating = async(Dispatchers.IO) { engine.execute(request(), store.loadCredentials(student)!!) }
        withTimeout(5_000) { while (lectio.rotations.get() == 0) delay(5) }
        val marker = activity.rotationInFlight(student)
        assertNotNull("marker written before sending", marker)
        assertFalse(marker!!.budgetRotation)
        rotating.await()
        assertNull("marker cleared after merge + persist", activity.rotationInFlight(student))
        assertFalse(activity.rotationInterruptedPending(student))
    }

    @Test
    fun fresh_request_writes_no_marker() = runBlocking {
        liveSession()
        lectio.responseDelayMs = 200
        val call = async(Dispatchers.IO) { engine.execute(request(), store.loadCredentials(student)!!) }
        withTimeout(5_000) { while (lectio.paths.isEmpty()) delay(5) }
        assertNull(activity.rotationInFlight(student))
        assertTrue(call.await().response.body.contains("skema"))
    }

    @Test
    fun leftover_marker_is_flagged_for_the_next_loss_and_cleared() = runBlocking {
        // A previous process died mid-rotation: Lectio consumed K0, the answer was never stored.
        activity.markRotationInFlight(student, System.currentTimeMillis() - 10 * 60_000, budgetRotation = true)
        lectio.consumedKeys += "K0"
        lectio.currentKey = "K1"
        goBackground()
        activity.markAutologinRotated(student, System.currentTimeMillis() - 6 * day)

        val expired = async(start = CoroutineStart.UNDISPATCHED) { events.sessionExpired.first() }
        expect(LectioError.SessionExpired::class.java) {
            engine.execute(request(), store.loadCredentials(student)!!)
        }
        withTimeout(2_000) { expired.await() }
        assertTrue("next auth_session_lost gets rotation_interrupted", activity.rotationInterruptedPending(student))
        assertNull("leftover marker cleared", activity.rotationInFlight(student))
        val interrupted = telemetry.events.first { it["outcome"] == "interrupted" }
        assertEquals("budget_rotation", interrupted["decision"])
        assertEquals(true, interrupted["rotation_interrupted"])
    }

    @Test
    fun young_marker_is_left_alone() = runBlocking {
        liveSession()
        activity.markRotationInFlight(student, System.currentTimeMillis() - 30_000, budgetRotation = false)
        engine.execute(request(), store.loadCredentials(student)!!)
        assertNotNull(activity.rotationInFlight(student))
        assertFalse(activity.rotationInterruptedPending(student))
    }

    // --- death verdicts --------------------------------------------------------------------

    @Test
    fun non_canonical_403_fails_only_that_request() = runBlocking {
        liveSession()
        lectio.routes["/lectio/1/dokumenthent.aspx"] = { MockResponse().setResponseCode(403) }
        val expired = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(500) { events.sessionExpired.first() }
        }
        val error = expect(LectioError.Http::class.java) {
            engine.execute(request("/lectio/1/dokumenthent.aspx?documentid=1"), store.loadCredentials(student)!!)
        }
        assertEquals(403, (error as LectioError.Http).code)
        assertNull("no sessionExpired emission", expired.await())
        assertEquals(
            "one canonical probe of the own school",
            listOf("/lectio/1/dokumenthent.aspx?documentid=1", "/lectio/1/SkemaNy.aspx"),
            lectio.paths.toList(),
        )
        assertEquals("K0", store.loadCredentials(student)!!.autologinkey)
    }

    @Test
    fun non_canonical_login_page_with_a_good_probe_does_not_wipe() = runBlocking {
        liveSession()
        // Another school's page bounces to its login page.
        lectio.routes["/lectio/2/"] = {
            MockResponse().setResponseCode(302).addHeader("Location", "/lectio/2/login.aspx")
        }
        lectio.routes["/lectio/2/login.aspx"] = { MockResponse().setResponseCode(200).setBody("<html>login</html>") }
        val expired = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(500) { events.sessionExpired.first() }
        }
        expect(LectioError.Parse::class.java) {
            engine.execute(request("/lectio/2/forside.aspx"), store.loadCredentials(student)!!)
        }
        assertNull("no sessionExpired emission, so no wipe", expired.await())
        assertNotNull(store.loadCredentials(student))
        assertTrue(lectio.paths.last().startsWith("/lectio/1/SkemaNy.aspx"))
    }

    @Test
    fun revoked_key_on_a_non_canonical_page_expires_without_a_probe() = runBlocking {
        // Dead session everywhere: the device key was consumed elsewhere.
        lectio.consumedKeys += "K0"
        lectio.currentKey = "K1"
        lectio.liveSession = "S1"
        // Reuse detector answers `autologinkeyV2=` already on the first request → no probe.
        val expired = async(start = CoroutineStart.UNDISPATCHED) { events.sessionExpired.first() }
        expect(LectioError.SessionExpired::class.java) {
            engine.execute(request("/lectio/1/GetImage.aspx?pictureid=1"), store.loadCredentials(student)!!)
        }
        val signal = withTimeout(2_000) { expired.await() }
        assertTrue(signal.diagnostics!!.autologinRevoked)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun non_canonical_bounce_confirmed_by_the_probe_expires() = runBlocking {
        liveSession()
        lectio.routes["/lectio/1/dokumenthent.aspx"] = {
            MockResponse().setResponseCode(302)
                .addHeader("Location", "https://broker.unilogin.dk/auth/realms/broker")
        }
        lectio.routes["/lectio/1/SkemaNy.aspx"] = {
            MockResponse().setResponseCode(302).addHeader("Location", "/lectio/1/login.aspx")
        }
        lectio.routes["/lectio/1/login.aspx"] = { MockResponse().setResponseCode(200).setBody("<html>login</html>") }
        val expired = async(start = CoroutineStart.UNDISPATCHED) { events.sessionExpired.first() }
        expect(LectioError.SessionExpired::class.java) {
            engine.execute(request("/lectio/1/dokumenthent.aspx?documentid=1"), store.loadCredentials(student)!!)
        }
        val signal = withTimeout(2_000) { expired.await() }
        assertEquals("http_final_login_page", signal.detectionSource)
    }

    @Test
    fun canonical_broker_bounce_expires_after_one_request() = runBlocking {
        lectio.consumedKeys += "K0"
        lectio.currentKey = "K1"
        lectio.liveSession = "S1"
        expect(LectioError.SessionExpired::class.java) {
            engine.execute(request(), store.loadCredentials(student)!!)
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun url_classification() {
        fun url(s: String) = okhttp3.HttpUrl.Builder().scheme("https").host("www.lectio.dk").encodedPath(s).build()
        assertTrue(LectioUrlKind.isCanonical(url("/lectio/94/SkemaNy.aspx"), 94))
        assertTrue(LectioUrlKind.isCanonical(url("/lectio/94/beskeder2.aspx"), 94))
        assertTrue(LectioUrlKind.isCanonical(url("/lectio/94/"), 94))
        assertFalse("other school", LectioUrlKind.isCanonical(url("/lectio/95/SkemaNy.aspx"), 94))
        assertFalse("image", LectioUrlKind.isCanonical(url("/lectio/94/GetImage.aspx"), 94))
        assertFalse("document", LectioUrlKind.isCanonical(url("/lectio/94/dokumenthent.aspx"), 94))
        assertFalse("assignment file", LectioUrlKind.isCanonical(url("/lectio/94/ExerciseFileGet.aspx"), 94))
        assertFalse("static file", LectioUrlKind.isCanonical(url("/lectio/94/img/logo.png"), 94))
        assertFalse("outside /lectio/", LectioUrlKind.isCanonical(url("/"), 94))
        assertFalse(
            "foreign host",
            LectioUrlKind.isCanonical(okhttp3.HttpUrl.Builder().scheme("https").host("example.com").encodedPath("/lectio/94/x.aspx").build(), 94),
        )
        assertTrue("unknown own school keeps the old behaviour", LectioUrlKind.isCanonical(url("/x"), null))
    }

    @Test
    fun deferred_events_are_sampled_and_capped() {
        var roll = 0.5
        var clock = 0L
        val t = object : SessionTelemetry(SessionTelemetry.InMemoryRateStore(), random = { roll }, clock = { clock }) {
            val sent = mutableListOf<Map<String, Any>>()
            override fun send(event: String, properties: Map<String, Any>) {
                sent += properties
            }
        }
        t.gate(SessionTelemetry.GateDecision.DEFERRED, SessionTelemetry.GateOutcome.OK)
        assertTrue("95 % of deferrals are not sampled", t.sent.isEmpty())
        roll = 0.01
        t.gate(SessionTelemetry.GateDecision.DEFERRED, SessionTelemetry.GateOutcome.OK)
        clock += SessionTimings.GATE_EVENT_MIN_INTERVAL_MS - 1
        t.gate(SessionTelemetry.GateDecision.DEFERRED, SessionTelemetry.GateOutcome.OK)
        assertEquals("at most one per decision per hour", 1, t.sent.size)
        roll = 0.99
        t.gate(SessionTelemetry.GateDecision.BUDGET_ROTATION, SessionTelemetry.GateOutcome.OK)
        assertEquals("budget rotations always", 2, t.sent.size)
        clock += 1
        roll = 0.01
        t.gate(SessionTelemetry.GateDecision.DEFERRED, SessionTelemetry.GateOutcome.OK)
        assertEquals(3, t.sent.size)
        val keys = t.sent.flatMap { it.keys }.toSet()
        assertEquals(setOf("decision", "outcome", "platform", "sample_rate", "rotation_interrupted"), keys)
        assertTrue(t.sent.all { it["platform"] == "android" })
    }
}
