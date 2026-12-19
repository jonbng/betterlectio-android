package dk.betterlectio.android.feature.forside

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One-shot hand-off from a 'Brug for dig' row on Skema to the screen that handles it.
 *
 * The app shell switches tab when a target is set; the Fravær / Opgaver / Lektier view
 * models take ([consumeIf]) only the target that belongs to them. Same pattern as
 * [dk.betterlectio.android.feature.schedule.PendingScheduleDate].
 */
@Singleton
class PendingOverviewTarget @Inject constructor() {
    private val _pending = MutableStateFlow<NeedsYouRanking.Target?>(null)
    val pending: StateFlow<NeedsYouRanking.Target?> = _pending.asStateFlow()

    private val _tabRequests = MutableSharedFlow<NeedsYouRanking.Target>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** For the app shell: switch to the tab that owns the target (separate from [pending], which a screen may take first). */
    val tabRequests: SharedFlow<NeedsYouRanking.Target> = _tabRequests.asSharedFlow()

    fun offer(target: NeedsYouRanking.Target) {
        _pending.value = target
        _tabRequests.tryEmit(target)
    }

    /** Take the pending target if [accept] says it is ours; null otherwise. */
    fun <T : NeedsYouRanking.Target> consumeIf(accept: (NeedsYouRanking.Target) -> T?): T? {
        while (true) {
            val current = _pending.value ?: return null
            val mine = accept(current) ?: return null
            if (_pending.compareAndSet(current, null)) return mine
        }
    }
}
