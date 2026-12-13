package dk.betterlectio.android.feature.messages

import dk.betterlectio.android.core.util.LectioDateUtils
import dk.betterlectio.android.ui.screens.messages.groupThreadsByRecency
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** Feedback 8eaa470a: messages shown out of order compared with Lectio. */
class MessageListOrderTest {

    private val saturday = LocalDate.of(2026, 12, 12)

    @Test
    fun weekday_and_time_resolve_to_the_past_week() {
        assertEquals(LocalDateTime.of(2026, 12, 10, 13, 56), LectioDateUtils.parseLectioDate("to 13:56", reference = saturday))
        assertEquals(LocalDateTime.of(2026, 12, 11, 8, 5), LectioDateUtils.parseLectioDate("fr 8:05", reference = saturday))
        assertEquals(LocalDateTime.of(2026, 12, 5, 9, 0), LectioDateUtils.parseLectioDate("lø 09:00", reference = saturday))
        assertEquals(LocalDateTime.of(2026, 12, 12, 16, 29), LectioDateUtils.parseLectioDate("16:29", reference = saturday))
    }

    @Test
    fun real_list_dates_match_golden_and_keep_lectio_order() {
        val load = { p: String -> javaClass.classLoader!!.getResourceAsStream("test-corpus/$p")!!.bufferedReader().readText() }
        val html = load("fixtures/beskeder-list/24.092-real.html")
        val golden = Json.parseToJsonElement(load("goldens/beskeder-list/24.092-real.json"))
            .jsonObject["model"]!!.jsonObject["threads"]!!.jsonArray.map { it.jsonObject }

        val threads = MessageParser.parseThreadList(html, MessageFolder.NEWEST.id, reference = saturday)
        assertEquals(golden.size, threads.size)
        golden.zip(threads).forEach { (g, t) ->
            assertEquals(g["id"]!!.jsonPrimitive.content, t.normalizedId)
            val expected = g["date"]?.jsonPrimitive?.contentOrNull
            if (expected != null) assertEquals(g["dateText"].toString(), LocalDateTime.parse(expected), t.dateChanged)
            assertNotNull("${g["dateText"]} unparsed", t.dateChanged)
        }
        // Lectio sorts by latest message date; parsed dates must agree.
        threads.zipWithNext().forEach { (a, b) -> assertTrue("${a.dateChanged} before ${b.dateChanged}", a.dateChanged!! >= b.dateChanged!!) }

        val grouped = groupThreadsByRecency(threads, today = saturday)
        assertEquals(threads.map { it.id }, grouped.flatMap { s -> s.threads.map { it.id } })
        assertEquals(listOf("today", "yesterday", "week", "earlier"), grouped.map { it.key })
    }

    @Test
    fun grouping_never_reorders_threads_with_unknown_dates() {
        fun t(id: String, date: LocalDateTime?) = MessageThread(id, id, "x", date, "-70")
        val threads = listOf(
            t("a", LocalDateTime.of(2026, 12, 12, 9, 0)),
            t("b", null),
            t("c", LocalDateTime.of(2026, 12, 1, 9, 0)),
            t("d", LocalDateTime.of(2026, 12, 11, 9, 0)), // out of order: stays in "earlier"
        )
        val grouped = groupThreadsByRecency(threads, today = saturday)
        assertEquals(listOf("a", "b", "c", "d"), grouped.flatMap { s -> s.threads.map { it.id } })
        assertEquals(listOf("a", "b"), grouped.first().threads.map { it.id })
    }
}
