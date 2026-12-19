package dk.betterlectio.android.feature.documents

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import dk.betterlectio.android.feature.attachments.AttachmentCache
import timber.log.Timber
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Writes the demo's files into the attachment cache, so tapping one in the demo opens a real
 * file in the system viewer without any request (the attachment download finds it cached).
 */
@Singleton
class DemoDocumentFiles @Inject constructor(
    private val cache: AttachmentCache,
) {
    /** True when [file] is in the attachment cache now. */
    fun prepare(file: DocumentFile): Boolean {
        if (!DemoDocuments.isDemoFile(file)) return false
        if (cache.find(file.url) != null) return true
        return try {
            val bytes = if (file.extension == "pdf") pdf(file) else text(file).toByteArray(Charsets.UTF_8)
            cache.put(file.url, file.name, bytes)
            cache.find(file.url) != null
        } catch (e: Exception) {
            Timber.w(e, "Demo document could not be written")
            false
        }
    }

    private fun text(file: DocumentFile): String = buildString {
        appendLine(file.name.substringBeforeLast('.'))
        appendLine()
        appendLine("Det her er en demofil fra BetterLectio.")
        appendLine("Med din egen Lectio-konto åbner du holdets rigtige dokumenter på samme måde.")
    }

    private fun pdf(file: DocumentFile): ByteArray {
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            val title = Paint().apply {
                isAntiAlias = true
                textSize = 26f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val body = Paint().apply {
                isAntiAlias = true
                textSize = 14f
            }
            page.canvas.drawText(file.name.substringBeforeLast('.'), 56f, 96f, title)
            var y = 140f
            for (line in text(file).lines().drop(2).filter { it.isNotBlank() }) {
                page.canvas.drawText(line, 56f, y, body)
                y += 22f
            }
            document.finishPage(page)
            return ByteArrayOutputStream().use { out ->
                document.writeTo(out)
                out.toByteArray()
            }
        } finally {
            document.close()
        }
    }
}
