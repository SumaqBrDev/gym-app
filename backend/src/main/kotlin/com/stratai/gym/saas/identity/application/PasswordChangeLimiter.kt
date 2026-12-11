package com.stratai.gym.saas.identity.application

import com.github.benmanes.caffeine.cache.Ticker
import com.stratai.gym.saas.shared.UserId
import java.time.Duration
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component

/**
 * Per-principal limit on self-service password change attempts: up to `maxAttempts` per `window`, a
 * [FixedWindowLimiter] (so it is in memory and fails open on a restart). Every attempt counts, successful or not, so a
 * hijacked session cannot guess the current password at will.
 */
@Component
class PasswordChangeLimiter internal constructor(
    maxAttempts: Int,
    window: Duration,
    ticker: Ticker,
) {
    @Autowired
    constructor() : this(MAX_ATTEMPTS, WINDOW, Ticker.systemTicker())

    private val attempts = FixedWindowLimiter<UserId>(maxAttempts, window, ticker, MAX_TRACKED_PRINCIPALS)

    /** Registers an attempt of [caller] or throws [PasswordException.TooManyAttempts] when the window is used up. */
    fun acquire(caller: UserId) {
        attempts.tryAcquire(caller)?.let { throw PasswordException.TooManyAttempts(it) }
    }

    private companion object {
        const val MAX_ATTEMPTS = 5
        val WINDOW: Duration = Duration.ofMinutes(15)
        const val MAX_TRACKED_PRINCIPALS = 100_000L
    }
}
