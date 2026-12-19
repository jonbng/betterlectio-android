package dk.betterlectio.android.feature.messages

import android.content.Context
import android.content.SharedPreferences

/**
 * Tiny key-value seam for the message draft store and outbox, so both stay plain JVM code
 * that unit tests can drive with an in-memory map (and "kill the process" by building a new
 * store on the same map).
 */
interface MessageLocalStorage {
    fun get(key: String): String?

    /** Writes or (with a null value) removes [key]. */
    fun put(key: String, value: String?)

    /**
     * Like [put], but the write has reached disk when this returns. Used before a send leaves
     * the phone, so a process death right after still finds the "sending" record.
     */
    fun putDurably(key: String, value: String?) = put(key, value)

    fun keys(): Set<String>
}

/** App-private SharedPreferences. Not part of the offline caches, so a session wipe keeps it. */
class SharedPrefsMessageStorage(context: Context, name: String) : MessageLocalStorage {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun get(key: String): String? = prefs.getString(key, null)

    override fun put(key: String, value: String?) {
        val editor = prefs.edit()
        if (value == null) editor.remove(key) else editor.putString(key, value)
        editor.apply()
    }

    override fun putDurably(key: String, value: String?) {
        val editor = prefs.edit()
        if (value == null) editor.remove(key) else editor.putString(key, value)
        editor.commit()
    }

    override fun keys(): Set<String> = prefs.all.keys.toSet()
}
