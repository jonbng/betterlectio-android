package dk.betterlectio.android.core.remoteconfig

/** Who is looking at the page, for rule evaluation. */
data class RemoteRuleContext(
    /** Parsed app version; null = unknown (then any rule with a version bound is skipped). */
    val appVersion: AppVersion?,
    /** Lectio school id of the signed-in student; null = unknown (school-scoped rules skipped). */
    val schoolId: Int?,
    val nowMs: Long,
)

/**
 * Pure rule evaluation. Every check fails open: when a bound cannot be evaluated the rule is
 * skipped, so the page keeps rendering natively-parsed content.
 */
object RemoteRuleMatcher {

    fun applies(rule: RemoteRule, context: RemoteRuleContext): Boolean {
        val expires = rule.expiresAtMs
        if (expires != null && context.nowMs >= expires) return false

        if (rule.minVersion != null || rule.maxVersion != null) {
            val version = context.appVersion ?: return false
            if (rule.minVersion != null && version < rule.minVersion) return false
            if (rule.maxVersion != null && version > rule.maxVersion) return false
        }

        if (rule.schoolIds.isNotEmpty()) {
            val school = context.schoolId ?: return false
            if (school !in rule.schoolIds) return false
        }
        return true
    }

    /**
     * The NATIVE rule that turns [pageKey] off, or null to render normally. An exact key wins
     * over an alias, which wins over `*`; "native beats enabled" (an ENABLED rule never hides a
     * matching NATIVE one).
     */
    fun nativeRuleFor(config: RemoteConfig, pageKey: String, context: RemoteRuleContext): RemoteRule? {
        val keys = RemotePageKeys.ruleKeysFor(pageKey)
        val matching = config.rules.filter {
            it.mode == RemoteMode.NATIVE && it.key in keys && applies(it, context)
        }
        return matching.minByOrNull {
            when (it.key) {
                pageKey -> 0
                RemotePageKeys.ALL -> 2
                else -> 1
            }
        }
    }
}
