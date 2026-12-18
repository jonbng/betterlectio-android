package dk.betterlectio.android.ui.screens.more

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavType
import androidx.navigation.navArgument
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.betterlectio.android.R
import dk.betterlectio.android.core.i18n.UiText
import dk.betterlectio.android.core.i18n.resolve
import dk.betterlectio.android.core.i18n.toUiText
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.core.util.LectioDateUtils
import dk.betterlectio.android.feature.directory.DirectoryEntity
import dk.betterlectio.android.feature.directory.DirectoryEntityKind
import dk.betterlectio.android.feature.directory.DirectoryParser
import dk.betterlectio.android.feature.directory.DirectoryPinRepository
import dk.betterlectio.android.feature.directory.RoomScheduleRepository
import dk.betterlectio.android.feature.directory.StudentProfile
import dk.betterlectio.android.feature.messages.MessageRecipient
import dk.betterlectio.android.feature.messages.PendingComposeRecipient
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import dk.betterlectio.android.feature.schedule.ScheduleWeek
import dk.betterlectio.android.feature.settings.SettingsStore
import dk.betterlectio.android.feature.supabase.SupabaseStudentProfileService
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

/**
 * A person (student or teacher) opened from another tab, e.g. a lesson in Skema.
 * Lives on that tab's back stack, so Back returns to where the student came from and
 * the Mere tab is left alone.
 */
object PersonRoute {
    const val ROUTE_PREFIX = "person"
    private const val ARG_ID = "id"
    private const val ARG_NAME = "name"
    private const val ARG_KIND = "kind"
    private const val ARG_SUBTITLE = "subtitle"
    private const val ARG_AVATAR = "avatar"

    const val PATTERN =
        "$ROUTE_PREFIX?$ARG_ID={$ARG_ID}&$ARG_NAME={$ARG_NAME}&$ARG_KIND={$ARG_KIND}" +
            "&$ARG_SUBTITLE={$ARG_SUBTITLE}&$ARG_AVATAR={$ARG_AVATAR}"

    val arguments: List<NamedNavArgument> = listOf(ARG_ID, ARG_NAME, ARG_KIND, ARG_SUBTITLE, ARG_AVATAR).map {
        navArgument(it) {
            type = NavType.StringType
            nullable = true
            defaultValue = null
        }
    }

    fun isPersonRoute(route: String?): Boolean = route?.startsWith(ROUTE_PREFIX) == true

    fun build(entity: DirectoryEntity): String {
        fun enc(v: String?) = Uri.encode(v.orEmpty())
        return "$ROUTE_PREFIX?$ARG_ID=${enc(entity.id)}&$ARG_NAME=${enc(entity.name)}" +
            "&$ARG_KIND=${enc(entity.kind.name)}&$ARG_SUBTITLE=${enc(entity.subtitle)}" +
            "&$ARG_AVATAR=${enc(entity.avatarUrl)}"
    }

    fun entityFrom(handle: SavedStateHandle): DirectoryEntity? {
        val id = handle.get<String>(ARG_ID)?.takeIf { it.isNotBlank() } ?: return null
        val kind = runCatching { DirectoryEntityKind.valueOf(handle.get<String>(ARG_KIND).orEmpty()) }
            .getOrDefault(DirectoryEntityKind.STUDENT)
        return DirectoryEntity(
            id = id,
            name = handle.get<String>(ARG_NAME).orEmpty(),
            kind = kind,
            subtitle = handle.get<String>(ARG_SUBTITLE)?.takeIf { it.isNotBlank() },
            avatarUrl = handle.get<String>(ARG_AVATAR)?.takeIf { it.isNotBlank() },
        )
    }
}

data class PersonProfileUiState(
    val entity: DirectoryEntity? = null,
    val loading: Boolean = true,
    val profile: StudentProfile? = null,
    val week: ScheduleWeek? = null,
    val weekYear: Int = LectioDateUtils.isoWeekYear(),
    val weekNumber: Int = LectioDateUtils.isoWeek(),
    val pinned: Boolean = false,
    val message: UiText? = null,
)

@HiltViewModel
class PersonProfileViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val session: SessionController,
    private val roomScheduleRepo: RoomScheduleRepository,
    private val studentProfileService: SupabaseStudentProfileService,
    private val pinRepo: DirectoryPinRepository,
    private val pendingCompose: PendingComposeRecipient,
    val settings: SettingsStore,
) : ViewModel() {
    private val entity = PersonRoute.entityFrom(savedStateHandle)

    private val _state = MutableStateFlow(
        PersonProfileUiState(entity = entity, pinned = entity?.let { pinRepo.isPinned(it.id) } == true),
    )
    val state: StateFlow<PersonProfileUiState> = _state.asStateFlow()

    val calendarStyle = settings.calendarStyle

    init {
        if (entity != null) load(entity)
    }

    private fun load(entity: DirectoryEntity) = viewModelScope.launch {
        val year = _state.value.weekYear
        val week = _state.value.weekNumber
        _state.update { it.copy(loading = true) }
        val numericId = DirectoryParser.numericId(entity.id)
        // Name protection: never fill in a name or picture Lectio withholds from this viewer.
        val isOwnProfile = numericId.isNotEmpty() && numericId == session.currentStudent?.studentId
        val profileDeferred = if (entity.kind == DirectoryEntityKind.STUDENT) {
            async { studentProfileService.getStudent(numericId)?.guardedFor(entity.name, isOwnProfile) }
        } else {
            null
        }
        val schedule = roomScheduleRepo.loadPersonWeek(entity, year, week)
        val profile = profileDeferred?.await()
        _state.update {
            when (schedule) {
                is AppResult.Success -> it.copy(loading = false, profile = profile, week = schedule.data)
                is AppResult.Failure -> it.copy(loading = false, profile = profile, message = schedule.error.toUiText())
            }
        }
    }

    fun shiftWeek(delta: Int) {
        val start = LectioDateUtils.weekStart(_state.value.weekYear, _state.value.weekNumber)
        loadWeekForDate(start.plusWeeks(delta.toLong()))
    }

    fun goToToday() = loadWeekForDate(LocalDate.now())

    fun loadWeekForDate(date: LocalDate) {
        val entity = entity ?: return
        val year = LectioDateUtils.isoWeekYear(date)
        val week = LectioDateUtils.isoWeek(date)
        val s = _state.value
        if (year == s.weekYear && week == s.weekNumber && s.week != null) return
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            when (val res = roomScheduleRepo.loadPersonWeek(entity, year, week)) {
                is AppResult.Success -> _state.update {
                    it.copy(loading = false, weekYear = year, weekNumber = week, week = res.data)
                }
                is AppResult.Failure -> _state.update { it.copy(loading = false, message = res.error.toUiText()) }
            }
        }
    }

    fun togglePin() {
        val entity = entity ?: return
        pinRepo.toggle(entity.id)
        _state.update { it.copy(pinned = pinRepo.isPinned(entity.id)) }
    }

    /** Queue the compose recipient; the caller switches to Beskeder. */
    fun composeTo(): MessageRecipient? {
        val entity = entity ?: return null
        val recipient = MessageRecipient(
            id = entity.id,
            name = _state.value.profile?.displayName(entity.name) ?: entity.name,
            kind = entity.kind.name,
        )
        pendingCompose.offer(recipient)
        return recipient
    }

    fun consumeMessage(shown: UiText) {
        _state.update { if (it.message == shown) it.copy(message = null) else it }
    }

    fun displayTitleForEvent(event: ScheduleEvent): String {
        val key = event.team.ifBlank { event.title }
        return settings.displayNameForSubject(key, fallback = event.title.ifBlank { key })
    }

    fun accentArgbForEvent(event: ScheduleEvent): Long = settings.accentArgbFor(event)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonProfileRoute(
    onBack: () -> Unit,
    onComposeToPerson: (MessageRecipient) -> Unit,
    onViewClass: (DirectoryEntity) -> Unit,
    viewModel: PersonProfileViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val calendarStyle by viewModel.calendarStyle.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val entity = state.entity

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
                        entity?.let { state.profile?.displayName(it.name) ?: it.name }.orEmpty(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                entity == null -> Unit
                entity.kind == DirectoryEntityKind.STUDENT -> StudentProfileScreen(
                    loading = state.loading,
                    entity = entity,
                    profile = state.profile,
                    week = state.week,
                    weekNumber = state.weekNumber,
                    weekYear = state.weekYear,
                    pinned = state.pinned,
                    defaultCalendarStyle = calendarStyle,
                    displayTitle = viewModel::displayTitleForEvent,
                    accentFor = { Color(viewModel.accentArgbForEvent(it)) },
                    onWriteMessage = { viewModel.composeTo()?.let(onComposeToPerson) },
                    onTogglePin = viewModel::togglePin,
                    onViewClass = {
                        onViewClass(
                            entity.copy(
                                subtitle = state.profile?.className?.takeIf { it.isNotBlank() } ?: entity.subtitle,
                            ),
                        )
                    },
                    onPrevWeek = { viewModel.shiftWeek(-1) },
                    onNextWeek = { viewModel.shiftWeek(1) },
                    onGoToToday = viewModel::goToToday,
                    onLoadWeekForDate = viewModel::loadWeekForDate,
                )
                else -> PersonSchedulePane(
                    loading = state.loading,
                    week = state.week,
                    weekNumber = state.weekNumber,
                    weekYear = state.weekYear,
                    defaultCalendarStyle = calendarStyle,
                    displayTitle = viewModel::displayTitleForEvent,
                    accentFor = { Color(viewModel.accentArgbForEvent(it)) },
                    onPrevWeek = { viewModel.shiftWeek(-1) },
                    onNextWeek = { viewModel.shiftWeek(1) },
                    onGoToToday = viewModel::goToToday,
                    onLoadWeekForDate = viewModel::loadWeekForDate,
                    subtitle = entity.subtitle,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
