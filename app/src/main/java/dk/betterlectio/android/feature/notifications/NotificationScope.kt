package dk.betterlectio.android.feature.notifications

import dk.betterlectio.android.feature.calendarfeed.SchoolYearGuard
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.time.LocalDate

/**
 * List-scope fingerprints for [NotificationSnapshotDiff], read from the raw Lectio page the
 * worker just fetched.
 *
 * Lectio keeps list filters in the server session: the selected school year (`ChooseTerm`) on
 * every page, and on Opgaver "Vis kun aktuelle", "Vis kun for indeværende skoleår" and the
 * "Vis for hold" filter. When any of them changes, ids appear and disappear without anything
 * having happened to them, so the snapshot is re-taken silently.
 *
 * While another school year is selected the page shows unrelated data, so the run is skipped
 * entirely ([Verdict.Skip]) and the previous snapshot stays as it was.
 */
object NotificationScope {
    sealed interface Verdict {
        data class Compare(val scope: String) : Verdict
        data class Skip(val reason: String) : Verdict
    }

    const val MESSAGES_UNREAD = "unread"

    /** Own schedule week. The week itself is not part of the scope: new ids are never news. */
    fun schedule(html: String, year: Int, week: Int, today: LocalDate): Verdict {
        val menu = SchoolYearGuard.readMenu(html)
        if (SchoolYearGuard.status(menu, today) is SchoolYearGuard.Status.Other) {
            return Verdict.Skip("other_school_year")
        }
        // A page with day columns for another week answers a different question. A page with
        // no day columns at all (a layout change) is still compared: the parser decides.
        if (html.contains("data-date=\"") && !SchoolYearGuard.htmlShowsWeek(html, year, week)) {
            return Verdict.Skip("wrong_week")
        }
        return Verdict.Compare(yearPart(menu))
    }

    /** OpgaverElev: school year plus the page's own filters. */
    fun assignments(html: String, today: LocalDate): Verdict {
        val menu = SchoolYearGuard.readMenu(html)
        if (SchoolYearGuard.status(menu, today) is SchoolYearGuard.Status.Other) {
            return Verdict.Skip("other_school_year")
        }
        val doc = Jsoup.parse(html)
        val parts = listOf(
            yearPart(menu),
            "current=" + checkbox(doc, "s_m_Content_Content_CurrentExerciseFilterCB"),
            "term=" + checkbox(doc, "s_m_Content_Content_ShowThisTermOnlyCB"),
            "hold=" + (doc.getElementById("s_m_Content_Content_FilterHoldelementDD_inpid")?.attr("value")?.trim() ?: "?"),
        )
        return Verdict.Compare(parts.joinToString(";"))
    }

    /** material_lektieoversigt: only the school year scopes it. */
    fun homework(html: String, today: LocalDate): Verdict {
        val menu = SchoolYearGuard.readMenu(html)
        if (SchoolYearGuard.status(menu, today) is SchoolYearGuard.Status.Other) {
            return Verdict.Skip("other_school_year")
        }
        return Verdict.Compare(yearPart(menu))
    }

    private fun yearPart(menu: SchoolYearGuard.Menu?): String = "year=" + (menu?.selected?.toString() ?: "?")

    /** "1" checked, "0" unchecked, "?" when the page has no such box (layout change). */
    private fun checkbox(doc: Document, id: String): String {
        val box = doc.getElementById(id) ?: return "?"
        return if (box.hasAttr("checked")) "1" else "0"
    }
}
