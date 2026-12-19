package dk.betterlectio.android.feature.messages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageDraftStoreTest {
    private val storage = InMemoryMessageStorage()
    private var owner: String? = "111_94"
    private var now = 1_000_000L

    private fun store() = MessageDraftStore(storage, owner = { owner }, clock = { now })

    private val recipients = listOf(
        MessageRecipient("S123", "Lea Hansen", "STUDENT"),
        MessageRecipient("T9", "Jens Lærer", "TEACHER"),
    )

    @Test
    fun compose_draft_round_trips_subject_body_and_recipient_keys_titles_kinds() {
        store().saveCompose(ComposeDraft.of("Fravær", "Hej Jens", recipients, repliesNotAllowed = true))

        val loaded = store().loadCompose()!!
        assertEquals("Fravær", loaded.subject)
        assertEquals("Hej Jens", loaded.body)
        assertTrue(loaded.repliesNotAllowed)
        assertEquals(recipients, loaded.toRecipients())
        assertEquals(now, loaded.updatedAtMs)
    }

    @Test
    fun compose_draft_survives_a_process_death_and_a_session_wipe() {
        store().saveCompose(ComposeDraft.of("Emne", "Tekst", recipients, false))
        // A session expiry clears the offline caches and the in-memory screens; the draft
        // store is neither, and a new instance (new process) reads the same file.
        val afterRestart = store()
        assertEquals("Tekst", afterRestart.loadCompose()?.body)
    }

    @Test
    fun saving_an_empty_compose_draft_clears_the_slot() {
        val s = store()
        s.saveCompose(ComposeDraft.of("Emne", "", emptyList(), false))
        s.saveCompose(ComposeDraft.of(" ", "", emptyList(), false))
        assertNull(s.loadCompose())
        assertTrue(storage.map.isEmpty())
    }

    @Test
    fun clear_compose_removes_it() {
        val s = store()
        s.saveCompose(ComposeDraft.of("Emne", "Tekst", recipients, false))
        s.clearCompose()
        assertNull(s.loadCompose())
    }

    @Test
    fun drafts_are_per_student() {
        store().saveCompose(ComposeDraft.of("Mit emne", "Min tekst", recipients, false))
        store().saveReply("777", "mit svar")
        owner = "222_94"
        assertNull(store().loadCompose())
        assertNull(store().loadReply("777"))
        assertTrue(store().threadsWithReplyDrafts().isEmpty())
        owner = "111_94"
        assertEquals("Min tekst", store().loadCompose()?.body)
    }

    @Test
    fun without_a_signed_in_student_nothing_is_stored() {
        owner = null
        val s = store()
        s.saveCompose(ComposeDraft.of("Emne", "Tekst", recipients, false))
        s.saveReply("1", "svar")
        assertTrue(storage.map.isEmpty())
        assertNull(s.loadCompose())
    }

    @Test
    fun typing_after_the_session_expired_still_lands_in_that_students_drafts() {
        val s = store()
        s.saveReply("1", "jeg kommer lidt")
        // Lectio logged the student out mid-reply; the screen stays up while they re-login.
        owner = null
        s.saveReply("1", "jeg kommer lidt senere")
        s.saveCompose(ComposeDraft.of("Emne", "Tekst", recipients, false))
        assertNull("nothing is read back without a session", s.loadReply("1"))

        // Same student back (also after a process death): everything typed is there.
        owner = "111_94"
        assertEquals("jeg kommer lidt senere", store().loadReply("1"))
        assertEquals("Tekst", store().loadCompose()?.body)
    }

    @Test
    fun reply_drafts_are_kept_per_thread() {
        val s = store()
        s.saveReply("100", "svar til 100")
        s.saveReply("200", "svar til 200")
        assertEquals("svar til 100", store().loadReply("100"))
        assertEquals("svar til 200", store().loadReply("200"))
        assertEquals(setOf("100", "200"), store().threadsWithReplyDrafts())

        s.saveReply("100", "   ")
        assertNull(s.loadReply("100"))
        s.clearReply("200")
        assertNull(s.loadReply("200"))
        assertTrue(s.threadsWithReplyDrafts().isEmpty())
    }

    @Test
    fun old_drafts_expire() {
        store().saveCompose(ComposeDraft.of("Emne", "Tekst", recipients, false))
        store().saveReply("100", "svar")
        now += MessageDraftStore.MAX_AGE_MS + 1
        assertNull(store().loadCompose())
        assertNull(store().loadReply("100"))
        assertTrue(storage.map.isEmpty())
    }

    @Test
    fun a_corrupt_entry_is_dropped_instead_of_crashing() {
        storage.put("compose|111_94", "{not json")
        assertNull(store().loadCompose())
        assertFalse(storage.map.containsKey("compose|111_94"))
    }

    @Test
    fun same_content_ignores_save_time_and_recipient_names() {
        val a = ComposeDraft.of("Emne", "Tekst", recipients, false).copy(updatedAtMs = 1)
        val b = ComposeDraft.of("Emne", "Tekst", recipients, false).copy(updatedAtMs = 2)
        assertTrue(a.sameContentAs(b))
        assertFalse(a.sameContentAs(b.copy(body = "Tekst!")))
        assertFalse(a.sameContentAs(b.copy(recipients = b.recipients.take(1))))
        assertFalse(a.sameContentAs(null))
    }
}
