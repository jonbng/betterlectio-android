package dk.betterlectio.android.core.radar

/**
 * How a page contract failed. The wire names are shared with the extension
 * and iOS (`parser_run` schema 2, `kind`).
 */
enum class HealthKind(val wire: String) {
    /** Lectio shows content, the parser returned nothing. */
    EMPTY("empty"),

    /** Lectio shows a reasonable list, the parser returned under half of it. */
    PARTIAL("partial"),

    /** A required part (columns, a field) is missing. */
    MISSING("missing"),

    /**
     * The last good parse had rows, this one has none, the parser's anchor is gone and Lectio
     * still shows content: most likely a renamed island rather than a real empty page.
     */
    WAS_NONEMPTY("was_nonempty"),
}

/**
 * Verdict of a page contract: [Ok], or a [Failure] with a static check name,
 * a kind and the native count it was compared with. Never personal data.
 */
sealed interface PageHealth {
    data object Ok : PageHealth

    data class Failure(
        /** What was compared, `[a-z0-9_]{1,40}`, e.g. `fravaer_records`. */
        val check: String,
        val kind: HealthKind,
        /** Native count the parse was compared with, or null when no count applies. */
        val nativeRows: Int?,
        /** Legacy flat code kept byte-identical with the extension; null means `${check}_${kind}`. */
        private val legacyReason: String? = null,
    ) : PageHealth {
        init {
            require(CHECK_RE.matches(check)) { "invalid check name" }
        }

        /** Flat reason code, `${check}_${kind}` except for the extension's legacy codes. */
        val reason: String get() = legacyReason ?: "${check}_${kind.wire}"
    }

    companion object {
        val CHECK_RE = Regex("^[a-z0-9_]{1,40}$")
    }
}

/** Minimum native rows before a low parsed count counts as partial (extension parity). */
const val PARTIAL_MIN_NATIVE_ROWS = 4

/** A parse that got less than this share of a reasonable list is partial. */
const val PARTIAL_MIN_SHARE = 0.5

/**
 * The shared coverage rule (extension `coverage()`): fails when Lectio clearly
 * shows content and the parser got nothing, or got under half of a list of at
 * least [PARTIAL_MIN_NATIVE_ROWS] rows. An empty native page always passes, so
 * a student with nothing to show sees the app's empty state.
 */
fun coverage(check: String, parsed: Int, native: Int): PageHealth = when {
    native > 0 && parsed == 0 -> PageHealth.Failure(check, HealthKind.EMPTY, native)
    native >= PARTIAL_MIN_NATIVE_ROWS && parsed < native * PARTIAL_MIN_SHARE ->
        PageHealth.Failure(check, HealthKind.PARTIAL, native)
    else -> PageHealth.Ok
}

internal fun firstFailure(vararg results: PageHealth): PageHealth =
    results.firstOrNull { it is PageHealth.Failure } ?: PageHealth.Ok
