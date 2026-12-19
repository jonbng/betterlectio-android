package dk.betterlectio.android.feature.messages

import org.jsoup.Jsoup
import java.time.LocalDateTime

/** Result of re-reading Lectio after a send whose outcome was unknown. */
enum class WriteVerification {
    /** The message is visible in Lectio: it was sent, do not resend. */
    LANDED,

    /** Lectio was re-read successfully and the message is not there: safe to resend. */
    NOT_LANDED,

    /** Lectio could not be re-read: the message may or may not have been sent. */
    UNKNOWN,
}

/**
 * Pure checks used after a timed-out / unconfirmed send ("may have been sent"): re-read the
 * thread (reply) or the Sent folder (new message) and look for what we just sent before
 * offering a resend. Kept free of Android/network types so it is unit-testable.
 */
object MessageWriteVerifier {

    private val bbTag = Regex("""\[/?[a-zA-Z*]+(?:=[^\]]*)?]""")
    private val whitespace = Regex("""\s+""")

    /** Lower-cased, whitespace-collapsed text with BB-code tags removed. */
    fun normalize(text: String): String =
        text.replace(' ', ' ')
            .replace(bbTag, " ")
            .replace(whitespace, " ")
            .trim()
            .lowercase()

    /**
     * Identifying snippet of a body the user typed: its first non-blank line, normalized and
     * capped so Lectio's own wrapping/formatting of long messages does not defeat the match.
     */
    fun snippet(body: String): String =
        body.lineSequence()
            .map(::normalize)
            .firstOrNull { it.isNotEmpty() }
            ?.take(SNIPPET_LENGTH)
            .orEmpty()

    fun entryText(entry: ThreadEntry): String =
        normalize(entry.contentHtml?.let { Jsoup.parse(it).text() }.orEmpty())

    fun countMatches(entries: List<ThreadEntry>, body: String): Int {
        val needle = snippet(body)
        if (needle.isEmpty()) return 0
        return entries.count { entryText(it).contains(needle) }
    }

    /**
     * Did a reply land? Compare against the entries the user saw before sending, so a reply
     * that repeats an earlier message ("ok") is not mistaken for the new one.
     */
    fun replyLanded(before: List<ThreadEntry>, after: List<ThreadEntry>, body: String): Boolean =
        replyLanded(
            entryCountBefore = before.size,
            matchesBefore = countMatches(before, body),
            after = after,
            body = body,
        )

    /**
     * Same check from a persisted baseline (the outbox keeps counts, not entries), so it still
     * works after the app was restarted between the send and the check.
     */
    fun replyLanded(
        entryCountBefore: Int,
        matchesBefore: Int,
        after: List<ThreadEntry>,
        body: String,
    ): Boolean {
        if (snippet(body).isEmpty()) {
            // Attachment-only reply: the best signal is a new entry.
            return after.size > entryCountBefore
        }
        return countMatches(after, body) > matchesBefore
    }

    /**
     * Did a new message land? Looks in the Sent folder for a thread with the same subject whose
     * last change is no older than the send attempt (minus slack for minute precision / clock
     * skew). Threads without a timestamp are ignored rather than trusted.
     */
    fun composeLanded(
        sentThreads: List<MessageThread>,
        subject: String,
        sendStartedAt: LocalDateTime,
    ): Boolean {
        val wanted = normalize(subject)
        if (wanted.isEmpty()) return false
        val earliest = sendStartedAt.minusMinutes(CLOCK_SLACK_MINUTES)
        return sentThreads.any { thread ->
            val topic = normalize(thread.topic)
            val sameSubject = topic == wanted ||
                (topic.length >= MIN_PREFIX && wanted.startsWith(topic.removeSuffix("…").removeSuffix("...").trim())) ||
                (wanted.length >= MIN_PREFIX && topic.startsWith(wanted))
            val changed = thread.dateChanged
            sameSubject && changed != null && !changed.isBefore(earliest)
        }
    }

    private const val SNIPPET_LENGTH = 40
    private const val MIN_PREFIX = 12
    private const val CLOCK_SLACK_MINUTES = 5L
}
