package com.stratai.gym.saas.identity.adapter.out.persistence

import com.stratai.gym.saas.identity.application.PrincipalLoader
import com.stratai.gym.saas.identity.domain.GymAccess
import com.stratai.gym.saas.identity.domain.PrincipalSnapshot
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserId
import java.sql.ResultSet
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

/**
 * One native read joining user, gym and member profile. It runs before the tenant is known, so the
 * caller binds `SYSTEM` first and row level security lets it see across gyms.
 */
@Repository
@Transactional(readOnly = true)
class JdbcPrincipalLoader(private val jdbc: JdbcTemplate) : PrincipalLoader {

    override fun load(clerkUserId: String): PrincipalSnapshot? =
        jdbc.query(
            "select u.id, u.gym_id, u.role, u.status, u.must_change_password, " +
                "g.status as gym_status, g.valid_until, g.timezone, m.membership_valid_until " +
                "from app_user u left join gym g on g.id = u.gym_id " +
                "left join member_profile m on m.user_id = u.id where u.clerk_user_id = ?",
            { rs, _ -> rs.toSnapshot() },
            clerkUserId,
        ).firstOrNull()

    private fun ResultSet.toSnapshot() = PrincipalSnapshot(
        userId = UserId(getObject("id", UUID::class.java)),
        gymId = getObject("gym_id", UUID::class.java)?.let(::GymId),
        role = Role.valueOf(getString("role")),
        status = UserStatus.valueOf(getString("status")),
        mustChangePassword = getBoolean("must_change_password"),
        gym = getString("gym_status")?.let {
            GymAccess(
                active = it == "ACTIVE",
                validUntil = getObject("valid_until", LocalDate::class.java),
                timezone = ZoneId.of(getString("timezone")),
            )
        },
        membershipValidUntil = getObject("membership_valid_until", LocalDate::class.java),
    )
}
