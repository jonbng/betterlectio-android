package dk.betterlectio.android.ui.components

import dk.betterlectio.android.core.result.StaleReason
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class StaleTimeFormatTest {
    private val zone = ZoneId.of("Europe/Copenhagen")
    private val da = Locale.forLanguageTag("da-DK")
    private val now = ms(2026, 12, 20, 9, 30)

    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private val danish = StaleTimeFormat.Templates(
        savedFrom = "Gemt kopi fra %1\$s",
        savedUnknown = "Gemt kopi",
        today = "i dag kl. %1\$s",
        yesterday = "i går kl. %1\$s",
        onDate = "%1\$s kl. %2\$s",
        offline = "Du er offline",
        unavailable = "Lectio svarer ikke",
    )

    private fun line(atMs: Long, reason: StaleReason) =
        StaleTimeFormat.line(StaleTimeFormat.label(atMs, now, zone, da), reason, danish)

    @Test
    fun `yesterday offline reads like the spec`() {
        assertEquals("Gemt kopi fra i går kl. 14.05 · Du er offline", line(ms(2026, 12, 19, 14, 5), StaleReason.OFFLINE))
    }

    @Test
    fun `today unavailable`() {
        assertEquals("Gemt kopi fra i dag kl. 08.03 · Lectio svarer ikke", line(ms(2026, 12, 20, 8, 3), StaleReason.UNAVAILABLE))
    }

    @Test
    fun `older this year shows the date`() {
        val label = StaleTimeFormat.label(ms(2026, 12, 12, 7, 45), now, zone, da)
        assertEquals("07.45", (label as StaleTimeFormat.Label.OnDate).time)
        assertEquals(java.time.format.DateTimeFormatter.ofPattern("d. MMM", da).format(LocalDateTime.of(2026, 12, 12, 0, 0)), label.date)
    }

    @Test
    fun `last year includes the year`() {
        val label = StaleTimeFormat.label(ms(2025, 6, 3, 10, 0), now, zone, da) as StaleTimeFormat.Label.OnDate
        assert(label.date.endsWith("2025")) { label.date }
    }

    @Test
    fun `unknown time drops the when`() {
        assertEquals("Gemt kopi · Du er offline", line(0L, StaleReason.OFFLINE))
        assertEquals(StaleTimeFormat.Label.Unknown, StaleTimeFormat.label(now + 3_600_000L, now, zone, da))
    }

    @Test
    fun `small clock skew still counts as today`() {
        assertEquals(StaleTimeFormat.Label.Today("09.32"), StaleTimeFormat.label(now + 120_000L, now, zone, da))
    }

    @Test
    fun `english uses a colon`() {
        assertEquals("14:05", StaleTimeFormat.clock(14, 5, Locale.ENGLISH))
        assertEquals("14.05", StaleTimeFormat.clock(14, 5, da))
    }
}
