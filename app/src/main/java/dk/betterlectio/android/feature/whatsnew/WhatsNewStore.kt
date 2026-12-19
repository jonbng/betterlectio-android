package dk.betterlectio.android.feature.whatsnew

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** One version in the bundled changelog (`res/raw/whats_new.json`). */
@Serializable
data class WhatsNewEntry(
    val version: String,
    /** ISO date of the release ("2026-12-19"); display only. */
    val date: String = "",
    val bullets: List<String>,
)

/** Parses the bundled changelog; a broken file means "nothing to show", never a crash. */
object WhatsNewCatalog {
    private val json = Json { ignoreUnknownKeys = true }

    /** Entries with a valid version and at least one bullet, newest first. */
    fun parse(raw: String): List<WhatsNewEntry> = runCatching {
        json.decodeFromString<List<WhatsNewEntry>>(raw)
    }.getOrDefault(emptyList())
        .map { entry -> entry.copy(bullets = entry.bullets.map { it.trim() }.filter { it.isNotEmpty() }) }
        .filter { AppVersion.parse(it.version) != null && it.bullets.isNotEmpty() }
        .sortedWith { a, b -> AppVersion.compare(b.version, a.version) }

    fun dateOf(entry: WhatsNewEntry): LocalDate? =
        runCatching { LocalDate.parse(entry.date.trim()) }.getOrNull()
}

/** Dotted numeric versions ("1.0.9"); build suffixes ("1.0.9-debug", "1.0.9-admin") are ignored. */
object AppVersion {
    fun normalize(raw: String): String = raw.trim().substringBefore('-').substringBefore(' ')

    fun parse(raw: String): List<Int>? {
        val parts = normalize(raw).split('.')
        if (parts.isEmpty() || parts.any { it.isEmpty() }) return null
        return parts.map { it.toIntOrNull() ?: return null }
    }

    /** Negative when [a] is older than [b]; unparsable versions sort first. */
    fun compare(a: String, b: String): Int {
        val pa = parse(a) ?: return if (parse(b) == null) 0 else -1
        val pb = parse(b) ?: return 1
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val d = pa.getOrElse(i) { 0 } - pb.getOrElse(i) { 0 }
            if (d != 0) return d
        }
        return 0
    }
}

/**
 * When "Nyt i BetterLectio" shows (pure, unit-tested).
 *
 * - Fresh install: remember the current version silently.
 * - Update from a version that already remembered one: every entry newer than it, up to the
 *   installed version (a student who skipped versions sees all of them).
 * - Update from a version before this sheet existed (nothing remembered, but the app was
 *   updated rather than installed): only the installed version's entry.
 * - Never on a day the rating or referral prompt was shown; it waits for another day.
 */
object WhatsNewPolicy {
    sealed interface Decision {
        /** Store [version] as seen without showing anything. */
        data class RecordSilently(val version: String) : Decision
        data class Show(val version: String, val entries: List<WhatsNewEntry>) : Decision

        /** Due, but not today; nothing is stored. */
        data object Postpone : Decision
        data object UpToDate : Decision
    }

    fun decide(
        installedVersion: String,
        lastSeenVersion: String?,
        freshInstall: Boolean,
        catalog: List<WhatsNewEntry>,
        today: LocalDate,
        otherPromptShownOn: List<LocalDate?>,
    ): Decision {
        val current = AppVersion.normalize(installedVersion)
        if (AppVersion.parse(current) == null) return Decision.UpToDate
        if (lastSeenVersion == null && freshInstall) return Decision.RecordSilently(current)
        if (lastSeenVersion != null && AppVersion.compare(lastSeenVersion, current) >= 0) {
            // Same version, or a downgrade: remember what is installed now.
            return if (AppVersion.normalize(lastSeenVersion) == current) {
                Decision.UpToDate
            } else {
                Decision.RecordSilently(current)
            }
        }
        val entries = catalog.filter { entry ->
            val notNewerThanInstalled = AppVersion.compare(entry.version, current) <= 0
            val unseen = if (lastSeenVersion == null) {
                AppVersion.compare(entry.version, current) == 0
            } else {
                AppVersion.compare(entry.version, lastSeenVersion) > 0
            }
            notNewerThanInstalled && unseen
        }
        if (entries.isEmpty()) return Decision.RecordSilently(current)
        if (otherPromptShownOn.any { it == today }) return Decision.Postpone
        return Decision.Show(current, entries)
    }
}

private val Context.whatsNewDataStore: DataStore<Preferences> by preferencesDataStore(name = "bl_whats_new")

/** Last version whose "Nyt i BetterLectio" the student has seen, and the day it last showed. */
@Singleton
class WhatsNewStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val store = context.applicationContext.whatsNewDataStore

    suspend fun lastSeenVersion(): String? = store.data.first()[KEY_LAST_SEEN]

    /** Epoch day the sheet last showed; the rating and referral prompts skip that day. */
    suspend fun lastShownOn(): LocalDate? =
        store.data.first()[KEY_SHOWN_ON]?.let { runCatching { LocalDate.ofEpochDay(it) }.getOrNull() }

    suspend fun markSeen(version: String) {
        store.edit { it[KEY_LAST_SEEN] = version }
    }

    suspend fun markShown(version: String, today: LocalDate) {
        store.edit {
            it[KEY_LAST_SEEN] = version
            it[KEY_SHOWN_ON] = today.toEpochDay()
        }
    }

    private companion object {
        val KEY_LAST_SEEN = stringPreferencesKey("last_seen_version")
        val KEY_SHOWN_ON = longPreferencesKey("last_shown_epoch_day")
    }
}
