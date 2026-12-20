package dk.betterlectio.android.core.cache

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton

/**
 * File-backed string cache for Lectio HTML/JSON payloads (offline-readable).
 */
@Singleton
class SimpleCache internal constructor(
    private val dir: File,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(File(context.filesDir, "lectio_cache"))

    init {
        dir.mkdirs()
    }

    fun put(key: String, value: String) {
        safeFile(key).writeText(value)
    }

    fun get(key: String): String? {
        val f = safeFile(key)
        if (!f.exists()) return null
        return f.readText()
    }

    fun getWithMeta(key: String): CachedValue? {
        val f = safeFile(key)
        if (!f.exists()) return null
        return CachedValue(f.readText(), f.lastModified())
    }

    fun freshness(
        key: String,
        maxAge: Duration,
        nowMs: Long = System.currentTimeMillis(),
    ): CacheFreshness = getWithMeta(key)?.freshness(maxAge, nowMs) ?: CacheFreshness.MISSING

    fun remove(key: String) {
        safeFile(key).delete()
    }

    /** Drop every entry whose key starts with [prefix] (e.g. all weeks of one student). */
    fun removeByPrefix(prefix: String) {
        val safePrefix = sanitize(prefix)
        dir.listFiles()?.filter { it.name.startsWith(safePrefix) }?.forEach { it.delete() }
    }

    fun clearAll() {
        dir.listFiles()?.forEach { it.deleteRecursively() }
    }

    private fun sanitize(key: String): String = key.replace(Regex("[^a-zA-Z0-9._-]"), "_")

    private fun safeFile(key: String): File {
        return File(dir, sanitize(key))
    }
}

data class CachedValue(val value: String, val updatedAtMs: Long)

enum class CacheFreshness {
    FRESH,
    STALE,
    MISSING,
}

fun CachedValue.freshness(
    maxAge: Duration,
    nowMs: Long = System.currentTimeMillis(),
): CacheFreshness {
    val ageMs = nowMs - updatedAtMs
    return if (updatedAtMs > 0L && ageMs >= 0L && ageMs < maxAge.toMillis()) {
        CacheFreshness.FRESH
    } else {
        CacheFreshness.STALE
    }
}

object CachePolicy {
    val MAIN_DATA: Duration = Duration.ofMinutes(5)
    val MUTABLE_DETAIL: Duration = Duration.ofMinutes(5)
    val STUDY_PLAN_DETAIL: Duration = Duration.ofHours(1)
    val DIRECTORY: Duration = Duration.ofHours(24)
}
