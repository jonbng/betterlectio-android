package dk.betterlectio.android.feature.assignments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * Teacher files and hand-ins on ElevAflevering (feedback 73739cef). Synthetic HTML that
 * mirrors Lectio's structure: the ExerciseFilePnl div sits between table rows, file hrefs
 * are both site-absolute and page-relative, and teacher rows carry a `T…` context card.
 */
class AssignmentDetailFilesTest {
    private val pageUrl = "https://www.lectio.dk/lectio/94/ElevAflevering.aspx?elevid=42&exerciseid=1"
    private val item = AssignmentItem(
        id = "1",
        title = "Rapport",
        team = "1x FY",
        week = 50,
        deadline = LocalDateTime.of(2026, 12, 11, 12, 0),
        status = "Venter",
        studentTime = 2.0,
        awaits = "Elev",
        note = "",
    )

    private val html = """
        <div id="m_Content_registerAfl_pa">
          <span id="m_Content_NameLbl">Rapport</span>
          <table class="ls-std-table-inputlist">
            <tr><th scope="row">Hold:</th><td>1x FY</td></tr>
            <tr><th scope="row">Ansvarlig:</th><td><span data-lectioContextCard="T5">Lise Lærer (LL)</span></td></tr>
            <tr><th scope="row">Afleveringsfrist:</th><td><label class="OnlyMobile">Afleveringsfrist:</label> 18/12-2026 23:59</td></tr>
            <div id="m_Content_ExerciseFilePnl">
            <tr>
              <th scope="row">Opgavebeskrivelse:</th>
              <td><div class="ls-elevaflevering-info-field"><label class="OnlyMobile">Opgavebeskrivelse:</label>
                <span class="ls-elevaflevering-value">
                  <a id="m_Content_opgaverDS_ctl00_showdocumentHyperlnk" href="/lectio/94/ExerciseFileGet.aspx?type=opgavedef&amp;exercisefileid=11"><img alt="Opgavebeskr." src="/lectio/img/doc.auto"> Øvelse 3.pdf</a><br>
                  <a href="ExerciseFileGet.aspx?type=opgavedef&amp;exercisefileid=12">Data.xlsx</a><br>
                  <a href="javascript:void(0)">Ikke en fil</a>
                </span></div></td>
            </tr>
            </div>
          </table>
        </div>
        <table id="m_Content_RecipientGV">
          <tr><th class="nodisplay"></th><th class="OnlyDesktop">Tidspunkt</th><th class="OnlyDesktop">Bruger</th><th class="OnlyDesktop">Indlæg</th><th class="OnlyDesktop">Dokument</th></tr>
          <tr>
            <td class="OnlyMobile"><span class="ls-elevaflevering-entry-label">Dokument:</span><span class="ls-elevaflevering-entry-value"><a href="/lectio/94/ExerciseFileGet.aspx?type=elevopgave&amp;entryid=21">min rapport.pdf</a></span></td>
            <td class="OnlyDesktop">7/12-2026 15:20</td>
            <td class="OnlyDesktop"><span data-lectioContextCard="S42">Ada Elev</span></td>
            <td class="OnlyDesktop"></td>
            <td class="OnlyDesktop"><a href="ExerciseFileGet.aspx?type=elevopgave&amp;entryid=21"><img alt="" src="/lectio/img/doc.auto">rapport_fÃ¦rdig.pdf</a></td>
          </tr>
          <tr>
            <td class="OnlyMobile"></td>
            <td class="OnlyDesktop">9/12-2026 08:00</td>
            <td class="OnlyDesktop"><span data-lectioContextCard="T5" title="Lise Lærer">LL</span></td>
            <td class="OnlyDesktop">Se mine kommentarer</td>
            <td class="OnlyDesktop"><a href="/lectio/94/ExerciseFileGet.aspx?type=elevopgave&amp;entryid=22">Rettet.pdf</a></td>
          </tr>
          <tr>
            <td class="OnlyMobile"></td>
            <td class="OnlyDesktop">9/12-2026 09:00</td>
            <td class="OnlyDesktop"><span data-lectioContextCard="S42">Ada Elev</span></td>
            <td class="OnlyDesktop"></td>
            <td class="OnlyDesktop"><a href="javascript:__doPostBack('x','y')">bilag.docx</a></td>
          </tr>
        </table>
    """.trimIndent()

    @Test
    fun teacher_files_come_from_the_opgavebeskrivelse_row_and_resolve_against_the_page() {
        val detail = AssignmentParser.parseDetail(html, item, "42", pageUrl)

        assertEquals(
            listOf(
                "Øvelse 3.pdf" to "https://www.lectio.dk/lectio/94/ExerciseFileGet.aspx?type=opgavedef&exercisefileid=11",
                // Page-relative href must stay under /lectio/94/ (it used to become a 404).
                "Data.xlsx" to "https://www.lectio.dk/lectio/94/ExerciseFileGet.aspx?type=opgavedef&exercisefileid=12",
            ),
            detail.files,
        )
    }

    @Test
    fun hand_ins_and_teacher_returns_keep_their_files_and_authorship() {
        val detail = AssignmentParser.parseDetail(html, item, "42", pageUrl)
        val (own, teacher, scriptOnly) = detail.submissions

        assertEquals("rapport_færdig.pdf", own.documentName)
        assertEquals(
            "https://www.lectio.dk/lectio/94/ExerciseFileGet.aspx?type=elevopgave&entryid=21",
            own.documentUrl,
        )
        assertFalse(own.isTeacher)

        assertTrue(teacher.isTeacher)
        assertEquals("Lise Lærer", teacher.user)
        assertEquals("Se mine kommentarer", teacher.comment)
        assertEquals("Rettet.pdf", teacher.documentName)

        // Script-only link: the name is still shown, but there is nothing to download.
        assertEquals("bilag.docx", scriptOnly.documentName)
        assertNull(scriptOnly.documentUrl)
    }

    @Test
    fun detail_page_deadline_wins_over_the_cached_list_value() {
        val detail = AssignmentParser.parseDetail(html, item, "42", pageUrl)
        assertEquals(LocalDateTime.of(2026, 12, 18, 23, 59), detail.item.deadline)
    }

    @Test
    fun missing_deadline_row_keeps_the_list_deadline() {
        val detail = AssignmentParser.parseDetail("<span id=\"m_Content_NameLbl\">X</span>", item, "42", pageUrl)
        assertEquals(item.deadline, detail.item.deadline)
    }

    @Test
    fun plain_text_teacher_author_is_recognised_by_the_responsible_name() {
        val plain = """
            <div id="m_Content_registerAfl_pa">
              <table class="ls-std-table-inputlist"><tr><th>Ansvarlig:</th><td>Lise Lærer</td></tr></table>
            </div>
            <table id="m_Content_RecipientGV">
              <tr><th>Tidspunkt</th><th>Bruger</th><th>Indlæg</th><th>Dokument</th></tr>
              <tr><td>9/12-2026 08:00</td><td>Lise Lærer</td><td>Godt</td><td></td></tr>
            </table>
        """.trimIndent()
        val detail = AssignmentParser.parseDetail(plain, item, "42", pageUrl)
        assertTrue(detail.submissions.single().isTeacher)
    }

    @Test
    fun resolve_file_href_rejects_non_files_and_resolves_relative_paths() {
        assertNull(AssignmentParser.resolveFileHref("#", pageUrl))
        assertNull(AssignmentParser.resolveFileHref("javascript:__doPostBack('a','b')", pageUrl))
        assertNull(AssignmentParser.resolveFileHref("mailto:x@example.com", pageUrl))
        assertEquals(
            "https://www.lectio.dk/lectio/94/GetFile.aspx?type=doc&id=3",
            AssignmentParser.resolveFileHref("GetFile.aspx?type=doc&id=3", pageUrl),
        )
        assertEquals(
            "https://www.lectio.dk/lectio/94/dokumenthent.aspx?documentid=9",
            AssignmentParser.resolveFileHref("/lectio/94/dokumenthent.aspx?documentid=9", pageUrl),
        )
    }

    @Test
    fun without_page_url_relative_links_fall_back_to_the_list_detail_url() {
        val withDetailUrl = item.copy(detailUrl = "/lectio/94/ElevAflevering.aspx?elevid=42&exerciseid=1")
        val detail = AssignmentParser.parseDetail(html, withDetailUrl, "42")
        assertEquals(
            "https://www.lectio.dk/lectio/94/ExerciseFileGet.aspx?type=opgavedef&exercisefileid=12",
            detail.files[1].second,
        )
    }
}
