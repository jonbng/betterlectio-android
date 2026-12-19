package dk.betterlectio.android.feature.documents

/**
 * Dokumenter in the demo: two folders and three files, never fetched from Lectio. The files are
 * generated on the device when tapped ([DemoDocumentFiles]), so the demo can open them too.
 */
object DemoDocuments {

    const val PERSONAL_ID = "DEMO_S1__"
    const val HOLD_ID = "DEMO_H1__"

    /** Demo download URLs: never requested (the file is written to the attachment cache first). */
    private fun demoUrl(id: Int) = "https://www.lectio.dk/lectio/demo/dokumenthent.aspx?documentid=$id"

    private val holdFiles = listOf(
        DocumentFile(
            id = "9001",
            name = "Formelsamling.pdf",
            extension = "pdf",
            comment = "Den må I gerne have med til prøven",
            changedBy = "Mette Holm",
            changedByTeacher = true,
            date = "15/12-2026 08:12",
            size = "48 KB",
            url = demoUrl(9001),
        ),
        DocumentFile(
            id = "9002",
            name = "Opgaveark uge 51.pdf",
            extension = "pdf",
            changedBy = "Mette Holm",
            changedByTeacher = true,
            date = "17/12-2026 14:03",
            size = "32 KB",
            url = demoUrl(9002),
        ),
    )

    private val personalFiles = listOf(
        DocumentFile(
            id = "9003",
            name = "Noter til eksamen.txt",
            extension = "txt",
            changedBy = "Demo Elev",
            date = "18/12-2026 19:40",
            size = "2 KB",
            url = demoUrl(9003),
        ),
    )

    val folders: List<DocumentFolder> = listOf(
        DocumentFolder(PERSONAL_ID, "Egne dokumenter", DocumentFolderKind.PERSONAL),
        DocumentFolder(HOLD_ID, "3.x Matematik", DocumentFolderKind.HOLD),
    )

    val files: List<DocumentFile> get() = holdFiles + personalFiles

    /** The demo page for [folderId] (null: the top level, which lists the folders). */
    fun page(folderId: String?): DocumentFolderPage {
        val selected = folderId ?: PERSONAL_ID
        return DocumentFolderPage(
            folders = folders,
            selectedFolderId = selected,
            folderName = folders.firstOrNull { it.id == selected }?.name,
            folderComment = null,
            files = when (selected) {
                HOLD_ID -> holdFiles
                PERSONAL_ID -> personalFiles
                else -> emptyList()
            },
            signals = DocumentPageSignals(treePresent = true, gridPresent = true, emptyMarker = false, nativeFileLinks = 0),
        )
    }

    fun isDemoFile(file: DocumentFile): Boolean = files.any { it.url == file.url }
}
