package dk.betterlectio.android.ui.screens.more

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dagger.hilt.android.EntryPointAccessors
import dk.betterlectio.android.R
import dk.betterlectio.android.core.i18n.UiText
import dk.betterlectio.android.core.remoteconfig.ui.RemotePageGateEntryPoint
import dk.betterlectio.android.feature.documents.DocumentsLinks
import dk.betterlectio.android.ui.components.EmptyBox
import dk.betterlectio.android.ui.components.openInSystemBrowser

/**
 * Dokumenter, rendered inside the More tab's scaffold. Until the in-app browser lands this only
 * offers Lectio's own document overview in the system browser.
 */
@Composable
fun DocumentsContent(
    onMessage: (UiText) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val gymId = remember {
        EntryPointAccessors.fromApplication(context.applicationContext, RemotePageGateEntryPoint::class.java)
            .sessionController().currentStudent?.gymId ?: 0
    }
    val url = DocumentsLinks.lectioOverviewUrl(gymId)
    EmptyBox(
        text = stringResource(R.string.more_documents),
        description = stringResource(R.string.documents_lectio_browser_hint),
        icon = Icons.Outlined.Folder,
        actionLabel = if (url != null) stringResource(R.string.documents_open_in_lectio) else null,
        onAction = url?.let {
            {
                if (!openInSystemBrowser(context, it)) onMessage(UiText.Res(R.string.documents_browser_failed))
            }
        },
        modifier = modifier,
    )
}
