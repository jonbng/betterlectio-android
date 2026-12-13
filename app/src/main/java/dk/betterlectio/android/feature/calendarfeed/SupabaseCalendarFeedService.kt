package dk.betterlectio.android.feature.calendarfeed

import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.feature.supabase.SupabaseManager
import dk.betterlectio.android.feature.supabase.SupabaseSessionState
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton

class CalendarFeedException(val reason: Reason) : Exception(reason.name) {
    enum class Reason { NOT_CONFIGURED, NOT_AUTHENTICATED, UNAVAILABLE, INVALID_TOKEN, FAILED }
}

@Serializable
data class CalendarFeedStatus(
    val enabled: Boolean = false,
    @SerialName("include_homework") val includeHomework: Boolean? = null,
    @SerialName("rotated_at") val rotatedAt: String? = null,
    @SerialName("last_fetched_at") val lastFetchedAt: String? = null,
    @SerialName("last_synced_at") val lastSyncedAt: String? = null,
) {
    companion object {
        fun parseTimestamp(value: String?): Instant? =
            value?.takeIf { it.isNotBlank() }?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
    }
}

/**
 * Owner RPCs of the personal iCal feed (migration `20261212170000_calendar_feeds.sql`).
 * All calls are ownership-checked server-side against the Supabase session.
 */
@Singleton
class SupabaseCalendarFeedService @Inject constructor(
    private val manager: SupabaseManager,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val supabaseUrl: String get() = manager.configuration.url

    suspend fun status(student: Student): CalendarFeedStatus = call {
        val body = client(student).postgrest.rpc("get_calendar_feed_status", owner(student)).data
        if (body.isBlank() || body == "null") CalendarFeedStatus() else json.decodeFromString(CalendarFeedStatus.serializer(), body)
    }

    /** Creates the feed or rotates its token; the old link stops working at once. */
    suspend fun createOrRotate(student: Student): String {
        val token = call {
            val body = client(student).postgrest.rpc("create_calendar_feed_token", owner(student)).data
            json.decodeFromString(String.serializer(), body)
        }
        if (!CalendarFeedLinks.isValidToken(token)) {
            throw CalendarFeedException(CalendarFeedException.Reason.INVALID_TOKEN)
        }
        return token
    }

    suspend fun revoke(student: Student) {
        call { client(student).postgrest.rpc("revoke_calendar_feed", owner(student)) }
    }

    /** Returns false when the feed is no longer enabled (revoked on another device). */
    suspend fun setIncludeHomework(student: Student, include: Boolean): Boolean = call {
        val body = client(student).postgrest.rpc(
            "update_calendar_feed_extras",
            HomeworkParams(student.studentId, student.gymId.toLong(), include),
        ).data
        body.trim() == "true"
    }

    private suspend fun client(student: Student): SupabaseClient {
        if (student.isDemo) throw CalendarFeedException(CalendarFeedException.Reason.NOT_CONFIGURED)
        val client = manager.client ?: throw CalendarFeedException(CalendarFeedException.Reason.NOT_CONFIGURED)
        if (manager.awaitSessionReady() !is SupabaseSessionState.Ready) {
            throw CalendarFeedException(CalendarFeedException.Reason.NOT_AUTHENTICATED)
        }
        return client
    }

    private inline fun <T> call(block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: CalendarFeedException) {
        throw e
    } catch (e: Exception) {
        throw CalendarFeedException(classify(e))
    }

    private fun owner(student: Student) = OwnerParams(student.studentId, student.gymId.toLong())

    @Serializable
    internal data class OwnerParams(
        @SerialName("p_student_id") val studentId: String,
        @SerialName("p_school_id") val schoolId: Long,
    )

    @Serializable
    internal data class HomeworkParams(
        @SerialName("p_student_id") val studentId: String,
        @SerialName("p_school_id") val schoolId: Long,
        @SerialName("p_include_homework") val includeHomework: Boolean,
    )

    companion object {
        private val MISSING_FUNCTION = Regex("could not find the function|PGRST202|does not exist", RegexOption.IGNORE_CASE)

        internal fun classify(e: Throwable): CalendarFeedException.Reason =
            if (MISSING_FUNCTION.containsMatchIn(e.message.orEmpty())) {
                CalendarFeedException.Reason.UNAVAILABLE
            } else {
                CalendarFeedException.Reason.FAILED
            }
    }
}
