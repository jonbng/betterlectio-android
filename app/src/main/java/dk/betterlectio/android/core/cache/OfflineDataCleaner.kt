package dk.betterlectio.android.core.cache

import dk.betterlectio.android.feature.attachments.AttachmentCache
import dk.betterlectio.android.feature.messages.MessageDraftStore
import dk.betterlectio.android.feature.messages.MessageOutbox
import dk.betterlectio.android.feature.offline.OfflineDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Clears durable offline Lectio HTML / entity / Room caches on logout and session expiry
 * so the next account on the same device cannot read prior user data.
 *
 * Message drafts and the send outbox live outside those caches. A session expiry keeps them
 * (the student logs back in and carries on typing); an explicit logout, typically someone
 * handing the phone on, wipes them for every student ([clearAll] with `includeDrafts`).
 */
@Singleton
class OfflineDataCleaner internal constructor(
    private val offlineSteps: List<Step>,
    private val draftSteps: List<Step>,
    private val wipeRoom: suspend () -> Unit,
    private val scope: CoroutineScope,
) {
    /** One named wipe; a failing step is logged and never stops the others. */
    class Step(val name: String, val run: () -> Unit)

    @Inject
    constructor(
        cache: SimpleCache,
        @Named("entityOffline") entityOffline: EntityOfflineStore,
        offlineDb: OfflineDatabase,
        attachmentCache: AttachmentCache,
        // Lazy: both stores read the student from SessionController, which owns this cleaner.
        drafts: dagger.Lazy<MessageDraftStore>,
        outbox: dagger.Lazy<MessageOutbox>,
    ) : this(
        offlineSteps = listOf(
            Step("SimpleCache") { cache.clearAll() },
            Step("EntityOfflineStore") { entityOffline.clear() },
            Step("Attachment cache") { attachmentCache.clear() },
        ),
        draftSteps = listOf(
            Step("Message drafts") { drafts.get().clearAllStudents() },
            Step("Message outbox") { outbox.get().clearAllStudents() },
        ),
        wipeRoom = { offlineDb.wipeOfflineData() },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    /**
     * @param includeDrafts true for an explicit logout only: message drafts and the outbox go
     * too. A session loss passes false so nothing the student typed is lost.
     */
    fun clearAll(includeDrafts: Boolean = false) {
        val steps = if (includeDrafts) offlineSteps + draftSteps else offlineSteps
        for (step in steps) {
            try {
                step.run()
            } catch (e: Exception) {
                Timber.w(e, "%s clear failed", step.name)
            }
        }
        scope.launch {
            try {
                wipeRoom()
            } catch (e: Exception) {
                Timber.w(e, "Offline Room clear failed")
            }
        }
        Timber.i(
            "Offline data cleared (%s)",
            if (includeDrafts) "logout, drafts too" else "logout / session expiry",
        )
    }
}
