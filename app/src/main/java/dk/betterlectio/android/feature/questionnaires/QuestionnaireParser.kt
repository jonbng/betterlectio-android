package dk.betterlectio.android.feature.questionnaires

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.time.LocalDateTime
import java.util.Locale

/**
 * Parses Lectio's `spoergeskema/spoergeskema_rapport.aspx` (read-only GET).
 *
 * The page has three islands: "Åbne for besvarelse", "Åbne for rapportering" and
 * "Egne spørgeskemaer". Islands and columns are found by their **whole** header text
 * (never prefix/substring), with the grid id as a fallback for the island. Rows carry
 * a mobile-only cell first, so cells are mapped by the header row's column index.
 * Student-owned questionnaires ("Egne") are ignored: students answer, they don't author.
 */
object QuestionnaireParser {

    private const val OPEN_HEADER = "åbne for besvarelse"
    private const val RESULTS_HEADER = "åbne for rapportering"

    private val TITLE_HEADERS = setOf("titel", "spørgeskema", "navn")
    private val OWNER_HEADERS = setOf("ejer")
    private val ANONYMOUS_HEADERS = setOf("anonym")
    private val DEADLINE_HEADERS = setOf("svarfrist", "frist")
    private val RELEASE_HEADERS = setOf("frigives")
    private val EXPIRES_HEADERS = setOf("udløber")
    private val ANSWERED_HEADERS = setOf("besvaret", "status")

    private val DATE_RE = Regex("""(\d{1,2})/(\d{1,2})-(\d{4})(?:\s+(\d{1,2}):(\d{2}))?""")

    /**
     * @param baseUrl the URL the HTML was served from; relative links resolve against it.
     * @return null when the page doesn't look like the questionnaire overview at all
     * (no known island and no known grid), so callers can fail loudly instead of
     * showing a false "no questionnaires".
     */
    fun parse(html: String, baseUrl: String): QuestionnaireList? {
        val doc = Jsoup.parse(html, baseUrl)
        val sections = linkedMapOf<Element, QuestionnaireSection>()

        doc.select(".islandHeader").forEach { header ->
            val section = sectionForHeader(header.text()) ?: return@forEach
            val island = header.closest("section, .lf-island") ?: header.parent()?.parent() ?: return@forEach
            island.select("table").firstOrNull()?.let { sections.putIfAbsent(it, section) }
        }
        doc.select("table[id]").forEach { table ->
            if (sections.containsKey(table)) return@forEach
            val id = table.id().lowercase(Locale.ROOT)
            val section = when {
                "åbneforsvar" in id -> QuestionnaireSection.OPEN
                "åbneforrapportering" in id -> QuestionnaireSection.RESULTS
                else -> null
            } ?: return@forEach
            // Same grid already found through its island header.
            if (sections.keys.any { it.id() == table.id() }) return@forEach
            sections[table] = section
        }
        if (sections.isEmpty()) return null

        val open = mutableListOf<Questionnaire>()
        val results = mutableListOf<Questionnaire>()
        for ((table, section) in sections) {
            val rows = parseTable(table, section)
            when (section) {
                QuestionnaireSection.OPEN -> open += rows
                QuestionnaireSection.RESULTS -> results += rows
            }
        }
        return QuestionnaireList(
            open = open.distinctBy { it.url }.sortedWith(compareBy(nullsLast()) { it.deadline }),
            results = results.distinctBy { it.url },
        )
    }

    internal fun sectionForHeader(text: String): QuestionnaireSection? = when (normalize(text)) {
        OPEN_HEADER -> QuestionnaireSection.OPEN
        RESULTS_HEADER -> QuestionnaireSection.RESULTS
        else -> null
    }

    private fun parseTable(table: Element, section: QuestionnaireSection): List<Questionnaire> {
        val allRows = table.select("tr").filter { it.closest("table") == table }
        val headerRow = allRows.firstOrNull { row -> row.children().any { it.tagName() == "th" } }
        val headers = headerRow?.children()?.filter { it.tagName() == "th" || it.tagName() == "td" }
            ?.map { normalize(it.text()) }
            .orEmpty()

        fun column(names: Set<String>): Int = headers.indexOfFirst { it in names }

        val titleCol = column(TITLE_HEADERS)
        val ownerCol = column(OWNER_HEADERS)
        val anonymousCol = column(ANONYMOUS_HEADERS)
        val deadlineCol = column(DEADLINE_HEADERS)
        val releaseCol = column(RELEASE_HEADERS)
        val expiresCol = column(EXPIRES_HEADERS)
        val answeredCol = column(ANSWERED_HEADERS)

        return allRows.filter { it != headerRow }.mapNotNull { row ->
            if (row.selectFirst(".noRecord") != null) return@mapNotNull null
            val cells = row.children().filter { it.tagName() == "td" }
            if (cells.isEmpty()) return@mapNotNull null
            fun cell(index: Int): Element? =
                if (index >= 0 && cells.size == headers.size) cells.getOrNull(index) else null
            fun text(index: Int): String? = cell(index)?.text()?.let(::clean)?.takeIf { it.isNotEmpty() }

            val anchor = cell(titleCol)?.let(::firstLink) ?: firstLink(row) ?: return@mapNotNull null
            val url = anchor.absUrl("href").takeIf { it.startsWith("https://") || it.startsWith("http://") }
                ?: return@mapNotNull null
            val title = clean(anchor.text()).ifEmpty { text(titleCol).orEmpty() }
            if (title.isEmpty()) return@mapNotNull null
            val deadlineText = text(deadlineCol)

            Questionnaire(
                section = section,
                id = Regex("[?&]id=(\\d+)", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1),
                title = title,
                owner = text(ownerCol),
                anonymous = text(anonymousCol)?.let(::yesNo),
                deadlineText = deadlineText,
                deadline = deadlineText?.let(::parseDate),
                releaseText = text(releaseCol),
                expiresText = text(expiresCol),
                answered = text(answeredCol)?.let(::answeredValue),
                url = url,
            )
        }
    }

    private fun firstLink(scope: Element): Element? = scope.select("a[href]").firstOrNull { a ->
        val href = a.attr("href").trim()
        href.isNotEmpty() && !href.startsWith("javascript:", ignoreCase = true) && href != "#"
    }

    fun parseDate(text: String): LocalDateTime? {
        val m = DATE_RE.find(text) ?: return null
        val (d, mo, y) = m.destructured
        val hour = m.groupValues[4].toIntOrNull() ?: 0
        val minute = m.groupValues[5].toIntOrNull() ?: 0
        return runCatching { LocalDateTime.of(y.toInt(), mo.toInt(), d.toInt(), hour, minute) }.getOrNull()
    }

    private fun yesNo(text: String): Boolean? = when (normalize(text)) {
        "ja" -> true
        "nej" -> false
        else -> null
    }

    private fun answeredValue(text: String): Boolean? = when (normalize(text)) {
        "ja", "besvaret" -> true
        "nej", "ikke besvaret", "mangler" -> false
        else -> null
    }

    private fun clean(text: String): String = text.replace(' ', ' ').replace(Regex("\\s+"), " ").trim()

    internal fun normalize(text: String): String =
        clean(text).trimEnd(':').trim().lowercase(Locale.ROOT)
}
