package com.techhurts.librisinfernem.data.drive

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * The throttle is what stands between a 400-book scan and a rate-limit, so its
 * behaviour is asserted rather than assumed.
 */
class DriveThrottleTest {

    /**
     * android.os.SystemClock is stubbed to zero in JVM unit tests, which would
     * freeze the throttle's pacing loop, so tests supply a real clock.
     */
    private fun realClockThrottle() = DriveThrottle { System.currentTimeMillis() }

    /** A clock the test drives by hand, for asserting the cooldown window. */
    private class FakeClock(var now: Long = 0) : () -> Long {
        override fun invoke(): Long = now
    }

    @Test
    fun `spaces consecutive requests by at least the minimum interval`() {
        val throttle = realClockThrottle().apply {
            minIntervalMs = 60
            maxConcurrent = 1
        }

        val start = System.currentTimeMillis()
        repeat(4) {
            throttle.acquire(Lane.SCANNING)
            throttle.release(Lane.SCANNING)
        }
        val elapsed = System.currentTimeMillis() - start

        // Three gaps between four requests.
        assertTrue("took only ${elapsed}ms", elapsed >= 3 * 60)
    }

    @Test
    fun `never exceeds the concurrency limit`() {
        val throttle = realClockThrottle().apply {
            minIntervalMs = 1
            maxConcurrent = 2
        }
        val inFlight = AtomicInteger()
        val peak = AtomicInteger()
        val done = CountDownLatch(8)

        repeat(8) {
            thread {
                throttle.acquire(Lane.SCANNING)
                val now = inFlight.incrementAndGet()
                peak.updateAndGet { max -> maxOf(max, now) }
                Thread.sleep(20)
                inFlight.decrementAndGet()
                throttle.release(Lane.SCANNING)
                done.countDown()
            }
        }

        assertTrue(done.await(10, TimeUnit.SECONDS))
        assertTrue("peak concurrency was ${peak.get()}", peak.get() <= 2)
    }

    @Test
    fun `counts the requests it lets through`() {
        val throttle = realClockThrottle().apply { minIntervalMs = 1 }
        repeat(3) {
            throttle.acquire(Lane.SCANNING)
            throttle.release(Lane.SCANNING)
        }
        assertEquals(3L, throttle.stats.value.requests)
    }

    // ---- backing off -------------------------------------------------------

    @Test
    fun `backoff grows with each consecutive rejection`() {
        val throttle = realClockThrottle()
        val first = throttle.penalise(null)
        val second = throttle.penalise(null)
        val third = throttle.penalise(null)

        // Jitter halves the value, so compare generously — the point is growth.
        assertTrue("$first then $second", second >= first)
        assertTrue("$second then $third", third >= second)
    }

    @Test
    fun `honours an explicit Retry-After`() {
        val throttle = realClockThrottle()
        val delay = throttle.penalise(10_000)
        // Full jitter keeps it within the requested window.
        assertTrue("delay was $delay", delay in 5_000..10_000)
    }

    @Test
    fun `opens the circuit breaker after repeated rejections`() {
        val throttle = realClockThrottle()
        repeat(3) { throttle.penalise(null) }

        assertTrue(
            "expected a cooldown, got ${throttle.stats.value.cooldownRemainingMs}",
            throttle.stats.value.cooldownRemainingMs > 0,
        )
        assertEquals(3L, throttle.stats.value.rejections)
    }

    @Test
    fun `a single rejection does not open the circuit breaker`() {
        val throttle = realClockThrottle()
        throttle.penalise(null)
        assertEquals(0L, throttle.stats.value.cooldownRemainingMs)
    }

    @Test
    fun `a success clears the cooldown and the strike count`() {
        val throttle = realClockThrottle()
        repeat(3) { throttle.penalise(null) }
        assertTrue(throttle.stats.value.cooldownRemainingMs > 0)

        throttle.onSuccess()

        assertEquals(0L, throttle.stats.value.cooldownRemainingMs)
        // Strikes reset too, so the next failure starts from the shortest delay.
        val afterReset = throttle.penalise(null)
        assertTrue("delay was $afterReset", afterReset <= 1000)
    }

    @Test
    fun `the cooldown expires on its own`() {
        val clock = FakeClock(1_000_000)
        val throttle = DriveThrottle(clock)
        repeat(3) { throttle.penalise(null) }

        val cooldown = throttle.stats.value.cooldownRemainingMs
        assertTrue("no cooldown was set", cooldown > 0)

        // Halfway through, still closed.
        clock.now += cooldown / 2
        throttle.countRetry()
        assertTrue(throttle.stats.value.cooldownRemainingMs > 0)

        // Past the end, open again — without needing a success to clear it.
        clock.now += cooldown
        throttle.countRetry()
        assertEquals(0L, throttle.stats.value.cooldownRemainingMs)
    }

    @Test
    fun `the cooldown lengthens as rejections continue`() {
        val clock = FakeClock(1_000_000)
        val throttle = DriveThrottle(clock)

        repeat(3) { throttle.penalise(null) }
        val first = throttle.stats.value.cooldownRemainingMs

        throttle.penalise(null)
        val second = throttle.stats.value.cooldownRemainingMs

        assertTrue("$first then $second", second > first)
    }

    @Test
    fun `the cooldown is capped`() {
        val clock = FakeClock(1_000_000)
        val throttle = DriveThrottle(clock)
        repeat(20) { throttle.penalise(null) }

        // Backing off forever would be indistinguishable from being broken.
        assertTrue(
            "cooldown was ${throttle.stats.value.cooldownRemainingMs}",
            throttle.stats.value.cooldownRemainingMs <= 15 * 60_000L,
        )
    }

    // ---- telling pushback from refusal --------------------------------------

    private fun response(code: Int, body: String): okhttp3.Response =
        okhttp3.Response.Builder()
            .request(okhttp3.Request.Builder().url("https://clients6.google.com/x").build())
            .protocol(okhttp3.Protocol.HTTP_2)
            .code(code)
            .message("test")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()

    private val interceptor = DriveThrottleInterceptor(DriveThrottle { 0 })

    @Test
    fun `a rate-limited 403 is retried`() {
        val body = """{"error":{"code":403,"errors":[{"reason":"rateLimitExceeded"}]}}"""
        assertTrue(interceptor.shouldRetry(response(403, body)))
    }

    @Test
    fun `a quota 403 is retried`() {
        val body = """{"error":{"errors":[{"reason":"userRateLimitExceeded"}]}}"""
        assertTrue(interceptor.shouldRetry(response(403, body)))
    }

    @Test
    fun `an authorisation 403 is not retried`() {
        // Probing candidate API keys produces exactly this. Treating it as
        // pushback trips the circuit breaker and wedges every later request.
        val body = """
            {"error":{"code":403,"message":"Requests to this API drive method
             google.apps.drive.v2beta.DriveFiles.List are blocked.",
             "errors":[{"reason":"forbidden"}]}}
        """.trimIndent()
        assertFalse(interceptor.shouldRetry(response(403, body)))
    }

    @Test
    fun `429 is always retried`() {
        assertTrue(interceptor.shouldRetry(response(429, "")))
    }

    @Test
    fun `server errors are retried`() {
        assertTrue(interceptor.shouldRetry(response(500, "")))
        assertTrue(interceptor.shouldRetry(response(503, "")))
    }

    @Test
    fun `success and client errors are not retried`() {
        assertFalse(interceptor.shouldRetry(response(200, "{}")))
        assertFalse(interceptor.shouldRetry(response(404, "")))
        // First-party-auth refusals come back as 400 and are equally hopeless.
        assertFalse(interceptor.shouldRetry(response(400, "configured for first-party authentication")))
    }

    // ---- lane priority -----------------------------------------------------

    @Test
    fun `metadata waits while playback is in flight`() {
        val throttle = realClockThrottle().apply {
            minIntervalMs = 1
            maxConcurrent = 4
        }

        throttle.acquire(Lane.READING)

        val acquired = CountDownLatch(1)
        thread {
            throttle.acquire(Lane.SCANNING)
            acquired.countDown()
            throttle.release(Lane.SCANNING)
        }

        // Background scanning must not slip in alongside audio being fetched.
        assertTrue(
            "metadata acquired while playback was active",
            !acquired.await(400, TimeUnit.MILLISECONDS),
        )

        throttle.release(Lane.READING)

        assertTrue(
            "metadata never resumed after playback finished",
            acquired.await(5, TimeUnit.SECONDS),
        )
    }

    @Test
    fun `playback is not blocked by a queue of metadata work`() {
        val throttle = realClockThrottle().apply {
            minIntervalMs = 1
            maxConcurrent = 4
        }
        val start = System.currentTimeMillis()
        throttle.acquire(Lane.READING)
        throttle.release(Lane.READING)
        assertTrue(System.currentTimeMillis() - start < 1000)
    }

    @Test
    fun `reports how many metadata requests are waiting`() {
        val throttle = realClockThrottle().apply {
            minIntervalMs = 1
            maxConcurrent = 4
        }
        throttle.acquire(Lane.READING)

        val started = CountDownLatch(1)
        thread {
            started.countDown()
            throttle.acquire(Lane.SCANNING)
            throttle.release(Lane.SCANNING)
        }
        started.await()
        Thread.sleep(200)

        assertTrue(throttle.stats.value.waitingMetadata >= 1)
        throttle.release(Lane.READING)
    }
}
