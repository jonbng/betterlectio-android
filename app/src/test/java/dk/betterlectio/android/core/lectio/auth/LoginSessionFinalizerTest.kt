package dk.betterlectio.android.core.lectio.auth

import dk.betterlectio.android.core.analytics.SessionTelemetry
import dk.betterlectio.android.core.lectio.http.LectioHttpEngine
import dk.betterlectio.android.core.lectio.http.PriorityRequestLimiter
import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.core.lectio.model.LectioError
import dk.betterlectio.android.core.lectio.session.AppForegroundState
import dk.betterlectio.android.core.lectio.session.AuthState
import dk.betterlectio.android.core.lectio.session.InMemoryCredentialStore
import dk.betterlectio.android.core.lectio.session.InMemorySessionActivityStore
import dk.betterlectio.android.core.lectio.session.LastSchoolHint
import dk.betterlectio.android.core.lectio.session.LastSchoolReason
import dk.betterlectio.android.core.lectio.session.LastSchoolStore
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.lectio.session.SessionEvents
import dk.betterlectio.android.core.lectio.session.SessionExternalWiper
import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.core.result.AppResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetAddress

/** The session half of `AuthSessionInstaller.finishLogin`, with a fake WebView cookie jar. */
@OptIn(ExperimentalCoroutinesApi::class)
class LoginSessionFinalizerTest {

    private class FakeWebViewCookies(private val events: MutableList<String>) : WebViewCookieExtractor {
        override fun extractFromCookieManager(schoolId: String?): AppResult<LectioCredentials> =
            error("not used")
        override fun clearLectioCookies() {
            events += "webview_cleared"
        }
        override suspend fun clearAllWebViewData() {
            events += "webview_wiped"
        }
    }

    private lateinit var server: MockWebServer
    private lateinit var store: InMemoryCredentialStore
    private lateinit var controller: SessionController
    private lateinit var finalizer: LoginSessionFinalizer
    private val order = mutableListOf<String>()
    @Volatile private var status = 200

    private val student = Student(studentId = "s1", gymId = 94, name = "T", schoolName = "Skole")

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (status == 200) {
                    MockResponse().setResponseCode(200).setBody("<html>forside</html>")
                        .addHeader("Set-Cookie", "autologinkeyV2=K1; path=/; secure; HttpOnly")
                } else {
                    MockResponse().setResponseCode(status)
                }
        }
        server.start()
        store = InMemoryCredentialStore()
        val events = SessionEvents()
        val engine = LectioHttpEngine(
            client = OkHttpClient.Builder()
                .followRedirects(false)
                .cookieJar(okhttp3.CookieJar.NO_COOKIES)
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> = listOf(InetAddress.getLoopbackAddress())
                })
                .build(),
            credentialStore = store,
            sessionEvents = events,
            limiter = PriorityRequestLimiter(minIntervalMs = 0),
        )
        controller = SessionController(
            credentialStore = store,
            sessionEvents = events,
            clearOfflineData = {},
            externalWiper = object : SessionExternalWiper {
                override suspend fun wipeExternalAuthState() = Unit
            },
            lastSchoolStore = object : LastSchoolStore {
                override fun load(): LastSchoolHint? = null
                override fun save(hint: LastSchoolHint) = Unit
                override fun remember(student: Student, reason: LastSchoolReason) {
                    order += "installed"
                }
                override fun clear() = Unit
            },
            activityStore = InMemorySessionActivityStore(),
            foregroundState = AppForegroundState(elapsedRealtime = { 0L }),
            telemetry = SessionTelemetry(),
        )
        finalizer = LoginSessionFinalizer(engine, store, controller, FakeWebViewCookies(order), forsideUrl = { gymId ->
            server.url("/lectio/$gymId/forside.aspx").newBuilder().host("www.lectio.dk").build()
        })
    }

    @After
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    @Test
    fun successful_finish_installs_then_drops_the_webview_copy_of_the_key() = runBlocking {
        val creds = finalizer.finalize(student, LectioCredentials(autologinkey = "K0", sessionId = "S0"))
        assertEquals("K1", creds.autologinkey)
        assertEquals("K1", store.loadCredentials("s1")!!.autologinkey)
        assertEquals(AuthState.Authenticated(student), controller.authState.value)
        assertEquals(listOf("installed", "webview_cleared"), order.toList())
    }

    @Test
    fun a_confirm_that_fails_after_the_save_still_empties_the_webview_jar() = runBlocking {
        // The day-26 re-login: the student stays installed, and the app keeps running (and
        // rotating) on the key saved before the confirm. The jar's copy of that key must go,
        // or the next MitID dialog presents it after the app has moved on.
        controller.installSession(student, LectioCredentials(autologinkey = "Kold", sessionId = "Sold"))
        order.clear()
        status = 500
        try {
            finalizer.finalize(student, LectioCredentials(autologinkey = "K0", sessionId = "S0"))
            fail("expected Http")
        } catch (_: LectioError.Http) {
            // expected
        }
        assertEquals("the new key was saved before the confirm", "K0", store.loadCredentials("s1")!!.autologinkey)
        assertEquals(AuthState.Authenticated(student), controller.authState.value)
        assertEquals(listOf("webview_cleared"), order.toList())
    }

    @Test
    fun a_confirm_lost_to_a_network_blip_still_empties_the_webview_jar() = runBlocking {
        controller.installSession(student, LectioCredentials(autologinkey = "Kold", sessionId = "Sold"))
        order.clear()
        server.shutdown()
        try {
            finalizer.finalize(student, LectioCredentials(autologinkey = "K0", sessionId = "S0"))
            fail("expected the confirm to fail")
        } catch (_: LectioError) {
            // expected: offline / network
        }
        assertEquals("K0", store.loadCredentials("s1")!!.autologinkey)
        assertEquals(listOf("webview_cleared"), order.toList())
    }
}
