package dk.betterlectio.android.core.analytics

import android.content.Context
import android.os.SystemClock
import com.posthog.PostHog
import dk.betterlectio.android.core.lectio.session.SessionEvents
import dk.betterlectio.android.BuildConfig
import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.core.radar.ParserRadar
import dk.betterlectio.android.core.radar.ParserRunEvent
import dk.betterlectio.android.core.remoteconfig.RemoteFallbackReporter
import java.util.UUID

/** Low-volume operational analytics shared by every Android surface. */
object AppAnalytics {
    private const val PREFS = "posthog_observability"
    private const val SUCCESS_LOAD_SAMPLE_RATE = 0.1
    private const val ACTIVE_SESSION_GAP_MS = 30 * 60 * 1_000L
    private const val AUTHENTICATED_STATE_MARKER = "had_authenticated_state"
    private var appContext: Context? = null
    private var lastActiveAt = 0L
    private var startupCaptured = false
    private var sessionRestoredCaptured = false

    object Event {
        const val APP_ACTIVE = "app_active"
        const val APP_LOAD_COMPLETED = "app_load_completed"
        const val LOAD_COMPLETED = "load_completed"
        const val AUTH_LOGIN_STARTED = "auth_login_started"
        const val AUTH_LOGIN_COMPLETED = "auth_login_completed"
        const val AUTH_LOGIN_FAILED = "auth_login_failed"
        const val AUTH_SESSION_LOST = "auth_session_lost"
        const val AUTH_SESSION_RESTORED = "auth_session_restored"
        const val AUTH_SESSION_RECOVERY = "auth_session_recovery"
        const val AUTH_LOGGED_OUT = "auth_logged_out"
        const val REFERRAL_SHARED = "referral_shared"
        const val PARSER_RUN = ParserRunEvent.EVENT
    }

    /**
     * Lectio change radar events, sampled and deduped at the source. Both must
     * pass BetterLectioApp's beforeSend allowlist, or the radar is blind.
     */
    val RADAR_EVENTS: Set<String> = setOf(Event.PARSER_RUN, RemoteFallbackReporter.EVENT)

    const val PLATFORM = "android"
    private const val GEOIP_DISABLE = "\$geoip_disable"

    fun configure(context: Context) {
        appContext = context.applicationContext
        registerSuperProperties()
        ParserRadar.configure(context, BuildConfig.VERSION_NAME, ::captureParserRun)
    }

    /**
     * Properties every event carries. PostHog.reset() (logout) drops
     * registered super properties, so [reset] registers them again, and the
     * beforeSend hook stamps [withCommonProperties] on every event as well.
     */
    private fun registerSuperProperties() {
        PostHog.register("platform", PLATFORM)
        PostHog.register("app_version", BuildConfig.VERSION_NAME)
        PostHog.register("app_build", BuildConfig.VERSION_CODE)
        PostHog.register(GEOIP_DISABLE, true)
    }

    /**
     * Applied to every outgoing event in BetterLectioApp's beforeSend hook:
     * always `platform=android` (events captured right after a logout reset
     * had none) and `$geoip_disable=true`, so PostHog's GeoIP step never
     * attaches a location (the extension already sends it).
     */
    fun withCommonProperties(properties: Map<String, Any>?): Map<String, Any> {
        val base = properties.orEmpty()
        if (base["platform"] == PLATFORM && base[GEOIP_DISABLE] == true) return base
        return base + mapOf("platform" to PLATFORM, GEOIP_DISABLE to true)
    }

    /** Sends one `parser_run` (properties built and sampled by the radar). */
    fun captureParserRun(properties: Map<String, Any>) {
        if (BuildConfig.ADMIN_BUILD) return
        PostHog.capture(event = Event.PARSER_RUN, properties = properties)
    }

    fun identify(student: Student) {
        if (BuildConfig.ADMIN_BUILD || student.isDemo) return
        val studentId = student.studentId.trim()
        if (!studentId.matches(Regex("^[0-9A-Za-z_-]{1,48}$"))) return
        val canonicalId = canonicalDistinctId(studentId)
        val properties = buildMap<String, Any> {
            put("student_id", studentId)
            put("school_id", student.gymId.toString())
            put("platform", "android")
            put("last_platform", "android")
            put("uses_android", true)
            put("app_version", BuildConfig.VERSION_NAME)
            put("app_build", BuildConfig.VERSION_CODE)
            student.name?.takeIf(String::isNotBlank)?.let {
                put("name", it)
                put("\$name", it)
            }
            student.schoolName?.takeIf(String::isNotBlank)?.let { put("school_name", it) }
            student.classLabel?.takeIf(String::isNotBlank)?.let { put("class_name", it) }
        }
        val prefs = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val fingerprint = buildString {
            append(canonicalId)
            properties.toSortedMap().forEach { (key, value) -> append('|').append(key).append('=').append(value) }
        }
        val fingerprintKey = "identify_fingerprint"
        if (prefs?.getString(fingerprintKey, null) != fingerprint) {
            PostHog.identify(
                distinctId = canonicalId,
                userProperties = properties,
            )
            prefs?.edit()?.putString(fingerprintKey, fingerprint)?.apply()
        }
        val migrationKey = "canonical_identity_migrated:${student.studentId}"
        if (prefs?.getBoolean(migrationKey, false) != true) {
            PostHog.alias(student.studentId)
            prefs?.edit()?.putBoolean(migrationKey, true)?.apply()
        }
        prefs?.edit()?.putBoolean(AUTHENTICATED_STATE_MARKER, true)?.apply()
    }

    @Synchronized
    fun captureActive(student: Student) {
        if (BuildConfig.ADMIN_BUILD || student.isDemo) return
        val now = SystemClock.elapsedRealtime()
        val previousActiveAt = lastActiveAt
        lastActiveAt = now
        if (previousActiveAt > 0 && now - previousActiveAt < ACTIVE_SESSION_GAP_MS) return
        PostHog.capture(
            event = Event.APP_ACTIVE,
            properties = mapOf(
                "auth_state" to "authenticated",
                "school_id" to student.gymId.toString(),
            ),
        )
    }

    @Synchronized
    fun captureStartupCompleted(student: Student, startedAt: Long) {
        if (BuildConfig.ADMIN_BUILD || student.isDemo || startupCaptured) return
        startupCaptured = true
        PostHog.capture(
            event = Event.APP_LOAD_COMPLETED,
            properties = mapOf(
                "outcome" to "success",
                "auth_state" to "authenticated",
                "duration_ms" to (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L),
            ),
        )
    }

    fun captureLoad(
        operation: String,
        outcome: String,
        startedAt: Long,
        properties: Map<String, Any> = emptyMap(),
    ) {
        if (BuildConfig.ADMIN_BUILD) return
        val rate = if (outcome == "success") SUCCESS_LOAD_SAMPLE_RATE else 1.0
        val inHealthSample = sampleBucket() < SUCCESS_LOAD_SAMPLE_RATE
        if (outcome == "success" && !inHealthSample) return
        PostHog.capture(
            event = Event.LOAD_COMPLETED,
            properties = properties + mapOf(
                "operation" to operation,
                "outcome" to outcome,
                "duration_ms" to (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L),
                "sample_rate" to rate,
                "health_sample" to inHealthSample,
            ),
        )
    }

    @Synchronized
    fun captureSessionRestored(student: Student, coldStartProbe: String) {
        if (BuildConfig.ADMIN_BUILD || student.isDemo || sessionRestoredCaptured) return
        sessionRestoredCaptured = true
        PostHog.capture(
            event = Event.AUTH_SESSION_RESTORED,
            properties = mapOf(
                "school_id" to student.gymId.toString(),
                "school_name" to (student.schoolName ?: ""),
                "restore_path" to "credential_store",
                "cold_start_probe" to coldStartProbe,
                "platform" to "android",
            ),
        )
    }

    fun captureSessionLost(
        student: Student,
        detectionSource: String,
        diagnostics: SessionEvents.SessionDiagnostics? = null,
        extra: Map<String, Any> = emptyMap(),
    ) {
        if (BuildConfig.ADMIN_BUILD || student.isDemo) return
        val properties = mutableMapOf<String, Any>(
            "school_id" to student.gymId.toString(),
            "school_name" to (student.schoolName ?: ""),
            "detection_source" to detectionSource,
            "incident_id" to UUID.randomUUID().toString(),
            "end_type" to "involuntary",
            "session_expired" to true,
            "platform" to "android",
        )
        // Session-lifetime diagnostics (no cookie values): how long since Lectio last
        // answered, since the autologin key last rotated, and whether Lectio explicitly
        // cleared the key (its reuse detector).
        diagnostics?.let { d ->
            d.idleMinutes?.let { properties["idle_minutes"] = it }
            d.minutesSinceAutologinRotation?.let { properties["minutes_since_autologin_rotation"] = it }
            properties["session_likely_stale"] = d.sessionLikelyStale
            properties["autologin_revoked"] = d.autologinRevoked
        }
        properties.putAll(extra)
        PostHog.capture(
            event = Event.AUTH_SESSION_LOST,
            properties = properties,
        )
        setAuthenticatedStateMarker(false)
        flush()
    }

    fun captureLoggedOut(student: Student) {
        if (BuildConfig.ADMIN_BUILD || student.isDemo) return
        PostHog.capture(
            event = Event.AUTH_LOGGED_OUT,
            properties = mapOf(
                "school_id" to student.gymId.toString(),
                "school_name" to (student.schoolName ?: ""),
                "detection_source" to "settings_logout",
                "incident_id" to UUID.randomUUID().toString(),
                "end_type" to "voluntary",
                "platform" to "android",
            ),
        )
        setAuthenticatedStateMarker(false)
        flush()
    }

    fun captureSessionRecovery(trigger: String, outcome: String, durationMs: Long) {
        if (BuildConfig.ADMIN_BUILD) return
        PostHog.capture(
            event = Event.AUTH_SESSION_RECOVERY,
            properties = mapOf(
                "trigger" to trigger,
                "outcome" to outcome,
                "duration_ms" to durationMs.coerceAtLeast(0L),
                "strategy" to "clear_aspnet_session_id",
                "platform" to "android",
            ),
        )
    }

    /** Reports storage/keychain disappearance once, without creating clean-install noise. */
    fun captureMissingAuthenticatedStateOnLaunch() {
        if (BuildConfig.ADMIN_BUILD) return
        val prefs = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE) ?: return
        if (!prefs.getBoolean(AUTHENTICATED_STATE_MARKER, false)) return
        PostHog.capture(
            event = Event.AUTH_SESSION_LOST,
            properties = mapOf(
                "detection_source" to "missing_auth_state_on_launch",
                "incident_id" to UUID.randomUUID().toString(),
                "end_type" to "involuntary",
                "session_expired" to false,
                "platform" to "android",
            ),
        )
        setAuthenticatedStateMarker(false)
        flush()
    }

    fun canonicalDistinctId(studentId: String): String = "lectio:${studentId.trim()}"

    fun reset() {
        appContext
            ?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.edit()
            ?.remove("identify_fingerprint")
            ?.apply()
        PostHog.reset()
        if (appContext != null) registerSuperProperties()
    }

    /** Starts delivery of queued events before logout changes the distinct ID. */
    fun flush() {
        if (BuildConfig.ADMIN_BUILD) return
        PostHog.flush()
    }

    private fun setAuthenticatedStateMarker(value: Boolean) {
        appContext
            ?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.edit()
            ?.putBoolean(AUTHENTICATED_STATE_MARKER, value)
            ?.apply()
    }

    private fun sampleBucket(): Double {
        val prefs = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE) ?: return 1.0
        if (prefs.contains("load_sample_bucket")) {
            return prefs.getFloat("load_sample_bucket", 1f).toDouble()
        }
        val value = Math.random().toFloat()
        prefs.edit().putFloat("load_sample_bucket", value).apply()
        return value.toDouble()
    }
}
