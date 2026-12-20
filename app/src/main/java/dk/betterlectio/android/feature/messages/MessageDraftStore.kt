package dk.betterlectio.android.feature.messages

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dk.betterlectio.android.core.lectio.session.SessionController
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class DraftRecipient(
    /** Lectio recipient key (`S…` / `T…` / hold id). */
    val id: String,
    val name: String,
    /** Raw kind key ([MessageRecipient.kind]), e.g. `STUDENT`. */
    val kind: String = "",
)

@Serializable
data class ComposeDraft(
    val subject: String = "",
    val body: String = "",
    val recipients: List<DraftRecipient> = emptyList(),
    val repliesNotAllowed: Boolean = false,
    val updatedAtMs: Long = 0L,
) {
    /** Nothing worth keeping: no text and nobody picked. */
    val isEmpty: Boolean
        get() = subject.isBlank() && body.isBlank() && recipients.isEmpty()

    /** Same content, ignoring when it was saved. */
    fun sameContentAs(other: ComposeDraft?): Boolean =
        other != null &&
            subject == other.subject &&
            body == other.body &&
            recipients.map { it.id } == other.recipients.map { it.id } &&
            repliesNotAllowed == other.repliesNotAllowed

    fun toRecipients(): List<MessageRecipient> =
        recipients.map { MessageRecipient(id = it.id, name = it.name, kind = it.kind) }

    companion object {
        fun of(
            subject: String,
            body: String,
            recipients: List<MessageRecipient>,
            repliesNotAllowed: Boolean,
        ): ComposeDraft = ComposeDraft(
            subject = subject,
            body = body,
            recipients = recipients.map { DraftRecipient(it.id, it.name, it.kind) },
            repliesNotAllowed = repliesNotAllowed,
        )
    }
}

@Serializable
private data class ReplyDraft(
    val text: String,
    val updatedAtMs: Long,
)

/**
 * Local message drafts, per signed-in student:
 * - one "Ny besked" draft (subject, body, recipient keys/names/kinds, no-reply flag), and
 * - the half-written reply of each thread, keyed by the thread's normalized id.
 *
 * Lives in its own SharedPreferences file, outside the offline caches, so a Lectio session
 * expiry (which wipes those caches) or a process death never eats what the student typed.
 * Attachments are not stored: picker URIs lose their permission when the process dies.
 * Drafts untouched for [MAX_AGE_MS] are dropped.
 */
@Singleton
class MessageDraftStore internal constructor(
    private val storage: MessageLocalStorage,
    private val owner: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        session: SessionController,
    ) : this(
        storage = SharedPrefsMessageStorage(context, PREFS),
        owner = { session.currentStudent?.id },
    )

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The last student seen signed in by this process. A session can expire while the student
     * is still typing (the screen stays up for the re-login): what they type then is still
     * theirs, so writes fall back to this owner. Reads never do.
     */
    @Volatile
    private var lastOwner: String? = null

    fun loadCompose(): ComposeDraft? {
        val key = composeKey() ?: return null
        val draft = decode<ComposeDraft>(key) ?: return null
        if (isExpired(draft.updatedAtMs) || draft.isEmpty) {
            storage.put(key, null)
            return null
        }
        return draft
    }

    /** Saves [draft], or clears the slot when it holds nothing worth keeping. */
    fun saveCompose(draft: ComposeDraft) {
        val key = composeKey(write = true) ?: return
        if (draft.isEmpty) {
            storage.put(key, null)
            return
        }
        storage.put(key, json.encodeToString(ComposeDraft.serializer(), draft.copy(updatedAtMs = clock())))
    }

    fun clearCompose() {
        val key = composeKey(write = true) ?: return
        storage.put(key, null)
    }

    fun loadReply(threadKey: String): String? {
        val key = replyKey(threadKey) ?: return null
        val draft = decode<ReplyDraft>(key) ?: return null
        if (isExpired(draft.updatedAtMs) || draft.text.isBlank()) {
            storage.put(key, null)
            return null
        }
        return draft.text
    }

    fun saveReply(threadKey: String, text: String) {
        val key = replyKey(threadKey, write = true) ?: return
        if (text.isBlank()) {
            storage.put(key, null)
            return
        }
        storage.put(key, json.encodeToString(ReplyDraft.serializer(), ReplyDraft(text, clock())))
    }

    fun clearReply(threadKey: String) {
        val key = replyKey(threadKey, write = true) ?: return
        storage.put(key, null)
    }

    /**
     * Drops every draft of every student and forgets the last owner, so a screen still open
     * after the logout can't write under the old student. Explicit logout only
     * (OfflineDataCleaner); a session expiry keeps drafts.
     */
    fun clearAllStudents() {
        lastOwner = null
        storage.keys()
            .filter { it.startsWith("compose|") || it.startsWith("reply|") }
            .forEach { storage.put(it, null) }
    }

    /** Normalized thread ids that hold a reply draft (list "Kladde" marker). */
    fun threadsWithReplyDrafts(): Set<String> {
        val prefix = replyPrefix() ?: return emptySet()
        return storage.keys()
            .filter { it.startsWith(prefix) }
            .mapNotNull { key ->
                val threadKey = key.removePrefix(prefix)
                threadKey.takeIf { loadReply(it) != null }
            }
            .toSet()
    }

    private fun isExpired(updatedAtMs: Long): Boolean = clock() - updatedAtMs > MAX_AGE_MS

    private inline fun <reified T> decode(key: String): T? {
        val raw = storage.get(key) ?: return null
        return runCatching { json.decodeFromString<T>(raw) }
            .getOrElse {
                storage.put(key, null)
                null
            }
    }

    /** Current owner for reads; remembers it so writes after a session expiry still land. */
    private fun readOwner(): String? = owner()?.also { lastOwner = it }

    private fun writeOwner(): String? = readOwner() ?: lastOwner

    private fun composeKey(write: Boolean = false): String? =
        (if (write) writeOwner() else readOwner())?.let { "compose|$it" }

    private fun replyPrefix(write: Boolean = false): String? =
        (if (write) writeOwner() else readOwner())?.let { "reply|$it|" }

    private fun replyKey(threadKey: String, write: Boolean = false): String? =
        threadKey.takeIf { it.isNotBlank() }?.let { t -> replyPrefix(write)?.let { "$it$t" } }

    companion object {
        private const val PREFS = "bl_message_drafts"
        const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000
    }
}
