package dk.betterlectio.android.feature.notifications

import android.app.PendingIntent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dk.betterlectio.android.BuildConfig
import dk.betterlectio.android.MainActivity
import dk.betterlectio.android.R
import dk.betterlectio.android.core.cache.SimpleCache
import dk.betterlectio.android.core.lectio.session.AppForegroundState
import dk.betterlectio.android.core.lectio.session.BackgroundSessionPolicy
import dk.betterlectio.android.core.lectio.session.SessionActivityStore
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.absence.AbsenceRegistration
import dk.betterlectio.android.feature.absence.AbsenceRepository
import dk.betterlectio.android.feature.assignments.AssignmentItem
import dk.betterlectio.android.feature.assignments.AssignmentRepository
import dk.betterlectio.android.feature.grades.GradeRepository
import dk.betterlectio.android.feature.grades.GradesReport
import dk.betterlectio.android.feature.homework.HomeworkItem
import dk.betterlectio.android.feature.homework.HomeworkRepository
import dk.betterlectio.android.feature.live.LiveLessonNotifier
import dk.betterlectio.android.feature.live.LiveLessonScheduler
import dk.betterlectio.android.feature.messages.MessageFolder
import dk.betterlectio.android.feature.messages.MessageRepository
import dk.betterlectio.android.feature.schedule.ScheduleRepository
import dk.betterlectio.android.feature.schedule.EventStatus
import dk.betterlectio.android.feature.schedule.ScheduleWeek
import dk.betterlectio.android.feature.schedule.statusLabel
import dk.betterlectio.android.feature.schedule.timeLabel
import dk.betterlectio.android.feature.settings.SettingsStore
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import java.util.Locale
import timber.log.Timber

class NotificationDiffWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps {
        fun scheduleRepository(): ScheduleRepository
        fun messageRepository(): MessageRepository
        fun assignmentRepository(): AssignmentRepository
        fun homeworkRepository(): HomeworkRepository
        fun settingsStore(): SettingsStore
        fun sessionController(): SessionController
        fun liveLessonNotifier(): LiveLessonNotifier
        fun liveLessonScheduler(): LiveLessonScheduler
        fun simpleCache(): SimpleCache
        fun gradeRepository(): GradeRepository
        fun absenceRepository(): AbsenceRepository
        fun sessionActivityStore(): SessionActivityStore
        fun appForegroundState(): AppForegroundState
    }

    override suspend fun doWork(): Result {
        if (BuildConfig.ADMIN_BUILD) return Result.success()
        val deps = EntryPointAccessors.fromApplication(
            applicationContext,
            Deps::class.java,
        )
        val session = deps.sessionController()
        val student = session.currentStudent
        if (student == null || student.isDemo) return Result.success()

        ensureChannel()
        // Anything a repository wrote to the cache from here on was fetched by this run. A
        // repository that could not reach Lectio answers from its cache instead, and such an
        // answer must never be diffed (it is older than the snapshot it would be compared to).
        val runStartedAtMs = System.currentTimeMillis()
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        val canPostNotifications = NotificationManagerCompat.from(applicationContext)
            .areNotificationsEnabled()
        val settings = deps.settingsStore()
        val prefs = applicationContext.getSharedPreferences("notif_snapshots", Context.MODE_PRIVATE)
        val snapshots = SnapshotStore(prefs, student.studentId)
        snapshots.dropLegacyKeys()
        val cache = deps.simpleCache()
        fun freshHtml(cacheKey: String): String? = cache.getWithMeta(cacheKey)
            ?.takeIf { it.updatedAtMs >= runStartedAtMs - FRESH_TOLERANCE_MS }
            ?.value

        val thisWeek = ScheduleNotices.Week.of(LocalDate.now())
        val scheduleResult = deps.scheduleRepository().loadWeek(thisWeek.year, thisWeek.week, forceRefresh = true)
        if (scheduleResult is AppResult.Failure &&
            (scheduleResult.error is AppError.SessionExpired || scheduleResult.error is AppError.Unauthorized)
        ) {
            settings.recordNotificationPause(student.studentId)
        } else if (scheduleResult is AppResult.Success &&
            freshHtml("schedule_${student.studentId}_${thisWeek.year}_${thisWeek.week}") != null
        ) {
            settings.recordNotificationCheck(student.studentId)
        }
        if (scheduleResult is AppResult.Success) {
            val todayEvents = scheduleResult.data.days
                .find { it.date == LocalDate.now() }
                ?.events
                .orEmpty()
            val now = LocalDateTime.now()
            deps.liveLessonNotifier().update(todayEvents, now)
            deps.liveLessonScheduler().scheduleBoundaries(todayEvents, now)
        }

        if (!settings.notifEvents.value) {
            snapshots.retainScheduleWeeks(emptySet())
        } else {
            val nextWeek = thisWeek.next()
            snapshots.retainScheduleWeeks(setOf(thisWeek.snapshotKey, nextWeek.snapshotKey))
            val notices = mutableListOf<ScheduleNotices.Notice>()
            if (scheduleResult is AppResult.Success) {
                notices += diffScheduleWeek(thisWeek, scheduleResult.data, student.studentId, snapshots, ::freshHtml)
            }
            // Next week too, so Monday's lessons are known before Monday (see ScheduleNotices).
            val lastNextWeekCheck = snapshots.read(nextWeek.snapshotKey)?.takenAtMs
            if (ScheduleNotices.isNextWeekCheckDue(LocalDate.now(), System.currentTimeMillis(), lastNextWeekCheck)) {
                val nextResult = deps.scheduleRepository().loadWeek(nextWeek.year, nextWeek.week, forceRefresh = true)
                if (nextResult is AppResult.Success) {
                    notices += diffScheduleWeek(nextWeek, nextResult.data, student.studentId, snapshots, ::freshHtml)
                }
            }
            if (canPostNotifications) {
                notices.sortedWith(ScheduleNotices.order)
                    .take(MAX_EVENT_NOTIFICATIONS)
                    .forEach { postScheduleNotice(it, nm, settings, student.studentId) }
            }
        }

        if (!settings.notifMessages.value) {
            snapshots.clear(SnapshotCategory.MESSAGES)
        } else {
            val folder = deps.messageRepository().loadFolder(MessageFolder.UNREAD, forceRefresh = true)
            val fresh = freshHtml(MessageRepository.listCacheKey(student.studentId, MessageFolder.UNREAD.id))
            if (folder is AppResult.Success && fresh != null) {
                val scope = NotificationScope.MESSAGES_UNREAD
                val keys = folder.data.map { it.id }.filter { it.isNotBlank() }.toSet()
                val nowMs = System.currentTimeMillis()
                val added = NotificationSnapshotDiff.addedIds(
                    previous = snapshots.read(SnapshotCategory.MESSAGES),
                    current = keys,
                    scope = scope,
                    nowMs = nowMs,
                )
                if (added.isNotEmpty() && canPostNotifications) {
                    // The notification poll refreshes Ulæst, but the Messages screen opens
                    // Nyeste. Warm that folder too so tapping into the app cannot show the
                    // still-fresh five-minute cache without the message we just announced.
                    deps.messageRepository().loadFolder(
                        MessageFolder.NEWEST,
                        forceRefresh = true,
                    )
                    MessageNotices.copy(added, folder.data)?.let {
                        postMessageNotice(it, nm, settings, student.studentId)
                    }
                }
                snapshots.write(
                    SnapshotCategory.MESSAGES,
                    NotificationSnapshotDiff.Snapshot(keys.associateWith { "" }, nowMs, scope),
                )
            }
        }

        var confirmedAssignments: List<AssignmentItem>? = null
        if (!settings.notifAssignments.value) {
            snapshots.clear(SnapshotCategory.ASSIGNMENTS)
        } else {
            val a = deps.assignmentRepository().load(forceRefresh = true)
            val html = freshHtml("assignments_${student.studentId}")
            if (a is AppResult.Success && html != null) {
                confirmedAssignments = a.data
                when (val verdict = NotificationScope.assignments(html, LocalDate.now())) {
                    is NotificationScope.Verdict.Skip ->
                        Timber.i("Assignment notifications skipped: %s", verdict.reason)
                    is NotificationScope.Verdict.Compare -> {
                        val current = AssignmentNotices.states(a.data)
                        val nowMs = System.currentTimeMillis()
                        val transitions = NotificationSnapshotDiff.transitions(
                            previous = snapshots.read(SnapshotCategory.ASSIGNMENTS),
                            current = current,
                            scope = verdict.scope,
                            nowMs = nowMs,
                        )
                        if (canPostNotifications) {
                            AssignmentNotices.notices(transitions, a.data, LocalDateTime.now())
                                .take(MAX_ASSIGNMENT_NOTIFICATIONS)
                                .forEach { postAssignmentNotice(it, nm, settings, student.studentId) }
                        }
                        snapshots.write(
                            SnapshotCategory.ASSIGNMENTS,
                            NotificationSnapshotDiff.Snapshot(current, nowMs, verdict.scope),
                        )
                    }
                }
            }
        }

        if (settings.notifDeadlineReminders.value) {
            runDeadlineReminders(deps, student.studentId, confirmedAssignments, prefs, nm, canPostNotifications)
        }
        if (settings.notifHomeworkReminder.value) {
            runHomework(deps, student.studentId, snapshots, ::freshHtml, prefs, nm, canPostNotifications)
        } else {
            snapshots.clear(SnapshotCategory.HOMEWORK)
        }

        if (!settings.notifGrades.value) {
            snapshots.clear(SnapshotCategory.GRADES)
            prefs.edit { remove(slowReadKey(SnapshotCategory.GRADES, student.studentId)) }
        } else {
            runGrades(deps, student.studentId, snapshots, ::freshHtml, prefs, nm, canPostNotifications)
        }
        if (!settings.notifAbsence.value) {
            snapshots.clear(SnapshotCategory.ABSENCE)
            prefs.edit { remove(slowReadKey(SnapshotCategory.ABSENCE, student.studentId)) }
        } else {
            runAbsence(deps, student.studentId, snapshots, prefs, nm, canPostNotifications)
        }

        return Result.success()
    }

    /**
     * Karakterer and Fravær are read at most every [SlowReadGate.INTERVAL_MS], and only on a
     * session the background policy lets through without spending the rotation budget: a new
     * grade is never worth rotating the student's login for.
     */
    private fun slowReadAllowed(
        deps: Deps,
        category: SnapshotCategory,
        studentId: String,
        prefs: SharedPreferences,
    ): Boolean {
        val nowMs = System.currentTimeMillis()
        val key = slowReadKey(category, studentId)
        val last = prefs.getLong(key, 0L).takeIf { it > 0L }
        if (!SlowReadGate.isDue(last, nowMs)) return false
        val activity = deps.sessionActivityStore()
        val decision = BackgroundSessionPolicy.decide(
            isForeground = deps.appForegroundState().isForeground,
            lastVerifiedAtMs = activity.lastVerifiedAtMs(studentId),
            lastRotationAtMs = activity.lastAutologinRotationAtMs(studentId),
            lastBudgetAttemptAtMs = activity.lastBudgetAttemptAtMs(studentId),
            nowMs = nowMs,
        )
        if (decision != BackgroundSessionPolicy.Decision.Allow) return false
        prefs.edit { putLong(key, nowMs) }
        return true
    }

    private suspend fun runGrades(
        deps: Deps,
        studentId: String,
        snapshots: SnapshotStore,
        freshHtml: (String) -> String?,
        prefs: SharedPreferences,
        nm: NotificationManager,
        canPost: Boolean,
    ) {
        if (!slowReadAllowed(deps, SnapshotCategory.GRADES, studentId, prefs)) return
        val result = deps.gradeRepository().load(forceRefresh = true)
        // The repository answers from its cache when Lectio fails; that is not a fresh read.
        val report = (result as? AppResult.Success)?.data
            ?.takeIf { freshHtml("grades_$studentId") != null }
        val outcome = ItemDiff.diff(
            previous = snapshots.read(SnapshotCategory.GRADES)?.states,
            current = report?.let(GradeNotices::states),
            trustEmpty = true,
        )
        val nowMs = System.currentTimeMillis()
        when (outcome) {
            ItemDiff.Outcome.KeepBaseline -> Unit
            is ItemDiff.Outcome.Baseline -> snapshots.write(
                SnapshotCategory.GRADES,
                NotificationSnapshotDiff.Snapshot(outcome.states, nowMs, SLOW_SCOPE),
            )
            is ItemDiff.Outcome.Changes -> {
                if (canPost && report != null && outcome.all.isNotEmpty()) {
                    postGradeNotices(outcome, report, nm, deps.settingsStore(), studentId)
                }
                snapshots.write(
                    SnapshotCategory.GRADES,
                    NotificationSnapshotDiff.Snapshot(outcome.states, nowMs, SLOW_SCOPE),
                )
            }
        }
    }

    private suspend fun runAbsence(
        deps: Deps,
        studentId: String,
        snapshots: SnapshotStore,
        prefs: SharedPreferences,
        nm: NotificationManager,
        canPost: Boolean,
    ) {
        if (!slowReadAllowed(deps, SnapshotCategory.ABSENCE, studentId, prefs)) return
        // One read-only GET (fraværsårsager). The repository turns a failed read into an empty
        // list, so an empty answer is never trusted (see ItemDiff).
        val registrations = (deps.absenceRepository().loadRegistrations() as? AppResult.Success)?.data
        val outcome = ItemDiff.diff(
            previous = snapshots.read(SnapshotCategory.ABSENCE)?.states,
            current = registrations?.let(AbsenceNotices::states),
            trustEmpty = false,
        )
        val nowMs = System.currentTimeMillis()
        when (outcome) {
            ItemDiff.Outcome.KeepBaseline -> Unit
            is ItemDiff.Outcome.Baseline -> snapshots.write(
                SnapshotCategory.ABSENCE,
                NotificationSnapshotDiff.Snapshot(outcome.states, nowMs, SLOW_SCOPE),
            )
            is ItemDiff.Outcome.Changes -> {
                val fresh = registrations.orEmpty().filter { it.id in outcome.added }
                if (canPost && fresh.isNotEmpty()) {
                    postAbsenceNotices(fresh, nm, deps.settingsStore(), studentId)
                }
                snapshots.write(
                    SnapshotCategory.ABSENCE,
                    NotificationSnapshotDiff.Snapshot(outcome.states, nowMs, SLOW_SCOPE),
                )
            }
        }
    }

    /** One per grade, or one InboxStyle summary (opens the centre) when there are more than 3. */
    private fun postGradeNotices(
        changes: ItemDiff.Outcome.Changes,
        report: GradesReport,
        nm: NotificationManager,
        settings: SettingsStore,
        studentId: String,
    ) {
        val ctx = applicationContext
        val body = ctx.getString(R.string.notif_grade_body)
        val items = changes.all.map { key ->
            val subject = GradeNotices.subjectFor(key, report)
            val title = if (key in changes.added) {
                ctx.getString(R.string.notif_grade_title, subject)
            } else {
                ctx.getString(R.string.notif_grade_changed_title, subject)
            }
            key to title
        }
        when (val plan = NotificationBatch.plan(items)) {
            is NotificationBatch.Plan.Individual -> plan.items.forEach { (key, title) ->
                post(
                    nm = nm,
                    settings = settings,
                    studentId = studentId,
                    identity = "grade:$key",
                    kind = NotificationKind.GRADE,
                    title = title,
                    body = body,
                    target = NotificationTarget.Grades,
                    privateContent = true,
                )
            }
            is NotificationBatch.Plan.Summary -> {
                val entries = plan.items.map { (_, title) ->
                    NotificationEntry.create(studentId, NotificationKind.GRADE, title, body, NotificationTarget.Grades)
                }
                postSummary(
                    nm = nm,
                    settings = settings,
                    identity = "grades:summary",
                    title = ctx.resources.getQuantityString(
                        R.plurals.notif_grade_summary_title,
                        entries.size,
                        entries.size,
                    ),
                    entries = entries,
                    privateContent = true,
                )
            }
        }
    }

    private fun postAbsenceNotices(
        registrations: List<AbsenceRegistration>,
        nm: NotificationManager,
        settings: SettingsStore,
        studentId: String,
    ) {
        val ctx = applicationContext
        val locale = Locale.getDefault()
        val entries = registrations.map { reg ->
            val hold = reg.team.ifBlank { reg.activityTitle }
            val subject = settings.displayNameForSubject(hold, fallback = hold)
            val title = ctx.getString(R.string.notif_absence_title, AbsenceNotices.label(reg, subject, locale))
            val body = if (reg.missingCause) {
                ctx.getString(R.string.notif_absence_body_missing_cause)
            } else {
                ctx.getString(R.string.notif_absence_body)
            }
            reg to NotificationEntry.create(
                studentId,
                NotificationKind.ABSENCE,
                title,
                body,
                NotificationTarget.Absence(reg.id),
            )
        }
        when (val plan = NotificationBatch.plan(entries)) {
            is NotificationBatch.Plan.Individual -> plan.items.forEach { (reg, entry) ->
                post(nm, settings, "absence:${reg.id}", entry)
            }
            is NotificationBatch.Plan.Summary -> postSummary(
                nm = nm,
                settings = settings,
                identity = "absence:summary",
                title = ctx.resources.getQuantityString(
                    R.plurals.notif_absence_summary_title,
                    plan.items.size,
                    plan.items.size,
                ),
                entries = plan.items.map { it.second },
                privateContent = false,
            )
        }
    }

    /** "Ny besked fra Jens Jensen" / subject, or "3 nye beskeder" / "Seneste fra …: …". */
    private fun postMessageNotice(
        copy: MessageNotices.Copy,
        nm: NotificationManager,
        settings: SettingsStore,
        studentId: String,
    ) {
        val ctx = applicationContext
        val (title, body, target) = when (copy) {
            is MessageNotices.Copy.Single -> Triple(
                if (copy.sender.isNotBlank()) {
                    ctx.getString(R.string.notif_message_from, copy.sender)
                } else {
                    ctx.resources.getQuantityString(R.plurals.notif_new_messages_body, 1, 1)
                },
                copy.subject,
                NotificationTarget.Thread(copy.threadId),
            )
            is MessageNotices.Copy.Several -> Triple(
                ctx.resources.getQuantityString(R.plurals.notif_new_messages_body, copy.count, copy.count),
                if (copy.latestSender.isNotBlank()) {
                    ctx.getString(R.string.notif_messages_latest, copy.latestSender, copy.latestSubject)
                } else {
                    copy.latestSubject
                },
                NotificationTarget.Messages,
            )
        }
        post(
            nm = nm,
            settings = settings,
            studentId = studentId,
            identity = "messages:new",
            kind = NotificationKind.MESSAGE,
            title = title,
            body = body,
            target = target,
        )
    }

    private fun post(
        nm: NotificationManager,
        settings: SettingsStore,
        studentId: String,
        identity: String,
        kind: NotificationKind,
        title: String,
        body: String,
        target: NotificationTarget,
        channelId: String = CHANNEL_ID,
        privateContent: Boolean = false,
    ) = post(
        nm,
        settings,
        identity,
        NotificationEntry.create(studentId, kind, title, body, target),
        channelId,
        privateContent,
    )

    /** Posts [entry] as one notification (tap → its target) and records it in the centre. */
    private fun post(
        nm: NotificationManager,
        settings: SettingsStore,
        identity: String,
        entry: NotificationEntry,
        channelId: String = CHANNEL_ID,
        privateContent: Boolean = false,
    ) {
        val ctx = applicationContext
        val builder = NotificationCompat.Builder(ctx, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(ctx, R.color.brand_blue))
            .setContentTitle(entry.title)
            .setContentIntent(openAppIntent(identity, entry.target, entry.id))
            .setAutoCancel(true)
        if (entry.body.isNotBlank()) {
            builder.setContentText(entry.body).setStyle(NotificationCompat.BigTextStyle().bigText(entry.body))
        }
        if (privateContent) {
            // The lock screen shows the same text (never a grade); the full one only unlocked.
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(
                    NotificationCompat.Builder(ctx, channelId)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setColor(ContextCompat.getColor(ctx, R.color.brand_blue))
                        .setContentTitle(entry.title)
                        .setContentText(entry.body)
                        .build(),
                )
        }
        nm.notify(NotificationSnapshotDiff.notificationId(identity), builder.build())
        settings.appendNotification(entry)
    }

    /** One InboxStyle notification for several items; each item still gets its own row in the centre. */
    private fun postSummary(
        nm: NotificationManager,
        settings: SettingsStore,
        identity: String,
        title: String,
        entries: List<NotificationEntry>,
        privateContent: Boolean,
    ) {
        val ctx = applicationContext
        val style = NotificationCompat.InboxStyle().setBigContentTitle(title)
        entries.take(MAX_INBOX_LINES).forEach { style.addLine(it.title) }
        if (entries.size > MAX_INBOX_LINES) {
            style.setSummaryText(ctx.getString(R.string.notif_summary_more, entries.size - MAX_INBOX_LINES))
        }
        val firstLine = entries.firstOrNull()?.title.orEmpty()
        val builder = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(ctx, R.color.brand_blue))
            .setContentTitle(title)
            .setContentText(firstLine)
            .setStyle(style)
            .setNumber(entries.size)
            .setContentIntent(openAppIntent(identity, NotificationTarget.Centre, entryId = null))
            .setAutoCancel(true)
        if (privateContent) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(
                    NotificationCompat.Builder(ctx, CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setColor(ContextCompat.getColor(ctx, R.color.brand_blue))
                        .setContentTitle(title)
                        .build(),
                )
        }
        nm.notify(NotificationSnapshotDiff.notificationId(identity), builder.build())
        entries.reversed().forEach(settings::appendNotification)
    }

    /**
     * Compares one fetched week with its own snapshot and stores the new one. Returns what is
     * worth posting; nothing when the page came from the cache or shows another school year
     * or week (the snapshot is then left as it was).
     */
    private fun diffScheduleWeek(
        week: ScheduleNotices.Week,
        data: ScheduleWeek,
        studentId: String,
        snapshots: SnapshotStore,
        freshHtml: (String) -> String?,
    ): List<ScheduleNotices.Notice> {
        val html = freshHtml("schedule_${studentId}_${week.year}_${week.week}") ?: return emptyList()
        return when (val verdict = NotificationScope.schedule(html, week.year, week.week, LocalDate.now())) {
            is NotificationScope.Verdict.Skip -> {
                Timber.i("Schedule notifications skipped for %s: %s", week.snapshotKey, verdict.reason)
                emptyList()
            }
            is NotificationScope.Verdict.Compare -> {
                val allEvents = data.days.flatMap { it.events }
                val current = ScheduleNotices.states(allEvents)
                val nowMs = System.currentTimeMillis()
                val transitions = NotificationSnapshotDiff.transitions(
                    previous = snapshots.read(week.snapshotKey),
                    current = current,
                    scope = verdict.scope,
                    nowMs = nowMs,
                )
                snapshots.write(week.snapshotKey, NotificationSnapshotDiff.Snapshot(current, nowMs, verdict.scope))
                ScheduleNotices.notices(transitions, allEvents, LocalDateTime.now())
            }
        }
    }

    private fun postScheduleNotice(
        notice: ScheduleNotices.Notice,
        nm: NotificationManager,
        settings: SettingsStore,
        studentId: String,
    ) {
        val ctx = applicationContext
        val ev = notice.event
        val today = LocalDate.now()
        val locale = Locale.getDefault()
        // The date matters: changes cover the whole week (aaab5b10).
        val dayLabel = NotificationText.eventDayLabel(
            date = ev.date,
            today = today,
            locale = locale,
            todayWord = ctx.getString(R.string.notif_day_today),
            tomorrowWord = ctx.getString(R.string.notif_day_tomorrow),
        )
        val title: String
        val body: String
        val kind: NotificationKind
        when (notice) {
            is ScheduleNotices.Notice.StatusChanged -> {
                val status = ev.statusLabel(ctx)?.lowercase(locale)
                    ?: ctx.getString(R.string.notif_module_changed_fallback)
                title = ctx.getString(R.string.notif_module_status, status)
                body = ctx.getString(R.string.notif_event_line, ev.title, dayLabel, ev.timeLabel(ctx))
                kind = if (ev.status == EventStatus.CANCELLED) NotificationKind.CANCELLED else NotificationKind.CHANGED
            }
            is ScheduleNotices.Notice.BackOnSchedule -> {
                val lesson = NotificationText.lessonPhrase(
                    title = ev.title,
                    date = ev.date,
                    start = ev.start,
                    today = today,
                    locale = locale,
                    tomorrowWord = ctx.getString(R.string.notif_day_tomorrow),
                    timeWord = ctx.getString(R.string.notif_time_prefix),
                    isAllDay = ev.isAllDay,
                )
                title = ctx.getString(R.string.notif_back_on_schedule_title, lesson)
                body = ctx.getString(R.string.notif_back_on_schedule_body)
                kind = NotificationKind.REINSTATED
            }
        }
        // One identity per lesson: "tilbage på skemaet" replaces the earlier "aflyst".
        post(
            nm = nm,
            settings = settings,
            studentId = studentId,
            identity = "event:${ev.id}",
            kind = kind,
            title = title,
            body = body,
            target = NotificationTarget.Lesson(ev.date, ev.id.takeIf { it.isNotBlank() }),
        )
    }

    private fun postAssignmentNotice(
        item: AssignmentItem,
        nm: NotificationManager,
        settings: SettingsStore,
        studentId: String,
    ) {
        val ctx = applicationContext
        post(
            nm = nm,
            settings = settings,
            studentId = studentId,
            identity = "assignment:${item.id}",
            kind = NotificationKind.ASSIGNMENT,
            title = ctx.getString(R.string.notif_assignment_title, item.title),
            body = ctx.getString(R.string.notif_assignment_body, item.team, item.status),
            target = NotificationTarget.Assignment(item.id.takeIf { it.isNotBlank() }),
        )
    }

    /**
     * 24 h / 2 h deadline reminders (extension notifications v2 parity). Reads the cached
     * list first and only refetches OpgaverElev when a reminder is about to fire, so work
     * handed in since the last fetch is never reminded about and quiet runs cost nothing.
     */
    private suspend fun runDeadlineReminders(
        deps: Deps,
        studentId: String,
        freshList: List<AssignmentItem>?,
        prefs: SharedPreferences,
        nm: NotificationManager,
        canPost: Boolean,
    ) {
        val ctx = applicationContext
        val firedKey = "reminders_v1_deadline_$studentId"
        val fired = prefs.getStringSet(firedKey, emptySet())?.toSet().orEmpty()
        val now = LocalDateTime.now()
        var items = freshList ?: when (val cached = deps.assignmentRepository().load(forceRefresh = false)) {
            is AppResult.Success -> cached.data
            is AppResult.Failure -> return
        }
        if (freshList == null &&
            DeadlineReminders.unfired(DeadlineReminders.due(items, now), fired).isNotEmpty()
        ) {
            items = when (val fresh = deps.assignmentRepository().load(forceRefresh = true)) {
                is AppResult.Success -> fresh.data
                // Never remind from a list we could not confirm.
                is AppResult.Failure -> return
            }
        }
        val due = DeadlineReminders.due(items, now)
        val pending = DeadlineReminders.unfired(due, fired)
        if (pending.isNotEmpty() && canPost) {
            ensureReminderChannel()
            val locale = Locale.getDefault()
            fun name(r: DeadlineReminders.Reminder) =
                listOf(r.item.title, r.item.team).filter { it.isNotBlank() }.joinToString(" · ")
            fun deadline(r: DeadlineReminders.Reminder) =
                NotificationText.deadlineLabel(r.item.deadline!!, locale)
            if (pending.size <= MAX_INDIVIDUAL_REMINDERS) {
                pending.forEach { r ->
                    val hours = NotificationText.hoursLeft(r.item.deadline!!, now)
                    val title = if (hours <= 1) {
                        ctx.getString(R.string.notif_deadline_due_within_hour)
                    } else {
                        ctx.getString(R.string.notif_deadline_due_in_hours, hours)
                    }
                    post(
                        nm = nm,
                        settings = deps.settingsStore(),
                        studentId = studentId,
                        identity = "reminder:${r.item.id}",
                        kind = NotificationKind.DEADLINE,
                        title = title,
                        body = ctx.getString(R.string.notif_deadline_body, name(r), deadline(r)),
                        target = NotificationTarget.Assignment(r.item.id.takeIf { it.isNotBlank() }),
                        channelId = REMINDER_CHANNEL_ID,
                    )
                }
            } else {
                post(
                    nm = nm,
                    settings = deps.settingsStore(),
                    studentId = studentId,
                    identity = "reminders:deadlines",
                    kind = NotificationKind.DEADLINE,
                    title = ctx.getString(R.string.notif_deadline_summary_title, pending.size),
                    body = pending.joinToString("\n") { "${name(it)} · ${deadline(it)}" },
                    target = NotificationTarget.Assignment(),
                    channelId = REMINDER_CHANNEL_ID,
                )
            }
        }
        // Without notification permission nothing is marked fired, so a reminder still
        // shows if permission is granted before its window ends.
        val justFired = if (canPost) pending else emptyList()
        prefs.edit { putStringSet(firedKey, DeadlineReminders.retainedKeys(due, fired, justFired)) }
    }

    /**
     * Homework toggle: "Ny lektie til i morgen" during the day (at most one lektieoversigt GET
     * per [HomeworkNotices.MIN_INTERVAL_MINUTES], never at night) and the evening digest of
     * tomorrow's open homework (once per day). One fetch serves both.
     */
    private suspend fun runHomework(
        deps: Deps,
        studentId: String,
        snapshots: SnapshotStore,
        freshHtml: (String) -> String?,
        prefs: SharedPreferences,
        nm: NotificationManager,
        canPost: Boolean,
    ) {
        val now = LocalDateTime.now()
        val previous = snapshots.read(SnapshotCategory.HOMEWORK)
        val checkDue = HomeworkNotices.isCheckDue(now, System.currentTimeMillis(), previous?.takenAtMs)
        val lastKey = "reminders_v1_homework_$studentId"
        val lastFiredFor = NotificationDeepLink.decodeDate(prefs.getString(lastKey, null))
        val digestDue = canPost && HomeworkReminder.isDue(now, lastFiredFor)
        if (!checkDue && !digestDue) return

        val items = when (val res = deps.homeworkRepository().load(forceRefresh = true)) {
            is AppResult.Success -> res.data
            is AppResult.Failure -> return
        }

        val html = freshHtml("homework_$studentId")
        if (html != null && now.hour >= HomeworkNotices.START_HOUR && now.hour < HomeworkNotices.END_HOUR) {
            val today = now.toLocalDate()
            when (val verdict = NotificationScope.homework(html, today)) {
                is NotificationScope.Verdict.Skip -> Timber.i("Homework notifications skipped: %s", verdict.reason)
                is NotificationScope.Verdict.Compare -> {
                    val current = HomeworkNotices.states(items)
                    val nowMs = System.currentTimeMillis()
                    val added = NotificationSnapshotDiff.addedIds(previous, current.keys, verdict.scope, nowMs)
                    val fresh = HomeworkNotices.added(added, items, today)
                    if (fresh.isNotEmpty() && canPost) postHomeworkAdded(fresh, today, nm, deps.settingsStore(), studentId)
                    snapshots.write(
                        SnapshotCategory.HOMEWORK,
                        NotificationSnapshotDiff.Snapshot(current, nowMs, verdict.scope),
                    )
                }
            }
        }

        if (!digestDue) return
        val ctx = applicationContext
        val digest = HomeworkReminder.digest(items, now, lastFiredFor) ?: return
        if (digest.items.isNotEmpty()) {
            ensureReminderChannel()
            val subjects = digest.items
                .map { it.team.ifBlank { it.activityTitle } }
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(", ")
            post(
                nm = nm,
                settings = deps.settingsStore(),
                studentId = studentId,
                identity = "reminders:homework",
                kind = NotificationKind.HOMEWORK,
                title = ctx.getString(R.string.notif_homework_title, digest.items.size),
                body = subjects,
                target = NotificationTarget.Homework(date = digest.date),
                channelId = REMINDER_CHANNEL_ID,
            )
        }
        prefs.edit { putString(lastKey, NotificationDeepLink.encodeDate(digest.date)) }
    }

    /** "Ny lektie til i morgen: 2v Ma" / "Nye lektier til mandag: 2v Ma, 2v DA". */
    private fun postHomeworkAdded(
        items: List<HomeworkItem>,
        today: LocalDate,
        nm: NotificationManager,
        settings: SettingsStore,
        studentId: String,
    ) {
        val ctx = applicationContext
        val target = HomeworkNotices.nextSchoolDay(today)
        val dayWord = NotificationText.homeworkDayWord(
            target = target,
            today = today,
            locale = Locale.getDefault(),
            tomorrowWord = ctx.getString(R.string.notif_day_tomorrow),
        )
        val subjects = NotificationText.subjectList(items.map(HomeworkNotices::subject))
        val title = if (items.size == 1) {
            ctx.getString(R.string.notif_homework_added_one, dayWord, subjects)
        } else {
            ctx.getString(R.string.notif_homework_added_many, dayWord, subjects)
        }
        val body = if (items.size == 1) {
            HomeworkNotices.detail(items.first())
        } else {
            items.joinToString("\n") { item ->
                listOf(HomeworkNotices.subject(item), HomeworkNotices.detail(item))
                    .filter { it.isNotBlank() }
                    .joinToString(": ")
            }
        }
        post(
            nm = nm,
            settings = settings,
            studentId = studentId,
            identity = "homework:added:$target:" + items.joinToString(",") { it.id },
            kind = NotificationKind.HOMEWORK,
            title = title,
            body = body,
            target = NotificationTarget.Homework(
                id = items.singleOrNull()?.id?.takeIf { it.isNotBlank() },
                date = target,
            ),
        )
    }

    private fun openAppIntent(
        notificationKey: String,
        target: NotificationTarget,
        entryId: String?,
    ): PendingIntent = PendingIntent.getActivity(
        applicationContext,
        NotificationSnapshotDiff.notificationId(notificationKey),
        Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_TARGET, NotificationTarget.encode(target))
            NotificationRouting.destinationFor(target)?.let { putExtra(EXTRA_DESTINATION, it) }
            entryId?.let { putExtra(EXTRA_ENTRY_ID, it) }
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun ensureReminderChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            applicationContext.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(
                    REMINDER_CHANNEL_ID,
                    applicationContext.getString(R.string.reminder_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = applicationContext.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    applicationContext.getString(R.string.notif_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
    }

    companion object {
        const val CHANNEL_ID = "betterlectio"
        const val EXTRA_DESTINATION = "dk.betterlectio.android.notification.DESTINATION"

        /** [NotificationTarget.encode] of where the tap leads (next to [EXTRA_DESTINATION] for older builds' logic). */
        const val EXTRA_TARGET = "dk.betterlectio.android.notification.TARGET"

        /** The centre row this notification created; a tap marks it read. */
        const val EXTRA_ENTRY_ID = "dk.betterlectio.android.notification.ENTRY_ID"
        const val DESTINATION_SCHEDULE = "schedule"
        const val DESTINATION_MESSAGES = "messages"
        const val DESTINATION_ASSIGNMENTS = "assignments"
        const val DESTINATION_HOMEWORK = "homework"
        const val DESTINATION_MORE = "more"
        const val REMINDER_CHANNEL_ID = "betterlectio_reminders"
        private const val MAX_INDIVIDUAL_REMINDERS = 2
        private const val WORK_NAME = "bl_notif_poll"

        private const val MAX_EVENT_NOTIFICATIONS = 5
        private const val MAX_ASSIGNMENT_NOTIFICATIONS = 3
        private const val MAX_INBOX_LINES = 5

        /** Karakterer and Fravær have no list scope to compare; one fixed fingerprint. */
        private const val SLOW_SCOPE = "v1"

        /** File timestamps can be coarse; a cache write this close to the run start is ours. */
        private const val FRESH_TOLERANCE_MS = 2_000L

        /** Schedule snapshots are per week instead, see [ScheduleNotices.Week.snapshotKey]. */
        private enum class SnapshotCategory(val key: String) {
            MESSAGES("messages"),
            ASSIGNMENTS("assignments"),
            HOMEWORK("homework"),
            GRADES("grades"),
            ABSENCE("absence"),
        }

        /** When Karakterer / Fravær were last read for [studentId] (see [SlowReadGate]). */
        private fun slowReadKey(category: SnapshotCategory, studentId: String) =
            "slow_read_v1_${category.key}_$studentId"

        /**
         * Per-student snapshots in `notif_snapshots`. v3 adds the time and scope; the first run
         * after the update finds no v3 snapshot and re-baselines silently, so nobody gets a
         * burst from the upgrade itself.
         */
        private class SnapshotStore(
            private val prefs: SharedPreferences,
            private val studentId: String,
        ) {
            fun read(category: SnapshotCategory): NotificationSnapshotDiff.Snapshot? = read(category.key)

            fun write(category: SnapshotCategory, snapshot: NotificationSnapshotDiff.Snapshot) =
                write(category.key, snapshot)

            /** A switched-off category starts from a fresh baseline when switched on again. */
            fun clear(category: SnapshotCategory) = clear(category.key)

            fun read(key: String): NotificationSnapshotDiff.Snapshot? {
                val statesKey = statesKey(key)
                if (!prefs.contains(statesKey) || !prefs.contains(atKey(key))) return null
                return NotificationSnapshotDiff.Snapshot(
                    states = NotificationSnapshotDiff.decodeStates(
                        prefs.getStringSet(statesKey, emptySet()).orEmpty(),
                    ),
                    takenAtMs = prefs.getLong(atKey(key), 0L),
                    scope = prefs.getString(scopeKey(key), null).orEmpty(),
                )
            }

            fun write(key: String, snapshot: NotificationSnapshotDiff.Snapshot) {
                prefs.edit {
                    putStringSet(statesKey(key), NotificationSnapshotDiff.encodeStates(snapshot.states))
                    putLong(atKey(key), snapshot.takenAtMs)
                    putString(scopeKey(key), snapshot.scope)
                }
            }

            fun clear(key: String) {
                if (!prefs.contains(statesKey(key)) && !prefs.contains(atKey(key))) return
                prefs.edit {
                    remove(statesKey(key))
                    remove(atKey(key))
                    remove(scopeKey(key))
                }
            }

            /**
             * Drops this student's schedule week snapshots other than [keep] (past weeks), and
             * the single-week "events" snapshot of earlier builds.
             */
            fun retainScheduleWeeks(keep: Set<String>) {
                val pattern = Regex(
                    "^snapshot_v3_(events_w\\d{4}-\\d{1,2})(?:_at|_scope)?_" + Regex.escape(studentId) + "$",
                )
                val stale = prefs.all.keys.mapNotNullTo(mutableSetOf()) { pref ->
                    pattern.find(pref)?.groupValues?.get(1)?.takeIf { it !in keep }
                }
                stale.forEach(::clear)
                clear(LEGACY_EVENTS_KEY)
            }

            /** v2 snapshots (id+status keys, no time or scope) are never read again. */
            fun dropLegacyKeys() {
                val legacy = prefs.all.keys.filter { it.startsWith("snapshot_v2_") }
                if (legacy.isNotEmpty()) prefs.edit { legacy.forEach(::remove) }
            }

            private fun statesKey(key: String) = "snapshot_v3_${key}_$studentId"
            private fun atKey(key: String) = "snapshot_v3_${key}_at_$studentId"
            private fun scopeKey(key: String) = "snapshot_v3_${key}_scope_$studentId"

            private companion object {
                const val LEGACY_EVENTS_KEY = "events"
            }
        }

        fun enqueue(context: Context) {
            if (BuildConfig.ADMIN_BUILD) return
            val req = PeriodicWorkRequestBuilder<NotificationDiffWorker>(15, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                req,
            )
        }
    }
}
