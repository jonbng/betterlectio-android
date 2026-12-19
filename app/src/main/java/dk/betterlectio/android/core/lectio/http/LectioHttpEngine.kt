package dk.betterlectio.android.core.lectio.http

import dk.betterlectio.android.BuildConfig
import dk.betterlectio.android.core.lectio.cookie.CookieHeaderBuilder
import dk.betterlectio.android.core.lectio.cookie.LectioCookieJar
import dk.betterlectio.android.core.lectio.model.FetchPriority
import dk.betterlectio.android.core.lectio.model.LectioCredentials
import dk.betterlectio.android.core.lectio.model.LectioError
import dk.betterlectio.android.core.lectio.model.LectioRequest
import dk.betterlectio.android.core.lectio.model.LectioResponse
import dk.betterlectio.android.core.lectio.scrape.LectioHtml
import dk.betterlectio.android.core.analytics.SessionTelemetry
import dk.betterlectio.android.core.lectio.scrape.LectioUrls
import dk.betterlectio.android.core.lectio.session.AppForegroundState
import dk.betterlectio.android.core.lectio.session.BackgroundSessionPolicy
import dk.betterlectio.android.core.lectio.session.BackgroundSessionPolicy.Decision
import dk.betterlectio.android.core.lectio.session.CredentialStore
import dk.betterlectio.android.core.lectio.session.InMemorySessionActivityStore
import dk.betterlectio.android.core.lectio.session.SessionActivityStore
import dk.betterlectio.android.core.lectio.session.SessionEvents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import timber.log.Timber
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlin.random.Random

/**
 * Core Lectio HTTP loop: serial + cooldown, manual redirects, cookie merge, retries.
 *
 * ## Session lock (why everything here is serial)
 * Lectio's `autologinkeyV2` is a rotating, single-use credential. When the short
 * `ASP.NET_SessionId` has idled out (~60 min), the next request makes Lectio consume the
 * autologin key, open a new session and answer with a *new* key. If any request presents the
 * consumed key afterwards — a parallel request that read the jar before the rotation, a
 * silent transport retry, a replay after a lost response — Lectio's reuse detector answers
 * `autologinkeyV2=` (empty) and revokes the login everywhere: the user has to redo MitID.
 *
 * So: [PriorityRequestLimiter] is a global session lock (exactly one Lectio request in flight),
 * every attempt re-reads the credential store inside the lock (and is not sent at all when the
 * store is empty or the session changed while it waited), every hop's `Set-Cookie` is
 * persisted synchronously before the lock is released, and the attempt itself is
 * [NonCancellable] so a cancelled caller cannot abandon a response that carries a rotation.
 * The only other Lectio traffic (Coil images, [LectioAuthInterceptor]) never carries the
 * autologin key.
 *
 * ## Background gate
 * A rotation is the one moment a session can be lost, so it should happen while the student is
 * looking at the app. In the background ([AppForegroundState]) a request on a stale session is
 * deferred ([LectioError.BackgroundDeferred], nothing sent), except for one keep-alive about
 * every 5 days ([BackgroundSessionPolicy]) that keeps the key from hitting Lectio's ~7-day
 * expiry. Every likely-rotating request leaves a durable in-flight marker until its answer is
 * stored; a marker found later means the process died mid-rotation.
 *
 * ## Death verdicts
 * Only a canonical page of the student's own school ([LectioUrlKind]) may declare the session
 * dead. A login page, broker bounce or 401/403 elsewhere triggers one canonical probe; if the
 * probe is fine, only the original request fails.
 *
 * ## Write safety (never double-send)
 * Only [LectioRequest.idempotent] requests (GET/HEAD, plus navigation postbacks that opt in)
 * are re-sent after a timeout, dropped connection, robot page or 5xx. For a write (POST that
 * sends a message, saves a reason, …) any of those means Lectio may already have applied it,
 * so the engine throws [LectioError.WriteOutcomeUnknown] instead and the UI verifies before
 * offering a retry. A POST that Lectio demonstrably *rejected* for auth reasons on its first
 * hop (302 to login/UniLogin, 401/403) is reported as a session anomaly and never re-sent.
 *
 * iOS parity: LectioHTTPClient.performRequest / performSingleAttempt
 */
data class LectioEngineResult(
    val response: LectioResponse,
    val credentials: LectioCredentials,
)

@Singleton
class LectioHttpEngine @Inject constructor(
    @param:Named("lectio") private val client: OkHttpClient,
    private val credentialStore: CredentialStore,
    private val sessionEvents: SessionEvents,
    private val limiter: PriorityRequestLimiter,
    private val activityStore: SessionActivityStore = InMemorySessionActivityStore(),
    /** Unregistered (plain JVM tests) it reports foreground, i.e. the historic behaviour. */
    private val foregroundState: AppForegroundState =
        AppForegroundState(elapsedRealtime = { System.nanoTime() / 1_000_000 }),
    private val telemetry: SessionTelemetry = SessionTelemetry(),
) {
    private val maxRedirects = 5
    private val maxAttempts = 3

    suspend fun execute(
        request: LectioRequest,
        initialCredentials: LectioCredentials,
    ): LectioEngineResult = withContext(Dispatchers.IO) {
        // Retained across InvalidCredentials retries so Set-Cookie rotations during a failed
        // login probe (studentId == null) are not discarded (iOS keychain re-read only helps
        // when studentId is already known).
        var currentCredentials = initialCredentials
        var lastError: LectioError = LectioError.Unknown("No response")
        // Work queued before a logout, an expiry or a new login must never be sent: it would
        // present a dead key, or write the old session's cookies over the new login's.
        val generationAtStart = sessionEvents.sessionGeneration
        val signals = AttemptSignals(generationAtStart)
        val studentIdForActivity = request.studentId
        val lastVerifiedAtStart = studentIdForActivity?.let { activityStore.lastVerifiedAtMs(it) }
        val staleAtStart = studentIdForActivity != null &&
            SessionActivityStore.isLikelyStale(lastVerifiedAtStart)

        // Background gate, first pass: fail fast without queueing behind other requests.
        if (studentIdForActivity != null && decideBackground(studentIdForActivity) == Decision.Defer) {
            telemetry.gate(SessionTelemetry.GateDecision.DEFERRED, SessionTelemetry.GateOutcome.OK)
            throw LectioError.BackgroundDeferred
        }

        var attemptIndex = 0
        while (attemptIndex < maxAttempts) {
            val attempt = attemptIndex
            attemptIndex++
            try {
                return@withContext limiter.withPermit(request.priority) {
                    val admission = studentIdForActivity?.let { admit(it, generationAtStart) }
                    // Inside the lock the store is the only truth: no fallback to the caller's
                    // snapshot, which may hold a key that an earlier request already rotated.
                    val fresh = if (studentIdForActivity != null) {
                        credentialStore.loadCredentials(studentIdForActivity)
                            ?.takeIf { it.autologinkey.isNotEmpty() }
                            ?: throw LectioError.MissingCookies
                    } else {
                        currentCredentials
                    }
                    // A stale session means this request will make Lectio rotate the
                    // autologin key. Never abandon it half-way: the rotated cookies must be
                    // merged and persisted even if the caller has gone away.
                    val outcome = try {
                        withContext(NonCancellable) {
                            try {
                                admission?.takeIf { it.likelyRotating }?.let {
                                    activityStore.markRotationInFlight(
                                        studentIdForActivity,
                                        System.currentTimeMillis(),
                                        budgetRotation = it.decision == Decision.AllowBudgetRotation,
                                    )
                                }
                                performSingleAttempt(request, fresh, signals)
                            } finally {
                                // Reached only after every hop was merged and persisted. A
                                // process killed in between leaves the marker behind.
                                if (admission?.likelyRotating == true) {
                                    activityStore.clearRotationInFlight(studentIdForActivity)
                                }
                            }
                        }
                    } catch (e: Exception) {
                        admission?.report(SessionTelemetry.GateOutcome.FAILED)
                        throw e
                    }
                    when (outcome) {
                        is SingleAttemptOutcome.Success -> {
                            currentCredentials = outcome.credentials
                            studentIdForActivity?.let {
                                activityStore.markVerified(it)
                                // The interrupted rotation (if any) did not cost the session.
                                if (activityStore.rotationInterruptedPending(it)) {
                                    activityStore.setRotationInterruptedPending(it, false)
                                }
                            }
                            admission?.report(SessionTelemetry.GateOutcome.OK)
                            LectioEngineResult(outcome.response, outcome.credentials)
                        }
                        is SingleAttemptOutcome.Failure -> {
                            currentCredentials = outcome.credentials
                            admission?.report(SessionTelemetry.GateOutcome.FAILED)
                            throw AttemptFailure(
                                outcome.error,
                                outcome.detectionSource,
                                outcome.mayHaveLanded,
                            )
                        }
                    }
                }
            } catch (failure: AttemptFailure) {
                if (failure.mayHaveLanded) {
                    // Lectio accepted (or may have accepted) the write before things went
                    // wrong. Re-sending could double-post; let the caller verify instead.
                    Timber.w("Write outcome unknown after %s — not retrying", failure.error)
                    throw LectioError.WriteOutcomeUnknown(
                        reason = failure.detectionSource ?: failure.error.javaClass.simpleName,
                        cause = failure.error,
                    )
                }
                val sessionAnomaly = request.studentId != null &&
                    (failure.error is LectioError.InvalidCredentials || failure.error is LectioError.SessionExpired)
                if (sessionAnomaly) {
                    val studentId = request.studentId!!
                    val trigger = failure.detectionSource ?: "http_invalid_credentials"
                    val ownGymId = ownGymId(studentId)
                    // A login page, a broker bounce or a 401/403 on a document, an image or
                    // another school's page says nothing about our session. Only a canonical
                    // page of the student's own school may decide that the login is dead.
                    // `autologinkeyV2=` (empty) is Lectio's own verdict wherever it comes from.
                    if (!signals.autologinRevoked && !LectioUrlKind.isCanonical(request.url, ownGymId)) {
                        throw confirmWithCanonicalProbe(request, ownGymId!!, studentId, trigger)
                    }
                    // Canonical anomaly: the session is gone. There is no "retry without
                    // ASP.NET_SessionId" recovery any more: it presents the same key again,
                    // and iOS saw 1 success in 3,169 attempts over 30 days (Dec 2026).
                    sessionEvents.emitSessionExpired(
                        detectionSource = trigger,
                        diagnostics = diagnostics(studentId, lastVerifiedAtStart, staleAtStart, signals),
                        generation = generationAtStart,
                    )
                    throw LectioError.SessionExpired
                }
                when (val error = failure.error) {
                    is LectioError.InvalidCredentials -> {
                        lastError = error
                        if (attempt < maxAttempts - 1) {
                            val delayMs = if (attempt == 0) 500L else 1500L
                            delay(delayMs)
                            continue
                        }
                    }
                    is LectioError.RobotDetection -> {
                        lastError = error
                        if (attempt < maxAttempts - 1) {
                            delay(3000L + Random.nextLong(0, 1500))
                            continue
                        }
                    }
                    else -> throw error
                }
            } catch (e: LectioError.SessionExpired) {
                // Definitive death — do not retry; session already signalled if UniLogin path.
                throw e
            } catch (e: LectioError.InvalidCredentials) {
                lastError = e
                if (attempt < maxAttempts - 1) {
                    val delayMs = if (attempt == 0) 500L else 1500L
                    Timber.d("Auth blip attempt %d/%d — retry in %dms", attempt + 1, maxAttempts, delayMs)
                    delay(delayMs)
                }
            } catch (e: LectioError.RobotDetection) {
                lastError = e
                if (attempt < maxAttempts - 1) {
                    val delayMs = 3000L + Random.nextLong(0, 1500)
                    Timber.d("Robot detection attempt %d/%d — backoff %dms", attempt + 1, maxAttempts, delayMs)
                    delay(delayMs)
                }
            } catch (e: LectioError.Network) {
                lastError = e
                if (attempt < maxAttempts - 1 && request.idempotent && isTransient(e.cause)) {
                    Timber.d("Transient network attempt %d/%d — retry", attempt + 1, maxAttempts)
                    delay(1000)
                } else {
                    throw e
                }
            } catch (e: LectioError) {
                throw e
            } catch (e: IOException) {
                if (!request.idempotent) {
                    // A write that never reached Lectio (DNS / connect failure) is safe to
                    // report as plain offline/network. Anything later (read timeout, reset
                    // after the body was written) may have landed: never re-send it.
                    if (definitelyNotSent(e)) throw mapIoException(e)
                    Timber.w("Write outcome unknown after %s — not retrying", e.javaClass.simpleName)
                    throw LectioError.WriteOutcomeUnknown(
                        reason = if (e is SocketTimeoutException) "timeout" else "io",
                        cause = e,
                    )
                }
                lastError = mapIoException(e)
                if (attempt < maxAttempts - 1 && isTransient(e)) {
                    delay(1000)
                } else {
                    throw lastError
                }
            }
        }

        if (lastError is LectioError.InvalidCredentials) {
            // A request without a student (the login probes) says nothing about the installed
            // session: during the day-26 re-login the old login is still installed and working,
            // and a failed probe of the new one must not wipe it.
            if (request.studentId != null) {
                sessionEvents.emitSessionExpired(
                    "http_invalid_credentials_after_retries",
                    generation = generationAtStart,
                )
            }
            throw LectioError.SessionExpired
        }
        throw lastError
    }

    private fun decideBackground(studentId: String): Decision = BackgroundSessionPolicy.decide(
        isForeground = foregroundState.isForeground,
        lastVerifiedAtMs = activityStore.lastVerifiedAtMs(studentId),
        lastRotationAtMs = activityStore.lastAutologinRotationAtMs(studentId),
        lastBudgetAttemptAtMs = activityStore.lastBudgetAttemptAtMs(studentId),
        nowMs = System.currentTimeMillis(),
    )

    /** What [admit] decided for one attempt; reports `session_bg_gate` once. */
    private inner class Admission(
        val decision: Decision,
        val background: Boolean,
        val likelyRotating: Boolean,
        val rotationInterrupted: Boolean,
    ) {
        private var reported = false

        fun report(outcome: SessionTelemetry.GateOutcome) {
            if (reported || !background) return
            reported = true
            val gateDecision = if (decision == Decision.AllowBudgetRotation) {
                SessionTelemetry.GateDecision.BUDGET_ROTATION
            } else {
                SessionTelemetry.GateDecision.ALLOW_FRESH
            }
            telemetry.gate(gateDecision, outcome, rotationInterrupted)
        }
    }

    /**
     * Second pass of the gate, inside the session lock where nothing else of this process is
     * talking to Lectio: generation, leftover rotation marker, background policy. Throws
     * before anything is sent.
     */
    private fun admit(studentId: String, generationAtStart: Long): Admission {
        if (sessionEvents.sessionGeneration != generationAtStart) {
            Timber.w("Session changed while the request waited — not sending it")
            throw LectioError.MissingCookies
        }
        val now = System.currentTimeMillis()
        val leftover = SessionActivityStore.takeInterruptedRotation(activityStore, studentId, now)
        if (leftover != null) {
            Timber.w("A previous process died during a key rotation")
            if (leftover.budgetRotation) {
                telemetry.gate(
                    SessionTelemetry.GateDecision.BUDGET_ROTATION,
                    SessionTelemetry.GateOutcome.INTERRUPTED,
                    rotationInterrupted = true,
                )
            }
        }
        val background = !foregroundState.isForeground
        val decision = decideBackground(studentId)
        if (decision == Decision.Defer) {
            telemetry.gate(
                SessionTelemetry.GateDecision.DEFERRED,
                SessionTelemetry.GateOutcome.OK,
                rotationInterrupted = leftover != null,
            )
            throw LectioError.BackgroundDeferred
        }
        if (decision == Decision.AllowBudgetRotation) {
            // Durable before the request leaves: a process killed mid-request must not grant
            // itself another keep-alive on its next run.
            activityStore.markBudgetAttempt(studentId, now)
            Timber.i("Background keep-alive: letting Lectio rotate the key")
        }
        return Admission(
            decision = decision,
            background = background,
            likelyRotating = SessionActivityStore.isLikelyStale(activityStore.lastVerifiedAtMs(studentId), now),
            rotationInterrupted = leftover != null,
        )
    }

    /** The student's own school, when the stored profile belongs to [studentId]. */
    private fun ownGymId(studentId: String): Int? = runCatching {
        credentialStore.loadStudent()?.takeIf { it.studentId == studentId }?.gymId
    }.getOrNull()

    /**
     * A non-canonical request hit a session anomaly ([trigger]). Ask the student's own
     * SkemaNy.aspx (same gate, same lock) whether the session is really gone. If it is, the
     * probe itself reports the death and its [LectioError.SessionExpired] is returned. If not,
     * only this request fails.
     */
    private suspend fun confirmWithCanonicalProbe(
        request: LectioRequest,
        gymId: Int,
        studentId: String,
        trigger: String,
    ): LectioError {
        val probeUrl = if (isLectioHost(request.url.host)) {
            request.url.newBuilder()
                .encodedPath("/lectio/$gymId/SkemaNy.aspx")
                .query(null)
                .fragment(null)
                .build()
        } else {
            LectioUrls.buildUrl(gymId, "SkemaNy.aspx")
        }
        Timber.w("Non-canonical %s on %s — probing the own school", trigger, request.url.encodedPath)
        val probeCredentials = credentialStore.loadCredentials(studentId) ?: return LectioError.MissingCookies
        return try {
            execute(
                LectioRequest(
                    url = probeUrl,
                    method = "GET",
                    priority = FetchPriority.Important,
                    studentId = studentId,
                ),
                probeCredentials,
            )
            nonDeathError(trigger)
        } catch (e: LectioError.SessionExpired) {
            e
        } catch (e: CancellationException) {
            throw e
        } catch (e: LectioError) {
            // Offline, deferred, robot …: no proof of death, so only this request fails.
            nonDeathError(trigger)
        }
    }

    private fun nonDeathError(trigger: String): LectioError =
        trigger.removePrefix("http_status_").toIntOrNull()?.let { LectioError.Http(it) }
            ?: LectioError.Parse("Lectio answered a non-canonical page with $trigger")

    private sealed class SingleAttemptOutcome {
        data class Success(
            val response: LectioResponse,
            val credentials: LectioCredentials,
        ) : SingleAttemptOutcome()

        data class Failure(
            val error: LectioError,
            val credentials: LectioCredentials,
            val detectionSource: String? = null,
            /** Non-idempotent request that Lectio may already have applied. */
            val mayHaveLanded: Boolean = false,
        ) : SingleAttemptOutcome()
    }

    /** Signals observed across all attempts of one [execute] call. */
    private class AttemptSignals(val generationAtStart: Long) {
        @Volatile var autologinRevoked: Boolean = false
    }

    private fun diagnostics(
        studentId: String,
        lastVerifiedAtStart: Long?,
        staleAtStart: Boolean,
        signals: AttemptSignals,
    ): SessionEvents.SessionDiagnostics {
        val now = System.currentTimeMillis()
        return SessionEvents.SessionDiagnostics(
            idleMinutes = lastVerifiedAtStart?.let { (now - it) / 60_000 },
            minutesSinceAutologinRotation = activityStore.lastAutologinRotationAtMs(studentId)
                ?.let { (now - it) / 60_000 },
            sessionLikelyStale = staleAtStart,
            autologinRevoked = signals.autologinRevoked,
        )
    }

    private class AttemptFailure(
        val error: LectioError,
        val detectionSource: String?,
        val mayHaveLanded: Boolean = false,
    ) : Exception()

    private fun performSingleAttempt(
        request: LectioRequest,
        credentials: LectioCredentials,
        signals: AttemptSignals,
    ): SingleAttemptOutcome {
        var currentCredentials = credentials
        var currentUrl = request.url
        var redirectCount = 0
        var method = request.method
        var body = request.body
        // Non-idempotent only: did Lectio answer the original request with anything other than
        // an auth rejection? If so the handler ran (or may have), and nothing after that point
        // may trigger a re-send.
        var writeAccepted = false

        fun fail(error: LectioError, detectionSource: String? = null): SingleAttemptOutcome {
            val ambiguous = error is LectioError.RobotDetection ||
                (error is LectioError.Http && error.code >= 500)
            return SingleAttemptOutcome.Failure(
                error,
                currentCredentials,
                detectionSource,
                mayHaveLanded = !request.idempotent && (writeAccepted || ambiguous),
            )
        }

        while (redirectCount <= maxRedirects) {
            val cookieHeader = CookieHeaderBuilder.build(currentCredentials)
            if (BuildConfig.DEBUG) {
                Timber.d(
                    "Lectio %s %s | %s",
                    method,
                    currentUrl.encodedPath,
                    CookieHeaderBuilder.redactedPreview(currentCredentials),
                )
            }

            val okRequest = Request.Builder()
                .url(currentUrl)
                .method(
                    method,
                    body?.toRequestBody(
                        request.headers["Content-Type"]?.toMediaType()
                            ?: FORM_URLENCODED,
                    ),
                )
                .header("User-Agent", LectioUserAgent.VALUE)
                .header("Referer", LectioUserAgent.REFERER)
                .apply {
                    // A redirect must never forward Lectio credentials to another domain.
                    if (isLectioHost(currentUrl.host) || currentUrl.host == request.url.host) {
                        header("Cookie", cookieHeader)
                    }
                    request.headers.forEach { (k, v) ->
                        if (!k.equals("Cookie", ignoreCase = true)) {
                            header(k, v)
                        }
                    }
                }
                .build()

            client.newCall(okRequest).execute().use { response ->
                currentCredentials = mergeCookiesFromResponse(
                    response,
                    currentCredentials,
                    request.studentId,
                    signals,
                )

                if (!request.idempotent && redirectCount == 0) {
                    writeAccepted = isWriteAccepted(response, currentUrl)
                }

                when (response.code) {
                    in 200..299 -> {
                        val finalUrl = response.request.url
                        if (UniLoginDetector.isUniLoginBroker(finalUrl)) {
                            Timber.w("Final URL UniLogin broker — session anomaly")
                            return fail(LectioError.InvalidCredentials, "http_final_unilogin_broker")
                        }
                        val bytes = response.body?.bytes() ?: ByteArray(0)
                        val html = LectioHtml.decode(bytes)
                        if (LectioHtml.isRobotDetectionPage(html)) {
                            return fail(LectioError.RobotDetection)
                        }
                        // Authenticated pages should not land on login.aspx
                        if (LectioHtml.isLoginPageUrl(finalUrl.toString()) &&
                            !finalUrl.toString().contains("unilogin", ignoreCase = true)
                        ) {
                            return fail(LectioError.InvalidCredentials, "http_final_login_page")
                        }
                        return SingleAttemptOutcome.Success(
                            LectioResponse(
                                body = html,
                                bytes = bytes,
                                finalUrl = finalUrl,
                                statusCode = response.code,
                                contentType = response.header("Content-Type"),
                                contentDisposition = response.header("Content-Disposition"),
                            ),
                            currentCredentials,
                        )
                    }

                    301, 302, 303, 307, 308 -> {
                        val location = response.header("Location")
                            ?: return fail(LectioError.Unknown("Redirect without Location"))
                        val redirectUrl = resolveRedirect(currentUrl, location)
                            ?: return fail(LectioError.Unknown("Invalid redirect: $location"))

                        if (UniLoginDetector.isUniLoginBroker(redirectUrl)) {
                            Timber.w("Redirect to UniLogin broker — session anomaly")
                            return fail(LectioError.InvalidCredentials, "http_redirect_unilogin_broker")
                        }

                        if (redirectCount >= maxRedirects) {
                            Timber.w("Exceeded %d redirects — session anomaly", maxRedirects)
                            return fail(
                                LectioError.InvalidCredentials,
                                "http_redirect_budget_exceeded",
                            )
                        }

                        // RFC: 303 / 302 traditionally become GET
                        if (response.code == 303 || response.code == 302) {
                            method = "GET"
                            body = null
                        }
                        currentUrl = redirectUrl
                        redirectCount++
                    }

                    401, 403 -> return fail(
                        LectioError.InvalidCredentials,
                        "http_status_${response.code}",
                    )

                    else -> return fail(LectioError.Http(response.code))
                }
            }
        }

        Timber.w("Redirect loop exceeded — treating as session death")
        return fail(LectioError.InvalidCredentials, "http_redirect_budget_exceeded")
    }

    private fun mergeCookiesFromResponse(
        response: Response,
        current: LectioCredentials,
        studentId: String?,
        signals: AttemptSignals,
    ): LectioCredentials {
        val setCookies = response.headers("Set-Cookie")
        if (setCookies.isEmpty()) return current
        val host = response.request.url.host
        if (LectioCookieJar.containsAutologinRevocation(setCookies, host)) {
            Timber.w("Lectio cleared autologinkeyV2 (reuse detector / revoked login)")
            signals.autologinRevoked = true
        }
        val updated = LectioCookieJar.mergeSetCookies(current, setCookies, host) ?: return current
        if (studentId != null && sessionEvents.sessionGeneration != signals.generationAtStart) {
            // Logged out (or logged in anew) while this answer was on its way: persisting it
            // would bring the old session's cookies back.
            Timber.w("Session changed mid-request — not persisting its cookies")
        } else if (studentId != null) {
            try {
                credentialStore.updateCredentials(updated, studentId)
            } catch (e: Exception) {
                Timber.e(e, "Failed to persist rotated credentials")
            }
            if (updated.autologinkey != current.autologinkey) {
                activityStore.markAutologinRotated(studentId)
            }
        }
        if (BuildConfig.DEBUG) {
            Timber.d("Credentials rotated: %s", CookieHeaderBuilder.redactedPreview(updated))
        }
        return updated
    }

    private fun resolveRedirect(base: HttpUrl, location: String): HttpUrl? {
        location.toHttpUrlOrNull()?.let { return it }
        return base.resolve(location)
    }

    private fun isLectioHost(host: String): Boolean =
        host == "lectio.dk" || host.endsWith(".lectio.dk")

    /**
     * Did Lectio's answer to the original (first-hop) write show that the handler ran? An auth
     * bounce — 302/303 to login.aspx or the UniLogin broker, or 401/403 — means it did not.
     * Robot pages and 5xx are handled as ambiguous in `fail`.
     */
    private fun isWriteAccepted(response: Response, requestUrl: HttpUrl): Boolean = when (response.code) {
        in 200..299 -> true
        301, 302, 303, 307, 308 -> {
            val target = response.header("Location")?.let { resolveRedirect(requestUrl, it) }
            target != null &&
                !UniLoginDetector.isUniLoginBroker(target) &&
                !LectioHtml.isLoginPageUrl(target.toString())
        }
        else -> false
    }

    /** IO failures that happen before a single request byte can have reached Lectio. */
    private fun definitelyNotSent(e: IOException): Boolean = when {
        e is UnknownHostException -> true
        e is java.net.ConnectException -> true
        e is java.net.NoRouteToHostException -> true
        // OkHttp reports connect timeouts as SocketTimeoutException("failed to connect …" /
        // "connect timed out"); read/write timeouts say "timeout" / "Read timed out".
        e is SocketTimeoutException -> e.message.orEmpty().let {
            it.startsWith("failed to connect", ignoreCase = true) ||
                it.contains("connect timed out", ignoreCase = true)
        }
        else -> false
    }

    private fun isTransient(cause: Throwable?): Boolean = when (cause) {
        is SocketTimeoutException -> true
        is UnknownHostException -> true
        is IOException -> {
            val msg = cause.message.orEmpty()
            msg.contains("timeout", ignoreCase = true) ||
                msg.contains("connection", ignoreCase = true)
        }
        else -> false
    }

    private fun mapIoException(e: IOException): LectioError = when (e) {
        is UnknownHostException -> LectioError.Offline
        else -> LectioError.Network(e)
    }

    companion object {
        private val FORM_URLENCODED = "application/x-www-form-urlencoded; charset=UTF-8".toMediaType()
    }
}

/**
 * Which URLs may decide that the session is dead.
 *
 * Canonical: a page under `/lectio/<the student's own gymId>/` on a Lectio host that is not a
 * file, document or image handler. Anything else (another school's page, `GetImage.aspx`, an
 * attachment, a static file) can bounce to the login page or answer 403 for reasons that have
 * nothing to do with our login.
 */
internal object LectioUrlKind {
    private val NON_PAGE_HANDLERS = setOf(
        "getimage.aspx",
        "dokumenthent.aspx",
        "exercisefileget.aspx",
        "filehandler.aspx",
    )
    private val STATIC_EXTENSIONS = listOf(
        ".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".ico",
        ".pdf", ".css", ".js", ".docx", ".xlsx", ".pptx", ".zip",
    )

    /** With an unknown own school every request counts as canonical (the old behaviour). */
    fun isCanonical(url: HttpUrl, ownGymId: Int?): Boolean {
        if (ownGymId == null) return true
        val host = url.host
        if (host != "lectio.dk" && !host.endsWith(".lectio.dk")) return false
        val segments = url.pathSegments
        if (segments.size < 3) return false
        if (!segments[0].equals("lectio", ignoreCase = true) || segments[1] != ownGymId.toString()) return false
        if (segments.any { it.equals("img", ignoreCase = true) }) return false
        val last = segments.last().lowercase()
        if (last in NON_PAGE_HANDLERS) return false
        return STATIC_EXTENSIONS.none { last.endsWith(it) }
    }
}
