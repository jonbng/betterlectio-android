package dk.betterlectio.android.core.lectio.model

import dk.betterlectio.android.core.result.AppError

/**
 * Typed Lectio client failures.
 * iOS parity: `StudentModels.LectioError`
 */
sealed class LectioError : Exception() {
    data object Offline : LectioError() {
        private fun readResolve(): Any = Offline
        // Exception messages are English technical fallbacks; UI uses AppError + strings.
        override val message: String = "No internet connection"
    }

    /** Definitive: autologin dead; UI must re-auth. */
    data object SessionExpired : LectioError() {
        private fun readResolve(): Any = SessionExpired
        override val message: String = "Session expired"
    }

    /** Retryable auth blip before we declare session expired. */
    data object InvalidCredentials : LectioError() {
        private fun readResolve(): Any = InvalidCredentials
        override val message: String = "Invalid credentials"
    }

    data object MissingCookies : LectioError() {
        private fun readResolve(): Any = MissingCookies
        override val message: String = "Missing cookies"
    }

    /**
     * The app is in the background and the ASP.NET session has probably idled out, so this
     * request would make Lectio rotate the autologin key while nobody is looking. Nothing was
     * sent. Callers treat it like being offline: keep cached data, stay quiet, try again when
     * the student opens the app.
     */
    data object BackgroundDeferred : LectioError() {
        private fun readResolve(): Any = BackgroundDeferred
        override val message: String = "Deferred until the app is in the foreground"
    }

    data object RobotDetection : LectioError() {
        private fun readResolve(): Any = RobotDetection
        override val message: String = "Robot detection"
    }

    data class Http(val code: Int) : LectioError() {
        override val message: String = "HTTP $code"
    }

    data class Network(override val cause: Throwable? = null) : LectioError() {
        override val message: String = cause?.message ?: "Network error"
    }

    /**
     * A non-idempotent request (POST) was sent but no trustworthy answer came back (timeout,
     * dropped connection, robot page, 5xx). Lectio may or may not have applied it, so the
     * engine never re-sends it; the UI must verify (e.g. re-read the thread) before offering
     * a retry.
     */
    data class WriteOutcomeUnknown(
        val reason: String,
        override val cause: Throwable? = null,
    ) : LectioError() {
        override val message: String = "Write outcome unknown ($reason)"
    }

    data class Parse(
        override val message: String,
        override val cause: Throwable? = null,
    ) : LectioError()

    data class Unknown(
        override val message: String? = null,
        override val cause: Throwable? = null,
    ) : LectioError()

    fun toAppError(): AppError = when (this) {
        Offline, BackgroundDeferred -> AppError.Offline
        SessionExpired, InvalidCredentials, MissingCookies -> AppError.SessionExpired
        RobotDetection -> AppError.RobotDetection
        is Http -> AppError.Network(message = message)
        is Network -> AppError.Network(message = message, cause = cause)
        is Parse -> AppError.Parsing(message = message, cause = cause)
        is Unknown -> AppError.Unknown(message = message, cause = cause)
        is WriteOutcomeUnknown -> AppError.WriteOutcomeUnknown(reason = reason, cause = cause)
    }
}
