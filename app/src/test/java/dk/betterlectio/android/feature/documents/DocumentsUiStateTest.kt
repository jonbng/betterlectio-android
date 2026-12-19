package dk.betterlectio.android.feature.documents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the browser shows per level: folders, files, empty and the title. */
class DocumentsUiStateTest {

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResourceAsStream("lectio/fixtures/documents/$name")!!
            .bufferedReader(Charsets.UTF_8).use { it.readText() }

    private val root = DocumentsLoad(DocumentParser.parse(fixture("dokumentoversigt_root.html")), fetchedAt = 0)
    private val holdFolder = DocumentsLoad(DocumentParser.parse(fixture("dokumentoversigt_holdfolder.html")), fetchedAt = 0)

    @Test
    fun `the top level lists Lectio's top folders and no files`() {
        val state = DocumentsUiState(load = root)
        assertTrue(state.atRoot)
        assertNull(state.title)
        assertEquals(listOf("Nyeste dokumenter", "Egne dokumenter", "Hold", "Grupper"), state.folders.map { it.name })
        assertTrue(state.files.isEmpty())
        assertFalse(state.isEmpty)
    }

    @Test
    fun `a level lists its own subfolders from the page's tree`() {
        val hold = DocumentParser.findFolder("H2000000002__", holdFolder.page.folders)!!
        val state = DocumentsUiState(
            path = listOf(DocumentsCrumb(hold.id, hold.name, hold.kind)),
            load = holdFolder,
        )
        assertEquals("Hold 2", state.title)
        assertEquals(listOf("Aktiviteter", "Holdmaterialer", "Mappe 1"), state.folders.map { it.name })
    }

    @Test
    fun `an empty leaf folder reads as empty`() {
        val state = DocumentsUiState(
            path = listOf(DocumentsCrumb("H2000000002_FH3000000001_", "Mappe 1", DocumentFolderKind.FOLDER)),
            load = holdFolder,
        )
        assertTrue(state.folders.isEmpty())
        assertTrue(state.files.isEmpty())
        assertTrue(state.isEmpty)
    }

    @Test
    fun `children known from the parent are used when the page's tree lacks the folder`() {
        val known = listOf(DocumentFolder("X__1", "Undermappe", DocumentFolderKind.FOLDER))
        val state = DocumentsUiState(
            path = listOf(DocumentsCrumb("X__", "Ukendt", DocumentFolderKind.FOLDER, known)),
            load = holdFolder,
        )
        assertEquals(known, state.folders)
    }

    @Test
    fun `nothing loaded yet is not empty`() {
        val state = DocumentsUiState(loading = true)
        assertFalse(state.isEmpty)
        assertTrue(state.folders.isEmpty())
    }
}
