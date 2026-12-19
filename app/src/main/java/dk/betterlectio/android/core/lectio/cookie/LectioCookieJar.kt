package dk.betterlectio.android.core.lectio.cookie

import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.core.lectio.model.LectioCredentials.Companion.COOKIE_AUTOLOGIN
import dk.betterlectio.android.core.lectio.model.LectioCredentials.Companion.COOKIE_SESSION_ID
import dk.betterlectio.android.core.lectio.model.LectioCredentials.Companion.PRIMARY_COOKIE_NAMES
import java.time.Instant

/**
 * Pure cookie merge rules for Lectio credentials.
 *
 * iOS parity: [CookieManager.updateCredentials] —
 * - Only merge cookies for lectio.dk domains
 * - Empty primary cookie values are IGNORED (token-replay / stale concurrent races)
 * - Empty non-primary values delete the key
 * - Cookies the server expires (Max-Age<=0 / past Expires) are never stored. A non-empty
 *   primary only counts as expired on Max-Age<=0 or a delete-sentinel Expires: a phone clock
 *   set ahead must never make us drop a freshly rotated autologinkeyV2 and keep the consumed one
 * - When a name repeats in one response, the most specific host/path wins
 */
object LectioCookieJar {

    /** Result of merging one response's Set-Cookie headers. */
    data class MergeResult(
        /** Updated credentials, or null if nothing changed. */
        val updated: LectioCredentials?,
        /**
         * Names the server deleted (`Max-Age<=0` / past `Expires`, no live replacement in the
         * same response). Never stored; non-primary ones are dropped from the credentials,
         * primary ones are left alone (revocation is detected by [containsAutologinRevocation]).
         */
        val deletions: List<String>,
    )

    /**
     * @return updated credentials, or null if nothing changed.
     */
    fun mergeSetCookies(
        current: LectioCredentials,
        setCookieHeaders: List<String>,
        responseHost: String?,
    ): LectioCredentials? = merge(current, setCookieHeaders, responseHost).updated

    fun merge(
        current: LectioCredentials,
        setCookieHeaders: List<String>,
        responseHost: String?,
        now: Instant = Instant.now(),
    ): MergeResult {
        // Only merge cookies from the lectio.dk realm (iOS CookieManager).
        if (!isLikelyLectioHost(responseHost)) return MergeResult(null, emptyList())

        val batch = SetCookieParser.parseBatch(setCookieHeaders, responseHost, now)
        val cookies = batch.cookies.filter { cookie -> isMergeableDomain(cookie.domain) }
        val deletions = batch.deletions
        if (cookies.isEmpty() && deletions.isEmpty()) return MergeResult(null, emptyList())

        var autologinkey = current.autologinkey
        var sessionId = current.sessionId
        val additional = current.additionalCookies.toMutableMap().apply {
            remove(COOKIE_SESSION_ID)
            remove(COOKIE_AUTOLOGIN)
        }

        for (cookie in cookies) {
            when (cookie.name) {
                COOKIE_AUTOLOGIN -> {
                    // iOS: empty means invalidation signal — do not wipe stored key.
                    if (cookie.value.isNotEmpty()) {
                        autologinkey = cookie.value
                    }
                }
                COOKIE_SESSION_ID -> {
                    if (cookie.value.isNotEmpty()) {
                        sessionId = cookie.value
                    }
                }
                else -> {
                    if (cookie.value.isEmpty()) {
                        additional.remove(cookie.name)
                    } else if (cookie.name !in PRIMARY_COOKIE_NAMES) {
                        additional[cookie.name] = cookie.value
                    }
                }
            }
        }
        // An expired primary is the same invalidation signal as an empty one: keep the stored
        // value and let the engine's revocation check decide. Other deleted names are dropped.
        for (name in deletions) {
            if (name != COOKIE_AUTOLOGIN && name != COOKIE_SESSION_ID) additional.remove(name)
        }

        val next = LectioCredentials(
            autologinkey = autologinkey,
            sessionId = sessionId,
            autologinkeyExpiresAt = current.autologinkeyExpiresAt,
            sessionIdExpiresAt = current.sessionIdExpiresAt,
            additionalCookies = additional,
        ).seededIsLoggedIn()

        return MergeResult(
            updated = if (next == current.seededIsLoggedIn()) null else next,
            deletions = deletions,
        )
    }

    /**
     * True when Lectio answered with an empty `autologinkeyV2` — its signal that the presented
     * autologin key was rejected (reuse detection on a consumed key, or a revoked login).
     */
    fun containsAutologinRevocation(setCookieHeaders: List<String>, responseHost: String?): Boolean {
        if (!isLikelyLectioHost(responseHost)) return false
        return SetCookieParser.parse(setCookieHeaders, responseHost)
            .any { it.name == COOKIE_AUTOLOGIN && it.value.isEmpty() }
    }

    private fun isMergeableDomain(domain: String?): Boolean =
        domain == null || SetCookieParser.isLectioDomain(domain)

    private fun isLikelyLectioHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        return host.contains("lectio.dk", ignoreCase = true)
    }
}
