package dk.betterlectio.android.feature.attachments

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Disk cache for authenticated Lectio downloads under `cacheDir/attachments/`.
 *
 * Layout: `attachments/<sha256-of-url>/<sanitized-display-name>`, so a re-open is O(1) by URL
 * and the file the viewer, "Gem" and "Del" see carries its real name.
 *
 * Older builds wrote `attachments/<sha256>__<name>` flat. [find] still reads those and moves
 * them into the new layout on that access. `file_paths.xml` shares `attachments/` as a prefix,
 * so the per-file folders need no FileProvider change.
 */
@Singleton
class AttachmentCache {
    private val dir: File

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        File(context.cacheDir, "attachments").apply { mkdirs() },
    )

    /** Test / explicit directory constructor. */
    constructor(directory: File) {
        dir = directory.apply { mkdirs() }
    }

    fun keyFor(url: String): String = sha256Hex(url.trim())

    fun find(url: String): File? {
        val key = keyFor(url)
        val folder = File(dir, key)
        folder.listFiles()
            ?.firstOrNull { it.isFile && it.length() > 0L }
            ?.let { return it }
        return legacyFile(key)?.let { moveLegacy(key, it) }
    }

    fun put(url: String, displayName: String, bytes: ByteArray): File {
        val key = keyFor(url)
        val safeName = AttachmentMime.sanitizeFileName(displayName).ifBlank { "fil" }
        // The OS may clear cacheDir (and this folder) while the app runs.
        val folder = File(dir, key).apply { mkdirs() }
        val target = File(folder, safeName)
        folder.listFiles()?.filter { it != target }?.forEach { it.deleteRecursively() }
        legacyFiles(key).forEach { it.delete() }
        target.writeBytes(bytes)
        evictIfNeeded()
        return target
    }

    fun clear() {
        try {
            dir.listFiles()?.forEach { it.deleteRecursively() }
            Timber.i("Attachment cache cleared")
        } catch (e: Exception) {
            Timber.w(e, "Attachment cache clear failed")
        }
    }

    /** Oldest first until both limits hold. One entry is one cached download. */
    fun evictIfNeeded(
        maxBytes: Long = MAX_BYTES,
        maxFiles: Int = MAX_FILES,
    ) {
        val entries = dir.listFiles()
            ?.mapNotNull { entry ->
                when {
                    entry.isFile -> Entry(entry, entry.length(), entry.lastModified())
                    entry.isDirectory -> {
                        val files = entry.listFiles()?.filter { it.isFile }.orEmpty()
                        if (files.isEmpty()) {
                            entry.delete()
                            null
                        } else {
                            Entry(entry, files.sumOf { it.length() }, files.maxOf { it.lastModified() })
                        }
                    }
                    else -> null
                }
            }
            ?.sortedBy { it.modified }
            ?: return
        var total = entries.sumOf { it.bytes }
        var count = entries.size
        val queue = ArrayDeque(entries)
        while (queue.isNotEmpty() && (total > maxBytes || count > maxFiles)) {
            val victim = queue.removeFirst()
            total -= victim.bytes
            count--
            victim.path.deleteRecursively()
        }
    }

    private data class Entry(val path: File, val bytes: Long, val modified: Long)

    private fun legacyFiles(key: String): List<File> =
        dir.listFiles()?.filter { it.isFile && it.name.startsWith(key + LEGACY_SEP) }.orEmpty()

    private fun legacyFile(key: String): File? = legacyFiles(key).firstOrNull { it.length() > 0L }

    /** Moves a flat `<sha>__<name>` file into `<sha>/<name>`; the old file if the move fails. */
    private fun moveLegacy(key: String, legacy: File): File {
        val name = AttachmentMime.sanitizeFileName(legacy.name.removePrefix(key + LEGACY_SEP))
            .ifBlank { "fil" }
        return try {
            val folder = File(dir, key).apply { mkdirs() }
            val target = File(folder, name)
            if (legacy.renameTo(target)) {
                legacyFiles(key).forEach { it.delete() }
                target
            } else {
                legacy
            }
        } catch (e: Exception) {
            Timber.w(e, "Legacy attachment could not be moved")
            legacy
        }
    }

    companion object {
        /** Separator of the old flat layout, `<sha256>__<name>`. */
        const val LEGACY_SEP = "__"
        const val MAX_BYTES = 50L * 1024L * 1024L
        const val MAX_FILES = 100

        /** The display name a cached [file] was stored under (both layouts). */
        fun storedName(file: File): String {
            val name = file.name
            val legacyPrefix = Regex("^[0-9a-f]{64}${Regex.escape(LEGACY_SEP)}")
            return legacyPrefix.find(name)?.let { name.substring(it.range.last + 1) } ?: name
        }

        fun sha256Hex(input: String): String {
            val dig = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return dig.joinToString("") { "%02x".format(it) }
        }
    }
}
