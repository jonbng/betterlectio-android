package dk.betterlectio.android.ui.components.bbcode

import dk.betterlectio.android.ui.components.bbcode.BbcodeEchoTracker.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class BbcodeEchoTrackerTest {

    @Test
    fun two_emits_before_recomposition_stale_value_is_echo_then_latest_in_sync() {
        val t = BbcodeEchoTracker()
        t.emitted("H")
        t.emitted("He")
        // Parent recomposes late with the first emit while the editor already shows "He".
        assertEquals(Decision.StaleEcho, t.onParentValue("H", editorNow = "He"))
        assertEquals(1, t.pendingCount)
        assertEquals(Decision.InSync, t.onParentValue("He", editorNow = "He"))
        assertEquals(0, t.pendingCount)
    }

    @Test
    fun skipped_intermediate_values_are_in_sync() {
        val t = BbcodeEchoTracker()
        listOf("H", "He", "Hej", "Hej ", "Hej J").forEach(t::emitted)
        // Compose only delivers the latest state; intermediates never reach the effect.
        assertEquals(Decision.InSync, t.onParentValue("Hej J", editorNow = "Hej J"))
        assertEquals(0, t.pendingCount)
    }

    @Test
    fun clear_after_send_with_empty_queue_is_reset() {
        val t = BbcodeEchoTracker()
        t.emitted("Hej")
        assertEquals(Decision.InSync, t.onParentValue("Hej", editorNow = "Hej"))
        assertEquals(Decision.Reset, t.onParentValue("", editorNow = "Hej"))
        assertEquals("", t.lastEmitted)
    }

    @Test
    fun never_emitted_draft_is_reset() {
        val t = BbcodeEchoTracker()
        assertEquals(Decision.Reset, t.onParentValue("[b]Kladde[/b]", editorNow = ""))
        t.emitted("a")
        assertEquals(Decision.Reset, t.onParentValue("Signatur", editorNow = "a"))
        assertEquals(0, t.pendingCount)
    }

    @Test
    fun seventy_emits_then_first_value_is_reset_without_crash() {
        val t = BbcodeEchoTracker()
        val values = (1..70).map { "x".repeat(it) }
        values.forEach(t::emitted)
        assertEquals(BbcodeEchoTracker.DEFAULT_CAPACITY, t.pendingCount)
        assertEquals(Decision.Reset, t.onParentValue(values.first(), editorNow = values.last()))
        assertEquals(0, t.pendingCount)
    }

    @Test
    fun stale_echo_drops_everything_before_it() {
        val t = BbcodeEchoTracker()
        listOf("a", "ab", "abc", "abcd").forEach(t::emitted)
        assertEquals(Decision.StaleEcho, t.onParentValue("ab", editorNow = "abcd"))
        assertEquals(2, t.pendingCount)
        // Older values are gone, so seeing one again counts as a real reset.
        assertEquals(Decision.Reset, t.onParentValue("a", editorNow = "abcd"))
    }

    @Test
    fun seeded_non_canonical_value_is_not_reset() {
        val t = BbcodeEchoTracker()
        t.seed("[B]x[/B]")
        // Editor shows the normalised form; the parent still holds the raw draft body.
        assertEquals(Decision.InSync, t.onParentValue("[B]x[/B]", editorNow = "[b]x[/b]"))
        // A linkColor-only re-run with the same value stays in sync too.
        assertEquals(Decision.InSync, t.onParentValue("[B]x[/B]", editorNow = "[b]x[/b]"))
        assertEquals("[B]x[/B]", t.lastEmitted)
    }

    @Test
    fun seeded_value_with_pending_emit_is_not_in_sync() {
        val t = BbcodeEchoTracker()
        t.seed("[B]x[/B]")
        t.emitted("[b]xy[/b]")
        // The seed shortcut only applies with no emits since; otherwise it behaves as before.
        assertEquals(Decision.Reset, t.onParentValue("[B]x[/B]", editorNow = "[b]xy[/b]"))
    }

    @Test
    fun seeded_then_parent_reset_to_other_value_is_reset() {
        val t = BbcodeEchoTracker()
        t.seed("[url=www.x]x[/url]")
        assertEquals(Decision.Reset, t.onParentValue("", editorNow = "[url=https://www.x]x[/url]"))
        assertEquals("", t.lastEmitted)
    }
}
