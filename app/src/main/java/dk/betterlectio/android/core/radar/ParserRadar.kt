package dk.betterlectio.android.core.radar

import android.content.Context
import dk.betterlectio.android.core.model.Student
import dk.betterlectio.android.core.result.AppError
import dk.betterlectio.android.core.result.AppResult
import timber.log.Timber
import java.time.LocalDate
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * Repository hook for the Lectio change radar on Android.
 *
 * After a fresh page fetch, a repository parses through [parse]. The parse
 * itself runs inline as before. Judging it (a second Jsoup parse of the page
 * plus the contract) and sending `parser_run` happen on one low-priority
 * background thread, so a page load never waits for telemetry. A parser
 * exception becomes [AppError.Parsing] (code `parsing`) instead of crashing
 * the screen, and is reported as outcome `error`, kind `threw`.
 *
 * Contracts don't block content: the app shows what it parsed and reports a
 * failed contract as outcome `error` (see [RadarOutcome]). The one exception
 * is a write derived from a parse: [judge] lets the schedule sync skip a week
 * whose parse is clearly missing lessons ([ParserRunVerdict.missesContent]).
 *
 * Reporting is skipped for demo students, admin builds and when PostHog is
 * not configured; judging still works.
 */
object ParserRadar {

    private class Config(
        val store: RadarStore,
        val appVersion: String,
        val capture: (Map<String, Any>) -> Unit,
    )

    @Volatile
    private var config: Config? = null

    @Volatile
    private var sampler: ParserRunSampler? = null

    private val background: Executor = ThreadPoolExecutor(
        1, 1, 30, TimeUnit.SECONDS,
        // A few pages at most: each queued task holds one page of HTML.
        LinkedBlockingQueue(8),
        { runnable -> Thread(runnable, "parser-radar").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } },
        ThreadPoolExecutor.DiscardPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    @Volatile
    private var executor: Executor = background

    @Volatile
    private var today: () -> String = { LocalDate.now().toString() }

    /** Called once from AppAnalytics.configure when PostHog is set up. */
    fun configure(context: Context, appVersion: String, capture: (Map<String, Any>) -> Unit) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        install(
            store = object : RadarStore {
                override fun getString(key: String): String? = prefs.getString(key, null)
                override fun putString(key: String, value: String) {
                    prefs.edit().putString(key, value).apply()
                }
            },
            appVersion = appVersion,
            capture = capture,
        )
    }

    internal fun install(
        store: RadarStore,
        appVersion: String,
        capture: (Map<String, Any>) -> Unit,
        executor: Executor = background,
        today: () -> String = { LocalDate.now().toString() },
    ) {
        this.executor = executor
        this.today = today
        sampler = ParserRunSampler(store)
        config = Config(store, appVersion, capture)
    }

    /** Test-only: stop reporting and restore the background executor. */
    internal fun reset() {
        config = null
        sampler = null
        executor = background
        today = { LocalDate.now().toString() }
    }

    /**
     * Parse a freshly fetched page and judge the result in the background.
     * Returns the parsed data, or [AppError.Parsing] when the parser threw.
     * Set [judge] to false when the caller judges itself with [judge] (the
     * schedule, whose sync needs the verdict).
     */
    fun <T> parse(
        layout: RadarLayout,
        html: String,
        student: Student,
        input: (T) -> RadarInput,
        judge: Boolean = true,
        parser: (String) -> T,
    ): AppResult<T> {
        val data = try {
            parser(html)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w("Parser threw on %s", layout.wire)
            submit { report(student, ParserRunEvaluator.threw(layout, lectioVersionOf(html))) }
            return AppResult.Failure(AppError.Parsing("Kunne ikke læse siden fra Lectio", e))
        }
        if (judge) {
            submit {
                val radarInput = input(data)
                report(student, ParserRunEvaluator.evaluate(radarInput, html))
            }
        }
        return AppResult.Success(data)
    }

    /**
     * Judge and report now, on the caller's thread. For callers already off
     * the main thread that need the verdict. Never throws.
     */
    fun judge(html: String, student: Student, input: RadarInput): ParserRunVerdict {
        val verdict = ParserRunEvaluator.evaluate(input, html)
        report(student, verdict)
        return verdict
    }

    private fun submit(task: () -> Unit) {
        try {
            executor.execute {
                try {
                    task()
                } catch (e: Exception) {
                    Timber.w("Parser radar task failed")
                }
            }
        } catch (e: Exception) {
            // Rejected (shutting down): telemetry is best effort.
        }
    }

    private fun lectioVersionOf(html: String): String? = try {
        HtmlSignals.lectioVersion(org.jsoup.Jsoup.parse(html))
    } catch (e: Exception) {
        null
    }

    private fun report(student: Student, verdict: ParserRunVerdict) {
        if (!verdict.isOk) {
            Timber.i(
                "parser_run %s %s %s/%s",
                verdict.layout.wire, verdict.outcome.wire, verdict.check.orEmpty(), verdict.kind.orEmpty(),
            )
        }
        val config = config ?: return
        val sampler = sampler ?: return
        if (student.isDemo) return
        try {
            val rate = sampler.decide(verdict, scope = student.id, day = today()) ?: return
            config.capture(ParserRunEvent.properties(verdict, config.appVersion, student.gymId, rate))
        } catch (e: Exception) {
            // Telemetry is best effort.
        }
    }

    private const val PREFS = "parser_radar"
}
