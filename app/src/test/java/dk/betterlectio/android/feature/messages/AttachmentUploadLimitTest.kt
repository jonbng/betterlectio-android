package dk.betterlectio.android.feature.messages

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class AttachmentUploadLimitTest {
    @Test
    fun smallFileIsReadWhole() {
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        val read = AttachmentUploadLimit.readBounded(ByteArrayInputStream(bytes), maxBytes = 1_000_000)
        assertTrue(read is AttachmentUploadLimit.Read.Ok)
        assertArrayEquals(bytes, (read as AttachmentUploadLimit.Read.Ok).bytes)
    }

    @Test
    fun fileExactlyAtLimitIsAllowed() {
        val read = AttachmentUploadLimit.readBounded(ByteArrayInputStream(ByteArray(1024)), maxBytes = 1024)
        assertTrue(read is AttachmentUploadLimit.Read.Ok)
    }

    @Test
    fun oversizedStreamStopsEarlyWithoutReadingEverything() {
        // Regression: a 181 MB attachment was read whole and threw OutOfMemoryError.
        val stream = EndlessStream()
        val read = AttachmentUploadLimit.readBounded(stream, maxBytes = 1_000_000)
        assertEquals(AttachmentUploadLimit.Read.TooLarge, read)
        assertTrue(stream.served < 2_000_000)
    }

    @Test
    fun knownSizeCheck() {
        assertFalse(AttachmentUploadLimit.isTooLarge(null))
        assertFalse(AttachmentUploadLimit.isTooLarge(AttachmentUploadLimit.MAX_BYTES))
        assertTrue(AttachmentUploadLimit.isTooLarge(AttachmentUploadLimit.MAX_BYTES + 1))
        assertTrue(AttachmentUploadLimit.isTooLarge(181L * 1024 * 1024))
    }

    @Test
    fun messageIsDanishAndNamesTheFile() {
        val msg = AttachmentUploadLimit.tooLargeMessage("video.mp4")
        assertTrue(msg.contains("video.mp4"))
        assertTrue(msg.contains("for stor"))
        assertTrue(msg.contains("50 MB"))
        assertTrue(msg.contains("ikke sendt"))
    }

    /** Stream that never ends; counts how much was handed out. */
    private class EndlessStream : InputStream() {
        var served = 0L
        override fun read(): Int {
            served++
            return 0
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            served += len
            return len
        }
    }
}
