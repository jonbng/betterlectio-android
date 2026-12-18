package dk.betterlectio.android.core.lectio.session

/**
 * Names the likely reason behind an involuntary session loss, for `auth_session_lost` and for
 * the copy android-session-ux shows on the login screen. Pure; first match wins.
 */
object SessionLossClassifier {

    enum class LossKind(val wire: String) {
        /** The login reached Lectio's ~30-day autologin lifetime. */
        LIFETIME("lifetime"),

        /** The key idled out: Lectio had not answered for about a week. */
        INACTIVE("inactive"),

        /** Lectio revoked the key (reuse detector) or bounced us to the UniLogin broker. */
        REVOKED("revoked"),

        UNKNOWN("unknown"),
        ;

        companion object {
            fun fromWire(value: String?): LossKind? = entries.firstOrNull { it.wire == value }
        }
    }

    fun classify(
        sessionAgeDays: Double?,
        msSinceLastVerified: Long?,
        autologinRevoked: Boolean,
        brokerRedirect: Boolean,
    ): LossKind = when {
        sessionAgeDays != null && sessionAgeDays >= SessionTimings.LIFETIME_LOSS_AFTER_DAYS -> LossKind.LIFETIME
        msSinceLastVerified != null && msSinceLastVerified >= SessionTimings.INACTIVE_LOSS_AFTER_MS -> LossKind.INACTIVE
        autologinRevoked || brokerRedirect -> LossKind.REVOKED
        else -> LossKind.UNKNOWN
    }
}
