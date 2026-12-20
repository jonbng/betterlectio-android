package dk.betterlectio.android.ui.screens.more

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.EntryPointAccessors
import dk.betterlectio.android.R
import dk.betterlectio.android.core.i18n.asString
import dk.betterlectio.android.core.i18n.resolve
import dk.betterlectio.android.feature.directory.DirectoryEntity
import dk.betterlectio.android.feature.directory.DirectoryEntityKind
import dk.betterlectio.android.feature.documents.DocumentsViewModel
import dk.betterlectio.android.feature.messages.MessageRecipient
import dk.betterlectio.android.ui.components.AvatarRepositoryEntryPoint
import dk.betterlectio.android.ui.components.ErrorBox
import dk.betterlectio.android.ui.components.LectioImagePreviewDialog
import dk.betterlectio.android.ui.components.LoadingBox
import dk.betterlectio.android.feature.search.SearchTab
import dk.betterlectio.android.ui.extension.ExtensionInviteSheet
import dk.betterlectio.android.ui.screens.questionnaires.QuestionnairesContent
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MoreScreen(
    viewModel: MoreViewModel = hiltViewModel(),
    scrollToTopToken: Int = 0,
    /** "Se klasse" from a person opened in another tab: show that class's members. */
    classToOpen: DirectoryEntity? = null,
    onClassOpened: () -> Unit = {},
    onComposeToPerson: ((MessageRecipient) -> Unit)? = null,
    /**
     * Asked before popping to the menu for [scrollToTopToken]: false for a token already
     * handled or while another tab's request is pending (see [MoreRequests.shouldReset]).
     */
    shouldResetToRoot: (token: Int) -> Boolean = { true },
    /** A Søg row lives in another tab (Skema, Beskeder …): switch to it. */
    onOpenTab: (SearchTab) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val calendarStyle by viewModel.calendarStyle.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val haptics = LocalHapticFeedback.current
    // The menu keeps its own position so back from a sub-page lands where the student was.
    val rootListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showExtensionInvite by remember { mutableStateOf(false) }
    var showProfilePictureEditor by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    var directoryPhotoPreviewUrl by remember { mutableStateOf<String?>(null) }
    var directoryPhotoPreviewName by remember { mutableStateOf<String?>(null) }
    val avatarRepo = remember {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            AvatarRepositoryEntryPoint::class.java,
        ).avatarRepository()
    }
    fun previewDirectoryPersonPhoto(entity: DirectoryEntity) {
        if (entity.kind != DirectoryEntityKind.STUDENT &&
            entity.kind != DirectoryEntityKind.TEACHER
        ) {
            return
        }
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch {
            val peeked = avatarRepo.peekUrl(
                entityId = entity.id,
                name = entity.name,
                knownUrl = entity.avatarUrl,
            ) ?: entity.avatarUrl
            val resolved = avatarRepo.resolveUrl(
                entityId = entity.id,
                name = entity.name,
                kind = entity.kind,
                knownUrl = peeked,
            ) ?: peeked
            if (!resolved.isNullOrBlank()) {
                directoryPhotoPreviewUrl = resolved
                directoryPhotoPreviewName = entity.name
            }
        }
    }
    val showBack = state.destination != MoreDestination.ROOT ||
        state.gradeDetail != null ||
        state.directoryParent != null ||
        state.personEntity != null ||
        state.planDetail != null ||
        state.roomEntity != null
    // Every sub-page (and each open grade detail) gets a fresh list that opens at the top.
    val pageListState = rememberSaveable(
        moreListKey(state.destination, state.gradeDetail?.row?.let(::gradeDetailListKey)),
        saver = LazyListState.Saver,
    ) { LazyListState() }
    // Dokumenter keeps its own folder stack: back walks one folder up before leaving it.
    val documentsViewModel: DocumentsViewModel? =
        if (state.destination == MoreDestination.DOCUMENTS) hiltViewModel() else null
    val documentsTitle = documentsViewModel?.state?.collectAsStateWithLifecycle()?.value?.title
    val navigateBack = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        if (documentsViewModel?.up() != true) viewModel.back()
    }

    // System back / gesture: walk up More hierarchy instead of leaving the tab.
    BackHandler(enabled = showBack, onBack = navigateBack)

    // Reselecting the More tab (or switching back to it after a sub-page visit)
    // always returns to the top-level menu and scrolls it into view.
    LaunchedEffect(scrollToTopToken) {
        if (scrollToTopToken > 0 && classToOpen == null && shouldResetToRoot(scrollToTopToken)) {
            viewModel.popToRoot()
            rootListState.animateScrollToItem(0)
        }
    }

    LaunchedEffect(classToOpen) {
        val person = classToOpen ?: return@LaunchedEffect
        viewModel.navigate(MoreDestination.DIRECTORY)
        viewModel.openPersonClass(person)
        onClassOpened()
    }

    // Every section's messages (save results, failed reloads with data on screen) end up here.
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message.resolve(context))
        viewModel.consumeMessage(message)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when {
                            state.gradeDetail != null -> state.gradeDetail!!.row.subject
                            state.planDetail != null -> state.planDetail!!.title
                            state.personEntity != null -> {
                                val displayName = state.studentProfile
                                    ?.displayName(state.personEntity!!.name)
                                    ?: state.personEntity!!.name
                                displayName
                            }
                            state.roomEntity != null -> state.roomEntity!!.name
                            state.directoryParent != null -> state.directoryParent!!.name
                            state.destination == MoreDestination.ROOT -> stringResource(R.string.tab_more)
                            state.destination == MoreDestination.GRADES -> stringResource(R.string.more_grades)
                            state.destination == MoreDestination.ABSENCE -> stringResource(R.string.more_absence)
                            state.destination == MoreDestination.DIRECTORY && state.search.active ->
                                stringResource(R.string.search_title)
                            state.destination == MoreDestination.DIRECTORY -> stringResource(R.string.more_directory)
                            state.destination == MoreDestination.ROOMS -> stringResource(R.string.more_free_rooms)
                            state.destination == MoreDestination.STUDIEKORT -> stringResource(R.string.more_studiekort)
                            state.destination == MoreDestination.PLANS -> stringResource(R.string.more_plans)
                            state.destination == MoreDestination.MODULE_STATS -> stringResource(R.string.more_module_stats)
                            state.destination == MoreDestination.QUESTIONNAIRES -> stringResource(R.string.more_questionnaires)
                            state.destination == MoreDestination.DOCUMENTS ->
                                documentsTitle ?: stringResource(R.string.more_documents)
                            state.destination == MoreDestination.TERM -> stringResource(R.string.more_term)
                            state.destination == MoreDestination.SETTINGS -> stringResource(R.string.more_settings)
                            state.destination == MoreDestination.REFERRAL -> stringResource(R.string.more_referral)
                            state.destination == MoreDestination.SUBJECT_COLORS ->
                                stringResource(R.string.settings_subject_colors)
                            state.destination == MoreDestination.NOTIF_HISTORY ->
                                stringResource(R.string.settings_notif_history)
                            else -> stringResource(R.string.tab_more)
                        },
                    )
                },
                navigationIcon = {
                    if (showBack) {
                        IconButton(onClick = navigateBack) {
                            Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        when (state.destination) {
            MoreDestination.ROOT -> MoreRoot(
                padding = padding,
                listState = rootListState,
                studentName = state.student?.name ?: state.student?.studentId.orEmpty(),
                classLabel = state.student?.classLabel,
                photoUrl = state.profilePhotoUrl,
                referralConversions = state.referralStats?.conversions,
                onNavigate = viewModel::navigate,
                onOpenCatalogKind = viewModel::openDirectoryKind,
                onOpenExtensionInvite = { showExtensionInvite = true },
                onEditProfilePicture = { showProfilePictureEditor = true },
                onOpenFeedback = viewModel::openFeedback,
                onLogout = { confirmLogout = true },
            )
            MoreDestination.GRADES -> {
                // "Prøv igen" on a saved copy keeps the page up; the banner shows the spinner.
                val retryingStaleCopy = state.gradesStale != null && state.gradesReport != null &&
                    state.gradeDetail == null
                if (state.loading && !retryingStaleCopy) LoadingBox(Modifier.padding(padding))
                else if (state.gradeDetail == null && state.gradesReport == null) {
                    // Never "Ingen karakterer fundet" for a load that failed or hasn't run.
                    if (state.error != null) {
                        ErrorBox(state.error, onRetry = viewModel::retry, modifier = Modifier.padding(padding))
                    } else {
                        LoadingBox(Modifier.padding(padding))
                    }
                } else if (state.gradeDetail != null) {
                    GradesDetailContent(
                        detail = state.gradeDetail!!,
                        listState = pageListState,
                        modifier = Modifier.padding(padding),
                    )
                } else {
                    GradesOverviewContent(
                        report = state.gradesReport,
                        selectedColumnKey = state.selectedGradeColumnKey,
                        onSelectColumn = viewModel::setGradeColumnKey,
                        onOpenDetail = viewModel::openGradeDetail,
                        listState = pageListState,
                        modifier = Modifier.padding(padding),
                        stale = state.gradesStale,
                        refreshing = state.loading,
                        onRetry = viewModel::retry,
                    )
                }
            }
            MoreDestination.ABSENCE -> {
                val absenceLimit by viewModel.absenceLimit.collectAsStateWithLifecycle()
                AbsenceScreenContent(
                    loading = state.loading,
                    overview = state.absence,
                    error = state.error,
                    stale = state.absenceStale,
                    tabRequest = state.absenceTabRequest,
                    onTabRequestHandled = viewModel::consumeAbsenceTabRequest,
                    limitPercent = absenceLimit,
                    editor = state.absenceEditor,
                    displaySubject = viewModel::displayNameForSubject,
                    onRetry = viewModel::retry,
                    onSetLimit = viewModel::setAbsenceLimit,
                    onEdit = viewModel::openAbsenceEditor,
                    onRetryEditor = viewModel::retryAbsenceEditor,
                    onCloseEditor = viewModel::closeAbsenceEditor,
                    onSaveCause = viewModel::saveAbsenceCause,
                    modifier = Modifier.padding(padding),
                )
            }
            MoreDestination.DIRECTORY -> CatalogContent(
                state = state,
                viewModel = viewModel,
                calendarStyle = calendarStyle,
                listState = pageListState,
                onComposeToPerson = onComposeToPerson,
                previewDirectoryPersonPhoto = { previewDirectoryPersonPhoto(it) },
                modifier = Modifier.padding(padding),
                onOpenTab = onOpenTab,
            )
            MoreDestination.ROOMS -> RoomsContent(state, viewModel, pageListState, padding)
            MoreDestination.STUDIEKORT -> StudiekortContent(
                state = state,
                padding = padding,
                onEditProfilePicture = { showProfilePictureEditor = true },
                onRetry = viewModel::retry,
            )
            MoreDestination.PLANS -> PlansContent(state, viewModel, pageListState, padding)
            MoreDestination.QUESTIONNAIRES -> QuestionnairesContent(
                modifier = Modifier.padding(padding),
            )
            MoreDestination.MODULE_STATS -> ModuleStatsContent(state, pageListState, padding, viewModel::retry)
            MoreDestination.TERM -> TermContent(state, viewModel, pageListState, padding)
            MoreDestination.SETTINGS -> SettingsContent(
                state = state,
                viewModel = viewModel,
                listState = pageListState,
                padding = padding,
                onOpenExtensionInvite = { showExtensionInvite = true },
            )
            MoreDestination.SUBJECT_COLORS -> SubjectColorsContent(viewModel, pageListState, padding)
            MoreDestination.NOTIF_HISTORY -> NotificationHistoryContent(viewModel, pageListState, padding)
            MoreDestination.DOCUMENTS -> DocumentsContent(
                viewModel = documentsViewModel ?: hiltViewModel(),
                onMessage = viewModel::showMessage,
                modifier = Modifier.padding(padding),
            )
            MoreDestination.REFERRAL -> ReferralScreenContent(
                padding = padding,
                listState = pageListState,
                stats = state.referralStats,
                loading = state.referralStatsLoading,
                copied = state.referralCopied,
                shareUrl = viewModel.referralShareUrl(),
                onShare = { url ->
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(
                            Intent.EXTRA_TEXT,
                            resources.getString(R.string.referral_share_text, url),
                        )
                    }
                    context.startActivity(
                        Intent.createChooser(send, resources.getString(R.string.referral_share_chooser)),
                    )
                    viewModel.onReferralShared("share_sheet")
                },
                onCopy = { url ->
                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as android.content.ClipboardManager
                    clipboard.setPrimaryClip(
                        android.content.ClipData.newPlainText("BetterLectio", url),
                    )
                    viewModel.markReferralCopied()
                },
                onOpenProfilePicture = { showProfilePictureEditor = true },
            )
        }
    }

    state.absenceSaveProblem?.let { problem ->
        AbsenceSaveProblemDialog(problem = problem, onDismiss = viewModel::dismissAbsenceSaveProblem)
    }

    if (confirmLogout) {
        ConfirmDialog(
            title = stringResource(R.string.logout_confirm_title),
            text = stringResource(R.string.logout_confirm_body),
            confirmLabel = stringResource(R.string.action_logout),
            destructive = true,
            onConfirm = {
                confirmLogout = false
                viewModel.logout()
            },
            onDismiss = { confirmLogout = false },
        )
    }

    if (showExtensionInvite) {
        ExtensionInviteSheet(
            onDismiss = {
                showExtensionInvite = false
                viewModel.dismissExtensionInvite()
            },
        )
    }

    if (showProfilePictureEditor) {
        ProfilePictureEditorSheet(
            state = state.profilePictureState,
            loading = state.profilePictureLoading,
            uploading = state.profilePictureUploading,
            errorText = state.profilePictureError?.asString(),
            onDismiss = { showProfilePictureEditor = false },
            onRefresh = viewModel::refreshProfilePictureState,
            onSubmit = viewModel::submitProfilePicture,
        )
    }

    state.editingSubjectCode?.let { code ->
        SubjectEditSheet(
            code = code,
            displayName = viewModel.displayNameForSubject(code),
            defaultName = viewModel.defaultNameFor(code),
            colorHue = viewModel.colorHueForSubject(code),
            curatedHues = viewModel.curatedHues(),
            hasOverride = viewModel.hasSubjectOverride(code),
            onDismiss = viewModel::dismissSubjectEditor,
            onSave = { name, hue -> viewModel.saveSubjectCustomization(code, name, hue) },
            onReset = { viewModel.resetSubject(code) },
        )
    }

    state.selectedPerson?.let { person ->
        PersonActionsSheet(
            entity = person,
            pinned = state.pinnedIds.contains(person.id),
            onDismiss = viewModel::dismissPersonSheet,
            onOpenSchedule = {
                if (person.kind == DirectoryEntityKind.STUDENT) {
                    viewModel.openStudentProfile(person)
                } else {
                    viewModel.openPersonSchedule(person)
                }
            },
            onWriteMessage = {
                viewModel.composeToPerson(person)
                onComposeToPerson?.invoke(
                    MessageRecipient(
                        id = person.id,
                        name = person.name,
                        kind = person.kind.name,
                    ),
                )
            },
            onViewClass = { viewModel.openPersonClass(person) },
            onTogglePin = { viewModel.togglePin(person) },
        )
    }

    directoryPhotoPreviewUrl?.let { url ->
        LectioImagePreviewDialog(
            url = url,
            contentDescription = directoryPhotoPreviewName
                ?: stringResource(R.string.student_profile_photo_preview_cd),
            onDismiss = {
                directoryPhotoPreviewUrl = null
                directoryPhotoPreviewName = null
            },
        )
    }
}
