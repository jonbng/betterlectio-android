package dk.betterlectio.android.feature.homework

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Feedback dcd0b3cb: the lesson note showed under Lektier and the homework under Lektionens indhold. */
class HomeworkDetailSectionsTest {

    private val activityPage = """
        <div id="homeworkContentContainer">
          <textarea class="activity-note">I dag: gruppearbejde om celler</textarea>
          <div id="s_m_Content_Content_tocAndToolbar_inlineHomeworkDiv">
            <div><h1 class="ls-paper-section-heading">Lektier</h1></div>
            <div id="ACH1"><article class="lc-display-fragment">
              <h2 id="a_titleHeader" style="background-image:url(/lectio/img/doc-homework.auto)">Biologibogen: side 40-52</h2>
            </article></div>
            <div><h1 class="ls-paper-section-heading">Øvrigt indhold</h1></div>
            <div id="ACH2"><article class="lc-display-fragment">
              <h2 id="b_titleHeader">Opgaveark</h2><p>Udleveres i timen.</p>
            </article></div>
          </div>
        </div>
    """.trimIndent()

    private val item = HomeworkItem(
        id = "42",
        note = "I dag: gruppearbejde om celler",
        activityTitle = "Bi",
        date = null,
        tasks = listOf(HomeworkTask("42_0", "Biologibogen: side 40-52")),
    )

    @Test
    fun note_homework_and_other_content_land_in_their_own_sections() {
        val sections = HomeworkDetailSections.build(item.copy(detailHtml = activityPage))
        assertEquals("I dag: gruppearbejde om celler", sections.note)
        assertEquals(listOf("Biologibogen: side 40-52"), sections.homeworkBlocks.map { it.text })
        assertTrue(sections.homeworkTasks.isEmpty())
        assertEquals(listOf("Opgaveark", "Udleveres i timen."), sections.otherBlocks.map { it.text })
        assertNull(sections.rawHtml)
    }

    @Test
    fun before_the_lesson_page_loads_list_tasks_are_the_homework() {
        val sections = HomeworkDetailSections.build(item)
        assertEquals("I dag: gruppearbejde om celler", sections.note)
        assertEquals(listOf("Biologibogen: side 40-52"), sections.homeworkTasks.map { it.text })
        assertTrue(sections.otherBlocks.isEmpty())
    }

    @Test
    fun non_activity_html_is_rendered_raw() {
        val sections = HomeworkDetailSections.build(item.copy(detailHtml = "<p>Bare tekst</p>"))
        assertEquals("<p>Bare tekst</p>", sections.rawHtml)
        assertEquals(listOf("Biologibogen: side 40-52"), sections.homeworkTasks.map { it.text })
    }
}
