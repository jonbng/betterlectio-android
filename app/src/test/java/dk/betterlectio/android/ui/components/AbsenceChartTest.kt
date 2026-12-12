package dk.betterlectio.android.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class AbsenceChartTest {
    @Test
    fun zeroAbsenceDrawsNoBar() {
        assertEquals(0f, absenceBarWidthFraction(0.0, 0.2), 0f)
        assertEquals(0f, absenceBarWidthFraction(0.0, 0.0), 0f)
    }

    @Test
    fun smallAbsenceKeepsVisibleMinimum() {
        assertEquals(0.02f, absenceBarWidthFraction(0.0001, 0.5), 0.0001f)
    }

    @Test
    fun largestBarFillsTrack() {
        assertEquals(1f, absenceBarWidthFraction(0.12, 0.12), 0.0001f)
        assertEquals(0.5f, absenceBarWidthFraction(0.06, 0.12), 0.0001f)
    }
}
