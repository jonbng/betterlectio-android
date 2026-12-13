package dk.betterlectio.android.feature.questionnaires

import java.time.LocalDateTime

/** Which island of Lectio's `spoergeskema_rapport.aspx` a row came from. */
enum class QuestionnaireSection {
    /** "Åbne for besvarelse": the student can still answer (or change) it. */
    OPEN,

    /** "Åbne for rapportering": results are available to view. */
    RESULTS,
}

data class Questionnaire(
    val section: QuestionnaireSection,
    /** Lectio's questionnaire id (`?id=`), when the link carries one. */
    val id: String?,
    val title: String,
    val owner: String?,
    /** "Anonym" column (Ja/Nej); null when the column is missing. */
    val anonymous: Boolean?,
    /** "Svarfrist", raw Lectio text (e.g. `16/11-2026 11:00`). */
    val deadlineText: String?,
    val deadline: LocalDateTime?,
    /** "Frigives" (results released). */
    val releaseText: String?,
    /** "Udløber" (results no longer available). */
    val expiresText: String?,
    /** Optional "Besvaret"-style column; null when Lectio doesn't show one. */
    val answered: Boolean?,
    /** Absolute https URL of Lectio's own page for this questionnaire. */
    val url: String,
)

data class QuestionnaireList(
    val open: List<Questionnaire>,
    val results: List<Questionnaire>,
) {
    val isEmpty: Boolean get() = open.isEmpty() && results.isEmpty()

    companion object {
        val Empty = QuestionnaireList(emptyList(), emptyList())
    }
}
