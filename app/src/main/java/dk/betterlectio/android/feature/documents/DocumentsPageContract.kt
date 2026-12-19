package dk.betterlectio.android.feature.documents

import dk.betterlectio.android.core.radar.HealthKind
import dk.betterlectio.android.core.radar.PageHealth
import dk.betterlectio.android.core.radar.coverage

/**
 * Page contract for `DokumentOversigt.aspx`: does the parse cover what Lectio's page shows?
 *
 * Same rules as the other page contracts: only fail on clear evidence, and an empty folder that
 * Lectio itself marks as empty always passes (the student sees "Mappen er tom").
 *
 * - `dokumenter_tree` missing: no folder tree. Lectio renders the whole tree on every document
 *   page (at least "Nyeste dokumenter" and "Egne dokumenter"), so none means a renamed tree or
 *   a page that isn't the document overview at all.
 * - `dokumenter_folder` missing: we asked for one folder and Lectio listed another, so the files
 *   on the page belong to a different folder than the one on screen.
 * - `dokumenter_files` empty/partial: Lectio shows download links in the folder content (counted
 *   without the grid's id or headers) that the grid parser didn't get.
 * - `dokumenter_files` was_nonempty: the folder had files last time, this page has none, and
 *   neither the grid nor Lectio's "no documents" marker is there to say it's really empty.
 */
object DocumentsPageContract {

    const val CHECK_TREE = "dokumenter_tree"
    const val CHECK_FOLDER = "dokumenter_folder"
    const val CHECK_FILES = "dokumenter_files"

    /**
     * @param requestedFolderId the folder the page was fetched for (null: Lectio's default folder).
     * @param lastFileCount files the same folder had on the last page we showed (null: none).
     */
    fun check(page: DocumentFolderPage, requestedFolderId: String?, lastFileCount: Int?): PageHealth {
        if (!page.signals.treePresent || page.folders.isEmpty()) {
            return PageHealth.Failure(CHECK_TREE, HealthKind.MISSING, nativeRows = null)
        }
        if (requestedFolderId != null && page.selectedFolderId != null && page.selectedFolderId != requestedFolderId) {
            return PageHealth.Failure(CHECK_FOLDER, HealthKind.MISSING, nativeRows = null)
        }
        val files = coverage(CHECK_FILES, page.files.size, page.signals.nativeFileLinks)
        if (files is PageHealth.Failure) return files
        if (page.files.isEmpty() && (lastFileCount ?: 0) > 0 && !page.signals.gridPresent && !page.signals.emptyMarker) {
            return PageHealth.Failure(CHECK_FILES, HealthKind.WAS_NONEMPTY, nativeRows = lastFileCount)
        }
        return PageHealth.Ok
    }

    /**
     * True when the page must not be shown as is: the tree is gone, the folder is the wrong one,
     * or a non-empty folder would read as empty. A partial file list is still shown.
     */
    fun blocksContent(health: PageHealth): Boolean =
        health is PageHealth.Failure && health.kind != HealthKind.PARTIAL
}
