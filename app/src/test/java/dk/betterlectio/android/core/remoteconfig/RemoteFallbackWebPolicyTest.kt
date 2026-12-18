package dk.betterlectio.android.core.remoteconfig

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

class RemoteFallbackWebPolicyTest {

    @Test
    fun startUrlStaysInsideTheStudentsSchool() {
        assertEquals(
            "https://www.lectio.dk/lectio/94/subnav/fravaerelev.aspx?elevid=1",
            RemoteFallbackWebPolicy.startUrl(94, "subnav/fravaerelev.aspx?elevid=1"),
        )
        assertEquals("https://www.lectio.dk/lectio/94/OpgaverElev.aspx", RemoteFallbackWebPolicy.startUrl(94, "/OpgaverElev.aspx"))
        assertNull(RemoteFallbackWebPolicy.startUrl(0, "OpgaverElev.aspx"))
        assertNull(RemoteFallbackWebPolicy.startUrl(-1, "OpgaverElev.aspx"))
        assertNull(RemoteFallbackWebPolicy.startUrl(94, ""))
        assertNull(RemoteFallbackWebPolicy.startUrl(94, "../95/forside.aspx"))
        assertNull(RemoteFallbackWebPolicy.startUrl(94, "https://evil.example/"))
    }

    @Test
    fun allowedStartUrls() {
        assertTrue(RemoteFallbackWebPolicy.isAllowedStartUrl("https://www.lectio.dk/lectio/94/forside.aspx", 94))
        assertTrue(RemoteFallbackWebPolicy.isAllowedStartUrl("https://lectio.dk/lectio/94/forside.aspx", 94))
        assertFalse(RemoteFallbackWebPolicy.isAllowedStartUrl("http://www.lectio.dk/lectio/94/forside.aspx", 94))
        assertFalse(RemoteFallbackWebPolicy.isAllowedStartUrl("https://www.lectio.dk/lectio/95/forside.aspx", 94))
        assertFalse(RemoteFallbackWebPolicy.isAllowedStartUrl("https://www.lectio.dk/lectio/940/forside.aspx", 94))
        assertFalse(RemoteFallbackWebPolicy.isAllowedStartUrl("https://lectio.dk.evil.example/lectio/94/x", 94))
        assertFalse(RemoteFallbackWebPolicy.isAllowedStartUrl("not a url", 94))
    }

    @Test
    fun onlySafeMethodsLeaveTheWebView() {
        assertTrue(RemoteFallbackWebPolicy.allowsMethod("GET"))
        assertTrue(RemoteFallbackWebPolicy.allowsMethod("get"))
        assertTrue(RemoteFallbackWebPolicy.allowsMethod("HEAD"))
        assertTrue(RemoteFallbackWebPolicy.allowsMethod(null))
        for (m in listOf("POST", "post", "PUT", "PATCH", "DELETE", "OPTIONS")) {
            assertFalse(m, RemoteFallbackWebPolicy.allowsMethod(m))
        }
    }

    // ── Strings (own resource file, so the shared parity test does not see it) ──

    @Test
    fun fallbackStringsExistInDanishAndEnglish() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "app/src/main/res").isDirectory }
        val da = names(File(root, "app/src/main/res/values/strings_remoteconfig.xml"))
        val en = names(File(root, "app/src/main/res/values-en/strings_remoteconfig.xml"))
        assertEquals(da.keys, en.keys)
        assertTrue(da.keys.containsAll(listOf("remote_fallback_open", "remote_fallback_title", "remote_fallback_body")))
        assertEquals("Åbn i Lectio", da["remote_fallback_open"])
        assertTrue((da.values + en.values).none { it.isBlank() || it.contains('%') })
    }

    private fun names(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        return (0 until nodes.length).associate {
            val el = nodes.item(it) as Element
            el.getAttribute("name") to el.textContent
        }
    }
}
