package dk.betterlectio.android.feature.schedule

import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.directory.DirectoryEntity
import dk.betterlectio.android.feature.directory.DirectoryEntityKind

data class LessonParticipant(
    val id: String,
    val name: String,
    val role: String? = null,
    val kind: DirectoryEntityKind? = null,
    val avatarUrl: String? = null,
) {
    companion object {
        fun fromDirectory(entity: DirectoryEntity): LessonParticipant {
            val role = when (entity.kind) {
                DirectoryEntityKind.TEACHER -> "Lærer"
                DirectoryEntityKind.STUDENT -> "Elev"
                else -> null
            }
            return LessonParticipant(
                id = entity.id,
                name = entity.name,
                role = role,
                kind = entity.kind,
                avatarUrl = entity.avatarUrl,
            )
        }
    }
}

data class LessonResource(
    val title: String,
    val url: String,
    val isFile: Boolean = false,
)

data class LessonContentBlock(
    val kind: String, // heading | paragraph | note | image | divider
    val text: String,
    val url: String? = null,
    /** True when under Lektier section or doc-homework (iOS). */
    val isHomework: Boolean = false,
)

data class LessonDetail(
    val eventId: String,
    val title: String,
    val note: String? = null,
    val homework: String? = null,
    val contentBlocks: List<LessonContentBlock> = emptyList(),
    val participants: List<LessonParticipant> = emptyList(),
    val resources: List<LessonResource> = emptyList(),
    /** Hold element id (`HE123`) from activity detail nav — used to load members.aspx. */
    val holdId: String? = null,
    /**
     * True when Lectio couldn't be reached and this is the last copy we fetched of the
     * lesson page. The sheet says so instead of passing old content off as current.
     */
    val isFromCache: Boolean = false,
)

/**
 * What the lesson sheet gets when aktivitetforside2 can't be fetched (offline, session).
 * A failure stays a failure, so the sheet can say 'Kunne ikke hente lektionen' instead of
 * pretending the lesson is empty. Pure, unit-tested.
 */
object LessonDetailFallback {

    /** The schedule brick's own note/homework: shown under the error so nothing is lost. */
    fun fromEvent(event: ScheduleEvent): LessonDetail = LessonDetail(
        eventId = event.id,
        title = event.title,
        note = event.notes,
        homework = event.homework,
        contentBlocks = listOfNotNull(
            event.homework?.takeIf { it.isNotBlank() }?.let {
                LessonContentBlock("paragraph", it, isHomework = true)
            },
        ),
    )

    /**
     * A cached copy of the lesson page wins (marked [LessonDetail.isFromCache]); without
     * one the original [error] is returned.
     */
    fun onFetchFailure(
        event: ScheduleEvent,
        error: AppError,
        cachedHtml: String?,
        parse: (String) -> LessonDetail,
    ): AppResult<LessonDetail> {
        val html = cachedHtml?.takeIf { it.isNotBlank() } ?: return AppResult.Failure(error)
        val parsed = runCatching { parse(html) }.getOrNull() ?: return AppResult.Failure(error)
        return AppResult.Success(
            parsed.copy(
                note = parsed.note ?: event.notes,
                homework = parsed.homework ?: event.homework,
                isFromCache = true,
            ),
        )
    }
}

data class PrivateEventDraft(
    val title: String,
    val startDate: String, // Lectio's form format, e.g. 03/02-2027
    val startTime: String, // e.g. 08:15
    val endDate: String,
    val endTime: String,
    val note: String = "",
    /** When set, repository performs update instead of create. */
    val eventId: String? = null,
)
