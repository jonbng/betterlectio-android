package dk.betterlectio.android.feature.notifications

import dk.betterlectio.android.feature.absence.AbsenceRegistration
import dk.betterlectio.android.feature.grades.GradesReport
import dk.betterlectio.android.feature.messages.MessageThread
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * Pure diff for the "Ny karakter" and "Nyt fravær" notifications (extension parity).
 *
 * Unlike the schedule diff there is no gap rule: a grade or an absence that showed up while
 * the poll was paused is still news when we see it. What stays silent:
 * - the first read (after the upgrade, a new install, or the toggle switched back on) only
 *   records a baseline;
 * - a failed read writes nothing, so the old baseline is compared next time;
 * - an empty list is only trusted where the caller can tell an empty page from a failed one
 *   ([trustEmpty]); otherwise it keeps the baseline, so a later full list is not a burst.
 */
object ItemDiff {
    sealed interface Outcome {
        /** Nothing to store or announce. */
        data object KeepBaseline : Outcome

        /** First comparable read: store [states], announce nothing. */
        data class Baseline(val states: Map<String, String>) : Outcome

        /** Store [states]; [added] ids are new, [changed] ids have another value than before. */
        data class Changes(
            val states: Map<String, String>,
            val added: List<String>,
            val changed: List<String>,
        ) : Outcome {
            val all: List<String> get() = added + changed
        }
    }

    fun diff(
        previous: Map<String, String>?,
        current: Map<String, String>?,
        trustEmpty: Boolean,
    ): Outcome {
        if (current == null) return Outcome.KeepBaseline
        if (current.isEmpty() && !trustEmpty) return Outcome.KeepBaseline
        // A list that went from something to nothing is a page we could not read properly
        // (or a new school year); never let it reset the baseline into a later burst.
        if (current.isEmpty() && !previous.isNullOrEmpty()) return Outcome.KeepBaseline
        if (previous == null) return Outcome.Baseline(current)
        val added = current.keys.filter { it !in previous }
        val changed = current.filter { (k, v) -> previous[k] != null && previous[k] != v }.keys.toList()
        return Outcome.Changes(current, added, changed)
    }
}

/** Grades: one state per filled cell (hold + column) holding its value. */
object GradeNotices {
    private const val SEP = '\u001E'

    fun states(report: GradesReport): Map<String, String> = buildMap {
        report.grades.forEach { row ->
            val hold = row.teamId?.takeIf { it.isNotBlank() } ?: row.team.ifBlank { row.subject }
            row.grades.forEach { (column, cell) ->
                val value = cell.value.trim()
                if (value.isNotEmpty() && hold.isNotBlank()) put("$hold$SEP$column", value)
            }
        }
    }

    /** Subject name to show for a state key ("Matematik"), never the grade itself. */
    fun subjectFor(key: String, report: GradesReport): String {
        val hold = key.substringBefore(SEP)
        val row = report.grades.firstOrNull { (it.teamId?.takeIf { id -> id.isNotBlank() } ?: it.team.ifBlank { it.subject }) == hold }
        return row?.subject?.trim()?.ifEmpty { null } ?: row?.team?.trim().orEmpty().ifEmpty { hold }
    }
}

/** Absence registrations by Lectio's registration id; the state is whether a cause is missing. */
object AbsenceNotices {
    fun states(registrations: List<AbsenceRegistration>): Map<String, String> =
        registrations.filter { it.id.isNotBlank() }
            .associate { it.id to if (it.missingCause) "missing" else "ok" }

    /** "Dansk tir. 15/12" (Danish) / "Dansk Tue 15/12". */
    fun label(registration: AbsenceRegistration, subject: String, locale: Locale): String {
        val date = registration.date ?: registration.registeredAt?.toLocalDate()
        return listOfNotNull(subject.trim().ifEmpty { null }, date?.let { dayLabel(it, locale) }).joinToString(" ")
    }

    fun dayLabel(date: LocalDate, locale: Locale): String {
        // Fixed Danish forms: CLDR has moved between "tir." and "tirs." across JDK and Android versions.
        val weekday = if (locale.language == "da") {
            DANISH_SHORT_WEEKDAYS[date.dayOfWeek.value - 1]
        } else {
            date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
        }
        return "$weekday ${date.dayOfMonth}/${date.monthValue}"
    }

    private val DANISH_SHORT_WEEKDAYS = listOf("man.", "tir.", "ons.", "tor.", "fre.", "lør.", "søn.")
}

/** When the worker may read Karakterer / Fravær again. */
object SlowReadGate {
    const val INTERVAL_MS = 6L * 60 * 60 * 1000

    fun isDue(lastAttemptMs: Long?, nowMs: Long): Boolean =
        lastAttemptMs == null || nowMs < lastAttemptMs || nowMs - lastAttemptMs >= INTERVAL_MS
}

/** More than [MAX_INDIVIDUAL] new items in one run become a single summary that opens the centre. */
object NotificationBatch {
    const val MAX_INDIVIDUAL = 3

    sealed interface Plan<T> {
        data class Individual<T>(val items: List<T>) : Plan<T>
        data class Summary<T>(val items: List<T>) : Plan<T>
    }

    fun <T> plan(items: List<T>): Plan<T> =
        if (items.size > MAX_INDIVIDUAL) Plan.Summary(items) else Plan.Individual(items)
}

/** Which copy the new-message notification uses (strings are filled in by the worker). */
object MessageNotices {
    sealed interface Copy {
        /** "Ny besked fra Jens Jensen" / subject. */
        data class Single(val threadId: String, val sender: String, val subject: String) : Copy

        /** "3 nye beskeder" / "Seneste fra Jens Jensen: Emne". */
        data class Several(val count: Int, val latestSender: String, val latestSubject: String) : Copy
    }

    /** [threads] are the list rows; [addedIds] the ids that are new since the last run. */
    fun copy(addedIds: Collection<String>, threads: List<MessageThread>): Copy? {
        if (addedIds.isEmpty()) return null
        val added = threads.filter { it.id in addedIds }
        val latest = added.maxWithOrNull(compareBy(nullsFirst()) { it.dateChanged }) ?: added.firstOrNull()
        return if (addedIds.size == 1 && latest != null) {
            Copy.Single(latest.id, latest.sender.trim(), latest.topic.trim())
        } else {
            Copy.Several(addedIds.size, latest?.sender?.trim().orEmpty(), latest?.topic?.trim().orEmpty())
        }
    }
}
