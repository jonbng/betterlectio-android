package dk.betterlectio.android.core.radar

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Event shape and privacy of `parser_run` schema 2: every property comes
 * from a closed vocabulary (static codes, buckets, digits, version numbers),
 * so no name, title, free text or URL can reach PostHog, whatever the page
 * contains. Checked over every corpus fixture and every outcome.
 */
class ParserRunEventTest {

    private val buckets = setOf("0", "1", "2-4", "5-9", "10-24", "25-49", "50-99", "100+", "unknown")

    /** Every check name the radar can produce. A new one must be added here on purpose. */
    private val knownChecks = setOf(
        "skema_bricks", "skema_day", "karakterer_columns", "karakterer", "fravaer_holds",
        "fravaer_records", "fravaer_missing_reasons", "forside_aktuel", "forside_lektier", "forside_opgaver",
    ) + RadarLayout.entries.map { it.threwCheck } +
        setOf("skema_rows", "karakterer_rows", "fravaer_holds_rows", "fravaer_records_rows", "lektier_rows", "opgaver_rows", "forside_rows")

    private val kinds = HealthKind.entries.map { it.wire }.toSet() + ParserRunEvaluator.KIND_THREW

    private fun allVerdicts(): List<Pair<RadarCorpus.Entry, ParserRunVerdict>> =
        RadarCorpus.judged.flatMap { entry ->
            val runner = RadarCorpus.RUNNERS.getValue(entry.page)
            val version = HtmlSignals.lectioVersion(Jsoup.parse(entry.html))
            listOf(
                entry to RadarCorpus.judge(entry),
                entry to ParserRunEvaluator.evaluate(runner.empty(entry), entry.html),
                entry to ParserRunEvaluator.threw(runner.layout, version),
            )
        }

    private fun assertClosedVocabulary(label: String, props: Map<String, Any>) {
        val extra = props.keys - ParserRunEvent.ALLOWED_KEYS
        assertTrue("$label: unexpected keys $extra", extra.isEmpty())
        for (key in listOf(
            "parser_run_schema", "platform", "page", "layout", "outcome", "rows_bucket",
            "native_rows_bucket", "sample_rate", "\$geoip_disable",
        )) {
            assertTrue("$label: missing $key", key in props)
        }
        assertEquals(2, props["parser_run_schema"])
        assertEquals("android", props["platform"])
        assertEquals(true, props["\$geoip_disable"])
        assertTrue(label, props["page"] in RadarPage.entries.map { it.wire })
        assertTrue(label, props["layout"] in RadarLayout.entries.map { it.wire })
        assertTrue(label, props["outcome"] in RadarOutcome.entries.map { it.wire })
        props["source"]?.let { assertTrue("$label source $it", it in RadarSource.entries.map { s -> s.wire }) }
        props["check"]?.let { assertTrue("$label check $it", it in knownChecks) }
        props["kind"]?.let { assertTrue("$label kind $it", it in kinds) }
        props["reason"]?.let { reason ->
            val ok = reason == "karakterer_no_columns" || knownChecks.any { c -> kinds.any { k -> reason == "${c}_$k" } }
            assertTrue("$label reason $reason", ok)
        }
        assertTrue(label, props["rows_bucket"] in buckets)
        assertTrue(label, props["native_rows_bucket"] in buckets)
        props["school_id"]?.let { assertTrue("$label school $it", (it as String).matches(Regex("^\\d{1,6}$"))) }
        props["lectio_version"]?.let { assertTrue("$label version $it", (it as String).matches(Regex("^\\d{1,3}\\.\\d{1,4}(\\.\\d{1,5})?$"))) }
        props["app_version"]?.let { assertTrue("$label app $it", (it as String).matches(Regex("^[0-9A-Za-z.+_-]{1,32}$"))) }
        for ((key, value) in props) {
            assertTrue("$label $key has type ${value::class}", value is String || value is Number || value is Boolean)
            if (value is String) {
                assertFalse("$label $key contains whitespace", value.any { it.isWhitespace() })
                assertFalse("$label $key looks like a URL or path", value.contains('/') || value.contains("http"))
                assertFalse("$label $key contains @", value.contains('@'))
                assertTrue("$label $key too long", value.length <= 80)
            }
        }
    }

    @Test
    fun every_event_over_the_corpus_uses_the_closed_vocabulary() {
        val verdicts = allVerdicts()
        assertTrue(verdicts.size >= 48)
        for ((entry, verdict) in verdicts) {
            val props = ParserRunEvent.properties(verdict, appVersion = "1.4.2", schoolId = 94, sampleRate = 1.0)
            assertClosedVocabulary("$entry ${verdict.outcome.wire}", props)
            assertEquals("$entry", "94", props["school_id"])
            assertEquals("$entry", entry.lectioVersion, props["lectio_version"])
        }
    }

    @Test
    fun no_text_from_the_page_reaches_the_event() {
        // Every word of every fixture (names, titles, rooms, notes) vs every string value.
        for ((entry, verdict) in allVerdicts()) {
            val words = Jsoup.parse(entry.html).text().split(Regex("[\\s\\u00a0]+"))
                .filter { w -> w.length >= 3 && w.any { it.isUpperCase() } }
                .toSet()
            val props = ParserRunEvent.properties(verdict, appVersion = "1.4.2", schoolId = 94, sampleRate = 0.25)
            for ((key, value) in props) {
                if (value is String) assertFalse("$entry: $key=$value is page text", value in words)
            }
        }
    }

    @Test
    fun outcomes_map_to_the_schema() {
        val entry = RadarCorpus.judged.first { it.page == "grades-report" && it.isReal && it.goldenRows > 0 }
        val runner = RadarCorpus.RUNNERS.getValue(entry.page)

        val ok = ParserRunEvent.properties(RadarCorpus.judge(entry), "1.0", 94, 0.25)
        assertEquals("ok", ok["outcome"])
        assertEquals("karakterer", ok["page"])
        assertEquals("karakterer", ok["layout"])
        assertEquals(0.25, ok["sample_rate"])
        assertNull(ok["check"])
        assertNull(ok["source"])

        val contract = ParserRunEvent.properties(ParserRunEvaluator.evaluate(runner.empty(entry), entry.html), "1.0", 94, 1.0)
        assertEquals("error", contract["outcome"])
        assertEquals("contract", contract["source"])
        assertEquals("karakterer_columns", contract["check"])
        assertEquals("missing", contract["kind"])
        assertEquals("karakterer_no_columns", contract["reason"])
        assertEquals("0", contract["rows_bucket"])
        val native = PageContracts.gradesNativeRows(RadarCorpus.doc(entry.html))
        assertTrue("native grade rows $native", native > 0)
        assertEquals(ParserRunEvent.rowsBucket(native), contract["native_rows_bucket"])

        val threw = ParserRunEvent.properties(ParserRunEvaluator.threw(RadarLayout.FRAVAER_AARSAGER), "1.0", 94, 1.0)
        assertEquals("error", threw["outcome"])
        assertEquals("exception", threw["source"])
        assertEquals("fravaer_aarsager_parse", threw["check"])
        assertEquals("threw", threw["kind"])
        assertEquals("fravaer", threw["page"])
        assertEquals("fravaer:aarsager", threw["layout"])
        assertEquals("unknown", threw["rows_bucket"])

        val lektier = RadarCorpus.judged.first { it.page == "lektier" && it.isReal }
        val suspect = ParserRunEvent.properties(
            ParserRunEvaluator.evaluate(RadarInputs.lektier(emptyList()), lektier.html), "1.0", 94, 1.0,
        )
        assertEquals("suspect_empty", suspect["outcome"])
        assertEquals("guard", suspect["source"])
        assertEquals("lektier_rows", suspect["check"])
        assertEquals("empty", suspect["kind"])
    }

    @Test
    fun invalid_values_are_dropped_not_sent() {
        val verdict = ParserRunVerdict(
            layout = RadarLayout.LEKTIER,
            outcome = RadarOutcome.ERROR,
            check = "Elev Navn",
            kind = "weird kind",
            reason = "https://www.lectio.dk/lectio/94/x.aspx?elevid=1",
            lectioVersion = "Lectio 24.092 beta",
        )
        val props = ParserRunEvent.properties(verdict, appVersion = "1.0 (debug build)", schoolId = -1, sampleRate = 1.0)
        for (key in listOf("check", "kind", "reason", "lectio_version", "app_version", "school_id")) {
            assertFalse("$key should be dropped", key in props)
        }
    }

    @Test
    fun rows_buckets_match_the_extension() {
        val cases = mapOf(
            null to "unknown", -1 to "unknown", 0 to "0", 1 to "1", 2 to "2-4", 4 to "2-4", 5 to "5-9",
            9 to "5-9", 10 to "10-24", 24 to "10-24", 25 to "25-49", 49 to "25-49", 50 to "50-99",
            99 to "50-99", 100 to "100+", 5000 to "100+",
        )
        for ((rows, bucket) in cases) assertEquals("$rows", bucket, ParserRunEvent.rowsBucket(rows))
    }

    @Test
    fun lectio_version_is_read_from_the_footer_or_body_class_only() {
        fun version(html: String) = HtmlSignals.lectioVersion(Jsoup.parse(html))
        assertEquals("24.096", version("""<a id="s_m_VersionInfoLink">Lectio version 24.096</a>"""))
        assertEquals("24.1.3", version("""<a id="m_VersionInfoLink"><span>Version 24.1.3</span></a>"""))
        assertEquals("24.090", version("""<body class="ls-master ls-version-24.090"></body>"""))
        assertNull(version("""<p>Lectio version 24.096</p>"""))
        assertNull(version("""<a id="s_m_VersionInfoLink">Se versioninformation</a>"""))
    }
}
