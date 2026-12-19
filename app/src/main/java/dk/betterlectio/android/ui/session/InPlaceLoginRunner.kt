package dk.betterlectio.android.ui.session

import com.posthog.PostHog
import dk.betterlectio.android.core.analytics.AppAnalytics
import dk.betterlectio.android.core.lectio.auth.AuthSessionInstaller
import dk.betterlectio.android.core.lectio.auth.InPlaceLogin
import dk.betterlectio.android.core.lectio.auth.WebViewCookieExtractor
import dk.betterlectio.android.core.model.School
import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import javax.inject.Inject

/** The parts of a MitID login [SessionUxViewModel] needs; faked in tests. */
interface InPlaceLoginRunner {
    /** `auth_login_started` with the trigger (`lifetime_prompt` / `expiry_dialog`). */
    fun onStarted(trigger: String)

    /**
     * Empties the WebView's Lectio cookie jar before the MitID dialog loads Lectio. During an
     * in-place login the app may have rotated the key since the jar was last written (a
     * re-login that failed after its key was saved keeps running on that key); the dialog
     * presenting the old copy would trip the reuse detector.
     */
    suspend fun clearWebViewCookies()

    /** Extract the WebView cookies, validate them with Lectio and install the session. */
    suspend fun complete(school: School, callbackUrl: String, inPlace: InPlaceLogin): AppResult<Student>

    fun onFailed(trigger: String, error: AppError)

    /** The existing logout wipe (store, WebView jar, Supabase), for a login as somebody else. */
    fun logout()
}

class DefaultInPlaceLoginRunner @Inject constructor(
    private val installer: AuthSessionInstaller,
    private val webViewCookies: WebViewCookieExtractor,
) : InPlaceLoginRunner {
    override fun onStarted(trigger: String) {
        PostHog.capture(
            event = AppAnalytics.Event.AUTH_LOGIN_STARTED,
            properties = mapOf(
                "source" to trigger,
                "trigger" to trigger,
                "login_method" to "mitid",
            ),
        )
    }

    override suspend fun clearWebViewCookies() = webViewCookies.clearLectioCookiesAwaited()

    override suspend fun complete(school: School, callbackUrl: String, inPlace: InPlaceLogin): AppResult<Student> =
        installer.completeLoginFromWebView(school = school, callbackUrl = callbackUrl, inPlace = inPlace)

    override fun onFailed(trigger: String, error: AppError) {
        PostHog.capture(
            event = AppAnalytics.Event.AUTH_LOGIN_FAILED,
            properties = mapOf(
                "login_method" to "mitid",
                "trigger" to trigger,
                "error" to (error::class.simpleName ?: "unknown"),
            ),
        )
    }

    override fun logout() = installer.logout()
}
