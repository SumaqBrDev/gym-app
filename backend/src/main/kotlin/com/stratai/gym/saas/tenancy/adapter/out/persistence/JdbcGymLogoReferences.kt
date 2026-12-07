package com.stratai.gym.saas.tenancy.adapter.out.persistence

import com.stratai.gym.saas.media.api.MediaReferenceChecker
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** The media a gym claims as its logo; read as `SYSTEM`, which sees every gym. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcGymLogoReferences(private val jdbc: JdbcTemplate) : MediaReferenceChecker {

    override fun referenced(ids: Set<UUID>): Set<UUID> {
        if (ids.isEmpty()) return emptySet()
        val marks = ids.joinToString { "?" }
        return jdbc.query("select logo_media_id from gym where logo_media_id in ($marks)", { rs, _ -> rs.getObject(1, UUID::class.java) }, *ids.toTypedArray()).toSet()
    }
}
