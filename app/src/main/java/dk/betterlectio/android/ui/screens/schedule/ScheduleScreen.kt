package dk.betterlectio.android.ui.screens.schedule

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dk.betterlectio.android.R
import dk.betterlectio.android.core.i18n.asString
import dk.betterlectio.android.core.i18n.resolve
import dk.betterlectio.android.core.i18n.toUiText
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.feature.directory.DirectoryEntity
import dk.betterlectio.android.feature.directory.DirectoryEntityKind
import dk.betterlectio.android.feature.live.LiveLessonBoundary
import dk.betterlectio.android.feature.schedule.EventStatus
import dk.betterlectio.android.feature.schedule.LessonParticipant
import dk.betterlectio.android.feature.schedule.PrivateEventIds
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import dk.betterlectio.android.feature.schedule.ScheduleQuickWins
import dk.betterlectio.android.feature.schedule.lessonActivitySubtitle
import dk.betterlectio.android.feature.schedule.statusLabelText
import dk.betterlectio.android.feature.schedule.timeLabelText
import dk.betterlectio.android.feature.settings.CalendarStyle
import dk.betterlectio.android.ui.components.AppListPrimary
import dk.betterlectio.android.ui.components.AppListRow
import dk.betterlectio.android.ui.components.AttachmentRow
import dk.betterlectio.android.ui.components.DateStrip
import dk.betterlectio.android.ui.components.DateStripDay
import dk.betterlectio.android.ui.components.DetailSection
import dk.betterlectio.android.ui.components.DetailSheetHeader
import dk.betterlectio.android.ui.components.DetailSheetPadding
import dk.betterlectio.android.ui.components.ErrorBox
import dk.betterlectio.android.ui.components.LessonContentBlocks
import dk.betterlectio.android.ui.components.LoadingBox
import dk.betterlectio.android.ui.components.PersonAvatar
import dk.betterlectio.android.ui.components.StatusChip
import dk.betterlectio.android.ui.theme.BetterLectioThemeExtras
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.TextStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleScreen(
    viewModel: ScheduleViewModel = hiltViewModel(),
    overviewViewModel: OverviewViewModel = hiltViewModel(),
    scrollToTopToken: Int = 0,
    onOpenPerson: ((DirectoryEntity) -> Unit)? = null,
) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onVisible()
        overviewViewModel.onVisible()
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val overviewState by overviewViewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.eventsByDate) { overviewViewModel.onScheduleChanged(state.eventsByDate) }
    val calendarStyle by viewModel.calendarStyle.collectAsStateWithLifecycle()
    // Subscribe so bricks recompose when Supabase lesson mappings / color mode change.
    @Suppress("UNUSED_VARIABLE")
    val lessonMappings by viewModel.lessonMappings.collectAsStateWithLifecycle()
    @Suppress("UNUSED_VARIABLE")
    val useSubjectColors by viewModel.useSubjectColors.collectAsStateWithLifecycle()
    val extended = BetterLectioThemeExtras.extendedColors

    // Scroll-to-top: jump to today
    LaunchedEffect(scrollToTopToken) {
        if (scrollToTopToken > 0) {
            viewModel.selectDate(LocalDate.now())
        }
    }

    // Tick every minute for live header
    var nowEpochMinute by remember { mutableLongStateOf(System.currentTimeMillis() / 60_000) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            nowEpochMinute = System.currentTimeMillis() / 60_000
        }
    }
    val now = remember(nowEpochMinute) { LocalDateTime.now() }
    val liveHeader = remember(state.eventsByDate, nowEpochMinute) {
        computeLiveHeader(
            events = state.eventsByDate[LocalDate.now()].orEmpty()
                .ifEmpty {
                    state.week?.days?.find { it.date == LocalDate.now() }?.events.orEmpty()
                },
            now = now,
            displayTitle = viewModel::displayTitle,
        )
    }

    val locale = LocalConfiguration.current.locales[0]
    val dayName = state.selectedDate.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
    val subtitle = stringResource(R.string.schedule_week_subtitle, dayName, state.weekNum)
    val today = remember { LocalDate.now() }
    val isAwayFromToday = state.selectedDate != today
    val nudgeVisible by viewModel.referralNudgeVisible.collectAsStateWithLifecycle()
    val celebrationName by viewModel.referralCelebrationName.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = androidx.compose.ui.platform.LocalContext.current
    val resources = LocalResources.current
    val celebrationMessage = celebrationName?.let { name ->
        stringResource(R.string.referral_celebration, name)
    }

    LaunchedEffect(celebrationMessage) {
        val message = celebrationMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.consumeReferralCelebration()
    }

    // 'Aftalen er oprettet' / 'gemt' / 'slettet' land here after the sheet has closed.
    LaunchedEffect(state.snackbar) {
        val message = state.snackbar ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            message = message.resolve(context),
            withDismissAction = state.snackbarLong,
            duration = if (state.snackbarLong) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        viewModel.consumeSnackbar()
    }

    var showGoToDate by rememberSaveable { mutableStateOf(false) }

    // The 'I dag' overview shows now/next itself, so the slim live header steps aside.
    val overviewOnScreen = state.selectedDate == today && !overviewState.collapsed

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    // Tap the title to jump to any date.
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(
                                onClickLabel = stringResource(R.string.schedule_qw_goto_click_label),
                                role = Role.Button,
                            ) { showGoToDate = true }
                            .padding(end = 8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.tab_schedule))
                            Icon(
                                Icons.Filled.ArrowDropDown,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    // Week is already in the subtitle — keep "today" up here so the strip stays short.
                    AnimatedVisibility(
                        visible = isAwayFromToday,
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        TextButton(onClick = { viewModel.selectDate(today) }) {
                            Text(
                                stringResource(R.string.schedule_go_to_today),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = viewModel::openPrivateEventSheet,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.private_event_add))
            }
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.loading && state.week != null,
            onRefresh = { viewModel.refresh(true) },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when {
                state.loading && state.week == null && state.eventsByDate.isEmpty() -> LoadingBox()
                state.error != null && state.week == null && state.eventsByDate.isEmpty() ->
                    ErrorBox(state.error, onRetry = { viewModel.refresh(true) })
                else -> {
                    Column(Modifier.fillMaxSize()) {
                        // Live lesson header (iOS ScheduleHeaderView)
                        LiveLessonHeader(if (overviewOnScreen) null else liveHeader)

                        // Compact day strip — week lives in the app bar subtitle
                        val weekDays = state.week?.days.orEmpty()
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .shadow(
                                    elevation = 3.dp,
                                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                                    clip = false,
                                )
                                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(top = 8.dp),
                        ) {
                            // Capture maps from composition so strip tints recompose when week data lands.
                            val eventsByDate = state.eventsByDate
                            val knownEmptyDays = state.knownEmptyDays
                            DateStrip(
                                days = weekDays.map { day ->
                                    DateStripDay(
                                        date = day.date,
                                        hasEvents = day.events.isNotEmpty(),
                                    )
                                },
                                selected = state.selectedDate,
                                onSelect = viewModel::selectDate,
                                onWeekChanged = viewModel::selectDate,
                                hasEvents = { date ->
                                    when {
                                        date in knownEmptyDays -> false
                                        date in eventsByDate ->
                                            eventsByDate[date].orEmpty().isNotEmpty()
                                        else ->
                                            weekDays.find { it.date == date }
                                                ?.events
                                                ?.isNotEmpty() == true
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            thickness = 0.5.dp,
                        )

                        ScheduleDayPager(
                            selectedDate = state.selectedDate,
                            onSelectDate = viewModel::selectDate,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        ) { date ->
                            val events = state.eventsByDate[date]
                                ?: state.week?.days?.find { it.date == date }?.events
                                ?: emptyList()

                            val isToday = date == LocalDate.now()
                            // 'Næste skoledag' on an empty day, or today once it's over. Only on
                            // loaded days, so an unloaded week never claims there's no school.
                            val wantsNextDay = date in state.eventsByDate &&
                                remember(events, date, now) { ScheduleQuickWins.showsNextSchoolDay(events, date, now) }
                            val nextDay = if (wantsNextDay) {
                                remember(state.eventsByDate, date) {
                                    ScheduleQuickWins.nextSchoolDay(state.eventsByDate, date)
                                }
                            } else {
                                null
                            }
                            if (nextDay is ScheduleQuickWins.NextSchoolDay.NotLoaded) {
                                LaunchedEffect(nextDay.date, state.loading) { viewModel.lookAhead(nextDay.date) }
                            }
                            DayPageContent(
                                date = date,
                                events = events,
                                calendarStyle = calendarStyle,
                                viewModel = viewModel,
                                nextDayLine = when (nextDay) {
                                    is ScheduleQuickWins.NextSchoolDay.Found -> {
                                        { NextSchoolDayLine(nextDay, viewModel::displayTitle, viewModel::openNextSchoolDay) }
                                    }
                                    ScheduleQuickWins.NextSchoolDay.None -> {
                                        { NoSchoolDaysLine() }
                                    }
                                    else -> null
                                },
                                header = if (isToday) {
                                    {
                                        TodayOverviewHeader(
                                            state = overviewState,
                                            todayEvents = events,
                                            now = now,
                                            displayTitle = viewModel::displayTitle,
                                            accentFor = { Color(viewModel.accentArgbFor(it)) },
                                            onLessonClick = viewModel::selectEvent,
                                            onCollapsedChange = overviewViewModel::setCollapsed,
                                            onOpenTarget = overviewViewModel::open,
                                            onRetryAktuelt = overviewViewModel::retryAktuelt,
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    // Lesson detail sheet
    state.selectedEvent?.let { event ->
        val accent = Color(viewModel.accentArgbFor(event))
        val statusColor = when (event.status) {
            EventStatus.CHANGED -> extended.statusChanged
            EventStatus.CANCELLED -> extended.statusCancelled
            EventStatus.NORMAL -> extended.statusNormal
        }
        val sheetSnackbar = remember { SnackbarHostState() }
        // ‹ Forrige / Næste › swaps the lesson in place: start the new one at the top.
        val sheetScroll = remember(event.id) { ScrollState(0) }
        ModalBottomSheet(onDismissRequest = { viewModel.selectEvent(null) }) {
            Box(Modifier.fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(sheetScroll),
            ) {
                DetailSheetPadding {
                    val sheetTitle = viewModel.displayTitle(event)
                    DetailSheetHeader(
                        title = sheetTitle,
                        // Show the teacher's lesson title too (feedback a5f0019a, 8431b2f6).
                        subtitle = listOfNotNull(
                            lessonActivitySubtitle(event, sheetTitle),
                            event.timeLabelText().ifBlank { null },
                        ).joinToString(" · "),
                        meta = listOfNotNull(event.teacher, event.room).joinToString(" · ")
                            .ifBlank { null },
                        trailing = {
                            event.statusLabelText()?.takeIf { it.isNotBlank() }?.let { label ->
                                StatusChip(text = label, color = statusColor)
                            }
                        },
                    )

                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(
                        modifier = Modifier.fillMaxWidth(0.25f),
                        thickness = 3.dp,
                        color = accent,
                    )

                    // Not for private appointments: they have no hold.
                    if (!PrivateEventIds.isPrivateEvent(event) && !viewModel.canDeleteEvent(event)) {
                        HoldNeighbourRow(
                            event = event,
                            eventsByDate = state.eventsByDate,
                            loading = state.loading,
                            displayTitle = viewModel::displayTitle,
                            onLookAhead = viewModel::lookAhead,
                            onOpen = viewModel::openHoldNeighbour,
                        )
                    }

                    if (state.detailLoading) {
                        Spacer(Modifier.height(24.dp))
                        CircularProgressIndicator()
                    }

                    state.lessonDetailError?.let { error ->
                        Spacer(Modifier.height(16.dp))
                        LessonLoadErrorCard(
                            error = error,
                            onRetry = viewModel::retryLessonDetail,
                            lectioUrl = viewModel.lessonLectioUrl(event),
                        )
                    }

                    if (state.lessonDetail?.isFromCache == true) {
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.lesson_from_cache),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = viewModel::retryLessonDetail) {
                                Text(stringResource(R.string.action_retry))
                            }
                        }
                    }

                    state.lessonDetail?.let { detail ->
                        val homeworkBlocks = detail.contentBlocks.filter { it.isHomework }
                        val otherBlocks = detail.contentBlocks.filter { !it.isHomework }
                        val hasNote = !detail.note.isNullOrBlank()
                        val hasBody = homeworkBlocks.isNotEmpty() || otherBlocks.isNotEmpty()
                        val teachers = detail.participants.filter {
                            it.kind == DirectoryEntityKind.TEACHER ||
                                it.role.equals("Lærer", ignoreCase = true)
                        }
                        val students = detail.participants.filter {
                            it.kind == DirectoryEntityKind.STUDENT ||
                                it.role.equals("Elev", ignoreCase = true)
                        }
                        val otherParticipants = detail.participants.filter { p ->
                            teachers.none { it.id == p.id } && students.none { it.id == p.id }
                        }

                        if (!state.detailLoading && state.lessonDetailError == null && !hasNote && !hasBody &&
                            detail.participants.isEmpty() && detail.resources.isEmpty()
                        ) {
                            Spacer(Modifier.height(16.dp))
                            Text(
                                stringResource(R.string.lesson_empty),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        detail.note?.takeIf { it.isNotBlank() }?.let {
                            DetailSection(stringResource(R.string.label_notes)) {
                                Text(it, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                        if (homeworkBlocks.isNotEmpty()) {
                            DetailSection(stringResource(R.string.label_homework)) {
                                LessonContentBlocks(homeworkBlocks)
                            }
                        }
                        if (otherBlocks.isNotEmpty()) {
                            DetailSection(stringResource(R.string.lesson_other_content)) {
                                LessonContentBlocks(otherBlocks)
                            }
                        }
                        if (detail.resources.isNotEmpty()) {
                            DetailSection(stringResource(R.string.lesson_resources)) {
                                detail.resources.forEach { r ->
                                    AttachmentRow(
                                        name = r.title,
                                        url = r.url,
                                        isFileHint = r.isFile,
                                        snackbarHostState = sheetSnackbar,
                                    )
                                }
                            }
                        }
                        if (detail.participants.isNotEmpty()) {
                            DetailSection(stringResource(R.string.lesson_participants)) {
                                if (teachers.isNotEmpty()) {
                                    Text(
                                        stringResource(R.string.lesson_participants_teachers),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(bottom = 4.dp),
                                    )
                                    teachers.forEach { participant ->
                                        LessonParticipantRow(
                                            participant = participant,
                                            onClick = onOpenPerson?.let { openPerson ->
                                                {
                                                    viewModel.selectEvent(null)
                                                    openPerson(
                                                        DirectoryEntity(
                                                            id = participant.id,
                                                            name = participant.name,
                                                            kind = DirectoryEntityKind.TEACHER,
                                                            avatarUrl = participant.avatarUrl,
                                                        ),
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                                if (students.isNotEmpty()) {
                                    if (teachers.isNotEmpty()) Spacer(Modifier.height(8.dp))
                                    Text(
                                        stringResource(R.string.lesson_participants_students),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(bottom = 4.dp),
                                    )
                                    students.forEach { participant ->
                                        LessonParticipantRow(
                                            participant = participant,
                                            onClick = onOpenPerson?.let { openPerson ->
                                                {
                                                    viewModel.selectEvent(null)
                                                    openPerson(
                                                        DirectoryEntity(
                                                            id = participant.id,
                                                            name = participant.name,
                                                            kind = DirectoryEntityKind.STUDENT,
                                                            avatarUrl = participant.avatarUrl,
                                                        ),
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                                otherParticipants.forEach { p -> LessonParticipantRow(p) }
                            }
                        }
                    }

                    if (viewModel.canEditPrivateEvent(event)) {
                        Spacer(Modifier.height(16.dp))
                        TextButton(
                            onClick = { viewModel.openEditPrivateEvent(event) },
                            // No editing an appointment that is being deleted right now.
                            enabled = !state.deleting,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.private_event_edit))
                        }
                    }
                    if (viewModel.canDeleteEvent(event)) {
                        Spacer(Modifier.height(8.dp))
                        TextButton(
                            onClick = { viewModel.requestDeletePrivateEvent(event) },
                            enabled = !state.deleting,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (state.deleting) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.private_event_deleting))
                            } else {
                                Text(
                                    stringResource(R.string.private_event_delete),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        state.deleteError?.let { message ->
                            Text(
                                message.asString(),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }
            SnackbarHost(
                hostState = sheetSnackbar,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
            }
        }
    }

    if (showGoToDate) {
        GoToDateDialog(
            initial = state.selectedDate,
            onDismiss = { showGoToDate = false },
            onPick = { date ->
                showGoToDate = false
                viewModel.goToDate(date)
            },
        )
    }

    state.privateForm?.let { form ->
        PrivateEventSheet(
            form = form,
            onDismiss = viewModel::closePrivateEventSheet,
            onTitleChange = viewModel::setPrivateTitle,
            onNoteChange = viewModel::setPrivateNote,
            onStartDate = viewModel::setPrivateStartDate,
            onStartTime = viewModel::setPrivateStartTime,
            onEndDate = viewModel::setPrivateEndDate,
            onEndTime = viewModel::setPrivateEndTime,
            onSave = viewModel::savePrivateEvent,
        )
    }

    state.deleteConfirm?.let {
        AlertDialog(
            onDismissRequest = viewModel::cancelDeletePrivateEvent,
            title = { Text(stringResource(R.string.private_event_delete_confirm_title)) },
            text = { Text(stringResource(R.string.private_event_delete_confirm_body)) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDeletePrivateEvent) {
                    Text(
                        stringResource(R.string.private_event_delete_confirm_action),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelDeletePrivateEvent) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (nudgeVisible) {
        ModalBottomSheet(onDismissRequest = viewModel::dismissReferralNudge) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.referral_nudge_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(
                        R.string.referral_nudge_body,
                        viewModel.referralNudgeRemaining().coerceAtLeast(1),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = {
                        val url = viewModel.referralShareUrl() ?: return@Button
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(
                                android.content.Intent.EXTRA_TEXT,
                                resources.getString(R.string.referral_share_text, url),
                            )
                        }
                        context.startActivity(
                            android.content.Intent.createChooser(
                                send,
                                resources.getString(R.string.referral_share_chooser),
                            ),
                        )
                        viewModel.onReferralNudgeShared()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.referral_nudge_share))
                }
                TextButton(
                    onClick = viewModel::dismissReferralNudge,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.referral_nudge_dismiss))
                }
            }
        }
    }
}

@Composable
private fun DayPageContent(
    date: LocalDate,
    events: List<ScheduleEvent>,
    calendarStyle: CalendarStyle,
    viewModel: ScheduleViewModel,
    header: (@Composable () -> Unit)? = null,
    nextDayLine: (@Composable () -> Unit)? = null,
) {
    if (calendarStyle == CalendarStyle.PROFESSIONAL) {
        TimelineDayView(
            date = date,
            events = events,
            displayTitle = { viewModel.displayTitle(it) },
            accentFor = { Color(viewModel.accentArgbFor(it)) },
            onEventClick = { viewModel.selectEvent(it) },
            modifier = Modifier.fillMaxSize(),
            header = header,
            showFreePeriods = true,
            nextDayLine = nextDayLine,
        )
    } else {
        StandardDayList(
            events = events,
            displayTitle = { viewModel.displayTitle(it) },
            accentFor = { Color(viewModel.accentArgbFor(it)) },
            onEventClick = { viewModel.selectEvent(it) },
            modifier = Modifier.fillMaxSize(),
            header = header,
            freePeriodsDate = date,
            nextDayLine = nextDayLine,
        )
    }
}

// ── Skema quick wins ─────────────────────────────────────────────────────────

/** 'Gå til dato': Material's DatePicker works in UTC midnight millis (as in PrivateEventSheet). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GoToDateDialog(
    initial: LocalDate,
    onDismiss: () -> Unit,
    onPick: (LocalDate) -> Unit,
) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let { millis ->
                        onPick(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                    } ?: onDismiss()
                },
            ) { Text(stringResource(R.string.schedule_qw_goto_confirm)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onPick(LocalDate.now()) }) {
                    Text(stringResource(R.string.schedule_qw_goto_today))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    ) {
        DatePicker(
            state = state,
            title = {
                Text(
                    stringResource(R.string.schedule_qw_goto_title),
                    modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp),
                )
            },
        )
    }
}

/** "Næste skoledag: mandag 4. januar · Matematik kl. 8.10"; tap opens that day. */
@Composable
private fun NextSchoolDayLine(
    next: ScheduleQuickWins.NextSchoolDay.Found,
    displayTitle: (ScheduleEvent) -> String,
    onOpen: (LocalDate) -> Unit,
) {
    val label = stringResource(
        R.string.schedule_qw_next_day,
        quickLongDate(next.date),
        displayTitle(next.firstLesson),
        quickClock(next.firstLesson.start!!),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f))
            .clickable(role = Role.Button) { onOpen(next.date) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.EventAvailable,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@Composable
private fun NoSchoolDaysLine() {
    Text(
        stringResource(R.string.schedule_qw_next_day_none),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/**
 * "‹ Forrige Matematik · tir. 15/12" / "Næste · fre. 8/1 ›": the lessons around this one on
 * the same hold. Looks through loaded weeks, then loads up to
 * [ScheduleQuickWins.LOOK_AHEAD_DAYS] days each way (one low-priority week at a time).
 */
@Composable
private fun HoldNeighbourRow(
    event: ScheduleEvent,
    eventsByDate: Map<LocalDate, List<ScheduleEvent>>,
    loading: Boolean,
    displayTitle: (ScheduleEvent) -> String,
    onLookAhead: (LocalDate) -> Unit,
    onOpen: (ScheduleEvent, String) -> Unit,
) {
    if (event.holdId.isNullOrBlank() || event.start == null) return
    val all = remember(eventsByDate) { eventsByDate.values.flatten() }
    val neighbours = remember(event, all) { ScheduleQuickWins.sameHoldNeighbours(all, event) }
    val loadedDays = eventsByDate.keys
    LaunchedEffect(event.id, neighbours, loading, loadedDays) {
        val back = event.date.minusDays(ScheduleQuickWins.LOOK_AHEAD_DAYS)
        val ahead = event.date.plusDays(ScheduleQuickWins.LOOK_AHEAD_DAYS)
        val backLimit = neighbours.previous?.date?.takeIf { it.isAfter(back) } ?: back
        val aheadLimit = neighbours.next?.date?.takeIf { it.isBefore(ahead) } ?: ahead
        ScheduleQuickWins.firstUnloaded(loadedDays, event.date, backLimit)?.let(onLookAhead)
        ScheduleQuickWins.firstUnloaded(loadedDays, event.date, aheadLimit)?.let(onLookAhead)
    }
    val previous = neighbours.previous
    val next = neighbours.next
    if (previous == null && next == null) return

    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            previous?.let { p ->
                val name = displayTitle(p)
                val spoken = stringResource(R.string.schedule_qw_prev_a11y, name, quickLongDate(p.date))
                TextButton(
                    onClick = { onOpen(p, "previous") },
                    modifier = Modifier.semantics { contentDescription = spoken },
                ) {
                    Text(
                        stringResource(R.string.schedule_qw_prev, name, quickShortDate(p.date)),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 2,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
            }
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            next?.let { n ->
                val spoken = stringResource(R.string.schedule_qw_next_a11y, displayTitle(n), quickLongDate(n.date))
                TextButton(
                    onClick = { onOpen(n, "next") },
                    modifier = Modifier.semantics { contentDescription = spoken },
                ) {
                    Text(
                        stringResource(R.string.schedule_qw_next, quickShortDate(n.date)),
                        style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.End,
                        maxLines = 2,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
            }
        }
    }
}

/** 'Kunne ikke hente lektionen' with [Prøv igen] and, when we know the page, [Åbn i Lectio]. */
@Composable
private fun LessonLoadErrorCard(
    error: AppError,
    onRetry: () -> Unit,
    lectioUrl: String?,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (error == AppError.Offline) Icons.Outlined.CloudOff else Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.lesson_load_failed),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            error.toUiText().asString(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
            lectioUrl?.let { url ->
                OutlinedButton(onClick = { openInBrowser(context, url) }) {
                    Text(stringResource(R.string.lesson_open_in_lectio))
                }
            }
        }
    }
}

// ── Live lesson header (iOS ScheduleHeaderView) ──────────────────────────────

private data class LiveHeaderUi(
    val subjectName: String,
    val room: String?,
    val minutes: Int,
    val progress: Float?,
    val isUpcoming: Boolean,
)

private fun computeLiveHeader(
    events: List<ScheduleEvent>,
    now: LocalDateTime,
    displayTitle: (ScheduleEvent) -> String,
): LiveHeaderUi? {
    val projection = LiveLessonBoundary.project(events, now) ?: return null
    return LiveHeaderUi(
        subjectName = displayTitle(projection.event),
        room = projection.event.room,
        minutes = projection.minutesRemaining,
        progress = projection.progress,
        isUpcoming = projection.phase == LiveLessonBoundary.Phase.UPCOMING,
    )
}

@Composable
private fun LiveLessonHeader(header: LiveHeaderUi?) {
    if (header == null) return

    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 20.dp)
            .padding(top = 4.dp, bottom = 16.dp),
    ) {
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            androidx.compose.foundation.layout.Row(
                modifier = Modifier.weight(1f, fill = false),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    header.subjectName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
                header.room?.takeIf { it.isNotBlank() }?.let { room ->
                    Text(
                        "·",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Light,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        room,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                }
            }
            Text(
                if (header.isUpcoming) {
                    stringResource(R.string.schedule_in_minutes, header.minutes)
                } else {
                    stringResource(R.string.schedule_minutes_left, header.minutes)
                },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        header.progress?.let { progress ->
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }
    }
}

@Composable
private fun LessonParticipantRow(
    participant: LessonParticipant,
    onClick: (() -> Unit)? = null,
) {
    AppListRow(
        onClick = onClick,
        leading = {
            PersonAvatar(
                name = participant.name,
                size = 36.dp,
                entityId = participant.id,
                kind = participant.kind,
                knownUrl = participant.avatarUrl,
            )
        },
    ) {
        AppListPrimary(participant.name, emphasized = true)
        participant.role?.takeIf { it.isNotBlank() }?.let { role ->
            Text(
                role,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
