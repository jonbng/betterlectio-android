package dk.betterlectio.android.core.util

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.abs

object LectioDateUtils {
    /** Lectio HTML / API parsing stays on a fixed Danish locale (server language). */
    private val parseLocale = Locale.forLanguageTag("da-DK")
    private val dMy = DateTimeFormatter.ofPattern("d/M-yyyy", parseLocale)
    private val dM = DateTimeFormatter.ofPattern("d/M", parseLocale)
    private val hm = DateTimeFormatter.ofPattern("H:mm", parseLocale)
    private val hmPadded = DateTimeFormatter.ofPattern("HH:mm", parseLocale)

    /** Active app locale for user-facing date labels. */
    private fun displayLocale(): Locale = Locale.getDefault()

    fun isoWeek(date: LocalDate = LocalDate.now()): Int =
        date.get(WeekFields.ISO.weekOfWeekBasedYear())

    fun isoWeekYear(date: LocalDate = LocalDate.now()): Int =
        date.get(WeekFields.ISO.weekBasedYear())

    /**
     * Lectio `week=` query value: zero-padded ISO week + ISO week-year, e.g. `012027`.
     * Always ASCII digits — `"%02d".format()` with the device locale can emit
     * Arabic/Persian/Bengali digits, which Lectio doesn't understand.
     */
    fun lectioWeekParam(year: Int, week: Int): String =
        String.format(Locale.ROOT, "%02d%04d", week, year)

    fun weekStart(year: Int, week: Int): LocalDate =
        LocalDate.of(year, 1, 4)
            .with(WeekFields.ISO.weekOfWeekBasedYear(), week.toLong())
            .with(DayOfWeek.MONDAY)

    /**
     * Parse Lectio date/time strings used across schedule, homework, messages, etc.
     *
     * Supported (iOS + Flutter parity):
     * - `d/M-yyyy HH:mm`, `d/M-yyyy`
     * - `dd-MM-yyyy HH:mm:ss`, `dd-MM-yyyy HH:mm`
     * - `d/M HH:mm`, `d/M`
     * - Weekday-prefixed homework dates: `fr 13/3`, `ma 16/3`
     * - `i dag HH:mm`
     * - Weekday + time from message lists: `to 13:56` (most recent such weekday before [reference])
     *
     * Dates without a year use [defaultYear] when given; otherwise the year that puts
     * the date nearest to [reference] (so "ma 5/1" seen in December is next January,
     * and "28/12" seen in January is last December).
     */
    fun parseLectioDate(
        raw: String,
        defaultYear: Int? = null,
        reference: LocalDate = LocalDate.now(),
    ): LocalDateTime? {
        val t = raw.trim()
        if (t.isEmpty()) return null

        // Homework overview: "fr 13/3" / "ma 16/3" (iOS parseHomeworkDate, Flutter formatTwo)
        parseWeekdayPrefixedDate(t, defaultYear, reference)?.let { return it.atStartOfDay() }

        // Message lists: "to 13:56" = that weekday within the past week (today shows
        // just "13:56"). Unparsed, these sorted below older messages (8eaa470a).
        Regex("""^([a-zA-ZæøåÆØÅ]{2,3})\.?\s+(\d{1,2}:\d{2})$""").find(t)?.let { m ->
            val weekday = danishWeekday(m.groupValues[1]) ?: return@let
            val time = parseLocalTime(m.groupValues[2]) ?: return null
            val back = ((reference.dayOfWeek.value - weekday.value) + 7) % 7
            return LocalDateTime.of(reference.minusDays(if (back == 0) 7L else back.toLong()), time)
        }

        // "d/M H:mm" (no year)
        Regex("""^(\d{1,2})/(\d{1,2})\s+(\d{1,2}:\d{2})$""").find(t)?.let { m ->
            val time = parseLocalTime(m.groupValues[3]) ?: return null
            val date = dateWithoutYear(
                day = m.groupValues[1].toInt(),
                month = m.groupValues[2].toInt(),
                defaultYear = defaultYear,
                reference = reference,
            ) ?: return null
            return LocalDateTime.of(date, time)
        }

        listOf(
            "d/M-yyyy HH:mm",
            "dd-MM-yyyy HH:mm:ss",
            "dd-MM-yyyy HH:mm",
            "d/M-yyyy",
            "HH:mm",
            "H:mm",
        ).forEach { pattern ->
            try {
                val fmt = DateTimeFormatter.ofPattern(pattern, parseLocale)
                return when {
                    pattern.contains("H") && pattern.contains("yyyy") ->
                        LocalDateTime.parse(t, fmt)
                    pattern == "HH:mm" || pattern == "H:mm" ->
                        LocalDateTime.of(reference, LocalTime.parse(t, fmt))
                    else -> LocalDate.parse(t, fmt).atStartOfDay()
                }
            } catch (_: Exception) {
                // try next
            }
        }
        // "i dag 12:00" / weekday forms — best effort
        val todayMatch = Regex("""i dag\s+(\d{1,2}:\d{2})""", RegexOption.IGNORE_CASE).find(t)
        if (todayMatch != null) {
            val time = parseLocalTime(todayMatch.groupValues[1]) ?: return null
            return LocalDateTime.of(reference, time)
        }
        return null
    }

    /**
     * iOS/Flutter homework date: `"fr 13/3"` or `"ma 16/3"` → day/month, year from
     * [defaultYear] or inferred as the one nearest [reference] (see [parseLectioDate]).
     * Also accepts `"13/3"` alone after a weekday token was already stripped.
     */
    fun parseWeekdayPrefixedDate(
        raw: String,
        defaultYear: Int? = null,
        reference: LocalDate = LocalDate.now(),
    ): LocalDate? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        // Optional 1–3 letter weekday token, then d/M or d/M-yyyy
        val m = Regex(
            """^(?:([a-zA-ZæøåÆØÅ]{1,3})\s+)?(\d{1,2})/(\d{1,2})(?:-(\d{4}))?$""",
        ).find(t) ?: return null
        val day = m.groupValues[2].toIntOrNull() ?: return null
        val month = m.groupValues[3].toIntOrNull() ?: return null
        m.groupValues[4].toIntOrNull()?.let { year ->
            return runCatching { LocalDate.of(year, month, day) }.getOrNull()
        }
        return dateWithoutYear(day, month, defaultYear, reference, danishWeekday(m.groupValues[1]))
    }

    private fun dateWithoutYear(
        day: Int,
        month: Int,
        defaultYear: Int?,
        reference: LocalDate,
        weekday: DayOfWeek? = null,
    ): LocalDate? {
        if (defaultYear != null) return runCatching { LocalDate.of(defaultYear, month, day) }.getOrNull()
        return nearestYearDate(day, month, reference, weekday)
    }

    /**
     * The date with [day]/[month] nearest to [reference] (previous, same or next year).
     * A matching [weekday] (from Lectio's "ma 5/1" prefix) wins within half a year.
     */
    fun nearestYearDate(
        day: Int,
        month: Int,
        reference: LocalDate,
        weekday: DayOfWeek? = null,
    ): LocalDate? {
        val candidates = (reference.year - 1..reference.year + 1)
            .mapNotNull { year -> runCatching { LocalDate.of(year, month, day) }.getOrNull() }
            .sortedBy { abs(ChronoUnit.DAYS.between(reference, it)) }
        if (weekday != null) {
            candidates.firstOrNull {
                it.dayOfWeek == weekday && abs(ChronoUnit.DAYS.between(reference, it)) <= 183
            }?.let { return it }
        }
        return candidates.firstOrNull()
    }

    private fun danishWeekday(token: String): DayOfWeek? = when (token.lowercase(parseLocale)) {
        "ma" -> DayOfWeek.MONDAY
        "ti" -> DayOfWeek.TUESDAY
        "on" -> DayOfWeek.WEDNESDAY
        "to" -> DayOfWeek.THURSDAY
        "fr" -> DayOfWeek.FRIDAY
        "lø" -> DayOfWeek.SATURDAY
        "sø" -> DayOfWeek.SUNDAY
        else -> null
    }

    fun parseTimeRange(line: String): Pair<LocalTime, LocalTime>? {
        // Prefer "til" / dash ranges (iOS extractTimes), fall back to first two times.
        val til = Regex("""(\d{1,2}:\d{2})\s+til\s+(\d{1,2}:\d{2})""", RegexOption.IGNORE_CASE)
            .find(line)
        if (til != null) {
            val a = parseLocalTime(til.groupValues[1])
            val b = parseLocalTime(til.groupValues[2])
            if (a != null && b != null) return a to b
        }
        val dash = Regex("""(\d{1,2}:\d{2})\s*-\s*(\d{1,2}:\d{2})""").find(line)
        if (dash != null) {
            val a = parseLocalTime(dash.groupValues[1])
            val b = parseLocalTime(dash.groupValues[2])
            if (a != null && b != null) return a to b
        }
        val times = Regex("""(\d{1,2}:\d{2})""").findAll(line).map { it.groupValues[1] }.toList()
        if (times.size < 2) return null
        val a = parseLocalTime(times[0]) ?: return null
        val b = parseLocalTime(times[1]) ?: return null
        return a to b
    }

    private fun parseLocalTime(raw: String): LocalTime? =
        runCatching { LocalTime.parse(raw, hm) }.getOrNull()
            ?: runCatching { LocalTime.parse(raw, hmPadded) }.getOrNull()

    fun formatHm(time: LocalTime): String = time.format(hmPadded)

    fun formatShortDate(date: LocalDate): String =
        date.format(DateTimeFormatter.ofPattern("EEE d/M", displayLocale()))
}
