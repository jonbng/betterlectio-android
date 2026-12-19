package dk.betterlectio.android.core.lectio.session

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.GeneralSecurityException
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException

/**
 * EncryptedCredentialStore against a fake prefs/AEAD layer: a blip must never delete the
 * session, only undecryptable data may be wiped, and a failed commit keeps the newest value.
 */
class CredentialStoreResilienceTest {

    private val reports = mutableListOf<CredentialStoreErrorKind>()
    private val sleeps = mutableListOf<Long>()
    private var nowMs = 1_000L

    private fun store(backend: FakeBackend) = EncryptedCredentialStore(
        backend = backend,
        reporter = { reports += it },
        sleeper = { sleeps += it; nowMs += it },
        clockMs = { nowMs },
    )

    // --- transient errors -------------------------------------------------------------------

    @Test
    fun transient_open_error_retries_with_backoff_and_never_wipes() {
        val backend = FakeBackend(disk = mutableMapOf("secret_feed" to "TOKEN"))
        backend.openFailures += KeyStoreException("Keystore busy")
        backend.openFailures += ProviderException("Keystore operation failed")

        val value = store(backend).loadSecret("feed")

        assertEquals("TOKEN", value)
        assertEquals(listOf(50L, 200L), sleeps)
        assertEquals(0, backend.resets)
        assertEquals(listOf(CredentialStoreErrorKind.TRANSIENT, CredentialStoreErrorKind.TRANSIENT), reports)
    }

    @Test
    fun keystore_down_for_all_attempts_stays_memory_only_then_recovers_without_deleting() {
        val backend = FakeBackend(disk = mutableMapOf("secret_feed" to "TOKEN"))
        repeat(4) { backend.openFailures += KeyStoreException("Keystore unavailable") }
        val s = store(backend)

        assertNull("unknown while the Keystore is down", s.loadSecret("feed"))
        assertEquals(listOf(50L, 200L, 800L), sleeps)
        assertEquals(0, backend.resets)
        assertEquals("disk copy untouched", "TOKEN", backend.disk["secret_feed"])

        // Keystore is back: the next access reads the untouched disk copy.
        assertEquals("TOKEN", s.loadSecret("feed"))
        assertEquals(0, backend.resets)
    }

    @Test
    fun within_cooldown_a_failing_store_gets_one_attempt_per_access_not_the_full_ladder() {
        val backend = FakeBackend()
        repeat(5) { backend.openFailures += KeyStoreException("down") }
        val s = store(backend)

        s.loadSecret("a")
        assertEquals(listOf(50L, 200L, 800L), sleeps)
        sleeps.clear()
        s.loadSecret("b")
        assertTrue("no sleeping while cooling down", sleeps.isEmpty())
        assertEquals(5, backend.opens)
    }

    @Test
    fun transient_read_error_keeps_memory_value_and_disk() {
        val backend = FakeBackend(disk = mutableMapOf("secret_feed" to "TOKEN"))
        val s = store(backend)
        assertEquals("TOKEN", s.loadSecret("feed"))

        // Later reads are served from memory; a broken disk can't log the student out.
        backend.prefs.getFailures += SecurityException("Keystore busy", KeyStoreException("busy"))
        assertEquals("TOKEN", s.loadSecret("feed"))
        assertEquals(0, backend.resets)
    }

    // --- permanent errors -------------------------------------------------------------------

    @Test
    fun aead_bad_tag_on_read_wipes_the_store() {
        val backend = FakeBackend(disk = mutableMapOf("secret_feed" to "CIPHERTEXT_FROM_OLD_KEY"))
        // EncryptedSharedPreferences wraps decryption failures in SecurityException.
        backend.prefs.getFailures += SecurityException(
            "Could not decrypt value.",
            GeneralSecurityException(AEADBadTagException("Tag mismatch")),
        )

        val value = store(backend).loadSecret("feed")

        assertNull(value)
        assertEquals(1, backend.resets)
        assertTrue("file deleted", backend.disk.isEmpty())
        assertEquals(listOf(CredentialStoreErrorKind.PERMANENT), reports)
    }

    @Test
    fun corrupt_keyset_on_open_wipes_once_and_opens_a_fresh_store() {
        val backend = FakeBackend(disk = mutableMapOf("secret_feed" to "X"))
        backend.openFailures += GeneralSecurityException(InvalidProtocolBufferException("bad keyset"))
        val s = store(backend)

        assertNull(s.loadSecret("feed"))
        assertEquals(1, backend.resets)
        s.saveSecret("feed", "NEW")
        assertEquals("NEW", backend.disk["secret_feed"])
    }

    @Test
    fun known_values_survive_a_permanent_error_by_being_written_to_the_fresh_store() {
        val backend = FakeBackend()
        val s = store(backend)
        s.saveSecret("feed", "ROTATED")

        backend.prefs.getFailures += SecurityException("x", UnrecoverableKeyException("key gone"))
        assertNull(s.loadSecret("other"))

        assertEquals(1, backend.resets)
        assertEquals("ROTATED", backend.disk["secret_feed"])
        assertEquals("ROTATED", s.loadSecret("feed"))
    }

    // --- commit failures --------------------------------------------------------------------

    @Test
    fun failed_commit_keeps_new_value_in_memory_and_retries_on_next_access() {
        val backend = FakeBackend(disk = mutableMapOf("secret_feed" to "OLD"))
        repeat(4) { backend.prefs.commitResults += false }
        val s = store(backend)

        s.saveSecret("feed", "NEW")

        assertTrue(s.hasUnpersistedWrite())
        assertEquals("disk still old", "OLD", backend.disk["secret_feed"])
        assertEquals("reads prefer the pending write", "NEW", s.loadSecret("feed"))
        // ↑ that read also retried the persist, which now succeeds.
        assertEquals("NEW", backend.disk["secret_feed"])
        assertFalse(s.hasUnpersistedWrite())
        assertEquals(listOf(50L, 200L, 800L), sleeps)
        assertEquals(0, backend.resets)
        assertEquals(listOf(CredentialStoreErrorKind.COMMIT_FAILED), reports.distinct())
    }

    @Test
    fun pending_write_survives_until_disk_accepts_it() {
        val backend = FakeBackend(disk = mutableMapOf("secret_feed" to "OLD"))
        repeat(6) { backend.prefs.commitResults += false }
        val s = store(backend)

        s.saveSecret("feed", "NEW")
        assertEquals("NEW", s.loadSecret("feed")) // retry #5 fails
        assertEquals("NEW", s.loadSecret("feed")) // retry #6 fails
        assertTrue(s.hasUnpersistedWrite())
        assertEquals("OLD", backend.disk["secret_feed"])
        assertEquals("NEW", s.loadSecret("feed")) // retry #7 succeeds
        assertEquals("NEW", backend.disk["secret_feed"])
        assertFalse(s.hasUnpersistedWrite())
    }

    @Test
    fun unpersisted_clear_hides_old_disk_values_until_it_commits() {
        val backend = FakeBackend(disk = mutableMapOf("secret_feed" to "OLD", "student" to "{}"))
        repeat(4) { backend.prefs.commitResults += false }
        val s = store(backend)

        s.clearAll()
        backend.prefs.commitResults += false
        assertNull("logged out even though disk still has the old value", s.loadSecret("feed"))
        assertTrue(s.hasUnpersistedWrite())
        assertNull(s.loadSecret("feed")) // this access commits the clear
        assertTrue(backend.disk.isEmpty())
        assertFalse(s.hasUnpersistedWrite())
    }

    @Test
    fun transient_keystore_error_during_write_keeps_value_without_wiping() {
        val backend = FakeBackend(disk = mutableMapOf("secret_feed" to "OLD"))
        repeat(4) { backend.openFailures += KeyStoreException("busy") }
        val s = store(backend)

        s.saveSecret("feed", "NEW")

        assertEquals(0, backend.resets)
        assertTrue(s.hasUnpersistedWrite())
        assertEquals("NEW", s.loadSecret("feed"))
        assertEquals("NEW", backend.disk["secret_feed"])
    }

    @Test
    fun delete_is_also_held_in_memory_when_commit_fails() {
        val backend = FakeBackend(disk = mutableMapOf("secret_feed" to "OLD"))
        repeat(4) { backend.prefs.commitResults += false }
        val s = store(backend)

        s.deleteSecret("feed")
        backend.prefs.commitResults += false
        assertNull(s.loadSecret("feed"))
        assertEquals("OLD", backend.disk["secret_feed"])
        assertNull(s.loadSecret("feed"))
        assertNull(backend.disk["secret_feed"])
    }

    // --- classification + reporting ---------------------------------------------------------

    @Test
    fun only_undecryptable_errors_are_permanent() {
        assertTrue(CredentialStoreErrors.isPermanent(AEADBadTagException()))
        assertTrue(CredentialStoreErrors.isPermanent(UnrecoverableKeyException()))
        assertTrue(CredentialStoreErrors.isPermanent(KeyPermanentlyInvalidatedException()))
        assertTrue(CredentialStoreErrors.isPermanent(InvalidProtocolBufferException("x")))
        assertTrue(
            "found through the cause chain",
            CredentialStoreErrors.isPermanent(
                SecurityException("Could not decrypt value.", GeneralSecurityException(AEADBadTagException())),
            ),
        )
        assertFalse(CredentialStoreErrors.isPermanent(KeyStoreException("busy")))
        assertFalse(CredentialStoreErrors.isPermanent(ProviderException("Keystore operation failed")))
        assertFalse(CredentialStoreErrors.isPermanent(GeneralSecurityException("generic")))
        assertFalse(CredentialStoreErrors.isPermanent(java.io.IOException("disk")))
    }

    @Test
    fun reporter_sends_each_kind_once() {
        val sent = mutableListOf<CredentialStoreErrorKind>()
        val reporter = OncePerKindReporter { sent += it }
        repeat(3) { reporter.report(CredentialStoreErrorKind.TRANSIENT) }
        reporter.report(CredentialStoreErrorKind.COMMIT_FAILED)
        reporter.report(CredentialStoreErrorKind.TRANSIENT)
        reporter.report(CredentialStoreErrorKind.PERMANENT)
        assertEquals(
            listOf(
                CredentialStoreErrorKind.TRANSIENT,
                CredentialStoreErrorKind.COMMIT_FAILED,
                CredentialStoreErrorKind.PERMANENT,
            ),
            sent,
        )
        assertEquals(listOf("transient", "permanent", "commit_failed"), CredentialStoreErrorKind.entries.map { it.wire })
    }
}

/** Same simple names as the real (Tink-shaded / Android-only) types the store matches on. */
private class InvalidProtocolBufferException(message: String) : java.io.IOException(message)
private class KeyPermanentlyInvalidatedException : java.security.InvalidKeyException()

/** The encrypted file: [disk] is what survives a process death; [reset] deletes it. */
private class FakeBackend(val disk: MutableMap<String, String> = mutableMapOf()) : SecurePrefsBackend {
    val openFailures = ArrayDeque<Exception>()
    val prefs = FakePrefs(disk)
    var opens = 0
    var resets = 0

    override fun open(): SharedPreferences {
        opens++
        openFailures.removeFirstOrNull()?.let { throw it }
        return prefs
    }

    override fun reset() {
        resets++
        disk.clear()
    }
}

private class FakePrefs(private val disk: MutableMap<String, String>) : SharedPreferences {
    val getFailures = ArrayDeque<Exception>()
    val commitResults = ArrayDeque<Boolean>()

    override fun getString(key: String?, defValue: String?): String? {
        getFailures.removeFirstOrNull()?.let { throw it }
        return disk[key] ?: defValue
    }

    override fun getAll(): MutableMap<String, *> = disk.toMutableMap()
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
    override fun getInt(key: String?, defValue: Int): Int = defValue
    override fun getLong(key: String?, defValue: Long): Long = defValue
    override fun getFloat(key: String?, defValue: Float): Float = defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = defValue
    override fun contains(key: String?): Boolean = disk.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val puts = linkedMapOf<String, String?>()
        private var clearRequested = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor {
            puts[key] = value
            return this
        }

        override fun remove(key: String): SharedPreferences.Editor {
            puts[key] = null
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            clearRequested = true
            return this
        }

        override fun commit(): Boolean {
            if (commitResults.removeFirstOrNull() == false) return false
            if (clearRequested) disk.clear()
            for ((k, v) in puts) if (v == null) disk.remove(k) else disk[k] = v
            return true
        }

        override fun apply() {
            error("credential writes must commit synchronously")
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = this
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = this
        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = this
        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = this
    }
}
