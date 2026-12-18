package dk.betterlectio.android.core.remoteconfig

import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.ui.navigation.AppDestination
import dk.betterlectio.android.ui.screens.more.MoreDestination
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemotePageGateTest {

    private val student = Student(studentId = "12345678", gymId = 94)
    private var now = 1_800_000_000_000L

    /** Every page key the navigation host can ask for (tabs + Mere sub-pages), plus null. */
    private val allHostKeys: List<String?> =
        AppDestination.entries.map { RemotePageKeys.forRoute(it.route) } +
            MoreDestination.entries.map { RemotePageKeys.forMoreDestination(it.name) }

    private fun killSwitch(source: RemoteConfigSource) =
        RemoteKillSwitch(source, InMemoryRemoteConfigPersistence(), "1.0.8", clock = { now })

    private fun okSource(body: String) = RemoteConfigSource { _, _ ->
        SupabaseRemoteConfigSource.classify(200, body)
    }

    // ── Acceptance: with no RPC deployed the app behaves exactly as before ──

    @Test
    fun noRpcDeployedMeansEveryPageRendersNormally() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse().setResponseCode(404).setBody(
                    """{"code":"PGRST202","details":null,"hint":null,"message":"Could not find the function public.get_app_remote_config(p_app_version, p_platform) in the schema cache"}""",
                ),
            )
            val ks = killSwitch(SupabaseRemoteConfigSource(server.url("/").toString(), "key"))
            runBlocking { ks.refreshIfStale() }
            assertEquals("missing", ks.snapshot.value.lastOutcome)
            for (key in allHostKeys + RemotePageKeys.ALL_KEYS) {
                assertEquals("page $key", RemotePageDecision.Content, RemotePageGate.decide(ks, key, student))
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun beforeAnyFetchAndWhenOfflineEveryPageRendersNormally() {
        val ks = killSwitch { _, _ -> FetchResult.Failed("network") }
        for (key in allHostKeys) assertEquals(RemotePageDecision.Content, RemotePageGate.decide(ks, key, student))
        runBlocking { ks.refreshIfStale() }
        for (key in allHostKeys) assertEquals(RemotePageDecision.Content, RemotePageGate.decide(ks, key, student))
    }

    // ── Fallback decisions ──────────────────────────────────────────────

    @Test
    fun androidNativeRuleGivesAFallbackWithTheSameLectioPage() {
        val ks = killSwitch(okSource("""{"rev":"r2","rules2":[{"id":7,"key":"fravaer","mode":"native","platform":"android"}]}"""))
        runBlocking { ks.refreshIfStale() }
        val decision = RemotePageGate.decide(ks, RemotePageKeys.FRAVAER, student)
        assertTrue(decision is RemotePageDecision.Fallback)
        decision as RemotePageDecision.Fallback
        assertEquals("7", decision.rule.id)
        assertEquals("subnav/fravaerelev.aspx?elevid=12345678", decision.lectioPath)
        assertEquals(RemotePageDecision.Content, RemotePageGate.decide(ks, RemotePageKeys.SKEMA, student))
    }

    @Test
    fun extensionOrIosRulesNeverTouchAndroid() {
        val ks = killSwitch(
            okSource(
                """{"rules":[{"key":"*","mode":"native","browsers":[]}],
                    "rules2":[{"key":"*","mode":"native","platform":"extension"},
                              {"key":"*","mode":"native","platform":"ios"}]}""",
            ),
        )
        runBlocking { ks.refreshIfStale() }
        for (key in allHostKeys) assertEquals(RemotePageDecision.Content, RemotePageGate.decide(ks, key, student))
    }

    @Test
    fun demoStudentAndNoStudentAreNeverGated() {
        val ks = killSwitch(okSource("""{"rules2":[{"key":"*","mode":"native","platform":"android"}]}"""))
        runBlocking { ks.refreshIfStale() }
        assertTrue(RemotePageGate.decide(ks, RemotePageKeys.SKEMA, student) is RemotePageDecision.Fallback)
        assertEquals(RemotePageDecision.Content, RemotePageGate.decide(ks, RemotePageKeys.SKEMA, Student.Demo))
        assertEquals(RemotePageDecision.Content, RemotePageGate.decide(ks, RemotePageKeys.SKEMA, null))
        assertEquals(RemotePageDecision.Content, RemotePageGate.decide(ks, null, student))
    }

    @Test
    fun schoolScopedRuleOnlyHitsThatSchool() {
        val ks = killSwitch(okSource("""{"scopedRules":[{"key":"skema","mode":"native","platform":"android","schoolIds":[517]}]}"""))
        runBlocking { ks.refreshIfStale() }
        assertEquals(RemotePageDecision.Content, RemotePageGate.decide(ks, RemotePageKeys.SKEMA, student))
        assertTrue(RemotePageGate.decide(ks, RemotePageKeys.SKEMA, student.copy(gymId = 517)) is RemotePageDecision.Fallback)
    }

    // ── Page keys ───────────────────────────────────────────────────────

    @Test
    fun everyTabIsGatedExceptMoreWhichIsGatedPerSubPage() {
        assertEquals("skema", RemotePageKeys.forRoute(AppDestination.Schedule.route))
        assertEquals("beskeder", RemotePageKeys.forRoute(AppDestination.Messages.route))
        assertEquals("lektier", RemotePageKeys.forRoute(AppDestination.Homework.route))
        assertEquals("opgaver", RemotePageKeys.forRoute(AppDestination.Assignments.route))
        assertNull(RemotePageKeys.forRoute(AppDestination.More.route))
    }

    @Test
    fun nonLectioMoreScreensAreNeverGated() {
        for (name in listOf("ROOT", "TERM", "SETTINGS", "REFERRAL", "SOMETHING_NEW", null)) {
            assertNull(name, RemotePageKeys.forMoreDestination(name))
        }
    }

    @Test
    fun everyGatedPageHasAReadOnlyLectioPageInsideTheSchool() {
        val keys = allHostKeys.filterNotNull().toSet()
        assertEquals(RemotePageKeys.ALL_KEYS.toSet(), keys)
        for (key in keys) {
            val path = RemotePageKeys.lectioPath(key, student.studentId)
            assertNotNull(key, path)
            val url = RemoteFallbackWebPolicy.startUrl(student.gymId, path!!)
            assertNotNull("$key → $path", url)
            assertTrue(url!!.startsWith("https://www.lectio.dk/lectio/94/"))
        }
    }

    @Test
    fun nonNumericStudentIdGivesNoStudentScopedPath() {
        assertNull(RemotePageKeys.lectioPath(RemotePageKeys.FRAVAER, "abc"))
        assertNull(RemotePageKeys.lectioPath(RemotePageKeys.SKEMA, ""))
        assertEquals("OpgaverElev.aspx", RemotePageKeys.lectioPath(RemotePageKeys.OPGAVER, "abc"))
        assertNull(RemotePageKeys.lectioPath("unknown", "1"))
    }

    @Test
    fun scheduleAliasMatchesTheExtensionFeatureKey() {
        assertEquals(setOf("skema", "schedule", "*"), RemotePageKeys.ruleKeysFor("skema"))
        assertEquals(setOf("fravaer", "*"), RemotePageKeys.ruleKeysFor("fravaer"))
    }
}
