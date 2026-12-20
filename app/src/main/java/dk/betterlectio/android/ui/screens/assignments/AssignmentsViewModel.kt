package dk.betterlectio.android.ui.screens.assignments

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.posthog.PostHog
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.betterlectio.android.core.analytics.AppAnalytics
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.core.result.Stale
import dk.betterlectio.android.core.cache.CacheFreshness
import dk.betterlectio.android.feature.assignments.AssignmentDetail
import dk.betterlectio.android.feature.assignments.AssignmentFilter
import dk.betterlectio.android.feature.assignments.AssignmentItem
import dk.betterlectio.android.feature.assignments.AssignmentRepository
import dk.betterlectio.android.feature.assignments.matches
import dk.betterlectio.android.feature.forside.NeedsYouRanking
import dk.betterlectio.android.feature.forside.PendingOverviewTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import javax.inject.Inject

data class AssignmentsUiState(
    val loading: Boolean = true,
    val items: List<AssignmentItem> = emptyList(),
    val filtered: List<AssignmentItem> = emptyList(),
    val filter: AssignmentFilter = AssignmentFilter.ALL,
    /** The open assignment: the overview row at first, the full page once it has loaded. */
    val detail: AssignmentDetail? = null,
    /** The open assignment's page is loading (only about [detail], never the list). */
    val detailLoading: Boolean = false,
    /** The open assignment's page could not be loaded. Never set for the list (see [error]). */
    val detailError: AppError? = null,
    /** The list failed to load. Never set by the detail sheet. */
    val error: AppError? = null,
    /** The list is an older saved copy: Lectio could not be reached. */
    val stale: Stale? = null,
    /** The open assignment's page is an older saved copy. */
    val detailStale: Stale? = null,
)

/**
 * State changes of the detail sheet, kept pure so their rules are unit-tested: the overview
 * row stays visible while loading and after a failure, a result for an assignment that is no
 * longer open is dropped, and nothing here ever touches the list's [AssignmentsUiState.error]
 * or [AssignmentsUiState.loading].
 */
internal object AssignmentDetailStates {
    fun opening(state: AssignmentsUiState, item: AssignmentItem): AssignmentsUiState {
        // Reopening / retrying the same assignment keeps what is already on screen.
        val same = state.detail?.takeIf { it.item.id == item.id }
        return state.copy(
            detail = same ?: AssignmentDetail(item),
            detailLoading = true,
            detailError = null,
            detailStale = if (same != null) state.detailStale else null,
        )
    }

    fun loaded(state: AssignmentsUiState, item: AssignmentItem, result: AppResult<AssignmentDetail>): AssignmentsUiState {
        val current = state.detail ?: return state // closed meanwhile
        if (current.item.id != item.id) return state // another assignment opened meanwhile
        return when (result) {
            is AppResult.Success -> state.copy(
                detail = result.data,
                detailLoading = false,
                detailError = null,
                detailStale = result.stale,
            )
            is AppResult.Failure -> state.copy(
                // Show what the list already knew (Lectio's own note), plus the error row.
                detail = current.takeIf { it.description.isNotBlank() || it.files.isNotEmpty() }
                    ?: AssignmentDetail(item = item, description = item.note),
                detailLoading = false,
                detailError = result.error,
                detailStale = null,
            )
        }
    }

    fun closed(state: AssignmentsUiState): AssignmentsUiState =
        state.copy(detail = null, detailLoading = false, detailError = null, detailStale = null)
}

@HiltViewModel
class AssignmentsViewModel @Inject constructor(
    private val repository: AssignmentRepository,
    private val pendingOverviewTarget: PendingOverviewTarget,
) : ViewModel() {
    private val _state = MutableStateFlow(AssignmentsUiState())
    val state: StateFlow<AssignmentsUiState> = _state.asStateFlow()
    private var refreshJob: Job? = null
    private var detailJob: Job? = null

    init {
        refreshIfStale()
        // A hand-in tapped in Skema's 'Brug for dig' → open it here.
        viewModelScope.launch {
            pendingOverviewTarget.pending.collect {
                val target = pendingOverviewTarget.consumeIf { t -> t as? NeedsYouRanking.Target.Assignment }
                    ?: return@collect
                openFromOverview(target.id)
            }
        }
    }

    private suspend fun openFromOverview(id: String) {
        val item = _state.value.items.firstOrNull { it.id == id }
            ?: (repository.load(forceRefresh = false) as? AppResult.Success)?.data?.firstOrNull { it.id == id }
            ?: return // Not in the list (yet): the Opgaver list itself is the best fallback.
        openDetail(item)
    }

    fun refresh(force: Boolean = false) {
        if (!force) {
            refreshIfStale()
            return
        }
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            val startedAt = SystemClock.elapsedRealtime()
            applyResult(repository.load(force), startedAt)
        }
    }

    fun onVisible() = refreshIfStale()

    private fun refreshIfStale() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            val freshness = repository.cacheFreshness()
            _state.update { it.copy(loading = true, error = null) }
            if (freshness != CacheFreshness.MISSING) {
                applyResult(repository.load(forceRefresh = false))
            }
            if (freshness != CacheFreshness.FRESH) {
                _state.update { it.copy(loading = true) }
                val startedAt = SystemClock.elapsedRealtime()
                applyResult(repository.load(forceRefresh = true), startedAt)
            }
        }
    }

    private fun applyResult(res: AppResult<List<AssignmentItem>>, analyticsStartedAt: Long? = null) {
        when (res) {
                is AppResult.Success -> {
                    analyticsStartedAt?.let { AppAnalytics.captureLoad("assignments", "success", it) }
                    val f = _state.value.filter
                    _state.update {
                        it.copy(
                            loading = false,
                            items = res.data,
                            filtered = res.data.filter { a -> a.matches(f) },
                            stale = res.stale,
                        )
                    }
                }
                is AppResult.Failure -> {
                    analyticsStartedAt?.let {
                        AppAnalytics.captureLoad(
                            "assignments",
                            "failure",
                            it,
                            mapOf("failure_code" to res.error.code),
                        )
                    }
                    _state.update { it.copy(loading = false, error = res.error) }
                }
        }
    }

    fun setFilter(filter: AssignmentFilter) {
        _state.update {
            it.copy(
                filter = filter,
                filtered = it.items.filter { a -> a.matches(filter) },
            )
        }
    }

    fun openDetail(item: AssignmentItem) {
        PostHog.capture(
            event = "assignment_detail_viewed",
            properties = mapOf("assignment_status" to item.status),
        )
        loadDetail(item, forceRefresh = false)
    }

    /** [Prøv igen] in the sheet: load the open assignment again, straight from Lectio. */
    fun retryDetail() {
        val item = _state.value.detail?.item ?: return
        loadDetail(item, forceRefresh = true)
    }

    private fun loadDetail(item: AssignmentItem, forceRefresh: Boolean) {
        detailJob?.cancel()
        // Open immediately with the overview row while the full page loads.
        _state.update { AssignmentDetailStates.opening(it, item) }
        detailJob = viewModelScope.launch {
            val res = repository.loadDetail(item, forceRefresh = forceRefresh)
            _state.update { AssignmentDetailStates.loaded(it, item, res) }
        }
    }

    /** ElevAflevering.aspx for this assignment, opened in the browser (null in demo). */
    fun lectioUrl(item: AssignmentItem): String? = repository.lectioWebUrl(item)

    fun closeDetail() {
        detailJob?.cancel()
        detailJob = null
        _state.update { AssignmentDetailStates.closed(it) }
    }
}
