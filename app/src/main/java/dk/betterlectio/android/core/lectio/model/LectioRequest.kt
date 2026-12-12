package dk.betterlectio.android.core.lectio.model

import okhttp3.HttpUrl

data class LectioRequest(
    val url: HttpUrl,
    val method: String = "GET",
    val body: ByteArray? = null,
    val headers: Map<String, String> = emptyMap(),
    val priority: FetchPriority = FetchPriority.Important,
    /** When set, engine re-reads credentials from store before each attempt. */
    val studentId: String? = null,
    /**
     * Whether the engine may transparently re-send this request after a timeout, dropped
     * connection, robot page or 5xx. Only true for GET/HEAD by default: a POST that timed out
     * may already have landed (sent message, saved reason, handed-in file), so re-sending it
     * would double-write. Pure navigation postbacks (open folder/thread) may opt in.
     */
    val idempotent: Boolean = method.equals("GET", ignoreCase = true) ||
        method.equals("HEAD", ignoreCase = true),
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LectioRequest) return false
        return url == other.url &&
            method == other.method &&
            body.contentEquals(other.body) &&
            headers == other.headers &&
            priority == other.priority &&
            studentId == other.studentId &&
            idempotent == other.idempotent
    }

    override fun hashCode(): Int {
        var result = url.hashCode()
        result = 31 * result + method.hashCode()
        result = 31 * result + (body?.contentHashCode() ?: 0)
        result = 31 * result + headers.hashCode()
        result = 31 * result + priority.hashCode()
        result = 31 * result + (studentId?.hashCode() ?: 0)
        result = 31 * result + idempotent.hashCode()
        return result
    }
}
