package com.stratai.gym.saas.identity.application

import com.github.benmanes.caffeine.cache.Caffeine
import com.github.benmanes.caffeine.cache.Ticker
import com.stratai.gym.saas.shared.UserId
import java.time.Duration
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component

/**
 * Per-principal limit on self-service password change attempts, kept in memory (a single backend instance runs in
 * production, so no shared store is needed; a restart only forgets the counters). It is a fixed window that opens at
 * a principal's first attempt: up to [maxAttempts] attempts per [window], and refused ones do not extend it. Every
 * attempt counts, successful or not, so a hijacked session cannot guess the current password at will.
 *
 * The limit fails open by design: a restart, or the eviction of a principal when the cache reaches
 * [MAX_TRACKED_PRINCIPALS], forgets its counter and grants a fresh window. It also assumes a single backend
 * instance; with several, each would allow its own [maxAttempts]. A shared store is deliberately not used.
 */
@Component
class PasswordChangeLimiter internal constructor(
    private val maxAttempts: Int,
    private val window: Duration,
    private val ticker: Ticker,
) {
    @Autowired
    constructor() : this(MAX_ATTEMPTS, WINDOW, Ticker.systemTicker())

    private class Attempts(val openedAt: Long) {
        val count = AtomicInteger()
    }

    private val attempts = Caffeine.newBuilder()
        .maximumSize(MAX_TRACKED_PRINCIPALS)
        .expireAfterWrite(window.toNanos(), TimeUnit.NANOSECONDS)
        .ticker(ticker)
        .build<UserId, Attempts>()

    /** Registers an attempt of [caller] or throws [PasswordException.TooManyAttempts] when the window is used up. */
    fun acquire(caller: UserId) {
        val now = ticker.read()
        val current = attempts.get(caller) { Attempts(now) }
        if (current.count.incrementAndGet() > maxAttempts) {
            val leftNanos = window.toNanos() - (now - current.openedAt)
            throw PasswordException.TooManyAttempts(maxOf(1L, TimeUnit.NANOSECONDS.toSeconds(leftNanos + NANOS_PER_SECOND - 1)))
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 5
        val WINDOW: Duration = Duration.ofMinutes(15)
        const val MAX_TRACKED_PRINCIPALS = 100_000L
        const val NANOS_PER_SECOND = 1_000_000_000L
    }
}
