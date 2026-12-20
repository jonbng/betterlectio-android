package dk.betterlectio.android.ui.screens.notifications

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dk.betterlectio.android.feature.notifications.NotificationCheckStatus
import dk.betterlectio.android.feature.notifications.NotificationEntry
import dk.betterlectio.android.feature.notifications.PendingNotificationTarget
import dk.betterlectio.android.feature.settings.SettingsStore
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class NotificationCentreViewModel @Inject constructor(
    private val settings: SettingsStore,
    private val pendingTarget: PendingNotificationTarget,
) : ViewModel() {
    val entries: StateFlow<List<NotificationEntry>> = settings.notificationHistory
    val unreadCount: StateFlow<Int> = settings.unreadNotificationCount
    val status: StateFlow<NotificationCheckStatus> = settings.notificationCheckStatus
    val notifGrades: StateFlow<Boolean> = settings.notifGrades
    val notifAbsence: StateFlow<Boolean> = settings.notifAbsence

    init {
        settings.refreshNotificationStudent()
    }

    /** A tap on a row: mark it read and go where it points (the app shell routes it). */
    fun open(entry: NotificationEntry) {
        settings.markNotificationRead(entry.id)
        pendingTarget.offer(entry.target)
    }

    fun markAllRead() = settings.markAllNotificationsRead()

    fun clear() = settings.clearNotificationHistory()

    fun setNotifGrades(enabled: Boolean) = settings.setNotifGrades(enabled)

    fun setNotifAbsence(enabled: Boolean) = settings.setNotifAbsence(enabled)
}
