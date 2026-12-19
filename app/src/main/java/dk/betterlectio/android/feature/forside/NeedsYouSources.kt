package dk.betterlectio.android.feature.forside

import dk.betterlectio.android.core.cache.CacheFreshness
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.feature.absence.AbsenceRegistration
import dk.betterlectio.android.feature.absence.AbsenceRepository
import dk.betterlectio.android.feature.assignments.AssignmentItem
import dk.betterlectio.android.feature.assignments.AssignmentRepository
import dk.betterlectio.android.feature.homework.HomeworkItem
import dk.betterlectio.android.feature.homework.HomeworkRepository
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import javax.inject.Inject
import javax.inject.Singleton

/** 'Brug for dig' items plus whether we knew enough to trust an empty list. */
data class NeedsYouResult(
    val items: List<NeedsYouRanking.Item>,
    /** False when no source had data yet (no forside, no Opgaver/Lektier cache). */
    val hasData: Boolean,
)

/**
 * Collects 'Brug for dig' inputs from data the app already has. Never fetches: the
 * Opgaver/Lektier repositories are only read when they have a cached copy, absence comes
 * from the forside page (or the demo state), and homework also from the loaded schedule.
 */
@Singleton
class NeedsYouSources @Inject constructor(
    private val session: SessionController,
    private val assignments: AssignmentRepository,
    private val homework: HomeworkRepository,
    private val absence: AbsenceRepository,
) {
    suspend fun collect(
        now: LocalDateTime,
        eventsByDate: Map<LocalDate, List<ScheduleEvent>>,
        forside: ForsidePage?,
    ): NeedsYouResult {
        val student = session.currentStudent ?: return NeedsYouResult(emptyList(), hasData = false)

        val assignmentItems: List<AssignmentItem>? =
            if (assignments.cacheFreshness() != CacheFreshness.MISSING) {
                (assignments.load(forceRefresh = false) as? AppResult.Success)?.data
            } else {
                null
            }
        val homeworkItems: List<HomeworkItem>? =
            if (homework.cacheFreshness() != CacheFreshness.MISSING) {
                (homework.load(forceRefresh = false) as? AppResult.Success)?.data
            } else {
                null
            }
        // Demo keeps its registrations in memory (no network). Live absence comes from
        // Lectio's own forside signal, so Skema never fetches the Fravær pages.
        val absenceLessons = if (student.isDemo) {
            (absence.loadRegistrations() as? AppResult.Success)?.data
                ?.filter { it.missingCause }
                ?.map(::absenceCandidate)
        } else {
            null
        }

        val nextSchoolDay = NeedsYouRanking.nextSchoolDay(eventsByDate, now)
        val scheduleLessons = eventsByDate[nextSchoolDay].orEmpty()
        fun lessonStartFor(absId: String): LocalDateTime? =
            scheduleLessons.firstOrNull { NeedsYouRanking.absIdOf(it.id) == absId }?.start

        val homeworkSources = buildList {
            homeworkItems?.let { list ->
                add(
                    list.mapNotNull { item ->
                        val date = item.date ?: return@mapNotNull null
                        NeedsYouRanking.HomeworkCandidate(
                            id = item.id,
                            team = item.team.ifBlank { item.activityTitle },
                            text = item.note,
                            date = date,
                            lessonStart = lessonStartFor(item.id),
                            done = item.done,
                        )
                    },
                )
            }
            // The schedule bricks carry homework too; only needed when the Lektier list
            // isn't cached (ids would not line up in demo mode).
            if (homeworkItems.isNullOrEmpty()) {
                add(
                    scheduleLessons
                        .filter { NeedsYouRanking.isSchoolLesson(it) && !it.homework.isNullOrBlank() }
                        .map { event ->
                            val id = NeedsYouRanking.absIdOf(event.id)
                            NeedsYouRanking.HomeworkCandidate(
                                id = id,
                                team = event.team.ifBlank { event.title },
                                text = event.homework.orEmpty(),
                                date = nextSchoolDay,
                                lessonStart = event.start,
                                done = homework.isDone(student.studentId, id),
                            )
                        },
                )
            }
            forside?.homework?.let { list ->
                add(
                    list.mapNotNull { hw ->
                        val start = hw.lessonStart ?: return@mapNotNull null
                        NeedsYouRanking.HomeworkCandidate(
                            id = hw.absId,
                            team = hw.team,
                            text = hw.text,
                            date = start.toLocalDate(),
                            lessonStart = start,
                            done = homework.isDone(student.studentId, hw.absId),
                        )
                    },
                )
            }
        }

        val deadlineSources = buildList {
            assignmentItems?.let { list ->
                add(
                    list.map { item ->
                        NeedsYouRanking.DeadlineCandidate(
                            id = item.id,
                            title = item.title,
                            team = item.team,
                            deadline = item.deadline,
                            status = NeedsYouRanking.deadlineStatus(item.status),
                            studentHours = item.studentTime,
                        )
                    },
                )
            }
            forside?.deadlines?.let { list ->
                add(
                    list.map { d ->
                        NeedsYouRanking.DeadlineCandidate(
                            id = d.exerciseId,
                            title = d.title,
                            team = d.team,
                            deadline = d.deadline,
                        )
                    },
                )
            }
        }

        val items = NeedsYouRanking.build(
            NeedsYouRanking.Input(
                now = now,
                nextSchoolDay = nextSchoolDay,
                absenceLessons = absenceLessons,
                absenceIsland = forside?.absence ?: AbsenceIslandState.Absent,
                deadlines = deadlineSources,
                homework = homeworkSources,
            ),
        )
        val hasData = student.isDemo || forside != null || (assignmentItems != null && homeworkItems != null)
        return NeedsYouResult(items, hasData)
    }

    private fun absenceCandidate(reg: AbsenceRegistration): NeedsYouRanking.AbsenceCandidate {
        val time = Regex("""(\d{1,2}):(\d{2})""").find(reg.dateTimeLabel)?.let { m ->
            runCatching { LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt()) }.getOrNull()
        }
        val at = reg.date?.let { d -> LocalDateTime.of(d, time ?: LocalTime.MIDNIGHT) } ?: reg.registeredAt
        return NeedsYouRanking.AbsenceCandidate(id = reg.id, at = at, team = reg.team)
    }
}
