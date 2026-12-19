package dk.betterlectio.android.feature.whatsnew

import dk.betterlectio.android.BuildConfig
import dk.betterlectio.android.feature.whatsnew.WhatsNewPolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class WhatsNewTest {
    private fun bundledJson(): String {
        val candidates = listOf("src/main/res/raw/whats_new.json", "app/src/main/res/raw/whats_new.json")
        val file = candidates.map(::File).firstOrNull { it.isFile }
        return requireNotNull(file) { "whats_new.json not found from ${File(".").absolutePath}" }.readText()
    }

    @Test
    fun bundled_changelog_has_an_entry_for_this_version() {
        val catalog = WhatsNewCatalog.parse(bundledJson())
        assertTrue("whats_new.json did not parse", catalog.isNotEmpty())
        val version = AppVersion.normalize(BuildConfig.VERSION_NAME)
        val entry = catalog.firstOrNull { AppVersion.compare(it.version, version) == 0 }
        assertNotNull("Add an entry for $version to app/src/main/res/raw/whats_new.json", entry)
        assertTrue("3–6 bullets for $version", entry!!.bullets.size in 3..6)
    }

    @Test
    fun bundled_changelog_is_well_formed() {
        val raw = bundledJson()
        val catalog = WhatsNewCatalog.parse(raw)
        // Every entry survived parsing (none dropped for a bad version or empty bullets).
        assertEquals(Regex("\"version\"").findAll(raw).count(), catalog.size)
        assertEquals(catalog.map { it.version }.distinct(), catalog.map { it.version })
        catalog.forEach { entry ->
            assertTrue(entry.date.isEmpty() || WhatsNewCatalog.dateOf(entry) != null)
            entry.bullets.forEach { bullet ->
                assertTrue("Keep bullets to one or two lines: $bullet", bullet.length <= 140)
                assertTrue("No em dashes in Danish copy: $bullet", '—' !in bullet)
            }
        }
    }

    @Test
    fun versions_compare_numerically_and_ignore_build_suffixes() {
        assertEquals("1.0.9", AppVersion.normalize("1.0.9-debug"))
        assertTrue(AppVersion.compare("1.0.10", "1.0.9") > 0)
        assertTrue(AppVersion.compare("1.1", "1.0.9") > 0)
        assertEquals(0, AppVersion.compare("1.0", "1.0.0"))
        assertEquals(0, AppVersion.compare("1.0.8-admin", "1.0.8"))
        assertEquals(null, AppVersion.parse("beta"))
    }

    @Test
    fun broken_json_means_nothing_to_show() {
        assertTrue(WhatsNewCatalog.parse("{not json").isEmpty())
        assertTrue(WhatsNewCatalog.parse("""[{"version":"x","bullets":["a"]},{"version":"1.0","bullets":[" "]}]""").isEmpty())
    }

    private val catalog = listOf(
        WhatsNewEntry("1.0.10", "2027-02-01", listOf("ti")),
        WhatsNewEntry("1.0.9", "2027-01-05", listOf("ni")),
        WhatsNewEntry("1.0.8", "2026-12-13", listOf("otte")),
        WhatsNewEntry("1.0.7", "2026-11-01", listOf("syv")),
    )
    private val today = LocalDate.of(2027, 1, 6)

    private fun decide(
        installed: String,
        lastSeen: String?,
        fresh: Boolean = false,
        otherPrompts: List<LocalDate?> = emptyList(),
    ) = WhatsNewPolicy.decide(installed, lastSeen, fresh, catalog, today, otherPrompts)

    @Test
    fun fresh_install_stores_the_version_silently() {
        assertEquals(Decision.RecordSilently("1.0.9"), decide("1.0.9-debug", lastSeen = null, fresh = true))
    }

    @Test
    fun update_shows_every_skipped_version_up_to_the_installed_one() {
        val decision = decide("1.0.10", lastSeen = "1.0.7") as Decision.Show
        assertEquals(listOf("1.0.10", "1.0.9", "1.0.8"), decision.entries.map { it.version })
        val one = decide("1.0.9", lastSeen = "1.0.8") as Decision.Show
        // Entries newer than the installed app (written ahead of a release) never show.
        assertEquals(listOf("1.0.9"), one.entries.map { it.version })
    }

    @Test
    fun update_from_before_the_sheet_existed_shows_only_this_version() {
        val decision = decide("1.0.9", lastSeen = null, fresh = false) as Decision.Show
        assertEquals(listOf("1.0.9"), decision.entries.map { it.version })
    }

    @Test
    fun same_version_or_downgrade_shows_nothing() {
        assertEquals(Decision.UpToDate, decide("1.0.9", lastSeen = "1.0.9"))
        assertEquals(Decision.RecordSilently("1.0.8"), decide("1.0.8", lastSeen = "1.0.9"))
    }

    @Test
    fun update_without_a_changelog_entry_is_recorded_silently() {
        assertEquals(Decision.RecordSilently("1.0.11"), decide("1.0.11", lastSeen = "1.0.10"))
    }

    @Test
    fun never_on_the_same_day_as_the_rating_or_referral_prompt() {
        assertEquals(Decision.Postpone, decide("1.0.9", lastSeen = "1.0.8", otherPrompts = listOf(today, null)))
        assertEquals(Decision.Postpone, decide("1.0.9", lastSeen = "1.0.8", otherPrompts = listOf(null, today)))
        assertTrue(decide("1.0.9", lastSeen = "1.0.8", otherPrompts = listOf(today.minusDays(1))) is Decision.Show)
    }
}
