package dk.betterlectio.android.ui.whatsnew

import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.posthog.PostHog
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dk.betterlectio.android.BuildConfig
import dk.betterlectio.android.R
import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.feature.notifications.NotificationPermissionPromptPolicy
import dk.betterlectio.android.feature.notifications.NotificationPermissionPromptStore
import dk.betterlectio.android.feature.referral.ReferralCoordinator
import dk.betterlectio.android.feature.referral.ReferralStore
import dk.betterlectio.android.feature.review.ReviewPromptCoordinator
import dk.betterlectio.android.feature.review.ReviewPromptStore
import dk.betterlectio.android.feature.settings.SettingsStore
import dk.betterlectio.android.feature.whatsnew.AppVersion
import dk.betterlectio.android.feature.whatsnew.WhatsNewCatalog
import dk.betterlectio.android.feature.whatsnew.WhatsNewEntry
import dk.betterlectio.android.feature.whatsnew.WhatsNewPolicy
import dk.betterlectio.android.feature.whatsnew.WhatsNewStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/**
 * The two launch prompts this activity owns: "Nyt i BetterLectio" after an update and the
 * notification card. At most one per launch, a moment after the app has settled, and never
 * over onboarding, the extension invite, the rating or referral prompt, or a session card.
 */
@HiltViewModel
class LaunchPromptsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val whatsNewStore: WhatsNewStore,
    private val permissionStore: NotificationPermissionPromptStore,
    private val settingsStore: SettingsStore,
    private val reviewPromptStore: ReviewPromptStore,
    private val reviewPromptCoordinator: ReviewPromptCoordinator,
    private val referralStore: ReferralStore,
    private val referralCoordinator: ReferralCoordinator,
) : ViewModel() {

    sealed interface Prompt {
        data object None : Prompt
        data class WhatsNew(val unseen: List<WhatsNewEntry>, val all: List<WhatsNewEntry>) : Prompt
        data object NotificationCard : Prompt
    }

    private val _prompt = MutableStateFlow<Prompt>(Prompt.None)
    val prompt: StateFlow<Prompt> = _prompt.asStateFlow()

    private var started = false
    private var analyticsEnabled = false

    /**
     * Once per activity lifetime, when a student is signed in. [notificationsGranted] and
     * [otherUiShowing] come from the activity (permission state, session cards).
     */
    fun onAuthenticated(
        student: Student,
        notificationsGranted: () -> Boolean,
        otherUiShowing: () -> Boolean,
    ) {
        if (BuildConfig.ADMIN_BUILD || started) return
        started = true
        analyticsEnabled = !student.isDemo
        val launches = permissionStore.recordAuthenticatedLaunch()
        // Someone who goes through onboarding on this launch is new here (first login, or
        // the app's data was cleared): nothing is "new" to them yet.
        val onboardedBefore = settingsStore.onboardingCompleted.value
        viewModelScope.launch {
            val today = LocalDate.now()
            // One prompt a day: the day the sheet showed, rating and referral wait.
            if (whatsNewStore.lastShownOn() == today) blockOtherPrompts()
            settingsStore.onboardingCompleted.first { it }
            delay(SETTLE_MS)
            // Something already showing (a debug override) keeps the screen.
            if (_prompt.value != Prompt.None) return@launch

            val catalog = loadCatalog()
            val decision = WhatsNewPolicy.decide(
                installedVersion = BuildConfig.VERSION_NAME,
                lastSeenVersion = whatsNewStore.lastSeenVersion(),
                freshInstall = !onboardedBefore || isFreshInstall(),
                catalog = catalog,
                today = today,
                otherPromptShownOn = listOf(
                    reviewPromptStore.lastPromptAtMillis().toLocalDate(),
                    referralStore.lastNudgeShownAtMillis(student.studentId).toLocalDate(),
                ),
            )
            when (decision) {
                is WhatsNewPolicy.Decision.RecordSilently -> whatsNewStore.markSeen(decision.version)
                is WhatsNewPolicy.Decision.Show -> {
                    if (otherUiShowing() || otherPromptShowing()) return@launch
                    whatsNewStore.markShown(decision.version, today)
                    blockOtherPrompts()
                    _prompt.value = Prompt.WhatsNew(decision.entries, installedEntries(catalog))
                    capture("whats_new_shown", mapOf("version" to decision.version, "versions" to decision.entries.size))
                    return@launch
                }
                WhatsNewPolicy.Decision.Postpone -> return@launch
                WhatsNewPolicy.Decision.UpToDate -> Unit
            }

            val cardDue = NotificationPermissionPromptPolicy.shouldShow(
                sdkInt = Build.VERSION.SDK_INT,
                granted = notificationsGranted(),
                authenticatedLaunches = launches,
                snoozedUntilMs = permissionStore.snoozedUntilMs(),
                declines = permissionStore.declines(),
                nowMs = System.currentTimeMillis(),
            )
            // The card is about schedule changes: pointless if the student switched those off.
            if (cardDue && settingsStore.notifEvents.value && !otherUiShowing() && !otherPromptShowing()) {
                _prompt.value = Prompt.NotificationCard
                capture("notification_permission_card", mapOf("action" to "shown"))
            }
        }
    }

    fun onWhatsNewDismissed() {
        _prompt.value = Prompt.None
    }

    /** "Slå til": the activity shows the system prompt next. */
    fun onNotificationCardEnable() {
        _prompt.value = Prompt.None
        capture("notification_permission_card", mapOf("action" to "enable"))
    }

    /** "Ikke nu": away for two weeks. */
    fun onNotificationCardNotNow() {
        _prompt.value = Prompt.None
        permissionStore.recordDecline()
        capture("notification_permission_card", mapOf("action" to "not_now"))
    }

    /** The system prompt answered (or Android answered without showing it). */
    fun onPermissionResult(granted: Boolean, sentToSettings: Boolean) {
        if (!granted) {
            permissionStore.recordDecline()
            permissionStore.recordSystemDenial()
        }
        capture(
            "notification_permission_card",
            mapOf("action" to if (granted) "granted" else if (sentToSettings) "settings" else "denied"),
        )
    }

    /** Debug builds only (`--ez debug_whats_new true`): show the sheet for the installed version. */
    fun debugShowWhatsNew() {
        if (!BuildConfig.DEBUG) return
        viewModelScope.launch {
            val all = installedEntries(loadCatalog())
            if (all.isNotEmpty()) _prompt.value = Prompt.WhatsNew(all.take(1), all)
        }
    }

    /** Debug builds only (`--ez debug_notification_card true`). */
    fun debugShowNotificationCard() {
        if (!BuildConfig.DEBUG) return
        _prompt.value = Prompt.NotificationCard
    }

    private fun otherPromptShowing(): Boolean =
        !settingsStore.onboardingCompleted.value ||
            settingsStore.shouldShowProactiveExtensionInvite() ||
            reviewPromptCoordinator.softPromptVisible.value ||
            referralCoordinator.nudgeVisible.value

    private fun blockOtherPrompts() {
        reviewPromptCoordinator.setExternalPromptBlocking(BLOCKER_SOURCE, true)
        referralCoordinator.setExternalPromptBlocking(BLOCKER_SOURCE, true)
    }

    private fun installedEntries(catalog: List<WhatsNewEntry>): List<WhatsNewEntry> =
        catalog.filter { AppVersion.compare(it.version, BuildConfig.VERSION_NAME) <= 0 }

    private suspend fun loadCatalog(): List<WhatsNewEntry> = withContext(Dispatchers.IO) {
        runCatching {
            context.resources.openRawResource(R.raw.whats_new).bufferedReader().use { it.readText() }
        }.onFailure { Timber.w(it, "whats_new.json unreadable") }
            .getOrNull()
            ?.let(WhatsNewCatalog::parse)
            .orEmpty()
    }

    /** Installed and never updated. Unknown counts as fresh, so nothing shows by mistake. */
    private fun isFreshInstall(): Boolean = runCatching {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.firstInstallTime == info.lastUpdateTime
    }.getOrDefault(true)

    private fun Long?.toLocalDate(): LocalDate? =
        this?.takeIf { it > 0L }?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }

    private fun capture(event: String, properties: Map<String, Any>) {
        if (!analyticsEnabled) return
        runCatching { PostHog.capture(event = event, properties = properties + ("platform" to "android")) }
    }

    private companion object {
        /** Let the first screen settle (and the extension invite claim its launch) first. */
        const val SETTLE_MS = 2_500L
        const val BLOCKER_SOURCE = "whats_new"
    }
}
