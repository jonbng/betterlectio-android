package dk.betterlectio.android.core.result

import android.content.ContextWrapper
import android.content.SharedPreferences
import dk.betterlectio.android.core.analytics.SessionTelemetry
import dk.betterlectio.android.core.cache.SimpleCache
import dk.betterlectio.android.core.lectio.LectioClient
import dk.betterlectio.android.core.lectio.model.FetchPriority
import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.core.lectio.model.LectioResponse
import dk.betterlectio.android.core.lectio.session.AppForegroundState
import dk.betterlectio.android.core.lectio.session.InMemoryCredentialStore
import dk.betterlectio.android.core.lectio.session.InMemorySessionActivityStore
import dk.betterlectio.android.core.lectio.session.LastSchoolHint
import dk.betterlectio.android.core.lectio.session.LastSchoolReason
import dk.betterlectio.android.core.lectio.session.LastSchoolStore
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.lectio.session.SessionEvents
import dk.betterlectio.android.core.lectio.session.SessionExternalWiper
import dk.betterlectio.android.core.model.Student
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Shared setup for the repository saved-copy tests: a signed-in student, a [SimpleCache] in a
 * temp folder that tests seed with a timestamp, and a [LectioClient] that never touches the
 * network and answers every GET with [StaleRepoHarness.respond].
 *
 * Callers must set Dispatchers.Main (SessionController collects on it).
 */
class StaleRepoHarness {
    val student = Student(studentId = "s1", gymId = 94, name = "T", schoolName = "Skole")
    val dir: File = Files.createTempDirectory("stale-cache").toFile()
    val cache = SimpleCache(dir)
    val client = FakeClient()
    val session: SessionController = signedIn(student)

    /** Seed [key] with [html], saved at [atMs]. */
    fun seed(key: String, html: String = "<html><body></body></html>", atMs: Long = SEEDED_AT) {
        cache.put(key, html)
        val file = File(dir, key.replace(Regex("[^a-zA-Z0-9._-]"), "_"))
        check(file.setLastModified(atMs)) { "could not set mtime" }
    }

    fun cleanup() {
        dir.deleteRecursively()
    }

    class FakeClient : LectioClient {
        var respond: (String) -> AppResult<LectioResponse> = { error("unexpected GET $it") }
        val gets = mutableListOf<String>()

        override suspend fun get(
            pathOrUrl: String,
            priority: FetchPriority,
            credentials: LectioCredentials?,
            studentId: String?,
            gymId: Int?,
        ): AppResult<LectioResponse> {
            gets += pathOrUrl
            return respond(pathOrUrl)
        }

        override suspend fun postForm(
            pathOrUrl: String,
            fields: Map<String, String>,
            priority: FetchPriority,
            credentials: LectioCredentials?,
            studentId: String?,
            gymId: Int?,
            idempotent: Boolean,
        ): AppResult<LectioResponse> = error("unexpected POST $pathOrUrl")

        override suspend fun postMultipart(
            pathOrUrl: String,
            body: ByteArray,
            contentType: String,
            priority: FetchPriority,
            credentials: LectioCredentials?,
            studentId: String?,
            gymId: Int?,
        ): AppResult<LectioResponse> = error("unexpected multipart")

        override suspend fun getBytes(
            pathOrUrl: String,
            priority: FetchPriority,
            credentials: LectioCredentials?,
            studentId: String?,
            gymId: Int?,
        ): AppResult<ByteArray> = error("unexpected getBytes")

        override suspend fun postback(
            pathOrUrl: String,
            eventTarget: String,
            extra: Map<String, String>,
            priority: FetchPriority,
            credentials: LectioCredentials?,
            studentId: String?,
            gymId: Int?,
        ): AppResult<LectioResponse> = error("unexpected postback")

        override fun buildUrl(path: String, gymId: Int?): HttpUrl = "https://example.invalid/$path".toHttpUrl()
    }

    companion object {
        /** 19 Dec 2026 14:05 UTC. */
        const val SEEDED_AT = 1_797_689_100_000L

        val NETWORK_DOWN = AppResult.Failure(AppError.Network("Connection reset", IOException("Connection reset")))
        val SERVICE_UNAVAILABLE = AppResult.Failure(AppError.Network("HTTP 503"))
        val SESSION_EXPIRED = AppResult.Failure(AppError.SessionExpired)

        fun ok(html: String = "<html><body></body></html>") = AppResult.Success(
            LectioResponse(
                body = html,
                bytes = html.toByteArray(),
                finalUrl = "https://example.invalid/lectio/94/page.aspx".toHttpUrl(),
                statusCode = 200,
            ),
        )

        fun assertStale(expected: StaleReason, result: AppResult<*>) {
            assertTrue("expected a saved copy, got $result", result is AppResult.Success)
            assertEquals(Stale(SEEDED_AT, expected), (result as AppResult.Success).stale)
        }

        fun assertFresh(result: AppResult<*>) {
            assertTrue("expected success, got $result", result is AppResult.Success)
            assertNull((result as AppResult.Success).stale)
        }

        fun assertFailure(expected: AppError, result: AppResult<*>) {
            assertEquals(AppResult.Failure(expected), result)
        }

        private fun signedIn(student: Student): SessionController {
            val store = InMemoryCredentialStore().apply {
                saveStudent(student)
                saveCredentials(LectioCredentials(autologinkey = "K0", sessionId = "S0"), student.studentId)
            }
            return SessionController(
                credentialStore = store,
                sessionEvents = SessionEvents(),
                clearOfflineData = {},
                externalWiper = object : SessionExternalWiper {
                    override suspend fun wipeExternalAuthState() = Unit
                },
                lastSchoolStore = object : LastSchoolStore {
                    override fun load(): LastSchoolHint? = null
                    override fun save(hint: LastSchoolHint) = Unit
                    override fun remember(student: Student, reason: LastSchoolReason) = Unit
                    override fun clear() = Unit
                },
                activityStore = InMemorySessionActivityStore(),
                foregroundState = AppForegroundState(elapsedRealtime = { 0L }),
                telemetry = SessionTelemetry(),
            )
        }
    }
}

/** A Context that only hands out in-memory SharedPreferences (for HomeworkRepository). */
class PrefsOnlyContext : ContextWrapper(null) {
    private val prefs = mutableMapOf<String, InMemoryPrefs>()
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        prefs.getOrPut(name) { InMemoryPrefs() }
}

class InMemoryPrefs : SharedPreferences {
    private val values = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = values.toMutableMap()
    override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        values[key] as? MutableSet<String> ?: defValues
    override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = key in values
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private val removed = mutableSetOf<String>()
        private var clear = false
        override fun putString(key: String, value: String?) = apply { pending[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values }
        override fun putInt(key: String, value: Int) = apply { pending[key] = value }
        override fun putLong(key: String, value: Long) = apply { pending[key] = value }
        override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
        override fun remove(key: String) = apply { removed += key }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            if (clear) values.clear()
            removed.forEach { values.remove(it) }
            values.putAll(pending)
        }
    }
}
