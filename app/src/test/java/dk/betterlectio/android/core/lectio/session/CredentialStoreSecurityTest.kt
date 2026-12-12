package dk.betterlectio.android.core.lectio.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Structural check that EncryptedCredentialStore fails closed (no plaintext fallback),
 * recovers from a corrupted store instead of crashing, and commits writes synchronously.
 */
class CredentialStoreSecurityTest {

    @Test
    fun encrypted_store_source_refuses_plaintext_fallback() {
        val candidates = listOf(
            "src/main/java/dk/betterlectio/android/core/lectio/session/CredentialStore.kt",
            "app/src/main/java/dk/betterlectio/android/core/lectio/session/CredentialStore.kt",
            "../app/src/main/java/dk/betterlectio/android/core/lectio/session/CredentialStore.kt",
        )
        val file = candidates.map { File(it) }.firstOrNull { it.exists() }
            ?: error("CredentialStore.kt not found from ${System.getProperty("user.dir")}")
        val src = file.readText()
        assertFalse(
            "must not fall back to MODE_PRIVATE plaintext prefs",
            src.contains("_fallback") && src.contains("MODE_PRIVATE") &&
                src.contains("falling back to private prefs"),
        )
        assertFalse(
            "must never open plaintext SharedPreferences for credentials",
            src.contains("getSharedPreferences(") || src.contains("MODE_PRIVATE"),
        )
        assertTrue(
            "must document the fail-closed policy",
            src.contains("refusing plaintext fallback"),
        )
        assertTrue(
            "corrupted store must be reset (logged out), not crash at launch",
            src.contains("deleteSharedPreferences(PREFS_FILE)") && !src.contains("throw IllegalStateException"),
        )
        assertTrue(
            "credential writes must be synchronous (commit), not apply()/edit {}",
            src.contains(".commit()") && !src.contains(".apply()") && !src.contains("prefs.edit {"),
        )
    }

    @Test
    fun in_memory_store_round_trips_for_tests() {
        val store = InMemoryCredentialStore()
        val creds = dk.betterlectio.android.core.lectio.model.LectioCredentials(
            autologinkey = "A",
            sessionId = "S",
        )
        store.saveCredentials(creds, "42")
        assertTrue(store.loadCredentials("42")!!.autologinkey == "A")
        store.deleteCredentials("42")
        assertTrue(store.loadCredentials("42") == null)
    }
}
