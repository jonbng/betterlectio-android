package dk.betterlectio.android.core.result

import dk.betterlectio.android.core.analytics.AppAnalytics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * `failure_code` must survive R8. Release builds rename classes (`po`, `qo`),
 * so a code taken from `error::class.simpleName` changes on every build.
 * [AppError.code] is a literal per subtype; this pins the mapping.
 */
class AppErrorCodeTest {

    /** Exhaustive: adding an AppError subtype without a pinned code fails to compile here. */
    private fun expectedCode(error: AppError): String = when (error) {
        AppError.Offline -> "offline"
        AppError.SessionExpired -> "session_expired"
        AppError.RobotDetection -> "robot"
        AppError.Unauthorized -> "unauthorized"
        is AppError.Network -> "network"
        is AppError.Parsing -> "parsing"
        is AppError.Unknown -> "unknown"
        is AppError.WriteOutcomeUnknown -> "write_unknown"
    }

    private val samples: List<AppError> = listOf(
        AppError.Offline,
        AppError.SessionExpired,
        AppError.RobotDetection,
        AppError.Unauthorized,
        AppError.Network("timeout", RuntimeException()),
        AppError.Parsing("Kunne ikke læse siden", IllegalStateException()),
        AppError.Unknown(),
        AppError.WriteOutcomeUnknown("reply"),
    )

    @Test
    fun every_error_has_its_pinned_literal_code() {
        for (error in samples) assertEquals(error.toString(), expectedCode(error), error.code)
    }

    @Test
    fun codes_are_unique_documented_and_wire_safe() {
        val codes = samples.map { it.code }
        assertEquals("one sample per subtype, codes unique", codes.size, codes.toSet().size)
        assertEquals(AppError.ALL_CODES, codes.toSet())
        for (code in codes) assertTrue(code, code.matches(Regex("^[a-z][a-z_]{1,30}$")))
    }

    @Test
    fun codes_do_not_depend_on_messages_or_causes() {
        assertEquals("network", AppError.Network().code)
        assertEquals("network", AppError.Network("Elev Navn kunne ikke", Exception("x")).code)
        assertEquals("parsing", AppError.Parsing("").code)
        assertFalse(AppError.Unknown("https://www.lectio.dk/x").code.contains("lectio"))
    }

    @Test
    fun view_models_send_failure_code_from_error_code_not_class_names() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).firstOrNull { it.isDirectory }
            ?: error("source root not found from ${File(".").absolutePath}")
        val screens = listOf("schedule", "homework", "messages", "assignments", "more")
        val bad = mutableListOf<String>()
        var failureCodes = 0
        for (screen in screens) {
            val dir = File(root, "dk/betterlectio/android/ui/screens/$screen")
            dir.walkTopDown().filter { it.name.endsWith("ViewModel.kt") }.forEach { file ->
                file.readLines().forEachIndexed { i, line ->
                    if (line.contains("::class.simpleName") || line.contains("javaClass.simpleName")) {
                        bad += "${file.name}:${i + 1}: ${line.trim()}"
                    }
                    if (line.contains("\"failure_code\" to res.error.code")) failureCodes++
                }
            }
        }
        assertTrue("class names in telemetry:\n" + bad.joinToString("\n"), bad.isEmpty())
        assertTrue("failure_code sites found: $failureCodes", failureCodes >= 7)
    }

    @Test
    fun every_event_gets_platform_and_geoip_disable() {
        val stamped = AppAnalytics.withCommonProperties(mapOf("operation" to "schedule"))
        assertEquals("android", stamped["platform"])
        assertEquals(true, stamped["\$geoip_disable"])
        assertEquals("schedule", stamped["operation"])
        val fromNull = AppAnalytics.withCommonProperties(null)
        assertEquals(mapOf("platform" to "android", "\$geoip_disable" to true), fromNull)
        // A wrong platform value is corrected, never kept.
        assertEquals("android", AppAnalytics.withCommonProperties(mapOf("platform" to "ios"))["platform"])
    }
}
