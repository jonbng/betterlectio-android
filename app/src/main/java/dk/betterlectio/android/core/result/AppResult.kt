package dk.betterlectio.android.core.result

/**
 * Lightweight result type for domain / repository layers.
 * Prefer over exceptions for expected Lectio failures (session, parse, offline).
 */
sealed class AppResult<out T> {
    /**
     * [stale] is set only when Lectio could not be reached and [data] is an older saved copy
     * (see [orStaleCopy]). A normal cache-first read is not stale.
     */
    data class Success<T>(val data: T, val stale: Stale? = null) : AppResult<T>()
    data class Failure(val error: AppError) : AppResult<Nothing>()

    val isSuccess: Boolean get() = this is Success
    val isFailure: Boolean get() = this is Failure

    fun getOrNull(): T? = (this as? Success)?.data

    /** The saved-copy marker of a [Success], or null (fresh data or a failure). */
    val staleOrNull: Stale? get() = (this as? Success)?.stale

    fun errorOrNull(): AppError? = (this as? Failure)?.error

    inline fun <R> map(transform: (T) -> R): AppResult<R> = when (this) {
        is Success -> Success(transform(data), stale)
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

/** Why an older saved copy is shown instead of a fresh page. */
enum class StaleReason {
    /** No connection (or the request never got an answer from the network). */
    OFFLINE,

    /** Connected, but Lectio answered 5xx or timed out. */
    UNAVAILABLE,
}

/**
 * Marks data as an older saved copy: [cachedAtMs] is when it was saved (epoch ms; 0 = unknown).
 */
data class Stale(val cachedAtMs: Long, val reason: StaleReason) {
    /** For screens that show the old copy with an error note instead of a banner. */
    fun toAppError(): AppError = when (reason) {
        StaleReason.OFFLINE -> AppError.Offline
        StaleReason.UNAVAILABLE -> AppError.Network()
    }

    companion object {
        private val HTTP_STATUS = Regex("""^HTTP (\d{3})$""")

        /**
         * May an older copy stand in after [error]? Only for the network or Lectio itself
         * being down (offline, I/O, timeout, 5xx). A logged-out or unauthorised session, a robot
         * check, a parse problem or a 4xx never shows the cache.
         */
        fun reasonFor(error: AppError): StaleReason? = when (error) {
            AppError.Offline -> StaleReason.OFFLINE
            is AppError.Network -> {
                val status = error.message?.trim()?.let { HTTP_STATUS.find(it) }
                    ?.groupValues?.get(1)?.toIntOrNull()
                when {
                    status != null -> if (status >= 500) StaleReason.UNAVAILABLE else null
                    error.cause.isTimeout() -> StaleReason.UNAVAILABLE
                    else -> StaleReason.OFFLINE
                }
            }
            else -> null
        }

        private fun Throwable?.isTimeout(): Boolean {
            var t = this
            var depth = 0
            while (t != null && depth < 8) {
                if (t is java.net.SocketTimeoutException || t is java.io.InterruptedIOException) return true
                t = t.cause
                depth++
            }
            return false
        }
    }
}

/**
 * After this failure, stand in with an older saved copy when the failure is the network's or
 * Lectio's (see [Stale.reasonFor]); a logged-out session always stays a failure. [cachedAtMs]
 * null means there is no copy. [read] parses the copy; a copy that fails to parse (or reads
 * null) keeps the failure.
 */
inline fun <T> AppResult.Failure.orStaleCopy(cachedAtMs: Long?, read: () -> T?): AppResult<T> {
    val reason = Stale.reasonFor(error) ?: return this
    if (cachedAtMs == null) return this
    val data = try {
        read()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    } ?: return this
    return AppResult.Success(data, Stale(cachedAtMs, reason))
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
