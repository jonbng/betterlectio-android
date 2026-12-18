package dk.betterlectio.android.core.backup

import dk.betterlectio.android.core.lectio.session.EncryptedCredentialStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Session material must never leave the device through cloud backup or device-to-device
 * transfer (allowBackup="false" does not stop transfer on API 31+). Parses both rule files and
 * checks every exclude in every section, and that each prefs name still matches the code.
 */
class BackupRulesTest {

    private data class Exclude(val domain: String, val path: String)

    private val required = listOf(
        // EncryptedCredentialStore: the secure session prefs. security-crypto keeps its Tink
        // keysets (__androidx_security_crypto_encrypted_prefs_*_keyset__) in this same file.
        Exclude("sharedpref", "${EncryptedCredentialStore.PREFS_FILE}.xml"),
        // security-crypto's EncryptedFile keyset prefs (defensive; not used today).
        Exclude("sharedpref", "__androidx_security_crypto_encrypted_file_pref__.xml"),
        Exclude("sharedpref", "lectio_session_activity.xml"),
        Exclude("sharedpref", "posthog_observability.xml"),
        Exclude("sharedpref", "notif_snapshots.xml"),
        // WebView profile: the Lectio/UniLogin/MitID cookie DB.
        Exclude("root", "app_webview/"),
    )

    @Test
    fun data_extraction_rules_exclude_session_material_from_cloud_backup_and_device_transfer() {
        val doc = parse("data_extraction_rules.xml")
        assertEquals("data-extraction-rules", doc.tagName)
        for (section in listOf("cloud-backup", "device-transfer")) {
            val sections = doc.childElements().filter { it.tagName == section }
            assertEquals("exactly one <$section>", 1, sections.size)
            assertExcludes(section, sections.single())
            assertTrue(
                "<$section> must not use <include> (it would switch to allow-list mode)",
                sections.single().childElements().none { it.tagName == "include" },
            )
        }
    }

    @Test
    fun full_backup_content_mirrors_the_excludes_for_android_11_and_lower() {
        val doc = parse("backup_rules.xml")
        assertEquals("full-backup-content", doc.tagName)
        assertExcludes("full-backup-content", doc)
        assertTrue(doc.childElements().none { it.tagName == "include" })
    }

    @Test
    fun both_files_list_the_same_excludes() {
        val dataExtraction = parse("data_extraction_rules.xml").childElements()
            .map { section -> section.tagName to excludesOf(section) }
        val fullBackup = excludesOf(parse("backup_rules.xml"))
        for ((section, excludes) in dataExtraction) {
            assertEquals("<$section> vs backup_rules.xml", fullBackup, excludes)
        }
    }

    /** The excluded names are the ones the code actually opens. */
    @Test
    fun excluded_prefs_names_match_the_code() {
        val main = moduleRoot().resolve("src/main/java/dk/betterlectio/android")
        assertEquals("lectio_secure_session", EncryptedCredentialStore.PREFS_FILE)
        assertSourceDeclares(
            main.resolve("core/lectio/session/SessionActivityStore.kt"),
            Regex("""PREFS_FILE\s*=\s*"lectio_session_activity""""),
        )
        assertSourceDeclares(
            main.resolve("core/analytics/AppAnalytics.kt"),
            Regex("""PREFS\s*=\s*"posthog_observability""""),
        )
        assertSourceDeclares(
            main.resolve("feature/notifications/NotificationDiffWorker.kt"),
            Regex("""getSharedPreferences\("notif_snapshots""""),
        )
        val credentialStore = main.resolve("core/lectio/session/CredentialStore.kt").readText()
        assertTrue(
            "the store must open EncryptedSharedPreferences under PREFS_FILE",
            credentialStore.contains("EncryptedSharedPreferences.create(") &&
                credentialStore.contains("EncryptedCredentialStore.PREFS_FILE,"),
        )
    }

    @Test
    fun manifest_points_at_both_rule_files() {
        val manifest = moduleRoot().resolve("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("""android:dataExtractionRules="@xml/data_extraction_rules""""))
        assertTrue(manifest.contains("""android:fullBackupContent="@xml/backup_rules""""))
        assertFalse(manifest.contains("""android:allowBackup="true""""))
    }

    private fun assertExcludes(section: String, element: Element) {
        val excludes = excludesOf(element)
        for (exclude in required) {
            assertTrue("<$section> is missing $exclude (has $excludes)", exclude in excludes)
        }
    }

    private fun excludesOf(element: Element): Set<Exclude> =
        element.childElements()
            .filter { it.tagName == "exclude" }
            .map { Exclude(it.getAttribute("domain"), it.getAttribute("path")) }
            .toSet()

    private fun assertSourceDeclares(file: File, pattern: Regex) {
        assertTrue("${file.name} must exist", file.exists())
        assertTrue("${file.name} no longer matches $pattern — update the backup rules", pattern.containsMatchIn(file.readText()))
    }

    private fun Element.childElements(): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()

    private fun parse(name: String): Element {
        val file = moduleRoot().resolve("src/main/res/xml/$name")
        assertTrue("$file must exist", file.exists())
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
    }

    private fun moduleRoot(): File =
        listOf(File("."), File("app"), File("../app"))
            .firstOrNull { it.resolve("src/main/res/xml").isDirectory }
            ?: error("app module not found from ${System.getProperty("user.dir")}")
}
