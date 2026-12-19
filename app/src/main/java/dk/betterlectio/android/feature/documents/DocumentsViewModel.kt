package dk.betterlectio.android.feature.documents

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.betterlectio.android.R
import dk.betterlectio.android.core.analytics.AppAnalytics
import dk.betterlectio.android.core.i18n.UiText
import dk.betterlectio.android.core.radar.PageHealth
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.attachments.AttachmentActionResult
import dk.betterlectio.android.feature.attachments.AttachmentError
import dk.betterlectio.android.feature.attachments.AttachmentRef
import dk.betterlectio.android.feature.attachments.AttachmentRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One step down the folder tree. */
data class DocumentsCrumb(
    val folderId: String,
    val name: String,
    val kind: DocumentFolderKind,
    /** Children known from the parent's tree, shown if this folder's own page lacks it. */
    val knownChildren: List<DocumentFolder> = emptyList(),
)

/** What a file action is doing right now (one at a time). */
enum class DocumentFileAction { OPEN, SAVE, SHARE }

data class DocumentsUiState(
    /** Empty = the top level (Lectio's top folders). */
    val path: List<DocumentsCrumb> = emptyList(),
    /** Page of the folder on screen; null until it has loaded once. */
    val load: DocumentsLoad? = null,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    /** Why the folder on screen failed to load; only set while [load] is null. */
    val error: AppError? = null,
    /** URL of the file being downloaded (its row shows a spinner). */
    val busyFileUrl: String? = null,
    /** An image file shown in the in-app preview. */
    val imagePreview: DocumentFile? = null,
) {
    val atRoot: Boolean get() = path.isEmpty()

    /** Name of the folder on screen, null at the top level ("Dokumenter"). */
    val title: String? get() = path.lastOrNull()?.name

    val folders: List<DocumentFolder>
        get() {
            val page = load?.page ?: return emptyList()
            val here = path.lastOrNull() ?: return page.folders
            return DocumentParser.findFolder(here.folderId, page.folders)?.children ?: here.knownChildren
        }

    /** The top level lists folders only; Lectio's default folder is opened like any other. */
    val files: List<DocumentFile> get() = if (atRoot) emptyList() else load?.page?.files.orEmpty()

    val folderComment: String? get() = if (atRoot) null else load?.page?.folderComment

    val isEmpty: Boolean get() = load != null && folders.isEmpty() && files.isEmpty()
}

/**
 * Dokumenter: a read-only browser over Lectio's document tree. Folders open with a GET per folder
 * ([DocumentsRepository]); files are downloaded with the app session only when tapped, through the
 * shared [AttachmentRepository], and opened in the system viewer. Nothing is ever written to Lectio.
 */
@HiltViewModel
class DocumentsViewModel @Inject constructor(
    private val repository: DocumentsRepository,
    private val attachments: AttachmentRepository,
    private val demoFiles: DemoDocumentFiles,
) : ViewModel() {

    private val _state = MutableStateFlow(DocumentsUiState())
    val state: StateFlow<DocumentsUiState> = _state.asStateFlow()

    private val _messages = Channel<UiText>(Channel.BUFFERED)

    /** One-shot snackbar texts (file errors, "Gemt i Downloads"). */
    val messages: Flow<UiText> = _messages.receiveAsFlow()

    /** Pages seen while browsing, per folder (null = top level): going back up never waits. */
    private val pages = HashMap<String?, DocumentsLoad>()

    /** Bumped on every navigation; a load that finishes for an older level is dropped. */
    private var generation = 0

    /** "Åbn i Lectio" target, null in the demo. */
    val lectioUrl: String? get() = repository.lectioOverviewUrl()

    /** Opening Dokumenter from Mere: start at the top. */
    fun enter() {
        pages.clear()
        showLevel(emptyList())
    }

    fun openFolder(folder: DocumentFolder) {
        if (_state.value.loading && _state.value.load == null) return
        val crumb = DocumentsCrumb(folder.id, folder.name, folder.kind, folder.children)
        showLevel(_state.value.path + crumb)
    }

    /** Back: one folder up. False at the top level (the caller leaves Dokumenter). */
    fun up(): Boolean {
        val path = _state.value.path
        if (path.isEmpty()) return false
        showLevel(path.dropLast(1))
        return true
    }

    /** Jump to a folder in the breadcrumb ([depth] 0 = the top level). */
    fun jumpTo(depth: Int) {
        val path = _state.value.path
        if (depth < 0 || depth >= path.size) return
        showLevel(path.take(depth))
    }

    fun refresh() = load(force = true, silent = true)

    fun retry() = load(force = true, silent = false)

    private fun showLevel(path: List<DocumentsCrumb>) {
        generation++
        val folderId = path.lastOrNull()?.folderId
        val known = pages[folderId] ?: repository.peek(folderId)
        _state.update {
            it.copy(path = path, load = known, loading = known == null, refreshing = false, error = null)
        }
        if (known == null) load(force = false, silent = false)
    }

    private fun load(force: Boolean, silent: Boolean) {
        val path = _state.value.path
        val folderId = path.lastOrNull()?.folderId
        val myGeneration = generation
        val startedAt = SystemClock.elapsedRealtime()
        _state.update {
            when {
                silent || it.load != null -> it.copy(refreshing = true, error = null)
                else -> it.copy(loading = true, error = null)
            }
        }
        viewModelScope.launch {
            val result = repository.load(folderId, force)
            if (myGeneration != generation) return@launch
            when (result) {
                is AppResult.Success -> {
                    pages[folderId] = result.data
                    report(startedAt, folderId, result)
                    _state.update { it.copy(load = result.data, loading = false, refreshing = false, error = null) }
                }
                is AppResult.Failure -> {
                    report(startedAt, folderId, result)
                    if (_state.value.load != null) {
                        // Keep what's on screen; say why the refresh didn't land.
                        _state.update { it.copy(loading = false, refreshing = false) }
                        _messages.trySend(UiText.Res(R.string.documents_refresh_failed))
                    } else {
                        _state.update { it.copy(loading = false, refreshing = false, error = result.error) }
                    }
                }
            }
        }
    }

    // ── Files ───────────────────────────────────────────────────────────

    fun openFile(file: DocumentFile) = fileAction(file, DocumentFileAction.OPEN)

    fun saveFile(file: DocumentFile) = fileAction(file, DocumentFileAction.SAVE)

    fun shareFile(file: DocumentFile) = fileAction(file, DocumentFileAction.SHARE)

    fun dismissImagePreview() {
        _state.update { it.copy(imagePreview = null) }
    }

    private fun fileAction(file: DocumentFile, action: DocumentFileAction) {
        if (_state.value.busyFileUrl != null) return
        _state.update { it.copy(busyFileUrl = file.url) }
        viewModelScope.launch {
            try {
                if (repository.isDemo && !demoFiles.prepare(file)) {
                    _messages.trySend(UiText.Res(R.string.attachment_error_generic))
                    return@launch
                }
                // isFileHint: Lectio's /lc/<activity>/res/<id> links carry no file extension.
                val ref = AttachmentRef(name = file.name, url = file.url, isFileHint = true)
                val result = when (action) {
                    DocumentFileAction.OPEN -> attachments.open(ref)
                    DocumentFileAction.SAVE -> attachments.save(ref)
                    DocumentFileAction.SHARE -> attachments.share(ref)
                }
                when (result) {
                    AttachmentActionResult.ImagePreview -> _state.update { it.copy(imagePreview = file) }
                    AttachmentActionResult.Saved -> _messages.trySend(UiText.Res(R.string.attachment_saved))
                    is AttachmentActionResult.Failed -> _messages.trySend(UiText.Res(messageFor(result.error)))
                    else -> Unit
                }
            } finally {
                _state.update { it.copy(busyFileUrl = null) }
            }
        }
    }

    private fun messageFor(error: AttachmentError): Int = when (error) {
        AttachmentError.OFFLINE -> R.string.attachment_error_offline
        AttachmentError.SESSION -> R.string.attachment_error_session
        AttachmentError.ROBOT -> R.string.attachment_error_robot
        AttachmentError.EMPTY -> R.string.attachment_error_empty
        AttachmentError.HTML_INSTEAD_OF_FILE -> R.string.attachment_error_html
        AttachmentError.NO_APP -> R.string.attachment_error_no_app
        AttachmentError.GENERIC -> R.string.attachment_error_generic
    }

    private fun report(startedAt: Long, folderId: String?, result: AppResult<DocumentsLoad>) {
        if (repository.isDemo) return
        val base = mapOf<String, Any>("root" to (folderId == null))
        when (result) {
            is AppResult.Success -> {
                val load = result.data
                val health = load.health as? PageHealth.Failure
                AppAnalytics.captureLoad(
                    "documents",
                    if (load.stale) "failure" else "success",
                    startedAt,
                    base + buildMap<String, Any> {
                        put("file_count", load.page.files.size)
                        put("stale", load.stale)
                        health?.let { put("contract", it.reason) }
                    },
                )
            }
            is AppResult.Failure -> AppAnalytics.captureLoad(
                "documents",
                "failure",
                startedAt,
                base + buildMap<String, Any> {
                    put("failure_type", result.error.code)
                    (result.error as? AppError.Parsing)?.message
                        ?.takeIf { it.startsWith("dokumenter_") }
                        ?.let { put("contract", it) }
                },
            )
        }
    }
}
