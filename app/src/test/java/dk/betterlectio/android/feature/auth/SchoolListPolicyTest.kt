package dk.betterlectio.android.feature.auth

import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.demo.DemoData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Synthetic HTML only (shape of lectio.dk's school picker); no network. */
class SchoolListPolicyTest {

    private val page = """
        <html><body><div id="schoolsdiv">
          <div class="buttonHeader"><a href="/lectio/517/default.aspx">Zeta Gymnasium</a></div>
          <div class="buttonHeader"><a href="/lectio/94/default.aspx">Alfa Skole</a></div>
          <div class="buttonHeader"><a href="/lectio/94/default.aspx">Alfa Skole</a></div>
          <div class="buttonHeader"><a href="/lectio/0/default.aspx">Bad zero id</a></div>
          <div class="buttonHeader"><a href="/lectio/12/default.aspx">   </a></div>
        </div></body></html>
    """.trimIndent()

    private val robotPage = "<html><body><h1>Robot</h1></body></html>"

    @Test
    fun parse_realShape_dedupesSortsAndDropsBadRows() {
        val schools = SchoolListPolicy.parseSchools(page)
        assertEquals(listOf(94, 517), schools.map { it.id })
        assertEquals(listOf("Alfa Skole", "Zeta Gymnasium"), schools.map { it.name })
        assertTrue(schools.none { it.isDemo })
    }

    @Test
    fun offline_noCache_isOfflineFailure_notDemoSchools() {
        val res = SchoolListPolicy.resolve(
            SchoolPageFetch.Error(UnknownHostException("www.lectio.dk")),
            staleCachedHtml = null,
        )
        assertEquals(AppResult.Failure(AppError.Offline), res)
    }

    @Test
    fun connectRefused_isOffline() {
        val res = SchoolListPolicy.resolve(SchoolPageFetch.Error(ConnectException()), null)
        assertEquals(AppError.Offline, res.errorOrNull())
    }

    @Test
    fun wrappedOfflineCause_isOffline() {
        val err = IOException("wrapped", UnknownHostException("x"))
        assertEquals(AppError.Offline, SchoolListPolicy.errorFor(SchoolPageFetch.Error(err)))
    }

    @Test
    fun timeout_isNetworkError_notOffline() {
        val res = SchoolListPolicy.resolve(
            SchoolPageFetch.Error(SocketTimeoutException("timeout")),
            staleCachedHtml = null,
        )
        assertTrue(res.errorOrNull() is AppError.Network)
    }

    @Test
    fun httpError_noCache_isNetworkFailure() {
        val res = SchoolListPolicy.resolve(SchoolPageFetch.HttpError(503), staleCachedHtml = null)
        assertEquals(AppError.Network("HTTP 503"), res.errorOrNull())
    }

    @Test
    fun pageWithoutSchools_noCache_isParsingFailure() {
        val res = SchoolListPolicy.resolve(SchoolPageFetch.Page(robotPage), staleCachedHtml = null)
        assertTrue(res.errorOrNull() is AppError.Parsing)
    }

    @Test
    fun offline_withStaleCache_usesCachedRealSchools() {
        val res = SchoolListPolicy.resolve(
            SchoolPageFetch.Error(UnknownHostException("www.lectio.dk")),
            staleCachedHtml = page,
        )
        assertEquals(listOf(94, 517), res.getOrNull()?.map { it.id })
    }

    @Test
    fun robotPage_withStaleCache_usesCache() {
        val res = SchoolListPolicy.resolve(SchoolPageFetch.Page(robotPage), staleCachedHtml = page)
        assertEquals(2, res.getOrNull()?.size)
    }

    @Test
    fun freshPage_winsOverStaleCache() {
        val fresh = page.replace("Zeta Gymnasium", "Zeta Gymnasium Ny")
        val res = SchoolListPolicy.resolve(SchoolPageFetch.Page(fresh), staleCachedHtml = page)
        assertTrue(res.getOrNull()!!.any { it.name == "Zeta Gymnasium Ny" })
    }

    @Test
    fun noFailurePath_everReturnsDemoSchools() {
        val fetches = listOf(
            SchoolPageFetch.Error(UnknownHostException()),
            SchoolPageFetch.Error(SocketTimeoutException()),
            SchoolPageFetch.HttpError(500),
            SchoolPageFetch.Page(""),
            SchoolPageFetch.Page(robotPage),
        )
        for (f in fetches) {
            val res = SchoolListPolicy.resolve(f, staleCachedHtml = null)
            assertTrue("expected failure for $f", res is AppResult.Failure)
        }
    }

    @Test
    fun demoSchools_areAllFlaggedAndNeverRealIds() {
        assertTrue(DemoData.schools.isNotEmpty())
        for (school in DemoData.schools) {
            assertTrue("${school.name} must be flagged demo", school.isDemo)
            assertTrue("${school.name} must not use a real Lectio id", school.id <= 0)
        }
    }
}
