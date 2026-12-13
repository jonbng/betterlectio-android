package dk.betterlectio.android.feature.questionnaires

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Synthetic HTML shaped like Lectio's spoergeskema_rapport.aspx (no real data). */
class QuestionnaireParserTest {

    private val base = "https://www.lectio.dk/lectio/999/spoergeskema/spoergeskema_rapport.aspx"

    private fun island(header: String, tableId: String, headerCells: String, rows: String) = """
        <section class='lf-island largeBlock'>
          <div role='heading' class='islandHeaderContainer'><span class='islandHeader'>$header</span></div>
          <div class='islandContent'><div class="ls-table-wrapper">
            <table class="ls-table-layout2 maxW lf-grid" id="$tableId">
              <tr class=" ">$headerCells</tr>
              $rows
            </table>
          </div></div>
        </section>
    """

    private val openHeader = """
        <th class="ls-hidden-smallscreen OnlyMobile" scope="col">&nbsp;</th>
        <th class="OnlyDesktop"><a href="javascript:__doPostBack('x','Sort${'$'}Name')">Titel</a></th>
        <th class="OnlyDesktop"><a href="javascript:void(0)">Ejer</a></th>
        <th class="OnlyDesktop"><a class="tooltiphead" title="t">Anonym</a></th>
        <th class="OnlyDesktop"><a class="tooltiphead" title="t">Svarfrist</a></th>
    """

    private val resultsHeader = """
        <th class="ls-hidden-smallscreen OnlyMobile">&nbsp;</th>
        <th class="OnlyDesktop"><a href="javascript:void(0)">Titel</a></th>
        <th class="OnlyDesktop"><a href="javascript:void(0)">Ejer</a></th>
        <th class="OnlyDesktop"><a href="javascript:void(0)">Svarfrist</a></th>
        <th class="OnlyDesktop"><a href="javascript:void(0)">Frigives</a></th>
        <th class="OnlyDesktop"><a href="javascript:void(0)">Udløber</a></th>
    """

    private fun openRow(id: String, title: String, owner: String, anon: String, deadline: String) = """
        <tr>
          <td class="OnlyMobile"><div class='buttonlink'><a href="/lectio/999/spoergeskema/spoergeskema_besvar.aspx?id=$id&amp;prevurl=spoergeskema%2fspoergeskema_rapport.aspx">$title</a></div>
            <label>Svarfrist: </label><span>$deadline</span></td>
          <td class="OnlyDesktop"><div class='buttonlink'><a href="/lectio/999/spoergeskema/spoergeskema_besvar.aspx?id=$id&amp;prevurl=spoergeskema%2fspoergeskema_rapport.aspx">$title</a></div></td>
          <td class="OnlyDesktop">$owner</td>
          <td class="OnlyDesktop">$anon</td>
          <td class="OnlyDesktop">$deadline</td>
        </tr>
    """

    private val noRecord = """<tr><td colspan="5"><div class="noRecord">Ingen spørgeskemaer...</div></td></tr>"""

    private fun page(vararg islands: String) =
        "<html><body><form>${islands.joinToString("\n")}</form></body></html>"

    @Test
    fun parsesOpenAndResultIslandsByHeaderText() {
        val html = page(
            island(
                "&#197;bne for besvarelse",
                "s_m_Content_Content_SpørgeskemaerÅbneForSvarGV",
                openHeader,
                openRow("111", "Trivselsundersøgelse", "Testlærer (TL)", "Ja", "20/12-2026 12:00") +
                    openRow("222", "Evaluering af faget", "Anden Lærer (AL)", "Nej", "18/12-2026 08:15"),
            ),
            island(
                "Åbne for rapportering",
                "s_m_Content_Content_SpørgeskemaerÅbneForRapporteringGV",
                resultsHeader,
                """
                <tr>
                  <td class="OnlyMobile"><a href="/lectio/999/spoergeskema/spoergeskemarapportering.aspx?id=333&amp;prevurl=x">Resultat-skema</a></td>
                  <td class="OnlyDesktop"><a href="/lectio/999/spoergeskema/spoergeskemarapportering.aspx?id=333&amp;prevurl=x">Resultat-skema</a></td>
                  <td class="OnlyDesktop">Testlærer (TL)</td>
                  <td class="OnlyDesktop">01/11-2026 11:00</td>
                  <td class="OnlyDesktop">02/11-2026 08:00</td>
                  <td class="OnlyDesktop">24/12-2026 09:50</td>
                </tr>
                """,
            ),
            island(
                "Egne sp&#248;rgeskemaer",
                "s_m_Content_Content_EgneSpørgeskemaerGV",
                "<th>Titel</th>",
                """<tr><td><a href="/lectio/999/spoergeskema/own.aspx?id=9">Mit eget</a></td></tr>""",
            ),
        )

        val list = QuestionnaireParser.parse(html, base)!!

        assertEquals(listOf("222", "111"), list.open.map { it.id }) // sorted by deadline
        val first = list.open.first()
        assertEquals("Evaluering af faget", first.title)
        assertEquals("Anden Lærer (AL)", first.owner)
        assertEquals(false, first.anonymous)
        assertEquals("18/12-2026 08:15", first.deadlineText)
        assertEquals(LocalDateTime.of(2026, 12, 18, 8, 15), first.deadline)
        assertEquals(
            "https://www.lectio.dk/lectio/999/spoergeskema/spoergeskema_besvar.aspx?id=222&prevurl=spoergeskema%2fspoergeskema_rapport.aspx",
            first.url,
        )
        assertEquals(true, list.open[1].anonymous)
        assertNull(first.answered)

        assertEquals(1, list.results.size)
        val result = list.results.single()
        assertEquals(QuestionnaireSection.RESULTS, result.section)
        assertEquals("333", result.id)
        assertEquals("02/11-2026 08:00", result.releaseText)
        assertEquals("24/12-2026 09:50", result.expiresText)
        // "Egne spørgeskemaer" is not a student-facing list.
        assertTrue(list.open.none { it.title == "Mit eget" } && list.results.none { it.title == "Mit eget" })
    }

    @Test
    fun emptyIslandsGiveEmptyListNotNull() {
        val html = page(
            island("Åbne for besvarelse", "a_ÅbneForSvarGV", openHeader, noRecord),
            island("Åbne for rapportering", "a_ÅbneForRapporteringGV", resultsHeader, noRecord),
        )
        val list = QuestionnaireParser.parse(html, base)
        assertNotNull(list)
        assertTrue(list!!.isEmpty)
    }

    @Test
    fun unrelatedPageReturnsNull() {
        assertNull(QuestionnaireParser.parse(page("<div class='islandHeader'>Aktuelt</div><table><tr><td>x</td></tr></table>"), base))
        assertNull(QuestionnaireParser.parse("<html><body>Log ind</body></html>", base))
    }

    @Test
    fun headerMatchingIsExactNotPrefix() {
        assertEquals(QuestionnaireSection.OPEN, QuestionnaireParser.sectionForHeader("  Åbne for   besvarelse "))
        assertNull(QuestionnaireParser.sectionForHeader("Åbne for besvarelse (arkiv)"))
        assertNull(QuestionnaireParser.sectionForHeader("Åbne"))
    }

    @Test
    fun fallsBackToGridIdWhenIslandHeaderChanges() {
        val html = page(
            island(
                "Spørgeskemaer du kan svare på",
                "s_m_Content_Content_SpørgeskemaerÅbneForSvarGV_SpørgeskemaerÅbneForSvarGV",
                openHeader,
                openRow("444", "Skema", "Lærer (L)", "Nej", "01/01-2027 10:00"),
            ),
        )
        val list = QuestionnaireParser.parse(html, base)!!
        assertEquals(listOf("444"), list.open.map { it.id })
    }

    @Test
    fun columnsFollowHeaderOrderAndOptionalAnsweredColumn() {
        val header = """
            <th>&nbsp;</th><th>Svarfrist</th><th>Besvaret</th><th>Titel</th>
        """
        val row = """
            <tr><td>m</td><td>05/01-2027 09:30</td><td>Ja</td>
              <td><a href="spoergeskema_besvar.aspx?id=555">Omvendt</a></td></tr>
        """
        val list = QuestionnaireParser.parse(page(island("Åbne for besvarelse", "t", header, row)), base)!!
        val item = list.open.single()
        assertEquals("Omvendt", item.title)
        assertEquals("05/01-2027 09:30", item.deadlineText)
        assertEquals(true, item.answered)
        assertNull(item.owner)
        // Relative href resolves against the page URL.
        assertEquals("https://www.lectio.dk/lectio/999/spoergeskema/spoergeskema_besvar.aspx?id=555", item.url)
    }

    @Test
    fun rowsWithoutLinksAreSkipped() {
        val row = """<tr><td></td><td>Ingen link</td><td>X</td><td>Nej</td><td>01/01-2027</td></tr>"""
        val list = QuestionnaireParser.parse(page(island("Åbne for besvarelse", "t", openHeader, row)), base)!!
        assertTrue(list.open.isEmpty())
    }

    @Test
    fun parsesDatesWithAndWithoutTime() {
        assertEquals(LocalDateTime.of(2026, 3, 7, 0, 0), QuestionnaireParser.parseDate("7/3-2026"))
        assertEquals(LocalDateTime.of(2026, 11, 16, 11, 0), QuestionnaireParser.parseDate("16/11-2026 11:00"))
        assertNull(QuestionnaireParser.parseDate("31/02-2026"))
        assertNull(QuestionnaireParser.parseDate("i morgen"))
    }
}
