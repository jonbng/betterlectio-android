package dk.betterlectio.android.core.radar

import dk.betterlectio.android.core.radar.Mutations.remove
import dk.betterlectio.android.core.radar.Mutations.removeDataRows
import dk.betterlectio.android.core.radar.Mutations.renameAttribute
import dk.betterlectio.android.core.radar.Mutations.renameClass
import dk.betterlectio.android.core.radar.Mutations.renameHeaders
import dk.betterlectio.android.core.radar.Mutations.renameIdToken
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The corpus is the contract: every radar check runs over every real corpus
 * page and over adversarial copies of them.
 *
 * 1. Every fixture passes its contract (or matches the manifest's
 *    `expectHealth`), parsed by the real Android parser.
 * 2. An empty parse of a page that shows content never passes.
 * 3. An empty-state page (Lectio shows nothing) passes, so a student with no
 *    grades or homework is never reported as a break, and the schedule sync
 *    is never skipped for an empty week.
 * 4. Adversarial mutations (renamed ids, headers, classes) that break the
 *    Android parser are caught; mutations that leave the parse intact raise
 *    no alarm.
 */
class ParseHealthCorpusTest {

    private fun failures(lines: List<String>) = "\n" + lines.joinToString("\n")

    // ── 1. Real fixtures pass ──────────────────────────────────────────

    @Test
    fun every_corpus_page_is_judged_or_listed_as_without_layout() {
        val pages = RadarCorpus.entries.map { it.page }.toSet()
        val unknown = pages - RadarCorpus.RUNNERS.keys - RadarCorpus.PAGES_WITHOUT_LAYOUT
        assertTrue("corpus pages without a radar runner: $unknown", unknown.isEmpty())
        assertTrue("too few judged fixtures", RadarCorpus.judged.size >= 16)
    }

    @Test
    fun every_fixture_passes_its_contract_or_matches_expectHealth() {
        val bad = mutableListOf<String>()
        val reasonNotesSeen = mutableSetOf<String>()
        val resilientSeen = mutableSetOf<String>()
        for (entry in RadarCorpus.judged) {
            val verdict = RadarCorpus.judge(entry)
            val expect = entry.expectHealth
            when {
                expect == null || expect.result == "ok" ->
                    if (!verdict.isOk) bad += "$entry: expected ok, got ${verdict.describe()}"
                expect.result != "fail" -> bad += "$entry: unknown expectHealth result ${expect.result}"
                verdict.isOk -> {
                    val note = RESILIENT_TO_FAIL_FIXTURE[entry.fixture]
                    if (note == null) {
                        bad += "$entry: expected a failure, got ok"
                    } else {
                        resilientSeen += entry.fixture
                        // Ok is only right if the Android parse really is intact: exactly the
                        // same model as on the real page the fixture was derived from.
                        val base = RadarCorpus.judged.firstOrNull { it.fixture == entry.derivedFrom }
                        val counts = RadarCorpus.RUNNERS.getValue(entry.page).parse(entry.html, entry).counts
                        when {
                            base == null -> bad += "$entry: judged ok, but derivedFrom ${entry.derivedFrom} is not a judged fixture"
                            counts.any { it == 0 } -> bad += "$entry: judged ok with an empty parse ($counts); $note"
                            RadarCorpus.model(entry) != RadarCorpus.model(base) ->
                                bad += "$entry: judged ok but the parse differs from ${base.fixture}; $note"
                        }
                    }
                }
                expect.reason != null && verdict.reason != expect.reason -> {
                    val note = REASON_DIFFERS[entry.fixture]
                    if (note == null) bad += "$entry: expected reason ${expect.reason}, got ${verdict.describe()}"
                    else reasonNotesSeen += entry.fixture
                }
            }
        }
        val staleNotes = REASON_DIFFERS.keys - reasonNotesSeen
        assertTrue("REASON_DIFFERS no longer needed, remove: $staleNotes", staleNotes.isEmpty())
        val staleResilient = RESILIENT_TO_FAIL_FIXTURE.keys - resilientSeen
        assertTrue("RESILIENT_TO_FAIL_FIXTURE no longer judged ok, remove: $staleResilient", staleResilient.isEmpty())
        assertTrue(failures(bad), bad.isEmpty())
    }

    @Test
    fun adversarial_fixtures_are_judged() {
        val fail = RadarCorpus.judged.filter { it.expectsFailure }
        assertTrue("too few adversarial fixtures: $fail", fail.size >= 4)
        assertTrue("adversarial fixtures are synthetic", fail.none { it.isReal })
        val caught = fail.filter { !RadarCorpus.judge(it).isOk }
        assertTrue("no adversarial fixture caught: $fail", caught.isNotEmpty())
    }

    @Test
    fun every_real_fixture_parses_rows_and_reads_its_lectio_version() {
        var withRows = 0
        for (entry in RadarCorpus.judged.filter { it.isReal }) {
            val verdict = RadarCorpus.judge(entry)
            // A real empty page (grades 24.031: a new school year) must parse 0 and pass.
            assertEquals("$entry has rows", entry.goldenRows > 0, (verdict.rows ?: 0) > 0)
            if (entry.goldenRows > 0) withRows++
            assertEquals("$entry lectio_version", entry.lectioVersion, verdict.lectioVersion)
        }
        assertTrue("too few fixtures with rows: $withRows", withRows >= 12)
    }

    @Test
    fun a_real_empty_page_with_other_tables_passes() {
        // grades 24.031 has an empty grade table but full diploma and protocol tables:
        // the anchor is on the page and empty, so the radar trusts the 0.
        val empty = RadarCorpus.judged.filter { it.isReal && it.goldenRows == 0 }
        assertTrue("no real empty fixture", empty.isNotEmpty())
        for (entry in empty) {
            val verdict = RadarCorpus.judge(entry)
            assertTrue("$entry: ${verdict.describe()}", verdict.isOk)
            assertTrue("$entry: other tables have content", HtmlSignals.broadNativeRows(RadarCorpus.doc(entry.html)) >= 3)
        }
    }

    // ── 2. Empty parse of a page with content fails ────────────────────

    @Test
    fun an_empty_parse_fails_when_lectio_shows_content() {
        val bad = mutableListOf<String>()
        for (entry in RadarCorpus.judged.filter { it.isReal && it.expectHealth == null && it.goldenRows > 0 }) {
            val runner = RadarCorpus.RUNNERS.getValue(entry.page)
            val verdict = ParserRunEvaluator.evaluate(runner.empty(entry), entry.html)
            if (verdict.isOk) bad += "$entry: empty parse passed"
            if (!verdict.missesContent) bad += "$entry: empty parse not flagged as missing content (${verdict.describe()})"
            val expectedOutcome = if (runner.layout.hasContract) RadarOutcome.ERROR else RadarOutcome.SUSPECT_EMPTY
            if (verdict.outcome != expectedOutcome) bad += "$entry: expected ${expectedOutcome.wire}, got ${verdict.describe()}"
        }
        assertTrue(failures(bad), bad.isEmpty())
    }

    // ── 3. Empty-state pages pass ──────────────────────────────────────

    private val emptyState: Map<String, (Document) -> Unit> = mapOf(
        "schedule-week" to { d -> remove(d, "a.s2skemabrik") },
        "grades-report" to { d -> removeDataRows(d, "#s_m_Content_Content_karakterView_KarakterGV") },
        "fravaer-overview" to { d -> removeDataRows(d, "table[id$=SFTabStudentAbsenceDataTable]") },
        "fravaer-aarsager" to { d ->
            removeDataRows(d, "#s_m_Content_Content_FatabAbsenceFravaerGV, #s_m_Content_Content_FatabMissingAarsagerGV")
        },
        "lektier" to { d -> removeDataRows(d, "#s_m_Content_Content_MaterialLektieOverblikGV") },
        "opgaver-list" to { d -> removeDataRows(d, "#s_m_Content_Content_ExerciseGV") },
    )

    @Test
    fun an_empty_state_page_passes_and_never_blocks_a_sync() {
        assertEquals(RadarCorpus.RUNNERS.keys, emptyState.keys)
        val bad = mutableListOf<String>()
        for (entry in RadarCorpus.judged.filter { it.isReal }) {
            val doc = RadarCorpus.doc(entry.html)
            emptyState.getValue(entry.page)(doc)
            val html = RadarCorpus.html(doc)
            val verdict = RadarCorpus.judge(entry, html)
            if (!verdict.isOk) bad += "$entry: empty-state page judged ${verdict.describe()}"
            if (verdict.missesContent) bad += "$entry: empty-state page would skip a sync"
            if (verdict.rows != 0) {
                bad += "$entry: empty-state page still parsed ${verdict.rows} rows (mutation did not empty it)"
            }
        }
        assertTrue(failures(bad), bad.isEmpty())
    }

    // ── 4. Adversarial mutations ───────────────────────────────────────

    /**
     * A simulated Lectio change. [breaks]: it is meant to break the Android
     * parser (its fallbacks included) wherever its target has rows; the test
     * checks that it really does, so the suite keeps its teeth. Every mutation,
     * breaking or not, must be judged right: a broken parse is never `ok`, an
     * unchanged parse always is.
     */
    private class Mutation(val id: String, val breaks: Boolean, val apply: (Document) -> Unit)

    private val mutations: Map<String, List<Mutation>> = mapOf(
        "schedule-week" to listOf(
            Mutation("grid class renamed", breaks = true) { renameClass(it, "s2skema", "s2grid") },
            Mutation("brick classes renamed", breaks = true) {
                renameClass(it, "s2brik", "s2box")
                renameClass(it, "s2bgbox", "s2bg")
            },
            Mutation("tooltip attribute renamed", breaks = false) {
                renameAttribute(it, "a.s2skemabrik", "data-tooltip", "data-title")
            },
            Mutation("day attribute renamed", breaks = false) {
                renameAttribute(it, "td[data-date]", "data-date", "data-day")
            },
        ),
        "grades-report" to listOf(
            // Unlike the extension, the Android parser falls back to any table id
            // containing "Karakter", so only a rename without it breaks the parse.
            Mutation("grade table id renamed (fallback still finds it)", breaks = false) {
                renameIdToken(it, "karakterView_KarakterGV", "karakterView_GradeGrid")
            },
            Mutation("grade table id renamed", breaks = true) {
                renameIdToken(it, "karakterView_KarakterGV", "gradeView_GradeGrid")
            },
            Mutation("grade table id + headers renamed", breaks = true) {
                renameIdToken(it, "karakterView_KarakterGV", "gradeView_GradeGrid")
                renameHeaders(it)
            },
            Mutation("headers renamed", breaks = false) { renameHeaders(it) },
            Mutation("header cell class renamed", breaks = false) {
                renameClass(it, "OnlyDesktop", "OnlyWide", "#s_m_Content_Content_karakterView_KarakterGV th.OnlyDesktop")
            },
        ),
        "fravaer-overview" to listOf(
            Mutation("hold table id renamed", breaks = true) {
                renameIdToken(it, "SFTabStudentAbsenceDataTable", "SFTabStudentFravaerGrid")
            },
            Mutation("hold table id + headers renamed", breaks = true) {
                renameIdToken(it, "SFTabStudentAbsenceDataTable", "SFTabStudentFravaerGrid")
                renameHeaders(it)
            },
            Mutation("headers renamed", breaks = false) { renameHeaders(it) },
        ),
        "fravaer-aarsager" to listOf(
            Mutation("missing-reasons table id renamed", breaks = true) {
                renameIdToken(it, "FatabMissingAarsagerGV", "FatabMissingGrid")
            },
            Mutation("both table ids renamed", breaks = true) {
                renameIdToken(it, "FatabAbsenceFravaerGV", "FatabRegistreringGrid")
                renameIdToken(it, "FatabMissingAarsagerGV", "FatabMissingGrid")
            },
            Mutation("headers renamed", breaks = false) { renameHeaders(it) },
        ),
        "lektier" to listOf(
            Mutation("table id renamed", breaks = true) {
                renameIdToken(it, "MaterialLektieOverblikGV", "MaterialHomeworkGrid")
            },
            Mutation("headers renamed", breaks = false) { renameHeaders(it) },
        ),
        "opgaver-list" to listOf(
            // The Android parser finds the assignment table by another route too.
            Mutation("table id renamed", breaks = false) { renameIdToken(it, "ExerciseGV", "AssignmentGrid") },
            Mutation("headers renamed", breaks = false) { renameHeaders(it) },
        ),
    )

    /** Some parsed count lost all its rows, or under half of a list of ≥ 4. */
    private fun broke(before: List<Int>, after: List<Int>): Boolean = before.zip(after).any { (b, a) ->
        (b > 0 && a == 0) || (b >= PARTIAL_MIN_NATIVE_ROWS && a < b * PARTIAL_MIN_SHARE)
    }

    @Test
    fun adversarial_mutations_are_caught_and_harmless_ones_pass() {
        assertEquals(RadarCorpus.RUNNERS.keys, mutations.keys)
        val bad = mutableListOf<String>()
        var caught = 0
        val blind = mutableListOf<String>()
        for (entry in RadarCorpus.judged.filter { it.isReal && it.expectHealth == null }) {
            val runner = RadarCorpus.RUNNERS.getValue(entry.page)
            val before = runner.parse(RadarCorpus.html(RadarCorpus.doc(entry.html)), entry).counts
            for (mutation in mutations.getValue(entry.page)) {
                val doc = RadarCorpus.doc(entry.html)
                mutation.apply(doc)
                val html = RadarCorpus.html(doc)
                val input = runner.parse(html, entry)
                val verdict = ParserRunEvaluator.evaluate(input, html)
                val after = input.counts
                val label = "$entry: ${mutation.id} (counts $before → $after)"
                val targetHasRows = before.all { it > 0 }
                when {
                    broke(before, after) && verdict.isOk -> {
                        // The one accepted blind spot: a page without a contract whose anchor
                        // is gone and that shows under BROAD_CONTENT_MIN_ROWS rows anywhere.
                        val anchorGone = HtmlSignals.anchorTables(doc, input.anchors).isEmpty()
                        if (!runner.layout.hasContract && anchorGone &&
                            HtmlSignals.broadNativeRows(doc) < HtmlSignals.BROAD_CONTENT_MIN_ROWS
                        ) {
                            blind += label
                        } else {
                            bad += "$label: parse broke but the radar passed"
                        }
                    }
                    broke(before, after) -> caught++
                    // A real empty page whose anchor was renamed: the radar can't know the
                    // page is empty, and an anchor rename is exactly what it should report.
                    after == before && before.all { it == 0 } && verdict.outcome == RadarOutcome.SUSPECT_EMPTY &&
                        HtmlSignals.anchorTables(doc, input.anchors).isEmpty() -> Unit
                    after == before && !verdict.isOk -> bad += "$label: parse intact but judged ${verdict.describe()}"
                    mutation.breaks && targetHasRows && after == before ->
                        bad += "$label: meant to break the parser but the parse is unchanged (fix the mutation)"
                }
            }
        }
        assertTrue("too few breaking mutations caught: $caught", caught >= 15)
        assertTrue("blind spots grew:\n" + blind.joinToString("\n"), blind.size <= 2)
        assertTrue(failures(bad), bad.isEmpty())
    }

    @Test
    fun a_day_attribute_rename_is_judged_by_all_bricks() {
        // Without td[data-date] the per-day route is blind; the whole-page brick
        // count still catches a parse that lost most lessons.
        val entry = RadarCorpus.judged.filter { it.page == "schedule-week" && it.isReal }
            .maxBy { PageContracts.scheduleNativeBricks(RadarCorpus.doc(it.html)) }
        val doc = RadarCorpus.doc(entry.html)
        renameAttribute(doc, "td[data-date]", "data-date", "data-day")
        val native = PageContracts.scheduleNativeBricks(doc)
        assertTrue("$entry bricks $native", native >= 6)
        assertEquals(PageHealth.Ok, PageContracts.checkSchedule(doc, mapOf(java.time.LocalDate.of(2026, 1, 5) to native)))
        val lost = PageContracts.checkSchedule(doc, mapOf(java.time.LocalDate.of(2026, 1, 5) to native / 3))
        assertEquals("skema_bricks_partial", (lost as PageHealth.Failure).reason)
        assertEquals("skema_bricks_empty", (PageContracts.checkSchedule(doc, emptyMap()) as PageHealth.Failure).reason)
    }

    @Test
    fun an_anchor_with_rows_catches_even_a_one_row_page() {
        // Present anchor, rows in it, parse returned nothing: suspect even below the broad bar.
        for (entry in RadarCorpus.judged.filter { it.page == "lektier" && it.isReal && it.goldenRows > 0 }) {
            val verdict = ParserRunEvaluator.evaluate(RadarInputs.lektier(emptyList()), entry.html)
            assertEquals("$entry", RadarOutcome.SUSPECT_EMPTY, verdict.outcome)
            assertEquals("$entry", "lektier_rows_empty", verdict.reason)
        }
    }

    @Test
    fun a_whole_week_lost_by_the_parser_skips_the_schedule_sync() {
        for (entry in RadarCorpus.judged.filter { it.page == "schedule-week" && it.isReal }) {
            val doc = RadarCorpus.doc(entry.html)
            renameClass(doc, "s2skema", "s2grid")
            val verdict = RadarCorpus.judge(entry, RadarCorpus.html(doc))
            assertEquals("$entry", RadarOutcome.ERROR, verdict.outcome)
            assertEquals("$entry", "skema_bricks_empty", verdict.reason)
            assertTrue("$entry", verdict.missesContent)
        }
    }

    @Test
    fun a_parse_that_is_only_partial_still_syncs() {
        // Partial (one brick lost on a day) is reported but must not stop the sync:
        // a false partial would silently freeze the student's calendar feed.
        val entry = RadarCorpus.judged.first { it.page == "schedule-week" && it.isReal }
        val failure = ParserRunVerdict(
            layout = RadarLayout.SKEMA_WEEK,
            outcome = RadarOutcome.ERROR,
            source = RadarSource.CONTRACT,
            check = "skema_bricks",
            kind = HealthKind.PARTIAL.wire,
            reason = "skema_bricks_partial",
        )
        assertFalse("$entry", failure.missesContent)
    }

    private fun ParserRunVerdict.describe() =
        "${outcome.wire}/${source?.wire}/${reason} rows=$rows native=$nativeRows"

    private companion object {
        /**
         * fixture → note: an `expectHealth: fail` fixture the Android radar
         * catches, but under another reason code than the manifest's (SCHEMA.md:
         * platforms with other codes compare `result` only). Still asserted not
         * healthy; an entry that stops being needed fails as stale.
         */
        val REASON_DIFFERS: Map<String, String> = emptyMap()

        /**
         * fixture → note: an `expectHealth: fail` fixture whose markup change the
         * Android parser reads through a fallback, so the page is not broken on
         * Android and `ok` is the right verdict (a failure here would be a false
         * alarm). Accepted only while the parse is intact: the same parsed model as
         * the real page it was derived from; the matching in-test mutations below
         * are `breaks = false` for the same reason.
         */
        val RESILIENT_TO_FAIL_FIXTURE: Map<String, String> = mapOf(
            "fixtures/grades-report/24.092-synthetic-adversarial-table-id.html" to
                "GradeParser falls back to any table id containing \"Karakter\" (karakterView_GradeGrid still has it)",
            "fixtures/opgaver-list/24.092-synthetic-adversarial-table-id.html" to
                "AssignmentParser falls back to the page's first table, which is the assignment table here",
            "fixtures/fravaer-overview/24.092-synthetic-adversarial-header.html" to
                "AbsenceParser.parseOverview finds the hold table by id; \"Periode (ny)\"/\"Opgjort (ny)\" still match its header checks",
        )
    }
}

private val RadarLayout.hasContract: Boolean
    get() = this != RadarLayout.LEKTIER && this != RadarLayout.OPGAVER
