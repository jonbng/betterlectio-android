package dk.betterlectio.android.feature.notifications

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.encodeToString
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.LocalDate
import java.util.UUID

/** What a notification was about; picks the icon and colour in the centre. */
@Serializable
enum class NotificationKind {
    CHANGED,
    CANCELLED,
    REINSTATED,
    ROOM,
    HOMEWORK,
    MESSAGE,
    ASSIGNMENT,
    DEADLINE,
    GRADE,
    ABSENCE,
    OTHER,
}

/**
 * Where a tap on a notification (or its row in the centre) leads.
 *
 * Travels as a string ([encode] / [decode]) in the PendingIntent extra and in the stored
 * history, so a value from an older or newer build can never crash: anything unknown decodes
 * to null and the tap just opens the app.
 */
@Serializable(with = NotificationTargetSerializer::class)
sealed interface NotificationTarget {
    /** A lesson's day on Skema. [absId] is the lesson's id, kept for a later exact jump. */
    data class Lesson(val date: LocalDate, val absId: String? = null) : NotificationTarget

    /** One message thread; Beskeder opens it once loaded, or shows the list. */
    data class Thread(val id: String) : NotificationTarget

    /** The Beskeder list (several new threads). */
    data object Messages : NotificationTarget

    /** One assignment's sheet, or the Opgaver list when [exerciseId] is null. */
    data class Assignment(val exerciseId: String? = null) : NotificationTarget

    /** Lektier; [id] opens one entry, [date] is the day it is for. */
    data class Homework(val id: String? = null, val date: LocalDate? = null) : NotificationTarget

    /** Karakterer in Mere. */
    data object Grades : NotificationTarget

    /** Fravær in Mere; [regId] is the registration, when known. */
    data class Absence(val regId: String? = null) : NotificationTarget

    /** The notification centre itself (a summary of several items). */
    data object Centre : NotificationTarget

    /** Nothing to open (old history lines, sent-message receipts). */
    data object None : NotificationTarget

    companion object {
        fun encode(target: NotificationTarget): String = when (target) {
            is Lesson -> build("lesson", "date" to target.date.toString(), "abs" to target.absId)
            is Thread -> build("thread", "id" to target.id)
            Messages -> "messages"
            is Assignment -> build("assignment", "id" to target.exerciseId)
            is Homework -> build("homework", "id" to target.id, "date" to target.date?.toString())
            Grades -> "grades"
            is Absence -> build("absence", "id" to target.regId)
            Centre -> "centre"
            None -> "none"
        }

        fun decode(raw: String?): NotificationTarget? {
            val text = raw?.trim().orEmpty()
            if (text.isEmpty()) return null
            return runCatching {
                val type = text.substringBefore('?')
                val params = text.substringAfter('?', "")
                    .split('&')
                    .filter { it.contains('=') }
                    .associate { pair ->
                        URLDecoder.decode(pair.substringBefore('='), UTF8) to
                            URLDecoder.decode(pair.substringAfter('='), UTF8)
                    }
                fun id(key: String) = params[key]?.trim()?.takeIf { it.isNotEmpty() }
                fun date(key: String) = id(key)?.let { LocalDate.parse(it) }
                when (type) {
                    "lesson" -> Lesson(date("date") ?: return null, id("abs"))
                    "thread" -> Thread(id("id") ?: return null)
                    "messages" -> Messages
                    "assignment" -> Assignment(id("id"))
                    "homework" -> Homework(id("id"), date("date"))
                    "grades" -> Grades
                    "absence" -> Absence(id("id"))
                    "centre" -> Centre
                    "none" -> None
                    else -> null
                }
            }.getOrNull()
        }

        private const val UTF8 = "UTF-8"

        private fun build(type: String, vararg params: Pair<String, String?>): String {
            val query = params
                .filter { !it.second.isNullOrBlank() }
                .joinToString("&") { (k, v) -> "${URLEncoder.encode(k, UTF8)}=${URLEncoder.encode(v, UTF8)}" }
            return if (query.isEmpty()) type else "$type?$query"
        }
    }
}

internal object NotificationTargetSerializer : KSerializer<NotificationTarget> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("dk.betterlectio.NotificationTarget", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: NotificationTarget) =
        encoder.encodeString(NotificationTarget.encode(value))

    override fun deserialize(decoder: Decoder): NotificationTarget =
        NotificationTarget.decode(decoder.decodeString()) ?: NotificationTarget.None
}

/** One row in the notification centre. Stored as JSON per student (see [NotificationHistory]). */
@Serializable
data class NotificationEntry(
    val id: String,
    val studentId: String,
    val kind: NotificationKind = NotificationKind.OTHER,
    val title: String,
    val body: String = "",
    val target: NotificationTarget = NotificationTarget.None,
    val postedAt: Long,
    val read: Boolean = false,
) {
    companion object {
        fun create(
            studentId: String,
            kind: NotificationKind,
            title: String,
            body: String = "",
            target: NotificationTarget = NotificationTarget.None,
            postedAt: Long = System.currentTimeMillis(),
            read: Boolean = false,
        ) = NotificationEntry(
            id = UUID.randomUUID().toString(),
            studentId = studentId,
            kind = kind,
            title = title,
            body = body,
            target = target,
            postedAt = postedAt,
            read = read,
        )
    }
}

/** What the centre's status line says about the background poll. */
data class NotificationCheckStatus(
    /** Last run that reached Lectio. */
    val checkedAtMs: Long? = null,
    /** Last run that found Lectio logged out. */
    val pausedAtMs: Long? = null,
) {
    /** Paused when the newest thing the worker saw was a logged-out Lectio. */
    val paused: Boolean
        get() = pausedAtMs != null && (checkedAtMs == null || pausedAtMs > checkedAtMs)

    /** The student signed in again, so Lectio is no longer logged out. */
    fun signedIn(): NotificationCheckStatus = copy(pausedAtMs = null)
}

/**
 * Lifts the "Lectio er logget ud" pause when a student signs in again.
 *
 * The worker records the pause on the same failure that makes the app sign the student
 * out, so the centre (only reachable while signed in) would otherwise show the pause right
 * after the student signed back in, until the next periodic run (15 min, longer under Doze).
 * Fed the signed-in student id (null when signed out) on every auth state change; calls
 * [clearPause] when a student becomes signed in, restored sessions on cold start included.
 */
class NotificationPauseOnSignIn(private val clearPause: (studentId: String) -> Unit) {
    private var signedInStudentId: String? = null

    fun onSignedInStudent(studentId: String?) {
        if (studentId != null && studentId != signedInStudentId) clearPause(studentId)
        signedInStudentId = studentId
    }
}

/**
 * Pure rules for the stored history: JSON encoding, the one-time migration of the old
 * `"ts|text"` lines, and pruning.
 */
object NotificationHistory {
    const val MAX_ENTRIES = 200
    const val MAX_AGE_DAYS = 90L
    private const val DAY_MS = 24L * 60 * 60 * 1000

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        // A kind written by a newer build reads as OTHER instead of dropping the whole list.
        coerceInputValues = true
    }

    /** Newest first; drops entries older than [MAX_AGE_DAYS] and keeps at most [MAX_ENTRIES]. */
    fun prune(entries: List<NotificationEntry>, nowMs: Long): List<NotificationEntry> {
        val oldest = nowMs - MAX_AGE_DAYS * DAY_MS
        return entries
            .filter { it.postedAt >= oldest }
            .distinctBy { it.id }
            .sortedByDescending { it.postedAt }
            .take(MAX_ENTRIES)
    }

    /**
     * The old global `notif_history` pref: newline-separated `"<epochMs>|<text>"`. Each line
     * becomes a read OTHER entry without a target, so the upgrade does not light up the badge.
     */
    fun migrateLegacy(raw: String?, studentId: String, nowMs: Long): List<NotificationEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        val migrated = raw.split('\n').mapIndexedNotNull { index, line ->
            if (line.isBlank()) return@mapIndexedNotNull null
            val sep = line.indexOf('|')
            val ts = if (sep > 0) line.substring(0, sep).trim().toLongOrNull() else null
            val text = (if (ts != null) line.substring(sep + 1) else line).trim()
            if (text.isEmpty()) return@mapIndexedNotNull null
            NotificationEntry(
                id = "legacy-${ts ?: 0L}-$index",
                studentId = studentId,
                kind = NotificationKind.OTHER,
                title = text,
                target = NotificationTarget.None,
                postedAt = ts ?: 0L,
                read = true,
            )
        }
        return prune(migrated, nowMs)
    }

    fun encode(entries: List<NotificationEntry>): String = json.encodeToString(entries)

    fun decode(raw: String?): List<NotificationEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<NotificationEntry>>(raw) }.getOrDefault(emptyList())
    }

    fun markRead(entries: List<NotificationEntry>, id: String): List<NotificationEntry> =
        entries.map { if (it.id == id && !it.read) it.copy(read = true) else it }

    fun markAllRead(entries: List<NotificationEntry>): List<NotificationEntry> =
        entries.map { if (it.read) it else it.copy(read = true) }

    fun unreadCount(entries: List<NotificationEntry>): Int = entries.count { !it.read }

    /**
     * A receipt for something the student did themselves (reply sent, message sent, absence
     * cause saved). Kept in the centre as a log line, but born read: it is not news to the
     * student, so it must never light up the badge or show bold next to real incoming rows.
     */
    fun ownActionReceipt(
        studentId: String,
        text: String,
        postedAt: Long = System.currentTimeMillis(),
    ): NotificationEntry = NotificationEntry.create(
        studentId = studentId,
        kind = NotificationKind.OTHER,
        title = text,
        postedAt = postedAt,
        read = true,
    )
}
