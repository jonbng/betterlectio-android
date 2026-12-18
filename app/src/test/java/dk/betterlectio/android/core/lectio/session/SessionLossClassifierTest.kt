package dk.betterlectio.android.core.lectio.session

import dk.betterlectio.android.core.lectio.session.SessionLossClassifier.LossKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionLossClassifierTest {

    private val day = 24 * 60 * 60_000L

    @Test
    fun table() {
        data class Row(
            val name: String,
            val ageDays: Double?,
            val sinceVerified: Long?,
            val revoked: Boolean,
            val broker: Boolean,
            val expected: LossKind,
        )
        listOf(
            Row("29 days old", 29.0, 1 * day, false, false, LossKind.LIFETIME),
            Row("lifetime wins over broker", 30.5, 1 * day, true, true, LossKind.LIFETIME),
            Row("28.9 days old, used yesterday", 28.9, 1 * day, false, false, LossKind.UNKNOWN),
            Row("idle 6.9 days", 10.0, (6.9 * day).toLong(), false, true, LossKind.INACTIVE),
            Row("idle 6.8 days, broker", 10.0, (6.8 * day).toLong(), false, true, LossKind.REVOKED),
            Row("reuse detector", 3.0, 2 * 60_000L, true, false, LossKind.REVOKED),
            Row("age unknown, idle unknown, broker", null, null, false, true, LossKind.REVOKED),
            Row("nothing known", null, null, false, false, LossKind.UNKNOWN),
        ).forEach {
            assertEquals(it.name, it.expected, SessionLossClassifier.classify(it.ageDays, it.sinceVerified, it.revoked, it.broker))
        }
    }

    @Test
    fun wire_names_round_trip() {
        LossKind.entries.forEach { assertEquals(it, LossKind.fromWire(it.wire)) }
        assertEquals(listOf("lifetime", "inactive", "revoked", "unknown"), LossKind.entries.map { it.wire })
        assertNull(LossKind.fromWire("nope"))
    }
}
