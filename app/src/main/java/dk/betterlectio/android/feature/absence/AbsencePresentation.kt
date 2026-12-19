package dk.betterlectio.android.feature.absence

/** See [AbsencePresentation.overviewState]. */
enum class AbsenceOverviewState { READY, EMPTY, PARSE_MISS }

/**
 * Pure presentation helpers mirroring iOS [AbsenceViewModel].
 */
object AbsencePresentation {

    /**
     * Group all registrations by hold and sort by entry count (iOS subjectBreakdown).
     */
    fun subjectBreakdown(registrations: List<AbsenceRegistration>): List<SubjectAbsence> {
        if (registrations.isEmpty()) return emptyList()
        val grouped = registrations.groupBy { reg ->
            reg.team.ifBlank { reg.activityTitle }.ifBlank { "Ukendt" }
        }
        return grouped.map { (hold, entries) ->
            val avg = entries.mapNotNull { it.percent }
                .map { it * 100.0 }
                .let { if (it.isEmpty()) 0.0 else it.sum() / it.size }
            val subject = hold.trim().split(Regex("\\s+")).lastOrNull().orEmpty().ifBlank { hold }
            SubjectAbsence(
                subject = subject,
                fullHold = hold,
                totalEntries = entries.size,
                averagePercent = avg,
            )
        }.sortedByDescending { it.totalEntries }
    }

    /**
     * Warning copy when absence is concerning (iOS absenceWarning thresholds).
     * [regularPct] / [writtenPct] are 0–100 percentage points; null (unknown)
     * never triggers a warning.
     */
    fun warningMessage(regularPct: Double?, writtenPct: Double?): String? {
        return when {
            writtenPct != null && writtenPct >= 15 ->
                "Lectio viser ${formatPct(writtenPct)}% skriftligt fravær. " +
                    "Skolens regler og opgørelsesmetode kan variere."
            regularPct != null && regularPct >= 10 ->
                "Lectio viser ${formatPct(regularPct)}% almindeligt fravær. " +
                    "Skolens regler og opgørelsesmetode kan variere."
            writtenPct != null && writtenPct >= 10 ->
                "Lectio viser ${formatPct(writtenPct)}% skriftligt fravær."
            else -> null
        }
    }

    fun warningFromOverview(overview: AbsenceOverview): String? {
        if (overviewState(overview) != AbsenceOverviewState.READY) return null
        val dual = AbsenceSummary.dual(overview)
        return warningMessage(dual.regularFraction?.times(100), dual.writtenFraction?.times(100))
    }

    /**
     * What the overview tab may show. A page we could not read is a
     * [AbsenceOverviewState.PARSE_MISS] (an error state), never "0 %":
     * - any metric read (hold row, Samlet row or summary island) → READY;
     * - hold rows without a single readable number → PARSE_MISS (layout changed);
     * - Lectio's hold table present but empty → EMPTY;
     * - no hold table and no numbers → PARSE_MISS.
     */
    fun overviewState(overview: AbsenceOverview): AbsenceOverviewState {
        val anyMetric = overview.attendanceAbsencePercent != null ||
            overview.writtenAbsencePercent != null ||
            overview.totals.hasAnyMetric ||
            overview.teams.any { it.hasAnyMetric }
        return when {
            anyMetric -> AbsenceOverviewState.READY
            overview.teams.isNotEmpty() -> AbsenceOverviewState.PARSE_MISS
            overview.totals.holdTableFound == true -> AbsenceOverviewState.EMPTY
            else -> AbsenceOverviewState.PARSE_MISS
        }
    }

    /** "12.5%" for a 0–1 fraction, "—" when unknown. */
    fun percentLabel(fraction: Double?): String =
        fraction?.let { "%.1f%%".format(it * 100) } ?: MISSING

    /** Placeholder for a value Lectio did not show or the parser could not read. */
    const val MISSING = "—"

    /** Newest first (iOS sortedByDateDescending). */
    fun sortNewestFirst(registrations: List<AbsenceRegistration>): List<AbsenceRegistration> {
        return registrations.sortedWith(
            compareByDescending<AbsenceRegistration> { it.date }
                .thenByDescending { it.registeredAt },
        )
    }

    private fun formatPct(pct: Double): String =
        if (pct == pct.toLong().toDouble()) pct.toLong().toString()
        else "%.1f".format(pct)
}
