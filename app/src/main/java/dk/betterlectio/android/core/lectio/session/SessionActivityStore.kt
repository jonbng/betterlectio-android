package dk.betterlectio.android.core.lectio.session

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers when Lectio last answered an authenticated request for a student, and when it
 * last rotated `autologinkeyV2`. Timestamps only — no secrets.
 *
 * Used to know when the short ASP.NET session is probably gone (Lectio idles it out after
 * ~60 minutes), i.e. when the next request will make Lectio consume and rotate the autologin
 * key. That request is the dangerous one: it must run alone (the engine's serial gate is the
 * session lock) and its rotated cookies must be persisted before anything else is sent.
 * The values also go into `auth_session_lost` so we can see how long the app had been idle.
 */
interface SessionActivityStore {
    fun lastVerifiedAtMs(studentId: String): Long?
    fun markVerified(studentId: String, atMs: Long = System.currentTimeMillis())
    fun lastAutologinRotationAtMs(studentId: String): Long?
    fun markAutologinRotated(studentId: String, atMs: Long = System.currentTimeMillis())
    fun clear(studentId: String)

    companion object {
        /** Lectio's SessionHelper warns at 50 min and expires at ~60 min of inactivity. */
        const val SESSION_STALE_AFTER_MS = 50L * 60 * 1000

        fun isLikelyStale(lastVerifiedAtMs: Long?, nowMs: Long = System.currentTimeMillis()): Boolean =
            lastVerifiedAtMs == null || nowMs - lastVerifiedAtMs > SESSION_STALE_AFTER_MS
    }
}

class SharedPrefsSessionActivityStore(context: Context) : SessionActivityStore {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    // Cache so the hot path (every request) does not hit prefs on read.
    private val verified = ConcurrentHashMap<String, Long>()

    override fun lastVerifiedAtMs(studentId: String): Long? =
        verified[studentId] ?: prefs.getLong(verifiedKey(studentId), 0L).takeIf { it > 0L }
            ?.also { verified[studentId] = it }

    override fun markVerified(studentId: String, atMs: Long) {
        verified[studentId] = atMs
        prefs.edit { putLong(verifiedKey(studentId), atMs) }
    }

    override fun lastAutologinRotationAtMs(studentId: String): Long? =
        prefs.getLong(rotationKey(studentId), 0L).takeIf { it > 0L }

    override fun markAutologinRotated(studentId: String, atMs: Long) {
        prefs.edit { putLong(rotationKey(studentId), atMs) }
    }

    override fun clear(studentId: String) {
        verified.remove(studentId)
        prefs.edit {
            remove(verifiedKey(studentId))
            remove(rotationKey(studentId))
        }
    }

    private fun verifiedKey(studentId: String) = "verified_$studentId"
    private fun rotationKey(studentId: String) = "autologin_rotated_$studentId"

    private companion object {
        const val PREFS_FILE = "lectio_session_activity"
    }
}

class InMemorySessionActivityStore : SessionActivityStore {
    private val verified = ConcurrentHashMap<String, Long>()
    private val rotated = ConcurrentHashMap<String, Long>()

    override fun lastVerifiedAtMs(studentId: String): Long? = verified[studentId]
    override fun markVerified(studentId: String, atMs: Long) {
        verified[studentId] = atMs
    }
    override fun lastAutologinRotationAtMs(studentId: String): Long? = rotated[studentId]
    override fun markAutologinRotated(studentId: String, atMs: Long) {
        rotated[studentId] = atMs
    }
    override fun clear(studentId: String) {
        verified.remove(studentId)
        rotated.remove(studentId)
    }
}
