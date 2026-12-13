package dk.betterlectio.android.feature.assignments

import dk.betterlectio.android.core.lectio.scrape.AspNetForm
import dk.betterlectio.android.core.util.LectioDateUtils
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * Assignments list + detail.
 * List: iOS [AssignmentParser] (`ExerciseGV` + OnlyDesktop) with Flutter column layout.
 * Detail: iOS label-based info table + RecipientGV + StudentGV.
 */
object AssignmentParser {
    fun parseList(html: String): List<AssignmentItem> {
        val doc = Jsoup.parse(html)
        val table = doc.getElementById("s_m_Content_Content_ExerciseGV")
            ?: doc.selectFirst("table[id*=ExerciseGV]")
            ?: doc.selectFirst("table")
            ?: return emptyList()
        return table.select("tr").mapNotNull { row ->
            if (row.select("th").isNotEmpty()) return@mapNotNull null
            parseRow(row)
        }
    }

    private fun parseRow(row: Element): AssignmentItem? {
        val cols = desktopCells(row)
        if (cols.size < 6) return null
        val week = cols[0].text().trim().toIntOrNull() ?: 0
        val holdSpan = cols[1].selectFirst("span[data-lectiocontextcard]")
        val team = holdSpan?.text()?.trim() ?: cols[1].text().trim()
        val holdElementId = holdSpan?.attr("data-lectiocontextcard")?.ifBlank { null }
        val link = cols[2].selectFirst("a") ?: return null
        val href = link.attr("href")
        val id = AspNetForm.queriesFromUrl(href)["exerciseid"]
            ?: Regex("""exerciseid=(\d+)""").find(href)?.groupValues?.get(1)
            ?: return null
        val title = link.text().trim()
        val deadline = LectioDateUtils.parseLectioDate(cols[3].text().trim())
        val studentTime = cols.getOrNull(4)?.text()?.replace(',', '.')?.trim()?.toDoubleOrNull() ?: 0.0
        val statusCell = cols.getOrNull(5)
        val statusText = statusCell?.text()?.trim().orEmpty()
        val status = when {
            statusCell?.selectFirst("span.exercisewait") != null -> "Venter"
            statusText.equals("Venter", true) -> "Venter"
            statusText.equals("Afventer", true) -> "Venter"
            else -> statusText
        }
        val absence = cols.getOrNull(6)?.text()?.trim().orEmpty()
        val awaits = cols.getOrNull(7)?.text()?.trim().orEmpty()
        val note = cols.getOrNull(8)?.text()?.trim().orEmpty()
        var grade: String? = null
        var gradeNote: String? = null
        cols.getOrNull(9)?.let { gradeCell ->
            val parts = gradeCell.html()
                .split(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE))
                .map { Jsoup.parse(it).text().trim() }
                .filter { it.isNotEmpty() }
            grade = parts.getOrNull(0)
            gradeNote = parts.getOrNull(1)
        }
        val studentNote = cols.getOrNull(10)?.text()?.trim()?.ifBlank { null }
        return AssignmentItem(
            id = id,
            title = title,
            team = team,
            week = week,
            deadline = deadline,
            status = status,
            studentTime = studentTime,
            awaits = awaits,
            note = note,
            absence = absence,
            grade = grade,
            gradeNote = gradeNote,
            studentNote = studentNote,
            holdElementId = holdElementId,
            detailUrl = href.ifBlank { null },
        )
    }

    /**
     * @param pageUrl the absolute ElevAflevering URL the HTML came from. File links are
     * resolved against it exactly like a browser would: Lectio mixes `/lectio/<id>/…` and
     * page-relative `ExerciseFileGet.aspx?…` hrefs (extension `resolveLectioFileHref`).
     */
    fun parseDetail(
        html: String,
        item: AssignmentItem,
        requestedStudentId: String? = null,
        pageUrl: String? = null,
    ): AssignmentDetail {
        val doc = Jsoup.parse(html)
        val baseUrl = pageUrl ?: item.detailUrl?.let { resolveFileHref(it, DEFAULT_BASE) } ?: DEFAULT_BASE
        val title = doc.getElementById("m_Content_NameLbl")?.text()?.trim().orEmpty().ifBlank { item.title }

        val infoSection = doc.selectFirst("#m_Content_registerAfl_pa")
        var hold = item.team
        var grading = doc.getElementById("m_Content_gradeScaleIdLbl")?.text()?.trim().orEmpty()
        var responsible = ""
        var studentTime = item.studentTime
        var description = item.note
        val files = mutableListOf<Pair<String, String>>()

        // Teacher files: every real link in the "Opgavebeskrivelse" row (ExerciseFileGet
        // and Lectio documents via showdocumentHyperlnk → GetFile/dokumenthent), found by
        // label anywhere in the page (feedback 73739cef). #m_Content_ExerciseFilePnl is a
        // <div> placed between <tr>s, so HTML parsers foster-parent it out of the table.
        val descriptionLinks = labeledValueCell(doc, "Opgavebeskrivelse")?.select("a[href]").orEmpty() +
            doc.select("a[id*=showdocumentHyperlnk], #m_Content_ExerciseFilePnl a[href]")
        descriptionLinks.forEach { a ->
            val url = resolveFileHref(a.attr("href"), baseUrl) ?: return@forEach
            val name = repairLectioFilename(a.text().trim()).ifBlank { a.attr("title").trim() }.ifBlank { "Fil" }
            files += name to url
        }

        if (infoSection != null) {

            for (row in infoSection.select("table.ls-std-table-inputlist tr, table tr")) {
                val th = row.selectFirst("th")?.text()?.trim().orEmpty()
                val td = row.selectFirst("td") ?: continue
                when {
                    th.startsWith("Hold") -> hold = td.text().trim().ifBlank { hold }
                    th.startsWith("Karakterskala") -> grading = td.text().trim()
                    th.startsWith("Ansvarlig") -> responsible = td.text().trim()
                    th.startsWith("Elevtid") -> {
                        val raw = td.text().trim().ifBlank {
                            doc.getElementById("m_Content_WeightLbl")?.text()?.trim().orEmpty()
                        }
                        studentTime = raw.split(Regex("""\s+""")).firstOrNull()
                            ?.replace(',', '.')
                            ?.toDoubleOrNull()
                            ?: studentTime
                    }
                    th.startsWith("Opgavenote") -> description = td.text().trim().ifBlank { description }
                    th.contains("undervisningsbeskrivelse") -> { /* optional flag */ }
                }
            }
            // Fallback WeightLbl if Elevtid row missing
            if (studentTime == item.studentTime) {
                val weight = doc.getElementById("m_Content_WeightLbl")?.text()?.trim().orEmpty()
                studentTime = weight.split(Regex("""\s+""")).firstOrNull()
                    ?.replace(',', '.')
                    ?.toDoubleOrNull()
                    ?: studentTime
            }
        } else {
            // Legacy fallbacks (old Android paths)
            description = doc.selectFirst("#m_Content_DescriptionPnl, .exercise-description")
                ?.text()?.trim().orEmpty().ifBlank { item.note }
            responsible = doc.selectFirst("[data-lectiocontextcard^=T]")?.text()?.trim().orEmpty()
        }

        // The detail page carries the authoritative deadline (it may have moved since
        // the list was cached); keep the list value when the row is missing/unparsable.
        val detailDeadline = labeledValueCell(doc, "Afleveringsfrist")
            ?.let { cell -> cell.clone().also { it.select(".OnlyMobile").remove() }.text().trim() }
            ?.let { LectioDateUtils.parseLectioDate(it) }

        // Student status row
        var awaits = item.awaits
        var status = item.status
        var completed = false
        var studentGrade: String? = item.grade
        var studentGradeNote: String? = item.gradeNote
        var studentNote: String? = item.studentNote
        doc.selectFirst("#m_Content_StudentGV")?.let { table ->
            val rows = table.select("tr").filter { it.select("td").isNotEmpty() }
            val requestedContextCard = requestedStudentId?.let { "S$it" }
            val row = rows.firstOrNull {
                requestedContextCard != null && contextCardId(it) == requestedContextCard
            } ?: rows.firstOrNull { it.hasClass("heavy") }
                ?: rows.firstOrNull()
            if (row != null) {
                val cells = row.select("td")
                val labeled = cells.mapNotNull { cell ->
                    val label = cell.selectFirst(".ls-elevaflevering-field-label") ?: return@mapNotNull null
                    normalizeLabel(label.text()) to cell
                }.toMap()
                fun cell(label: String, fallback: Int): Element? =
                    labeled[normalizeLabel(label)] ?: cells.getOrNull(fallback)

                awaits = valueWithoutInlineLabel(cell("Afventer", 2)).ifBlank { awaits }
                status = valueWithoutInlineLabel(cell("Status - fravær", 3)).ifBlank { status }
                val completedCell = cell("Afsluttet", 4)
                completed = completedCell?.selectFirst("input[type=checkbox][checked]") != null ||
                    completedCell?.selectFirst("input[type=checkbox]")?.hasAttr("checked") == true
                studentGrade = valueWithoutInlineLabel(cell("Karakter", 5)).ifBlank { null } ?: studentGrade
                studentGradeNote = valueWithoutInlineLabel(cell("Karakternote", 6)).ifBlank { null } ?: studentGradeNote
                studentNote = valueWithoutInlineLabel(cell("Elevnote", 7)).ifBlank { null } ?: studentNote
            }
        }

        // Submissions
        val submissions = mutableListOf<AssignmentSubmission>()
        val recipient = doc.selectFirst("#m_Content_RecipientGV")
        if (recipient != null && recipient.select(".norecord, .noRecord").isEmpty()) {
            val headerIndexes = recipient.selectFirst("tr")?.select("th")
                ?.mapIndexed { index, header -> normalizeLabel(header.text()) to index }
                ?.toMap()
                .orEmpty()
            var index = 0
            for (row in recipient.select("tr")) {
                val cells = row.select("td")
                if (cells.isEmpty()) continue
                val desktop = desktopCells(row)
                fun mobileValue(label: String): Element? = row
                    .select(".ls-elevaflevering-entry-label")
                    .firstOrNull { normalizeLabel(it.text()) == normalizeLabel(label) }
                    ?.parent()
                    ?.selectFirst(".ls-elevaflevering-entry-value")
                fun entryCell(label: String, fallback: Int): Element? {
                    val headerIndex = headerIndexes[normalizeLabel(label)]
                    return headerIndex?.let { cells.getOrNull(it) }
                        ?: desktop.getOrNull(fallback)
                        ?: mobileValue(label)
                }

                val timestamp = elementText(entryCell("Tidspunkt", 0))
                val userCell = entryCell("Bruger", 1)
                val userElement = userCell?.selectFirst("[data-lectiocontextcard]")
                val userText = userElement?.text()?.trim().orEmpty()
                val userTitle = userElement?.attr("title")?.trim().orEmpty()
                val user = if (userTitle.length > userText.length) userTitle else userText.ifBlank {
                    elementText(userCell)
                }
                if (timestamp.isBlank() && user.isBlank()) continue
                val comment = elementText(entryCell("Indlæg", 2)).ifBlank { null }
                val documentCell = entryCell("Dokument", 3)
                val docLink = firstFileLink(documentCell, baseUrl)
                // Teacher rows carry a `T…` context card; some schools render plain text,
                // then the responsible teacher's name identifies them.
                val contextCard = userElement?.attr("data-lectiocontextcard").orEmpty()
                val isTeacher = if (contextCard.isNotBlank()) {
                    contextCard.startsWith("T")
                } else {
                    responsible.isNotBlank() && user.isNotBlank() &&
                        (responsible.contains(user, ignoreCase = true) || user.contains(responsible, ignoreCase = true))
                }
                submissions += AssignmentSubmission(
                    id = "$index",
                    timestamp = timestamp,
                    user = user,
                    comment = comment,
                    documentName = docLink?.first
                        ?: repairLectioFilename(elementText(documentCell)).ifBlank { null },
                    documentUrl = docLink?.second,
                    isTeacher = isTeacher,
                )
                index++
            }
        }

        return AssignmentDetail(
            item = item.copy(
                title = title,
                deadline = detailDeadline ?: item.deadline,
                team = hold,
                status = status,
                awaits = awaits,
                studentTime = studentTime,
                note = description.ifBlank { item.note },
                grade = studentGrade,
                gradeNote = studentGradeNote,
                studentNote = studentNote,
            ),
            description = description,
            files = files.distinctBy { it.second },
            responsible = responsible,
            grading = grading,
            submissions = submissions,
            completed = completed,
            studentGrade = studentGrade,
            studentGradeNote = studentGradeNote,
        )
    }

    private fun desktopCells(row: Element): List<Element> {
        val desktop = row.select("td.OnlyDesktop")
        if (desktop.isNotEmpty()) return desktop
        val nonMobile = row.select("td:not(.OnlyMobile)")
        if (nonMobile.isNotEmpty()) return nonMobile
        return row.select("td")
    }

    private fun normalizeLabel(value: String?): String = value.orEmpty()
        .replace('\u00a0', ' ')
        .replace(Regex(":\\s*$"), "")
        .replace(Regex("\\s+"), " ")
        .trim()
        .lowercase()

    private fun valueWithoutInlineLabel(cell: Element?): String {
        if (cell == null) return ""
        val value = cell.selectFirst(".ls-elevaflevering-field-value, .ls-elevaflevering-note-value")
        if (value != null) return elementText(value)
        val label = cell.selectFirst(".ls-elevaflevering-field-label")?.text().orEmpty()
        return elementText(cell).removePrefix(label).trim()
    }

    private fun elementText(element: Element?): String = element?.wholeText()
        ?.replace('\u00a0', ' ')
        ?.lines()
        ?.joinToString("\n") { it.replace(Regex("[\\t\\r ]+"), " ").trim() }
        ?.replace(Regex("\n{3,}"), "\n\n")
        ?.trim()
        .orEmpty()

    private fun contextCardId(root: Element): String? = root
        .selectFirst("[data-lectiocontextcard]")
        ?.attr("data-lectiocontextcard")
        ?.takeIf { it.isNotBlank() }

    private const val DEFAULT_BASE = "https://www.lectio.dk/lectio/"

    /**
     * Resolve a Lectio file href like the browser does on the page itself. Script/hash
     * links and non-HTTP(S) schemes are not files and return null.
     */
    internal fun resolveFileHref(href: String?, pageUrl: String): String? {
        val raw = href?.trim().orEmpty()
        if (raw.isEmpty() || raw.startsWith("#") || raw.startsWith("javascript:", ignoreCase = true)) return null
        return try {
            val resolved = java.net.URI(pageUrl).resolve(raw.replace(" ", "%20"))
            if (resolved.scheme != "https" && resolved.scheme != "http") null else resolved.toString()
        } catch (_: Exception) {
            null
        }
    }

    /** First usable file link (name to url), preferring Lectio's ExerciseFileGet handler. */
    private fun firstFileLink(root: Element?, pageUrl: String): Pair<String, String>? {
        val links = root?.select("a[href]").orEmpty()
        val ordered = links.filter { it.attr("href").contains("ExerciseFileGet.aspx", ignoreCase = true) } +
            links.filterNot { it.attr("href").contains("ExerciseFileGet.aspx", ignoreCase = true) }
        for (link in ordered) {
            val url = resolveFileHref(link.attr("href"), pageUrl) ?: continue
            val name = repairLectioFilename(elementText(link)).ifBlank { link.attr("title").trim() }
            return name.ifBlank { "Dokument" } to url
        }
        return null
    }

    /** The `td` next to a `th` whose whole normalized label equals [label]. */
    private fun labeledValueCell(doc: org.jsoup.nodes.Document, label: String): Element? {
        val wanted = normalizeLabel(label)
        return doc.select("th").firstOrNull { normalizeLabel(it.text()) == wanted }?.nextElementSibling()
    }

    /** Repair the UTF-8-as-Latin-1 sequences Lectio sometimes emits in filenames. */
    internal fun repairLectioFilename(value: String): String = value
        .replace("Ã¦", "æ")
        .replace("Ã¸", "ø")
        .replace("Ã¥", "å")
        .replace("Ã†", "Æ")
        .replace("Ã˜", "Ø")
        .replace("Ã…", "Å")
}
