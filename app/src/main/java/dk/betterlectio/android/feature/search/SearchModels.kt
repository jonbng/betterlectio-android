package dk.betterlectio.android.feature.search

import androidx.annotation.StringRes
import dk.betterlectio.android.R
import dk.betterlectio.android.feature.directory.DirectoryEntity
import dk.betterlectio.android.feature.directory.DirectoryEntityKind
import dk.betterlectio.android.feature.messages.MessageThread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton

/** Result groups on Søg, in the order they are shown. */
enum class SearchSection {
    PAGES,
    ASSIGNMENTS,
    HOMEWORK,
    MESSAGES,
    PEOPLE,
}

/** A bottom-bar tab a search row can switch to. */
enum class SearchTab { SCHEDULE, MESSAGES, HOMEWORK, ASSIGNMENTS }

/**
 * The app's own pages, so "fravær" or "grades" finds Fravær. [names] are matched (Danish and
 * English, plus the words students actually type); [titleRes] is what the row shows.
 */
enum class AppPage(
    @param:StringRes val titleRes: Int,
    val names: List<String>,
    val tab: SearchTab? = null,
    val catalogKind: DirectoryEntityKind? = null,
) {
    SCHEDULE(R.string.tab_schedule, listOf("Skema", "Schedule", "Kalender", "Uge"), tab = SearchTab.SCHEDULE),
    MESSAGES(R.string.tab_messages, listOf("Beskeder", "Messages", "Indbakke", "Mail"), tab = SearchTab.MESSAGES),
    HOMEWORK(R.string.tab_homework, listOf("Lektier", "Homework"), tab = SearchTab.HOMEWORK),
    ASSIGNMENTS(
        R.string.tab_assignments,
        listOf("Opgaver", "Assignments", "Afleveringer", "Aflevering"),
        tab = SearchTab.ASSIGNMENTS,
    ),
    GRADES(R.string.more_grades, listOf("Karakterer", "Grades", "Gennemsnit", "Snit")),
    ABSENCE(R.string.more_absence, listOf("Fravær", "Absence", "Fraværsårsag", "Årsag")),
    QUESTIONNAIRES(R.string.more_questionnaires, listOf("Spørgeskemaer", "Questionnaires")),
    DOCUMENTS(R.string.more_documents, listOf("Dokumenter", "Documents", "Filer")),
    MODULE_STATS(R.string.more_module_stats, listOf("Modulregnskab", "Module stats", "Moduler")),
    TERM(R.string.more_term, listOf("Skift årgang", "Change year", "Termin", "Skoleår")),
    FREE_ROOMS(R.string.more_free_rooms, listOf("Ledige lokaler", "Free rooms")),
    STUDENT_CARD(R.string.more_studiekort, listOf("Studiekort", "Student ID", "Billede")),
    SETTINGS(R.string.more_settings, listOf("Indstillinger", "Settings")),
    SUBJECT_COLORS(R.string.settings_subject_colors, listOf("Fag", "Fagfarver", "Subjects", "Farver")),
    NOTIFICATION_HISTORY(
        R.string.settings_notif_history,
        listOf("Notifikationshistorik", "Notification history", "Notifikationer"),
    ),
    REFERRAL(R.string.more_referral, listOf("Inviter venner", "Invite friends")),
    STUDENTS(R.string.catalog_students, listOf("Elever", "Students"), catalogKind = DirectoryEntityKind.STUDENT),
    TEACHERS(R.string.catalog_teachers, listOf("Lærere", "Teachers"), catalogKind = DirectoryEntityKind.TEACHER),
    CLASSES(R.string.catalog_classes, listOf("Klasser", "Classes"), catalogKind = DirectoryEntityKind.CLASS),
    HOLDS(R.string.catalog_holds, listOf("Hold", "Teams"), catalogKind = DirectoryEntityKind.HOLD),
    ROOMS(R.string.catalog_rooms, listOf("Lokaler", "Rooms"), catalogKind = DirectoryEntityKind.ROOM),
    GROUPS(R.string.catalog_groups, listOf("Grupper", "Groups"), catalogKind = DirectoryEntityKind.GROUP),
}

/** Where a row goes when tapped. */
sealed interface SearchTarget {
    data class Page(val page: AppPage) : SearchTarget

    /** A subject on Karakterer (opens Karakterer). */
    data class GradeSubject(val subject: String) : SearchTarget

    data class Assignment(val id: String) : SearchTarget

    data class Homework(val id: String) : SearchTarget

    data class Message(val thread: MessageThread) : SearchTarget

    data class Directory(val entity: DirectoryEntity) : SearchTarget
}

/**
 * One searchable thing. [title] and [keywords] are matched; a hit in [title] ranks above a
 * hit only in [keywords]. [order] is the source's own order (newest message first, nearest
 * deadline first …) and breaks ties.
 */
data class SearchItem(
    val section: SearchSection,
    val title: String,
    val target: SearchTarget,
    val subtitle: String? = null,
    val keywords: List<String> = emptyList(),
    val at: LocalDateTime? = null,
    val order: Int = 0,
)

/** One section of results; [total] can be more than [hits] (the rest are cut). */
data class SearchSectionResult(
    val section: SearchSection,
    val hits: List<SearchItem>,
    val total: Int,
)

data class SearchResults(
    /** The query these results answer (the field may already hold a newer one). */
    val query: String,
    val sections: List<SearchSectionResult>,
) {
    val isEmpty: Boolean get() = sections.all { it.hits.isEmpty() }

    companion object {
        val EMPTY = SearchResults("", emptyList())
    }
}

/**
 * One-shot hand-off from Søg to Beskeder: the tab opens this thread when it appears.
 * Same pattern as [dk.betterlectio.android.feature.messages.PendingComposeRecipient].
 */
@Singleton
class PendingMessageThread @Inject constructor() {
    private val _pending = MutableStateFlow<MessageThread?>(null)
    val pending: StateFlow<MessageThread?> = _pending.asStateFlow()

    fun offer(thread: MessageThread) {
        _pending.value = thread
    }

    /** Returns and clears the pending thread, or null if none. */
    fun consume(): MessageThread? {
        var taken: MessageThread? = null
        _pending.update { current ->
            taken = current
            null
        }
        return taken
    }
}
