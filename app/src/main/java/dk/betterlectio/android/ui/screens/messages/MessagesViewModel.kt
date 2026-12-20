package dk.betterlectio.android.ui.screens.messages

import android.os.SystemClock

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dk.betterlectio.android.core.analytics.AppAnalytics
import com.posthog.PostHog
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.betterlectio.android.R
import dk.betterlectio.android.core.i18n.UiText
import dk.betterlectio.android.core.i18n.toUiText
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.core.cache.CacheFreshness
import dk.betterlectio.android.feature.messages.ComposeAttachment
import dk.betterlectio.android.feature.messages.ComposeDraft
import dk.betterlectio.android.feature.messages.ComposeMessageDraft
import dk.betterlectio.android.feature.messages.MessageDraftStore
import dk.betterlectio.android.feature.messages.MessageOutbox
import dk.betterlectio.android.feature.messages.MessageSendFlow
import dk.betterlectio.android.feature.messages.MessageWriteVerifier
import dk.betterlectio.android.feature.messages.OutboxKind
import dk.betterlectio.android.feature.messages.OutboxRecord
import dk.betterlectio.android.feature.messages.OutboxStatus
import dk.betterlectio.android.feature.messages.SendOutcome
import dk.betterlectio.android.feature.messages.MessageFolder
import dk.betterlectio.android.feature.messages.MessageEditDraft
import dk.betterlectio.android.feature.messages.MessageRecipient
import dk.betterlectio.android.feature.messages.MessageLocator
import dk.betterlectio.android.feature.messages.MessageReactionEmoji
import dk.betterlectio.android.feature.messages.MessageReactionGroup
import dk.betterlectio.android.feature.messages.MessageReactionParticipant
import dk.betterlectio.android.feature.messages.MessageRepository
import dk.betterlectio.android.feature.messages.MessageThread
import dk.betterlectio.android.feature.messages.MessageThreadDetail
import dk.betterlectio.android.feature.messages.PendingComposeRecipient
import dk.betterlectio.android.feature.notifications.PendingNotificationThread
import dk.betterlectio.android.feature.search.PendingMessageThread
import dk.betterlectio.android.feature.review.ReviewPromptCoordinator
import dk.betterlectio.android.feature.review.ReviewTrigger
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.time.LocalDateTime
import java.time.ZoneId
import javax.inject.Inject

data class MessagesUiState(
    val loading: Boolean = true,
    val folders: List<MessageFolder> = MessageFolder.defaults,
    val selectedFolder: MessageFolder = MessageFolder.NEWEST,
    val threads: List<MessageThread> = emptyList(),
    val detail: MessageThreadDetail? = null,
    val error: AppError? = null,
    val replyText: String = "",
    val replyAttachments: List<ComposeAttachment> = emptyList(),
    val replyError: UiText? = null,
    val reactionPendingTarget: MessageLocator? = null,
    val reactionError: UiText? = null,
    val editDraft: MessageEditDraft? = null,
    val editTitle: String = "",
    val editBody: String = "",
    val editLoading: Boolean = false,
    val editSaving: Boolean = false,
    val editError: UiText? = null,
    val showCompose: Boolean = false,
    val composeSubject: String = "",
    val composeBody: String = "",
    val recipientQuery: String = "",
    val recipientResults: List<MessageRecipient> = emptyList(),
    val selectedRecipients: List<MessageRecipient> = emptyList(),
    val repliesNotAllowed: Boolean = false,
    val composeAttachments: List<ComposeAttachment> = emptyList(),
    val isSending: Boolean = false,
    /** Error / status line under the compose form. */
    val composeMessage: UiText? = null,
    /** Bumped when compose should be shown (e.g. directory preselect handoff). */
    val composeNavToken: Int = 0,
    /** Opening a thread failed (kept apart from the list error so retry re-opens the thread). */
    val detailError: AppError? = null,
    /** The thread being opened or shown; "Prøv igen" re-opens exactly this one. */
    val openingThread: MessageThread? = null,
    /** Threads whose delete is waiting for Lectio's answer. */
    val deletingThreadIds: Set<String> = emptySet(),
    /** One-shot snackbar (deleted, delete failed, draft saved, sent). */
    val notice: MessagesNotice? = null,
    /** Outbox verdict for the reply in the box ("allerede sendt" / "ikke sikre"). */
    val replyNotice: SendNotice? = null,
    /** Same for the new message. */
    val composeNotice: SendNotice? = null,
    /** "Tjek igen" is reading Lectio. */
    val isChecking: Boolean = false,
    /** Compose was pre-filled from a saved draft. */
    val composeDraftRestored: Boolean = false,
    /** Back was pressed in compose with unsaved changes: "Gem som kladde?". */
    val showLeaveComposeDialog: Boolean = false,
    /** Normalized ids of threads with a half-written reply ("Kladde" in the list). */
    val replyDraftThreadIds: Set<String> = emptySet(),
    /** "Send besked" from a profile met a saved draft to someone else: ask before mixing them. */
    val composeDraftConflict: ComposeDraftConflict? = null,
)

/**
 * A saved "Ny besked" draft is addressed to [draftRecipientNames], and the student asked to
 * write to [requested] (from a profile). They pick: continue the draft, or start over.
 */
data class ComposeDraftConflict(
    val draftRecipientNames: List<String>,
    val requested: List<MessageRecipient>,
) {
    companion object {
        /**
         * A conflict only when the saved draft already has recipients and someone asked for is
         * not among them. A draft without recipients, or one to the same person, just opens.
         */
        fun detect(saved: ComposeDraft?, requested: List<MessageRecipient>): ComposeDraftConflict? {
            if (saved == null || requested.isEmpty()) return null
            val savedIds = saved.recipients.map { it.id }.toSet()
            if (savedIds.isEmpty() || requested.all { it.id in savedIds }) return null
            return ComposeDraftConflict(
                draftRecipientNames = saved.recipients.map { it.name.trim() }.filter { it.isNotEmpty() },
                requested = requested,
            )
        }
    }
}

/** What the outbox knows about the content in a send box. */
enum class SendNotice {
    /** Lectio already has it: sending again would duplicate it. */
    ALREADY_SENT,

    /** It may or may not have reached Lectio. */
    UNSURE,
}

@HiltViewModel
class MessagesViewModel @Inject constructor(
    private val repository: MessageRepository,
    private val pendingCompose: PendingComposeRecipient,
    private val pendingSearchThread: PendingMessageThread,
    private val reviewPromptCoordinator: ReviewPromptCoordinator,
    private val drafts: MessageDraftStore,
    private val outbox: MessageOutbox,
    private val pendingThread: PendingNotificationThread,
) : ViewModel() {
    private val _state = MutableStateFlow(MessagesUiState())
    val state: StateFlow<MessagesUiState> = _state.asStateFlow()
    val unreadCount = repository.unreadCount
    private var refreshJob: Job? = null
    private var replyDraftJob: Job? = null
    private var composeDraftJob: Job? = null
    private var noticeSeq = 0L
    private val sendFlow = MessageSendFlow(outbox)
    private val deletion = ThreadDeletion(
        state = _state,
        delete = repository::deleteThread,
        stillListed = repository::isThreadStillListed,
        nextNoticeId = ::nextNoticeId,
    )

    /** What compose held when it opened (saved draft or the preselected recipients). */
    private var composeBaseline: ComposeDraft = ComposeDraft()

    /** Recipients compose started with, for "Kassér kladde". */
    private var composeFreshRecipients: List<MessageRecipient> = emptyList()

    init {
        _state.update { it.copy(folders = repository.knownFolders()) }
        refreshIfStale()
        refreshReplyDraftMarkers()
        viewModelScope.launch {
            pendingCompose.pending.collect { offered ->
                if (offered == null) return@collect
                val recipient = pendingCompose.consume() ?: return@collect
                openCompose(preselected = listOf(recipient))
            }
        }
        viewModelScope.launch {
            pendingThread.pending.collect { offered ->
                if (offered == null) return@collect
                val threadId = pendingThread.consume() ?: return@collect
                openNotifiedThread(threadId)
            }
        }
        // A message tapped on Søg (Mere) → open that thread here.
        viewModelScope.launch {
            pendingSearchThread.pending.collect { offered ->
                if (offered == null) return@collect
                val thread = pendingSearchThread.consume() ?: return@collect
                openThread(thread)
            }
        }
    }

    /**
     * A "Ny besked fra …" tap: open that thread once the list has loaded. The poll found it in
     * Ulæst, so that (cached) list is the fallback; if it is in neither, the list stays.
     */
    private suspend fun openNotifiedThread(threadId: String) {
        refreshJob?.join()
        val thread = _state.value.threads.firstOrNull { it.id == threadId }
            ?: (repository.loadFolder(MessageFolder.UNREAD, forceRefresh = false) as? AppResult.Success)
                ?.data
                ?.firstOrNull { it.id == threadId }
            ?: return
        openThread(thread)
    }

    fun refresh(force: Boolean = false) {
        if (!force) {
            refreshIfStale()
            return
        }
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val analyticsStartedAt = SystemClock.elapsedRealtime()
            _state.update { it.copy(loading = true, error = null) }
            applyFolderResult(repository.loadFolder(_state.value.selectedFolder, forceRefresh = true), analyticsStartedAt)
            refreshUnreadIfNeeded(force = true)
        }
    }

    fun onVisible() = refreshIfStale()

    private fun refreshIfStale() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            val folder = _state.value.selectedFolder
            val freshness = repository.folderCacheFreshness(folder)
            _state.update { it.copy(loading = true, error = null) }
            if (freshness != CacheFreshness.MISSING) {
                applyFolderResult(repository.loadFolder(folder, forceRefresh = false))
            }
            if (freshness != CacheFreshness.FRESH) {
                _state.update { it.copy(loading = true) }
                val analyticsStartedAt = SystemClock.elapsedRealtime()
                applyFolderResult(repository.loadFolder(folder, forceRefresh = true), analyticsStartedAt)
            }
            refreshUnreadIfNeeded(force = false)
        }
    }

    private fun applyFolderResult(res: AppResult<List<MessageThread>>, analyticsStartedAt: Long? = null) {
        // The list page also carries Lectio's folder tree (hold and group folders).
        val folders = repository.knownFolders()
        if (folders != _state.value.folders) _state.update { it.copy(folders = folders) }
        when (res) {
                is AppResult.Success -> {
                    analyticsStartedAt?.let { AppAnalytics.captureLoad("messages", "success", it) }
                    _state.update {
                    it.copy(loading = false, threads = res.data)
                    }
                    refreshReplyDraftMarkers()
                }
                is AppResult.Failure -> {
                    analyticsStartedAt?.let {
                        AppAnalytics.captureLoad(
                            "messages",
                            "failure",
                            it,
                            mapOf("failure_code" to res.error.code),
                        )
                    }
                    _state.update {
                    it.copy(loading = false, error = res.error)
                    }
                }
        }
    }

    private suspend fun refreshUnreadIfNeeded(force: Boolean) {
        if (_state.value.selectedFolder.id == MessageFolder.UNREAD.id) return
        if (force || repository.folderCacheFreshness(MessageFolder.UNREAD) != CacheFreshness.FRESH) {
            repository.refreshUnreadBadge()
        }
    }

    fun selectFolder(folder: MessageFolder) {
        refreshJob?.cancel()
        val switching = folder.id != _state.value.selectedFolder.id
        _state.update {
            if (switching) {
                // Never show the old folder's threads under the new folder's name while loading.
                it.copy(selectedFolder = folder, threads = emptyList(), error = null)
            } else {
                it.copy(selectedFolder = folder)
            }
        }
        refreshIfStale()
    }

    fun openThread(thread: MessageThread) {
        PostHog.capture(
            event = "message_thread_opened",
            properties = mapOf("is_unread" to thread.unread),
        )
        _state.update { it.copy(openingThread = thread, detailError = null) }
        viewModelScope.launch {
            // iOS selectThread + markAsRead: optimistic local read, then server READMESSAGE_
            // and unread badge refresh. Opening alone used to leave list/badge stuck on unread.
            val wasUnread = thread.unread
            if (wasUnread) {
                _state.update { s ->
                    s.copy(
                        loading = true,
                        threads = s.threads.map { t ->
                            if (t.id == thread.id) t.copy(unread = false) else t
                        },
                    )
                }
                repository.markRead(thread)
            } else {
                _state.update { it.copy(loading = true) }
            }

            val opened = thread.copy(unread = false)
            when (val res = repository.loadThread(opened, forceNetwork = wasUnread)) {
                is AppResult.Success -> {
                    val detail = res.data.copy(thread = res.data.thread.copy(unread = false))
                    val threadKey = threadKey(opened)
                    // A reply whose outcome was unknown (maybe from before an app restart):
                    // if the freshly loaded thread shows it, it was sent.
                    outbox.unresolvedReply(threadKey)?.let { record ->
                        if (MessageWriteVerifier.replyLanded(
                                record.entryCountBefore,
                                record.matchesBefore,
                                detail.entries,
                                record.body,
                            )
                        ) {
                            outbox.markSent(record.key)
                            if (drafts.loadReply(threadKey)?.trim() == record.body) {
                                drafts.clearReply(threadKey)
                            }
                        }
                    }
                    _state.update {
                        val sameThread = it.detail?.thread?.id == opened.id
                        val text = if (sameThread && it.replyText.isNotBlank()) {
                            it.replyText
                        } else {
                            drafts.loadReply(threadKey).orEmpty()
                        }
                        it.copy(
                            loading = false,
                            detail = detail,
                            detailError = null,
                            replyText = text,
                            replyAttachments = if (sameThread) it.replyAttachments else emptyList(),
                            replyError = if (sameThread) it.replyError else null,
                            replyNotice = if (sameThread && it.replyNotice != null) {
                                it.replyNotice
                            } else {
                                replyNoticeFor(threadKey, text)
                            },
                        )
                    }
                }
                is AppResult.Failure -> _state.update {
                    it.copy(loading = false, detailError = res.error)
                }
            }
            repository.refreshUnreadBadge()
        }
    }

    /** "Prøv igen" on a thread that failed to open: open the same thread again. */
    fun retryOpenThread() {
        val thread = _state.value.openingThread ?: return
        openThread(thread)
    }

    fun closeDetail() {
        flushReplyDraft()
        _state.update {
            it.copy(
                detail = null,
                detailError = null,
                openingThread = null,
                replyText = "",
                replyAttachments = emptyList(),
                replyError = null,
                replyNotice = null,
            )
        }
        refreshReplyDraftMarkers()
    }

    fun onReplyChange(t: String) {
        val detail = _state.value.detail
        _state.update {
            it.copy(
                replyText = t,
                replyError = null,
                // The verdict was about the text that was in the box.
                replyNotice = it.replyNotice.takeIf { _ -> t.trim() == it.replyText.trim() },
            )
        }
        if (detail == null) return
        val key = threadKey(detail.thread)
        replyDraftJob?.cancel()
        replyDraftJob = viewModelScope.launch {
            delay(DRAFT_SAVE_DEBOUNCE_MS)
            drafts.saveReply(key, t)
        }
    }

    fun addReplyAttachments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _state.update { s ->
            val existing = s.replyAttachments.toMutableList()
            for (uri in uris) {
                if (existing.size >= MAX_ATTACHMENTS) break
                if (existing.any { it.uri == uri }) continue
                existing += repository.resolveAttachmentMeta(uri)
            }
            s.copy(replyAttachments = existing)
        }
    }

    fun removeReplyAttachment(uri: Uri) {
        _state.update { s ->
            s.copy(replyAttachments = s.replyAttachments.filterNot { it.uri == uri })
        }
    }

    /**
     * Send the reply in the box. Every call is one tap: an earlier unresolved send of the same
     * text is checked in Lectio first (unless [force], "Send alligevel"), and nothing is ever
     * re-sent automatically.
     */
    fun sendReply(force: Boolean = false) {
        val current = _state.value
        val detail = current.detail ?: return
        val text = current.replyText.trim()
        if (text.isEmpty() || current.isSending || current.isChecking) return
        val attachments = current.replyAttachments
        val sigIds = buildList {
            detail.thread.senderEntityId?.let { add(it) }
            detail.receiverEntityIds.forEach { add(it) }
            detail.entries.mapNotNullTo(this) { it.senderEntityId }
        }.distinct()
        val threadKey = threadKey(detail.thread)
        val key = outbox.replyKey(threadKey, text) ?: return
        val record = OutboxRecord(
            key = key,
            kind = OutboxKind.REPLY,
            status = OutboxStatus.SENDING,
            subject = detail.thread.topic,
            body = text,
            threadId = threadKey,
            entryCountBefore = detail.entries.size,
            matchesBefore = MessageWriteVerifier.countMatches(detail.entries, text),
        )
        flushReplyDraft()
        viewModelScope.launch {
            _state.update { it.copy(isSending = true, replyError = null, replyNotice = null) }
            val outcome = sendFlow.run(
                record = record,
                force = force,
                send = {
                    try {
                        withTimeout(SEND_TIMEOUT_MS) {
                            repository.reply(
                                thread = detail.thread,
                                body = text,
                                attachments = attachments,
                                recipientIdsForSignature = sigIds,
                            )
                        }
                    } catch (_: TimeoutCancellationException) {
                        // The POST may still be in flight / have landed.
                        AppResult.Failure(AppError.WriteOutcomeUnknown("client_timeout"))
                    }
                },
                verify = { r -> verifyReply(detail.thread, r) },
            )
            when (outcome) {
                SendOutcome.Sent -> onReplySent(detail, attachments, text)
                SendOutcome.AlreadySent -> {
                    _state.update { it.copy(isSending = false, replyNotice = SendNotice.ALREADY_SENT) }
                    // The check re-read the thread: show it.
                    openThread(detail.thread)
                }
                SendOutcome.Unsure -> {
                    reviewPromptCoordinator.reportRecentError()
                    _state.update { it.copy(isSending = false, replyNotice = SendNotice.UNSURE) }
                }
                is SendOutcome.NotSent -> {
                    reviewPromptCoordinator.reportRecentError()
                    _state.update {
                        it.copy(
                            isSending = false,
                            replyError = if (outcome.error is AppError.WriteOutcomeUnknown) {
                                UiText.Res(R.string.message_reply_not_sent)
                            } else {
                                outcome.error.toUiText()
                            },
                        )
                    }
                }
                SendOutcome.Busy -> _state.update { it.copy(isSending = false) }
            }
        }
    }

    /** "Tjek igen": look in the thread for the reply in the box, without sending anything. */
    fun recheckReply() {
        val current = _state.value
        val detail = current.detail ?: return
        val text = current.replyText.trim()
        if (text.isEmpty() || current.isSending || current.isChecking) return
        val key = outbox.replyKey(threadKey(detail.thread), text) ?: return
        viewModelScope.launch {
            _state.update { it.copy(isChecking = true, replyError = null) }
            val outcome = sendFlow.recheck(key) { r -> verifyReply(detail.thread, r) }
            _state.update {
                when (outcome) {
                    null -> it.copy(
                        isChecking = false,
                        replyNotice = null,
                        replyError = UiText.Res(R.string.message_reply_not_there),
                    )
                    SendOutcome.AlreadySent -> it.copy(isChecking = false, replyNotice = SendNotice.ALREADY_SENT)
                    else -> it.copy(isChecking = false, replyNotice = SendNotice.UNSURE)
                }
            }
            if (outcome == SendOutcome.AlreadySent) openThread(detail.thread)
        }
    }

    /** Clear the reply box (after "allerede sendt"). */
    fun discardReply() {
        val detail = _state.value.detail ?: return
        replyDraftJob?.cancel()
        drafts.clearReply(threadKey(detail.thread))
        _state.update {
            it.copy(replyText = "", replyAttachments = emptyList(), replyError = null, replyNotice = null)
        }
    }

    private suspend fun verifyReply(thread: MessageThread, record: OutboxRecord) =
        repository.verifyReplyLanded(
            thread = thread,
            body = record.body,
            entryCountBefore = record.entryCountBefore,
            matchesBefore = record.matchesBefore,
        )

    private fun replyNoticeFor(threadKey: String, text: String): SendNotice? {
        val body = text.trim()
        if (body.isEmpty()) return null
        val key = outbox.replyKey(threadKey, body) ?: return null
        return when (outbox.find(key)?.status) {
            OutboxStatus.UNKNOWN, OutboxStatus.SENDING -> SendNotice.UNSURE
            OutboxStatus.SENT -> SendNotice.ALREADY_SENT
            null -> null
        }
    }

    private fun onReplySent(
        detail: MessageThreadDetail,
        attachments: List<ComposeAttachment>,
        text: String,
    ) {
        PostHog.capture(
            event = "message_reply_sent",
            properties = mapOf(
                "attachment_count" to attachments.size,
                "has_formatting" to text.contains('['),
            ),
        )
        replyDraftJob?.cancel()
        drafts.clearReply(threadKey(detail.thread))
        _state.update {
            it.copy(
                replyText = "",
                replyAttachments = emptyList(),
                isSending = false,
                replyError = null,
                replyNotice = null,
            )
        }
        reviewPromptCoordinator.maybePrompt(ReviewTrigger.MessageSent)
        openThread(detail.thread)
    }

    private fun flushReplyDraft() {
        replyDraftJob?.cancel()
        replyDraftJob = null
        val s = _state.value
        val detail = s.detail ?: return
        drafts.saveReply(threadKey(detail.thread), s.replyText)
    }

    private fun refreshReplyDraftMarkers() {
        val ids = drafts.threadsWithReplyDrafts()
        _state.update { if (it.replyDraftThreadIds == ids) it else it.copy(replyDraftThreadIds = ids) }
    }

    fun consumeNotice(id: Long) {
        _state.update { if (it.notice?.id == id) it.copy(notice = null) else it }
    }

    private fun nextNoticeId(): Long = ++noticeSeq

    private fun notify(text: UiText) {
        _state.update { it.copy(notice = MessagesNotice(nextNoticeId(), text)) }
    }

    /** Lectio's page for this thread, for "Åbn i Lectio" (null in demo). */
    fun lectioUrl(thread: MessageThread): String? = repository.lectioWebUrl(thread)

    fun canDelete(thread: MessageThread): Boolean = MessageRepository.canDelete(thread)

    override fun onCleared() {
        flushReplyDraft()
        flushComposeDraft()
        super.onCleared()
    }

    fun react(entryId: String, selectedEmoji: MessageReactionEmoji) {
        val state = _state.value
        val detail = state.detail ?: return
        val entry = detail.entries.firstOrNull { it.id == entryId } ?: return
        val locator = entry.locator ?: return
        if (state.reactionPendingTarget != null || state.isSending) return
        val nextEmoji = selectedEmoji.takeUnless { entry.ownReaction == it }
        val snapshot = detail
        val optimistic = detail.copy(
            entries = detail.entries.map { item ->
                if (item.id != entryId) item else optimisticReaction(item, nextEmoji)
            },
        )
        _state.update {
            it.copy(
                detail = optimistic,
                reactionPendingTarget = locator,
                reactionError = null,
            )
        }
        viewModelScope.launch {
            if (repository.isDemoSession()) {
                _state.update { it.copy(reactionPendingTarget = null) }
                return@launch
            }
            when (val result = repository.setReaction(detail.thread, locator, nextEmoji)) {
                is AppResult.Success -> _state.update {
                    it.copy(
                        detail = result.data,
                        reactionPendingTarget = null,
                        reactionError = null,
                    )
                }
                is AppResult.Failure -> _state.update {
                    it.copy(
                        detail = snapshot,
                        reactionPendingTarget = null,
                        reactionError = UiText.Res(R.string.message_reaction_failed),
                    )
                }
            }
        }
    }

    fun clearReactionError() {
        _state.update { it.copy(reactionError = null) }
    }

    fun beginEdit(entryId: String) {
        val detail = _state.value.detail ?: return
        val entry = detail.entries.firstOrNull { it.id == entryId } ?: return
        val locator = entry.locator ?: return
        if (entry.editPostbackTarget.isBlank() || _state.value.editLoading || _state.value.isSending) return
        _state.update { it.copy(editLoading = true, editError = null) }
        viewModelScope.launch {
            when (val result = repository.beginMessageEdit(detail.thread, locator)) {
                is AppResult.Success -> _state.update {
                    it.copy(
                        editDraft = result.data,
                        editTitle = result.data.title,
                        editBody = result.data.body,
                        editLoading = false,
                    )
                }
                is AppResult.Failure -> _state.update {
                    it.copy(editLoading = false, editError = result.error.toUiText())
                }
            }
        }
    }

    fun updateEdit(title: String? = null, body: String? = null) {
        _state.update { it.copy(editTitle = title ?: it.editTitle, editBody = body ?: it.editBody, editError = null) }
    }

    fun cancelEdit() {
        if (_state.value.editSaving) return
        _state.update {
            it.copy(editDraft = null, editTitle = "", editBody = "", editError = null, editLoading = false)
        }
    }

    fun saveEdit() {
        val state = _state.value
        val draft = state.editDraft ?: return
        if (state.editSaving || state.editTitle.length > 100 || state.editBody.length + draft.signatureSuffix.length > 100_000) return
        _state.update { it.copy(editSaving = true, editError = null) }
        viewModelScope.launch {
            when (val result = repository.saveMessageEdit(draft, state.editTitle, state.editBody)) {
                is AppResult.Success -> _state.update {
                    it.copy(
                        detail = result.data,
                        editDraft = null,
                        editTitle = "",
                        editBody = "",
                        editSaving = false,
                    )
                }
                is AppResult.Failure -> _state.update {
                    it.copy(editSaving = false, editError = result.error.toUiText())
                }
            }
        }
    }

    private fun optimisticReaction(
        entry: dk.betterlectio.android.feature.messages.ThreadEntry,
        nextEmoji: MessageReactionEmoji?,
    ): dk.betterlectio.android.feature.messages.ThreadEntry {
        val groups = entry.reactions.mapNotNull { group ->
            group.copy(reactors = group.reactors.filterNot { it.isOwn })
                .takeIf { it.reactors.isNotEmpty() }
        }.associateBy { it.emoji }.toMutableMap()
        if (nextEmoji != null) {
            val current = groups[nextEmoji]?.reactors.orEmpty()
            groups[nextEmoji] = MessageReactionGroup(
                emoji = nextEmoji,
                reactors = current + MessageReactionParticipant(
                    key = "pending-own",
                    name = "",
                    isOwn = true,
                ),
            )
        }
        return entry.copy(
            reactions = MessageReactionEmoji.entries.mapNotNull(groups::get),
            ownReaction = nextEmoji,
        )
    }

    /**
     * Open "Ny besked". A saved draft is restored (plus any [preselected] recipient, e.g. from
     * the directory), so starting a message never silently throws away an older one.
     */
    fun openCompose(preselected: List<MessageRecipient> = emptyList()) {
        val saved = drafts.loadCompose()
        // A draft to someone else: ask instead of silently adding the new person to it.
        val conflict = ComposeDraftConflict.detect(saved, preselected)
        if (conflict != null) {
            _state.update { it.copy(composeDraftConflict = conflict) }
            return
        }
        showCompose(saved, preselected)
    }

    /** "Fortsæt kladden": open the saved draft as it is. "Kassér kladde" then starts a message to the profile person. */
    fun continueDraftFromConflict() {
        val conflict = _state.value.composeDraftConflict ?: return
        _state.update { it.copy(composeDraftConflict = null) }
        showCompose(drafts.loadCompose(), preselected = emptyList(), freshRecipients = conflict.requested)
    }

    /** "Start forfra": drop the old draft and write to the person from the profile. */
    fun startOverFromConflict() {
        val conflict = _state.value.composeDraftConflict ?: return
        composeDraftJob?.cancel()
        drafts.clearCompose()
        _state.update { it.copy(composeDraftConflict = null) }
        showCompose(saved = null, preselected = conflict.requested)
    }

    /** Dialog dismissed: nothing opens and the draft stays. */
    fun dismissDraftConflict() {
        _state.update { it.copy(composeDraftConflict = null) }
    }

    private fun showCompose(
        saved: ComposeDraft?,
        preselected: List<MessageRecipient>,
        freshRecipients: List<MessageRecipient> = preselected,
    ) {
        composeDraftJob?.cancel()
        val recipients = buildList {
            saved?.toRecipients()?.let(::addAll)
            preselected.filterNot { p -> any { it.id == p.id } }.let(::addAll)
        }
        val subject = saved?.subject.orEmpty()
        val body = saved?.body.orEmpty()
        val repliesNotAllowed = saved?.repliesNotAllowed ?: false
        composeFreshRecipients = freshRecipients
        composeBaseline = ComposeDraft.of(subject, body, recipients, repliesNotAllowed)
        _state.update {
            it.copy(
                showCompose = true,
                composeSubject = subject,
                composeBody = body,
                recipientQuery = "",
                selectedRecipients = recipients,
                recipientResults = emptyList(),
                repliesNotAllowed = repliesNotAllowed,
                composeAttachments = emptyList(),
                isSending = false,
                isChecking = false,
                composeMessage = null,
                composeNotice = saved?.let { d -> composeNoticeFor(d.subject, d.body) },
                composeDraftRestored = saved != null,
                showLeaveComposeDialog = false,
                composeNavToken = it.composeNavToken + 1,
            )
        }
    }

    /**
     * Back from compose. Nothing typed, or still exactly the restored draft: just leave.
     * Otherwise ask "Gem som kladde?".
     */
    fun requestCloseCompose() {
        val s = _state.value
        if (s.isSending || s.isChecking) return
        val current = currentComposeDraft()
        when {
            current.isEmpty -> {
                composeDraftJob?.cancel()
                drafts.clearCompose()
                closeCompose()
            }
            current.sameContentAs(composeBaseline) -> {
                composeDraftJob?.cancel()
                // Untouched restored draft stays saved; an untouched fresh form leaves nothing.
                if (!s.composeDraftRestored) drafts.clearCompose()
                closeCompose()
            }
            else -> _state.update { it.copy(showLeaveComposeDialog = true) }
        }
    }

    /** "Gem kladde". */
    fun saveDraftAndCloseCompose() {
        composeDraftJob?.cancel()
        drafts.saveCompose(currentComposeDraft())
        closeCompose()
        notify(UiText.Res(R.string.message_draft_saved))
    }

    /** "Kassér" (leave dialog) or "Kassér" after "allerede sendt". */
    fun discardDraftAndCloseCompose() {
        composeDraftJob?.cancel()
        drafts.clearCompose()
        closeCompose()
    }

    /** "Fortsæt med at skrive". */
    fun keepWritingCompose() {
        _state.update { it.copy(showLeaveComposeDialog = false) }
    }

    /** "Kassér kladde" on the restored-draft banner: start over with a blank message. */
    fun discardRestoredDraft() {
        if (_state.value.isSending) return
        composeDraftJob?.cancel()
        drafts.clearCompose()
        composeBaseline = ComposeDraft.of("", "", composeFreshRecipients, false)
        _state.update {
            it.copy(
                composeSubject = "",
                composeBody = "",
                selectedRecipients = composeFreshRecipients,
                repliesNotAllowed = false,
                composeDraftRestored = false,
                composeNotice = null,
                composeMessage = null,
            )
        }
    }

    private fun closeCompose() {
        _state.update {
            it.copy(
                showCompose = false,
                showLeaveComposeDialog = false,
                composeAttachments = emptyList(),
                repliesNotAllowed = false,
                composeNotice = null,
                composeDraftRestored = false,
            )
        }
    }

    fun updateCompose(subject: String? = null, body: String? = null) {
        _state.update {
            val nextSubject = subject ?: it.composeSubject
            val nextBody = body ?: it.composeBody
            val changed = nextSubject.trim() != it.composeSubject.trim() || nextBody.trim() != it.composeBody.trim()
            it.copy(
                composeSubject = nextSubject,
                composeBody = nextBody,
                composeNotice = if (changed) null else it.composeNotice,
            )
        }
        scheduleComposeAutosave()
    }

    fun setRepliesNotAllowed(v: Boolean) {
        _state.update { it.copy(repliesNotAllowed = v) }
        scheduleComposeAutosave()
    }

    fun addComposeAttachments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _state.update { s ->
            val existing = s.composeAttachments.toMutableList()
            for (uri in uris) {
                if (existing.size >= MAX_ATTACHMENTS) break
                if (existing.any { it.uri == uri }) continue
                existing += repository.resolveAttachmentMeta(uri)
            }
            s.copy(composeAttachments = existing)
        }
    }

    fun removeComposeAttachment(uri: Uri) {
        _state.update { s ->
            s.copy(composeAttachments = s.composeAttachments.filterNot { it.uri == uri })
        }
    }

    fun onRecipientQuery(q: String) {
        _state.update { it.copy(recipientQuery = q) }
        viewModelScope.launch {
            when (val res = repository.searchRecipients(q)) {
                is AppResult.Success -> _state.update { it.copy(recipientResults = res.data) }
                is AppResult.Failure -> Unit
            }
        }
    }

    fun toggleRecipient(r: MessageRecipient) {
        _state.update { s ->
            val selected = s.selectedRecipients.toMutableList()
            if (selected.any { it.id == r.id }) selected.removeAll { it.id == r.id }
            else selected.add(r)
            s.copy(selectedRecipients = selected)
        }
        scheduleComposeAutosave()
    }

    private fun currentComposeDraft(): ComposeDraft {
        val s = _state.value
        return ComposeDraft.of(s.composeSubject, s.composeBody, s.selectedRecipients, s.repliesNotAllowed)
    }

    /** Keep the draft on disk while typing, so a process death never loses it. */
    private fun scheduleComposeAutosave() {
        if (!_state.value.showCompose) return
        composeDraftJob?.cancel()
        composeDraftJob = viewModelScope.launch {
            delay(DRAFT_SAVE_DEBOUNCE_MS)
            val draft = currentComposeDraft()
            // A blank form or the untouched preselection is not a draft worth keeping.
            if (!draft.sameContentAs(composeBaseline) || _state.value.composeDraftRestored) {
                drafts.saveCompose(draft)
            }
        }
    }

    private fun flushComposeDraft() {
        val job = composeDraftJob ?: return
        if (!job.isActive) return
        job.cancel()
        if (_state.value.showCompose) {
            val draft = currentComposeDraft()
            if (!draft.sameContentAs(composeBaseline) || _state.value.composeDraftRestored) {
                drafts.saveCompose(draft)
            }
        }
    }

    private fun composeNoticeFor(subject: String, body: String): SendNotice? {
        val key = outbox.composeKey(subject, body) ?: return null
        return when (outbox.find(key)?.status) {
            OutboxStatus.UNKNOWN, OutboxStatus.SENDING -> SendNotice.UNSURE
            OutboxStatus.SENT -> SendNotice.ALREADY_SENT
            null -> null
        }
    }

    /**
     * Send the new message. Like [sendReply]: one tap is at most one send, an earlier unresolved
     * send of the same subject + text is checked in "Sendte beskeder" first unless [force].
     */
    fun sendCompose(force: Boolean = false) {
        val s = _state.value
        if (s.isSending || s.isChecking) return
        val key = outbox.composeKey(s.composeSubject, s.composeBody) ?: return
        val startedAt = LocalDateTime.now(LECTIO_ZONE)
        val record = OutboxRecord(
            key = key,
            kind = OutboxKind.COMPOSE,
            status = OutboxStatus.SENDING,
            subject = s.composeSubject,
            body = s.composeBody,
            sendStartedAt = startedAt.toString(),
        )
        val draft = ComposeMessageDraft(
            subject = s.composeSubject,
            body = s.composeBody,
            recipientIds = s.selectedRecipients.map { it.id },
            recipientNames = s.selectedRecipients.map { it.name },
            repliesNotAllowed = s.repliesNotAllowed,
            attachments = s.composeAttachments,
        )
        composeDraftJob?.cancel()
        drafts.saveCompose(currentComposeDraft())
        viewModelScope.launch {
            _state.update { it.copy(isSending = true, composeMessage = null, composeNotice = null) }
            val outcome = sendFlow.run(
                record = record,
                force = force,
                send = {
                    try {
                        withTimeout(SEND_TIMEOUT_MS) { repository.compose(draft) }
                    } catch (_: TimeoutCancellationException) {
                        AppResult.Failure(AppError.WriteOutcomeUnknown("client_timeout"))
                    }
                },
                verify = { r -> verifyCompose(r, startedAt) },
            )
            when (outcome) {
                SendOutcome.Sent -> onComposeSent(s)
                SendOutcome.AlreadySent -> _state.update {
                    it.copy(isSending = false, composeNotice = SendNotice.ALREADY_SENT)
                }
                SendOutcome.Unsure -> {
                    reviewPromptCoordinator.reportRecentError()
                    _state.update { it.copy(isSending = false, composeNotice = SendNotice.UNSURE) }
                }
                is SendOutcome.NotSent -> {
                    reviewPromptCoordinator.reportRecentError()
                    _state.update {
                        it.copy(
                            isSending = false,
                            composeMessage = if (outcome.error is AppError.WriteOutcomeUnknown) {
                                UiText.Res(R.string.message_compose_not_sent)
                            } else {
                                outcome.error.toUiText()
                            },
                        )
                    }
                }
                SendOutcome.Busy -> _state.update { it.copy(isSending = false) }
            }
        }
    }

    /** "Tjek igen": look in "Sendte beskeder" for the message, without sending anything. */
    fun recheckCompose() {
        val s = _state.value
        if (s.isSending || s.isChecking) return
        val key = outbox.composeKey(s.composeSubject, s.composeBody) ?: return
        val fallbackStart = LocalDateTime.now(LECTIO_ZONE)
        viewModelScope.launch {
            _state.update { it.copy(isChecking = true, composeMessage = null) }
            val outcome = sendFlow.recheck(key) { r -> verifyCompose(r, fallbackStart) }
            _state.update {
                when (outcome) {
                    null -> it.copy(
                        isChecking = false,
                        composeNotice = null,
                        composeMessage = UiText.Res(R.string.message_compose_not_there),
                    )
                    SendOutcome.AlreadySent -> it.copy(isChecking = false, composeNotice = SendNotice.ALREADY_SENT)
                    else -> it.copy(isChecking = false, composeNotice = SendNotice.UNSURE)
                }
            }
        }
    }

    private suspend fun verifyCompose(record: OutboxRecord, fallbackStart: LocalDateTime) =
        repository.verifyComposeLanded(record.subject, record.sendStartedAtLocal ?: fallbackStart)

    private fun onComposeSent(s: MessagesUiState) {
        PostHog.capture(
            event = "message_composed_sent",
            properties = mapOf(
                "recipient_count" to s.selectedRecipients.size,
                "attachment_count" to s.composeAttachments.size,
                "replies_not_allowed" to s.repliesNotAllowed,
                "has_formatting" to s.composeBody.contains('['),
            ),
        )
        composeDraftJob?.cancel()
        drafts.clearCompose()
        composeBaseline = ComposeDraft()
        _state.update {
            it.copy(
                showCompose = false,
                isSending = false,
                composeMessage = null,
                composeNotice = null,
                composeDraftRestored = false,
                showLeaveComposeDialog = false,
                recipientQuery = "",
                composeAttachments = emptyList(),
                repliesNotAllowed = false,
                notice = MessagesNotice(nextNoticeId(), UiText.Res(R.string.message_sent)),
            )
        }
        reviewPromptCoordinator.maybePrompt(ReviewTrigger.MessageSent)
    }

    fun markRead() {
        val detail = _state.value.detail ?: return
        markThreadRead(detail.thread, fromDetail = true)
    }

    fun markUnread() {
        val detail = _state.value.detail ?: return
        markThreadUnread(detail.thread)
    }

    fun markThreadRead(thread: MessageThread, fromDetail: Boolean = false) {
        viewModelScope.launch {
            // Only reflect the change locally when Lectio accepted it.
            if (repository.markRead(thread) is AppResult.Success) {
                applyUnreadLocally(threadId = thread.id, unread = false)
            }
            repository.refreshUnreadBadge()
            if (fromDetail) {
                openThread(thread.copy(unread = false))
            }
        }
    }

    fun markThreadUnread(thread: MessageThread) {
        viewModelScope.launch {
            if (repository.markUnread(thread) is AppResult.Success) {
                applyUnreadLocally(threadId = thread.id, unread = true)
            }
            repository.refreshUnreadBadge()
        }
    }

    private fun applyUnreadLocally(threadId: String, unread: Boolean) {
        _state.update { s ->
            s.copy(
                threads = s.threads.map { t ->
                    if (t.id == threadId) t.copy(unread = unread) else t
                },
                detail = s.detail?.let { d ->
                    if (d.thread.id == threadId) d.copy(thread = d.thread.copy(unread = unread)) else d
                },
            )
        }
    }

    fun deleteCurrent() {
        val detail = _state.value.detail ?: return
        deleteThread(detail.thread)
    }

    /**
     * Call only after the user confirmed. The thread leaves the list (and an open detail closes)
     * only once Lectio confirmed the delete; see [ThreadDeletion].
     */
    fun deleteThread(thread: MessageThread) {
        if (!MessageRepository.canDelete(thread)) return
        viewModelScope.launch {
            if (deletion.delete(thread)) repository.refreshUnreadBadge()
        }
    }

    fun toggleFlag() {
        val detail = _state.value.detail ?: return
        toggleThreadFlag(detail.thread)
    }

    fun toggleThreadFlag(thread: MessageThread) {
        viewModelScope.launch {
            when (val res = repository.toggleFlag(thread)) {
                is AppResult.Success -> {
                    _state.update {
                        it.copy(
                            detail = it.detail?.let { d ->
                                if (d.thread.id == res.data.id) d.copy(thread = res.data) else d
                            },
                            threads = it.threads.map { t ->
                                if (t.id == res.data.id) res.data else t
                            },
                        )
                    }
                }
                is AppResult.Failure -> Unit
            }
        }
    }

    private fun threadKey(thread: MessageThread): String = thread.normalizedId.ifBlank { thread.id }

    companion object {
        const val MAX_ATTACHMENTS = 10

        /** Wall-clock budget for multi-step Lectio compose/reply (includes queue wait). */
        private const val SEND_TIMEOUT_MS = 120_000L

        /** Drafts hit disk this long after the last keystroke (and on leave / send). */
        private const val DRAFT_SAVE_DEBOUNCE_MS = 400L
        private val LECTIO_ZONE: ZoneId = ZoneId.of("Europe/Copenhagen")
    }
}
