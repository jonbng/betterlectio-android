package dk.betterlectio.android.ui.session

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** When the day-26 heads-up was last shown (one timestamp, not per student, no secrets). */
interface SessionLifetimePromptStore {
    fun lastShownAtMs(): Long?
    fun markShown(atMs: Long)
}

@Singleton
class SharedPrefsSessionLifetimePromptStore @Inject constructor(
    @ApplicationContext context: Context,
) : SessionLifetimePromptStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    override fun lastShownAtMs(): Long? = prefs.getLong(KEY_LAST_SHOWN, 0L).takeIf { it > 0L }

    override fun markShown(atMs: Long) {
        prefs.edit { putLong(KEY_LAST_SHOWN, atMs) }
    }

    private companion object {
        const val PREFS_FILE = "session_lifetime_prompt"
        const val KEY_LAST_SHOWN = "last_shown_at"
    }
}

class InMemorySessionLifetimePromptStore : SessionLifetimePromptStore {
    @Volatile private var lastShown: Long? = null
    override fun lastShownAtMs(): Long? = lastShown
    override fun markShown(atMs: Long) {
        lastShown = atMs
    }
}
