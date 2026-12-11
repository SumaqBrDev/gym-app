package com.stratai.gym.saas.tenancy.adapter.out.persistence

import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.tenancy.application.DuplicateGymCodeException
import com.stratai.gym.saas.tenancy.application.GymException
import com.stratai.gym.saas.tenancy.application.GymRepository
import com.stratai.gym.saas.tenancy.domain.Gym
import com.stratai.gym.saas.tenancy.domain.GymCode
import com.stratai.gym.saas.tenancy.domain.GymStatus
import java.sql.ResultSet
import java.time.LocalDate
import java.util.UUID
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * Native SQL over `gym`. Platform roles resolve to no tenant in Hibernate, so gyms are not JPA entities; row level
 * security still applies and the superadmin passes it as a privileged role.
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcGymRepository(private val jdbc: JdbcTemplate) : GymRepository {

    override fun insert(gym: Gym) {
        try {
            jdbc.update(
                "insert into gym (id, code, name, language, timezone, status, valid_until, logo_media_id) values (?, ?, ?, ?, ?, ?, ?, ?)",
                gym.id.value, gym.code.value, gym.name, gym.language, gym.timezone, gym.status.name, gym.validUntil, gym.logoMediaId,
            )
        } catch (e: DuplicateKeyException) {
            throw DuplicateGymCodeException()
        }
    }

    override fun findAll(): List<Gym> = jdbc.query("select $COLUMNS from gym order by code", { rs, _ -> rs.toGym() })

    override fun findByIdForUpdate(id: GymId): Gym? =
        jdbc.query("select $COLUMNS from gym where id = ? for update", { rs, _ -> rs.toGym() }, id.value).firstOrNull()

    override fun findById(id: GymId): Gym? =
        jdbc.query("select $COLUMNS from gym where id = ?", { rs, _ -> rs.toGym() }, id.value).firstOrNull()

    override fun update(gym: Gym) = linkingLogo {
        jdbc.update(
            "update gym set name = ?, language = ?, timezone = ?, status = ?, valid_until = ?, logo_media_id = ?, version = version + 1 where id = ?",
            gym.name, gym.language, gym.timezone, gym.status.name, gym.validUntil, gym.logoMediaId, gym.id.value,
        )
    }

    override fun updateBranding(id: GymId, name: String, language: String, logoMediaId: UUID?, memberSelfRegistration: Boolean) = linkingLogo {
        jdbc.update(
            "update gym set name = ?, language = ?, logo_media_id = ?, member_self_registration = ?, version = version + 1 where id = ?",
            name, language, logoMediaId, memberSelfRegistration, id.value,
        )
    }

    /**
     * The logo foreign key refuses a media the cleanup deleted after the use case checked it; that is a media that cannot
     * be used, like any other, not a server error.
     */
    private fun linkingLogo(write: () -> Unit) {
        try {
            write()
        } catch (e: DataIntegrityViolationException) {
            if (e.message?.contains("gym_logo_media_fk") == true) throw GymException.Invalid("logoMediaId must be a completed logo of this gym")
            throw e
        }
    }

    private fun ResultSet.toGym() = Gym(
        id = GymId(getObject("id", UUID::class.java)),
        code = GymCode.of(getString("code")),
        name = getString("name"),
        language = getString("language"),
        timezone = getString("timezone"),
        status = GymStatus.valueOf(getString("status")),
        validUntil = getObject("valid_until", LocalDate::class.java),
        logoMediaId = getObject("logo_media_id", UUID::class.java),
        memberSelfRegistration = getBoolean("member_self_registration"),
    )

    private companion object {
        const val COLUMNS = "id, code, name, language, timezone, status, valid_until, logo_media_id, member_self_registration"
    }
}
