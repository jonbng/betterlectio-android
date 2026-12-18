package dk.betterlectio.android.feature.schedule

import dk.betterlectio.android.core.result.AppResult

/**
 * The private-appointment write paths, as an interface so the Skema form logic can be
 * tested with fakes. [ScheduleRepository] implements it by delegating to its existing
 * create/update/delete code, unchanged.
 */
interface PrivateEventWriter {
    /** Create, or update when [PrivateEventDraft.eventId] is set. */
    suspend fun savePrivateEvent(draft: PrivateEventDraft): AppResult<ScheduleEvent>

    suspend fun removePrivateEvent(event: ScheduleEvent): AppResult<Unit>
}
