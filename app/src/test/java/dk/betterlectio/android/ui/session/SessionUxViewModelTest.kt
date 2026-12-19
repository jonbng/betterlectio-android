package dk.betterlectio.android.ui.session

import dk.betterlectio.android.core.analytics.SessionTelemetry
import dk.betterlectio.android.core.lectio.auth.InPlaceLogin
import dk.betterlectio.android.core.lectio.model.LectioCredentials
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
import dk.betterlectio.android.core.lectio.session.SessionLifetimePolicy.HeadsUp
import dk.betterlectio.android.core.lectio.session.SessionLossClassifier.LossKind
import dk.betterlectio.android.core.model.School
import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [SessionUxViewModel] against a real [SessionController] (fake stores, no network): what the
 * session layer shows, and whether the app's screens are kept, for each way a session ends.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionUxViewModelTest {

    /** Stands in for MitID + `AuthSessionInstaller`: installs whoever "logged in". */
    private inner class FakeLogin : InPlaceLoginRunner {
        val started = mutableListOf<String>()
        val completed = mutableListOf<InPlaceLogin>()
        val failed = mutableListOf<Pair<String, AppError>>()
        var logouts = 0
        var nextStudent: Student = student
        var nextError: AppError? = null
        /** What happened to the WebView jar and the dialog, in order. */
        val steps = mutableListOf<String>()
        var clearFails = false

        override fun onStarted(trigger: String) {
            started += trigger
            steps += "dialog:$trigger"
        }

        override suspend fun clearWebViewCookies() {
            if (clearFails) throw IllegalStateException("no WebView")
            steps += "jar_cleared"
        }

        override suspend fun complete(school: School, callbackUrl: String, inPlace: InPlaceLogin): AppResult<Student> {
            completed += inPlace
            nextError?.let { return AppResult.Failure(it) }
            if (inPlace.requireSameStudent && nextStudent.studentId != inPlace.studentId) {
                return AppResult.Failure(AppError.Unauthorized)
            }
            controller.installSession(nextStudent, LectioCredentials(autologinkey = "K-new", sessionId = "S-new"))
            return AppResult.Success(nextStudent)
        }

        override fun onFailed(trigger: String, error: AppError) {
            failed += trigger to error
        }

        override fun logout() {
            logouts++
            controller.clearSession()
        }
    }

    private val student = Student(studentId = "s1", gymId = 94, name = "T", schoolName = "Skole")
    private val other = Student(studentId = "s2", gymId = 94, name = "U", schoolName = "Skole")
    private val dayMs = 24 * 60 * 60 * 1000L

    private lateinit var store: InMemoryCredentialStore
    private lateinit var events: SessionEvents
    private lateinit var activity: InMemorySessionActivityStore
    private lateinit var foreground: AppForegroundState
    private lateinit var controller: SessionController
    private lateinit var prompts: InMemorySessionLifetimePromptStore
    private lateinit var login: FakeLogin
    private var elapsed = 10_000_000L
    private var keys = 0

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        store = InMemoryCredentialStore()
        events = SessionEvents()
        activity = InMemorySessionActivityStore()
        foreground = AppForegroundState(elapsedRealtime = { elapsed })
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
            activityStore = activity,
            foregroundState = foreground,
            telemetry = object : SessionTelemetry() {
                override fun sessionLost(
                    student: Student,
                    detectionSource: String,
                    diagnostics: SessionEvents.SessionDiagnostics?,
                ) = Unit
                override fun resetIdentity() = Unit
                override fun missingAuthenticatedStateOnLaunch() = Unit
            },
        )
        prompts = InMemorySessionLifetimePromptStore()
        login = FakeLogin()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = SessionUxViewModel(
        sessionController = controller,
        activityStore = activity,
        foreground = foreground,
        promptStore = prompts,
        login = login,
        nowMs = System::currentTimeMillis,
        newRootKey = { "root-${++keys}" },
    )

    private fun signIn(who: Student = student) {
        controller.installSession(who, LectioCredentials(autologinkey = "K0", sessionId = "S0"))
    }

    /** The app is in the foreground and has been for [seconds]. */
    private fun inForegroundFor(seconds: Long) {
        foreground.activityCreated(1)
        foreground.activityStarted(1)
        elapsed += seconds * 1_000
    }

    /** Lectio ends the session the way the engine reports it (canonical login page). */
    private fun lectioEndsSession() = runBlocking {
        events.emitSessionExpired(detectionSource = "http_login_page")
        withTimeout(2_000) { while (controller.authState.value != AuthState.Unauthenticated) delay(5) }
    }

    @Test
    fun mid_use_expiry_keeps_the_root_and_shows_the_resume_dialog() {
        signIn()
        // Lectio had not answered for a week: the inactivity limit.
        activity.markVerified(student.studentId, System.currentTimeMillis() - 7 * dayMs)
        val vm = viewModel()
        val keyBefore = vm.state.value.rootKey
        assertFalse(vm.state.value.rootHeld)

        lectioEndsSession()

        val state = vm.state.value
        assertTrue("screens are kept aside, not replaced by the login screen", state.rootHeld)
        assertEquals(keyBefore, state.rootKey)
        assertEquals(student, state.resume!!.student)
        assertEquals(LossKind.INACTIVE, state.resume!!.lossKind)
        assertEquals(
            SessionResumeCopy.Copy(
                dk.betterlectio.android.R.string.login_resume_inactive_title,
                dk.betterlectio.android.R.string.login_resume_inactive_subtitle,
            ),
            SessionResumeCopy.forLoss(state.resume!!.lossKind),
        )
    }

    @Test
    fun same_student_logging_in_again_gets_the_kept_screens_back() {
        signIn()
        val vm = viewModel()
        val key = vm.state.value.rootKey
        lectioEndsSession()

        vm.startResumeLogin()
        assertEquals(listOf(InPlaceLogin.TRIGGER_EXPIRY_DIALOG), login.started)
        assertNotNull(vm.state.value.reLogin)
        vm.onMitIdLoginComplete("https://www.lectio.dk/lectio/94/forside.aspx")

        val state = vm.state.value
        assertNull(state.resume)
        assertNull(state.reLogin)
        assertFalse(state.rootHeld)
        assertEquals("same key: the saved screens are restored", key, state.rootKey)
        assertFalse(login.completed.single().requireSameStudent)
        assertEquals(AuthState.Authenticated(student), controller.authState.value)
        assertEquals("K-new", store.loadCredentials(student.studentId)!!.autologinkey)
    }

    @Test
    fun a_different_student_logging_in_drops_the_kept_screens() {
        signIn()
        val vm = viewModel()
        val key = vm.state.value.rootKey
        lectioEndsSession()
        login.nextStudent = other

        vm.startResumeLogin()
        vm.onMitIdLoginComplete("cb")

        val state = vm.state.value
        assertNull(state.resume)
        assertFalse(state.rootHeld)
        assertTrue("a new key: the old student's screens are thrown away", key != state.rootKey)
        assertEquals(AuthState.Authenticated(other), controller.authState.value)
    }

    @Test
    fun a_failed_login_keeps_the_dialog_with_the_error() {
        signIn()
        val vm = viewModel()
        lectioEndsSession()
        login.nextError = AppError.Offline

        vm.startResumeLogin()
        vm.onMitIdLoginComplete("cb")

        val state = vm.state.value
        assertTrue(state.rootHeld)
        assertEquals(AppError.Offline, state.resume!!.error)
        assertNull(state.reLogin)
        assertEquals(listOf(InPlaceLogin.TRIGGER_EXPIRY_DIALOG to AppError.Offline), login.failed)
    }

    @Test
    fun choosing_the_login_screen_drops_the_kept_screens() {
        signIn()
        val vm = viewModel()
        val key = vm.state.value.rootKey
        lectioEndsSession()

        vm.leaveResumeForLoginScreen()

        assertFalse(vm.state.value.rootHeld)
        assertTrue(key != vm.state.value.rootKey)
    }

    @Test
    fun voluntary_logout_shows_the_login_screen_as_before() {
        signIn()
        val vm = viewModel()
        controller.clearSession()
        assertNull(vm.state.value.resume)
        assertFalse(vm.state.value.rootHeld)
    }

    @Test
    fun cold_start_without_a_session_shows_the_login_screen_as_before() {
        controller.restore()
        val vm = viewModel()
        assertEquals(AuthState.Unauthenticated, controller.authState.value)
        assertNull(vm.state.value.resume)
    }

    @Test
    fun a_loss_recorded_before_this_sign_in_is_not_a_mid_use_expiry() {
        activity.recordLoss(LossKind.LIFETIME, System.currentTimeMillis() - dayMs)
        signIn()
        val vm = viewModel()
        controller.clearSession()
        assertNull(vm.state.value.resume)
    }

    @Test
    fun day_27_login_shows_the_heads_up_once_after_20_seconds() {
        signIn()
        activity.markSessionStarted(student.studentId, System.currentTimeMillis() - 27 * dayMs)
        val vm = viewModel()

        inForegroundFor(seconds = 19)
        vm.evaluateLifetimePrompt()
        assertNull("not in the first 20 s", vm.state.value.lifetime)

        elapsed += 2_000
        vm.evaluateLifetimePrompt()
        assertEquals(HeadsUp.DaysLeft(3), vm.state.value.lifetime!!.headsUp)
        assertNotNull(prompts.lastShownAtMs())

        vm.dismissLifetimePrompt()
        vm.evaluateLifetimePrompt()
        assertNull("not again within 20 h", vm.state.value.lifetime)
    }

    @Test
    fun day_25_login_shows_nothing() {
        signIn()
        activity.markSessionStarted(student.studentId, System.currentTimeMillis() - 25 * dayMs)
        val vm = viewModel()
        inForegroundFor(seconds = 60)
        vm.evaluateLifetimePrompt()
        assertNull(vm.state.value.lifetime)
    }

    @Test
    fun heads_up_login_as_the_same_student_installs_the_new_key_in_place() {
        signIn()
        activity.markSessionStarted(student.studentId, System.currentTimeMillis() - 29 * dayMs)
        val vm = viewModel()
        val key = vm.state.value.rootKey
        inForegroundFor(seconds = 30)
        vm.evaluateLifetimePrompt()
        assertEquals(HeadsUp.Soon, vm.state.value.lifetime!!.headsUp)

        vm.startLifetimeLogin()
        assertEquals(listOf(InPlaceLogin.TRIGGER_LIFETIME_PROMPT), login.started)
        vm.onMitIdLoginComplete("cb")

        val state = vm.state.value
        assertNull(state.lifetime)
        assertNull(state.reLogin)
        assertEquals(key, state.rootKey)
        assertTrue(login.completed.single().requireSameStudent)
        assertEquals("K-new", store.loadCredentials(student.studentId)!!.autologinkey)
        assertEquals(AuthState.Authenticated(student), controller.authState.value)
    }

    @Test
    fun heads_up_login_as_somebody_else_runs_the_logout_wipe() {
        signIn()
        activity.markSessionStarted(student.studentId, System.currentTimeMillis() - 27 * dayMs)
        val vm = viewModel()
        inForegroundFor(seconds = 30)
        vm.evaluateLifetimePrompt()
        login.nextStudent = other

        vm.startLifetimeLogin()
        vm.onMitIdLoginComplete("cb")

        assertEquals(1, login.logouts)
        assertEquals(AuthState.Unauthenticated, controller.authState.value)
        assertNull("the other student was never installed", store.loadCredentials(other.studentId))
        assertNull(vm.state.value.lifetime)
        assertNull("a logout is not a mid-use expiry", vm.state.value.resume)
    }

    @Test
    fun expiry_while_the_heads_up_shows_replaces_it_with_the_resume_dialog() {
        signIn()
        activity.markSessionStarted(student.studentId, System.currentTimeMillis() - 27 * dayMs)
        val vm = viewModel()
        inForegroundFor(seconds = 30)
        vm.evaluateLifetimePrompt()
        assertNotNull(vm.state.value.lifetime)

        lectioEndsSession()

        assertNull(vm.state.value.lifetime)
        assertNotNull(vm.state.value.resume)
        assertTrue(vm.state.value.sessionCardVisible)
    }

    @Test
    fun demo_never_shows_the_heads_up_without_the_debug_override() {
        controller.installDemoSession()
        val vm = viewModel()
        inForegroundFor(seconds = 30)
        vm.evaluateLifetimePrompt()
        assertNull(vm.state.value.lifetime)

        vm.applyDebugOverrides(sessionAgeDays = 26, lossKind = null)
        vm.evaluateLifetimePrompt()
        assertEquals(HeadsUp.DaysLeft(4), vm.state.value.lifetime!!.headsUp)
    }

    @Test
    fun the_webview_jar_is_emptied_before_the_heads_up_opens_the_mitid_dialog() {
        signIn()
        activity.markSessionStarted(student.studentId, System.currentTimeMillis() - 27 * dayMs)
        val vm = viewModel()
        inForegroundFor(seconds = 30)
        vm.evaluateLifetimePrompt()

        vm.startLifetimeLogin()

        assertNotNull(vm.state.value.reLogin)
        assertEquals(listOf("jar_cleared", "dialog:${InPlaceLogin.TRIGGER_LIFETIME_PROMPT}"), login.steps)
    }

    @Test
    fun a_failed_heads_up_login_empties_the_jar_and_the_retry_empties_it_again_first() {
        signIn()
        activity.markSessionStarted(student.studentId, System.currentTimeMillis() - 27 * dayMs)
        val vm = viewModel()
        inForegroundFor(seconds = 30)
        vm.evaluateLifetimePrompt()
        login.nextError = AppError.Offline

        vm.startLifetimeLogin()
        vm.onMitIdLoginComplete("cb")
        assertEquals(AppError.Offline, vm.state.value.lifetime!!.error)
        assertNull(vm.state.value.reLogin)

        login.steps.clear()
        vm.startLifetimeLogin()
        assertEquals(listOf("jar_cleared", "dialog:${InPlaceLogin.TRIGGER_LIFETIME_PROMPT}"), login.steps)
    }

    @Test
    fun the_dialog_stays_closed_when_the_jar_cannot_be_emptied() {
        signIn()
        val vm = viewModel()
        lectioEndsSession()
        login.clearFails = true

        vm.startResumeLogin()

        assertNull(vm.state.value.reLogin)
        assertTrue(login.started.isEmpty())
        assertNotNull(vm.state.value.resume!!.error)
    }
}
