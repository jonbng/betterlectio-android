package dk.betterlectio.android.ui.session

import dk.betterlectio.android.R
import dk.betterlectio.android.core.lectio.auth.InPlaceLogin
import dk.betterlectio.android.core.lectio.session.SessionLossClassifier.LossKind
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionResumeCopyTest {

    @Test
    fun every_loss_kind_maps_to_its_copy() {
        val expected = mapOf(
            LossKind.INACTIVE to SessionResumeCopy.Copy(
                R.string.login_resume_inactive_title,
                R.string.login_resume_inactive_subtitle,
            ),
            LossKind.LIFETIME to SessionResumeCopy.Copy(
                R.string.login_resume_lifetime_title,
                R.string.login_resume_lifetime_subtitle,
            ),
            LossKind.REVOKED to SessionResumeCopy.Copy(
                R.string.login_resume_session_expired_title,
                R.string.login_resume_session_expired_subtitle,
            ),
            LossKind.UNKNOWN to SessionResumeCopy.Copy(
                R.string.login_resume_session_expired_title,
                R.string.login_resume_session_expired_subtitle,
            ),
        )
        // A new kind must get its copy decided here, not fall through silently.
        assertEquals(LossKind.entries.toSet(), expected.keys)
        LossKind.entries.forEach { kind ->
            assertEquals("copy for $kind", expected[kind], SessionResumeCopy.forLoss(kind))
        }
    }

    @Test
    fun a_loss_from_before_causes_were_recorded_uses_the_neutral_copy() {
        assertEquals(SessionResumeCopy.forLoss(LossKind.UNKNOWN), SessionResumeCopy.forLoss(null))
    }

    @Test
    fun login_completed_properties_say_whether_the_screens_were_resumed() {
        assertEquals(
            mapOf("login_method" to "mitid", "resumed_in_place" to false),
            InPlaceLogin.completedProperties(null, "s1"),
        )
        val resume = InPlaceLogin("s1", InPlaceLogin.TRIGGER_EXPIRY_DIALOG, requireSameStudent = false)
        assertEquals(
            mapOf("login_method" to "mitid", "resumed_in_place" to true, "trigger" to "expiry_dialog"),
            InPlaceLogin.completedProperties(resume, "s1"),
        )
        assertEquals(false, InPlaceLogin.completedProperties(resume, "s2")["resumed_in_place"])
    }
}
