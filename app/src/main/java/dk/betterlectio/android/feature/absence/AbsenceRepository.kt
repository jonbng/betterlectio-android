package dk.betterlectio.android.feature.absence

import dk.betterlectio.android.core.cache.SimpleCache
import dk.betterlectio.android.core.lectio.LectioClient
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.core.radar.ParserRadar
import dk.betterlectio.android.core.radar.RadarInputs
import dk.betterlectio.android.core.radar.RadarLayout
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AbsenceRepository @Inject constructor(
    private val client: LectioClient,
    private val cache: SimpleCache,
    private val session: SessionController,
    private val demoAbsenceState: DemoAbsenceState,
) {
    suspend fun loadOverview(forceRefresh: Boolean = false): AppResult<AbsenceOverview> {
        val student = session.currentStudent ?: return AppResult.Failure(AppError.Unauthorized)
        if (student.isDemo) return AppResult.Success(demoAbsenceState.overview())

        val key = "absence_${student.studentId}"
        if (!forceRefresh) {
            cache.get(key)?.let {
                val totals = AbsenceParser.parseTotals(it)
                return AppResult.Success(
                    AbsenceOverview(
                        teams = AbsenceParser.parseOverview(it),
                        registrations = emptyList(),
                        attendanceAbsencePercent = totals.regular.assessedPercent,
                        writtenAbsencePercent = totals.written.assessedPercent,
                        totals = totals,
                    ),
                )
            }
        }
        // Lectio 24.092 still serves the overview at subnav/fravaerelev.aspx. The old
        // guessed paths (fravaereloversigt.aspx, fravaer_oversigt.aspx) don't exist and
        // only replaced the real error (e.g. session expiry) with a 404.
        val paths = listOf(
            "subnav/fravaerelev.aspx?elevid=${student.studentId}",
            "subnav/fravaerelev.aspx",
        )
        var lastFailure: AppResult.Failure? = null
        for (path in paths) {
            when (val res = client.get(path)) {
                is AppResult.Failure -> {
                    lastFailure = res
                    // Another URL won't help when the session or network is the problem.
                    if (res.error is AppError.SessionExpired || res.error is AppError.Unauthorized ||
                        res.error is AppError.Offline || res.error is AppError.RobotDetection
                    ) {
                        return res
                    }
                }
                is AppResult.Success -> {
                    val parsed = ParserRadar.parse(
                        RadarLayout.FRAVAER_OVERSIGT,
                        res.data.body,
                        student,
                        { RadarInputs.fravaerOversigt(it.first) },
                    ) { AbsenceParser.parseOverview(it) to AbsenceParser.parseTotals(it) }
                    val (teams, totals) = when (parsed) {
                        is AppResult.Failure -> return parsed
                        is AppResult.Success -> parsed.data
                    }
                    // Cached only once it parses (a page the parser throws on would keep failing).
                    cache.put(key, res.data.body)
                    val regs = loadRegistrations()
                    return AppResult.Success(
                        AbsenceOverview(
                            teams = teams,
                            registrations = (regs as? AppResult.Success)?.data.orEmpty(),
                            attendanceAbsencePercent = totals.regular.assessedPercent,
                            writtenAbsencePercent = totals.written.assessedPercent,
                            totals = totals,
                        ),
                    )
                }
            }
        }
        return lastFailure ?: AppResult.Failure(AppError.Unknown("Kunne ikke hente fravær"))
    }

    suspend fun loadRegistrations(): AppResult<List<AbsenceRegistration>> {
        val student = session.currentStudent ?: return AppResult.Failure(AppError.Unauthorized)
        if (student.isDemo) return AppResult.Success(demoAbsenceState.registrations())
        val paths = listOf(
            "subnav/fravaerelev_fravaersaarsager.aspx?elevid=${student.studentId}",
            "subnav/fravaerelev_fravaersaarsager.aspx",
        )
        for (path in paths) {
            when (val res = client.get(path)) {
                is AppResult.Success -> return ParserRadar.parse(
                    RadarLayout.FRAVAER_AARSAGER,
                    res.data.body,
                    student,
                    RadarInputs::fravaerAarsager,
                ) { AbsenceParser.parseRegistrations(it) }
                is AppResult.Failure -> continue
            }
        }
        return AppResult.Success(emptyList())
    }

    /**
     * Lectio's own edit form for one registration: the school's cause options (value +
     * label), the current choice and note. Read-only GET.
     */
    suspend fun loadCauseForm(registration: AbsenceRegistration): AppResult<AbsenceCauseForm> {
        val student = session.currentStudent ?: return AppResult.Failure(AppError.Unauthorized)
        if (student.isDemo) return AppResult.Success(demoAbsenceState.causeForm(registration.id))
        val path = AbsenceCauseFormParser.editPath(student.studentId, registration.id)
        return when (val page = client.get(path)) {
            is AppResult.Failure -> page
            is AppResult.Success -> AbsenceCauseFormParser.parse(page.data.body)
                ?.let { AppResult.Success(it) }
                ?: AppResult.Failure(AppError.Parsing(CAUSES_NOT_FOUND))
        }
    }

    /**
     * Save a cause through Lectio's edit form: fresh GET for the page state, then POST the
     * whole form with the chosen option's [causeValue] (never its label) and [note].
     * A timed-out POST surfaces as [AppError.WriteOutcomeUnknown]; callers must re-read
     * before offering another try.
     */
    suspend fun updateCause(registrationId: String, causeValue: String, note: String = ""): AppResult<Unit> {
        val student = session.currentStudent ?: return AppResult.Failure(AppError.Unauthorized)
        if (student.isDemo) {
            val ok = demoAbsenceState.updateCause(registrationId, causeValue, note)
            return if (ok) AppResult.Success(Unit)
            else AppResult.Failure(AppError.Unknown("Ukendt registrering: $registrationId"))
        }
        val path = AbsenceCauseFormParser.editPath(student.studentId, registrationId)
        val page = when (val res = client.get(path)) {
            is AppResult.Failure -> return res
            is AppResult.Success -> res.data.body
        }
        val form = AbsenceCauseFormParser.parse(page)
            ?: return AppResult.Failure(AppError.Parsing(CAUSES_NOT_FOUND))
        if (!form.hasOption(causeValue)) {
            return AppResult.Failure(AppError.Parsing(CAUSE_NOT_AVAILABLE))
        }
        val fields = AbsenceCauseFormParser.postFields(form, causeValue, note)
        return when (val post = client.postForm(path, fields)) {
            is AppResult.Failure -> post
            is AppResult.Success -> when (
                val check = AbsenceCauseFormParser.checkSaveResponse(
                    html = post.data.body,
                    finalPath = post.data.finalUrl.encodedPath,
                    sentValue = causeValue,
                    sentNote = note,
                )
            ) {
                AbsenceCauseSaveCheck.Saved -> {
                    cache.remove("absence_${student.studentId}")
                    AppResult.Success(Unit)
                }
                AbsenceCauseSaveCheck.LoggedOut -> AppResult.Failure(AppError.SessionExpired)
                AbsenceCauseSaveCheck.Unclear -> {
                    cache.remove("absence_${student.studentId}")
                    AppResult.Failure(AppError.WriteOutcomeUnknown(reason = "absence_cause_unclear_response"))
                }
                is AbsenceCauseSaveCheck.Rejected ->
                    AppResult.Failure(AppError.Parsing(check.message ?: CAUSE_REJECTED))
            }
        }
    }

    private companion object {
        const val CAUSES_NOT_FOUND = "Lectio viste ingen fraværsårsager for den her registrering"
        const val CAUSE_NOT_AVAILABLE = "Den valgte årsag findes ikke længere i Lectio. Åbn registreringen igen."
        const val CAUSE_REJECTED = "Lectio gemte ikke årsagen"
    }
}
