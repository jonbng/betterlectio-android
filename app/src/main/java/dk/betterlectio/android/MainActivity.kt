package dk.betterlectio.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dk.betterlectio.android.core.lectio.auth.AuthSessionInstaller
import dk.betterlectio.android.core.analytics.AppAnalytics
import dk.betterlectio.android.core.lectio.session.AuthState
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.feature.live.LiveLessonNotifier
import dk.betterlectio.android.feature.notifications.NotificationPermissionPromptPolicy
import dk.betterlectio.android.feature.live.LiveLessonScheduler
import dk.betterlectio.android.feature.notifications.NotificationDeepLink
import dk.betterlectio.android.feature.notifications.NotificationDiffWorker
import dk.betterlectio.android.feature.referral.ReferralCoordinator
import dk.betterlectio.android.feature.review.ReviewPromptCoordinator
import dk.betterlectio.android.feature.schedule.PendingScheduleDate
import dk.betterlectio.android.feature.settings.AppearanceMode
import dk.betterlectio.android.feature.settings.SettingsStore
import dk.betterlectio.android.ui.feedback.FeedbackHost
import dk.betterlectio.android.ui.navigation.BetterLectioRoot
import dk.betterlectio.android.ui.notifications.NotificationPermissionCard
import dk.betterlectio.android.ui.session.SessionUxHost
import dk.betterlectio.android.ui.session.SessionUxViewModel
import dk.betterlectio.android.ui.theme.BetterLectioTheme
import dk.betterlectio.android.ui.whatsnew.LaunchPromptsViewModel
import dk.betterlectio.android.ui.whatsnew.WhatsNewSheet
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * [AppCompatActivity] (not ComponentActivity) so per-app language works on API 29–32
 * via AppCompatDelegate, and so AppCompat has an active delegate when needed.
 * On API 33+ [dk.betterlectio.android.core.i18n.AppLocale] uses LocaleManager directly.
 */
@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    private val processUiStartedAt = SystemClock.elapsedRealtime()
    private val notificationDestination = MutableStateFlow<String?>(null)
    private var permissionRequestedAt = 0L
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        // A denied permission leaves notifications disabled; the app continues normally. If
        // Android answered without showing its dialog (blocked earlier), "Slå til" would do
        // nothing, so the app's notification settings open instead.
        val withoutDialog = !granted && NotificationPermissionPromptPolicy.deniedWithoutDialog(
            shouldShowRationale = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS),
            answeredAfterMs = SystemClock.elapsedRealtime() - permissionRequestedAt,
        )
        if (withoutDialog) openAppNotificationSettings()
        launchPrompts.onPermissionResult(granted, sentToSettings = withoutDialog)
    }

    @Inject
    lateinit var sessionController: SessionController

    @Inject
    lateinit var settingsStore: SettingsStore

    @Inject
    lateinit var authSessionInstaller: AuthSessionInstaller

    @Inject
    lateinit var liveLessonNotifier: LiveLessonNotifier

    @Inject
    lateinit var liveLessonScheduler: LiveLessonScheduler

    @Inject
    lateinit var pendingScheduleDate: PendingScheduleDate

    /** Resume dialog after a mid-use expiry, day-26 heads-up; activity-scoped. */
    private val sessionUx: SessionUxViewModel by viewModels()

    /** "Nyt i BetterLectio" and the notification card (one per launch at most). */
    private val launchPrompts: LaunchPromptsViewModel by viewModels()

    @Inject
    lateinit var reviewPromptCoordinator: ReviewPromptCoordinator

    @Inject
    lateinit var referralCoordinator: ReferralCoordinator

    override fun onCreate(savedInstanceState: Bundle?) {
        // Must run before super.onCreate — keeps system splash until first Compose frame.
        val splashScreen = installSplashScreen()
        var keepSplash = true
        splashScreen.setKeepOnScreenCondition { keepSplash }

        super.onCreate(savedInstanceState)
        notificationDestination.value = intent.notificationDestination()
        // A recreated activity keeps its launch intent; only a fresh launch is a tap.
        if (savedInstanceState == null) offerScheduleDate(intent)
        settingsStore.applyStoredLanguage()
        sessionController.restore()
        when (val state = sessionController.authState.value) {
            is AuthState.Authenticated -> {
                // Re-identify the user so all events in this session are linked to their profile.
                if (!BuildConfig.ADMIN_BUILD && !state.student.isDemo) {
                    AppAnalytics.identify(state.student)
                }
                // iOS cold-start order: validate Lectio → Supabase → directory (sequential).
                authSessionInstaller.onColdStart(state.student)
            }
            AuthState.Unauthenticated -> {
                // iOS: wipe residual WK/UniLogin state before LoginView.
                authSessionInstaller.wipeResidualAuthState()
            }
            AuthState.Loading -> Unit
        }
        if (!BuildConfig.ADMIN_BUILD) NotificationDiffWorker.enqueue(applicationContext)
        // Created after restore(): a cold start without a session is not a mid-use expiry.
        applyDebugSessionExtras(sessionUx, intent)
        applyDebugPromptExtras(launchPrompts, intent)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) { sessionUx.watchLifetimePrompt() }
        }
        enableEdgeToEdge()
        setContent {
            val appearance by settingsStore.appearance.collectAsStateWithLifecycle()
            val authState by sessionController.authState.collectAsStateWithLifecycle()
            val requestedDestination by notificationDestination.collectAsStateWithLifecycle()
            val launchPrompt by launchPrompts.prompt.collectAsStateWithLifecycle()
            val sessionUxState by sessionUx.state.collectAsStateWithLifecycle()
            val reviewPromptVisible by reviewPromptCoordinator.softPromptVisible.collectAsStateWithLifecycle()
            val referralNudgeVisible by referralCoordinator.nudgeVisible.collectAsStateWithLifecycle()
            LaunchedEffect(authState) {
                (authState as? AuthState.Authenticated)?.student?.let { student ->
                    AppAnalytics.captureActive(student)
                    AppAnalytics.captureStartupCompleted(student, processUiStartedAt)
                    // No permission dialog on launch any more: a card asks politely later.
                    launchPrompts.onAuthenticated(
                        student = student,
                        notificationsGranted = ::notificationsGranted,
                        otherUiShowing = { sessionUx.state.value.sessionCardVisible },
                    )
                }
                if (authState is AuthState.Unauthenticated) {
                    liveLessonNotifier.clear()
                    liveLessonScheduler.cancel()
                }
            }
            val dark = when (appearance) {
                AppearanceMode.SYSTEM -> isSystemInDarkTheme()
                AppearanceMode.LIGHT -> false
                AppearanceMode.DARK -> true
            }
            // Keep system-bar icon contrast in sync with the in-app appearance setting.
            // This matters when the app is forced light/dark independently of the device.
            SideEffect {
                val transparent = Color.TRANSPARENT
                val systemBarStyle = if (dark) {
                    SystemBarStyle.dark(scrim = transparent)
                } else {
                    SystemBarStyle.light(
                        scrim = transparent,
                        darkScrim = transparent,
                    )
                }
                enableEdgeToEdge(
                    statusBarStyle = systemBarStyle,
                    navigationBarStyle = systemBarStyle,
                )
            }
            // Dismiss splash after the first successful composition/apply.
            SideEffect { keepSplash = false }
            BetterLectioTheme(darkTheme = dark) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    FeedbackHost {
                        // Mid-use expiry: keeps the screens and shows the resume dialog over
                        // them; also hosts the day-26 card (it wins over any other card).
                        SessionUxHost(sessionUx, onLeaveApp = { moveTaskToBack(true) }) {
                            Box(Modifier.fillMaxSize()) {
                                BetterLectioRoot(
                                    sessionController = sessionController,
                                    notificationDestination = requestedDestination,
                                    onNotificationDestinationConsumed = {
                                        notificationDestination.value = null
                                    },
                                )
                                val signedIn = authState is AuthState.Authenticated
                                // The session card wins; a rating or referral sheet goes first.
                                if (signedIn &&
                                    launchPrompt is LaunchPromptsViewModel.Prompt.NotificationCard &&
                                    !sessionUxState.sessionCardVisible &&
                                    !reviewPromptVisible &&
                                    !referralNudgeVisible
                                ) {
                                    NotificationPermissionCard(
                                        onEnable = {
                                            launchPrompts.onNotificationCardEnable()
                                            requestNotificationPermission()
                                        },
                                        onNotNow = launchPrompts::onNotificationCardNotNow,
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .windowInsetsPadding(WindowInsets.navigationBars)
                                            .padding(start = 12.dp, end = 12.dp, bottom = BOTTOM_BAR_HEIGHT + 8.dp)
                                            .widthIn(max = 560.dp),
                                    )
                                }
                                (launchPrompt as? LaunchPromptsViewModel.Prompt.WhatsNew)?.let { whatsNew ->
                                    if (signedIn) {
                                        WhatsNewSheet(
                                            unseen = whatsNew.unseen,
                                            all = whatsNew.all,
                                            onDismiss = launchPrompts::onWhatsNewDismissed,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (sessionController.authState.value as? AuthState.Authenticated)?.student?.let {
            AppAnalytics.captureActive(it)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        notificationDestination.value = intent.notificationDestination()
        offerScheduleDate(intent)
        applyDebugSessionExtras(sessionUx, intent)
        applyDebugPromptExtras(launchPrompts, intent)
    }

    private fun notificationsGranted(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

    private fun requestNotificationPermission() {
        if (notificationsGranted()) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        permissionRequestedAt = SystemClock.elapsedRealtime()
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun openAppNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        runCatching { startActivity(intent) }
            .onSuccess {
                Toast.makeText(this, R.string.notif_permission_settings_hint, Toast.LENGTH_LONG).show()
            }
    }

    private fun offerScheduleDate(intent: Intent) {
        NotificationDeepLink.decodeDate(intent.getStringExtra(NotificationDeepLink.EXTRA_SCHEDULE_DATE))
            ?.let(pendingScheduleDate::offer)
    }

    private fun Intent.notificationDestination(): String? =
        getStringExtra(NotificationDiffWorker.EXTRA_DESTINATION)

    private companion object {
        /** Debug builds: fake the session age for the day-26 card (`--ei debug_session_age_days 27`). */
        const val EXTRA_DEBUG_SESSION_AGE_DAYS = "debug_session_age_days"

        /** Debug builds: show the resume dialog for a loss kind (`--es debug_session_loss inactive`). */
        const val EXTRA_DEBUG_SESSION_LOSS = "debug_session_loss"

        /** Debug builds: show "Nyt i BetterLectio" now (`--ez debug_whats_new true`). */
        const val EXTRA_DEBUG_WHATS_NEW = "debug_whats_new"

        /** Debug builds: show the notification card now (`--ez debug_notification_card true`). */
        const val EXTRA_DEBUG_NOTIFICATION_CARD = "debug_notification_card"

        /** Height of the app's bottom navigation bar (Material 3 `NavigationBar`). */
        val BOTTOM_BAR_HEIGHT = 80.dp

        fun applyDebugPromptExtras(viewModel: LaunchPromptsViewModel, intent: Intent?) {
            if (!BuildConfig.DEBUG || intent == null) return
            if (intent.getBooleanExtra(EXTRA_DEBUG_WHATS_NEW, false)) viewModel.debugShowWhatsNew()
            if (intent.getBooleanExtra(EXTRA_DEBUG_NOTIFICATION_CARD, false)) viewModel.debugShowNotificationCard()
            // One-shot: a recreate must not replay it.
            intent.removeExtra(EXTRA_DEBUG_WHATS_NEW)
            intent.removeExtra(EXTRA_DEBUG_NOTIFICATION_CARD)
        }

        fun applyDebugSessionExtras(viewModel: SessionUxViewModel, intent: Intent?) {
            if (!BuildConfig.DEBUG || intent == null) return
            val age = intent.getIntExtra(EXTRA_DEBUG_SESSION_AGE_DAYS, -1).takeIf { it >= 0 }
            val loss = intent.getStringExtra(EXTRA_DEBUG_SESSION_LOSS)
            if (age == null && loss == null) return
            viewModel.applyDebugOverrides(sessionAgeDays = age, lossKind = loss)
            // One-shot: a recreate must not replay it.
            intent.removeExtra(EXTRA_DEBUG_SESSION_AGE_DAYS)
            intent.removeExtra(EXTRA_DEBUG_SESSION_LOSS)
        }
    }
}
