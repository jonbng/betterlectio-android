package dk.betterlectio.android.feature.messages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** "May have been sent" verification: re-read Lectio and look for the message first. */
class MessageWriteVerifierTest {

    private fun entry(id: String, html: String) = ThreadEntry(
        id = id,
        topic = null,
        contentHtml = html,
        senderName = "Elev",
        sentAt = null,
    )

    private val before = listOf(
        entry("1", "<p>Hej, hvornår er afleveringen?</p>"),
        entry("2", "<p>ok</p>"),
    )

    @Test
    fun reply_found_after_timeout_counts_as_landed() {
        val after = before + entry("3", "<p>Tak &amp; god weekend<br>Mvh</p>")
        assertTrue(MessageWriteVerifier.replyLanded(before, after, "Tak & god weekend\nMvh"))
    }

    @Test
    fun reply_missing_after_reload_is_not_landed() {
        assertFalse(MessageWriteVerifier.replyLanded(before, before, "Tak & god weekend"))
    }

    @Test
    fun repeating_an_earlier_message_needs_a_new_match() {
        // "ok" already exists in the thread; only a second "ok" proves the new reply landed.
        assertFalse(MessageWriteVerifier.replyLanded(before, before, "ok"))
        assertTrue(MessageWriteVerifier.replyLanded(before, before + entry("3", "ok"), "ok"))
    }

    @Test
    fun bbcode_and_whitespace_do_not_defeat_the_match() {
        val after = before + entry("3", "<b>Vigtigt:</b>   mødet   er flyttet")
        assertTrue(MessageWriteVerifier.replyLanded(before, after, "[b]Vigtigt:[/b] mødet er flyttet"))
    }

    @Test
    fun attachment_only_reply_uses_entry_count() {
        assertTrue(MessageWriteVerifier.replyLanded(before, before + entry("3", ""), "   "))
        assertFalse(MessageWriteVerifier.replyLanded(before, before, ""))
    }

    @Test
    fun snippet_is_first_line_normalized_and_capped() {
        val s = MessageWriteVerifier.snippet("\n  [i]Hej[/i]   Lærer Hansen, " + "x".repeat(80) + "\nlinje 2")
        assertTrue(s.startsWith("hej lærer hansen,"))
        assertEquals(40, s.length)
    }

    private fun thread(topic: String, changed: LocalDateTime?) =
        MessageThread(id = topic, topic = topic, sender = "Mig", dateChanged = changed, folderId = "-80")

    @Test
    fun compose_found_in_sent_folder_since_send_started() {
        val start = LocalDateTime.of(2026, 12, 12, 10, 30)
        val sent = listOf(
            thread("Spørgsmål til opgaven", start.plusMinutes(1)),
            thread("Andet", start.minusDays(3)),
        )
        assertTrue(MessageWriteVerifier.composeLanded(sent, "Spørgsmål til opgaven", start))
    }

    @Test
    fun older_thread_with_same_subject_does_not_count() {
        val start = LocalDateTime.of(2026, 12, 12, 10, 30)
        val sent = listOf(thread("Fravær", start.minusDays(1)), thread("Fravær", null))
        assertFalse(MessageWriteVerifier.composeLanded(sent, "Fravær", start))
    }

    @Test
    fun minute_precision_clock_slack_is_tolerated() {
        val start = LocalDateTime.of(2026, 12, 12, 10, 30, 45)
        val sent = listOf(thread("Fravær", LocalDateTime.of(2026, 12, 12, 10, 28)))
        assertTrue(MessageWriteVerifier.composeLanded(sent, "fravær", start))
    }
}
