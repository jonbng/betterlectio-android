package dk.betterlectio.android.core.remoteconfig

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteFallbackReporterTest {

    private val rule = RemoteRule(
        id = "42",
        key = "fravaer",
        mode = RemoteMode.NATIVE,
        minVersion = null,
        maxVersion = null,
        expiresAtMs = null,
        schoolIds = emptySet(),
        message = "Elev Navnesen: fravær vises i Lectio",
    )
    private val decision = RemotePageDecision.Fallback("fravaer", rule, "subnav/fravaerelev.aspx?elevid=123")

    private class RecordingSink : RemoteFallbackSink {
        val events = mutableListOf<Pair<String, Map<String, Any>>>()
        override fun capture(event: String, properties: Map<String, Any>) {
            events += event to properties
        }
    }

    @Test
    fun sendsPageFallbackWithSourceRemoteRuleIdAndRev() {
        val sink = RecordingSink()
        RemoteFallbackReporter(sink).report(decision, rcRev = "r7", rcAgeBucket = "lt15m", schoolId = 94)
        val (event, props) = sink.events.single()
        assertEquals("page_fallback", event)
        assertEquals(
            mapOf(
                "page" to "fravaer",
                "source" to "remote",
                "reason" to "remote:fravaer",
                "platform" to "android",
                "rc_age_bucket" to "lt15m",
                "rule_id" to "42",
                "rc_rev" to "r7",
                "school_id" to 94,
                "\$geoip_disable" to true,
            ),
            props,
        )
    }

    @Test
    fun neverSendsFreeTextPathsOrStudentIds() {
        val props = RemoteFallbackReporter.properties(decision, "r7", "lt1h", 94)
        val values = props.values.joinToString(" ") { it.toString() }
        assertFalse("message text leaked", values.contains("Navnesen"))
        assertFalse("lectio path leaked", values.contains("elevid"))
        assertFalse(values.contains("123"))
    }

    @Test
    fun optionalFieldsAreOmittedNotNull() {
        val props = RemoteFallbackReporter.properties(
            decision.copy(rule = rule.copy(id = null)),
            rcRev = null,
            rcAgeBucket = "none",
            schoolId = null,
        )
        assertFalse(props.containsKey("rule_id"))
        assertFalse(props.containsKey("rc_rev"))
        assertFalse(props.containsKey("school_id"))
        assertTrue(props.values.none { it == "null" })
    }

    @Test
    fun oncePerProcessPerPageRuleAndRev() {
        val sink = RecordingSink()
        val reporter = RemoteFallbackReporter(sink)
        assertTrue(reporter.report(decision, "r7", "lt15m", 94))
        assertFalse(reporter.report(decision, "r7", "lt1h", 94))
        assertTrue(reporter.report(decision, "r8", "lt15m", 94))
        assertTrue(reporter.report(decision.copy(pageKey = "skema"), "r8", "lt15m", 94))
        assertEquals(3, sink.events.size)
    }

    @Test
    fun aThrowingSinkNeverBreaksTheFallback() {
        val reporter = RemoteFallbackReporter { _, _ -> throw IllegalStateException("posthog down") }
        assertTrue(reporter.report(decision, "r7", "lt15m", 94))
    }
}
