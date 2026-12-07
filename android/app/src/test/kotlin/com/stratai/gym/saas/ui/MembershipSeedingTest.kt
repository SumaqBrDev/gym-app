package com.stratai.gym.saas.ui

import com.stratai.gym.saas.core.auth.AppSession
import com.stratai.gym.saas.core.auth.Membership
import com.stratai.gym.saas.core.auth.Profile
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.network.api.model.Role
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MembershipSeedingTest {
    private val status = MembershipStatus()

    private fun ready(role: Role = Role.MEMBER, membership: Membership? = null) = AppSession.Ready(
        Profile(
            userId = "m-1", role = role, locale = "en", gymId = "g", gymName = "Fit", logoMediaId = null, logoUrl = null,
            mustChangePassword = false, membership = membership,
        ),
    )

    private val ended = Membership(LocalDate.of(2026, 11, 30), expired = true)
    private val running = Membership(LocalDate.of(2027, 6, 30), expired = false)

    @Test
    fun `an expired membership reported by the profile is known before any write`() = runTest {
        status.seedFrom(ready(membership = ended))

        assertTrue(status.isExpired("m-1").first())
    }

    @Test
    fun `a renewed membership clears the flag that an earlier refusal set`() = runTest {
        status.markExpired("m-1")

        status.seedFrom(ready(membership = running))

        assertFalse(status.isExpired("m-1").first())
    }

    @Test
    fun `a profile without membership data leaves what the app already learned`() = runTest {
        status.markExpired("m-1")

        status.seedFrom(ready(membership = null))

        assertTrue(status.isExpired("m-1").first())
    }

    @Test
    fun `only a member's profile counts, and other sessions change nothing`() = runTest {
        status.seedFrom(ready(role = Role.TRAINER, membership = ended))
        status.seedFrom(AppSession.SignedOut)
        status.seedFrom(AppSession.Starting)

        assertFalse(status.isExpired("m-1").first())
    }
}
