package dk.betterlectio.android.core.lectio.cookie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SetCookieParserTest {

    private val now = Instant.parse("2026-12-18T12:00:00Z")
    private val host = "www.lectio.dk"

    @Test
    fun max_age_zero_and_negative_are_deletions_not_stored() {
        val batch = SetCookieParser.parseBatch(
            listOf(
                "LastLoginUserName=; Max-Age=0; path=/",
                "lectiogsc=abc; max-age=-1; path=/",
                "keep=1; Max-Age=3600; path=/",
            ),
            host,
            now,
        )
        assertEquals(listOf("keep"), batch.cookies.map { it.name })
        assertEquals(listOf("LastLoginUserName", "lectiogsc"), batch.deletions)
    }

    @Test
    fun past_expires_is_a_deletion_in_every_date_style_lectio_and_aspnet_use() {
        val batch = SetCookieParser.parseBatch(
            listOf(
                "a=1; expires=Mon, 01-Jan-1900 00:00:00 GMT; path=/",
                "b=2; Expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/",
                "c=3; expires=Wednesday, 09-Nov-99 23:12:40 GMT; path=/",
                "d=4; expires=Fri, 18-Dec-2026 11:59:59 GMT",
                "future=5; expires=Fri, 01-Jan-2027 00:00:00 GMT; path=/",
                "session=6; path=/",
            ),
            host,
            now,
        )
        assertEquals(listOf("future", "session"), batch.cookies.map { it.name })
        assertEquals(listOf("a", "b", "c", "d"), batch.deletions)
    }

    @Test
    fun max_age_wins_over_expires_and_garbage_dates_are_ignored() {
        val parsed = SetCookieParser.parse(
            listOf(
                "alive=1; Max-Age=60; expires=Mon, 01-Jan-1900 00:00:00 GMT",
                "dead=1; Max-Age=0; expires=Fri, 01-Jan-2100 00:00:00 GMT",
                "weird=1; expires=not a date; max-age=soon",
            ),
            host,
            now,
        )
        assertEquals(listOf(false, true, false), parsed.map { it.expired })
    }

    @Test
    fun non_empty_primary_with_skewed_past_expires_is_stored_not_deleted() {
        // Device clock 30 days ahead of a server that issued a 7-day key.
        val batch = SetCookieParser.parseBatch(
            listOf(
                "autologinkeyV2=NEW; expires=Wed, 25-Nov-2026 12:00:00 GMT; path=/",
                "ASP.NET_SessionId=S; expires=Wed, 25-Nov-2026 12:00:00 GMT; path=/",
                "other=1; expires=Wed, 25-Nov-2026 12:00:00 GMT; path=/",
            ),
            host,
            now,
        )
        assertEquals(listOf("autologinkeyV2", "ASP.NET_SessionId"), batch.cookies.map { it.name })
        assertEquals("NEW", batch.cookies.first().value)
        assertEquals("non-primaries keep the plain rule", listOf("other"), batch.deletions)
    }

    @Test
    fun non_empty_primary_delete_sentinels_are_still_deletions() {
        val batch = SetCookieParser.parseBatch(
            listOf(
                "autologinkeyV2=X; expires=Mon, 01-Jan-1900 00:00:00 GMT; path=/",
                "ASP.NET_SessionId=Y; Max-Age=0; path=/",
            ),
            host,
            now,
        )
        assertTrue(batch.cookies.isEmpty())
        assertEquals(listOf("autologinkeyV2", "ASP.NET_SessionId"), batch.deletions)
    }

    @Test
    fun raw_parse_still_reports_expired_cookies_so_revocation_stays_visible() {
        val parsed = SetCookieParser.parse(
            listOf("autologinkeyV2=; expires=Mon, 01-Jan-1900 00:00:00 GMT; path=/"),
            host,
            now,
        )
        assertEquals(1, parsed.size)
        assertEquals("autologinkeyV2", parsed.single().name)
        assertEquals("", parsed.single().value)
        assertTrue(parsed.single().expired)
    }

    @Test
    fun longest_path_wins_for_a_repeated_name() {
        val batch = SetCookieParser.parseBatch(
            listOf(
                "lectiogsc=SCHOOL; path=/lectio/94/",
                "lectiogsc=ROOT; path=/",
                "lectiogsc=LECTIO; path=/lectio/",
            ),
            host,
            now,
        )
        assertEquals("SCHOOL", batch.cookies.single().value)
        assertEquals("/lectio/94/", batch.cookies.single().path)
    }

    @Test
    fun host_only_and_longer_domain_beat_the_apex_domain() {
        val hostOnly = SetCookieParser.parseBatch(
            listOf("x=HOST; path=/", "x=APEX; domain=.lectio.dk; path=/"),
            host,
            now,
        ).cookies.single()
        assertEquals("HOST", hostOnly.value)
        assertTrue(hostOnly.hostOnly)

        val www = SetCookieParser.parseBatch(
            listOf("x=WWW; domain=www.lectio.dk; path=/", "x=APEX; domain=lectio.dk; path=/"),
            host,
            now,
        ).cookies.single()
        assertEquals("WWW", www.value)
        assertEquals("www.lectio.dk", www.domain)
    }

    @Test
    fun same_slot_last_header_wins_even_when_it_deletes() {
        val replaced = SetCookieParser.parseBatch(
            listOf("x=OLD; path=/", "x=NEW; path=/"),
            host,
            now,
        )
        assertEquals("NEW", replaced.cookies.single().value)

        val deleted = SetCookieParser.parseBatch(
            listOf("x=OLD; path=/", "x=; Max-Age=0; path=/"),
            host,
            now,
        )
        assertTrue(deleted.cookies.isEmpty())
        assertEquals(listOf("x"), deleted.deletions)
    }

    @Test
    fun deleting_one_path_keeps_a_live_cookie_on_another_path() {
        val batch = SetCookieParser.parseBatch(
            listOf("x=; Max-Age=0; path=/lectio/94/", "x=ROOT; path=/"),
            host,
            now,
        )
        assertEquals("ROOT", batch.cookies.single().value)
        assertTrue("a surviving value is not a deletion", batch.deletions.isEmpty())
    }

    @Test
    fun attributes_parse_case_insensitively_and_default_domain_to_response_host() {
        val cookie = SetCookieParser.parse(
            listOf("ASP.NET_SessionId=S; PATH=/lectio/; HttpOnly; SameSite=Lax"),
            host,
            now,
        ).single()
        assertEquals("www.lectio.dk", cookie.domain)
        assertEquals("/lectio/", cookie.path)
        assertTrue(cookie.hostOnly)
        assertFalse(cookie.expired)
    }

    @Test
    fun unparseable_dates_return_null() {
        assertNull(SetCookieParser.parseCookieDate("tomorrow"))
        assertEquals(
            Instant.parse("1999-11-09T23:12:40Z"),
            SetCookieParser.parseCookieDate("Wednesday, 09-Nov-99 23:12:40 GMT"),
        )
    }
}
