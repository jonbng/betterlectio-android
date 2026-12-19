package dk.betterlectio.android.core.radar

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.util.IdentityHashMap
import java.util.Locale

/**
 * Cheap signals read from Lectio's own page, independent of the parsers.
 *
 * The page contracts ([PageContracts]) compare what a parser returned with
 * these counts ("the native table has 12 data rows"). A signal should not rely
 * on the parser's exact anchor only: it also finds a table by its header text
 * or by its row shape, so a renamed id is caught. Same rules as the
 * extension's `lib/page-health.ts`, so all platforms judge a page alike.
 *
 * Nothing here returns text from the page, only counts and Lectio's version
 * number.
 */
object HtmlSignals {

    private val DA = Locale.forLanguageTag("da-DK")
    private val WHITESPACE = Regex("[\\s\\u00a0]+")
    private val LECTIO_VERSION = Regex("(\\d{1,3}\\.\\d{1,4}(?:\\.\\d{1,5})?)")
    private val LECTIO_VERSION_CLASS = Regex("(?:^|\\s)ls-version-(\\d{1,3}\\.\\d{1,4}(?:\\.\\d{1,5})?)(?:\\s|$)")

    /**
     * Normalize a header label for comparison: drop soft hyphens, fold NBSP
     * and whitespace runs into one space, trim, lowercase (da-DK) and drop one
     * trailing colon ("Hold:" == "Hold").
     */
    fun normalizeHeader(text: String?): String =
        (text ?: "")
            .replace("­", "")
            .replace(WHITESPACE, " ")
            .trim()
            .lowercase(DA)
            .replace(Regex("\\s*:$"), "")

    /** Exact (normalized) match against one of [wanted]. "Karakter" never matches "Karaktertype". */
    fun headerMatches(label: String?, wanted: List<String>): Boolean {
        val normalized = normalizeHeader(label)
        if (normalized.isEmpty()) return false
        return wanted.any { normalizeHeader(it) == normalized }
    }

    /** True when a cell has visible text (NBSP-only cells count as empty, like JS `trim()`). */
    private fun Element.isFilled(): Boolean = text().replace(' ', ' ').isNotBlank()

    private fun Element.isCell(): Boolean = tagName().equals("td", true) || tagName().equals("th", true)

    /** Rows that belong to [table] itself, not to a nested table. */
    fun ownRows(table: Element): List<Element> =
        table.select("tr").filter { it.closest("table") === table }

    private fun isHeaderRow(row: Element): Boolean {
        val cells = row.children().filter { it.isCell() }
        return cells.isNotEmpty() && cells.all { it.tagName().equals("th", true) }
    }

    /** Data rows: rows that are not pure header rows and have at least [minFilledCells] cells with text. */
    fun dataRowCount(table: Element?, minFilledCells: Int = 2): Int {
        if (table == null) return 0
        return ownRows(table).count { row ->
            !isHeaderRow(row) && row.children().count { it.isCell() && it.isFilled() } >= minFilledCells
        }
    }

    private fun headerLabels(table: Element): List<String>? {
        val headerRow = ownRows(table).firstOrNull { it.selectFirst("th") != null } ?: return null
        return headerRow.select("th").map { it.text() }
    }

    /** True when the table's first header row has a cell exactly matching each wanted header. */
    fun tableHasHeaders(table: Element, headers: List<List<String>>): Boolean {
        val labels = headerLabels(table) ?: return false
        return headers.all { wanted -> labels.any { headerMatches(it, wanted) } }
    }

    /** Tables whose header row matches every wanted header (each a list of exact alternatives). */
    fun findTablesByHeaders(root: Element, headers: List<List<String>>): List<Element> =
        root.select("table").filter { tableHasHeaders(it, headers) }

    /** Max data-row count among tables found by id or by header text. */
    fun nativeTableRows(
        root: Element,
        ids: List<String> = emptyList(),
        headers: List<List<String>> = emptyList(),
        minFilledCells: Int = 2,
    ): Int {
        val tables = mutableListOf<Element>()
        for (id in ids) {
            val el = byId(root, id) ?: continue
            // add(), not +=: a jsoup Element is itself Iterable<Element>.
            tables.add(if (el.tagName().equals("table", true)) el else el.selectFirst("table") ?: el)
        }
        if (headers.isNotEmpty()) tables.addAll(findTablesByHeaders(root, headers))
        return tables.maxOfOrNull { dataRowCount(it, minFilledCells) } ?: 0
    }

    fun byId(root: Element, id: String): Element? =
        (root as? Document)?.getElementById(id) ?: root.selectFirst("[id=$id]")

    /**
     * Tables of the parser anchors present on the page. An anchor is an exact
     * id, or an id suffix when it ends with `$` (like the extension's
     * PARSER_ANCHORS). A non-table anchor stands for its first table.
     */
    fun anchorTables(root: Element, anchors: List<String>): List<Element> = anchors.flatMap { anchor ->
        val elements = if (anchor.endsWith("$")) {
            root.select("[id$=${anchor.dropLast(1)}]")
        } else {
            listOfNotNull(byId(root, anchor))
        }
        elements.map { el -> if (el.tagName().equals("table", true)) el else el.selectFirst("table") ?: el }
    }

    /**
     * Max, over tables, of rows whose first data cell carries a context card
     * whose id starts with [prefix] (HE = hold, S = student, T = teacher):
     * the "one row per hold" shape of a listing, found without ids or header
     * text. Deliberately narrow (a count that is too high would make a good
     * parse look partial): only the first cell counts, cards inside schedule
     * bricks never count, and nested tables count their own rows only.
     */
    fun contextCardTableRows(root: Element, prefix: String): Int {
        val want = prefix.uppercase(Locale.ROOT)
        val perTable = IdentityHashMap<Element, Int>()
        for (row in root.select("tr")) {
            val first = row.children().firstOrNull { it.tagName().equals("td", true) } ?: continue
            val candidates = listOf(first) + first.select("a, span")
            val hit = candidates.any { el ->
                el.closest("tr") === row &&
                    el.closest(".s2skemabrik, .s2brik") == null &&
                    contextCard(el).uppercase(Locale.ROOT).startsWith(want)
            }
            if (!hit) continue
            val table = row.closest("table") ?: continue
            perTable[table] = (perTable[table] ?: 0) + 1
        }
        return perTable.values.maxOrNull() ?: 0
    }

    private fun contextCard(el: Element): String =
        el.attr("data-lectiocontextcard").ifEmpty { el.attr("data-lectioContextCard") }

    /** Lectio needs at least this many data rows in a table before we call it "content". */
    const val BROAD_CONTENT_MIN_ROWS = 3

    /**
     * Largest number of data rows (≥ 2 filled cells) in any table inside
     * Lectio's content area: an anchor-free "Lectio shows content" signal.
     * Ignores the page header.
     */
    fun broadNativeRows(doc: Document): Int {
        val content = doc.getElementById("masterContent") ?: doc.getElementById("contenttable") ?: doc.body() ?: doc
        var max = 0
        for (table in content.select("table")) {
            if (table.closest("[id^=s_m_HeaderContent], [id^=m_HeaderContent]") != null) continue
            max = maxOf(max, dataRowCount(table, 2))
        }
        return max
    }

    /**
     * Lectio's build version ("24.092") from the footer link
     * `#s_m_VersionInfoLink`, or from an `ls-version-*` body class. Only the
     * number is returned, so nothing else from the page can leak.
     */
    fun lectioVersion(doc: Document): String? {
        val link = doc.getElementById("s_m_VersionInfoLink") ?: doc.getElementById("m_VersionInfoLink")
        LECTIO_VERSION.find(link?.text().orEmpty())?.let { return it.groupValues[1] }
        return LECTIO_VERSION_CLASS.find(doc.body()?.className().orEmpty())?.groupValues?.get(1)
    }
}
