package dk.betterlectio.android.ui.auth

import dk.betterlectio.android.core.lectio.auth.MitIdAuthUrls
import java.net.URI
import java.net.URLDecoder

/**
 * One way of handing a URL from the login WebView to another app.
 *
 * Pure data (no `android.content.Intent`) so the launch rules can be unit-tested on the JVM.
 * `MitIdWebView` turns each attempt into an Intent and starts it from the Activity.
 */
data class ExternalLaunchAttempt(
    val kind: Kind,
    /** The URL exactly as the page asked for it. Never rewritten (keeps MitID's `returnUrl`). */
    val uri: String,
    val action: String = ExternalAppLaunchPolicy.ACTION_VIEW,
    /** Explicit target package, or null to let Android resolve a handler. */
    val packageName: String? = null,
    /** Adds `CATEGORY_BROWSABLE`: the link came from a web page. */
    val browsable: Boolean = false,
    /**
     * Never a chooser. A chooser lists browsers next to MitID for the https app-switch link,
     * and picking a browser strands the approval there instead of in BetterLectio.
     */
    val useChooser: Boolean = false,
    /**
     * Never a new task. MitID must run on top of our task, so when it finishes after the
     * approval, Android drops the user back into BetterLectio (where the WebView waits).
     */
    val newTask: Boolean = false,
) {
    enum class Kind {
        /** Package-targeted at the official MitID app. */
        MITID_APP,

        /** Any app that can handle the URL (plain ACTION_VIEW). */
        ANY_APP,

        /** An `intent://` URI: parsed and sanitised by the launcher before starting. */
        INTENT_URI,
    }
}

/** What happened when one [ExternalLaunchAttempt] was started. */
enum class ExternalLaunchResult {
    STARTED,

    /** No activity can take it (`ActivityNotFoundException`): try the next attempt. */
    NO_HANDLER,

    /** Anything else went wrong: stop and show the "could not open MitID" message. */
    FAILED,
}

internal object ExternalAppLaunchPolicy {
    const val MITID_PACKAGE = "dk.mitid.app.android"
    const val ACTION_VIEW = "android.intent.action.VIEW"

    /**
     * Ordered launch attempts for an external URL from the login WebView.
     *
     * MitID app-switch (https `appswitch.mitid.dk`, `mitid://`):
     * 1. ACTION_VIEW + BROWSABLE, package `dk.mitid.app.android` (no chooser, no new task)
     * 2. only if (1) has no handler: plain ACTION_VIEW
     * then the caller shows `login_mitid_app_missing`.
     *
     * The URL is passed through untouched. MitID's `returnUrl` parameter stays as the web
     * client set it: same-device approval depends on it, and we can't verify a rewrite
     * without a live MitID login. Returning to BetterLectio comes from the same-task launch.
     */
    fun attemptsFor(url: String): List<ExternalLaunchAttempt> {
        val lower = url.lowercase()
        if (lower.startsWith("intent:")) {
            return listOf(
                ExternalLaunchAttempt(
                    kind = ExternalLaunchAttempt.Kind.INTENT_URI,
                    uri = url,
                    browsable = true,
                ),
            )
        }
        if (MitIdAuthUrls.isMitIdAppSwitchUrl(url)) {
            return listOf(
                ExternalLaunchAttempt(
                    kind = ExternalLaunchAttempt.Kind.MITID_APP,
                    uri = url,
                    packageName = MITID_PACKAGE,
                    browsable = true,
                ),
                ExternalLaunchAttempt(
                    kind = ExternalLaunchAttempt.Kind.ANY_APP,
                    uri = url,
                ),
            )
        }
        // mailto:, tel:, other eID apps … : one plain hand-off to whoever handles it.
        return listOf(
            ExternalLaunchAttempt(
                kind = ExternalLaunchAttempt.Kind.ANY_APP,
                uri = url,
                browsable = true,
            ),
        )
    }

    /**
     * Runs [attempts] in order. Falls through to the next one only on [ExternalLaunchResult.NO_HANDLER].
     * Returns the attempt that started, or null when none did.
     */
    inline fun launchFirst(
        attempts: List<ExternalLaunchAttempt>,
        start: (ExternalLaunchAttempt) -> ExternalLaunchResult,
    ): ExternalLaunchAttempt? {
        for (attempt in attempts) {
            when (start(attempt)) {
                ExternalLaunchResult.STARTED -> return attempt
                ExternalLaunchResult.NO_HANDLER -> continue
                ExternalLaunchResult.FAILED -> return null
            }
        }
        return null
    }

    /**
     * Coarse, non-identifying label for MitID's `returnUrl` query parameter, for logs and
     * analytics only (never the value itself unless it is the bare browser name).
     * `"absent"`, `"chrome"`, `"url"` (an http(s) address) or `"other"`.
     */
    fun returnUrlKind(url: String): String {
        val value = queryParam(url, "returnUrl") ?: return "absent"
        return when {
            value.isBlank() -> "absent"
            value.equals("chrome", ignoreCase = true) -> "chrome"
            value.startsWith("http://", ignoreCase = true) ||
                value.startsWith("https://", ignoreCase = true) -> "url"
            else -> "other"
        }
    }

    /** First value of query parameter [name] (case-insensitive name), URL-decoded. */
    fun queryParam(url: String, name: String): String? {
        val rawQuery = runCatching { URI(url).rawQuery }.getOrNull()
            ?: url.substringAfter('?', missingDelimiterValue = "")
                .substringBefore('#')
                .takeIf { it.isNotEmpty() }
            ?: return null
        for (pair in rawQuery.split('&')) {
            val key = pair.substringBefore('=')
            if (!key.equals(name, ignoreCase = true)) continue
            val raw = pair.substringAfter('=', missingDelimiterValue = "")
            return runCatching { URLDecoder.decode(raw, Charsets.UTF_8.name()) }.getOrDefault(raw)
        }
        return null
    }
}
