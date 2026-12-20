package dk.betterlectio.android.feature.search

import dk.betterlectio.android.core.cache.SimpleCache
import dk.betterlectio.android.core.lectio.session.SessionController
import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.feature.assignments.AssignmentItem
import dk.betterlectio.android.feature.assignments.AssignmentParser
import dk.betterlectio.android.feature.demo.DemoData
import dk.betterlectio.android.feature.directory.DirectoryEntity
import dk.betterlectio.android.feature.directory.DirectoryParser
import dk.betterlectio.android.feature.directory.DirectorySyncService
import dk.betterlectio.android.feature.grades.GradeParser
import dk.betterlectio.android.feature.grades.GradesReport
import dk.betterlectio.android.feature.homework.HomeworkItem
import dk.betterlectio.android.feature.homework.HomeworkParser
import dk.betterlectio.android.feature.messages.MessageFolder
import dk.betterlectio.android.feature.messages.MessageFolderTreeCodec
import dk.betterlectio.android.feature.messages.MessageParser
import dk.betterlectio.android.feature.messages.MessageRepository
import dk.betterlectio.android.feature.messages.MessageThread
import dk.betterlectio.android.feature.offline.OfflineDirectoryStore
import dk.betterlectio.android.feature.offline.OfflineMessageStore
import timber.log.Timber
import java.time.LocalDate
import java.time.LocalDateTime
import javax.inject.Inject

/**
 * Everything Søg searches, read only from what is already on the phone: the saved Lectio pages
 * in [SimpleCache] (same keys and parsers the repositories use), the offline message and
 * directory tables, and the app's own pages. It never asks Lectio for anything, so it has no
 * [dk.betterlectio.android.core.lectio.LectioClient] and no repository to reach one through.
 * Something the student never opened is simply not found.
 */
class SearchSources internal constructor(
    private val cache: SimpleCache,
    private val currentStudent: () -> Student?,
    private val savedThreads: suspend (studentId: String, folderId: String) -> List<MessageThread>,
    private val savedDirectory: suspend (studentId: String) -> List<DirectoryEntity>,
    private val today: () -> LocalDate = LocalDate::now,
) {
    @Inject
    constructor(
        cache: SimpleCache,
        session: SessionController,
        messages: OfflineMessageStore,
        directory: OfflineDirectoryStore,
    ) : this(
        cache = cache,
        currentStudent = { session.currentStudent },
        savedThreads = messages::loadFolder,
        savedDirectory = directory::loadAll,
    )

    /** Every item for the signed-in student; empty when nobody is signed in. */
    suspend fun load(): List<SearchItem> {
        val student = currentStudent() ?: return pages()
        return buildList {
            addAll(pages())
            addAll(safely("grades") { gradeSubjects(grades(student)) })
            addAll(safely("assignments") { assignmentItems(assignments(student)) })
            addAll(safely("homework") { homeworkItems(homework(student)) })
            addAll(safely("messages") { messageItems(threads(student)) })
            addAll(safely("directory") { directoryItems(directory(student)) })
        }
    }

    // --- Sources --------------------------------------------------------------------------

    private fun grades(student: Student): GradesReport? =
        if (student.isDemo) DemoData.gradesReport
        else cache.get(gradesKey(student))?.let(GradeParser::parse)

    private fun assignments(student: Student): List<AssignmentItem> =
        if (student.isDemo) DemoData.assignments
        else cache.get(assignmentsKey(student))?.let(AssignmentParser::parseList).orEmpty()

    private fun homework(student: Student): List<HomeworkItem> =
        if (student.isDemo) DemoData.homework
        else cache.get(homeworkKey(student))?.let { HomeworkParser.parse(it, today()) }.orEmpty()

    /** Saved message lists: the fixed folders plus the hold/group folders the tree knows. */
    private suspend fun threads(student: Student): List<MessageThread> {
        if (student.isDemo) return DemoData.messages
        val tree = MessageFolderTreeCodec.decode(cache.get(MessageRepository.folderTreeCacheKey(student.studentId)))
        val folderIds = (MessageFolder.defaults.map { it.id } + tree.orEmpty().map { it.id })
            .distinct()
            .filter { it != MessageFolder.DELETED.id }
        val all = folderIds.flatMap { folderId ->
            val page = cache.get(MessageRepository.listCacheKey(student.studentId, folderId))
                ?.takeIf(MessageParser::looksLikeThreadList)
                ?.let { MessageParser.parseThreadList(it, folderId, today()) }
                .orEmpty()
            page.ifEmpty { savedThreads(student.studentId, folderId) }
        }
        return all
            .distinctBy { it.normalizedId }
            .sortedByDescending { it.dateChanged }
    }

    /** The offline catalog, or the saved dropdown JSON when the table is still empty. */
    private suspend fun directory(student: Student): List<DirectoryEntity> {
        if (student.isDemo) return DemoData.directory
        val saved = savedDirectory(student.studentId).ifEmpty {
            cache.get(DirectorySyncService.dropdownCacheKey(student.gymId))
                ?.let(DirectoryParser::parseDropdownJson)
                .orEmpty()
        }
        return saved
            .filter { DirectoryParser.isValidPrefixedId(it.id) }
            .filter { !DirectoryParser.looksLikeNavChrome(it.name) }
            .filter { !DirectoryParser.looksLikeIdColumnLabel(it.name) }
            .distinctBy { it.id }
    }

    // --- Items ------------------------------------------------------------------------------

    private fun pages(): List<SearchItem> = AppPage.entries.mapIndexed { index, page ->
        SearchItem(
            section = SearchSection.PAGES,
            title = page.names.first(),
            keywords = page.names.drop(1),
            target = SearchTarget.Page(page),
            order = index,
        )
    }

    /** Subjects on Karakterer land on Karakterer, after the pages themselves. */
    private fun gradeSubjects(report: GradesReport?): List<SearchItem> =
        report?.grades.orEmpty()
            .filter { it.subject.isNotBlank() }
            .distinctBy { it.subject }
            .mapIndexed { index, row ->
                SearchItem(
                    section = SearchSection.PAGES,
                    title = row.subject,
                    keywords = listOf(row.team),
                    target = SearchTarget.GradeSubject(row.subject),
                    order = AppPage.entries.size + index,
                )
            }

    private fun assignmentItems(items: List<AssignmentItem>): List<SearchItem> {
        val now = today().atStartOfDay()
        // Coming deadlines first (nearest on top), then the ones already past (newest first).
        val ordered = items.sortedWith(
            compareBy<AssignmentItem> { it.deadline == null || it.deadline.isBefore(now) }
                .thenComparator { a, b ->
                    val past = a.deadline == null || a.deadline.isBefore(now)
                    val cmp = compareValues(a.deadline, b.deadline)
                    if (past) -cmp else cmp
                },
        )
        return ordered.mapIndexed { index, a ->
            SearchItem(
                section = SearchSection.ASSIGNMENTS,
                title = a.title,
                subtitle = a.team.takeIf { it.isNotBlank() },
                keywords = listOf(a.team),
                at = a.deadline,
                target = SearchTarget.Assignment(a.id),
                order = index,
            )
        }
    }

    private fun homeworkItems(items: List<HomeworkItem>): List<SearchItem> {
        val day = today()
        val ordered = items.sortedWith(
            compareBy<HomeworkItem> { it.date == null || it.date.isBefore(day) }
                .thenComparator { a, b ->
                    val past = a.date == null || a.date.isBefore(day)
                    val cmp = compareValues(a.date, b.date)
                    if (past) -cmp else cmp
                },
        )
        return ordered.mapIndexed { index, h ->
            val title = h.team.ifBlank { h.activityTitle }.ifBlank { h.note }
            val note = h.note.ifBlank { h.tasks.firstOrNull()?.text.orEmpty() }
            SearchItem(
                section = SearchSection.HOMEWORK,
                title = title,
                subtitle = note.takeIf { it.isNotBlank() && it != title },
                keywords = listOfNotNull(h.activityTitle, h.note, h.teacher) + h.tasks.map { it.text },
                at = h.date?.atStartOfDay(),
                target = SearchTarget.Homework(h.id),
                order = index,
            )
        }
    }

    private fun messageItems(threads: List<MessageThread>): List<SearchItem> =
        threads.mapIndexed { index, t ->
            SearchItem(
                section = SearchSection.MESSAGES,
                title = t.topic,
                subtitle = t.sender.takeIf { it.isNotBlank() },
                keywords = listOf(t.sender),
                at = t.dateChanged,
                target = SearchTarget.Message(t),
                order = index,
            )
        }

    private fun directoryItems(entities: List<DirectoryEntity>): List<SearchItem> =
        entities
            // People first, then classes and holds, then rooms and the rest.
            .sortedWith(compareBy({ it.kind.ordinal }, { it.name }))
            .mapIndexed { index, e ->
                SearchItem(
                    section = SearchSection.PEOPLE,
                    title = e.name,
                    subtitle = e.subtitle,
                    keywords = listOfNotNull(e.subtitle),
                    target = SearchTarget.Directory(e),
                    order = index,
                )
            }

    /** One unreadable saved page must not take the whole search down. */
    private inline fun safely(source: String, block: () -> List<SearchItem>): List<SearchItem> =
        try {
            block()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Timber.w(e, "search source %s unreadable", source)
            emptyList()
        }

    companion object {
        // The repositories' own cache keys (AssignmentRepository, HomeworkRepository, GradeRepository).
        internal fun assignmentsKey(student: Student) = "assignments_${student.studentId}"
        internal fun homeworkKey(student: Student) = "homework_${student.studentId}"
        internal fun gradesKey(student: Student) = "grades_${student.studentId}"
    }
}
