package dk.betterlectio.android.feature.documents

import dk.betterlectio.android.core.lectio.LectioClient
import dk.betterlectio.android.core.lectio.model.FetchPriority
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.core.radar.PageHealth
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/** A folder page ready to show. */
data class DocumentsLoad(
    val page: DocumentFolderPage,
    /** Wall-clock millis of the fetch that produced [page]. */
    val fetchedAt: Long,
    /**
     * True when Lectio's fresh page failed the page contract and this is the last good page of
     * the same folder instead ([health] says why).
     */
    val stale: Boolean = false,
    val health: PageHealth = PageHealth.Ok,
)

/**
 * Dokumenter: read-only GETs of `DokumentOversigt.aspx`, one per folder
 * (`?elevid=…&folderid=…`). Never posts: no upload, new folder, rename, move or delete, and no
 * WebForms postback (a folder is chosen with the query parameter only).
 *
 * Pages are kept in memory per student and folder for [MAX_AGE_MS], so going up and down the
 * tree is instant. A fresh page that fails [DocumentsPageContract] is never shown as is: the last
 * good page of that folder is returned marked stale, or the load fails.
 */
@Singleton
class DocumentsRepository internal constructor(
    private val client: LectioClient,
    private val currentStudent: () -> Student?,
    private val clock: () -> Long,
) {
    @Inject
    constructor(client: LectioClient, session: SessionController) :
        this(client, { session.currentStudent }, System::currentTimeMillis)

    private val fresh = ConcurrentHashMap<String, DocumentsLoad>()

    /** Last page that passed the contract, per folder; never expires (only used as a fallback). */
    private val lastGood = ConcurrentHashMap<String, DocumentsLoad>()

    val isDemo: Boolean get() = currentStudent()?.isDemo == true

    /** "Åbn i Lectio" target for the current school (system browser), null in the demo. */
    fun lectioOverviewUrl(): String? =
        currentStudent()?.takeIf { !it.isDemo }?.let { DocumentsLinks.lectioOverviewUrl(it.gymId) }

    /** The page we'd show right now without a request (fresh cache or demo), if any. */
    fun peek(folderId: String?): DocumentsLoad? {
        val student = currentStudent() ?: return null
        if (student.isDemo) return DocumentsLoad(DemoDocuments.page(folderId), clock())
        val cached = fresh[key(student, folderId)] ?: return null
        return cached.takeIf { clock() - it.fetchedAt < MAX_AGE_MS }
    }

    /**
     * The folder [folderId] (null: Lectio's default folder, used for the top level). Served from
     * memory when fetched within [MAX_AGE_MS], unless [force].
     */
    suspend fun load(folderId: String?, force: Boolean = false): AppResult<DocumentsLoad> {
        val student = currentStudent() ?: return AppResult.Failure(AppError.Unauthorized)
        if (folderId != null && !FOLDER_ID.matches(folderId)) {
            return AppResult.Failure(AppError.Parsing(INVALID_FOLDER))
        }
        if (student.isDemo) return AppResult.Success(DocumentsLoad(DemoDocuments.page(folderId), clock()))
        val key = key(student, folderId)
        if (!force) peek(folderId)?.let { return AppResult.Success(it) }

        val response = when (val res = client.get(overviewPath(student, folderId), FetchPriority.Important, gymId = student.gymId)) {
            is AppResult.Failure -> return res
            is AppResult.Success -> res.data
        }
        val page = try {
            withContext(Dispatchers.Default) { DocumentParser.parse(response.body, response.finalUrl.toString()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w("Dokumenter: parser threw")
            return AppResult.Failure(AppError.Parsing(PARSE_FAILED, e))
        }

        val previous = lastGood[key]
        val health = DocumentsPageContract.check(page, folderId, previous?.page?.files?.size)
        if (health is PageHealth.Failure) Timber.i("Dokumenter contract: %s", health.reason)
        if (DocumentsPageContract.blocksContent(health)) {
            val failure = health as PageHealth.Failure
            return if (previous != null) {
                AppResult.Success(previous.copy(stale = true, health = failure))
            } else {
                AppResult.Failure(AppError.Parsing(failure.reason))
            }
        }

        val load = DocumentsLoad(page, clock(), health = health)
        remember(key, load)
        // The top level lists Lectio's default folder ("Egne dokumenter"): keep it under that
        // folder too, so opening it right after is instant.
        if (folderId == null) page.selectedFolderId?.let { remember(key(student, it), load) }
        return AppResult.Success(load)
    }

    /** Forget every page (logout, student switch). */
    fun clear() {
        fresh.clear()
        lastGood.clear()
    }

    private fun remember(key: String, load: DocumentsLoad) {
        fresh[key] = load
        lastGood[key] = load
    }

    @Volatile
    private var cachedStudentId: String? = null

    /** Pages are per student; a different student (logout, switch) drops the last one's pages. */
    private fun key(student: Student, folderId: String?): String {
        if (cachedStudentId != student.id) {
            clear()
            cachedStudentId = student.id
        }
        return "${student.id}|${folderId ?: "-"}"
    }

    companion object {
        const val MAX_AGE_MS = 5 * 60 * 1000L

        /** Lectio folder ids look like `S123__5`, `H123__11` or `H123_FH456_`. */
        private val FOLDER_ID = Regex("^[A-Za-z0-9_]{1,80}$")

        const val PARSE_FAILED = "dokumenter_parse_threw"
        const val INVALID_FOLDER = "dokumenter_folder_id"

        /** Relative to `/lectio/<gymId>/`. Read-only GET. */
        fun overviewPath(student: Student, folderId: String?): String = buildString {
            append("DokumentOversigt.aspx")
            val params = buildList {
                student.studentId.takeIf { it.isNotBlank() && it.all(Char::isDigit) }?.let { add("elevid=$it") }
                folderId?.let { add("folderid=" + URLEncoder.encode(it, "UTF-8")) }
            }
            if (params.isNotEmpty()) append('?').append(params.joinToString("&"))
        }
    }
}
