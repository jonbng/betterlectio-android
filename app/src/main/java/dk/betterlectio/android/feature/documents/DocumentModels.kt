package dk.betterlectio.android.feature.documents

/** What a folder in Lectio's document tree holds, read from its tree icon. */
enum class DocumentFolderKind {
    /** "Nyeste dokumenter". */
    RECENT,

    /** "Egne dokumenter". */
    PERSONAL,

    /** A hold or group folder. */
    HOLD,

    /** A hold's "Aktiviteter" (files from its lessons). */
    ACTIVITY,

    /** A hold's "Holdmaterialer". */
    MATERIALS,

    /** Any other folder ("Hold", "Grupper", a teacher's own subfolder). */
    FOLDER,
}

data class DocumentFolder(
    /** Lectio's `lec-node-id`, e.g. `H123__6`; sent back as `folderid`. */
    val id: String,
    val name: String,
    val kind: DocumentFolderKind,
    /** Lectio's tooltip on the folder, if any. */
    val comment: String? = null,
    val children: List<DocumentFolder> = emptyList(),
)

data class DocumentFile(
    /** Document id from the download link, or the link itself when it has none. */
    val id: String,
    val name: String,
    /** Lower-case extension without the dot ("pdf"); empty when the name has none. */
    val extension: String,
    val comment: String = "",
    /** Full name of whoever last changed the file, when Lectio shows it. */
    val changedBy: String? = null,
    val changedByTeacher: Boolean = false,
    /** As Lectio shows it ("12/12-2026 09:14"). */
    val date: String = "",
    /** As Lectio shows it ("1,2 MB"). */
    val size: String = "",
    /** Absolute https URL on lectio.dk, fetched with the app session only when tapped. */
    val url: String,
)

/**
 * What the parser saw besides the data, for the page contract ([DocumentsPageContract]).
 * Counts and flags only.
 */
data class DocumentPageSignals(
    /** `#s_m_Content_Content_FolderTreeView` is on the page. */
    val treePresent: Boolean,
    /** The document grid (by id) is on the page. */
    val gridPresent: Boolean,
    /** Lectio's own "no documents" marker (`.noRecord`) is on the page. */
    val emptyMarker: Boolean,
    /** Download links Lectio shows in the folder content, counted without the grid's id or headers. */
    val nativeFileLinks: Int,
)

/** One `DokumentOversigt.aspx` page: the whole tree, plus the files of the folder Lectio selected. */
data class DocumentFolderPage(
    val folders: List<DocumentFolder>,
    /** The folder whose files are listed (`.selectedFolder` in the tree). */
    val selectedFolderId: String?,
    /** Heading of the listed folder (`FolderLabel`), or null when Lectio shows none. */
    val folderName: String?,
    val folderComment: String?,
    val files: List<DocumentFile>,
    val signals: DocumentPageSignals,
) {
    /** Direct subfolders of the listed folder (empty when Lectio selected none). */
    val subfolders: List<DocumentFolder>
        get() = selectedFolderId?.let { DocumentParser.findFolder(it, folders)?.children }.orEmpty()
}
