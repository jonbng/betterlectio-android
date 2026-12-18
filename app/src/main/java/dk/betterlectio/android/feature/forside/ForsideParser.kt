package dk.betterlectio.android.feature.forside

import dk.betterlectio.android.core.lectio.scrape.LectioUrls
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.time.LocalDateTime

/**
 * Parses Lectio's forside.aspx (read-only). Every island is optional: a missing or
 * reshaped island yields an empty list, never an exception.
 */
object ForsideParser {

    private const val AKTUELT_TABLE_ID = "s_m_Content_Content_AktuelInformationDashboardBlock"
    private const val DEADLINES_TABLE_ID = "s_m_Content_Content_ElevOpgaveAfleveringerDBB"
    private const val HOMEWORK_TABLE_ID = "s_m_Content_Content_LektierDashBoardBlock"
    private const val REGISTRATIONS_ISLAND_ID = "s_m_Content_Content_RegistreringerIsland_pa"

    private val priorityClass = Regex("""prepend-fonticon-bullit-prio(\d)""")
    private val dateTime = Regex("""(\d{1,2})/(\d{1,2})-(\d{4})\s+(\d{1,2}):(\d{2})""")
    private val deadlineTitle = Regex("""Hold:\s*(.*?),\s*Titel:\s*(.*),\s*frist:""", RegexOption.DOT_MATCHES_ALL)
    private val exerciseId = Regex("""exerciseid=(\d+)""", RegexOption.IGNORE_CASE)
    private val absId = Regex("""absid=(\d+)""", RegexOption.IGNORE_CASE)
    private val missingCause = Regex("""mangler\s+fraværsårsag""", RegexOption.IGNORE_CASE)

    fun parse(html: String): ForsidePage {
        val doc = Jsoup.parse(html)
        return ForsidePage(
            announcements = parseAnnouncements(doc),
            deadlines = parseDeadlines(doc),
            homework = parseHomework(doc),
            absence = parseAbsenceIsland(doc),
        )
    }

    // ── Aktuel information ──────────────────────────────────────────────

    private fun aktueltTable(doc: Element): Element? =
        doc.getElementById(AKTUELT_TABLE_ID)
            ?: doc.select(".islandContent").firstOrNull { island ->
                island.selectFirst(".dashboardLinkHeaderText")?.text()?.trim()
                    ?.startsWith("Aktuel", ignoreCase = true) == true
            }?.selectFirst("table")

    internal fun parseAnnouncements(doc: Element): List<ForsideAnnouncement> {
        val table = aktueltTable(doc) ?: return emptyList()
        val out = mutableListOf<ForsideAnnouncement>()
        var currentDate: String? = null
        table.select("tr").forEachIndexed { index, row ->
            val cell = row.selectFirst("td.infoCol") ?: row.selectFirst("td") ?: return@forEachIndexed
            val text = readableText(cell).trim()
            if (text.isBlank()) return@forEachIndexed
            val priority = priorityClass.find(cell.className())?.groupValues?.get(1)?.toIntOrNull() ?: 3
            val links = cell.select("a[href]").mapNotNull { a -> link(a) }
            if (isDateHeading(cell, text, links)) {
                currentDate = text
                return@forEachIndexed
            }
            out += ForsideAnnouncement(
                id = "$index-${text.hashCode().toUInt().toString(16)}",
                text = text,
                priority = priority,
                dateLabel = currentDate,
                links = links,
            )
        }
        return out
    }

    /**
     * Lectio writes a day heading as a lone bold span ("Mandag den 14.12.26"). Short,
     * bold-only, no links: treat it as a heading for the rows below it.
     */
    private fun isDateHeading(cell: Element, text: String, links: List<AnnouncementLink>): Boolean {
        if (links.isNotEmpty() || text.contains('\n') || text.length > 60) return false
        val bold = cell.selectFirst("span.bb_b, b, strong") ?: return false
        return bold.text().trim() == text
    }

    private fun link(a: Element): AnnouncementLink? {
        val href = a.attr("href").trim()
        val url = when {
            href.startsWith("https://", ignoreCase = true) || href.startsWith("http://", ignoreCase = true) -> href
            href.startsWith("/lectio/") -> LectioUrls.ORIGIN + href
            else -> return null // javascript:, mailto:, relative fragments: not opened from the app
        }
        val label = a.text().trim().ifBlank { url }
        return AnnouncementLink(label = label, url = url)
    }

    /** Visible text with `<br>` and block elements as line breaks; whitespace tidied per line. */
    internal fun readableText(root: Element): String {
        val sb = StringBuilder()
        fun walk(node: Node) {
            when (node) {
                is TextNode -> sb.append(node.text())
                is Element -> {
                    val tag = node.normalName()
                    if (tag == "br") {
                        sb.append('\n')
                        return
                    }
                    val block = tag in setOf("p", "div", "li", "tr", "ul", "ol")
                    if (block && sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
                    if (tag == "li") sb.append("• ")
                    node.childNodes().forEach(::walk)
                    if (block && sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
                }
            }
        }
        walk(root)
        return sb.toString()
            .lines()
            .map { it.replace(' ', ' ').replace(Regex("""[ \t]+"""), " ").trim() }
            .dropWhile { it.isEmpty() }
            .fold(mutableListOf<String>()) { acc, line ->
                // Collapse runs of blank lines to one.
                if (!(line.isEmpty() && acc.lastOrNull()?.isEmpty() == true)) acc += line
                acc
            }
            .joinToString("\n")
            .trim()
    }

    // ── Opgaveaflevering ────────────────────────────────────────────────

    internal fun parseDeadlines(doc: Element): List<ForsideDeadline> {
        val table = doc.getElementById(DEADLINES_TABLE_ID) ?: return emptyList()
        return table.select("tr").mapNotNull { row ->
            val anchor = row.selectFirst("a[href]") ?: return@mapNotNull null
            val id = exerciseId.find(anchor.attr("href"))?.groupValues?.get(1) ?: return@mapNotNull null
            val rowTitle = row.attr("title")
            val deadline = parseDateTime(rowTitle.substringAfter("frist:", ""))
                ?: parseDateTime(row.selectFirst("td.timeCol")?.attr("title").orEmpty())
                ?: return@mapNotNull null
            val match = deadlineTitle.find(rowTitle)
            val team = match?.groupValues?.get(1)?.trim().orEmpty()
            val title = match?.groupValues?.get(2)?.trim()?.ifBlank { null }
                ?: anchor.text().trim().removePrefix(team).trim()
            ForsideDeadline(exerciseId = id, title = title, team = team, deadline = deadline)
        }
    }

    // ── Lektier ─────────────────────────────────────────────────────────

    internal fun parseHomework(doc: Element): List<ForsideHomework> {
        val table = doc.getElementById(HOMEWORK_TABLE_ID) ?: return emptyList()
        return table.select("tr").mapNotNull { row ->
            val anchor = row.selectFirst("a[href]") ?: return@mapNotNull null
            val id = absId.find(anchor.attr("href"))?.groupValues?.get(1) ?: return@mapNotNull null
            val tooltip = row.attr("title")
            val lines = tooltip.lines()
            val team = lines.firstOrNull { it.trimStart().startsWith("Hold:") }
                ?.substringAfter("Hold:")?.trim().orEmpty()
            val start = parseDateTime(tooltip)
                ?: parseDateTime(row.selectFirst("td.timeCol")?.attr("title").orEmpty())
            val text = homeworkSection(lines)
                ?: row.selectFirst("td.infoCol")?.attr("title")?.substringAfter(": ", "")?.trim()
                    ?.removePrefix("- ")?.ifBlank { null }
                ?: anchor.text().trim()
            ForsideHomework(absId = id, team = team, text = text, lessonStart = start)
        }
    }

    /** The 'Lektier:' block of Lectio's tooltip, without bullets; stops at the next section. */
    private fun homeworkSection(lines: List<String>): String? {
        val startIdx = lines.indexOfFirst { it.trim().equals("Lektier:", ignoreCase = true) }
        if (startIdx < 0) return null
        val body = mutableListOf<String>()
        for (line in lines.drop(startIdx + 1)) {
            val t = line.trim()
            if (t.isEmpty()) {
                if (body.isNotEmpty()) break else continue
            }
            if (t.endsWith(":") && !t.startsWith("-")) break // next section, e.g. 'Øvrigt indhold:'
            body += t.removePrefix("- ").trim()
        }
        return body.joinToString("\n").ifBlank { null }
    }

    // ── Registreringer (fraværsårsager) ────────────────────────────────

    internal fun parseAbsenceIsland(doc: Element): AbsenceIslandState {
        val island = doc.getElementById(REGISTRATIONS_ISLAND_ID)
        val scopes = island?.let { listOf(it) } ?: doc.select(".islandContent")
        for (scope in scopes) {
            for (a in scope.select("a[href]")) {
                val text = a.text().replace(Regex("""\s+"""), " ").trim()
                if (a.attr("href").contains("fravaerelev_fravaersaarsager", ignoreCase = true) &&
                    missingCause.containsMatchIn(text)
                ) {
                    return AbsenceIslandState.Missing(text)
                }
            }
        }
        return if (island != null) AbsenceIslandState.Clear else AbsenceIslandState.Absent
    }

    // ── helpers ─────────────────────────────────────────────────────────

    internal fun parseDateTime(raw: String): LocalDateTime? {
        val m = dateTime.find(raw) ?: return null
        val (d, mo, y, h, mi) = m.destructured
        return runCatching {
            LocalDateTime.of(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt())
        }.getOrNull()
    }
}
