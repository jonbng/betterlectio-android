package dk.betterlectio.android.feature.homework

import dk.betterlectio.android.feature.schedule.LessonContentBlock
import dk.betterlectio.android.feature.schedule.LessonDetail
import dk.betterlectio.android.feature.schedule.LessonDetailParser
import dk.betterlectio.android.feature.schedule.LessonResource

/**
 * What the homework detail screen shows, split the way Lectio splits it.
 *
 * The lektieoversigt "Note & Lektier" cell starts with the activity *note*
 * (lesson content, not homework). Showing that note under "Lektier" and the
 * lesson page's homework under "Lektionens indhold" read as swapped
 * (feedback dcd0b3cb). Now: note → Note, lesson page Lektier section →
 * Lektier, lesson page Øvrigt indhold → Øvrigt indhold.
 */
object HomeworkDetailSections {

    data class Sections(
        val note: String?,
        /** Homework from the lesson page (preferred: complete and formatted). */
        val homeworkBlocks: List<LessonContentBlock>,
        /** Homework from the list row, used only when the lesson page has none. */
        val homeworkTasks: List<HomeworkTask>,
        val otherBlocks: List<LessonContentBlock>,
        val resources: List<LessonResource>,
        /** Detail HTML that is not an activity page (rendered as-is). */
        val rawHtml: String?,
    )

    fun looksLikeActivityPage(html: String): Boolean =
        html.contains("inlineHomework", ignoreCase = true) ||
            html.contains("homeworkContentContainer", ignoreCase = true) ||
            html.contains("ls-paper", ignoreCase = true) ||
            html.contains("tocAndToolbar", ignoreCase = true)

    fun parseLesson(item: HomeworkItem): LessonDetail? {
        val html = item.detailHtml?.takeIf { it.isNotBlank() } ?: return null
        if (!looksLikeActivityPage(html)) return null
        return LessonDetailParser.parse(html, item.id, item.activityTitle)
    }

    fun build(item: HomeworkItem, lesson: LessonDetail? = parseLesson(item)): Sections {
        val blocks = lesson?.contentBlocks.orEmpty()
        val homeworkBlocks = blocks.filter { it.isHomework }
        val otherBlocks = blocks.filter { !it.isHomework }
        val note = lesson?.note?.trim()?.takeIf { it.isNotEmpty() }
            ?: item.note.trim().takeIf { it.isNotEmpty() }
        val linkedUrls = item.linkedTasks.mapNotNull { it.url }
        val resources = lesson?.resources.orEmpty().filter { r ->
            linkedUrls.none { u -> r.url.endsWith(u.removePrefix("https://www.lectio.dk")) }
        }
        val rawHtml = item.detailHtml?.takeIf { it.isNotBlank() && lesson == null }
        return Sections(
            note = note,
            homeworkBlocks = homeworkBlocks,
            homeworkTasks = if (homeworkBlocks.isEmpty()) item.textTasks else emptyList(),
            otherBlocks = otherBlocks,
            resources = resources,
            rawHtml = rawHtml,
        )
    }
}
