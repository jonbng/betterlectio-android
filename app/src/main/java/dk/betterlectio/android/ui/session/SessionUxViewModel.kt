package dk.betterlectio.android.ui.session

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.betterlectio.android.core.lectio.auth.InPlaceLogin
import dk.betterlectio.android.core.lectio.session.AppForegroundState
import dk.betterlectio.android.core.lectio.session.AuthState
import dk.betterlectio.android.core.lectio.session.SessionActivityStore
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.lectio.session.SessionLifetimePolicy
import dk.betterlectio.android.core.lectio.session.SessionLossClassifier.LossKind
import dk.betterlectio.android.core.model.School
import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.ui.auth.ExternalLaunchAttempt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * What the session layer shows on top of the app.
 *
 * @param rootKey the saved-state key of the app's screens (`SessionUxHost`). It stays the same
 *   across a mid-use expiry, so the same student gets their screens back; it changes when the
 *   kept screens must be thrown away (somebody else logged in, or the student chose the login
 *   screen instead).
 * @param resume non-null while the resume dialog is up. The screens are then saved (navigation,
 *   scroll positions, `rememberSaveable` fields, `SavedStateHandle` drafts and the ViewModels
 *   themselves stay alive) instead of being replaced by the login screen.
 */
data class SessionUxState(
    val rootKey: String,
    val resume: ResumePrompt? = null,
    val lifetime: LifetimePrompt? = null,
    val reLogin: ReLogin? = null,
) {
    /** The app's screens are kept aside (not composed) while the resume dialog is up. */
    val rootHeld: Boolean get() = resume != null

    /** A session card or dialog is showing; any other card (notifications) waits. */
    val sessionCardVisible: Boolean get() = resume != null || lifetime != null
}

/** Lectio ended [student]'s login while the app was in use. */
data class ResumePrompt(
    val student: Student,
    val lossKind: LossKind?,
    val error: AppError? = null,
)

/** The day-26 heads-up. */
data class LifetimePrompt(
    val headsUp: SessionLifetimePolicy.HeadsUp,
    val error: AppError? = null,
)

/** A MitID login that runs over the kept screens. */
data class ReLogin(
    val school: School,
    val inPlace: InPlaceLogin,
    val loggingIn: Boolean = false,
    val awaitingApp: Boolean = false,
    val appSwitchError: String? = null,
)

/**
 * Activity-scoped. Turns session changes into the resume dialog or the lifetime heads-up and
 * runs the MitID login for both without leaving the screen the student is on.
 *
 * A **mid-use expiry** is the auth state dropping from a signed-in (non-demo) student to
 * signed out while this ViewModel watches, with a session loss recorded after that student
 * was seen signed in. A voluntary logout records no loss; a cold start without a session
 * never had a signed-in student here. Both keep showing the login screen as before.
 */
@HiltViewModel
class SessionUxViewModel internal constructor(
    sessionController: SessionController,
    private val activityStore: SessionActivityStore,
    private val foreground: AppForegroundState,
    private val promptStore: SessionLifetimePromptStore,
    private val login: InPlaceLoginRunner,
    private val nowMs: () -> Long,
    private val newRootKey: () -> String,
) : ViewModel() {

    @Inject
    constructor(
        sessionController: SessionController,
        activityStore: SessionActivityStore,
        foreground: AppForegroundState,
        promptStore: SharedPrefsSessionLifetimePromptStore,
        login: DefaultInPlaceLoginRunner,
    ) : this(
        sessionController,
        activityStore,
        foreground,
        promptStore,
        login,
        System::currentTimeMillis,
        { "app-" + UUID.randomUUID() },
    )

    private val _state = MutableStateFlow(SessionUxState(rootKey = newRootKey()))
    val state: StateFlow<SessionUxState> = _state.asStateFlow()

    private var signedIn: Student? = null
    private var signedInSinceMs = 0L
    private val installInFlight = AtomicBoolean(false)
    /** The WebView jar is being emptied before the MitID dialog opens. */
    private val preparing = AtomicBoolean(false)
    private var debugAgeDays: Double? = null

    init {
        // Main.immediate: this update lands in the same main-thread task as the app root's own
        // auth-state collection, so the host removes the root before it can swap to login.
        sessionController.authState.onEach { onAuthState(it) }.launchIn(viewModelScope)
    }

    private fun onAuthState(auth: AuthState) {
        when (auth) {
            AuthState.Loading -> Unit
            is AuthState.Authenticated -> {
                resolveResume(auth.student)
                signedIn = auth.student
                signedInSinceMs = nowMs()
            }
            AuthState.Unauthenticated -> {
                val previous = signedIn
                signedIn = null
                val loss = activityStore.lastLoss()
                val midUse = previous != null && !previous.isDemo &&
                    loss != null && loss.atMs >= signedInSinceMs
                _state.update { s ->
                    if (midUse) {
                        s.copy(
                            resume = ResumePrompt(previous!!, loss!!.kind),
                            lifetime = null,
                            reLogin = null,
                        )
                    } else {
                        s.copy(lifetime = null, reLogin = if (s.resume != null) s.reLogin else null)
                    }
                }
            }
        }
    }

    /** A login finished while the resume dialog was up: same student gets the kept screens back. */
    private fun resolveResume(student: Student) {
        val resume = _state.value.resume ?: return
        _state.update { s ->
            if (student.studentId == resume.student.studentId) {
                s.copy(resume = null, reLogin = null)
            } else {
                // Somebody else: the old student's session was already wiped when Lectio ended
                // it; drop their kept screens too so nothing of theirs is shown.
                s.copy(resume = null, reLogin = null, rootKey = newRootKey())
            }
        }
    }

    // region Lifetime heads-up

    /** Run while the activity is resumed: waits out the first 20 s of the foreground, then checks once. */
    suspend fun watchLifetimePrompt() {
        val since = foreground.secondsSinceOpen() ?: 0L
        val waitSeconds = (SessionLifetimePolicy.MIN_SECONDS_IN_FOREGROUND - since).coerceAtLeast(0L)
        delay(waitSeconds * 1_000 + 250)
        evaluateLifetimePrompt()
    }

    fun evaluateLifetimePrompt() {
        val student = signedIn ?: return
        val current = _state.value
        if (current.resume != null || current.lifetime != null || current.reLogin != null) return
        val now = nowMs()
        val override = debugAgeDays
        val age = override
            ?: SessionLifetimePolicy.ageDays(activityStore.sessionStartedAtMs(student.studentId), now)
        val show = SessionLifetimePolicy.shouldShow(
            sessionAgeDays = age,
            lastShownAtMs = if (override != null) null else promptStore.lastShownAtMs(),
            nowMs = now,
            secondsSinceOpen = foreground.secondsSinceOpen(),
            isDemo = student.isDemo && override == null,
        )
        if (!show || age == null) return
        debugAgeDays = null
        promptStore.markShown(now)
        _state.update { it.copy(lifetime = LifetimePrompt(SessionLifetimePolicy.headsUp(age))) }
    }

    fun dismissLifetimePrompt() {
        if (_state.value.reLogin?.loggingIn == true) return
        _state.update { it.copy(lifetime = null, reLogin = null) }
    }

    /** [Log ind nu]: a MitID re-login while the current login is still installed. */
    fun startLifetimeLogin() {
        val student = signedIn ?: return
        if (_state.value.lifetime == null) return
        if (student.isDemo) {
            // Only reachable through the debug override: there is nothing to log into.
            dismissLifetimePrompt()
            return
        }
        start(
            school = student.school(),
            inPlace = InPlaceLogin(
                studentId = student.studentId,
                trigger = InPlaceLogin.TRIGGER_LIFETIME_PROMPT,
                requireSameStudent = true,
            ),
        )
    }

    // endregion

    // region Resume dialog

    /** [Log ind igen] on the resume dialog. */
    fun startResumeLogin() {
        val resume = _state.value.resume ?: return
        if (resume.student.isDemo) {
            // Only reachable through the debug trigger: "log in" as the same demo student.
            resolveResume(resume.student)
            return
        }
        start(
            school = resume.student.school(),
            inPlace = InPlaceLogin(
                studentId = resume.student.studentId,
                trigger = InPlaceLogin.TRIGGER_EXPIRY_DIALOG,
                requireSameStudent = false,
            ),
        )
    }

    /** "Vælg anden skole": give up the kept screens and show the normal login screen. */
    fun leaveResumeForLoginScreen() {
        if (_state.value.reLogin?.loggingIn == true) return
        _state.update { it.copy(resume = null, reLogin = null, rootKey = newRootKey()) }
    }

    // endregion

    // region MitID

    private fun start(school: School, inPlace: InPlaceLogin) {
        if (_state.value.reLogin != null) return
        if (!preparing.compareAndSet(false, true)) return
        installInFlight.set(false)
        viewModelScope.launch {
            // The dialog's WebView must not present a Lectio key from an earlier login: the
            // app may have rotated it since (see InPlaceLoginRunner.clearWebViewCookies).
            val cleared = try {
                login.clearWebViewCookies()
                null
            } catch (e: CancellationException) {
                preparing.set(false)
                throw e
            } catch (e: Exception) {
                e
            }
            preparing.set(false)
            if (cleared != null) {
                // Without an empty jar the dialog is not safe to open; show the error instead.
                val error = AppError.Unknown(cleared.message, cleared)
                _state.update {
                    it.copy(
                        lifetime = it.lifetime?.copy(error = error),
                        resume = it.resume?.copy(error = error),
                    )
                }
                return@launch
            }
            val current = _state.value
            val cardStillUp = when (inPlace.trigger) {
                InPlaceLogin.TRIGGER_LIFETIME_PROMPT -> current.lifetime != null
                else -> current.resume != null
            }
            if (!cardStillUp || current.reLogin != null) return@launch
            login.onStarted(inPlace.trigger)
            _state.update {
                it.copy(
                    reLogin = ReLogin(school = school, inPlace = inPlace),
                    lifetime = it.lifetime?.copy(error = null),
                    resume = it.resume?.copy(error = null),
                )
            }
        }
    }

    fun onMitIdDismissed() {
        if (_state.value.reLogin?.loggingIn == true) return
        installInFlight.set(false)
        _state.update { it.copy(reLogin = null) }
    }

    fun onMitIdLoginDetected() {
        _state.update { s ->
            s.copy(reLogin = s.reLogin?.copy(loggingIn = true, awaitingApp = false, appSwitchError = null))
        }
    }

    fun onMitIdAppSwitchLaunched(@Suppress("UNUSED_PARAMETER") attempt: ExternalLaunchAttempt) {
        _state.update { s -> s.copy(reLogin = s.reLogin?.copy(awaitingApp = true, appSwitchError = null)) }
    }

    fun onMitIdAppSwitchFailed(url: String) {
        _state.update { s -> s.copy(reLogin = s.reLogin?.copy(appSwitchError = url, awaitingApp = false)) }
    }

    fun clearMitIdAppSwitchError() {
        _state.update { s -> s.copy(reLogin = s.reLogin?.copy(appSwitchError = null)) }
    }

    fun onMitIdLoginComplete(callbackUrl: String) {
        val reLogin = _state.value.reLogin ?: return
        // onPageFinished and onResume can both report the same success.
        if (!installInFlight.compareAndSet(false, true)) return
        _state.update { s -> s.copy(reLogin = s.reLogin?.copy(loggingIn = true)) }
        viewModelScope.launch {
            val result = login.complete(reLogin.school, callbackUrl, reLogin.inPlace)
            installInFlight.set(false)
            when (result) {
                is AppResult.Success -> {
                    if (reLogin.inPlace.trigger == InPlaceLogin.TRIGGER_LIFETIME_PROMPT) {
                        _state.update { it.copy(reLogin = null, lifetime = null) }
                    } else {
                        _state.update { it.copy(reLogin = null) }
                        resolveResume(result.data)
                    }
                }
                is AppResult.Failure -> {
                    if (reLogin.inPlace.requireSameStudent && result.error == AppError.Unauthorized) {
                        // Somebody else logged in from this student's heads-up. Nothing of the
                        // new login was persisted; run the existing logout wipe so the next
                        // login starts clean.
                        _state.update { it.copy(reLogin = null, lifetime = null) }
                        login.logout()
                    } else {
                        // The login may have failed after its key was saved (the confirm
                        // request); the finalizer empties the jar then. Empty it here too, so
                        // no path out of this card (the login screen included) finds a key
                        // of this attempt in the WebView.
                        try {
                            login.clearWebViewCookies()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // The next dialog clears again before it opens.
                        }
                        login.onFailed(reLogin.inPlace.trigger, result.error)
                        _state.update {
                            it.copy(
                                reLogin = null,
                                lifetime = it.lifetime?.copy(error = result.error),
                                resume = it.resume?.copy(error = result.error),
                            )
                        }
                    }
                }
            }
        }
    }

    // endregion

    /**
     * Debug builds only (MainActivity checks `BuildConfig.DEBUG`): fake a session age for the
     * heads-up, or show the resume dialog for a loss kind, so both can be seen in demo mode.
     */
    fun applyDebugOverrides(sessionAgeDays: Int?, lossKind: String?) {
        sessionAgeDays?.let { debugAgeDays = it.toDouble() }
        if (lossKind != null) {
            val student = signedIn ?: return
            _state.update {
                it.copy(
                    resume = ResumePrompt(student, LossKind.fromWire(lossKind)),
                    lifetime = null,
                    reLogin = null,
                )
            }
        }
    }

    private fun Student.school(): School =
        School(id = gymId, name = schoolName?.takeIf { it.isNotBlank() } ?: "Gymnasium")
}
