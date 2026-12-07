package com.stratai.gym.saas.identity.adapter.`in`.security

import com.nimbusds.jose.RemoteKeySourceException
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.source.JWKSetCacheRefreshEvaluator
import com.nimbusds.jose.jwk.source.JWKSetSource
import com.nimbusds.jose.jwk.source.JWKSetUnavailableException
import com.nimbusds.jose.proc.SecurityContext
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import org.junit.jupiter.api.Test

/** The throttle and stale-serving rules of [GuardedJwkSetSource] against a scripted key set source and a fake clock. */
class GuardedJwkSetSourceTest {

    private val interval = Duration.ofSeconds(30)
    private val tolerance = Duration.ofHours(1)
    private val keys = JWKSet()

    /** A key set source that records the evaluators it is asked with and can be told to fail. */
    private class ScriptedSource(private val keys: JWKSet) : JWKSetSource<SecurityContext> {
        var failing = false
        val evaluators = mutableListOf<JWKSetCacheRefreshEvaluator>()

        override fun getJWKSet(refreshEvaluator: JWKSetCacheRefreshEvaluator, currentTime: Long, context: SecurityContext?): JWKSet {
            evaluators += refreshEvaluator
            if (failing) throw RemoteKeySourceException("Clerk is down", null)
            return keys
        }

        override fun close() = Unit
    }

    /** A monotonic clock the test advances by hand. */
    private class Ticker {
        var nanos = 0L
        fun advance(by: Duration) {
            nanos += by.toNanos()
        }
    }

    private fun unknownKid() = JWKSetCacheRefreshEvaluator.referenceComparison(keys)

    private fun guard(source: ScriptedSource, ticker: Ticker) =
        GuardedJwkSetSource(source, interval, tolerance) { ticker.nanos }

    @Test
    fun `a throttled unknown key id while Clerk is healthy is answered from the cached set without a refresh`() {
        val source = ScriptedSource(keys)
        val guard = guard(source, Ticker())
        guard.getJWKSet(unknownKid(), 0, null)

        val answered = guard.getJWKSet(unknownKid(), 0, null)

        assertSame(keys, answered)
        assertEquals(JWKSetCacheRefreshEvaluator.noRefresh(), source.evaluators.last(), "the throttled lookup must not ask for a refresh")
    }

    @Test
    fun `a throttled unknown key id while Clerk is backing off is unavailable keys`() {
        val source = ScriptedSource(keys).apply { failing = true }
        val guard = guard(source, Ticker())
        assertFailsWith<RemoteKeySourceException> { guard.getJWKSet(unknownKid(), 0, null) }

        assertFailsWith<JWKSetUnavailableException> { guard.getJWKSet(unknownKid(), 0, null) }
    }

    @Test
    fun `the throttle follows the monotonic clock, not the wall clock handed in by the caller`() {
        val source = ScriptedSource(keys)
        val ticker = Ticker()
        val guard = guard(source, ticker)
        guard.getJWKSet(unknownKid(), 1_000_000, null)
        ticker.advance(interval.plusSeconds(1))
        source.evaluators.clear()

        // The wall clock went backwards (an NTP step); the window must open anyway.
        guard.getJWKSet(unknownKid(), 0, null)

        assertEquals(1, source.evaluators.size)
        assertEquals(false, source.evaluators.single() == JWKSetCacheRefreshEvaluator.noRefresh(), "a window opened, so the source was asked to refresh")
    }

    @Test
    fun `cache hits do not make the last good key set look fresher than its fetch`() {
        val source = ScriptedSource(keys)
        val ticker = Ticker()
        val guard = guard(source, ticker)
        guard.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), 0, null)
        ticker.advance(Duration.ofMinutes(50))
        guard.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), 0, null)
        ticker.advance(Duration.ofMinutes(11))
        source.failing = true

        // The set was fetched 61 minutes ago and Clerk is down: it is past the tolerance.
        assertFailsWith<RemoteKeySourceException> { guard.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), 0, null) }
    }
}
