package dk.betterlectio.android.feature.questionnaires

import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.feature.questionnaires.LectioFormWebPolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LectioFormWebPolicyTest {

    private val creds = LectioCredentials(
        autologinkey = "K-secret",
        sessionId = "S-123",
        additionalCookies = mapOf(
            "isloggedin3" to "Y",
            "BaseSchoolUrl" to "lectio/999",
            "autologinkeyV2" to "K-dup",
            "empty" to "",
            "bad;name" to "x",
        ),
    )

    @Test
    fun webViewNeverGetsTheAutologinKey() {
        val cookies = LectioFormWebPolicy.webViewCookies(creds)
        val all = cookies.joinToString("\n") { it.second }
        assertFalse(all.contains("autologinkeyV2"))
        assertFalse(all.contains("K-secret"))
        assertFalse(all.contains("K-dup"))
        assertEquals(
            listOf("ASP.NET_SessionId", "BaseSchoolUrl", "isloggedin3"),
            cookies.map { it.first },
        )
        assertEquals("ASP.NET_SessionId=S-123; Path=/; Secure; HttpOnly", cookies.first().second)
    }

    @Test
    fun noSessionIdMeansNoHandOff() {
        assertTrue(LectioFormWebPolicy.webViewCookies(creds.clearingSessionId()).isEmpty())
    }

    @Test
    fun startUrlMustBeOwnSchoolQuestionnairePage() {
        val ok = "https://www.lectio.dk/lectio/999/spoergeskema/spoergeskema_besvar.aspx?id=1"
        assertTrue(LectioFormWebPolicy.isAllowedStartUrl(ok, 999))
        assertFalse(LectioFormWebPolicy.isAllowedStartUrl(ok, 998))
        assertFalse(LectioFormWebPolicy.isAllowedStartUrl(ok.replace("https", "http"), 999))
        assertFalse(LectioFormWebPolicy.isAllowedStartUrl("https://evil.example/lectio/999/spoergeskema/x", 999))
        assertFalse(LectioFormWebPolicy.isAllowedStartUrl("https://www.lectio.dk/lectio/999/beskeder2.aspx", 999))
        assertFalse(LectioFormWebPolicy.isAllowedStartUrl("not a url", 999))
    }

    @Test
    fun blocksLogoutAndInterceptsLogin() {
        assertEquals(Decision.BlockLogout, LectioFormWebPolicy.decide("https://www.lectio.dk/lectio/999/logout.aspx", true))
        assertEquals(Decision.SessionLost, LectioFormWebPolicy.decide("https://www.lectio.dk/lectio/999/login.aspx?prevurl=x", true))
        assertEquals(Decision.SessionLost, LectioFormWebPolicy.decide("https://www.lectio.dk/lectio/login_list.aspx", false))
        assertEquals(Decision.SessionLost, LectioFormWebPolicy.decide("https://broker.unilogin.dk/auth/x", false))
        assertEquals(Decision.SessionLost, LectioFormWebPolicy.decide("https://mitid.dk/x", false))
    }

    @Test
    fun overviewReturnFinishesOnlyWhenOpenedOnAForm() {
        val overview = "https://www.lectio.dk/lectio/999/spoergeskema/spoergeskema_rapport.aspx"
        assertEquals(Decision.Finished, LectioFormWebPolicy.decide(overview, finishOnOverview = true))
        assertEquals(Decision.Allow, LectioFormWebPolicy.decide(overview, finishOnOverview = false))
        assertEquals(
            Decision.Allow,
            LectioFormWebPolicy.decide("https://www.lectio.dk/lectio/999/spoergeskema/spoergeskema_besvar.aspx?id=1", true),
        )
    }

    @Test
    fun externalLinksLeaveTheWebView() {
        assertEquals(
            Decision.External("https://example.com/info"),
            LectioFormWebPolicy.decide("https://example.com/info", true),
        )
        assertEquals(Decision.External("mailto:x@example.com"), LectioFormWebPolicy.decide("mailto:x@example.com", true))
        assertEquals(Decision.Allow, LectioFormWebPolicy.decide("about:blank", true))
    }
}
