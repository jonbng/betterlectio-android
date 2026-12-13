package dk.betterlectio.android.feature.questionnaires

import dk.betterlectio.android.core.lectio.model.LectioCredentials
import java.net.URI
import java.util.Locale

/**
 * Rules for showing Lectio's OWN questionnaire form in an in-app WebView.
 *
 * BetterLectio never submits a questionnaire: the student answers in Lectio's page and
 * Lectio's own JavaScript/postback does the submit. What we control is the session hand-off:
 *
 * - **The WebView never gets `autologinkeyV2`.** Only the short `ASP.NET_SessionId` plus
 *   non-primary cookies are installed (same rule as the Coil image interceptor). Lectio's
 *   autologin key is single-use and rotating; if the WebView presented it while the session
 *   was stale, Lectio would rotate it in a response the app never sees and its reuse
 *   detector would log the student out everywhere. Without it, a dead session just shows
 *   Lectio's login page, which we intercept ([Decision.SessionLost]).
 * - **No logout.** A tap on Lectio's "Log ud" would end the app's session too, so it's blocked.
 * - **No login inside the WebView** (login.aspx, UniLogin, MitID): that would start a second
 *   Lectio login the app doesn't own.
 * - Links that leave lectio.dk open in the system browser.
 */
object LectioFormWebPolicy {

    const val ORIGIN = "https://www.lectio.dk"

    sealed interface Decision {
        data object Allow : Decision
        data object BlockLogout : Decision
        data object SessionLost : Decision
        data class External(val url: String) : Decision
        /** Lectio sent the student back to the questionnaire overview after the form. */
        data object Finished : Decision
    }

    /** Only open questionnaire pages of the student's own school. */
    fun isAllowedStartUrl(url: String, gymId: Int): Boolean {
        val uri = parse(url) ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (!isLectioHost(uri.host)) return false
        val path = uri.rawPath.orEmpty().lowercase(Locale.ROOT)
        return path.startsWith("/lectio/$gymId/spoergeskema/")
    }

    /**
     * @param finishOnOverview true when the WebView was opened on a single questionnaire, so a
     * return to `spoergeskema_rapport.aspx` (Lectio's redirect after submit) closes it.
     */
    fun decide(url: String, finishOnOverview: Boolean): Decision {
        if (url.startsWith("about:", ignoreCase = true)) return Decision.Allow
        val uri = parse(url) ?: return Decision.External(url)
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "https" && scheme != "http") return Decision.External(url)
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        if (host.endsWith("unilogin.dk") || host.endsWith("mitid.dk")) return Decision.SessionLost
        if (!isLectioHost(host)) return Decision.External(url)

        val path = uri.rawPath.orEmpty().lowercase(Locale.ROOT)
        if ("logout" in path || "logud" in path) return Decision.BlockLogout
        if (path.endsWith("/login.aspx") || path.endsWith("/login_list.aspx") ||
            path.contains("/integration/unilogin") || path.endsWith("/login_qr.aspx")
        ) {
            return Decision.SessionLost
        }
        if (finishOnOverview && path.endsWith("/spoergeskema/spoergeskema_rapport.aspx")) {
            return Decision.Finished
        }
        return Decision.Allow
    }

    /**
     * Cookies for the WebView: session id + non-primary cookies, **never** the autologin key.
     * Returns `name -> Set-Cookie value` pairs for `CookieManager.setCookie(ORIGIN, value)`.
     * Empty when there is no live session id to hand over.
     */
    fun webViewCookies(credentials: LectioCredentials): List<Pair<String, String>> {
        val safe = credentials.withoutAutologinKey()
        if (safe.sessionId.isBlank()) return emptyList()
        val out = mutableListOf<Pair<String, String>>()
        out += LectioCredentials.COOKIE_SESSION_ID to
            "${LectioCredentials.COOKIE_SESSION_ID}=${safe.sessionId}; Path=/; Secure; HttpOnly"
        safe.additionalCookies
            .filterKeys { it !in LectioCredentials.PRIMARY_COOKIE_NAMES && isCookieToken(it) }
            .filterValues { it.isNotEmpty() && isCookieValue(it) }
            .toSortedMap()
            .forEach { (name, value) -> out += name to "$name=$value; Path=/; Secure" }
        return out
    }

    private fun isLectioHost(host: String?): Boolean {
        val h = host?.lowercase(Locale.ROOT) ?: return false
        return h == "lectio.dk" || h.endsWith(".lectio.dk")
    }

    private fun parse(url: String): URI? = runCatching { URI(url.trim()) }.getOrNull()

    private fun isCookieToken(name: String): Boolean =
        name.isNotEmpty() && name.none { it.isWhitespace() || it in "=;,\"" }

    private fun isCookieValue(value: String): Boolean =
        value.none { it == ';' || it == '\r' || it == '\n' }
}
