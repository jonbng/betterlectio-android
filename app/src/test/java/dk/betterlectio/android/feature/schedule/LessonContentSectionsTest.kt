package dk.betterlectio.android.feature.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Feedback dcd0b3cb (Lektier and lesson content swapped) and b853249d (part of the
 * book-icon homework missing). Synthetic markup shaped like aktivitetforside2.aspx.
 */
class LessonContentSectionsTest {

    private fun page(inner: String) = """
        <div id="homeworkContentContainer">
          <div id="s_m_Content_Content_tocAndToolbar_inlineHomeworkDiv">$inner</div>
        </div>
    """.trimIndent()

    private fun section(name: String) = """<div><h1 class="ls-paper-section-heading">$name</h1></div>"""

    private fun item(id: String, title: String, body: String = "") = """
        <div id="$id">
          <article class="lc-display-fragment ls-acr-display">
            <h2 id="ctrl_${id}_titleHeader" style="background-image:url(/lectio/img/doc-homework.auto);">$title</h2>
            $body
          </article>
        </div>
    """.trimIndent()

    @Test
    fun section_heading_wins_over_the_doc_icon() {
        val html = page(
            section("Lektier") +
                item("ACH1", "Grundbog: side 10-20") +
                section("Øvrigt indhold") +
                item("ACH2", "Plan for timen", "<p>Vi gennemgår kapitel 2.</p>"),
        )
        val detail = LessonDetailParser.parse(html, "1", "T")
        val homework = detail.contentBlocks.filter { it.isHomework }.map { it.text }
        val other = detail.contentBlocks.filter { !it.isHomework }.map { it.text }

        assertEquals(listOf("Grundbog: side 10-20"), homework)
        assertEquals(listOf("Plan for timen", "Vi gennemgår kapitel 2."), other)
        assertEquals("Grundbog: side 10-20", detail.homework)
    }

    @Test
    fun icon_still_decides_without_any_section_heading() {
        val html = page(
            """
            <div id="ACH9"><article class="lc-display-fragment">
              <h2 id="x_titleHeader" style="background-image:url(/lectio/img/doc-not-homework.auto)">Info</h2>
              <p>Bare til orientering.</p>
            </article></div>
            """.trimIndent(),
        )
        val detail = LessonDetailParser.parse(html, "1", "T")
        assertTrue(detail.contentBlocks.isNotEmpty())
        assertTrue(detail.contentBlocks.none { it.isHomework })
    }

    @Test
    fun homework_title_and_note_are_kept_once_each() {
        // Real shape: title header with the book icon + a note blockquote holding a <p>.
        val html = page(
            section("Lektier") +
                item("ACH1", "Fysiologibogen: side 212-219", """<blockquote data-lc-role="note"><p>Bare læs til "Enzymer"</p></blockquote>"""),
        )
        val detail = LessonDetailParser.parse(html, "1", "T")
        assertEquals(
            listOf("heading" to "Fysiologibogen: side 212-219", "note" to "Bare læs til \"Enzymer\""),
            detail.contentBlocks.map { it.kind to it.text },
        )
        assertTrue(detail.homework.orEmpty().contains("Fysiologibogen: side 212-219"))
        assertTrue(detail.homework.orEmpty().contains("Enzymer"))
    }

    @Test
    fun text_outside_paragraphs_is_not_dropped_and_order_is_kept() {
        val body = """
            <div>Læs <b>kapitel 3</b> i bogen</div>
            Lav opgave 1-4<br>
            <h3>Til næste gang</h3>
            <ul><li>Medbring lommeregner</li></ul>
            <p><a href="/lectio/94/lc/doc/ark.pdf" data-lc-display-linktype="file">ark.pdf</a></p>
        """.trimIndent()
        val detail = LessonDetailParser.parse(page(section("Lektier") + item("ACH1", "Matematik", body)), "1", "T")
        assertEquals(
            listOf(
                "heading" to "Matematik",
                "paragraph" to "Læs kapitel 3 i bogen",
                "paragraph" to "Lav opgave 1-4",
                "heading" to "Til næste gang",
                "paragraph" to "Medbring lommeregner",
            ),
            detail.contentBlocks.map { it.kind to it.text },
        )
        assertTrue(detail.contentBlocks.all { it.isHomework })
        // The link-only paragraph is a resource, not duplicated as text.
        assertEquals(listOf("ark.pdf"), detail.resources.map { it.title })
        assertFalse(detail.contentBlocks.any { it.text == "ark.pdf" })
    }

    @Test
    fun presentation_section_is_other_content() {
        val html = page(section("Præsentation") + item("ACH1", "Slides"))
        val detail = LessonDetailParser.parse(html, "1", "T")
        assertTrue(detail.contentBlocks.none { it.isHomework })
    }
}
