package dk.betterlectio.android.feature.homework

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Feedback b853249d: part of the homework written under the book icon was missing. */
class HomeworkContentCellTest {

    private fun cell(inner: String) = Jsoup.parse("<table><tr><td>$inner</td></tr></table>").selectFirst("td")!!

    @Test
    fun formatted_and_wrapped_homework_text_is_kept() {
        val (note, tasks) = HomeworkParser.parseContentCell(
            cell(
                """
                Husk computer<br>
                <img src="/lectio/img/doc-homework.auto">Grundbog: <b>kapitel 4</b> side 30-41<br>og lav opgave 2
                <div class="ls-homework-note">Fokus på figur 4.2</div>
                <br><img src="/lectio/img/doc-homework.auto"><span>Novelle</span> af H.C. Andersen
                """.trimIndent(),
            ),
            "7",
        )
        assertEquals("Husk computer", note)
        assertEquals(
            listOf(
                "Grundbog: kapitel 4 side 30-41 og lav opgave 2 (Fokus på figur 4.2)",
                "Novelle af H.C. Andersen",
            ),
            tasks.map { it.text },
        )
    }

    @Test
    fun real_lektieoversigt_matches_golden_items() {
        val load = { p: String -> javaClass.classLoader!!.getResourceAsStream("test-corpus/$p")!!.bufferedReader().readText() }
        for (name in listOf("24.092-real", "24.031-real")) {
            val html = load("fixtures/lektier/$name.html")
            val golden = Json.parseToJsonElement(load("goldens/lektier/$name.json")).jsonObject["model"]!!.jsonArray
            val parsed = HomeworkParser.parse(html, reference = LocalDate.of(2026, 12, 12)).associateBy { it.id }
            var compared = 0
            for (row in golden) {
                val o = row.jsonObject
                val item = parsed[o["id"]!!.jsonPrimitive.content] ?: continue
                val expected = o["items"]!!.jsonArray.map { it.jsonObject }
                assertEquals("$name ${item.id} task count", expected.size, item.tasks.size)
                expected.zip(item.tasks).forEach { (e, t) ->
                    val text = e["text"]!!.jsonPrimitive.content
                    assertTrue("$name ${item.id}: '${t.text}' should start with '$text'", t.text.startsWith(text))
                    e["note"]?.jsonPrimitive?.contentOrNull?.let { n ->
                        assertTrue("$name ${item.id}: note '$n' missing in '${t.text}'", t.text.contains(n))
                    }
                }
                compared++
            }
            assertTrue("$name: compared rows", compared > 0)
        }
    }
}
