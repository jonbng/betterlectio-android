package dk.betterlectio.android.ui.screens.messages

import dk.betterlectio.android.R
import dk.betterlectio.android.core.i18n.UiText
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.messages.MessageFolder
import dk.betterlectio.android.feature.messages.MessageThread
import dk.betterlectio.android.feature.messages.MessageThreadDetail
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadDeletionTest {
    private val thread = MessageThread(
        id = "\$LB2\$_MC_\$_101",
        topic = "Fravær i morgen",
        sender = "Anna Lærer",
        dateChanged = null,
        folderId = MessageFolder.NEWEST.id,
        normalizedId = "101",
    )
    private val other = thread.copy(id = "\$LB2\$_MC_\$_202", normalizedId = "202", topic = "Andet")

    private fun state(withDetail: Boolean = false) = MutableStateFlow(
        MessagesUiState(
            loading = false,
            threads = listOf(thread, other),
            detail = if (withDetail) MessageThreadDetail(thread, emptyList()) else null,
        ),
    )

    private var seq = 0L
    private fun deletion(
        state: MutableStateFlow<MessagesUiState>,
        delete: suspend (MessageThread) -> AppResult<Unit>,
        stillListed: suspend (MessageThread) -> Boolean? = { error("must not re-read the folder") },
    ) = ThreadDeletion(state, delete, stillListed, nextNoticeId = { ++seq })

    private fun MessagesUiState.noticeRes(): Int? = (notice?.text as? UiText.Res)?.id

    @Test
    fun nothing_is_said_or_removed_until_lectio_answers() = runTest {
        val s = state()
        val answer = CompletableDeferred<AppResult<Unit>>()
        val pending = async { deletion(s, { answer.await() }).delete(thread) }
        yield()

        // Waiting for Lectio: the row is still there, only marked as being deleted.
        assertTrue(thread.id in s.value.deletingThreadIds)
        assertEquals(listOf(thread, other), s.value.threads)
        assertNull("no 'Tråden er slettet' before Lectio confirmed", s.value.notice)

        answer.complete(AppResult.Success(Unit))
        assertTrue(pending.await())
        assertEquals(listOf(other), s.value.threads)
        assertTrue(s.value.deletingThreadIds.isEmpty())
        assertEquals(R.string.message_thread_deleted, s.value.noticeRes())
    }

    @Test
    fun a_failed_delete_keeps_the_thread_and_says_so() = runTest {
        val s = state(withDetail = true)
        val ok = deletion(s, { AppResult.Failure(AppError.Network("offline")) }).delete(thread)

        assertFalse(ok)
        assertEquals(listOf(thread, other), s.value.threads)
        assertNotNull("the open thread stays open", s.value.detail)
        assertTrue(s.value.deletingThreadIds.isEmpty())
        assertEquals(R.string.message_thread_delete_failed, s.value.noticeRes())
    }

    @Test
    fun a_confirmed_delete_closes_the_open_thread_only_afterwards() = runTest {
        val s = state(withDetail = true)
        val answer = CompletableDeferred<AppResult<Unit>>()
        val pending = async { deletion(s, { answer.await() }).delete(thread) }
        yield()
        assertNotNull("the screen must not pop before Lectio answered", s.value.detail)

        answer.complete(AppResult.Success(Unit))
        pending.await()
        assertNull(s.value.detail)
        assertEquals(R.string.message_thread_deleted, s.value.noticeRes())
    }

    @Test
    fun a_lost_answer_is_resolved_by_reading_the_folder_never_by_pressing_again() = runTest {
        var deletes = 0
        val s = state()
        val ok = deletion(
            s,
            delete = { deletes++; AppResult.Failure(AppError.WriteOutcomeUnknown("timeout")) },
            stillListed = { false },
        ).delete(thread)

        assertTrue(ok)
        assertEquals(1, deletes)
        assertEquals(listOf(other), s.value.threads)
        assertEquals(R.string.message_thread_deleted, s.value.noticeRes())
    }

    @Test
    fun a_lost_answer_that_cannot_be_checked_is_reported_as_failed() = runTest {
        for (listed in listOf(true, null)) {
            val s = state()
            val ok = deletion(
                s,
                delete = { AppResult.Failure(AppError.WriteOutcomeUnknown("timeout")) },
                stillListed = { listed },
            ).delete(thread)
            assertFalse(ok)
            assertEquals(listOf(thread, other), s.value.threads)
            assertEquals(R.string.message_thread_delete_failed, s.value.noticeRes())
        }
    }

    @Test
    fun a_second_delete_of_the_same_thread_while_waiting_is_ignored() = runTest {
        var deletes = 0
        val s = state()
        val answer = CompletableDeferred<AppResult<Unit>>()
        val d = deletion(s, { deletes++; answer.await() })
        val first = async { d.delete(thread) }
        yield()
        // Lectio's delete is a delete/restore toggle: a second press would undo the first.
        assertFalse(d.delete(thread))
        answer.complete(AppResult.Success(Unit))
        assertTrue(first.await())
        assertEquals(1, deletes)
    }

    @Test
    fun each_notice_has_a_fresh_id_so_the_screen_shows_it_once() = runTest {
        val s = state()
        val d = deletion(s, { AppResult.Failure(AppError.Network("offline")) })
        d.delete(thread)
        val firstId = s.value.notice?.id
        d.delete(thread)
        assertNotNull(firstId)
        assertTrue(s.value.notice!!.id != firstId)
    }
}
