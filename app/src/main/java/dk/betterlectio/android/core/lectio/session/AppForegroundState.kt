package dk.betterlectio.android.core.lectio.session

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.SystemClock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Is the student looking at the app right now? Counted from activity lifecycle callbacks
 * (registered once in `BetterLectioApp.onCreate`), so WorkManager runs, the Wear listener and
 * other background entry points see `isForeground == false`.
 *
 * An activity counts from `onCreate` (MainActivity starts the cold-start probe there, before
 * `onStart`) until `onStop`; a configuration-change recreate is not a new foreground entry.
 *
 * Until [register] runs (plain JVM tests that construct the engine directly) the state reports
 * foreground, which keeps the engine's historic behaviour.
 */
@Singleton
class AppForegroundState internal constructor(
    private val elapsedRealtime: () -> Long,
) : Application.ActivityLifecycleCallbacks {

    @Inject
    constructor() : this({ SystemClock.elapsedRealtime() })

    /** Elapsed-realtime clock value when this process created the state (≈ process start). */
    val processStartedAt: Long = elapsedRealtime()

    private val lock = Any()
    private var observing = false
    private var started = 0
    private val createdNotStarted = HashSet<Int>()
    private var changingConfigurations = false
    private var entries = 0
    private var lastEnteredAt: Long? = null

    val isForeground: Boolean
        get() = synchronized(lock) {
            !observing || started > 0 || createdNotStarted.isNotEmpty() || changingConfigurations
        }

    /** How many times the app came to the foreground in this process (0 = background-only). */
    val foregroundEntriesThisProcess: Int
        get() = synchronized(lock) { entries }

    /** Elapsed-realtime clock value of the latest foreground entry, null if none yet. */
    val lastForegroundEnteredAt: Long?
        get() = synchronized(lock) { lastEnteredAt }

    /** Seconds since the app last came to the foreground in this process, null if never. */
    fun secondsSinceOpen(): Long? = lastForegroundEnteredAt?.let { (elapsedRealtime() - it) / 1_000 }

    fun register(application: Application) {
        startObserving()
        application.registerActivityLifecycleCallbacks(this)
    }

    internal fun startObserving() = synchronized(lock) { observing = true }

    internal fun activityCreated(key: Int) = synchronized(lock) {
        enterIfIdle()
        createdNotStarted += key
    }

    internal fun activityStarted(key: Int) = synchronized(lock) {
        val wasPending = createdNotStarted.remove(key)
        if (!wasPending) enterIfIdle()
        started++
        changingConfigurations = false
    }

    internal fun activityStopped(isChangingConfigurations: Boolean) = synchronized(lock) {
        started = (started - 1).coerceAtLeast(0)
        if (isChangingConfigurations) changingConfigurations = true
    }

    internal fun activityDestroyed(key: Int) {
        // finish() inside onCreate (trampolines) never reaches onStart.
        synchronized(lock) { createdNotStarted.remove(key) }
    }

    private fun enterIfIdle() {
        if (started == 0 && createdNotStarted.isEmpty() && !changingConfigurations) {
            entries++
            lastEnteredAt = elapsedRealtime()
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) =
        activityCreated(System.identityHashCode(activity))

    override fun onActivityStarted(activity: Activity) = activityStarted(System.identityHashCode(activity))

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) = activityStopped(activity.isChangingConfigurations)

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) = activityDestroyed(System.identityHashCode(activity))
}
