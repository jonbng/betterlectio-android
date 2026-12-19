package dk.betterlectio.android.core.remoteconfig

/**
 * Android page keys a remote rule can name, plus the Lectio page each one falls back to.
 *
 * Keys follow the shared radar page vocabulary (`parser_run.page`) where a page exists on the
 * extension too (skema, beskeder, lektier, opgaver, karakterer, fravaer, findskema, lokaler,
 * modulregnskaber), and short Android-only names otherwise. `*` matches every key below.
 * Screens with no key (Mere root, settings, referral, Skift årgang) are never gated: they are
 * not parsed from a Lectio page.
 *
 * [SECTION_KEYS] name a part of a screen rather than a whole page: a rule hides just that part
 * (no "Åbn i Lectio" screen), e.g. [FORSIDE] hides 'Aktuelt' in Skema's 'I dag' overview.
 */
object RemotePageKeys {
    const val ALL = "*"

    const val SKEMA = "skema"
    const val BESKEDER = "beskeder"
    const val LEKTIER = "lektier"
    const val OPGAVER = "opgaver"
    const val KARAKTERER = "karakterer"
    const val FRAVAER = "fravaer"
    const val FINDSKEMA = "findskema"
    const val LOKALER = "lokaler"
    const val STUDIEKORT = "studiekort"
    const val STUDIEPLAN = "studieplan"
    const val MODULREGNSKABER = "modulregnskaber"
    const val SPOERGESKEMA = "spoergeskema"
    const val DOKUMENTER = "dokumenter"

    /** forside.aspx, read for 'Aktuelt' (and the 'Brug for dig' islands) in Skema's 'I dag' overview. */
    const val FORSIDE = "forside"

    /** Keys of whole screens: a rule replaces the screen with the "Åbn i Lectio" fallback. */
    val ALL_KEYS: List<String> = listOf(
        SKEMA, BESKEDER, LEKTIER, OPGAVER, KARAKTERER, FRAVAER, FINDSKEMA, LOKALER,
        STUDIEKORT, STUDIEPLAN, MODULREGNSKABER, SPOERGESKEMA, DOKUMENTER,
    )

    /** Keys of a part of a screen: a rule hides only that part. */
    val SECTION_KEYS: List<String> = listOf(FORSIDE)

    /** Extra rule keys that also match a page (the extension calls the schedule feature `schedule`). */
    private val ALIASES: Map<String, Set<String>> = mapOf(SKEMA to setOf("schedule"))

    /** Rule keys that match [pageKey]: the key itself, its aliases and `*`. */
    fun ruleKeysFor(pageKey: String): Set<String> =
        setOf(pageKey, ALL) + ALIASES[pageKey].orEmpty()

    /** Bottom-tab routes ([dk.betterlectio.android.ui.navigation.AppDestination.route]). */
    fun forRoute(route: String?): String? = when (route) {
        "schedule" -> SKEMA
        "messages" -> BESKEDER
        "homework" -> LEKTIER
        "assignments" -> OPGAVER
        else -> null // "more" is gated per sub-page, see forMoreDestination.
    }

    /** Mere sub-pages by `MoreDestination.name`. */
    fun forMoreDestination(name: String?): String? = when (name) {
        "GRADES" -> KARAKTERER
        "ABSENCE" -> FRAVAER
        "DIRECTORY" -> FINDSKEMA
        "ROOMS" -> LOKALER
        "STUDIEKORT" -> STUDIEKORT
        "PLANS" -> STUDIEPLAN
        "MODULE_STATS" -> MODULREGNSKABER
        "QUESTIONNAIRES" -> SPOERGESKEMA
        "DOCUMENTS" -> DOKUMENTER
        else -> null // ROOT, TERM, SETTINGS, REFERRAL and anything new: never gated.
    }

    /**
     * Lectio page (relative to `/lectio/<gymId>/`) shown by "Åbn i Lectio". Read-only pages only.
     * [studentId] is Lectio's numeric elev id.
     */
    fun lectioPath(pageKey: String, studentId: String): String? {
        val elevId = studentId.takeIf { it.isNotBlank() && it.all(Char::isDigit) }
        return when (pageKey) {
            SKEMA -> elevId?.let { "SkemaNy.aspx?type=elev&elevid=$it" }
            BESKEDER -> "beskeder2.aspx"
            LEKTIER -> "material_lektieoversigt.aspx"
            OPGAVER -> "OpgaverElev.aspx"
            KARAKTERER -> elevId?.let { "grades/grade_report.aspx?elevid=$it" }
            FRAVAER -> elevId?.let { "subnav/fravaerelev.aspx?elevid=$it" }
            FINDSKEMA -> "FindSkema.aspx"
            LOKALER -> "FindSkema.aspx?type=lokale"
            STUDIEKORT -> elevId?.let { "Studiekort.aspx?elevid=$it" }
            STUDIEPLAN, MODULREGNSKABER -> "studieplan.aspx"
            SPOERGESKEMA -> "spoergeskema/spoergeskema_rapport.aspx"
            DOKUMENTER -> elevId?.let { "DokumentOversigt.aspx?elevid=$it" }
            FORSIDE -> "forside.aspx"
            else -> null
        }
    }
}
