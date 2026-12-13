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
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.assignments.AssignmentItem
import dk.betterlectio.android.feature.assignments.AssignmentRepository
import dk.betterlectio.android.feature.homework.HomeworkRepository
import dk.betterlectio.android.feature.live.LiveLessonNotifier
import dk.betterlectio.android.feature.live.LiveLessonScheduler
import dk.betterlectio.android.feature.messages.MessageFolder
import dk.betterlectio.android.feature.messages.MessageRepository
import dk.betterlectio.android.feature.schedule.EventStatus
import dk.betterlectio.android.feature.schedule.ScheduleRepository
import dk.betterlectio.android.feature.schedule.statusLabel
import dk.betterlectio.android.feature.schedule.timeLabel
import dk.betterlectio.android.feature.settings.SettingsStore
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import java.util.Locale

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
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        val canPostNotifications = NotificationManagerCompat.from(applicationContext)
            .areNotificationsEnabled()
        val settings = deps.settingsStore()
        val prefs = applicationContext.getSharedPreferences("notif_snapshots", Context.MODE_PRIVATE)
        SnapshotCategory.entries.forEach { category ->
            val enabled = when (category) {
                SnapshotCategory.EVENTS -> settings.notifEvents.value
                SnapshotCategory.MESSAGES -> settings.notifMessages.value
                SnapshotCategory.ASSIGNMENTS -> settings.notifAssignments.value
            }
            if (!enabled) prefs.edit { putBoolean(categoryEnabledKey(student.studentId, category), false) }
        }
        val ctx = applicationContext
        val scheduleResult = deps.scheduleRepository().loadWeek(forceRefresh = true)
        if (scheduleResult is AppResult.Success) {
            val todayEvents = scheduleResult.data.days
                .find { it.date == LocalDate.now() }
                ?.events
                .orEmpty()
            val now = LocalDateTime.now()
            deps.liveLessonNotifier().update(todayEvents, now)
            deps.liveLessonScheduler().scheduleBoundaries(todayEvents, now)
        }

        when (val week = scheduleResult) {
            is AppResult.Success -> {
                val allEvents = week.data.days.flatMap { it.events }
                val changed = allEvents.filter { it.status != EventStatus.NORMAL }
                val snapshotKey = snapshotKey(student.studentId, SnapshotCategory.EVENTS)
                val keys = allEvents.map {
                    NotificationSnapshotDiff.eventKey(it.id, it.status.name)
                }.toSet()
                val fresh = NotificationSnapshotDiff.freshIds(
                    previous = prefs.getStringSet(snapshotKey, emptySet())?.toSet().orEmpty(),
                    current = keys,
                    initialized = prefs.contains(snapshotKey) &&
                        prefs.getBoolean(categoryEnabledKey(student.studentId, SnapshotCategory.EVENTS), true),
                )
                if (settings.notifEvents.value && canPostNotifications) {
                    changed.filter { NotificationSnapshotDiff.eventKey(it.id, it.status.name) in fresh }
                        .take(5)
                        .forEach { ev ->
                            val status = ev.statusLabel(ctx)?.lowercase(Locale.getDefault())
                                ?: ctx.getString(R.string.notif_module_changed_fallback)
                            val title = ctx.getString(R.string.notif_module_status, status)
                            // The date matters: changes cover the whole week (aaab5b10).
                            val dayLabel = NotificationText.eventDayLabel(
                                date = ev.date,
                                today = LocalDate.now(),
                                locale = Locale.getDefault(),
                                todayWord = ctx.getString(R.string.notif_day_today),
                                tomorrowWord = ctx.getString(R.string.notif_day_tomorrow),
                            )
                            val body = ctx.getString(
                                R.string.notif_event_line,
                                ev.title,
                                dayLabel,
                                ev.timeLabel(ctx),
                            )
                            val notificationIdentity = "event:${ev.id}"
                            nm.notify(
                                NotificationSnapshotDiff.notificationId(notificationIdentity),
                                NotificationCompat.Builder(ctx, CHANNEL_ID)
                                    .setSmallIcon(R.drawable.ic_notification)
                                    .setColor(ContextCompat.getColor(ctx, R.color.brand_blue))
                                    .setContentTitle(title)
                                    .setContentText(body)
                                    .setContentIntent(
                                        openAppIntent(
                                            notificationIdentity,
                                            DESTINATION_SCHEDULE,
                                            scheduleDate = ev.date,
                                        ),
                                    )
                                    .setAutoCancel(true)
                                    .build(),
                            )
                            settings.appendNotificationHistory(
                                ctx.getString(R.string.notif_history_module, title, "${ev.title} · $dayLabel"),
                            )
                        }
                }
                prefs.edit {
                    putStringSet(snapshotKey, keys)
                    putBoolean(
                        categoryEnabledKey(student.studentId, SnapshotCategory.EVENTS),
                        settings.notifEvents.value,
                    )
                }
            }
            else -> Unit
        }

        if (settings.notifMessages.value) {
            when (val folder = deps.messageRepository().loadFolder(MessageFolder.UNREAD, forceRefresh = true)) {
                is AppResult.Success -> {
                    val snapshotKey = snapshotKey(student.studentId, SnapshotCategory.MESSAGES)
                    val keys = folder.data.map { NotificationSnapshotDiff.messageKey(it.id) }.toSet()
                    val fresh = NotificationSnapshotDiff.freshIds(
                        previous = prefs.getStringSet(snapshotKey, emptySet())?.toSet().orEmpty(),
                        current = keys,
                        initialized = prefs.contains(snapshotKey) &&
                            prefs.getBoolean(
                                categoryEnabledKey(student.studentId, SnapshotCategory.MESSAGES),
                                true,
                            ),
                    )
                    if (fresh.isNotEmpty() && canPostNotifications) {
                        // The notification poll refreshes Ulæst, but the Messages screen opens
                        // Nyeste. Warm that folder too so tapping into the app cannot show the
                        // still-fresh five-minute cache without the message we just announced.
                        deps.messageRepository().loadFolder(
                            MessageFolder.NEWEST,
                            forceRefresh = true,
                        )
                        val notificationKey = "messages:new"
                        nm.notify(
                            NotificationSnapshotDiff.notificationId(notificationKey),
                            NotificationCompat.Builder(ctx, CHANNEL_ID)
                                .setSmallIcon(R.drawable.ic_notification)
                                .setColor(ContextCompat.getColor(ctx, R.color.brand_blue))
                                .setContentTitle(ctx.getString(R.string.notif_new_messages_title))
                                .setContentText(
                                    ctx.getString(R.string.notif_new_messages_body, fresh.size),
                                )
                                .setContentIntent(openAppIntent(notificationKey, DESTINATION_MESSAGES))
                                .setAutoCancel(true)
                                .build(),
                        )
                        settings.appendNotificationHistory(
                            ctx.getString(R.string.notif_history_new_messages, fresh.size),
                        )
                    }
                    prefs.edit {
                        putStringSet(snapshotKey, keys)
                        putBoolean(categoryEnabledKey(student.studentId, SnapshotCategory.MESSAGES), true)
                    }
                }
                else -> Unit
            }
        }

        var freshAssignments: List<AssignmentItem>? = null
        if (settings.notifAssignments.value) {
            when (val a = deps.assignmentRepository().load(forceRefresh = true)) {
                is AppResult.Success -> {
                    freshAssignments = a.data
                    val snapshotKey = snapshotKey(student.studentId, SnapshotCategory.ASSIGNMENTS)
                    val keys = a.data.map {
                        NotificationSnapshotDiff.assignmentKey(it.id, it.status)
                    }.toSet()
                    val fresh = NotificationSnapshotDiff.freshIds(
                        previous = prefs.getStringSet(snapshotKey, emptySet())?.toSet().orEmpty(),
                        current = keys,
                        initialized = prefs.contains(snapshotKey) &&
                            prefs.getBoolean(
                                categoryEnabledKey(student.studentId, SnapshotCategory.ASSIGNMENTS),
                                true,
                            ),
                    )
                    if (canPostNotifications) a.data.filter {
                        NotificationSnapshotDiff.assignmentKey(it.id, it.status) in fresh
                    }.take(3).forEach { item ->
                        val notificationIdentity = "assignment:${item.id}"
                        nm.notify(
                            NotificationSnapshotDiff.notificationId(notificationIdentity),
                            NotificationCompat.Builder(ctx, CHANNEL_ID)
                                .setSmallIcon(R.drawable.ic_notification)
                                .setColor(ContextCompat.getColor(ctx, R.color.brand_blue))
                                .setContentTitle(ctx.getString(R.string.notif_assignment_title, item.title))
                                .setContentText(
                                    ctx.getString(R.string.notif_assignment_body, item.team, item.status),
                                )
                                .setContentIntent(
                                    openAppIntent(notificationIdentity, DESTINATION_ASSIGNMENTS),
                                )
                                .setAutoCancel(true)
                                .build(),
                        )
                        settings.appendNotificationHistory(
                            ctx.getString(R.string.notif_history_assignment, item.status, item.title),
                        )
                    }
                    prefs.edit {
                        putStringSet(snapshotKey, keys)
                        putBoolean(categoryEnabledKey(student.studentId, SnapshotCategory.ASSIGNMENTS), true)
                    }
                }
                else -> Unit
            }
        }

        if (settings.notifDeadlineReminders.value) {
            runDeadlineReminders(deps, student.studentId, freshAssignments, prefs, nm, canPostNotifications)
        }
        if (settings.notifHomeworkReminder.value) {
            runHomeworkReminder(deps, student.studentId, prefs, nm, canPostNotifications)
        }

        return Result.success()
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
                    val identity = "reminder:${r.item.id}"
                    nm.notify(
                        NotificationSnapshotDiff.notificationId(identity),
                        reminderBuilder(title, ctx.getString(R.string.notif_deadline_body, name(r), deadline(r)))
                            .setContentIntent(openAppIntent(identity, DESTINATION_ASSIGNMENTS))
                            .build(),
                    )
                    deps.settingsStore().appendNotificationHistory(
                        ctx.getString(R.string.notif_history_deadline, "$title · ${name(r)}"),
                    )
                }
            } else {
                val title = ctx.getString(R.string.notif_deadline_summary_title, pending.size)
                val identity = "reminders:deadlines"
                nm.notify(
                    NotificationSnapshotDiff.notificationId(identity),
                    reminderBuilder(title, pending.joinToString("\n") { "${name(it)} · ${deadline(it)}" })
                        .setContentIntent(openAppIntent(identity, DESTINATION_ASSIGNMENTS))
                        .build(),
                )
                deps.settingsStore().appendNotificationHistory(
                    ctx.getString(R.string.notif_history_deadline, title),
                )
            }
        }
        // Without notification permission nothing is marked fired, so a reminder still
        // shows if permission is granted before its window ends.
        val justFired = if (canPost) pending else emptyList()
        prefs.edit { putStringSet(firedKey, DeadlineReminders.retainedKeys(due, fired, justFired)) }
    }

    /** Evening digest of tomorrow's open homework; at most one Lectio GET per day. */
    private suspend fun runHomeworkReminder(
        deps: Deps,
        studentId: String,
        prefs: SharedPreferences,
        nm: NotificationManager,
        canPost: Boolean,
    ) {
        if (!canPost) return
        val ctx = applicationContext
        val lastKey = "reminders_v1_homework_$studentId"
        val lastFiredFor = NotificationDeepLink.decodeDate(prefs.getString(lastKey, null))
        val now = LocalDateTime.now()
        if (!HomeworkReminder.isDue(now, lastFiredFor)) return
        val items = when (val res = deps.homeworkRepository().load(forceRefresh = true)) {
            is AppResult.Success -> res.data
            is AppResult.Failure -> return
        }
        val digest = HomeworkReminder.digest(items, now, lastFiredFor) ?: return
        if (digest.items.isNotEmpty()) {
            ensureReminderChannel()
            val subjects = digest.items
                .map { it.team.ifBlank { it.activityTitle } }
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(", ")
            val title = ctx.getString(R.string.notif_homework_title, digest.items.size)
            val identity = "reminders:homework"
            nm.notify(
                NotificationSnapshotDiff.notificationId(identity),
                reminderBuilder(title, subjects)
                    .setContentIntent(openAppIntent(identity, DESTINATION_HOMEWORK))
                    .build(),
            )
            deps.settingsStore().appendNotificationHistory(
                ctx.getString(R.string.notif_history_homework, digest.items.size),
            )
        }
        prefs.edit { putString(lastKey, NotificationDeepLink.encodeDate(digest.date)) }
    }

    private fun reminderBuilder(title: String, body: String): NotificationCompat.Builder =
        NotificationCompat.Builder(applicationContext, REMINDER_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(applicationContext, R.color.brand_blue))
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)

    private fun openAppIntent(
        notificationKey: String,
        destination: String,
        scheduleDate: LocalDate? = null,
    ): PendingIntent = PendingIntent.getActivity(
        applicationContext,
        NotificationSnapshotDiff.notificationId(notificationKey),
        Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_DESTINATION, destination)
            scheduleDate?.let {
                putExtra(NotificationDeepLink.EXTRA_SCHEDULE_DATE, NotificationDeepLink.encodeDate(it))
            }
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
        const val DESTINATION_SCHEDULE = "schedule"
        const val DESTINATION_MESSAGES = "messages"
        const val DESTINATION_ASSIGNMENTS = "assignments"
        const val DESTINATION_HOMEWORK = "homework"
        const val REMINDER_CHANNEL_ID = "betterlectio_reminders"
        private const val MAX_INDIVIDUAL_REMINDERS = 2
        private const val WORK_NAME = "bl_notif_poll"

        private enum class SnapshotCategory(val key: String) {
            EVENTS("events"),
            MESSAGES("messages"),
            ASSIGNMENTS("assignments"),
        }

        private fun snapshotKey(studentId: String, category: SnapshotCategory): String =
            "snapshot_v2_${category.key}_$studentId"

        private fun categoryEnabledKey(studentId: String, category: SnapshotCategory): String =
            "snapshot_v2_${category.key}_enabled_$studentId"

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
