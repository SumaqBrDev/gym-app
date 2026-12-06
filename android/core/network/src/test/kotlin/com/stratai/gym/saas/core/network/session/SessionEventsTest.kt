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
}
