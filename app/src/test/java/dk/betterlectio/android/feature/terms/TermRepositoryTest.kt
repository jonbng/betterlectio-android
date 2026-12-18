package dk.betterlectio.android.feature.terms

import dk.betterlectio.android.core.lectio.LectioClient
import dk.betterlectio.android.core.lectio.model.FetchPriority
import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.core.lectio.model.LectioResponse
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TermRepositoryTest {

    private fun corpus(path: String): String =
        requireNotNull(javaClass.classLoader!!.getResourceAsStream("test-corpus/$path")) { "missing $path" }
            .bufferedReader(Charsets.UTF_8).readText()

    private fun termPage(selected: String, disabled: Boolean = false): String = """
        <html><body><form id="aspnetForm">
        <input type="hidden" name="__VIEWSTATEX" value="v" />
        <select name="s${'$'}m${'$'}ChooseTerm${'$'}term" id="s_m_ChooseTerm_term" class="yearselect"${if (disabled) " disabled=\"disabled\"" else ""}>
          <option ${if (selected == "2026") "selected=\"selected\"" else ""} value="2026">2026/27</option>
          <option ${if (selected == "2025") "selected=\"selected\"" else ""} value="2025">2025/26</option>
        </select></form></body></html>
    """.trimIndent()

    /** Records postbacks; answers with [postbackResult]. Never touches the network. */
    private class FakeLectioClient(var postbackResult: AppResult<LectioResponse>) : LectioClient {
        val postbacks = mutableListOf<Triple<String, String, Map<String, String>>>()

        override suspend fun get(
            pathOrUrl: String,
            priority: FetchPriority,
            credentials: LectioCredentials?,
            studentId: String?,
            gymId: Int?,
        ): AppResult<LectioResponse> = error("unexpected GET $pathOrUrl")

        override suspend fun postForm(
            pathOrUrl: String,
            fields: Map<String, String>,
            priority: FetchPriority,
            credentials: LectioCredentials?,
            studentId: String?,
            gymId: Int?,
            idempotent: Boolean,
        ): AppResult<LectioResponse> = error("unexpected POST $pathOrUrl")

        override suspend fun postMultipart(
            pathOrUrl: String,
            body: ByteArray,
            contentType: String,
            priority: FetchPriority,
            credentials: LectioCredentials?,
            studentId: String?,
            gymId: Int?,
        ): AppResult<LectioResponse> = error("unexpected multipart")

        override suspend fun getBytes(
            pathOrUrl: String,
            priority: FetchPriority,
            credentials: LectioCredentials?,
            studentId: String?,
            gymId: Int?,
        ): AppResult<ByteArray> = error("unexpected getBytes")

        override suspend fun postback(
            pathOrUrl: String,
            eventTarget: String,
            extra: Map<String, String>,
            priority: FetchPriority,
            credentials: LectioCredentials?,
            studentId: String?,
            gymId: Int?,
        ): AppResult<LectioResponse> {
            postbacks += Triple(pathOrUrl, eventTarget, extra)
            return postbackResult
        }

        override fun buildUrl(path: String, gymId: Int?): HttpUrl = "https://example.invalid/$path".toHttpUrl()
    }

    private fun ok(html: String) = AppResult.Success(
        LectioResponse(
            body = html,
            bytes = html.toByteArray(),
            finalUrl = "https://example.invalid/lectio/999/forside.aspx".toHttpUrl(),
            statusCode = 200,
        ),
    )

    @Test
    fun `failed postback returns the real error instead of success`() = runTest {
        val client = FakeLectioClient(AppResult.Failure(AppError.Offline))
        val result = TermSwitcher(client).switchTo("2025")
        assertEquals(AppResult.Failure(AppError.Offline), result)
        assertEquals("s\$m\$ChooseTerm\$term", client.postbacks.single().second)
        assertEquals(mapOf("s\$m\$ChooseTerm\$term" to "2025"), client.postbacks.single().third)
    }

    @Test
    fun `timed-out postback keeps its write-outcome error`() = runTest {
        val error = AppError.WriteOutcomeUnknown("timeout")
        val result = TermSwitcher(FakeLectioClient(AppResult.Failure(error))).switchTo("2025")
        assertEquals(AppResult.Failure(error), result)
    }

    @Test
    fun `Lectio still showing the old year is an error`() = runTest {
        val result = TermSwitcher(FakeLectioClient(ok(termPage(selected = "2026")))).switchTo("2025")
        assertTrue(result is AppResult.Failure)
        assertEquals(TermSwitcher.NOT_SWITCHED, ((result as AppResult.Failure).error as AppError.Unknown).message)
    }

    @Test
    fun `an answer without the year dropdown is not taken as success`() = runTest {
        val result = TermSwitcher(FakeLectioClient(ok("<html><body>Fejl</body></html>"))).switchTo("2025")
        assertTrue((result as AppResult.Failure).error is AppError.Parsing)
    }

    @Test
    fun `switch confirmed by the new selection returns the real term name`() = runTest {
        val result = TermSwitcher(FakeLectioClient(ok(termPage(selected = "2025")))).switchTo("2025")
        assertEquals(AppResult.Success(SchoolTerm("2025", "2025/26", true)), result)
    }

    @Test
    fun `parser reads options, selection and whether switching is possible`() {
        val choice = TermParser.parse(termPage(selected = "2025"))!!
        assertEquals(listOf("2026/27", "2025/26"), choice.terms.map { it.name })
        assertEquals("2025", choice.selected?.id)
        assertTrue(choice.switchable)
        assertFalse(TermParser.parse(termPage(selected = "2025", disabled = true))!!.switchable)
        assertNull(TermParser.parse("<html></html>"))
    }

    @Test
    fun `corpus forside - one year in a disabled dropdown, no duplicate from the select itself`() {
        for (version in listOf("24.031", "24.092")) {
            val choice = TermParser.parse(corpus("fixtures/forside/$version-real.html"))!!
            assertEquals(listOf(SchoolTerm("2026", "2026/27", true)), choice.terms)
            assertFalse("$version: a single, disabled year can't be switched", choice.switchable)
        }
    }

    @Test
    fun `term-scoped cache prefixes match the repositories' keys`() {
        assertEquals(
            listOf("grades_42", "absence_42", "schedule_42_", "homework_42", "assignments_42"),
            TermRepository.termScopedCachePrefixes("42"),
        )
    }
}
