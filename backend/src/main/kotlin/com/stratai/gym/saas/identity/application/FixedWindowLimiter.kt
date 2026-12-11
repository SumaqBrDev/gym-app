package com.stratai.gym.saas.identity.application

import com.github.benmanes.caffeine.cache.Caffeine
import com.github.benmanes.caffeine.cache.Ticker
import java.time.Duration
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A fixed-window attempt counter per key, kept in memory (a single backend instance runs in production, so no shared
 * store is needed; a restart only forgets the counters). The window opens at a key's first attempt: up to [maxAttempts]
 * attempts per [window], and refused ones do not extend it. Every attempt counts, whatever its outcome.
 *
 * The limit fails open by design: a restart, or the eviction of a key when the cache reaches [maxTrackedKeys], forgets
 * its counter and grants a fresh window. It also assumes a single backend instance; with several, each would allow its
 * own [maxAttempts]. A shared store is deliberately not used.
 */
class FixedWindowLimiter<K : Any>(
    private val maxAttempts: Int,
    private val window: Duration,
    private val ticker: Ticker,
    maxTrackedKeys: Long,
) {
    private class Attempts(val openedAt: Long) {
        val count = AtomicInteger()
    }

    private val attempts = Caffeine.newBuilder()
        .maximumSize(maxTrackedKeys)
        .expireAfterWrite(window.toNanos(), TimeUnit.NANOSECONDS)
        .ticker(ticker)
        .build<K, Attempts>()

    /** Registers an attempt of [key]: null when it is allowed, else the seconds (at least 1) left in the exhausted window. */
    fun tryAcquire(key: K): Long? {
        val current = attempts.get(key) { Attempts(ticker.read()) }
        if (current.count.incrementAndGet() <= maxAttempts) return null
        val now = ticker.read()
        val leftNanos = window.toNanos() - (now - current.openedAt)
        return maxOf(1L, TimeUnit.NANOSECONDS.toSeconds(leftNanos + NANOS_PER_SECOND - 1))
    }

    private companion object {
        const val NANOS_PER_SECOND = 1_000_000_000L
    }
}
