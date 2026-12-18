package dk.betterlectio.android.feature.forside

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * forside.aspx against the anonymized shared corpus (test-corpus/fixtures/forside, synced
 * from lectio-corpus) plus small hand-written snippets for islands the corpus lacks.
 */
class ForsideParserTest {

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("test-corpus/fixtures/forside/$name")
            ?.bufferedReader(Charsets.UTF_8)?.readText()
            ?: error("missing test-corpus/fixtures/forside/$name (run scripts/sync-test-corpus.sh)")

    @Test
    fun aktuelt_24_092_folds_date_heading_and_keeps_links() {
        val page = ForsideParser.parse(fixture("24.092-real.html"))
        val a = page.announcements

        // 7 rows in Lectio, one of them is the 'Mandag den 14.12.26' heading.
        assertEquals(6, a.size)
        assertEquals("Opdater 'Mine oplysninger'.", a[0].text)
        assertEquals(1, a[0].priority)
        assertNull("rows above the first heading have no date", a[0].dateLabel)
        assertEquals(
            "https://www.lectio.dk/lectio/999/indstillinger/studentIndstillinger.aspx",
            a[0].links.single().url,
        )

        assertEquals("UDE kunazipudodu, RI sefodenose, ED ik-dag", a[1].text)
        assertEquals(2, a[1].priority)
        assertEquals("Mandag den 14.12.26", a[1].dateLabel)
        assertEquals("Malefumo lukket", a[2].text)
        assertEquals(3, a[2].priority)

        assertEquals("Skolens abegaverukekomerun", a[3].text)
        assertTrue(a[3].links.single().url.startsWith("https://nomu.unuguv.kap/"))
        assertEquals("http://dabagefebo.dk/book/?skole_id=&tinofa=4", a[4].links.single().url)

        // <br> becomes a line break; the headline is the first line only.
        val it = a[5]
        assertEquals(
            "IT-hjælp: Tirsdag og torsdag samt mandag i ulige uger\nIt-Tinofa sos. 4046 7660\nIT-ivuvudika migi.",
            it.text,
        )
        assertEquals("IT-hjælp: Tirsdag og torsdag samt mandag i ulige uger", it.headline)
        assertTrue(it.hasMore)
        assertEquals("Mandag den 14.12.26", it.dateLabel)
        assertEquals(a.size, a.map { it.id }.toSet().size)
    }

    @Test
    fun aktuelt_24_031_nowrap_variant() {
        val a = ForsideParser.parse(fixture("24.031-real.html")).announcements
        assertEquals(6, a.size)
        assertEquals("Tirsdag den 15.09.26", a[1].dateLabel)
        assertEquals("Ru, EP, Ku, SO, IK, Mo, EV, AZ, ME, Ma, GA, AV, RA, ED ludilomig, EGA, ZEF rigu", a[1].text)
        assertTrue(a.last().text.startsWith("IT-hjælp:"))
        assertEquals(3, a.last().text.lines().size)
    }

    @Test
    fun deadlines_from_opgaveaflevering_island() {
        val d = ForsideParser.parse(fixture("24.092-real.html")).deadlines
        assertEquals(2, d.size)
        assertEquals("27356304898", d[0].exerciseId)
        assertEquals("2v En", d[0].team)
        assertEquals("2v Skriftlig kommentar 2g/2", d[0].title)
        assertEquals(LocalDateTime.of(2026, 12, 15, 21, 0), d[0].deadline)
        assertEquals("32978689518", d[1].exerciseId)
        assertEquals("2v UG", d[1].team)
        assertEquals("005 Ret. mulofaditikavak va obakiregoren", d[1].title)
        assertEquals(LocalDateTime.of(2026, 12, 18, 16, 0), d[1].deadline)

        val older = ForsideParser.parse(fixture("24.031-real.html")).deadlines
        assertEquals(3, older.size)
        assertEquals("2g LO 2", older[0].team)
        assertEquals("afipav 1 razitosegulusutifotiruli", older[0].title)
        assertEquals(LocalDateTime.of(2026, 9, 23, 18, 30), older[0].deadline)
        assertEquals("002", older[1].title)
        assertEquals("Øvelse 3", older[2].title)
    }

    @Test
    fun homework_from_lektier_island() {
        val h = ForsideParser.parse(fixture("24.092-real.html")).homework
        assertEquals(4, h.size)
        assertEquals("48829431384", h[0].absId)
        assertEquals("2g SP 2", h[0].team)
        assertEquals(LocalDateTime.of(2026, 12, 14, 10, 5), h[0].lessonStart)
        assertTrue(h[0].text.startsWith("la evelu enig -roga i Umanoda, 24-27"))

        // Stops before 'Øvrigt indhold:'.
        assertEquals("2v Ke", h[2].team)
        assertTrue(h[2].text.contains("Esefud med kemi (bat), 96-99"))
        assertTrue(!h[2].text.contains("Øvrigt"))
        assertTrue(!h[2].text.contains("Are 44-49"))

        // A lesson title line above the date doesn't hide the time.
        assertEquals("2v fy", h[3].team)
        assertEquals(LocalDateTime.of(2026, 12, 16, 12, 25), h[3].lessonStart)

        // 'Ingen lektier de næste 7 dage.' is not homework.
        assertTrue(ForsideParser.parse(fixture("24.031-real.html")).homework.isEmpty())
    }

    @Test
    fun registrations_island_from_the_corpus() {
        // 24.092 has Lectio's 'Registreringer' island with the missing-cause row…
        assertEquals(
            AbsenceIslandState.Missing("Lektioner mangler fraværsårsag"),
            ForsideParser.parse(fixture("24.092-real.html")).absence,
        )
        // …24.031 has no such island at all, so nothing is known.
        assertEquals(AbsenceIslandState.Absent, ForsideParser.parse(fixture("24.031-real.html")).absence)
    }

    @Test
    fun registrations_island_missing_cause() {
        val html = registrationsIsland(
            """<tr class="DashWithScroll infoColOnly"><td class="infoCol prepend-fonticon-bullit-prio3">""" +
                """<a href="/lectio/999/subnav/fravaerelev_fravaersaarsager.aspx"><span>Lektioner mangler fraværsårsag</span></a></td></tr>""",
        )
        assertEquals(
            AbsenceIslandState.Missing("Lektioner mangler fraværsårsag"),
            ForsideParser.parse(html).absence,
        )
    }

    @Test
    fun registrations_island_without_missing_row_is_clear() {
        val html = registrationsIsland(
            """<tr><td class="norecord">Ingen registreringer</td></tr>""",
        )
        assertEquals(AbsenceIslandState.Clear, ForsideParser.parse(html).absence)
    }

    @Test
    fun broken_or_foreign_html_yields_empty_page() {
        val page = ForsideParser.parse("<html><body><p>Log ind</p></body></html>")
        assertTrue(page.announcements.isEmpty())
        assertTrue(page.deadlines.isEmpty())
        assertTrue(page.homework.isEmpty())
        assertEquals(AbsenceIslandState.Absent, page.absence)
    }

    @Test
    fun unsafe_links_are_dropped() {
        val html = """
            <table id="s_m_Content_Content_AktuelInformationDashboardBlock">
              <tr><td class="infoCol prepend-fonticon-bullit-prio3"><span>Se her
                <a href="javascript:alert(1)">klik</a> og <a href="mailto:x@example.com">mail</a></span></td></tr>
            </table>
        """.trimIndent()
        val a = ForsideParser.parse(html).announcements.single()
        assertTrue(a.links.isEmpty())
        assertEquals("Se her klik og mail", a.text)
    }

    private fun registrationsIsland(rows: String) = """
        <html><body>
        <div id="s_m_Content_Content_RegistreringerIsland_pa" class="islandContent">
          <div class="dashboardLinkHeader"><span class="dashboardLinkHeaderText">Registreringer</span></div>
          <table class="dashboard" id="s_m_Content_Content_RegistreringerDashBoardBlock">$rows</table>
        </div>
        </body></html>
    """.trimIndent()
}
