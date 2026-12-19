package dk.betterlectio.android.core.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParserRunSamplerTest {

    class MapStore(private val failWrites: Boolean = false) : RadarStore {
        val map = mutableMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) {
            if (failWrites) throw IllegalStateException("disk full")
            map[key] = value
        }
    }

    private fun verdict(outcome: RadarOutcome, reason: String? = null, layout: RadarLayout = RadarLayout.KARAKTERER) =
        ParserRunVerdict(layout = layout, outcome = outcome, reason = reason)

    private val ok = verdict(RadarOutcome.OK)
    private val broken = verdict(RadarOutcome.ERROR, "karakterer_empty")

    @Test
    fun ok_runs_are_sampled_at_a_quarter_deterministically() {
        val sampler = ParserRunSampler(MapStore())
        val sent = (0 until 4000).count { sampler.decide(ok, scope = "student-$it", day = "2026-12-18") != null }
        val share = sent / 4000.0
        assertTrue("share $share", share in 0.22..0.28)
        // Same student, page and day: same decision on a fresh store.
        val a = ParserRunSampler(MapStore()).decide(ok, "s1", "2026-12-18")
        val b = ParserRunSampler(MapStore()).decide(ok, "s1", "2026-12-18")
        assertEquals(a, b)
        if (a != null) assertEquals(ParserRunEvent.OK_SAMPLE_RATE, a, 0.0)
    }

    @Test
    fun failures_are_always_sent_at_rate_one_once_per_day() {
        val store = MapStore()
        val sampler = ParserRunSampler(store)
        assertEquals(1.0, sampler.decide(broken, "s1", "2026-12-18")!!, 0.0)
        assertNull("deduped the same day", sampler.decide(broken, "s1", "2026-12-18"))
        assertNotNull("a different reason is sent", sampler.decide(verdict(RadarOutcome.ERROR, "karakterer_partial"), "s1", "2026-12-18"))
        assertNotNull("a different layout is sent", sampler.decide(verdict(RadarOutcome.ERROR, "karakterer_empty", RadarLayout.LEKTIER), "s1", "2026-12-18"))
        assertNotNull("a new day starts over", sampler.decide(broken, "s1", "2026-12-19"))
        assertNotNull("another student on the same phone is sent", sampler.decide(broken, "s2", "2026-12-19"))
    }

    @Test
    fun without_storage_nothing_is_sent_rather_than_flooding() {
        val sampler = ParserRunSampler(MapStore(failWrites = true))
        assertNull(sampler.decide(broken, "s1", "2026-12-18"))
    }

    @Test
    fun corrupt_storage_starts_the_day_over() {
        val store = MapStore()
        store.map[ParserRunSampler.STORE_KEY] = "\u0000garbage\n\n"
        assertNotNull(ParserRunSampler(store).decide(broken, "s1", "2026-12-18"))
    }

    @Test
    fun dedupe_memory_is_bounded() {
        val store = MapStore()
        val sampler = ParserRunSampler(store)
        repeat(500) { sampler.decide(verdict(RadarOutcome.ERROR, "karakterer_empty_$it"), "s1", "2026-12-18") }
        val lines = store.map.getValue(ParserRunSampler.STORE_KEY).split('\n')
        assertTrue("kept ${lines.size}", lines.size <= 201)
    }

    @Test
    fun sample_fraction_is_stable_and_in_range() {
        val f = ParserRunSampler.sampleFraction("2026-12-18:s1:karakterer")
        assertEquals(f, ParserRunSampler.sampleFraction("2026-12-18:s1:karakterer"), 0.0)
        assertTrue(f >= 0.0 && f < 1.0)
    }
}
