package dk.betterlectio.android.feature.homework

import dk.betterlectio.android.core.util.LectioDateUtils
import dk.betterlectio.android.feature.schedule.EventStatus
import dk.betterlectio.android.feature.schedule.ScheduleParser
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/**
 * Homework overview — iOS [ScheduleParser.parseHomeworkOverview] + Flutter absid ids.
 */
object HomeworkParser {
    /** @param reference "today" for dates without a year (e.g. "ma 5/1" seen in December). */
    fun parse(html: String, reference: java.time.LocalDate = java.time.LocalDate.now()): List<HomeworkItem> {
        val doc = Jsoup.parse(html)
        val table = doc.getElementById("s_m_Content_Content_MaterialLektieOverblikGV")
            ?: doc.selectFirst("table[id*=Lektie]")
            ?: return emptyList()
        val rows = table.select("tr")
        return rows.mapNotNull { row ->
            // Skip header
            if (row.select("th").isNotEmpty()) return@mapNotNull null

            // iOS: desktop columns only (mobile duplicates shift indices)
            val cells = desktopCells(row)
            if (cells.size < 3) return@mapNotNull null

            val dateRaw = cells[0].text().trim()
            val date = LectioDateUtils.parseLectioDate(dateRaw, reference = reference)?.toLocalDate()
                ?: LectioDateUtils.parseWeekdayPrefixedDate(dateRaw, reference = reference)

            val activity = cells[1].selectFirst("a.s2skemabrik, a.s2bgbox")
                ?: row.selectFirst("a.s2skemabrik, a.s2bgbox")
                ?: return@mapNotNull null

            val href = activity.attr("href").ifBlank { null }
            val tooltip = activity.attr("data-tooltip")
            val tip = if (tooltip.isNotBlank()) {
                ScheduleParser.parseTooltip(tooltip, date ?: java.time.LocalDate.now())
            } else {
                null
            }

            val brikId = activity.attr("data-brikid")
                .removePrefix("ABS")
                .takeIf { it.isNotBlank() }
            val absid = href?.let { h ->
                Regex("""absid=(\d+)""").find(h)?.groupValues?.get(1)
            }
            val id = absid ?: brikId ?: return@mapNotNull null

            val status = when {
                activity.hasClass("s2cancelled") -> EventStatus.CANCELLED
                activity.hasClass("s2changed") -> EventStatus.CHANGED
                else -> EventStatus.NORMAL
            }

            val (note, tasks) = parseContentCell(cells[2], id)
            val linkTitle = activity.text().trim()
            val title = tip?.title?.takeIf { it.isNotBlank() && it != "Modul" }
                ?: tip?.freeTitle
                ?: linkTitle
                ?: "Lektie"
            val team = tip?.holdName.orEmpty()

            if (note.isBlank() && tasks.isEmpty() && title.isBlank()) return@mapNotNull null

            HomeworkItem(
                id = id,
                note = note,
                activityTitle = title,
                date = date,
                team = team,
                teacher = tip?.teacher,
                room = tip?.room,
                status = status,
                href = href,
                tasks = tasks,
            )
        }
    }

    /** Prefer `td.OnlyDesktop`, else non-mobile, else all `td` (fixtures). */
    internal fun desktopCells(row: Element): List<Element> {
        val desktop = row.select("td.OnlyDesktop")
        if (desktop.isNotEmpty()) return desktop
        val nonMobile = row.select("td:not(.OnlyMobile)")
        if (nonMobile.isNotEmpty()) return nonMobile
        return row.select("td")
    }

    /**
     * iOS parseHomeworkContentCell — note text + doc-homework items.
     * Falls back to plain cell text for simple fixtures.
     *
     * Lectio's "Note & Lektier" cell is the activity note followed by homework
     * items, each starting at a `doc-homework` icon (often wrapped in a link).
     * Everything from one icon up to the next belongs to that item, so formatted
     * runs (`<b>`, `<span>`) and text after a `<br>` are kept (b853249d: part of
     * the book-icon homework went missing).
     */
    internal fun parseContentCell(cell: Element, absId: String): Pair<String, List<HomeworkTask>> {
        val hasHomeworkIcon = cell.select(HOMEWORK_ICON).isNotEmpty()
        if (!hasHomeworkIcon && cell.select("a").isEmpty() && cell.select("div.ls-homework-note").isEmpty()) {
            return cell.text().trim() to emptyList()
        }

        val items = mutableListOf<HomeworkTask>()
        val noteParts = mutableListOf<String>()
        val noteLine = StringBuilder()
        var task: TaskBuilder? = null

        fun flushNoteLine() {
            val t = noteLine.toString().replace(WHITESPACE, " ").trim()
            if (t.isNotEmpty()) noteParts += t
            noteLine.setLength(0)
        }

        fun finishTask() {
            task?.build("${absId}_${items.size}")?.let { items += it }
            task = null
        }

        fun appendText(text: String) {
            if (text.isBlank()) {
                (task?.text ?: noteLine).let { if (it.isNotEmpty()) it.append(' ') }
                return
            }
            (task?.text ?: noteLine).append(text)
        }

        for (child in cell.childNodes()) {
            when (child) {
                is TextNode -> appendText(child.text())
                is Element -> {
                    val tag = child.tagName().lowercase()
                    val startsItem = child.`is`(HOMEWORK_ICON) || child.selectFirst(HOMEWORK_ICON) != null
                    when {
                        startsItem -> {
                            finishTask()
                            flushNoteLine()
                            task = TaskBuilder().also { b ->
                                b.text.append(child.text())
                                b.url = linkHref(child)
                            }
                        }
                        child.hasClass("ls-homework-note") -> {
                            val noteText = child.text().replace(WHITESPACE, " ").trim()
                            if (noteText.isEmpty()) continue
                            val current = task
                            when {
                                current != null -> current.notes += noteText
                                items.isNotEmpty() -> {
                                    val last = items.last()
                                    items[items.lastIndex] = last.copy(text = "${last.text} ($noteText)")
                                }
                                else -> { flushNoteLine(); noteParts += noteText }
                            }
                        }
                        tag == "br" -> {
                            if (task == null) flushNoteLine() else appendText(" ")
                        }
                        tag == "img" -> Unit
                        tag == "a" && task == null && hasHomeworkIcon && child.attr("href").isNotBlank() -> {
                            // Link before any icon in a homework cell: keep it as its own item.
                            flushNoteLine()
                            val text = child.text().trim()
                            if (text.isNotEmpty()) {
                                items += HomeworkTask(
                                    id = "${absId}_${items.size}",
                                    text = text,
                                    url = child.attr("href"),
                                )
                            }
                        }
                        else -> {
                            val current = task
                            if (tag == "a" && current != null && current.url == null) {
                                current.url = child.attr("href").ifBlank { null }
                            }
                            appendText(child.text())
                        }
                    }
                }
            }
        }
        finishTask()
        flushNoteLine()

        val note = noteParts.joinToString("\n").ifBlank {
            if (items.isEmpty()) cell.text().trim() else ""
        }
        return note to items
    }

    private const val HOMEWORK_ICON = "img[src*=doc-homework]"
    private val WHITESPACE = Regex("\\s+")

    private fun linkHref(el: Element): String? {
        val a = if (el.tagName().equals("a", ignoreCase = true)) el else el.selectFirst("a[href]")
        return a?.attr("href")?.trim()?.ifBlank { null }
    }

    private class TaskBuilder {
        val text = StringBuilder()
        val notes = mutableListOf<String>()
        var url: String? = null

        fun build(id: String): HomeworkTask? {
            val main = text.toString().replace(WHITESPACE, " ").trim()
            if (main.isEmpty() && notes.isEmpty()) return null
            val full = when {
                notes.isEmpty() -> main
                main.isEmpty() -> notes.joinToString(" ")
                else -> "$main (${notes.joinToString("; ")})"
            }
            return HomeworkTask(id = id, text = full, url = url)
        }
    }
}
