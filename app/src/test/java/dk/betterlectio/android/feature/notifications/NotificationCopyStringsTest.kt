package dk.betterlectio.android.feature.notifications

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** The notification copy as the resources render it (Danish default and English). */
class NotificationCopyStringsTest {
    private fun file(rel: String): File {
        var dir = File(System.getProperty("user.dir") ?: ".")
        repeat(4) {
            File(dir, "app/src/main/res/$rel").takeIf { it.isFile }?.let { return it }
            File(dir, "src/main/res/$rel").takeIf { it.isFile }?.let { return it }
            dir = dir.parentFile ?: return@repeat
        }
        error("missing $rel")
    }

    private fun parse(rel: String) =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file(rel)).documentElement

    private fun string(rel: String, name: String, vararg args: Any): String {
        val nodes = parse(rel).getElementsByTagName("string")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as Element
            if (el.getAttribute("name") == name) return String.format(Locale.ROOT, el.textContent, *args)
        }
        error("no string $name in $rel")
    }

    /** one/other only (Danish and English); good enough to check the copy. */
    private fun plural(rel: String, name: String, count: Int): String {
        val nodes = parse(rel).getElementsByTagName("plurals")
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as Element
            if (el.getAttribute("name") != name) continue
            val items = el.getElementsByTagName("item")
            val want = if (count == 1) "one" else "other"
            for (j in 0 until items.length) {
                val item = items.item(j) as Element
                if (item.getAttribute("quantity") == want) return String.format(Locale.ROOT, item.textContent, count)
            }
        }
        error("no plurals $name in $rel")
    }

    private val da = "values/strings.xml"
    private val en = "values-en/strings.xml"

    @Test
    fun message_copy_uses_real_plurals() {
        assertEquals("1 ny besked", plural(da, "notif_new_messages_body", 1))
        assertEquals("3 nye beskeder", plural(da, "notif_new_messages_body", 3))
        assertEquals("3 new messages", plural(en, "notif_new_messages_body", 3))
        assertEquals("Ny besked fra Jens Jensen", string(da, "notif_message_from", "Jens Jensen"))
        assertEquals("Seneste fra Jens Jensen: Emne", string(da, "notif_messages_latest", "Jens Jensen", "Emne"))
    }

    @Test
    fun grade_and_absence_copy() {
        assertEquals("Ny karakter i Matematik", string(da, "notif_grade_title", "Matematik"))
        assertEquals("Tryk for at se den", string(da, "notif_grade_body"))
        assertEquals("Nyt fravær: Dansk tir. 15/12", string(da, "notif_absence_title", "Dansk tir. 15/12"))
        assertEquals("Husk at angive en årsag", string(da, "notif_absence_body_missing_cause"))
        assertEquals("4 nye karakterer", plural(da, "notif_grade_summary_title", 4))
        assertEquals("5 nye fraværsregistreringer", plural(da, "notif_absence_summary_title", 5))
    }

    @Test
    fun centre_copy() {
        assertEquals("Tjekket for 12 min. siden", string(da, "notif_centre_checked", string(da, "notif_centre_ago_minutes", 12)))
        assertEquals("Sat på pause – Lectio er logget ud", string(da, "notif_centre_paused"))
        assertEquals("Ingen notifikationer endnu", string(da, "notif_centre_empty_title"))
        assertEquals("Markér alle som læst", string(da, "notif_centre_mark_all_read"))
    }
}
