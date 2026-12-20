package dk.betterlectio.android.core.lectio.session

import dk.betterlectio.android.core.analytics.SessionTelemetry
import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.core.model.Student
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

@OptIn(ExperimentalCoroutinesApi::class)
class SessionControllerTest {

    private class RecordingTelemetry : SessionTelemetry() {
        val calls = CopyOnWriteArrayList<String>()
        val lost = CopyOnWriteArrayList<Pair<String, SessionEvents.SessionDiagnostics?>>()
        override fun sessionLost(student: Student, detectionSource: String, diagnostics: SessionEvents.SessionDiagnostics?) {
            calls += "lost:$detectionSource"
            lost += detectionSource to diagnostics
        }
        override fun missingAuthenticatedStateOnLaunch() {
            calls += "missing_state"
        }
        override fun sessionRecovery(trigger: String, outcome: String, durationMs: Long) {
            calls += "recovery"
        }
        override fun resetIdentity() {
            calls += "reset"
        }
    }

    private class RecordingLastSchool : LastSchoolStore {
        val remembered = CopyOnWriteArrayList<LastSchoolReason>()
        override fun load(): LastSchoolHint? = null
        override fun save(hint: LastSchoolHint) = Unit
        override fun remember(student: Student, reason: LastSchoolReason) {
            remembered += reason
        }
        override fun clear() = Unit
    }

    /** Deletes are what the lazy path must never do. */
    private class WatchedCredentialStore(private val inner: InMemoryCredentialStore = InMemoryCredentialStore()) :
        CredentialStore by inner {
        val deletes = CopyOnWriteArrayList<String>()
        override fun deleteCredentials(studentId: String) {
            deletes += "creds"
            inner.deleteCredentials(studentId)
        }
        override fun deleteStudent() {
            deletes += "student"
            inner.deleteStudent()
        }
        override fun clearAll() {
            deletes += "all"
            inner.clearAll()
        }
    }

    private val student = Student(studentId = "s1", gymId = 94, name = "T", schoolName = "Skole")
    private lateinit var store: WatchedCredentialStore
    private lateinit var events: SessionEvents
    private lateinit var activity: InMemorySessionActivityStore
    private lateinit var foreground: AppForegroundState
    private lateinit var telemetry: RecordingTelemetry
    private lateinit var lastSchool: RecordingLastSchool
    private var offlineCleared = 0
    private var logoutCleared = 0
    private var clock = 1_000_000L

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        store = WatchedCredentialStore()
        events = SessionEvents()
        activity = InMemorySessionActivityStore()
        foreground = AppForegroundState(elapsedRealtime = { clock })
        telemetry = RecordingTelemetry()
        lastSchool = RecordingLastSchool()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun controller() = SessionController(
        credentialStore = store,
        sessionEvents = events,
        clearOfflineData = { offlineCleared++ },
        externalWiper = object : SessionExternalWiper {
            override suspend fun wipeExternalAuthState() = Unit
        },
        lastSchoolStore = lastSchool,
        activityStore = activity,
        foregroundState = foreground,
        telemetry = telemetry,
        clearOfflineDataOnLogout = { logoutCleared++ },
    )

    private fun storedLogin() {
        store.saveStudent(student)
        store.saveCredentials(LectioCredentials(autologinkey = "K0", sessionId = "S0"), student.studentId)
    }

    private fun awaitLost(count: Int = 1) = runBlocking {
        withTimeout(2_000) { while (telemetry.lost.size < count) delay(5) }
    }

    @Test
    fun lazy_restore_lets_a_cold_worker_see_the_student_silently() {
        storedLogin()
        val controller = controller()
        assertEquals(student, controller.currentStudent)
        assertTrue(controller.authState.value is AuthState.Authenticated)
        assertTrue("no analytics", telemetry.calls.isEmpty())
        assertTrue("no deletes", store.deletes.isEmpty())
        assertTrue("no last-school writes", lastSchool.remembered.isEmpty())
    }

    @Test
    fun lazy_restore_with_missing_credentials_stays_unauthenticated_and_silent() {
        store.saveStudent(student)
        val controller = controller()
        assertNull(controller.currentStudent)
        assertEquals(AuthState.Unauthenticated, controller.authState.value)
        assertTrue(telemetry.calls.isEmpty())
        assertTrue(store.deletes.isEmpty())
        assertTrue(lastSchool.remembered.isEmpty())
        assertNotNull("profile kept for MainActivity's restore", store.loadStudent())

        // Opening the app still cleans up and reports, exactly once.
        controller.restore()
        assertEquals(listOf("lost:missing_credentials_on_restore", "reset"), telemetry.calls.toList())
        assertEquals(listOf(LastSchoolReason.SESSION_EXPIRED), lastSchool.remembered.toList())
        assertNull(store.loadStudent())
    }

    @Test
    fun restore_is_idempotent() {
        storedLogin()
        val controller = controller()
        controller.currentStudent // lazy restore from a worker
        controller.restore()
        controller.restore()
        assertEquals(AuthState.Authenticated(student), controller.authState.value)
        assertTrue(telemetry.calls.isEmpty())
        assertTrue(store.deletes.isEmpty())
    }

    @Test
    fun only_an_explicit_logout_takes_the_drafts_wipe() {
        val controller = controller()
        controller.installSession(student, LectioCredentials(autologinkey = "K0", sessionId = "S0"))
        controller.clearSession()
        assertEquals(1, offlineCleared)
        assertEquals(0, logoutCleared)
        controller.installSession(student, LectioCredentials(autologinkey = "K0", sessionId = "S0"))
        controller.clearSession(explicitLogout = true)
        assertEquals(1, offlineCleared)
        assertEquals(1, logoutCleared)
    }

    @Test
    fun install_and_clear_bump_the_generation_and_record_the_login_start() {
        val controller = controller()
        val g0 = events.sessionGeneration
        controller.installSession(student, LectioCredentials(autologinkey = "K0", sessionId = "S0"))
        assertEquals(g0 + 1, events.sessionGeneration)
        assertNotNull(activity.sessionStartedAtMs(student.studentId))
        controller.clearSession()
        assertEquals(g0 + 2, events.sessionGeneration)
        assertNull("activity is per login", activity.sessionStartedAtMs(student.studentId))
    }

    @Test
    fun cold_start_death_is_reported_once_with_the_engines_diagnostics_first() {
        storedLogin()
        val controller = controller()
        controller.restore()
        val now = System.currentTimeMillis()
        activity.markVerified(student.studentId, now - 8 * 24 * 60 * 60_000L)
        activity.markSessionStarted(student.studentId, now - 10 * 24 * 60 * 60_000L)
        // Engine first (with its request diagnostics), then the cold-start probe's Dead.
        events.emitSessionExpired(
            "http_redirect_unilogin_broker",
            diagnostics = SessionEvents.SessionDiagnostics(
                idleMinutes = 8 * 24 * 60L,
                minutesSinceAutologinRotation = null,
                sessionLikelyStale = true,
                autologinRevoked = false,
            ),
        )
        events.emitSessionExpired("cold_start_validation")
        awaitLost()
        runBlocking { delay(50) }
        assertEquals("only one auth_session_lost", 1, telemetry.lost.size)
        val (source, d) = telemetry.lost.single()
        assertEquals("http_redirect_unilogin_broker", source)
        assertEquals(true, d!!.sessionLikelyStale)
        assertEquals("inactive", d.lossKind)
        assertEquals(10.0, d.sessionAgeDays!!, 0.01)
        assertEquals("cold", d.launchKind)
        assertEquals(SessionLossClassifier.LossKind.INACTIVE, activity.lastLoss()!!.kind)
        assertEquals(AuthState.Unauthenticated, controller.authState.value)
    }

    @Test
    fun diagnostics_carry_launch_kind_foreground_and_a_leftover_rotation_marker() {
        storedLogin()
        foreground.startObserving()
        foreground.activityCreated(1)
        foreground.activityStarted(1)
        foreground.activityStopped(isChangingConfigurations = false)
        clock += 30_000
        foreground.activityStarted(2) // second foreground entry: warm
        clock += 12_000
        foreground.activityStopped(isChangingConfigurations = false) // now in the background
        val controller = controller()
        controller.restore()
        // A previous process died mid-rotation; the next request found the marker.
        activity.markRotationInFlight(student.studentId, System.currentTimeMillis() - 5 * 60_000, budgetRotation = true)
        SessionActivityStore.takeInterruptedRotation(activity, student.studentId)

        events.emitSessionExpired("cold_start_validation")
        awaitLost()
        val d = telemetry.lost.single().second!!
        assertEquals("warm", d.launchKind)
        assertEquals(12L, d.secondsSinceOpen)
        assertEquals(true, d.inBackground)
        assertTrue(d.rotationInterrupted)
        assertNull("sessions from before this build have no age", d.sessionAgeDays)
        assertEquals("no age, no idle time, no broker: unknown", "unknown", d.lossKind)
        assertTrue(!activity.rotationInterruptedPending(student.studentId))
    }

    @Test
    fun broker_loss_is_classified_revoked_and_persisted() {
        storedLogin()
        val controller = controller()
        controller.restore()
        activity.markVerified(student.studentId, System.currentTimeMillis() - 3 * 60 * 60_000L)
        events.emitSessionExpired("http_redirect_unilogin_broker")
        awaitLost()
        assertEquals("revoked", telemetry.lost.single().second!!.lossKind)
        assertEquals(SessionLossClassifier.LossKind.REVOKED, activity.lastLoss()!!.kind)
    }

    @Test
    fun an_expiry_from_before_a_re_login_does_not_wipe_the_new_login() {
        storedLogin()
        val controller = controller()
        controller.restore()
        // A request of the old login started here...
        val oldGeneration = events.sessionGeneration
        // ...the day-26 re-login installs over it...
        controller.installSession(student, LectioCredentials(autologinkey = "K-new", sessionId = "S-new"))
        // ...and then its death arrives.
        events.emitSessionExpired("http_login_page", generation = oldGeneration)
        runBlocking { delay(100) }
        assertEquals(AuthState.Authenticated(student), controller.authState.value)
        assertEquals("K-new", store.loadCredentials(student.studentId)!!.autologinkey)
        assertTrue(telemetry.lost.isEmpty())

        // A death of the current login still wipes.
        events.emitSessionExpired("http_login_page", generation = events.sessionGeneration)
        awaitLost()
        assertEquals(AuthState.Unauthenticated, controller.authState.value)
    }
}
