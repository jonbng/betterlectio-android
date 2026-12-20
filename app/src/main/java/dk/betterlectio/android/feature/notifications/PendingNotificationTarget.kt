package dk.betterlectio.android.feature.notifications

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One-shot hand-off from a notification tap (MainActivity) or a centre row to the app shell,
 * which routes it ([dk.betterlectio.android.ui.navigation.BetterLectioRoot]). Survives the
 * cold start where the shell is not composed yet.
 */
@Singleton
class PendingNotificationTarget @Inject constructor() {
    private val _pending = MutableStateFlow<NotificationTarget?>(null)
    val pending: StateFlow<NotificationTarget?> = _pending.asStateFlow()

    fun offer(target: NotificationTarget) {
        if (target == NotificationTarget.None) return
        _pending.value = target
    }

    fun consume(): NotificationTarget? {
        var taken: NotificationTarget? = null
        _pending.update { current ->
            taken = current
            null
        }
        return taken
    }
}

/**
 * The message thread a notification tap asked for. MessagesViewModel takes it once its list
 * has loaded and opens the thread, or stays on the list when the thread is not there.
 */
@Singleton
class PendingNotificationThread @Inject constructor() {
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun offer(threadId: String) {
        if (threadId.isNotBlank()) _pending.value = threadId
    }

    fun consume(): String? {
        var taken: String? = null
        _pending.update { current ->
            taken = current
            null
        }
        return taken
    }
}
