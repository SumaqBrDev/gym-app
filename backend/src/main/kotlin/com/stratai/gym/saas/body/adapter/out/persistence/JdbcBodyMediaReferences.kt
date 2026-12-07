package com.stratai.gym.saas.body.adapter.out.persistence

import com.stratai.gym.saas.media.api.MediaReferenceChecker
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** The media claimed as a progress photo or as a member's avatar; read as `SYSTEM`, which sees every gym. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcBodyMediaReferences(private val jdbc: JdbcTemplate) : MediaReferenceChecker {

    override fun referenced(ids: Set<UUID>): Set<UUID> {
        if (ids.isEmpty()) return emptySet()
        val marks = ids.joinToString { "?" }
        val args = (ids.toList() + ids.toList()).toTypedArray()
        return jdbc.query(
            "select media_id from progress_photo where media_id in ($marks) union select avatar_media_id from member_profile where avatar_media_id in ($marks)",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, *args,
        ).toSet()
    }
}
