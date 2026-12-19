package dk.betterlectio.android.feature.documents

import dk.betterlectio.android.core.lectio.LectioClient
import dk.betterlectio.android.core.lectio.model.FetchPriority
import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.core.lectio.model.LectioResponse
import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.core.radar.HealthKind
import dk.betterlectio.android.core.radar.PageHealth
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DocumentsRepositoryTest {

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("lectio/fixtures/documents/$name")!!
            .bufferedReader(Charsets.UTF_8).use { it.readText() }

    /** Answers GETs from a queue and fails the test on anything that could write to Lectio. */
    private class FakeLectioClient(vararg answers: AppResult<String>) : LectioClient {
        val queue = ArrayDeque(answers.toList())
        val gets = mutableListOf<Pair<String, Int?>>()

        override suspend fun get(
            pathOrUrl: String,
            priority: FetchPriority,
            credentials: LectioCredentials?,
            studentId: String?,
            gymId: Int?,
        ): AppResult<LectioResponse> {
            gets += pathOrUrl to gymId
            return when (val next = queue.removeFirstOrNull() ?: error("unexpected GET $pathOrUrl")) {
                is AppResult.Failure -> next
                is AppResult.Success -> AppResult.Success(
                    LectioResponse(
                        body = next.data,
                        bytes = next.data.toByteArray(),
                        finalUrl = "https://www.lectio.dk/lectio/999/$pathOrUrl".toHttpUrl(),
                        statusCode = 200,
                    ),
                )
            }
        }

        override suspend fun postForm(
            pathOrUrl: String,
            fields: Map<String, String>,
            priority: FetchPriority,
            credentials: LectioCredentials?,
            studentId: String?,
            gymId: Int?,
            idempotent: Boolean,
        ): AppResult<LectioResponse> = throw AssertionError("Dokumenter must never post a form")

        override suspend fun postMultipart(
            pathOrUrl: String,
            body: ByteArray,
            contentType: String,
            priority: FetchPriority,
            credentials: LectioCredentials?,
            studentId: String?,
            gymId: Int?,
        ): AppResult<LectioResponse> = throw AssertionError("Dokumenter must never upload")

        override suspend fun getBytes(
            pathOrUrl: String,
            priority: FetchPriority,
            credentials: LectioCredentials?,
            studentId: String?,
            gymId: Int?,
        ): AppResult<ByteArray> = error("not used")

        override suspend fun postback(
            pathOrUrl: String,
            eventTarget: String,
            extra: Map<String, String>,
            priority: FetchPriority,
            credentials: LectioCredentials?,
            studentId: String?,
            gymId: Int?,
        ): AppResult<LectioResponse> = throw AssertionError("Dokumenter must never post back")

        override fun buildUrl(path: String, gymId: Int?): HttpUrl = "https://www.lectio.dk/lectio/${gymId ?: 999}/$path".toHttpUrl()
    }

    private val student = Student(studentId = "12345", gymId = 999)
    private var now = 1_000_000L

    private fun repo(client: LectioClient, who: () -> Student? = { student }) =
        DocumentsRepository(client, who, clock = { now })

    @Test
    fun `folders are read with plain GETs carrying elevid and folderid`() = runTest {
        val client = FakeLectioClient(
            AppResult.Success(fixture("dokumentoversigt_root.html")),
            AppResult.Success(fixture("dokumentoversigt_holdfolder.html")),
        )
        val repository = repo(client)

        val top = repository.load(null) as AppResult.Success
        assertEquals(4, top.data.page.folders.size)
        assertFalse(top.data.stale)
        val folder = repository.load("H2000000002_FH3000000001_") as AppResult.Success
        assertEquals("Mappe 1", folder.data.page.folderName)

        assertEquals(
            listOf(
                "DokumentOversigt.aspx?elevid=12345" to 999,
                "DokumentOversigt.aspx?elevid=12345&folderid=H2000000002_FH3000000001_" to 999,
            ),
            client.gets,
        )
    }

    @Test
    fun `pages are kept for five minutes and the default folder is kept under its own id`() = runTest {
        val client = FakeLectioClient(
            AppResult.Success(fixture("dokumentoversigt_root.html")),
            AppResult.Success(fixture("dokumentoversigt_root.html")),
        )
        val repository = repo(client)
        repository.load(null)

        assertNotNull(repository.peek(null))
        assertNotNull("Egne dokumenter opens instantly", repository.peek("S1000000001__"))
        assertTrue(repository.load(null) is AppResult.Success)
        assertEquals(1, client.gets.size)

        now += DocumentsRepository.MAX_AGE_MS + 1
        assertNull(repository.peek(null))
        assertTrue(repository.load(null) is AppResult.Success)
        assertEquals(2, client.gets.size)
    }

    @Test
    fun `force refetches`() = runTest {
        val client = FakeLectioClient(
            AppResult.Success(fixture("dokumentoversigt_root.html")),
            AppResult.Success(fixture("dokumentoversigt_root.html")),
        )
        val repository = repo(client)
        repository.load(null)
        repository.load(null, force = true)
        assertEquals(2, client.gets.size)
    }

    @Test
    fun `a page without the tree fails instead of reading as an empty folder`() = runTest {
        val client = FakeLectioClient(AppResult.Success("<html><body><div>Noget helt andet</div></body></html>"))
        val result = repo(client).load(null)
        val error = (result as AppResult.Failure).error as AppError.Parsing
        assertEquals("dokumenter_tree_missing", error.message)
    }

    @Test
    fun `a broken page after a good one shows the good one marked stale`() = runTest {
        val client = FakeLectioClient(
            AppResult.Success(fixture("dokumentoversigt_holdfolder.html")),
            AppResult.Success("<html><body>Vedligeholdelse</body></html>"),
        )
        val repository = repo(client)
        repository.load("H2000000002_FH3000000001_")
        val again = repository.load("H2000000002_FH3000000001_", force = true) as AppResult.Success

        assertTrue(again.data.stale)
        assertEquals("Mappe 1", again.data.page.folderName)
        assertEquals(HealthKind.MISSING, (again.data.health as PageHealth.Failure).kind)
    }

    @Test
    fun `Lectio answering with another folder never shows that folder's files`() = runTest {
        val client = FakeLectioClient(AppResult.Success(fixture("dokumentoversigt_root.html")))
        val result = repo(client).load("H2000000002__")
        assertEquals("dokumenter_folder_missing", ((result as AppResult.Failure).error as AppError.Parsing).message)
    }

    @Test
    fun `network and session failures pass through for the screen and the re-login flow`() = runTest {
        val offline = repo(FakeLectioClient(AppResult.Failure(AppError.Offline))).load(null)
        assertEquals(AppError.Offline, (offline as AppResult.Failure).error)
        val expired = repo(FakeLectioClient(AppResult.Failure(AppError.SessionExpired))).load(null)
        assertEquals(AppError.SessionExpired, (expired as AppResult.Failure).error)
        val nobody = repo(FakeLectioClient(), who = { null }).load(null)
        assertEquals(AppError.Unauthorized, (nobody as AppResult.Failure).error)
    }

    @Test
    fun `a folder id that isn't Lectio's shape is never sent`() = runTest {
        val client = FakeLectioClient()
        val result = repo(client).load("H1__&elevid=2")
        assertTrue(result is AppResult.Failure)
        assertTrue(client.gets.isEmpty())
    }

    @Test
    fun `another student never sees the last one's pages`() = runTest {
        var who = student
        val client = FakeLectioClient(
            AppResult.Success(fixture("dokumentoversigt_root.html")),
            AppResult.Success(fixture("dokumentoversigt_root.html")),
        )
        val repository = repo(client) { who }
        repository.load(null)
        who = Student(studentId = "54321", gymId = 999)
        assertNull(repository.peek(null))
        repository.load(null)
        assertEquals("DokumentOversigt.aspx?elevid=54321", client.gets.last().first)
    }

    @Test
    fun `the demo has two folders and three files and never asks Lectio`() = runTest {
        val client = FakeLectioClient()
        val repository = repo(client) { Student.Demo }

        val top = (repository.load(null) as AppResult.Success).data.page
        assertEquals(2, top.folders.size)
        val files = top.folders.sumOf { folder ->
            (repository.load(folder.id) as AppResult.Success).data.page.files.size
        }
        assertEquals(3, files)
        assertTrue(client.gets.isEmpty())
        assertNull("no 'Åbn i Lectio' for the demo school", repository.lectioOverviewUrl())
        assertTrue(repository.isDemo)
        assertTrue(DemoDocuments.files.all { DemoDocuments.isDemoFile(it) })
    }

    @Test
    fun `Åbn i Lectio is the school's document overview`() {
        assertEquals("https://www.lectio.dk/lectio/999/DokumentOversigt.aspx", repo(FakeLectioClient()).lectioOverviewUrl())
    }

    /** Read-only by construction: nothing in the feature can post to Lectio. */
    @Test
    fun `the documents feature contains no write request`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val sources = File(root, "dk/betterlectio/android/feature/documents").walk().filter { it.extension == "kt" }.toList() +
            File(root, "dk/betterlectio/android/ui/screens/more/DocumentsScreen.kt")
        assertTrue(sources.size >= 5)
        val write = Regex("""\b(postForm|postMultipart|postback|__doPostBack|dokumentupload|dokumentrediger)\s*\(""")
        for (file in sources) {
            assertFalse("${file.name} must not write to Lectio", write.containsMatchIn(file.readText()))
        }
    }
}
