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

    @Test
    fun lifetime_title_is_a_plural_with_a_singular_day() {
        val da = dk.betterlectio.android.support.ResXml.plurals("session_lifetime_title_days")!!
        assertEquals("Lectio logger dig ud om ca. 1 dag", String.format(da.getValue("one"), 1))
        assertEquals("Lectio logger dig ud om ca. 3 dage", String.format(da.getValue("other"), 3))
        val en = dk.betterlectio.android.support.ResXml.plurals("session_lifetime_title_days", "en")!!
        assertEquals("Lectio will sign you out in about 1 day", String.format(en.getValue("one"), 1))
        assertEquals("Lectio will sign you out in about 3 days", String.format(en.getValue("other"), 3))
        // No plain string left behind under the same name.
        assertEquals(null, dk.betterlectio.android.support.ResXml.string("session_lifetime_title_days"))
    }
}
