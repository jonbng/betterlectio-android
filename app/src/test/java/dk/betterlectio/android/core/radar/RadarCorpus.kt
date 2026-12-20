package dk.betterlectio.android.core.radar

import dk.betterlectio.android.feature.absence.AbsenceParser
import dk.betterlectio.android.feature.assignments.AssignmentParser
import dk.betterlectio.android.feature.grades.GradeParser
import dk.betterlectio.android.feature.grades.GradesReport
import dk.betterlectio.android.feature.homework.HomeworkParser
import dk.betterlectio.android.feature.schedule.ScheduleParser
import dk.betterlectio.android.feature.schedule.ScheduleWeek
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.time.LocalDate
import java.time.temporal.IsoFields

/**
 * The vendored golden corpus (test-corpus/, see SCHEMA.md) seen through the
 * radar: for each corpus page with an Android radar layout, how to parse a
 * page with the real Android parser and map it to a [RadarInput] exactly as
 * the repositories do ([RadarInputs]).
 */
object RadarCorpus {

    private val json = Json { ignoreUnknownKeys = true }

    data class ExpectHealth(val result: String, val reason: String?)

    data class Entry(
        val page: String,
        val fixture: String,
        val lectioVersion: String,
        val kind: String,
        val variant: String,
        val expectHealth: ExpectHealth?,
        val golden: JsonObject,
        /** The real fixture a synthetic one was generated from (manifest `derivedFrom`). */
        val derivedFrom: String? = null,
    ) {
        val html: String by lazy { resource(fixture) }
        val isReal: Boolean get() = kind == "real"

        /** Adversarial: the manifest says the contract must fail (SCHEMA.md `expectHealth`). */
        val expectsFailure: Boolean get() = expectHealth?.result == "fail"

        /** Main row count the golden expects (0 for a real empty page, e.g. a new school year's grades). */
        val goldenRows: Int
            get() = when (val model = golden["model"]) {
                is JsonArray -> model.size
                is JsonObject -> listOf("lessons", "rows", "holds", "records")
                    .firstNotNullOfOrNull { (model[it] as? JsonArray)?.size } ?: 0
                else -> 0
            }
        override fun toString(): String = fixture
    }

    /** One corpus page: how to parse it and how to judge an empty parse. */
    class Runner(
        val layout: RadarLayout,
        val parse: (html: String, entry: Entry) -> RadarInput,
        /** The input of a parse that found nothing (same page, zero rows). */
        val empty: (entry: Entry) -> RadarInput,
    )

    fun resource(path: String): String =
        RadarCorpus::class.java.classLoader!!.getResourceAsStream("test-corpus/$path")
            ?.bufferedReader(Charsets.UTF_8)?.readText()
            ?: error("missing test-corpus/$path (run scripts/sync-test-corpus.sh)")

    val entries: List<Entry> by lazy {
        val manifest = json.parseToJsonElement(resource("manifest.json")).jsonObject
        manifest["entries"]!!.jsonArray.map { it.jsonObject }.map { e ->
            val expect = (e["expectHealth"] as? JsonObject)?.let {
                ExpectHealth(it["result"]!!.jsonPrimitive.content, it["reason"]?.jsonPrimitive?.contentOrNull)
            }
            Entry(
                page = e["page"]!!.jsonPrimitive.content,
                fixture = e["fixture"]!!.jsonPrimitive.content,
                lectioVersion = e["lectioVersion"]!!.jsonPrimitive.content,
                kind = e["kind"]?.jsonPrimitive?.contentOrNull ?: "real",
                variant = e["variant"]?.jsonPrimitive?.contentOrNull ?: "",
                expectHealth = expect,
                golden = json.parseToJsonElement(resource(e["golden"]!!.jsonPrimitive.content)).jsonObject,
                derivedFrom = e["derivedFrom"]?.jsonPrimitive?.contentOrNull,
            )
        }
    }

    /** Corpus pages the Android app has no radar layout for (no Android parser on that page yet). */
    val PAGES_WITHOUT_LAYOUT = setOf("forside", "beskeder-list")

    /** ISO year/week of a schedule fixture, from its golden's first day. */
    fun scheduleWeekOf(entry: Entry): Pair<Int, Int> {
        val model = entry.golden["model"]!!.jsonObject
        val first = model["days"]!!.jsonArray.firstOrNull()?.jsonPrimitive?.content?.let(LocalDate::parse)
            ?: LocalDate.of(2026, 1, 5)
        return first.get(IsoFields.WEEK_BASED_YEAR) to first.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
    }

    val RUNNERS: Map<String, Runner> = mapOf(
        "schedule-week" to Runner(
            RadarLayout.SKEMA_WEEK,
            parse = { html, entry ->
                val (y, w) = scheduleWeekOf(entry)
                RadarInputs.schedule(ScheduleParser.parseWeek(html, y, w))
            },
            empty = { entry ->
                val (y, w) = scheduleWeekOf(entry)
                RadarInputs.schedule(ScheduleWeek(y, w, emptyList()))
            },
        ),
        "grades-report" to Runner(
            RadarLayout.KARAKTERER,
            parse = { html, _ -> RadarInputs.grades(GradeParser.parse(html)) },
            empty = { RadarInputs.grades(GradesReport(columns = emptyList(), grades = emptyList())) },
        ),
        "fravaer-overview" to Runner(
            RadarLayout.FRAVAER_OVERSIGT,
            parse = { html, _ -> RadarInputs.fravaerOversigt(AbsenceParser.parseOverview(html)) },
            empty = { RadarInputs.fravaerOversigt(emptyList()) },
        ),
        "fravaer-aarsager" to Runner(
            RadarLayout.FRAVAER_AARSAGER,
            parse = { html, _ -> RadarInputs.fravaerAarsager(AbsenceParser.parseRegistrations(html)) },
            empty = { RadarInputs.fravaerAarsager(emptyList()) },
        ),
        "lektier" to Runner(
            RadarLayout.LEKTIER,
            parse = { html, _ -> RadarInputs.lektier(HomeworkParser.parse(html, LocalDate.of(2026, 12, 18))) },
            empty = { RadarInputs.lektier(emptyList()) },
        ),
        "opgaver-list" to Runner(
            RadarLayout.OPGAVER,
            parse = { html, _ -> RadarInputs.opgaver(AssignmentParser.parseList(html)) },
            empty = { RadarInputs.opgaver(emptyList()) },
        ),
    )

    /** Entries the radar judges (every page with a runner). */
    val judged: List<Entry> get() = entries.filter { it.page in RUNNERS }

    fun doc(html: String): Document = Jsoup.parse(html).also { it.outputSettings().prettyPrint(false) }

    /** Serialize without pretty printing, so text and attributes reach the parser unchanged. */
    fun html(doc: Document): String = doc.outerHtml()

    /** The Android parser's full result for a page (data classes, so `==` compares every field). */
    fun model(entry: Entry, html: String = entry.html): Any = when (entry.page) {
        "schedule-week" -> scheduleWeekOf(entry).let { (y, w) -> ScheduleParser.parseWeek(html, y, w) }
        "grades-report" -> GradeParser.parse(html)
        "fravaer-overview" -> AbsenceParser.parseOverview(html) to AbsenceParser.parseTotals(html)
        "fravaer-aarsager" -> AbsenceParser.parseRegistrations(html)
        "lektier" -> HomeworkParser.parse(html, LocalDate.of(2026, 12, 18))
        "opgaver-list" -> AssignmentParser.parseList(html)
        else -> error("no Android parser for ${entry.page}")
    }

    fun judge(entry: Entry, html: String = entry.html): ParserRunVerdict {
        val runner = RUNNERS.getValue(entry.page)
        return ParserRunEvaluator.evaluate(runner.parse(html, entry), html)
    }
}
