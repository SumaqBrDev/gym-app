package com.stratai.gym.saas.identity.domain

import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserId
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The per-request gate (identity-access: Gym status and expiry, Deactivated users, Member membership expiry). */
class AccessGuardTest {
    // 2026-03-10T02:00Z: still 9 March in Sao Paulo (UTC-3), already 10 March in Auckland (UTC+13).
    private val guard = AccessGuard(Clock.fixed(Instant.parse("2026-03-10T02:00:00Z"), ZoneOffset.UTC))
    private val saoPaulo = ZoneId.of("America/Sao_Paulo")
    private val auckland = ZoneId.of("Pacific/Auckland")
    private val march9 = LocalDate.parse("2026-03-09")

    private fun principal(
        role: Role = Role.TRAINER,
        status: UserStatus = UserStatus.ACTIVE,
        mustChangePassword: Boolean = false,
        gym: GymAccess? = GymAccess(active = true, validUntil = march9, timezone = saoPaulo),
        membershipValidUntil: LocalDate? = null,
    ) = PrincipalSnapshot(
        userId = UserId(UUID.randomUUID()),
        gymId = if (role == Role.SUPERADMIN) null else GymId(UUID.randomUUID()),
        role = role,
        status = status,
        mustChangePassword = mustChangePassword,
        gym = gym,
        membershipValidUntil = membershipValidUntil,
    )

    private fun check(p: PrincipalSnapshot, readOnly: Boolean = true, passwordExempt: Boolean = false) =
        guard.check(p, RequestKind(readOnly = readOnly, allowedWhilePasswordChangePending = passwordExempt))

    @Test
    fun `an active user of an active valid gym passes`() {
        assertNull(check(principal()))
    }

    @Test
    fun `a disabled user is USER_DISABLED and a pending or failed one is FORBIDDEN`() {
        assertEquals(AccessDenial.USER_DISABLED, check(principal(status = UserStatus.DISABLED)))
        assertEquals(AccessDenial.FORBIDDEN, check(principal(status = UserStatus.PENDING)))
        assertEquals(AccessDenial.FORBIDDEN, check(principal(status = UserStatus.FAILED)))
    }

    @Test
    fun `an awaiting approval user is ACCOUNT_PENDING_APPROVAL and a rejected one is ACCOUNT_REJECTED`() {
        assertEquals(AccessDenial.ACCOUNT_PENDING_APPROVAL, check(principal(role = Role.MEMBER, status = UserStatus.AWAITING_APPROVAL)))
        assertEquals(AccessDenial.ACCOUNT_REJECTED, check(principal(role = Role.MEMBER, status = UserStatus.REJECTED)))
    }

    @Test
    fun `a gym denial wins over the pending and rejected denials`() {
        val inactive = GymAccess(active = false, validUntil = march9, timezone = saoPaulo)
        val expired = GymAccess(active = true, validUntil = LocalDate.parse("2026-03-08"), timezone = saoPaulo)
        listOf(UserStatus.AWAITING_APPROVAL, UserStatus.REJECTED).forEach {
            assertEquals(AccessDenial.GYM_INACTIVE, check(principal(role = Role.MEMBER, status = it, gym = inactive)))
            assertEquals(AccessDenial.GYM_EXPIRED, check(principal(role = Role.MEMBER, status = it, gym = expired)))
        }
    }

    @Test
    fun `a disabled user is still USER_DISABLED before any gym check`() {
        val inactive = GymAccess(active = false, validUntil = march9, timezone = saoPaulo)
        assertEquals(AccessDenial.USER_DISABLED, check(principal(status = UserStatus.DISABLED, gym = inactive)))
    }

    @Test
    fun `an inactive gym is GYM_INACTIVE for every gym role`() {
        val inactive = GymAccess(active = false, validUntil = march9, timezone = saoPaulo)
        Role.entries.filter { it in setOf(Role.MEMBER, Role.TRAINER, Role.GYM_ADMIN) }.forEach {
            assertEquals(AccessDenial.GYM_INACTIVE, check(principal(role = it, gym = inactive)))
        }
    }

    @Test
    fun `a gym is valid through the whole of its last day in the gym timezone`() {
        assertNull(check(principal(gym = GymAccess(true, march9, saoPaulo))))
        assertEquals(AccessDenial.GYM_EXPIRED, check(principal(gym = GymAccess(true, march9, auckland))))
    }

    @Test
    fun `the superadmin is exempt from gym checks`() {
        assertNull(check(principal(role = Role.SUPERADMIN, gym = null)))
    }

    @Test
    fun `a pending password change blocks everything except the allowlisted requests`() {
        val p = principal(mustChangePassword = true)
        assertEquals(AccessDenial.PASSWORD_CHANGE_REQUIRED, check(p))
        assertEquals(AccessDenial.PASSWORD_CHANGE_REQUIRED, check(p, readOnly = false))
        assertNull(check(p, passwordExempt = true))
    }

    @Test
    fun `an expired member can read but every write is MEMBERSHIP_EXPIRED`() {
        val expired = principal(role = Role.MEMBER, membershipValidUntil = LocalDate.parse("2026-03-08"))
        assertNull(check(expired, readOnly = true))
        assertEquals(AccessDenial.MEMBERSHIP_EXPIRED, check(expired, readOnly = false))
    }

    @Test
    fun `a membership valid through today still writes, judged in the gym timezone`() {
        assertNull(check(principal(role = Role.MEMBER, membershipValidUntil = march9), readOnly = false))
        val auckland = GymAccess(true, LocalDate.parse("2026-12-31"), auckland)
        assertEquals(
            AccessDenial.MEMBERSHIP_EXPIRED,
            check(principal(role = Role.MEMBER, gym = auckland, membershipValidUntil = march9), readOnly = false),
        )
    }

    @Test
    fun `trainers and admins are not affected by membership expiry`() {
        assertNull(check(principal(role = Role.TRAINER, membershipValidUntil = LocalDate.parse("2020-01-01")), readOnly = false))
    }

    @Test
    fun `gym and user blocks win over password and membership`() {
        val p = principal(role = Role.MEMBER, mustChangePassword = true, membershipValidUntil = LocalDate.parse("2020-01-01"), gym = GymAccess(false, march9, saoPaulo))
        assertEquals(AccessDenial.GYM_INACTIVE, check(p, readOnly = false))
    }
}
