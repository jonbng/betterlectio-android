package dk.betterlectio.android.core.remoteconfig

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteRuleMatcherTest {

    private val now = 1_800_000_000_000L
    private val v108 = AppVersion.parseAppVersion("1.0.8")
    private val ctx = RemoteRuleContext(appVersion = v108, schoolId = 94, nowMs = now)

    private fun rule(
        key: String = "skema",
        mode: RemoteMode = RemoteMode.NATIVE,
        min: String? = null,
        max: String? = null,
        expiresAtMs: Long? = null,
        schools: Set<Int> = emptySet(),
        id: String? = null,
    ) = RemoteRule(
        id = id,
        key = key,
        mode = mode,
        minVersion = min?.let { AppVersion.parseBound(it)!! },
        maxVersion = max?.let { AppVersion.parseBound(it)!! },
        expiresAtMs = expiresAtMs,
        schoolIds = schools,
        message = null,
    )

    // ── AppVersion ──────────────────────────────────────────────────────

    @Test
    fun appVersionIgnoresBuildSuffixes() {
        assertEquals(AppVersion(listOf(1, 0, 8)), AppVersion.parseAppVersion("1.0.8-debug"))
        assertEquals(AppVersion(listOf(1, 0, 8)), AppVersion.parseAppVersion("1.0.8-admin"))
        assertEquals(AppVersion(listOf(2)), AppVersion.parseAppVersion("2"))
        assertNull(AppVersion.parseAppVersion("debug"))
        assertNull(AppVersion.parseAppVersion(""))
    }

    @Test
    fun versionsCompareNumericallyAndPadWithZeros() {
        assertTrue(AppVersion.parseBound("1.0.10")!! > AppVersion.parseBound("1.0.9")!!)
        assertEquals(0, AppVersion.parseBound("1.0")!!.compareTo(AppVersion.parseBound("1.0.0")!!))
        assertTrue(AppVersion.parseBound("1.1")!! > AppVersion.parseBound("1.0.99")!!)
        assertNull(AppVersion.parseBound("1.0.8-debug"))
        assertNull(AppVersion.parseBound(" "))
    }

    // ── Version bounds ──────────────────────────────────────────────────

    @Test
    fun versionBoundsAreInclusive() {
        assertTrue(RemoteRuleMatcher.applies(rule(min = "1.0.8"), ctx))
        assertTrue(RemoteRuleMatcher.applies(rule(max = "1.0.8"), ctx))
        assertTrue(RemoteRuleMatcher.applies(rule(min = "1.0.8", max = "1.0.8"), ctx))
        assertTrue(RemoteRuleMatcher.applies(rule(min = "1.0", max = "1.1"), ctx))
        assertFalse(RemoteRuleMatcher.applies(rule(min = "1.0.9"), ctx))
        assertFalse(RemoteRuleMatcher.applies(rule(max = "1.0.7"), ctx))
    }

    @Test
    fun unknownAppVersionSkipsBoundedRulesOnly() {
        val unknown = ctx.copy(appVersion = null)
        assertFalse(RemoteRuleMatcher.applies(rule(min = "1.0"), unknown))
        assertFalse(RemoteRuleMatcher.applies(rule(max = "9.0"), unknown))
        assertTrue(RemoteRuleMatcher.applies(rule(), unknown))
    }

    // ── Expiry ──────────────────────────────────────────────────────────

    @Test
    fun expiredRulesStopApplying() {
        assertTrue(RemoteRuleMatcher.applies(rule(expiresAtMs = now + 1), ctx))
        assertFalse(RemoteRuleMatcher.applies(rule(expiresAtMs = now), ctx))
        assertFalse(RemoteRuleMatcher.applies(rule(expiresAtMs = now - 60_000), ctx))
        assertTrue(RemoteRuleMatcher.applies(rule(expiresAtMs = null), ctx))
    }

    // ── Schools ─────────────────────────────────────────────────────────

    @Test
    fun schoolScopedRulesOnlyHitListedSchools() {
        assertTrue(RemoteRuleMatcher.applies(rule(schools = setOf(94, 517)), ctx))
        assertFalse(RemoteRuleMatcher.applies(rule(schools = setOf(517)), ctx))
        assertFalse(RemoteRuleMatcher.applies(rule(schools = setOf(94)), ctx.copy(schoolId = null)))
        assertTrue(RemoteRuleMatcher.applies(rule(schools = emptySet()), ctx.copy(schoolId = null)))
    }

    // ── Page lookup ─────────────────────────────────────────────────────

    @Test
    fun exactKeyThenAliasThenWildcard() {
        val config = RemoteConfig(
            rev = "r",
            rules = listOf(rule(key = "*", id = "all"), rule(key = "schedule", id = "alias"), rule(key = "skema", id = "exact")),
        )
        assertEquals("exact", RemoteRuleMatcher.nativeRuleFor(config, "skema", ctx)?.id)
        assertEquals("all", RemoteRuleMatcher.nativeRuleFor(config, "fravaer", ctx)?.id)
        val noExact = config.copy(rules = config.rules.filter { it.key != "skema" })
        assertEquals("alias", RemoteRuleMatcher.nativeRuleFor(noExact, "skema", ctx)?.id)
    }

    @Test
    fun otherPageKeysDoNotMatch() {
        val config = RemoteConfig(null, listOf(rule(key = "fravaer")))
        assertNull(RemoteRuleMatcher.nativeRuleFor(config, "karakterer", ctx))
        assertNull(RemoteRuleMatcher.nativeRuleFor(config, "skema", ctx))
    }

    @Test
    fun nativeBeatsEnabled() {
        val config = RemoteConfig(null, listOf(rule(key = "skema", mode = RemoteMode.ENABLED), rule(key = "*", id = "kill")))
        assertEquals("kill", RemoteRuleMatcher.nativeRuleFor(config, "skema", ctx)?.id)
        val onlyEnabled = RemoteConfig(null, listOf(rule(key = "skema", mode = RemoteMode.ENABLED)))
        assertNull(RemoteRuleMatcher.nativeRuleFor(onlyEnabled, "skema", ctx))
    }

    @Test
    fun nonApplyingRulesAreSkippedForTheNextCandidate() {
        val config = RemoteConfig(
            null,
            listOf(
                rule(key = "skema", id = "expired", expiresAtMs = now - 1),
                rule(key = "skema", id = "other-school", schools = setOf(1)),
                rule(key = "*", id = "wild"),
            ),
        )
        assertEquals("wild", RemoteRuleMatcher.nativeRuleFor(config, "skema", ctx)?.id)
    }

    @Test
    fun emptyConfigNeverGates() {
        for (key in RemotePageKeys.ALL_KEYS) {
            assertNull(RemoteRuleMatcher.nativeRuleFor(RemoteConfig.EMPTY, key, ctx))
        }
    }
}
