package dk.betterlectio.android.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.posthog.PostHog
import dk.betterlectio.android.core.analytics.AppAnalytics
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.betterlectio.android.core.lectio.auth.AuthSessionInstaller
import dk.betterlectio.android.core.lectio.session.LastSchoolHint
import dk.betterlectio.android.core.lectio.session.LastSchoolStore
import dk.betterlectio.android.core.model.School
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.auth.SchoolRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

data class LoginUiState(
    val schools: List<School> = emptyList(),
    val filtered: List<School> = emptyList(),
    val query: String = "",
    val selected: School? = null,
    val loadingSchools: Boolean = true,
    /** Why the school list couldn't load (offline, Lectio down …). Separate from login [error]. */
    val schoolsError: AppError? = null,
    val loggingIn: Boolean = false,
    val showWebView: Boolean = false,
    /** Login failure (session install after MitID). */
    val error: AppError? = null,
    /** MitID app was opened; the WebView waits for the user to approve and come back. */
    val mitIdAwaitingApp: Boolean = false,
    /** Non-null when appswitch Intent could not open MitID (e.g. app not installed). */
    val mitIdAppSwitchError: String? = null,
    /** Persisted last school for one-tap MitID after logout / session expiry. */
    val lastSchool: LastSchoolHint? = null,
    /**
     * When [lastSchool] is set, resume mode shows the one-tap CTA.
     * True after the user chooses “Vælg anden skole”.
     */
    val choosingOtherSchool: Boolean = false,
) {
    val showResume: Boolean
        get() = lastSchool != null && !choosingOtherSchool

    /** Nothing to pick from and we know why: show the error state with retry (and demo). */
    val showSchoolsError: Boolean
        get() = !loadingSchools && schools.isEmpty() && schoolsError != null
}

/** Only real Lectio schools may open MitID; demo entries (flagged or id <= 0) never do. */
internal fun School.canStartMitId(): Boolean = !isDemo && id > 0

/**
 * Applies a school-list load result. A failure keeps a list we already have (it is real);
 * with nothing loaded it surfaces the error instead of an empty "no schools found".
 */
internal fun LoginUiState.withSchoolsResult(res: AppResult<List<School>>): LoginUiState =
    when (res) {
        is AppResult.Success -> copy(
            schools = res.data,
            filtered = filterSchools(res.data, query),
            loadingSchools = false,
            schoolsError = null,
        )
        is AppResult.Failure -> copy(
            loadingSchools = false,
            schoolsError = if (schools.isEmpty()) res.error else null,
        )
    }

internal fun filterSchools(schools: List<School>, q: String): List<School> {
    if (q.isBlank()) return schools
    return schools.filter { it.name.contains(q, ignoreCase = true) }
}

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val schoolRepository: SchoolRepository,
    private val authSessionInstaller: AuthSessionInstaller,
    private val lastSchoolStore: LastSchoolStore,
) : ViewModel() {

    private val _state = MutableStateFlow(LoginUiState(lastSchool = lastSchoolStore.load()))
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    /** Session install in flight — separate from [LoginUiState.loggingIn] UI flag. */
    private val sessionInstallInFlight = AtomicBoolean(false)

    init {
        refreshSchools()
    }

    fun refreshSchools() {
        viewModelScope.launch {
            _state.update { it.copy(loadingSchools = true, schoolsError = null) }
            val res = schoolRepository.loadSchools()
            _state.update { it.withSchoolsResult(res) }
        }
    }

    /** Back on screen (e.g. after turning Wi-Fi on): retry a failed school list once. */
    fun retrySchoolsIfFailed() {
        val s = _state.value
        if (s.loadingSchools || s.schoolsError == null) return
        refreshSchools()
    }

    fun onQuery(q: String) {
        _state.update {
            it.copy(query = q, filtered = filter(it.schools, q))
        }
    }

    /**
     * School pick is the primary CTA: real schools open MitID immediately,
     * demo enters the sandbox. Selection is kept if the user cancels the WebView
     * so [startMitId] remains available as a retry.
     */
    fun select(school: School) {
        if (school.isDemo) {
            enterDemo()
            return
        }
        if (!school.canStartMitId()) {
            Timber.w("Ignoring login for non-Lectio school id=%d", school.id)
            return
        }
        _state.update { it.copy(selected = school, error = null) }
        startMitId(source = "school_picker")
    }

    /** One-tap MitID for the persisted last school. */
    fun resumeLastSchool() {
        val hint = _state.value.lastSchool ?: return
        _state.update {
            it.copy(
                selected = hint.toSchool(),
                choosingOtherSchool = false,
                error = null,
            )
        }
        startMitId(source = "last_school_resume")
    }

    fun chooseOtherSchool() {
        _state.update {
            it.copy(
                choosingOtherSchool = true,
                selected = null,
                query = "",
                filtered = filter(it.schools, ""),
                error = null,
            )
        }
    }

    fun backToResume() {
        if (_state.value.lastSchool == null) return
        _state.update {
            it.copy(
                choosingOtherSchool = false,
                selected = null,
                query = "",
                filtered = filter(it.schools, ""),
                error = null,
            )
        }
    }

    fun startMitId(source: String = "retry") {
        val school = _state.value.selected ?: return
        if (school.isDemo) {
            enterDemo()
            return
        }
        if (!school.canStartMitId()) return
        PostHog.capture(
            event = AppAnalytics.Event.AUTH_LOGIN_STARTED,
            properties = mapOf(
                "source" to source,
                "login_method" to "mitid",
            ),
        )
        sessionInstallInFlight.set(false)
        _state.update {
            it.copy(
                showWebView = true,
                loggingIn = false,
                error = null,
                mitIdAppSwitchError = null,
                mitIdAwaitingApp = false,
            )
        }
    }

    fun dismissWebView() {
        sessionInstallInFlight.set(false)
        _state.update {
            it.copy(
                showWebView = false,
                loggingIn = false,
                mitIdAppSwitchError = null,
                mitIdAwaitingApp = false,
            )
        }
    }

    /** MitID app opened from the WebView; show the "come back here" hint while it waits. */
    fun onMitIdAppSwitchLaunched(attempt: ExternalLaunchAttempt) {
        PostHog.capture(
            event = "mitid_app_switch_launched",
            properties = mapOf(
                "launch_kind" to attempt.kind.name.lowercase(),
                "return_url" to ExternalAppLaunchPolicy.returnUrlKind(attempt.uri),
            ),
        )
        _state.update { it.copy(mitIdAwaitingApp = true, mitIdAppSwitchError = null) }
    }

    fun onMitIdAppSwitchFailed(url: String) {
        PostHog.capture(
            event = "mitid_app_switch_failed",
            properties = mapOf("url_host" to (runCatching { java.net.URI(url).host }.getOrNull() ?: "unknown")),
        )
        _state.update { it.copy(mitIdAppSwitchError = url, mitIdAwaitingApp = false) }
    }

    fun clearMitIdAppSwitchError() {
        _state.update { it.copy(mitIdAppSwitchError = null) }
    }

    /**
     * Auth success URL hit — show overlay immediately while cookies settle / install runs.
     * Safe to call multiple times; does not start session install by itself.
     */
    fun onWebViewLoginDetected() {
        _state.update {
            it.copy(
                loggingIn = true,
                error = null,
                mitIdAppSwitchError = null,
                mitIdAwaitingApp = false,
            )
        }
    }

    fun onWebViewLoginSuccess(callbackUrl: String) {
        val school = _state.value.selected ?: return
        // Guard against double-fire from onPageFinished + onResume / early nav.
        if (!sessionInstallInFlight.compareAndSet(false, true)) return
        viewModelScope.launch {
            _state.update { it.copy(loggingIn = true, error = null, mitIdAppSwitchError = null) }
            when (
                val res = authSessionInstaller.completeLoginFromWebView(
                    school = school,
                    callbackUrl = callbackUrl,
                )
            ) {
                is AppResult.Success -> {
                    LastSchoolHint.fromSchool(school)?.let { lastSchoolStore.save(it) }
                    _state.update {
                        it.copy(
                            loggingIn = false,
                            showWebView = false,
                            lastSchool = lastSchoolStore.load(),
                            choosingOtherSchool = false,
                        )
                    }
                }
                is AppResult.Failure -> {
                    sessionInstallInFlight.set(false)
                    PostHog.capture(
                        event = AppAnalytics.Event.AUTH_LOGIN_FAILED,
                        properties = mapOf(
                            "login_method" to "mitid",
                            "error" to res.error.toString(),
                            "callback_host" to (
                                runCatching { java.net.URI(callbackUrl).host }.getOrNull()
                                    ?: "unknown"
                                ),
                        ),
                    )
                    _state.update {
                        it.copy(
                            loggingIn = false,
                            showWebView = false,
                            mitIdAwaitingApp = false,
                            error = res.error,
                        )
                    }
                }
            }
        }
    }

    fun enterDemo() {
        authSessionInstaller.enterDemo()
        // PostHog.capture("demo_entered") is called inside enterDemo()
    }

    private fun filter(schools: List<School>, q: String): List<School> = filterSchools(schools, q)
}
