package dk.betterlectio.android.feature.schedule

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One-shot handoff from a schedule-change notification tap to the Schedule tab:
 * MainActivity offers the changed lesson's date, ScheduleViewModel consumes it and
 * selects that day (feedback aaab5b10).
 */
@Singleton
class PendingScheduleDate @Inject constructor() {
    private val _pending = MutableStateFlow<LocalDate?>(null)
    val pending: StateFlow<LocalDate?> = _pending.asStateFlow()

    fun offer(date: LocalDate) {
        _pending.value = date
    }

    /** Returns and clears the pending date, or null if none. */
    fun consume(): LocalDate? {
        var taken: LocalDate? = null
        _pending.update { current ->
            taken = current
            null
        }
        return taken
    }
}
