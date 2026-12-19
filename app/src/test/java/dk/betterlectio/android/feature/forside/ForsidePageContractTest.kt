package dk.betterlectio.android.feature.forside

import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.core.radar.HealthKind
import dk.betterlectio.android.core.radar.PageContracts
import dk.betterlectio.android.core.radar.ParserRunEvaluator
import dk.betterlectio.android.core.radar.ParserRunVerdict
import dk.betterlectio.android.core.radar.RadarInputs
import dk.betterlectio.android.core.radar.RadarLayout
import dk.betterlectio.android.core.radar.RadarOutcome
import dk.betterlectio.android.core.remoteconfig.InMemoryRemoteConfigPersistence
import dk.betterlectio.android.core.remoteconfig.RemoteConfigSource
import dk.betterlectio.android.core.remoteconfig.RemoteKillSwitch
import dk.betterlectio.android.core.remoteconfig.RemotePageKeys
import dk.betterlectio.android.core.remoteconfig.SupabaseRemoteConfigSource
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration

/**
 * forside.aspx through the change radar: the page contract (`forside_aktuel`,
 * `forside_lektier`, `forside_opgaver`), the Aktuelt was-non-empty guard, when a broken
 * fresh page is refused in favour of the last good one, and the `forside` kill-switch key
 * that hides only 'Aktuelt' in Skema's overview. Corpus fixtures and copies of them only.
 */
class ForsidePageContractTest {

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("test-corpus/fixtures/forside/$name")
            ?.bufferedReader(Charsets.UTF_8)?.readText()
            ?: error("missing test-corpus/fixtures/forside/$name (run scripts/sync-test-corpus.sh)")

    private val fixtures = listOf("24.031-real.html", "24.092-real.html")

    private fun judge(html: String, page: ForsidePage = ForsideParser.parse(html), lastAktuel: Int? = null): ParserRunVerdict =
        ParserRunEvaluator.evaluate(RadarInputs.forside(page, lastAktuel), html)

    private fun withoutAktuelt(html: String): String {
        val doc = Jsoup.parse(html)
        doc.getElementById(PageContracts.ForsideCard.AKTUEL.island)?.remove()
        doc.getElementById(PageContracts.ForsideCard.AKTUEL.block)?.remove()
        return doc.outerHtml()
    }

    // ── Contract ────────────────────────────────────────────────────────

    @Test
    fun everyCorpusForsidePassesItsContract() {
        for (name in fixtures) {
            val html = fixture(name)
            val page = ForsideParser.parse(html)
            assertTrue("$name parses Aktuelt", page.announcements.isNotEmpty())
            val verdict = judge(html, page, lastAktuel = page.announcements.size)
            assertEquals("$name: ${verdict.reason}", RadarOutcome.OK, verdict.outcome)
            assertEquals(RadarLayout.FORSIDE, verdict.layout)
            assertEquals("forside", verdict.page.wire)
        }
    }

    @Test
    fun nativeCountsComeFromTheCardsOwnIslands() {
        val doc = Jsoup.parse(fixture("24.092-real.html"))
        // 6 items plus Lectio's 'Mandag den 14.12.26' heading row.
        assertEquals(7, PageContracts.forsideNativeRows(doc, PageContracts.ForsideCard.AKTUEL))
        assertEquals(4, PageContracts.forsideNativeRows(doc, PageContracts.ForsideCard.LEKTIER))
        assertEquals(2, PageContracts.forsideNativeRows(doc, PageContracts.ForsideCard.OPGAVER))
    }

    @Test
    fun anEmptyParseOfAFullPageFailsAndCountsAsMissingContent() {
        for (name in fixtures) {
            val html = fixture(name)
            val verdict = judge(html, ForsidePage())
            assertEquals(name, RadarOutcome.ERROR, verdict.outcome)
            assertEquals(name, "forside_aktuel_empty", verdict.reason)
            assertTrue(name, verdict.missesContent)
        }
    }

    @Test
    fun losingOnlyTheHandInsIsCaughtToo() {
        val html = fixture("24.092-real.html")
        val page = ForsideParser.parse(html).copy(deadlines = emptyList())
        val verdict = judge(html, page)
        assertEquals("forside_opgaver_empty", verdict.reason)
        assertTrue(verdict.missesContent)
    }

    @Test
    fun anchorFreeRouteFindsAktueltRowsWhenTheIdsAreRenamed() {
        // Lectio renames the ids but keeps the card's stem (…_v2): the rows are still found,
        // so a parser that lost them is reported.
        val html = fixture("24.092-real.html")
            .replace("AktuelInformationIsland_pa", "AktuelInformationIsland_pa_v2")
            .replace("AktuelInformationDashboardBlock", "AktuelInformationDashboardBlockV2")
        val doc = Jsoup.parse(html)
        assertFalse(PageContracts.forsideAnchorPresent(doc, PageContracts.ForsideCard.AKTUEL))
        assertTrue(PageContracts.forsideNativeRows(doc, PageContracts.ForsideCard.AKTUEL) >= 6)
        val lost = ForsideParser.parse(html).copy(announcements = emptyList())
        assertEquals("forside_aktuel_empty", judge(html, lost).reason)
    }

    // ── Was-non-empty ───────────────────────────────────────────────────

    @Test
    fun aktueltVanishingAfterItHadItemsTripsTheGuard() {
        val html = withoutAktuelt(fixture("24.092-real.html"))
        val page = ForsideParser.parse(html)
        assertTrue(page.announcements.isEmpty())
        val verdict = judge(html, page, lastAktuel = 6)
        assertEquals(RadarOutcome.ERROR, verdict.outcome)
        assertEquals(HealthKind.WAS_NONEMPTY.wire, verdict.kind)
        assertEquals("forside_aktuel_was_nonempty", verdict.reason)
        assertTrue(verdict.missesContent)
    }

    @Test
    fun noEarlierItemsMeansNoGuard() {
        val html = withoutAktuelt(fixture("24.092-real.html"))
        val page = ForsideParser.parse(html)
        assertEquals(RadarOutcome.OK, judge(html, page, lastAktuel = null).outcome)
        assertEquals(RadarOutcome.OK, judge(html, page, lastAktuel = 0).outcome)
    }

    @Test
    fun anAktueltIslandThatIsThereButEmptyIsARealEmptyPage() {
        val doc = Jsoup.parse(fixture("24.092-real.html"))
        doc.getElementById(PageContracts.ForsideCard.AKTUEL.block)!!.select("tr").remove()
        val html = doc.outerHtml()
        val page = ForsideParser.parse(html)
        assertTrue(page.announcements.isEmpty())
        val verdict = judge(html, page, lastAktuel = 6)
        assertEquals(verdict.reason, RadarOutcome.OK, verdict.outcome)
        assertFalse(verdict.missesContent)
    }

    // ── Keeping the last good page ──────────────────────────────────────

    @Test
    fun aBrokenFreshPageKeepsTheLastGoodOneForUpToThreeDays() {
        val now = 1_800_000_000_000L
        val hour = Duration.ofHours(1).toMillis()
        assertTrue(ForsideRefreshPolicy.keepPrevious(true, now - hour, now))
        assertTrue(ForsideRefreshPolicy.keepPrevious(true, now - ForsideRefreshPolicy.KEEP_PREVIOUS_MAX.toMillis(), now))
        // After that, the broken page is the new normal (and the radar has reported it for days).
        assertFalse(ForsideRefreshPolicy.keepPrevious(true, now - ForsideRefreshPolicy.KEEP_PREVIOUS_MAX.toMillis() - 1, now))
        // A healthy page always replaces the old one; with no old page, anything beats nothing.
        assertFalse(ForsideRefreshPolicy.keepPrevious(false, now - hour, now))
        assertFalse(ForsideRefreshPolicy.keepPrevious(true, null, now))
        assertFalse(ForsideRefreshPolicy.keepPrevious(true, 0L, now))
    }

    // ── Kill switch key ─────────────────────────────────────────────────

    private val student = Student(studentId = "12345678", gymId = 94)

    private fun killSwitch(body: String): RemoteKillSwitch {
        val source = RemoteConfigSource { _, _ -> SupabaseRemoteConfigSource.classify(200, body) }
        return RemoteKillSwitch(source, InMemoryRemoteConfigPersistence(), "1.0.9", clock = { 1_800_000_000_000L })
            .also { runBlocking { it.refreshIfStale() } }
    }

    @Test
    fun forsideIsASectionKeyNotAScreen() {
        assertEquals("forside", RemotePageKeys.FORSIDE)
        assertTrue(RemotePageKeys.FORSIDE in RemotePageKeys.SECTION_KEYS)
        assertFalse(RemotePageKeys.FORSIDE in RemotePageKeys.ALL_KEYS)
        assertEquals(setOf("forside", "*"), RemotePageKeys.ruleKeysFor(RemotePageKeys.FORSIDE))
        assertNotNull(RemotePageKeys.lectioPath(RemotePageKeys.FORSIDE, student.studentId))
    }

    @Test
    fun aForsideRuleHidesAktueltOnlyForLiveStudents() {
        val ks = killSwitch("""{"rules2":[{"id":3,"key":"forside","mode":"native","platform":"android"}]}""")
        assertFalse(ForsideSection.enabled(ks, student))
        assertTrue("demo is never gated", ForsideSection.enabled(ks, Student.Demo))
    }

    @Test
    fun theWildcardAlsoHidesAktuelt() {
        val ks = killSwitch("""{"rules2":[{"key":"*","mode":"native","platform":"android"}]}""")
        assertFalse(ForsideSection.enabled(ks, student))
    }

    @Test
    fun otherPagesRulesAndNoRulesLeaveAktueltOn() {
        assertTrue(ForsideSection.enabled(killSwitch("""{"rules2":[{"key":"skema","mode":"native","platform":"android"}]}"""), student))
        assertTrue(ForsideSection.enabled(killSwitch("""{"rules2":[{"key":"forside","mode":"native","platform":"extension"}]}"""), student))
        assertTrue(ForsideSection.enabled(killSwitch("""{"rules2":[]}"""), student))
    }
}
