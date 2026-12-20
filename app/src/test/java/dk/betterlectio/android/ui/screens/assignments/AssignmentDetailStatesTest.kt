package dk.betterlectio.android.ui.screens.assignments

import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import dk.betterlectio.android.core.result.Stale
import dk.betterlectio.android.core.result.StaleReason
import dk.betterlectio.android.feature.assignments.AssignmentDetail
import dk.betterlectio.android.feature.assignments.AssignmentItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * The Opgaver detail sheet: a slow load shows the overview row with a loading state, a failed
 * load shows an inline error on the sheet, and neither ever touches the list's own
 * loading/error (which used to make a failed detail look like an empty assignment).
 */
class AssignmentDetailStatesTest {

    private fun item(id: String, note: String = "") = AssignmentItem(
        id = id,
        title = "Opgave $id",
        team = "3a Da",
        week = 51,
        deadline = LocalDateTime.of(2026, 12, 21, 23, 59),
        status = "Venter",
        awaits = "Elev",
        studentTime = 2.0,
        note = note,
    )

    private val listLoaded = AssignmentsUiState(loading = false, items = listOf(item("1"), item("2")))

    @Test
    fun openingShowsTheOverviewRowAndLoadsWithoutTouchingTheList() {
        val s = AssignmentDetailStates.opening(listLoaded, item("1"))
        assertEquals("1", s.detail?.item?.id)
        assertTrue(s.detailLoading)
        assertNull(s.detailError)
        assertFalse("the list is not reloading", s.loading)
        assertNull(s.error)
    }

    @Test
    fun aSuccessfulLoadReplacesTheOverviewRow() {
        val opened = AssignmentDetailStates.opening(listLoaded, item("1"))
        val full = AssignmentDetail(item("1"), description = "Skriv en analyse", files = listOf("a.pdf" to "https://x/a.pdf"))
        val s = AssignmentDetailStates.loaded(opened, item("1"), AppResult.Success(full))
        assertEquals(full, s.detail)
        assertFalse(s.detailLoading)
        assertNull(s.detailError)
    }

    @Test
    fun aFailedLoadSetsTheDetailErrorNeverTheListError() {
        val opened = AssignmentDetailStates.opening(listLoaded, item("1", note = "Husk kildeliste"))
        val error = AppError.Network("offline")
        val s = AssignmentDetailStates.loaded(opened, item("1", note = "Husk kildeliste"), AppResult.Failure(error))
        assertEquals(error, s.detailError)
        assertFalse(s.detailLoading)
        assertNull("the list error is for the list only", s.error)
        assertFalse(s.loading)
        // The sheet keeps what the list already knew (Lectio's own note), never a blank page.
        assertEquals("1", s.detail?.item?.id)
        assertEquals("Husk kildeliste", s.detail?.description)
        assertEquals(listLoaded.items, s.items)
    }

    @Test
    fun retryingClearsTheErrorAndKeepsTheSheetContent() {
        val failed = AssignmentDetailStates.loaded(
            AssignmentDetailStates.opening(listLoaded, item("1", note = "Note")),
            item("1", note = "Note"),
            AppResult.Failure(AppError.Network()),
        )
        val retrying = AssignmentDetailStates.opening(failed, item("1", note = "Note"))
        assertNull(retrying.detailError)
        assertTrue(retrying.detailLoading)
        assertSame(failed.detail, retrying.detail)
    }

    @Test
    fun aLateResultForAnotherOrAClosedAssignmentIsDropped() {
        val openedTwo = AssignmentDetailStates.opening(listLoaded, item("2"))
        val late = AssignmentDetailStates.loaded(openedTwo, item("1"), AppResult.Failure(AppError.Network()))
        assertEquals(openedTwo, late)

        val closed = AssignmentDetailStates.closed(openedTwo)
        assertNull(closed.detail)
        assertFalse(closed.detailLoading)
        assertEquals(closed, AssignmentDetailStates.loaded(closed, item("2"), AppResult.Success(AssignmentDetail(item("2")))))
    }

    @Test
    fun closingResetsTheDetailStateButNotTheList() {
        val listFailed = listLoaded.copy(error = AppError.Network(), loading = true)
        val failed = AssignmentDetailStates.loaded(
            AssignmentDetailStates.opening(listFailed, item("1")),
            item("1"),
            AppResult.Failure(AppError.Network()),
        )
        val closed = AssignmentDetailStates.closed(failed)
        assertNull(closed.detail)
        assertNull(closed.detailError)
        assertFalse(closed.detailLoading)
        assertEquals("a list refresh in flight keeps its own state", listFailed.error, closed.error)
        assertTrue(closed.loading)
    }

    private val listStale = listLoaded.copy(stale = Stale(cachedAtMs = 1_000L, reason = StaleReason.UNAVAILABLE))

    @Test
    fun aSheetOpenedFromAStaleListShowsTheListsSavedCopyStateUntilLectioAnswers() {
        val opened = AssignmentDetailStates.opening(listStale, item("1"))
        assertEquals(listStale.stale, AssignmentDetailStates.sheetStale(opened))
        // A non-forced load may be a cache hit: Lectio has not answered, so keep the list's state.
        val cached = AssignmentDetailStates.loaded(opened, item("1"), AppResult.Success(AssignmentDetail(item("1"))))
        assertEquals(listStale.stale, AssignmentDetailStates.sheetStale(cached))
    }

    @Test
    fun retryingInTheSheetClearsTheBannerOnceLectioAnswersEvenIfTheListIsStillStale() {
        val opened = AssignmentDetailStates.opening(listStale, item("1"))
        val retrying = AssignmentDetailStates.opening(opened, item("1"))
        val fresh = AssignmentDetailStates.loaded(
            retrying,
            item("1"),
            AppResult.Success(AssignmentDetail(item("1"), description = "Skriv en analyse")),
            fromLectio = true,
        )
        assertNull("Lectio just answered: no banner, hand-in enabled", AssignmentDetailStates.sheetStale(fresh))
        assertEquals("the list keeps its own state until it reloads", listStale.stale, fresh.stale)
        // Retrying once more keeps the sheet fresh while it loads.
        assertNull(AssignmentDetailStates.sheetStale(AssignmentDetailStates.opening(fresh, item("1"))))
        // Another assignment starts over from the list's state.
        assertEquals(listStale.stale, AssignmentDetailStates.sheetStale(AssignmentDetailStates.opening(fresh, item("2"))))
        assertEquals(listStale.stale, AssignmentDetailStates.sheetStale(AssignmentDetailStates.closed(fresh)))
    }

    @Test
    fun aForcedLoadThatFallsBackToASavedCopyOrFailsStaysStale() {
        val opened = AssignmentDetailStates.opening(listStale, item("1"))
        val pageStale = Stale(cachedAtMs = 2_000L, reason = StaleReason.OFFLINE)
        val savedCopy = AssignmentDetailStates.loaded(
            opened,
            item("1"),
            AppResult.Success(AssignmentDetail(item("1")), stale = pageStale),
            fromLectio = true,
        )
        assertEquals(pageStale, AssignmentDetailStates.sheetStale(savedCopy))

        val failed = AssignmentDetailStates.loaded(opened, item("1"), AppResult.Failure(AppError.Network()), fromLectio = true)
        assertEquals(listStale.stale, AssignmentDetailStates.sheetStale(failed))
    }
}
