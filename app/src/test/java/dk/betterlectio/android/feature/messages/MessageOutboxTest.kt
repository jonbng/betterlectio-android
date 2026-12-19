package dk.betterlectio.android.feature.messages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageOutboxTest {
    private val storage = InMemoryMessageStorage()
    private var owner: String? = "111_94"
    private var now = 5_000_000L

    /** A new instance on the same storage = the app was killed and started again. */
    private fun outbox() = MessageOutbox(storage, owner = { owner }, clock = { now })

    private fun replyRecord(o: MessageOutbox, body: String = "Hej, jeg kommer lidt senere") =
        OutboxRecord(
            key = o.replyKey("555", body)!!,
            kind = OutboxKind.REPLY,
            status = OutboxStatus.SENDING,
            body = body,
            threadId = "555",
            entryCountBefore = 3,
            matchesBefore = 0,
        )

    @Test
    fun unknown_content_can_be_sent() {
        val o = outbox()
        assertEquals(OutboxDecision.SendNow, o.decide(o.replyKey("555", "hej")!!))
    }

    @Test
    fun sending_is_written_durably_before_the_request_and_blocks_a_second_tap() {
        val o = outbox()
        val record = replyRecord(o)
        o.markSending(record)
        assertEquals(1, storage.durableWrites)
        assertEquals(OutboxDecision.InFlight, o.decide(record.key))
    }

    @Test
    fun a_send_interrupted_by_process_death_is_unknown_after_restart() {
        val first = outbox()
        val record = replyRecord(first)
        first.markSending(record)
        // Process dies here: no SENT, no UNKNOWN was ever written.

        val restarted = outbox()
        val decision = restarted.decide(record.key)
        assertTrue(decision is OutboxDecision.VerifyFirst)
        val verifying = (decision as OutboxDecision.VerifyFirst).record
        assertEquals(OutboxStatus.UNKNOWN, verifying.status)
        // The baseline needed to verify survived too.
        assertEquals(3, verifying.entryCountBefore)
        assertEquals("Hej, jeg kommer lidt senere", verifying.body)
        assertEquals(OutboxStatus.UNKNOWN, outbox().find(record.key)?.status)
    }

    @Test
    fun unknown_survives_restart_until_resolved() {
        val o = outbox()
        val record = replyRecord(o)
        o.markSending(record)
        o.markUnknown(record.key)
        val restarted = outbox()
        assertTrue(restarted.decide(record.key) is OutboxDecision.VerifyFirst)
        restarted.clear(record.key)
        assertEquals(OutboxDecision.SendNow, outbox().decide(record.key))
    }

    @Test
    fun a_confirmed_send_blocks_an_identical_one_for_a_while() {
        val o = outbox()
        val record = replyRecord(o)
        o.markSending(record)
        o.markSent(record.key)
        assertTrue(outbox().decide(record.key) is OutboxDecision.AlreadySent)

        now += MessageOutbox.SENT_TTL_MS + 1
        assertEquals(OutboxDecision.SendNow, outbox().decide(record.key))
        assertTrue(storage.map.isEmpty())
    }

    @Test
    fun very_old_records_are_forgotten() {
        val o = outbox()
        val record = replyRecord(o)
        o.markSending(record)
        o.markUnknown(record.key)
        now += MessageOutbox.MAX_AGE_MS + 1
        assertNull(outbox().find(record.key))
    }

    @Test
    fun keys_ignore_whitespace_case_and_bbcode_but_not_content() {
        val o = outbox()
        assertEquals(o.replyKey("1", "Hej  Jens\n"), o.replyKey("1", "hej jens"))
        assertEquals(o.replyKey("1", "[b]Hej[/b] Jens"), o.replyKey("1", "Hej Jens"))
        assertNotEquals(o.replyKey("1", "Hej Jens"), o.replyKey("2", "Hej Jens"))
        assertNotEquals(o.replyKey("1", "Hej Jens"), o.replyKey("1", "Hej Lea"))
        assertEquals(o.composeKey(" Fravær ", "Tekst"), o.composeKey("fravær", "tekst"))
        assertNotEquals(o.composeKey("Fravær", "Tekst"), o.composeKey("Fravær 2", "Tekst"))
    }

    @Test
    fun keys_are_per_student_and_need_a_session() {
        val mine = outbox().replyKey("1", "hej")
        owner = "222_94"
        assertNotEquals(mine, outbox().replyKey("1", "hej"))
        owner = null
        assertNull(outbox().replyKey("1", "hej"))
        assertNull(outbox().composeKey("a", "b"))
    }

    @Test
    fun unresolved_reply_is_found_by_thread() {
        val o = outbox()
        val record = replyRecord(o)
        o.markSending(record)
        assertNull(outbox().unresolvedReply("999"))
        val found = outbox().unresolvedReply("555")
        assertEquals(record.key, found?.key)
        assertEquals(OutboxStatus.UNKNOWN, found?.status)
        outbox().markSent(record.key)
        assertNull(outbox().unresolvedReply("555"))
    }

    @Test
    fun compose_record_keeps_the_send_start_for_the_sendte_check() {
        val o = outbox()
        val key = o.composeKey("Fravær", "Tekst")!!
        o.markSending(
            OutboxRecord(
                key = key,
                kind = OutboxKind.COMPOSE,
                status = OutboxStatus.SENDING,
                subject = "Fravær",
                body = "Tekst",
                sendStartedAt = "2026-12-19T10:15:30",
            ),
        )
        val record = outbox().find(key)!!
        assertEquals(java.time.LocalDateTime.of(2026, 12, 19, 10, 15, 30), record.sendStartedAtLocal)
    }
}
