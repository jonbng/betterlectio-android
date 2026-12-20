package dk.betterlectio.android

import android.app.Application
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.posthog.PersonProfiles
import com.posthog.PostHogEvent
import com.posthog.android.PostHogAndroid
import com.posthog.android.PostHogAndroidConfig
import dagger.hilt.android.HiltAndroidApp
import dk.betterlectio.android.core.lectio.session.AppForegroundState
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.analytics.AppAnalytics
import dk.betterlectio.android.core.analytics.SessionTelemetry
import dk.betterlectio.android.feature.feedback.FeedbackLogBuffer
import timber.log.Timber
import javax.inject.Inject

@HiltAndroidApp
class BetterLectioApp : Application(), SingletonImageLoader.Factory {

    @Inject
    lateinit var sessionController: SessionController

    @Inject
    lateinit var imageLoader: ImageLoader

    @Inject
    lateinit var feedbackLogBuffer: FeedbackLogBuffer

    @Inject
    lateinit var foregroundState: AppForegroundState

    override fun onCreate() {
        super.onCreate()
        // Before any activity starts: the session engine's background gate reads it.
        foregroundState.register(this)
        // Hilt fields are injected after super.onCreate() returns for @HiltAndroidApp.
        // Plant trees on the first opportunity after injection — see plantLogging().
        // restore() is called from MainActivity to ensure injection is ready.

        val analytics = PostHogGate.setup(
            adminBuild = BuildConfig.ADMIN_BUILD,
            debugBuild = BuildConfig.DEBUG,
            apiKey = BuildConfig.POSTHOG_API_KEY,
        )
        if (analytics == PostHogGate.Setup.ENABLED) {
            val posthogConfig = PostHogAndroidConfig(
                apiKey = BuildConfig.POSTHOG_API_KEY,
                host = BuildConfig.POSTHOG_HOST,
            ).apply {
                // Explicit-only analytics: retain login and feedback outcomes
                // while dropping every automatic/routine event. Referral
                // attribution is emitted once by the server-side finalizer.
                captureApplicationLifecycleEvents = false
                captureDeepLinks = false
                captureScreenViews = false
                sessionReplay = false
                surveys = false
                preloadFeatureFlags = false
                sendFeatureFlagEvent = false
                setDefaultPersonProperties = false
                personProfiles = PersonProfiles.IDENTIFIED_ONLY
                debug = BuildConfig.DEBUG
                errorTrackingConfig.autoCapture = true
                addBeforeSend { event ->
                    val allowed = when {
                        event.event in ALLOWED_POSTHOG_EVENTS -> true
                        event.event in DEDUPED_POSTHOG_EVENTS && shouldSendOperational(event.event) -> true
                        event.event in SAMPLED_POSTHOG_EVENTS && isInProductSample(event) -> true
                        event.event == "\$exception" && shouldSendError(event) -> true
                        else -> false
                    }
                    // Every event: platform=android and $geoip_disable (AppAnalytics).
                    if (allowed) event.copy(properties = AppAnalytics.withCommonProperties(event.properties).toMutableMap()) else null
                }
            }
            PostHogAndroid.setup(this, posthogConfig)
            dk.betterlectio.android.core.analytics.AppAnalytics.configure(this)
        }

        plantLogging()
        // After plantLogging so the debug tree prints it. Every AppAnalytics call is a no-op
        // while PostHog isn't set up.
        when (analytics) {
            PostHogGate.Setup.SKIPPED_DEBUG ->
                Timber.i("PostHog off in debug builds: nothing from this build reaches prod analytics.")
            PostHogGate.Setup.SKIPPED_NO_KEY -> Timber.w(
                "PostHog disabled: POSTHOG_API_KEY empty. " +
                    "Set posthog.apiKey in local.properties or POSTHOG_API_KEY env.",
            )
            PostHogGate.Setup.ENABLED, PostHogGate.Setup.SKIPPED_ADMIN -> Unit
        }
    }

    /**
     * Debug console + always-on ring buffer so shake-to-feedback can attach recent logs
     * in release builds as well.
     */
    private fun plantLogging() {
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        if (this::feedbackLogBuffer.isInitialized) {
            Timber.plant(feedbackLogBuffer)
        }
    }

    /** Coil uses the rate-limited ImageLoader from [dk.betterlectio.android.core.di.AppModule]. */
    override fun newImageLoader(context: android.content.Context): ImageLoader {
        return if (this::imageLoader.isInitialized) imageLoader
        else ImageLoader.Builder(context).build()
    }

    private companion object {
        const val MAX_ERRORS_PER_PROCESS = 20
        val ALLOWED_POSTHOG_EVENTS = setOf(
            "\$identify",
            "\$create_alias",
            "\$set",
            "app_active",
            "app_load_completed",
            "load_completed",
            AppAnalytics.Event.AUTH_LOGIN_COMPLETED,
            AppAnalytics.Event.AUTH_LOGIN_STARTED,
            "demo_entered",
            AppAnalytics.Event.AUTH_LOGGED_OUT,
            "feedback_submitted",
            "message_reply_sent",
            "message_composed_sent",
            "private_event_created",
            "private_event_updated",
            "private_event_deleted",
            "absence_cause_updated",
            AppAnalytics.Event.REFERRAL_SHARED,
            "referral_attributed",
            "referral_qr_opened",
            "referral_prompt_impression",
            "referral_prompt_dismissed",
            "review_prompt_shown",
            "review_prompt_positive",
            "review_prompt_negative",
            "review_prompt_dismissed",
            "review_play_flow_requested",
            SessionTelemetry.EVENT_GATE,
        ) + AppAnalytics.RADAR_EVENTS
        val DEDUPED_POSTHOG_EVENTS = setOf(
            AppAnalytics.Event.AUTH_LOGIN_FAILED,
            AppAnalytics.Event.AUTH_SESSION_LOST,
        )
        val SAMPLED_POSTHOG_EVENTS = setOf(
            "lesson_detail_viewed",
            "assignment_detail_viewed",
            "grades_viewed",
            "absence_viewed",
            "message_thread_opened",
            "referral_screen_opened",
        )
        val seenOperationalEvents = mutableSetOf<String>()
        val errorSignatures = mutableSetOf<String>()
        var errorCount = 0

        @Synchronized
        fun shouldSendError(event: PostHogEvent): Boolean {
            if (errorCount >= MAX_ERRORS_PER_PROCESS) return false
            val signature = event.properties?.get("\$exception_list")?.toString()
                ?: event.properties?.toString()
                ?: "unknown"
            if (!errorSignatures.add(signature.take(1_000))) return false
            errorCount += 1
            return true
        }

        @Synchronized
        fun shouldSendOperational(event: String): Boolean = seenOperationalEvents.add(event)

        fun isInProductSample(event: PostHogEvent): Boolean =
            Math.floorMod(event.distinctId.hashCode(), 10) == 0
    }
}

/** Whether this build talks to PostHog, and why not. Pure, so it is unit-tested. */
internal object PostHogGate {
    enum class Setup { ENABLED, SKIPPED_ADMIN, SKIPPED_DEBUG, SKIPPED_NO_KEY }

    /**
     * Debug builds never set PostHog up: a `-debug` install on a developer's phone must not
     * post to the production project. The admin build has its own analytics rules.
     */
    fun setup(adminBuild: Boolean, debugBuild: Boolean, apiKey: String): Setup = when {
        adminBuild -> Setup.SKIPPED_ADMIN
        debugBuild -> Setup.SKIPPED_DEBUG
        apiKey.isBlank() -> Setup.SKIPPED_NO_KEY
        else -> Setup.ENABLED
    }
}
