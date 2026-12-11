package com.stratai.gym.saas.identity.application

import com.github.benmanes.caffeine.cache.Ticker
import java.time.Duration
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component

/** The public registration endpoint was used more often than allowed; retry after [retryAfterSeconds]. */
class RegistrationRateLimitedException(val retryAfterSeconds: Long) : RuntimeException("Too many registration attempts; try again later")

/**
 * Abuse limits of the public registration endpoint, in memory (design D9): a global one, one per gym code and one per
 * gym code and username. There is no per-IP limit: behind the proxy every request shares one address.
 *
 * The code is counted before the gym is looked up, so an unknown code costs the same as a real one and the limiter
 * cannot be used to tell them apart. Like every [FixedWindowLimiter] it fails open on a restart and assumes a single
 * backend instance.
 */
@Component
class RegistrationLimiter internal constructor(
    globalMax: Int,
    perCodeMax: Int,
    perUsernameMax: Int,
    window: Duration,
    ticker: Ticker,
) {
    @Autowired
    constructor() : this(GLOBAL_MAX, PER_CODE_MAX, PER_USERNAME_MAX, WINDOW, Ticker.systemTicker())

    private val global = FixedWindowLimiter<String>(globalMax, window, ticker, 1)
    private val perCode = FixedWindowLimiter<String>(perCodeMax, window, ticker, MAX_TRACKED_KEYS)
    private val perUsername = FixedWindowLimiter<Pair<String, String>>(perUsernameMax, window, ticker, MAX_TRACKED_KEYS)

    /** Counts a request for the normalized [code] against the global and the per-code limits, before the gym is looked up. */
    fun acquireForCode(code: String) {
        refuse(global.tryAcquire(GLOBAL_KEY))
        refuse(perCode.tryAcquire(code))
    }

    /** Counts a request for [username] in the gym [code] (both normalized), once the gym is known to accept registrations. */
    fun acquireForUsername(code: String, username: String) {
        refuse(perUsername.tryAcquire(code to username))
    }

    private fun refuse(retryAfterSeconds: Long?) {
        if (retryAfterSeconds != null) throw RegistrationRateLimitedException(retryAfterSeconds)
    }

    private companion object {
        const val GLOBAL_KEY = "global"
        const val GLOBAL_MAX = 100
        const val PER_CODE_MAX = 20
        const val PER_USERNAME_MAX = 5
        val WINDOW: Duration = Duration.ofHours(1)
        const val MAX_TRACKED_KEYS = 100_000L
    }
}
