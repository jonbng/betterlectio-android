package dk.betterlectio.android.ui.session

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dk.betterlectio.android.R
import dk.betterlectio.android.core.lectio.session.SessionActivityStore
import dk.betterlectio.android.core.lectio.session.SessionLifetimePolicy
import dk.betterlectio.android.core.lectio.session.SessionLossClassifier.LossKind

/**
 * What we tell a student whose login Lectio ended. Most of these are Lectio's own limits (a
 * week without use, about a month in total) that the app cannot prevent, so the copy names the
 * cause instead of sounding like the app broke.
 */
object SessionResumeCopy {
    data class Copy(@param:StringRes val title: Int, @param:StringRes val subtitle: Int)

    fun forLoss(kind: LossKind?): Copy = when (kind) {
        LossKind.INACTIVE -> Copy(
            R.string.login_resume_inactive_title,
            R.string.login_resume_inactive_subtitle,
        )
        LossKind.LIFETIME -> Copy(
            R.string.login_resume_lifetime_title,
            R.string.login_resume_lifetime_subtitle,
        )
        // Revoked, unknown, or a loss from before the app recorded causes.
        LossKind.REVOKED, LossKind.UNKNOWN, null -> Copy(
            R.string.login_resume_session_expired_title,
            R.string.login_resume_session_expired_subtitle,
        )
    }

    @Composable
    fun lifetimeTitle(headsUp: SessionLifetimePolicy.HeadsUp): String = when (headsUp) {
        is SessionLifetimePolicy.HeadsUp.DaysLeft ->
            pluralStringResource(R.plurals.session_lifetime_title_days, headsUp.days, headsUp.days)
        SessionLifetimePolicy.HeadsUp.Soon -> stringResource(R.string.session_lifetime_title_soon)
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface SessionUxEntryPoint {
    fun sessionActivityStore(): SessionActivityStore
}

/**
 * The cause of the last involuntary session loss, read once per composition. Null in previews,
 * for losses recorded before causes were, and if the store cannot be read.
 */
@Composable
fun rememberLastSessionLossKind(): LossKind? {
    val context = LocalContext.current
    val inspection = LocalInspectionMode.current
    return remember(context) {
        if (inspection) return@remember null
        runCatching {
            EntryPointAccessors
                .fromApplication(context.applicationContext, SessionUxEntryPoint::class.java)
                .sessionActivityStore()
                .lastLoss()
                ?.kind
        }.getOrNull()
    }
}
