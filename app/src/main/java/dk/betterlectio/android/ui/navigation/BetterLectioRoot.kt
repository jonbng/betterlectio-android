package dk.betterlectio.android.ui.navigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dk.betterlectio.android.core.lectio.session.AuthState
import dk.betterlectio.android.BuildConfig
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.remoteconfig.RemotePageKeys
import dk.betterlectio.android.core.remoteconfig.ui.RemoteConfigRefresher
import dk.betterlectio.android.core.remoteconfig.ui.RemotePageGate
import dk.betterlectio.android.feature.directory.DirectoryEntity
import dk.betterlectio.android.feature.feedback.ShakeInteractionGate
import dk.betterlectio.android.feature.forside.NeedsYouRanking
import dk.betterlectio.android.feature.forside.PendingOverviewTarget
import dk.betterlectio.android.feature.notifications.NotificationTarget
import dk.betterlectio.android.feature.notifications.PendingNotificationTarget
import dk.betterlectio.android.feature.notifications.PendingNotificationThread
import dk.betterlectio.android.feature.schedule.PendingScheduleDate
import dk.betterlectio.android.feature.search.SearchTab
import dk.betterlectio.android.feature.messages.MessageRepository
import dk.betterlectio.android.feature.review.ReviewPromptCoordinator
import dk.betterlectio.android.feature.settings.SettingsStore
import dk.betterlectio.android.ui.auth.VariantLoginScreen
import dk.betterlectio.android.ui.components.LoadingBox
import dk.betterlectio.android.ui.extension.ExtensionInviteSheet
import dk.betterlectio.android.ui.onboarding.OnboardingOverlay
import dk.betterlectio.android.ui.review.ReviewPromptSheet
import dk.betterlectio.android.ui.screens.assignments.AssignmentsScreen
import dk.betterlectio.android.ui.screens.homework.HomeworkScreen
import dk.betterlectio.android.ui.screens.messages.MessagesScreen
import dk.betterlectio.android.ui.screens.more.MoreScreen
import dk.betterlectio.android.ui.screens.more.MoreRequests
import dk.betterlectio.android.ui.screens.more.MoreViewModel
import dk.betterlectio.android.ui.screens.more.PersonProfileRoute
import dk.betterlectio.android.ui.screens.more.PersonRoute
import dk.betterlectio.android.ui.screens.schedule.ScheduleScreen
import kotlinx.coroutines.delay
@Composable
fun BetterLectioRoot(
    sessionController: SessionController,
    notificationDestination: String? = null,
    onNotificationDestinationConsumed: () -> Unit = {},
) {
    val authState by sessionController.authState.collectAsStateWithLifecycle()
    AnimatedContent(
        targetState = authState,
        transitionSpec = {
            fadeIn(animationSpec = tween(220)) togetherWith fadeOut(animationSpec = tween(160))
        },
        contentKey = {
            when (it) {
                AuthState.Loading -> "loading"
                AuthState.Unauthenticated -> "login"
                is AuthState.Authenticated -> "app"
            }
        },
        label = "auth",
    ) { state ->
        when (state) {
            AuthState.Loading -> LoadingBox()
            AuthState.Unauthenticated -> VariantLoginScreen()
            is AuthState.Authenticated -> AuthenticatedShell(
                notificationDestination = notificationDestination,
                onNotificationDestinationConsumed = onNotificationDestinationConsumed,
            )
        }
    }
}

@Composable
private fun AuthenticatedShell(
    notificationDestination: String?,
    onNotificationDestinationConsumed: () -> Unit,
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    val context = LocalContext.current
    val entryPoint = remember {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            AuthenticatedShellEntryPoint::class.java,
        )
    }
    val messageRepository = remember { entryPoint.messageRepository() }
    val settingsStore = remember { entryPoint.settingsStore() }
    val reviewPromptCoordinator = remember { entryPoint.reviewPromptCoordinator() }
    val shakeGate = remember { entryPoint.shakeInteractionGate() }
    val pendingOverviewTarget = remember { entryPoint.pendingOverviewTarget() }
    val pendingNotificationTarget = remember { entryPoint.pendingNotificationTarget() }
    val pendingNotificationThread = remember { entryPoint.pendingNotificationThread() }
    val pendingScheduleDate = remember { entryPoint.pendingScheduleDate() }
    val unreadCount by messageRepository.unreadCount.collectAsStateWithLifecycle()
    val reviewPromptVisible by reviewPromptCoordinator.softPromptVisible.collectAsStateWithLifecycle()

    var showOnboarding by remember {
        mutableStateOf(!BuildConfig.ADMIN_BUILD && settingsStore.shouldShowOnboarding())
    }
    var showExtensionInvite by remember { mutableStateOf(false) }

    LaunchedEffect(notificationDestination, showOnboarding) {
        val destination = AppDestination.entries.firstOrNull {
            it.route == notificationDestination
        } ?: return@LaunchedEffect
        if (showOnboarding) return@LaunchedEffect
        navController.navigate(destination.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
        onNotificationDestinationConsumed()
    }

    LaunchedEffect(showOnboarding) {
        reviewPromptCoordinator.setExternalPromptBlocking("onboarding", showOnboarding)
    }

    // Remote kill switch: fetch on foreground + 10 min TTL. Fail-open: no RPC = no rules.
    RemoteConfigRefresher()

    // One-shot requests into Mere from other tabs (Skema's 'Mangler årsag' → Fravær). Mere's
    // host takes each once; tapping the Mere tab never undoes one that is still pending.
    val moreRequests = remember { MoreRequests() }

    // 'Brug for dig' rows on Skema → the tab that handles them. Opgaver/Lektier pick up the
    // exact item from PendingOverviewTarget; Fravær goes through [moreRequests].
    LaunchedEffect(pendingOverviewTarget) {
        pendingOverviewTarget.tabRequests.collect { target ->
            val destination = when (target) {
                NeedsYouRanking.Target.Absence -> {
                    pendingOverviewTarget.consumeIf { t -> t as? NeedsYouRanking.Target.Absence }
                    moreRequests.openAbsence()
                    AppDestination.More
                }
                is NeedsYouRanking.Target.Assignment -> AppDestination.Assignments
                is NeedsYouRanking.Target.Homework -> AppDestination.Homework
            }
            navController.navigate(destination.route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    // A notification tap or a row in the notification centre → the screen that shows it.
    // Waits for onboarding like the plain tab destination above.
    val notificationTarget by pendingNotificationTarget.pending.collectAsStateWithLifecycle()
    LaunchedEffect(notificationTarget, showOnboarding) {
        if (notificationTarget == null || showOnboarding) return@LaunchedEffect
        val target = pendingNotificationTarget.consume() ?: return@LaunchedEffect
        val destination = when (target) {
            is NotificationTarget.Lesson -> {
                pendingScheduleDate.offer(target.date)
                AppDestination.Schedule
            }
            is NotificationTarget.Thread -> {
                pendingNotificationThread.offer(target.id)
                AppDestination.Messages
            }
            NotificationTarget.Messages -> AppDestination.Messages
            is NotificationTarget.Assignment -> {
                target.exerciseId?.let { pendingOverviewTarget.offer(NeedsYouRanking.Target.Assignment(it)) }
                AppDestination.Assignments
            }
            is NotificationTarget.Homework -> {
                target.id?.let { pendingOverviewTarget.offer(NeedsYouRanking.Target.Homework(it)) }
                AppDestination.Homework
            }
            NotificationTarget.Grades -> {
                moreRequests.openGrades()
                AppDestination.More
            }
            is NotificationTarget.Absence -> {
                moreRequests.openAbsence()
                AppDestination.More
            }
            NotificationTarget.Centre -> {
                moreRequests.openNotifications()
                AppDestination.More
            }
            NotificationTarget.None -> return@LaunchedEffect
        }
        navController.navigate(destination.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    // Defer launch bookkeeping + extension invite until onboarding is done
    // so they never stack over the first-run gate.
    LaunchedEffect(showOnboarding) {
        if (BuildConfig.ADMIN_BUILD) return@LaunchedEffect
        if (showOnboarding) return@LaunchedEffect
        reviewPromptCoordinator.onAuthenticatedLaunch()
        if (settingsStore.recordAuthenticatedLaunch()) {
            delay(2_000)
            // Re-check: user may have dismissed via Mere/Settings during the delay.
            if (settingsStore.shouldShowProactiveExtensionInvite()) {
                showExtensionInvite = true
            }
        }
    }

    LaunchedEffect(showExtensionInvite) {
        reviewPromptCoordinator.setExternalPromptBlocking("extension_invite", showExtensionInvite)
    }

    // Same-tab reselect → bump scroll token for active route
    val scrollTokens = remember { mutableStateMapOf<String, Int>() }
    var scheduleScroll by remember { mutableIntStateOf(0) }
    var messagesScroll by remember { mutableIntStateOf(0) }
    var homeworkScroll by remember { mutableIntStateOf(0) }
    var assignmentsScroll by remember { mutableIntStateOf(0) }
    var moreScroll by remember { mutableIntStateOf(0) }
    // "Se klasse" from a person opened outside Mere: Mere opens that class's members.
    var classRequest by remember { mutableStateOf<DirectoryEntity?>(null) }
    // A person opened from another tab sits on that tab's stack: keep its tab highlighted.
    val onPersonRoute = PersonRoute.isPersonRoute(currentDestination?.route)
    val personOriginRoute = if (onPersonRoute) navController.previousBackStackEntry?.destination?.route else null

    // Zero content insets: child screens own status-bar handling via their TopAppBars.
    // Without this, the outer Scaffold (no topBar) pads the NavHost for the status bar,
    // and each tab Scaffold/TopAppBar pads again → empty gap above every page title.
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
            ) {
                AppDestination.bottomBarItems.forEach { destination ->
                    val selected = if (onPersonRoute) {
                        personOriginRoute == destination.route
                    } else {
                        currentDestination
                            ?.hierarchy
                            ?.any { it.route == destination.route } == true
                    }
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            // More: always land on the top-level menu (not a nested sub-page).
                            // Bump the token whether reselecting or switching from another tab so
                            // MoreScreen pops to root when it (re)appears.
                            if (destination == AppDestination.More) {
                                moreScroll++
                            }
                            if (selected && onPersonRoute) {
                                // Reselecting the tab under an opened person goes back to the tab.
                                navController.popBackStack()
                            } else if (selected) {
                                when (destination) {
                                    AppDestination.Schedule -> scheduleScroll++
                                    AppDestination.Messages -> messagesScroll++
                                    AppDestination.Homework -> homeworkScroll++
                                    AppDestination.Assignments -> assignmentsScroll++
                                    AppDestination.More -> Unit // already bumped above
                                }
                                scrollTokens[destination.route] =
                                    (scrollTokens[destination.route] ?: 0) + 1
                            } else {
                                navController.navigate(destination.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        },
                        icon = {
                            val icon = if (selected) destination.selectedIcon else destination.unselectedIcon
                            if (destination == AppDestination.Messages && unreadCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge {
                                            Text(if (unreadCount > 9) "9+" else "$unreadCount")
                                        }
                                    },
                                ) {
                                    Icon(icon, contentDescription = stringResource(destination.labelRes))
                                }
                            } else {
                                Icon(icon, contentDescription = stringResource(destination.labelRes))
                            }
                        },
                        // Keep labels on one line on narrow phones (e.g. "Assignments").
                        // Auto-size down a bit, then ellipsize rather than wrap to two lines.
                        label = {
                            Text(
                                text = stringResource(destination.labelRes),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    letterSpacing = 0.sp,
                                    lineHeight = 14.sp,
                                ),
                                autoSize = TextAutoSize.StepBased(
                                    minFontSize = 9.sp,
                                    maxFontSize = 12.sp,
                                    stepSize = 0.5.sp,
                                ),
                            )
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = AppDestination.Schedule.route,
            modifier = Modifier
                .padding(innerPadding)
                // The bottom navigation space is already reserved here. Mark it
                // consumed so child screens only add the remaining IME inset.
                .consumeWindowInsets(innerPadding),
            enterTransition = { fadeIn(animationSpec = tween(180)) },
            exitTransition = { fadeOut(animationSpec = tween(140)) },
            popEnterTransition = { fadeIn(animationSpec = tween(180)) },
            popExitTransition = { fadeOut(animationSpec = tween(140)) },
        ) {
            composable(AppDestination.Schedule.route) {
                RemotePageGate(pageKey = RemotePageKeys.SKEMA) {
                    ScheduleScreen(
                        scrollToTopToken = scheduleScroll,
                        onOpenPerson = { person ->
                            // Stay on Skema's back stack: Back returns to the lesson and Mere is untouched.
                            navController.navigate(PersonRoute.build(person))
                        },
                    )
                }
            }
            composable(PersonRoute.PATTERN, arguments = PersonRoute.arguments) {
                RemotePageGate(
                    pageKey = RemotePageKeys.FINDSKEMA,
                    onBack = { navController.popBackStack() },
                ) {
                    PersonProfileRoute(
                        onBack = { navController.popBackStack() },
                        onComposeToPerson = {
                            // PendingComposeRecipient is already offered; Beskeder opens compose.
                            navController.navigate(AppDestination.Messages.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        onViewClass = { person ->
                            classRequest = person
                            navController.navigate(AppDestination.More.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                    )
                }
            }
            composable(AppDestination.Messages.route) {
                RemotePageGate(pageKey = RemotePageKeys.BESKEDER) {
                    MessagesScreen(scrollToTopToken = messagesScroll)
                }
            }
            composable(AppDestination.Homework.route) {
                RemotePageGate(pageKey = RemotePageKeys.LEKTIER) {
                    HomeworkScreen(scrollToTopToken = homeworkScroll)
                }
            }
            composable(AppDestination.Assignments.route) {
                RemotePageGate(pageKey = RemotePageKeys.OPGAVER) {
                    AssignmentsScreen(scrollToTopToken = assignmentsScroll)
                }
            }
            composable(AppDestination.More.route) {
                // Same instance MoreScreen would get (scoped to this back stack entry).
                val moreViewModel: MoreViewModel = hiltViewModel()
                val moreState by moreViewModel.state.collectAsStateWithLifecycle()
                // Outside the gate, so a request lands even while the current sub-page is
                // switched off remotely (the gate then judges the page it opened).
                val moreRequest = moreRequests.pending
                LaunchedEffect(moreRequest) {
                    val request = moreRequest ?: return@LaunchedEffect
                    if (moreRequests.consume(request, moreScroll)) moreViewModel.open(request)
                }
                RemotePageGate(
                    pageKey = RemotePageKeys.forMoreDestination(moreState.destination.name),
                    onBack = moreViewModel::back,
                    resetToken = moreScroll,
                    forceReset = classRequest != null,
                    onReset = {
                        if (classRequest != null || moreRequests.shouldReset(moreScroll)) {
                            moreViewModel.popToRoot()
                        }
                    },
                ) {
                    MoreScreen(
                        viewModel = moreViewModel,
                        scrollToTopToken = moreScroll,
                        classToOpen = classRequest,
                        onClassOpened = { classRequest = null },
                        shouldResetToRoot = moreRequests::shouldReset,
                        onOpenTab = { tab ->
                            val destination = when (tab) {
                                SearchTab.SCHEDULE -> AppDestination.Schedule
                                SearchTab.MESSAGES -> AppDestination.Messages
                                SearchTab.HOMEWORK -> AppDestination.Homework
                                SearchTab.ASSIGNMENTS -> AppDestination.Assignments
                            }
                            navController.navigate(destination.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        onComposeToPerson = {
                            // PendingComposeRecipient is already offered by MoreViewModel;
                            // switch tab so MessagesViewModel can open compose.
                            navController.navigate(AppDestination.Messages.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                    )
                }
            }
        }
    }

    if (showOnboarding) {
        OnboardingOverlay(
            shakeGate = shakeGate,
            settingsStore = settingsStore,
            onComplete = {
                settingsStore.markOnboardingCompleted()
                showOnboarding = false
            },
        )
    }

    if (showExtensionInvite && !showOnboarding) {
        ExtensionInviteSheet(
            onDismiss = {
                showExtensionInvite = false
                settingsStore.dismissExtensionInvite()
            },
        )
    }

    if (!BuildConfig.ADMIN_BUILD && reviewPromptVisible && !showExtensionInvite && !showOnboarding) {
        ReviewPromptSheet(
            onPositive = { activity -> reviewPromptCoordinator.onPositive(activity) },
            onNegative = { reviewPromptCoordinator.onNegative() },
            onDismiss = { reviewPromptCoordinator.onDismissed() },
        )
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AuthenticatedShellEntryPoint {
    fun messageRepository(): MessageRepository
    fun settingsStore(): SettingsStore
    fun reviewPromptCoordinator(): ReviewPromptCoordinator
    fun shakeInteractionGate(): ShakeInteractionGate
    fun pendingOverviewTarget(): PendingOverviewTarget
    fun pendingNotificationTarget(): PendingNotificationTarget
    fun pendingNotificationThread(): PendingNotificationThread
    fun pendingScheduleDate(): PendingScheduleDate
}
