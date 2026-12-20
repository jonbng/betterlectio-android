package dk.betterlectio.android.feature.search

import dk.betterlectio.android.core.lectio.LectioClient
import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.core.result.StaleRepoHarness
import dk.betterlectio.android.feature.demo.DemoData
import dk.betterlectio.android.feature.directory.DirectoryEntity
import dk.betterlectio.android.feature.directory.DirectoryEntityKind
import dk.betterlectio.android.feature.directory.DirectorySyncService
import dk.betterlectio.android.feature.messages.MessageFolder
import dk.betterlectio.android.feature.messages.MessageRepository
import dk.betterlectio.android.feature.messages.MessageThread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Søg reads the phone, never Lectio: a seeded cache in, items out, and a [LectioClient] that
 * throws on any call stays untouched.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchSourcesTest {
    private lateinit var h: StaleRepoHarness
    private val roomThreads = mutableMapOf<String, List<MessageThread>>()
    private var roomDirectory = listOf<DirectoryEntity>()
    private val roomReads = mutableListOf<String>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        h = StaleRepoHarness()
        // Any request at all fails the test (FakeClient errors on every call by default).
        h.client.respond = { path -> throw AssertionError("Søg contacted Lectio: $path") }
    }

    @After
    fun tearDown() {
        h.cleanup()
        Dispatchers.resetMain()
    }

    private fun sources(student: () -> Student? = { h.session.currentStudent }) = SearchSources(
        cache = h.cache,
        currentStudent = student,
        savedThreads = { studentId, folderId ->
            roomReads += "$studentId/$folderId"
            roomThreads[folderId].orEmpty()
        },
        savedDirectory = { roomDirectory },
        today = { LocalDate.of(2026, 3, 9) },
    )

    private fun fixture(name: String) = javaClass.classLoader!!
        .getResourceAsStream("lectio/fixtures/$name")!!
        .bufferedReader().readText()

    private fun thread(id: String, topic: String, sender: String, folder: String, day: Int) = MessageThread(
        id = id,
        topic = topic,
        sender = sender,
        dateChanged = LocalDateTime.of(2026, 3, day, 10, 0),
        folderId = folder,
    )

    private fun List<SearchItem>.inSection(section: SearchSection) = filter { it.section == section }

    @Test
    fun `reads saved pages through the repositories' keys and parsers`() = runTest {
        h.seed("assignments_s1", fixture("assignments_list.html"))
        h.seed("homework_s1", fixture("homework_list.html"))
        h.seed("grades_s1", fixture("grades_table.html"))
        roomThreads[MessageFolder.NEWEST.id] = listOf(
            thread("1", "Ekskursion til Aarhus", "Lise Lærer", MessageFolder.NEWEST.id, 2),
            thread("2", "Fravær i uge 10", "Kontoret", MessageFolder.NEWEST.id, 5),
        )
        // The same thread in Ulæst is shown once.
        roomThreads[MessageFolder.UNREAD.id] = listOf(thread("2", "Fravær i uge 10", "Kontoret", MessageFolder.UNREAD.id, 5))
        roomDirectory = listOf(
            DirectoryEntity("S100", "Anna Andersen", DirectoryEntityKind.STUDENT, "3x"),
            DirectoryEntity("T200", "Jens Jensen", DirectoryEntityKind.TEACHER, "JJ"),
            DirectoryEntity("HE300", "3x Ma A", DirectoryEntityKind.HOLD),
            // Legacy scrape junk is filtered like the catalog does.
            DirectoryEntity("item-7", "Hjælp", DirectoryEntityKind.OTHER),
        )

        val items = sources().load()

        val assignment = items.inSection(SearchSection.ASSIGNMENTS).single()
        assertEquals("Rapport", assignment.title)
        assertEquals(SearchTarget.Assignment("555"), assignment.target)
        assertEquals("Fy B", assignment.subtitle)

        val homework = items.inSection(SearchSection.HOMEWORK).single()
        assertEquals("Ma A", homework.title)
        assertEquals("Læs kapitel 4", homework.subtitle)
        assertEquals(SearchTarget.Homework("999"), homework.target)

        val messages = items.inSection(SearchSection.MESSAGES)
        assertEquals(listOf("Fravær i uge 10", "Ekskursion til Aarhus"), messages.map { it.title })

        val people = items.inSection(SearchSection.PEOPLE).map { it.title }
        assertEquals(listOf("Anna Andersen", "Jens Jensen", "3x Ma A"), people)

        val pages = items.inSection(SearchSection.PAGES)
        assertTrue(pages.any { it.target == SearchTarget.Page(AppPage.ABSENCE) })
        assertTrue("grade subjects come from the saved Karakterer page", pages.any { it.target is SearchTarget.GradeSubject })

        // Searchable end to end.
        val index = SearchIndex.build(items)
        assertEquals("Rapport", index.search("rap").sections.single().hits.single().title)
        assertTrue(index.search("aarhus").sections.any { it.section == SearchSection.MESSAGES })
        assertTrue(index.search("fravær").sections.map { it.section }.containsAll(listOf(SearchSection.PAGES, SearchSection.MESSAGES)))

        assertTrue("Lectio was asked: ${h.client.gets}", h.client.gets.isEmpty())
    }

    @Test
    fun `a saved list page wins over the offline table, a broken one falls back`() = runTest {
        h.seed(MessageRepository.listCacheKey("s1", MessageFolder.INBOX.id), "<html><body>fejl</body></html>")
        roomThreads[MessageFolder.INBOX.id] = listOf(thread("9", "Studietur", "Bo", MessageFolder.INBOX.id, 1))

        val items = sources().load()

        assertEquals(listOf("Studietur"), items.inSection(SearchSection.MESSAGES).map { it.title })
        assertTrue("Alle slettede is not searched", roomReads.none { it.endsWith("/${MessageFolder.DELETED.id}") })
        assertTrue(h.client.gets.isEmpty())
    }

    @Test
    fun `empty directory table falls back to the saved catalog json`() = runTest {
        h.seed(
            DirectorySyncService.dropdownCacheKey(94),
            """{"key":"x","items":[["Anna Andersen (3x 12)","S100","","11"," fs",null,true],["201 - Bygning A","RO400","","11"," fr",null,true]]}""",
        )

        val people = sources().load().inSection(SearchSection.PEOPLE)

        assertEquals(setOf("S100", "RO400"), people.map { (it.target as SearchTarget.Directory).entity.id }.toSet())
        assertTrue(h.client.gets.isEmpty())
    }

    @Test
    fun `nothing saved gives only the app's pages`() = runTest {
        val items = sources().load()
        assertEquals(AppPage.entries.size, items.size)
        assertTrue(items.all { it.section == SearchSection.PAGES })
        assertTrue(h.client.gets.isEmpty())
    }

    @Test
    fun `an unreadable saved page is skipped, not fatal`() = runTest {
        h.seed("assignments_s1", fixture("assignments_list.html"))
        val broken = SearchSources(
            cache = h.cache,
            currentStudent = { h.session.currentStudent },
            savedThreads = { _, _ -> throw IllegalStateException("db closed") },
            savedDirectory = { throw IllegalStateException("db closed") },
        )
        val items = broken.load()
        assertEquals(1, items.inSection(SearchSection.ASSIGNMENTS).size)
        assertTrue(items.inSection(SearchSection.MESSAGES).isEmpty())
    }

    @Test
    fun `signed out searches only pages`() = runTest {
        h.seed("assignments_s1", fixture("assignments_list.html"))
        val items = sources(student = { null }).load()
        assertTrue(items.all { it.section == SearchSection.PAGES })
    }

    @Test
    fun `demo student searches the demo data`() = runTest {
        val items = sources(student = { Student.Demo }).load()
        assertEquals(DemoData.assignments.size, items.inSection(SearchSection.ASSIGNMENTS).size)
        assertEquals(DemoData.homework.size, items.inSection(SearchSection.HOMEWORK).size)
        assertEquals(DemoData.messages.size, items.inSection(SearchSection.MESSAGES).size)
        assertFalse(items.inSection(SearchSection.PEOPLE).isEmpty())
        assertTrue(roomReads.isEmpty())
        assertTrue(h.client.gets.isEmpty())
    }

    @Test
    fun `search sources cannot reach Lectio`() {
        // No constructor takes a client or a repository (which could fetch on a cache miss).
        val types = SearchSources::class.java.declaredConstructors.flatMap { it.parameterTypes.toList() }
        assertTrue(types.isNotEmpty())
        types.forEach { type ->
            assertFalse("SearchSources takes $type", LectioClient::class.java.isAssignableFrom(type))
            assertFalse("SearchSources takes ${type.simpleName}", type.simpleName.endsWith("Repository"))
            assertFalse("SearchSources takes ${type.simpleName}", type.simpleName.endsWith("SyncService"))
        }
    }
}
