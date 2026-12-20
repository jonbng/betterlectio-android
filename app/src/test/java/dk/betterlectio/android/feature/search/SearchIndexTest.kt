package dk.betterlectio.android.feature.search

import dk.betterlectio.android.feature.directory.DirectoryEntity
import dk.betterlectio.android.feature.directory.DirectoryEntityKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchIndexTest {
    private fun person(name: String, subtitle: String? = null, order: Int = 0) = SearchItem(
        section = SearchSection.PEOPLE,
        title = name,
        subtitle = subtitle,
        keywords = listOfNotNull(subtitle),
        target = SearchTarget.Directory(DirectoryEntity("S$name", name, DirectoryEntityKind.STUDENT, subtitle)),
        order = order,
    )

    private fun assignment(title: String, team: String = "", order: Int = 0) = SearchItem(
        section = SearchSection.ASSIGNMENTS,
        title = title,
        keywords = listOf(team),
        target = SearchTarget.Assignment(title),
        order = order,
    )

    private fun titles(index: SearchIndex, query: String): List<String> =
        index.search(query).sections.flatMap { s -> s.hits.map { it.title } }

    // --- æ, ø, å and accents --------------------------------------------------------------

    @Test
    fun `case and accents fold but æ ø å stay their own letters`() {
        val index = SearchIndex.build(
            listOf(person("Århus Katedralskole"), person("Søren Ødegaard"), person("José Müller"), person("Arne Olsen")),
        )
        assertEquals(listOf("Århus Katedralskole"), titles(index, "år"))
        assertEquals(listOf("Århus Katedralskole"), titles(index, "ÅR"))
        // a is not å, o is not ø.
        assertEquals(listOf("Arne Olsen"), titles(index, "ar"))
        assertEquals(listOf("Arne Olsen"), titles(index, "ol"))
        assertEquals(listOf("Søren Ødegaard"), titles(index, "øde"))
        assertEquals(emptyList<String>(), titles(index, "soren"))
        // Accents other than æøå fold away.
        assertEquals(listOf("José Müller"), titles(index, "jose"))
        assertEquals(listOf("José Müller"), titles(index, "MULLER"))
        assertEquals(listOf("José Müller"), titles(index, "josé"))
    }

    @Test
    fun `danish ascii spellings find the letters and back`() {
        val index = SearchIndex.build(
            listOf(assignment("Fravær og årsager"), assignment("Aabenraa ekskursion"), assignment("Michael Jensen")),
        )
        assertEquals(listOf("Fravær og årsager"), titles(index, "fravaer"))
        assertEquals(listOf("Fravær og årsager"), titles(index, "aarsag"))
        assertEquals(listOf("Aabenraa ekskursion"), titles(index, "åbenrå"))
        // Halfway through a digraph still matches as typed.
        assertEquals(listOf("Michael Jensen"), titles(index, "micha"))
        assertEquals(listOf("Michael Jensen"), titles(index, "michæl"))
    }

    @Test
    fun `decomposed input matches composed text`() {
        val index = SearchIndex.build(listOf(person("Åse Ødum")))
        // "A" + combining ring above, as some keyboards send it.
        assertEquals(listOf("Åse Ødum"), titles(index, "Åse"))
    }

    // --- Prefix vs word -------------------------------------------------------------------

    @Test
    fun `matches word prefixes, never the middle of a word`() {
        val index = SearchIndex.build(listOf(assignment("Matematik A rapport"), assignment("Grammatik")))
        assertEquals(listOf("Matematik A rapport"), titles(index, "mat"))
        assertEquals(listOf("Matematik A rapport"), titles(index, "rap"))
        assertEquals(listOf("Matematik A rapport"), titles(index, "mat rap"))
        assertEquals(listOf("Matematik A rapport"), titles(index, "rap mat"))
        // "matik" sits inside both words: no hit.
        assertEquals(emptyList<String>(), titles(index, "matik"))
        // Every typed word must match.
        assertEquals(emptyList<String>(), titles(index, "mat fysik"))
    }

    @Test
    fun `keywords match after the title`() {
        val index = SearchIndex.build(
            listOf(assignment("Rapport", team = "Fy B", order = 0), assignment("Fysik noter", team = "Ma A", order = 1)),
        )
        // Title hit ranks above a hit only in the hold, though its order is later.
        assertEquals(listOf("Fysik noter", "Rapport"), titles(index, "fy"))
        assertEquals(listOf("Rapport"), titles(index, "rapport fy"))
    }

    // --- Ranking --------------------------------------------------------------------------

    @Test
    fun `ranks by section, then quality, then source order`() {
        val items = listOf(
            person("Anna Biologi", order = 0),
            assignment("Biologi rapport", order = 5),
            assignment("Rapport om biologi", order = 0),
            assignment("Biologi", order = 9),
            SearchItem(SearchSection.PAGES, "Biologi", SearchTarget.GradeSubject("Biologi")),
            SearchItem(SearchSection.MESSAGES, "Ekskursion", SearchTarget.Assignment("x"), keywords = listOf("Biologi lærer")),
        )
        val results = SearchIndex.build(items.shuffled(java.util.Random(7))).search("biologi")
        assertEquals(
            listOf(SearchSection.PAGES, SearchSection.ASSIGNMENTS, SearchSection.MESSAGES, SearchSection.PEOPLE),
            results.sections.map { it.section },
        )
        // Exact, then title prefix, then a later title word (order breaks no tie across quality).
        assertEquals(
            listOf("Biologi", "Biologi rapport", "Rapport om biologi"),
            results.sections.first { it.section == SearchSection.ASSIGNMENTS }.hits.map { it.title },
        )
    }

    @Test
    fun `same quality keeps the source order`() {
        val index = SearchIndex.build(
            listOf(person("Mads Berg", order = 2), person("Mads Andersen", order = 0), person("Mads Clausen", order = 1)),
        )
        assertEquals(listOf("Mads Andersen", "Mads Clausen", "Mads Berg"), titles(index, "mads"))
    }

    @Test
    fun `caps each section and reports the total`() {
        val index = SearchIndex.build((0 until 40).map { person("Elev $it", order = it) })
        val section = index.search("elev", perSection = 10).sections.single()
        assertEquals(10, section.hits.size)
        assertEquals(40, section.total)
        assertEquals("Elev 0", section.hits.first().title)
    }

    // --- Empty ----------------------------------------------------------------------------

    @Test
    fun `empty source and blank query give nothing`() {
        assertTrue(SearchIndex.build(emptyList()).search("mat").isEmpty)
        assertEquals(0, SearchIndex.EMPTY.size)
        val index = SearchIndex.build(listOf(person("Mads")))
        assertTrue(index.search("").isEmpty)
        assertTrue(index.search("   ").isEmpty)
        assertTrue(index.search("—").isEmpty)
        assertEquals("   ", index.search("   ").query)
    }

    @Test
    fun `items without searchable words are left out`() {
        val index = SearchIndex.build(listOf(person(""), person("  –  "), person("Mads")))
        assertEquals(1, index.size)
        assertEquals(mapOf(SearchSection.PEOPLE to 1), index.counts)
    }
}
