package dk.betterlectio.android.feature.messages

import android.net.Uri
import java.time.LocalDateTime
import java.time.Instant

/**
 * One Lectio message folder. [id] is Lectio's folder id (the value of the
 * `ListGridSelectionTree$folders` field): negative for the fixed folders, a long number for
 * hold and group folders. Persisted things (offline rows, caches, drafts) only ever store the
 * id, so the optional fields below never change what is on disk.
 */
data class MessageFolder(
    val id: String,
    val displayName: String,
    /** Where the folder sits in Lectio's tree; null means a fixed folder (same as [MessageFolderGroup.FIXED]). */
    val group: MessageFolderGroup? = null,
    /** Unread count Lectio shows after the name ("2v Ma (3)"); 0 when there is none. */
    val unreadCount: Int = 0,
) {
    /** Fixed folders are the ones every student has (Nyeste, Ulæst, …). */
    val isFixed: Boolean get() = group == null || group == MessageFolderGroup.FIXED

    companion object {
        val NEWEST = MessageFolder("-70", "Nyeste")
        val UNREAD = MessageFolder("-40", "Ulæst")
        val FLAGGED = MessageFolder("-50", "Med flag")
        val INBOX = MessageFolder("-10", "Egne beskeder")
        val SENT = MessageFolder("-80", "Sendte beskeder")
        val DELETED = MessageFolder("-60", "Alle slettede")
        val defaults = listOf(NEWEST, UNREAD, INBOX, FLAGGED, SENT, DELETED)
    }
}

/** The parts of Lectio's folder tree, in the order the folder picker shows them. */
enum class MessageFolderGroup {
    /** Nyeste, Ulæst, Egne beskeder, … */
    FIXED,

    /** One folder per hold ("2v Ma"); Lectio's "Hold" node, id -20. */
    HOLD,

    /** Groups the school made ("Alle 2v-elever"); "Indbyggede grupper", id -30. */
    BUILT_IN_GROUPS,

    /** Groups the student is in ("Studietur 2.g"); "Egne grupper", id -35. */
    OWN_GROUPS,

    /** A tree node Lectio may add later that none of the above matches. */
    OTHER,
}

data class MessageThread(
    val id: String,
    val topic: String,
    /** Latest sender display name (title attribute when present). */
    val sender: String,
    val dateChanged: LocalDateTime?,
    val folderId: String,
    val normalizedId: String = id,
    val unread: Boolean = false,
    val flagged: Boolean = false,
    /** Lectio context-card id when present on the list row (`S…` / `T…`). */
    val senderEntityId: String? = null,
    /** `STUDENT` / `TEACHER` when inferred from list row fonticon classes. */
    val senderKind: String? = null,
)

data class MessageAttachment(
    val name: String,
    val url: String,
)

enum class MessageReactionEmoji(val glyph: String) {
    THUMBS_UP("👍"),
    HEART("❤️"),
    LAUGH("😂"),
    SURPRISED("😮"),
    SAD("😢"),
    THUMBS_DOWN("👎");

    companion object {
        fun fromGlyph(value: String?): MessageReactionEmoji? = entries.firstOrNull { it.glyph == value }
    }
}

data class MessageLocator(
    val senderKey: String,
    val sentAt: String,
    val occurrence: Int,
)

data class MessageReactionParticipant(
    val key: String,
    val name: String,
    val isOwn: Boolean,
)

data class MessageReactionGroup(
    val emoji: MessageReactionEmoji,
    val reactors: List<MessageReactionParticipant>,
)

data class ThreadEntry(
    val id: String,
    val topic: String?,
    val contentHtml: String?,
    val senderName: String?,
    val sentAt: LocalDateTime?,
    val editedAt: Instant? = null,
    val attachments: List<MessageAttachment> = emptyList(),
    val senderEntityId: String? = null,
    val senderKind: String? = null,
    val locator: MessageLocator? = null,
    val reactions: List<MessageReactionGroup> = emptyList(),
    val ownReaction: MessageReactionEmoji? = null,
    /** Present only when Lectio grants edit permission for this row. */
    val editPostbackTarget: String = "",
) {
    val attachmentNames: List<String> get() = attachments.map { it.name }
}

data class MessageEditDraft(
    val thread: MessageThread,
    val locator: MessageLocator,
    val title: String,
    val body: String,
    val signatureSuffix: String,
    internal val editHtml: String,
    internal val formAction: String,
    internal val titleField: String,
    internal val bodyField: String,
    internal val saveTarget: String,
)

data class MessageThreadDetail(
    val thread: MessageThread,
    val entries: List<ThreadEntry>,
    val receivers: List<String> = emptyList(),
    /** Lectio context-card ids for thread recipients (`S…` / `T…`) — signature skip. */
    val receiverEntityIds: List<String> = emptyList(),
    /** Fresh row-scoped edit targets for the signed-in user's reaction carriers. */
    val ownReactionCarrierTargets: Map<MessageLocator, String> = emptyMap(),
)

/**
 * Local attachment selected in compose/reply UI (uploaded at send time).
 */
data class ComposeAttachment(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long? = null,
)

data class ComposeMessageDraft(
    val subject: String,
    /** BBCode body (Lectio `EditModeContentBBTB`). */
    val body: String,
    val recipientIds: List<String>,
    val recipientNames: List<String>,
    /** When true, inject Lectio `RepliesNotAllowedChkBox=on` on compose postbacks. */
    val repliesNotAllowed: Boolean = false,
    val attachments: List<ComposeAttachment> = emptyList(),
)

data class MessageRecipient(
    val id: String,
    val name: String,
    /** Stable kind key (directory enum name, e.g. `STUDENT`). Never shown as is: see [recipientKind]. */
    val kind: String = "person",
) {
    val recipientKind: MessageRecipientKind? get() = MessageRecipientKind.from(kind)
}

/** What a recipient is, for the Danish label under the name ("Elev", "Lærer", "Hold", "Gruppe"). */
enum class MessageRecipientKind {
    STUDENT,
    TEACHER,
    TEAM,
    GROUP;

    companion object {
        fun from(raw: String?): MessageRecipientKind? = when (raw?.trim()?.uppercase()) {
            "STUDENT", "ELEV" -> STUDENT
            "TEACHER", "LÆRER" -> TEACHER
            "HOLD", "TEAM" -> TEAM
            "GROUP", "GRUPPE" -> GROUP
            else -> null
        }
    }
}

/**
 * Resolved attachment field names from a compose/reply form HTML page.
 */
data class MessageAttachTargets(
    val docIdFieldName: String,
    val postbackTarget: String,
)
