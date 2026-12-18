package dk.betterlectio.android.feature.forside

import java.time.LocalDateTime

/**
 * What the Skema 'I dag' header needs from Lectio's forside.aspx.
 *
 * Only read-only data: the 'Aktuel information' island, plus the deadline, homework and
 * registrations islands that let 'Brug for dig' work before the Opgaver/Lektier tabs
 * have ever been opened.
 */
data class ForsidePage(
    val announcements: List<ForsideAnnouncement> = emptyList(),
    val deadlines: List<ForsideDeadline> = emptyList(),
    val homework: List<ForsideHomework> = emptyList(),
    val absence: AbsenceIslandState = AbsenceIslandState.Absent,
)

/** A link inside an announcement. [url] is absolute (Lectio-relative paths are resolved). */
data class AnnouncementLink(
    val label: String,
    val url: String,
)

/**
 * One 'Aktuel information' entry. Lectio lists date headings ("Mandag den 14.12.26") as
 * their own rows; the parser folds them into [dateLabel] of the rows that follow.
 */
data class ForsideAnnouncement(
    /** Stable within a page: row index + text hash. */
    val id: String,
    /** Full text, line breaks kept (`<br>` → `\n`). */
    val text: String,
    /** Lectio's own bullet priority (1 = most important, 3 = normal). */
    val priority: Int,
    /** The nearest date heading above this row, if any. */
    val dateLabel: String? = null,
    val links: List<AnnouncementLink> = emptyList(),
) {
    /** First line, for the compact row. */
    val headline: String get() = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: text

    /** True when the full text says more than the headline (worth a 'tap to read'). */
    val hasMore: Boolean get() = text.trim() != headline || links.isNotEmpty()
}

/** An open hand-in from the 'Opgaveaflevering' island (Lectio only lists ones not handed in). */
data class ForsideDeadline(
    val exerciseId: String,
    val title: String,
    val team: String,
    val deadline: LocalDateTime,
)

/** A lesson with homework from the 'Lektier' island. [absId] matches homework/schedule ids. */
data class ForsideHomework(
    val absId: String,
    val team: String,
    val text: String,
    val lessonStart: LocalDateTime?,
)

/**
 * Lectio's own 'Lektioner mangler fraværsårsag' signal on the forside:
 * - [Missing]: the Registreringer island has such a row (Lectio's wording in [text]);
 * - [Clear]: the island is there without it;
 * - [Absent]: this page has no Registreringer island (nothing known).
 */
sealed interface AbsenceIslandState {
    data class Missing(val text: String) : AbsenceIslandState
    data object Clear : AbsenceIslandState
    data object Absent : AbsenceIslandState
}
