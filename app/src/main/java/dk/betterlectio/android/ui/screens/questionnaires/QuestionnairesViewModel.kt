package dk.betterlectio.android.ui.screens.questionnaires

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.posthog.PostHog
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.betterlectio.android.R
import dk.betterlectio.android.core.analytics.AppAnalytics
import dk.betterlectio.android.core.i18n.UiText
import dk.betterlectio.android.core.i18n.toUiText
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.questionnaires.LectioFormWebPolicy
import dk.betterlectio.android.feature.questionnaires.Questionnaire
import dk.betterlectio.android.feature.questionnaires.QuestionnaireList
import dk.betterlectio.android.feature.questionnaires.QuestionnaireRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A Lectio page to show in the in-app WebView. */
data class LectioFormTarget(
    val url: String,
    val title: String,
    /** Session-only cookies (never `autologinkeyV2`), see [LectioFormWebPolicy.webViewCookies]. */
    val cookies: List<Pair<String, String>>,
    val finishOnOverview: Boolean,
)

data class QuestionnairesUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val opening: Boolean = false,
    val list: QuestionnaireList? = null,
    val error: AppError? = null,
    val form: LectioFormTarget? = null,
    /** Short-lived notice (e.g. could not hand the session to the WebView). */
    val notice: UiText? = null,
)

@HiltViewModel
class QuestionnairesViewModel @Inject constructor(
    private val repo: QuestionnaireRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(QuestionnairesUiState())
    val state: StateFlow<QuestionnairesUiState> = _state.asStateFlow()

    /** elapsedRealtime of the last successful overview GET (it also refreshes the Lectio session). */
    private var lastLoadedAt = 0L

    init {
        PostHog.capture(event = "questionnaires_viewed")
        load()
    }

    fun load(silent: Boolean = false) = viewModelScope.launch {
        val startedAt = SystemClock.elapsedRealtime()
        _state.update {
            if (silent || it.list != null) it.copy(refreshing = true, error = null)
            else it.copy(loading = true, error = null)
        }
        when (val res = repo.load()) {
            is AppResult.Success -> {
                lastLoadedAt = SystemClock.elapsedRealtime()
                AppAnalytics.captureLoad(
                    "questionnaires",
                    "success",
                    startedAt,
                    mapOf("open_count" to res.data.open.size, "results_count" to res.data.results.size),
                )
                _state.update { it.copy(loading = false, refreshing = false, list = res.data, error = null) }
            }
            is AppResult.Failure -> {
                AppAnalytics.captureLoad(
                    "questionnaires",
                    "failure",
                    startedAt,
                    mapOf("failure_type" to res.error::class.simpleName.orEmpty()),
                )
                _state.update { it.copy(loading = false, refreshing = false, error = res.error) }
            }
        }
    }

    fun open(item: Questionnaire) {
        openUrl(item.url, item.title, finishOnOverview = true, kind = item.section.name.lowercase())
    }

    /** "Åbn Lectios side": the whole overview in the WebView, if our list misses something. */
    fun openOverview(title: String) {
        val url = repo.overviewUrl() ?: return
        openUrl(url, title, finishOnOverview = false, kind = "overview")
    }

    private fun openUrl(url: String, title: String, finishOnOverview: Boolean, kind: String) {
        if (_state.value.opening || _state.value.form != null) return
        val gymId = repo.currentGymId() ?: return
        if (!LectioFormWebPolicy.isAllowedStartUrl(url, gymId)) return
        viewModelScope.launch {
            _state.update { it.copy(opening = true, notice = null) }
            // Make sure the Lectio session is fresh before handing its id to the WebView:
            // the GET goes through the app's session lock, which is the only place allowed
            // to use (and rotate) the autologin key.
            if (SystemClock.elapsedRealtime() - lastLoadedAt > SESSION_FRESH_MS) {
                val res = repo.load()
                if (res is AppResult.Failure) {
                    _state.update { it.copy(opening = false, notice = res.error.toUiText()) }
                    return@launch
                }
                lastLoadedAt = SystemClock.elapsedRealtime()
                _state.update { it.copy(list = (res as AppResult.Success).data) }
            }
            val cookies = repo.webViewCookies()
            if (cookies.isEmpty()) {
                _state.update { it.copy(opening = false, notice = UiText.Res(R.string.questionnaires_session_retry)) }
                return@launch
            }
            PostHog.capture(event = "questionnaire_opened", properties = mapOf("kind" to kind))
            _state.update {
                it.copy(
                    opening = false,
                    form = LectioFormTarget(url, title, cookies, finishOnOverview),
                )
            }
        }
    }

    fun closeForm(sessionLost: Boolean = false) {
        if (_state.value.form == null) return
        _state.update {
            it.copy(form = null, notice = if (sessionLost) UiText.Res(R.string.questionnaires_session_retry) else null)
        }
        // Lectio did the submit (or not); re-read the overview so answered ones move/disappear.
        lastLoadedAt = 0L
        load(silent = true)
    }

    fun dismissNotice() {
        _state.update { it.copy(notice = null) }
    }

    private companion object {
        const val SESSION_FRESH_MS = 5 * 60 * 1000L
    }
}
