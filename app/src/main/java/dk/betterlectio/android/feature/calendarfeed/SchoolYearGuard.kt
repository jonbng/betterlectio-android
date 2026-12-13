package dk.betterlectio.android.feature.calendarfeed

import dk.betterlectio.android.core.util.LectioDateUtils
import java.time.LocalDate

/**
 * Lectio keeps the selected school year ("skoleår", the `ChooseTerm` select in the
 * page header) in the SERVER session. While a student has last year selected,
 * `SkemaNy.aspx?week=` for a week outside it comes back as an unrelated (usually
 * empty) week. Anything that writes fetched weeks to the shared backend, and from
 * there into the calendar feed, must skip writing while another year is selected.
 *
 * Port of the browser extension's `lib/school-year.ts` (raw-HTML variant).
 */
object SchoolYearGuard {
    data class Menu(val selected: Int, val options: List<Int>, val disabled: Boolean)

    sealed interface Status {
        data object Current : Status
        data class Other(val selected: Int, val current: Int) : Status
        data object Unknown : Status
    }

    private val SELECT_START = Regex("""<select\b[^>]*\bid="s_m_ChooseTerm_term"""", RegexOption.IGNORE_CASE)
    private val OPTION = Regex("""<option\b([^>]*)>""", RegexOption.IGNORE_CASE)
    private val VALUE = Regex("""\bvalue\s*=\s*["']?([^"'\s>]*)""", RegexOption.IGNORE_CASE)
    private val SELECTED = Regex("""\bselected\b""", RegexOption.IGNORE_CASE)
    private val DISABLED = Regex("""\bdisabled\b""", RegexOption.IGNORE_CASE)
    private val DATA_DATE = Regex("""data-date="(\d{4})-(\d{2})-(\d{2})"""")

    fun readMenu(html: String): Menu? {
        val start = SELECT_START.find(html) ?: return null
        val tagEnd = html.indexOf('>', start.range.first)
        if (tagEnd == -1) return null
        val end = html.indexOf("</select>", tagEnd, ignoreCase = true)
        if (end == -1) return null
        val tag = html.substring(start.range.first, tagEnd + 1)
        val body = html.substring(tagEnd + 1, end)
        val options = mutableListOf<Int>()
        var selected: Int? = null
        for (match in OPTION.findAll(body)) {
            val attrs = match.groupValues[1]
            val year = VALUE.find(attrs)?.groupValues?.get(1)?.let(::parseYear) ?: continue
            options += year
            if (SELECTED.containsMatchIn(attrs)) selected = year
        }
        // Browsers select the first option when none is marked.
        val resolved = selected ?: options.firstOrNull() ?: return null
        return Menu(resolved, options, DISABLED.containsMatchIn(tag))
    }

    /** Danish school years start in August: Aug 2026 – Jul 2027 is 2026. */
    fun schoolYearFor(date: LocalDate): Int = if (date.monthValue >= 8) date.year else date.year - 1

    /** "Current" for this menu, handling the summer rollover (new year not offered yet / next year early). */
    fun currentSchoolYear(options: List<Int>, today: LocalDate): Int {
        val expected = schoolYearFor(today)
        if (options.isEmpty() || expected in options) return expected
        return options.filter { it <= expected }.maxOrNull() ?: options.minOrNull() ?: expected
    }

    fun status(menu: Menu?, today: LocalDate): Status {
        if (menu == null || menu.disabled) return Status.Unknown
        val current = currentSchoolYear(menu.options, today)
        return if (menu.selected == current) Status.Current else Status.Other(menu.selected, current)
    }

    fun status(html: String, today: LocalDate = LocalDate.now()): Status = status(readMenu(html), today)

    /**
     * True when the SkemaNy page has a `data-date` day column in ISO week [year]/[week].
     * Lectio answers a week outside the selected school year with some other week; such a
     * page must never be written as the requested week.
     */
    fun htmlShowsWeek(html: String, year: Int, week: Int): Boolean =
        DATA_DATE.findAll(html).any { match ->
            val (y, m, d) = match.destructured
            val date = runCatching { LocalDate.of(y.toInt(), m.toInt(), d.toInt()) }.getOrNull()
            date != null && LectioDateUtils.isoWeekYear(date) == year && LectioDateUtils.isoWeek(date) == week
        }

    /** Whether a fetched own-schedule week may be written to the backend. */
    fun isSafeToSync(html: String, year: Int, week: Int, today: LocalDate = LocalDate.now()): Boolean =
        status(html, today) !is Status.Other && htmlShowsWeek(html, year, week)

    private fun parseYear(value: String): Int? {
        val trimmed = value.trim()
        if (trimmed.length != 4) return null
        return trimmed.toIntOrNull()?.takeIf { it in 2000..2100 }
    }
}
