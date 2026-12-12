package dk.betterlectio.android.corpus

import dk.betterlectio.android.feature.absence.AbsenceFraction
import dk.betterlectio.android.feature.absence.AbsenceParser
import dk.betterlectio.android.feature.grades.GradeParser
import dk.betterlectio.android.feature.schedule.ScheduleParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields

/**
 * Shared Lectio golden corpus (vendored in test resources under `test-corpus/`,
 * synced with `scripts/sync-test-corpus.sh`; see test-corpus/SCHEMA.md).
 *
 * Every fixture of the shared pages (fravær overview, grades, schedule week) is
 * parsed with the Android parser, mapped to the canonical subset and compared
 * with the golden. Known divergences are listed in [EXPECTED_FAILURES] with a
 * reason; an expected failure that starts matching fails the test so the list
 * stays honest.
 */
class CorpusTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun resource(path: String): String =
        javaClass.classLoader!!.getResourceAsStream("test-corpus/$path")
            ?.bufferedReader(Charsets.UTF_8)?.readText()
            ?: error("missing test-corpus/$path (run scripts/sync-test-corpus.sh)")

    @Test
    fun corpus_matches_goldens() {
        val manifest = json.parseToJsonElement(resource("manifest.json")).jsonObject
        val entries = manifest["entries"]!!.jsonArray.map { it.jsonObject }
        val failures = mutableListOf<String>()
        val unexpectedPasses = mutableListOf<String>()
        var compared = 0

        for (entry in entries) {
            val page = entry["page"]!!.jsonPrimitive.content
            val fixture = entry["fixture"]!!.jsonPrimitive.content
            if (page !in PAGES) continue
            val html = resource(fixture)
            val golden = json.parseToJsonElement(resource(entry["golden"]!!.jsonPrimitive.content)).jsonObject["model"]!!.jsonObject
            val (expected, actual) = when (page) {
                "fravaer-overview" -> expectedAbsence(golden) to actualAbsence(html)
                "grades-report" -> expectedGrades(golden) to actualGrades(html)
                "schedule-week" -> expectedSchedule(golden) to actualSchedule(html, golden)
                else -> continue
            }
            compared++
            val diff = firstDiff(expected, actual, "$")
            val reason = EXPECTED_FAILURES[fixture]
            when {
                diff != null && reason == null -> failures += "$fixture: $diff"
                diff == null && reason != null -> unexpectedPasses += "$fixture (was: $reason)"
                diff != null -> println("expected failure $fixture: $reason — $diff")
            }
        }

        assertTrue("no corpus fixtures compared", compared > 0)
        assertTrue("corpus mismatches:\n" + failures.joinToString("\n"), failures.isEmpty())
        assertTrue(
            "expected failures now pass, remove them from EXPECTED_FAILURES:\n" + unexpectedPasses.joinToString("\n"),
            unexpectedPasses.isEmpty(),
        )
    }

    // ── fravær overview (numeric: Android stores doubles, missing = 0) ──

    private fun pct(raw: JsonElement?): Double =
        (raw as? JsonPrimitive)?.contentOrNull?.removeSuffix("%")?.replace(',', '.')?.trim()?.toDoubleOrNull() ?: 0.0

    private fun fraction(raw: JsonElement?): Pair<Double, Double> {
        val text = (raw as? JsonPrimitive)?.contentOrNull ?: return 0.0 to 0.0
        val parts = text.replace(',', '.').split('/')
        return (parts.getOrNull(0)?.trim()?.toDoubleOrNull() ?: 0.0) to (parts.getOrNull(1)?.trim()?.toDoubleOrNull() ?: 0.0)
    }

    private fun metric(pct: Double?, fraction: Pair<Double, Double>?) = buildJsonObject {
        put("pct", pct ?: 0.0)
        put("num", fraction?.first ?: 0.0)
        put("den", fraction?.second ?: 0.0)
    }

    private fun AbsenceFraction?.pair() = this?.let { it.current to it.total }

    /** Android stores percentages as ratios (12,5 % → 0.125). */
    private fun ratioMetric(ratio: Double?, fraction: Pair<Double, Double>?) = metric(ratio?.times(100), fraction)

    private fun goldenMetric(m: JsonObject) = metric(pct(m["pct"]), fraction(m["fraction"]))

    private fun goldenGroups(o: JsonObject) = buildJsonObject {
        for (group in listOf("regular", "written")) {
            val g = o[group]!!.jsonObject
            put(group, buildJsonObject { for (k in listOf("period", "assessed", "year")) put(k, goldenMetric(g[k]!!.jsonObject)) })
        }
    }

    private fun expectedAbsence(model: JsonObject) = buildJsonObject {
        put("holds", buildJsonArray {
            for (h in model["holds"]!!.jsonArray.map { it.jsonObject }) {
                add(buildJsonObject {
                    put("hold", h["hold"]!!.jsonPrimitive.content)
                    put("teamId", h["holdElementId"]?.jsonPrimitive?.contentOrNull?.let { JsonPrimitive("HE$it") } ?: JsonNull)
                    goldenGroups(h).forEach { (k, v) -> put(k, v) }
                })
            }
        })
        val totals = model["totals"]
        put("totals", if (totals is JsonObject) goldenGroups(totals) else JsonNull)
    }

    private fun actualAbsence(html: String) = buildJsonObject {
        put("holds", buildJsonArray {
            for (r in AbsenceParser.parseOverview(html)) {
                add(buildJsonObject {
                    put("hold", r.team)
                    put("teamId", r.teamId?.let { JsonPrimitive(it) } ?: JsonNull)
                    put("regular", buildJsonObject {
                        put("period", ratioMetric(r.regularCurrentPercent, r.regularCurrentModules.pair()))
                        put("assessed", ratioMetric(r.regularFinalPercent, r.regularFinalModules.pair()))
                        put("year", ratioMetric(r.regularYearPercent, r.regularYearModules.pair()))
                    })
                    put("written", buildJsonObject {
                        put("period", ratioMetric(r.assignmentCurrentPercent, r.assignmentCurrentTime.pair()))
                        put("assessed", ratioMetric(r.assignmentFinalPercent, r.assignmentFinalTime.pair()))
                        put("year", ratioMetric(r.assignmentYearPercent, r.assignmentYearTime.pair()))
                    })
                })
            }
        })
        val hasTotalRow = Regex(""">\s*(?:<b>\s*)?Samlet\s*(?:</b>\s*)?<""").containsMatchIn(html)
        val t = AbsenceParser.parseTotals(html)
        put("totals", if (!hasTotalRow) JsonNull else buildJsonObject {
            for ((name, m) in listOf("regular" to t.regular, "written" to t.written)) {
                put(name, buildJsonObject {
                    put("period", ratioMetric(m.periodPercent, m.periodAmount.pair()))
                    put("assessed", ratioMetric(m.assessedPercent, m.assessedAmount.pair()))
                    put("year", ratioMetric(m.yearPercent, m.yearAmount.pair()))
                })
            }
        })
    }

    // ── grades ──

    private fun expectedGrades(model: JsonObject) = buildJsonObject {
        put("columns", model["columns"]!!)
        put("rows", buildJsonArray {
            for (r in model["rows"]!!.jsonArray.map { it.jsonObject }) {
                add(buildJsonObject {
                    put("hold", r["hold"]!!)
                    put("subject", r["subject"]!!)
                    put("grades", r["grades"]!!)
                })
            }
        })
    }

    private fun actualGrades(html: String): JsonObject {
        val report = GradeParser.parse(html)
        return buildJsonObject {
            put("columns", buildJsonArray {
                for (c in report.columns) add(buildJsonObject { put("key", c.key); put("label", c.label) })
            })
            put("rows", buildJsonArray {
                for (r in report.grades) {
                    add(buildJsonObject {
                        put("hold", r.team)
                        put("subject", r.subject)
                        put("grades", buildJsonObject { r.grades.forEach { (k, v) -> put(k, v.value) } })
                    })
                }
            })
        }
    }

    // ── schedule week ──
    // Compared as a sorted list of {key, date, start, end, allDay, status, title,
    // teacher, room}. Android folds "Øvrigt indhold" into notes, so note and
    // homework are not part of the Android subset.

    private fun lessonKey(o: JsonObject) = listOf("date", "start", "key", "title").joinToString("|") {
        (o[it] as? JsonPrimitive)?.contentOrNull ?: ""
    }

    private fun scheduleSubset(lessons: List<JsonObject>) = buildJsonArray {
        lessons.sortedBy { lessonKey(it) }.forEach { add(it) }
    }

    private fun expectedSchedule(model: JsonObject) = buildJsonObject {
        put("days", model["days"]!!)
        put("lessons", scheduleSubset(model["lessons"]!!.jsonArray.map { l ->
            val o = l.jsonObject
            buildJsonObject { for (k in SCHEDULE_FIELDS) put(k, o[k] ?: JsonNull) }
        }))
    }

    private fun actualSchedule(html: String, golden: JsonObject): JsonObject {
        val firstDay = golden["days"]!!.jsonArray.firstOrNull()?.jsonPrimitive?.content?.let { LocalDate.parse(it) }
            ?: LocalDate.of(2026, 1, 5)
        val week = ScheduleParser.parseWeek(html, firstDay.get(IsoFields.WEEK_BASED_YEAR), firstDay.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))
        val hhmm = DateTimeFormatter.ofPattern("HH:mm")
        val lessons = week.days.flatMap { day ->
            day.events.map { e ->
                val start = e.start?.let { if (it.toLocalDate() == day.date) it.format(hhmm) else "00:00" }
                val end = e.end?.let { if (it.toLocalDate() == day.date) it.format(hhmm) else "23:59" }
                buildJsonObject {
                    put("key", e.id)
                    put("date", day.date.toString())
                    put("start", if (e.isAllDay) JsonNull else start?.let(::JsonPrimitive) ?: JsonNull)
                    put("end", if (e.isAllDay) JsonNull else end?.let(::JsonPrimitive) ?: JsonNull)
                    put("allDay", e.isAllDay)
                    put("title", e.title)
                    put("teacher", e.teacher?.let(::JsonPrimitive) ?: JsonNull)
                    put("room", e.room?.let(::JsonPrimitive) ?: JsonNull)
                    put("status", e.status.name.lowercase())
                }
            }
        }
        return buildJsonObject {
            put("days", buildJsonArray { week.days.forEach { add(JsonPrimitive(it.date.toString())) } })
            put("lessons", scheduleSubset(lessons))
        }
    }

    // ── comparison ──

    private fun firstDiff(expected: JsonElement, actual: JsonElement, path: String): String? {
        if (expected is JsonObject && actual is JsonObject) {
            val keys = expected.keys + actual.keys
            for (k in keys) {
                val e = expected[k] ?: return "$path.$k: unexpected ${actual[k]}"
                val a = actual[k] ?: return "$path.$k: missing (expected $e)"
                firstDiff(e, a, "$path.$k")?.let { return it }
            }
            return null
        }
        if (expected is JsonArray && actual is JsonArray) {
            for (i in 0 until maxOf(expected.size, actual.size)) {
                val e = expected.getOrNull(i) ?: return "$path[$i]: unexpected ${actual[i]}"
                val a = actual.getOrNull(i) ?: return "$path[$i]: missing (expected $e)"
                firstDiff(e, a, "$path[$i]")?.let { return it }
            }
            return null
        }
        if (expected is JsonPrimitive && actual is JsonPrimitive && !expected.isString && !actual.isString &&
            expected !is JsonNull && actual !is JsonNull && expected.booleanOrNull == null
        ) {
            val e = expected.content.toDoubleOrNull()
            val a = actual.content.toDoubleOrNull()
            if (e != null && a != null) return if (kotlin.math.abs(e - a) < 1e-6) null else "$path: expected $e, got $a"
        }
        return if (expected == actual) null else "$path: expected $expected, got $actual"
    }

    companion object {
        private val PAGES = setOf("fravaer-overview", "grades-report", "schedule-week")
        private val SCHEDULE_FIELDS = listOf("key", "date", "start", "end", "allDay", "status", "title", "teacher", "room")

        /** fixture → reason. Keep reasons specific; remove entries once fixed. */
        private val EXPECTED_FAILURES: Map<String, String> = mapOf(
            "fixtures/fravaer-overview/24.092-real.html" to
                "a row whose visible cells hold no fraction (empty Periode cell) takes the legacy branch " +
                "(hasFractions gate in AbsenceParser.parseTeamRow) and ignores the Opgjort/For året tooltip",
            "fixtures/fravaer-overview/24.092-synthetic-4cell.html" to
                "row without tooltips: the lone Opgjort % is also reported as the Periode % (firstPercent fallback)",
        )
    }
}
