package com.stratai.gym.saas.core.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MembershipStatusTest {
    private val status = MembershipStatus()

    @Test
    fun `two members can be expired at once and renew independently`() = runTest {
        status.markExpired("a")
        status.markExpired("b")

        assertTrue(status.isExpired("a").first())
        assertTrue(status.isExpired("b").first())

        status.markActive("a")

        assertFalse(status.isExpired("a").first())
        assertTrue(status.isExpired("b").first())
    }

    @Test
    fun `renewing a member that was never expired changes nothing`() = runTest {
        status.markExpired("a")

        status.markActive("b")

        assertTrue(status.isExpired("a").first())
        assertFalse(status.isExpired("b").first())
    }
}
