package com.stratai.gym.saas.identity.adapter.out.persistence

import com.stratai.gym.saas.identity.application.AppUserRepository
import com.stratai.gym.saas.identity.application.DuplicateUsernameException
import com.stratai.gym.saas.identity.application.SUPERADMIN_BOOTSTRAP_LOCK
import com.stratai.gym.saas.identity.application.UserFilter
import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.identity.domain.UserDetail
import com.stratai.gym.saas.identity.domain.UserOrigin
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
            "select $COLUMNS from app_user where clerk_user_id = ?",
            { rs, _ -> rs.toAppUser() },
            clerkUserId,
        ).firstOrNull()

    override fun findById(id: UserId): AppUser? =
        jdbc.query(
            "select $COLUMNS from app_user where id = ?",
            { rs, _ -> rs.toAppUser() },
            id.value,
        ).firstOrNull()

    override fun findDetail(id: UserId): UserDetail? =
        jdbc.query(
            "$DETAIL_SELECT where u.id = ?",
            { rs, _ -> rs.toDetail() },
            id.value,
        ).firstOrNull()

    override fun search(gymId: GymId, filter: UserFilter): List<UserDetail> {
        val (where, args) = filterClause(gymId, filter)
        return jdbc.query(
            "$DETAIL_SELECT where $where order by u.username, u.id limit ? offset ?",
            { rs, _ -> rs.toDetail() },
            *args, filter.limit, filter.offset,
        )
    }

    override fun findActiveMembersOfTrainer(gymId: GymId, trainerId: UserId, limit: Int): List<UserDetail> = jdbc.query(
        "$DETAIL_SELECT where u.gym_id = ? and u.role = 'MEMBER' and u.status = 'ACTIVE' and m.trainer_id = ? " +
            "order by u.display_name, u.username, u.id limit ?",
        { rs, _ -> rs.toDetail() },
        gymId.value, trainerId.value, limit,
    )

    override fun count(gymId: GymId, filter: UserFilter): Long {
        val (where, args) = filterClause(gymId, filter)
        return checkNotNull(jdbc.queryForObject("select count(*) from app_user u where $where", Long::class.java, *args))
    }

    override fun updateDisplayName(id: UserId, gymId: GymId, displayName: String): UserDetail? {
        val changed = jdbc.update("update app_user set display_name = ? where id = ? and gym_id = ?", displayName, id.value, gymId.value)
        return if (changed == 1) findDetail(id) else null
    }

    /** The WHERE clause and its arguments; the search text is escaped so `%` and `_` match themselves. */
    private fun filterClause(gymId: GymId, filter: UserFilter): Pair<String, Array<Any>> {
        val clauses = mutableListOf("u.gym_id = ?", "u.role in ('TRAINER', 'MEMBER')")
        val args = mutableListOf<Any>(gymId.value)
        filter.role?.let { clauses += "u.role = ?"; args += it.name }
        filter.status?.let { clauses += "u.status = ?"; args += it.name }
        filter.text?.let {
            val pattern = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            clauses += "(u.username ilike ? or u.display_name ilike ?)"
            args += pattern; args += pattern
        }
        return clauses.joinToString(" and ") to args.toTypedArray()
    }

    override fun findGymAdmins(gymId: GymId): List<AppUser> =
        jdbc.query(
            "select $COLUMNS from app_user where gym_id = ? and role = 'GYM_ADMIN' order by username",
            { rs, _ -> rs.toAppUser() },
            gymId.value,
        )

    override fun insertPending(
        id: UserId,
        gymId: GymId,
        role: Role,
        username: String,
        displayName: String,
        membershipValidUntil: LocalDate?,
        origin: UserOrigin,
    ) {
        try {
            jdbc.update(
                "insert into app_user (id, gym_id, username, display_name, role, status, must_change_password, origin) " +
                    "values (?, ?, ?, ?, ?, 'PENDING', ?, ?)",
                id.value, gymId.value, username, displayName, role.name, origin == UserOrigin.ADMIN, origin.name,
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

    override fun insertPendingSuperadmin(id: UserId, username: String, displayName: String) {
        try {
            jdbc.update(
                "insert into app_user (id, gym_id, username, display_name, role, status, must_change_password) " +
                    "values (?, null, ?, ?, 'SUPERADMIN', 'PENDING', true)",
                id.value, username, displayName,
            )
        } catch (e: DuplicateKeyException) {
            throw DuplicateUsernameException()
        }
    }

    override fun superadminStatuses(): List<UserStatus> =
        jdbc.query("select status from app_user where role = 'SUPERADMIN'", { rs, _ -> UserStatus.valueOf(rs.getString("status")) })

    override fun findStaleSuperadmins(staleAfter: Duration): List<AppUser> =
        jdbc.query(
            "select $COLUMNS from app_user where role = 'SUPERADMIN' and status in ('PENDING', 'FAILED') " +
                "and updated_at < now() - make_interval(secs => ?) order by updated_at, id",
            { rs, _ -> rs.toAppUser() },
            staleAfter.toMillis() / 1000.0,
        )

    override fun lockSuperadminBootstrap() {
        jdbc.queryForList("select pg_advisory_xact_lock(?)", SUPERADMIN_BOOTSTRAP_LOCK)
    }

    override fun findByIdForUpdate(id: UserId): AppUser? =
        jdbc.query(
            "select $COLUMNS from app_user where id = ? for update",
            { rs, _ -> rs.toAppUser() },
            id.value,
        ).firstOrNull()

    override fun countOpenSelfRegistrations(gymId: GymId): Long = checkNotNull(
        jdbc.queryForObject(
            "select count(*) from app_user where gym_id = ? and origin = 'SELF' and status in ('AWAITING_APPROVAL', 'PENDING', 'FAILED')",
            Long::class.java, gymId.value,
        ),
    )

    override fun approve(id: UserId, fence: Long): Boolean =
        jdbc.update(
            "update app_user set status = 'ACTIVE', approved_at = now(), updated_at = now(), version = version + 1 " +
                "where id = ? and version = ? and status = 'AWAITING_APPROVAL' and origin = 'SELF'",
            id.value, fence,
        ) == 1

    override fun findExpiredRegistrationIds(olderThan: Duration, limit: Int): List<UserId> =
        jdbc.query(
            "select id from app_user where status = 'AWAITING_APPROVAL' and origin = 'SELF' " +
                "and created_at < now() - make_interval(secs => ?) order by created_at, id limit ?",
            { rs, _ -> UserId(rs.getObject("id", UUID::class.java)) },
            olderThan.toMillis() / 1000.0, limit,
        )

    override fun resume(id: UserId, staleAfter: Duration): Boolean =
        jdbc.update(
            "update app_user set status = 'PENDING', updated_at = now(), version = version + 1 where id = ? " +
                "and (status = 'FAILED' or (status = 'PENDING' and updated_at < now() - make_interval(secs => ?)))",
            id.value, staleAfter.toMillis() / 1000.0,
        ) == 1

    override fun activate(id: UserId, clerkUserId: String, fence: Long): Boolean =
        jdbc.update(
            "update app_user set clerk_user_id = ?, status = case origin when 'SELF' then 'AWAITING_APPROVAL' else 'ACTIVE' end, " +
                "must_change_password = (origin = 'ADMIN'), " +
                "updated_at = now(), version = version + 1 " +
                "where id = ? and version = ? and status = 'PENDING' and clerk_user_id is null",
            clerkUserId, id.value, fence,
        ) == 1

    override fun requirePasswordChange(id: UserId) {
        jdbc.update("update app_user set must_change_password = true, updated_at = now(), version = version + 1 where id = ?", id.value)
    }

    override fun clearPasswordChange(id: UserId, fence: Long): Boolean =
        jdbc.update(
            "update app_user set must_change_password = false, updated_at = now(), version = version + 1 where id = ? and version = ?",
            id.value, fence,
        ) == 1

    override fun findStaleIds(staleAfter: Duration, limit: Int): List<UserId> =
        jdbc.query(
            "select id from app_user where status in ('PENDING', 'FAILED') and role <> 'SUPERADMIN' " +
                "and updated_at < now() - make_interval(secs => ?) order by updated_at, id limit ?",
            { rs, _ -> UserId(rs.getObject("id", UUID::class.java)) },
            staleAfter.toMillis() / 1000.0, limit,
        )

    override fun unassignMembers(trainerId: UserId, gymId: GymId): Int =
        jdbc.update("update member_profile set trainer_id = null where trainer_id = ? and gym_id = ?", trainerId.value, gymId.value)

    override fun assignTrainer(memberId: UserId, gymId: GymId, trainerId: UserId?): Boolean =
        jdbc.update("update member_profile set trainer_id = ? where user_id = ? and gym_id = ?", trainerId?.value, memberId.value, gymId.value) == 1

    override fun clearActiveProgram(memberId: UserId, gymId: GymId, programId: UUID): Boolean = jdbc.update(
        "update member_profile set active_program_id = null, active_program_since = null where user_id = ? and gym_id = ? and active_program_id = ?",
        memberId.value, gymId.value, programId,
    ) == 1

    override fun setActiveProgram(memberId: UserId, gymId: GymId, programId: UUID?, since: LocalDate?): Boolean = jdbc.update(
        "update member_profile set active_program_id = ?, active_program_since = ? where user_id = ? and gym_id = ?",
        programId, since, memberId.value, gymId.value,
    ) == 1

    override fun setMembershipValidUntil(memberId: UserId, gymId: GymId, validUntil: LocalDate): Boolean =
        jdbc.update("update member_profile set membership_valid_until = ? where user_id = ? and gym_id = ?", validUntil, memberId.value, gymId.value) == 1

    override fun setStatus(id: UserId, status: UserStatus, fence: Long): Boolean =
        jdbc.update(
            "update app_user set status = ?, updated_at = now(), version = version + 1 where id = ? and version = ?",
            status.name, id.value, fence,
        ) == 1

    override fun delete(id: UserId, fence: Long): Boolean {
        jdbc.update(
            "delete from member_profile where user_id = ? and exists (select 1 from app_user where id = ? and version = ?)",
            id.value, id.value, fence,
        )
        return jdbc.update("delete from app_user where id = ? and version = ?", id.value, fence) == 1
    }

    private fun ResultSet.toAppUser() = AppUser(
        id = UserId(getObject("id", UUID::class.java)),
        gymId = getObject("gym_id", UUID::class.java)?.let(::GymId),
        clerkUserId = getString("clerk_user_id"),
        username = getString("username"),
        displayName = getString("display_name"),
        role = Role.valueOf(getString("role")),
        status = UserStatus.valueOf(getString("status")),
        mustChangePassword = getBoolean("must_change_password"),
        version = getLong("version"),
        origin = UserOrigin.valueOf(getString("origin")),
        approvedAt = getTimestamp("approved_at")?.toInstant(),
    )

    private fun ResultSet.toDetail() = UserDetail(
        user = toAppUser(),
        trainerId = getObject("trainer_id", UUID::class.java)?.let(::UserId),
        membershipValidUntil = getObject("membership_valid_until", LocalDate::class.java),
        activeProgramId = getObject("active_program_id", UUID::class.java),
        activeProgramSince = getObject("active_program_since", LocalDate::class.java),
    )

    private companion object {
        const val COLUMNS = "id, gym_id, clerk_user_id, username, display_name, role, status, must_change_password, version, origin, approved_at"
        const val DETAIL_SELECT = "select u.id, u.gym_id, u.clerk_user_id, u.username, u.display_name, u.role, u.status, " +
            "u.must_change_password, u.version, u.origin, u.approved_at, m.trainer_id, m.membership_valid_until, m.active_program_id, m.active_program_since " +
            "from app_user u left join member_profile m on m.user_id = u.id"
    }
}
