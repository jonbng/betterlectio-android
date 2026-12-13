package dk.betterlectio.android.feature.notifications

import dk.betterlectio.android.feature.assignments.AssignmentItem
import dk.betterlectio.android.feature.homework.HomeworkItem
import dk.betterlectio.android.feature.schedule.EventStatus
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Deadline reminders, ported from the extension's notifications v2
 * (`lib/notifications/diff.ts#deadlineReminders`): one reminder 24 h before the
 * deadline of work not handed in yet and one 2 h before. Work first seen inside
 * the last 2 h only gets the 2 h reminder. The key includes the deadline, so each
 * reminder fires once and a moved deadline reminds again (feedback 6b5f6332).
 */
object DeadlineReminders {
    enum class Window(val hours: Int) { DAY(24), SOON(2) }

    data class Reminder(val item: AssignmentItem, val window: Window) {
        val key: String get() = "r:${window.hours}:${item.id}:${item.deadline}"
    }

    fun due(items: List<AssignmentItem>, now: LocalDateTime): List<Reminder> = items
        .mapNotNull { item ->
            val deadline = item.deadline ?: return@mapNotNull null
            if (isHandedIn(item)) return@mapNotNull null
            val remaining = Duration.between(now, deadline)
            if (remaining.isNegative || remaining.isZero || remaining > Duration.ofHours(24)) {
                return@mapNotNull null
            }
            Reminder(item, if (remaining <= Duration.ofHours(2)) Window.SOON else Window.DAY)
        }
        .sortedBy { it.item.deadline }

    /** Reminders not fired before; [fired] is the persisted key set. */
    fun unfired(due: List<Reminder>, fired: Set<String>): List<Reminder> =
        due.filter { it.key !in fired }

    /**
     * Keys to persist after a run: only keys that are still due. A reminder that left
     * its window (deadline passed, later window, moved deadline) can never fire again
     * under the same key, so the set stays small.
     */
    fun retainedKeys(due: List<Reminder>, fired: Set<String>, justFired: Collection<Reminder>): Set<String> {
        val dueKeys = due.map { it.key }.toSet()
        return (fired + justFired.map { it.key }).filterTo(mutableSetOf()) { it in dueKeys }
    }

    /**
     * Lectio statuses are "Venter" / "Mangler" / "Afleveret" (plus school variants
     * like "Afsluttet" / "Godkendt"). Anything else counts as still open.
     */
    fun isHandedIn(item: AssignmentItem): Boolean {
        val s = item.status.lowercase()
        if (s.contains("ikke")) return false
        return s.contains("afleveret") || s.contains("afsluttet") || s.contains("godkendt")
    }
}

/**
 * Evening homework digest: once per day, from [START_HOUR] until [END_HOUR], list
 * tomorrow's homework the student has not ticked off (feedback 6b5f6332).
 */
object HomeworkReminder {
    const val START_HOUR = 18
    const val END_HOUR = 22

    data class Digest(val date: LocalDate, val items: List<HomeworkItem>)

    /** Whether the worker should look at homework now (avoids a fetch otherwise). */
    fun isDue(now: LocalDateTime, lastFiredFor: LocalDate?): Boolean {
        if (now.hour < START_HOUR || now.hour >= END_HOUR) return false
        return lastFiredFor != now.toLocalDate().plusDays(1)
    }

    /** Tomorrow's open homework; null when the digest is not due. */
    fun digest(items: List<HomeworkItem>, now: LocalDateTime, lastFiredFor: LocalDate?): Digest? {
        if (!isDue(now, lastFiredFor)) return null
        val target = now.toLocalDate().plusDays(1)
        val open = items.filter { item ->
            item.date == target &&
                !item.done &&
                item.status != EventStatus.CANCELLED
        }
        return Digest(target, open)
    }
}
