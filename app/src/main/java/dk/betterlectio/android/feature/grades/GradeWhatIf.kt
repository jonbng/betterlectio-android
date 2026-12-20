package dk.betterlectio.android.feature.grades

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/**
 * "Hvad nu hvis" on Karakterer: try a different grade for a subject, or add a grade that
 * isn't given yet, and see the column's weighted average move. Pure and local: nothing here is
 * saved, synced or sent to Lectio.
 *
 * Counting follows [GradeAverage]: one column at a time, only 7-trins grades count, the weight
 * comes from Lectio's cell (default 1), and a weight of 0 or less (or NaN) is skipped. The
 * result line rounds half away from zero to one decimal, like the iOS app and the extension.
 */
object GradeWhatIf {

    /** One step of the 7-trinsskala, lowest first (the order the picker shows). */
    data class Step(val value: Int, val label: String)

    val SCALE: List<Step> = listOf(
        Step(-3, "-3"),
        Step(0, "00"),
        Step(2, "02"),
        Step(4, "4"),
        Step(7, "7"),
        Step(10, "10"),
        Step(12, "12"),
    )

    /** Weights offered for an added grade. */
    val ADD_WEIGHTS: List<Double> = listOf(0.25, 0.5, 1.0, 1.5, 2.0)

    /** A grade that counts in [columnKey] today: one per subject row with a 7-trins value. */
    data class Line(
        val id: String,
        val subject: String,
        val team: String,
        val value: Int,
        val weight: Double,
    )

    /** A grade the student added in the sheet. */
    data class Added(val id: Int, val value: Int, val weight: Double = 1.0)

    /**
     * What the student changed: [replaced] maps a [Line.id] to the grade they picked instead;
     * [added] are extra grades. Empty = the real average.
     */
    data class State(
        val replaced: Map<String, Int> = emptyMap(),
        val added: List<Added> = emptyList(),
    ) {
        val isEmpty: Boolean get() = replaced.isEmpty() && added.isEmpty()
        val changeCount: Int get() = replaced.size + added.size

        /** The grade [line] counts with now. */
        fun value(line: Line): Int = replaced[line.id] ?: line.value

        /** Picks [value] for [line]; picking Lectio's own grade clears the change. */
        fun replace(line: Line, value: Int): State {
            if (SCALE.none { it.value == value }) return this
            return if (value == line.value) copy(replaced = replaced - line.id)
            else copy(replaced = replaced + (line.id to value))
        }

        fun add(value: Int = 7, weight: Double = 1.0): State {
            if (SCALE.none { it.value == value }) return this
            val id = (added.maxOfOrNull { it.id } ?: 0) + 1
            return copy(added = added + Added(id, value, weight))
        }

        fun updateAdded(id: Int, value: Int? = null, weight: Double? = null): State =
            copy(
                added = added.map { a ->
                    if (a.id != id) a
                    else a.copy(
                        value = value?.takeIf { v -> SCALE.any { it.value == v } } ?: a.value,
                        weight = weight ?: a.weight,
                    )
                },
            )

        fun removeAdded(id: Int): State = copy(added = added.filterNot { it.id == id })

        /** Drops changes for lines that are gone (another column, a reload). */
        fun sanitized(lines: List<Line>): State {
            val ids = lines.map { it.id }.toSet()
            return copy(replaced = replaced.filterKeys { it in ids })
        }
    }

    /** A value with its weight, the input of [weightedAverage]. */
    data class Weighted(val value: Double, val weight: Double)

    data class Average(val raw: Double, val rounded: Double, val totalWeight: Double, val count: Int)

    /** The lines that count in [columnKey]; rows without a 7-trins grade there are left out. */
    fun lines(rows: List<GradeRow>, columnKey: String): List<Line> =
        rows.mapIndexedNotNull { index, row ->
            val cell = row.cell(columnKey) ?: return@mapIndexedNotNull null
            val value = GradeAverage.gradeToNumber(cell.value)?.toInt() ?: return@mapIndexedNotNull null
            Line(
                id = listOf(row.teamId.orEmpty(), row.team, row.subject, columnKey, index.toString())
                    .joinToString("|"),
                subject = row.subject,
                team = row.team,
                value = value,
                weight = cell.weight ?: 1.0,
            )
        }

    /** Weighted average; null when nothing has a usable weight. */
    fun weightedAverage(items: List<Weighted>): Average? {
        var sum = 0.0
        var weight = 0.0
        var count = 0
        for (item in items) {
            if (item.weight.isNaN() || item.weight <= 0.0) continue
            sum += item.value * item.weight
            weight += item.weight
            count++
        }
        if (weight <= 0.0) return null
        val raw = sum / weight
        return Average(raw = raw, rounded = roundHalfUp(raw), totalWeight = weight, count = count)
    }

    /** The column's average with [state] applied (or the real one for an empty state). */
    fun average(lines: List<Line>, state: State = State()): Average? =
        weightedAverage(
            lines.map { Weighted(state.value(it).toDouble(), it.weight) } +
                state.added.map { Weighted(it.value.toDouble(), it.weight) },
        )

    /** Now and with the changes, for the sheet's live line. */
    data class Result(val now: Average?, val then: Average?)

    fun result(lines: List<Line>, state: State): Result =
        Result(now = average(lines), then = average(lines, state.sanitized(lines)))

    /** Rounds half away from zero ("7,45" → 7,5; "2,05" → 2,1), on the decimal text. */
    fun roundHalfUp(value: Double, decimals: Int = 1): Double {
        if (value.isNaN() || value.isInfinite()) return value
        return BigDecimal(value.toString()).setScale(decimals, RoundingMode.HALF_UP).toDouble() + 0.0
    }

    /** "7,5" — Danish decimal comma, fixed decimals. */
    fun formatDecimalDa(value: Double, decimals: Int = 1): String =
        BigDecimal(roundHalfUp(value, decimals).toString())
            .setScale(decimals, RoundingMode.HALF_UP)
            .toPlainString()
            .replace('.', ',')

    /** "+0,7" / "-1,2" / "±0,0" between two rounded averages. */
    fun delta(from: Double?, to: Double?): String? {
        if (from == null || to == null) return null
        val d = roundHalfUp(to - from)
        return when {
            d > 0 -> "+" + formatDecimalDa(d)
            d < 0 -> "-" + formatDecimalDa(-d)
            else -> "±0,0"
        }
    }

    /** "2", "1,5", "0,75", "0,25". */
    fun formatWeight(weight: Double): String =
        BigDecimal(weight.toString()).stripTrailingZeros().toPlainString().replace('.', ',')

    /** The picker label of [value] ("02", "00", "-3"). */
    fun label(value: Int): String = SCALE.firstOrNull { it.value == value }?.label
        ?: String.format(Locale.ROOT, "%d", value)
}
