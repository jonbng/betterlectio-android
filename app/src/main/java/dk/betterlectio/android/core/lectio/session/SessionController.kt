package dk.betterlectio.android.core.lectio.session

import dk.betterlectio.android.core.analytics.SessionTelemetry
import dk.betterlectio.android.core.cache.OfflineDataCleaner
import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.core.model.Student
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

sealed class AuthState {
    data object Loading : AuthState()
    data object Unauthenticated : AuthState()
    data class Authenticated(val student: Student) : AuthState()
}

/**
 * Owns current auth state for the process.
 * Install after MitID cookie capture; restore on cold start.
 *
 * iOS parity: AuthenticationViewModel.handleSessionExpired — on definitive death clear
 * local session **and** wipe WebView/Supabase so the next MitID login is clean.
 *
 * The only place that reports `auth_session_lost`: every reporter (engine, cold-start probe,
 * missing credentials) goes through [SessionEvents.emitSessionExpired], and this class adds
 * launch kind, foreground, session age, rotation-interrupted and loss kind before capturing.
 */
@Singleton
class SessionController internal constructor(
    private val credentialStore: CredentialStore,
    private val sessionEvents: SessionEvents,
    private val clearOfflineData: () -> Unit,
    private val externalWiper: SessionExternalWiper,
    private val lastSchoolStore: LastSchoolStore,
    private val activityStore: SessionActivityStore,
    private val foregroundState: AppForegroundState,
    private val telemetry: SessionTelemetry,
    /** An explicit logout: [clearOfflineData] plus message drafts and the outbox. */
    private val clearOfflineDataOnLogout: () -> Unit = clearOfflineData,
) {
    @Inject
    constructor(
        credentialStore: CredentialStore,
        sessionEvents: SessionEvents,
        offlineDataCleaner: OfflineDataCleaner,
        externalWiper: SessionExternalWiper,
        lastSchoolStore: LastSchoolStore,
        activityStore: SessionActivityStore,
        foregroundState: AppForegroundState,
        telemetry: SessionTelemetry,
    ) : this(
        credentialStore,
        sessionEvents,
        { offlineDataCleaner.clearAll(includeDrafts = false) },
        externalWiper,
        lastSchoolStore,
        activityStore,
        foregroundState,
        telemetry,
        { offlineDataCleaner.clearAll(includeDrafts = true) },
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val restoreLock = Any()

    private val _authState = MutableStateFlow<AuthState>(AuthState.Loading)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    /**
     * The signed-in student. In a process that no activity has started yet (WorkManager, the
     * Wear listener) this restores silently from [CredentialStore] first, so background work
     * sees the student; [restore] from MainActivity keeps the cleanup and the analytics.
     */
    val currentStudent: Student?
        get() {
            if (_authState.value == AuthState.Loading) restoreSilently()
            return (authState.value as? AuthState.Authenticated)?.student
        }

    init {
        sessionEvents.sessionExpired
            .onEach { signal ->
                signal.recovery?.let {
                    telemetry.sessionRecovery(it.trigger, it.outcome, it.durationMs)
                }
                handleSessionExpired(signal.detectionSource, signal.diagnostics, signal.generation)
            }
            .launchIn(scope)
        sessionEvents.sessionRecovery
            .onEach { signal ->
                telemetry.sessionRecovery(signal.trigger, signal.outcome, signal.durationMs)
            }
            .launchIn(scope)
    }

    /**
     * iOS AuthenticationViewModel.handleSessionExpired — idempotent.
     */
    private fun handleSessionExpired(
        detectionSource: String,
        diagnostics: SessionEvents.SessionDiagnostics? = null,
        generation: Long? = null,
    ) {
        if (generation != null && generation != sessionEvents.sessionGeneration) {
            // The request that saw the death belonged to a session that has since been
            // replaced (the day-26 re-login installs over the old one) or cleared. Wiping now
            // would end the fresh login for a death of the old one.
            Timber.w("Ignoring a session expiry from an older session (%s)", detectionSource)
            return
        }
        val student = currentStudent
        if (student?.isDemo == true) return
        if (_authState.value !is AuthState.Authenticated && student == null) {
            // Already signed out — still wipe residual external jars.
            ioScope.launch {
                runCatching { externalWiper.wipeExternalAuthState() }
            }
            return
        }
        Timber.w("Session expired — full wipe (store + WebView + Supabase)")
        student?.let {
            lastSchoolStore.remember(it, LastSchoolReason.SESSION_EXPIRED)
            // Canonical unexpected-session-death signal shared by every platform.
            reportSessionLost(it, detectionSource, diagnostics)
        }
        telemetry.resetIdentity()
        clearSession(keepStudentProfile = false)
        ioScope.launch {
            runCatching { externalWiper.wipeExternalAuthState() }
                .onFailure { Timber.w(it, "External wipe after session expiry failed") }
        }
    }

    /**
     * Completes [diagnostics] with what only the app knows, classifies the loss, remembers it
     * for the login screen and captures `auth_session_lost`.
     */
    private fun reportSessionLost(
        student: Student,
        detectionSource: String,
        diagnostics: SessionEvents.SessionDiagnostics?,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val studentId = student.studentId
        val lastVerified = activityStore.lastVerifiedAtMs(studentId)
        val sinceVerified = lastVerified?.let { nowMs - it }
        val sessionAgeDays = activityStore.sessionStartedAtMs(studentId)
            ?.let { (nowMs - it).coerceAtLeast(0L).toDouble() / SessionTimings.DAY_MILLIS }
        SessionActivityStore.takeInterruptedRotation(activityStore, studentId, nowMs)
        val interrupted = activityStore.rotationInterruptedPending(studentId)
        val base = diagnostics ?: SessionEvents.SessionDiagnostics(
            idleMinutes = sinceVerified?.let { it / 60_000 },
            minutesSinceAutologinRotation = activityStore.lastAutologinRotationAtMs(studentId)
                ?.let { (nowMs - it) / 60_000 },
            sessionLikelyStale = SessionActivityStore.isLikelyStale(lastVerified, nowMs),
            autologinRevoked = false,
        )
        val lossKind = SessionLossClassifier.classify(
            sessionAgeDays = sessionAgeDays,
            msSinceLastVerified = sinceVerified,
            autologinRevoked = base.autologinRevoked,
            brokerRedirect = detectionSource.contains("unilogin_broker"),
        )
        val full = base.copy(
            launchKind = if (foregroundState.foregroundEntriesThisProcess <= 1) "cold" else "warm",
            secondsSinceOpen = foregroundState.secondsSinceOpen(),
            inBackground = !foregroundState.isForeground,
            sessionAgeDays = sessionAgeDays?.let { Math.round(it * 100) / 100.0 },
            rotationInterrupted = interrupted,
            lossKind = lossKind.wire,
        )
        activityStore.recordLoss(lossKind, nowMs)
        if (interrupted) activityStore.setRotationInterruptedPending(studentId, false)
        telemetry.sessionLost(student, detectionSource, full)
    }

    /**
     * Loud restore for MainActivity: also cleans up a student whose credentials are gone and
     * reports it. Idempotent: a state that already matches the store is left alone, so a lazy
     * restore that ran first (a worker in the same process) or an activity recreate changes
     * nothing.
     */
    fun restore() = synchronized(restoreLock) {
        (_authState.value as? AuthState.Authenticated)?.student?.let { current ->
            val stored = credentialStore.loadStudent()
            if (stored?.studentId == current.studentId &&
                (current.isDemo || hasUsableCredentials(current.studentId))
            ) {
                return@synchronized
            }
        }
        val student = credentialStore.loadStudent()
        if (student == null) {
            telemetry.missingAuthenticatedStateOnLaunch()
            _authState.value = AuthState.Unauthenticated
            return@synchronized
        }
        if (student.isDemo) {
            _authState.value = AuthState.Authenticated(student)
            return@synchronized
        }
        if (!hasUsableCredentials(student.studentId)) {
            lastSchoolStore.remember(student, LastSchoolReason.SESSION_EXPIRED)
            reportSessionLost(student, "missing_credentials_on_restore", diagnostics = null)
            telemetry.resetIdentity()
            credentialStore.deleteStudent()
            _authState.value = AuthState.Unauthenticated
            return@synchronized
        }
        _authState.value = AuthState.Authenticated(student)
    }

    /**
     * Silent restore for [currentStudent]: no analytics, no deletes, no last-school writes.
     * Missing credentials leave the state Unauthenticated; MainActivity's [restore] still
     * cleans up and reports when the app is opened.
     */
    private fun restoreSilently() = synchronized(restoreLock) {
        if (_authState.value != AuthState.Loading) return@synchronized
        val student = credentialStore.loadStudent()
        _authState.value = when {
            student == null -> AuthState.Unauthenticated
            student.isDemo -> AuthState.Authenticated(student)
            hasUsableCredentials(student.studentId) -> AuthState.Authenticated(student)
            else -> AuthState.Unauthenticated
        }
    }

    private fun hasUsableCredentials(studentId: String): Boolean =
        credentialStore.loadCredentials(studentId)?.autologinkey?.isNotEmpty() == true

    fun installSession(student: Student, credentials: LectioCredentials?) {
        sessionEvents.bumpSessionGeneration()
        credentialStore.saveStudent(student)
        if (credentials != null && !student.isDemo) {
            credentialStore.saveCredentials(credentials, student.studentId)
            // A real login: its age drives the ~30-day lifetime classification.
            activityStore.markSessionStarted(student.studentId)
        }
        // Keep last-school hint fresh for the next logout / expiry (non-demo only).
        if (!student.isDemo) {
            lastSchoolStore.remember(student, LastSchoolReason.LOGGED_OUT)
        }
        _authState.value = AuthState.Authenticated(student)
        Timber.i(
            "Session installed for studentId=%s gymId=%s demo=%s",
            student.studentId,
            student.gymId,
            student.isDemo,
        )
    }

    fun installDemoSession() {
        sessionEvents.bumpSessionGeneration()
        val demo = Student.Demo
        credentialStore.clearAll()
        credentialStore.saveStudent(demo)
        _authState.value = AuthState.Authenticated(demo)
    }

    /**
     * @param explicitLogout the student chose to log out: drafts and the outbox are wiped too.
     * A session loss leaves it false, so what they typed survives the re-login.
     */
    fun clearSession(keepStudentProfile: Boolean = false, explicitLogout: Boolean = false) {
        sessionEvents.bumpSessionGeneration()
        val student = credentialStore.loadStudent()
        if (student != null && !student.isDemo) {
            credentialStore.deleteCredentials(student.studentId)
            activityStore.clear(student.studentId)
        }
        if (!keepStudentProfile) {
            credentialStore.deleteStudent()
        }
        if (explicitLogout) clearOfflineDataOnLogout() else clearOfflineData()
        _authState.value = AuthState.Unauthenticated
    }

    fun loadCredentialsForCurrentStudent(): LectioCredentials? {
        val student = currentStudent ?: return null
        if (student.isDemo) return null
        return credentialStore.loadCredentials(student.studentId)
    }
}
