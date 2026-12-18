package dk.betterlectio.android.ui.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MitID app-switch launch rules. All URLs are synthetic (same shape as MitID's web client
 * produces); nothing here talks to MitID or Lectio.
 */
class ExternalAppLaunchPolicyTest {

    private val appSwitch =
        "https://appswitch.mitid.dk/?ticket=SYNTHETIC-TICKET-123&returnUrl=Chrome&lang=da"

    @Test
    fun appSwitch_firstAttempt_targetsMitIdPackage_browsable_noChooser_noNewTask() {
        val first = ExternalAppLaunchPolicy.attemptsFor(appSwitch).first()
        assertEquals(ExternalLaunchAttempt.Kind.MITID_APP, first.kind)
        assertEquals("dk.mitid.app.android", first.packageName)
        assertEquals("android.intent.action.VIEW", first.action)
        assertTrue(first.browsable)
        assertFalse(first.useChooser)
        assertFalse(first.newTask)
    }

    @Test
    fun appSwitch_fallback_isPlainView_thenNothingElse() {
        val attempts = ExternalAppLaunchPolicy.attemptsFor(appSwitch)
        assertEquals(2, attempts.size)
        val fallback = attempts[1]
        assertEquals(ExternalLaunchAttempt.Kind.ANY_APP, fallback.kind)
        assertEquals("android.intent.action.VIEW", fallback.action)
        assertNull(fallback.packageName)
        assertFalse(fallback.browsable)
        assertFalse(fallback.useChooser)
        assertFalse(fallback.newTask)
    }

    @Test
    fun noAttempt_everUsesChooserOrNewTask() {
        val urls = listOf(
            appSwitch,
            "https://appswitch.mitid.dk/launch?ticket=x",
            "mitid://login?x=1",
            "intent://launch#Intent;scheme=mitid;package=dk.mitid.app.android;end",
            "mailto:someone@example.com",
        )
        for (url in urls) {
            for (a in ExternalAppLaunchPolicy.attemptsFor(url)) {
                assertFalse("chooser for $url", a.useChooser)
                assertFalse("new task for $url", a.newTask)
            }
        }
    }

    @Test
    fun appSwitch_urlPassedThroughVerbatim_keepsReturnUrl() {
        for (a in ExternalAppLaunchPolicy.attemptsFor(appSwitch)) {
            assertEquals(appSwitch, a.uri)
            assertEquals("Chrome", ExternalAppLaunchPolicy.queryParam(a.uri, "returnUrl"))
        }
    }

    @Test
    fun appSwitch_launchPath_variant_alsoTargetsMitId() {
        val attempts =
            ExternalAppLaunchPolicy.attemptsFor("https://appswitch.mitid.dk/launch?ticket=abc")
        assertEquals(ExternalLaunchAttempt.Kind.MITID_APP, attempts.first().kind)
    }

    @Test
    fun mitidScheme_triesPackageThenPlain() {
        val attempts = ExternalAppLaunchPolicy.attemptsFor("mitid://approve?t=1")
        assertEquals(
            listOf(ExternalLaunchAttempt.Kind.MITID_APP, ExternalLaunchAttempt.Kind.ANY_APP),
            attempts.map { it.kind },
        )
        assertEquals("dk.mitid.app.android", attempts.first().packageName)
    }

    @Test
    fun intentUri_singleSanitisedAttempt() {
        val url = "intent://launch#Intent;scheme=mitid;package=dk.mitid.app.android;end"
        val attempts = ExternalAppLaunchPolicy.attemptsFor(url)
        assertEquals(1, attempts.size)
        assertEquals(ExternalLaunchAttempt.Kind.INTENT_URI, attempts.single().kind)
        assertTrue(attempts.single().browsable)
        assertEquals(url, attempts.single().uri)
    }

    @Test
    fun lookalikeHost_isNotTreatedAsMitId() {
        val attempts = ExternalAppLaunchPolicy.attemptsFor("mailto:appswitch.mitid.dk@example.com")
        assertTrue(attempts.none { it.packageName == ExternalAppLaunchPolicy.MITID_PACKAGE })
    }

    // --- fallback order ---

    @Test
    fun launchFirst_stopsAtMitIdApp_whenItStarts() {
        val tried = mutableListOf<ExternalLaunchAttempt.Kind>()
        val attempts = ExternalAppLaunchPolicy.attemptsFor(appSwitch)
        val started = ExternalAppLaunchPolicy.launchFirst(attempts) {
            tried += it.kind
            ExternalLaunchResult.STARTED
        }
        assertSame(attempts[0], started)
        assertEquals(listOf(ExternalLaunchAttempt.Kind.MITID_APP), tried)
    }

    @Test
    fun launchFirst_noMitIdApp_fallsBackToPlainView() {
        val tried = mutableListOf<ExternalLaunchAttempt.Kind>()
        val attempts = ExternalAppLaunchPolicy.attemptsFor(appSwitch)
        val started = ExternalAppLaunchPolicy.launchFirst(attempts) {
            tried += it.kind
            if (it.kind == ExternalLaunchAttempt.Kind.MITID_APP) {
                ExternalLaunchResult.NO_HANDLER
            } else {
                ExternalLaunchResult.STARTED
            }
        }
        assertSame(attempts[1], started)
        assertEquals(
            listOf(ExternalLaunchAttempt.Kind.MITID_APP, ExternalLaunchAttempt.Kind.ANY_APP),
            tried,
        )
    }

    @Test
    fun launchFirst_nothingHandlesIt_returnsNull_soCallerShowsAppMissing() {
        val attempts = ExternalAppLaunchPolicy.attemptsFor(appSwitch)
        var calls = 0
        val started = ExternalAppLaunchPolicy.launchFirst(attempts) {
            calls++
            ExternalLaunchResult.NO_HANDLER
        }
        assertNull(started)
        assertEquals(2, calls)
    }

    @Test
    fun launchFirst_unexpectedError_doesNotFallThrough() {
        val attempts = ExternalAppLaunchPolicy.attemptsFor(appSwitch)
        var calls = 0
        val started = ExternalAppLaunchPolicy.launchFirst(attempts) {
            calls++
            ExternalLaunchResult.FAILED
        }
        assertNull(started)
        assertEquals(1, calls)
    }

    // --- returnUrl inspection ---

    @Test
    fun returnUrlKind_classifiesWithoutLeakingValues() {
        assertEquals("chrome", ExternalAppLaunchPolicy.returnUrlKind(appSwitch))
        assertEquals(
            "absent",
            ExternalAppLaunchPolicy.returnUrlKind("https://appswitch.mitid.dk/?ticket=1"),
        )
        assertEquals(
            "url",
            ExternalAppLaunchPolicy.returnUrlKind(
                "https://appswitch.mitid.dk/?ticket=1&returnUrl=https%3A%2F%2Fexample.com%2Fcb",
            ),
        )
        assertEquals(
            "other",
            ExternalAppLaunchPolicy.returnUrlKind("https://appswitch.mitid.dk/?returnUrl=Firefox"),
        )
        assertEquals(
            "absent",
            ExternalAppLaunchPolicy.returnUrlKind("https://appswitch.mitid.dk/?returnUrl="),
        )
    }

    @Test
    fun queryParam_isCaseInsensitive_andDecodes() {
        assertEquals(
            "https://x.example/a b",
            ExternalAppLaunchPolicy.queryParam(
                "https://appswitch.mitid.dk/?RETURNURL=https%3A%2F%2Fx.example%2Fa%20b",
                "returnUrl",
            ),
        )
        assertNull(ExternalAppLaunchPolicy.queryParam("https://appswitch.mitid.dk/", "returnUrl"))
    }
}
