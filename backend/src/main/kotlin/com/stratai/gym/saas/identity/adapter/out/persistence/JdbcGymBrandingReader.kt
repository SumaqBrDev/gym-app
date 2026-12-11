package com.stratai.gym.saas.identity.adapter.out.persistence

import com.stratai.gym.saas.identity.application.GymBranding
import com.stratai.gym.saas.identity.application.GymBrandingReader
import com.stratai.gym.saas.identity.application.RegistrationTarget
import com.stratai.gym.saas.shared.GymId
import java.time.LocalDate
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * Native SQL read of a gym's branding. The caller resolves its identity before it has a tenant, so
 * the read runs under the `SYSTEM` role and relies on row level security like [JdbcAppUserRepository].
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcGymBrandingReader(private val jdbc: JdbcTemplate) : GymBrandingReader {

    override fun findById(gymId: GymId): GymBranding? =
        jdbc.query(
            "select code, name, logo_media_id, language, timezone from gym where id = ?",
            { rs, _ ->
                GymBranding(
                    code = rs.getString("code"),
                    name = rs.getString("name"),
                    logoMediaId = rs.getObject("logo_media_id", UUID::class.java),
                    language = rs.getString("language"),
                    timezone = rs.getString("timezone"),
                )
            },
            gymId.value,
        ).firstOrNull()

    override fun findRegistrationTarget(code: String): RegistrationTarget? =
        jdbc.query(
            "select id, code, timezone, status, valid_until, member_self_registration from gym where code = ?",
            { rs, _ ->
                RegistrationTarget(
                    gymId = GymId(rs.getObject("id", UUID::class.java)),
                    code = rs.getString("code"),
                    timezone = rs.getString("timezone"),
                    active = rs.getString("status") == "ACTIVE",
                    validUntil = rs.getObject("valid_until", LocalDate::class.java),
                    selfRegistrationEnabled = rs.getBoolean("member_self_registration"),
                )
            },
            code,
        ).firstOrNull()
}
