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
 *
 * Also holds the background keep-alive budget ([BackgroundSessionPolicy]), the rotation
 * in-flight marker (a marker that survives its request means the process died mid-rotation),
 * when the current login started, and the kind of the last session loss.
 */
interface SessionActivityStore {
    fun lastVerifiedAtMs(studentId: String): Long?
    fun markVerified(studentId: String, atMs: Long = System.currentTimeMillis())
    fun lastAutologinRotationAtMs(studentId: String): Long?
    fun markAutologinRotated(studentId: String, atMs: Long = System.currentTimeMillis())

    /** Last background keep-alive attempt; written durably before the request is sent. */
    fun lastBudgetAttemptAtMs(studentId: String): Long?
    fun markBudgetAttempt(studentId: String, atMs: Long = System.currentTimeMillis())

    /** Set (durably) right before a likely-rotating request is sent, cleared after it. */
    fun rotationInFlight(studentId: String): RotationInFlight?
    fun markRotationInFlight(studentId: String, atMs: Long, budgetRotation: Boolean)
    fun clearRotationInFlight(studentId: String)

    /** A leftover marker was found; reported on the next `auth_session_lost`. */
    fun rotationInterruptedPending(studentId: String): Boolean
    fun setRotationInterruptedPending(studentId: String, pending: Boolean)

    /** When the current login was installed (null for logins that predate this build). */
    fun sessionStartedAtMs(studentId: String): Long?
    fun markSessionStarted(studentId: String, atMs: Long = System.currentTimeMillis())

    /** Last involuntary loss, kept across logout for the login screen (not per student). */
    fun lastLoss(): SessionLoss?
    fun recordLoss(kind: SessionLossClassifier.LossKind, atMs: Long = System.currentTimeMillis())

    fun clear(studentId: String)

    data class RotationInFlight(val atMs: Long, val budgetRotation: Boolean)
    data class SessionLoss(val kind: SessionLossClassifier.LossKind, val atMs: Long)

    companion object {
        /** Lectio's SessionHelper warns at 50 min and expires at ~60 min of inactivity. */
        const val SESSION_STALE_AFTER_MS = SessionTimings.STALE_AFTER_MS

        fun isLikelyStale(lastVerifiedAtMs: Long?, nowMs: Long = System.currentTimeMillis()): Boolean =
            lastVerifiedAtMs == null || nowMs - lastVerifiedAtMs > SESSION_STALE_AFTER_MS

        /**
         * If a rotation marker older than [SessionTimings.ROTATION_INTERRUPTED_AFTER_MS] is
         * left over, a previous process died between sending a rotating request and storing
         * its answer. Flags it for the next `auth_session_lost`, clears the marker and returns
         * it; returns null otherwise. Call only while no request of this process is in flight
         * (inside the session lock, or at launch).
         */
        fun takeInterruptedRotation(
            store: SessionActivityStore,
            studentId: String,
            nowMs: Long = System.currentTimeMillis(),
        ): RotationInFlight? {
            val marker = store.rotationInFlight(studentId) ?: return null
            if (nowMs - marker.atMs < SessionTimings.ROTATION_INTERRUPTED_AFTER_MS) return null
            store.setRotationInterruptedPending(studentId, true)
            store.clearRotationInFlight(studentId)
            return marker
        }
    }
}

class SharedPrefsSessionActivityStore(context: Context) : SessionActivityStore {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    // Cache so the hot path (every request) does not hit prefs on read.
    private val verified = ConcurrentHashMap<String, Long>()

    override fun lastVerifiedAtMs(studentId: String): Long? =
        verified[studentId] ?: long(verifiedKey(studentId))?.also { verified[studentId] = it }

    override fun markVerified(studentId: String, atMs: Long) {
        verified[studentId] = atMs
        prefs.edit { putLong(verifiedKey(studentId), atMs) }
    }

    override fun lastAutologinRotationAtMs(studentId: String): Long? = long(rotationKey(studentId))

    override fun markAutologinRotated(studentId: String, atMs: Long) {
        prefs.edit { putLong(rotationKey(studentId), atMs) }
    }

    override fun lastBudgetAttemptAtMs(studentId: String): Long? = long(budgetKey(studentId))

    // commit(): the attempt must be on disk before the request leaves, or a process killed
    // mid-request would grant itself another keep-alive on the next run.
    override fun markBudgetAttempt(studentId: String, atMs: Long) {
        prefs.edit(commit = true) { putLong(budgetKey(studentId), atMs) }
    }

    override fun rotationInFlight(studentId: String): SessionActivityStore.RotationInFlight? =
        long(inflightKey(studentId))?.let {
            SessionActivityStore.RotationInFlight(it, prefs.getBoolean(inflightBudgetKey(studentId), false))
        }

    override fun markRotationInFlight(studentId: String, atMs: Long, budgetRotation: Boolean) {
        prefs.edit(commit = true) {
            putLong(inflightKey(studentId), atMs)
            putBoolean(inflightBudgetKey(studentId), budgetRotation)
        }
    }

    override fun clearRotationInFlight(studentId: String) {
        if (!prefs.contains(inflightKey(studentId))) return
        prefs.edit(commit = true) {
            remove(inflightKey(studentId))
            remove(inflightBudgetKey(studentId))
        }
    }

    override fun rotationInterruptedPending(studentId: String): Boolean =
        prefs.getBoolean(interruptedKey(studentId), false)

    override fun setRotationInterruptedPending(studentId: String, pending: Boolean) {
        prefs.edit(commit = true) {
            if (pending) putBoolean(interruptedKey(studentId), true) else remove(interruptedKey(studentId))
        }
    }

    override fun sessionStartedAtMs(studentId: String): Long? = long(startedKey(studentId))

    override fun markSessionStarted(studentId: String, atMs: Long) {
        prefs.edit(commit = true) { putLong(startedKey(studentId), atMs) }
    }

    override fun lastLoss(): SessionActivityStore.SessionLoss? {
        val kind = SessionLossClassifier.LossKind.fromWire(prefs.getString(KEY_LOSS_KIND, null))
            ?: return null
        val at = long(KEY_LOSS_AT) ?: return null
        return SessionActivityStore.SessionLoss(kind, at)
    }

    override fun recordLoss(kind: SessionLossClassifier.LossKind, atMs: Long) {
        prefs.edit(commit = true) {
            putString(KEY_LOSS_KIND, kind.wire)
            putLong(KEY_LOSS_AT, atMs)
        }
    }

    override fun clear(studentId: String) {
        verified.remove(studentId)
        prefs.edit(commit = true) {
            remove(verifiedKey(studentId))
            remove(rotationKey(studentId))
            remove(budgetKey(studentId))
            remove(inflightKey(studentId))
            remove(inflightBudgetKey(studentId))
            remove(interruptedKey(studentId))
            remove(startedKey(studentId))
        }
    }

    private fun long(key: String): Long? = prefs.getLong(key, 0L).takeIf { it > 0L }

    private fun verifiedKey(studentId: String) = "verified_$studentId"
    private fun rotationKey(studentId: String) = "autologin_rotated_$studentId"
    private fun budgetKey(studentId: String) = "budget_attempt_$studentId"
    private fun inflightKey(studentId: String) = "rotation_inflight_at_$studentId"
    private fun inflightBudgetKey(studentId: String) = "rotation_inflight_budget_$studentId"
    private fun interruptedKey(studentId: String) = "rotation_interrupted_$studentId"
    private fun startedKey(studentId: String) = "session_started_$studentId"

    private companion object {
        const val PREFS_FILE = "lectio_session_activity"
        const val KEY_LOSS_KIND = "last_loss_kind"
        const val KEY_LOSS_AT = "last_loss_at"
    }
}

class InMemorySessionActivityStore : SessionActivityStore {
    private val verified = ConcurrentHashMap<String, Long>()
    private val rotated = ConcurrentHashMap<String, Long>()
    private val budget = ConcurrentHashMap<String, Long>()
    private val inflight = ConcurrentHashMap<String, SessionActivityStore.RotationInFlight>()
    private val interrupted = ConcurrentHashMap.newKeySet<String>()
    private val started = ConcurrentHashMap<String, Long>()
    @Volatile private var loss: SessionActivityStore.SessionLoss? = null

    override fun lastVerifiedAtMs(studentId: String): Long? = verified[studentId]
    override fun markVerified(studentId: String, atMs: Long) {
        verified[studentId] = atMs
    }
    override fun lastAutologinRotationAtMs(studentId: String): Long? = rotated[studentId]
    override fun markAutologinRotated(studentId: String, atMs: Long) {
        rotated[studentId] = atMs
    }
    override fun lastBudgetAttemptAtMs(studentId: String): Long? = budget[studentId]
    override fun markBudgetAttempt(studentId: String, atMs: Long) {
        budget[studentId] = atMs
    }
    override fun rotationInFlight(studentId: String): SessionActivityStore.RotationInFlight? = inflight[studentId]
    override fun markRotationInFlight(studentId: String, atMs: Long, budgetRotation: Boolean) {
        inflight[studentId] = SessionActivityStore.RotationInFlight(atMs, budgetRotation)
    }
    override fun clearRotationInFlight(studentId: String) {
        inflight.remove(studentId)
    }
    override fun rotationInterruptedPending(studentId: String): Boolean = studentId in interrupted
    override fun setRotationInterruptedPending(studentId: String, pending: Boolean) {
        if (pending) interrupted += studentId else interrupted -= studentId
    }
    override fun sessionStartedAtMs(studentId: String): Long? = started[studentId]
    override fun markSessionStarted(studentId: String, atMs: Long) {
        started[studentId] = atMs
    }
    override fun lastLoss(): SessionActivityStore.SessionLoss? = loss
    override fun recordLoss(kind: SessionLossClassifier.LossKind, atMs: Long) {
        loss = SessionActivityStore.SessionLoss(kind, atMs)
    }
    override fun clear(studentId: String) {
        verified.remove(studentId)
        rotated.remove(studentId)
        budget.remove(studentId)
        inflight.remove(studentId)
        interrupted -= studentId
        started.remove(studentId)
    }
}
