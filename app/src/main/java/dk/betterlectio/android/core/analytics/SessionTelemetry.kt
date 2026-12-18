package dk.betterlectio.android.core.analytics

import android.content.Context
import com.posthog.PostHog
import dagger.hilt.android.qualifiers.ApplicationContext
import dk.betterlectio.android.BuildConfig
import dk.betterlectio.android.core.lectio.session.SessionEvents
import dk.betterlectio.android.core.lectio.session.SessionTimings
import dk.betterlectio.android.core.model.Student
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Session-lifetime telemetry.
 *
 * - `session_bg_gate`: what the background gate ([dk.betterlectio.android.core.lectio.session.BackgroundSessionPolicy])
 *   decided and how it went. Sampled (deferred 5 %, keep-alive rotations 100 %, fresh 100 %)
 *   and capped at one event per decision per hour, persisted so WorkManager's short-lived
 *   processes share the cap. Carries no names, ids or cookie values.
 * - The session-lost family delegates to [AppAnalytics]; [dk.betterlectio.android.core.lectio.session.SessionController]
 *   is the only caller. Open so JVM tests can record calls.
 */
@Singleton
open class SessionTelemetry internal constructor(
    private val rateStore: RateStore,
    private val random: () -> Double = { Math.random() },
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(PrefsRateStore(context))

    /** In-memory cap; for tests and the engine's default instance. */
    constructor() : this(InMemoryRateStore())

    enum class GateDecision(val wire: String, val sampleRate: Double) {
        ALLOW_FRESH("allow_fresh", 1.0),
        BUDGET_ROTATION("budget_rotation", 1.0),
        DEFERRED("deferred", 0.05),
    }

    enum class GateOutcome(val wire: String) { OK("ok"), FAILED("failed"), INTERRUPTED("interrupted") }

    interface RateStore {
        fun lastSentAt(decision: GateDecision): Long?
        fun markSent(decision: GateDecision, atMs: Long)
    }

    fun gate(
        decision: GateDecision,
        outcome: GateOutcome,
        rotationInterrupted: Boolean = false,
        idleMinutes: Long? = null,
    ) {
        if (random() >= decision.sampleRate) return
        val now = clock()
        synchronized(rateStore) {
            val last = rateStore.lastSentAt(decision)
            if (last != null && now - last in 0 until SessionTimings.GATE_EVENT_MIN_INTERVAL_MS) return
            rateStore.markSent(decision, now)
        }
        val properties = buildMap<String, Any> {
            put("decision", decision.wire)
            put("outcome", outcome.wire)
            put("platform", "android")
            put("sample_rate", decision.sampleRate)
            put("rotation_interrupted", rotationInterrupted)
            idleMinutes?.let { put("idle_minutes", it) }
        }
        send(EVENT_GATE, properties)
    }

    protected open fun send(event: String, properties: Map<String, Any>) {
        if (BuildConfig.ADMIN_BUILD) return
        PostHog.capture(event = event, properties = properties)
    }

    open fun sessionLost(
        student: Student,
        detectionSource: String,
        diagnostics: SessionEvents.SessionDiagnostics?,
    ) {
        val extra = buildMap<String, Any> {
            diagnostics?.launchKind?.let { put("launch_kind", it) }
            diagnostics?.secondsSinceOpen?.let { put("seconds_since_open", it) }
            diagnostics?.inBackground?.let { put("in_background", it) }
            diagnostics?.sessionAgeDays?.let { put("session_age_days", it) }
            diagnostics?.let { put("rotation_interrupted", it.rotationInterrupted) }
            diagnostics?.lossKind?.let { put("loss_kind", it) }
        }
        AppAnalytics.captureSessionLost(student, detectionSource, diagnostics, extra)
    }

    open fun missingAuthenticatedStateOnLaunch() = AppAnalytics.captureMissingAuthenticatedStateOnLaunch()

    open fun sessionRecovery(trigger: String, outcome: String, durationMs: Long) =
        AppAnalytics.captureSessionRecovery(trigger, outcome, durationMs)

    open fun resetIdentity() = AppAnalytics.reset()

    private class PrefsRateStore(context: Context) : RateStore {
        private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        override fun lastSentAt(decision: GateDecision): Long? =
            prefs.getLong(decision.wire, 0L).takeIf { it > 0L }
        override fun markSent(decision: GateDecision, atMs: Long) {
            prefs.edit().putLong(decision.wire, atMs).apply()
        }
    }

    internal class InMemoryRateStore : RateStore {
        private val sent = ConcurrentHashMap<GateDecision, Long>()
        override fun lastSentAt(decision: GateDecision): Long? = sent[decision]
        override fun markSent(decision: GateDecision, atMs: Long) {
            sent[decision] = atMs
        }
    }

    companion object {
        const val EVENT_GATE = "session_bg_gate"
        private const val PREFS = "session_telemetry"
    }
}
