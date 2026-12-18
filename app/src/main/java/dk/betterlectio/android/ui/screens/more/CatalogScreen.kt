package dk.betterlectio.android.ui.screens.more

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import dagger.hilt.android.EntryPointAccessors
import dk.betterlectio.android.R
import dk.betterlectio.android.feature.directory.DirectoryEntity
import dk.betterlectio.android.feature.directory.DirectoryEntityKind
import dk.betterlectio.android.feature.directory.labelRes
import dk.betterlectio.android.feature.directory.pluralLabelRes
import dk.betterlectio.android.feature.messages.MessageRecipient
import dk.betterlectio.android.feature.settings.CalendarStyle
import dk.betterlectio.android.ui.components.AppListDivider
import dk.betterlectio.android.ui.components.AppListPrimary
import dk.betterlectio.android.ui.components.AppListRow
import dk.betterlectio.android.ui.components.AppListSecondary
import dk.betterlectio.android.ui.components.AvatarRepositoryEntryPoint
import dk.betterlectio.android.ui.components.DetailSheetHeader
import dk.betterlectio.android.ui.components.DetailSheetPadding
import dk.betterlectio.android.ui.components.EmptyBox
import dk.betterlectio.android.ui.components.ErrorBox
import dk.betterlectio.android.ui.components.InitialsAvatar
import dk.betterlectio.android.ui.components.LectioImagePreviewDialog
import dk.betterlectio.android.ui.components.LoadingBox
import dk.betterlectio.android.ui.components.PersonAvatar
import dk.betterlectio.android.ui.components.SectionHeader

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PersonActionsSheet(
    entity: DirectoryEntity,
    pinned: Boolean,
    onDismiss: () -> Unit,
    onOpenSchedule: () -> Unit,
    onWriteMessage: () -> Unit,
    onViewClass: () -> Unit,
    onTogglePin: () -> Unit,
) {
    val context = LocalContext.current
    val avatarRepo = remember {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            AvatarRepositoryEntryPoint::class.java,
        ).avatarRepository()
    }
    var previewUrl by remember(entity.id, entity.avatarUrl) {
        mutableStateOf(
            avatarRepo.peekUrl(
                entityId = entity.id,
                name = entity.name,
                knownUrl = entity.avatarUrl,
            ) ?: entity.avatarUrl,
        )
    }
    var showPhotoPreview by remember { mutableStateOf(false) }

    LaunchedEffect(entity.id, entity.avatarUrl, entity.kind) {
        val resolved = avatarRepo.resolveUrl(
            entityId = entity.id,
            name = entity.name,
            kind = entity.kind,
            knownUrl = entity.avatarUrl ?: previewUrl,
        )
        if (!resolved.isNullOrBlank()) previewUrl = resolved
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            DetailSheetPadding {
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .clickable(enabled = !previewUrl.isNullOrBlank()) {
                                showPhotoPreview = true
                            },
                    ) {
                        PersonAvatar(entity = entity, size = 120.dp)
                    }
                    Spacer(Modifier.height(16.dp))
                    DetailSheetHeader(
                        title = entity.name,
                        subtitle = entity.subtitle,
                        meta = stringResource(entity.kind.labelRes()),
                    )
                }

                PersonSheetAction(
                    icon = Icons.Default.CalendarMonth,
                    label = stringResource(R.string.directory_open_schedule),
                    onClick = onOpenSchedule,
                )
                PersonSheetAction(
                    icon = Icons.AutoMirrored.Filled.Message,
                    label = stringResource(R.string.directory_write_message),
                    onClick = onWriteMessage,
                )
                if (entity.kind == DirectoryEntityKind.STUDENT &&
                    !entity.subtitle.isNullOrBlank()
                ) {
                    PersonSheetAction(
                        icon = Icons.Default.School,
                        label = stringResource(
                            R.string.directory_view_class_named,
                            entity.subtitle!!,
                        ),
                        onClick = onViewClass,
                    )
                }
                PersonSheetAction(
                    icon = if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                    label = stringResource(
                        if (pinned) R.string.directory_unpin else R.string.directory_pin,
                    ),
                    onClick = onTogglePin,
                )
            }
        }
    }

    if (showPhotoPreview) {
        val url = previewUrl
        if (!url.isNullOrBlank()) {
            LectioImagePreviewDialog(
                url = url,
                contentDescription = entity.name,
                onDismiss = { showPhotoPreview = false },
            )
        }
    }
}

@Composable
internal fun PersonSheetAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    AppListRow(
        onClick = onClick,
        leading = {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
    ) {
        AppListPrimary(label, emphasized = true)
    }
    AppListDivider()
}


@Composable
internal fun DirectoryEntityRow(
    entity: DirectoryEntity,
    pinned: Boolean,
    onTogglePin: () -> Unit,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    AppListRow(
        onClick = onClick,
        onLongClick = onLongClick,
        leading = {
            when (entity.kind) {
                DirectoryEntityKind.STUDENT, DirectoryEntityKind.TEACHER ->
                    PersonAvatar(entity = entity)
                else -> InitialsAvatar(entity.name)
            }
        },
        trailing = {
            IconButton(onClick = onTogglePin) {
                Icon(
                    if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                    contentDescription = if (pinned) {
                        stringResource(R.string.directory_unpin)
                    } else {
                        stringResource(R.string.directory_pin)
                    },
                    tint = if (pinned) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        },
    ) {
        AppListPrimary(entity.name, emphasized = true)
        val meta = listOfNotNull(
            stringResource(entity.kind.labelRes()),
            entity.subtitle,
        ).joinToString(" · ")
        if (meta.isNotBlank()) AppListSecondary(meta)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CatalogContent(
    state: MoreUiState,
    viewModel: MoreViewModel,
    calendarStyle: CalendarStyle,
    listState: LazyListState,
    onComposeToPerson: ((MessageRecipient) -> Unit)?,
    previewDirectoryPersonPhoto: (DirectoryEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        when {
            state.personEntity != null -> {
                val person = state.personEntity!!
                if (person.kind == DirectoryEntityKind.STUDENT) {
                    StudentProfileScreen(
                        loading = state.loading,
                        entity = person,
                        profile = state.studentProfile,
                        week = state.personSchedule,
                        weekNumber = state.personWeek,
                        weekYear = state.personWeekYear,
                        pinned = state.pinnedIds.contains(person.id),
                        defaultCalendarStyle = calendarStyle,
                        displayTitle = viewModel::displayTitleForEvent,
                        accentFor = { Color(viewModel.accentArgbForEvent(it)) },
                        onWriteMessage = {
                            viewModel.composeToPerson(person)
                            onComposeToPerson?.invoke(
                                MessageRecipient(
                                    id = person.id,
                                    name = state.studentProfile
                                        ?.displayName(person.name)
                                        ?: person.name,
                                    kind = person.kind.name,
                                ),
                            )
                        },
                        onTogglePin = { viewModel.togglePin(person) },
                        onViewClass = {
                            val classEntity = person.copy(
                                subtitle = state.studentProfile?.className
                                    ?.takeIf { it.isNotBlank() }
                                    ?: person.subtitle,
                            )
                            viewModel.openPersonClass(classEntity)
                        },
                        onPrevWeek = { viewModel.shiftPersonWeek(-1) },
                        onNextWeek = { viewModel.shiftPersonWeek(1) },
                        onGoToToday = viewModel::goToPersonToday,
                        onLoadWeekForDate = viewModel::loadPersonWeekForDate,
                    )
                } else {
                    PersonSchedulePane(
                        loading = state.loading,
                        week = state.personSchedule,
                        weekNumber = state.personWeek,
                        weekYear = state.personWeekYear,
                        defaultCalendarStyle = calendarStyle,
                        displayTitle = viewModel::displayTitleForEvent,
                        accentFor = { Color(viewModel.accentArgbForEvent(it)) },
                        onPrevWeek = { viewModel.shiftPersonWeek(-1) },
                        onNextWeek = { viewModel.shiftPersonWeek(1) },
                        onGoToToday = viewModel::goToPersonToday,
                        onLoadWeekForDate = viewModel::loadPersonWeekForDate,
                        subtitle = person.subtitle,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            state.roomEntity != null -> {
                PersonSchedulePane(
                    loading = state.loading,
                    week = state.roomSchedule,
                    weekNumber = state.roomWeek,
                    weekYear = state.roomWeekYear,
                    defaultCalendarStyle = calendarStyle,
                    displayTitle = viewModel::displayTitleForEvent,
                    accentFor = { Color(viewModel.accentArgbForEvent(it)) },
                    onPrevWeek = { viewModel.shiftRoomWeek(-1) },
                    onNextWeek = { viewModel.shiftRoomWeek(1) },
                    onGoToToday = viewModel::goToRoomToday,
                    onLoadWeekForDate = viewModel::loadRoomWeekForDate,
                    subtitle = state.roomEntity!!.subtitle,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            state.directoryParent != null -> {
                if (state.loading) LoadingBox()
                else if (state.error != null && state.directoryMembers.isEmpty()) {
                    ErrorBox(state.error, onRetry = viewModel::retry)
                } else LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item {
                        SectionHeader(
                            stringResource(
                                R.string.directory_members_of,
                                state.directoryParent!!.name,
                            ),
                        )
                    }
                    if (state.directoryMembers.isEmpty()) {
                        item {
                            EmptyBox(
                                text = stringResource(R.string.directory_no_members),
                                description = stringResource(R.string.empty_directory_hint),
                                icon = Icons.Default.People,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(280.dp),
                            )
                        }
                    } else {
                        items(state.directoryMembers, key = { it.id }) { e ->
                            val openPerson: () -> Unit = {
                                when (e.kind) {
                                    DirectoryEntityKind.STUDENT -> {
                                        viewModel.openStudentProfile(e)
                                    }
                                    DirectoryEntityKind.TEACHER -> {
                                        viewModel.openPersonSheet(e)
                                    }
                                    else -> Unit
                                }
                            }
                            AppListRow(
                                onClick = openPerson,
                                onLongClick = { previewDirectoryPersonPhoto(e) },
                                leading = {
                                    PersonAvatar(entity = e)
                                },
                            ) {
                                AppListPrimary(e.name, emphasized = true)
                                val meta = listOfNotNull(
                                    stringResource(e.kind.labelRes()),
                                    e.subtitle,
                                ).joinToString(" · ")
                                if (meta.isNotBlank()) AppListSecondary(meta)
                            }
                            AppListDivider()
                        }
                    }
                }
            }
            else -> {
                Column(Modifier.fillMaxSize()) {
                    OutlinedTextField(
                        value = state.directoryQuery,
                        onValueChange = viewModel::onDirectoryQuery,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        placeholder = { Text(stringResource(R.string.more_directory_search)) },
                        singleLine = true,
                        shape = RoundedCornerShape(28.dp),
                    )
                    FlowRow(
                        Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = state.directoryKind == null,
                            onClick = { viewModel.onDirectoryKind(null) },
                            label = { Text(stringResource(R.string.filter_all)) },
                        )
                        DirectoryEntityKind.entries.take(6).forEach { kind ->
                            FilterChip(
                                selected = state.directoryKind == kind,
                                onClick = { viewModel.onDirectoryKind(kind) },
                                label = {
                                    Text(stringResource(kind.pluralLabelRes()))
                                },
                            )
                        }
                    }
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        thickness = 0.5.dp,
                    )
                    if (state.loading) LoadingBox()
                    else if (state.error != null && state.directory.isEmpty()) {
                        ErrorBox(state.error, onRetry = viewModel::retry)
                    } else if (state.directory.isEmpty()) {
                        EmptyBox(
                            text = stringResource(R.string.empty_directory),
                            description = stringResource(R.string.empty_directory_hint),
                            icon = Icons.Default.People,
                            actionLabel = if (state.directoryQuery.isNotBlank()) {
                                stringResource(R.string.cd_clear_search)
                            } else {
                                null
                            },
                            onAction = if (state.directoryQuery.isNotBlank()) {
                                { viewModel.onDirectoryQuery("") }
                            } else {
                                null
                            },
                        )
                    } else LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        val pinned = state.directory.filter { state.pinnedIds.contains(it.id) }
                        val rest = state.directory.filter { !state.pinnedIds.contains(it.id) }
                        fun onEntityClick(e: DirectoryEntity) {
                            when (e.kind) {
                                DirectoryEntityKind.CLASS, DirectoryEntityKind.HOLD ->
                                    viewModel.openDirectoryMembers(e)
                                DirectoryEntityKind.ROOM ->
                                    viewModel.openRoomSchedule(e)
                                DirectoryEntityKind.STUDENT ->
                                    viewModel.openStudentProfile(e)
                                DirectoryEntityKind.TEACHER ->
                                    viewModel.openPersonSheet(e)
                                else -> Unit
                            }
                        }
                        fun onEntityLongClick(e: DirectoryEntity) {
                            when (e.kind) {
                                DirectoryEntityKind.STUDENT,
                                DirectoryEntityKind.TEACHER,
                                -> previewDirectoryPersonPhoto(e)
                                else -> Unit
                            }
                        }
                        if (pinned.isNotEmpty()) {
                            item { SectionHeader(stringResource(R.string.directory_pinned)) }
                            items(pinned, key = { "pin-${it.id}" }) { e ->
                                DirectoryEntityRow(
                                    entity = e,
                                    pinned = true,
                                    onTogglePin = { viewModel.togglePin(e) },
                                    onClick = { onEntityClick(e) },
                                    onLongClick = { onEntityLongClick(e) },
                                )
                                AppListDivider()
                            }
                        }
                        items(rest, key = { it.id }) { e ->
                            DirectoryEntityRow(
                                entity = e,
                                pinned = false,
                                onTogglePin = { viewModel.togglePin(e) },
                                onClick = { onEntityClick(e) },
                                onLongClick = { onEntityLongClick(e) },
                            )
                            AppListDivider()
                        }
                    }
                }
            }
        }
    }
}
