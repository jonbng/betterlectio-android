package dk.betterlectio.android.core.cache

import dk.betterlectio.android.feature.messages.ComposeDraft
import dk.betterlectio.android.feature.messages.InMemoryMessageStorage
import dk.betterlectio.android.feature.messages.MessageDraftStore
import dk.betterlectio.android.feature.messages.MessageOutbox
import dk.betterlectio.android.feature.messages.OutboxKind
import dk.betterlectio.android.feature.messages.OutboxRecord
import dk.betterlectio.android.feature.messages.OutboxStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which wipe runs on which path, with fake caches and real draft/outbox stores on fake storage. */
class OfflineDataCleanerTest {
    private val ran = mutableListOf<String>()
    private var roomWiped = 0
    private var owner: String? = "111_94"

    private val draftStorage = InMemoryMessageStorage()
    private val outboxStorage = InMemoryMessageStorage()
    private val drafts = MessageDraftStore(draftStorage, owner = { owner }, clock = { 1_000L })
    private val outbox = MessageOutbox(outboxStorage, owner = { owner }, clock = { 1_000L })

    private fun cleaner(failing: String? = null) = OfflineDataCleaner(
        offlineSteps = listOf("SimpleCache", "EntityOfflineStore", "Attachment cache").map { name ->
            OfflineDataCleaner.Step(name) {
                ran += name
                if (name == failing) error("boom")
            }
        },
        draftSteps = listOf(
            OfflineDataCleaner.Step("Message drafts") { ran += "drafts"; drafts.clearAllStudents() },
            OfflineDataCleaner.Step("Message outbox") { ran += "outbox"; outbox.clearAllStudents() },
        ),
        wipeRoom = { roomWiped++ },
        scope = CoroutineScope(Dispatchers.Unconfined),
    )

    private fun seed() {
        drafts.saveCompose(ComposeDraft(subject = "Fravær", body = "Hej Peter"))
        drafts.saveReply("555", "Tak!")
        owner = "222_94" // a second student on the same phone
        drafts.saveReply("777", "Ses i morgen")
        owner = "111_94"
        val key = outbox.replyKey("555", "Tak!")!!
        outbox.markSending(
            OutboxRecord(key = key, kind = OutboxKind.REPLY, status = OutboxStatus.SENDING, body = "Tak!", threadId = "555"),
        )
        outbox.markUnknown(key)
    }

    @Test
    fun explicit_logout_also_wipes_drafts_and_outbox_for_every_student() {
        seed()
        cleaner().clearAll(includeDrafts = true)

        assertEquals(listOf("SimpleCache", "EntityOfflineStore", "Attachment cache", "drafts", "outbox"), ran)
        assertEquals(1, roomWiped)
        assertTrue(draftStorage.map.isEmpty())
        assertTrue(outboxStorage.map.isEmpty())
        assertNull(drafts.loadCompose())
        assertNull(drafts.loadReply("555"))
        assertNull(outbox.unresolvedReply("555"))
    }

    @Test
    fun session_loss_keeps_drafts_and_outbox() {
        seed()
        cleaner().clearAll(includeDrafts = false)

        assertEquals(listOf("SimpleCache", "EntityOfflineStore", "Attachment cache"), ran)
        assertEquals(1, roomWiped)
        assertNotNull(drafts.loadCompose())
        assertEquals("Tak!", drafts.loadReply("555"))
        assertNotNull(outbox.unresolvedReply("555"))
    }

    @Test
    fun the_default_is_the_session_loss_path() {
        seed()
        cleaner().clearAll()
        assertNotNull(drafts.loadCompose())
    }

    @Test
    fun a_failing_step_does_not_stop_the_rest() {
        seed()
        cleaner(failing = "EntityOfflineStore").clearAll(includeDrafts = true)
        assertEquals(listOf("SimpleCache", "EntityOfflineStore", "Attachment cache", "drafts", "outbox"), ran)
        assertTrue(draftStorage.map.isEmpty())
    }

    @Test
    fun after_the_wipe_a_still_open_screen_cannot_write_under_the_old_student() {
        drafts.saveCompose(ComposeDraft(body = "før"))
        owner = null // logged out, compose screen still up
        cleaner().clearAll(includeDrafts = true)
        drafts.saveCompose(ComposeDraft(body = "efter"))
        assertTrue(draftStorage.map.isEmpty())
    }
}
