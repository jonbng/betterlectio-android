package dk.betterlectio.android.core.radar

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The repositories are the radar's hooks: each fresh Lectio page must be
 * parsed through [ParserRadar] (judged, reported, a parser exception becomes
 * AppError.Parsing), and only cached once it parsed, so a page the parser
 * throws on is not served again from the cache.
 */
class RadarWiringTest {

    private val root: File = listOf(File("src/main/java"), File("app/src/main/java")).firstOrNull { it.isDirectory }
        ?: error("source root not found from ${File(".").absolutePath}")

    private fun source(path: String) = File(root, "dk/betterlectio/android/feature/$path").readText()

    private val hooks = mapOf(
        "schedule/ScheduleRepository.kt" to listOf("RadarLayout.SKEMA_WEEK"),
        "grades/GradeRepository.kt" to listOf("RadarLayout.KARAKTERER"),
        "absence/AbsenceRepository.kt" to listOf("RadarLayout.FRAVAER_OVERSIGT", "RadarLayout.FRAVAER_AARSAGER"),
        "homework/HomeworkRepository.kt" to listOf("RadarLayout.LEKTIER"),
        "assignments/AssignmentRepository.kt" to listOf("RadarLayout.OPGAVER"),
        "forside/ForsideRepository.kt" to listOf("RadarLayout.FORSIDE"),
    )

    @Test
    fun every_radar_layout_has_a_repository_hook() {
        val hooked = hooks.values.flatten().map { it.removePrefix("RadarLayout.") }.toSet()
        assertTrue("layouts without a hook", RadarLayout.entries.map { it.name }.toSet() == hooked)
        for ((file, layouts) in hooks) {
            val text = source(file)
            for (layout in layouts) {
                assertTrue("$file must parse $layout through ParserRadar", Regex("ParserRadar\\.parse\\(\\s*$layout").containsMatchIn(text))
            }
        }
    }

    @Test
    fun a_fresh_page_is_cached_only_after_it_parsed() {
        for (file in hooks.keys) {
            val text = source(file)
            val parse = text.indexOf("ParserRadar.parse(")
            // The first put after the fresh fetch must come after the radar parse.
            val fetch = text.indexOf("client.get(")
            val put = text.indexOf("cache.put(", startIndex = fetch)
            assertTrue("$file: no fresh-fetch cache write found", fetch >= 0 && put >= 0)
            assertTrue("$file: caches the page before parsing it", put > parse)
        }
    }

    @Test
    fun the_schedule_sync_is_gated_by_the_radar_verdict() {
        val text = source("schedule/ScheduleRepository.kt")
        val judge = text.indexOf("ParserRadar.judge(")
        val sync = text.indexOf("supabaseSchedule.syncWeek(")
        assertTrue("schedule sync must be judged first", judge in 0 until sync)
        assertTrue(text.contains("verdict.missesContent"))
    }
}
