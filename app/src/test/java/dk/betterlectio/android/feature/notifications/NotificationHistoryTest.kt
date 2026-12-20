package dk.betterlectio.android.feature.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NotificationHistoryTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 1_800_000_000_000L

    private fun entry(id: String, postedAt: Long, read: Boolean = false) =
        NotificationEntry(id, "s1", NotificationKind.MESSAGE, "t$id", "", NotificationTarget.Messages, postedAt, read)

    @Test
    fun legacy_lines_migrate_once_as_read_other_entries_without_target() {
        val raw = listOf(
            "${now - 1000}|Nye beskeder: 2",
            "",
            "${now - 2000}|Opgave Afleveret: Rapport | del 2",
            "${now - 200 * day}|Ældgammel",
            "ikke-et-tal|Uden tid",
            "${now - 3000}|   ",
        ).joinToString("\n")

        val migrated = NotificationHistory.migrateLegacy(raw, "s1", now)

        assertEquals(listOf("Nye beskeder: 2", "Opgave Afleveret: Rapport | del 2"), migrated.map { it.title })
        assertTrue(migrated.all { it.kind == NotificationKind.OTHER })
        assertTrue(migrated.all { it.target == NotificationTarget.None })
        assertTrue("the upgrade must not light up the badge", migrated.all { it.read })
        assertTrue(migrated.all { it.studentId == "s1" })
        assertEquals(listOf(now - 1000, now - 2000), migrated.map { it.postedAt })
        assertEquals(migrated.size, migrated.map { it.id }.toSet().size)
    }

    @Test
    fun legacy_migration_of_nothing_is_empty() {
        assertEquals(emptyList<NotificationEntry>(), NotificationHistory.migrateLegacy(null, "s1", now))
        assertEquals(emptyList<NotificationEntry>(), NotificationHistory.migrateLegacy("  \n", "s1", now))
    }

    @Test
    fun pruning_keeps_the_newest_200_and_drops_entries_older_than_90_days() {
        val many = (0 until 250).map { entry("e$it", now - it * 60_000L) }
        val pruned = NotificationHistory.prune(many.shuffled(), now)
        assertEquals(200, pruned.size)
        assertEquals("e0", pruned.first().id)
        assertEquals("e199", pruned.last().id)

        val aged = listOf(
            entry("fresh", now - 89 * day),
            entry("edge", now - 90 * day),
            entry("old", now - 91 * day),
        )
        assertEquals(listOf("fresh", "edge"), NotificationHistory.prune(aged, now).map { it.id })
    }

    @Test
    fun json_round_trip_keeps_every_field_and_tolerates_unknown_kinds() {
        val entries = listOf(
            NotificationEntry("a", "s1", NotificationKind.GRADE, "Ny karakter i Matematik", "Tryk for at se den", NotificationTarget.Grades, now, false),
            NotificationEntry("b", "s1", NotificationKind.CANCELLED, "Modul aflyst", "Fysik", NotificationTarget.Lesson(LocalDate.of(2026, 12, 15), "123"), now - 5, true),
        )
        assertEquals(entries, NotificationHistory.decode(NotificationHistory.encode(entries)))

        val future = """[{"id":"x","studentId":"s1","kind":"SOMETHING_NEW","title":"Hej","target":"teleport?to=mars","postedAt":5}]"""
        val decoded = NotificationHistory.decode(future).single()
        assertEquals(NotificationKind.OTHER, decoded.kind)
        assertEquals(NotificationTarget.None, decoded.target)
        assertEquals(false, decoded.read)

        assertEquals(emptyList<NotificationEntry>(), NotificationHistory.decode("not json"))
    }

    @Test
    fun read_state_helpers() {
        val list = listOf(entry("a", now), entry("b", now - 1), entry("c", now - 2, read = true))
        assertEquals(2, NotificationHistory.unreadCount(list))
        assertEquals(1, NotificationHistory.unreadCount(NotificationHistory.markRead(list, "a")))
        assertEquals(0, NotificationHistory.unreadCount(NotificationHistory.markAllRead(list)))
    }

    @Test
    fun own_action_receipts_never_change_the_unread_count() {
        val list = listOf(entry("a", now), entry("b", now - 1), entry("c", now - 2, read = true))
        val before = NotificationHistory.unreadCount(list)
        val receipts = listOf("Svar sendt: Ekskursion", "Besked sendt: Fravær i morgen", "Fraværsårsag gemt: Syg")
            .mapIndexed { i, text -> NotificationHistory.ownActionReceipt("s1", text, postedAt = now + 1 + i) }
        val after = NotificationHistory.prune(receipts + list, now + 10)

        assertEquals(before, NotificationHistory.unreadCount(after))
        assertEquals(0, NotificationHistory.unreadCount(receipts))
        receipts.forEach {
            assertTrue(it.read)
            assertEquals(NotificationKind.OTHER, it.kind)
            assertEquals(NotificationTarget.None, it.target)
        }
        // Still listed in the centre as a log line, and read after a JSON round trip.
        assertEquals(6, after.size)
        assertEquals(before, NotificationHistory.unreadCount(NotificationHistory.decode(NotificationHistory.encode(after))))
    }

    @Test
    fun status_is_paused_only_when_the_newest_run_found_lectio_logged_out() {
        assertEquals(false, NotificationCheckStatus().paused)
        assertEquals(true, NotificationCheckStatus(checkedAtMs = 10, pausedAtMs = 20).paused)
        assertEquals(false, NotificationCheckStatus(checkedAtMs = 30, pausedAtMs = 20).paused)
        assertEquals(true, NotificationCheckStatus(pausedAtMs = 20).paused)
    }

    @Test
    fun signing_in_again_lifts_the_pause_before_the_next_worker_run() {
        val status = mutableMapOf("s1" to NotificationCheckStatus(checkedAtMs = 10))
        val tracker = NotificationPauseOnSignIn { id -> status[id] = status.getValue(id).signedIn() }
        tracker.onSignedInStudent("s1")

        // The worker hits a logged-out Lectio; the same failure signs the student out.
        status["s1"] = status.getValue("s1").copy(pausedAtMs = 20)
        tracker.onSignedInStudent(null)
        assertEquals(true, status.getValue("s1").paused)

        // Signing back in: no periodic run has recorded a check yet, but the centre is not paused.
        tracker.onSignedInStudent("s1")
        assertEquals(false, status.getValue("s1").paused)
        assertEquals(10L, status.getValue("s1").checkedAtMs)
    }

    @Test
    fun a_restored_session_on_cold_start_counts_as_signed_in() {
        val cleared = mutableListOf<String>()
        val tracker = NotificationPauseOnSignIn { cleared += it }
        tracker.onSignedInStudent(null) // Loading
        tracker.onSignedInStudent("s1")
        tracker.onSignedInStudent("s1") // same student again (profile refresh): nothing new
        tracker.onSignedInStudent("s2") // switched student
        assertEquals(listOf("s1", "s2"), cleared)
    }
}
