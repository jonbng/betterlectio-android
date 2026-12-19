package dk.betterlectio.android.ui.screens.schedule

import dk.betterlectio.android.R
import dk.betterlectio.android.core.i18n.UiText
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.schedule.PrivateEventDraft
import dk.betterlectio.android.feature.schedule.PrivateEventWriter
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class PrivateEventFormTest {
    private val day = LocalDate.of(2026, 12, 18)

    /** Records every write; never talks to Lectio. */
    private class FakeWriter(
        var saveResult: AppResult<ScheduleEvent> = AppResult.Success(event("AFT1")),
        var deleteResult: AppResult<Unit> = AppResult.Success(Unit),
    ) : PrivateEventWriter {
        val saved = mutableListOf<PrivateEventDraft>()
        val deleted = mutableListOf<ScheduleEvent>()
        var gate: CompletableDeferred<Unit>? = null
        var deleteGate: CompletableDeferred<Unit>? = null

        override suspend fun savePrivateEvent(draft: PrivateEventDraft): AppResult<ScheduleEvent> {
            saved += draft
            gate?.await()
            return saveResult
        }

        override suspend fun removePrivateEvent(event: ScheduleEvent): AppResult<Unit> {
            deleted += event
            deleteGate?.await()
            return deleteResult
        }

        companion object {
            fun event(id: String) = ScheduleEvent(id = id, title = "Tandlæge", date = LocalDate.of(2026, 12, 18))
        }
    }

    // ── form rules ───────────────────────────────────────────────────

    @Test
    fun new_form_defaults_to_selected_day_8_to_9() {
        val f = PrivateEventForm.newForm(day)
        assertEquals(day, f.startDate)
        assertEquals(day, f.endDate)
        assertEquals(LocalTime.of(8, 0), f.startTime)
        assertEquals(LocalTime.of(9, 0), f.endTime)
        assertTrue(!f.isEdit)
    }

    @Test
    fun moving_the_start_keeps_the_length() {
        val f = PrivateEventForm.newForm(day).let { PrivateEventForm.withEndTime(it, LocalTime.of(9, 30)) }
        val moved = PrivateEventForm.withStartTime(f, LocalTime.of(13, 15))
        assertEquals(LocalTime.of(13, 15), moved.startTime)
        assertEquals(LocalTime.of(14, 45), moved.endTime)

        val otherDay = PrivateEventForm.withStartDate(moved, day.plusDays(3))
        assertEquals(day.plusDays(3), otherDay.startDate)
        assertEquals(day.plusDays(3), otherDay.endDate)
        assertEquals(LocalTime.of(14, 45), otherDay.endTime)
    }

    @Test
    fun late_start_rolls_the_end_over_midnight() {
        val f = PrivateEventForm.withStartTime(PrivateEventForm.newForm(day), LocalTime.of(23, 30))
        assertEquals(day.plusDays(1), f.endDate)
        assertEquals(LocalTime.of(0, 30), f.endTime)
    }

    @Test
    fun validation() {
        val base = PrivateEventForm.newForm(day)
        assertEquals(UiText.Res(R.string.private_event_title_required), PrivateEventForm.validate(base))
        val titled = base.copy(title = "Tandlæge")
        assertNull(PrivateEventForm.validate(titled))
        assertEquals(
            UiText.Res(R.string.private_event_end_before_start),
            PrivateEventForm.validate(PrivateEventForm.withEndTime(titled, LocalTime.of(8, 0))),
        )
        assertEquals(
            UiText.Res(R.string.private_event_end_before_start),
            PrivateEventForm.validate(PrivateEventForm.withEndDate(titled, day.minusDays(1))),
        )
    }

    @Test
    fun draft_uses_lectios_field_formats() {
        val f = PrivateEventForm.newForm(LocalDate.of(2026, 3, 5)).copy(title = "  Læge  ", note = "Husk kort")
            .let { PrivateEventForm.withStartTime(it, LocalTime.of(7, 5)) }
        val d = PrivateEventForm.toDraft(f)
        assertEquals("Læge", d.title)
        assertEquals("05/03-2026", d.startDate)
        assertEquals("07:05", d.startTime)
        assertEquals("05/03-2026", d.endDate)
        assertEquals("08:05", d.endTime)
        assertEquals("Husk kort", d.note)
        assertNull(d.eventId)
    }

    @Test
    fun edit_form_round_trips_an_event() {
        val ev = ScheduleEvent(
            id = "AFT99",
            title = "Køreskole",
            notes = "Teori",
            start = day.atTime(15, 0),
            end = day.atTime(16, 30),
            date = day,
        )
        val f = PrivateEventForm.editForm(ev)
        assertTrue(f.isEdit)
        assertEquals("AFT99", PrivateEventForm.toDraft(f).eventId)
        assertEquals("16:30", PrivateEventForm.toDraft(f).endTime)
        assertEquals("Teori", f.note)
    }

    // ── actions with a fake writer ───────────────────────────────────

    private val valid = PrivateEventForm.newForm(day).copy(title = "Tandlæge")

    @Test
    fun invalid_form_never_writes() = runTest {
        val writer = FakeWriter()
        val out = PrivateEventActions(writer).save(valid.copy(title = ""))
        assertTrue(out is PrivateEventActions.SaveOutcome.Invalid)
        assertTrue(writer.saved.isEmpty())
    }

    @Test
    fun save_success_reports_create_or_edit() = runTest {
        val writer = FakeWriter()
        val actions = PrivateEventActions(writer)
        val created = actions.save(valid) as PrivateEventActions.SaveOutcome.Saved
        assertTrue(!created.isEdit)
        val edited = actions.save(valid.copy(editingId = "AFT1")) as PrivateEventActions.SaveOutcome.Saved
        assertTrue(edited.isEdit)
        assertEquals(listOf(null, "AFT1"), writer.saved.map { it.eventId })
    }

    @Test
    fun save_failure_becomes_readable_text_not_a_class_dump() = runTest {
        val writer = FakeWriter(saveResult = AppResult.Failure(AppError.Offline))
        val out = PrivateEventActions(writer).save(valid) as PrivateEventActions.SaveOutcome.Failed
        assertEquals(UiText.Res(R.string.error_offline), out.message)

        writer.saveResult = AppResult.Failure(AppError.Unknown("Lectio afviste den private aftale"))
        val rejected = PrivateEventActions(writer).save(valid) as PrivateEventActions.SaveOutcome.Failed
        assertEquals(UiText.Raw("Lectio afviste den private aftale"), rejected.message)
    }

    @Test
    fun unknown_write_outcome_is_unconfirmed_never_a_retryable_failure() = runTest {
        // Read timeout / reset after the body went out: the appointment may already be in Lectio.
        val writer = FakeWriter(saveResult = AppResult.Failure(AppError.WriteOutcomeUnknown("timeout")))
        val actions = PrivateEventActions(writer)

        val created = actions.save(valid)
        assertTrue(created !is PrivateEventActions.SaveOutcome.Failed)
        created as PrivateEventActions.SaveOutcome.Unconfirmed
        assertTrue(!created.isEdit)
        assertEquals(UiText.Res(R.string.error_write_outcome_unknown), created.message)
        // Sent exactly once: nothing retries behind the student's back.
        assertEquals(1, writer.saved.size)

        val edited = actions.save(valid.copy(editingId = "AFT1")) as PrivateEventActions.SaveOutcome.Unconfirmed
        assertTrue(edited.isEdit)
        assertEquals(2, writer.saved.size)
    }

    @Test
    fun double_tap_while_saving_is_refused_not_resent() = runTest {
        val writer = FakeWriter().apply { gate = CompletableDeferred() }
        val actions = PrivateEventActions(writer)
        val first = async { actions.save(valid) }
        yield()
        assertEquals(PrivateEventActions.SaveOutcome.Busy, actions.save(valid))
        writer.gate!!.complete(Unit)
        assertTrue(first.await() is PrivateEventActions.SaveOutcome.Saved)
        assertEquals(1, writer.saved.size)
    }

    @Test
    fun save_during_delete_is_refused_and_slot_frees_afterwards() = runTest {
        val writer = FakeWriter().apply { deleteGate = CompletableDeferred() }
        val actions = PrivateEventActions(writer)
        val ev = FakeWriter.event("AFT1")
        val deleting = async { actions.delete(ev) }
        yield()
        // An update postback must never race a delete of the same appointment.
        assertEquals(PrivateEventActions.SaveOutcome.Busy, actions.save(valid.copy(editingId = "AFT1")))
        assertTrue(writer.saved.isEmpty())
        writer.deleteGate!!.complete(Unit)
        assertEquals(PrivateEventActions.DeleteOutcome.Deleted, deleting.await())
        // Busy is not sticky: once the delete is done, a save goes through.
        assertTrue(actions.save(valid) is PrivateEventActions.SaveOutcome.Saved)
    }

    @Test
    fun delete_success_and_failure() = runTest {
        val ev = FakeWriter.event("AFT5")
        val ok = FakeWriter()
        assertEquals(PrivateEventActions.DeleteOutcome.Deleted, PrivateEventActions(ok).delete(ev))
        assertEquals(listOf(ev), ok.deleted)

        val failing = FakeWriter(deleteResult = AppResult.Failure(AppError.SessionExpired))
        val out = PrivateEventActions(failing).delete(ev) as PrivateEventActions.DeleteOutcome.Failed
        assertEquals(UiText.Res(R.string.error_session_expired), out.message)
    }
}
