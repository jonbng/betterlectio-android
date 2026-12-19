package dk.betterlectio.android.feature.forside

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Demo forside for the Skema 'I dag' header (App Review, screenshots, offline demo).
 * Hand-written; no real school or person. Hand-ins, homework and absence in demo mode
 * come from the existing demo repositories, so only the announcements live here.
 */
object DemoForside {

    private val danish: Locale = Locale.forLanguageTag("da-DK")
    private val headingFormat = DateTimeFormatter.ofPattern("EEEE 'den' dd.MM.yy", danish)

    fun page(today: LocalDate = LocalDate.now()): ForsidePage {
        val heading = today.format(headingFormat).replaceFirstChar { it.titlecase(danish) }
        return ForsidePage(
            announcements = listOf(
                ForsideAnnouncement(
                    id = "demo-1",
                    text = "Fællessamling i hallen kl. 11.30 – alle klasser møder op",
                    priority = 2,
                    dateLabel = heading,
                ),
                ForsideAnnouncement(
                    id = "demo-2",
                    text = "Kantinen lukker kl. 13 i dag",
                    priority = 3,
                    dateLabel = heading,
                ),
                ForsideAnnouncement(
                    id = "demo-3",
                    text = "Studievejledningen har drop-in tirsdag og torsdag kl. 12.05–12.35 i lokale 112.\n" +
                        "Har du brug for en længere snak, så skriv til din studievejleder i Lectio, " +
                        "så finder I en tid.",
                    priority = 3,
                ),
                ForsideAnnouncement(
                    id = "demo-4",
                    text = "IT-hjælp: mandag og onsdag i det store frikvarter ved biblioteket",
                    priority = 3,
                ),
                ForsideAnnouncement(
                    id = "demo-5",
                    text = "Husk at aflevere bøger, du ikke bruger mere, på biblioteket inden juleferien",
                    priority = 3,
                ),
            ),
            absence = AbsenceIslandState.Absent,
        )
    }
}
