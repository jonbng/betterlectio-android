package dk.betterlectio.android.feature.absence

import dk.betterlectio.android.feature.demo.DemoData
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton

/**
 * In-memory demo absence registrations. [updateCause] mutates so reloads show the new cause.
 */
@Singleton
class DemoAbsenceState @Inject constructor() {
    private val registrations =
        CopyOnWriteArrayList(DemoData.absence.registrations)

    /** Test / custom seed. */
    fun reset(initial: List<AbsenceRegistration>) {
        registrations.clear()
        registrations.addAll(initial)
    }

    fun overview(): AbsenceOverview = AbsenceOverview(
        teams = DemoData.absence.teams,
        registrations = AbsencePresentation.sortNewestFirst(registrations.toList()),
        attendanceAbsencePercent = DemoData.absence.attendanceAbsencePercent,
        writtenAbsencePercent = DemoData.absence.writtenAbsencePercent,
        totals = DEMO_TOTALS,
    )

    /** Demo edit form: the classic Lectio causes, value = label like most schools. */
    fun causeForm(registrationId: String): AbsenceCauseForm {
        val reg = registrations.firstOrNull { it.id == registrationId }
        val options = AbsenceCauses.all.map { AbsenceCauseOption(value = it, label = it) }
        return AbsenceCauseForm(
            fields = emptyList(),
            reasonFieldName = AbsenceCauseFormParser.DEFAULT_REASON_FIELD,
            noteFieldName = AbsenceCauseFormParser.DEFAULT_NOTE_FIELD,
            saveTarget = AbsenceCauseFormParser.DEFAULT_SAVE_TARGET,
            options = options,
            selectedValue = reg?.cause?.takeIf { cause -> options.any { it.value == cause } },
            note = reg?.note.orEmpty(),
        )
    }

    fun registrations(): List<AbsenceRegistration> = registrations.toList()

    private companion object {
        /** Lectio-style "Samlet" row so the demo shows the limit ring and its sentence. */
        val DEMO_TOTALS = AbsenceTotals(
            regular = AbsenceMetricTotals(
                periodPercent = 0.045,
                periodAmount = AbsenceFraction(12.0, 267.0),
                assessedPercent = 0.045,
                assessedAmount = AbsenceFraction(12.0, 267.0),
                yearPercent = 0.02,
                yearAmount = AbsenceFraction(12.0, 610.0),
            ),
            written = AbsenceMetricTotals(
                periodPercent = 0.02,
                periodAmount = AbsenceFraction(1.5, 75.0),
                assessedPercent = 0.02,
                assessedAmount = AbsenceFraction(1.5, 75.0),
                yearPercent = 0.009,
                yearAmount = AbsenceFraction(1.5, 170.0),
            ),
        )
    }

    /**
     * @return true if a registration was updated
     */
    fun updateCause(registrationId: String, cause: String, note: String = ""): Boolean {
        val idx = registrations.indexOfFirst { it.id == registrationId }
        if (idx < 0) return false
        val prev = registrations[idx]
        registrations[idx] = prev.copy(
            cause = cause,
            note = note,
            missingCause = false,
            status = if (prev.isApproved) prev.status else "Fravær",
        )
        return true
    }
}
