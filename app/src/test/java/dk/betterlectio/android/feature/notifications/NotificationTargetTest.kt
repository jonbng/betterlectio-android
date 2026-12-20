package dk.betterlectio.android.feature.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class NotificationTargetTest {
    private val date = LocalDate.of(2026, 12, 15)

    @Test
    fun every_target_survives_the_intent_extra_round_trip() {
        val targets = listOf(
            NotificationTarget.Lesson(date),
            NotificationTarget.Lesson(date, "abs-42"),
            NotificationTarget.Thread("1234567"),
            NotificationTarget.Thread("a&b=c?d|é æøå/%"),
            NotificationTarget.Messages,
            NotificationTarget.Assignment(),
            NotificationTarget.Assignment("ex 9"),
            NotificationTarget.Homework(),
            NotificationTarget.Homework("hw1", date),
            NotificationTarget.Homework(date = date),
            NotificationTarget.Grades,
            NotificationTarget.Absence(),
            NotificationTarget.Absence("reg-7"),
            NotificationTarget.Centre,
            NotificationTarget.None,
        )
        targets.forEach { target ->
            assertEquals(target, NotificationTarget.decode(NotificationTarget.encode(target)))
        }
    }

    @Test
    fun junk_never_crashes_and_decodes_to_null() {
        assertNull(NotificationTarget.decode(null))
        assertNull(NotificationTarget.decode(""))
        assertNull(NotificationTarget.decode("teleport"))
        assertNull(NotificationTarget.decode("lesson"))
        assertNull(NotificationTarget.decode("lesson?date=tirsdag"))
        assertNull(NotificationTarget.decode("thread?id="))
        assertNull(NotificationTarget.decode("thread?id=%zz"))
    }

    @Test
    fun each_target_opens_its_tab() {
        assertEquals("schedule", NotificationRouting.destinationFor(NotificationTarget.Lesson(date)))
        assertEquals("messages", NotificationRouting.destinationFor(NotificationTarget.Thread("1")))
        assertEquals("messages", NotificationRouting.destinationFor(NotificationTarget.Messages))
        assertEquals("assignments", NotificationRouting.destinationFor(NotificationTarget.Assignment("1")))
        assertEquals("homework", NotificationRouting.destinationFor(NotificationTarget.Homework()))
        assertEquals("more", NotificationRouting.destinationFor(NotificationTarget.Grades))
        assertEquals("more", NotificationRouting.destinationFor(NotificationTarget.Absence()))
        assertEquals("more", NotificationRouting.destinationFor(NotificationTarget.Centre))
        assertNull(NotificationRouting.destinationFor(NotificationTarget.None))
    }
}
