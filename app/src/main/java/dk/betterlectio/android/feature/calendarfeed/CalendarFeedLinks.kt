package dk.betterlectio.android.feature.calendarfeed

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Subscription URLs for a personal iCal feed token
 * (extension: `calendarFeedUrls`, iOS: `CalendarFeedLinks`).
 */
data class CalendarFeedLinks(
    val https: String,
    val webcal: String,
    val google: String,
) {
    companion object {
        private val TOKEN = Regex("^[0-9a-f]{64}$")

        /** A feed token is 32 random bytes, lowercase hex. */
        fun isValidToken(token: String): Boolean = TOKEN.matches(token)

        fun build(supabaseUrl: String, token: String): CalendarFeedLinks? {
            if (!isValidToken(token)) return null
            val base = supabaseUrl.trim().trimEnd('/')
            if (!base.startsWith("https://") && !base.startsWith("http://")) return null
            val https = "$base/functions/v1/calendar-feed/$token.ics"
            val webcal = "webcal://" + https.substringAfter("://")
            return CalendarFeedLinks(
                https = https,
                webcal = webcal,
                google = "https://calendar.google.com/calendar/render?cid=${encodeComponent(webcal)}",
            )
        }

        /** Like JavaScript's encodeURIComponent (URLEncoder uses + for spaces). */
        private fun encodeComponent(value: String): String =
            URLEncoder.encode(value, StandardCharsets.UTF_8.name())
                .replace("+", "%20")
                .replace("%21", "!")
                .replace("%27", "'")
                .replace("%28", "(")
                .replace("%29", ")")
                .replace("%7E", "~")
    }
}
