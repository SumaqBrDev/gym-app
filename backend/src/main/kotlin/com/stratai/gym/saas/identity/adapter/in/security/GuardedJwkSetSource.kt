package com.stratai.gym.saas.identity.adapter.`in`.security

import com.nimbusds.jose.KeySourceException
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.source.JWKSetCacheRefreshEvaluator
import com.nimbusds.jose.jwk.source.JWKSetSource
import com.nimbusds.jose.jwk.source.JWKSetSourceWrapper
import com.nimbusds.jose.jwk.source.JWKSetUnavailableException
import com.nimbusds.jose.proc.SecurityContext
import java.time.Duration

/**
 * The top of the JWKS source chain: it wraps Nimbus' cache, which wraps the HTTP fetch. It replaces
 * Nimbus' `rateLimited` and `outageTolerant` wrappers, which cannot give the behaviour wanted here:
 *
 * - `rateLimited` sits between the cache and the fetch, so it also throttles the refresh that follows
 *   a TTL expiry (once a forged `kid` has spent its single, global slot an expiring cache cannot be
 *   refreshed and perfectly valid keys fail), and it throws a `RateLimitReachedException`, which is
 *   not a `JWKSetUnavailableException` and so is never covered by `outageTolerant`. Below the cache
 *   the evaluator also cannot tell a TTL refresh from an unknown `kid` (both are a reference
 *   comparison against the cached set), which is why this wrapper sits above it.
 * - `outageTolerant` answers an unknown `kid` with the stale set as well, which hides an outage as
 *   "no matching key" (a 401) instead of a key source failure.
 *
 * The two kinds of lookup that reach this source:
 *
 * - **Known keys**: the evaluator is `noRefresh`. The cache answers it, refreshing itself when the TTL
 *   has expired. That refresh is never throttled (the TTL already bounds it). If it fails, the last
 *   good key set is served for up to [staleTolerance] so known keys keep validating through a Clerk
 *   outage.
 * - **Unknown `kid`**: any other evaluator. It may refetch at most once per [minRefetchInterval]. The
 *   window is spent when it opens, whether or not the fetch succeeds, so an outage is not hammered
 *   either. Other unknown key ids inside the window, and any lookup while Clerk is backing off,
 *   fail with [JWKSetUnavailableException] without calling Clerk. An unknown `kid` is never answered
 *   from the stale set.
 *
 * After a failed fetch Clerk is left alone for [minRefetchInterval] (stale set served, or the failure
 * rethrown when there is none), so a dead Clerk is not retried, with full timeouts, by every request.
 *
 * Key rotation cannot be starved by forged key ids: every window that opens fetches the whole key set
 * and refreshes the shared cache, whoever triggered it. A newly published key therefore becomes usable
 * at the next window, at most [minRefetchInterval] after it was published (plus the fetch time).
 */
internal class GuardedJwkSetSource(
    source: JWKSetSource<SecurityContext>,
    private val minRefetchInterval: Duration,
    private val staleTolerance: Duration,
) : JWKSetSourceWrapper<SecurityContext>(source) {

    private val lock = Any()
    private var nextWindowOpensAtMillis = Long.MIN_VALUE
    private var lastFailureAtMillis = Long.MIN_VALUE
    private var lastGood: JWKSet? = null
    private var lastGoodAtMillis = 0L

    override fun getJWKSet(
        refreshEvaluator: JWKSetCacheRefreshEvaluator,
        currentTime: Long,
        context: SecurityContext?,
    ): JWKSet {
        val unknownKey = refreshEvaluator != JWKSetCacheRefreshEvaluator.noRefresh()
        if (unknownKey && !openWindow(currentTime)) {
            throw JWKSetUnavailableException("Refetching the key set is throttled")
        }
        return lookup(refreshEvaluator, currentTime, context, serveStale = !unknownKey)
    }

    private fun lookup(
        refreshEvaluator: JWKSetCacheRefreshEvaluator,
        now: Long,
        context: SecurityContext?,
        serveStale: Boolean,
    ): JWKSet {
        if (backingOff(now)) {
            return stale(now, serveStale) ?: throw JWKSetUnavailableException("The key set is unavailable, retrying later")
        }
        try {
            return source.getJWKSet(refreshEvaluator, now, context).also { remember(it, now) }
        } catch (failure: KeySourceException) {
            recordFailure(now)
            return stale(now, serveStale) ?: throw failure
        }
    }

    private fun openWindow(now: Long): Boolean = synchronized(lock) {
        if (now < nextWindowOpensAtMillis) return false
        nextWindowOpensAtMillis = now + minRefetchInterval.toMillis()
        true
    }

    private fun backingOff(now: Long): Boolean = synchronized(lock) {
        lastFailureAtMillis != Long.MIN_VALUE && now - lastFailureAtMillis < minRefetchInterval.toMillis()
    }

    private fun recordFailure(now: Long) = synchronized(lock) { lastFailureAtMillis = now }

    private fun remember(keys: JWKSet, now: Long) = synchronized(lock) {
        lastGood = keys
        lastGoodAtMillis = now
        lastFailureAtMillis = Long.MIN_VALUE
    }

    private fun stale(now: Long, allowed: Boolean): JWKSet? = synchronized(lock) {
        if (!allowed) null else lastGood?.takeIf { now - lastGoodAtMillis <= staleTolerance.toMillis() }
    }
}
