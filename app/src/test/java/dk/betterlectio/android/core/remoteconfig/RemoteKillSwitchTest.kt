package dk.betterlectio.android.core.remoteconfig

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteKillSwitchTest {

    private var now = 1_800_000_000_000L
    private val minute = 60_000L

    private val killFravaer =
        """{"rev":"r1","rules2":[{"id":1,"key":"fravaer","mode":"native","platform":"android"}]}"""

    private class FakeSource(var next: () -> FetchResult) : RemoteConfigSource {
        val calls = mutableListOf<Pair<String, String>>()
        override suspend fun fetch(platform: String, appVersion: String): FetchResult {
            calls += platform to appVersion
            return next()
        }
    }

    private fun ok(body: String): FetchResult {
        val parsed = RemoteConfigParser.parse(body) as RemoteConfigParser.Result.Parsed
        return FetchResult.Ok(parsed.config, body)
    }

    private fun switch(
        source: RemoteConfigSource,
        persistence: RemoteConfigPersistence = InMemoryRemoteConfigPersistence(),
        version: String = "1.0.8-debug",
    ) = RemoteKillSwitch(source, persistence, version, clock = { now })

    // ── Request ─────────────────────────────────────────────────────────

    @Test
    fun asksForAndroidWithTheCleanVersion() = runTest {
        val source = FakeSource { FetchResult.Missing }
        switch(source).refreshIfStale()
        assertEquals(listOf("android" to "1.0.8"), source.calls)
    }

    // ── TTL and foreground refresh ──────────────────────────────────────

    @Test
    fun ttlIsTenMinutes() = runTest {
        val source = FakeSource { ok(killFravaer) }
        val ks = switch(source)
        assertTrue(ks.refreshIfStale())
        now += 9 * minute
        assertFalse(ks.refreshIfStale())
        assertEquals(1, source.calls.size)
        now += 1 * minute
        assertTrue(ks.refreshIfStale())
        assertEquals(2, source.calls.size)
    }

    @Test
    fun foregroundRefreshesBeforeTheTtlButNotTwiceAMinute() = runTest {
        val source = FakeSource { ok(killFravaer) }
        val ks = switch(source)
        ks.onForeground()
        now += 30_000
        assertFalse(ks.onForeground())
        now += 31_000
        assertTrue(ks.onForeground())
        assertEquals(2, source.calls.size)
    }

    @Test
    fun clockGoingBackwardsAllowsARefresh() = runTest {
        val source = FakeSource { ok(killFravaer) }
        val ks = switch(source)
        ks.refreshIfStale()
        now -= 5 * minute
        assertTrue(ks.refreshIfStale())
    }

    @Test
    fun concurrentRefreshesShareOneFetch() = runTest {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val source = RemoteConfigSource { _, _ ->
            calls++
            gate.await()
            ok(killFravaer)
        }
        val ks = switch(source)
        val a = async { ks.refreshIfStale() }
        val b = async { ks.onForeground() }
        testScheduler.runCurrent()
        gate.complete(Unit)
        a.await()
        b.await()
        assertEquals(1, calls)
    }

    // ── Outcomes ────────────────────────────────────────────────────────

    @Test
    fun okAppliesAndPersists() = runTest {
        val persistence = InMemoryRemoteConfigPersistence()
        val ks = switch(FakeSource { ok(killFravaer) }, persistence)
        assertNull(ks.nativeRuleFor("fravaer", 94))
        ks.refreshIfStale()
        assertEquals("1", ks.nativeRuleFor("fravaer", 94)?.id)
        assertNull(ks.nativeRuleFor("skema", 94))
        assertEquals("ok", ks.snapshot.value.lastOutcome)
        assertEquals(PersistedRemoteConfig(killFravaer, now), persistence.load())
    }

    @Test
    fun missingRpcClearsRulesAndCache() = runTest {
        val persistence = InMemoryRemoteConfigPersistence()
        val source = FakeSource { ok(killFravaer) }
        val ks = switch(source, persistence)
        ks.refreshIfStale()
        assertNotNull(ks.nativeRuleFor("fravaer", 94))

        source.next = { FetchResult.Missing }
        now += 10 * minute
        ks.refreshIfStale()
        assertNull(ks.nativeRuleFor("fravaer", 94))
        assertNull(persistence.load())
        assertEquals("missing", ks.snapshot.value.lastOutcome)
    }

    @Test
    fun malformedPayloadClearsRules() = runTest {
        val source = FakeSource { ok(killFravaer) }
        val ks = switch(source)
        ks.refreshIfStale()
        source.next = { SupabaseRemoteConfigSource.classify(200, "<html>oops</html>") }
        now += 10 * minute
        ks.refreshIfStale()
        assertNull(ks.nativeRuleFor("fravaer", 94))
        assertEquals("malformed:not_json", ks.snapshot.value.lastOutcome)
    }

    @Test
    fun coldStartFailuresMeanNoRules() = runTest {
        for (result in listOf(
            FetchResult.Failed("timeout"),
            FetchResult.Failed("network"),
            FetchResult.Failed("http_500"),
            FetchResult.Failed("not_configured"),
            FetchResult.Missing,
            FetchResult.Malformed("not_object"),
        )) {
            val ks = switch(FakeSource { result })
            ks.refreshIfStale()
            for (key in RemotePageKeys.ALL_KEYS) {
                assertNull("$result / $key", ks.nativeRuleFor(key, 94))
            }
        }
    }

    @Test
    fun throwingSourceIsTreatedAsAFailure() = runTest {
        val ks = switch(RemoteConfigSource { _, _ -> throw IllegalStateException("boom") })
        assertTrue(ks.refreshIfStale())
        assertNull(ks.nativeRuleFor("fravaer", 94))
        assertEquals("failed:exception", ks.snapshot.value.lastOutcome)
    }

    @Test
    fun transientFailureKeepsLastGoodConfigUntilMaxStale() = runTest {
        val source = FakeSource { ok(killFravaer) }
        val ks = switch(source)
        ks.refreshIfStale()

        source.next = { FetchResult.Failed("timeout") }
        now += 10 * minute
        ks.refreshIfStale()
        assertEquals("1", ks.nativeRuleFor("fravaer", 94)?.id)
        assertEquals("failed:timeout", ks.snapshot.value.lastOutcome)

        now += RemoteKillSwitch.MAX_STALE_MS
        assertNull(ks.nativeRuleFor("fravaer", 94))
    }

    @Test
    fun ruleExpiryIsCheckedOnEveryLookup() = runTest {
        val expires = java.time.Instant.ofEpochMilli(now + 5 * minute).toString()
        val body = """{"rules2":[{"key":"fravaer","mode":"native","platform":"android","expiresAt":"$expires"}]}"""
        val ks = switch(FakeSource { ok(body) })
        ks.refreshIfStale()
        assertNotNull(ks.nativeRuleFor("fravaer", 94))
        now += 5 * minute
        assertNull(ks.nativeRuleFor("fravaer", 94))
    }

    @Test
    fun versionBoundsUseTheAppVersion() = runTest {
        val body = """{"rules2":[{"key":"skema","mode":"native","platform":"android","maxVersion":"1.0.7"}]}"""
        val old = switch(FakeSource { ok(body) }, version = "1.0.7")
        old.refreshIfStale()
        assertNotNull(old.nativeRuleFor("skema", 94))
        val current = switch(FakeSource { ok(body) }, version = "1.0.8")
        current.refreshIfStale()
        assertNull(current.nativeRuleFor("skema", 94))
    }

    // ── Cold start cache ────────────────────────────────────────────────

    @Test
    fun freshCacheIsHonouredBeforeTheFirstFetch() {
        val persistence = InMemoryRemoteConfigPersistence(PersistedRemoteConfig(killFravaer, now - 60 * minute))
        val ks = switch(FakeSource { error("not called") }, persistence)
        assertEquals("cached", ks.snapshot.value.lastOutcome)
        assertEquals("1", ks.nativeRuleFor("fravaer", 94)?.id)
    }

    @Test
    fun staleFutureOrBrokenCacheIsDiscarded() {
        for (cached in listOf(
            PersistedRemoteConfig(killFravaer, now - RemoteKillSwitch.MAX_STALE_MS - 1),
            PersistedRemoteConfig(killFravaer, now + 2 * 24 * 60 * minute),
            PersistedRemoteConfig("{not json", now),
        )) {
            val persistence = InMemoryRemoteConfigPersistence(cached)
            val ks = switch(FakeSource { error("not called") }, persistence)
            assertNull(ks.nativeRuleFor("fravaer", 94))
            assertNull(persistence.load())
        }
    }

    @Test
    fun throwingPersistenceIsIgnored() {
        val persistence = object : RemoteConfigPersistence {
            override fun load(): PersistedRemoteConfig = throw RuntimeException("disk")
            override fun save(value: PersistedRemoteConfig) = Unit
            override fun clear() = Unit
        }
        val ks = switch(FakeSource { FetchResult.Missing }, persistence)
        assertEquals(RemoteConfigSnapshot.EMPTY, ks.snapshot.value)
    }

    // ── Telemetry helper ────────────────────────────────────────────────

    @Test
    fun ageBuckets() = runTest {
        val ks = switch(FakeSource { ok(killFravaer) })
        assertEquals("none", ks.ageBucket())
        ks.refreshIfStale()
        assertEquals("lt15m", ks.ageBucket())
        now += 20 * minute
        assertEquals("lt1h", ks.ageBucket())
        now += 2 * 60 * minute
        assertEquals("lt6h", ks.ageBucket())
        now += 10 * 60 * minute
        assertEquals("lt24h", ks.ageBucket())
        now += 24 * 60 * minute
        assertEquals("gte24h", ks.ageBucket())
    }
}
