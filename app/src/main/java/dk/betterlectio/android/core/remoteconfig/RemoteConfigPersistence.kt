package dk.betterlectio.android.core.remoteconfig

import android.content.Context

/** Last good payload, so a cold start honours a kill rule before the first fetch returns. */
data class PersistedRemoteConfig(val body: String, val fetchedAtMs: Long)

interface RemoteConfigPersistence {
    fun load(): PersistedRemoteConfig?
    fun save(value: PersistedRemoteConfig)
    fun clear()
}

class InMemoryRemoteConfigPersistence(private var value: PersistedRemoteConfig? = null) : RemoteConfigPersistence {
    override fun load(): PersistedRemoteConfig? = value
    override fun save(value: PersistedRemoteConfig) {
        this.value = value
    }
    override fun clear() {
        value = null
    }
}

/** Small SharedPreferences file of its own; any read/write error just means "nothing cached". */
class SharedPrefsRemoteConfigPersistence(context: Context) : RemoteConfigPersistence {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun load(): PersistedRemoteConfig? = runCatching {
        val body = prefs.getString(KEY_BODY, null) ?: return null
        val fetchedAt = prefs.getLong(KEY_FETCHED_AT, 0L)
        if (fetchedAt <= 0L) null else PersistedRemoteConfig(body, fetchedAt)
    }.getOrNull()

    override fun save(value: PersistedRemoteConfig) {
        runCatching {
            prefs.edit()
                .putString(KEY_BODY, value.body)
                .putLong(KEY_FETCHED_AT, value.fetchedAtMs)
                .apply()
        }
    }

    override fun clear() {
        runCatching { prefs.edit().clear().apply() }
    }

    private companion object {
        const val PREFS = "remote_config_v1"
        const val KEY_BODY = "body"
        const val KEY_FETCHED_AT = "fetched_at"
    }
}
