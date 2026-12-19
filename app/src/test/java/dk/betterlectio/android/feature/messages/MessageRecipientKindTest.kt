package dk.betterlectio.android.feature.messages

import dk.betterlectio.android.core.lectio.scrape.LectioUrls
import dk.betterlectio.android.feature.directory.DirectoryEntityKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageRecipientKindTest {
    @Test
    fun directory_kinds_used_for_recipients_map_to_a_label_kind() {
        // searchRecipients stores DirectoryEntityKind.name; it must never reach the UI raw.
        assertEquals(MessageRecipientKind.STUDENT, MessageRecipient("S1", "A", DirectoryEntityKind.STUDENT.name).recipientKind)
        assertEquals(MessageRecipientKind.TEACHER, MessageRecipient("T1", "B", DirectoryEntityKind.TEACHER.name).recipientKind)
        assertEquals(MessageRecipientKind.TEAM, MessageRecipient("H1", "1.x Da", DirectoryEntityKind.HOLD.name).recipientKind)
        assertEquals(MessageRecipientKind.GROUP, MessageRecipient("G1", "Kor", DirectoryEntityKind.GROUP.name).recipientKind)
    }

    @Test
    fun unknown_or_legacy_kinds_show_no_label_instead_of_a_raw_key() {
        assertNull(MessageRecipient("x", "y").recipientKind) // default "person"
        assertNull(MessageRecipientKind.from(""))
        assertNull(MessageRecipientKind.from(null))
        assertNull(MessageRecipientKind.from(DirectoryEntityKind.ROOM.name))
    }

    @Test
    fun kinds_from_saved_drafts_round_trip() {
        val draft = ComposeDraft.of(
            subject = "s",
            body = "b",
            recipients = listOf(MessageRecipient("T9", "Lærer", DirectoryEntityKind.TEACHER.name)),
            repliesNotAllowed = false,
        )
        assertEquals(MessageRecipientKind.TEACHER, draft.toRecipients().single().recipientKind)
    }

    @Test
    fun lectio_links_for_the_system_browser_are_plain_and_validated() {
        assertEquals(
            "https://www.lectio.dk/lectio/94/beskeder2.aspx?type=visbesked&id=123456",
            LectioUrls.messageThreadWebUrl(94, "123456"),
        )
        assertNull(LectioUrls.messageThreadWebUrl(94, "\$LB2\$_MC_\$_123"))
        assertNull(LectioUrls.messageThreadWebUrl(0, "123"))
        assertEquals(
            "https://www.lectio.dk/lectio/94/ElevAflevering.aspx?elevid=555&exerciseid=777",
            LectioUrls.assignmentWebUrl(94, "555", "777"),
        )
        assertNull(LectioUrls.assignmentWebUrl(94, "555", "abc"))
        assertNull(LectioUrls.assignmentWebUrl(94, "", "777"))
    }
}
