package dk.betterlectio.android.feature.questionnaires

import dk.betterlectio.android.core.lectio.LectioClient
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Spørgeskemaer: one read-only GET of Lectio's overview page. Answering happens in
 * Lectio's own form inside a WebView (see [LectioFormWebPolicy]); this app never posts it.
 */
@Singleton
class QuestionnaireRepository @Inject constructor(
    private val client: LectioClient,
    private val session: SessionController,
) {
    suspend fun load(): AppResult<QuestionnaireList> {
        val student = session.currentStudent ?: return AppResult.Failure(AppError.Unauthorized)
        if (student.isDemo) return AppResult.Success(QuestionnaireList.Empty)
        return when (val res = client.get(OVERVIEW_PATH)) {
            is AppResult.Failure -> res
            is AppResult.Success -> {
                val parsed = QuestionnaireParser.parse(res.data.body, res.data.finalUrl.toString())
                if (parsed == null) {
                    AppResult.Failure(AppError.Parsing("Kunne ikke læse spørgeskemaer fra Lectio"))
                } else {
                    AppResult.Success(parsed)
                }
            }
        }
    }

    /** Overview page URL of the current student's school (opened in the WebView as a fallback). */
    fun overviewUrl(): String? {
        val student = session.currentStudent?.takeIf { !it.isDemo } ?: return null
        return "${LectioFormWebPolicy.ORIGIN}/lectio/${student.gymId}/$OVERVIEW_PATH"
    }

    fun currentGymId(): Int? = session.currentStudent?.takeIf { !it.isDemo }?.gymId

    /** Session-only cookies for the WebView (never the autologin key); empty = no session. */
    fun webViewCookies(): List<Pair<String, String>> {
        val credentials = session.loadCredentialsForCurrentStudent() ?: return emptyList()
        return LectioFormWebPolicy.webViewCookies(credentials)
    }

    companion object {
        const val OVERVIEW_PATH = "spoergeskema/spoergeskema_rapport.aspx"
    }
}
