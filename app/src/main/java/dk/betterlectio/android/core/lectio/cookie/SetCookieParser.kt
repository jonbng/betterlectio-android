package dk.betterlectio.android.core.lectio.cookie

import dk.betterlectio.android.core.lectio.model.LectioCredentials.Companion.PRIMARY_COOKIE_NAMES
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoField
import java.util.Locale

/**
 * Parses Set-Cookie header values into name/value pairs.
 * OkHttp's Headers can expose multiple Set-Cookie entries.
 */
object SetCookieParser {
    data class ParsedCookie(
        val name: String,
        val value: String,
        /** The Domain attribute without its leading dot, or the response host for host-only cookies. */
        val domain: String?,
        /** The Path attribute, or null when the header had none. */
        val path: String? = null,
        /** True when the header had no Domain attribute (the cookie belongs to exactly that host). */
        val hostOnly: Boolean = false,
        /**
         * The server is deleting this cookie: `Max-Age <= 0` or an `Expires` in the past. For a
         * non-empty primary (autologinkeyV2 / ASP.NET_SessionId) only `Max-Age <= 0` or an
         * unmistakable delete sentinel counts, see [isExpired].
         */
        val expired: Boolean = false,
    )

    /**
     * Cookies to store vs. names the server deleted in one response.
     * [cookies] holds one winner per name (most specific host, then longest path, then the
     * last header); expired cookies are never in it.
     */
    data class Batch(
        val cookies: List<ParsedCookie>,
        val deletions: List<String>,
    )

    /**
     * Every Set-Cookie header in order, expired ones included (flagged via [ParsedCookie.expired]).
     * Revocation detection reads this raw list, so an empty `autologinkeyV2=` stays visible no
     * matter which attributes Lectio sends with it.
     */
    fun parse(
        setCookieHeaders: List<String>,
        responseHost: String?,
        now: Instant = Instant.now(),
    ): List<ParsedCookie> {
        return setCookieHeaders.mapNotNull { header ->
            val head = header.substringBefore(';').trim()
            val eq = head.indexOf('=')
            if (eq <= 0) return@mapNotNull null
            val name = head.substring(0, eq).trim()
            val value = head.substring(eq + 1).trim()
            if (name.isEmpty()) return@mapNotNull null

            val attributes = header
                .split(';')
                .drop(1)
                .mapNotNull { part ->
                    val trimmed = part.trim()
                    if (trimmed.isEmpty()) return@mapNotNull null
                    val key = trimmed.substringBefore('=').trim().lowercase(Locale.ROOT)
                    val attrValue = if ('=' in trimmed) trimmed.substringAfter('=').trim() else ""
                    key to attrValue
                }

            val domainAttr = attributes.lastOrNull { it.first == "domain" }
                ?.second
                ?.removePrefix(".")
                ?.takeIf { it.isNotEmpty() }
            val pathAttr = attributes.lastOrNull { it.first == "path" }
                ?.second
                ?.takeIf { it.startsWith("/") }

            ParsedCookie(
                name = name,
                value = value,
                domain = domainAttr ?: responseHost,
                path = pathAttr,
                hostOnly = domainAttr == null,
                expired = isExpired(attributes, now, strictDeleteOnly = value.isNotEmpty() && name in PRIMARY_COOKIE_NAMES),
            )
        }
    }

    /**
     * Splits a response's Set-Cookie headers into cookies to store and deletions.
     *
     * Per (name, domain, path) the last header wins, like a browser jar. A name whose every
     * surviving entry is expired is reported in [Batch.deletions] and not stored; otherwise the
     * most specific live entry is kept: host-only beats a Domain cookie for the same host, a
     * longer domain (www.lectio.dk) beats a shorter one (lectio.dk), then the longest path,
     * then the last header.
     */
    fun parseBatch(
        setCookieHeaders: List<String>,
        responseHost: String?,
        now: Instant = Instant.now(),
    ): Batch {
        val parsed = parse(setCookieHeaders, responseHost, now)
        data class Slot(val name: String, val domain: String, val path: String)

        val latest = LinkedHashMap<Slot, IndexedValue<ParsedCookie>>()
        parsed.forEachIndexed { index, cookie ->
            val slot = Slot(cookie.name, cookie.domain.orEmpty().lowercase(Locale.ROOT), cookie.path ?: "/")
            latest.remove(slot) // keep insertion order = order of the last write
            latest[slot] = IndexedValue(index, cookie)
        }

        val byName = latest.values.groupBy { it.value.name }
        val cookies = mutableListOf<IndexedValue<ParsedCookie>>()
        val deletions = mutableListOf<String>()
        for ((name, entries) in byName) {
            val live = entries.filterNot { it.value.expired }
            if (live.isEmpty()) {
                deletions += name
                continue
            }
            cookies += live.maxWith(
                compareBy<IndexedValue<ParsedCookie>>(
                    { domainLabels(it.value.domain) },
                    { if (it.value.hostOnly) 1 else 0 },
                    { (it.value.path ?: "/").length },
                    { it.index },
                ),
            )
        }
        return Batch(
            cookies = cookies.sortedBy { it.index }.map { it.value },
            deletions = deletions,
        )
    }

    /** True if this cookie belongs to the Lectio realm (iOS: domain.contains("lectio.dk")). */
    fun isLectioDomain(domain: String?): Boolean {
        if (domain.isNullOrBlank()) return false
        return domain.contains("lectio.dk", ignoreCase = true)
    }

    private fun domainLabels(domain: String?): Int =
        domain?.trim('.')?.split('.')?.count { it.isNotEmpty() } ?: 0

    /**
     * RFC 6265 §5.3: Max-Age wins over Expires; unparseable values are ignored.
     *
     * [strictDeleteOnly] is set for a non-empty primary. `Expires` is absolute server time but
     * is judged against the device clock, and a phone set ahead by more than the key's lifetime
     * (about 7 days, sliding) would see a freshly rotated `autologinkeyV2` as already expired.
     * Dropping it keeps the consumed key, and presenting that trips Lectio's reuse detector.
     * So for these only `Max-Age <= 0` (relative, clock-independent) or an `Expires` that is
     * clearly a delete sentinel (see [isDeleteSentinel]) counts as a deletion.
     */
    private fun isExpired(
        attributes: List<Pair<String, String>>,
        now: Instant,
        strictDeleteOnly: Boolean = false,
    ): Boolean {
        val maxAge = attributes.lastOrNull { it.first == "max-age" }?.second
        val maxAgeSeconds = maxAge?.takeIf { it.matches(Regex("-?\\d+")) }
            ?.let { it.toLongOrNull() ?: if (it.startsWith("-")) Long.MIN_VALUE else Long.MAX_VALUE }
        if (maxAgeSeconds != null) return maxAgeSeconds <= 0
        val expires = attributes.lastOrNull { it.first == "expires" }?.second ?: return false
        val at = parseCookieDate(expires) ?: return false
        if (strictDeleteOnly) return isDeleteSentinel(at, now)
        return !at.isAfter(now)
    }

    /**
     * An `Expires` no plausible clock skew explains: before 2000 (ASP.NET's 1900 / the 1970
     * epoch) or more than a year before the device's now.
     */
    private fun isDeleteSentinel(at: Instant, now: Instant): Boolean =
        at.isBefore(DELETE_SENTINEL_CUTOFF) || at.isBefore(now.minus(MAX_CLOCK_SKEW))

    private val DELETE_SENTINEL_CUTOFF: Instant = Instant.parse("2000-01-01T00:00:00Z")
    private val MAX_CLOCK_SKEW: Duration = Duration.ofDays(365)

    /**
     * Cookie dates after the weekday is dropped. Like browsers (RFC 6265 §5.1.1) the weekday is
     * ignored: it is often wrong in the wild, and java.time would reject the whole date.
     */
    private val COOKIE_DATE_FORMATS = listOf(
        // RFC 1123 / ASP.NET: "01 Jan 1970 00:00:00 GMT"
        cookieDate("d MMM ", fourDigitYear = true),
        // Netscape / ASP.NET: "01-Jan-1900 00:00:00 GMT"
        cookieDate("d-MMM-", fourDigitYear = true),
        // RFC 850: "09-Nov-99 23:12:40 GMT"
        cookieDate("d-MMM-", fourDigitYear = false),
        cookieDate("d MMM ", fourDigitYear = false),
    )

    /** RFC 6265 §5.1.1: two-digit years 70-99 are 19xx, 00-69 are 20xx. */
    private fun cookieDate(dayMonth: String, fourDigitYear: Boolean): DateTimeFormatter =
        DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern(dayMonth)
            .apply {
                if (fourDigitYear) appendValue(ChronoField.YEAR, 4)
                else appendValueReduced(ChronoField.YEAR, 2, 2, 1970)
            }
            .appendPattern(" HH:mm:ss zzz")
            .toFormatter(Locale.US)

    internal fun parseCookieDate(raw: String): Instant? {
        val unquoted = raw.trim().trim('"').trim()
        // "Wednesday, 09-Nov-99 …" → "09-Nov-99 …"
        val text = WEEKDAY_PREFIX.replace(unquoted, "").replace(Regex("\\s+"), " ")
        for (format in COOKIE_DATE_FORMATS) {
            try {
                return ZonedDateTime.parse(text, format).toInstant()
            } catch (_: DateTimeParseException) {
                // try the next format
            }
        }
        return null
    }

    private val WEEKDAY_PREFIX = Regex("^[A-Za-z]+,\\s*")
}
