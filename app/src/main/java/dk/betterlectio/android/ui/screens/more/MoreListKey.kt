package dk.betterlectio.android.ui.screens.more

import dk.betterlectio.android.feature.grades.GradeRow

/**
 * Identity of the scroll list shown on a Mere sub-page. A new key means a fresh list
 * that opens at the top, so every sub-page (and each open grade detail) gets its own
 * position instead of inheriting the menu's offset.
 */
fun moreListKey(destination: MoreDestination, gradeDetailKey: String?): String =
    if (gradeDetailKey == null) destination.name else "${destination.name}:detail:$gradeDetailKey"

/** Stable per-subject key for an open grade detail. */
fun gradeDetailListKey(row: GradeRow): String = row.teamId ?: "${row.team}|${row.subject}"
