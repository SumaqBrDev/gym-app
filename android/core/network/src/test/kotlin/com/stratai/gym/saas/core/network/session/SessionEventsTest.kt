package com.stratai.gym.saas.core.network.session

import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionEventsTest {
    @Test
    fun `delivers published events to a collector in order`() = runTest {
        val events = SessionEvents()
        events.events.test {
            events.publish(SessionEvent.Unauthenticated)
            events.publish(SessionEvent.PasswordChangeRequired)
            assertEquals(SessionEvent.Unauthenticated, awaitItem())
            assertEquals(SessionEvent.PasswordChangeRequired, awaitItem())
        }
    }

    @Test
    fun `does not replay past events to a late collector`() = runTest {
        val events = SessionEvents()
        events.publish(SessionEvent.Unauthenticated)
        events.events.test {
            events.publish(SessionEvent.MembershipExpired)
            assertEquals(SessionEvent.MembershipExpired, awaitItem())
        }
    }

    @Test
    fun `publishing never suspends or fails when nobody is collecting`() {
        val events = SessionEvents()
        repeat(100) { events.publish(SessionEvent.Unauthenticated) }
    }

    @Test
    fun `a blocking state published before anyone subscribes is still readable`() {
        val events = SessionEvents()
        assertEquals(SessionState.Active, events.state.value)
        events.publish(SessionEvent.Blocked(BlockReason.GYM_EXPIRED))
        assertEquals(SessionState.Blocked(BlockReason.GYM_EXPIRED), events.state.value)
    }

    @Test
    fun `each blocking event maps to its state and the latest one wins`() {
        val events = SessionEvents()
        events.publish(SessionEvent.Unauthenticated)
        assertEquals(SessionState.Unauthenticated, events.state.value)
        events.publish(SessionEvent.PasswordChangeRequired)
        assertEquals(SessionState.PasswordChangeRequired, events.state.value)
    }

    @Test
    fun `a membership expiry is an event only and does not change the blocking state`() {
        val events = SessionEvents()
        events.publish(SessionEvent.MembershipExpired)
        assertEquals(SessionState.Active, events.state.value)
    }

    @Test
    fun `reset returns to active after the user signs in again`() {
        val events = SessionEvents()
        events.publish(SessionEvent.Unauthenticated)
        events.reset()
        assertEquals(SessionState.Active, events.state.value)
    }
}
