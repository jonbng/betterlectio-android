package dk.betterlectio.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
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
import dk.betterlectio.android.feature.notifications.NotificationAccess
import dk.betterlectio.android.feature.notifications.NotificationPermissionPromptPolicy
import dk.betterlectio.android.feature.live.LiveLessonScheduler
import dk.betterlectio.android.feature.notifications.NotificationDeepLink
import dk.betterlectio.android.feature.notifications.NotificationDiffWorker
import dk.betterlectio.android.feature.notifications.NotificationEntry
import dk.betterlectio.android.feature.notifications.NotificationKind
import dk.betterlectio.android.feature.notifications.NotificationTarget
import dk.betterlectio.android.feature.notifications.PendingNotificationTarget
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
        if (withoutDialog) NotificationAccess.openAppNotificationSettings(this)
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

    @Inject
    lateinit var pendingNotificationTarget: PendingNotificationTarget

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
        // A recreated activity keeps its launch intent; only a fresh launch is a tap.
        if (savedInstanceState == null) {
            handleNotificationTap(intent)
        } else if (intent.notificationTarget() == null) {
            notificationDestination.value = intent.notificationDestination()
        }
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
        if (sessionController.authState.value is AuthState.Authenticated) markTappedEntryRead()
        if (!BuildConfig.ADMIN_BUILD) NotificationDiffWorker.enqueue(applicationContext)
        // Created after restore(): a cold start without a session is not a mid-use expiry.
        applyDebugSessionExtras(sessionUx, intent)
        applyDebugPromptExtras(launchPrompts, intent)
        applyDebugNotificationExtras(intent)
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
        handleNotificationTap(intent)
        applyDebugSessionExtras(sessionUx, intent)
        applyDebugNotificationExtras(intent)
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

    /**
     * A notification tap. Current notifications carry [NotificationDiffWorker.EXTRA_TARGET]
     * (routed by the app shell) and the centre row to mark read; ones posted by an older build
     * still carry only the tab and a schedule date.
     */
    private fun handleNotificationTap(intent: Intent) {
        // Marked read once the session is restored (see onCreate), never before it.
        pendingReadEntryId = intent.getStringExtra(NotificationDiffWorker.EXTRA_ENTRY_ID)?.takeIf { it.isNotBlank() }
        if (sessionController.authState.value is AuthState.Authenticated) markTappedEntryRead()
        val target = intent.notificationTarget()
        if (target != null) {
            notificationDestination.value = null
            pendingNotificationTarget.offer(target)
        } else {
            notificationDestination.value = intent.notificationDestination()
            offerScheduleDate(intent)
        }
    }

    private var pendingReadEntryId: String? = null

    private fun markTappedEntryRead() {
        val id = pendingReadEntryId ?: return
        pendingReadEntryId = null
        settingsStore.markNotificationRead(id)
    }

    private fun Intent.notificationTarget(): NotificationTarget? =
        NotificationTarget.decode(getStringExtra(NotificationDiffWorker.EXTRA_TARGET))
            ?.takeIf { it != NotificationTarget.None }

    /**
     * Debug builds: fill the notification centre with sample rows for the signed-in student
     * (`--ez debug_seed_notifications true`), for screenshots without any Lectio fetch, and
     * optionally post one sample deadline notification (`--es debug_post_notification <exerciseId>`).
     */
    private fun applyDebugNotificationExtras(intent: Intent?) {
        if (!BuildConfig.DEBUG || intent == null) return
        val seed = intent.getBooleanExtra(EXTRA_DEBUG_SEED_NOTIFICATIONS, false)
        val postFor = intent.getStringExtra(EXTRA_DEBUG_POST_NOTIFICATION)
        if (!seed && postFor == null) return
        intent.removeExtra(EXTRA_DEBUG_SEED_NOTIFICATIONS)
        intent.removeExtra(EXTRA_DEBUG_POST_NOTIFICATION)
        val studentId = sessionController.currentStudent?.studentId ?: return
        if (seed) debugSampleNotifications(studentId).forEach(settingsStore::appendNotification)
        if (postFor != null) debugPostDeadlineNotification(studentId, postFor)
    }

    private fun debugSampleNotifications(studentId: String): List<NotificationEntry> {
        val now = System.currentTimeMillis()
        val min = 60_000L
        val day = 24 * 60 * min
        val today = java.time.LocalDate.now()
        fun entry(
            kind: NotificationKind,
            title: String,
            body: String,
            target: NotificationTarget,
            ago: Long,
            read: Boolean,
        ) = NotificationEntry.create(studentId, kind, title, body, target, now - ago).copy(read = read)
        // Oldest first: appendNotification puts each new row on top.
        return listOf(
            entry(NotificationKind.HOMEWORK, "Nye lektier til mandag: Dansk, Fysik", "Dansk: Læs kapitel 4", NotificationTarget.Homework(date = today), 3 * day, true),
            entry(NotificationKind.ASSIGNMENT, "Opgave: Rapport om fotosyntese", "Biologi · Afleveret", NotificationTarget.Assignment(), 2 * day + 90 * min, true),
            entry(NotificationKind.REINSTATED, "Engelsk i morgen kl. 10:15 er tilbage på skemaet", "Den er ikke aflyst alligevel", NotificationTarget.Lesson(today.plusDays(1)), day + 4 * 60 * min, true),
            entry(NotificationKind.ABSENCE, "Nyt fravær: Dansk tir. 15/12", "Husk at angive en årsag", NotificationTarget.Absence(), day + 2 * 60 * min, false),
            entry(NotificationKind.CANCELLED, "Modul aflyst", "Fysik · i morgen · 08:15–09:45", NotificationTarget.Lesson(today.plusDays(1)), 5 * 60 * min, true),
            entry(NotificationKind.GRADE, "Ny karakter i Matematik", "Tryk for at se den", NotificationTarget.Grades, 3 * 60 * min, false),
            entry(NotificationKind.MESSAGE, "Ny besked fra Jens Jensen", "Ekskursion på fredag", NotificationTarget.Messages, 40 * min, false),
            entry(NotificationKind.DEADLINE, "Frist om 2 timer", "Rapport om fotosyntese · Biologi", NotificationTarget.Assignment(), 12 * min, false),
        )
    }

    private fun debugPostDeadlineNotification(studentId: String, exerciseId: String) {
        val target = NotificationTarget.Assignment(exerciseId.ifBlank { null })
        val entry = NotificationEntry.create(
            studentId,
            NotificationKind.DEADLINE,
            "Frist om 2 timer",
            "Opgaven afleveres i dag kl. 23:59",
            target,
        )
        settingsStore.appendNotification(entry)
        val channel = "betterlectio_debug"
        val nm = getSystemService(android.app.NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                android.app.NotificationChannel(channel, "Debug", android.app.NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val tap = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(NotificationDiffWorker.EXTRA_TARGET, NotificationTarget.encode(target))
            putExtra(NotificationDiffWorker.EXTRA_ENTRY_ID, entry.id)
        }
        nm.notify(
            DEBUG_NOTIFICATION_ID,
            androidx.core.app.NotificationCompat.Builder(this, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(entry.title)
                .setContentText(entry.body)
                .setAutoCancel(true)
                .setContentIntent(
                    android.app.PendingIntent.getActivity(
                        this,
                        DEBUG_NOTIFICATION_ID,
                        tap,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
                .build(),
        )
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

        /** Debug builds: sample rows in the notification centre (`--ez debug_seed_notifications true`). */
        const val EXTRA_DEBUG_SEED_NOTIFICATIONS = "debug_seed_notifications"

        /** Debug builds: post a sample deadline notification for an assignment (`--es debug_post_notification <id>`). */
        const val EXTRA_DEBUG_POST_NOTIFICATION = "debug_post_notification"

        const val DEBUG_NOTIFICATION_ID = 0x0B1D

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
