package dk.betterlectio.android.core.radar

import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.grades.GradeParser
import dk.betterlectio.android.feature.schedule.ScheduleParser
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Executor

/** The repository hook end to end: parse, judge, sample, capture. */
class ParserRadarTest {

    private val captured = mutableListOf<Map<String, Any>>()
    private val student = Student(studentId = "12345678901", gymId = 94, name = "Elev Navn")
    private val direct = Executor { it.run() }
    private val grades = RadarCorpus.judged.first { it.page == "grades-report" && it.isReal && it.goldenRows > 0 }

    @Before
    fun setUp() {
        ParserRadar.install(ParserRunSamplerTest.MapStore(), "1.4.2", { captured += it }, direct, { DAY })
    }

    @After
    fun tearDown() = ParserRadar.reset()

    @Test
    fun a_parse_returns_the_data_and_reports_a_contract_failure() {
        // Contract failure: the "parser" drops every grade row.
        val result = ParserRadar.parse(RadarLayout.KARAKTERER, grades.html, student, RadarInputs::grades) {
            GradeParser.parse(it).copy(grades = emptyList())
        }
        assertTrue(result is AppResult.Success)
        assertEquals(1, captured.size)
        val event = captured.single()
        assertEquals("error", event["outcome"])
        assertEquals("contract", event["source"])
        assertEquals("karakterer_empty", event["reason"])
        assertEquals("94", event["school_id"])
        assertEquals("1.4.2", event["app_version"])
        assertFalse("no student id in the event", event.values.any { it.toString().contains(student.studentId) })
        assertFalse("no name in the event", event.values.any { it.toString().contains("Navn") })
    }

    @Test
    fun a_parser_exception_becomes_a_parsing_error_and_is_reported() {
        val result = ParserRadar.parse<Int>(RadarLayout.FRAVAER_AARSAGER, grades.html, student, { error("unused") }) {
            throw IllegalStateException("Lectio changed")
        }
        val error = (result as AppResult.Failure).error
        assertTrue(error is AppError.Parsing)
        assertEquals("parsing", error.code)
        val event = captured.single()
        assertEquals("error", event["outcome"])
        assertEquals("exception", event["source"])
        assertEquals("threw", event["kind"])
        assertEquals("fravaer_aarsager_parse", event["check"])
        assertEquals(grades.lectioVersion, event["lectio_version"])
    }

    @Test
    fun ok_runs_are_sampled_and_deduped() {
        repeat(5) {
            ParserRadar.parse(RadarLayout.KARAKTERER, grades.html, student, RadarInputs::grades) { GradeParser.parse(it) }
        }
        val sampledIn = ParserRunSampler.sampleFraction("$DAY:${student.id}:karakterer") < ParserRunEvent.OK_SAMPLE_RATE
        assertEquals(if (sampledIn) 1 else 0, captured.size)
        captured.forEach { assertEquals("ok", it["outcome"]) }
    }

    @Test
    fun demo_students_are_never_reported() {
        ParserRadar.parse(RadarLayout.KARAKTERER, grades.html, Student.Demo, RadarInputs::grades) {
            GradeParser.parse(it).copy(grades = emptyList())
        }
        assertTrue(captured.isEmpty())
    }

    @Test
    fun judge_without_reporting_configured_still_returns_the_verdict() {
        ParserRadar.reset()
        val entry = RadarCorpus.judged.first { it.page == "schedule-week" && it.isReal }
        val (y, w) = RadarCorpus.scheduleWeekOf(entry)
        val good = ParserRadar.judge(entry.html, student, RadarInputs.schedule(ScheduleParser.parseWeek(entry.html, y, w)))
        assertTrue(good.isOk)
        assertFalse(good.missesContent)
        val lost = ParserRadar.judge(
            entry.html,
            student,
            RadarInputs.schedule(dk.betterlectio.android.feature.schedule.ScheduleWeek(y, w, emptyList())),
        )
        assertTrue(lost.missesContent)
        assertTrue(captured.isEmpty())
    }

    @Test
    fun skipping_judgement_still_reports_a_parser_exception() {
        ParserRadar.parse<Int>(RadarLayout.SKEMA_WEEK, "<html></html>", student, { error("unused") }, judge = false) {
            throw IllegalArgumentException()
        }
        assertEquals("skema_week_parse", captured.single()["check"])
    }

    @Test
    fun a_broken_capture_never_breaks_a_page_load() {
        ParserRadar.install(ParserRunSamplerTest.MapStore(), "1.4.2", { error("posthog down") }, direct, { DAY })
        val result = ParserRadar.parse(RadarLayout.KARAKTERER, grades.html, student, RadarInputs::grades) {
            GradeParser.parse(it).copy(grades = emptyList())
        }
        assertTrue(result is AppResult.Success)
    }

    private companion object {
        const val DAY = "2026-12-18"
    }
}
