package dk.betterlectio.android.feature.messages

import dk.betterlectio.android.feature.demo.DemoData
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Mutable demo message list used by [MessageRepository].
 * Pure of Android framework so JVM unit tests drive the same mutations as production demo mode.
 */
class DemoMessageState(
    initial: List<MessageThread> = DemoData.messages,
) {
    private val threads = CopyOnWriteArrayList(initial)

    fun snapshot(): List<MessageThread> = threads.toList()

    fun unreadCount(): Int = threads.count { it.unread }

    fun listForFolder(folder: MessageFolder): List<MessageThread> =
        threads.filter {
            folder.id == MessageFolder.NEWEST.id ||
                it.folderId == folder.id ||
                (folder.id == MessageFolder.UNREAD.id && it.unread) ||
                (folder.id == MessageFolder.FLAGGED.id && it.flagged) ||
                it.id in DEMO_FOLDER_THREADS[folder.id].orEmpty()
        }

    /** Folder tree for demo mode: the fixed folders plus a few hold and group folders. */
    fun folders(): List<MessageFolder> = MessageFolder.defaults + DEMO_SCHOOL_FOLDERS.map { f ->
        f.copy(unreadCount = DEMO_FOLDER_THREADS[f.id].orEmpty().count { id -> find(id)?.unread == true })
    }

    fun markRead(id: String): Boolean {
        val idx = threads.indexOfFirst { it.id == id }
        if (idx < 0) return false
        threads[idx] = threads[idx].copy(unread = false)
        return true
    }

    fun markUnread(id: String): Boolean {
        val idx = threads.indexOfFirst { it.id == id }
        if (idx < 0) return false
        threads[idx] = threads[idx].copy(unread = true)
        return true
    }

    fun delete(id: String): Boolean = threads.removeAll { it.id == id }

    fun toggleFlag(id: String): MessageThread? {
        val idx = threads.indexOfFirst { it.id == id }
        if (idx < 0) return null
        val updated = threads[idx].copy(flagged = !threads[idx].flagged)
        threads[idx] = updated
        return updated
    }

    fun find(id: String): MessageThread? = threads.find { it.id == id }

    /**
     * Thread detail for demo: HTML body from [DemoData], thread header from live list
     * so flag/unread mutations survive reopen.
     */
    fun loadDetail(threadId: String): MessageThreadDetail {
        val live = find(threadId)
            ?: DemoData.messages.find { it.id == threadId }
            ?: MessageThread(
                id = threadId,
                topic = "Ukendt",
                sender = "",
                dateChanged = null,
                folderId = MessageFolder.INBOX.id,
            )
        val base = DemoData.messageDetail(threadId)
        return base.copy(thread = live)
    }

    fun reset(initial: List<MessageThread> = DemoData.messages) {
        threads.clear()
        threads.addAll(initial)
    }

    companion object {
        /** Ids look like Lectio's (long numbers) so demo exercises the same paths as a real tree. */
        val DEMO_SCHOOL_FOLDERS = listOf(
            MessageFolder("90000000001", "1x Da A", MessageFolderGroup.HOLD),
            MessageFolder("90000000002", "1x En A", MessageFolderGroup.HOLD),
            MessageFolder("90000000003", "1x Fy B", MessageFolderGroup.HOLD),
            MessageFolder("90000000004", "1x Ma A", MessageFolderGroup.HOLD),
            MessageFolder("90000000011", "Alle 1.g-elever", MessageFolderGroup.BUILT_IN_GROUPS),
            MessageFolder("90000000012", "Alle 1x-elever", MessageFolderGroup.BUILT_IN_GROUPS),
            MessageFolder("90000000021", "Studietur 1.g", MessageFolderGroup.OWN_GROUPS),
            MessageFolder("90000000022", "Fredagscafé", MessageFolderGroup.OWN_GROUPS),
        )

        /** Which demo threads also show up in a hold or group folder (like in Lectio). */
        private val DEMO_FOLDER_THREADS: Map<String, Set<String>> = mapOf(
            "90000000004" to setOf("m2"),
            "90000000001" to setOf("m4"),
            "90000000011" to setOf("m6"),
            "90000000012" to setOf("m3", "m5"),
        )
    }
}
