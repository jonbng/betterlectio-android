package dk.betterlectio.android.feature.schedule

import java.time.LocalDate
import java.time.LocalDateTime

enum class EventStatus { NORMAL, CHANGED, CANCELLED }

data class ScheduleEvent(
    val id: String,
    val title: String,
    /** Teacher's own lesson title from the tooltip (e.g. "Kemi workshop"); display only. */
    val activityTitle: String? = null,
    val team: String = "",
    /** Lectio hold id from the brick's context card (`HE…`); first one when a brick has several. */
    val holdId: String? = null,
    val teacher: String? = null,
    /** Lectio teacher context-card id without `T` prefix (iOS parity). */
    val teacherId: String? = null,
    val room: String? = null,
    val status: EventStatus = EventStatus.NORMAL,
    val start: LocalDateTime? = null,
    val end: LocalDateTime? = null,
    val date: LocalDate,
    val notes: String? = null,
    val homework: String? = null,
    val isAllDay: Boolean = false,
    val href: String? = null,
    /** Flutter `ls-lektier` icon on brick. */
    val hasHomeworkIcon: Boolean = false,
    /** Flutter `ls-note` icon on brick. */
    val hasNoteIcon: Boolean = false,
)

data class ScheduleDay(
    val date: LocalDate,
    val events: List<ScheduleEvent>,
    val informations: List<String> = emptyList(),
)

data class ScheduleWeek(
    val year: Int,
    val week: Int,
    val days: List<ScheduleDay>,
)
