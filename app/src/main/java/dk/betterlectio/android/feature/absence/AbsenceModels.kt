package dk.betterlectio.android.feature.absence

import java.time.LocalDate
import java.time.LocalDateTime

data class AbsenceFraction(
    val current: Double = 0.0,
    val total: Double = 0.0,
)

data class AbsenceTeamRow(
    val team: String,
    /** Flutter: `HE` + holdelementid */
    val teamId: String? = null,
    /** Lectio "Periode" percentage for the selected date range. */
    val regularCurrentPercent: Double,
    /** Lectio "Opgjort" percentage. */
    val regularFinalPercent: Double,
    /** Lectio "Periode" percentage for written work. */
    val assignmentCurrentPercent: Double,
    /** Lectio "Opgjort" percentage for written work. */
    val assignmentFinalPercent: Double,
    val regularCurrentModules: AbsenceFraction = AbsenceFraction(),
    val regularFinalModules: AbsenceFraction = AbsenceFraction(),
    val assignmentCurrentTime: AbsenceFraction = AbsenceFraction(),
    val assignmentFinalTime: AbsenceFraction = AbsenceFraction(),
    val regularYearPercent: Double? = null,
    val regularYearModules: AbsenceFraction? = null,
    val assignmentYearPercent: Double? = null,
    val assignmentYearTime: AbsenceFraction? = null,
) {
    /**
     * Written "Opgjort" share for display: Lectio's percentage, or the elevtid
     * fraction's ratio when the row only shows the fraction (24.092 single column).
     */
    val assignmentFinalDisplayPercent: Double
        get() = assignmentFinalPercent.takeIf { it > 0.0 }
            ?: assignmentFinalTime.takeIf { it.total > 0.0 }?.let { it.current / it.total }
            ?: 0.0
}

data class AbsenceMetricTotals(
    val periodPercent: Double? = null,
    val periodAmount: AbsenceFraction? = null,
    val assessedPercent: Double? = null,
    val assessedAmount: AbsenceFraction? = null,
    val yearPercent: Double? = null,
    val yearAmount: AbsenceFraction? = null,
)

data class AbsenceTotals(
    val regular: AbsenceMetricTotals = AbsenceMetricTotals(),
    val written: AbsenceMetricTotals = AbsenceMetricTotals(),
)

/**
 * Single absence registration or missing-cause row.
 * Mirrors iOS [AbsenceEntry] fields used by the Fravær list.
 */
data class AbsenceRegistration(
    val id: String,
    val date: LocalDate?,
    /** Hold name, e.g. "1x MA" or "Fy B". */
    val team: String,
    val cause: String,
    val status: String,
    val week: String = "",
    /** Raw activity brick text when tooltip title is missing. */
    val activityTitle: String = "",
    /** 0.0–1.0 fraction of the module counted as absence. */
    val percent: Double? = null,
    val registeredAt: LocalDateTime? = null,
    val note: String = "",
    val missingCause: Boolean = false,
    val teacher: String = "",
    val room: String = "",
    /** Display string from tooltip, e.g. "10/10-2025 08:10 til 09:50". */
    val dateTimeLabel: String = "",
    /** Lesson title from tooltip first line when present. */
    val lessonTitle: String = "",
    val remark: String = "",
    /** Lectio "Godskrevet" / ok.gif. */
    val isApproved: Boolean = false,
) {
    /** Short subject label: "1x MA" → "MA", "Fy B" → "B" (last token). */
    val subjectShort: String
        get() {
            val hold = team.ifBlank { activityTitle }
            return hold.trim().split(Regex("\\s+")).lastOrNull().orEmpty().ifBlank { hold }
        }
}

data class AbsenceOverview(
    val teams: List<AbsenceTeamRow>,
    val registrations: List<AbsenceRegistration> = emptyList(),
    val attendanceAbsencePercent: Double? = null,
    val writtenAbsencePercent: Double? = null,
    val totals: AbsenceTotals = AbsenceTotals(),
) {
    val missingReasons: List<AbsenceRegistration>
        get() = registrations.filter { it.missingCause }

    val withCause: List<AbsenceRegistration>
        get() = registrations.filter { !it.missingCause }
}

/**
 * Per-subject slice for the iOS-style donut ("Fravær pr. fag").
 */
data class SubjectAbsence(
    val subject: String,
    val fullHold: String,
    val totalEntries: Int,
    /** Average module absence percent 0–100. */
    val averagePercent: Double,
)

/**
 * The classic Lectio cause names. Only used for demo mode: real schools have their own
 * values and labels, which come from Lectio's edit form ([AbsenceCauseFormParser]).
 */
object AbsenceCauses {
    val all = listOf(
        "Sygdom",
        "Private forhold",
        "Skolerelaterede aktiviteter",
        "Kom for sent",
        "Andet",
    )
}
