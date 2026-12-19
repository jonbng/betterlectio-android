package dk.betterlectio.android.ui.screens.messages

import dk.betterlectio.android.feature.messages.ComposeDraft
import dk.betterlectio.android.feature.messages.DraftRecipient
import dk.betterlectio.android.feature.messages.MessageRecipient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ComposeDraftConflictTest {

    private val anna = MessageRecipient("S1", "Anna Holm", "STUDENT")
    private val bo = MessageRecipient("T2", "Bo Lund", "TEACHER")

    private fun draftTo(vararg r: MessageRecipient, body: String = "Hej") = ComposeDraft(
        subject = "Emne",
        body = body,
        recipients = r.map { DraftRecipient(it.id, it.name, it.kind) },
    )

    @Test
    fun draftToSomeoneElse_asks() {
        val conflict = ComposeDraftConflict.detect(draftTo(anna), listOf(bo))
        assertEquals(listOf("Anna Holm"), conflict?.draftRecipientNames)
        assertEquals(listOf(bo), conflict?.requested)
    }

    @Test
    fun draftToTheSamePerson_justOpens() {
        assertNull(ComposeDraftConflict.detect(draftTo(anna, bo), listOf(bo)))
    }

    @Test
    fun noDraftOrNoRecipients_justOpens() {
        assertNull(ComposeDraftConflict.detect(null, listOf(bo)))
        assertNull(ComposeDraftConflict.detect(draftTo(), listOf(bo)))
        // The FAB opens compose without anyone preselected: never a question.
        assertNull(ComposeDraftConflict.detect(draftTo(anna), emptyList()))
    }

    @Test
    fun blankNamesAreLeftOut() {
        val draft = ComposeDraft(recipients = listOf(DraftRecipient("S9", "  ")))
        assertEquals(emptyList<String>(), ComposeDraftConflict.detect(draft, listOf(bo))?.draftRecipientNames)
    }
}
