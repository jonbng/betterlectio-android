package dk.betterlectio.android.ui.screens.schedule

import dk.betterlectio.android.R
import dk.betterlectio.android.core.i18n.UiText
import dk.betterlectio.android.core.i18n.toUiText
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.schedule.PrivateEventDraft
import dk.betterlectio.android.feature.schedule.PrivateEventWriter
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean

/** The private-appointment sheet. Dates and times are typed; Lectio's text format is only used in [PrivateEventForm.toDraft]. */
data class PrivateEventFormState(
    /** Non-null when editing an existing appointment. */
    val editingId: String? = null,
    val title: String = "",
    val note: String = "",
    val startDate: LocalDate,
    val startTime: LocalTime = LocalTime.of(8, 0),
    val endDate: LocalDate = startDate,
    val endTime: LocalTime = LocalTime.of(9, 0),
    val saving: Boolean = false,
    /** Shown in the sheet in the error colour. */
    val error: UiText? = null,
) {
    val isEdit: Boolean get() = editingId != null
    val start: LocalDateTime get() = LocalDateTime.of(startDate, startTime)
    val end: LocalDateTime get() = LocalDateTime.of(endDate, endTime)
}

/** Pure rules for the form (unit-tested). */
object PrivateEventForm {
    /**
     * Lectio's own field formats (privat_aftale.aspx), e.g. "03/02-2027" and "08:15"; the write
     * path expects exactly these. Students never type them: the sheet uses pickers.
     */
    private val lectioDate = DateTimeFormatter.ofPattern("dd/MM-uuuu")
    private val lectioTime = DateTimeFormatter.ofPattern("HH:mm")

    private val defaultDuration: Duration = Duration.ofHours(1)

    fun newForm(date: LocalDate): PrivateEventFormState = PrivateEventFormState(startDate = date)

    fun editForm(event: ScheduleEvent): PrivateEventFormState {
        val start = event.start ?: LocalDateTime.of(event.date, LocalTime.of(8, 0))
        val end = event.end?.takeIf { it.isAfter(start) } ?: start.plus(defaultDuration)
        return PrivateEventFormState(
            editingId = event.id,
            title = event.title,
            note = event.notes.orEmpty(),
            startDate = start.toLocalDate(),
            startTime = start.toLocalTime().withSecond(0).withNano(0),
            endDate = end.toLocalDate(),
            endTime = end.toLocalTime().withSecond(0).withNano(0),
        )
    }

    private fun duration(form: PrivateEventFormState): Duration =
        Duration.between(form.start, form.end).takeIf { !it.isNegative && !it.isZero } ?: defaultDuration

    private fun withStart(form: PrivateEventFormState, newStart: LocalDateTime): PrivateEventFormState {
        // Moving the start keeps the length, like a calendar app does.
        val newEnd = newStart.plus(duration(form))
        return form.copy(
            startDate = newStart.toLocalDate(),
            startTime = newStart.toLocalTime(),
            endDate = newEnd.toLocalDate(),
            endTime = newEnd.toLocalTime(),
            error = null,
        )
    }

    fun withStartDate(form: PrivateEventFormState, date: LocalDate) =
        withStart(form, LocalDateTime.of(date, form.startTime))

    fun withStartTime(form: PrivateEventFormState, time: LocalTime) =
        withStart(form, LocalDateTime.of(form.startDate, time))

    fun withEndDate(form: PrivateEventFormState, date: LocalDate) = form.copy(endDate = date, error = null)

    fun withEndTime(form: PrivateEventFormState, time: LocalTime) = form.copy(endTime = time, error = null)

    /** Null when the form can be sent. */
    fun validate(form: PrivateEventFormState): UiText? = when {
        form.title.isBlank() -> UiText.Res(R.string.private_event_title_required)
        !form.end.isAfter(form.start) -> UiText.Res(R.string.private_event_end_before_start)
        else -> null
    }

    fun toDraft(form: PrivateEventFormState): PrivateEventDraft = PrivateEventDraft(
        title = form.title.trim(),
        startDate = form.startDate.format(lectioDate),
        startTime = form.startTime.format(lectioTime),
        endDate = form.endDate.format(lectioDate),
        endTime = form.endTime.format(lectioTime),
        note = form.note,
        eventId = form.editingId,
    )
}

/**
 * Save/delete for private appointments on top of the unchanged write paths. Guards
 * against double taps (a second save while one is in flight is refused, never re-sent)
 * and turns errors into Danish text via [toUiText].
 */
class PrivateEventActions(private val writer: PrivateEventWriter) {

    sealed interface SaveOutcome {
        data class Saved(val isEdit: Boolean, val event: ScheduleEvent) : SaveOutcome
        data class Invalid(val message: UiText) : SaveOutcome
        data class Failed(val message: UiText, val error: AppError) : SaveOutcome

        /**
         * The postback may have reached Lectio but no answer came back (read timeout, reset
         * after the body was written). Never offer 'prøv igen' for this: the appointment may
         * already exist, so the caller reloads Skema instead of letting the student re-send.
         */
        data class Unconfirmed(val isEdit: Boolean, val message: UiText) : SaveOutcome
        data object Busy : SaveOutcome
    }

    sealed interface DeleteOutcome {
        data object Deleted : DeleteOutcome
        data class Failed(val message: UiText, val error: AppError) : DeleteOutcome
        data object Busy : DeleteOutcome
    }

    private val inFlight = AtomicBoolean(false)

    suspend fun save(form: PrivateEventFormState): SaveOutcome {
        PrivateEventForm.validate(form)?.let { return SaveOutcome.Invalid(it) }
        if (!inFlight.compareAndSet(false, true)) return SaveOutcome.Busy
        try {
            return when (val res = writer.savePrivateEvent(PrivateEventForm.toDraft(form))) {
                is AppResult.Success -> SaveOutcome.Saved(isEdit = form.isEdit, event = res.data)
                is AppResult.Failure -> when (res.error) {
                    is AppError.WriteOutcomeUnknown ->
                        SaveOutcome.Unconfirmed(isEdit = form.isEdit, message = res.error.toUiText())
                    else -> SaveOutcome.Failed(res.error.toUiText(), res.error)
                }
            }
        } finally {
            inFlight.set(false)
        }
    }

    suspend fun delete(event: ScheduleEvent): DeleteOutcome {
        if (!inFlight.compareAndSet(false, true)) return DeleteOutcome.Busy
        try {
            return when (val res = writer.removePrivateEvent(event)) {
                is AppResult.Success -> DeleteOutcome.Deleted
                is AppResult.Failure -> DeleteOutcome.Failed(res.error.toUiText(), res.error)
            }
        } finally {
            inFlight.set(false)
        }
    }
}
