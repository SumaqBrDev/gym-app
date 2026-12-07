package com.stratai.gym.saas.catalog.adapter.out.persistence

import com.stratai.gym.saas.media.api.MediaReferenceChecker
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** The media exercises claim as their video or gallery image, retired ones included (their programs and logs still show them); read as `SYSTEM`. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcExerciseMediaReferences(private val jdbc: JdbcTemplate) : MediaReferenceChecker {

    override fun referenced(ids: Set<UUID>): Set<UUID> {
        if (ids.isEmpty()) return emptySet()
        val marks = ids.joinToString { "?" }
        val args = ids.toTypedArray()
        return jdbc.query(
            "select media_id from exercise where media_id in ($marks) union select media_id from exercise_image where media_id in ($marks)",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, *args, *args,
        ).toSet()
    }
}
