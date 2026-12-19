package dk.betterlectio.android.feature.absence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AbsenceParserTest {
    @Test
    fun ignores_tables_that_are_not_lectios_cause_tables() {
        // Before radar F3 any <table> was parsed as registrations; a lookalike
        // table must not turn into plausible garbage.
        val html = """
            <table id="s_m_Content_Content_SomeAbsenceTable">
              <tr><th>Dato</th><th>Hold</th><th>Årsag</th><th>Status</th></tr>
              <tr><td>01/07-2026</td><td>Fy B</td><td>Syg</td><td>Godkendt</td></tr>
            </table>
        """.trimIndent()
        assertTrue(AbsenceParser.parseRegistrations(html).isEmpty())
    }

    @Test
    fun parses_fatab_registration_with_edit_id_and_tooltip() {
        val html = """
            <table id="s_m_Content_Content_FatabAbsenceFravaerGV">
              <tr><th>Uge</th><th>Aktivitet</th><th>%</th><th>Type</th><th>Reg</th><th>Bem</th><th>Årsag</th><th>Edit</th></tr>
              <tr>
                <td>11</td>
                <td><a class="s2skemabrik" href="?absid=9"
                    data-tooltip="Ideologier
10/10-2025 08:10 til 09:50
Hold: 1g4 da
Lærer: Karl (Ka)
Lokale: 24">fr 10/10 1. modul - 1g4 da • Ka • 24</a></td>
                <td>100%</td>
                <td>Fravær</td>
                <td>01/07-2026 10:00
Ka</td>
                <td>bemærk</td>
                <td>Sygdom
note her</td>
                <td><a href="fravaer_aarsag.aspx?id=7788&amp;atype=aa">ret</a></td>
              </tr>
            </table>
        """.trimIndent()
        val regs = AbsenceParser.parseRegistrations(html)
        assertEquals(1, regs.size)
        assertEquals("7788", regs[0].id)
        assertEquals("Sygdom", regs[0].cause)
        assertEquals("Fravær", regs[0].status)
        assertEquals("1g4 da", regs[0].team)
        assertEquals("Ka", regs[0].teacher)
        assertEquals("24", regs[0].room)
        assertEquals("Ideologier", regs[0].lessonTitle)
        assertEquals("bemærk", regs[0].remark)
        assertEquals("note her", regs[0].note)
        assertEquals(1.0, regs[0].percent!!, 0.001)
        assertFalse(regs[0].isApproved)
        assertFalse(regs[0].missingCause)
    }

    @Test
    fun parses_missing_reasons_table() {
        val html = """
            <table id="s_m_Content_Content_FatabMissingAarsagerGV">
              <tr><th>Uge</th><th>Aktivitet</th><th>%</th><th>Type</th><th>Reg</th></tr>
              <tr>
                <td>12</td>
                <td><a class="s2skemabrik" href="?absid=42"
                    data-tooltip="Hold: 1x MA">modul</a></td>
                <td>50%</td>
                <td>Fravær</td>
                <td>02/07-2026 09:00</td>
              </tr>
            </table>
        """.trimIndent()
        val regs = AbsenceParser.parseRegistrations(html)
        assertEquals(1, regs.size)
        assertEquals("42", regs[0].id)
        assertTrue(regs[0].missingCause)
        assertEquals("1x MA", regs[0].team)
        assertEquals(0.5, regs[0].percent!!, 0.001)
    }

    @Test
    fun overview_parses_percent_and_team() {
        val html = """
            <table id="s_m_Content_Content_SFTabStudentAbsenceDataTable">
              <tr><th></th></tr><tr><th></th></tr><tr><th></th></tr>
              <tr>
                <td><a href="?holdelementid=123">Ma A</a></td>
                <td>5%</td><td>1/20</td>
                <td>10%</td><td>2/20</td>
                <td>0%</td><td>0/0</td>
                <td>0%</td><td>0/0</td>
              </tr>
              <tr><td>Total</td></tr>
            </table>
        """.trimIndent()
        val teams = AbsenceParser.parseOverview(html)
        assertEquals(1, teams.size)
        assertEquals("Ma A", teams[0].team)
        assertEquals("HE123", teams[0].teamId)
        assertEquals(0.05, teams[0].regularCurrentPercent!!, 0.001)
    }

    @Test
    fun parses_lectio_24_031_overview_and_totals() {
        val html = """
            <table id="s_m_Content_Content_ElevUpdatePanel_FravaerOversigt_SFTabStudentAbsenceDataTable">
              <tr><th rowspan="3">Hold</th><th colspan="2">Almindeligt fravær</th><th colspan="2">Skriftligt fravær</th></tr>
              <tr><th>Periode</th><th>Opgjort</th><th>Periode</th><th>Opgjort</th></tr>
              <tr><th>Moduler</th><th>Procent</th><th>Elevtid</th><th>Procent</th></tr>
              <tr><td><a href="?holdelementid=123">Ma A</a></td><td><span title="Opgjort: 9,1% 1/11 Periode: 11,1% 1/9">1/9</span></td><td>9,1%</td><td><span title="Opgjort: 0,0% 0/8 Periode: 0,0% 0/8">0/8</span></td><td>0,0%</td></tr>
              <tr><td><b>Samlet</b></td><td>6/69</td><td><b>8,0%</b></td><td>0/19</td><td><b>0,0%</b></td></tr>
            </table>
        """.trimIndent()

        val teams = AbsenceParser.parseOverview(html)
        val summary = AbsenceParser.parseSummaryPercents(html)
        assertEquals(1, teams.size)
        assertEquals(0.111, teams[0].regularCurrentPercent!!, 0.001)
        assertEquals(0.091, teams[0].regularFinalPercent!!, 0.001)
        assertEquals(1.0, teams[0].regularCurrentModules!!.current, 0.001)
        assertEquals(9.0, teams[0].regularCurrentModules!!.total, 0.001)
        assertEquals(11.0, teams[0].regularFinalModules!!.total, 0.001)
        assertEquals(0.08, summary.first!!, 0.001)
        assertEquals(0.0, summary.second!!, 0.001)
    }

    @Test
    fun parses_expanded_overview_by_metric_semantics() {
        val html = """
            <div id="x_FravaerSamlet_Samletfravaer_pa">
              <span class="title-large">11,5%</span><span class="title-large">0,0%</span>
            </div>
            <table id="x_SFTabStudentAbsenceDataTable">
              <tr><th rowspan="3">Hold</th><th colspan="4">Almindeligt fravær</th><th colspan="4">Skriftligt fravær</th></tr>
              <tr><th colspan="2">Periode</th><th colspan="2">Opgjort</th><th colspan="2">Periode</th><th colspan="2">Opgjort</th></tr>
              <tr><th>Moduler</th><th>Procent</th><th>Moduler</th><th>Procent</th><th>Elevtid</th><th>Procent</th><th>Elevtid</th><th>Procent</th></tr>
              <tr>
                <td><a href="?holdelementid=123">Ma A</a></td>
                <td><span title="Opgjort: 8,3% 1/12 Periode: 25,0% 1/4 For året: 1,7% 1/60">1/4</span></td>
                <td>25,0%</td><td>1/12</td><td>8,3%</td>
                <td><span title="Opgjort: 0,0% 0/9 Periode: 0,0% 0/3 For året: 0,0% 0/25">0/3</span></td>
                <td>0,0%</td><td>0/9</td><td>0,0%</td>
              </tr>
              <tr>
                <td><b>Samlet</b></td>
                <td><span title="Opgjort: 11,5% 16,5/144 Periode: 14,0% 7/50 For året: 3,2% 16,5/521">7/50</span></td>
                <td>14,0%</td><td>16,5/144</td><td>11,5%</td>
                <td><span title="Opgjort: 0,0% 0/51 Periode: 0,0% 0/29 For året: 0,0% 0/223,5">0/29</span></td>
                <td>0,0%</td><td>0/51</td><td>0,0%</td>
              </tr>
            </table>
        """.trimIndent()

        val team = AbsenceParser.parseOverview(html).single()
        val totals = AbsenceParser.parseTotals(html)
        assertEquals(0.25, team.regularCurrentPercent!!, 0.001)
        assertEquals(0.083, team.regularFinalPercent!!, 0.001)
        assertEquals(0.017, team.regularYearPercent!!, 0.001)
        assertEquals(0.14, totals.regular.periodPercent!!, 0.001)
        assertEquals(0.115, totals.regular.assessedPercent!!, 0.001)
        assertEquals(0.032, totals.regular.yearPercent!!, 0.001)
        assertEquals(0.0, totals.written.assessedPercent!!, 0.001)
    }

    @Test
    fun parses_lectio_24_092_single_column_written_group() {
        // 24.092: "Skriftligt fravær" has one column (Opgjort / Elevtid), so rows are 4 cells.
        val html = """
            <table id="x_SFTabStudentAbsenceDataTable">
              <tr><th rowspan="3">Hold</th><th colspan="2">Almindeligt fravær</th><th colspan="1">Skriftligt fravær</th></tr>
              <tr><th>Periode</th><th>Opgjort</th><th>Opgjort</th></tr>
              <tr><th>Moduler</th><th>Procent</th><th>Elevtid</th></tr>
              <tr>
                <td><a href="?holdelementid=123">Ma A</a></td>
                <td><span title="Opgjort: 10,0% 2/20 Periode: 25,0% 1/4 For året: 2,5% 2/80">1/4</span></td>
                <td>10,0%</td>
                <td><span title="Opgjort: 5,0% 1/20 Periode: 12,5% 1/8 For året: 1,0% 1/100">1/20</span></td>
              </tr>
              <tr>
                <td><a href="?holdelementid=456">Fy B</a></td>
                <td>0/6</td><td>0,0%</td><td>3/12</td>
              </tr>
              <tr><td>Ej hold</td><td>0/0</td><td>0,0%</td><td>0/0</td></tr>
              <tr>
                <td><b>Samlet</b></td>
                <td><span title="Opgjort: 8,0% 4/50 Periode: 10,0% 2/20">2/20</span></td>
                <td><b>8,0%</b></td>
                <td><span title="Opgjort: 4,0% 2/50 Periode: 5,0% 1/20">2/50</span></td>
              </tr>
            </table>
        """.trimIndent()

        val teams = AbsenceParser.parseOverview(html)
        assertEquals(listOf("Ma A", "Fy B"), teams.map { it.team })

        val ma = teams[0]
        assertEquals("HE123", ma.teamId)
        assertEquals(0.25, ma.regularCurrentPercent!!, 0.001)
        assertEquals(0.10, ma.regularFinalPercent!!, 0.001)
        assertEquals(0.05, ma.assignmentFinalPercent!!, 0.001)
        assertEquals(1.0, ma.assignmentFinalTime!!.current, 0.001)
        assertEquals(20.0, ma.assignmentFinalTime!!.total, 0.001)
        assertEquals(0.125, ma.assignmentCurrentPercent!!, 0.001)
        assertEquals(8.0, ma.assignmentCurrentTime!!.total, 0.001)

        // No tooltip: the lone written fraction is "Opgjort", not "Periode".
        val fy = teams[1]
        assertEquals(0.0, fy.regularFinalPercent!!, 0.001)
        assertEquals(6.0, fy.regularCurrentModules!!.total, 0.001)
        assertEquals(12.0, fy.assignmentFinalTime!!.total, 0.001)
        // Lectio shows no written %: the parser leaves it missing (null, not 0), display derives it.
        assertNull(fy.assignmentFinalPercent)
        assertEquals(0.25, fy.assignmentFinalDisplayPercent!!, 0.001)
        assertNull(fy.assignmentCurrentTime)
        assertNull(fy.assignmentCurrentPercent)
        // Without tooltips the Periode % is not on the page either.
        assertNull(fy.regularCurrentPercent)

        val totals = AbsenceParser.parseTotals(html)
        assertEquals(0.10, totals.regular.periodPercent!!, 0.001)
        assertEquals(0.08, totals.regular.assessedPercent!!, 0.001)
        assertEquals(0.04, totals.written.assessedPercent!!, 0.001)
        assertEquals(50.0, totals.written.assessedAmount!!.total, 0.001)
    }

    private val layout24092Header = """
        <tr><th rowspan="3">Hold</th><th colspan="2">Almindeligt fravær</th><th colspan="1">Skriftligt fravær</th></tr>
        <tr><th>Periode</th><th>Opgjort</th><th>Opgjort</th></tr>
        <tr><th>Moduler</th><th>Procent</th><th>Elevtid</th></tr>
    """.trimIndent()

    @Test
    fun empty_periode_cell_still_reads_tooltip() {
        // Real 24.092: no visible fraction in the row, only the Opgjort % cell carries a tooltip.
        val html = """
            <table id="x_SFTabStudentAbsenceDataTable">
              $layout24092Header
              <tr>
                <td><a href="?holdelementid=789">2v UN</a></td>
                <td></td>
                <td><span title="2v UN
Opgjort: 21,2%  7/33
Periode: 0,0%  0/0
For året: 11,7%  7/60">21,2%</span></td>
                <td></td>
              </tr>
            </table>
        """.trimIndent()

        val row = AbsenceParser.parseOverview(html).single()
        assertEquals("HE789", row.teamId)
        assertEquals(0.212, row.regularFinalPercent!!, 0.001)
        assertEquals(7.0, row.regularFinalModules!!.current, 0.001)
        assertEquals(33.0, row.regularFinalModules!!.total, 0.001)
        // The tooltip really says "Periode: 0,0%  0/0": a read 0, not a missing value.
        assertEquals(0.0, row.regularCurrentPercent!!, 0.001)
        assertEquals(AbsenceFraction(0.0, 0.0), row.regularCurrentModules)
        assertEquals(0.117, row.regularYearPercent!!, 0.001)
        assertEquals(60.0, row.regularYearModules!!.total, 0.001)
        // The written cell is empty and has no tooltip: unknown, not 0 %.
        assertNull(row.assignmentFinalPercent)
        assertNull(row.assignmentFinalTime)
        assertNull(row.assignmentFinalDisplayPercent)
    }

    @Test
    fun row_without_tooltips_keeps_opgjort_out_of_periode() {
        val html = """
            <table id="x_SFTabStudentAbsenceDataTable">
              $layout24092Header
              <tr>
                <td><a href="?holdelementid=321">1a Fy</a></td>
                <td>1/8</td><td>2,9%</td><td>1,5/15</td>
              </tr>
            </table>
        """.trimIndent()

        val row = AbsenceParser.parseOverview(html).single()
        // Periode: only the visible fraction; the Opgjort % must not leak into it.
        assertNull(row.regularCurrentPercent)
        assertEquals(1.0, row.regularCurrentModules!!.current, 0.001)
        assertEquals(8.0, row.regularCurrentModules!!.total, 0.001)
        // Opgjort: only the visible %; the Periode fraction must not leak into it.
        assertEquals(0.029, row.regularFinalPercent!!, 0.001)
        assertNull(row.regularFinalModules)
        assertEquals(1.5, row.assignmentFinalTime!!.current, 0.001)
        assertEquals(15.0, row.assignmentFinalTime!!.total, 0.001)
        assertNull(row.assignmentCurrentTime)
        assertNull(row.regularYearPercent)
    }

    @Test
    fun merges_missing_reason_subset_without_duplicate_registrations() {
        val row = """
          <td>43</td><td><a class="s2skemabrik" data-tooltip="Hold: 2v En" data-brikid="ABS1">modul</a></td>
          <td>Fravær 100%</td><td>22/10-2026 PC</td><td></td><td>(Mangler årsag)</td>
          <td><a href="fravaer_aarsag.aspx?id=99">ret</a></td>
        """.trimIndent()
        val html = """
          <table id="s_m_Content_Content_FatabAbsenceFravaerGV"><tr>$row</tr></table>
          <table id="s_m_Content_Content_FatabMissingAarsagerGV"><tr>
            <td>43</td><td><a class="s2skemabrik" data-tooltip="Hold: 2v En">modul</a></td>
            <td>Fravær 100%</td><td></td><td><a href="fravaer_aarsag.aspx?id=99">ret</a></td>
          </tr></table>
        """.trimIndent()

        val registrations = AbsenceParser.parseRegistrations(html)
        assertEquals(1, registrations.size)
        assertTrue(registrations.single().missingCause)
        assertEquals("", registrations.single().cause)
    }

    @Test
    fun parses_lectio_24_031_merged_registration_cell() {
        val html = """
            <table id="s_m_Content_Content_FatabAbsenceFravaerGV">
              <tr><th>Uge</th><th>Aktivitet</th><th>Fravær</th><th>Registreret</th><th>Bemærkning</th><th>Fraværsårsag</th><th></th></tr>
              <tr>
                <td class="OnlyDesktop">36</td>
                <td><a class="s2skemabrik" href="?absid=9" data-tooltip="4/9-2026 10:05 til 11:45&#10;Hold: 2v FF">fr 4/9 2. modul - 2v FF</a></td>
                <td class="OnlyDesktop">Godskrevet 100%</td>
                <td class="OnlyDesktop">4/9-2026 HD</td>
                <td class="OnlyDesktop">bemærk</td>
                <td class="OnlyDesktop">Sygdom<br>note her</td>
                <td class="OnlyDesktop"><a href="fravaer_aarsag.aspx?id=81975970642">ret</a></td>
              </tr>
            </table>
        """.trimIndent()

        val entry = AbsenceParser.parseRegistrations(html).single()
        assertEquals("81975970642", entry.id)
        assertEquals("Godskrevet", entry.status)
        assertEquals(1.0, entry.percent!!, 0.001)
        assertEquals("Sygdom", entry.cause)
        assertEquals("note her", entry.note)
        assertEquals("bemærk", entry.remark)
        assertTrue(entry.isApproved)
    }
}
