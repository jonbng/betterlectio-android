package dk.betterlectio.android

import dk.betterlectio.android.PostHogGate.Setup
import org.junit.Assert.assertEquals
import org.junit.Test

class PostHogGateTest {
    @Test
    fun debug_builds_never_set_posthog_up_even_with_a_key() {
        assertEquals(Setup.SKIPPED_DEBUG, PostHogGate.setup(adminBuild = false, debugBuild = true, apiKey = "phc_x"))
        assertEquals(Setup.SKIPPED_DEBUG, PostHogGate.setup(adminBuild = false, debugBuild = true, apiKey = ""))
    }

    @Test
    fun release_with_a_key_is_the_only_enabled_case() {
        assertEquals(Setup.ENABLED, PostHogGate.setup(adminBuild = false, debugBuild = false, apiKey = "phc_x"))
        assertEquals(Setup.SKIPPED_NO_KEY, PostHogGate.setup(adminBuild = false, debugBuild = false, apiKey = " "))
        assertEquals(Setup.SKIPPED_ADMIN, PostHogGate.setup(adminBuild = true, debugBuild = false, apiKey = "phc_x"))
    }
}
