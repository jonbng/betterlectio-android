package dk.betterlectio.android.feature.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Synthetic tooltips only. Feedback a5f0019a / 1521dd70 / 8431b2f6. */
class LessonActivityTitleTest {
    private val date = LocalDate.of(2026, 3, 10)

    @Test
    fun teacherTitleWithColonIsKeptAsActivityTitle() {
        val tip = ScheduleParser.parseTooltip(
            """
            Forsøg: Titrering
            10/3-2026 08:15 til 09:45
            Hold: 2x KE
            Lærer: Lærer Lærersen (LL)
            Lokale: 12
            """.trimIndent(),
            date,
        )
        assertEquals("Forsøg: Titrering", tip.activityTitle)
        // Shared-row title rule is unchanged (digit hold wins).
        assertEquals("2x KE", tip.title)
    }

    @Test
    fun statusLineIsNotATitle() {
        val tip = ScheduleParser.parseTooltip(
            """
            Ændret!
            Kemi workshop
            10/3-2026 12:00 til 13:30
            Hold: 2x KE
            """.trimIndent(),
            date,
        )
        assertEquals("Kemi workshop", tip.activityTitle)
    }

    @Test
    fun noTitleLineMeansNoActivityTitle() {
        val tip = ScheduleParser.parseTooltip(
            """
            10/3-2026 08:15 til 09:15
            Hold: 1x MA
            Lektier:
            Opgave: side 12
            """.trimIndent(),
            date,
        )
        assertNull(tip.activityTitle)
    }

    @Test
    fun subtitleHidesDuplicatesOfTheHeading() {
        val event = ScheduleEvent(id = "1", title = "Matematik A", activityTitle = "Matematik A", team = "1x MA", date = date)
        assertNull(lessonActivitySubtitle(event, "Matematik"))
        val workshop = event.copy(activityTitle = "Kemi workshop")
        assertEquals("Kemi workshop", lessonActivitySubtitle(workshop, "Kemi"))
        assertNull(lessonActivitySubtitle(workshop.copy(activityTitle = "1x ma"), "Matematik"))
    }
}
