package dk.betterlectio.android.ui.screens.more

import dk.betterlectio.android.feature.grades.GradeRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MoreListKeyTest {

    @Test
    fun rootSettingsAndRoomsGetDistinctKeys() {
        val keys = listOf(MoreDestination.ROOT, MoreDestination.SETTINGS, MoreDestination.ROOMS)
            .map { moreListKey(it, null) }
        assertEquals(3, keys.toSet().size)
    }

    @Test
    fun gradesOverviewAndDetailDiffer() {
        val detailKey = gradeDetailListKey(GradeRow(team = "1a Ma", subject = "Matematik", teamId = "123"))
        assertNotEquals(
            moreListKey(MoreDestination.GRADES, null),
            moreListKey(MoreDestination.GRADES, detailKey),
        )
    }

    @Test
    fun twoDifferentDetailsDiffer() {
        val math = gradeDetailListKey(GradeRow(team = "1a Ma", subject = "Matematik", teamId = "123"))
        val danish = gradeDetailListKey(GradeRow(team = "1a Da", subject = "Dansk", teamId = "456"))
        assertNotEquals(math, danish)
        assertNotEquals(
            moreListKey(MoreDestination.GRADES, math),
            moreListKey(MoreDestination.GRADES, danish),
        )
        // Rows without a team id still separate by team and subject.
        val a = gradeDetailListKey(GradeRow(team = "1a Ma", subject = "Matematik"))
        val b = gradeDetailListKey(GradeRow(team = "1a Da", subject = "Dansk"))
        assertNotEquals(a, b)
    }

    @Test
    fun sameInputsGiveStableKey() {
        assertEquals(moreListKey(MoreDestination.SETTINGS, null), moreListKey(MoreDestination.SETTINGS, null))
        val row = GradeRow(team = "1a Ma", subject = "Matematik", teamId = "123")
        assertEquals(
            moreListKey(MoreDestination.GRADES, gradeDetailListKey(row)),
            moreListKey(MoreDestination.GRADES, gradeDetailListKey(row.copy())),
        )
        assertEquals("GRADES:detail:123", moreListKey(MoreDestination.GRADES, "123"))
    }
}
