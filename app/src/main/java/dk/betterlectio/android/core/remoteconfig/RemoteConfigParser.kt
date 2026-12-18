package dk.betterlectio.android.core.remoteconfig

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Validates the untrusted `get_app_remote_config('android', <version>)` payload.
 *
 * Expected shape (the same rule vocabulary as the extension's `rules2`):
 * ```
 * { "rev": "2026-12-18T10:00:00Z",
 *   "rules":  [ ... ], "scopedRules": [ ... ], "rules2": [ ... ] }
 * rule = { "id": 12, "key": "fravaer", "mode": "native", "platform": "android",
 *          "minVersion": "1.0.0", "maxVersion": "1.0.9", "expiresAt": "2026-12-20T00:00:00+00:00",
 *          "schoolIds": [94], "requires": ["platform", "expires"], "message": "…" }
 * ```
 * All three arrays are optional and read the same way. Rules are validated one by one: anything
 * the client cannot fully evaluate drops that rule (guessing could widen a targeted rule). The
 * whole payload is [Result.Malformed] only when it is not a JSON object or an array field is not an
 * array.
 */
object RemoteConfigParser {

    const val PLATFORM = "android"

    /**
     * Capabilities a rule may name in `requires` (same names as the extension). A rule naming
     * anything else is dropped. Only add a name here together with the code that honours it.
     */
    val CAPABILITIES: Set<String> = setOf("versions", "schools", "platform", "expires")

    const val MAX_RULES = 200
    const val MAX_BODY_CHARS = 64 * 1024
    private const val MAX_MESSAGE = 200
    private const val MAX_SCHOOL_IDS = 500

    private val KEY_RE = Regex("""^(\*|[a-z0-9][a-z0-9:_-]{0,63})$""")
    private val RULE_ID_RE = Regex("""^[A-Za-z0-9_-]{1,64}$""")
    private val REV_RE = Regex("""^[A-Za-z0-9:.+_-]{1,64}$""")
    private val CAPABILITY_RE = Regex("""^[a-z0-9-]{1,32}$""")
    private val SCHOOL_ID_RE = Regex("""^\d{1,6}$""")

    private val json = Json { isLenient = false }

    sealed interface Result {
        data class Parsed(val config: RemoteConfig, val droppedRules: Int) : Result
        data class Malformed(val reason: String) : Result
    }

    fun parse(body: String): Result {
        if (body.length > MAX_BODY_CHARS) return Result.Malformed("too_large")
        // kotlinx.serialization reads some bare words (e.g. an HTML error page) as a literal.
        val first = body.trimStart().firstOrNull()
        if (first == null || first !in "{[\"-0123456789tfn") return Result.Malformed("not_json")
        val root = try {
            json.parseToJsonElement(body)
        } catch (_: Exception) {
            return Result.Malformed("not_json")
        }
        return parse(root)
    }

    fun parse(root: JsonElement): Result {
        if (root !is JsonObject) return Result.Malformed("not_object")
        val rules = mutableListOf<RemoteRule>()
        var dropped = 0
        for (field in listOf("rules", "scopedRules", "rules2")) {
            val value = root[field] ?: continue
            if (value is JsonNull) continue
            if (value !is JsonArray) return Result.Malformed("${field}_not_array")
            for (item in value.take(MAX_RULES)) {
                val rule = parseRule(item)
                // A scoped rule without schools is malformed, never "all schools".
                if (rule == null || (field == "scopedRules" && rule.schoolIds.isEmpty())) {
                    dropped++
                } else {
                    rules += rule
                }
            }
            dropped += (value.size - MAX_RULES).coerceAtLeast(0)
        }
        val rev = token(root["rev"], REV_RE)
        return Result.Parsed(RemoteConfig(rev = rev, rules = rules), dropped)
    }

    /** Null = drop this rule. */
    internal fun parseRule(item: JsonElement): RemoteRule? {
        if (item !is JsonObject) return null

        // Platform must explicitly name android. No platform = not ours (never a global rule).
        if (!namesAndroid(item)) return null

        val key = string(item["key"])?.lowercase(Locale.ROOT) ?: return null
        if (!KEY_RE.matches(key)) return null
        val mode = string(item["mode"])?.let(RemoteMode::fromWire) ?: return null

        val requires = requires(item["requires"]) ?: return null
        if (!CAPABILITIES.containsAll(requires)) return null

        val minVersion = bound(item["minVersion"]) ?: return null
        val maxVersion = bound(item["maxVersion"]) ?: return null
        if (minVersion.value != null && maxVersion.value != null && minVersion.value > maxVersion.value) return null

        val expires = expiry(item["expiresAt"] ?: item["expires_at"]) ?: return null
        val schoolIds = schoolIds(item["schoolIds"]) ?: return null

        val message = string(item["message"])
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.take(MAX_MESSAGE)

        return RemoteRule(
            id = token(item["id"], RULE_ID_RE),
            key = key,
            mode = mode,
            minVersion = minVersion.value,
            maxVersion = maxVersion.value,
            expiresAtMs = expires.value,
            schoolIds = schoolIds,
            message = message,
        )
    }

    private fun namesAndroid(item: JsonObject): Boolean {
        val platform = item["platform"]
        if (platform != null && platform !is JsonNull) {
            val value = string(platform)?.trim()?.lowercase(Locale.ROOT) ?: return false
            return value == PLATFORM
        }
        val platforms = item["platforms"] as? JsonArray ?: return false
        return platforms.any { string(it)?.trim()?.lowercase(Locale.ROOT) == PLATFORM }
    }

    /** Wrapper so "absent" (value = null) and "malformed" (wrapper = null) differ. */
    private data class Opt<T>(val value: T?)

    private fun bound(element: JsonElement?): Opt<AppVersion>? {
        if (element == null || element is JsonNull) return Opt(null)
        val text = string(element) ?: return null
        if (text.isBlank()) return Opt(null)
        return AppVersion.parseBound(text)?.let { Opt(it) }
    }

    private fun expiry(element: JsonElement?): Opt<Long>? {
        if (element == null || element is JsonNull) return Opt(null)
        val text = string(element)?.trim() ?: return null
        if (text.isEmpty()) return Opt(null)
        if (text.length > 40) return null
        return parseInstantMs(text)?.let { Opt(it) }
    }

    internal fun parseInstantMs(text: String): Long? {
        runCatching { return OffsetDateTime.parse(text, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant().toEpochMilli() }
        runCatching { return Instant.parse(text).toEpochMilli() }
        // Postgres text form: "2026-12-20 10:00:00+00" / "+00:00".
        runCatching {
            val normalized = text.replaceFirst(' ', 'T').let {
                if (Regex("""[+-]\d{2}$""").containsMatchIn(it)) "$it:00" else it
            }
            return OffsetDateTime.parse(normalized, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant().toEpochMilli()
        }
        return null
    }

    private fun schoolIds(element: JsonElement?): Set<Int>? {
        if (element == null || element is JsonNull) return emptySet()
        if (element !is JsonArray || element.size > MAX_SCHOOL_IDS) return null
        val out = LinkedHashSet<Int>()
        for (item in element) {
            val primitive = item as? JsonPrimitive ?: return null
            val text = primitive.content.trim()
            if (!SCHOOL_ID_RE.matches(text)) return null
            val id = text.toInt()
            if (id <= 0) return null
            out += id
        }
        return out
    }

    private fun requires(element: JsonElement?): Set<String>? {
        if (element == null || element is JsonNull) return emptySet()
        if (element !is JsonArray || element.size > 16) return null
        val out = LinkedHashSet<String>()
        for (item in element) {
            val cap = string(item)?.trim()?.lowercase(Locale.ROOT) ?: return null
            if (!CAPABILITY_RE.matches(cap)) return null
            out += cap
        }
        return out
    }

    /** Ids and revs only go into telemetry: strict charset, else null. */
    private fun token(element: JsonElement?, re: Regex): String? {
        val primitive = element as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        val text = if (primitive.isString) {
            primitive.content.trim()
        } else {
            // Numbers only (a bare true/false is not an id).
            primitive.longOrNull?.toString() ?: return null
        }
        return text.takeIf { re.matches(it) }
    }

    private fun string(element: JsonElement?): String? {
        val primitive = element as? JsonPrimitive ?: return null
        if (primitive is JsonNull || !primitive.isString) return null
        return primitive.content
    }
}
