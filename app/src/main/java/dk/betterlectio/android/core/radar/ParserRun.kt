package dk.betterlectio.android.core.radar

import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/** Pages the Android app reports in `parser_run` (wire names shared with the extension and iOS). */
enum class RadarPage(val wire: String) {
    SKEMA("skema"),
    KARAKTERER("karakterer"),
    FRAVAER("fravaer"),
    LEKTIER("lektier"),
    OPGAVER("opgaver"),
    FORSIDE("forside"),
}

/** A page layout the app parses. Wire names are the extension's guard keys. */
enum class RadarLayout(val page: RadarPage, val wire: String) {
    SKEMA_WEEK(RadarPage.SKEMA, "skema:week"),
    KARAKTERER(RadarPage.KARAKTERER, "karakterer"),
    FRAVAER_OVERSIGT(RadarPage.FRAVAER, "fravaer:oversigt"),
    FRAVAER_AARSAGER(RadarPage.FRAVAER, "fravaer:aarsager"),
    LEKTIER(RadarPage.LEKTIER, "lektier"),
    OPGAVER(RadarPage.OPGAVER, "opgaver"),
    FORSIDE(RadarPage.FORSIDE, "forside"),
    ;

    /** Check name of a parser exception on this layout, e.g. `fravaer_aarsager_parse`. */
    val threwCheck: String get() = wire.replace(':', '_') + "_parse"
}

/**
 * One parse to judge: the layout, the parsed row count and the page's
 * contract (null for pages without one). Built by [RadarInputs] from the
 * Android models, so production code and the corpus tests use the same
 * mapping.
 */
class RadarInput internal constructor(
    val layout: RadarLayout,
    /** Main parsed row count (lessons, grade rows, holds, registrations, items). */
    val rows: Int,
    /** Check name of the "suspect empty" signal, e.g. `lektier_rows`. */
    val emptyCheck: String,
    /**
     * Element ids the Android parser starts from (a trailing `$` matches an id
     * suffix). An empty parse with an anchor on the page is judged by that
     * anchor's own rows: present-but-empty is a real empty page. Empty: no
     * anchor gate (the anchor-free content signal decides).
     */
    val anchors: List<String> = emptyList(),
    /** Every parsed count the contract compares (tests use it to tell whether a parse broke). */
    val counts: List<Int> = listOf(rows),
    private val contract: ((Document) -> PageHealth)?,
) {
    val page: RadarPage get() = layout.page
    fun contract(doc: Document): PageHealth? = contract?.invoke(doc)
}

/**
 * `parser_run` outcome. Android shows parsed content even when a contract
 * fails (no remote off switch exists for a native block yet), so a failed
 * contract is `error` (rendered with incomplete data), exactly like the
 * extension's telemetry-only schedule run. `fallback` is reserved for a
 * native "open in Lectio" fallback.
 */
enum class RadarOutcome(val wire: String) {
    OK("ok"),
    FALLBACK("fallback"),
    SUSPECT_EMPTY("suspect_empty"),
    ERROR("error"),
}

/** What produced a non-ok outcome. */
enum class RadarSource(val wire: String) {
    CONTRACT("contract"),
    GUARD("guard"),
    EXCEPTION("exception"),
}

/** The judged parse. Counts, static codes and Lectio's version only. */
data class ParserRunVerdict(
    val layout: RadarLayout,
    val outcome: RadarOutcome,
    val source: RadarSource? = null,
    val check: String? = null,
    /** HealthKind wire name, or `threw`. */
    val kind: String? = null,
    val reason: String? = null,
    val rows: Int? = null,
    val nativeRows: Int? = null,
    val lectioVersion: String? = null,
) {
    val page: RadarPage get() = layout.page
    val isOk: Boolean get() = outcome == RadarOutcome.OK

    /**
     * True when the parse is clearly missing content Lectio shows (a whole
     * week or a whole day empty). Writes derived from this parse (the backend
     * schedule sync) must be skipped: they would delete real lessons.
     */
    val missesContent: Boolean
        get() = when (outcome) {
            RadarOutcome.SUSPECT_EMPTY -> true
            RadarOutcome.ERROR -> when (source) {
                RadarSource.EXCEPTION -> true
                // An empty failure, a part that had rows last time and vanished, or any failed
                // contract on a parse that found nothing while Lectio shows rows (e.g. grades
                // without columns). Partial is not.
                RadarSource.CONTRACT -> kind == HealthKind.EMPTY.wire ||
                    kind == HealthKind.WAS_NONEMPTY.wire ||
                    (rows == 0 && (nativeRows ?: 0) > 0)
                else -> false
            }
            else -> false
        }
}

object ParserRunEvaluator {

    /** Judge [input] against the page it was parsed from. Never throws. */
    fun evaluate(input: RadarInput, html: String): ParserRunVerdict = try {
        evaluate(input, Jsoup.parse(html))
    } catch (e: Exception) {
        // Judging must never break a page load; an unreadable page reports as a parse error.
        threw(input.layout)
    }

    fun evaluate(input: RadarInput, doc: Document): ParserRunVerdict {
        val version = HtmlSignals.lectioVersion(doc)
        val contract = input.contract(doc)
        if (contract is PageHealth.Failure) {
            return ParserRunVerdict(
                layout = input.layout,
                outcome = RadarOutcome.ERROR,
                source = RadarSource.CONTRACT,
                check = contract.check,
                kind = contract.kind.wire,
                reason = contract.reason,
                rows = input.rows,
                nativeRows = contract.nativeRows,
                lectioVersion = version,
            )
        }
        // No contract, or a contract that passed with 0 rows (it passes vacuously
        // when Lectio renamed both the id and the headers): anchor, then anchor-free check.
        PageContracts.suspectEmpty(doc, input.emptyCheck, input.rows, input.anchors)?.let { suspect ->
            return ParserRunVerdict(
                layout = input.layout,
                outcome = RadarOutcome.SUSPECT_EMPTY,
                source = RadarSource.GUARD,
                check = suspect.check,
                kind = suspect.kind.wire,
                reason = suspect.reason,
                rows = input.rows,
                nativeRows = suspect.nativeRows,
                lectioVersion = version,
            )
        }
        return ParserRunVerdict(
            layout = input.layout,
            outcome = RadarOutcome.OK,
            rows = input.rows,
            lectioVersion = version,
        )
    }

    /** The parser threw. Exception class names are R8-minified, so only a static code is sent. */
    fun threw(layout: RadarLayout, lectioVersion: String? = null): ParserRunVerdict =
        ParserRunVerdict(
            layout = layout,
            outcome = RadarOutcome.ERROR,
            source = RadarSource.EXCEPTION,
            check = layout.threwCheck,
            kind = KIND_THREW,
            reason = "${layout.threwCheck}_$KIND_THREW",
            lectioVersion = lectioVersion,
        )

    const val KIND_THREW = "threw"
}
