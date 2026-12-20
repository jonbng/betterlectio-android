package dk.betterlectio.android.ui.screens.more

import androidx.compose.foundation.clickable
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoorFront
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Grade
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Email
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import dk.betterlectio.android.feature.search.AppPage
import dk.betterlectio.android.feature.search.SearchItem
import dk.betterlectio.android.feature.search.SearchSection
import dk.betterlectio.android.feature.search.SearchTarget
import java.time.format.DateTimeFormatter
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
import dk.betterlectio.android.feature.search.SearchTab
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
    onOpenTab: (SearchTab) -> Unit = {},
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
            state.search.active -> SearchContent(
                search = state.search,
                listState = listState,
                onQuery = viewModel::onSearchQuery,
                onOpen = { item -> viewModel.openSearchResult(item.target)?.let(onOpenTab) },
            )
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

// --- Søg ------------------------------------------------------------------------------------

/**
 * Søg: one field over everything the app already has (pages, Opgaver, Lektier, Beskeder,
 * people and holds). Reads only the on-device index, so typing never reaches Lectio; rows use
 * initials, not portraits, for the same reason.
 */
@Composable
internal fun SearchContent(
    search: CatalogSearchState,
    listState: LazyListState,
    onQuery: (String) -> Unit,
    onOpen: (SearchItem) -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Only a fresh search grabs the keyboard; back from a result keeps the list in view.
    LaunchedEffect(Unit) {
        if (search.query.isEmpty()) focusRequester.requestFocus()
    }
    val open: (SearchItem) -> Unit = { item ->
        focusManager.clearFocus(force = true)
        keyboard?.hide()
        onOpen(item)
    }
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = search.query,
            onValueChange = onQuery,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .focusRequester(focusRequester),
            placeholder = { Text(stringResource(R.string.search_field_hint)) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = if (search.query.isNotEmpty()) {
                {
                    IconButton(onClick = {
                        onQuery("")
                        focusRequester.requestFocus()
                    }) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cd_clear_search))
                    }
                }
            } else {
                null
            },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        )
        val query = search.query.trim()
        val results = search.results
        when {
            query.isEmpty() -> EmptyBox(
                text = stringResource(R.string.search_empty_query),
                description = stringResource(R.string.search_empty_query_detail),
                icon = Icons.Default.Search,
            )
            search.building && results.query.trim() != query -> LoadingBox()
            results.query.trim() == query && results.isEmpty -> EmptyBox(
                text = stringResource(R.string.search_no_hits, query),
                description = stringResource(R.string.search_no_hits_detail),
                icon = Icons.Default.SearchOff,
            )
            else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                results.sections.forEach { section ->
                    if (section.hits.isEmpty()) return@forEach
                    item(key = "h-${section.section}") {
                        SectionHeader(stringResource(section.section.titleRes()))
                    }
                    items(section.hits, key = { "${section.section}-${it.keyId()}" }) { hit ->
                        SearchResultRow(hit, onClick = { open(hit) })
                        AppListDivider()
                    }
                    val more = section.total - section.hits.size
                    if (more > 0) {
                        item(key = "m-${section.section}") {
                            Text(
                                stringResource(R.string.search_more_hits, more),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@StringRes
private fun SearchSection.titleRes(): Int = when (this) {
    SearchSection.PAGES -> R.string.search_section_pages
    SearchSection.ASSIGNMENTS -> R.string.search_section_assignments
    SearchSection.HOMEWORK -> R.string.search_section_homework
    SearchSection.MESSAGES -> R.string.search_section_messages
    SearchSection.PEOPLE -> R.string.search_section_people
}

/** Stable list key per row (titles repeat: two holds can share a name). */
private fun SearchItem.keyId(): String = when (val t = target) {
    is SearchTarget.Page -> "p-${t.page.name}"
    is SearchTarget.GradeSubject -> "g-${t.subject}"
    is SearchTarget.Assignment -> "a-${t.id}"
    is SearchTarget.Homework -> "h-${t.id}"
    is SearchTarget.Message -> "m-${t.thread.normalizedId}"
    is SearchTarget.Directory -> "d-${t.entity.id}"
} + "-$order"

@Composable
private fun SearchResultRow(item: SearchItem, onClick: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val dateText = item.at?.let { at ->
        at.format(DateTimeFormatter.ofPattern("d. MMM", locale)).trimEnd('.')
    }
    when (val target = item.target) {
        is SearchTarget.Page -> {
            val page = target.page
            val subtitle = when {
                page.tab != null -> null
                page.catalogKind != null -> stringResource(R.string.more_catalog)
                else -> stringResource(R.string.search_in_more)
            }
            SearchRow(
                icon = page.icon(),
                title = stringResource(page.titleRes),
                subtitle = subtitle,
                onClick = onClick,
            )
        }
        is SearchTarget.GradeSubject -> SearchRow(
            icon = Icons.Default.Grade,
            title = item.title,
            subtitle = stringResource(R.string.more_grades),
            onClick = onClick,
        )
        is SearchTarget.Assignment -> SearchRow(
            icon = Icons.AutoMirrored.Outlined.Assignment,
            title = item.title,
            subtitle = listOfNotNull(item.subtitle, dateText).joinToString(" · ").ifBlank { null },
            onClick = onClick,
        )
        is SearchTarget.Homework -> SearchRow(
            icon = Icons.AutoMirrored.Outlined.MenuBook,
            title = listOfNotNull(item.title, dateText).joinToString(" · "),
            subtitle = item.subtitle,
            subtitleLines = 2,
            onClick = onClick,
        )
        is SearchTarget.Message -> SearchRow(
            icon = if (target.thread.unread) Icons.Default.MarkEmailUnread else Icons.Outlined.Email,
            title = item.title,
            subtitle = listOfNotNull(item.subtitle, dateText).joinToString(" · ").ifBlank { null },
            emphasized = target.thread.unread,
            onClick = onClick,
        )
        is SearchTarget.Directory -> {
            val e = target.entity
            AppListRow(onClick = onClick, leading = { InitialsAvatar(e.name) }) {
                AppListPrimary(e.name, emphasized = true)
                val meta = listOfNotNull(stringResource(e.kind.labelRes()), e.subtitle).joinToString(" · ")
                if (meta.isNotBlank()) AppListSecondary(meta)
            }
        }
    }
}

@Composable
private fun SearchRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    subtitleLines: Int = 1,
    emphasized: Boolean = true,
) {
    AppListRow(
        onClick = onClick,
        leading = {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
    ) {
        AppListPrimary(title, emphasized = emphasized)
        if (!subtitle.isNullOrBlank()) AppListSecondary(subtitle, maxLines = subtitleLines)
    }
}

private fun AppPage.icon(): ImageVector = when (this) {
    AppPage.SCHEDULE -> Icons.Default.CalendarMonth
    AppPage.MESSAGES -> Icons.Outlined.Email
    AppPage.HOMEWORK -> Icons.AutoMirrored.Outlined.MenuBook
    AppPage.ASSIGNMENTS -> Icons.AutoMirrored.Outlined.Assignment
    AppPage.GRADES -> Icons.Default.Grade
    AppPage.ABSENCE -> Icons.Default.Warning
    AppPage.QUESTIONNAIRES -> Icons.AutoMirrored.Outlined.Assignment
    AppPage.DOCUMENTS -> Icons.Default.Folder
    AppPage.MODULE_STATS -> Icons.Default.BarChart
    AppPage.TERM -> Icons.Default.CalendarMonth
    AppPage.FREE_ROOMS -> Icons.Default.DoorFront
    AppPage.STUDENT_CARD -> Icons.Default.Badge
    AppPage.SETTINGS -> Icons.Default.Settings
    AppPage.SUBJECT_COLORS -> Icons.Default.Palette
    AppPage.NOTIFICATION_HISTORY -> Icons.Default.Notifications
    AppPage.REFERRAL -> Icons.Default.Share
    AppPage.STUDENTS -> Icons.Default.People
    AppPage.TEACHERS -> Icons.Default.Person
    AppPage.CLASSES -> Icons.Default.School
    AppPage.HOLDS -> Icons.Default.Groups
    AppPage.ROOMS -> Icons.Default.MeetingRoom
    AppPage.GROUPS -> Icons.Default.People
}
