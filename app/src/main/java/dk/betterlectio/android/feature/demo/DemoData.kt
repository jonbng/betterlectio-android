package dk.betterlectio.android.feature.demo

import dk.betterlectio.android.core.model.School
import dk.betterlectio.android.core.util.LectioDateUtils
import dk.betterlectio.android.core.util.TimeProvider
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
import dk.betterlectio.android.feature.terms.SchoolTerm
import java.time.DayOfWeek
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
            dateChanged = TimeProvider.now().minusHours(2),
            folderId = MessageFolder.UNREAD.id,
            unread = true,
        ),
        MessageThread(
            id = "m2",
            topic = "Aflevering i matematik udsat",
            sender = "Peter Rasmussen",
            dateChanged = TimeProvider.now().minusDays(1),
            folderId = MessageFolder.INBOX.id,
            unread = false,
        ),
        MessageThread(
            id = "m3",
            topic = "Ekskursion til Christiansborg fredag",
            sender = "Line Hansen",
            dateChanged = TimeProvider.now().minusDays(2),
            folderId = MessageFolder.UNREAD.id,
            unread = true,
        ),
        MessageThread(
            id = "m4",
            topic = "Ændret lokale i morgen: Dansk i 28",
            sender = "Astrid Madsen",
            dateChanged = TimeProvider.now().minusDays(3),
            folderId = MessageFolder.INBOX.id,
            unread = false,
        ),
        MessageThread(
            id = "m5",
            topic = "Husk idrætstøj tirsdag",
            sender = "Niels Christoffersen",
            dateChanged = TimeProvider.now().minusDays(4),
            folderId = MessageFolder.INBOX.id,
            unread = false,
        ),
        MessageThread(
            id = "m6",
            topic = "Studieretningsdag for 1.g",
            sender = "Studievejledningen",
            dateChanged = TimeProvider.now().minusDays(6),
            folderId = MessageFolder.INBOX.id,
            unread = false,
        ),
        MessageThread(
            id = "m7",
            topic = "Gruppeinddeling til kemirapport",
            sender = "Victor Jørgensen",
            dateChanged = TimeProvider.now().minusDays(8),
            folderId = MessageFolder.INBOX.id,
            unread = false,
        ),
        MessageThread(
            id = "m8",
            topic = "Fællessamling i hallen onsdag",
            sender = "Rektor",
            dateChanged = TimeProvider.now().minusDays(10),
            folderId = MessageFolder.INBOX.id,
            unread = false,
        ),
    )

    /** Each demo thread's own first message (body, and files where the topic has them). */
    private data class DemoMessageBody(
        val html: String,
        val attachments: List<MessageAttachment> = emptyList(),
        val receivers: List<String> = listOf("Demo Elev"),
    )

    private val messageBodies: Map<String, DemoMessageBody> = mapOf(
        "m1" to DemoMessageBody(
            html = "<p>Hej og velkommen! Det her er <b>demoen</b> af BetterLectio, så alt er opdigtet.</p>" +
                "<p>Log ind med MitID for at se dine egne beskeder.</p>" +
                "<img src=\"https://picsum.photos/seed/msg-demo/640/280\" alt=\"Demo figur\"/>",
            attachments = listOf(
                MessageAttachment("diagram.png", "https://picsum.photos/seed/betterlectio/640/360"),
            ),
        ),
        "m2" to DemoMessageBody(
            html = "<p>Hej 2c</p><p>Afleveringen i matematik er rykket en uge, så I får mere tid " +
                "til opgave 4.12–4.18. Opgavesættet ligger her igen.</p><p>Mvh Peter</p>",
            attachments = listOf(MessageAttachment("Opgavesæt.pdf", "https://www.lectio.dk/demo.pdf")),
            receivers = listOf("2c Ma"),
        ),
        "m3" to DemoMessageBody(
            html = "<p>Hej alle</p><p>På fredag tager vi på ekskursion til Christiansborg. Vi mødes " +
                "ved hovedindgangen kl. 9.45. Husk sygesikringskort.</p><p>Line</p>",
            receivers = listOf("2c HI"),
        ),
        "m4" to DemoMessageBody(
            html = "<p>Dansk i morgen er flyttet til lokale 28. Ellers er alt som det plejer.</p><p>Astrid</p>",
            receivers = listOf("2c DA"),
        ),
        "m5" to DemoMessageBody(
            html = "<p>Vi skal være udenfor på tirsdag, så tag tøj med, der kan tåle lidt vejr.</p>",
            receivers = listOf("2c id"),
        ),
        "m6" to DemoMessageBody(
            html = "<p>Kære 1.g'ere</p><p>Torsdag er der studieretningsdag. Programmet kommer på " +
                "forsiden i løbet af ugen.</p><p>Venlig hilsen Studievejledningen</p>",
            receivers = listOf("Alle 1.g-elever"),
        ),
        "m7" to DemoMessageBody(
            html = "<p>Grupperne til kemirapporten er lavet. I finder dem i dokumentet her.</p>",
            attachments = listOf(MessageAttachment("Grupper kemi.pdf", "https://www.lectio.dk/demo-grupper.pdf")),
            receivers = listOf("2c Ke"),
        ),
        "m8" to DemoMessageBody(
            html = "<p>Onsdag kl. 11.30 er der fællessamling i hallen for hele skolen.</p><p>Rektor</p>",
            receivers = listOf("Alle elever"),
        ),
    )

    fun messageDetail(id: String): MessageThreadDetail {
        val thread = messages.firstOrNull { it.id == id } ?: messages.first()
        val body = messageBodies[thread.id] ?: messageBodies.getValue("m1")
        return MessageThreadDetail(
            thread = thread,
            entries = listOf(
                ThreadEntry(
                    id = "${thread.id}-e1",
                    topic = thread.topic,
                    contentHtml = body.html +
                        if (body.attachments.isEmpty()) "" else body.attachments.joinToString(
                            separator = "",
                            prefix = "<div class=\"message-attachements\">",
                            postfix = "</div>",
                        ) { "<a href=\"${it.url}\">${it.name}</a>" },
                    senderName = thread.sender,
                    sentAt = thread.dateChanged,
                    attachments = body.attachments,
                ),
            ),
            receivers = body.receivers,
        )
    }

    val homework = listOf(
        HomeworkItem(
            id = "h1",
            note = "Læs kapitel 4 og løs opg. 1–5",
            activityTitle = "Matematik A",
            date = TimeProvider.today().plusDays(1),
            team = "Ma A",
            href = "aktivitet/aktivitetforside.aspx?absid=demo-h1",
            detailHtml = null,
        ),
        HomeworkItem(
            id = "h2",
            note = "Analyser digtet side 42–45",
            activityTitle = "Dansk A",
            date = TimeProvider.today().plusDays(2),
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

    val assignments: List<AssignmentItem> get() = assignments(TimeProvider.now())

    /** Each hand-in's week is the ISO week of its own deadline, as in Lectio. */
    fun assignments(now: LocalDateTime): List<AssignmentItem> {
        val waves = now.plusDays(5).withHour(23).withMinute(59).withSecond(0).withNano(0)
        val essay = now.plusDays(12).withHour(12).withMinute(0).withSecond(0).withNano(0)
        return listOf(
        AssignmentItem(
            id = "a1",
            title = "Rapport om bølger",
            team = "Fy B",
            week = LectioDateUtils.isoWeek(waves.toLocalDate()),
            deadline = waves,
            status = "Afventer",
            studentTime = 5.0,
            awaits = "Elev",
            note = "",
        ),
        AssignmentItem(
            id = "a2",
            title = "Essay: modernisme",
            team = "Da A",
            week = LectioDateUtils.isoWeek(essay.toLocalDate()),
            deadline = essay,
            status = "Afleveret",
            studentTime = 8.0,
            awaits = "Lærer",
            note = "",
        ),
        )
    }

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

    val absence: AbsenceOverview get() = absence(TimeProvider.today())

    /**
     * Absence on real lessons of the demo week: each registration sits on a school day, on a
     * module that day has, with that lesson's team, teacher, room and times. So Skema, 'Brug
     * for dig' and Registreringer all show the same lesson, date and week.
     */
    fun absence(today: LocalDate): AbsenceOverview {
        fun registration(
            id: String,
            daysBack: Long,
            module: Int,
            percent: Double,
            cause: String = "",
            status: String = "Fravær",
            note: String = "",
            approved: Boolean = false,
        ): AbsenceRegistration {
            val date = schoolDayOnOrBefore(today.minusDays(daysBack))
            val lessons = demoWeek[date.dayOfWeek.value - 1]
            val lesson = lessons.firstOrNull { it.module == module } ?: lessons.last()
            val (start, end) = moduleTimes[lesson.module]
            return AbsenceRegistration(
                id = id,
                date = date,
                team = lesson.team,
                cause = cause,
                status = status,
                week = LectioDateUtils.isoWeek(date).toString(),
                activityTitle = "${lesson.team} • ${lesson.module + 1}. modul",
                percent = percent,
                note = note,
                missingCause = cause.isBlank(),
                teacher = initials(lesson.teacher),
                room = lesson.room,
                dateTimeLabel = "${date.dayOfMonth}/${date.monthValue}-${date.year} " +
                    "${clock(start)} til ${clock(end)}",
                lessonTitle = lesson.title,
                isApproved = approved,
            )
        }
        return AbsenceOverview(
            teams = listOf(
                AbsenceTeamRow(
                    team = "2c Ma",
                    regularCurrentPercent = 0.02,
                    regularFinalPercent = 0.03,
                    assignmentCurrentPercent = 0.0,
                    assignmentFinalPercent = 0.0,
                ),
                AbsenceTeamRow(
                    team = "2c DA",
                    regularCurrentPercent = 0.05,
                    regularFinalPercent = 0.05,
                    assignmentCurrentPercent = 0.0,
                    assignmentFinalPercent = 0.0,
                ),
                AbsenceTeamRow(
                    team = "2c Ke",
                    regularCurrentPercent = 0.12,
                    regularFinalPercent = 0.10,
                    assignmentCurrentPercent = 0.0,
                    assignmentFinalPercent = 0.0,
                ),
            ),
            attendanceAbsencePercent = 0.045,
            writtenAbsencePercent = 0.02,
            registrations = listOf(
                registration("r-missing-1", daysBack = 10, module = 0, percent = 1.0),
                registration("r-missing-2", daysBack = 7, module = 1, percent = 0.5),
                registration(
                    "r1", daysBack = 20, module = 0, percent = 1.0,
                    cause = "Sygdom", status = "Godskrevet", note = "Feber", approved = true,
                ),
                registration(
                    "r2", daysBack = 15, module = 2, percent = 0.25,
                    cause = "Private forhold", note = "Lægebesøg",
                ),
            ),
        )
    }

    /** [date] itself on a weekday, else the Friday before it. */
    internal fun schoolDayOnOrBefore(date: LocalDate): LocalDate = when (date.dayOfWeek) {
        DayOfWeek.SATURDAY -> date.minusDays(1)
        DayOfWeek.SUNDAY -> date.minusDays(2)
        else -> date
    }

    private fun clock(time: LocalTime): String = "%02d:%02d".format(java.util.Locale.ROOT, time.hour, time.minute)

    private fun initials(name: String): String =
        name.split(' ').filter { it.isNotBlank() }.joinToString("") { it.take(1).uppercase() }

    /** Lectio's year dropdown: the current school year (from 1 August) and the one before. */
    fun schoolTerms(today: LocalDate = TimeProvider.today()): List<SchoolTerm> {
        val startYear = if (today.monthValue >= 8) today.year else today.year - 1
        return (0..1).map { back ->
            val year = startYear - back
            SchoolTerm(
                id = year.toString(),
                name = String.format(java.util.Locale.ROOT, "%d/%02d", year, (year + 1) % 100),
                selected = back == 0,
            )
        }
    }

    /** Every teacher of the demo week, in order of first lesson. Ids `T1`, `T2`, … */
    private val demoTeachers: List<Pair<String, String>> by lazy {
        demoWeek.flatten().map { it.teacher }.distinct().mapIndexed { i, name -> "T${i + 1}" to name }
    }

    private fun teacherId(name: String): String =
        demoTeachers.firstOrNull { it.second == name }?.first ?: "T1"

    val directory: List<DirectoryEntity> get() = directoryStudentsAndPlaces.take(1) +
        demoTeachers.map { (id, name) ->
            DirectoryEntity(
                id, name, DirectoryEntityKind.TEACHER,
                demoWeek.flatten().first { it.teacher == name }.title,
                avatarUrl = "https://www.gravatar.com/avatar/${id.drop(1).padStart(2, '0').repeat(16)}?d=identicon&s=128",
            )
        } + directoryStudentsAndPlaces.drop(1)

    private val directoryStudentsAndPlaces = listOf(
        DirectoryEntity(
            "S1", "Demo Elev", DirectoryEntityKind.STUDENT, "3x",
            avatarUrl = "https://www.gravatar.com/avatar/11111111111111111111111111111111?d=identicon&s=128",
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
            // The lesson's own teacher, so the sheet and its participants agree.
            LessonParticipant(
                id = teacherId(event.teacher.orEmpty()),
                name = event.teacher?.takeIf { it.isNotBlank() } ?: demoTeachers.first().second,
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
