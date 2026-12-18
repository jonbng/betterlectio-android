package dk.betterlectio.android.core.remoteconfig

/**
 * Remote kill switch for the Android app ("Lectio change radar").
 *
 * When Lectio changes a page and a native parser starts showing wrong or empty data, an admin can
 * add a rule (admin "extension-health" page, platform = android) that swaps that page for an
 * "Åbn i Lectio" fallback without a Play release. The config is data only: page keys, a mode,
 * optional version bounds, an optional school list, an optional expiry and an optional message.
 *
 * Safety model (fail open):
 * - Nothing here can make the app do more; a rule can only replace a parsed page with Lectio's own.
 * - A missing RPC (not deployed yet), any error, a timeout or a malformed payload means "no rules"
 *   unless a previous good config is still fresh ([RemoteKillSwitch.MAX_STALE_MS]).
 * - Only rules that explicitly name android are honoured. A rule without a platform is never
 *   applied, so an extension rule can never turn off an Android page by accident.
 * - Any rule field the client cannot evaluate drops that one rule, never the whole config.
 */
enum class RemoteMode(val wire: String) {
    /** Replace the page with the "Åbn i Lectio" fallback. */
    NATIVE("native"),

    /** Explicitly enabled. Never overrides a matching NATIVE rule ("native beats enabled"). */
    ENABLED("enabled"),
    ;

    companion object {
        fun fromWire(value: String): RemoteMode? = entries.firstOrNull { it.wire == value }
    }
}

data class RemoteRule(
    /** Server row id as text (telemetry `rule_id`), null if the server did not send one. */
    val id: String?,
    /** Page key ([RemotePageKeys]) or `*` for every page. */
    val key: String,
    val mode: RemoteMode,
    /** Inclusive lower app version bound, null = none. */
    val minVersion: AppVersion?,
    /** Inclusive upper app version bound, null = none. */
    val maxVersion: AppVersion?,
    /** Epoch millis after which the rule no longer applies, null = no expiry. */
    val expiresAtMs: Long?,
    /** Lectio school ids. Empty = all schools. */
    val schoolIds: Set<Int>,
    /** Optional short Danish text shown on the fallback. */
    val message: String?,
)

data class RemoteConfig(
    /** Config revision (telemetry `rc_rev`), null if the server did not send one. */
    val rev: String?,
    val rules: List<RemoteRule>,
) {
    companion object {
        val EMPTY = RemoteConfig(rev = null, rules = emptyList())
    }
}

/** Dotted numeric version, e.g. `1.0.8`. Build suffixes (`-debug`, `-admin`) are ignored. */
data class AppVersion(val parts: List<Int>) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int {
        val n = maxOf(parts.size, other.parts.size)
        for (i in 0 until n) {
            val a = parts.getOrElse(i) { 0 }
            val b = other.parts.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }
        return 0
    }

    override fun toString(): String = parts.joinToString(".")

    companion object {
        private val STRICT = Regex("""^\d{1,6}(\.\d{1,6}){0,3}$""")
        private val LEADING = Regex("""^\d{1,6}(\.\d{1,6}){0,3}""")

        /** Strict: a rule bound must be a plain dotted version. Anything else is null. */
        fun parseBound(value: String): AppVersion? {
            val trimmed = value.trim()
            if (!STRICT.matches(trimmed)) return null
            return AppVersion(trimmed.split('.').map { it.toInt() })
        }

        /** Lenient: the app's own versionName, e.g. `1.0.8-debug` → `1.0.8`. */
        fun parseAppVersion(versionName: String): AppVersion? {
            val match = LEADING.find(versionName.trim()) ?: return null
            return AppVersion(match.value.split('.').map { it.toInt() })
        }
    }
}
