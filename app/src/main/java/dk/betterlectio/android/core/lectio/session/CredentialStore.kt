package dk.betterlectio.android.core.lectio.session

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.posthog.PostHog
import dk.betterlectio.android.BuildConfig
import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.core.model.Student
import org.json.JSONObject
import timber.log.Timber
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap

/**
 * Secure persistence for Lectio credentials + student profile.
 * iOS parity: KeychainManager (credentials + student).
 */
interface CredentialStore {
    fun saveCredentials(credentials: LectioCredentials, studentId: String)
    fun loadCredentials(studentId: String): LectioCredentials?
    fun updateCredentials(credentials: LectioCredentials, studentId: String)
    fun deleteCredentials(studentId: String)

    fun saveStudent(student: Student)
    fun loadStudent(): Student?
    fun deleteStudent()

    /** Small app secrets (e.g. the calendar feed token). Removed by [clearAll] on logout. */
    fun saveSecret(key: String, value: String)
    fun loadSecret(key: String): String?
    fun deleteSecret(key: String)

    fun clearAll()

    /**
     * True while the newest write lives only in memory because the encrypted file could not be
     * committed yet. Reads keep returning the in-memory value and the persist is retried on the
     * next access; callers may use this to avoid ending the process with a rotated key unsaved.
     */
    fun hasUnpersistedWrite(): Boolean = false
}

/** What went wrong in the encrypted store. Reported without any values. */
enum class CredentialStoreErrorKind(val wire: String) {
    /** Keystore/IO hiccup: retried, never deletes anything. */
    TRANSIENT("transient"),

    /** The keyset or master key can never decrypt this file again: the store is reset. */
    PERMANENT("permanent"),

    /** `commit()` returned false: the value is kept in memory and re-persisted later. */
    COMMIT_FAILED("commit_failed"),
}

fun interface CredentialStoreErrorReporter {
    fun report(kind: CredentialStoreErrorKind)
}

/** Forwards each kind at most once for the lifetime of this instance. */
internal class OncePerKindReporter(
    private val sink: (CredentialStoreErrorKind) -> Unit,
) : CredentialStoreErrorReporter {
    private val seen = ConcurrentHashMap.newKeySet<CredentialStoreErrorKind>()

    override fun report(kind: CredentialStoreErrorKind) {
        if (seen.add(kind)) runCatching { sink(kind) }
    }
}

/** Process-wide reporter: one `credential_store_error` per kind per process, no values. */
object PostHogCredentialStoreErrors : CredentialStoreErrorReporter by OncePerKindReporter({ kind ->
    if (!BuildConfig.ADMIN_BUILD) {
        PostHog.capture(
            event = "credential_store_error",
            properties = mapOf("kind" to kind.wire, "platform" to "android"),
        )
    }
})

/**
 * Sorts a store failure into "wipe" or "wait". Only errors that mean the ciphertext can never be
 * decrypted again are permanent; anything else (Keystore busy, IO, provider glitches) is
 * transient and must never delete the student's session.
 */
internal object CredentialStoreErrors {
    // Matched by simple name across the class hierarchy and cause chain: Tink shades protobuf
    // (…tink.shaded.protobuf.InvalidProtocolBufferException) and KeyPermanentlyInvalidatedException
    // is Android-only, so class literals would miss or fail to load on some paths.
    private val PERMANENT_TYPES = setOf(
        "AEADBadTagException",
        "InvalidProtocolBufferException",
        "KeyPermanentlyInvalidatedException",
        "UnrecoverableKeyException",
    )

    fun isPermanent(error: Throwable): Boolean {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 16) {
            var type: Class<*>? = current.javaClass
            while (type != null && type != Any::class.java) {
                if (type.simpleName in PERMANENT_TYPES) return true
                type = type.superclass
            }
            current = current.cause?.takeIf { it !== current }
            depth++
        }
        return false
    }
}

/** The encrypted prefs file behind [EncryptedCredentialStore]; faked in unit tests. */
internal interface SecurePrefsBackend {
    /** Opens (or creates) the encrypted prefs. Throws when the Keystore/keyset can't be used. */
    fun open(): SharedPreferences

    /** Deletes the encrypted prefs file and its master key. Only after a permanent error. */
    fun reset()
}

/** Thrown inside the store when `commit()` reports that nothing reached disk. */
internal class CredentialCommitFailedException : RuntimeException("SharedPreferences.commit() returned false")

/**
 * Encrypted credential store that never deletes itself on a blip.
 *
 * - Memory is the authority for every key this process has written or read. A write that can't
 *   be committed stays in memory ([hasUnpersistedWrite]) and is re-persisted on the next access,
 *   so the engine keeps presenting the newest (rotated) autologin key instead of the consumed
 *   one still on disk.
 * - Transient failures are retried with 50/200/800 ms backoff and otherwise leave the store
 *   memory-only; nothing is deleted.
 * - Only permanent errors ([CredentialStoreErrors.isPermanent]) reset the file and master key.
 *   Values already known in memory are written into the fresh store, so a key lost mid-session
 *   doesn't log the student out.
 *
 * All access is serialized on one lock; the backoff sleeps happen under it, which also keeps
 * rotations strictly ordered. That only costs time on the failure path.
 */
class EncryptedCredentialStore internal constructor(
    private val backend: SecurePrefsBackend,
    private val reporter: CredentialStoreErrorReporter,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) : CredentialStore {

    constructor(context: Context) : this(
        backend = AndroidSecurePrefsBackend(context.applicationContext),
        reporter = PostHogCredentialStoreErrors,
    )

    private val lock = Any()

    /** Null until opened, and while secure storage is unavailable (memory-only). */
    private var prefs: SharedPreferences? = null

    /** Known values by raw prefs key; a null value means "known to be absent". */
    private val memory = HashMap<String, String?>()

    /** Keys whose [memory] value has not reached disk yet. */
    private val dirty = LinkedHashSet<String>()

    /** A [clearAll] that has not reached disk yet. */
    private var clearPending = false

    /** Until then, failed accesses get one attempt each instead of the full backoff ladder. */
    private var backoffCooldownUntilMs = Long.MIN_VALUE
    private var wipes = 0

    // Credential writes use commit() (synchronous): with an async write a rotated Lectio
    // cookie could be lost if the process dies right after rotation, leaving the old,
    // now-invalid cookie on disk → forced logout on next launch.

    override fun saveCredentials(credentials: LectioCredentials, studentId: String) {
        write(credentialsKey(studentId) to credentials.seededIsLoggedIn().toJson())
    }

    override fun loadCredentials(studentId: String): LectioCredentials? =
        readRaw(credentialsKey(studentId))?.let { LectioCredentials.fromJson(it) }

    override fun updateCredentials(credentials: LectioCredentials, studentId: String) {
        saveCredentials(credentials, studentId)
    }

    override fun deleteCredentials(studentId: String) {
        write(credentialsKey(studentId) to null)
    }

    override fun saveStudent(student: Student) {
        write(KEY_STUDENT to studentToJson(student), KEY_ACTIVE_STUDENT_ID to student.studentId)
    }

    override fun loadStudent(): Student? = readRaw(KEY_STUDENT)?.let { studentFromJson(it) }

    override fun deleteStudent() {
        write(KEY_STUDENT to null, KEY_ACTIVE_STUDENT_ID to null)
    }

    override fun saveSecret(key: String, value: String) {
        write(secretKey(key) to value)
    }

    override fun loadSecret(key: String): String? = readRaw(secretKey(key))

    override fun deleteSecret(key: String) {
        write(secretKey(key) to null)
    }

    override fun clearAll() {
        synchronized(lock) {
            memory.clear()
            dirty.clear()
            clearPending = true
            persistLocked(withBackoff = true)
        }
    }

    override fun hasUnpersistedWrite(): Boolean = synchronized(lock) { hasPendingLocked() }

    private fun write(vararg entries: Pair<String, String?>) {
        synchronized(lock) {
            for ((key, value) in entries) {
                memory[key] = value
                dirty += key
            }
            persistLocked(withBackoff = true)
        }
    }

    private fun readRaw(key: String): String? = synchronized(lock) {
        // Retry an earlier failed persist on every access (single attempt, no sleeping).
        if (hasPendingLocked()) persistLocked(withBackoff = false)
        if (memory.containsKey(key)) return memory[key]
        // Logically cleared: the file may still hold pre-logout values until the clear commits.
        if (clearPending) return null
        val result = withStoreLocked("read", withBackoff = true) { p -> p.getString(key, null) }
        // A permanent error during the read resets the store; put known values straight back.
        if (hasPendingLocked()) persistLocked(withBackoff = false)
        if (result.isSuccess) {
            val value = result.getOrNull()
            memory[key] = value
            value
        } else {
            // Transient: unknown for now (memory-only). Permanent: the store was reset.
            memory[key]
        }
    }

    private fun hasPendingLocked(): Boolean = clearPending || dirty.isNotEmpty()

    /** Commits every pending change in one editor. Returns true once nothing is pending. */
    private fun persistLocked(withBackoff: Boolean): Boolean {
        if (!hasPendingLocked()) return true
        val result = withStoreLocked("write", withBackoff) { p ->
            val editor = p.edit()
            if (clearPending) editor.clear()
            for (key in dirty) {
                val value = memory[key]
                if (value == null) editor.remove(key) else editor.putString(key, value)
            }
            if (!editor.commit()) throw CredentialCommitFailedException()
        }
        if (result.isSuccess) {
            dirty.clear()
            clearPending = false
            return true
        }
        Timber.e("Secure credential write held in memory until it can be committed")
        return false
    }

    /**
     * Runs [block] against the open prefs. Transient failures are retried after 50/200/800 ms
     * (once per call while a previous ladder's cooldown runs). A permanent failure resets the
     * store and retries once against the fresh file.
     */
    private fun <T> withStoreLocked(op: String, withBackoff: Boolean, block: (SharedPreferences) -> T): Result<T> {
        val useLadder = withBackoff && clockMs() >= backoffCooldownUntilMs
        val delays = if (useLadder) RETRY_DELAYS_MS else SINGLE_ATTEMPT
        var lastError: Throwable = IllegalStateException("secure store unavailable")
        var index = 0
        var retriedAfterWipe = false
        var skipNextSleep = false
        while (index < delays.size) {
            val delayMs = delays[index]
            if (delayMs > 0 && !skipNextSleep) sleeper(delayMs)
            skipNextSleep = false
            try {
                val p = prefs ?: backend.open().also { prefs = it }
                return Result.success(block(p))
            } catch (e: Exception) {
                lastError = e
                when {
                    e is CredentialCommitFailedException -> {
                        Timber.w("Secure credential %s: commit returned false", op)
                        reporter.report(CredentialStoreErrorKind.COMMIT_FAILED)
                    }
                    CredentialStoreErrors.isPermanent(e) && wipes < MAX_WIPES_PER_PROCESS -> {
                        Timber.e(e, "Secure credential %s failed permanently — resetting store", op)
                        reporter.report(CredentialStoreErrorKind.PERMANENT)
                        wipeLocked()
                        if (retriedAfterWipe) return Result.failure(e)
                        retriedAfterWipe = true
                        skipNextSleep = true
                        continue // same slot, immediately, against the fresh store
                    }
                    else -> {
                        // Also reached by a permanent error once the wipe budget is spent:
                        // from then on the store stays memory-only instead of wiping in a loop.
                        Timber.w(e, "Secure credential %s failed transiently — keeping data", op)
                        reporter.report(CredentialStoreErrorKind.TRANSIENT)
                    }
                }
            }
            index++
        }
        if (useLadder) backoffCooldownUntilMs = clockMs() + BACKOFF_COOLDOWN_MS
        return Result.failure(lastError)
    }

    /**
     * Permanent error only: delete the unreadable file + master key and open a fresh store.
     * Whatever this process already knows is re-persisted by the caller's retry/next access.
     */
    private fun wipeLocked() {
        wipes++
        prefs = null
        runCatching { backend.reset() }
            .onFailure { Timber.e(it, "Resetting secure credential storage failed") }
        // The file is gone, so a pending logout clear is done; known values go back to disk.
        clearPending = false
        dirty.addAll(memory.keys)
        prefs = runCatching { backend.open() }
            .onFailure { Timber.e(it, "Secure credential storage still unavailable after reset") }
            .getOrNull()
    }

    private fun credentialsKey(studentId: String) = "creds_$studentId"

    private fun secretKey(key: String) = "secret_$key"

    private fun studentToJson(student: Student): String {
        val o = JSONObject()
        o.put("studentId", student.studentId)
        o.put("gymId", student.gymId)
        o.put("name", student.name)
        o.put("pictureId", student.pictureId)
        o.put("classLabel", student.classLabel)
        o.put("schoolName", student.schoolName)
        o.put("isDemo", student.isDemo)
        return o.toString()
    }

    private fun studentFromJson(json: String): Student? = try {
        val o = JSONObject(json)
        Student(
            studentId = o.getString("studentId"),
            gymId = o.getInt("gymId"),
            name = o.optString("name").takeIf { it.isNotEmpty() && o.has("name") && !o.isNull("name") },
            pictureId = o.optString("pictureId").takeIf { o.has("pictureId") && !o.isNull("pictureId") && it.isNotEmpty() },
            classLabel = o.optString("classLabel").takeIf { o.has("classLabel") && !o.isNull("classLabel") && it.isNotEmpty() },
            schoolName = o.optString("schoolName").takeIf { o.has("schoolName") && !o.isNull("schoolName") && it.isNotEmpty() },
            isDemo = o.optBoolean("isDemo", false),
        )
    } catch (e: Exception) {
        Timber.w(e, "Failed to decode student")
        null
    }

    companion object {
        /**
         * The encrypted prefs file. security-crypto also keeps its Tink keysets
         * (`__androidx_security_crypto_encrypted_prefs_{key,value}_keyset__`) inside this same
         * file. Excluded from cloud backup and device transfer in res/xml (BackupRulesTest).
         */
        internal const val PREFS_FILE = "lectio_secure_session"
        private const val KEY_STUDENT = "student"
        private const val KEY_ACTIVE_STUDENT_ID = "active_student_id"

        /** First attempt immediately, then 50 / 200 / 800 ms. */
        internal val RETRY_DELAYS_MS = longArrayOf(0L, 50L, 200L, 800L)
        private val SINGLE_ATTEMPT = longArrayOf(0L)
        internal const val BACKOFF_COOLDOWN_MS = 30_000L

        /** Guards against a Keystore that "recovers" and then fails again on every access. */
        private const val MAX_WIPES_PER_PROCESS = 2
    }
}

/**
 * Opens the encrypted store. Fail closed: autologin cookies are never stored
 * in plaintext prefs (refusing plaintext fallback). A store that can never be decrypted again
 * (lost Keystore key / corrupt keyset, e.g. after a restore) is recovered by deleting it and its
 * master key — the student is logged out instead of the app crashing on every launch.
 */
internal class AndroidSecurePrefsBackend(private val context: Context) : SecurePrefsBackend {

    override fun open(): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            EncryptedCredentialStore.PREFS_FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    /** Deletes the encrypted prefs file and its (only-used-here) master key. */
    override fun reset() {
        runCatching { context.deleteSharedPreferences(PREFS_FILE) }
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                .deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
        }
    }

    private companion object {
        const val PREFS_FILE = EncryptedCredentialStore.PREFS_FILE
    }
}

/** In-memory store for unit tests. */
class InMemoryCredentialStore : CredentialStore {
    private val creds = mutableMapOf<String, LectioCredentials>()
    private var student: Student? = null
    private val secrets = mutableMapOf<String, String>()

    override fun saveCredentials(credentials: LectioCredentials, studentId: String) {
        creds[studentId] = credentials.seededIsLoggedIn()
    }

    override fun loadCredentials(studentId: String): LectioCredentials? = creds[studentId]

    override fun updateCredentials(credentials: LectioCredentials, studentId: String) {
        saveCredentials(credentials, studentId)
    }

    override fun deleteCredentials(studentId: String) {
        creds.remove(studentId)
    }

    override fun saveStudent(student: Student) {
        this.student = student
    }

    override fun loadStudent(): Student? = student

    override fun deleteStudent() {
        student = null
    }

    override fun saveSecret(key: String, value: String) {
        secrets[key] = value
    }

    override fun loadSecret(key: String): String? = secrets[key]

    override fun deleteSecret(key: String) {
        secrets.remove(key)
    }

    override fun clearAll() {
        creds.clear()
        student = null
        secrets.clear()
    }
}
