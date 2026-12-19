package dk.betterlectio.android.feature.documents

import dk.betterlectio.android.core.radar.HealthKind
import dk.betterlectio.android.core.radar.PageHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentsPageContractTest {

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("lectio/fixtures/documents/$name")!!
            .bufferedReader(Charsets.UTF_8).use { it.readText() }

    private val root = DocumentParser.parse(fixture("dokumentoversigt_root.html"))
    private val holdFolder = DocumentParser.parse(fixture("dokumentoversigt_holdfolder.html"))

    private fun failure(health: PageHealth): PageHealth.Failure = health as PageHealth.Failure

    /** The hold-folder page with its grid swapped for [grid] (the tree stays). */
    private fun holdFolderWith(grid: String): DocumentFolderPage {
        val html = fixture("dokumentoversigt_holdfolder.html")
        val start = html.indexOf("<div id=\"printfoldercontent\">")
        val end = html.indexOf("<!-- END OF DocumentListPanel -->")
        return DocumentParser.parse(html.substring(0, start) + "<div id=\"printfoldercontent\">$grid</div>" + html.substring(end))
    }

    @Test
    fun `live-derived pages pass, empty folders included`() {
        assertEquals(PageHealth.Ok, DocumentsPageContract.check(root, requestedFolderId = null, lastFileCount = null))
        assertEquals(
            PageHealth.Ok,
            DocumentsPageContract.check(holdFolder, requestedFolderId = "H2000000002_FH3000000001_", lastFileCount = null),
        )
        // Lectio marks the folder empty itself: a folder that had files last time is really empty now.
        assertEquals(
            PageHealth.Ok,
            DocumentsPageContract.check(holdFolder, requestedFolderId = "H2000000002_FH3000000001_", lastFileCount = 4),
        )
    }

    @Test
    fun `no folder tree is a missing tree`() {
        val page = DocumentParser.parse("<html><body><div id='masterContent'><table><tr><td>x</td></tr></table></div></body></html>")
        val health = failure(DocumentsPageContract.check(page, requestedFolderId = null, lastFileCount = null))
        assertEquals(DocumentsPageContract.CHECK_TREE, health.check)
        assertEquals(HealthKind.MISSING, health.kind)
        assertEquals("dokumenter_tree_missing", health.reason)
        assertTrue(DocumentsPageContract.blocksContent(health))
    }

    @Test
    fun `Lectio listing another folder than the one asked for is a mismatch`() {
        val health = failure(DocumentsPageContract.check(root, requestedFolderId = "H2000000002__", lastFileCount = null))
        assertEquals(DocumentsPageContract.CHECK_FOLDER, health.check)
        assertEquals(HealthKind.MISSING, health.kind)
        assertTrue(DocumentsPageContract.blocksContent(health))
    }

    @Test
    fun `download links the grid parser missed fail coverage`() {
        // Headers renamed beyond recognition: Lectio shows two files, the parser reads none.
        val page = holdFolderWith(
            """
            <table id="s_m_Content_Content_DocumentGridView">
              <tr><th>Fil</th><th>Tid</th></tr>
              <tr><td><a href="/lectio/999/dokumenthent.aspx?documentid=1">a.pdf</a></td><td>1/1</td></tr>
              <tr><td><a href="/lectio/999/dokumenthent.aspx?documentid=2">b.pdf</a></td><td>2/1</td></tr>
            </table>
            """,
        )
        assertTrue(page.files.isEmpty())
        val health = failure(DocumentsPageContract.check(page, "H2000000002_FH3000000001_", lastFileCount = null))
        assertEquals(DocumentsPageContract.CHECK_FILES, health.check)
        assertEquals(HealthKind.EMPTY, health.kind)
        assertEquals(2, health.nativeRows)
        assertTrue("never 'Mappen er tom' while Lectio shows files", DocumentsPageContract.blocksContent(health))
    }

    @Test
    fun `a folder that had files and lost its grid without an empty marker was non-empty`() {
        val page = holdFolderWith("<div class='somethingNew'></div>")
        assertFalse(page.signals.gridPresent)
        assertFalse(page.signals.emptyMarker)

        val health = failure(DocumentsPageContract.check(page, "H2000000002_FH3000000001_", lastFileCount = 3))
        assertEquals(HealthKind.WAS_NONEMPTY, health.kind)
        assertEquals("dokumenter_files_was_nonempty", health.reason)
        assertTrue(DocumentsPageContract.blocksContent(health))

        // No earlier page to compare with: not judged.
        assertEquals(PageHealth.Ok, DocumentsPageContract.check(page, "H2000000002_FH3000000001_", lastFileCount = null))
        assertEquals(PageHealth.Ok, DocumentsPageContract.check(page, "H2000000002_FH3000000001_", lastFileCount = 0))
    }

    @Test
    fun `a partial file list is reported but still shown`() {
        val partial = PageHealth.Failure(DocumentsPageContract.CHECK_FILES, HealthKind.PARTIAL, 10)
        assertFalse(DocumentsPageContract.blocksContent(partial))
        assertFalse(DocumentsPageContract.blocksContent(PageHealth.Ok))
    }
}
