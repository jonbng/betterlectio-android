package dk.betterlectio.android.core.lectio.auth

/**
 * A MitID login that runs while the app's screens stay where they are: the day-26 lifetime
 * heads-up (the student is still signed in) or the resume dialog after Lectio ended the
 * session mid-use.
 *
 * @param studentId the elev id whose screens are kept.
 * @param trigger `lifetime_prompt` or `expiry_dialog`, sent on `auth_login_completed`.
 * @param requireSameStudent the old session is still installed (lifetime prompt): a login as
 *   somebody else must not be installed over it. [AuthSessionInstaller.completeLogin] then
 *   returns `AppError.Unauthorized` before persisting anything, and the caller runs the logout
 *   wipe.
 */
data class InPlaceLogin(
    val studentId: String,
    val trigger: String,
    val requireSameStudent: Boolean,
) {
    companion object {
        const val TRIGGER_LIFETIME_PROMPT = "lifetime_prompt"
        const val TRIGGER_EXPIRY_DIALOG = "expiry_dialog"

        /**
         * `auth_login_completed` properties. `resumed_in_place` is true when the student who
         * logged in is the one whose screens were kept; `trigger` is only set for in-place logins.
         */
        fun completedProperties(inPlace: InPlaceLogin?, personId: String): Map<String, Any> = buildMap {
            put("login_method", "mitid")
            put("resumed_in_place", inPlace != null && inPlace.studentId == personId)
            inPlace?.let { put("trigger", it.trigger) }
        }
    }
}
