package dk.betterlectio.android.feature.directory

import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Rich BetterLectio student profile fields from Supabase `students`.
 * Lectio directory identity remains the fallback when this is null / inactive.
 */
data class StudentProfile(
    val id: String,
    val name: String? = null,
    val description: String? = null,
    val instagram: String? = null,
    val birthdate: String? = null,
    val showBirthday: Boolean = false,
    val customPfpUrl: String? = null,
    val lectioPfpUrl: String? = null,
    val className: String? = null,
    val lastSeenAt: String? = null,
    val extensionInstalledAt: String? = null,
    val extensionUninstalledAt: String? = null,
    val appInstalledAt: String? = null,
    /** Scraped Lectio first name from `students.lectio_first_name`; used only for the name-protection check. */
    val lectioFirstName: String? = null,
) {
    /** Matches extension ProfilePage: active heartbeat/install or app installed. */
    val hasBetterLectio: Boolean
        get() = isActiveStudent() || !appInstalledAt.isNullOrBlank()

    fun displayName(fallback: String): String {
        val preferred = name?.trim().orEmpty()
        return preferred.ifBlank { fallback }
    }

    fun pictureUrl(fallback: String?): String? {
        val custom = customPfpUrl?.trim().orEmpty()
        if (custom.isNotEmpty()) return custom
        // Ordinary school portraits stay on Lectio and use the authenticated
        // avatar loader. lectioPfpUrl is retained only for wire compatibility.
        return fallback?.takeIf { it.isNotBlank() }
    }

    /**
     * Name protection (navnebeskyttelse, feedback 0da63f53): drop the Supabase
     * name and custom picture unless Lectio itself shows this viewer the
     * student's real name. The viewer's own profile is always allowed.
     */
    fun guardedFor(lectioName: String?, isOwnProfile: Boolean = false): StudentProfile {
        if (isOwnProfile || NameProtection.canUseSupabaseIdentity(lectioFirstName, lectioName)) return this
        return copy(name = null, customPfpUrl = null, lectioPfpUrl = null)
    }

    fun formattedBirthday(): String? {
        if (!showBirthday) return null
        val raw = birthdate?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return formatDanishBirthdate(raw)
    }

    private fun isActiveStudent(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!extensionUninstalledAt.isNullOrBlank()) return false
        val ts = lastSeenAt ?: extensionInstalledAt ?: return false
        val parsed = runCatching { Instant.parse(ts).toEpochMilli() }.getOrNull() ?: return false
        return nowMs - parsed <= ACTIVE_WINDOW_MS
    }

    companion object {
        const val ACTIVE_WINDOW_DAYS = 14L
        private val ACTIVE_WINDOW_MS = TimeUnit.DAYS.toMillis(ACTIVE_WINDOW_DAYS)
    }
}

/**
 * Port of the extension's `canUseSupabaseIdentity` (lib/supabase/student-lookup.ts).
 *
 * Lectio withholds a name-protected student's name from other students.
 * BetterLectio may only restyle a name Lectio shows this viewer, never fill one
 * in from Supabase. This does not rely on Lectio's exact placeholder markup: a
 * Supabase identity is used only when the name Lectio rendered is a real name
 * and, when the student's scraped Lectio first name is known, contains it.
 */
object NameProtection {
    private val WITHHELD_NAME = Regex(
        "navne\\s*beskyt|beskyttet|skjult|anonym|hemmelig|^\\s*(ukendt|elev|unknown|n/a)\\s*$",
        RegexOption.IGNORE_CASE,
    )
    private val TOKEN_SPLIT = Regex("[^\\p{L}\\p{N}]+")
    private val DANISH = java.util.Locale.forLanguageTag("da")

    internal fun nameTokens(value: String?): List<String> =
        value.orEmpty().lowercase(DANISH).split(TOKEN_SPLIT).filter { it.isNotEmpty() }

    /** True when the name Lectio rendered is missing or a placeholder rather than a real name. */
    fun isLectioNameWithheld(lectioName: String?): Boolean {
        val trimmed = lectioName?.trim().orEmpty()
        if (trimmed.isEmpty()) return true
        if (trimmed.none { it.isLetter() }) return true
        return WITHHELD_NAME.containsMatchIn(trimmed)
    }

    fun canUseSupabaseIdentity(lectioFirstName: String?, lectioName: String?): Boolean {
        if (isLectioNameWithheld(lectioName)) return false
        val firstToken = nameTokens(lectioFirstName).firstOrNull() ?: return true
        return firstToken in nameTokens(lectioName)
    }
}

object InstagramHandles {
    fun normalize(value: String?): String? {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        var handle = trimmed
        val urlMatch = Regex(
            """(?:https?://)?(?:www\.)?instagram\.com/([^/?#]+)""",
            RegexOption.IGNORE_CASE,
        ).find(handle)
        if (urlMatch != null) {
            handle = urlMatch.groupValues[1]
        }

        handle = handle.replace(Regex("^@+"), "")
            .replace(Regex("^/+|/+$"), "")
            .trim()
        return handle.takeIf { it.isNotEmpty() }
    }

    fun format(value: String?): String {
        val handle = normalize(value) ?: return ""
        return "@$handle"
    }

    fun profileUrl(value: String?): String? {
        val handle = normalize(value) ?: return null
        return "https://instagram.com/$handle"
    }
}

/** Extension parity: `12. maj 2008` style. */
fun formatDanishBirthdate(isoDate: String): String {
    val months = listOf(
        "jan", "feb", "mar", "apr", "maj", "jun",
        "jul", "aug", "sep", "okt", "nov", "dec",
    )
    val parts = isoDate.trim().split('-')
    if (parts.size < 3) return isoDate
    val year = parts[0]
    val month = parts[1].toIntOrNull() ?: return isoDate
    val day = parts[2].toIntOrNull() ?: return isoDate
    val monthName = months.getOrNull(month - 1) ?: parts[1]
    return "$day. $monthName $year"
}
