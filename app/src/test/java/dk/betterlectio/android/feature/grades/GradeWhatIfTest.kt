package dk.betterlectio.android.feature.grades

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The parse, rounding and weighted-average vectors are the iOS app's `GradeWhatIfTests`
 * (which mirror the extension's grade-calc tests), so the three clients agree on a number.
 * The what-if vectors reuse iOS's sample table (Matematik 10 w2, Fysik 7 w1,5, Biologi added
 * at 12 w1) where Android's per-column model allows it.
 */
class GradeWhatIfTest {

    private typealias W = GradeWhatIf.Weighted

    // MARK: parse (7-trinsskala), shared with iOS

    @Test
    fun all_seven_grades_parse_to_their_value() {
        assertEquals(
            listOf(12.0, 10.0, 7.0, 4.0, 2.0, 0.0, -3.0),
            listOf("12", "10", "7", "4", "02", "00", "-3").map { GradeAverage.gradeToNumber(it) },
        )
        assertEquals(2.0, GradeAverage.gradeToNumber("2"))
        assertEquals(0.0, GradeAverage.gradeToNumber("0"))
        assertEquals(7.0, GradeAverage.gradeToNumber("07"))
    }

    @Test
    fun minus_three_with_unicode_minus_or_en_dash_still_parses() {
        assertEquals(-3.0, GradeAverage.gradeToNumber("−3"))
        assertEquals(-3.0, GradeAverage.gradeToNumber("–3"))
        assertEquals(-3.0, GradeAverage.gradeToNumber(" -3 "))
    }

    @Test
    fun converted_grades_with_a_star_count_as_their_value() {
        assertEquals(12.0, GradeAverage.gradeToNumber("12*"))
    }

    @Test
    fun placeholders_pass_fail_and_unknown_values_are_not_numbers() {
        for (value in listOf("", " ", "-", "–", "--", " ", "Bestået", "Ikke bestået", "IB", "Deltaget", "13", "11", "C", "6")) {
            assertNull("'$value'", GradeAverage.gradeToNumber(value))
        }
    }

    @Test
    fun scale_labels_keep_the_leading_zero() {
        assertEquals(listOf("-3", "00", "02", "4", "7", "10", "12"), GradeWhatIf.SCALE.map { it.label })
        assertEquals(listOf("12", "10", "7", "4", "02", "00", "-3"), listOf(12, 10, 7, 4, 2, 0, -3).map(GradeWhatIf::label))
    }

    // MARK: rounding, shared with iOS

    @Test
    fun rounds_half_away_from_zero_to_one_decimal() {
        assertEquals(7.5, GradeWhatIf.roundHalfUp(7.45), 0.0)
        assertEquals(7.4, GradeWhatIf.roundHalfUp(7.44999), 0.0)
        assertEquals(10.0, GradeWhatIf.roundHalfUp(9.95), 0.0)
        assertEquals(2.1, GradeWhatIf.roundHalfUp(2.05), 0.0) // 2.05 is 2.04999… in binary
        assertEquals(-0.1, GradeWhatIf.roundHalfUp(-0.05), 0.0)
        assertEquals(0.0, GradeWhatIf.roundHalfUp(-0.04), 0.0)
        assertEquals(2.68, GradeWhatIf.roundHalfUp(2.675, decimals = 2), 0.0)
    }

    @Test
    fun format_decimal_da_uses_a_decimal_comma() {
        assertEquals("7,5", GradeWhatIf.formatDecimalDa(7.456))
        assertEquals("7,0", GradeWhatIf.formatDecimalDa(7.0, decimals = 1))
        assertEquals("7,46", GradeWhatIf.formatDecimalDa(7.456, decimals = 2))
    }

    @Test
    fun format_weight() {
        assertEquals("2", GradeWhatIf.formatWeight(2.0))
        assertEquals("1,5", GradeWhatIf.formatWeight(1.5))
        assertEquals("0,75", GradeWhatIf.formatWeight(0.75))
        assertEquals("0,25", GradeWhatIf.formatWeight(0.25))
    }

    // MARK: weightedAverage, shared with iOS

    @Test
    fun weights_matter() {
        // A-level 12 (w2) + C-level 2 (w1) → (24 + 2) / 3 = 8.666…
        val avg = GradeWhatIf.weightedAverage(listOf(W(12.0, 2.0), W(2.0, 1.0)))!!
        assertEquals(8.6667, avg.raw, 0.00005)
        assertEquals(8.7, avg.rounded, 0.0)
        assertEquals(3.0, avg.totalWeight, 0.0)
        assertEquals(2, avg.count)
    }

    @Test
    fun negative_grades_pull_the_average_down() {
        val avg = GradeWhatIf.weightedAverage(listOf(W(-3.0, 1.0), W(0.0, 1.0), W(4.0, 1.0)))!!
        assertEquals(1.0 / 3.0, avg.raw, 5e-7)
        assertEquals(0.3, avg.rounded, 0.0)
    }

    @Test
    fun zero_negative_and_nan_weights_are_ignored_and_empty_is_null() {
        assertNull(GradeWhatIf.weightedAverage(emptyList()))
        assertNull(GradeWhatIf.weightedAverage(listOf(W(7.0, 0.0))))
        val avg = GradeWhatIf.weightedAverage(listOf(W(7.0, 1.0), W(12.0, -1.0), W(12.0, Double.NaN)))!!
        assertEquals(7.0, avg.raw, 0.0)
    }

    @Test
    fun nv_ap_at_a_quarter_barely_moves_the_average() {
        val avg = GradeWhatIf.weightedAverage(listOf(W(10.0, 1.0), W(-3.0, 0.25)))!!
        assertEquals(7.4, avg.raw, 5e-7)
    }

    // MARK: what-if on a grade table

    private val col = "årskarakter"

    private fun row(subject: String, value: String?, weight: Double? = null) = GradeRow(
        team = "3v ${subject.take(2)}",
        subject = subject,
        grades = value?.let { mapOf(col to GradeCellValue(it, weight = weight)) }.orEmpty(),
    )

    /** iOS's sample: Matematik A 10 (w2), Fysik B 7 (w1,5), Religion Bestået, Biologi without a grade. */
    private val sample = listOf(
        row("Matematik A", "10", 2.0),
        row("Fysik B", "7", 1.5),
        row("Religion C", "Bestået"),
        row("Biologi C", null),
    )

    @Test
    fun only_seven_step_grades_become_lines() {
        val lines = GradeWhatIf.lines(sample, col)
        assertEquals(listOf("Matematik A", "Fysik B"), lines.map { it.subject })
        assertEquals(listOf(10, 7), lines.map { it.value })
        assertEquals(listOf(2.0, 1.5), lines.map { it.weight })
    }

    @Test
    fun a_cell_without_a_weight_counts_with_one() {
        val lines = GradeWhatIf.lines(listOf(row("Dansk A", "7")), col)
        assertEquals(1.0, lines.single().weight, 0.0)
    }

    @Test
    fun empty_state_is_the_real_average_and_matches_grade_average() {
        val lines = GradeWhatIf.lines(sample, col)
        val result = GradeWhatIf.result(lines, GradeWhatIf.State())
        // (10·2 + 7·1,5) / 3,5 = 8,714… → 8,7
        assertEquals(30.5 / 3.5, result.now!!.raw, 1e-9)
        assertEquals(8.7, result.now!!.rounded, 0.0)
        assertEquals(result.now, result.then)
        assertEquals(GradeAverage.weightedAverage(sample, col)!!, result.now!!.raw, 1e-12)
    }

    @Test
    fun adding_a_grade_updates_the_result_and_the_delta() {
        val lines = GradeWhatIf.lines(sample, col)
        // Biologi gets a 12 with weight 1: (20 + 10,5 + 12) / 4,5 = 9,444… → 9,4
        val state = GradeWhatIf.State().add(12, 1.0)
        val result = GradeWhatIf.result(lines, state)
        assertEquals(9.4, result.then!!.rounded, 0.0)
        assertEquals("+0,7", GradeWhatIf.delta(result.now!!.rounded, result.then!!.rounded))
        assertEquals(1, state.changeCount)
    }

    @Test
    fun replacing_a_grade_updates_the_result() {
        val lines = GradeWhatIf.lines(sample, col)
        val fysik = lines.first { it.subject == "Fysik B" }
        val state = GradeWhatIf.State().replace(fysik, 12)
        // (20 + 18) / 3,5 = 10,857… → 10,9
        assertEquals(10.9, GradeWhatIf.result(lines, state).then!!.rounded, 0.0)
        assertEquals(12, state.value(fysik))
        // Down instead: (20 + 0) / 3,5 = 5,714… → 5,7, and the delta is negative.
        val down = GradeWhatIf.result(lines, GradeWhatIf.State().replace(fysik, 0))
        assertEquals(5.7, down.then!!.rounded, 0.0)
        assertEquals("-3,0", GradeWhatIf.delta(down.now!!.rounded, down.then!!.rounded))
    }

    @Test
    fun weights_of_added_grades_count() {
        val lines = GradeWhatIf.lines(listOf(row("Dansk A", "4")), col)
        val one = GradeWhatIf.State().add(10, 1.0)
        assertEquals(7.0, GradeWhatIf.average(lines, one)!!.raw, 1e-12)
        val heavy = one.updateAdded(one.added.single().id, weight = 2.0)
        assertEquals(8.0, GradeWhatIf.average(lines, heavy)!!.raw, 1e-12)
        val changed = heavy.updateAdded(heavy.added.single().id, value = 12)
        assertEquals((4.0 + 24.0) / 3.0, GradeWhatIf.average(lines, changed)!!.raw, 1e-12)
        assertTrue(changed.removeAdded(changed.added.single().id).isEmpty)
    }

    @Test
    fun picking_lectios_own_grade_clears_the_change() {
        val matematik = GradeWhatIf.lines(sample, col).first()
        var state = GradeWhatIf.State().replace(matematik, 12)
        assertEquals(1, state.changeCount)
        state = state.replace(matematik, 10)
        assertTrue(state.isEmpty)
    }

    @Test
    fun values_off_the_scale_are_refused() {
        val matematik = GradeWhatIf.lines(sample, col).first()
        assertTrue(GradeWhatIf.State().replace(matematik, 11).isEmpty)
        assertTrue(GradeWhatIf.State().add(13).isEmpty)
        val added = GradeWhatIf.State().add(7)
        assertEquals(7, added.updateAdded(added.added.single().id, value = 5).added.single().value)
    }

    @Test
    fun an_empty_column_has_no_average_until_a_grade_is_added() {
        val lines = GradeWhatIf.lines(listOf(row("Biologi C", null), row("Religion C", "Bestået")), col)
        assertTrue(lines.isEmpty())
        val none = GradeWhatIf.result(lines, GradeWhatIf.State())
        assertNull(none.now)
        assertNull(none.then)
        val added = GradeWhatIf.result(lines, GradeWhatIf.State().add(7))
        assertNull(added.now)
        assertNotNull(added.then)
        assertEquals(7.0, added.then!!.rounded, 0.0)
        assertNull(GradeWhatIf.delta(added.now?.rounded, added.then?.rounded))
    }

    @Test
    fun sanitize_drops_changes_for_lines_that_are_gone() {
        val lines = GradeWhatIf.lines(sample, col)
        val matematik = lines.first()
        val state = GradeWhatIf.State(replaced = mapOf(matematik.id to 4, "gone|Gone A" to 12))
        assertEquals(mapOf(matematik.id to 4), state.sanitized(lines).replaced)
    }

    @Test
    fun another_column_does_not_see_this_columns_grades() {
        val rows = listOf(
            GradeRow(
                team = "2v Ma",
                subject = "Matematik A",
                grades = mapOf(
                    "1.standpunkt" to GradeCellValue("4"),
                    "2.standpunkt" to GradeCellValue("7"),
                ),
            ),
        )
        assertEquals(listOf(4), GradeWhatIf.lines(rows, "1.standpunkt").map { it.value })
        assertEquals(listOf(7), GradeWhatIf.lines(rows, "2.standpunkt").map { it.value })
        assertFalse(GradeWhatIf.lines(rows, "1.standpunkt").first().id == GradeWhatIf.lines(rows, "2.standpunkt").first().id)
    }

    @Test
    fun delta_text() {
        assertEquals("+0,7", GradeWhatIf.delta(8.7, 9.4))
        assertEquals("-1,2", GradeWhatIf.delta(8.7, 7.5))
        assertEquals("±0,0", GradeWhatIf.delta(8.7, 8.7))
        assertNull(GradeWhatIf.delta(null, 8.7))
    }
}
