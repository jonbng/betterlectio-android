package dk.betterlectio.android.core.i18n

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class LenientFormatTest {
    @Test
    fun formats_normally_when_types_match() {
        assertEquals(
            "Total 12 · Norm 10,5 · Afvigelse –",
            LenientFormat.format("Total %1\$s · Norm %2\$s · Afvigelse %3\$s", arrayOf("12", "10,5", "–"), Locale.ROOT),
        )
        assertEquals("Uge 7", LenientFormat.format("Uge %1\$d", arrayOf(7), Locale.ROOT))
    }

    @Test
    fun string_argument_for_integer_placeholder_does_not_crash() {
        // The 1.0.7 crash: a %d resource receiving pre-formatted strings.
        assertEquals(
            "Afholdt 12 · Aflyst 1,5 · Ændret –",
            LenientFormat.format("Afholdt %1\$d · Aflyst %2\$d · Ændret %3\$d", arrayOf("12", "1,5", "–"), Locale.ROOT),
        )
    }

    @Test
    fun missing_arguments_fall_back_to_template() {
        assertEquals("%1\$s og %2\$s", LenientFormat.format("%1\$s og %2\$s", arrayOf("a"), Locale.ROOT))
    }
}
