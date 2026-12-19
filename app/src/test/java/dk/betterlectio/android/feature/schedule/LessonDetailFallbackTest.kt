package dk.betterlectio.android.feature.schedule

import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** A failed lesson fetch must stay a failure (no silent 'Intet indhold'). */
class LessonDetailFallbackTest {
    private val event = ScheduleEvent(
        id = "ABS123",
        title = "Dansk",
        date = LocalDate.of(2026, 12, 16),
        notes = "Husk bogen",
        homework = "Læs kap. 3",
    )

    @Test
    fun no_cached_copy_returns_the_original_error() {
        val res = LessonDetailFallback.onFetchFailure(event, AppError.Offline, cachedHtml = null) {
            error("must not parse")
        }
        assertEquals(AppResult.Failure(AppError.Offline), res)

        val blank = LessonDetailFallback.onFetchFailure(event, AppError.SessionExpired, cachedHtml = "  ") {
            error("must not parse")
        }
        assertEquals(AppResult.Failure(AppError.SessionExpired), blank)
    }

    @Test
    fun cached_copy_is_used_and_marked() {
        val res = LessonDetailFallback.onFetchFailure(event, AppError.Offline, cachedHtml = "<html/>") {
            LessonDetail(eventId = "ABS123", title = "Dansk", note = null, homework = null)
        }
        val detail = (res as AppResult.Success).data
        assertTrue(detail.isFromCache)
        assertEquals("Husk bogen", detail.note)
        assertEquals("Læs kap. 3", detail.homework)
    }

    @Test
    fun unparseable_cache_keeps_the_error() {
        val res = LessonDetailFallback.onFetchFailure(event, AppError.Offline, cachedHtml = "<html/>") {
            throw IllegalStateException("boom")
        }
        assertEquals(AppResult.Failure(AppError.Offline), res)
    }

    @Test
    fun cached_fixture_parses_into_a_marked_detail() {
        val html = javaClass.classLoader!!
            .getResourceAsStream("lectio/fixtures/lesson_detail.html")!!
            .bufferedReader().readText()
        val res = LessonDetailFallback.onFetchFailure(event, AppError.Offline, html) {
            LessonDetailParser.parse(it, event.id, event.title)
        }
        val detail = (res as AppResult.Success).data
        assertTrue(detail.isFromCache)
        assertTrue(detail.contentBlocks.isNotEmpty())
    }

    @Test
    fun brick_fallback_keeps_note_and_homework_only() {
        val d = LessonDetailFallback.fromEvent(event)
        assertEquals("Husk bogen", d.note)
        assertEquals(listOf("Læs kap. 3"), d.contentBlocks.filter { it.isHomework }.map { it.text })
        assertFalse(d.isFromCache)
        assertTrue(LessonDetailFallback.fromEvent(event.copy(homework = null, notes = null)).contentBlocks.isEmpty())
    }
}
