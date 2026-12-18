package dk.betterlectio.android.core.i18n

import dk.betterlectio.android.R
import dk.betterlectio.android.core.result.AppError

fun AppError.toUiText(): UiText = when (this) {
    AppError.Offline -> UiText.Res(R.string.error_offline)
    AppError.SessionExpired, AppError.Unauthorized -> UiText.Res(R.string.error_session_expired)
    AppError.RobotDetection -> UiText.Res(R.string.error_robot)
    is AppError.Network -> httpStatus(message)?.let { UiText.Res(R.string.error_http, it) }
        ?: message?.let { UiText.Raw(it) }
        ?: UiText.Res(R.string.error_network)
    is AppError.Parsing -> UiText.Raw(message)
    is AppError.Unknown -> message?.let { UiText.Raw(it) } ?: UiText.Res(R.string.error_generic)
    is AppError.WriteOutcomeUnknown -> UiText.Res(R.string.error_write_outcome_unknown)
}

private val HTTP_STATUS = Regex("""^HTTP (\d{3})$""")

/** Lectio HTTP failures arrive as "HTTP 503"; show them as friendly text with the code. */
internal fun httpStatus(message: String?): Int? =
    message?.trim()?.let { HTTP_STATUS.find(it) }?.groupValues?.get(1)?.toIntOrNull()
