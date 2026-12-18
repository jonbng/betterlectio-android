package dk.betterlectio.android.ui.screens.more

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import dk.betterlectio.android.feature.directory.DirectoryEntity
import dk.betterlectio.android.feature.directory.DirectoryEntityKind
import dk.betterlectio.android.feature.messages.MessageRecipient
import dk.betterlectio.android.ui.components.AvatarRepositoryEntryPoint
import dk.betterlectio.android.ui.components.LectioImagePreviewDialog
import dk.betterlectio.android.ui.components.LoadingBox
import dk.betterlectio.android.ui.extension.ExtensionInviteSheet
import dk.betterlectio.android.ui.screens.questionnaires.QuestionnairesContent
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MoreScreen(
    viewModel: MoreViewModel = hiltViewModel(),
    scrollToTopToken: Int = 0,
    personToOpen: DirectoryEntity? = null,
    onPersonOpened: () -> Unit = {},
    onComposeToPerson: ((MessageRecipient) -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val calendarStyle by viewModel.calendarStyle.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val haptics = LocalHapticFeedback.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showExtensionInvite by remember { mutableStateOf(false) }
    var showProfilePictureEditor by remember { mutableStateOf(false) }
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
    val navigateBack = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        viewModel.back()
    }

    // System back / gesture: walk up More hierarchy instead of leaving the tab.
    BackHandler(enabled = showBack, onBack = navigateBack)

    // Reselecting the More tab (or switching back to it after a sub-page visit)
    // always returns to the top-level menu and scrolls it into view.
    LaunchedEffect(scrollToTopToken) {
        if (scrollToTopToken > 0 && personToOpen == null) {
            viewModel.popToRoot()
            listState.animateScrollToItem(0)
        }
    }

    LaunchedEffect(personToOpen) {
        val person = personToOpen ?: return@LaunchedEffect
        viewModel.navigate(MoreDestination.DIRECTORY)
        if (person.kind == DirectoryEntityKind.STUDENT) {
            viewModel.openStudentProfile(person)
        } else {
            viewModel.openPersonSchedule(person)
        }
        onPersonOpened()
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
                            state.destination == MoreDestination.DIRECTORY -> stringResource(R.string.more_directory)
                            state.destination == MoreDestination.ROOMS -> stringResource(R.string.more_rooms)
                            state.destination == MoreDestination.STUDIEKORT -> stringResource(R.string.more_studiekort)
                            state.destination == MoreDestination.PLANS -> stringResource(R.string.more_plans)
                            state.destination == MoreDestination.MODULE_STATS -> stringResource(R.string.more_module_stats)
                            state.destination == MoreDestination.QUESTIONNAIRES -> stringResource(R.string.more_questionnaires)
                            state.destination == MoreDestination.TERM -> stringResource(R.string.more_term)
                            state.destination == MoreDestination.SETTINGS -> stringResource(R.string.more_settings)
                            state.destination == MoreDestination.REFERRAL -> stringResource(R.string.more_referral)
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
    ) { padding ->
        when (state.destination) {
            MoreDestination.ROOT -> MoreRoot(
                padding = padding,
                listState = listState,
                studentName = state.student?.name ?: state.student?.studentId.orEmpty(),
                classLabel = state.student?.classLabel,
                photoUrl = state.profilePhotoUrl,
                referralConversions = state.referralStats?.conversions,
                onNavigate = viewModel::navigate,
                onOpenCatalogKind = viewModel::openDirectoryKind,
                onOpenExtensionInvite = { showExtensionInvite = true },
                onEditProfilePicture = { showProfilePictureEditor = true },
                onOpenFeedback = viewModel::openFeedback,
                onLogout = viewModel::logout,
            )
            MoreDestination.GRADES -> {
                if (state.loading) LoadingBox(Modifier.padding(padding))
                else if (state.gradeDetail != null) {
                    GradesDetailContent(
                        detail = state.gradeDetail!!,
                        listState = listState,
                        modifier = Modifier.padding(padding),
                    )
                } else {
                    GradesOverviewContent(
                        report = state.gradesReport,
                        selectedColumnKey = state.selectedGradeColumnKey,
                        onSelectColumn = viewModel::setGradeColumnKey,
                        onOpenDetail = viewModel::openGradeDetail,
                        listState = listState,
                        modifier = Modifier.padding(padding),
                    )
                }
            }
            MoreDestination.ABSENCE -> {
                AbsenceScreenContent(
                    loading = state.loading,
                    overview = state.absence,
                    causes = viewModel.absenceCauses,
                    displaySubject = viewModel::displayNameForSubject,
                    onSaveCause = viewModel::updateAbsenceCause,
                    modifier = Modifier.padding(padding),
                )
            }
            MoreDestination.DIRECTORY -> CatalogContent(
                state = state,
                viewModel = viewModel,
                calendarStyle = calendarStyle,
                listState = listState,
                onComposeToPerson = onComposeToPerson,
                previewDirectoryPersonPhoto = { previewDirectoryPersonPhoto(it) },
                modifier = Modifier.padding(padding),
            )
            MoreDestination.ROOMS -> RoomsContent(state, viewModel, listState, padding)
            MoreDestination.STUDIEKORT -> StudiekortContent(
                state = state,
                padding = padding,
                onEditProfilePicture = { showProfilePictureEditor = true },
            )
            MoreDestination.PLANS -> PlansContent(state, viewModel, listState, padding)
            MoreDestination.QUESTIONNAIRES -> QuestionnairesContent(
                modifier = Modifier.padding(padding),
            )
            MoreDestination.MODULE_STATS -> ModuleStatsContent(state, listState, padding)
            MoreDestination.TERM -> TermContent(state, viewModel, listState, padding)
            MoreDestination.SETTINGS -> SettingsContent(
                state = state,
                viewModel = viewModel,
                listState = listState,
                padding = padding,
                onOpenExtensionInvite = { showExtensionInvite = true },
            )
            MoreDestination.REFERRAL -> ReferralScreenContent(
                padding = padding,
                listState = listState,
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
