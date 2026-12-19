package dk.betterlectio.android.feature.absence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AbsenceSummaryTest {

    @Test
    fun prefersOverviewTotalsWhenPresent() {
        val overview = AbsenceOverview(
            teams = emptyList(),
            attendanceAbsencePercent = 0.08,
            writtenAbsencePercent = 0.12,
        )
        val dual = AbsenceSummary.dual(overview)
        assertEquals(0.08, dual.regularFraction!!, 0.0001)
        assertEquals(0.12, dual.writtenFraction!!, 0.0001)
    }

    @Test
    fun usesSamletRowWhenSummaryPercentsAreMissing() {
        val overview = AbsenceOverview(
            teams = emptyList(),
            totals = AbsenceTotals(
                regular = AbsenceMetricTotals(assessedPercent = 0.07),
                written = AbsenceMetricTotals(assessedPercent = 0.0),
                holdTableFound = true,
            ),
        )
        val dual = AbsenceSummary.dual(overview)
        assertEquals(0.07, dual.regularFraction!!, 0.0001)
        // A real 0 % stays 0 %.
        assertEquals(0.0, dual.writtenFraction!!, 0.0001)
    }

    @Test
    fun convertsPercentOverOneToFraction() {
        assertEquals(0.15, AbsenceSummary.pctToFraction(15.0), 0.0001)
        assertEquals(0.05, AbsenceSummary.pctToFraction(0.05), 0.0001)
    }

    @Test
    fun weightsAssessedModuleFractionsWhenOverviewMissing() {
        val overview = AbsenceOverview(
            teams = listOf(
                AbsenceTeamRow(
                    "Ma", null, 0.10, 0.10, 0.20, 0.20,
                    regularFinalModules = AbsenceFraction(1.0, 10.0),
                    assignmentFinalTime = AbsenceFraction(2.0, 10.0),
                ),
                AbsenceTeamRow(
                    "Da", null, 0.00, 0.00, 0.10, 0.10,
                    regularFinalModules = AbsenceFraction(0.0, 10.0),
                    assignmentFinalTime = AbsenceFraction(1.0, 10.0),
                ),
            ),
        )
        val dual = AbsenceSummary.dual(overview)
        assertEquals(0.05, dual.regularFraction!!, 0.0001)
        assertEquals(0.15, dual.writtenFraction!!, 0.0001)
    }

    @Test
    fun weightingSkipsHoldsWithoutAFraction() {
        val overview = AbsenceOverview(
            teams = listOf(
                AbsenceTeamRow("Ma", null, null, null, null, null, regularFinalModules = AbsenceFraction(2.0, 8.0)),
                AbsenceTeamRow("Da", null, null, null, null, null),
            ),
        )
        assertEquals(0.25, AbsenceSummary.dual(overview).regularFraction!!, 0.0001)
    }

    @Test
    fun unknownStaysNullInsteadOfZero() {
        // Holds without any readable fraction (or only 0/0) give no share at all.
        val overview = AbsenceOverview(
            teams = listOf(
                AbsenceTeamRow("Ma", null, null, null, null, null),
                AbsenceTeamRow("Da", null, null, null, null, null, regularFinalModules = AbsenceFraction(0.0, 0.0)),
            ),
        )
        val dual = AbsenceSummary.dual(overview)
        assertNull(dual.regularFraction)
        assertNull(dual.writtenFraction)
        assertNull(AbsenceSummary.weighted(emptyList()))
        assertNull(AbsenceSummary.weighted(listOf(null, null)))
    }
}
