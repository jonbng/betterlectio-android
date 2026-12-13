package dk.betterlectio.android.core.lectio.session

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.core.model.Student
import org.json.JSONObject
import timber.log.Timber
import java.security.KeyStore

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
}

class EncryptedCredentialStore(
    context: Context,
) : CredentialStore {

    private val appContext = context.applicationContext

    /**
     * Null when secure storage can't be opened even after recovery. We then keep the
     * session in memory only (user logs in again next launch) rather than crash at
     * startup or fall back to plaintext.
     */
    @Volatile
    private var prefs: SharedPreferences? = openSecurePrefs(appContext)
    private val memoryFallback = InMemoryCredentialStore()

    // Credential writes use commit() (synchronous): with apply() a rotated Lectio
    // cookie could be lost if the process dies right after rotation, leaving the old,
    // now-invalid cookie on disk → forced logout on next launch.

    override fun saveCredentials(credentials: LectioCredentials, studentId: String) {
        write({ memoryFallback.saveCredentials(credentials, studentId) }) {
            putString(credentialsKey(studentId), credentials.seededIsLoggedIn().toJson())
        }
    }

    override fun loadCredentials(studentId: String): LectioCredentials? =
        read({ memoryFallback.loadCredentials(studentId) }) { p ->
            p.getString(credentialsKey(studentId), null)?.let { LectioCredentials.fromJson(it) }
        }

    override fun updateCredentials(credentials: LectioCredentials, studentId: String) {
        saveCredentials(credentials, studentId)
    }

    override fun deleteCredentials(studentId: String) {
        write({ memoryFallback.deleteCredentials(studentId) }) { remove(credentialsKey(studentId)) }
    }

    override fun saveStudent(student: Student) {
        write({ memoryFallback.saveStudent(student) }) {
            putString(KEY_STUDENT, studentToJson(student))
            putString(KEY_ACTIVE_STUDENT_ID, student.studentId)
        }
    }

    override fun loadStudent(): Student? =
        read({ memoryFallback.loadStudent() }) { p ->
            p.getString(KEY_STUDENT, null)?.let { studentFromJson(it) }
        }

    override fun deleteStudent() {
        write({ memoryFallback.deleteStudent() }) {
            remove(KEY_STUDENT)
            remove(KEY_ACTIVE_STUDENT_ID)
        }
    }

    override fun saveSecret(key: String, value: String) {
        write({ memoryFallback.saveSecret(key, value) }) { putString(secretKey(key), value) }
    }

    override fun loadSecret(key: String): String? =
        read({ memoryFallback.loadSecret(key) }) { p -> p.getString(secretKey(key), null) }

    override fun deleteSecret(key: String) {
        write({ memoryFallback.deleteSecret(key) }) { remove(secretKey(key)) }
    }

    override fun clearAll() {
        memoryFallback.clearAll()
        write({}) { clear() }
    }

    private inline fun <T> read(fallback: () -> T?, block: (SharedPreferences) -> T?): T? {
        val p = prefs ?: return fallback()
        return try {
            block(p)
        } catch (e: Exception) {
            // Undecryptable entry (e.g. keystore key lost after restore): treat as logged out.
            Timber.e(e, "Secure credential read failed — clearing corrupted store")
            wipeCorrupted()
            null
        }
    }

    private inline fun write(fallback: () -> Unit, crossinline block: SharedPreferences.Editor.() -> Unit) {
        val p = prefs ?: return fallback()
        try {
            // Synchronous commit, retried once: Lectio rotates autologinkeyV2 and invalidates
            // the previous value server-side, so a lost write means the next launch replays a
            // consumed key and Lectio's reuse detector logs the student out.
            if (!p.edit().apply(block).commit() && !p.edit().apply(block).commit()) {
                Timber.e("Secure credential write was not committed")
            }
        } catch (e: Exception) {
            Timber.e(e, "Secure credential write failed")
        }
    }

    private fun wipeCorrupted() {
        runCatching { prefs?.edit()?.clear()?.commit() }
        prefs = runCatching { resetSecureStorage(appContext); openEncryptedPrefs(appContext) }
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
        private const val PREFS_FILE = "lectio_secure_session"
        private const val KEY_STUDENT = "student"
        private const val KEY_ACTIVE_STUDENT_ID = "active_student_id"

        private fun openEncryptedPrefs(context: Context): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                PREFS_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }

        /**
         * Opens the encrypted store. Fail closed: autologin cookies are never stored
         * in plaintext prefs (refusing plaintext fallback). A corrupted Keystore key or
         * keyset (seen after backup restore / OS key loss) is recovered by deleting the
         * store and its master key — the user is simply logged out instead of the app
         * crashing on every launch. Returns null if even a fresh store can't be created.
         */
        private fun openSecurePrefs(context: Context): SharedPreferences? {
            runCatching { return openEncryptedPrefs(context) }
                .onFailure { Timber.w(it, "EncryptedSharedPreferences open failed, retrying") }
            // One plain retry first: the keystore can be briefly unavailable.
            runCatching { return openEncryptedPrefs(context) }
                .onFailure { Timber.e(it, "EncryptedSharedPreferences corrupted — resetting secure session store") }
            return runCatching {
                resetSecureStorage(context)
                openEncryptedPrefs(context)
            }.onFailure {
                Timber.e(it, "Secure credential storage unavailable — keeping session in memory only")
            }.getOrNull()
        }

        /** Deletes the encrypted prefs file and its (only-used-here) master key. */
        private fun resetSecureStorage(context: Context) {
            runCatching { context.deleteSharedPreferences(PREFS_FILE) }
            runCatching {
                KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                    .deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
            }
        }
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
