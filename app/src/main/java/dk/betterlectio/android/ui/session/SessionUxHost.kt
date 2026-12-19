package dk.betterlectio.android.ui.session

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dk.betterlectio.android.ui.auth.MitIdLoginDialog

/** Height of the app's bottom navigation bar (Material 3 `NavigationBar`). */
private val BottomBarHeight = 80.dp

/**
 * Wraps the app root with the session layer: the day-26 heads-up card, the resume dialog after
 * a mid-use expiry, and the MitID login both of them start.
 *
 * **Keeping the screens.** The root switches itself to the login screen the moment the session
 * ends. On a mid-use expiry [SessionUxViewModel] raises [SessionUxState.resume] in the same
 * main-thread task, so in that frame this host takes the root out of composition *before* it
 * recomposes: [rememberSaveableStateHolder] then saves the whole screen tree under
 * [SessionUxState.rootKey] (navigation back stack, scroll positions, `rememberSaveable` fields,
 * every back-stack entry's `SavedStateHandle`), and the ViewModels stay alive because their
 * stores belong to the activity. When the same student has logged in again the root comes back
 * under the same key and everything is where it was; the screens' own on-resume hooks refresh
 * what is visible. Anybody else gets a new key and a fresh root.
 */
@Composable
fun SessionUxHost(
    viewModel: SessionUxViewModel,
    onLeaveApp: () -> Unit,
    root: @Composable () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val holder = rememberSaveableStateHolder()
    var previousRootKey by rememberSaveable { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize()) {
        if (!state.rootHeld) {
            holder.SaveableStateProvider(state.rootKey) { root() }
        }
        val lifetime = state.lifetime
        if (lifetime != null && !state.rootHeld) {
            SessionLifetimeCard(
                prompt = lifetime,
                loggingIn = state.reLogin?.loggingIn == true,
                onLoginNow = viewModel::startLifetimeLogin,
                onLater = viewModel::dismissLifetimePrompt,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(start = 12.dp, end = 12.dp, bottom = BottomBarHeight + 8.dp)
                    .widthIn(max = 560.dp),
            )
        }
    }

    // A replaced key (another student, the login screen chosen, or a key from before process
    // death) is never coming back: drop its saved screens.
    SideEffect {
        val previous = previousRootKey
        if (previous != null && previous != state.rootKey) holder.removeState(previous)
        if (previous != state.rootKey) previousRootKey = state.rootKey
    }

    state.resume?.let { prompt ->
        SessionResumeDialog(
            prompt = prompt,
            loggingIn = state.reLogin?.loggingIn == true,
            onLoginAgain = viewModel::startResumeLogin,
            onChooseOtherSchool = viewModel::leaveResumeForLoginScreen,
            onLeave = onLeaveApp,
        )
    }

    state.reLogin?.let { reLogin ->
        MitIdLoginDialog(
            school = reLogin.school,
            loggingIn = reLogin.loggingIn,
            appSwitchError = reLogin.appSwitchError,
            awaitingMitIdApp = reLogin.awaitingApp,
            onDismiss = viewModel::onMitIdDismissed,
            onLoginComplete = viewModel::onMitIdLoginComplete,
            onLoginDetected = viewModel::onMitIdLoginDetected,
            onAppSwitchFailed = viewModel::onMitIdAppSwitchFailed,
            onAppSwitchLaunched = viewModel::onMitIdAppSwitchLaunched,
            onClearAppSwitchError = viewModel::clearMitIdAppSwitchError,
        )
    }
}
