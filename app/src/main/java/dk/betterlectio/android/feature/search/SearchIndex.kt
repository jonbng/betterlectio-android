package dk.betterlectio.android.feature.search

import java.text.Normalizer
import java.util.Locale

/**
 * Text folding for Søg: case-insensitive, accents dropped (é → e, ü → u), while æ, ø and å stay
 * letters of their own. "a" never finds "Århus", "o" never finds "Ødegaard".
 *
 * The Danish ASCII spellings also count ([digraphs]: aa → å, ae → æ, oe → ø), compared form to
 * form, so "fravaer" finds "Fravær", "å" finds "Aabenraa" and "micha" still finds "Michael".
 * German/Swedish ä and ö count as æ and ø.
 */
object SearchText {
    fun fold(text: String): String {
        val composed = Normalizer.normalize(text, Normalizer.Form.NFC).lowercase(Locale.ROOT)
        val out = StringBuilder(composed.length)
        for (ch in composed) {
            when {
                ch.code < 0x80 || ch == 'æ' || ch == 'ø' || ch == 'å' -> out.append(ch)
                ch == 'ä' -> out.append('æ')
                ch == 'ö' -> out.append('ø')
                ch == 'ß' -> out.append("ss")
                else -> for (c in Normalizer.normalize(ch.toString(), Normalizer.Form.NFD)) {
                    if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) out.append(c)
                }
            }
        }
        return out.toString()
    }

    /** A folded word with the Danish ASCII spellings turned into their letters. */
    fun digraphs(folded: String): String =
        folded.replace("aa", "å").replace("ae", "æ").replace("oe", "ø")

    /** Folded words: runs of letters and digits. */
    fun words(text: String): List<String> =
        fold(text).split(NON_WORD).filter { it.isNotEmpty() }

    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
}

/**
 * In-memory index over everything Søg can show. Build it off the main thread ([build] folds
 * every title once); [search] is then cheap enough to run on each keystroke.
 *
 * Matching is by word prefix: every typed word must start a word of the item ("mat a" finds
 * "Matematik A"), never the middle of one. Ranking: section first ([SearchSection] order), then
 * how well it matched ([Quality]), then the source's own [SearchItem.order].
 */
class SearchIndex private constructor(
    private val entries: List<Entry>,
    val counts: Map<SearchSection, Int>,
) {
    /** How well an item matched; lower is better. */
    enum class Quality {
        /** The whole title is the query. */
        EXACT,

        /** The title starts with the query. */
        TITLE_PREFIX,

        /** Every word starts a word of the title. */
        TITLE_WORDS,

        /** Every word matched, some in the title and some in the details. */
        MIXED,

        /** Only the details matched (sender, hold, note …). */
        KEYWORDS,
    }

    /** A word list in both forms (as written, and with digraphs folded). */
    private class Words(val plain: List<String>) {
        val digraph: List<String> = plain.map(SearchText::digraphs)
        val joined: String = plain.joinToString(" ")
        val joinedDigraph: String = SearchText.digraphs(joined)

        fun hasPrefix(token: Token): Boolean =
            plain.any { it.startsWith(token.plain) } || digraph.any { it.startsWith(token.digraph) }

        fun startsWith(query: Words): Boolean =
            joined.startsWith(query.joined) || joinedDigraph.startsWith(query.joinedDigraph)

        fun sameAs(query: Words): Boolean =
            joined == query.joined || joinedDigraph == query.joinedDigraph
    }

    private class Token(val plain: String) {
        val digraph: String = SearchText.digraphs(plain)
    }

    private class Entry(
        val item: SearchItem,
        val title: Words,
        val keywords: Words,
    )

    val size: Int get() = entries.size

    fun search(query: String, perSection: Int = DEFAULT_PER_SECTION): SearchResults {
        val queryWords = Words(SearchText.words(query))
        if (queryWords.plain.isEmpty()) return SearchResults(query, emptyList())
        val tokens = queryWords.plain.map(::Token)
        val scored = entries.mapNotNull { e -> quality(e, tokens, queryWords)?.let { q -> e.item to q } }
        val sections = scored
            .groupBy { it.first.section }
            .toSortedMap()
            .map { (section, hits) ->
                val ranked = hits.sortedWith(
                    compareBy<Pair<SearchItem, Quality>> { it.second }
                        .thenBy { it.first.order },
                )
                SearchSectionResult(
                    section = section,
                    hits = ranked.take(perSection).map { it.first },
                    total = ranked.size,
                )
            }
        return SearchResults(query, sections)
    }

    private fun quality(e: Entry, tokens: List<Token>, query: Words): Quality? {
        var inTitle = 0
        var inKeywords = 0
        for (token in tokens) {
            when {
                e.title.hasPrefix(token) -> inTitle++
                e.keywords.hasPrefix(token) -> inKeywords++
                else -> return null
            }
        }
        return when {
            e.title.sameAs(query) -> Quality.EXACT
            e.title.startsWith(query) -> Quality.TITLE_PREFIX
            inKeywords == 0 -> Quality.TITLE_WORDS
            inTitle > 0 -> Quality.MIXED
            else -> Quality.KEYWORDS
        }
    }

    companion object {
        const val DEFAULT_PER_SECTION = 25

        val EMPTY = SearchIndex(emptyList(), emptyMap())

        fun build(items: List<SearchItem>): SearchIndex {
            val entries = items.mapNotNull { item ->
                val title = Words(SearchText.words(item.title))
                val keywords = Words(item.keywords.flatMap(SearchText::words))
                if (title.plain.isEmpty() && keywords.plain.isEmpty()) return@mapNotNull null
                Entry(item = item, title = title, keywords = keywords)
            }
            return SearchIndex(entries, entries.groupingBy { it.item.section }.eachCount())
        }
    }
}
