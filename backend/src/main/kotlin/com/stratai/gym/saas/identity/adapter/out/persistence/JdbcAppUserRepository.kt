package com.stratai.gym.saas.identity.adapter.out.persistence

import com.stratai.gym.saas.identity.application.AppUserRepository
import com.stratai.gym.saas.identity.application.DuplicateUsernameException
import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserId
import java.sql.ResultSet
import java.time.Duration
import java.time.LocalDate
import java.util.UUID
import org.springframework.dao.DuplicateKeyException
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

    override fun findById(id: UserId): AppUser? =
        jdbc.query(
            "select id, gym_id, clerk_user_id, username, display_name, role, status, must_change_password " +
                "from app_user where id = ?",
            { rs, _ -> rs.toAppUser() },
            id.value,
        ).firstOrNull()

    override fun insertPending(
        id: UserId,
        gymId: GymId,
        role: Role,
        username: String,
        displayName: String,
        membershipValidUntil: LocalDate?,
    ) {
        try {
            jdbc.update(
                "insert into app_user (id, gym_id, username, display_name, role, status, must_change_password) " +
                    "values (?, ?, ?, ?, ?, 'PENDING', true)",
                id.value, gymId.value, username, displayName, role.name,
            )
        } catch (e: DuplicateKeyException) {
            throw DuplicateUsernameException()
        }
        if (role == Role.MEMBER) {
            jdbc.update(
                "insert into member_profile (user_id, gym_id, membership_valid_until) values (?, ?, ?)",
                id.value, gymId.value, requireNotNull(membershipValidUntil) { "A member needs a membership end date" },
            )
        }
    }

    override fun findByIdForUpdate(id: UserId): AppUser? =
        jdbc.query(
            "select id, gym_id, clerk_user_id, username, display_name, role, status, must_change_password " +
                "from app_user where id = ? for update",
            { rs, _ -> rs.toAppUser() },
            id.value,
        ).firstOrNull()

    override fun resume(id: UserId, staleAfter: Duration): Boolean =
        jdbc.update(
            "update app_user set status = 'PENDING', updated_at = now(), version = version + 1 where id = ? " +
                "and (status = 'FAILED' or (status = 'PENDING' and updated_at < now() - make_interval(secs => ?)))",
            id.value, staleAfter.toMillis() / 1000.0,
        ) == 1

    override fun activate(id: UserId, clerkUserId: String): Boolean =
        jdbc.update(
            "update app_user set clerk_user_id = ?, status = 'ACTIVE', must_change_password = true, " +
                "updated_at = now(), version = version + 1 " +
                "where id = ? and status = 'PENDING' and clerk_user_id is null",
            clerkUserId, id.value,
        ) == 1

    override fun setStatus(id: UserId, status: UserStatus) = requireOneRow(
        jdbc.update(
            "update app_user set status = ?, updated_at = now(), version = version + 1 where id = ?",
            status.name, id.value,
        ),
        id,
    )

    override fun delete(id: UserId) {
        jdbc.update("delete from member_profile where user_id = ?", id.value)
        jdbc.update("delete from app_user where id = ?", id.value)
    }

    /** An update that touches no row means the user is gone or hidden by row level security: never silently succeed. */
    private fun requireOneRow(updated: Int, id: UserId) = check(updated == 1) { "User $id was not updated" }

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
