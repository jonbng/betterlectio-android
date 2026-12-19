package dk.betterlectio.android.core.analytics

import dk.betterlectio.android.core.radar.ParserRunEvent
import dk.betterlectio.android.core.remoteconfig.RemoteFallbackReporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * BetterLectioApp's beforeSend hook drops every event that is not on its
 * allowlist. The radar's events must be on it, or PostHog never sees a
 * parser break or a remote fallback.
 */
class RadarEventAllowlistTest {

    @Test
    fun radar_events_are_parser_run_and_page_fallback() {
        assertEquals(setOf(ParserRunEvent.EVENT, RemoteFallbackReporter.EVENT), AppAnalytics.RADAR_EVENTS)
        assertEquals("parser_run", AppAnalytics.Event.PARSER_RUN)
    }

    @Test
    fun the_before_send_allowlist_includes_the_radar_events() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).firstOrNull { it.isDirectory }
            ?: error("source root not found from ${File(".").absolutePath}")
        val app = File(root, "dk/betterlectio/android/BetterLectioApp.kt").readText()
        val allowlist = app.substringAfter("val ALLOWED_POSTHOG_EVENTS = setOf(").substringBefore("val DEDUPED_POSTHOG_EVENTS")
        assertTrue("ALLOWED_POSTHOG_EVENTS must add AppAnalytics.RADAR_EVENTS", allowlist.contains("+ AppAnalytics.RADAR_EVENTS"))
        assertTrue("beforeSend must stamp the common properties", app.contains("AppAnalytics.withCommonProperties(event.properties)"))
    }
}
