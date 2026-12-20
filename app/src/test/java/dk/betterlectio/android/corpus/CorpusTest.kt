package dk.betterlectio.android.corpus

import dk.betterlectio.android.feature.absence.AbsenceFraction
import dk.betterlectio.android.feature.absence.AbsenceParser
import dk.betterlectio.android.feature.assignments.AssignmentParser
import dk.betterlectio.android.feature.grades.GradeParser
import dk.betterlectio.android.feature.homework.HomeworkParser
import dk.betterlectio.android.feature.messages.MessageParser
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields

/**
 * Shared Lectio golden corpus (vendored in test resources under `test-corpus/`,
 * synced with `scripts/sync-test-corpus.sh`; see test-corpus/SCHEMA.md).
 *
 * Every fixture of the pages Android parses is run through the Android parser,
 * mapped to the golden's field names and compared field by field. The mapping
 * only renames and re-encodes (Android `""` ↔ golden `null`, ratios ↔
 * `"12,5%"`, `LocalDateTime` ↔ `"2026-12-12T08:15"`); it never drops a field
 * the Android model has, and a value Lectio doesn't show must be null on both
 * sides (no "null equals 0"). Golden fields the Android model has no slot for
 * are listed in [NOT_MODELED] so the gap stays visible.
 *
 * Known divergences are listed in [EXPECTED_FAILURES] with a reason; an
 * expected failure that starts matching fails the test so the list stays honest.
 */
class CorpusTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun resource(path: String): String =
        javaClass.classLoader!!.getResourceAsStream("test-corpus/$path")
            ?.bufferedReader(Charsets.UTF_8)?.readText()
            ?: error("missing test-corpus/$path (run scripts/sync-test-corpus.sh)")

    private fun resourceBytes(path: String): ByteArray =
        javaClass.classLoader!!.getResourceAsStream("test-corpus/$path")?.readBytes()
            ?: error("missing test-corpus/$path")

    /**
     * [expectHealth] is the manifest's `expectHealth.result` (absent = "ok").
     * A "fail" fixture is adversarial: its golden is the extension's degraded
     * parse of a broken page, not truth, so it is never compared (SCHEMA.md).
     */
    private class Entry(
        val page: String,
        val fixture: String,
        val golden: String,
        val capturedAt: LocalDateTime,
        val kind: String,
        val expectHealth: String,
    )

    private fun entries(): List<Entry> {
        val manifest = json.parseToJsonElement(resource("manifest.json")).jsonObject
        return manifest["entries"]!!.jsonArray.map { it.jsonObject }.map { e ->
            Entry(
                page = e["page"]!!.jsonPrimitive.content,
                fixture = e["fixture"]!!.jsonPrimitive.content,
                golden = e["golden"]!!.jsonPrimitive.content,
                capturedAt = LocalDateTime.parse(e["capturedAt"]!!.jsonPrimitive.content),
                kind = e["kind"]?.jsonPrimitive?.contentOrNull ?: "real",
                expectHealth = (e["expectHealth"] as? JsonObject)?.get("result")?.jsonPrimitive?.content ?: "ok",
            )
        }
    }

    @Test
    fun corpus_matches_goldens() {
        val failures = mutableListOf<String>()
        val unexpectedPasses = mutableListOf<String>()
        val comparedPages = mutableSetOf<String>()
        val goldenGapsSeen = mutableSetOf<Pair<String, String>>()
        val knownDiffsSeen = mutableSetOf<Pair<String, String>>()
        var missingCauseRegisteredSeen = 0
        val report = StringBuilder()
        var compared = 0
        val skippedFail = mutableListOf<String>()

        for (entry in entries()) {
            if (entry.page !in PAGES) continue
            if (entry.expectHealth == "fail") {
                skippedFail += entry.fixture
                continue
            }
            val html = resource(entry.fixture)
            val golden = json.parseToJsonElement(resource(entry.golden)).jsonObject["model"]!!
            val reference = entry.capturedAt.toLocalDate()
            val (expected, actual) = when (entry.page) {
                "fravaer-overview" -> expectedAbsence(golden.jsonObject) to actualAbsence(html)
                "fravaer-aarsager" -> expectedRegistrations(golden.jsonObject) to actualRegistrations(html)
                "grades-report" -> expectedGrades(golden.jsonObject) to actualGrades(html)
                "schedule-week" -> expectedSchedule(golden.jsonObject) to actualSchedule(html, golden.jsonObject)
                "opgaver-list" -> expectedAssignments(golden.jsonArray) to actualAssignments(html)
                "lektier" -> expectedHomework(golden.jsonArray) to actualHomework(html, reference)
                "beskeder-list" -> expectedMessages(golden.jsonObject) to actualMessages(html, reference)
                else -> error("no comparison for ${entry.page}")
            }
            compared++
            comparedPages += entry.page
            val raw = mutableListOf<Diff>()
            collectDiffs(expected, actual, "$", raw)
            val diffs = raw.filter { d ->
                val gap = GOLDEN_GAPS[entry.page]?.containsKey(d.field) == true && d.expected is JsonNull && d.actual !is JsonNull
                val known = KNOWN_DIFFS[entry.fixture]?.get(d.path)?.matches(d) == true
                val missingCauseRegistered = entry.page == "fravaer-aarsager" && isMissingCauseRegistered(d, expected)
                if (gap) goldenGapsSeen += entry.page to d.field
                if (known) knownDiffsSeen += entry.fixture to d.path
                if (missingCauseRegistered) missingCauseRegisteredSeen++
                !gap && !known && !missingCauseRegistered
            }.map { it.message }
            raw.forEach { report.append(entry.fixture).append(' ').append(it.message).append('\n') }
            val reason = EXPECTED_FAILURES[entry.fixture]
            when {
                diffs.isNotEmpty() && reason == null ->
                    failures += "${entry.fixture}: ${diffs.size} diff(s)\n    " + diffs.take(MAX_DIFFS).joinToString("\n    ")
                diffs.isEmpty() && reason != null -> unexpectedPasses += "${entry.fixture} (was: $reason)"
                diffs.isNotEmpty() -> println("expected failure ${entry.fixture}: $reason — ${diffs.first()}")
            }
        }

        runCatching {
            java.io.File("build/corpus-diffs.txt").writeText(report.toString())
        }
        assertTrue("no corpus fixtures compared", compared > 0)
        val failWithReason = skippedFail.filter { it in EXPECTED_FAILURES }
        assertTrue("fail fixtures are never compared, drop them from EXPECTED_FAILURES: $failWithReason", failWithReason.isEmpty())
        val staleGaps = GOLDEN_GAPS.flatMap { (page, fields) -> fields.keys.map { page to it } } - goldenGapsSeen
        assertTrue("GOLDEN_GAPS no longer occur, remove them: $staleGaps", staleGaps.isEmpty())
        assertTrue("the missing-cause registeredDate divergence no longer occurs, remove isMissingCauseRegistered", missingCauseRegisteredSeen > 0)
        val staleKnown = KNOWN_DIFFS.flatMap { (fixture, paths) -> paths.keys.map { fixture to it } } - knownDiffsSeen
        assertTrue("KNOWN_DIFFS no longer occur, remove them: $staleKnown", staleKnown.isEmpty())
        assertEquals("every Android-parsed corpus page is compared", PAGES, comparedPages)
        assertTrue("corpus mismatches:\n" + failures.joinToString("\n"), failures.isEmpty())
        assertTrue(
            "expected failures now pass, remove them from EXPECTED_FAILURES:\n" + unexpectedPasses.joinToString("\n"),
            unexpectedPasses.isEmpty(),
        )
    }

    /**
     * The manifest's `kind`/`expectHealth` contract (SCHEMA.md): real entries
     * never carry expectHealth, synthetic ones always do, and only synthetic
     * entries may expect a failure. The comparison above relies on it.
     */
    @Test
    fun manifest_kinds_and_expectHealth_are_consistent() {
        val manifest = json.parseToJsonElement(resource("manifest.json")).jsonObject
        val bad = mutableListOf<String>()
        var synthetic = 0
        var fail = 0
        for (e in manifest["entries"]!!.jsonArray.map { it.jsonObject }) {
            val fixture = e["fixture"]!!.jsonPrimitive.content
            val kind = e["kind"]?.jsonPrimitive?.contentOrNull ?: "real"
            val expect = e["expectHealth"] as? JsonObject
            val result = expect?.get("result")?.jsonPrimitive?.content
            when (kind) {
                "real" -> if (expect != null) bad += "$fixture: real entry carries expectHealth"
                "synthetic" -> {
                    synthetic++
                    if (result !in setOf("ok", "fail")) bad += "$fixture: synthetic entry needs expectHealth ok|fail, got $result"
                }
                else -> bad += "$fixture: unknown kind $kind"
            }
            if (result == "fail") fail++
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
        assertTrue("synthetic fixtures: $synthetic", synthetic >= 10)
        assertTrue("fail fixtures: $fail", fail >= 4)
    }

    /** 7 of the corpus' 8 pages; `forside` has no Android parser (the app has no Lectio front page). */
    @Test
    fun covers_every_corpus_page_with_an_android_parser() {
        val corpusPages = entries().map { it.page }.toSet()
        assertEquals(setOf("forside"), corpusPages - PAGES)
        assertEquals(emptySet<String>(), PAGES - corpusPages)
        assertEquals(7, PAGES.size)
    }

    /**
     * The vendored copy is exactly what its VERSION stamp says: the corpus
     * commit, a clean checkout, and the sha256 of the sorted `sha256sum` listing
     * of every vendored file (lectio-corpus/tools/content-hash.ts).
     */
    @Test
    fun vendored_corpus_matches_its_version_stamp() {
        val stamp = resource("VERSION").lines().filter { it.isNotBlank() }
            .associate { it.substringBefore('=') to it.substringAfter('=') }
        assertTrue("VERSION commit: ${stamp["commit"]}", stamp["commit"].orEmpty().matches(Regex("[0-9a-f]{40}")))
        assertEquals("VERSION says the corpus checkout was dirty", "false", stamp["dirty"])

        val root = java.io.File(javaClass.classLoader!!.getResource("test-corpus/manifest.json")!!.toURI()).parentFile
        val files = root.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(root).invariantSeparatorsPath }
            .filter { it != "VERSION" }
            .sortedWith { a, b -> compareBytes(a.toByteArray(), b.toByteArray()) }
            .toList()
        val listing = files.joinToString("") { "${sha256(resourceBytes(it))}  $it\n" }
        assertEquals("vendored files differ from the VERSION hash (re-run scripts/sync-test-corpus.sh)", stamp["sha256"], sha256(listing.toByteArray()))

        val fixtures = entries().flatMap { listOf(it.fixture, it.golden) }.toSet()
        val vendored = files.filter { it.startsWith("fixtures/") || it.startsWith("goldens/") }.toSet()
        assertEquals("manifest and vendored fixtures/goldens agree", fixtures, vendored)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun compareBytes(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val c = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff)
            if (c != 0) return c
        }
        return a.size - b.size
    }

    // ── shared encoders ──

    private fun str(value: String?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

    /** Android keeps "" for "not shown"; the goldens use null. */
    private fun text(value: String?): JsonElement = value?.trim()?.ifEmpty { null }?.let(::JsonPrimitive) ?: JsonNull

    /**
     * Single-line text as Android's Jsoup `text()` produces it: every whitespace
     * run (line breaks, `&nbsp;`) is one space. Used on both sides for cells the
     * Android model stores flattened by design.
     */
    private fun flat(value: String?): JsonElement =
        value?.replace(Regex("""[\s\u00a0]+"""), " ")?.trim()?.ifEmpty { null }?.let(::JsonPrimitive) ?: JsonNull

    /**
     * Lectio lists several rooms as "A, B" on the tooltip's `Lokaler:` line
     * (Android's source) and as "A B" in the brick text (the golden's source).
     * Only the separator is re-encoded; a single room is compared as is.
     */
    private fun roomsAsOnBrick(value: String?): String? = value?.replace(Regex("""\s*,\s*"""), " ")

    private fun num(value: Double?): JsonElement = value?.let(::JsonPrimitive) ?: JsonNull

    private val minute = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")

    private fun dateTime(value: LocalDateTime?): JsonElement = value?.format(minute)?.let(::JsonPrimitive) ?: JsonNull

    private fun date(value: LocalDate?): JsonElement = value?.toString()?.let(::JsonPrimitive) ?: JsonNull

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    // ── fravær overview ──
    // Metric = {pct: number | null, fraction: {num, den} | null}. Android stores
    // ratios (12,5 % → 0.125) and keeps a value Lectio doesn't show as null.

    private fun pct(raw: String?): JsonElement =
        raw?.removeSuffix("%")?.replace(',', '.')?.trim()?.toDouble()?.let(::JsonPrimitive) ?: JsonNull

    private fun fraction(raw: String?): JsonElement {
        val text = raw ?: return JsonNull
        val (num, den) = text.replace(',', '.').split('/').map { it.trim().toDouble() }
        return buildJsonObject { put("num", num); put("den", den) }
    }

    private fun fraction(f: AbsenceFraction?): JsonElement =
        f?.let { buildJsonObject { put("num", it.current); put("den", it.total) } } ?: JsonNull

    private fun goldenMetric(m: JsonObject) = buildJsonObject {
        put("pct", pct(m.str("pct")))
        put("fraction", fraction(m.str("fraction")))
    }

    private fun androidMetric(ratio: Double?, amount: AbsenceFraction?) = buildJsonObject {
        put("pct", num(ratio?.times(100)))
        put("fraction", fraction(amount))
    }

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
                    put("teamId", h.str("holdElementId")?.let { JsonPrimitive("HE$it") } ?: JsonNull)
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
                    put("teamId", str(r.teamId))
                    put("regular", buildJsonObject {
                        put("period", androidMetric(r.regularCurrentPercent, r.regularCurrentModules))
                        put("assessed", androidMetric(r.regularFinalPercent, r.regularFinalModules))
                        put("year", androidMetric(r.regularYearPercent, r.regularYearModules))
                    })
                    put("written", buildJsonObject {
                        put("period", androidMetric(r.assignmentCurrentPercent, r.assignmentCurrentTime))
                        put("assessed", androidMetric(r.assignmentFinalPercent, r.assignmentFinalTime))
                        put("year", androidMetric(r.assignmentYearPercent, r.assignmentYearTime))
                    })
                })
            }
        })
        val hasTotalRow = Regex(""">\s*(?:<b>\s*)?Samlet\s*(?:</b>\s*)?<""").containsMatchIn(html)
        val t = AbsenceParser.parseTotals(html)
        put("totals", if (!hasTotalRow) JsonNull else buildJsonObject {
            for ((name, m) in listOf("regular" to t.regular, "written" to t.written)) {
                put(name, buildJsonObject {
                    put("period", androidMetric(m.periodPercent, m.periodAmount))
                    put("assessed", androidMetric(m.assessedPercent, m.assessedAmount))
                    put("year", androidMetric(m.yearPercent, m.yearAmount))
                })
            }
        })
    }

    // ── fravær årsager ──
    // Golden: {records[], missingReasons[]} in page order. Android returns one
    // list (records; a missing-reason row is the record with missingCause and
    // no cause/note), newest first. Compared per registration id.

    private fun registrationId(o: JsonObject): String =
        o.str("editUrl")?.let { Regex("""[?&]id=(\d+)""").find(it)?.groupValues?.get(1) }
            ?: o.str("activityId")
            ?: error("registration without id: $o")

    private fun goldenStatus(kind: String?): String = when (kind) {
        "godskrevet" -> "Godskrevet"
        "fravaer", null -> "Fravær"
        else -> kind
    }

    private fun expectedRegistrations(model: JsonObject): JsonElement {
        val missing = model["missingReasons"]!!.jsonArray.map { it.jsonObject }
        val missingIds = missing.map(::registrationId).toSet()
        val records = model["records"]!!.jsonArray.map { it.jsonObject }
        val recordIds = records.map(::registrationId).toSet()
        val all = records + missing.filter { registrationId(it) !in recordIds }
        return buildJsonArray {
            all.sortedBy(::registrationId).forEach { o ->
                val id = registrationId(o)
                val isMissing = id in missingIds
                add(buildJsonObject {
                    put("id", id)
                    put("week", str(o.str("week")))
                    put("hold", str(o.str("hold")))
                    put("date", str(o.str("date")))
                    put("room", str(o.str("room")))
                    put("teacher", str(o.str("teacher")))
                    put("pct", (o["pct"] as? JsonPrimitive)?.contentOrNull?.toDouble()?.let(::JsonPrimitive) ?: JsonNull)
                    put("status", goldenStatus(o.str("kind")))
                    put("missingCause", isMissing)
                    put("cause", if (isMissing) JsonNull else str(o.str("reason")))
                    put("note", if (isMissing) JsonNull else str(o.str("reasonNote")))
                    put("remark", str(o.str("remark")))
                    put("registeredDate", str(o.str("registered")?.let(::registeredDate)))
                })
            }
        }
    }

    /** "4/12-2026\r\n\t\tAZ" → "2026-12-04" (the cell's date; the time is not on the page). */
    private fun registeredDate(raw: String): String? =
        Regex("""(\d{1,2})/(\d{1,2})-(\d{4})""").find(raw)?.destructured?.let { (d, m, y) ->
            LocalDate.of(y.toInt(), m.toInt(), d.toInt()).toString()
        }

    private fun actualRegistrations(html: String): JsonElement {
        val regs = AbsenceParser.parseRegistrations(html)
        assertNewestFirst(regs.map { it.date })
        return buildJsonArray {
            regs.sortedBy { it.id }.forEach { r ->
                add(buildJsonObject {
                    put("id", r.id)
                    put("week", text(r.week))
                    put("hold", text(r.team))
                    put("date", date(r.date))
                    put("room", text(roomsAsOnBrick(r.room)))
                    put("teacher", text(r.teacher))
                    put("pct", num(r.percent?.times(100)))
                    put("status", r.status)
                    put("missingCause", r.missingCause)
                    put("cause", text(r.cause))
                    put("note", text(r.note))
                    put("remark", text(r.remark))
                    put("registeredDate", date(r.registeredAt?.toLocalDate()))
                })
            }
        }
    }

    /**
     * Accepted divergence on any fravær-årsager fixture: the extension keeps a
     * "(Mangler årsag)" row only in missingReasons and drops its Registreret
     * cell, while Android reads the date from the registered table. Only
     * `$[i].registeredDate` with golden null, an Android date, and golden
     * record `i` a missing-reason row; it must occur somewhere (not stale).
     */
    private fun isMissingCauseRegistered(d: Diff, expected: JsonElement): Boolean {
        val i = Regex("""^\$\[(\d+)]\.registeredDate$""").find(d.path)?.groupValues?.get(1)?.toInt() ?: return false
        val record = (expected as? JsonArray)?.getOrNull(i) as? JsonObject ?: return false
        return d.expected is JsonNull && (d.actual as? JsonPrimitive)?.isString == true &&
            record["missingCause"]?.jsonPrimitive?.booleanOrNull == true
    }

    private fun assertNewestFirst(dates: List<LocalDate?>) {
        val known = dates.filterNotNull()
        assertEquals("registrations are newest first", known.sortedDescending(), known)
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
    // Sorted list of every lesson field of the shared subset, note and homework included.

    private fun lessonKey(o: JsonObject) = listOf("date", "start", "key", "title").joinToString("|") { o.str(it) ?: "" }

    private fun scheduleSubset(lessons: List<JsonObject>) = buildJsonArray {
        lessons.sortedBy { lessonKey(it) }.forEach { add(it) }
    }

    private fun expectedSchedule(model: JsonObject) = buildJsonObject {
        put("days", model["days"]!!)
        put("lessons", scheduleSubset(model["lessons"]!!.jsonArray.map { l ->
            val o = l.jsonObject
            buildJsonObject { for (k in SCHEDULE_FIELDS) put(k, o[k] ?: error("golden lesson without $k")) }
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
                    put("start", if (e.isAllDay) JsonNull else str(start))
                    put("end", if (e.isAllDay) JsonNull else str(end))
                    put("allDay", e.isAllDay)
                    put("title", e.title)
                    put("teacher", str(e.teacher))
                    put("room", str(e.room))
                    put("status", e.status.name.lowercase())
                    put("note", text(e.notes))
                    put("homework", text(e.homework))
                }
            }
        }
        return buildJsonObject {
            put("days", buildJsonArray { week.days.forEach { add(JsonPrimitive(it.date.toString())) } })
            put("lessons", scheduleSubset(lessons))
        }
    }

    // ── opgaver list ──
    // Android stores the cells flattened (Jsoup `text()`), so text fields are
    // compared with whitespace runs folded on both sides.

    private fun expectedAssignments(model: JsonArray) = buildJsonArray {
        for (o in model.map { it.jsonObject }) {
            add(buildJsonObject {
                put("id", str(o.str("exerciseId")))
                put("title", flat(o.str("title")))
                put("hold", flat(o.str("hold")))
                put("url", str(o.str("url")))
                put("deadline", str(o.str("deadline")))
                put("studentTime", o.str("studentTime")?.replace(',', '.')?.toDouble()?.let(::JsonPrimitive) ?: JsonNull)
                put("status", flat(o.str("statusText")))
                put("absence", flat(o.str("absence")))
                put("awaiting", flat(o.str("awaiting")))
                put("note", flat(o.str("note")))
                put("grade", flat(o.str("grade")))
                put("gradeNote", flat(o.str("gradeNote")))
                put("studentNote", flat(o.str("studentNote")))
            })
        }
    }

    private fun actualAssignments(html: String) = buildJsonArray {
        for (a in AssignmentParser.parseList(html)) {
            add(buildJsonObject {
                put("id", a.id)
                put("title", flat(a.title))
                put("hold", flat(a.team))
                put("url", str(a.detailUrl))
                put("deadline", dateTime(a.deadline))
                put("studentTime", a.studentTime)
                put("status", flat(a.status))
                put("absence", flat(a.absence))
                put("awaiting", flat(a.awaits))
                put("note", flat(a.note))
                put("grade", flat(a.grade))
                put("gradeNote", flat(a.gradeNote))
                put("studentNote", flat(a.studentNote))
            })
        }
    }

    // ── lektier ──
    // Android keeps a homework item's note in the item text ("text (note)") and
    // its activity note without blank lines; the golden is mapped to that shape.

    private fun withoutBlankLines(value: String?): JsonElement =
        value?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.joinToString("\n")?.ifEmpty { null }
            ?.let(::JsonPrimitive) ?: JsonNull

    private fun expectedHomework(model: JsonArray) = buildJsonArray {
        for (o in model.map { it.jsonObject }) {
            add(buildJsonObject {
                put("id", str(o.str("id")))
                put("date", str(o.str("date")))
                put("href", str(o.str("activityUrl")))
                put("hold", str(o.str("hold")))
                val name = o.str("teacherName")
                val initials = o.str("teacherInitials")
                put("teacher", str(if (name != null && initials != null) "$name ($initials)" else name ?: initials))
                put("room", str(o.str("room")))
                put("note", withoutBlankLines(o.str("note")))
                put("items", buildJsonArray {
                    for (i in o["items"]!!.jsonArray.map { it.jsonObject }) {
                        val text = i.str("text")
                        val note = i.str("note")
                        add(buildJsonObject {
                            put("text", str(if (text != null && note != null) "$text ($note)" else text ?: note))
                            put("url", str(i.str("fileUrl") ?: i.str("activityUrl")))
                        })
                    }
                })
            })
        }
    }

    private fun actualHomework(html: String, reference: LocalDate) = buildJsonArray {
        for (h in HomeworkParser.parse(html, reference)) {
            add(buildJsonObject {
                put("id", h.id)
                put("date", date(h.date))
                put("href", str(h.href))
                put("hold", text(h.team))
                put("teacher", text(h.teacher))
                put("room", text(roomsAsOnBrick(h.room)))
                put("note", withoutBlankLines(h.note))
                put("items", buildJsonArray {
                    for (t in h.tasks) {
                        add(buildJsonObject {
                            put("text", text(t.text))
                            put("url", text(t.url))
                        })
                    }
                })
            })
        }
    }

    // ── beskeder list ──

    private fun senderKind(type: String?): String? = when (type) {
        "teacher" -> "TEACHER"
        "student" -> "STUDENT"
        else -> null
    }

    private fun expectedMessages(model: JsonObject): JsonObject {
        val selected = flattenFolders(model["folders"]!!.jsonArray).firstOrNull { it["selected"]?.jsonPrimitive?.booleanOrNull == true }
        return buildJsonObject {
            put("folderId", str(selected?.str("id")))
            put("threads", buildJsonArray {
                for (o in model["threads"]!!.jsonArray.map { it.jsonObject }) {
                    val sender = o["latestSender"] as? JsonObject
                    add(buildJsonObject {
                        put("id", str(o.str("id")))
                        put("topic", str(o.str("subject")))
                        put("sender", str(sender?.str("fullName") ?: sender?.str("name")))
                        put("senderEntityId", str(sender?.str("id")))
                        put("senderKind", str(senderKind(sender?.str("type"))))
                        put("date", str(o.str("date")))
                        put("unread", o["unread"]!!)
                        put("flagged", o["flagged"]!!)
                    })
                }
            })
        }
    }

    private fun flattenFolders(folders: JsonArray): List<JsonObject> = folders.map { it.jsonObject }.flatMap { f ->
        listOf(f) + flattenFolders((f["children"] as? JsonArray) ?: JsonArray(emptyList()))
    }

    private fun actualMessages(html: String, reference: LocalDate): JsonObject {
        val threads = MessageParser.parseThreadList(html, fallbackFolderId = "none", reference = reference)
        return buildJsonObject {
            put("folderId", threads.firstOrNull()?.folderId?.takeIf { it != "none" }?.let(::JsonPrimitive) ?: JsonNull)
            put("threads", buildJsonArray {
                for (t in threads) {
                    add(buildJsonObject {
                        put("id", t.id)
                        put("topic", t.topic)
                        put("sender", text(t.sender))
                        put("senderEntityId", str(t.senderEntityId))
                        put("senderKind", str(t.senderKind))
                        put("date", dateTime(t.dateChanged))
                        put("unread", t.unread)
                        put("flagged", t.flagged)
                    })
                }
            })
        }
    }

    // ── comparison ──

    /**
     * One accepted divergence at one path: the golden must hold exactly
     * [expected] (null = JSON null) and Android's value must start with
     * [actualPrefix]. Any other value at that path still fails.
     */
    private class KnownDiff(val expected: String?, val actualPrefix: String, val reason: String) {
        fun matches(d: Diff): Boolean {
            val e = d.expected as? JsonPrimitive ?: return false
            val a = d.actual as? JsonPrimitive ?: return false
            val expectedOk = if (expected == null) e is JsonNull else e.isString && e.content == expected
            return expectedOk && a.isString && a.content.startsWith(actualPrefix)
        }
    }

    private class Diff(val path: String, val expected: JsonElement?, val actual: JsonElement?) {
        /** Last object key of the path: `$.lessons[3].note` → `note`. */
        val field: String get() = path.substringAfterLast('.').substringBefore('[')
        val message: String
            get() = when {
                expected == null -> "$path: unexpected $actual"
                actual == null -> "$path: missing (expected $expected)"
                else -> "$path: expected $expected, got $actual"
            }
    }

    private fun collectDiffs(expected: JsonElement, actual: JsonElement, path: String, out: MutableList<Diff>) {
        if (expected is JsonObject && actual is JsonObject) {
            for (k in expected.keys + actual.keys) {
                val e = expected[k]
                val a = actual[k]
                if (e == null || a == null) out += Diff("$path.$k", e, a) else collectDiffs(e, a, "$path.$k", out)
            }
            return
        }
        if (expected is JsonArray && actual is JsonArray) {
            if (expected.size != actual.size) {
                out += Diff("$path.length", JsonPrimitive(expected.size), JsonPrimitive(actual.size))
            }
            for (i in 0 until minOf(expected.size, actual.size)) collectDiffs(expected[i], actual[i], "$path[$i]", out)
            return
        }
        if (expected is JsonPrimitive && actual is JsonPrimitive && !expected.isString && !actual.isString &&
            expected !is JsonNull && actual !is JsonNull && expected.booleanOrNull == null
        ) {
            val e = expected.content.toDoubleOrNull()
            val a = actual.content.toDoubleOrNull()
            if (e != null && a != null) {
                if (kotlin.math.abs(e - a) >= 1e-6) out += Diff(path, expected, actual)
                return
            }
        }
        if (expected != actual) out += Diff(path, expected, actual)
    }

    companion object {
        private const val MAX_DIFFS = 15

        private val PAGES = setOf(
            "fravaer-overview",
            "fravaer-aarsager",
            "grades-report",
            "schedule-week",
            "opgaver-list",
            "lektier",
            "beskeder-list",
        )
        private val SCHEDULE_FIELDS = listOf(
            "key", "date", "start", "end", "allDay", "status", "title", "teacher", "room", "note", "homework",
        )

        /**
         * Golden fields with no slot in the Android model (documentation; the
         * comparison covers every Android field). Display-only strings that the
         * Android model derives from the same cells are not listed.
         */
        @Suppress("unused")
        private val NOT_MODELED: Map<String, List<String>> = mapOf(
            "fravaer-aarsager" to listOf("dateText", "module", "activityId", "activityUrl", "editUrl"),
            "opgaver-list" to listOf("deadlineText", "status (enum)"),
            "lektier" to listOf("dateText", "timeRange", "module", "activityTitle"),
            "beskeder-list" to listOf(
                "folders (Android seeds a fixed folder list)", "hasAttachment", "read", "deleted",
                "firstSender", "recipients", "dateText", "rowKey",
            ),
        )

        /**
         * page → field → reason: the golden (extension output) has null where
         * the Android parser reads a value from the page. Accepted only in that
         * direction (golden null, Android non-null); every other difference on
         * the field still fails, and an entry that never occurs fails as stale.
         */
        private val GOLDEN_GAPS: Map<String, Map<String, String>> = mapOf(
            "fravaer-aarsager" to mapOf(
                "hold" to "the extension leaves hold null; Android reads the tooltip's Hold: line",
                "teacher" to "the extension leaves teacher null; Android reads the tooltip's Lærer(e): line",
            ),
            "beskeder-list" to mapOf(
                "date" to "the extension can't date \"on 09/12\" rows; Android reads the day (time 00:00)",
            ),
        )

        /**
         * fixture → JSON path → one specific known divergence, pinned to the
         * golden's value and the start of Android's value (see [KnownDiff]).
         * Paths index the compared (sorted) lists; a stale entry fails the test.
         */
        private val KNOWN_DIFFS: Map<String, Map<String, KnownDiff>> = run {
            val otherContent = "the golden has no slot for the tooltip's \"Øvrigt indhold:\" section; " +
                "Android shows it as the lesson note (iOS parity)"
            val examNote = "Android bug: ScheduleParser ends the Note: section at the \"Lokale:\" line inside it " +
                "and drops the Elever/date lines (follow-up, ScheduleParser.parseTooltip)"
            val roomWithTitle = KnownDiff(
                "UB-Refo UB-Fipad - Muluva: Fukezoso mavonu",
                "UB-Refo UB-Fipad",
                "golden bug: the extension appends the activity title (\" - Muluva: …\") to the room",
            )
            mapOf(
                "fixtures/lektier/24.092-real.html" to mapOf("$[3].room" to roomWithTitle),
                // Derived from 24.092-real, moved across New Year: the same row, the same golden bug.
                "fixtures/lektier/24.092-synthetic-newyear.html" to mapOf("$[3].room" to roomWithTitle),
                "fixtures/schedule-week/24.092-real-7day.html" to mapOf(
                    "$.lessons[2].note" to KnownDiff(null, "- Buzodozunedu - Itog, obudu", otherContent),
                    "$.lessons[9].note" to KnownDiff(null, "- Soz 36-39 Rufugulumu", otherContent),
                    "$.lessons[15].note" to KnownDiff(
                        "Skriftlig prøve i 2v En\nElever: Laz Posok Kepuzufufa Butok(k) (2v 18)\nd. 10/12-2026 09:00 til 15:00",
                        "Skriftlig prøve i 2v En",
                        examNote,
                    ),
                    "$.lessons[18].note" to KnownDiff(
                        "Skriftlig prøve i 2v Ma\nElever: Laz Posok Kepuzufufa Butok(k) (2v 18)\nd. 11/12-2026 09:00 til 14:00",
                        "Skriftlig prøve i 2v Ma",
                        examNote,
                    ),
                ),
                // 24.092-real-7day moved to ISO week 1 2027: the same lessons, the same divergences.
                "fixtures/schedule-week/24.092-synthetic-w01.html" to mapOf(
                    "$.lessons[2].note" to KnownDiff(null, "- Buzodozunedu - Itog, obudu", otherContent),
                    "$.lessons[9].note" to KnownDiff(null, "- Soz 36-39 Rufugulumu", otherContent),
                    "$.lessons[15].note" to KnownDiff(
                        "Skriftlig prøve i 2v En\nElever: Laz Posok Kepuzufufa Butok(k) (2v 18)\nd. 7/1-2027 09:00 til 15:00",
                        "Skriftlig prøve i 2v En",
                        examNote,
                    ),
                    "$.lessons[18].note" to KnownDiff(
                        "Skriftlig prøve i 2v Ma\nElever: Laz Posok Kepuzufufa Butok(k) (2v 18)\nd. 8/1-2027 09:00 til 14:00",
                        "Skriftlig prøve i 2v Ma",
                        examNote,
                    ),
                ),
                "fixtures/schedule-week/24.092-real-w51.html" to mapOf(
                    "$.lessons[5].note" to KnownDiff(null, "- Sos 44-49 si ikke-sonure", otherContent),
                    "$.lessons[16].note" to KnownDiff(null, "- Sos 50-52 si vabud sele", otherContent),
                ),
                // 24.092-real-w51 moved to ISO week 53 (28/12-2026 to 1/1-2027).
                "fixtures/schedule-week/24.092-synthetic-w53.html" to mapOf(
                    "$.lessons[5].note" to KnownDiff(null, "- Sos 44-49 si ikke-sonure", otherContent),
                    "$.lessons[16].note" to KnownDiff(null, "- Sos 50-52 si vabud sele", otherContent),
                ),
            )
        }

        /** fixture → reason. Keep reasons specific; remove entries once fixed. */
        private val EXPECTED_FAILURES: Map<String, String> = emptyMap()
    }
}
