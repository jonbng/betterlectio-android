package dk.betterlectio.android.core.remoteconfig

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/** What the app currently believes, plus how it got there (for telemetry and tests). */
data class RemoteConfigSnapshot(
    val config: RemoteConfig,
    /** When the server last confirmed [config]; null = never (no rules). */
    val fetchedAtMs: Long?,
    /** `none`, `cached`, `ok`, `missing`, `malformed:<reason>` or `failed:<reason>`. */
    val lastOutcome: String,
) {
    companion object {
        val EMPTY = RemoteConfigSnapshot(RemoteConfig.EMPTY, fetchedAtMs = null, lastOutcome = "none")
    }
}

/**
 * Holds the Android remote config: fetched with a [TTL_MS] TTL plus a refresh when the app comes
 * to the foreground (at most every [FOREGROUND_MIN_INTERVAL_MS]).
 *
 * Fail-open rules:
 * - [FetchResult.Missing] (RPC not deployed) and [FetchResult.Malformed] clear all rules at once.
 * - [FetchResult.Failed] (offline, timeout, 5xx) keeps the last good config, but only while it is
 *   younger than [MAX_STALE_MS]; with no previous config it means "no rules". A kill rule should
 *   not flicker off during a network blip, and every rule still stops at its own `expiresAt`.
 * - Staleness and expiry are evaluated on every lookup, so an old config ages out on its own.
 */
class RemoteKillSwitch(
    private val source: RemoteConfigSource,
    private val persistence: RemoteConfigPersistence,
    appVersionName: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val appVersion: AppVersion? = AppVersion.parseAppVersion(appVersionName)
    private val versionParam: String = appVersion?.toString() ?: appVersionName.take(32)

    private val _snapshot = MutableStateFlow(restore())
    val snapshot: StateFlow<RemoteConfigSnapshot> = _snapshot.asStateFlow()

    private val mutex = Mutex()

    @Volatile
    private var lastAttemptMs: Long? = null

    /** TTL refresh: a no-op when the last attempt is younger than [TTL_MS]. */
    suspend fun refreshIfStale() = refresh(minIntervalMs = TTL_MS)

    /** App came to the foreground: refresh unless we just did. */
    suspend fun onForeground() = refresh(minIntervalMs = FOREGROUND_MIN_INTERVAL_MS)

    /** Returns true when a network attempt was made. Never throws (except cancellation). */
    suspend fun refresh(minIntervalMs: Long): Boolean {
        if (!isDue(minIntervalMs)) return false
        return mutex.withLock {
            if (!isDue(minIntervalMs)) return@withLock false
            lastAttemptMs = clock()
            val result = try {
                source.fetch(RemoteConfigParser.PLATFORM, versionParam)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FetchResult.Failed("exception")
            }
            apply(result)
            true
        }
    }

    /**
     * The rule that turns [pageKey] into the "Åbn i Lectio" fallback for a student at [schoolId],
     * or null to render normally.
     */
    fun nativeRuleFor(pageKey: String, schoolId: Int?): RemoteRule? {
        val now = clock()
        val config = effectiveConfig(_snapshot.value, now)
        return RemoteRuleMatcher.nativeRuleFor(
            config = config,
            pageKey = pageKey,
            context = RemoteRuleContext(appVersion = appVersion, schoolId = schoolId, nowMs = now),
        )
    }

    /** Age of the config behind a decision, bucketed for telemetry (`rc_age_bucket`). */
    fun ageBucket(): String {
        val fetchedAt = _snapshot.value.fetchedAtMs ?: return "none"
        val ageMs = (clock() - fetchedAt).coerceAtLeast(0L)
        return when {
            ageMs < 15 * MINUTE_MS -> "lt15m"
            ageMs < 60 * MINUTE_MS -> "lt1h"
            ageMs < 6 * 60 * MINUTE_MS -> "lt6h"
            ageMs < 24 * 60 * MINUTE_MS -> "lt24h"
            else -> "gte24h"
        }
    }

    private fun isDue(minIntervalMs: Long): Boolean {
        val last = lastAttemptMs ?: return true
        val now = clock()
        // Wall clock moved backwards: refresh rather than trusting the old stamp.
        return now < last || now - last >= minIntervalMs
    }

    private fun apply(result: FetchResult) {
        val now = clock()
        when (result) {
            is FetchResult.Ok -> {
                _snapshot.value = RemoteConfigSnapshot(result.config, fetchedAtMs = now, lastOutcome = "ok")
                persistence.save(PersistedRemoteConfig(result.body, now))
            }
            FetchResult.Missing -> clear(now, "missing")
            is FetchResult.Malformed -> clear(now, "malformed:${result.reason}")
            is FetchResult.Failed -> {
                // Keep the last good config; effectiveConfig() ages it out after MAX_STALE_MS.
                _snapshot.value = _snapshot.value.copy(lastOutcome = "failed:${result.reason}")
                Timber.d("Remote config fetch failed (%s); keeping last good config", result.reason)
            }
        }
    }

    private fun clear(now: Long, outcome: String) {
        _snapshot.value = RemoteConfigSnapshot(RemoteConfig.EMPTY, fetchedAtMs = now, lastOutcome = outcome)
        persistence.clear()
    }

    private fun restore(): RemoteConfigSnapshot {
        val persisted = runCatching { persistence.load() }.getOrNull() ?: return RemoteConfigSnapshot.EMPTY
        val now = clock()
        if (!isFresh(persisted.fetchedAtMs, now)) {
            persistence.clear()
            return RemoteConfigSnapshot.EMPTY
        }
        return when (val parsed = RemoteConfigParser.parse(persisted.body)) {
            is RemoteConfigParser.Result.Parsed ->
                RemoteConfigSnapshot(parsed.config, fetchedAtMs = persisted.fetchedAtMs, lastOutcome = "cached")
            is RemoteConfigParser.Result.Malformed -> {
                persistence.clear()
                RemoteConfigSnapshot.EMPTY
            }
        }
    }

    companion object {
        private const val MINUTE_MS = 60_000L
        const val TTL_MS = 10 * MINUTE_MS
        const val FOREGROUND_MIN_INTERVAL_MS = MINUTE_MS
        /** Same as the extension's REMOTE_CONFIG_MAX_STALE_MS. */
        const val MAX_STALE_MS = 3 * 24 * 60 * MINUTE_MS
        /** A fetchedAt this far in the future means the clock jumped; don't trust the config. */
        private const val MAX_FUTURE_SKEW_MS = 24 * 60 * MINUTE_MS

        internal fun isFresh(fetchedAtMs: Long, now: Long): Boolean =
            fetchedAtMs - now <= MAX_FUTURE_SKEW_MS && now - fetchedAtMs <= MAX_STALE_MS

        internal fun effectiveConfig(snapshot: RemoteConfigSnapshot, now: Long): RemoteConfig {
            val fetchedAt = snapshot.fetchedAtMs ?: return RemoteConfig.EMPTY
            return if (isFresh(fetchedAt, now)) snapshot.config else RemoteConfig.EMPTY
        }
    }
}
