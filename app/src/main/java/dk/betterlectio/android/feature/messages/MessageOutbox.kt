package dk.betterlectio.android.feature.messages

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
enum class OutboxKind { REPLY, COMPOSE }

@Serializable
enum class OutboxStatus {
    /** The send is on its way. Only trusted while this process is the one sending it. */
    SENDING,

    /** We could not tell whether Lectio got it. The next Send of the same content checks first. */
    UNKNOWN,

    /** Lectio confirmed it (or a check found it). Kept briefly so a double send is caught. */
    SENT,
}

/**
 * What a send was about, persisted before it leaves the phone so its outcome can still be
 * checked after a process death. Holds just enough to run [MessageWriteVerifier] again:
 * the body, and for a reply how the thread looked before the send (counts, not entries).
 */
@Serializable
data class OutboxRecord(
    val key: String,
    val kind: OutboxKind,
    val status: OutboxStatus,
    val subject: String = "",
    val body: String = "",
    /** Reply only: the thread's normalized id. */
    val threadId: String? = null,
    /** Reply only: entries in the thread before the send. */
    val entryCountBefore: Int = 0,
    /** Reply only: entries that already matched the body before the send ("ok" twice). */
    val matchesBefore: Int = 0,
    /** Compose only: Lectio-local wall clock when the send started (ISO), for the Sendte check. */
    val sendStartedAt: String? = null,
    val startedAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
) {
    val sendStartedAtLocal: LocalDateTime?
        get() = sendStartedAt?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
}

/** What the outbox says about a new Send of some content. */
sealed interface OutboxDecision {
    /** Nothing known about this content: send it. */
    data object SendNow : OutboxDecision

    /** This exact content is being sent by this process right now: ignore the tap. */
    data object InFlight : OutboxDecision

    /** A send of this content may have landed: look in Lectio before anything else. */
    data class VerifyFirst(val record: OutboxRecord) : OutboxDecision

    /** This content was sent a moment ago. */
    data class AlreadySent(val record: OutboxRecord) : OutboxDecision
}

/**
 * Persistent record of message sends (new messages and replies) per signed-in student:
 * `SENDING` -> `SENT` | `UNKNOWN` (or removed when it surely did not go out).
 *
 * Keyed by the thread id (reply) or the normalized subject (new message) plus a hash of the
 * normalized body, so "the same message again" is recognised even after an app restart.
 * A `SENDING` record that this process is not actually sending (the app died mid-send) is
 * read as `UNKNOWN`: it may or may not have reached Lectio.
 *
 * The outbox never sends anything by itself. It only tells the caller what it knows.
 */
@Singleton
class MessageOutbox internal constructor(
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

    /** Keys this process is sending right now. Empty after a process death, by design. */
    private val inFlight: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    fun replyKey(threadId: String, body: String): String? =
        owner()?.let { "outbox|$it|reply|$threadId|${hash(body)}" }

    fun composeKey(subject: String, body: String): String? =
        owner()?.let { "outbox|$it|compose|${hash(MessageWriteVerifier.normalize(subject))}|${hash(body)}" }

    /** The record for [key], with stale states resolved (orphan SENDING -> UNKNOWN, old SENT dropped). */
    fun find(key: String): OutboxRecord? {
        val record = read(key) ?: return null
        val age = clock() - record.updatedAtMs
        return when {
            age > MAX_AGE_MS -> {
                storage.put(key, null)
                null
            }
            record.status == OutboxStatus.SENT && age > SENT_TTL_MS -> {
                storage.put(key, null)
                null
            }
            record.status == OutboxStatus.SENDING && key !in inFlight -> {
                val unknown = record.copy(status = OutboxStatus.UNKNOWN)
                write(unknown, durable = false)
                unknown
            }
            else -> record
        }
    }

    fun decide(key: String): OutboxDecision {
        if (key in inFlight) return OutboxDecision.InFlight
        val record = find(key) ?: return OutboxDecision.SendNow
        return when (record.status) {
            OutboxStatus.SENT -> OutboxDecision.AlreadySent(record)
            OutboxStatus.SENDING, OutboxStatus.UNKNOWN -> OutboxDecision.VerifyFirst(record)
        }
    }

    /** Persists [record] as SENDING (durably) and marks it in flight for this process. */
    fun markSending(record: OutboxRecord) {
        inFlight += record.key
        val now = clock()
        write(record.copy(status = OutboxStatus.SENDING, startedAtMs = now, updatedAtMs = now), durable = true)
    }

    fun markSent(key: String) = transition(key, OutboxStatus.SENT)

    fun markUnknown(key: String) = transition(key, OutboxStatus.UNKNOWN)

    /** Forget [key]: Lectio was re-read and the message is not there, or the send surely failed. */
    fun clear(key: String) {
        inFlight -= key
        storage.putDurably(key, null)
    }

    /**
     * Forgets every record of every student. Explicit logout only (OfflineDataCleaner): a
     * session expiry keeps the outbox so an unsure send can still be checked after re-login.
     */
    fun clearAllStudents() {
        inFlight.clear()
        storage.keys().filter { it.startsWith("outbox|") }.forEach { storage.putDurably(it, null) }
    }

    /** An unresolved (sending or unknown) reply in [threadId], if any. */
    fun unresolvedReply(threadId: String): OutboxRecord? {
        val prefix = owner()?.let { "outbox|$it|reply|$threadId|" } ?: return null
        return storage.keys()
            .filter { it.startsWith(prefix) }
            .mapNotNull(::find)
            .filter { it.status != OutboxStatus.SENT }
            .maxByOrNull { it.updatedAtMs }
    }

    private fun transition(key: String, status: OutboxStatus) {
        inFlight -= key
        val record = read(key) ?: return
        write(record.copy(status = status, updatedAtMs = clock()), durable = true)
    }

    private fun read(key: String): OutboxRecord? {
        val raw = storage.get(key) ?: return null
        return runCatching { json.decodeFromString(OutboxRecord.serializer(), raw) }
            .getOrElse {
                storage.put(key, null)
                null
            }
    }

    private fun write(record: OutboxRecord, durable: Boolean) {
        val raw = json.encodeToString(OutboxRecord.serializer(), record)
        if (durable) storage.putDurably(record.key, raw) else storage.put(record.key, raw)
    }

    companion object {
        private const val PREFS = "bl_message_outbox"

        /** How long a confirmed send still blocks an identical one ("double send"). */
        const val SENT_TTL_MS = 10L * 60 * 1000

        /** Records older than this are forgotten, whatever their state. */
        const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

        fun hash(text: String): String {
            val normalized = MessageWriteVerifier.normalize(text)
            val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
            return digest.take(12).joinToString("") { "%02x".format(it) }
        }
    }
}

/** Result of one user-initiated Send, as the screen should report it. */
sealed interface SendOutcome {
    /** Lectio confirmed the send (or a check right after found it). */
    data object Sent : SendOutcome

    /** It was already sent before this tap; nothing was sent now. */
    data object AlreadySent : SendOutcome

    /** It surely did not go out. Safe to send again. */
    data class NotSent(val error: AppError) : SendOutcome

    /** It may or may not have gone out. Check Lectio before sending again. */
    data object Unsure : SendOutcome

    /** The same content is already on its way. */
    data object Busy : SendOutcome
}

/**
 * One user-initiated Send of a message or reply, guarded by the [MessageOutbox]:
 * 1. Unless the user chose "Send alligevel", an earlier unresolved send of the same content is
 *    verified in Lectio first. Found -> [SendOutcome.AlreadySent]; still unknown ->
 *    [SendOutcome.Unsure]; surely not there -> send.
 * 2. The record is saved as SENDING before the network call.
 * 3. A WriteOutcomeUnknown answer is verified once; the outcome is then saved.
 *
 * There is no retry loop: each call sends at most once, and only because the user tapped.
 */
class MessageSendFlow(private val outbox: MessageOutbox) {

    suspend fun run(
        record: OutboxRecord,
        force: Boolean,
        send: suspend () -> AppResult<Unit>,
        verify: suspend (OutboxRecord) -> WriteVerification,
    ): SendOutcome {
        val key = record.key
        if (!force) {
            when (val decision = outbox.decide(key)) {
                OutboxDecision.InFlight -> return SendOutcome.Busy
                is OutboxDecision.AlreadySent -> return SendOutcome.AlreadySent
                is OutboxDecision.VerifyFirst -> when (verify(decision.record)) {
                    WriteVerification.LANDED -> {
                        outbox.markSent(key)
                        return SendOutcome.AlreadySent
                    }
                    WriteVerification.UNKNOWN -> {
                        outbox.markUnknown(key)
                        return SendOutcome.Unsure
                    }
                    // Lectio was read and the message is not there: sending is safe.
                    WriteVerification.NOT_LANDED -> outbox.clear(key)
                }
                OutboxDecision.SendNow -> Unit
            }
        } else if (outbox.decide(key) == OutboxDecision.InFlight) {
            return SendOutcome.Busy
        }

        outbox.markSending(record)
        val result = try {
            send()
        } catch (e: CancellationException) {
            // The screen went away mid-send: the POST may still land.
            outbox.markUnknown(key)
            throw e
        }
        return when (result) {
            is AppResult.Success -> {
                outbox.markSent(key)
                SendOutcome.Sent
            }
            is AppResult.Failure -> if (result.error is AppError.WriteOutcomeUnknown) {
                when (verify(record)) {
                    WriteVerification.LANDED -> {
                        outbox.markSent(key)
                        SendOutcome.Sent
                    }
                    WriteVerification.NOT_LANDED -> {
                        outbox.clear(key)
                        SendOutcome.NotSent(result.error)
                    }
                    WriteVerification.UNKNOWN -> {
                        outbox.markUnknown(key)
                        SendOutcome.Unsure
                    }
                }
            } else {
                outbox.clear(key)
                SendOutcome.NotSent(result.error)
            }
        }
    }

    /** "Tjek igen": verify an unresolved send without sending anything. */
    suspend fun recheck(
        key: String,
        verify: suspend (OutboxRecord) -> WriteVerification,
    ): SendOutcome? {
        val record = outbox.find(key) ?: return null
        if (record.status == OutboxStatus.SENT) return SendOutcome.AlreadySent
        return when (verify(record)) {
            WriteVerification.LANDED -> {
                outbox.markSent(key)
                SendOutcome.AlreadySent
            }
            WriteVerification.NOT_LANDED -> {
                outbox.clear(key)
                null
            }
            WriteVerification.UNKNOWN -> {
                outbox.markUnknown(key)
                SendOutcome.Unsure
            }
        }
    }
}
