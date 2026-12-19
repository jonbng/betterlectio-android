package dk.betterlectio.android.core.remoteconfig.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dk.betterlectio.android.R
import dk.betterlectio.android.core.lectio.LectioClient
import dk.betterlectio.android.core.lectio.model.FetchPriority
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.remoteconfig.RemoteFallbackReporter
import dk.betterlectio.android.core.remoteconfig.RemoteFallbackWebPolicy
import dk.betterlectio.android.core.remoteconfig.RemoteKillSwitch
import dk.betterlectio.android.core.remoteconfig.RemotePageDecision
import dk.betterlectio.android.core.remoteconfig.RemotePageGate
import dk.betterlectio.android.core.remoteconfig.RemotePageKeys
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.questionnaires.LectioFormWebPolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
interface RemotePageGateEntryPoint {
    fun remoteKillSwitch(): RemoteKillSwitch
    fun remoteFallbackReporter(): RemoteFallbackReporter
    fun sessionController(): SessionController
    fun lectioClient(): LectioClient
}

@Composable
private fun rememberGateEntryPoint(): RemotePageGateEntryPoint {
    val context = LocalContext.current
    return remember {
        EntryPointAccessors.fromApplication(context.applicationContext, RemotePageGateEntryPoint::class.java)
    }
}

/**
 * Keeps the remote config fresh while the app is visible: one refresh each time the app comes to
 * the foreground, then a TTL refresh every [RemoteKillSwitch.TTL_MS]. Never blocks UI.
 */
@Composable
fun RemoteConfigRefresher() {
    val killSwitch = rememberGateEntryPoint().remoteKillSwitch()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, killSwitch) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            killSwitch.onForeground()
            while (true) {
                delay(RemoteKillSwitch.TTL_MS)
                killSwitch.refreshIfStale()
            }
        }
    }
}

/**
 * Page-level kill switch hook. Renders [content] unchanged unless an android remote rule turns
 * [pageKey] off; then it shows the "Åbn i Lectio" fallback instead and reports `page_fallback`.
 *
 * @param onBack back action for a gated sub-page (Mere), null on a top-level tab.
 * @param resetToken / [forceReset] / [onReset]: while the fallback is shown the gated screen is not
 *   composed, so it cannot react to the host's "tab (re)selected" token or a pending request. The
 *   gate then runs [onReset] itself (e.g. Mere → root) when the token changes (and is > 0) or when
 *   [forceReset] turns true. Never runs while the normal content is shown.
 */
@Composable
fun RemotePageGate(
    pageKey: String?,
    onBack: (() -> Unit)? = null,
    resetToken: Int = 0,
    forceReset: Boolean = false,
    onReset: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val entryPoint = rememberGateEntryPoint()
    val killSwitch = remember { entryPoint.remoteKillSwitch() }
    val session = remember { entryPoint.sessionController() }
    val snapshot by killSwitch.snapshot.collectAsStateWithLifecycle()
    val student = session.currentStudent

    // Content → fallback only happens through a new snapshot. Fallback → content can also happen
    // with time (rule expiry, stale config), so only a shown fallback re-checks once a minute.
    var minuteTick by remember { mutableIntStateOf(0) }
    val decision = remember(snapshot, pageKey, student, minuteTick) {
        RemotePageGate.decide(killSwitch, pageKey, student)
    }
    if (decision is RemotePageDecision.Fallback) {
        LaunchedEffect(decision) {
            while (true) {
                delay(60_000)
                minuteTick++
            }
        }
    }

    val gatedNow by rememberUpdatedState(decision is RemotePageDecision.Fallback)
    val currentReset by rememberUpdatedState(onReset)
    // -1 = first composition: entering the host with a token behaves like MoreScreen's own
    // entry reset. Later, only a *changed* token (or forceReset) triggers it.
    var handledToken by remember { mutableIntStateOf(-1) }
    LaunchedEffect(resetToken, forceReset) {
        val tokenChanged = resetToken != handledToken
        handledToken = resetToken
        if (!gatedNow) return@LaunchedEffect
        if ((tokenChanged && resetToken > 0) || forceReset) currentReset?.invoke()
    }

    when (decision) {
        RemotePageDecision.Content -> content()
        is RemotePageDecision.Fallback -> {
            val reporter = remember { entryPoint.remoteFallbackReporter() }
            LaunchedEffect(decision.pageKey, decision.rule.id, snapshot.config.rev) {
                reporter.report(
                    decision = decision,
                    rcRev = snapshot.config.rev,
                    rcAgeBucket = killSwitch.ageBucket(),
                    schoolId = student?.gymId,
                )
            }
            RemoteFallbackScreen(
                decision = decision,
                gymId = student?.gymId ?: 0,
                onBack = onBack,
                entryPoint = entryPoint,
            )
        }
    }
}

@StringRes
internal fun pageTitleRes(pageKey: String): Int = when (pageKey) {
    RemotePageKeys.SKEMA -> R.string.tab_schedule
    RemotePageKeys.BESKEDER -> R.string.tab_messages
    RemotePageKeys.LEKTIER -> R.string.tab_homework
    RemotePageKeys.OPGAVER -> R.string.tab_assignments
    RemotePageKeys.KARAKTERER -> R.string.more_grades
    RemotePageKeys.FRAVAER -> R.string.more_absence
    RemotePageKeys.FINDSKEMA -> R.string.more_directory
    RemotePageKeys.LOKALER -> R.string.more_rooms
    RemotePageKeys.STUDIEKORT -> R.string.more_studiekort
    RemotePageKeys.STUDIEPLAN -> R.string.more_plans
    RemotePageKeys.MODULREGNSKABER -> R.string.more_module_stats
    RemotePageKeys.SPOERGESKEMA -> R.string.more_questionnaires
    RemotePageKeys.DOKUMENTER -> R.string.more_documents
    else -> R.string.app_name
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemoteFallbackScreen(
    decision: RemotePageDecision.Fallback,
    gymId: Int,
    onBack: (() -> Unit)?,
    entryPoint: RemotePageGateEntryPoint,
) {
    val title = stringResource(pageTitleRes(decision.pageKey))
    val startUrl = decision.lectioPath?.let { RemoteFallbackWebPolicy.startUrl(gymId, it) }
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf(false) }
    var notice by remember { mutableIntStateOf(0) }
    var webTarget by remember { mutableStateOf<RemoteWebTarget?>(null) }

    BackHandler(enabled = onBack != null && webTarget == null) { onBack?.invoke() }

    fun open() {
        val url = startUrl ?: return
        if (opening || webTarget != null) return
        opening = true
        notice = 0
        scope.launch {
            // Refresh the Lectio session through the app's own session lock first (a plain GET of
            // the same page: read-only), so the WebView gets a live session id. The WebView never
            // gets the autologin key (LectioFormWebPolicy.webViewCookies).
            val ok = entryPoint.lectioClient().get(url, priority = FetchPriority.Important) is AppResult.Success
            val credentials = if (ok) entryPoint.sessionController().loadCredentialsForCurrentStudent() else null
            val cookies = credentials?.let(LectioFormWebPolicy::webViewCookies).orEmpty()
            opening = false
            if (cookies.isEmpty()) {
                notice = R.string.remote_fallback_open_failed
            } else {
                webTarget = RemoteWebTarget(url = url, title = title, gymId = gymId, cookies = cookies)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.OpenInNew,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp),
            )
            Spacer(Modifier.height(16.dp))
            Text(
                stringResource(R.string.remote_fallback_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                decision.rule.message ?: stringResource(R.string.remote_fallback_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            if (startUrl != null) {
                Button(onClick = { open() }, enabled = !opening) {
                    if (opening) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.remote_fallback_open))
                    }
                }
            } else {
                Text(
                    stringResource(R.string.remote_fallback_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
            }
            if (notice != 0) {
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }

    webTarget?.let { target ->
        RemoteLectioWebViewDialog(
            target = target,
            onClose = { sessionLost ->
                webTarget = null
                if (sessionLost) notice = R.string.remote_fallback_session_lost
            },
        )
    }
}
