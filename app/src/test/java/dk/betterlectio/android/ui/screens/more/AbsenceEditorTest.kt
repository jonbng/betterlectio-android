package dk.betterlectio.android.ui.screens.more

import dk.betterlectio.android.feature.absence.AbsenceCauseForm
import dk.betterlectio.android.feature.absence.AbsenceCauseFormParser
import dk.betterlectio.android.feature.absence.AbsenceCauseOption
import dk.betterlectio.android.feature.absence.AbsenceRegistration
import dk.betterlectio.android.feature.settings.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class AbsenceEditorTest {

    private val options = listOf(
        AbsenceCauseOption("11", "Andet"),
        AbsenceCauseOption("13", "Sygdom"),
        AbsenceCauseOption("14", "Private forhold"),
    )

    private fun form(selected: String?) = AbsenceCauseForm(
        fields = emptyList(),
        reasonFieldName = AbsenceCauseFormParser.DEFAULT_REASON_FIELD,
        noteFieldName = AbsenceCauseFormParser.DEFAULT_NOTE_FIELD,
        saveTarget = AbsenceCauseFormParser.DEFAULT_SAVE_TARGET,
        options = options,
        selectedValue = selected,
        note = "",
    )

    private fun reg(cause: String, missing: Boolean = false) =
        AbsenceRegistration("r1", null, "2b MA", cause, "Fravær", missingCause = missing)

    @Test
    fun `sheet starts on Lectio's own selection`() {
        val editor = AbsenceCauseEditor(reg("Andet"), form = form("13"), loading = false)
        assertEquals("13", initialCauseValue(editor))
    }

    @Test
    fun `without a selection the list's label picks the option value`() {
        val editor = AbsenceCauseEditor(reg("sygdom"), form = form(null), loading = false)
        assertEquals("13", initialCauseValue(editor))
    }

    @Test
    fun `missing cause, unknown label or no form starts empty`() {
        assertNull(initialCauseValue(AbsenceCauseEditor(reg("", missing = true), form = form(null), loading = false)))
        assertNull(initialCauseValue(AbsenceCauseEditor(reg("Ferie"), form = form(null), loading = false)))
        assertNull(initialCauseValue(AbsenceCauseEditor(reg("Sygdom"))))
    }

    @Test
    fun `limit labels - whole numbers plain, halves with a Danish comma`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("da-DK"))
            assertEquals("10", formatLimit(10.0))
            assertEquals("7,5", formatLimit(7.5))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `stored limit is clamped to half steps between 1 and 50`() {
        assertEquals(10.0, SettingsStore.normalizeAbsenceLimit(Double.NaN), 0.0)
        assertEquals(7.5, SettingsStore.normalizeAbsenceLimit(7.4), 0.0)
        assertEquals(1.0, SettingsStore.normalizeAbsenceLimit(0.0), 0.0)
        assertEquals(50.0, SettingsStore.normalizeAbsenceLimit(120.0), 0.0)
    }
}
