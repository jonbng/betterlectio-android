package dk.betterlectio.android.feature.absence

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Radar F3: a fravær page the app cannot read must show an error state with
 * no numbers. Never "0 %", which a student would read as "no absence".
 */
class AbsencePresentationTest {

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("test-corpus/fixtures/fravaer-overview/$name")!!
            .bufferedReader(Charsets.UTF_8).readText()

    /** Builds the overview exactly like [AbsenceRepository.loadOverview] does. */
    private fun overviewOf(html: String): AbsenceOverview {
        val totals = AbsenceParser.parseTotals(html)
        return AbsenceOverview(
            teams = AbsenceParser.parseOverview(html),
            registrations = emptyList(),
            attendanceAbsencePercent = totals.regular.assessedPercent,
            writtenAbsencePercent = totals.written.assessedPercent,
            totals = totals,
        )
    }

    private fun mutate(html: String, block: (org.jsoup.nodes.Document) -> Unit): String =
        Jsoup.parse(html).also(block).outerHtml()

    private fun assertNoNumbers(overview: AbsenceOverview) {
        assertTrue(overview.teams.isEmpty())
        assertNull(overview.attendanceAbsencePercent)
        assertNull(overview.writtenAbsencePercent)
        assertFalse(overview.totals.hasAnyMetric)
        val dual = AbsenceSummary.dual(overview)
        assertNull(dual.regularFraction)
        assertNull(dual.writtenFraction)
        assertEquals("—", AbsencePresentation.percentLabel(dual.regularFraction))
        assertNull(AbsencePresentation.warningFromOverview(overview))
    }

    @Test
    fun missing_absence_table_yields_null_and_an_error_state_not_zero_percent() {
        for (name in listOf("24.031-real.html", "24.092-real.html", "24.092-synthetic-4cell.html")) {
            // Lectio reshapes the page: neither the hold table nor the summary island is left.
            val html = mutate(fixture(name)) { doc ->
                doc.select("table[id$=SFTabStudentAbsenceDataTable], [id$=FravaerSamlet_Samletfravaer_pa]").remove()
            }
            val overview = overviewOf(html)
            assertEquals(false, overview.totals.holdTableFound)
            assertNoNumbers(overview)
            assertEquals(name, AbsenceOverviewState.PARSE_MISS, AbsencePresentation.overviewState(overview))
        }
    }

    @Test
    fun a_lookalike_absence_table_is_not_parsed() {
        // The removed `table[id*=Absence]` fallback would have read this renamed table.
        val html = mutate(fixture("24.092-real.html")) { doc ->
            doc.select("[id$=FravaerSamlet_Samletfravaer_pa]").remove()
            val table = doc.selectFirst("table[id$=SFTabStudentAbsenceDataTable]")!!
            table.attr("id", table.id().replace("SFTabStudentAbsenceDataTable", "StudentAbsenceGrid"))
        }
        assertTrue(Jsoup.parse(html).selectFirst("table[id*=Absence]") != null)
        val overview = overviewOf(html)
        assertNoNumbers(overview)
        assertEquals(AbsenceOverviewState.PARSE_MISS, AbsencePresentation.overviewState(overview))
        // The cause tables are no longer guessed from any table either.
        assertTrue(AbsenceParser.parseRegistrations(html).isEmpty())
    }

    @Test
    fun hold_rows_without_a_single_number_are_a_parse_miss() {
        // The table is still there but Lectio moved every value: rows parse, numbers don't.
        val html = mutate(fixture("24.092-real.html")) { doc ->
            doc.select("[id$=FravaerSamlet_Samletfravaer_pa]").remove()
            val table = doc.selectFirst("table[id$=SFTabStudentAbsenceDataTable]")!!
            table.select("td").forEach { td -> if (td.elementSiblingIndex() > 0) td.text("x").removeAttr("title") }
            table.select("[title]").forEach { it.removeAttr("title") }
        }
        val overview = overviewOf(html)
        assertTrue(overview.teams.isNotEmpty())
        assertTrue(overview.teams.none { it.hasAnyMetric })
        assertEquals(AbsenceOverviewState.PARSE_MISS, AbsencePresentation.overviewState(overview))
        assertNull(AbsenceSummary.dual(overview).regularFraction)
        assertTrue(AbsenceChartSeries.fromTeams(overview.teams).isEmpty())
        assertNull(AbsencePresentation.warningFromOverview(overview))
    }

    @Test
    fun an_empty_hold_table_is_an_empty_state_not_an_error() {
        val html = mutate(fixture("24.092-real.html")) { doc ->
            doc.select("[id$=FravaerSamlet_Samletfravaer_pa]").remove()
            doc.select("table[id$=SFTabStudentAbsenceDataTable] tr").filter { it.select("th").isEmpty() }.forEach { it.remove() }
        }
        val overview = overviewOf(html)
        assertEquals(true, overview.totals.holdTableFound)
        assertEquals(AbsenceOverviewState.EMPTY, AbsencePresentation.overviewState(overview))
    }

    @Test
    fun summary_island_alone_still_shows_lectios_numbers() {
        val html = mutate(fixture("24.092-real.html")) { doc ->
            doc.select("table[id$=SFTabStudentAbsenceDataTable]").remove()
        }
        val overview = overviewOf(html)
        assertEquals(AbsenceOverviewState.READY, AbsencePresentation.overviewState(overview))
        assertNotNull(AbsenceSummary.dual(overview).regularFraction)
    }

    @Test
    fun every_real_fixture_is_ready_with_numbers() {
        for (name in listOf("24.031-real.html", "24.092-real.html", "24.092-synthetic-4cell.html")) {
            val overview = overviewOf(fixture(name))
            assertEquals(name, AbsenceOverviewState.READY, AbsencePresentation.overviewState(overview))
            assertTrue(name, overview.teams.isNotEmpty())
            assertNotNull(name, AbsenceSummary.dual(overview).regularFraction)
        }
    }

    @Test
    fun demo_overview_is_ready() {
        assertEquals(AbsenceOverviewState.READY, AbsencePresentation.overviewState(DemoAbsenceState().overview()))
    }

    @Test
    fun an_overview_without_page_provenance_and_without_numbers_is_a_parse_miss() {
        assertEquals(
            AbsenceOverviewState.PARSE_MISS,
            AbsencePresentation.overviewState(AbsenceOverview(teams = emptyList())),
        )
    }

    @Test
    fun percent_label_shows_a_dash_for_unknown_and_keeps_a_real_zero() {
        assertEquals("—", AbsencePresentation.percentLabel(null))
        assertEquals("%.1f%%".format(0.0), AbsencePresentation.percentLabel(0.0))
        assertEquals("%.1f%%".format(12.5), AbsencePresentation.percentLabel(0.125))
    }

    @Test
    fun unknown_values_never_trigger_a_warning() {
        assertNull(AbsencePresentation.warningMessage(null, null))
        assertNotNull(AbsencePresentation.warningMessage(null, 16.0))
        assertNotNull(AbsencePresentation.warningMessage(11.0, null))
        assertNull(AbsencePresentation.warningMessage(2.0, 3.0))
    }

    @Test
    fun written_display_share_prefers_lectios_percent_then_the_fraction() {
        val pctRow = AbsenceTeamRow("Ma", null, null, null, null, 0.04, assignmentFinalTime = AbsenceFraction(1.0, 10.0))
        assertEquals(0.04, pctRow.assignmentFinalDisplayPercent!!, 1e-9)
        val fractionRow = pctRow.copy(assignmentFinalPercent = null)
        assertEquals(0.1, fractionRow.assignmentFinalDisplayPercent!!, 1e-9)
        assertNull(fractionRow.copy(assignmentFinalTime = AbsenceFraction(0.0, 0.0)).assignmentFinalDisplayPercent)
        assertNull(fractionRow.copy(assignmentFinalTime = null).assignmentFinalDisplayPercent)
    }

    @Test
    fun subject_breakdown_ignores_registrations_without_a_percent() {
        val regs = listOf(
            AbsenceRegistration("1", null, "1x MA", "", "Fravær", percent = 0.5),
            AbsenceRegistration("2", null, "1x MA", "", "Fravær", percent = null),
        )
        val ma = AbsencePresentation.subjectBreakdown(regs).single()
        assertEquals(2, ma.totalEntries)
        assertEquals(50.0, ma.averagePercent, 1e-9)
    }
}
