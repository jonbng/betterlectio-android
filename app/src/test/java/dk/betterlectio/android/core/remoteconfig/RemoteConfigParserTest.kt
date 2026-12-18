package dk.betterlectio.android.core.remoteconfig

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteConfigParserTest {

    private fun parsed(body: String): RemoteConfigParser.Result.Parsed {
        val result = RemoteConfigParser.parse(body)
        assertTrue("expected Parsed, got $result", result is RemoteConfigParser.Result.Parsed)
        return result as RemoteConfigParser.Result.Parsed
    }

    private fun malformed(body: String): String {
        val result = RemoteConfigParser.parse(body)
        assertTrue("expected Malformed, got $result", result is RemoteConfigParser.Result.Malformed)
        return (result as RemoteConfigParser.Result.Malformed).reason
    }

    /** One rule in `rules2`, with [fields] as raw JSON members. */
    private fun one(vararg fields: String): RemoteConfigParser.Result.Parsed =
        parsed("""{"rules2":[{${fields.joinToString(",")}}]}""")

    private val android = """"platform":"android""""
    private val native = """"mode":"native""""

    // ── Full payload ────────────────────────────────────────────────────

    @Test
    fun parsesAFullAndroidRule() {
        val result = parsed(
            """
            {"rev":"2026-12-18T10:00:00Z",
             "rules2":[{"id":12,"key":"Fravaer","mode":"native","platform":"android",
                        "minVersion":"1.0.0","maxVersion":"1.0.9",
                        "expiresAt":"2026-12-20T00:00:00+00:00","schoolIds":[94,"517"],
                        "requires":["platform","expires","versions","schools"],
                        "message":"  Fravær vises i Lectio  ","unknownFutureField":{"x":1}}]}
            """.trimIndent(),
        )
        assertEquals(0, result.droppedRules)
        assertEquals("2026-12-18T10:00:00Z", result.config.rev)
        val rule = result.config.rules.single()
        assertEquals("12", rule.id)
        assertEquals("fravaer", rule.key)
        assertEquals(RemoteMode.NATIVE, rule.mode)
        assertEquals(AppVersion(listOf(1, 0, 0)), rule.minVersion)
        assertEquals(AppVersion(listOf(1, 0, 9)), rule.maxVersion)
        assertEquals(java.time.Instant.parse("2026-12-20T00:00:00Z").toEpochMilli(), rule.expiresAtMs)
        assertEquals(setOf(94, 517), rule.schoolIds)
        assertEquals("Fravær vises i Lectio", rule.message)
    }

    @Test
    fun readsRulesScopedRulesAndRules2Alike() {
        val result = parsed(
            """
            {"rules":[{"key":"skema","mode":"native","platform":"android"}],
             "scopedRules":[{"key":"lektier","mode":"native","platform":"android","schoolIds":[94]}],
             "rules2":[{"key":"opgaver","mode":"enabled","platform":"android"}]}
            """.trimIndent(),
        )
        assertEquals(listOf("skema", "lektier", "opgaver"), result.config.rules.map { it.key })
    }

    @Test
    fun emptyObjectAndNullArraysMeanNoRules() {
        assertEquals(RemoteConfig.EMPTY, parsed("{}").config)
        assertEquals(emptyList<RemoteRule>(), parsed("""{"rules":null,"rules2":[]}""").config.rules)
    }

    // ── Platform filtering ──────────────────────────────────────────────

    @Test
    fun ruleWithoutPlatformIsNeverApplied() {
        val result = one(""""key":"skema"""", native)
        assertEquals(emptyList<RemoteRule>(), result.config.rules)
        assertEquals(1, result.droppedRules)
    }

    @Test
    fun rulesForOtherPlatformsAreDropped() {
        for (platform in listOf("extension", "ios", "", "androidx", "web")) {
            val result = one(""""key":"skema"""", native, """"platform":"$platform"""")
            assertTrue("platform=$platform must be dropped", result.config.rules.isEmpty())
        }
    }

    @Test
    fun platformIsCaseAndSpaceInsensitive() {
        assertEquals(1, one(""""key":"skema"""", native, """"platform":" Android """").config.rules.size)
    }

    @Test
    fun nonStringPlatformIsDropped() {
        assertTrue(one(""""key":"skema"""", native, """"platform":1""").config.rules.isEmpty())
        assertTrue(one(""""key":"skema"""", native, """"platform":["android"]""").config.rules.isEmpty())
    }

    @Test
    fun platformsArrayNamingAndroidCounts() {
        assertEquals(1, one(""""key":"skema"""", native, """"platforms":["ios","android"]""").config.rules.size)
        assertTrue(one(""""key":"skema"""", native, """"platforms":["ios","extension"]""").config.rules.isEmpty())
    }

    @Test
    fun explicitOtherPlatformWinsOverPlatformsArray() {
        val result = one(""""key":"skema"""", native, """"platform":"ios"""", """"platforms":["android"]""")
        assertTrue(result.config.rules.isEmpty())
    }

    @Test
    fun legacyBrowsersAndroidAloneIsNotExplicitEnough() {
        // The extension table allowed browsers=[android]; the Android client needs `platform`.
        assertTrue(one(""""key":"skema"""", native, """"browsers":["android"]""").config.rules.isEmpty())
    }

    // ── Key / mode / requires ───────────────────────────────────────────

    @Test
    fun invalidKeysAreDropped() {
        for (key in listOf("", " ", "-skema", "sk ema", "a".repeat(65), "skéma")) {
            assertTrue("key '$key'", one(""""key":"$key"""", native, android).config.rules.isEmpty())
        }
        assertTrue(one(""""key":5""", native, android).config.rules.isEmpty())
        assertEquals("*", one(""""key":"*"""", native, android).config.rules.single().key)
    }

    @Test
    fun unknownModesAreDropped() {
        for (mode in listOf("lenient", "NATIVE", "off", "")) {
            assertTrue("mode $mode", one(""""key":"skema"""", """"mode":"$mode"""", android).config.rules.isEmpty())
        }
        assertTrue(one(""""key":"skema"""", android).config.rules.isEmpty())
    }

    @Test
    fun requiresUnknownCapabilityDropsTheRule() {
        assertTrue(one(""""key":"skema"""", native, android, """"requires":["lectioVersions"]""").config.rules.isEmpty())
        assertTrue(one(""""key":"skema"""", native, android, """"requires":["browsers"]""").config.rules.isEmpty())
        assertTrue(one(""""key":"skema"""", native, android, """"requires":"platform"""").config.rules.isEmpty())
        assertTrue(one(""""key":"skema"""", native, android, """"requires":[1]""").config.rules.isEmpty())
        assertEquals(
            1,
            one(""""key":"skema"""", native, android, """"requires":["Platform","expires","versions","schools"]""")
                .config.rules.size,
        )
    }

    // ── Version bounds ──────────────────────────────────────────────────

    @Test
    fun malformedVersionBoundsDropTheRule() {
        for (bound in listOf("\"1.0.x\"", "\"v1.0\"", "\"1.0.8-debug\"", "1", "\"1.2.3.4.5\"", "true")) {
            assertTrue(
                "minVersion $bound",
                one(""""key":"skema"""", native, android, """"minVersion":$bound""").config.rules.isEmpty(),
            )
        }
    }

    @Test
    fun emptyOrNullVersionBoundsMeanNoBound() {
        val rule = one(""""key":"skema"""", native, android, """"minVersion":"","maxVersion":null""").config.rules.single()
        assertNull(rule.minVersion)
        assertNull(rule.maxVersion)
    }

    @Test
    fun invertedVersionRangeIsDropped() {
        assertTrue(
            one(""""key":"skema"""", native, android, """"minVersion":"1.1","maxVersion":"1.0.9"""").config.rules.isEmpty(),
        )
    }

    // ── Expiry ──────────────────────────────────────────────────────────

    @Test
    fun expiryAcceptsIsoAndPostgresFormats() {
        val expected = java.time.Instant.parse("2026-12-20T10:00:00Z").toEpochMilli()
        for (text in listOf(
            "2026-12-20T10:00:00Z",
            "2026-12-20T10:00:00+00:00",
            "2026-12-20T11:00:00+01:00",
            "2026-12-20T10:00:00.000000+00:00",
            "2026-12-20 10:00:00+00",
        )) {
            val rule = one(""""key":"skema"""", native, android, """"expiresAt":"$text"""").config.rules.single()
            assertEquals(text, expected, rule.expiresAtMs)
        }
    }

    @Test
    fun snakeCaseExpiryIsAcceptedToo() {
        val rule = one(""""key":"skema"""", native, android, """"expires_at":"2026-12-20T10:00:00Z"""").config.rules.single()
        assertEquals(java.time.Instant.parse("2026-12-20T10:00:00Z").toEpochMilli(), rule.expiresAtMs)
    }

    @Test
    fun malformedExpiryDropsTheRule() {
        for (value in listOf("\"tomorrow\"", "\"2026-13-01T00:00:00Z\"", "1766224800000", "\"${"9".repeat(41)}\"")) {
            assertTrue(
                "expiresAt $value",
                one(""""key":"skema"""", native, android, """"expiresAt":$value""").config.rules.isEmpty(),
            )
        }
    }

    @Test
    fun missingExpiryMeansNoExpiry() {
        assertNull(one(""""key":"skema"""", native, android, """"expiresAt":null""").config.rules.single().expiresAtMs)
        assertNull(one(""""key":"skema"""", native, android).config.rules.single().expiresAtMs)
    }

    // ── Schools ─────────────────────────────────────────────────────────

    @Test
    fun malformedSchoolListDropsTheRuleInsteadOfWideningIt() {
        for (value in listOf("""["abc"]""", """[0]""", """[-4]""", """[1.5]""", """"94"""", """[null]""", """[1234567]""")) {
            assertTrue(
                "schoolIds $value",
                one(""""key":"skema"""", native, android, """"schoolIds":$value""").config.rules.isEmpty(),
            )
        }
    }

    @Test
    fun scopedRuleWithoutSchoolsIsDropped() {
        val result = parsed("""{"scopedRules":[{"key":"skema","mode":"native","platform":"android","schoolIds":[]}]}""")
        assertTrue(result.config.rules.isEmpty())
        assertEquals(1, result.droppedRules)
    }

    // ── Telemetry tokens and message ────────────────────────────────────

    @Test
    fun idAndRevAreSanitizedForTelemetry() {
        val ok = parsed("""{"rev":"r-1.2","rules2":[{"id":"abc_1","key":"skema","mode":"native","platform":"android"}]}""")
        assertEquals("r-1.2", ok.config.rev)
        assertEquals("abc_1", ok.config.rules.single().id)

        val bad = parsed("""{"rev":"has space","rules2":[{"id":"<script>","key":"skema","mode":"native","platform":"android"}]}""")
        assertNull(bad.config.rev)
        assertNull(bad.config.rules.single().id)
        assertNull(one(""""id":true""", """"key":"skema"""", native, android).config.rules.single().id)
        assertEquals("7", parsed("""{"rev":7,"rules2":[]}""").config.rev)
    }

    @Test
    fun messageIsTrimmedCappedAndOptional() {
        assertNull(one(""""key":"skema"""", native, android, """"message":"   """").config.rules.single().message)
        assertNull(one(""""key":"skema"""", native, android, """"message":5""").config.rules.single().message)
        val long = one(""""key":"skema"""", native, android, """"message":"${"x".repeat(500)}"""").config.rules.single()
        assertEquals(200, long.message!!.length)
    }

    // ── Malformed payloads (fail open: the caller treats them as "no rules") ──

    @Test
    fun malformedPayloads() {
        assertEquals("not_json", malformed("<html>Bad gateway</html>"))
        assertEquals("not_json", malformed(""))
        assertEquals("not_json", malformed("""{"rules":[}"""))
        assertEquals("not_object", malformed("[]"))
        assertEquals("not_object", malformed("null"))
        assertEquals("not_object", malformed("\"rules\""))
        assertEquals("rules_not_array", malformed("""{"rules":{"key":"skema"}}"""))
        assertEquals("rules2_not_array", malformed("""{"rules2":"x"}"""))
        assertEquals("too_large", malformed("{\"pad\":\"" + "x".repeat(RemoteConfigParser.MAX_BODY_CHARS) + "\"}"))
    }

    @Test
    fun nonObjectRulesAreDroppedOneByOne() {
        val result = parsed("""{"rules2":[1,"skema",null,[],{"key":"skema","mode":"native","platform":"android"}]}""")
        assertEquals(1, result.config.rules.size)
        assertEquals(4, result.droppedRules)
    }

    @Test
    fun ruleCountIsCapped() {
        val rule = """{"key":"skema","mode":"native","platform":"android"}"""
        val body = """{"rules2":[${List(RemoteConfigParser.MAX_RULES + 5) { rule }.joinToString(",")}]}"""
        val result = parsed(body)
        assertEquals(RemoteConfigParser.MAX_RULES, result.config.rules.size)
        assertEquals(5, result.droppedRules)
    }
}
