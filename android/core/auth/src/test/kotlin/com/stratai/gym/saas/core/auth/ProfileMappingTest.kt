package com.stratai.gym.saas.core.auth

import com.stratai.gym.saas.core.network.api.model.Me
import com.stratai.gym.saas.core.network.api.model.MeMembership
import com.stratai.gym.saas.core.network.api.model.Role
import java.time.LocalDate
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileMappingTest {
    private val id = UUID.fromString("3f2b8c1e-0000-4000-8000-000000000001")
    private val program = UUID.fromString("3f2b8c1e-0000-4000-8000-0000000000a1")

    @Test
    fun `a member keeps the end of the membership, whether it expired and the program they follow`() {
        val me = Me(
            id = id, role = Role.MEMBER, locale = Me.Locale.ES,
            membership = MeMembership(validUntil = LocalDate.of(2026, 12, 31), expired = true),
            activeProgramId = program,
        )

        val profile = me.toProfile()

        assertEquals(Membership(LocalDate.of(2026, 12, 31), expired = true), profile.membership)
        assertEquals(program.toString(), profile.activeProgramId)
    }

    @Test
    fun `an older server or a non-member gives no membership and no program`() {
        val profile = Me(id = id, role = Role.TRAINER, locale = Me.Locale.EN).toProfile()

        assertNull(profile.membership)
        assertNull(profile.activeProgramId)
    }
}
