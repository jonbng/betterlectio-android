package dk.betterlectio.android.feature.calendarfeed

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dk.betterlectio.android.core.lectio.LectioClient
import dk.betterlectio.android.core.lectio.model.FetchPriority
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.core.util.LectioDateUtils
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import dk.betterlectio.android.feature.schedule.ScheduleParser
import dk.betterlectio.android.feature.supabase.ScheduleIdentity
import dk.betterlectio.android.feature.supabase.SupabaseScheduleService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** Non-secret per-student bookkeeping (feed on/off as last seen, sync timestamps). */
data class CalendarFeedLocalState(
    val enabled: Boolean = false,
    val statusCheckedAtMs: Long = 0L,
    val lastSyncAtMs: Long = 0L,
    val unavailableUntilMs: Long = 0L,
)

@Singleton
class CalendarFeedStateStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.applicationContext.getSharedPreferences("bl_calendar_feed", Context.MODE_PRIVATE)

    fun load(student: Student): CalendarFeedLocalState {
        val p = prefix(student)
        return CalendarFeedLocalState(
            enabled = prefs.getBoolean("${p}enabled", false),
            statusCheckedAtMs = prefs.getLong("${p}status_checked_at", 0L),
            lastSyncAtMs = prefs.getLong("${p}last_sync_at", 0L),
            unavailableUntilMs = prefs.getLong("${p}unavailable_until", 0L),
        )
    }

    fun update(student: Student, change: (CalendarFeedLocalState) -> CalendarFeedLocalState): CalendarFeedLocalState {
        synchronized(this) {
            val next = change(load(student))
            val p = prefix(student)
            prefs.edit()
                .putBoolean("${p}enabled", next.enabled)
                .putLong("${p}status_checked_at", next.statusCheckedAtMs)
                .putLong("${p}last_sync_at", next.lastSyncAtMs)
                .putLong("${p}unavailable_until", next.unavailableUntilMs)
                .apply()
            return next
        }
    }

    private fun prefix(student: Student) = "${student.gymId}_${student.studentId}_"
}

/**
 * While the calendar feed is enabled, keeps the next [WEEKS_AHEAD] weeks of the
 * student's own schedule in the backend (`sync_student_week`), which the feed reads.
 * The schedule screen already syncs the current and next week; this fills the rest.
 *
 * - At most every 3 hours, one week at a time at [FetchPriority.Opportunistic] through
 *   the serial Lectio limiter, so user-facing requests always go first.
 * - Runs in its own scope and is never cancelled once started.
 * - All weeks are fetched before anything is written so a school-year mismatch
 *   (another year selected in the Lectio session) can veto the whole run.
 */
@Singleton
class CalendarFeedWeekSync @Inject constructor(
    private val client: LectioClient,
    private val session: SessionController,
    private val feedService: SupabaseCalendarFeedService,
    private val scheduleService: SupabaseScheduleService,
    private val stateStore: CalendarFeedStateStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)

    /** Fire-and-forget. Cheap no-op unless the feed is enabled for the current student. */
    fun maybeSyncAhead(force: Boolean = false) {
        val student = session.currentStudent ?: return
        if (student.isDemo || !running.compareAndSet(false, true)) return
        scope.launch {
            try {
                run(student, force)
            } catch (e: Exception) {
                Timber.w(e, "Calendar feed week-ahead sync failed")
            } finally {
                running.set(false)
            }
        }
    }

    private suspend fun run(student: Student, force: Boolean) {
        var state = stateStore.load(student)
        val now = System.currentTimeMillis()
        if (state.unavailableUntilMs > now) return

        if (force || now - state.statusCheckedAtMs > STATUS_RECHECK_MS) {
            try {
                val status = feedService.status(student)
                state = stateStore.update(student) { it.copy(enabled = status.enabled, statusCheckedAtMs = now) }
            } catch (e: CalendarFeedException) {
                if (e.reason == CalendarFeedException.Reason.UNAVAILABLE) {
                    stateStore.update(student) {
                        it.copy(statusCheckedAtMs = now, unavailableUntilMs = now + UNAVAILABLE_BACKOFF_MS)
                    }
                }
                return
            }
        }
        if (!state.enabled) return
        if (!force && now - state.lastSyncAtMs < SYNC_INTERVAL_MS) return
        // Claim the slot first so a failing run doesn't retry on every schedule load.
        stateStore.update(student) { it.copy(lastSyncAtMs = now) }

        val weeks = mutableListOf<Pair<String, List<ScheduleEvent>>>()
        val today = LocalDate.now()
        for (offset in 1..WEEKS_AHEAD) {
            val date = today.plusWeeks(offset.toLong())
            val year = LectioDateUtils.isoWeekYear(date)
            val week = LectioDateUtils.isoWeek(date)
            val path = "SkemaNy.aspx?type=elev&elevid=${student.studentId}&week=${LectioDateUtils.lectioWeekParam(year, week)}"
            val html = when (val res = client.get(path, FetchPriority.Opportunistic)) {
                is AppResult.Success -> res.data.body
                is AppResult.Failure -> {
                    Timber.i("Calendar feed week-ahead fetch stopped: %s", res.error)
                    return
                }
            }
            if (SchoolYearGuard.status(html, today) is SchoolYearGuard.Status.Other) {
                // Paused while another school year is selected; retry sooner than usual.
                stateStore.update(student) { it.copy(lastSyncAtMs = now - SYNC_INTERVAL_MS + SCHOOL_YEAR_RETRY_MS) }
                Timber.i("Another school year is selected in Lectio; not syncing weeks ahead")
                return
            }
            // A page for some other week is skipped, never written as this week.
            if (!SchoolYearGuard.htmlShowsWeek(html, year, week)) continue
            val events = ScheduleParser.parseWeek(html, year, week).days.flatMap { it.events }
            weeks += ScheduleIdentity.weekKey(year, week) to events
        }
        for ((weekKey, events) in weeks) {
            scheduleService.syncWeek(student.studentId, weekKey, events)
        }
    }

    companion object {
        const val WEEKS_AHEAD = 3
        const val SYNC_INTERVAL_MS = 3L * 60 * 60 * 1000
        const val STATUS_RECHECK_MS = 24L * 60 * 60 * 1000
        const val UNAVAILABLE_BACKOFF_MS = 7L * 24 * 60 * 60 * 1000
        const val SCHOOL_YEAR_RETRY_MS = 30L * 60 * 1000
    }
}
