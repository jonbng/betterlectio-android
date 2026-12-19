package dk.betterlectio.android.ui.screens.more

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderShared
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dk.betterlectio.android.R
import dk.betterlectio.android.core.i18n.UiText
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.feature.documents.DocumentFile
import dk.betterlectio.android.feature.documents.DocumentFolder
import dk.betterlectio.android.feature.documents.DocumentFolderKind
import dk.betterlectio.android.feature.documents.DocumentsUiState
import dk.betterlectio.android.feature.documents.DocumentsViewModel
import dk.betterlectio.android.ui.components.AppListDivider
import dk.betterlectio.android.ui.components.AppListPrimary
import dk.betterlectio.android.ui.components.AppListRow
import dk.betterlectio.android.ui.components.AppListSecondary
import dk.betterlectio.android.ui.components.EmptyBox
import dk.betterlectio.android.ui.components.LectioImagePreviewDialog
import dk.betterlectio.android.ui.components.ListSkeleton
import dk.betterlectio.android.ui.components.SectionHeader
import dk.betterlectio.android.ui.components.openInSystemBrowser
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Dokumenter, rendered inside the More tab's scaffold: a read-only browser over Lectio's document
 * tree. The host owns the title and back ([DocumentsViewModel.up] walks one folder up first).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentsContent(
    viewModel: DocumentsViewModel,
    onMessage: (UiText) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lectioUrl = viewModel.lectioUrl
    val openInLectio: (() -> Unit)? = lectioUrl?.let { url ->
        {
            if (!openInSystemBrowser(context, url)) onMessage(UiText.Res(R.string.documents_browser_failed))
        }
    }

    // Every new visit starts at the top level; a configuration change keeps the folder.
    var entered by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!entered) {
            entered = true
            viewModel.enter()
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { onMessage(it) }
    }

    Column(modifier.fillMaxSize()) {
        if (!state.atRoot) {
            DocumentsBreadcrumb(state = state, onJump = viewModel::jumpTo)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.load == null && state.error != null -> DocumentsError(
                    error = state.error,
                    onRetry = viewModel::retry,
                    onOpenInLectio = openInLectio,
                )
                state.load == null -> ListSkeleton(rows = 8)
                else -> PullToRefreshBox(
                    isRefreshing = state.refreshing,
                    onRefresh = viewModel::refresh,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (state.isEmpty) {
                        // Scrollable, so pull-to-refresh still works on an empty folder.
                        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            EmptyBox(
                                text = stringResource(R.string.documents_empty),
                                description = stringResource(R.string.documents_empty_hint),
                                icon = Icons.Outlined.FolderOpen,
                                modifier = Modifier.padding(top = 48.dp),
                            )
                        }
                    } else {
                        DocumentsList(
                            state = state,
                            onOpenFolder = viewModel::openFolder,
                            onOpenFile = viewModel::openFile,
                            onSaveFile = viewModel::saveFile,
                            onShareFile = viewModel::shareFile,
                            onOpenInLectio = openInLectio,
                        )
                    }
                }
            }
        }
    }

    state.imagePreview?.let { file ->
        LectioImagePreviewDialog(
            url = file.url,
            contentDescription = file.name,
            onDismiss = viewModel::dismissImagePreview,
        )
    }
}

@Composable
private fun DocumentsBreadcrumb(state: DocumentsUiState, onJump: (Int) -> Unit) {
    val names = listOf(stringResource(R.string.more_documents)) + state.path.map { it.name }
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        names.forEachIndexed { index, name ->
            val current = index == names.lastIndex
            Text(
                text = name,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                color = if (current) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .then(if (current) Modifier else Modifier.clickable { onJump(index) })
                    .padding(horizontal = 6.dp, vertical = 6.dp),
            )
            if (!current) {
                Icon(
                    Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun DocumentsList(
    state: DocumentsUiState,
    onOpenFolder: (DocumentFolder) -> Unit,
    onOpenFile: (DocumentFile) -> Unit,
    onSaveFile: (DocumentFile) -> Unit,
    onShareFile: (DocumentFile) -> Unit,
    onOpenInLectio: (() -> Unit)?,
) {
    val folders = state.folders
    val files = state.files
    val showHeaders = folders.isNotEmpty() && files.isNotEmpty()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        if (state.load?.stale == true) {
            item(key = "stale") { DocumentsNotice(stringResource(R.string.documents_stale)) }
        }
        state.folderComment?.let { comment ->
            item(key = "comment") {
                Text(
                    comment,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        if (folders.isNotEmpty()) {
            if (showHeaders) item(key = "folders-header") { SectionHeader(stringResource(R.string.documents_section_folders)) }
            items(folders, key = { "folder-${it.id}" }) { folder ->
                FolderRow(folder, onClick = { onOpenFolder(folder) })
                AppListDivider()
            }
        }
        if (files.isNotEmpty()) {
            if (showHeaders) item(key = "files-header") { SectionHeader(stringResource(R.string.documents_section_files)) }
            items(files, key = { "file-${it.url}" }) { file ->
                FileRow(
                    file = file,
                    busy = state.busyFileUrl == file.url,
                    actionsEnabled = state.busyFileUrl == null,
                    onOpen = { onOpenFile(file) },
                    onSave = { onSaveFile(file) },
                    onShare = { onShareFile(file) },
                )
                AppListDivider()
            }
        }
        item(key = "footer") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
                Text(
                    stringResource(R.string.documents_readonly_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (onOpenInLectio != null) {
                    TextButton(onClick = onOpenInLectio, contentPadding = PaddingValues(horizontal = 0.dp)) {
                        Icon(
                            Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(stringResource(R.string.documents_open_in_lectio))
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentsNotice(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Outlined.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.size(10.dp))
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun FolderRow(folder: DocumentFolder, onClick: () -> Unit) {
    AppListRow(
        onClick = onClick,
        leading = {
            Icon(folderIcon(folder.kind), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        },
        trailing = {
            Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        },
    ) {
        AppListPrimary(folder.name, maxLines = 2)
        folder.comment?.let { AppListSecondary(it, maxLines = 2) }
    }
}

@Composable
private fun FileRow(
    file: DocumentFile,
    busy: Boolean,
    actionsEnabled: Boolean,
    onOpen: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val details = listOfNotNull(
        file.changedBy,
        file.date.ifBlank { null },
        file.size.ifBlank { null },
    ).joinToString(" · ")
    Box {
        AppListRow(
            onClick = { if (actionsEnabled) onOpen() },
            onLongClick = { if (actionsEnabled) menuOpen = true },
            leading = {
                Icon(fileIcon(file.extension), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            },
            trailing = {
                if (busy) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                } else {
                    IconButton(onClick = { menuOpen = true }, enabled = actionsEnabled) {
                        Icon(
                            Icons.Outlined.MoreVert,
                            contentDescription = stringResource(R.string.documents_file_actions_cd, file.name),
                        )
                    }
                }
            },
        ) {
            AppListPrimary(file.name, maxLines = 2)
            if (details.isNotEmpty()) AppListSecondary(details)
            if (file.comment.isNotBlank()) AppListSecondary(file.comment, maxLines = 2)
        }
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            modifier = Modifier.align(Alignment.TopEnd),
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.attachment_open)) },
                onClick = {
                    menuOpen = false
                    onOpen()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.documents_save_to_downloads)) },
                onClick = {
                    menuOpen = false
                    onSave()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.attachment_share)) },
                onClick = {
                    menuOpen = false
                    onShare()
                },
            )
        }
    }
}

/** "Kunne ikke hente dokumenterne" with "Prøv igen" and, outside the demo, "Åbn i Lectio". */
@Composable
private fun DocumentsError(
    error: AppError?,
    onRetry: () -> Unit,
    onOpenInLectio: (() -> Unit)?,
) {
    val hint = when (error) {
        AppError.Offline, is AppError.Network -> stringResource(R.string.documents_error_offline_hint)
        AppError.SessionExpired, AppError.Unauthorized -> stringResource(R.string.error_session_hint)
        AppError.RobotDetection -> stringResource(R.string.error_robot_hint)
        else -> stringResource(R.string.documents_error_hint)
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(40.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.documents_error),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            hint,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
        if (onOpenInLectio != null) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onOpenInLectio) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text(stringResource(R.string.documents_open_in_lectio), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun folderIcon(kind: DocumentFolderKind): ImageVector = when (kind) {
    DocumentFolderKind.RECENT -> Icons.Outlined.Schedule
    DocumentFolderKind.PERSONAL -> Icons.Outlined.FolderShared
    DocumentFolderKind.HOLD -> Icons.Outlined.Groups
    DocumentFolderKind.ACTIVITY -> Icons.Outlined.Event
    DocumentFolderKind.MATERIALS -> Icons.Outlined.Book
    DocumentFolderKind.FOLDER -> Icons.Outlined.Folder
}

private fun fileIcon(extension: String): ImageVector = when (extension) {
    "pdf" -> Icons.Outlined.PictureAsPdf
    "doc", "docx", "odt", "rtf", "pages", "txt", "md" -> Icons.Outlined.Description
    "xls", "xlsx", "ods", "csv", "numbers" -> Icons.Outlined.TableChart
    "ppt", "pptx", "odp", "key" -> Icons.Outlined.Slideshow
    "jpg", "jpeg", "png", "gif", "heic", "webp", "bmp", "svg" -> Icons.Outlined.Image
    "mp4", "mov", "avi", "mkv", "webm" -> Icons.Outlined.Movie
    "mp3", "m4a", "wav", "ogg", "flac" -> Icons.Outlined.AudioFile
    "zip", "rar", "7z", "tar", "gz" -> Icons.Outlined.FolderZip
    else -> Icons.AutoMirrored.Outlined.InsertDriveFile
}
