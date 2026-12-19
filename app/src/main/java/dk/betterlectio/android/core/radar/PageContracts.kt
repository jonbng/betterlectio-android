package dk.betterlectio.android.core.radar

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Page contracts: does the parsed result cover what Lectio's page shows?
 *
 * Ports of the extension's `checkSchedule`, `checkKarakterer` and
 * `checkFravaer` (lib/page-health.ts), with the same check names, kinds and
 * thresholds, so a failure means the same thing on every platform. Inputs
 * are counts only; the Android models are mapped to them in [RadarInputs].
 *
 * Rules (shared): only fail on clear evidence; an empty native page passes;
 * native signals use a second route (header text, row shape) besides the
 * parser's own anchor, so an id rename is caught.
 */
object PageContracts {

    // ── Schedule (SkemaNy.aspx) ─────────────────────────────────────────

    /** A day with native bricks must have at least this share parsed. */
    const val SCHEDULE_MIN_DAY_COVERAGE = 0.9

    private val LECTIO_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d/M-yyyy", Locale.ROOT)

    private fun parseDay(raw: String): LocalDate? {
        val value = raw.trim()
        return runCatching { LocalDate.parse(value) }.getOrNull()
            ?: runCatching { LocalDate.parse(value, LECTIO_DATE) }.getOrNull()
    }

    /** Native bricks per day: `a.s2skemabrik` in each `td[data-date]` plus its "Hele dagen" chips. */
    fun scheduleNativePerDay(doc: Document): Map<LocalDate, Int> {
        val perDay = LinkedHashMap<LocalDate, Int>()
        for (day in doc.select("td[data-date]")) {
            val date = parseDay(day.attr("data-date")) ?: continue
            var bricks = day.select("a.s2skemabrik").size
            // All-day chips sit in the info row above the grid, in the same column.
            val info = day.parent()?.previousElementSibling()?.children()?.getOrNull(day.elementSiblingIndex())
            if (info != null && info.hasClass("s2infoHeader")) {
                bricks += info.select("a.s2skemabrik").count { it.attr("data-tooltip").contains("Hele dagen") }
            }
            perDay[date] = (perDay[date] ?: 0) + bricks
        }
        return perDay
    }

    /**
     * Anchor-free brick count: grid bricks plus "Hele dagen" chips from the
     * info row (day notes without a lesson are not lessons).
     */
    fun scheduleNativeBricks(doc: Document): Int = doc.select("a.s2skemabrik").count { brick ->
        brick.closest(".s2infoHeader") == null || brick.attr("data-tooltip").contains("Hele dagen")
    }

    /**
     * Fails when the week has bricks and nothing was parsed (`skema_bricks`
     * empty), when a day with bricks has no parsed lesson (`skema_day` empty),
     * or when a day is under [SCHEDULE_MIN_DAY_COVERAGE] (`skema_bricks`
     * partial). [parsedPerDay] counts lessons per date before local private
     * events are merged in.
     */
    fun checkSchedule(doc: Document, parsedPerDay: Map<LocalDate, Int>): PageHealth {
        val nativePerDay = scheduleNativePerDay(doc)
        val parsed = parsedPerDay.values.sum()
        if (nativePerDay.isEmpty()) {
            // No `td[data-date]` columns (renamed attribute): the per-day route is
            // blind, so compare with all lesson bricks on the page instead.
            return coverage("skema_bricks", parsed, scheduleNativeBricks(doc))
        }
        val native = nativePerDay.values.sum()
        if (native > 0 && parsed == 0) return PageHealth.Failure("skema_bricks", HealthKind.EMPTY, native)
        var partial = false
        for ((date, n) in nativePerDay) {
            if (n == 0) continue
            val got = parsedPerDay[date] ?: 0
            if (got == 0) return PageHealth.Failure("skema_day", HealthKind.EMPTY, native)
            if (got < n * SCHEDULE_MIN_DAY_COVERAGE) partial = true
        }
        return if (partial) PageHealth.Failure("skema_bricks", HealthKind.PARTIAL, native) else PageHealth.Ok
    }

    // ── Grades (grade_report.aspx) ──────────────────────────────────────

    private const val GRADES_TABLE_ID = "s_m_Content_Content_karakterView_KarakterGV"

    fun gradesNativeRows(doc: Document): Int = HtmlSignals.nativeTableRows(
        doc,
        ids = listOf(GRADES_TABLE_ID),
        headers = listOf(listOf("hold"), listOf("fag"), listOf("årskarakter")),
    )

    /** `karakterer_no_columns` when Lectio lists grade rows but no column was read, else row coverage. */
    fun checkGrades(doc: Document, columns: Int, rows: Int): PageHealth {
        val native = gradesNativeRows(doc)
        if (native > 0 && columns == 0) {
            return PageHealth.Failure("karakterer_columns", HealthKind.MISSING, native, legacyReason = "karakterer_no_columns")
        }
        return coverage("karakterer", rows, native)
    }

    // ── Fravær: oversigt (fravaerelev.aspx) ─────────────────────────────

    private const val FRAVAER_HOLDS_ID = "s_m_Content_Content_ElevUpdatePanel_FravaerOversigt_SFTabStudentAbsenceDataTable"
    private const val FRAVAER_HOLDS_ID_SHORT = "s_m_Content_Content_SFTabStudentAbsenceDataTable"

    fun fravaerHoldsNativeRows(doc: Document): Int = maxOf(
        HtmlSignals.nativeTableRows(
            doc,
            ids = listOf(FRAVAER_HOLDS_ID, FRAVAER_HOLDS_ID_SHORT),
            headers = listOf(listOf("hold"), listOf("almindeligt fravær")),
        ),
        // Anchor-free route: each hold row links its hold through a context card (HE…).
        HtmlSignals.contextCardTableRows(doc, "HE"),
    )

    fun checkFravaerOversigt(doc: Document, holds: Int): PageHealth =
        coverage("fravaer_holds", holds, fravaerHoldsNativeRows(doc))

    // ── Fravær: årsager (fravaerelev_fravaersaarsager.aspx) ─────────────

    private const val FRAVAER_MAIN_ID = "s_m_Content_Content_FatabAbsenceFravaerGV"
    private const val FRAVAER_MISSING_ID = "s_m_Content_Content_FatabMissingAarsagerGV"

    fun fravaerRecordsNativeRows(doc: Document): Int = HtmlSignals.nativeTableRows(
        doc,
        ids = listOf(FRAVAER_MAIN_ID),
        headers = listOf(listOf("uge"), listOf("aktivitet"), listOf("registreret")),
        minFilledCells = 3,
    )

    /**
     * Rows of the "missing reasons" table: by id, or, when the id is gone, by
     * its header shape (Uge/Aktivitet/Bemærkning without "Registreret"). The
     * full registrations table is never counted here.
     */
    fun fravaerMissingNativeRows(doc: Document): Int {
        if (HtmlSignals.byId(doc, FRAVAER_MISSING_ID) != null) {
            return HtmlSignals.nativeTableRows(doc, ids = listOf(FRAVAER_MISSING_ID), minFilledCells = 3)
        }
        val main = HtmlSignals.byId(doc, FRAVAER_MAIN_ID)
        return HtmlSignals.findTablesByHeaders(doc, listOf(listOf("uge"), listOf("aktivitet"), listOf("bemærkning")))
            .filter { it !== main && !HtmlSignals.tableHasHeaders(it, listOf(listOf("registreret"))) }
            .maxOfOrNull { HtmlSignals.dataRowCount(it, 3) } ?: 0
    }

    /**
     * The Android parser keeps every registration once (missing-reason rows
     * are merged into the full table's rows by id and flagged), so
     * [records] covers the full native table and [missing] covers the
     * missing-reasons table.
     */
    fun checkFravaerAarsager(doc: Document, records: Int, missing: Int): PageHealth = firstFailure(
        coverage("fravaer_records", records, fravaerRecordsNativeRows(doc)),
        coverage("fravaer_missing_reasons", missing, fravaerMissingNativeRows(doc)),
    )

    // ── Forside (forside.aspx) ──────────────────────────────────────────

    /** A forside card: Lectio's island wrapper and the dashboard block the parser reads. */
    enum class ForsideCard(val island: String, val block: String, private val stems: List<String>) {
        AKTUEL(
            "s_m_Content_Content_AktuelInformationIsland_pa",
            "s_m_Content_Content_AktuelInformationDashboardBlock",
            listOf("aktuel"),
        ),
        LEKTIER(
            "s_m_Content_Content_LektierIsland_pa",
            "s_m_Content_Content_LektierDashBoardBlock",
            listOf("lektier"),
        ),
        OPGAVER(
            "s_m_Content_Content_ElevOpgaveAfleveringerIsland_pa",
            "s_m_Content_Content_ElevOpgaveAfleveringerDBB",
            listOf("opgave"),
        ),
        ;

        /** Lowercase id stems that still match this card after a rename like `…Island_pa_v2`. */
        fun ownsId(lowerId: String): Boolean = stems.any { lowerId.contains(it) }
    }

    /** Ids of Lectio's forside containers (islands and dashboard blocks). */
    private val FORSIDE_CONTAINER_ID = Regex("island_pa|dashboardblock|dbb|beskederinfo", RegexOption.IGNORE_CASE)

    /** True when [card]'s island or dashboard block is on the page (the parser's anchors). */
    fun forsideAnchorPresent(doc: Document, card: ForsideCard): Boolean =
        HtmlSignals.byId(doc, card.island) != null || HtmlSignals.byId(doc, card.block) != null

    /**
     * Rows inside a forside container that belongs to something else (another card,
     * Registreringer, Skema, …). The anchor-free route never counts them: a Registreringer
     * bullet ("Lektioner mangler fraværsårsag") is not an Aktuelt item.
     */
    private fun inForeignForsideContainer(row: Element, card: ForsideCard): Boolean {
        var el: Element? = row
        while (el != null) {
            val id = el.id()
            if (id.isNotEmpty() && FORSIDE_CONTAINER_ID.containsMatchIn(id) && !card.ownsId(id.lowercase(Locale.ROOT))) {
                return true
            }
            el = el.parent()
        }
        return false
    }

    /** [row]'s own matches for [query], not those of a nested table (layout rows never count). */
    private fun Element.own(query: String): List<Element> = select(query).filter { it.closest("tr") === this }

    private fun forsideItemRow(row: Element, card: ForsideCard): Boolean = when (card) {
        ForsideCard.AKTUEL ->
            row.own("td[class*=bullit]").isNotEmpty() &&
                row.own("td.timeCol").isEmpty() &&
                row.own("a[href]").none { it.attr("href").contains("fravaer", ignoreCase = true) }
        ForsideCard.LEKTIER ->
            row.own("a[href*=aktivitetforside]:not(.s2skemabrik)").isNotEmpty() && row.closest("table.s2skema") == null
        ForsideCard.OPGAVER ->
            row.own("a[href*='ElevAflevering.aspx'][href*='exerciseid=']").isNotEmpty()
    }

    /**
     * Items Lectio shows on one forside card. With the card's island or block on the page,
     * its own rows decide (Aktuelt: info cells, the others: rows with a link). Without them
     * (renamed ids), rows in the content area are recognised by what they link to.
     */
    fun forsideNativeRows(doc: Document, card: ForsideCard): Int {
        fun count(container: Element): Int = when (card) {
            ForsideCard.AKTUEL -> container.select("td[class*=bullit], td.infoCol").size
            else -> container.select("tr").count { it.selectFirst("a[href]") != null }
        }
        val island = HtmlSignals.byId(doc, card.island)
        val block = HtmlSignals.byId(doc, card.block)
        if (island != null || block != null) {
            return maxOf(island?.let(::count) ?: 0, block?.let(::count) ?: 0)
        }
        val content = doc.getElementById("masterContent") ?: doc.getElementById("contenttable") ?: doc.body() ?: doc
        return content.select("tr").count { row ->
            row.closest("[id^=s_m_HeaderContent], [id^=m_HeaderContent]") == null &&
                !inForeignForsideContainer(row, card) &&
                forsideItemRow(row, card)
        }
    }

    /**
     * Coverage of the three cards the app reads (extension check names): `forside_aktuel`,
     * `forside_lektier`, `forside_opgaver`. Aktuelt date headings are rows in Lectio but not
     * items in the app, which the 50 % partial rule absorbs.
     */
    fun checkForside(doc: Document, aktuel: Int, lektier: Int, opgaver: Int): PageHealth = firstFailure(
        coverage("forside_aktuel", aktuel, forsideNativeRows(doc, ForsideCard.AKTUEL)),
        coverage("forside_lektier", lektier, forsideNativeRows(doc, ForsideCard.LEKTIER)),
        coverage("forside_opgaver", opgaver, forsideNativeRows(doc, ForsideCard.OPGAVER)),
    )

    /**
     * Was-non-empty guard for Aktuelt (`forside_aktuel_was_nonempty`): the last page we kept
     * had items, this one has none, the Aktuelt island and block are both gone, and Lectio's
     * content area still shows a real table. A present-but-empty island is a school with no
     * news and always passes; so does a student we have no earlier page for.
     */
    fun forsideAktuelWasNonEmpty(doc: Document, aktuel: Int, lastAktuel: Int?): PageHealth {
        if (aktuel > 0 || lastAktuel == null || lastAktuel <= 0) return PageHealth.Ok
        if (forsideAnchorPresent(doc, ForsideCard.AKTUEL)) return PageHealth.Ok
        val broad = HtmlSignals.broadNativeRows(doc)
        return if (broad >= HtmlSignals.BROAD_CONTENT_MIN_ROWS) {
            PageHealth.Failure("forside_aktuel", HealthKind.WAS_NONEMPTY, broad)
        } else {
            PageHealth.Ok
        }
    }

    // ── Pages without a contract ────────────────────────────────────────

    /**
     * "Suspect empty", for a parse that returned 0 rows. Used for pages
     * without a contract, and after a contract passes with 0 rows (it passes
     * vacuously when the id and headers were both renamed).
     *
     * - The parser's anchor is on the page: it decides. Data rows in it mean
     *   the parser lost them (even one row); none means a real empty page
     *   (new school year, everything handed in), which always passes.
     * - No anchor (renamed, or none registered): fails when some table in
     *   Lectio's content area has at least [HtmlSignals.BROAD_CONTENT_MIN_ROWS]
     *   data rows. A smaller page is not judged: layout tables would make a
     *   lower bar cry wolf.
     */
    fun suspectEmpty(doc: Document, check: String, rows: Int, anchors: List<String> = emptyList()): PageHealth.Failure? {
        if (rows > 0) return null
        val anchored = HtmlSignals.anchorTables(doc, anchors)
        if (anchored.isNotEmpty()) {
            val native = anchored.maxOf { HtmlSignals.dataRowCount(it, 2) }
            return if (native > 0) PageHealth.Failure(check, HealthKind.EMPTY, native) else null
        }
        val broad = HtmlSignals.broadNativeRows(doc)
        return if (broad >= HtmlSignals.BROAD_CONTENT_MIN_ROWS) PageHealth.Failure(check, HealthKind.EMPTY, broad) else null
    }
}
