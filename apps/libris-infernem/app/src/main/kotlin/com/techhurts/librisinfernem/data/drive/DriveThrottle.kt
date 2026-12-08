package com.techhurts.librisinfernem.data.drive

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.math.min
import kotlin.random.Random

/**
 * Which kind of traffic a request is. Playback must never be made to wait
 * behind a background metadata scan, so the two get separate treatment.
 */
/**
 * What a request is for.
 *
 * The distinction is not politeness but urgency: someone is waiting for a
 * [READING] request and nobody is waiting for a [SCANNING] one.
 */
enum class Lane {
    /** Fetching a book somebody is trying to open right now. */
    READING,

    /** Filling in the library in the background. */
    SCANNING,
}

data class ThrottleStats(
    val requests: Long = 0,
    val retries: Long = 0,
    val rejections: Long = 0,
    val waitingMetadata: Int = 0,
    val cooldownRemainingMs: Long = 0,
)

/**
 * Keeps Libris Infernem a well-behaved guest on Google's servers.
 *
 * Three mechanisms, in increasing order of severity:
 *  - a minimum interval between requests (with jitter, so a scan never looks
 *    like a metronome) and a hard cap on requests in flight;
 *  - exponential backoff with full jitter when Drive pushes back, honouring
 *    `Retry-After` when present;
 *  - a circuit breaker: after repeated rejections background scanning stops for
 *    a growing cooldown, which is what actually keeps a scan from turning into
 *    a ban.
 *
 * Scanning additionally yields while a book is being fetched, and is the only
 * lane the circuit breaker holds back — so a throttle provoked by scanning four
 * hundred books never keeps somebody waiting for the one they want to read.
 */
class DriveThrottle(
    /**
     * Injectable so the pacing logic can be driven by a test clock. Production
     * uses the monotonic system clock, which — unlike wall time — can't be
     * dragged backwards by an NTP correction mid-cooldown.
     */
    private val nowMs: () -> Long = { SystemClock.elapsedRealtime() },
) {

    @Volatile
    var minIntervalMs: Long = 350

    @Volatile
    var maxConcurrent: Int = 2

    private val lock = Object()
    private var inFlight = 0
    private var readingInFlight = 0
    private var scanningWaiting = 0
    private var nextSlotAt = 0L
    private var cooldownUntil = 0L
    private var consecutiveRejections = 0

    private val _stats = MutableStateFlow(ThrottleStats())
    val stats: StateFlow<ThrottleStats> = _stats

    private var requests = 0L
    private var retries = 0L
    private var rejections = 0L

    fun acquire(lane: Lane) {
        synchronized(lock) {
            if (lane == Lane.SCANNING) {
                scanningWaiting++
                // Published immediately, so the UI shows work queued behind
                // playback rather than only once it has been let through.
                publish()
            }
            try {
                while (true) {
                    val now = nowMs()

                    // The circuit breaker stops *scanning*, not opening a book.
                    //
                    // It used to stop everything, on the reasoning that pushing
                    // during a throttle is what escalates it to a block. That
                    // is sound for background work and wrong for a book someone
                    // is waiting on: a paused scan is invisible and resumes by
                    // itself, whereas a reader that sits on a progress bar for a
                    // minute because the *library* was being scanned is the app
                    // being broken.
                    //
                    // The exemption is smaller than it looks. Scanning is
                    // hundreds of requests across a library; opening a book is
                    // one sequential download. The traffic that provokes a
                    // throttle is precisely the traffic still being stopped.
                    val cooldownLeft = cooldownUntil - now
                    if (cooldownLeft > 0 && lane == Lane.SCANNING) {
                        lock.wait(min(cooldownLeft, 1000L))
                        continue
                    }

                    // Background scanning steps aside while audio is being fetched.
                    if (lane == Lane.SCANNING && readingInFlight > 0) {
                        lock.wait(250)
                        continue
                    }

                    val waitForSlot = nextSlotAt - now
                    if (waitForSlot > 0) {
                        lock.wait(min(waitForSlot, 1000L))
                        continue
                    }
                    if (inFlight >= maxConcurrent) {
                        lock.wait(100)
                        continue
                    }

                    inFlight++
                    if (lane == Lane.READING) readingInFlight++
                    // Jitter avoids a perfectly periodic request pattern.
                    val jitter = Random.nextLong(0, (minIntervalMs / 2).coerceAtLeast(1))
                    nextSlotAt = now + minIntervalMs + jitter
                    requests++
                    return
                }
            } finally {
                if (lane == Lane.SCANNING) scanningWaiting--
                publish()
            }
        }
    }

    /**
     * Whether this lane would be held up by the circuit breaker right now.
     *
     * Exposed so the diagnostics can say "scanning paused" rather than implying
     * everything has stopped.
     */
    fun isCoolingDown(lane: Lane): Boolean = synchronized(lock) {
        lane == Lane.SCANNING && cooldownUntil - nowMs() > 0
    }

    fun release(lane: Lane) {
        synchronized(lock) {
            inFlight--
            if (lane == Lane.READING) readingInFlight--
            lock.notifyAll()
            publish()
        }
    }

    /** Drive pushed back; back off and, if it keeps happening, stop entirely for a while. */
    fun penalise(retryAfterMs: Long?): Long {
        synchronized(lock) {
            consecutiveRejections++
            rejections++
            val base = retryAfterMs ?: (1000L shl min(consecutiveRejections - 1, 5))
            val delay = base / 2 + Random.nextLong(0, base / 2 + 1)
            if (consecutiveRejections >= 3) {
                // Third strike: freeze all Drive traffic, not just this request.
                cooldownUntil = nowMs() +
                    min(60_000L shl min(consecutiveRejections - 3, 4), 15 * 60_000L)
            }
            lock.notifyAll()
            publish()
            return delay
        }
    }

    fun onSuccess() {
        synchronized(lock) {
            if (consecutiveRejections != 0) {
                consecutiveRejections = 0
                cooldownUntil = 0
                lock.notifyAll()
                publish()
            }
        }
    }

    fun countRetry() = synchronized(lock) { retries++; publish() }

    private fun publish() {
        _stats.value = ThrottleStats(
            requests = requests,
            retries = retries,
            rejections = rejections,
            waitingMetadata = scanningWaiting,
            cooldownRemainingMs = (cooldownUntil - nowMs()).coerceAtLeast(0),
        )
    }
}

/** Tag used to mark which lane a request belongs to. */
data class LaneTag(val lane: Lane)

fun Request.Builder.lane(lane: Lane): Request.Builder = tag(LaneTag::class.java, LaneTag(lane))

/**
 * Applies the throttle to every Drive request, and retries the responses that
 * are worth retrying. Requests carry browser-ish headers because the endpoints
 * we use are the ones the Drive web client itself calls.
 */
class DriveThrottleInterceptor(private val throttle: DriveThrottle) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val lane = chain.request().tag(LaneTag::class.java)?.lane ?: Lane.SCANNING
        var attempt = 0

        while (true) {
            throttle.acquire(lane)
            // The catch arm always jumps, so this stays non-null.
            val response = try {
                chain.proceed(decorate(chain.request()))
            } catch (e: IOException) {
                throttle.release(lane)
                if (attempt >= MAX_ATTEMPTS) throw e
                // Network blips get the same polite backoff as server pushback.
                val delay = throttle.penalise(null)
                throttle.countRetry()
                sleep(delay)
                attempt++
                continue
            }

            // The slot is freed once headers are in: a long playback stream
            // shouldn't occupy a concurrency slot while it trickles.
            throttle.release(lane)

            if (!shouldRetry(response) || attempt >= MAX_ATTEMPTS) {
                if (response.isSuccessful) throttle.onSuccess()
                return response
            }

            val retryAfter = response.header("Retry-After")?.toLongOrNull()?.times(1000)
            response.close()
            val delay = throttle.penalise(retryAfter)
            throttle.countRetry()
            sleep(delay)
            attempt++
        }
    }

    private fun sleep(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("interrupted while backing off", e)
        }
    }

    private fun decorate(request: Request): Request {
        val b = request.newBuilder()
        if (request.header("User-Agent") == null) b.header("User-Agent", UA)
        if (request.url.host.contains("google") && request.header("Referer") == null) {
            b.header("Referer", "https://drive.google.com/")
        }
        return b.build()
    }

    /**
     * Whether a response is Drive asking us to slow down.
     *
     * A 403 is ambiguous: it covers both "you are going too fast" and "this key
     * may not do that". Only the first deserves a retry and a penalty. Treating
     * an authorisation refusal as rate-limiting trips the circuit breaker and
     * freezes every Drive request for minutes over something no amount of
     * waiting will fix.
     */
    internal fun shouldRetry(response: Response): Boolean {
        val code = response.code
        if (code == 429 || code in 500..599) return true
        if (code != 403) return false

        val body = runCatching { response.peekBody(PEEK_BYTES).string() }.getOrNull().orEmpty()
        return RATE_LIMIT_REASONS.any { body.contains(it, ignoreCase = true) }
    }

    companion object {
        private const val MAX_ATTEMPTS = 4
        private const val PEEK_BYTES = 4096L

        /** The reasons Google gives when the answer really is "slow down". */
        internal val RATE_LIMIT_REASONS = listOf(
            "rateLimitExceeded",
            "userRateLimitExceeded",
            "quotaExceeded",
            "dailyLimitExceeded",
            "backendError",
            "Too Many Requests",
        )

        const val UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}
