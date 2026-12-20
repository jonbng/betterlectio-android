package dk.betterlectio.android.core.util

import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The app's "now" for code that has no clock injected (the demo data). Tests pin [clock];
 * production always reads the system clock.
 */
object TimeProvider {
    @Volatile
    var clock: Clock = Clock.systemDefaultZone()

    fun now(): LocalDateTime = LocalDateTime.now(clock)

    fun today(): LocalDate = LocalDate.now(clock)
}
