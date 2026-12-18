package dk.betterlectio.android.core.remoteconfig

import com.posthog.PostHog
import dk.betterlectio.android.BuildConfig
import dk.betterlectio.android.core.model.Student

/** What the page host should render. */
sealed interface RemotePageDecision {
    /** Render the screen exactly as without the kill switch. */
    data object Content : RemotePageDecision

    /** Replace the screen with the "Åbn i Lectio" fallback. */
    data class Fallback(val pageKey: String, val rule: RemoteRule, val lectioPath: String?) : RemotePageDecision
}

object RemotePageGate {
    /**
     * Pure decision for one page. No key, no student or a demo student always renders [Content]:
     * the demo shows bundled data, not a parsed Lectio page.
     */
    fun decide(killSwitch: RemoteKillSwitch, pageKey: String?, student: Student?): RemotePageDecision {
        if (pageKey == null || student == null || student.isDemo) return RemotePageDecision.Content
        val rule = killSwitch.nativeRuleFor(pageKey, student.gymId.takeIf { it > 0 })
            ?: return RemotePageDecision.Content
        return RemotePageDecision.Fallback(
            pageKey = pageKey,
            rule = rule,
            lectioPath = RemotePageKeys.lectioPath(pageKey, student.studentId),
        )
    }
}

/** `page_fallback{source:'remote'}` sink; swappable in tests. */
fun interface RemoteFallbackSink {
    fun capture(event: String, properties: Map<String, Any>)
}

/**
 * Sends `page_fallback` once per process per page + rule (the extension sends once per tab
 * session per page/source/reason). Properties are ids and buckets only: no message text,
 * names, URLs or query strings.
 */
class RemoteFallbackReporter(
    private val sink: RemoteFallbackSink = RemoteFallbackSink { event, properties ->
        if (!BuildConfig.ADMIN_BUILD) PostHog.capture(event = event, properties = properties)
    },
) {
    private val sent = HashSet<String>()

    fun report(decision: RemotePageDecision.Fallback, rcRev: String?, rcAgeBucket: String, schoolId: Int?): Boolean {
        val dedupeKey = "${decision.pageKey}|${decision.rule.id ?: decision.rule.key}|${rcRev.orEmpty()}"
        synchronized(sent) {
            if (!sent.add(dedupeKey)) return false
        }
        runCatching {
            sink.capture(EVENT, properties(decision, rcRev, rcAgeBucket, schoolId))
        }
        return true
    }

    companion object {
        const val EVENT = "page_fallback"

        fun properties(
            decision: RemotePageDecision.Fallback,
            rcRev: String?,
            rcAgeBucket: String,
            schoolId: Int?,
        ): Map<String, Any> = buildMap {
            put("page", decision.pageKey)
            put("source", "remote")
            put("reason", "remote:${decision.rule.key}")
            put("platform", RemoteConfigParser.PLATFORM)
            put("rc_age_bucket", rcAgeBucket)
            decision.rule.id?.let { put("rule_id", it) }
            rcRev?.let { put("rc_rev", it) }
            schoolId?.takeIf { it > 0 }?.let { put("school_id", it) }
            put("\$geoip_disable", true)
        }
    }
}
