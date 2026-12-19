package dk.betterlectio.android.feature.notifications

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dk.betterlectio.android.R
import dk.betterlectio.android.feature.live.LiveLessonNotifier

/**
 * Whether Android lets the app post notifications at all, and the one thing that turns them
 * back on: the system permission dialog while Android still shows it, otherwise the app's
 * notification settings. Read-only towards the app's own notification preferences: a
 * blocked phone never flips a stored switch.
 */
object NotificationAccess {

    /** What "Slå til" does next. */
    enum class Action {
        /** Notifications already reach the student. */
        NONE,

        /** Android still shows its permission dialog. */
        REQUEST_PERMISSION,

        /** Only the phone's settings can turn them on (blocked, or Android 12 and older). */
        OPEN_SETTINGS,
    }

    /** What the settings screen shows: overall access plus channels switched off one by one. */
    data class State(
        val enabled: Boolean,
        val blockedChannels: Set<String> = emptySet(),
    ) {
        fun channelBlocked(channelId: String): Boolean = enabled && channelId in blockedChannels
    }

    /** Channels the app posts on, by settings switch. */
    const val CHANNEL_UPDATES = NotificationDiffWorker.CHANNEL_ID
    const val CHANNEL_REMINDERS = NotificationDiffWorker.REMINDER_CHANNEL_ID
    const val CHANNEL_LIVE_LESSON = LiveLessonNotifier.CHANNEL

    private val CHANNELS = listOf(CHANNEL_UPDATES, CHANNEL_REMINDERS, CHANNEL_LIVE_LESSON)

    /**
     * Pure decision behind [nextAction] and [canAskAgain].
     *
     * Android 13+ shows its dialog until the student has said no twice; after the first no it
     * offers a rationale ([shouldShowRationale]), after the second it answers "denied" at once.
     * Before the first system ask there is no rationale either, so [systemDenials] (answers
     * the app has seen from that dialog) tells "never asked" from "blocked". When that count
     * is stale (denied before this was tracked), the instant-answer check after the request
     * still lands the student in settings, so "Slå til" never does nothing.
     */
    fun decide(
        sdkInt: Int,
        enabled: Boolean,
        permissionGranted: Boolean,
        shouldShowRationale: Boolean,
        systemDenials: Int,
    ): Action = when {
        enabled -> Action.NONE
        sdkInt < NotificationPermissionPromptPolicy.MIN_SDK -> Action.OPEN_SETTINGS
        // Permission granted yet nothing gets through: switched off in the phone's settings.
        permissionGranted -> Action.OPEN_SETTINGS
        shouldShowRationale -> Action.REQUEST_PERMISSION
        systemDenials <= 0 -> Action.REQUEST_PERMISSION
        else -> Action.OPEN_SETTINGS
    }

    /** Notifications are allowed for the app as a whole (permission and app-level switch). */
    fun isEnabled(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** Current access, including channels the student switched off in the phone's settings. */
    fun state(context: Context): State {
        val enabled = isEnabled(context)
        if (!enabled) return State(enabled = false)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return State(enabled = true)
        // A channel that does not exist yet (nothing posted so far) is not blocked.
        val blocked = CHANNELS.filterTo(mutableSetOf()) { id ->
            nm.getNotificationChannel(id)?.importance == NotificationManager.IMPORTANCE_NONE
        }
        return State(enabled = true, blockedChannels = blocked)
    }

    fun permissionGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun shouldShowRationale(activity: Activity): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)

    fun nextAction(activity: Activity, systemDenials: Int): Action = decide(
        sdkInt = Build.VERSION.SDK_INT,
        enabled = isEnabled(activity),
        permissionGranted = permissionGranted(activity),
        shouldShowRationale = shouldShowRationale(activity),
        systemDenials = systemDenials,
    )

    /** Android 13+ still shows its permission dialog for this app. */
    fun canAskAgain(activity: Activity, systemDenials: Int): Boolean =
        nextAction(activity, systemDenials) == Action.REQUEST_PERMISSION

    /**
     * The app's notification settings, or one channel's page when [channelId] is given.
     * [appDetailsSettingsIntent] is the fallback for phones without these screens.
     */
    fun appNotificationSettingsIntent(context: Context, channelId: String? = null): Intent =
        if (channelId != null) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }

    fun appDetailsSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

    /**
     * Opens the notification settings (channel page, then app page, then app info) with a
     * short hint on top. Returns false when the phone has none of them.
     */
    fun openAppNotificationSettings(context: Context, channelId: String? = null): Boolean {
        val candidates = buildList {
            if (channelId != null) add(appNotificationSettingsIntent(context, channelId))
            add(appNotificationSettingsIntent(context))
            add(appDetailsSettingsIntent(context))
        }
        val newTask = context.findActivity() == null
        val opened = candidates.any { intent ->
            if (newTask) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                true
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }
        if (opened) {
            Toast.makeText(context, R.string.notif_permission_settings_hint, Toast.LENGTH_LONG).show()
        }
        return opened
    }

    fun Context.findActivity(): Activity? {
        var current: Context? = this
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }
}
