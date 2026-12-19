package dk.betterlectio.android.core.lectio.auth

import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.URI

/**
 * Duplicate cookie names across CookieManager probes: the value that www.lectio.dk would really
 * use (www host, then longest path, then host-only at equal path, then the later probe) must win,
 * never a stale apex/root copy that happens to come later in the probe list.
 */
class WebViewCookieExtractorTest {

    /** A cookie as the WebView jar holds it. */
    private data class JarCookie(
        val name: String,
        val value: String,
        val host: String,
        /** True for `Domain=lectio.dk` (sent to every subdomain), false for host-only. */
        val domainCookie: Boolean = false,
        val path: String = "/",
    )

    /**
     * Fake `CookieManager.getCookie(url)`: every cookie that would be sent to [url], longest
     * path first, as Chromium orders them. Host and path are not part of the string.
     */
    private fun cookieManager(jar: List<JarCookie>): (String) -> String? = { url ->
        val uri = URI(url)
        val host = uri.host.lowercase()
        val path = uri.rawPath.ifEmpty { "/" }
        jar.filter { c ->
            val hostMatches = if (c.domainCookie) host == c.host || host.endsWith(".${c.host}") else host == c.host
            hostMatches && path.startsWith(c.path)
        }
            .sortedByDescending { it.path.length }
            .joinToString("; ") { "${it.name}=${it.value}" }
            .ifEmpty { null }
    }

    private fun extract(jar: List<JarCookie>, schoolId: String? = "94"): Map<String, String> {
        val getCookie = cookieManager(jar)
        val probes = AndroidWebViewCookieExtractor.cookieProbeUrls(schoolId)
            .mapNotNull { url -> getCookie(url)?.let { url to it } }
        return AndroidWebViewCookieExtractor.mergeProbeCookies(probes)
    }

    @Test
    fun school_path_cookie_beats_a_stale_root_copy_with_the_same_name() {
        val result = extract(
            listOf(
                JarCookie("autologinkeyV2", "STALE_ROOT", host = "www.lectio.dk", path = "/"),
                JarCookie("autologinkeyV2", "FRESH_SCHOOL", host = "www.lectio.dk", path = "/lectio/94/"),
                JarCookie("ASP.NET_SessionId", "SID", host = "www.lectio.dk"),
            ),
        )
        assertEquals("FRESH_SCHOOL", result["autologinkeyV2"])
        assertEquals("SID", result["ASP.NET_SessionId"])
    }

    @Test
    fun longest_path_wins_even_when_the_shorter_one_is_seen_on_later_probes() {
        // /lectio/ cookie also surfaces on the generic probes that come after the school ones.
        val result = extract(
            listOf(
                JarCookie("lectiogsc", "LECTIO_DIR", host = "www.lectio.dk", path = "/lectio/"),
                JarCookie("lectiogsc", "SCHOOL_DIR", host = "www.lectio.dk", path = "/lectio/94/"),
            ),
        )
        assertEquals("SCHOOL_DIR", result["lectiogsc"])
    }

    @Test
    fun www_host_only_cookie_beats_an_apex_domain_cookie() {
        val result = extract(
            listOf(
                // Apex domain cookie: visible on both lectio.dk and www.lectio.dk probes.
                JarCookie("autologinkeyV2", "APEX", host = "lectio.dk", domainCookie = true),
                JarCookie("autologinkeyV2", "WWW", host = "www.lectio.dk"),
            ),
        )
        assertEquals("WWW", result["autologinkeyV2"])
    }

    @Test
    fun domain_cookie_on_the_school_path_beats_a_host_only_root_cookie() {
        // Chromium sends B first (longer path) and ASP.NET reads the first occurrence, so B is
        // the key Lectio honours and rotates. Host-only must only break ties at equal path.
        val result = extract(
            listOf(
                JarCookie("autologinkeyV2", "A", host = "www.lectio.dk", path = "/"),
                JarCookie("autologinkeyV2", "B", host = "lectio.dk", domainCookie = true, path = "/lectio/94/"),
            ),
        )
        assertEquals("B", result["autologinkeyV2"])
    }

    @Test
    fun a_value_seen_on_www_beats_one_only_seen_on_the_apex_host() {
        // The apex probes come last in the list; a host-only lectio.dk cookie must not win.
        val result = extract(
            listOf(
                JarCookie("autologinkeyV2", "WWW", host = "www.lectio.dk"),
                JarCookie("autologinkeyV2", "APEX_ONLY", host = "lectio.dk"),
            ),
        )
        assertEquals("WWW", result["autologinkeyV2"])
    }

    @Test
    fun apex_only_cookie_is_still_extracted_when_www_has_none() {
        val result = extract(listOf(JarCookie("autologinkeyV2", "APEX_ONLY", host = "lectio.dk")))
        assertEquals("APEX_ONLY", result["autologinkeyV2"])
    }

    @Test
    fun equally_specific_duplicates_take_the_later_probe() {
        val result = AndroidWebViewCookieExtractor.mergeProbeCookies(
            listOf(
                "https://www.lectio.dk/lectio/94/forside.aspx" to "x=FIRST",
                "https://www.lectio.dk/lectio/95/forside.aspx" to "x=SECOND",
            ),
        )
        assertEquals("SECOND", result["x"])
    }

    @Test
    fun no_school_id_uses_the_generic_probes() {
        val result = extract(
            listOf(
                JarCookie("autologinkeyV2", "ROOT", host = "www.lectio.dk"),
                JarCookie("autologinkeyV2", "LECTIO", host = "www.lectio.dk", path = "/lectio/"),
            ),
            schoolId = null,
        )
        assertEquals("LECTIO", result["autologinkeyV2"])
    }

    @Test
    fun parse_cookie_header_keeps_repeats_in_order_and_skips_junk() {
        assertEquals(
            listOf("a" to "1", "a" to "2", "b" to "x=y", "c" to ""),
            AndroidWebViewCookieExtractor.parseCookieHeader("a=1; a=2;; =nope; b=x=y; c=; flag"),
        )
    }
}
