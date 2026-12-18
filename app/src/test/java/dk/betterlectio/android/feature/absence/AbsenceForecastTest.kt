package dk.betterlectio.android.feature.absence

import dk.betterlectio.android.feature.absence.AbsenceForecast.Budget
import dk.betterlectio.android.feature.absence.AbsenceForecast.Fraction
import dk.betterlectio.android.feature.absence.AbsenceForecast.LimitStatus
import dk.betterlectio.android.feature.absence.AbsenceForecast.RemainingSource
import dk.betterlectio.android.feature.absence.AbsenceForecast.RiskLevel
import dk.betterlectio.android.feature.absence.AbsenceForecast.SchoolYear
import dk.betterlectio.android.feature.absence.AbsenceForecast.Thresholds
import dk.betterlectio.android.feature.absence.AbsenceForecast.TrendDirection
import dk.betterlectio.android.feature.absence.AbsenceForecast.TrendRecord
import dk.betterlectio.android.feature.absence.AbsenceForecast.Unit as ForecastUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Same vectors as the extension's lib/fravaer-forecast.test.ts, so Android and the
 * extension give the same numbers. Keep the two files in sync.
 */
class AbsenceForecastTest {
    private val f = AbsenceForecast
    private val t = AbsenceForecast.DEFAULT_THRESHOLDS
    private val eps = 1e-6

    // ── parsing ─────────────────────────────────────────────────────────

    @Test
    fun `fractions with Danish decimals`() {
        assertEquals(Fraction(16.5, 144.0), f.parseFraction("16,5/144"))
        assertEquals(Fraction(3.0, 40.0), f.parseFraction(" 3 / 40 "))
        assertEquals(Fraction(7.5, 12.5), f.parseFraction("7,5/12,5"))
        assertNull(f.parseFraction("8,0%"))
        assertNull(f.parseFraction(""))
    }

    @Test
    fun `percent never accepts a fraction`() {
        assertEquals(11.5, f.parsePercent("11,5%")!!, 0.0)
        assertEquals(0.0, f.parsePercent("0%")!!, 0.0)
        assertNull(f.parsePercent("7/50"))
    }

    // ── thresholds ──────────────────────────────────────────────────────

    @Test
    fun `thresholds default to 10 and 15`() {
        assertEquals(Thresholds(10.0, 15.0), f.normalizeThresholds(null, null))
        assertEquals(Thresholds(10.0, 15.0), f.normalizeThresholds("x", null))
    }

    @Test
    fun `thresholds clamp, swap and separate`() {
        assertEquals(Thresholds(12.0, 20.0), f.normalizeThresholds(20, 12))
        assertEquals(Thresholds(1.0, 50.0), f.normalizeThresholds(0, 999))
        assertEquals(Thresholds(7.5, 8.5), f.normalizeThresholds("7,5", 7.5))
        assertEquals(Thresholds(49.0, 50.0), f.normalizeThresholds(50, 50))
    }

    @Test
    fun `risk levels`() {
        assertEquals(RiskLevel.NONE, f.riskLevel(0.0, t))
        assertEquals(RiskLevel.LOW, f.riskLevel(3.0, t))
        assertEquals(RiskLevel.LOW, f.riskLevel(7.99, t))
        assertEquals(RiskLevel.CLOSE, f.riskLevel(8.0, t))
        assertEquals(RiskLevel.WARN, f.riskLevel(10.0, t))
        assertEquals(RiskLevel.WARN, f.riskLevel(14.9, t))
        assertEquals(RiskLevel.CRITICAL, f.riskLevel(15.0, t))
        assertEquals(RiskLevel.NONE, f.riskLevel(Double.NaN, t))
        assertEquals(RiskLevel.WARN, f.worseRisk(RiskLevel.LOW, RiskLevel.WARN))
        assertEquals(RiskLevel.CRITICAL, f.worseRisk(RiskLevel.CRITICAL, RiskLevel.CLOSE))
    }

    // ── budgets ─────────────────────────────────────────────────────────

    @Test
    fun `whole modules stay strictly under the line`() {
        // 5 of 100 → 10 % line allows 4 more (9 %), the 5th would hit 10 %.
        assertEquals(4, f.maxWholeUnitsBefore(5.0, 100.0, 10.0))
        // partial modules: 4,5 of 100 → 5 more = 9,5 %
        assertEquals(5, f.maxWholeUnitsBefore(4.5, 100.0, 10.0))
        assertEquals(52, f.maxWholeUnitsBefore(0.0, 521.0, 10.0))
    }

    @Test
    fun `already at or over gives 0, no total gives null`() {
        assertEquals(0, f.maxWholeUnitsBefore(10.0, 100.0, 10.0))
        assertEquals(0, f.maxWholeUnitsBefore(30.0, 100.0, 10.0))
        assertNull(f.maxWholeUnitsBefore(1.0, 0.0, 10.0))
    }

    @Test
    fun `hours budget floors to one decimal and stays under`() {
        assertEquals(1.9, f.maxHoursBefore(10.0, 120.0, 10.0)!!, 0.0) // limit 2,0 → strictly under
        assertEquals(1.9, f.maxHoursBefore(10.05, 120.0, 10.0)!!, 0.0)
        assertEquals(0.0, f.maxHoursBefore(12.0, 120.0, 10.0)!!, 0.0)
        assertNull(f.maxHoursBefore(0.0, 0.0, 10.0))
    }

    @Test
    fun `pct after missing`() {
        assertEquals(6.0, f.pctAfterMissing(5.0, 99.0, 1.0)!!, eps)
        assertNull(f.pctAfterMissing(0.0, 0.0, 0.0))
    }

    // ── buildForecast ───────────────────────────────────────────────────

    @Test
    fun `uses Lectio's year total for remaining modules`() {
        val fc = f.buildForecast("16,5/144", t, year = "16,5/521")!!
        assertEquals(RemainingSource.LECTIO, fc.remainingSource)
        assertEquals(377.0, fc.remaining!!, 0.0)
        assertEquals(11.4583, fc.currentPct, 1e-3)
        assertEquals(RiskLevel.WARN, fc.risk)
        assertEquals(3.167, fc.bestCaseYearEndPct!!, 1e-2)
        // 10 % of 521 = 52,1 → 52,1 - 16,5 = 35,6 → 35 whole modules
        assertEquals(
            listOf(Budget(10.0, 35.0, false), Budget(15.0, 61.0, false)),
            fc.budgets,
        )
        assertEquals((17.5 / 145) * 100, fc.nextMissPct!!, eps)
        assertEquals(fc.currentPct, fc.paceYearEndPct!!, eps)
    }

    @Test
    fun `unreachable when even perfect attendance ends above the line`() {
        val fc = f.buildForecast("60/300", t, year = "60/400")!!
        assertEquals(Budget(10.0, 0.0, true), fc.budgets[0])
        assertEquals(Budget(15.0, 0.0, true), fc.budgets[1])
        assertEquals(RiskLevel.CRITICAL, fc.risk)
    }

    @Test
    fun `budget is capped at the modules left`() {
        val fc = f.buildForecast("0/398", t, year = "0/400")!!
        assertEquals(2.0, fc.budgets[0].amount!!, 0.0)
    }

    @Test
    fun `falls back to modulregnskab, then pace, then nothing`() {
        val viaModul = f.buildForecast("2/40", t, year = "", modulregnskabRemaining = 60.0)!!
        assertEquals(RemainingSource.MODULREGNSKAB, viaModul.remainingSource)
        assertEquals(100.0, viaModul.yearTotal!!, 0.0)
        assertEquals(7.0, viaModul.budgets[0].amount!!, 0.0)

        val viaPace = f.buildForecast("2/40", t, todayISO = "2026-12-11")!!
        assertEquals(RemainingSource.PACE, viaPace.remainingSource)
        assertTrue(viaPace.remaining!! > 40)

        val none = f.buildForecast("2/40", t)!!
        assertEquals(RemainingSource.NONE, none.remainingSource)
        assertTrue(none.budgets.all { it.amount == null })
        assertEquals(5.0, none.currentPct, 0.0)
    }

    @Test
    fun `a year total smaller than held is treated as missing`() {
        val fc = f.buildForecast("2/40", t, year = "2/30")!!
        assertEquals(RemainingSource.NONE, fc.remainingSource)
    }

    @Test
    fun `written absence in hours`() {
        val fc = f.buildForecast("5/40", t, ForecastUnit.HOURS, year = "5/120")!!
        assertEquals(6.9, fc.budgets[0].amount!!, 0.0)
        assertNull(fc.nextMissPct)
        assertEquals(RiskLevel.WARN, fc.risk)
    }

    @Test
    fun `no assessed fraction gives null, zero held falls back to percent`() {
        assertNull(f.buildForecast("", t))
        val fc = f.buildForecast("0/0", t, assessedPct = "0%")!!
        assertEquals(0.0, fc.currentPct, 0.0)
        assertEquals(RiskLevel.NONE, fc.risk)
    }

    // ── calendar helpers ────────────────────────────────────────────────

    @Test
    fun `school year bounds`() {
        assertEquals(SchoolYear("2026-08-10", "2027-06-20"), f.schoolYearBounds("2026-12-12"))
        assertEquals(SchoolYear("2026-08-10", "2027-06-20"), f.schoolYearBounds("2027-03-01"))
        assertNull(f.schoolYearBounds("nope"))
    }

    @Test
    fun `teaching days skip weekends and holiday weeks`() {
        // Mon 2026-10-05 → Mon 2026-10-19: week 41 counts, week 42 (efterårsferie) doesn't.
        assertEquals(5, f.teachingDaysBetween("2026-10-05", "2026-10-19"))
        assertEquals(0, f.teachingDaysBetween("2026-10-10", "2026-10-05"))
    }

    @Test
    fun `pace estimate is null early in the year`() {
        assertNull(f.estimateRemainingFromPace(10.0, "2026-08-12"))
        assertNull(f.estimateRemainingFromPace(0.0, "2026-12-12"))
    }

    // ── trend ───────────────────────────────────────────────────────────

    private fun rec(dateISO: String, pct: Double = 100.0, godskrevet: Boolean = false) =
        TrendRecord(dateISO = dateISO, fravaerPct = pct, godskrevet = godskrevet)

    @Test
    fun `picking up gives up`() {
        val records = listOf(rec("2026-09-01"), rec("2026-10-01")) +
            listOf("2026-11-23", "2026-11-25", "2026-11-30", "2026-12-02", "2026-12-04", "2026-12-08", "2026-12-10")
                .map { rec(it) }
        assertEquals(TrendDirection.UP, f.absenceTrend(records, "2026-12-11").direction)
    }

    @Test
    fun `quieter lately gives down`() {
        val early = (1..28 step 2).map { day -> rec("2026-09-${day.toString().padStart(2, '0')}") }
        assertEquals(TrendDirection.DOWN, f.absenceTrend(early, "2026-12-11").direction)
    }

    @Test
    fun `godskrevet is ignored and partial absence counts partially`() {
        val records = listOf(rec("2026-12-08", 100.0, godskrevet = true), rec("2026-12-09", 50.0))
        assertEquals(0.5, f.absenceTrend(records, "2026-12-11").recent, 0.0)
    }

    @Test
    fun `too early in the year gives unknown`() {
        assertEquals(TrendDirection.UNKNOWN, f.absenceTrend(listOf(rec("2026-08-20")), "2026-09-01").direction)
    }

    @Test
    fun `steady gives flat`() {
        val records = listOf(
            "2026-08-24", "2026-09-07", "2026-09-21", "2026-10-05",
            "2026-10-26", "2026-11-09", "2026-11-23", "2026-12-07",
        ).map { rec(it) }
        assertEquals(TrendDirection.FLAT, f.absenceTrend(records, "2026-12-11").direction)
    }

    // ── personal limit (Android ring sentence; same math, extra helpers) ─

    @Test
    fun `modules without absence to get back under`() {
        // 12 of 112 = 10,7 %: 9 more clean modules → 12/121 = 9,92 %.
        assertEquals(9, f.modulesToGetUnder(12.0, 112.0, 10.0))
        // Exactly on the line needs one more module to be strictly under.
        assertEquals(1, f.modulesToGetUnder(10.0, 100.0, 10.0))
        assertEquals(0, f.modulesToGetUnder(5.0, 100.0, 10.0))
        assertNull(f.modulesToGetUnder(1.0, 0.0, 10.0))
    }

    @Test
    fun `limit status - room left this year`() {
        // Same as the extension's vector: 10 % of 521 leaves 35 modules.
        val status = f.limitStatus(Fraction(16.5, 400.0), Fraction(16.5, 521.0), 10.0)
        assertEquals(LimitStatus.Room(35), status)
        assertEquals(LimitStatus.Room(14), f.limitStatus(Fraction(10.0, 200.0), Fraction(10.0, 245.0), 10.0))
    }

    @Test
    fun `limit status - just under when the year budget is used up`() {
        // 9,6 % now; 10 % of 100 = 10 → 0,4 left, not a whole module.
        assertEquals(LimitStatus.JustUnder, f.limitStatus(Fraction(9.6, 99.0), Fraction(9.6, 100.0), 10.0))
    }

    @Test
    fun `limit status - just under when close and the next miss crosses the line`() {
        // 9 of 100 = 9 % (close), next miss 10/101 = 9,9 % stays under → room by the year budget (51 would land exactly on 10 %).
        assertEquals(LimitStatus.Room(50), f.limitStatus(Fraction(9.0, 100.0), Fraction(9.0, 600.0), 10.0))
        // 8,5 of 90 = 9,4 %, next 9,5/91 = 10,4 % → just under, even without a year total.
        assertEquals(LimitStatus.JustUnder, f.limitStatus(Fraction(8.5, 90.0), null, 10.0))
    }

    @Test
    fun `limit status - over, with modules to get back under`() {
        assertEquals(LimitStatus.Over(9), f.limitStatus(Fraction(12.0, 112.0), Fraction(12.0, 600.0), 10.0))
        assertEquals(LimitStatus.Over(9), f.limitStatus(Fraction(12.0, 112.0), null, 10.0))
    }

    @Test
    fun `limit status - over for the rest of the year`() {
        // 60 of 300 = 20 %; needs 301 clean modules, only 100 left.
        assertEquals(LimitStatus.OverForTheYear, f.limitStatus(Fraction(60.0, 300.0), Fraction(60.0, 400.0), 10.0))
    }

    @Test
    fun `limit status - nothing to say`() {
        assertNull(f.limitStatus(null, null, 10.0))
        assertNull(f.limitStatus(Fraction(0.0, 0.0), null, 10.0))
        // Low absence and no year total: no honest number to show.
        assertNull(f.limitStatus(Fraction(1.0, 100.0), null, 10.0))
    }

    @Test
    fun `limit fill`() {
        assertEquals(0.5, f.limitFill(5.0, 10.0), 0.0)
        assertEquals(1.0, f.limitFill(12.0, 10.0), 0.0)
        assertEquals(0.0, f.limitFill(3.0, 0.0), 0.0)
    }
}
