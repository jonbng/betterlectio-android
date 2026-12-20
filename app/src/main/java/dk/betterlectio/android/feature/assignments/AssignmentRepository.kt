package dk.betterlectio.android.feature.assignments

import dk.betterlectio.android.core.cache.SimpleCache
import dk.betterlectio.android.core.cache.CacheFreshness
import dk.betterlectio.android.core.cache.CachePolicy
import dk.betterlectio.android.core.cache.freshness
import dk.betterlectio.android.core.lectio.LectioClient
import dk.betterlectio.android.core.lectio.scrape.LectioUrls
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.core.result.orStaleCopy
import dk.betterlectio.android.core.radar.ParserRadar
import dk.betterlectio.android.core.radar.RadarInputs
import dk.betterlectio.android.core.radar.RadarLayout
import dk.betterlectio.android.feature.demo.DemoData
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AssignmentRepository @Inject constructor(
    private val client: LectioClient,
    private val cache: SimpleCache,
    private val session: SessionController,
) {
    suspend fun load(forceRefresh: Boolean = false): AppResult<List<AssignmentItem>> {
        val student = session.currentStudent
            ?: return AppResult.Failure(AppError.Unauthorized)
        if (student.isDemo) return AppResult.Success(DemoData.assignments)

        val key = "assignments_${student.studentId}"
        if (!forceRefresh) {
            cache.get(key)?.let { return AppResult.Success(AssignmentParser.parseList(it)) }
        }
        return when (val res = client.get("OpgaverElev.aspx")) {
            // Lectio unreachable: the saved list, marked stale. Logged out: the failure.
            is AppResult.Failure -> {
                val saved = cache.getWithMeta(key)
                res.orStaleCopy(saved?.updatedAtMs) { AssignmentParser.parseList(saved!!.value) }
            }
            is AppResult.Success -> {
                ParserRadar.parse(RadarLayout.OPGAVER, res.data.body, student, RadarInputs::opgaver) {
                    AssignmentParser.parseList(it)
                }.onSuccess { cache.put(key, res.data.body) }
            }
        }
    }

    /**
     * The assignment's hand-in page on Lectio, for "Aflever i Lectio" in the system browser.
     * Null in demo or when the id is not a real exercise id.
     */
    fun lectioWebUrl(item: AssignmentItem): String? {
        val student = session.currentStudent ?: return null
        if (student.isDemo) return null
        return LectioUrls.assignmentWebUrl(student.gymId, student.studentId, item.id)
    }

    fun cacheFreshness(): CacheFreshness {
        val student = session.currentStudent ?: return CacheFreshness.MISSING
        if (student.isDemo) return CacheFreshness.FRESH
        return cache.freshness("assignments_${student.studentId}", CachePolicy.MAIN_DATA)
    }

    suspend fun loadDetail(
        item: AssignmentItem,
        forceRefresh: Boolean = false,
    ): AppResult<AssignmentDetail> {
        val student = session.currentStudent ?: return AppResult.Failure(AppError.Unauthorized)
        if (student.isDemo) {
            return AppResult.Success(
                AssignmentDetail(
                    item = item,
                    description = item.note.ifBlank { "Demo-opgavebeskrivelse for ${item.title}." },
                    files = listOf("Opgave.pdf" to "https://www.lectio.dk/demo.pdf"),
                    responsible = "Jens Jensen",
                    grading = "7-trinsskala",
                ),
            )
        }
        val path = "ElevAflevering.aspx?elevid=${student.studentId}&exerciseid=${item.id}"
        val cacheKey = "assignment_detail_${student.studentId}_${item.id}"
        val pageUrl = LectioUrls.buildUrl(student.gymId, path).toString()
        val cached = cache.getWithMeta(cacheKey)
        if (!forceRefresh && cached?.freshness(CachePolicy.MUTABLE_DETAIL) == CacheFreshness.FRESH) {
            return AppResult.Success(AssignmentParser.parseDetail(cached.value, item, student.studentId, pageUrl))
        }
        return when (val res = client.get(path)) {
            // An older copy beats nothing (marked stale, never after a logout); without one,
            // say so (the sheet shows 'Prøv igen') instead of passing off the overview row as
            // an assignment with no description.
            is AppResult.Failure -> res.orStaleCopy(cached?.updatedAtMs) {
                AssignmentParser.parseDetail(cached!!.value, item, student.studentId, pageUrl)
            }
            is AppResult.Success -> {
                cache.put(cacheKey, res.data.body)
                AppResult.Success(AssignmentParser.parseDetail(res.data.body, item, student.studentId, pageUrl))
            }
        }
    }
}
