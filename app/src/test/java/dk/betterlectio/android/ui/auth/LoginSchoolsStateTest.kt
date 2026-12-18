package dk.betterlectio.android.ui.auth

import dk.betterlectio.android.core.model.School
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginSchoolsStateTest {

    private val real = listOf(School(94, "Alfa Skole"), School(517, "Zeta Gymnasium"))

    @Test
    fun offlineFailure_onFirstLoad_showsErrorState() {
        val state = LoginUiState().withSchoolsResult(AppResult.Failure(AppError.Offline))
        assertFalse(state.loadingSchools)
        assertEquals(AppError.Offline, state.schoolsError)
        assertTrue(state.showSchoolsError)
        assertTrue(state.schools.isEmpty())
        // School-list failure is not a login failure.
        assertNull(state.error)
    }

    @Test
    fun success_clearsErrorAndAppliesQuery() {
        val state = LoginUiState(query = "zeta", schoolsError = AppError.Offline)
            .withSchoolsResult(AppResult.Success(real))
        assertNull(state.schoolsError)
        assertFalse(state.showSchoolsError)
        assertEquals(listOf(517), state.filtered.map { it.id })
    }

    @Test
    fun failure_afterSuccessfulLoad_keepsRealList() {
        val loaded = LoginUiState().withSchoolsResult(AppResult.Success(real))
        val state = loaded.copy(loadingSchools = true)
            .withSchoolsResult(AppResult.Failure(AppError.Offline))
        assertEquals(real, state.schools)
        assertFalse(state.showSchoolsError)
    }

    @Test
    fun whileLoading_noErrorState() {
        val state = LoginUiState(loadingSchools = true, schoolsError = AppError.Offline)
        assertFalse(state.showSchoolsError)
    }

    @Test
    fun demoSchools_canNeverStartMitId() {
        assertFalse(School.Demo.canStartMitId())
        assertFalse(School(1, "Unflagged but demo", isDemo = true).canStartMitId())
        assertFalse(School(0, "Zero id").canStartMitId())
        assertTrue(School(94, "Alfa Skole").canStartMitId())
    }
}
