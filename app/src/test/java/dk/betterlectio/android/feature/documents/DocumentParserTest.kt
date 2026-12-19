package dk.betterlectio.android.feature.documents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Folder tree: minimised, anonymised captures of a real DokumentOversigt.aspx (ids and
 * non-system folder names are placeholders). File grids: synthetic HTML in Lectio's grid shape
 * (the live captures were of empty folders), with made-up names only.
 */
class DocumentParserTest {

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("lectio/fixtures/documents/$name")!!
            .bufferedReader(Charsets.UTF_8).use { it.readText() }

    private val base = "https://www.lectio.dk/lectio/999/DokumentOversigt.aspx?elevid=1"

    // ── Tree (live-derived fixtures) ────────────────────────────────────

    @Test
    fun `top level of the tree with Lectio's default folder selected`() {
        val page = DocumentParser.parse(fixture("dokumentoversigt_root.html"), base)

        assertEquals(
            listOf("S1000000001__5", "S1000000001__", "S1000000001__2", "S1000000001__30"),
            page.folders.map { it.id },
        )
        assertEquals(
            listOf("Nyeste dokumenter", "Egne dokumenter", "Hold", "Grupper"),
            page.folders.map { it.name },
        )
        assertEquals(
            listOf(
                DocumentFolderKind.RECENT,
                DocumentFolderKind.PERSONAL,
                DocumentFolderKind.FOLDER,
                DocumentFolderKind.FOLDER,
            ),
            page.folders.map { it.kind },
        )
        assertNotNull("Lectio's tooltip is the folder comment", page.folders[0].comment)
        assertNull(page.folders[1].comment)

        assertEquals("S1000000001__", page.selectedFolderId)
        assertEquals("Egne dokumenter", page.folderName)
        assertNull("an empty infoText is no comment", page.folderComment)
        assertTrue(page.files.isEmpty())
        assertTrue(page.signals.treePresent)
        assertTrue(page.signals.gridPresent)
        assertTrue(page.signals.emptyMarker)
        assertEquals(0, page.signals.nativeFileLinks)
    }

    @Test
    fun `hold folders nest Aktiviteter, Holdmaterialer and a teacher's own folder`() {
        val page = DocumentParser.parse(fixture("dokumentoversigt_root.html"), base)
        val holds = page.folders.first { it.name == "Hold" }.children

        assertEquals(listOf("Hold 1", "Hold 2"), holds.map { it.name })
        assertTrue(holds.all { it.kind == DocumentFolderKind.HOLD })
        val second = holds[1].children
        assertEquals(listOf("Aktiviteter", "Holdmaterialer", "Mappe 1"), second.map { it.name })
        assertEquals(
            listOf(DocumentFolderKind.ACTIVITY, DocumentFolderKind.MATERIALS, DocumentFolderKind.FOLDER),
            second.map { it.kind },
        )
        assertEquals("H2000000002_FH3000000001_", second[2].id)

        val groups = page.folders.first { it.name == "Grupper" }.children
        assertEquals(listOf("Indbyggede grupper", "Egne grupper"), groups.map { it.name })
        assertEquals(1, groups[0].children.size)
    }

    @Test
    fun `a subfolder page selects that folder and keeps the whole tree`() {
        val page = DocumentParser.parse(fixture("dokumentoversigt_holdfolder.html"), base)

        assertEquals("H2000000002_FH3000000001_", page.selectedFolderId)
        assertEquals("Mappe 1", page.folderName)
        assertEquals(4, page.folders.size)
        assertTrue(page.subfolders.isEmpty())
        assertTrue(page.files.isEmpty())
        assertEquals(
            listOf("Hold", "Hold 2", "Mappe 1"),
            DocumentParser.path("H2000000002_FH3000000001_", page.folders).map { it.name },
        )
        assertEquals(
            listOf("Aktiviteter", "Holdmaterialer", "Mappe 1"),
            DocumentParser.findFolder("H2000000002__", page.folders)!!.children.map { it.name },
        )
    }

    // ── File grid (synthetic) ───────────────────────────────────────────

    private fun page(grid: String, label: String = "1x MA", comment: String = "") = """
        <html><body>
        <div class="ls-lectiofilepicker-container">
          <div id="s_m_Content_Content_FolderTreeView">
            <div lec-role="treeviewnodecontainer" lec-node-id="H200__">
              <div class="TreeNode-container">
                <img class="TreeNode-icon" src="/lectio/img/class.auto" />
                <a class="TreeNode selectedFolder"><div class="TreeNode-title">$label</div></a>
              </div>
              <div lec-role="ltv-sublist">
                <div lec-role="treeviewnodecontainer" lec-node-id="H200__6">
                  <div class="TreeNode-container">
                    <img class="TreeNode-icon" src="/lectio/img/lesson.auto" />
                    <a class="TreeNode"><div class="TreeNode-title">Aktiviteter</div></a>
                  </div>
                </div>
              </div>
            </div>
          </div>
          <h1><span id="s_m_Content_Content_FolderLabel">$label</span></h1>
          <div class="infoText">$comment</div>
          <div id="printfoldercontent">$grid</div>
        </div>
        </body></html>
    """

    private val fullGrid = """
        <table class="ls-table-layout5 lf-grid" id="s_m_Content_Content_DocumentGridView">
          <tr>
            <th class="OnlyDesktop"><input type="checkbox" /></th>
            <th><a href="javascript:__doPostBack('s${'$'}m${'$'}Content${'$'}Content${'$'}DocumentGridView','Sort${'$'}Name')">Filnavn</a></th>
            <th><a href="#" onclick="javascript:__doPostBack('x','Sort${'$'}Comments')">Kommentar</a></th>
            <th><a href="javascript:__doPostBack('x','Sort${'$'}ChangedBy')">Ændret af</a></th>
            <th><a href="javascript:__doPostBack('x','Sort${'$'}UploadedDate')">Dato</a></th>
            <th><a href="javascript:__doPostBack('x','Sort${'$'}Bytes')">Størrelse</a></th>
            <th></th>
          </tr>
          <tr>
            <td><input type="checkbox" /></td>
            <td><a href="/lectio/999/dokumenthent.aspx?documentid=5001&amp;elevid=1">Formelsamling.pdf</a></td>
            <td><span title="Brug den til prøven">Brug den til…</span></td>
            <td data-lectioContextCard="T1"><span class="prepend-fonticon-teacher" title="Lærer Eksempel">LE</span></td>
            <td>10/12-2026 08:12</td>
            <td>1,2&nbsp;MB</td>
            <td><a href="/lectio/999/dokumentrediger.aspx?dokumentid=5001">Rediger</a></td>
          </tr>
          <tr>
            <td><input type="checkbox" /></td>
            <td><a href="dokumenthent.aspx?documentid=5002">Opgaver uge 50.docx</a></td>
            <td>Til fredag</td>
            <td><span class="prepend-fonticon-student" title="Elev Eksempel">EE</span></td>
            <td>11/12-2026 14:03</td>
            <td>48 KB</td>
            <td></td>
          </tr>
          <tr>
            <td><input type="checkbox" /></td>
            <td><a href="https://example.com/dokumenthent.aspx?documentid=6">Fremmed vært.pdf</a></td>
            <td></td><td></td><td></td><td></td><td></td>
          </tr>
          <tr>
            <td><input type="checkbox" /></td>
            <td><a href="/lectio/999/dokumenthent.aspx?documentid=5001&amp;elevid=1">Formelsamling.pdf</a></td>
            <td></td><td></td><td></td><td></td><td></td>
          </tr>
        </table>
    """

    @Test
    fun `file grid is read by sort command, not by position`() {
        val parsed = DocumentParser.parse(page(fullGrid, comment = "Materialer til matematik"), base)

        // The file on another host is never listed, and a repeated link is listed once.
        assertEquals(listOf("Formelsamling.pdf", "Opgaver uge 50.docx"), parsed.files.map { it.name })
        assertEquals("Materialer til matematik", parsed.folderComment)
        assertEquals(listOf("Aktiviteter"), parsed.subfolders.map { it.name })

        val first = parsed.files[0]
        assertEquals("5001", first.id)
        assertEquals("pdf", first.extension)
        assertEquals("Brug den til prøven", first.comment)
        assertEquals("Lærer Eksempel", first.changedBy)
        assertTrue(first.changedByTeacher)
        assertEquals("10/12-2026 08:12", first.date)
        assertEquals("1,2 MB", first.size)
        assertEquals("https://www.lectio.dk/lectio/999/dokumenthent.aspx?documentid=5001&elevid=1", first.url)

        val second = parsed.files[1]
        assertEquals("Til fredag", second.comment)
        assertFalse(second.changedByTeacher)
        assertEquals("docx", second.extension)
        // Relative links resolve against the page.
        assertEquals("https://www.lectio.dk/lectio/999/dokumenthent.aspx?documentid=5002", second.url)

        // Two distinct lectio.dk download links in the folder content (the repeat and the other host never count).
        assertEquals(2, parsed.signals.nativeFileLinks)
    }

    @Test
    fun `Aktiviteter shows fewer columns in another order, read from header text`() {
        val grid = """
            <div id="s_m_Content_Content_DocumentGridView"><table>
              <tr><th>Dato</th><th>Filnavn</th><th>Kommentar</th><th>Størrelse</th></tr>
              <tr><td>ma 7/12 08:15</td><td><a href="/lectio/999/lc/7001/res/8001">Noter</a></td><td>Lektion 3</td><td>200 KB</td></tr>
            </table></div>
        """
        val file = DocumentParser.parse(page(grid, label = "Aktiviteter"), base).files.single()
        assertEquals("8001", file.id)
        assertEquals("Noter", file.name)
        assertEquals("", file.extension)
        assertEquals("ma 7/12 08:15", file.date)
        assertEquals("Lektion 3", file.comment)
        assertEquals("200 KB", file.size)
        assertNull(file.changedBy)
    }

    @Test
    fun `an unknown column stays unknown instead of shifting the others`() {
        val grid = """
            <table id="s_m_Content_Content_DocumentGridView">
              <tr><th>Ny kolonne</th><th>Filnavn</th><th>Dato</th></tr>
              <tr><td>x</td><td><a href="/lectio/999/dokumenthent.aspx?documentid=1">a.txt</a></td><td>1/1-2027</td></tr>
            </table>
        """
        val file = DocumentParser.parse(page(grid), base).files.single()
        assertEquals("a.txt", file.name)
        assertEquals("1/1-2027", file.date)
        assertEquals("", file.size)
    }

    @Test
    fun `Lectio's narrow layout puts the whole file in one cell`() {
        val grid = """
            <table id="s_m_Content_Content_DocumentGridView">
              <tr><th>Dokumenter</th></tr>
              <tr><td class="OnlyMobile">
                <a href="/lectio/999/dokumenthent.aspx?documentid=42">Plan.xlsx</a>
                <div class="document-list-datetime">12/12-2026 09:14</div>
                <span class="prepend-fonticon-teacher" title="Lærer Eksempel">LE</span>
              </td></tr>
            </table>
        """
        val file = DocumentParser.parse(page(grid), base).files.single()
        assertEquals("Plan.xlsx", file.name)
        assertEquals("xlsx", file.extension)
        assertEquals("12/12-2026 09:14", file.date)
        assertEquals("Lærer Eksempel", file.changedBy)
        assertTrue(file.changedByTeacher)
    }

    @Test
    fun `an empty folder has no files and Lectio's empty marker`() {
        val grid = """
            <table id="s_m_Content_Content_DocumentGridView">
              <tr><td colspan="9"><div class="noRecord">Ingen tilgængelige dokumenter i mappen.</div></td></tr>
            </table>
        """
        val parsed = DocumentParser.parse(page(grid), base)
        assertTrue(parsed.files.isEmpty())
        assertTrue(parsed.signals.emptyMarker)
        assertTrue(parsed.signals.gridPresent)
    }

    @Test
    fun `a page that isn't the document overview parses to nothing without throwing`() {
        val parsed = DocumentParser.parse("<html><body><p>Log ind</p></body></html>", base)
        assertTrue(parsed.folders.isEmpty())
        assertTrue(parsed.files.isEmpty())
        assertNull(parsed.selectedFolderId)
        assertNull(parsed.folderName)
        assertFalse(parsed.signals.treePresent)
        assertFalse(parsed.signals.gridPresent)
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    @Test
    fun helpers() {
        assertEquals("pdf", DocumentParser.fileExtension("Rapport.final.PDF"))
        assertEquals("", DocumentParser.fileExtension("uden endelse"))
        assertEquals("", DocumentParser.fileExtension("punktum."))
        assertEquals(DocumentFolderKind.MATERIALS, DocumentParser.folderKind("/lectio/img/book.auto"))
        assertEquals(DocumentFolderKind.FOLDER, DocumentParser.folderKind("/lectio/img/folder.gif"))

        assertNull(DocumentParser.documentUrl("https://example.com/x.pdf"))
        assertNull(DocumentParser.documentUrl("https://lectio.dk.example.com/x.pdf"))
        assertNull(DocumentParser.documentUrl("javascript:void(0)"))
        assertEquals(
            "https://www.lectio.dk/lectio/1/dokumenthent.aspx?documentid=1",
            DocumentParser.documentUrl("http://www.lectio.dk/lectio/1/dokumenthent.aspx?documentid=1#x"),
        )
        assertEquals("77", DocumentParser.documentId("https://www.lectio.dk/lectio/1/dokumenthent.aspx?dokumentid=77"))
        assertEquals("8001", DocumentParser.documentId("https://www.lectio.dk/lectio/1/lc/7001/res/8001"))
        assertNull(DocumentParser.documentId("https://www.lectio.dk/lectio/1/forside.aspx"))
    }
}
