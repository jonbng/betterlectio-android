package dk.betterlectio.android.core.lectio.cookie

import dk.betterlectio.android.core.lectio.model.LectioCredentials
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LectioCookieJarTest {

    private val base = LectioCredentials(
        autologinkey = "OLD_AUTO",
        sessionId = "OLD_SESSION",
        additionalCookies = mapOf("isloggedin3" to "Y", "keep" to "1"),
    )

    @Test
    fun empty_primary_set_cookie_is_ignored() {
        val updated = LectioCookieJar.mergeSetCookies(
            base,
            listOf(
                "autologinkeyV2=; path=/",
                "ASP.NET_SessionId=; path=/",
            ),
            responseHost = "www.lectio.dk",
        )
        // Nothing should change (seeded equality) — empty primaries ignored
        assertNull(updated)
    }

    @Test
    fun non_empty_primaries_rotate() {
        val updated = LectioCookieJar.mergeSetCookies(
            base,
            listOf(
                "autologinkeyV2=NEW_AUTO; path=/; domain=.lectio.dk",
                "ASP.NET_SessionId=NEW_SESSION; path=/",
            ),
            responseHost = "www.lectio.dk",
        )
        assertNotNull(updated)
        assertEquals("NEW_AUTO", updated!!.autologinkey)
        assertEquals("NEW_SESSION", updated.sessionId)
    }

    @Test
    fun empty_non_primary_deletes_key() {
        val updated = LectioCookieJar.mergeSetCookies(
            base,
            listOf("keep=; path=/"),
            responseHost = "www.lectio.dk",
        )
        assertNotNull(updated)
        assertEquals(false, updated!!.additionalCookies.containsKey("keep"))
        assertEquals("Y", updated.additionalCookies["isloggedin3"])
    }

    @Test
    fun ignores_non_lectio_host_cookies() {
        val updated = LectioCookieJar.mergeSetCookies(
            base,
            listOf("autologinkeyV2=HACKED; path=/; domain=broker.unilogin.dk"),
            responseHost = "broker.unilogin.dk",
        )
        assertNull(updated)
    }

    // --- expired cookies + specificity -------------------------------------------------------

    private val now = java.time.Instant.parse("2026-12-18T12:00:00Z")

    @Test
    fun max_age_zero_is_not_stored_and_is_reported_as_deletion() {
        val result = LectioCookieJar.merge(
            base,
            listOf("keep=GONE; Max-Age=0; path=/"),
            responseHost = "www.lectio.dk",
            now = now,
        )
        assertEquals(listOf("keep"), result.deletions)
        assertNotNull(result.updated)
        assertFalse(result.updated!!.additionalCookies.containsKey("keep"))
    }

    @Test
    fun past_expires_never_stores_a_stale_autologin_key() {
        val result = LectioCookieJar.merge(
            base,
            listOf("autologinkeyV2=CONSUMED_KEY; expires=Mon, 01-Jan-1900 00:00:00 GMT; path=/"),
            responseHost = "www.lectio.dk",
            now = now,
        )
        assertEquals(listOf("autologinkeyV2"), result.deletions)
        assertNull("stored key untouched", result.updated)
    }

    @Test
    fun rotated_autologin_key_is_stored_even_when_the_device_clock_is_far_ahead() {
        // Server time 2026-11-18, key lifetime 7 days, phone clock 30 days ahead.
        val result = LectioCookieJar.merge(
            base,
            listOf(
                "autologinkeyV2=NEW_AUTO; expires=Wed, 25-Nov-2026 12:00:00 GMT; path=/; secure; HttpOnly",
                "ASP.NET_SessionId=NEW_SESSION; expires=Wed, 25-Nov-2026 12:00:00 GMT; path=/",
            ),
            responseHost = "www.lectio.dk",
            now = now,
        )
        assertTrue("a freshly issued primary is not a deletion", result.deletions.isEmpty())
        assertEquals("NEW_AUTO", result.updated?.autologinkey)
        assertEquals("NEW_SESSION", result.updated?.sessionId)
    }

    @Test
    fun delete_sentinels_on_a_non_empty_autologin_still_keep_the_stored_key() {
        val sentinels = listOf(
            "autologinkeyV2=X; expires=Mon, 01-Jan-1900 00:00:00 GMT; path=/",
            "autologinkeyV2=X; Expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/",
            "autologinkeyV2=X; Max-Age=0; path=/",
            "autologinkeyV2=X; max-age=-1; expires=Fri, 01-Jan-2100 00:00:00 GMT; path=/",
            "autologinkeyV2=X; expires=Mon, 01-Dec-2025 00:00:00 GMT; path=/", // > 1 year back
        )
        for (header in sentinels) {
            val result = LectioCookieJar.merge(base, listOf(header), "www.lectio.dk", now)
            assertEquals(header, listOf("autologinkeyV2"), result.deletions)
            assertNull(header, result.updated)
        }
    }

    @Test
    fun expired_new_non_primary_cookie_is_not_added() {
        val result = LectioCookieJar.merge(
            base,
            listOf("tracking=1; expires=Thu, 01 Jan 1970 00:00:00 GMT"),
            responseHost = "www.lectio.dk",
            now = now,
        )
        assertNull(result.updated)
        assertEquals(listOf("tracking"), result.deletions)
    }

    @Test
    fun empty_autologin_is_still_visible_to_revocation_detection_with_any_attributes() {
        val variants = listOf(
            listOf("autologinkeyV2=; path=/"),
            listOf("autologinkeyV2=; expires=Mon, 01-Jan-1900 00:00:00 GMT; path=/"),
            listOf("autologinkeyV2=; Max-Age=0; path=/; secure; HttpOnly"),
            listOf("autologinkeyV2=NEW; path=/lectio/", "autologinkeyV2=; path=/"),
        )
        for (headers in variants) {
            assertTrue(headers.toString(), LectioCookieJar.containsAutologinRevocation(headers, "www.lectio.dk"))
            // ...and the stored key is never wiped by the empty value.
            val merged = LectioCookieJar.mergeSetCookies(base, headers, "www.lectio.dk")
            assertNotEquals("", merged?.autologinkey ?: base.autologinkey)
        }
        assertFalse(
            LectioCookieJar.containsAutologinRevocation(listOf("autologinkeyV2=NEW; path=/"), "www.lectio.dk"),
        )
    }

    @Test
    fun most_specific_path_wins_when_lectio_repeats_a_name() {
        val updated = LectioCookieJar.mergeSetCookies(
            base,
            listOf(
                "ASP.NET_SessionId=SCHOOL_SESSION; path=/lectio/94/",
                "ASP.NET_SessionId=ROOT_SESSION; path=/",
            ),
            responseHost = "www.lectio.dk",
        )
        assertEquals("SCHOOL_SESSION", updated!!.sessionId)
    }

    @Test
    fun host_only_cookie_wins_over_apex_domain_cookie() {
        val updated = LectioCookieJar.mergeSetCookies(
            base,
            listOf(
                "autologinkeyV2=HOST_KEY; path=/",
                "autologinkeyV2=APEX_KEY; domain=.lectio.dk; path=/",
            ),
            responseHost = "www.lectio.dk",
        )
        assertEquals("HOST_KEY", updated!!.autologinkey)
    }

    @Test
    fun foreign_domain_attribute_is_never_merged() {
        val updated = LectioCookieJar.mergeSetCookies(
            base,
            listOf("autologinkeyV2=EVIL; domain=example.com; path=/"),
            responseHost = "www.lectio.dk",
        )
        assertNull(updated)
    }
}
