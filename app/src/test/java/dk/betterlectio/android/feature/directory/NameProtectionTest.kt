package dk.betterlectio.android.feature.directory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Port of the extension's student-lookup tests (feedback 0da63f53). Synthetic people only. */
class NameProtectionTest {

    @Test
    fun placeholders_and_empty_values_are_withheld() {
        listOf("", "   ", null, "Navnebeskyttet", "navne beskyttet elev", "Ukendt", "Elev", "???").forEach {
            assertTrue("'$it'", NameProtection.isLectioNameWithheld(it))
        }
        assertFalse(NameProtection.isLectioNameWithheld("Anna Berg"))
        assertFalse(NameProtection.isLectioNameWithheld("Berg, Anna (1x)"))
    }

    @Test
    fun supabase_identity_only_when_lectio_shows_the_real_first_name() {
        assertTrue(NameProtection.canUseSupabaseIdentity("Anna Marie", "Anna Berg"))
        assertTrue(NameProtection.canUseSupabaseIdentity("Anna Marie", "Berg, Anna 1x"))
        assertTrue(NameProtection.canUseSupabaseIdentity("Øjvind", "øjvind Hansen"))
        assertFalse(NameProtection.canUseSupabaseIdentity("Anna Marie", "Navnebeskyttet"))
        assertFalse(NameProtection.canUseSupabaseIdentity("Anna Marie", ""))
        assertFalse(NameProtection.canUseSupabaseIdentity("Anna Marie", "Elev 1x"))
        // Unknown scraped name: placeholder check only.
        assertTrue(NameProtection.canUseSupabaseIdentity(null, "Anna Berg"))
        assertFalse(NameProtection.canUseSupabaseIdentity(null, "Navnebeskyttet"))
    }

    private val profile = StudentProfile(
        id = "123",
        name = "Annie B",
        customPfpUrl = "https://cdn.example/annie.jpg",
        description = "Hej",
        lectioFirstName = "Anna Marie",
    )

    @Test
    fun guarded_profile_never_fills_in_a_withheld_name_or_picture() {
        val guarded = profile.guardedFor("Navnebeskyttet")
        assertNull(guarded.name)
        assertNull(guarded.customPfpUrl)
        assertEquals("Navnebeskyttet", guarded.displayName("Navnebeskyttet"))
        assertEquals("https://lectio/pic", guarded.pictureUrl("https://lectio/pic"))
    }

    @Test
    fun guarded_profile_keeps_identity_when_lectio_shows_the_student_or_it_is_own() {
        assertEquals("Annie B", profile.guardedFor("Anna Berg").displayName("Anna Berg"))
        assertEquals("Annie B", profile.guardedFor("Navnebeskyttet", isOwnProfile = true).displayName("x"))
        assertEquals("Annie B", profile.guardedFor("Anna Berg").name)
        // Someone else's Lectio name never unlocks this profile.
        assertNull(profile.guardedFor("Peter Hansen").name)
    }
}
