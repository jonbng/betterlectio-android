package dk.betterlectio.android.feature.calendarfeed

import dk.betterlectio.android.core.lectio.session.InMemoryCredentialStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class CalendarFeedTest {
    private val token = "ab12".repeat(16)

    // ── Links ──────────────────────────────────────────────────────────

    @Test
    fun builds_https_webcal_and_google_links() {
        val links = CalendarFeedLinks.build("https://example.supabase.co/", token)!!
        assertEquals("https://example.supabase.co/functions/v1/calendar-feed/$token.ics", links.https)
        assertEquals("webcal://example.supabase.co/functions/v1/calendar-feed/$token.ics", links.webcal)
        assertEquals(
            "https://calendar.google.com/calendar/render?cid=" +
                "webcal%3A%2F%2Fexample.supabase.co%2Ffunctions%2Fv1%2Fcalendar-feed%2F$token.ics",
            links.google,
        )
    }

    @Test
    fun rejects_malformed_tokens_and_urls() {
        assertNull(CalendarFeedLinks.build("https://x.supabase.co", "short"))
        assertNull(CalendarFeedLinks.build("https://x.supabase.co", token.uppercase()))
        assertNull(CalendarFeedLinks.build("https://x.supabase.co", token.dropLast(1) + "/"))
        assertNull(CalendarFeedLinks.build("https://x.supabase.co", token + "0"))
        assertNull(CalendarFeedLinks.build("", token))
        assertTrue(CalendarFeedLinks.isValidToken(token))
    }

    // ── Token storage ──────────────────────────────────────────────────

    @Test
    fun token_store_round_trips_per_school_and_student() {
        val secrets = InMemoryCredentialStore()
        val store = CalendarFeedTokenStore(secrets)
        val savedAt = Instant.ofEpochSecond(1_800_000_000)
        assertTrue(store.save(94, "123", token, savedAt))

        assertEquals(CalendarFeedTokenStore.Entry(token, savedAt), store.load(94, "123"))
        assertNull(store.load(95, "123"))
        assertNull(store.load(94, "124"))
        assertEquals("$token:1800000000", secrets.loadSecret("calendar_feed_94_123"))

        store.delete(94, "123")
        assertNull(store.load(94, "123"))
    }

    @Test
    fun token_store_refuses_invalid_tokens_and_ignores_corrupt_entries() {
        val secrets = InMemoryCredentialStore()
        val store = CalendarFeedTokenStore(secrets)
        assertFalse(store.save(1, "2", "not-a-token"))
        assertNull(secrets.loadSecret(CalendarFeedTokenStore.key(1, "2")))

        secrets.saveSecret(CalendarFeedTokenStore.key(1, "2"), "garbage:123")
        assertNull(store.load(1, "2"))
    }

    @Test
    fun logout_clears_the_stored_token() {
        val secrets = InMemoryCredentialStore()
        val store = CalendarFeedTokenStore(secrets)
        store.save(94, "123", token)
        secrets.clearAll()
        assertNull(store.load(94, "123"))
    }

    @Test
    fun stored_token_is_stale_after_rotation_elsewhere() {
        val savedAt = Instant.ofEpochSecond(1_800_000_000)
        val entry = CalendarFeedTokenStore.Entry(token, savedAt)
        assertTrue(CalendarFeedTokenStore.isCurrent(entry, null))
        assertTrue(CalendarFeedTokenStore.isCurrent(entry, savedAt.minusSeconds(3600)))
        assertTrue(CalendarFeedTokenStore.isCurrent(entry, savedAt.plusSeconds(5)))
        assertFalse(CalendarFeedTokenStore.isCurrent(entry, savedAt.plusSeconds(3600)))
    }

    @Test
    fun parses_status_timestamps_and_classifies_missing_rpc() {
        assertNotNull(CalendarFeedStatus.parseTimestamp("2026-12-12T17:00:00.123456+00:00"))
        assertNull(CalendarFeedStatus.parseTimestamp("nope"))
        assertNull(CalendarFeedStatus.parseTimestamp(null))
        assertEquals(
            CalendarFeedException.Reason.UNAVAILABLE,
            SupabaseCalendarFeedService.classify(Exception("Could not find the function public.get_calendar_feed_status")),
        )
        assertEquals(
            CalendarFeedException.Reason.FAILED,
            SupabaseCalendarFeedService.classify(Exception("Unauthorized")),
        )
    }

    // ── School-year guard ──────────────────────────────────────────────

    private fun menu(selected: String, disabled: Boolean = false): String {
        val options = listOf("2026" to "2026/27", "2025" to "2025/26").joinToString("") { (value, label) ->
            val sel = if (value == selected) "selected=\"selected\" " else ""
            "<option ${sel}value=\"$value\">$label</option>"
        }
        val dis = if (disabled) " disabled=\"disabled\"" else ""
        return "<select name=\"s\$m\$ChooseTerm\$term\" id=\"s_m_ChooseTerm_term\" class=\"yearselect\"$dis>$options</select>"
    }

    @Test
    fun detects_other_school_year() {
        val today = LocalDate.of(2026, 12, 13)
        assertEquals(SchoolYearGuard.Status.Current, SchoolYearGuard.status(menu("2026"), today))
        assertEquals(SchoolYearGuard.Status.Other(2025, 2026), SchoolYearGuard.status(menu("2025"), today))
        assertEquals(SchoolYearGuard.Status.Unknown, SchoolYearGuard.status(menu("2025", disabled = true), today))
        assertEquals(SchoolYearGuard.Status.Unknown, SchoolYearGuard.status("<html></html>", today))
    }

    @Test
    fun school_year_rollover_uses_newest_offered_year() {
        val august = LocalDate.of(2027, 8, 10)
        assertEquals(SchoolYearGuard.Status.Current, SchoolYearGuard.status(menu("2026"), august))
        assertEquals(2026, SchoolYearGuard.schoolYearFor(LocalDate.of(2027, 7, 31)))
        assertEquals(2027, SchoolYearGuard.schoolYearFor(august))
    }

    @Test
    fun week_check_requires_a_column_in_the_requested_week() {
        val html = """<table class="s2skema"><tr><td data-date="2026-12-14"></td><td data-date="2026-12-15"></td></tr></table>"""
        assertTrue(SchoolYearGuard.htmlShowsWeek(html, 2026, 51))
        assertFalse(SchoolYearGuard.htmlShowsWeek(html, 2026, 52))
        assertFalse(SchoolYearGuard.htmlShowsWeek("<table></table>", 2026, 51))

        val today = LocalDate.of(2026, 12, 13)
        assertTrue(SchoolYearGuard.isSafeToSync(menu("2026") + html, 2026, 51, today))
        assertFalse(SchoolYearGuard.isSafeToSync(menu("2025") + html, 2026, 51, today))
    }
}
