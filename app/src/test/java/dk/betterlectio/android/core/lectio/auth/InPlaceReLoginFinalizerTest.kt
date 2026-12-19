package dk.betterlectio.android.core.lectio.auth

import dk.betterlectio.android.core.analytics.SessionTelemetry
import dk.betterlectio.android.core.lectio.http.LectioHttpEngine
import dk.betterlectio.android.core.lectio.http.PriorityRequestLimiter
import dk.betterlectio.android.core.lectio.model.FetchPriority
import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.core.lectio.model.LectioRequest
import dk.betterlectio.android.core.lectio.session.AppForegroundState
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
import kotlinx.coroutines.async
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
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The day-26 re-login replaces a login that is still installed. A request of the old login
 * that is still on its way when the new key is saved must not write the old chain back, so
 * the confirm request (and everything after it) presents the new key.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InPlaceReLoginFinalizerTest {

    private class NoWebView : WebViewCookieExtractor {
        override fun extractFromCookieManager(schoolId: String?): AppResult<LectioCredentials> = error("not used")
        override fun clearLectioCookies() = Unit
        override suspend fun clearAllWebViewData() = Unit
    }

    private val student = Student(studentId = "s1", gymId = 94, name = "T", schoolName = "Skole")
    private lateinit var server: MockWebServer
    private lateinit var store: InMemoryCredentialStore
    private lateinit var events: SessionEvents
    private lateinit var engine: LectioHttpEngine
    private lateinit var controller: SessionController
    private val oldArrived = CountDownLatch(1)
    private val swapped = CountDownLatch(1)
    private val confirmCookies = CopyOnWriteArrayList<String>()

    private fun lectioUrl(path: String) = server.url(path).newBuilder().host("www.lectio.dk").build()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path!!.contains("old.aspx") -> {
                    oldArrived.countDown()
                    // Hold the old login's answer until the new key is saved.
                    swapped.await(5, TimeUnit.SECONDS)
                    MockResponse().setResponseCode(200).setBody("<html>old</html>")
                        .addHeader("Set-Cookie", "autologinkeyV2=K0-rotated; path=/; secure; HttpOnly")
                }
                else -> {
                    confirmCookies += request.getHeader("Cookie").orEmpty()
                    MockResponse().setResponseCode(200).setBody("<html>forside</html>")
                        .addHeader("Set-Cookie", "autologinkeyV2=K2; path=/; secure; HttpOnly")
                }
            }
        }
        server.start()
        store = InMemoryCredentialStore()
        events = SessionEvents()
        engine = LectioHttpEngine(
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
                override fun remember(student: Student, reason: LastSchoolReason) = Unit
                override fun clear() = Unit
            },
            activityStore = InMemorySessionActivityStore(),
            foregroundState = AppForegroundState(elapsedRealtime = { 0L }),
            telemetry = SessionTelemetry(),
        )
        controller.installSession(student, LectioCredentials(autologinkey = "K0", sessionId = "S0"))
    }

    @After
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    @Test
    fun an_old_request_in_flight_cannot_write_the_old_key_back_over_the_new_login() = runBlocking {
        val finalizer = LoginSessionFinalizer(
            engine,
            store,
            controller,
            NoWebView(),
            forsideUrl = { gymId -> lectioUrl("/lectio/$gymId/forside.aspx") },
            invalidateInFlight = {
                events.bumpSessionGeneration()
                swapped.countDown()
            },
        )
        val old = async(Dispatchers.IO) {
            engine.execute(
                LectioRequest(
                    url = lectioUrl("/lectio/94/old.aspx"),
                    method = "GET",
                    priority = FetchPriority.Important,
                    studentId = student.studentId,
                ),
                store.loadCredentials(student.studentId)!!,
            )
        }
        assertTrue(oldArrived.await(5, TimeUnit.SECONDS))

        val creds = finalizer.finalize(student, LectioCredentials(autologinkey = "K1", sessionId = "S1"))
        old.await()

        val sent = confirmCookies.single()
        assertTrue("confirm presents the new login: $sent", sent.contains("autologinkeyV2=K1"))
        assertTrue("never the old chain: $sent", !sent.contains("K0"))
        assertEquals("K2", creds.autologinkey)
        assertEquals("K2", store.loadCredentials(student.studentId)!!.autologinkey)
    }
}
