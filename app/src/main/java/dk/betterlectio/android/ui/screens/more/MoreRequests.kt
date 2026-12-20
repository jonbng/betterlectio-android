package dk.betterlectio.android.ui.screens.more

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Something another tab wants Mere to open. [id] makes each request one-shot. */
sealed interface MoreRequest {
    val id: Long

    /** 'Mangler årsag' in Skema's 'Brug for dig': open Fravær. */
    data class OpenAbsence(override val id: Long) : MoreRequest

    /** A grade notification: open Karakterer. */
    data class OpenGrades(override val id: Long) : MoreRequest

    /** A summary notification: open the notification centre. */
    data class OpenNotifications(override val id: Long) : MoreRequest
}

/**
 * One-shot requests into Mere from other tabs, and Mere's "back to the menu" reset, kept in
 * one place so their order is explicit instead of timed.
 *
 * - Another tab calls [openAbsence] (and then switches to Mere).
 * - The Mere host takes the request with [consume], exactly once, and opens it.
 * - Tapping the Mere tab bumps a reset token. Mere pops to its menu only for a token it has not
 *   handled yet ([shouldReset]) and never while a request is still pending, so a second fast tap
 *   or a slow phone cannot undo the page the request is about to open. Merely re-entering Mere
 *   (e.g. through a request) reuses the old token and never resets.
 *
 * Held by the app shell (outlives the Mere screen). Main thread only, like the rest of the UI state.
 */
@Stable
class MoreRequests {
    private var nextId = 1L
    private var handledResetToken = 0

    /** The request waiting for the Mere host, or null. */
    var pending: MoreRequest? by mutableStateOf(null)
        private set

    fun openAbsence(): MoreRequest.OpenAbsence =
        MoreRequest.OpenAbsence(nextId++).also { pending = it }

    fun openGrades(): MoreRequest.OpenGrades =
        MoreRequest.OpenGrades(nextId++).also { pending = it }

    fun openNotifications(): MoreRequest.OpenNotifications =
        MoreRequest.OpenNotifications(nextId++).also { pending = it }

    /**
     * Take [request] if it is still the pending one. False when it was already taken or replaced.
     * [resetToken] is the Mere tab's current token: a tap that came in while the request was
     * pending is absorbed by it, whichever of the two the UI happens to run first.
     */
    fun consume(request: MoreRequest, resetToken: Int): Boolean {
        if (pending?.id != request.id) return false
        if (resetToken > handledResetToken) handledResetToken = resetToken
        pending = null
        return true
    }

    /**
     * Mere was shown with reset [token] (bumped on every tap on the Mere tab). True when Mere
     * should pop to its menu: the token is new and no request is pending. Marks it handled
     * either way, so each tap resets at most once.
     */
    fun shouldReset(token: Int): Boolean {
        val fresh = token > handledResetToken
        if (fresh) handledResetToken = token
        return fresh && pending == null
    }
}
