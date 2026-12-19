package dk.betterlectio.android.core.lectio.session

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * App-wide Lectio session signals.
 * iOS parity: Notification.Name.lectioSessionExpired
 *
 * Every involuntary session death goes through [emitSessionExpired]; [SessionController] is
 * the only subscriber that wipes and the only place that captures `auth_session_lost`, so a
 * second reporter can never win the race and drop the diagnostics.
 */
@Singleton
class SessionEvents @Inject constructor() {
    data class SessionRecovery(val trigger: String, val outcome: String, val durationMs: Long)

    /**
     * Context for `auth_session_lost`; timestamps/booleans only, never cookie values.
     *
     * The engine fills the first block. [SessionController] completes the rest (launch kind,
     * foreground, session age, loss kind) when it handles the signal, so reporters that know
     * nothing about the request (cold-start probe, missing credentials) pass null.
     */
    data class SessionDiagnostics(
        val idleMinutes: Long?,
        val minutesSinceAutologinRotation: Long?,
        val sessionLikelyStale: Boolean,
        val autologinRevoked: Boolean,
        /** `cold` when the app came to the foreground at most once in this process, else `warm`. */
        val launchKind: String? = null,
        /** Seconds since the app last came to the foreground; null if never in this process. */
        val secondsSinceOpen: Long? = null,
        val inBackground: Boolean? = null,
        /** Days since this login was installed; null for logins older than this build. */
        val sessionAgeDays: Double? = null,
        /** A previous process died between sending a rotating request and storing the answer. */
        val rotationInterrupted: Boolean = false,
        /** [SessionLossClassifier.LossKind.wire]. */
        val lossKind: String? = null,
    )

    data class SessionExpired(
        val detectionSource: String,
        val recovery: SessionRecovery? = null,
        val diagnostics: SessionDiagnostics? = null,
        /**
         * [sessionGeneration] when the request that saw the death started; null when the
         * reporter does not know. A signal from an older generation is about a session that
         * has since been replaced (a re-login) or cleared, and must not wipe the current one.
         */
        val generation: Long? = null,
    )

    private val generation = AtomicLong(0)

    /**
     * Bumped by [SessionController.installSession] and [SessionController.clearSession]. The
     * engine captures it when a request starts and refuses to send the request if it changed
     * while the request waited for the session lock.
     */
    val sessionGeneration: Long get() = generation.get()

    fun bumpSessionGeneration(): Long = generation.incrementAndGet()

    private val _sessionExpired = MutableSharedFlow<SessionExpired>(
        extraBufferCapacity = 4,
        replay = 0,
    )
    val sessionExpired: SharedFlow<SessionExpired> = _sessionExpired.asSharedFlow()
    private val _sessionRecovery = MutableSharedFlow<SessionRecovery>(extraBufferCapacity = 4, replay = 0)
    val sessionRecovery: SharedFlow<SessionRecovery> = _sessionRecovery.asSharedFlow()

    fun emitSessionExpired(
        detectionSource: String,
        recovery: SessionRecovery? = null,
        diagnostics: SessionDiagnostics? = null,
        generation: Long? = null,
    ) {
        _sessionExpired.tryEmit(SessionExpired(detectionSource, recovery, diagnostics, generation))
    }

    fun emitSessionRecovery(trigger: String, outcome: String, durationMs: Long) {
        _sessionRecovery.tryEmit(SessionRecovery(trigger, outcome, durationMs))
    }
}
