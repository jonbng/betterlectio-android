package dk.betterlectio.android.ui.screens.assignments

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dk.betterlectio.android.core.i18n.asString
import dk.betterlectio.android.core.i18n.toUiText
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.R
import dk.betterlectio.android.feature.assignments.AssignmentDetail
import dk.betterlectio.android.feature.assignments.AssignmentFilter
import dk.betterlectio.android.feature.assignments.AssignmentItem
import dk.betterlectio.android.feature.assignments.DeadlineLabels
import dk.betterlectio.android.feature.assignments.matches
import dk.betterlectio.android.ui.components.AttachmentRow
import dk.betterlectio.android.ui.components.DetailMetaLine
import dk.betterlectio.android.ui.components.DetailSection
import dk.betterlectio.android.ui.components.EmptyBox
import dk.betterlectio.android.ui.components.ErrorBox
import dk.betterlectio.android.ui.components.StaleBanner
import dk.betterlectio.android.ui.components.StaleWritesHint
import dk.betterlectio.android.core.result.Stale
import dk.betterlectio.android.ui.components.ListSkeleton
import dk.betterlectio.android.ui.components.StatusChip
import dk.betterlectio.android.ui.components.isDueUrgent
import dk.betterlectio.android.ui.components.openInSystemBrowser
import kotlinx.coroutines.launch
import dk.betterlectio.android.ui.components.relativeDueLabel
import java.time.LocalDate
import java.time.temporal.WeekFields
import java.time.LocalDateTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssignmentsScreen(
    viewModel: AssignmentsViewModel = hiltViewModel(),
    scrollToTopToken: Int = 0,
) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onVisible() }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)

    AssignmentsListPane(
        viewModel = viewModel,
        scrollToTopToken = scrollToTopToken,
        onOpen = viewModel::openDetail,
    )
    state.detail?.let { detail ->
        ModalBottomSheet(
            onDismissRequest = viewModel::closeDetail,
            sheetState = sheetState,
        ) {
            Box(Modifier.fillMaxHeight(0.92f)) {
                AssignmentDetailPane(
                    detail = detail,
                    loading = state.detailLoading,
                    error = state.detailError,
                    lectioUrl = remember(detail.item.id) { viewModel.lectioUrl(detail.item) },
                    stale = AssignmentDetailStates.sheetStale(state),
                    onRetry = viewModel::retryDetail,
                    onBack = viewModel::closeDetail,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AssignmentsListPane(
    viewModel: AssignmentsViewModel,
    scrollToTopToken: Int,
    onOpen: (AssignmentItem) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val currentWeek = remember {
        LocalDate.now().get(WeekFields.ISO.weekOfWeekBasedYear())
    }
    val groupedAssignments = remember(state.filtered) {
        state.filtered.groupBy { it.week }.toList()
    }
    var didInitialWeekScroll by remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(scrollToTopToken) {
        if (scrollToTopToken > 0) listState.animateScrollToItem(0)
    }
    LaunchedEffect(groupedAssignments, state.filter) {
        if (!didInitialWeekScroll && state.filter == AssignmentFilter.ALL && groupedAssignments.isNotEmpty()) {
            val groupIndex = groupedAssignments.indexOfFirst { it.first == currentWeek }
            if (groupIndex >= 0) {
                val itemIndex = groupedAssignments.take(groupIndex).sumOf { (_, items) -> items.size + 1 }
                listState.scrollToItem(itemIndex)
            }
            didInitialWeekScroll = true
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tab_assignments)) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.loading && state.items.isNotEmpty(),
            onRefresh = { viewModel.refresh(true) },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Column(Modifier.fillMaxSize()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(AssignmentFilter.entries) { filter ->
                        FilterChip(
                            selected = state.filter == filter,
                            onClick = { viewModel.setFilter(filter) },
                            label = {
                                val label = when (filter) {
                                        AssignmentFilter.ALL -> stringResource(R.string.filter_all)
                                        AssignmentFilter.AWAITING_ME -> stringResource(R.string.filter_awaiting)
                                        AssignmentFilter.DELIVERED -> stringResource(R.string.filter_delivered)
                                        AssignmentFilter.MISSING -> stringResource(R.string.filter_missing)
                                    }
                                Text("$label ${state.items.count { it.matches(filter) }}")
                            },
                        )
                    }
                }
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    thickness = 0.5.dp,
                )
                state.stale?.let { stale ->
                    StaleBanner(
                        stale = stale,
                        refreshing = state.loading,
                        onRetry = { viewModel.refresh(true) },
                    )
                }
                when {
                    state.loading && state.items.isEmpty() -> ListSkeleton()
                    state.error != null && state.items.isEmpty() ->
                        ErrorBox(state.error, onRetry = { viewModel.refresh(true) })
                    state.filtered.isEmpty() -> EmptyBox(
                        text = stringResource(R.string.empty_assignments),
                        description = stringResource(
                            if (state.filter == AssignmentFilter.ALL) {
                                R.string.empty_assignments_all_hint
                            } else {
                                R.string.empty_assignments_hint
                            },
                        ),
                        icon = Icons.AutoMirrored.Outlined.Assignment,
                        actionLabel = stringResource(R.string.action_retry),
                        onAction = { viewModel.refresh(true) },
                    )
                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        groupedAssignments.forEach { (week, assignments) ->
                            item(key = "week-$week") {
                                AssignmentWeekHeader(
                                    week = week,
                                    assignments = assignments,
                                    current = week == currentWeek,
                                )
                            }
                            items(assignments, key = { it.id }) { item ->
                                AssignmentCard(item = item, onClick = { onOpen(item) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssignmentWeekHeader(
    week: Int,
    assignments: List<AssignmentItem>,
    current: Boolean,
) {
    val totalHours = assignments.sumOf { it.studentTime }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 14.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${stringResource(R.string.label_week)} $week",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        if (totalHours > 0) {
            Text(
                stringResource(
                    R.string.assignment_hours_short,
                    totalHours.toString().removeSuffix(".0").replace('.', ','),
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AssignmentCard(item: AssignmentItem, onClick: () -> Unit) {
    val delivered = item.status.contains("aflever", ignoreCase = true) ||
        item.status.contains("godkendt", ignoreCase = true) ||
        item.status.contains("afsluttet", ignoreCase = true)
    val urgent = !delivered && isDueUrgent(item.deadline)
    val statusColor = when {
        urgent || item.status.contains("mangl", ignoreCase = true) -> MaterialTheme.colorScheme.error
        delivered -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.tertiary
    }
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.team.isNotBlank()) {
                        Text(
                            item.team,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (item.status.isNotBlank()) StatusChip(text = item.status, color = statusColor)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    dueLabelWithTime(item.deadline)
                        ?: stringResource(R.string.assignment_no_deadline),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = statusColor,
                    maxLines = 1,
                )
                if (item.studentTime > 0) {
                    Text(
                        stringResource(
                            R.string.assignment_hours_short,
                            item.studentTime.toString().removeSuffix(".0").replace('.', ','),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AssignmentDetailPane(
    detail: AssignmentDetail,
    /** The full page is still loading: [detail] is only the overview row. */
    loading: Boolean,
    /** The full page could not be loaded (the overview row is still shown). */
    error: AppError?,
    lectioUrl: String?,
    /** The list or this page is a saved copy: handing in is off until Lectio answers. */
    stale: Stale?,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val openFailedLabel = stringResource(R.string.message_open_in_lectio_failed)
    val statusColor = when {
        detail.item.status.contains("mangler", ignoreCase = true) ||
            detail.item.status.contains("afventer", ignoreCase = true) ||
            detail.item.status.contains("venter", ignoreCase = true) ->
            MaterialTheme.colorScheme.error
        detail.item.status.contains("afleveret", ignoreCase = true) ||
            detail.item.status.contains("godkendt", ignoreCase = true) ||
            detail.item.status.contains("afsluttet", ignoreCase = true) ->
            MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val dueLabel = dueLabelWithTime(detail.item.deadline)
    val locale = LocalConfiguration.current.locales[0]
    val urgent = isDueUrgent(detail.item.deadline) &&
        !detail.item.status.contains("aflever", ignoreCase = true)
    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(stringResource(R.string.assignment_detail_title)) },
                    actions = {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = stringResource(R.string.action_close),
                            )
                        }
                    },
                )
                stale?.let { StaleBanner(stale = it, refreshing = loading, onRetry = onRetry) }
                // Same height either way, so the sheet doesn't jump when the page arrives.
                Box(Modifier.fillMaxWidth().height(4.dp)) {
                    if (loading) {
                        val loadingLabel = stringResource(R.string.assignment_detail_loading_cd)
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = loadingLabel },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = if (urgent) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                },
            ) {
                Column(Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            dueLabel ?: stringResource(R.string.assignment_no_deadline),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (urgent) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                        )
                        if (detail.item.status.isNotBlank()) {
                            StatusChip(text = detail.item.status, color = statusColor)
                        }
                    }
                    Text(
                        detail.item.title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (urgent) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    if (detail.item.team.isNotBlank()) {
                        Text(
                            detail.item.team,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (urgent) {
                                MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.72f)
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
                            },
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    detail.item.deadline?.let { deadline ->
                        // Exact hand-in time (feedback f12323bb), not just "i morgen".
                        Text(
                            stringResource(
                                R.string.assignment_deadline_exact,
                                DeadlineLabels.exact(deadline, locale),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = if (urgent) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            },
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AssignmentMetric(
                    label = stringResource(R.string.label_week),
                    value = detail.item.week.toString(),
                    modifier = Modifier.weight(1f),
                )
                AssignmentMetric(
                    label = stringResource(R.string.label_hours),
                    value = detail.item.studentTime.toString().removeSuffix(".0").replace('.', ','),
                    modifier = Modifier.weight(1f),
                )
                AssignmentMetric(
                    label = stringResource(R.string.label_awaits),
                    value = detail.item.awaits.ifBlank { "–" },
                    modifier = Modifier.weight(1.35f),
                )
            }
            if (lectioUrl != null) {
                // Handing in happens on Lectio, in the browser's own login (never the app's
                // cookies, so the app's autologin key is not rotated behind its back).
                val submitted = detail.completed ||
                    detail.item.status.contains("afleveret", ignoreCase = true) ||
                    detail.item.status.contains("afsluttet", ignoreCase = true)
                val openLectio = {
                    if (!openInSystemBrowser(context, lectioUrl)) {
                        scope.launch { snackbarHostState.showSnackbar(openFailedLabel) }
                    }
                }
                if (submitted) {
                    OutlinedButton(
                        onClick = { openLectio() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.assignment_open_in_lectio))
                    }
                } else {
                    Button(
                        onClick = { openLectio() },
                        // Handing in needs Lectio: off while it can't be reached.
                        enabled = stale == null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.assignment_submit_in_lectio))
                    }
                }
                if (stale != null && !submitted) {
                    StaleWritesHint(Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp))
                } else {
                    Text(
                        stringResource(R.string.assignment_lectio_browser_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp),
                    )
                }
            }
            if (error != null) {
                DetailLoadError(error = error, onRetry = onRetry)
            }
            // While the page loads, the overview row is all we have: show nothing below rather
            // than sections that look empty.
            if (!loading) {
                if (detail.responsible.isNotBlank() || detail.grading.isNotBlank()) {
                    DetailSection(stringResource(R.string.label_status)) {
                        if (detail.responsible.isNotBlank()) {
                            DetailMetaLine(stringResource(R.string.label_teacher), detail.responsible)
                        }
                        if (detail.grading.isNotBlank()) {
                            DetailMetaLine(stringResource(R.string.label_grading), detail.grading)
                        }
                    }
                }
                if (detail.description.isNotBlank()) {
                    DetailSection(stringResource(R.string.assignment_description)) {
                        Text(detail.description, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                val grade = detail.studentGrade?.takeIf { it.isNotBlank() }
                    ?: detail.item.grade?.takeIf { it.isNotBlank() }
                val gradeNote = detail.studentGradeNote?.takeIf { it.isNotBlank() }
                    ?: detail.item.gradeNote?.takeIf { it.isNotBlank() }
                if (grade != null || gradeNote != null) {
                    DetailSection(stringResource(R.string.assignment_grade)) {
                        grade?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        gradeNote?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (detail.files.isNotEmpty()) {
                    DetailSection(stringResource(R.string.assignment_files)) {
                        detail.files.distinctBy { it.second }.forEach { (name, url) ->
                            AttachmentRow(
                                name = name,
                                url = url,
                                isFileHint = true,
                                snackbarHostState = snackbarHostState,
                            )
                        }
                    }
                }
                if (detail.submissions.isNotEmpty()) {
                    DetailSection(stringResource(R.string.assignment_submissions)) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            detail.submissions.forEach { submission ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                ) {
                                    Column(Modifier.padding(12.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                submission.user.ifBlank { submission.timestamp },
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            if (submission.isTeacher) {
                                                StatusChip(
                                                    text = stringResource(R.string.assignment_entry_teacher),
                                                    color = MaterialTheme.colorScheme.tertiary,
                                                )
                                            }
                                        }
                                        if (submission.timestamp.isNotBlank() && submission.user.isNotBlank()) {
                                            Text(
                                                submission.timestamp,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        submission.comment?.takeIf { it.isNotBlank() }?.let {
                                            Text(
                                                it,
                                                style = MaterialTheme.typography.bodyMedium,
                                                modifier = Modifier.padding(top = 6.dp),
                                            )
                                        }
                                        val documentUrl = submission.documentUrl
                                        if (documentUrl.isNullOrBlank()) {
                                            // A named document Lectio serves only via script: show the
                                            // name so the student at least sees it was handed in.
                                            submission.documentName?.takeIf { it.isNotBlank() }?.let {
                                                Text(
                                                    it,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(top = 6.dp),
                                                )
                                            }
                                        } else {
                                            AttachmentRow(
                                                name = submission.documentName.orEmpty()
                                                    .ifBlank { stringResource(R.string.assignment_files) },
                                                url = documentUrl,
                                                isFileHint = true,
                                                snackbarHostState = snackbarHostState,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                val nothingMore = detail.description.isBlank() && detail.files.isEmpty() &&
                    detail.submissions.isEmpty() && grade == null && gradeNote == null &&
                    detail.responsible.isBlank() && detail.grading.isBlank()
                if (error == null && nothingMore) {
                    Text(
                        stringResource(R.string.assignment_detail_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 20.dp, start = 4.dp, end = 4.dp),
                    )
                }
            }
        }
    }
}

/** 'Kunne ikke hente opgaven' with the reason and [Prøv igen], inline in the sheet. */
@Composable
private fun DetailLoadError(error: AppError, onRetry: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(20.dp),
            )
            Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    stringResource(R.string.assignment_detail_failed),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    error.toUiText().asString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f),
                )
            }
            TextButton(onClick = onRetry) {
                Text(
                    stringResource(R.string.action_retry),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

@Composable
private fun AssignmentMetric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** Relative due day plus the exact clock time ("I morgen · 23:59"). */
@Composable
private fun dueLabelWithTime(deadline: LocalDateTime?): String? {
    deadline ?: return null
    return relativeDueLabel(deadline)?.let { DeadlineLabels.withTime(it, deadline) }
}
