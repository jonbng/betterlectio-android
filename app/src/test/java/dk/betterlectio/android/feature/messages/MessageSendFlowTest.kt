package dk.betterlectio.android.feature.messages

import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageSendFlowTest {
    private val storage = InMemoryMessageStorage()
    private var now = 9_000_000L

    private fun outbox() = MessageOutbox(storage, owner = { "111_94" }, clock = { now })

    private fun record(o: MessageOutbox, body: String = "Jeg er syg i dag") = OutboxRecord(
        key = o.replyKey("42", body)!!,
        kind = OutboxKind.REPLY,
        status = OutboxStatus.SENDING,
        body = body,
        threadId = "42",
        entryCountBefore = 2,
    )

    private class FakeLectio(
        var sendResult: AppResult<Unit> = AppResult.Success(Unit),
        var verification: WriteVerification = WriteVerification.UNKNOWN,
    ) {
        var sends = 0
        var verifies = 0
        val send: suspend () -> AppResult<Unit> = { sends++; sendResult }
        val verify: suspend (OutboxRecord) -> WriteVerification = { verifies++; verification }
    }

    @Test
    fun a_confirmed_send_is_sent_once_and_recorded() = runTest {
        val o = outbox()
        val lectio = FakeLectio()
        val r = record(o)
        val outcome = MessageSendFlow(o).run(r, force = false, lectio.send, lectio.verify)
        assertEquals(SendOutcome.Sent, outcome)
        assertEquals(1, lectio.sends)
        assertEquals(0, lectio.verifies)
        assertEquals(OutboxStatus.SENT, o.find(r.key)?.status)
    }

    @Test
    fun a_timeout_is_verified_once_and_never_retried() = runTest {
        val o = outbox()
        val lectio = FakeLectio(
            sendResult = AppResult.Failure(AppError.WriteOutcomeUnknown("client_timeout")),
            verification = WriteVerification.UNKNOWN,
        )
        val r = record(o)
        val outcome = MessageSendFlow(o).run(r, force = false, lectio.send, lectio.verify)
        assertEquals(SendOutcome.Unsure, outcome)
        assertEquals(1, lectio.sends)
        assertEquals(1, lectio.verifies)
        assertEquals(OutboxStatus.UNKNOWN, o.find(r.key)?.status)
    }

    @Test
    fun a_timeout_that_landed_counts_as_sent() = runTest {
        val o = outbox()
        val lectio = FakeLectio(
            sendResult = AppResult.Failure(AppError.WriteOutcomeUnknown("reply_unconfirmed")),
            verification = WriteVerification.LANDED,
        )
        val r = record(o)
        assertEquals(SendOutcome.Sent, MessageSendFlow(o).run(r, false, lectio.send, lectio.verify))
        assertEquals(OutboxStatus.SENT, o.find(r.key)?.status)
    }

    @Test
    fun a_timeout_that_surely_did_not_land_is_not_sent_and_forgotten() = runTest {
        val o = outbox()
        val lectio = FakeLectio(
            sendResult = AppResult.Failure(AppError.WriteOutcomeUnknown("client_timeout")),
            verification = WriteVerification.NOT_LANDED,
        )
        val r = record(o)
        val outcome = MessageSendFlow(o).run(r, false, lectio.send, lectio.verify)
        assertTrue(outcome is SendOutcome.NotSent)
        assertEquals(1, lectio.sends)
        assertNull(o.find(r.key))
    }

    @Test
    fun after_process_death_the_next_send_verifies_before_sending() = runTest {
        // Send started, then the app died mid-request.
        val beforeDeath = outbox()
        val r = record(beforeDeath)
        beforeDeath.markSending(r)

        // Restart. Lectio can't be read yet: nothing is sent, the user is told.
        val lectio = FakeLectio(verification = WriteVerification.UNKNOWN)
        val outcome = MessageSendFlow(outbox()).run(r, false, lectio.send, lectio.verify)
        assertEquals(SendOutcome.Unsure, outcome)
        assertEquals(0, lectio.sends)
        assertEquals(1, lectio.verifies)

        // Next tap: Lectio shows it arrived. Still nothing sent.
        lectio.verification = WriteVerification.LANDED
        assertEquals(SendOutcome.AlreadySent, MessageSendFlow(outbox()).run(r, false, lectio.send, lectio.verify))
        assertEquals(0, lectio.sends)
        assertEquals(OutboxStatus.SENT, outbox().find(r.key)?.status)

        // And an identical tap a moment later is caught without even asking Lectio.
        assertEquals(SendOutcome.AlreadySent, MessageSendFlow(outbox()).run(r, false, lectio.send, lectio.verify))
        assertEquals(2, lectio.verifies)
        assertEquals(0, lectio.sends)
    }

    @Test
    fun after_process_death_a_message_that_is_surely_not_there_is_sent_on_the_users_tap() = runTest {
        val beforeDeath = outbox()
        val r = record(beforeDeath)
        beforeDeath.markSending(r)

        val lectio = FakeLectio(verification = WriteVerification.NOT_LANDED)
        val outcome = MessageSendFlow(outbox()).run(r, false, lectio.send, lectio.verify)
        assertEquals(SendOutcome.Sent, outcome)
        assertEquals(1, lectio.verifies)
        assertEquals(1, lectio.sends)
    }

    @Test
    fun the_verify_uses_the_persisted_baseline_not_the_new_one() = runTest {
        val beforeDeath = outbox()
        val original = record(beforeDeath).copy(entryCountBefore = 2, matchesBefore = 0)
        beforeDeath.markSending(original)

        var seen: OutboxRecord? = null
        val newTap = original.copy(entryCountBefore = 3, matchesBefore = 1)
        MessageSendFlow(outbox()).run(
            newTap,
            force = false,
            send = { AppResult.Success(Unit) },
            verify = { seen = it; WriteVerification.LANDED },
        )
        assertEquals(2, seen?.entryCountBefore)
        assertEquals(0, seen?.matchesBefore)
    }

    @Test
    fun send_anyway_skips_the_check_and_sends_exactly_once() = runTest {
        val o = outbox()
        val r = record(o)
        o.markSending(r)
        o.markUnknown(r.key)

        val lectio = FakeLectio()
        val outcome = MessageSendFlow(outbox()).run(r, force = true, lectio.send, lectio.verify)
        assertEquals(SendOutcome.Sent, outcome)
        assertEquals(0, lectio.verifies)
        assertEquals(1, lectio.sends)
    }

    @Test
    fun a_definite_failure_is_forgotten_so_the_next_tap_just_sends() = runTest {
        val o = outbox()
        val r = record(o)
        val lectio = FakeLectio(sendResult = AppResult.Failure(AppError.Offline))
        val outcome = MessageSendFlow(o).run(r, false, lectio.send, lectio.verify)
        assertEquals(SendOutcome.NotSent(AppError.Offline), outcome)
        assertNull(o.find(r.key))

        lectio.sendResult = AppResult.Success(Unit)
        assertEquals(SendOutcome.Sent, MessageSendFlow(o).run(r, false, lectio.send, lectio.verify))
        assertEquals(0, lectio.verifies)
        assertEquals(2, lectio.sends)
    }

    @Test
    fun a_second_tap_while_sending_is_ignored() = runTest {
        val o = outbox()
        val flow = MessageSendFlow(o)
        val r = record(o)
        val gate = CompletableDeferred<AppResult<Unit>>()
        var sends = 0
        val first = async { flow.run(r, false, { sends++; gate.await() }, { WriteVerification.UNKNOWN }) }
        yield()
        assertEquals(SendOutcome.Busy, flow.run(r, false, { sends++; AppResult.Success(Unit) }, { WriteVerification.UNKNOWN }))
        assertEquals(SendOutcome.Busy, flow.run(r, true, { sends++; AppResult.Success(Unit) }, { WriteVerification.UNKNOWN }))
        gate.complete(AppResult.Success(Unit))
        assertEquals(SendOutcome.Sent, first.await())
        assertEquals(1, sends)
    }

    @Test
    fun leaving_the_screen_mid_send_leaves_an_unknown_record() = runTest {
        val o = outbox()
        val r = record(o)
        val job = async {
            MessageSendFlow(o).run(
                r,
                force = false,
                send = { CompletableDeferred<AppResult<Unit>>().await() },
                verify = { WriteVerification.UNKNOWN },
            )
        }
        yield()
        job.cancel()
        runCatching { job.await() }
        assertEquals(OutboxStatus.UNKNOWN, outbox().find(r.key)?.status)
    }

    @Test
    fun recheck_never_sends() = runTest {
        val o = outbox()
        val r = record(o)
        o.markSending(r)
        o.markUnknown(r.key)
        val flow = MessageSendFlow(outbox())

        assertEquals(SendOutcome.Unsure, flow.recheck(r.key) { WriteVerification.UNKNOWN })
        assertEquals(SendOutcome.AlreadySent, flow.recheck(r.key) { WriteVerification.LANDED })
        assertEquals(SendOutcome.AlreadySent, flow.recheck(r.key) { WriteVerification.NOT_LANDED })

        val other = record(o, body = "noget andet")
        o.markSending(other)
        o.markUnknown(other.key)
        assertNull(flow.recheck(other.key) { WriteVerification.NOT_LANDED })
        assertNull(outbox().find(other.key))
    }
}
