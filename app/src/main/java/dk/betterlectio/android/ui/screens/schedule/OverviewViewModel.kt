package dk.betterlectio.android.ui.screens.schedule

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.posthog.PostHog
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.betterlectio.android.core.cache.CacheFreshness
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.forside.ForsideAnnouncement
import dk.betterlectio.android.core.remoteconfig.RemoteKillSwitch
import dk.betterlectio.android.feature.forside.ForsideRepository
import dk.betterlectio.android.feature.forside.ForsideSection
import dk.betterlectio.android.feature.forside.ForsideSnapshot
import dk.betterlectio.android.feature.forside.NeedsYouRanking
import dk.betterlectio.android.feature.forside.NeedsYouSources
import dk.betterlectio.android.feature.forside.OverviewPrefs
import dk.betterlectio.android.feature.forside.PendingOverviewTarget
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import javax.inject.Inject

data class OverviewUiState(
    val collapsed: Boolean = false,
    /** Ranked 'Brug for dig' items (all of them; the header shows the first few). */
    val needsYou: List<NeedsYouRanking.Item> = emptyList(),
    /** False until we know enough to say 'Du er helt med'. */
    val needsYouHasData: Boolean = false,
    val aktuelt: List<ForsideAnnouncement> = emptyList(),
    /** True once a forside page (cached or fresh) has been read. */
    val aktueltLoaded: Boolean = false,
    val aktueltLoading: Boolean = false,
    /** Set when the latest fetch failed; the cached list (if any) stays visible. */
    val aktueltError: AppError? = null,
    /** False while the remote kill switch turns the forside part off: 'Aktuelt' is hidden. */
    val aktueltEnabled: Boolean = true,
)

/**
 * State for the Skema 'I dag' header. Reads what the app already has; the only request
 * it may make is one low-priority GET of forside.aspx at most every 30 minutes, and only
 * while the header is expanded.
 */
@HiltViewModel
class OverviewViewModel @Inject constructor(
    private val forside: ForsideRepository,
    private val sources: NeedsYouSources,
    private val prefs: OverviewPrefs,
    private val pendingTarget: PendingOverviewTarget,
    private val session: SessionController,
    private val killSwitch: RemoteKillSwitch,
) : ViewModel() {

    private val _state = MutableStateFlow(
        OverviewUiState(
            collapsed = prefs.isCollapsed(),
            aktueltEnabled = ForsideSection.enabled(killSwitch, session.currentStudent),
        ),
    )
    val state: StateFlow<OverviewUiState> = _state.asStateFlow()

    private var eventsByDate: Map<LocalDate, List<ScheduleEvent>> = emptyMap()
    private var recomputeJob: Job? = null
    private var fetchJob: Job? = null

    init {
        loadCachedSnapshot()
        // A new remote config can switch the forside part off (or back on) while Skema is open.
        viewModelScope.launch {
            killSwitch.snapshot.collect { updateSectionGate() }
        }
    }

    private fun forsideEnabled(): Boolean = _state.value.aktueltEnabled

    /** Re-read the kill switch (rules also expire with time, so this runs on every visit). */
    private fun updateSectionGate() {
        val enabled = ForsideSection.enabled(killSwitch, session.currentStudent)
        if (enabled == _state.value.aktueltEnabled) return
        _state.update { it.copy(aktueltEnabled = enabled, aktueltLoading = false) }
        if (!enabled) fetchJob?.cancel()
        recompute()
        if (enabled && !_state.value.collapsed) refreshForside(force = false)
    }

    private fun loadCachedSnapshot() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { forside.cached() }?.let(::applySnapshot)
        }
    }

    /** Skema became visible (or today's page appeared): re-read caches, maybe refresh forside. */
    fun onVisible() {
        _state.update { it.copy(collapsed = prefs.isCollapsed()) }
        updateSectionGate()
        loadCachedSnapshot()
        recompute()
        if (!_state.value.collapsed) refreshForside(force = false)
    }

    fun onScheduleChanged(events: Map<LocalDate, List<ScheduleEvent>>) {
        if (events == eventsByDate) return
        eventsByDate = events
        recompute()
    }

    fun setCollapsed(collapsed: Boolean) {
        prefs.setCollapsed(collapsed)
        _state.update { it.copy(collapsed = collapsed) }
        PostHog.capture(
            event = "overview_header_toggled",
            properties = mapOf("collapsed" to collapsed),
        )
        if (!collapsed) {
            recompute()
            refreshForside(force = false)
        }
    }

    fun retryAktuelt() {
        if (forsideEnabled()) refreshForside(force = true) else recompute()
    }

    /** A 'Brug for dig' row was tapped: hand it to the screen that owns it. */
    fun open(target: NeedsYouRanking.Target) {
        PostHog.capture(
            event = "overview_needs_you_opened",
            properties = mapOf(
                "target" to when (target) {
                    NeedsYouRanking.Target.Absence -> "absence"
                    is NeedsYouRanking.Target.Assignment -> "assignment"
                    is NeedsYouRanking.Target.Homework -> "homework"
                },
            ),
        )
        pendingTarget.offer(target)
    }

    private fun refreshForside(force: Boolean) {
        if (session.currentStudent == null) return
        if (!forsideEnabled()) return
        if (fetchJob?.isActive == true) return
        if (!force && forside.freshness() == CacheFreshness.FRESH && _state.value.aktueltLoaded) return
        fetchJob = viewModelScope.launch {
            _state.update { it.copy(aktueltLoading = true) }
            when (val res = forside.refreshIfStale(force = force)) {
                is AppResult.Success -> {
                    applySnapshot(res.data)
                    // A saved page (Lectio unreachable) keeps its "couldn't update" note.
                    _state.update { it.copy(aktueltLoading = false, aktueltError = res.stale?.toAppError()) }
                    recompute()
                }
                is AppResult.Failure -> _state.update {
                    it.copy(aktueltLoading = false, aktueltError = res.error)
                }
            }
        }
    }

    private fun applySnapshot(snapshot: ForsideSnapshot) {
        _state.update {
            it.copy(aktuelt = snapshot.page.announcements, aktueltLoaded = true)
        }
    }

    private fun recompute() {
        recomputeJob?.cancel()
        recomputeJob = viewModelScope.launch {
            val events = eventsByDate
            val useForside = forsideEnabled()
            val result = withContext(Dispatchers.IO) {
                sources.collect(
                    now = LocalDateTime.now(),
                    eventsByDate = events,
                    forside = if (useForside) forside.cached()?.page else null,
                )
            }
            _state.update { it.copy(needsYou = result.items, needsYouHasData = result.hasData) }
        }
    }
}
