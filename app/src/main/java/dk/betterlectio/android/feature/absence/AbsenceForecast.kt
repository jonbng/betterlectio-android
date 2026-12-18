package dk.betterlectio.android.feature.absence

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.IsoFields
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Fravær forecasting (pure, no Android, no network).
 *
 * Kept in lockstep with the browser extension's `lib/fravaer-forecast.ts` (same
 * functions, same rounding, same test vectors in AbsenceForecastTest) so every
 * platform shows the same "modules left" number for the same Lectio page.
 *
 * Lectio's oversigt gives, per hold and in total, three fractions:
 *   Periode  — absent / held inside the chosen period
 *   Opgjort  — absent / held so far ("opgjort" = assessed up to now)
 *   For året — absent / ALL modules planned for the school year
 * So the planned modules still to come = yearTotal − held. That is the "remaining"
 * we forecast against; modulregnskab and a calendar-pace estimate are fallbacks.
 */
object AbsenceForecast {

    data class Fraction(val amount: Double, val total: Double)

    private val FRACTION = Regex("""^(\d+(?:[.,]\d+)?)\s*/\s*(\d+(?:[.,]\d+)?)$""")
    private val PERCENT = Regex("""^(\d+(?:[.,]\d+)?)\s*%$""")

    fun parseFraction(raw: String?): Fraction? {
        if (raw.isNullOrEmpty()) return null
        val m = FRACTION.find(raw.trim()) ?: return null
        val amount = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val total = m.groupValues[2].replace(',', '.').toDoubleOrNull() ?: return null
        if (!amount.isFinite() || !total.isFinite()) return null
        return Fraction(amount, total)
    }

    fun parsePercent(raw: String?): Double? {
        if (raw.isNullOrEmpty()) return null
        val m = PERCENT.find(raw.trim()) ?: return null
        return m.groupValues[1].replace(',', '.').toDoubleOrNull()
    }

    // ── Thresholds & risk ─────────────────────────────────────────────────

    data class Thresholds(
        /** First warning line (most schools: 10 %). */
        val warn: Double,
        /** Serious line (often 15 %: samtale / skriftlig advarsel). */
        val critical: Double,
    )

    val DEFAULT_THRESHOLDS = Thresholds(warn = 10.0, critical = 15.0)

    /** Clamp to 1–50 %, keep warn < critical, fall back to defaults on junk. */
    fun normalizeThresholds(warn: Any?, critical: Any?): Thresholds {
        fun num(v: Any?, d: Double): Double {
            val n = when (v) {
                is String -> v.replace(',', '.').trim().toDoubleOrNull() ?: Double.NaN
                is Number -> v.toDouble()
                else -> Double.NaN
            }
            return if (n.isFinite()) min(50.0, max(1.0, jsRound(n * 10) / 10)) else d
        }
        var w = num(warn, DEFAULT_THRESHOLDS.warn)
        var c = num(critical, DEFAULT_THRESHOLDS.critical)
        if (w > c) {
            val t = w
            w = c
            c = t
        }
        if (w == c) c = min(50.0, w + 1)
        if (w == c) w = c - 1
        return Thresholds(w, c)
    }

    enum class RiskLevel { NONE, LOW, CLOSE, WARN, CRITICAL }

    /**
     * - NONE: 0 %
     * - LOW: comfortably under the first line
     * - CLOSE: within 80 % of the first line (e.g. ≥ 8 % with a 10 % line)
     * - WARN: at/over the first line
     * - CRITICAL: at/over the second line
     */
    fun riskLevel(pct: Double, t: Thresholds): RiskLevel = when {
        !pct.isFinite() || pct <= 0 -> RiskLevel.NONE
        pct >= t.critical -> RiskLevel.CRITICAL
        pct >= t.warn -> RiskLevel.WARN
        pct >= t.warn * 0.8 -> RiskLevel.CLOSE
        else -> RiskLevel.LOW
    }

    fun worseRisk(a: RiskLevel, b: RiskLevel): RiskLevel = if (a.ordinal >= b.ordinal) a else b

    fun riskRank(r: RiskLevel): Int = r.ordinal

    // ── Budgets ───────────────────────────────────────────────────────────

    private const val EPS = 1e-9

    /**
     * Whole modules you can still miss so `(absent + n) / total` stays strictly under
     * [thresholdPct]. 0 when already at/over. Null without a total.
     */
    fun maxWholeUnitsBefore(absent: Double, total: Double, thresholdPct: Double): Int? {
        if (!(total > 0) || !absent.isFinite()) return null
        val limit = (thresholdPct / 100) * total - absent
        if (limit <= EPS) return 0
        return max(0, ceil(limit - EPS).toInt() - 1)
    }

    /** Continuous budget (hours for skriftligt fravær), floored to one decimal. */
    fun maxHoursBefore(absent: Double, total: Double, thresholdPct: Double): Double? {
        if (!(total > 0) || !absent.isFinite()) return null
        val limit = (thresholdPct / 100) * total - absent
        if (limit <= EPS) return 0.0
        // Strictly under: shave a hair, then floor to 0.1.
        return max(0.0, floor((limit - 1e-6) * 10) / 10)
    }

    /** Percentage after missing [n] more of the next [n] held units. */
    fun pctAfterMissing(absent: Double, held: Double, n: Double): Double? {
        val denom = held + n
        if (!(denom > 0)) return null
        return ((absent + n) / denom) * 100
    }

    /**
     * Modules in a row without absence until `absent / (held + n)` is strictly under
     * [thresholdPct]. 0 when already under. Null without anything held.
     */
    fun modulesToGetUnder(absent: Double, held: Double, thresholdPct: Double): Int? {
        if (!(held > 0) || !absent.isFinite() || !(thresholdPct > 0)) return null
        if ((absent / held) * 100 < thresholdPct - EPS) return 0
        val x = absent * 100 / thresholdPct - held
        return max(1, floor(x + EPS).toInt() + 1)
    }

    // ── Calendar pace (fallback only) ─────────────────────────────────────

    /**
     * Typical Danish gymnasium holiday ISO weeks: efterårsferie (42), jul (52, 1),
     * vinterferie (7) and påske (≈ 14). Rough estimates only.
     */
    private val HOLIDAY_WEEKS = setOf(42, 52, 1, 7, 14)

    private val ISO_DATE = Regex("""^(\d{4})-(\d{2})-(\d{2})""")

    private fun parseISODate(iso: String): LocalDate? {
        val m = ISO_DATE.find(iso) ?: return null
        return runCatching {
            LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }.getOrNull()
    }

    /** Weekdays in [from, to) that are not in a typical holiday week. */
    fun teachingDaysBetween(fromISO: String, toISO: String): Int {
        val from = parseISODate(fromISO) ?: return 0
        val to = parseISODate(toISO) ?: return 0
        if (!to.isAfter(from)) return 0
        var days = 0
        var d = from
        // Cap the loop at ~2 years so a junk date can't spin.
        var i = 0
        while (i < 800 && d.isBefore(to)) {
            val weekend = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY
            if (!weekend && d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) !in HOLIDAY_WEEKS) days++
            d = d.plusDays(1)
            i++
        }
        return days
    }

    data class SchoolYear(val start: String, val end: String)

    /** School year containing [todayISO]: ~10 Aug → ~20 Jun. */
    fun schoolYearBounds(todayISO: String): SchoolYear? {
        val today = parseISODate(todayISO) ?: return null
        val startYear = if (today.monthValue >= 8) today.year else today.year - 1
        return SchoolYear(start = "$startYear-08-10", end = "${startYear + 1}-06-20")
    }

    /**
     * Estimate the modules still to come from the pace so far:
     * held / teachingDaysElapsed × teachingDaysLeft. Null early in the year.
     */
    fun estimateRemainingFromPace(held: Double, todayISO: String): Double? {
        val bounds = schoolYearBounds(todayISO) ?: return null
        if (!(held > 0)) return null
        val elapsed = teachingDaysBetween(bounds.start, todayISO)
        val left = teachingDaysBetween(todayISO, bounds.end)
        if (elapsed < 10) return null
        return jsRound((held / elapsed) * left)
    }

    // ── Forecast ──────────────────────────────────────────────────────────

    enum class RemainingSource { LECTIO, MODULREGNSKAB, PACE, NONE }

    enum class Unit { MODULES, HOURS }

    data class Budget(
        val threshold: Double,
        /** Units (modules or hours) you can still miss this year and stay under. */
        val amount: Double?,
        /** Already at/over the line even if you never miss again. */
        val unreachable: Boolean,
    )

    data class Forecast(
        val absent: Double,
        val held: Double,
        /** Planned for the whole year (held + remaining). */
        val yearTotal: Double?,
        val remaining: Double?,
        val remainingSource: RemainingSource,
        /** Opgjort %, i.e. absence so far. */
        val currentPct: Double,
        /** Year-end % if you miss nothing more. */
        val bestCaseYearEndPct: Double?,
        /** Year-end % if you keep missing at today's rate. */
        val paceYearEndPct: Double?,
        val risk: RiskLevel,
        val budgets: List<Budget>,
        /** Opgjort % after missing the next single unit. */
        val nextMissPct: Double?,
    )

    /** String inputs exactly as Lectio prints them ("16,5/144", "11,5%"). */
    fun buildForecast(
        assessed: String,
        thresholds: Thresholds,
        unit: Unit = Unit.MODULES,
        year: String? = null,
        assessedPct: String? = null,
        modulregnskabRemaining: Double? = null,
        todayISO: String? = null,
    ): Forecast? = buildForecast(
        assessed = parseFraction(assessed),
        thresholds = thresholds,
        unit = unit,
        year = parseFraction(year),
        assessedPct = parsePercent(assessedPct),
        modulregnskabRemaining = modulregnskabRemaining,
        todayISO = todayISO,
    )

    fun buildForecast(
        assessed: Fraction?,
        thresholds: Thresholds,
        unit: Unit = Unit.MODULES,
        year: Fraction? = null,
        /** Opgjort percent (0–100) as shown by Lectio — used when nothing is held yet. */
        assessedPct: Double? = null,
        modulregnskabRemaining: Double? = null,
        todayISO: String? = null,
    ): Forecast? {
        if (assessed == null) return null
        val absent = assessed.amount
        val held = assessed.total
        val currentPct = if (held > 0) (absent / held) * 100 else (assessedPct ?: 0.0)

        var yearTotal: Double? = null
        var remainingSource = RemainingSource.NONE
        if (year != null && year.total > 0 && year.total + EPS >= held) {
            yearTotal = year.total
            remainingSource = RemainingSource.LECTIO
        } else if (modulregnskabRemaining != null && modulregnskabRemaining >= 0) {
            yearTotal = held + modulregnskabRemaining
            remainingSource = RemainingSource.MODULREGNSKAB
        } else if (todayISO != null) {
            val est = estimateRemainingFromPace(held, todayISO)
            if (est != null) {
                yearTotal = held + est
                remainingSource = RemainingSource.PACE
            }
        }

        val remaining = yearTotal?.let { max(0.0, it - held) }
        val budgets = listOf(thresholds.warn, thresholds.critical).map { threshold ->
            if (yearTotal == null || !(yearTotal > 0)) {
                Budget(threshold, amount = null, unreachable = false)
            } else {
                val amount: Double? = when (unit) {
                    Unit.HOURS -> maxHoursBefore(absent, yearTotal, threshold)
                    Unit.MODULES -> maxWholeUnitsBefore(absent, yearTotal, threshold)?.toDouble()
                }
                val unreachable = (absent / yearTotal) * 100 >= threshold - EPS
                // You can't miss more than what's left of the year.
                val capped = if (amount != null && remaining != null) min(amount, remaining) else amount
                Budget(threshold, capped, unreachable)
            }
        }

        return Forecast(
            absent = absent,
            held = held,
            yearTotal = yearTotal,
            remaining = remaining,
            remainingSource = remainingSource,
            currentPct = currentPct,
            bestCaseYearEndPct = yearTotal?.takeIf { it != 0.0 }?.let { (absent / it) * 100 },
            paceYearEndPct = if (yearTotal != null && yearTotal != 0.0 && held > 0 && remaining != null) {
                ((absent + (absent / held) * remaining) / yearTotal) * 100
            } else {
                null
            },
            risk = riskLevel(currentPct, thresholds),
            budgets = budgets,
            nextMissPct = if (unit == Unit.MODULES) pctAfterMissing(absent, held, 1.0) else null,
        )
    }

    // ── Trend ─────────────────────────────────────────────────────────────

    data class TrendRecord(
        val dateISO: String,
        val hold: String? = null,
        val fravaerPct: Double,
        val godskrevet: Boolean = false,
    )

    enum class TrendDirection { UP, DOWN, FLAT, UNKNOWN }

    data class Trend(
        val direction: TrendDirection,
        /** Modules missed in the recent window. */
        val recent: Double,
        /** Expected modules for a window of the same length, from the earlier part. */
        val baseline: Double,
    )

    private fun addDaysISO(iso: String, days: Long): String = parseISODate(iso)!!.plusDays(days).toString()

    /**
     * Is absence picking up? Compares modules missed in the last [windowDays] with the
     * earlier rate since [startISO] (default: school-year start), both per teaching day.
     * Godskrevet registrations don't count. Needs ≥ 20 earlier teaching days.
     */
    fun absenceTrend(
        records: List<TrendRecord>,
        todayISO: String,
        windowDays: Int = 28,
        startISO: String? = null,
    ): Trend {
        val start = startISO ?: schoolYearBounds(todayISO)?.start
        if (start == null || parseISODate(todayISO) == null) return Trend(TrendDirection.UNKNOWN, 0.0, 0.0)
        val tomorrow = addDaysISO(todayISO, 1)
        val windowStart = addDaysISO(tomorrow, -windowDays.toLong())

        var recent = 0.0
        var earlier = 0.0
        for (r in records) {
            if (r.godskrevet || r.dateISO.isEmpty()) continue
            val amount = max(0.0, min(100.0, r.fravaerPct)) / 100
            if (r.dateISO >= windowStart && r.dateISO < tomorrow) {
                recent += amount
            } else if (r.dateISO >= start && r.dateISO < windowStart) {
                earlier += amount
            }
        }

        val earlierDays = teachingDaysBetween(start, windowStart)
        val recentDays = teachingDaysBetween(windowStart, tomorrow)
        if (earlierDays < 20 || recentDays < 5) return Trend(TrendDirection.UNKNOWN, recent, 0.0)
        val baseline = (earlier / earlierDays) * recentDays

        val direction = when {
            recent > baseline * 1.3 && recent - baseline >= 1 -> TrendDirection.UP
            recent < baseline * 0.7 && baseline - recent >= 1 -> TrendDirection.DOWN
            else -> TrendDirection.FLAT
        }
        return Trend(direction, recent, baseline)
    }

    /** Lowercased, whitespace-collapsed hold for matching records ↔ holds. */
    fun holdMatchKey(hold: String): String = hold.replace(Regex("""\s+"""), " ").trim().lowercase()

    // ── Personal limit (the ring under Fravær) ────────────────────────────

    /** The one sentence under the absence ring. */
    sealed interface LimitStatus {
        /** "Du har plads til N moduler mere i år." */
        data class Room(val modules: Int) : LimitStatus

        /** "Lige under din grænse – næste fravær tager dig over." */
        data object JustUnder : LimitStatus

        /** "Over din grænse. N moduler uden fravær bringer dig under igen." */
        data class Over(val modulesWithoutAbsence: Int) : LimitStatus

        /** Over, and the rest of the year is too short to get back under. */
        data object OverForTheYear : LimitStatus
    }

    /**
     * Where the student stands against their own [limitPct] (regular absence, modules).
     * [assessed] is Lectio's Opgjort fraction, [year] its "For året" fraction.
     * Null when there is nothing to say (nothing held yet, or no year total while under).
     */
    fun limitStatus(assessed: Fraction?, year: Fraction?, limitPct: Double): LimitStatus? {
        if (assessed == null || !(assessed.total > 0) || !(limitPct > 0)) return null
        val thresholds = Thresholds(warn = limitPct, critical = max(limitPct, 50.0))
        val f = buildForecast(assessed = assessed, thresholds = thresholds, year = year) ?: return null
        if (f.currentPct >= limitPct - EPS) {
            val n = modulesToGetUnder(f.absent, f.held, limitPct) ?: return null
            val remaining = f.remaining
            return if (remaining != null && n > remaining + EPS) {
                LimitStatus.OverForTheYear
            } else {
                LimitStatus.Over(n)
            }
        }
        val budget = f.budgets.first().amount
        val nextMissOver = (f.nextMissPct ?: 0.0) >= limitPct - EPS
        return when {
            budget != null && budget < 1 -> LimitStatus.JustUnder
            f.risk == RiskLevel.CLOSE && nextMissOver -> LimitStatus.JustUnder
            budget != null -> LimitStatus.Room(budget.toInt())
            else -> null
        }
    }

    /** How full the limit ring is: 0 at no absence, 1 at (or over) the limit. */
    fun limitFill(currentPct: Double, limitPct: Double): Double {
        if (!(limitPct > 0) || !currentPct.isFinite()) return 0.0
        return (currentPct / limitPct).coerceIn(0.0, 1.0)
    }

    /** JavaScript's Math.round: half rounds towards +∞. */
    private fun jsRound(x: Double): Double = floor(x + 0.5)
}
