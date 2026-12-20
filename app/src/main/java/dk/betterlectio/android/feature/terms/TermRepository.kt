package dk.betterlectio.android.feature.terms

import dk.betterlectio.android.core.cache.SimpleCache
import dk.betterlectio.android.core.lectio.LectioClient
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.demo.DemoData
import org.jsoup.Jsoup
import javax.inject.Inject
import javax.inject.Singleton

data class SchoolTerm(val id: String, val name: String, val selected: Boolean)

/** Lectio's "Skift årgang" dropdown as found in the page header. */
data class TermChoice(
    val terms: List<SchoolTerm>,
    /** False when Lectio disables the dropdown (e.g. only one school year). */
    val switchable: Boolean,
) {
    val selected: SchoolTerm? get() = terms.firstOrNull { it.selected }
}

object TermParser {
    const val TERM_FIELD = "s\$m\$ChooseTerm\$term"

    /** @return null when the page has no year dropdown at all. */
    fun parse(html: String): TermChoice? {
        val doc = Jsoup.parse(html)
        val select = doc.selectFirst("select[name=$TERM_FIELD]")
            ?: doc.selectFirst("select[name\$=ChooseTerm\$term], select.yearselect")
            ?: return null
        val terms = select.select("option").mapNotNull { option ->
            val id = option.attr("value").trim()
            val name = option.text().trim()
            if (id.isEmpty() || name.isEmpty()) null
            else SchoolTerm(id = id, name = name, selected = option.hasAttr("selected"))
        }.distinctBy { it.id }
        if (terms.isEmpty()) return null
        val withSelection = if (terms.none { it.selected }) {
            terms.mapIndexed { index, t -> t.copy(selected = index == 0) }
        } else {
            terms
        }
        return TermChoice(
            terms = withSelection,
            switchable = !select.hasAttr("disabled") && withSelection.size > 1,
        )
    }
}

/**
 * Switches Lectio's selected school year. Separate from [TermRepository] so the
 * postback and its error handling can be tested with a fake [LectioClient].
 */
class TermSwitcher(private val client: LectioClient) {
    /**
     * Posts the year dropdown and checks that Lectio really shows [termId] afterwards.
     * Returns the newly selected term, or the real error.
     */
    suspend fun switchTo(termId: String): AppResult<SchoolTerm> {
        val response = client.postback(
            "forside.aspx",
            TermParser.TERM_FIELD,
            mapOf(TermParser.TERM_FIELD to termId),
        )
        return when (response) {
            is AppResult.Failure -> response
            is AppResult.Success -> {
                val choice = TermParser.parse(response.data.body)
                val selected = choice?.selected
                when {
                    choice == null -> AppResult.Failure(AppError.Parsing(NOT_CONFIRMED))
                    selected?.id != termId -> AppResult.Failure(AppError.Unknown(NOT_SWITCHED))
                    else -> AppResult.Success(selected)
                }
            }
        }
    }

    companion object {
        const val NOT_CONFIRMED = "Lectio svarede ikke som forventet. Tjek årgangen i Lectio."
        const val NOT_SWITCHED = "Lectio skiftede ikke årgang"
    }
}

@Singleton
class TermRepository @Inject constructor(
    private val client: LectioClient,
    private val session: SessionController,
    private val cache: SimpleCache,
) {
    suspend fun loadTerms(): AppResult<TermChoice> {
        val student = session.currentStudent ?: return AppResult.Failure(AppError.Unauthorized)
        if (student.isDemo) {
            return AppResult.Success(TermChoice(DEMO_TERMS, switchable = true))
        }
        return when (val res = client.get("forside.aspx")) {
            is AppResult.Failure -> res
            is AppResult.Success -> TermParser.parse(res.data.body)
                ?.let { AppResult.Success(it) }
                ?: AppResult.Failure(AppError.Parsing("Lectio viste ingen årgange"))
        }
    }

    /**
     * Switch Lectio's school year. On success every cache that depends on the year
     * (grades, absence, schedule, homework, assignments) is dropped so the next load
     * reads the new year from Lectio.
     */
    suspend fun selectTerm(termId: String): AppResult<SchoolTerm> {
        val student = session.currentStudent ?: return AppResult.Failure(AppError.Unauthorized)
        if (student.isDemo) {
            val term = DEMO_TERMS.firstOrNull { it.id == termId }
                ?: return AppResult.Failure(AppError.Unknown(TermSwitcher.NOT_SWITCHED))
            return AppResult.Success(term.copy(selected = true))
        }
        val result = TermSwitcher(client).switchTo(termId)
        if (result is AppResult.Success) invalidateTermCaches(student.studentId)
        return result
    }

    private fun invalidateTermCaches(studentId: String) {
        for (prefix in termScopedCachePrefixes(studentId)) cache.removeByPrefix(prefix)
    }

    companion object {
        /** The demo's years follow the calendar: the current school year is selected. */
        private val DEMO_TERMS: List<SchoolTerm> get() = DemoData.schoolTerms()

        /** Cache keys (see the repositories) whose content depends on the selected year. */
        fun termScopedCachePrefixes(studentId: String): List<String> = listOf(
            "grades_$studentId",
            "absence_$studentId",
            "schedule_${studentId}_",
            "homework_$studentId",
            "assignments_$studentId",
        )
    }
}
