package dk.betterlectio.android.core.lectio.session

/**
 * Every time budget that decides when the app may talk to Lectio on a stored session.
 *
 * Background: Lectio's short `ASP.NET_SessionId` idles out after ~60 minutes. The next
 * request after that makes Lectio consume `autologinkeyV2` and answer with a new one. That
 * rotation is the only moment a session can be lost (a lost response, a killed process or a
 * parallel request leaves the device with a consumed key), so it should happen while the
 * student is looking at the app, not at 05:00 when a phone leaves Doze.
 */
object SessionTimings {
    private const val MINUTE_MS = 60_000L
    private const val HOUR_MS = 60 * MINUTE_MS
    private const val DAY_MS = 24 * HOUR_MS

    /** Lectio's SessionHelper warns at 50 min and expires at ~60 min of inactivity. */
    const val STALE_AFTER_MS = 50 * MINUTE_MS

    /**
     * A background request may rotate the key once the last rotation is this old. Lectio
     * forgets an autologin key after ~7 days without use (opens after 7.0 days idle are lost
     * 23 % of the time, after 7.5+ days 75-100 %), so one keep-alive every ~5 days keeps it.
     */
    const val BUDGET_ROTATION_AFTER_MS = 5 * DAY_MS

    /** At most one background keep-alive attempt per this window, successful or not. */
    const val BUDGET_ATTEMPT_GUARD_MS = 20 * HOUR_MS

    /** A rotation marker older than this was left behind by a process that died mid-request. */
    const val ROTATION_INTERRUPTED_AFTER_MS = 2 * MINUTE_MS

    /** Loss classification: Lectio ends an autologin login after roughly 30 days. */
    const val LIFETIME_LOSS_AFTER_DAYS = 29.0

    /** Loss classification: no verified answer for this long means the key idled out. */
    const val INACTIVE_LOSS_AFTER_MS = (6.9 * DAY_MS).toLong()

    /** Telemetry: at most one `session_bg_gate` event per decision per this window. */
    const val GATE_EVENT_MIN_INTERVAL_MS = HOUR_MS

    const val DAY_MILLIS = DAY_MS
}
