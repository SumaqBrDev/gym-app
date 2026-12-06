package com.stratai.gym.saas.identity.adapter.out.persistence

import com.stratai.gym.saas.identity.application.AppUserRepository
import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserId
import java.sql.ResultSet
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * Native SQL adapter: identity resolution spans tenants (the SUPERADMIN has no gym), which a
 * `@TenantId` entity cannot express, so it reads rows directly and relies on row level security.
 * `MANDATORY` makes a call outside a transaction fail loudly rather than silently see zero rows.
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcAppUserRepository(private val jdbc: JdbcTemplate) : AppUserRepository {

    override fun findByClerkUserId(clerkUserId: String): AppUser? =
        jdbc.query(
            "select id, gym_id, clerk_user_id, username, display_name, role, status, must_change_password " +
                "from app_user where clerk_user_id = ?",
            { rs, _ -> rs.toAppUser() },
            clerkUserId,
        ).firstOrNull()

    private fun ResultSet.toAppUser() = AppUser(
        id = UserId(getObject("id", UUID::class.java)),
        gymId = getObject("gym_id", UUID::class.java)?.let(::GymId),
        clerkUserId = getString("clerk_user_id"),
        username = getString("username"),
        displayName = getString("display_name"),
        role = Role.valueOf(getString("role")),
        status = UserStatus.valueOf(getString("status")),
        mustChangePassword = getBoolean("must_change_password"),
    )
}
