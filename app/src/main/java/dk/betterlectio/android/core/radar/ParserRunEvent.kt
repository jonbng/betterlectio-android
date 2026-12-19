package dk.betterlectio.android.core.radar

import java.security.MessageDigest

/**
 * The `parser_run` PostHog event, schema 2 (shared with the extension and
 * iOS; plan/reports/dec18/radar-plan.md §3).
 *
 * Privacy: every value is a static code, a row-count bucket, the numeric
 * school id, Lectio's version number, the app version or a sample rate.
 * Never names, titles, free text, HTML or URLs. [properties] enforces this
 * (sanitizers below); ParserRunEventTest checks it over the whole corpus.
 */
object ParserRunEvent {
    const val EVENT = "parser_run"
    const val SCHEMA = 2
    const val PLATFORM = "android"

    /** `ok` runs are sampled per student × page × day; everything else is sent in full. */
    const val OK_SAMPLE_RATE = 0.25

    /** Every property this event may carry (the event-shape test pins it). */
    val ALLOWED_KEYS: Set<String> = setOf(
        "parser_run_schema", "platform", "app_version", "page", "layout", "outcome", "source",
        "check", "kind", "reason", "rows_bucket", "native_rows_bucket", "school_id",
        "lectio_version", "sample_rate", "\$geoip_disable",
    )

    private val CODE_RE = Regex("^[a-z0-9][a-z0-9_]{0,39}$")
    private val LAYOUT_RE = Regex("^[a-z0-9][a-z0-9:_-]{0,39}$")
    private val REASON_RE = Regex("^[a-z0-9][a-z0-9:_-]{0,79}$")
    private val SCHOOL_RE = Regex("^\\d{1,6}$")
    private val VERSION_RE = Regex("^\\d{1,3}\\.\\d{1,4}(\\.\\d{1,5})?$")
    private val APP_VERSION_RE = Regex("^[0-9A-Za-z.+_-]{1,32}$")

    /** Coarse row-count bucket: exact counts aren't needed and leak less. */
    fun rowsBucket(rows: Int?): String = when {
        rows == null || rows < 0 -> "unknown"
        rows == 0 -> "0"
        rows == 1 -> "1"
        rows <= 4 -> "2-4"
        rows <= 9 -> "5-9"
        rows <= 24 -> "10-24"
        rows <= 49 -> "25-49"
        rows <= 99 -> "50-99"
        else -> "100+"
    }

    private fun code(value: String?): String? = value?.takeIf { CODE_RE.matches(it) }
    private fun layout(value: String?): String? = value?.takeIf { LAYOUT_RE.matches(it) }
    private fun reason(value: String?): String? = value?.takeIf { REASON_RE.matches(it) }

    /**
     * Event properties for [verdict]. Values that fail their strict format are
     * dropped (never sent garbled). PostHog's Android SDK takes no null values,
     * so absent fields are left out; HogQL reads them as null either way.
     */
    fun properties(
        verdict: ParserRunVerdict,
        appVersion: String,
        schoolId: Int?,
        sampleRate: Double,
    ): Map<String, Any> = buildMap {
        put("parser_run_schema", SCHEMA)
        put("platform", PLATFORM)
        appVersion.takeIf { APP_VERSION_RE.matches(it) }?.let { put("app_version", it) }
        put("page", verdict.page.wire)
        layout(verdict.layout.wire)?.let { put("layout", it) }
        put("outcome", verdict.outcome.wire)
        verdict.source?.let { put("source", it.wire) }
        code(verdict.check)?.let { put("check", it) }
        code(verdict.kind)?.let { put("kind", it) }
        reason(verdict.reason)?.let { put("reason", it) }
        put("rows_bucket", rowsBucket(verdict.rows))
        put("native_rows_bucket", rowsBucket(verdict.nativeRows))
        schoolId?.toString()?.takeIf { SCHOOL_RE.matches(it) }?.let { put("school_id", it) }
        verdict.lectioVersion?.takeIf { VERSION_RE.matches(it) }?.let { put("lectio_version", it) }
        put("sample_rate", sampleRate)
        put("\$geoip_disable", true)
    }
}

/** Minimal storage for sampling/dedupe state (SharedPreferences in the app, a map in tests). */
interface RadarStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
}

/**
 * Which runs are sent: `ok` runs at [ParserRunEvent.OK_SAMPLE_RATE], chosen
 * deterministically per student × page × day (so a student's day is either in
 * or out); every run at most once per student × page × layout × outcome ×
 * reason × day, so a refresh loop can't flood. The dedupe memory holds the
 * last [MAX_KEYS] keys of the current day. Mirrors the extension's
 * `decideParserRun`.
 */
class ParserRunSampler(private val store: RadarStore) {

    /** Returns the sample rate to report, or null when the run is not sent. */
    @Synchronized
    fun decide(verdict: ParserRunVerdict, scope: String, day: String): Double? {
        val rate = if (verdict.isOk) ParserRunEvent.OK_SAMPLE_RATE else 1.0
        if (verdict.isOk && sampleFraction("$day:$scope:${verdict.page.wire}") >= rate) return null
        // Per student: a shared phone must not hide the second student's break.
        // Local storage only; [scope] is never sent.
        val key = listOf(scope, verdict.page.wire, verdict.layout.wire, verdict.outcome.wire, verdict.reason.orEmpty())
            .joinToString("|")
        val sent = readSent(day)
        if (key in sent) return null
        val next = (sent + key).takeLast(MAX_KEYS)
        return try {
            store.putString(STORE_KEY, "$day\n" + next.joinToString("\n"))
            rate
        } catch (e: Exception) {
            // Without storage we can't dedupe; skip rather than risk a flood.
            null
        }
    }

    private fun readSent(day: String): List<String> = try {
        val lines = store.getString(STORE_KEY)?.split('\n').orEmpty()
        if (lines.firstOrNull() == day) lines.drop(1).filter { it.isNotEmpty() } else emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    companion object {
        const val STORE_KEY = "parser_run_sent_v1"
        private const val MAX_KEYS = 200

        /** Stable fraction in [0, 1) from a key (first 4 bytes of SHA-256). */
        fun sampleFraction(key: String): Double {
            val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            val value = ((digest[0].toLong() and 0xff) shl 24) or
                ((digest[1].toLong() and 0xff) shl 16) or
                ((digest[2].toLong() and 0xff) shl 8) or
                (digest[3].toLong() and 0xff)
            return value.toDouble() / 4_294_967_296.0
        }
    }
}
