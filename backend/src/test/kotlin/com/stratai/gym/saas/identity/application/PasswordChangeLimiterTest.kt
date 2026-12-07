package com.stratai.gym.saas.identity.application

import com.github.benmanes.caffeine.cache.Ticker
import com.stratai.gym.saas.shared.UserId
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Per-principal limit on self-service password change attempts: fixed window, in memory. */
class PasswordChangeLimiterTest {

    private class FakeTicker : Ticker {
        private val nanos = AtomicLong()
        override fun read() = nanos.get()
        fun advance(by: Duration) = nanos.addAndGet(by.toNanos())
    }

    private val ticker = FakeTicker()
    private val limiter = PasswordChangeLimiter(maxAttempts = 3, window = Duration.ofMinutes(10), ticker = ticker)
    private fun user() = UserId(UUID.randomUUID())

    @Test
    fun `attempts up to the limit are allowed`() {
        val caller = user()

        repeat(3) { limiter.acquire(caller) }
    }

    @Test
    fun `the attempt past the limit is refused with the time left in the window`() {
        val caller = user()
        repeat(3) { limiter.acquire(caller) }
        ticker.advance(Duration.ofMinutes(4))

        val refusal = assertFailsWith<PasswordException.TooManyAttempts> { limiter.acquire(caller) }

        assertEquals(6 * 60L, refusal.retryAfterSeconds)
    }

    @Test
    fun `refused attempts do not extend the window`() {
        val caller = user()
        repeat(3) { limiter.acquire(caller) }
        ticker.advance(Duration.ofMinutes(9))
        assertFailsWith<PasswordException.TooManyAttempts> { limiter.acquire(caller) }
        ticker.advance(Duration.ofMinutes(2))

        limiter.acquire(caller)
    }

    @Test
    fun `the window resets once it has elapsed`() {
        val caller = user()
        repeat(3) { limiter.acquire(caller) }
        assertFailsWith<PasswordException.TooManyAttempts> { limiter.acquire(caller) }

        ticker.advance(Duration.ofMinutes(10).plusSeconds(1))

        repeat(3) { limiter.acquire(caller) }
        assertFailsWith<PasswordException.TooManyAttempts> { limiter.acquire(caller) }
    }

    @Test
    fun `principals are limited independently`() {
        val noisy = user()
        val other = user()
        repeat(3) { limiter.acquire(noisy) }
        assertFailsWith<PasswordException.TooManyAttempts> { limiter.acquire(noisy) }

        repeat(3) { limiter.acquire(other) }
    }

    @Test
    fun `the retry hint is at least one second`() {
        val caller = user()
        repeat(3) { limiter.acquire(caller) }
        ticker.advance(Duration.ofMinutes(10).minusMillis(1))

        val refusal = assertFailsWith<PasswordException.TooManyAttempts> { limiter.acquire(caller) }

        assertTrue(refusal.retryAfterSeconds >= 1)
    }

    @Test
    fun `concurrent attempts of one user let exactly the limit through`() {
        val concurrent = PasswordChangeLimiter(maxAttempts = 5, window = Duration.ofMinutes(10), ticker = Ticker.systemTicker())
        val caller = user()
        val threads = 40
        val start = CountDownLatch(1)
        val allowed = AtomicInteger()
        val pool = Executors.newFixedThreadPool(threads)
        try {
            val results = (1..threads).map {
                pool.submit {
                    start.await()
                    try {
                        concurrent.acquire(caller)
                        allowed.incrementAndGet()
                    } catch (_: PasswordException.TooManyAttempts) {
                        // refused, as expected past the limit
                    }
                }
            }
            start.countDown()
            results.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }

        assertEquals(5, allowed.get())
    }
}
