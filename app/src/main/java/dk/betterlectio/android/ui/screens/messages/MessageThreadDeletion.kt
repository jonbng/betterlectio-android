package dk.betterlectio.android.ui.screens.messages

import dk.betterlectio.android.R
import dk.betterlectio.android.core.i18n.UiText
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.messages.MessageThread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** One-shot snackbar text; [id] lets the screen consume exactly the one it showed. */
data class MessagesNotice(val id: Long, val text: UiText)

/**
 * Deleting a thread, honestly: the thread stays in the list (marked as being deleted) until
 * Lectio answered, and "Tråden er slettet" only appears once it did. A failure keeps the
 * thread and says so. When the answer itself got lost (WriteOutcomeUnknown) the folder is
 * re-read: Lectio's delete button is a delete/restore toggle, so it is never just pressed again.
 */
internal class ThreadDeletion(
    private val state: MutableStateFlow<MessagesUiState>,
    private val delete: suspend (MessageThread) -> AppResult<Unit>,
    private val stillListed: suspend (MessageThread) -> Boolean?,
    private val nextNoticeId: () -> Long,
) {
    /** @return true when Lectio confirmed the delete. */
    suspend fun delete(thread: MessageThread): Boolean {
        if (thread.id in state.value.deletingThreadIds) return false
        state.update { it.copy(deletingThreadIds = it.deletingThreadIds + thread.id) }
        val confirmed = when (val result = delete.invoke(thread)) {
            is AppResult.Success -> true
            is AppResult.Failure ->
                result.error is AppError.WriteOutcomeUnknown && stillListed(thread) == false
        }
        state.update { s ->
            val remaining = s.deletingThreadIds - thread.id
            if (confirmed) {
                s.copy(
                    deletingThreadIds = remaining,
                    threads = s.threads.filterNot { it.id == thread.id },
                    detail = s.detail?.takeUnless { it.thread.id == thread.id },
                    notice = MessagesNotice(nextNoticeId(), UiText.Res(R.string.message_thread_deleted)),
                )
            } else {
                s.copy(
                    deletingThreadIds = remaining,
                    notice = MessagesNotice(nextNoticeId(), UiText.Res(R.string.message_thread_delete_failed)),
                )
            }
        }
        return confirmed
    }
}
