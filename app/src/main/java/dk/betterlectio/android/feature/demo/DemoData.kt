package dk.betterlectio.android.feature.demo

import dk.betterlectio.android.core.model.School
import dk.betterlectio.android.core.util.LectioDateUtils
import dk.betterlectio.android.feature.absence.AbsenceOverview
import dk.betterlectio.android.feature.absence.AbsenceRegistration
import dk.betterlectio.android.feature.absence.AbsenceTeamRow
import dk.betterlectio.android.feature.assignments.AssignmentItem
import dk.betterlectio.android.feature.directory.DirectoryEntity
import dk.betterlectio.android.feature.directory.DirectoryEntityKind
import dk.betterlectio.android.feature.grades.GradeCellValue
import dk.betterlectio.android.feature.grades.GradeColumn
import dk.betterlectio.android.feature.grades.GradeNoteEntry
import dk.betterlectio.android.feature.grades.GradeRow
import dk.betterlectio.android.feature.grades.GradesReport
import dk.betterlectio.android.feature.homework.HomeworkItem
import dk.betterlectio.android.feature.messages.MessageAttachment
import dk.betterlectio.android.feature.messages.MessageFolder
import dk.betterlectio.android.feature.messages.MessageThread
import dk.betterlectio.android.feature.messages.MessageThreadDetail
import dk.betterlectio.android.feature.messages.ThreadEntry
import dk.betterlectio.android.feature.plans.StudyPlan
import dk.betterlectio.android.feature.schedule.EventStatus
import dk.betterlectio.android.feature.schedule.LessonContentBlock
import dk.betterlectio.android.feature.schedule.LessonDetail
import dk.betterlectio.android.feature.schedule.LessonParticipant
import dk.betterlectio.android.feature.schedule.LessonResource
import dk.betterlectio.android.feature.schedule.ScheduleDay
import dk.betterlectio.android.feature.schedule.ScheduleEvent
import dk.betterlectio.android.feature.schedule.ScheduleWeek
import dk.betterlectio.android.feature.teams.ModuleStat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

object DemoData {
    /**
     * Demo schools. Every entry is flagged [School.isDemo] with a non-positive id, so it
     * opens the sandbox and can never start a real MitID login. Never put real Lectio
     * school ids here, and never show this as a stand-in for the real school list.
     */
    val schools: List<School> = listOf(School.Demo)

    // A full, realistic gymnasium week (4 modules a day) so the demo looks like a
    // real school week for App Review and marketing screenshots.
    private data class DemoLesson(
        val module: Int,
        val title: String,
        val team: String,
        val teacher: String,
        val room: String,
        val status: EventStatus = EventStatus.NORMAL,
        val homework: String? = null,
    )

    private val moduleTimes = listOf(
        LocalTime.of(8, 10) to LocalTime.of(9, 50),
        LocalTime.of(10, 5) to LocalTime.of(11, 45),
        LocalTime.of(12, 25) to LocalTime.of(14, 5),
        LocalTime.of(14, 15) to LocalTime.of(15, 55),
    )

    private val demoWeek: List<List<DemoLesson>> = listOf(
        // Mandag
        listOf(
            DemoLesson(0, "Dansk A", "2c DA", "Astrid Madsen", "25", homework = "Læs «Ved vejen», kap. 1–3"),
            DemoLesson(1, "Matematik A", "2c Ma", "Peter Rasmussen", "25", homework = "Opgave 4.12–4.18"),
            DemoLesson(2, "Engelsk B", "2c En", "Sofie Overgaard", "23"),
        ),
        // Tirsdag
        listOf(
            DemoLesson(0, "Kemi B", "2c Ke", "Victor Jørgensen", "VC-Rømer", homework = "Forbered titrering"),
            DemoLesson(1, "Dansk A", "2c DA", "Astrid Madsen", "28", status = EventStatus.CHANGED),
            DemoLesson(2, "Historie A", "2c HI", "Line Hansen", "25", homework = "Læs s. 112–128"),
            DemoLesson(3, "Idræt C", "2c id", "Niels Christoffersen", "HAL"),
        ),
        // Onsdag
        listOf(
            DemoLesson(0, "Kemi B", "2c Ke", "Victor Jørgensen", "VC-Dam", status = EventStatus.CHANGED),
            DemoLesson(1, "Tysk B", "2c Ty", "Mikkel Christensen", "26", homework = "Gloser til lektion 6"),
            DemoLesson(2, "Engelsk B", "2c En", "Sofie Overgaard", "23", status = EventStatus.CANCELLED),
            DemoLesson(3, "Matematik A", "2c Ma", "Peter Rasmussen", "25"),
        ),
        // Torsdag
        listOf(
            DemoLesson(0, "Historie A", "2c HI", "Line Hansen", "25"),
            DemoLesson(1, "Dansk A", "2c DA", "Astrid Madsen", "25"),
            DemoLesson(2, "Mediefag C", "2c me", "Ella Christensen", "SH1"),
            DemoLesson(3, "Fysik B", "2c fy", "Karen Bach", "VC-Bohr", homework = "Rapport: frit fald"),
        ),
        // Fredag
        listOf(
            DemoLesson(0, "Mediefag C", "2c me", "Ella Christensen", "SH1"),
            DemoLesson(1, "Samfundsfag B", "2c sa", "Mathias Henriksen", "25"),
            DemoLesson(2, "Matematik A", "2c Ma", "Peter Rasmussen", "25"),
        ),
    )

    fun scheduleWeek(year: Int, week: Int): ScheduleWeek {
        val monday = LectioDateUtils.weekStart(year, week)
        val days = (0..4).map { offset ->
            val date = monday.plusDays(offset.toLong())
            val events = demoWeek[offset].map { l ->
                val (start, end) = moduleTimes[l.module]
                ScheduleEvent(
                    id = "demo-$year-$week-$offset-${l.module}",
                    title = l.title,
                    team = l.team,
                    holdId = "HE_DEMO_" + l.team.replace(" ", ""),
                    teacher = l.teacher,
                    room = l.room,
                    status = l.status,
                    start = LocalDateTime.of(date, start),
                    end = LocalDateTime.of(date, end),
                    date = date,
                    homework = l.homework,
                )
            }
            ScheduleDay(date, events)
        }
        return ScheduleWeek(year, week, days)
    }

    val messages = listOf(
        MessageThread(
            id = "m1",
            topic = "Velkommen til BetterLectio demo",
            sender = "System",
            dateChanged = LocalDateTime.now().minusHours(2),
            folderId = MessageFolder.UNREAD.id,
            unread = true,
        ),
        MessageThread(
            id = "m2",
            topic = "Aflevering i matematik udsat",
            sender = "Peter Rasmussen",
            dateChanged = LocalDateTime.now().minusDays(1),
            folderId = MessageFolder.INBOX.id,
            unread = false,
        ),
        MessageThread(
            id = "m3",
            topic = "Ekskursion til Christiansborg fredag",
            sender = "Line Hansen",
            dateChanged = LocalDateTime.now().minusDays(2),
            folderId = MessageFolder.UNREAD.id,
            unread = true,
        ),
        MessageThread(
            id = "m4",
            topic = "Ændret lokale i morgen: Dansk i 28",
            sender = "Astrid Madsen",
            dateChanged = LocalDateTime.now().minusDays(3),
            folderId = MessageFolder.INBOX.id,
            unread = false,
        ),
        MessageThread(
            id = "m5",
            topic = "Husk idrætstøj tirsdag",
            sender = "Niels Christoffersen",
            dateChanged = LocalDateTime.now().minusDays(4),
            folderId = MessageFolder.INBOX.id,
            unread = false,
        ),
        MessageThread(
            id = "m6",
            topic = "Studieretningsdag for 1.g",
            sender = "Studievejledningen",
            dateChanged = LocalDateTime.now().minusDays(6),
            folderId = MessageFolder.INBOX.id,
            unread = false,
        ),
        MessageThread(
            id = "m7",
            topic = "Gruppeinddeling til kemirapport",
            sender = "Victor Jørgensen",
            dateChanged = LocalDateTime.now().minusDays(8),
            folderId = MessageFolder.INBOX.id,
            unread = false,
        ),
        MessageThread(
            id = "m8",
            topic = "Fællessamling i hallen onsdag",
            sender = "Rektor",
            dateChanged = LocalDateTime.now().minusDays(10),
            folderId = MessageFolder.INBOX.id,
            unread = false,
        ),
    )

    fun messageDetail(id: String) = MessageThreadDetail(
        thread = messages.firstOrNull { it.id == id } ?: messages.first(),
        entries = listOf(
            ThreadEntry(
                id = "e1",
                topic = "Besked",
                contentHtml = "<p>Dette er en <b>demo-besked</b>. Log ind med MitID for rigtige data.</p>" +
                    "<p>Nedenfor er et indlejret billede (demo).</p>" +
                    "<img src=\"https://picsum.photos/seed/msg-demo/640/280\" alt=\"Demo figur\"/>" +
                    "<div class=\"message-attachements\"><a href=\"https://www.lectio.dk/demo.pdf\">Opgavesæt.pdf</a></div>",
                senderName = "System",
                sentAt = LocalDateTime.now().minusHours(2),
                attachments = listOf(
                    MessageAttachment("Opgavesæt.pdf", "https://www.lectio.dk/demo.pdf"),
                    MessageAttachment("diagram.png", "https://picsum.photos/seed/betterlectio/640/360"),
                ),
            ),
        ),
        receivers = listOf("Demo Elev", "Jens Jensen"),
    )

    val homework = listOf(
        HomeworkItem(
            id = "h1",
            note = "Læs kapitel 4 og løs opg. 1–5",
            activityTitle = "Matematik A",
            date = LocalDate.now().plusDays(1),
            team = "Ma A",
            href = "aktivitet/aktivitetforside.aspx?absid=demo-h1",
            detailHtml = null,
        ),
        HomeworkItem(
            id = "h2",
            note = "Analyser digtet side 42–45",
            activityTitle = "Dansk A",
            date = LocalDate.now().plusDays(2),
            team = "Da A",
            href = "aktivitet/aktivitetforside.aspx?absid=demo-h2",
        ),
    )

    fun homeworkDetailHtml(item: HomeworkItem): String =
        """
        <h2>${item.activityTitle}</h2>
        <p><b>Lektie:</b> ${item.note}</p>
        <p>Demo lektieindhold for hold ${item.team}. Gennemgå materialet inden timen.</p>
        <img src="https://picsum.photos/seed/hw-${item.id}/640/280" alt="Demo figur"/>
        <ul><li>Medbring bog</li><li>Noter fra sidste gang</li></ul>
        """.trimIndent()

    val assignments = listOf(
        AssignmentItem(
            id = "a1",
            title = "Rapport om bølger",
            team = "Fy B",
            week = LectioDateUtils.isoWeek(),
            deadline = LocalDateTime.now().plusDays(5).withHour(23).withMinute(59),
            status = "Afventer",
            studentTime = 5.0,
            awaits = "Elev",
            note = "",
        ),
        AssignmentItem(
            id = "a2",
            title = "Essay: modernisme",
            team = "Da A",
            week = LectioDateUtils.isoWeek() + 1,
            deadline = LocalDateTime.now().plusDays(12).withHour(12).withMinute(0),
            status = "Afleveret",
            studentTime = 8.0,
            awaits = "Lærer",
            note = "",
        ),
    )

    val gradesReport = GradesReport(
        columns = listOf(
            GradeColumn("1.standpunkt", "1.standpunkt"),
            GradeColumn("2.standpunkt", "2.standpunkt"),
            GradeColumn("intern prøve", "Intern prøve"),
            GradeColumn("årskarakter", "Årskarakter"),
            GradeColumn("eksamenskarakter", "Eksamens-/årsprøvekarakter"),
        ),
        grades = listOf(
            GradeRow(
                team = "Ma A",
                subject = "Matematik A, Skriftlig",
                teamId = "demo-ma",
                grades = mapOf(
                    "1.standpunkt" to GradeCellValue("10", weight = 2.0),
                    "2.standpunkt" to GradeCellValue("12", weight = 1.0),
                    "årskarakter" to GradeCellValue("10", weight = 1.0),
                ),
            ),
            GradeRow(
                team = "Ma A",
                subject = "Matematik A, Mundtlig",
                teamId = "demo-ma",
                grades = mapOf(
                    "1.standpunkt" to GradeCellValue("10", weight = 1.0),
                    "2.standpunkt" to GradeCellValue("10", weight = 1.0),
                ),
            ),
            GradeRow(
                team = "Da A",
                subject = "Dansk A, Skriftlig",
                teamId = "demo-da",
                grades = mapOf(
                    "1.standpunkt" to GradeCellValue("7", weight = 1.0),
                    "2.standpunkt" to GradeCellValue("10", weight = 1.0),
                ),
            ),
            GradeRow(
                team = "En A",
                subject = "Engelsk A, Mundtlig",
                teamId = "demo-en",
                grades = mapOf(
                    "1.standpunkt" to GradeCellValue("10", weight = 0.75),
                ),
            ),
            GradeRow(
                team = "Ap",
                subject = "Almen sprogforståelse, Skriftlig",
                teamId = "demo-ap",
                grades = mapOf(
                    "intern prøve" to GradeCellValue("12", weight = 0.25),
                ),
            ),
        ),
        notes = listOf(
            GradeNoteEntry(
                hold = "Ma A",
                gradeType = "1. standpunkt - skriftlig Matematik A",
                grade = "10",
                insertedAt = "22/2-2026 20:41 - AB",
                note = "God indsats til terminsprøve",
            ),
            GradeNoteEntry(
                hold = "Ma A",
                gradeType = "2. standpunkt - mundtlig Matematik A",
                grade = "12",
                insertedAt = "15/3-2026 12:00 - AB",
                note = "Mundtlig fremlæggelse: 10",
            ),
            GradeNoteEntry(
                hold = "Da A",
                gradeType = "1. standpunkt - skriftlig Dansk A",
                grade = "7",
                insertedAt = "22/2-2026 18:00 - MR",
                note = "Essay mangler kildehenvisninger",
            ),
        ),
        alerts = emptyList(),
    )

    val absence = AbsenceOverview(
        teams = listOf(
            AbsenceTeamRow(
                team = "1x MA",
                regularCurrentPercent = 0.02,
                regularFinalPercent = 0.03,
                assignmentCurrentPercent = 0.0,
                assignmentFinalPercent = 0.0,
            ),
            AbsenceTeamRow(
                team = "1x DA",
                regularCurrentPercent = 0.05,
                regularFinalPercent = 0.05,
                assignmentCurrentPercent = 0.0,
                assignmentFinalPercent = 0.0,
            ),
            AbsenceTeamRow(
                team = "1x FY",
                regularCurrentPercent = 0.12,
                regularFinalPercent = 0.10,
                assignmentCurrentPercent = 0.0,
                assignmentFinalPercent = 0.0,
            ),
        ),
        attendanceAbsencePercent = 0.045,
        writtenAbsencePercent = 0.02,
        registrations = listOf(
            AbsenceRegistration(
                id = "r-missing-1",
                date = LocalDate.now().minusDays(10),
                team = "1x MA",
                cause = "",
                status = "Fravær",
                week = "10",
                activityTitle = "1x MA • 1. modul",
                percent = 1.0,
                missingCause = true,
                teacher = "MH",
                room = "24",
                dateTimeLabel = "08:10 til 09:00",
                lessonTitle = "Demo lektion",
            ),
            AbsenceRegistration(
                id = "r-missing-2",
                date = LocalDate.now().minusDays(7),
                team = "1x DA",
                cause = "",
                status = "Fravær",
                week = "11",
                activityTitle = "1x DA • 2. modul",
                percent = 0.5,
                missingCause = true,
                teacher = "KA",
                room = "12",
                dateTimeLabel = "09:55 til 10:45",
                lessonTitle = "Demo lektion",
            ),
            AbsenceRegistration(
                id = "r1",
                date = LocalDate.now().minusDays(20),
                team = "1x FY",
                cause = "Sygdom",
                status = "Godskrevet",
                week = "8",
                activityTitle = "1x FY • 1. modul",
                percent = 1.0,
                note = "Feber",
                teacher = "MH",
                room = "24",
                dateTimeLabel = "08:10 til 09:00",
                lessonTitle = "Demo lektion",
                isApproved = true,
            ),
            AbsenceRegistration(
                id = "r2",
                date = LocalDate.now().minusDays(15),
                team = "1x EN",
                cause = "Private forhold",
                status = "Fravær",
                week = "9",
                activityTitle = "1x EN • 3. modul",
                percent = 0.25,
                note = "Lægebesøg",
                teacher = "EN",
                room = "08",
                dateTimeLabel = "11:15 til 12:05",
                lessonTitle = "Demo lektion",
            ),
        ),
    )

    val directory = listOf(
        DirectoryEntity(
            "S1", "Demo Elev", DirectoryEntityKind.STUDENT, "3x",
            avatarUrl = "https://www.gravatar.com/avatar/11111111111111111111111111111111?d=identicon&s=128",
        ),
        DirectoryEntity(
            "T1", "Jens Jensen", DirectoryEntityKind.TEACHER, "Matematik",
            avatarUrl = "https://www.gravatar.com/avatar/22222222222222222222222222222222?d=identicon&s=128",
        ),
        DirectoryEntity("SC1", "3x", DirectoryEntityKind.CLASS, null),
        DirectoryEntity("RO1", "201", DirectoryEntityKind.ROOM, "Bygning A"),
        DirectoryEntity(
            "S2", "Anna Andersen", DirectoryEntityKind.STUDENT, "3x",
            avatarUrl = "https://www.gravatar.com/avatar/33333333333333333333333333333333?d=identicon&s=128",
        ),
    )

    val plans = listOf(
        StudyPlan("p1", "Matematik A – studieplan", "Ma A"),
        StudyPlan("p2", "Dansk A – studieplan", "Da A"),
    )

    val moduleStats = listOf(
        ModuleStat("demo-ma", "Ma A", 120.0, 8.0, 2.0, 0.0, 130.0, 128.0, "+2"),
        ModuleStat("demo-da", "Da A", 110.0, 12.0, 1.0, 0.0, 123.0, 126.0, "-3"),
        ModuleStat("demo-fy", "Fy B", 90.0, 6.0, 0.0, 0.0, 96.0, 96.0, "0"),
    )

    fun lessonDetail(event: ScheduleEvent) = LessonDetail(
        eventId = event.id,
        title = event.title,
        note = event.notes ?: "Demo-note: medbring lommeregner.",
        homework = event.homework ?: "Læs kap. 3",
        contentBlocks = listOf(
            LessonContentBlock("heading", "Læs kap. 3", isHomework = true),
            LessonContentBlock("paragraph", "Gennemgå opgaverne i bogen.", isHomework = true),
            LessonContentBlock("heading", "I timen", isHomework = false),
            LessonContentBlock("paragraph", "Gennemgang af opgaver og fælles opsamling.", isHomework = false),
            LessonContentBlock(
                kind = "image",
                text = "Tavle-figur",
                url = "https://picsum.photos/seed/lesson-${event.id}/640/300",
                isHomework = false,
            ),
            LessonContentBlock("note", "Husk bog.", isHomework = false),
        ),
        participants = listOf(
            LessonParticipant(
                id = "T1",
                name = "Jens Jensen",
                role = "Lærer",
                kind = DirectoryEntityKind.TEACHER,
            ),
            LessonParticipant(
                id = "S1",
                name = "Demo Elev",
                role = "Elev",
                kind = DirectoryEntityKind.STUDENT,
            ),
            LessonParticipant(
                id = "S2",
                name = "Anna Andersen",
                role = "Elev",
                kind = DirectoryEntityKind.STUDENT,
            ),
        ),
        resources = listOf(
            LessonResource("Opgavesæt (PDF)", "https://www.lectio.dk/", isFile = true),
            LessonResource("Geogebra", "https://www.geogebra.org/", isFile = false),
        ),
        holdId = "HE1",
    )

    val directoryMembers = mapOf(
        "SC1" to listOf(
            DirectoryEntity("S1", "Demo Elev", DirectoryEntityKind.STUDENT, "3x"),
            DirectoryEntity("S2", "Anna Andersen", DirectoryEntityKind.STUDENT, "3x"),
            DirectoryEntity("S3", "Bo Berg", DirectoryEntityKind.STUDENT, "3x"),
        ),
    )

}
