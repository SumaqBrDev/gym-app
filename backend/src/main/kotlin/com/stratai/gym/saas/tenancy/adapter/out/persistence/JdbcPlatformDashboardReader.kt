package com.stratai.gym.saas.tenancy.adapter.out.persistence

import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.tenancy.application.EXPIRING_SOON_DAYS
import com.stratai.gym.saas.tenancy.application.ExpiringGym
import com.stratai.gym.saas.tenancy.application.GymCounts
import com.stratai.gym.saas.tenancy.application.GymMemberCount
import com.stratai.gym.saas.tenancy.application.PlatformDashboard
import com.stratai.gym.saas.tenancy.application.PlatformDashboardReader
import com.stratai.gym.saas.tenancy.application.UserCounts
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * Read model of the superadmin dashboard: native SQL, read-only, aggregates only. It runs as the SUPERADMIN, a
 * privileged role for row level security, so it spans every gym.
 *
 * It also reads `app_user`, which belongs to `identity`. That is a table-level coupling on purpose: the dashboard
 * needs counts and admin logins across tenants in one query, and the module boundary the build enforces is the
 * Java/Kotlin one. Nothing is written, and no member column (name, status detail, trainer, profile) is selected.
 *
 * Each gym's "today" is the date of the given instant in the gym's own timezone, so a gym is judged by its own calendar.
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY, readOnly = true)
class JdbcPlatformDashboardReader(private val jdbc: JdbcTemplate) : PlatformDashboardReader {

    override fun read(at: Instant): PlatformDashboard {
        val now = Timestamp.from(at)
        return PlatformDashboard(gymCounts(now), userCounts(), membersByGym(), expiringSoon(now))
    }

    private fun gymCounts(now: Timestamp): GymCounts = checkNotNull(
        jdbc.queryForObject(
            """
            select count(*) as total,
                   count(*) filter (where status = 'ACTIVE' and valid_until >= today) as active,
                   count(*) filter (where status = 'INACTIVE') as inactive,
                   count(*) filter (where status = 'ACTIVE' and valid_until < today) as expired,
                   count(*) filter (where status = 'ACTIVE' and valid_until between today and today + ?) as expiring_soon
            from (select status, valid_until, (cast(? as timestamptz) at time zone timezone)::date as today from gym) g
            """.trimIndent(),
            { rs, _ -> GymCounts(rs.getInt("total"), rs.getInt("active"), rs.getInt("inactive"), rs.getInt("expired"), rs.getInt("expiring_soon")) },
            EXPIRING_SOON_DAYS, now,
        ),
    )

    private fun userCounts(): UserCounts = checkNotNull(
        jdbc.queryForObject(
            """
            select count(*) filter (where role = 'GYM_ADMIN') as gym_admins,
                   count(*) filter (where role = 'TRAINER') as trainers,
                   count(*) filter (where role = 'MEMBER') as members
            from app_user where status = 'ACTIVE'
            """.trimIndent(),
            { rs, _ -> UserCounts(rs.getInt("gym_admins"), rs.getInt("trainers"), rs.getInt("members")) },
        ),
    )

    private fun membersByGym(): List<GymMemberCount> = jdbc.query(
        """
        select g.id, g.code, g.name, count(u.id) as members
        from gym g left join app_user u on u.gym_id = g.id and u.role = 'MEMBER' and u.status = 'ACTIVE'
        group by g.id order by g.code
        """.trimIndent(),
        { rs, _ -> GymMemberCount(GymId(rs.getObject("id", UUID::class.java)), rs.getString("code"), rs.getString("name"), rs.getInt("members")) },
    )

    private fun expiringSoon(now: Timestamp): List<ExpiringGym> = jdbc.query(
        """
        select g.id, g.code, g.name, g.logo_media_id, g.valid_until, g.valid_until - g.today as days_left,
               (select string_agg(u.username, ',' order by u.username)
                  from app_user u where u.gym_id = g.id and u.role = 'GYM_ADMIN' and u.status = 'ACTIVE') as admins
        from (select *, (cast(? as timestamptz) at time zone timezone)::date as today from gym) g
        where g.status = 'ACTIVE' and g.valid_until between g.today and g.today + ?
        order by g.valid_until, g.code
        """.trimIndent(),
        { rs, _ ->
            ExpiringGym(
                gymId = GymId(rs.getObject("id", UUID::class.java)),
                code = rs.getString("code"),
                name = rs.getString("name"),
                logoMediaId = rs.getObject("logo_media_id", UUID::class.java),
                validUntil = rs.getObject("valid_until", LocalDate::class.java),
                daysLeft = rs.getInt("days_left"),
                adminUsernames = rs.getString("admins")?.split(',').orEmpty(),
            )
        },
        now, EXPIRING_SOON_DAYS,
    )
}
