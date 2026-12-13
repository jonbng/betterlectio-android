package dk.betterlectio.android.feature.assignments

import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

/**
 * Exact deadline wording (feedback f12323bb: "show what time it must be handed in").
 * Pure so list, detail and reminder notifications format the same way.
 */
object DeadlineLabels {
    /** "23:59" — always ASCII digits, 24-hour clock (Lectio's own format). */
    fun time(deadline: LocalDateTime): String =
        String.format(Locale.ROOT, "%02d:%02d", deadline.hour, deadline.minute)

    /** "fredag 18/12 kl. 23:59" (Danish) / "Friday 18/12 23:59" (other locales). */
    fun exact(deadline: LocalDateTime, locale: Locale): String {
        val weekday = deadline.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
        val day = "$weekday ${deadline.dayOfMonth}/${deadline.monthValue}"
        return if (locale.language == "da") "$day kl. ${time(deadline)}" else "$day ${time(deadline)}"
    }

    /** List/card label: relative day plus the clock time, e.g. "I morgen · 23:59". */
    fun withTime(relative: String, deadline: LocalDateTime): String = "$relative · ${time(deadline)}"
}
