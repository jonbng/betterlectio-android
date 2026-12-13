package dk.betterlectio.android.feature.calendarfeed

import dk.betterlectio.android.core.lectio.session.CredentialStore
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the raw calendar feed token (returned once by `create_calendar_feed_token`)
 * in the encrypted [CredentialStore] so the link can be shown again. Logout clears it
 * together with the Lectio credentials.
 *
 * Stored as `<token>:<epoch seconds>` so a rotation on another device (status
 * `rotated_at` newer than our copy) can be detected and the dead link hidden.
 */
@Singleton
class CalendarFeedTokenStore @Inject constructor(
    private val store: CredentialStore,
) {
    data class Entry(val token: String, val savedAt: Instant)

    fun save(gymId: Int, studentId: String, token: String, now: Instant = Instant.now()): Boolean {
        if (!CalendarFeedLinks.isValidToken(token)) return false
        store.saveSecret(key(gymId, studentId), "$token:${now.epochSecond}")
        return true
    }

    fun load(gymId: Int, studentId: String): Entry? {
        val raw = store.loadSecret(key(gymId, studentId)) ?: return null
        val token = raw.substringBefore(':')
        if (!CalendarFeedLinks.isValidToken(token)) return null
        val seconds = raw.substringAfter(':', "").toLongOrNull() ?: 0L
        return Entry(token, Instant.ofEpochSecond(seconds))
    }

    fun delete(gymId: Int, studentId: String) {
        store.deleteSecret(key(gymId, studentId))
    }

    companion object {
        fun key(gymId: Int, studentId: String) = "calendar_feed_${gymId}_$studentId"

        /** False when the feed was rotated after we saved the token (small clock-skew slack). */
        fun isCurrent(entry: Entry, rotatedAt: Instant?): Boolean =
            rotatedAt == null || rotatedAt.epochSecond - entry.savedAt.epochSecond < 120
    }
}
