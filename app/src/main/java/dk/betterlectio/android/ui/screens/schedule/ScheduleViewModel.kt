package dk.betterlectio.android.ui.screens.schedule

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.posthog.PostHog
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dk.betterlectio.android.R
import dk.betterlectio.android.core.analytics.AppAnalytics
import dk.betterlectio.android.BuildConfig
import dk.betterlectio.android.core.i18n.UiText
import dk.betterlectio.android.core.lectio.model.FetchPriority
import dk.betterlectio.android.core.lectio.scrape.LectioUrls
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.core.cache.CacheFreshness
import dk.betterlectio.android.core.util.LectioDateUtils
import dk.betterlectio.android.feature.live.LiveLessonNotifier
import dk.betterlectio.android.feature.live.LiveLessonScheduler
import dk.betterlectio.android.feature.referral.ReferralCoordinator
import dk.betterlectio.android.feature.referral.buildReferralUrl
import dk.betterlectio.android.feature.referral.referralUnlockProgress
import dk.betterlectio.android.feature.review.ReviewPromptCoordinator
import dk.betterlectio.android.feature.review.ReviewTrigger
import dk.betterlectio.android.feature.schedule.LessonDetail
import dk.betterlectio.android.feature.schedule.LessonDetailFallback
import dk.betterlectio.android.feature.schedule.PRIVATE_EVENT_TEAM_TOKEN
import dk.betterlectio.android.feature.schedule.PendingScheduleDate
import dk.betterlectio.android.feature.schedule.PrivateEventIds
import dk.betterlectio.android.feature.schedule.ScheduleDay
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import dk.betterlectio.android.feature.schedule.ScheduleRepository
import dk.betterlectio.android.feature.schedule.ScheduleWeek
import dk.betterlectio.android.feature.schedule.timeLabel
import dk.betterlectio.android.feature.settings.CalendarStyle
import dk.betterlectio.android.feature.settings.SettingsStore
import dk.betterlectio.android.feature.wear.PhoneWearSchedulePublisher
import dk.betterlectio.android.feature.widget.ScheduleWidgetProjector
import dk.betterlectio.android.feature.widget.ScheduleWidgetSnapshot
import dk.betterlectio.android.feature.widget.WidgetLesson
import dk.betterlectio.android.feature.widget.WidgetSnapshot
import dk.betterlectio.android.wear.model.WearSyncStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

data class ScheduleUiState(
    val loading: Boolean = true,
    /** Current week for strip/header (always the week of [selectedDate]). */
    val week: ScheduleWeek? = null,
    val year: Int = LectioDateUtils.isoWeekYear(),
    val weekNum: Int = LectioDateUtils.isoWeek(),
    val selectedDate: LocalDate = LocalDate.now(),
    /** Merged events for any loaded day (multi-week cache for day swipe). */
    val eventsByDate: Map<LocalDate, List<ScheduleEvent>> = emptyMap(),
    /** Days known to have zero events (vs not loaded). */
    val knownEmptyDays: Set<LocalDate> = emptySet(),
    val selectedEvent: ScheduleEvent? = null,
    val lessonDetail: LessonDetail? = null,
    val detailLoading: Boolean = false,
    /** Set when the lesson page couldn't be fetched (and no saved copy exists). */
    val lessonDetailError: AppError? = null,
    /** The private-appointment sheet; null when closed. */
    val privateForm: PrivateEventFormState? = null,
    /** Asking 'Slet aftalen?' for this event. */
    val deleteConfirm: ScheduleEvent? = null,
    val deleting: Boolean = false,
    /** Delete failed; shown in the lesson sheet in the error colour. */
    val deleteError: UiText? = null,
    /** One-shot snackbar on Skema ('Aftalen er oprettet' …). */
    val snackbar: UiText? = null,
    /** Warnings the student must actually read (an unconfirmed save) stay up longer. */
    val snackbarLong: Boolean = false,
    val error: AppError? = null,
    /**
     * Mondays of weeks a look-ahead ('Næste skoledag', ‹ Forrige / Næste ›) couldn't load.
     * Not retried until a pull-to-refresh, and never shown as 'no lessons'.
     */
    val lookAheadFailedWeeks: Set<LocalDate> = emptySet(),
)

@HiltViewModel
class ScheduleViewModel @Inject constructor(
    private val repository: ScheduleRepository,
    private val liveLessonNotifier: LiveLessonNotifier,
    private val liveLessonScheduler: LiveLessonScheduler,
    private val settings: SettingsStore,
    private val session: SessionController,
    private val referralCoordinator: ReferralCoordinator,
    private val reviewPromptCoordinator: ReviewPromptCoordinator,
    private val wearPublisher: PhoneWearSchedulePublisher,
    private val pendingScheduleDate: PendingScheduleDate,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    private val _state = MutableStateFlow(ScheduleUiState())
    val state: StateFlow<ScheduleUiState> = _state.asStateFlow()

    val referralNudgeVisible = referralCoordinator.nudgeVisible
    val referralCelebrationName = referralCoordinator.celebrationName
    private var referralNudgeScheduled = false

    val calendarStyle: StateFlow<CalendarStyle> = settings.calendarStyle
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), settings.calendarStyle.value)

    val useSubjectColors: StateFlow<Boolean> = settings.useSubjectColors
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), settings.useSubjectColors.value)

    val subjectColors: StateFlow<Map<String, Long>> = settings.subjectColors
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), settings.subjectColors.value)

    val subjectNames: StateFlow<Map<String, String>> = settings.subjectNames
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), settings.subjectNames.value)

    /** Collect so schedule recomposes when Supabase lesson mappings arrive. */
    val lessonMappings = settings.lessonMappings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), settings.lessonMappings.value)

    /** Weeks currently in memory: key = "year-week". */
    private val weekCache = ConcurrentHashMap<String, ScheduleWeek>()
    private val loadingWeeks = ConcurrentHashMap.newKeySet<String>()
    private val pendingNetworkRefresh = ConcurrentHashMap.newKeySet<String>()

    init {
        val today = LocalDate.now()
        _state.update {
            it.copy(
                selectedDate = today,
                year = LectioDateUtils.isoWeekYear(today),
                weekNum = LectioDateUtils.isoWeek(today),
            )
        }
        refresh()
        // Prefetch adjacent weeks for smooth day/week swipes
        ensureWeekLoaded(today.minusWeeks(1), force = false)
        ensureWeekLoaded(today.plusWeeks(1), force = false)
        // Notification tap on a changed/cancelled lesson → open that day.
        viewModelScope.launch {
            pendingScheduleDate.pending.collect { date ->
                if (date != null) pendingScheduleDate.consume()?.let(::selectDate)
            }
        }
    }

    fun accentArgbFor(event: ScheduleEvent): Long = settings.accentArgbFor(event)

    fun displayTitle(event: ScheduleEvent): String {
        // Prefer team hold code (e.g. "1x MA") so canonical-key resolution works;
        // fall back to title for private events / all-day without team.
        // A local private appointment carries the 'Privat' token as its team: show its own title.
        if (event.team.equals(PRIVATE_EVENT_TEAM_TOKEN, ignoreCase = true) && event.title.isNotBlank()) {
            return event.title
        }
        val key = event.team.ifBlank { event.title }
        return settings.displayNameForSubject(key, fallback = event.title.ifBlank { key })
    }

    fun eventsFor(date: LocalDate): List<ScheduleEvent> =
        _state.value.eventsByDate[date].orEmpty()

    /**
     * Whether the day has lessons for the date-strip tint.
     * Unknown/unloaded days return false so weekends/empty days never look busy by default.
     */
    fun hasEvents(date: LocalDate): Boolean {
        val s = _state.value
        if (date in s.knownEmptyDays) return false
        if (date in s.eventsByDate) return s.eventsByDate[date].orEmpty().isNotEmpty()
        s.week?.days?.find { it.date == date }?.let { return it.events.isNotEmpty() }
        return false
    }

    fun refresh(force: Boolean = false) {
        if (force) _state.update { it.copy(lookAheadFailedWeeks = emptySet()) }
        val date = _state.value.selectedDate
        ensureWeekLoaded(date, force = force, setAsPrimary = true)
        ensureWeekLoaded(date.minusWeeks(1), force = force)
        ensureWeekLoaded(date.plusWeeks(1), force = force)
    }

    fun onVisible() {
        val date = _state.value.selectedDate
        val y = LectioDateUtils.isoWeekYear(date)
        val w = LectioDateUtils.isoWeek(date)
        val key = weekKey(y, w)
        val freshness = repository.weekCacheFreshness(y, w)

        // Re-read disk even when this ViewModel has an in-memory week: WorkManager may
        // have written a newer schedule while this tab was stopped.
        weekCache.remove(key)
        if (freshness == CacheFreshness.STALE) pendingNetworkRefresh.add(key)
        ensureWeekLoaded(date, force = false, setAsPrimary = true)
    }

    fun prevWeek() = shiftWeek(-1)
    fun nextWeek() = shiftWeek(1)

    private fun shiftWeek(delta: Int) {
        val current = _state.value.selectedDate
        val target = current.plusWeeks(delta.toLong())
        selectDate(target)
    }

    /**
     * Select a day. Loads the week if needed and keeps adjacent weeks warm.
     */
    fun selectDate(date: LocalDate) {
        val y = LectioDateUtils.isoWeekYear(date)
        val w = LectioDateUtils.isoWeek(date)
        _state.update {
            it.copy(
                selectedDate = date,
                year = y,
                weekNum = w,
                selectedEvent = null,
                lessonDetail = null,
            )
        }
        // Promote cached week to primary if available
        weekCache[weekKey(y, w)]?.let { week ->
            _state.update { it.copy(week = week, loading = false, error = null) }
        }
        ensureWeekLoaded(
            date,
            force = repository.weekCacheFreshness(y, w) == CacheFreshness.STALE,
            setAsPrimary = true,
        )
        ensureWeekLoaded(date.minusWeeks(1), force = false)
        ensureWeekLoaded(date.plusWeeks(1), force = false)
    }

    private fun weekKey(year: Int, week: Int) = "$year-$week"

    /** 'Gå til dato' in the Skema title. Loads the week through the normal path. */
    fun goToDate(date: LocalDate) {
        PostHog.capture(
            event = "schedule_goto_date",
            properties = mapOf("days_from_today" to java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), date)),
        )
        selectDate(date)
    }

    /** Tap on 'Næste skoledag: …'. */
    fun openNextSchoolDay(date: LocalDate) {
        PostHog.capture(event = "schedule_next_school_day_tapped")
        selectDate(date)
    }

    /** ‹ Forrige / Næste › in the lesson sheet: swap the lesson in place. */
    fun openHoldNeighbour(event: ScheduleEvent, direction: String) {
        PostHog.capture(event = "lesson_hold_neighbour_opened", properties = mapOf("direction" to direction))
        selectEvent(event)
    }

    /**
     * Loads the week holding [date] for a look-ahead: read-only (a plain schedule GET, cache
     * first), low priority so it waits behind anything the student is looking at, and gated:
     * nothing while the primary week is still loading, nothing for a week already in memory,
     * in flight, or failed. Callers only ask for days inside their bounded window
     * ([dk.betterlectio.android.feature.schedule.ScheduleQuickWins.LOOK_AHEAD_DAYS]).
     */
    fun lookAhead(date: LocalDate) {
        val y = LectioDateUtils.isoWeekYear(date)
        val w = LectioDateUtils.isoWeek(date)
        val key = weekKey(y, w)
        val monday = LectioDateUtils.weekStart(y, w)
        val s = _state.value
        if (s.loading || session.currentStudent == null) return
        if (monday in s.lookAheadFailedWeeks || weekCache.containsKey(key)) return
        if (!loadingWeeks.add(key)) return
        viewModelScope.launch {
            when (val res = repository.loadWeek(y, w, forceRefresh = false, priority = FetchPriority.Opportunistic)) {
                is AppResult.Success -> {
                    weekCache[key] = res.data
                    mergeWeekIntoState(res.data, setAsPrimary = false)
                    wearPublisher.publishWeeks(weekCache.values)
                }
                is AppResult.Failure -> _state.update {
                    it.copy(lookAheadFailedWeeks = it.lookAheadFailedWeeks + monday)
                }
            }
            loadingWeeks.remove(key)
            if (pendingNetworkRefresh.remove(key)) ensureWeekLoaded(date, force = true)
        }
    }

    private fun ensureWeekLoaded(
        date: LocalDate,
        force: Boolean,
        setAsPrimary: Boolean = false,
    ) {
        val y = LectioDateUtils.isoWeekYear(date)
        val w = LectioDateUtils.isoWeek(date)
        val key = weekKey(y, w)

        if (!force && weekCache.containsKey(key)) {
            if (setAsPrimary) {
                weekCache[key]?.let { week ->
                    mergeWeekIntoState(week, setAsPrimary = true)
                    publishLiveAndWidget(week)
                }
            }
            return
        }
        if (!loadingWeeks.add(key)) {
            if (force) pendingNetworkRefresh.add(key)
            return
        }

        viewModelScope.launch {
            val analyticsStartedAt = SystemClock.elapsedRealtime()
            if (setAsPrimary) {
                _state.update { it.copy(loading = true, error = null) }
            }
            when (val res = repository.loadWeek(y, w, force)) {
                is AppResult.Success -> {
                    AppAnalytics.captureLoad("schedule", "success", analyticsStartedAt)
                    weekCache[key] = res.data
                    mergeWeekIntoState(res.data, setAsPrimary = setAsPrimary)
                    wearPublisher.publishWeeks(weekCache.values)
                    if (setAsPrimary) {
                        publishLiveAndWidget(res.data)
                        maybePromptReferral()
                    }
                }
                is AppResult.Failure -> {
                    AppAnalytics.captureLoad(
                        "schedule",
                        "failure",
                        analyticsStartedAt,
                        mapOf("failure_code" to res.error.code),
                    )
                    if (res.error is AppError.Unauthorized || res.error is AppError.SessionExpired) {
                        wearPublisher.publishStatus(WearSyncStatus.AUTH_REQUIRED)
                    }
                    if (setAsPrimary) {
                        reviewPromptCoordinator.reportRecentError()
                    }
                    if (setAsPrimary && _state.value.week == null) {
                        _state.update { it.copy(loading = false, error = res.error) }
                    } else if (setAsPrimary) {
                        _state.update { it.copy(loading = false) }
                    }
                }
            }
            loadingWeeks.remove(key)
            if (pendingNetworkRefresh.remove(key)) {
                ensureWeekLoaded(date, force = true, setAsPrimary = setAsPrimary)
            }
        }
    }

    private fun mergeWeekIntoState(week: ScheduleWeek, setAsPrimary: Boolean) {
        _state.update { s ->
            val map = s.eventsByDate.toMutableMap()
            val empty = s.knownEmptyDays.toMutableSet()
            val eventsByDate = week.days.associate { it.date to it.events }

            // Always materialise Mon–Sun for the ISO week. Lectio often omits empty
            // weekend columns, which used to leave Sat/Sun "unknown" and tinted busy.
            val weekStart = LectioDateUtils.weekStart(week.year, week.week)
            val fullDays = (0 until 7).map { offset ->
                val date = weekStart.plusDays(offset.toLong())
                val events = eventsByDate[date].orEmpty()
                map[date] = events
                if (events.isEmpty()) empty.add(date) else empty.remove(date)
                week.days.find { it.date == date }
                    ?: ScheduleDay(date = date, events = events)
            }

            val normalizedWeek = week.copy(days = fullDays)
            val selected = s.selectedDate
            val primary = if (setAsPrimary) {
                normalizedWeek
            } else if (
                s.week == null ||
                (LectioDateUtils.isoWeekYear(selected) == week.year &&
                    LectioDateUtils.isoWeek(selected) == week.week)
            ) {
                normalizedWeek
            } else {
                s.week
            }
            s.copy(
                loading = if (setAsPrimary) false else s.loading,
                week = primary,
                eventsByDate = map,
                knownEmptyDays = empty,
                error = if (setAsPrimary) null else s.error,
            )
        }
    }

    private fun publishLiveAndWidget(week: ScheduleWeek) {
        val today = LocalDate.now()
        val todayEvents = week.days.find { it.date == today }?.events.orEmpty()
        val now = LocalDateTime.now()
        liveLessonNotifier.update(todayEvents, now)
        liveLessonScheduler.scheduleBoundaries(todayEvents, now)
        val zone = java.time.ZoneId.systemDefault()
        ScheduleWidgetSnapshot.write(
            appContext,
            WidgetSnapshot(
                date = today.toString(),
                dayLabel = ScheduleWidgetSnapshot.defaultDayLabel(today),
                lessons = todayEvents.map { e ->
                    val range = e.timeLabel(appContext)
                    val startLabel = when {
                        e.isAllDay -> appContext.getString(R.string.event_all_day)
                        else -> ScheduleWidgetProjector.startLabelFromEpoch(
                            ScheduleWidgetSnapshot.epochMilli(e.start, zone),
                            zone,
                        ) ?: range.take(5)
                    }
                    WidgetLesson(
                        id = e.id,
                        title = displayTitle(e),
                        startLabel = startLabel,
                        timeRange = range,
                        room = e.room,
                        status = e.status.name,
                        accentArgb = accentArgbFor(e),
                        startEpochMilli = ScheduleWidgetSnapshot.epochMilli(e.start, zone),
                        endEpochMilli = ScheduleWidgetSnapshot.epochMilli(e.end, zone),
                        isAllDay = e.isAllDay,
                    )
                },
            ),
        )
    }

    fun selectEvent(event: ScheduleEvent?) {
        if (event == null) {
            detailJob?.cancel()
            _state.update {
                it.copy(
                    selectedEvent = null,
                    lessonDetail = null,
                    detailLoading = false,
                    lessonDetailError = null,
                    deleteConfirm = null,
                    deleteError = null,
                )
            }
            return
        }
        PostHog.capture(
            event = "lesson_detail_viewed",
            properties = mapOf(
                "lesson_title" to event.title,
                "lesson_team" to event.team,
                "lesson_status" to event.status.name,
            ),
        )
        _state.update {
            it.copy(selectedEvent = event, deleteError = null, deleteConfirm = null)
        }
        loadLessonDetail(event)
    }

    /** [Prøv igen] in the lesson sheet. */
    fun retryLessonDetail() {
        val event = _state.value.selectedEvent ?: return
        loadLessonDetail(event)
    }

    private var detailJob: kotlinx.coroutines.Job? = null

    private fun loadLessonDetail(event: ScheduleEvent) {
        detailJob?.cancel()
        _state.update { it.copy(detailLoading = true, lessonDetail = null, lessonDetailError = null) }
        detailJob = viewModelScope.launch {
            val res = if (debugFailLessonDetail()) {
                AppResult.Failure(AppError.Offline)
            } else {
                repository.loadLessonDetail(event)
            }
            if (_state.value.selectedEvent?.id != event.id) return@launch
            when (res) {
                is AppResult.Success -> _state.update {
                    it.copy(detailLoading = false, lessonDetail = res.data, lessonDetailError = null)
                }
                // Keep the failure visible; the brick's own note/homework still show below it.
                is AppResult.Failure -> _state.update {
                    it.copy(
                        detailLoading = false,
                        lessonDetail = LessonDetailFallback.fromEvent(event),
                        lessonDetailError = res.error,
                    )
                }
            }
        }
    }

    /**
     * Debug builds in demo mode only: `bl_debug.xml` → `fail_lesson_detail=true` makes the
     * lesson sheet show its error state, so it can be checked on an emulator without Lectio.
     */
    private fun debugFailLessonDetail(): Boolean {
        if (!BuildConfig.DEBUG || session.currentStudent?.isDemo != true) return false
        return appContext.getSharedPreferences("bl_debug", Context.MODE_PRIVATE)
            .getBoolean("fail_lesson_detail", false)
    }

    /**
     * Lectio's own page for [event], for [Åbn i Lectio]. Opened in the system browser
     * (plain ACTION_VIEW), never with the app's cookies. Null in demo mode.
     */
    fun lessonLectioUrl(event: ScheduleEvent): String? {
        val student = session.currentStudent ?: return null
        // Demo has no real Lectio page; only the debug error-state switch shows the button.
        if (student.isDemo) {
            return if (debugFailLessonDetail()) LectioUrls.buildUrl(student.gymId, "forside.aspx").toString() else null
        }
        val path = PrivateEventIds.updatePath(event.id)
            ?.takeIf { PrivateEventIds.isPrivateEvent(event) }
            ?: run {
                val absId = event.id.removePrefix("ABS").removePrefix("PRV")
                if (absId.isBlank() || !absId.all { it.isDigit() }) return null
                "aktivitet/aktivitetforside2.aspx?absid=$absId&elevid=${student.studentId}"
            }
        return LectioUrls.buildUrl(student.gymId, path).toString()
    }

    private val privateActions = PrivateEventActions(repository)

    /**
     * True while a save postback is running, even after the sheet was closed. Lectio writes
     * share one in-flight slot ([PrivateEventActions]), so no new form may open meanwhile.
     */
    private var saveInFlight = false

    /** A new form can't open while a save or delete is still talking to Lectio. */
    private fun privateWriteBusy(): Boolean = saveInFlight || _state.value.deleting

    fun openPrivateEventSheet() {
        if (privateWriteBusy()) return
        _state.update { it.copy(privateForm = PrivateEventForm.newForm(it.selectedDate)) }
    }

    fun openEditPrivateEvent(event: ScheduleEvent) {
        if (privateWriteBusy()) return
        _state.update { it.copy(privateForm = PrivateEventForm.editForm(event)) }
    }

    /**
     * The sheet blocks swipe/scrim dismissal while saving, but if it is closed anyway (e.g. a
     * system back gesture) the form is dropped for real, so it never lingers hidden. The save
     * keeps running and its outcome then arrives as a snackbar on Skema instead.
     */
    fun closePrivateEventSheet() {
        _state.update { it.copy(privateForm = null) }
    }

    private fun updateForm(transform: (PrivateEventFormState) -> PrivateEventFormState) {
        _state.update { s -> s.privateForm?.let { s.copy(privateForm = transform(it)) } ?: s }
    }

    fun setPrivateTitle(value: String) = updateForm { it.copy(title = value, error = null) }
    fun setPrivateNote(value: String) = updateForm { it.copy(note = value) }
    fun setPrivateStartDate(date: LocalDate) = updateForm { PrivateEventForm.withStartDate(it, date) }
    fun setPrivateStartTime(time: LocalTime) = updateForm { PrivateEventForm.withStartTime(it, time) }
    fun setPrivateEndDate(date: LocalDate) = updateForm { PrivateEventForm.withEndDate(it, date) }
    fun setPrivateEndTime(time: LocalTime) = updateForm { PrivateEventForm.withEndTime(it, time) }

    fun savePrivateEvent() {
        val form = _state.value.privateForm ?: return
        if (form.saving) return
        PrivateEventForm.validate(form)?.let { message ->
            updateForm { it.copy(error = message) }
            return
        }
        if (privateWriteBusy()) {
            updateForm { it.copy(saving = false, error = UiText.Res(R.string.private_event_busy)) }
            return
        }
        saveInFlight = true
        updateForm { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            val outcome = try {
                privateActions.save(form)
            } finally {
                saveInFlight = false
            }
            when (outcome) {
                is PrivateEventActions.SaveOutcome.Saved -> {
                    PostHog.capture(
                        event = if (outcome.isEdit) "private_event_updated" else "private_event_created",
                    )
                    _state.update {
                        it.copy(
                            privateForm = null,
                            selectedEvent = null,
                            lessonDetail = null,
                            snackbar = UiText.Res(
                                if (outcome.isEdit) R.string.private_event_snack_updated
                                else R.string.private_event_snack_created,
                            ),
                        )
                    }
                    if (!outcome.isEdit) {
                        reviewPromptCoordinator.maybePrompt(ReviewTrigger.PrivateEventCreated)
                    }
                    // Invalidate cache for the week and reload
                    weekCache.clear()
                    refresh(force = true)
                }
                is PrivateEventActions.SaveOutcome.Unconfirmed -> showSaveUnconfirmed()
                is PrivateEventActions.SaveOutcome.Failed -> showSaveFailure(outcome.message)
                is PrivateEventActions.SaveOutcome.Invalid -> showSaveFailure(outcome.message)
                // Another write (a delete) holds the slot: unlock the button and say so,
                // otherwise 'Gemmer…' would spin forever.
                PrivateEventActions.SaveOutcome.Busy ->
                    showSaveFailure(UiText.Res(R.string.private_event_busy))
            }
        }
    }

    /**
     * A failed save goes back into the open form. If the student already closed the sheet,
     * the failure must not vanish: it becomes a snackbar on Skema.
     */
    private fun showSaveFailure(message: UiText) {
        _state.update { s ->
            val open = s.privateForm
            if (open != null) {
                s.copy(privateForm = open.copy(saving = false, error = message))
            } else {
                s.copy(snackbar = UiText.Res(R.string.private_event_snack_save_failed))
            }
        }
    }

    /**
     * The save may already be in Lectio. Re-sending would risk a duplicate appointment, so the
     * form closes (no 'Gem' to tap again), a snackbar says to check Skema first, and the week
     * reloads so the appointment shows up if it landed.
     */
    private fun showSaveUnconfirmed() {
        PostHog.capture(event = "private_event_save_unconfirmed")
        _state.update {
            it.copy(
                privateForm = null,
                selectedEvent = null,
                lessonDetail = null,
                snackbar = UiText.Res(R.string.private_event_snack_maybe_saved),
                snackbarLong = true,
            )
        }
        weekCache.clear()
        refresh(force = true)
    }

    fun canEditPrivateEvent(event: ScheduleEvent): Boolean = canDeleteEvent(event)

    fun canDeleteEvent(event: ScheduleEvent): Boolean =
        PrivateEventIds.isPrivateEvent(event) ||
            repository.localPrivate.contains(event.id)

    /** First tap on 'Slet': ask 'Slet aftalen?'. */
    fun requestDeletePrivateEvent(event: ScheduleEvent) {
        _state.update { it.copy(deleteConfirm = event, deleteError = null) }
    }

    fun cancelDeletePrivateEvent() {
        _state.update { it.copy(deleteConfirm = null) }
    }

    fun confirmDeletePrivateEvent() {
        val event = _state.value.deleteConfirm ?: return
        if (_state.value.deleting) return
        if (saveInFlight) {
            _state.update {
                it.copy(deleteConfirm = null, deleteError = UiText.Res(R.string.private_event_busy))
            }
            return
        }
        _state.update { it.copy(deleteConfirm = null, deleting = true, deleteError = null) }
        viewModelScope.launch {
            when (val outcome = privateActions.delete(event)) {
                PrivateEventActions.DeleteOutcome.Deleted -> {
                    PostHog.capture(event = "private_event_deleted")
                    _state.update {
                        it.copy(
                            deleting = false,
                            selectedEvent = null,
                            lessonDetail = null,
                            snackbar = UiText.Res(R.string.private_event_snack_deleted),
                        )
                    }
                    weekCache.clear()
                    refresh(force = true)
                }
                is PrivateEventActions.DeleteOutcome.Failed -> _state.update {
                    it.copy(deleting = false, deleteError = outcome.message)
                }
                PrivateEventActions.DeleteOutcome.Busy -> _state.update { it.copy(deleting = false) }
            }
        }
    }

    fun consumeSnackbar() {
        _state.update { it.copy(snackbar = null, snackbarLong = false) }
    }

    private fun maybePromptReferral() {
        if (referralNudgeScheduled) return
        referralNudgeScheduled = true
        val student = session.currentStudent ?: return
        viewModelScope.launch {
            referralCoordinator.maybeShowNudge(student)
            if (!referralCoordinator.nudgeVisible.value) {
                reviewPromptCoordinator.maybePrompt(ReviewTrigger.ScheduleLoaded)
            }
        }
    }

    fun dismissReferralNudge() {
        session.currentStudent?.let { referralCoordinator.dismissNudge(it.studentId) }
    }

    fun referralShareUrl(): String? {
        val student = session.currentStudent ?: return null
        if (student.isDemo) return null
        return buildReferralUrl(student.studentId)
    }

    fun onReferralNudgeShared() {
        PostHog.capture(
            event = AppAnalytics.Event.REFERRAL_SHARED,
            properties = mapOf("method" to "nudge_sheet", "platform" to "android"),
        )
        session.currentStudent?.let { referralCoordinator.dismissNudge(it.studentId, trackDismissal = false) }
    }

    fun referralNudgeRemaining(): Int {
        val conversions = referralCoordinator.cachedStats.value?.conversions ?: 0
        return referralUnlockProgress(conversions).remaining
    }

    fun consumeReferralCelebration() = referralCoordinator.consumeCelebration()
}
