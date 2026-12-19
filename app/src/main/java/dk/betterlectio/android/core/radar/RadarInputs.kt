package dk.betterlectio.android.core.radar

import dk.betterlectio.android.feature.absence.AbsenceRegistration
import dk.betterlectio.android.feature.absence.AbsenceTeamRow
import dk.betterlectio.android.feature.assignments.AssignmentItem
import dk.betterlectio.android.feature.forside.ForsidePage
import dk.betterlectio.android.feature.grades.GradesReport
import dk.betterlectio.android.feature.homework.HomeworkItem
import dk.betterlectio.android.feature.schedule.ScheduleWeek

/**
 * Maps parsed Android models to the counts the page contracts compare. The
 * only place that knows both sides, so repositories and the corpus contract
 * test judge a parse the same way. Reads list sizes and flags only.
 */
object RadarInputs {

    /** [week] must be the parser's output, before local private events are merged in. */
    fun schedule(week: ScheduleWeek): RadarInput {
        val perDay = week.days.groupBy { it.date }.mapValues { (_, days) -> days.sumOf { it.events.size } }
        return RadarInput(
            layout = RadarLayout.SKEMA_WEEK,
            rows = perDay.values.sum(),
            emptyCheck = "skema_rows",
        ) { doc -> PageContracts.checkSchedule(doc, perDay) }
    }

    fun grades(report: GradesReport): RadarInput = RadarInput(
        layout = RadarLayout.KARAKTERER,
        rows = report.grades.size,
        emptyCheck = "karakterer_rows",
        anchors = listOf("s_m_Content_Content_karakterView_KarakterGV"),
        counts = listOf(report.grades.size, report.columns.size),
    ) { doc -> PageContracts.checkGrades(doc, columns = report.columns.size, rows = report.grades.size) }

    fun fravaerOversigt(teams: List<AbsenceTeamRow>): RadarInput = RadarInput(
        layout = RadarLayout.FRAVAER_OVERSIGT,
        rows = teams.size,
        emptyCheck = "fravaer_holds_rows",
        anchors = listOf("SFTabStudentAbsenceDataTable$"),
    ) { doc -> PageContracts.checkFravaerOversigt(doc, holds = teams.size) }

    fun fravaerAarsager(registrations: List<AbsenceRegistration>): RadarInput {
        val missing = registrations.count { it.missingCause }
        return RadarInput(
            layout = RadarLayout.FRAVAER_AARSAGER,
            rows = registrations.size,
            emptyCheck = "fravaer_records_rows",
            anchors = listOf("s_m_Content_Content_FatabAbsenceFravaerGV", "s_m_Content_Content_FatabMissingAarsagerGV"),
            counts = listOf(registrations.size, missing),
        ) { doc -> PageContracts.checkFravaerAarsager(doc, records = registrations.size, missing = missing) }
    }

    fun lektier(items: List<HomeworkItem>): RadarInput = RadarInput(
        layout = RadarLayout.LEKTIER,
        rows = items.size,
        emptyCheck = "lektier_rows",
        anchors = listOf("s_m_Content_Content_MaterialLektieOverblikGV"),
        contract = null,
    )

    fun opgaver(items: List<AssignmentItem>): RadarInput = RadarInput(
        layout = RadarLayout.OPGAVER,
        rows = items.size,
        emptyCheck = "opgaver_rows",
        anchors = listOf("s_m_Content_Content_ExerciseGV"),
        contract = null,
    )

    /**
     * forside.aspx: the three cards the app reads, plus the was-non-empty guard for Aktuelt.
     * [lastAktuel] is the Aktuelt count of the page we kept last time (null: none).
     */
    fun forside(page: ForsidePage, lastAktuel: Int?): RadarInput {
        val aktuel = page.announcements.size
        val lektier = page.homework.size
        val opgaver = page.deadlines.size
        return RadarInput(
            layout = RadarLayout.FORSIDE,
            rows = aktuel + lektier + opgaver,
            emptyCheck = "forside_rows",
            anchors = PageContracts.ForsideCard.entries.flatMap { listOf(it.island, it.block) },
            counts = listOf(aktuel, lektier, opgaver),
        ) { doc ->
            firstFailure(
                PageContracts.checkForside(doc, aktuel = aktuel, lektier = lektier, opgaver = opgaver),
                PageContracts.forsideAktuelWasNonEmpty(doc, aktuel = aktuel, lastAktuel = lastAktuel),
            )
        }
    }
}
