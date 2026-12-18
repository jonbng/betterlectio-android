package dk.betterlectio.android.ui.onboarding

import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingSoftSkipTest {
    @Test
    fun skipWithoutShaking_appearsWithinThreeSeconds() {
        assertTrue(SOFT_SKIP_DELAY_MS in 1L..3_000L)
    }
}
