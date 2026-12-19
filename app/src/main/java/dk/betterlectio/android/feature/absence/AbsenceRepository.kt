package dk.betterlectio.android.feature.absence

import dk.betterlectio.android.core.cache.SimpleCache
import dk.betterlectio.android.core.lectio.LectioClient
import dk.betterlectio.android.core.lectio.scrape.SmartPostback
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
     * Flutter absence update: `fravaer_aarsag.aspx?elevid=&id=&atype=aa`
     * fields: StudentReasonDD$dd, cancelStudentNote$tb
     * target: savecancelapplyBtn$svbtn
     */
    suspend fun updateCause(registrationId: String, cause: String, note: String = ""): AppResult<Unit> {
        if (session.currentStudent?.isDemo == true) {
            val ok = demoAbsenceState.updateCause(registrationId, cause, note)
            return if (ok) AppResult.Success(Unit)
            else AppResult.Failure(AppError.Unknown("Ukendt registrering: $registrationId"))
        }
        val student = session.currentStudent ?: return AppResult.Failure(AppError.Unauthorized)
        val path =
            "fravaer_aarsag.aspx?elevid=${student.studentId}&id=$registrationId&atype=aa"
        return when (val page = client.get(path)) {
            is AppResult.Failure -> {
                // Last-resort legacy list postback
                client.postback(
                    "subnav/fravaerelev_fravaersaarsager.aspx",
                    "s\$m\$Content\$Content\$savecancelapplyBtn\$svbtn",
                    mapOf(
                        "s\$m\$Content\$Content\$StudentReasonDD\$dd" to cause,
                        "s\$m\$Content\$Content\$cancelStudentNote\$tb" to note,
                    ),
                ).let {
                    when (it) {
                        is AppResult.Success -> AppResult.Success(Unit)
                        is AppResult.Failure -> it
                    }
                }
            }
            is AppResult.Success -> {
                val html = page.data.body
                val resolved = SmartPostback.resolve(
                    html = html,
                    preferredTargets = listOf(
                        "s\$m\$Content\$Content\$savecancelapplyBtn\$svbtn",
                        "s\$m\$Content\$Content\$savebtn",
                        "m\$Content\$Content\$savecancelapplyBtn\$svbtn",
                    ),
                    extra = mapOf(
                        "s\$m\$Content\$Content\$StudentReasonDD\$dd" to cause,
                        "s\$m\$Content\$Content\$cancelStudentNote\$tb" to note,
                    ),
                    nameContainsAny = listOf("save", "gem", "apply", "svbtn"),
                )
                when (val post = client.postForm(path, resolved.fields)) {
                    is AppResult.Success -> AppResult.Success(Unit)
                    is AppResult.Failure -> post
                }
            }
        }
    }
}
