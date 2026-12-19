package dk.betterlectio.android.core.result

/**
 * Lightweight result type for domain / repository layers.
 * Prefer over exceptions for expected Lectio failures (session, parse, offline).
 */
sealed class AppResult<out T> {
    data class Success<T>(val data: T) : AppResult<T>()
    data class Failure(val error: AppError) : AppResult<Nothing>()

    val isSuccess: Boolean get() = this is Success
    val isFailure: Boolean get() = this is Failure

    fun getOrNull(): T? = (this as? Success)?.data

    fun errorOrNull(): AppError? = (this as? Failure)?.error

    inline fun <R> map(transform: (T) -> R): AppResult<R> = when (this) {
        is Success -> Success(transform(data))
        is Failure -> this
    }

    inline fun onSuccess(block: (T) -> Unit): AppResult<T> {
        if (this is Success) block(data)
        return this
    }

    inline fun onFailure(block: (AppError) -> Unit): AppResult<T> {
        if (this is Failure) block(error)
        return this
    }
}

sealed class AppError {
    /**
     * Stable telemetry code, sent as `failure_code`. Each subtype returns a
     * string literal: never derive it from a class name, which R8 renames on
     * every release build (`po`, `qo`, …). [ALL_CODES] lists them;
     * AppErrorCodeTest pins the mapping.
     */
    abstract val code: String

    data object Offline : AppError() {
        override val code: String get() = "offline"
    }

    data object SessionExpired : AppError() {
        override val code: String get() = "session_expired"
    }

    data object RobotDetection : AppError() {
        override val code: String get() = "robot"
    }

    data object Unauthorized : AppError() {
        override val code: String get() = "unauthorized"
    }

    data class Network(val message: String? = null, val cause: Throwable? = null) : AppError() {
        override val code: String get() = "network"
    }

    data class Parsing(val message: String, val cause: Throwable? = null) : AppError() {
        override val code: String get() = "parsing"
    }

    data class Unknown(val message: String? = null, val cause: Throwable? = null) : AppError() {
        override val code: String get() = "unknown"
    }

    /**
     * A write (message, reply, reason…) was sent but its outcome is unknown: it may have
     * landed. Never offer a blind retry — check (re-read) first.
     */
    data class WriteOutcomeUnknown(val reason: String? = null, val cause: Throwable? = null) : AppError() {
        override val code: String get() = "write_unknown"
    }

    companion object {
        /** Every [code] value. Dashboards and alerts match on these; never rename one. */
        val ALL_CODES: Set<String> = setOf(
            "offline", "session_expired", "robot", "unauthorized",
            "network", "parsing", "unknown", "write_unknown",
        )
    }
}

inline fun <T> appRunCatching(block: () -> T): AppResult<T> = try {
    AppResult.Success(block())
} catch (t: Throwable) {
    AppResult.Failure(AppError.Unknown(t.message, t))
}
