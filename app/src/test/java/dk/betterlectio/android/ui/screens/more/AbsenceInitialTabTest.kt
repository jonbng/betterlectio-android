package dk.betterlectio.android.ui.screens.more

import dk.betterlectio.android.feature.forside.NeedsYouRanking
import org.junit.Assert.assertEquals
import org.junit.Test

class AbsenceInitialTabTest {
    @Test
    fun `missing cause from Brug for dig opens Registreringer`() {
        assertEquals(1, initialAbsenceTab(NeedsYouRanking.Target.Absence))
    }

    @Test
    fun `anything else opens Oversigt`() {
        assertEquals(0, initialAbsenceTab(null))
        assertEquals(0, initialAbsenceTab(NeedsYouRanking.Target.Homework("h1")))
    }
}
