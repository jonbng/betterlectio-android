package dk.betterlectio.android.core.lectio.http

import dk.betterlectio.android.core.lectio.model.FetchPriority
import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.core.lectio.model.LectioError
import dk.betterlectio.android.core.lectio.model.LectioRequest
import dk.betterlectio.android.core.lectio.session.InMemoryCredentialStore
import dk.betterlectio.android.core.lectio.session.SessionEvents
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Batch 3 write safety: a POST (message, reply, absence reason…) must never be re-sent by the
 * engine after Lectio may have applied it. Simulated with MockWebServer responses.
 */
class LectioHttpEngineWriteSafetyTest {

    private lateinit var server: MockWebServer
    private lateinit var store: InMemoryCredentialStore
    private lateinit var engine: LectioHttpEngine

    private val creds = LectioCredentials(autologinkey = "AUTO", sessionId = "SESS").seededIsLoggedIn()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        store = InMemoryCredentialStore()
        val client = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .readTimeout(400, TimeUnit.MILLISECONDS)
            .cookieJar(okhttp3.CookieJar.NO_COOKIES)
            .build()
        engine = LectioHttpEngine(
            client = client,
            credentialStore = store,
            sessionEvents = SessionEvents(),
            limiter = PriorityRequestLimiter(minIntervalMs = 0),
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun post(path: String = "/beskeder2.aspx", idempotent: Boolean? = null) = LectioRequest(
        url = server.url(path),
        method = "POST",
        body = "a=b".toByteArray(),
        priority = FetchPriority.Important,
    ).let { if (idempotent != null) it.copy(idempotent = idempotent) else it }

    private fun expectWriteUnknown(block: suspend () -> Unit) = runBlocking {
        try {
            block()
            fail("expected LectioError.WriteOutcomeUnknown")
        } catch (_: LectioError.WriteOutcomeUnknown) {
            // expected
        }
    }

    @Test
    fun post_is_not_idempotent_by_default_get_is() {
        assertEquals(false, post().idempotent)
        assertEquals(true, LectioRequest(url = server.url("/x")).idempotent)
    }

    @Test
    fun timed_out_post_is_sent_once_and_reports_may_have_been_sent() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(MockResponse().setResponseCode(200).setBody("second send"))
        expectWriteUnknown { engine.execute(post(), creds) }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun timed_out_get_is_still_retried() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val result = engine.execute(LectioRequest(url = server.url("/forside.aspx")), creds)
        assertTrue(result.response.body.contains("ok"))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun navigation_post_that_opts_in_is_retried() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(MockResponse().setResponseCode(200).setBody("folder"))
        val result = engine.execute(post(idempotent = true), creds)
        assertTrue(result.response.body.contains("folder"))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun robot_page_in_answer_to_post_is_not_retried() {
        repeat(3) {
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setBody("<html>Du skal bekræfte at du ikke er en robot</html>"),
            )
        }
        expectWriteUnknown { engine.execute(post(), creds) }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun server_error_in_answer_to_post_is_not_retried() {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(502)) }
        expectWriteUnknown { engine.execute(post(), creds) }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun post_rejected_by_auth_bounce_expires_the_session_and_is_not_resent() = runBlocking {
        // 302 → UniLogin on the first hop of a canonical page: the session is gone. There is
        // no recovery re-send any more, so the POST goes out exactly once.
        server.enqueue(
            MockResponse().setResponseCode(302)
                .addHeader("Location", "https://broker.unilogin.dk/auth/realms/broker"),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("sent"))
        store.saveCredentials(creds, "s1")
        try {
            engine.execute(post().copy(studentId = "s1"), creds)
            org.junit.Assert.fail("expected LectioError.SessionExpired")
        } catch (_: LectioError.SessionExpired) {
            // expected
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun post_accepted_then_bounced_to_login_is_never_resent() {
        // Lectio processed the POST (302 to the thread), then the follow-up GET bounced to
        // UniLogin. Re-posting would double-send.
        server.enqueue(
            MockResponse().setResponseCode(302).addHeader("Location", server.url("/thread").toString()),
        )
        server.enqueue(
            MockResponse().setResponseCode(302)
                .addHeader("Location", "https://broker.unilogin.dk/auth/realms/broker"),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("dup"))
        store.saveCredentials(creds, "s1")
        expectWriteUnknown { engine.execute(post().copy(studentId = "s1"), creds) }
        assertEquals(2, server.requestCount)
        assertEquals("POST", server.takeRequest().method)
        assertEquals("GET", server.takeRequest().method)
    }

    @Test
    fun timeout_on_redirect_follow_up_of_post_is_unknown() {
        server.enqueue(
            MockResponse().setResponseCode(302).addHeader("Location", server.url("/thread").toString()),
        )
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(MockResponse().setResponseCode(200).setBody("dup"))
        expectWriteUnknown { engine.execute(post(), creds) }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun post_that_never_connected_is_a_plain_network_error() = runBlocking {
        val url = server.url("/beskeder2.aspx")
        server.shutdown()
        try {
            engine.execute(LectioRequest(url = url, method = "POST", body = ByteArray(0)), creds)
            fail("expected a network error")
        } catch (e: LectioError.WriteOutcomeUnknown) {
            fail("connect failure means nothing was sent: $e")
        } catch (_: LectioError) {
            // expected: Network / Offline, safe to retry manually
        }
    }
}
