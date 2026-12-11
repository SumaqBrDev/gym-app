package com.stratai.gym.saas.identity.application

import com.github.benmanes.caffeine.cache.Ticker
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** member-self-registration: Registration abuse controls (rate limits). */
class RegistrationLimiterTest {

    private class FakeTicker : Ticker {
        private val nanos = AtomicLong()
        override fun read() = nanos.get()
        fun advance(by: Duration) = nanos.addAndGet(by.toNanos())
    }

    private val ticker = FakeTicker()
    private fun limiter(global: Int = 100, perCode: Int = 3, perUsername: Int = 2) =
        RegistrationLimiter(global, perCode, perUsername, Duration.ofHours(1), ticker)

    @Test
    fun `requests for a code up to its limit pass and the next one is refused with the time left`() {
        val limiter = limiter()
        repeat(3) { limiter.acquireForCode("gym") }
        ticker.advance(Duration.ofMinutes(20))

        val refusal = assertFailsWith<RegistrationRateLimitedException> { limiter.acquireForCode("gym") }

        assertEquals(40 * 60L, refusal.retryAfterSeconds)
    }

    @Test
    fun `an unknown code is counted exactly like a real one`() {
        val limiter = limiter()
        repeat(3) { limiter.acquireForCode("nosuchgym") }

        assertFailsWith<RegistrationRateLimitedException> { limiter.acquireForCode("nosuchgym") }
    }

    @Test
    fun `one code reaching its limit does not affect another`() {
        val limiter = limiter()
        repeat(3) { limiter.acquireForCode("one") }

        limiter.acquireForCode("two")
    }

    @Test
    fun `the global limit counts every code`() {
        val limiter = limiter(global = 2)
        limiter.acquireForCode("one")
        limiter.acquireForCode("two")

        assertFailsWith<RegistrationRateLimitedException> { limiter.acquireForCode("three") }
    }

    @Test
    fun `a username is limited within its gym only`() {
        val limiter = limiter()
        repeat(2) { limiter.acquireForUsername("gym", "ana") }

        assertFailsWith<RegistrationRateLimitedException> { limiter.acquireForUsername("gym", "ana") }
        limiter.acquireForUsername("gym", "bob")
        limiter.acquireForUsername("other", "ana")
    }

    @Test
    fun `the window resets once it has elapsed`() {
        val limiter = limiter()
        repeat(3) { limiter.acquireForCode("gym") }
        ticker.advance(Duration.ofHours(1).plusSeconds(1))

        limiter.acquireForCode("gym")
    }
}
