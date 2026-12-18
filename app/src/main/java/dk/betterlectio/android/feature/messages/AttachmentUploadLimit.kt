package dk.betterlectio.android.feature.messages

import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Size guard for files attached to Lectio messages.
 *
 * Attachments are read fully into memory before upload. Without a limit a
 * large file (181 MB in production) threw OutOfMemoryError, which
 * `catch (Exception)` does not catch, and crashed the app. Lectio rejects
 * uploads well below that (HTTP 413), so nothing larger than [MAX_BYTES] is
 * read at all; the extension uses the same 50 MB ceiling.
 */
object AttachmentUploadLimit {
    const val MAX_BYTES: Long = 50L * 1024L * 1024L
    private const val MAX_MB = MAX_BYTES / (1024L * 1024L)

    sealed interface Read {
        data class Ok(val bytes: ByteArray) : Read
        data object TooLarge : Read
        data object Unreadable : Read
    }

    /** True when a known size is over the limit. Unknown sizes are checked while reading. */
    fun isTooLarge(sizeBytes: Long?): Boolean = sizeBytes != null && sizeBytes > MAX_BYTES

    fun tooLargeMessage(displayName: String): String =
        "Filen \"$displayName\" er for stor. Lectio tager kun imod filer på op til $MAX_MB MB. Beskeden er ikke sendt."

    fun unreadableMessage(displayName: String): String =
        "Kunne ikke læse fil: $displayName"

    /**
     * Read at most [maxBytes] from [input]. Stops as soon as the stream is
     * longer, so a file whose size the provider did not report still never
     * fills memory.
     */
    fun readBounded(input: InputStream, maxBytes: Long = MAX_BYTES): Read {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > maxBytes) return Read.TooLarge
            out.write(buffer, 0, n)
        }
        return Read.Ok(out.toByteArray())
    }
}
