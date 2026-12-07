package com.stratai.gym.saas.catalog.adapter.out.persistence

import com.stratai.gym.saas.catalog.application.ExerciseImageRepository
import com.stratai.gym.saas.catalog.domain.ExerciseGallery
import java.util.UUID
import org.springframework.dao.PermissionDeniedDataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** Native SQL over `exercise_image`; row level security derives what the caller reads and writes from the exercise. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcExerciseImageRepository(private val jdbc: JdbcTemplate) : ExerciseImageRepository {

    override fun findByExercises(ids: Set<UUID>): Map<UUID, List<UUID>> {
        if (ids.isEmpty()) return emptyMap()
        val marks = ids.joinToString { "?" }
        return jdbc.query(
            "select exercise_id, media_id from exercise_image where exercise_id in ($marks) order by exercise_id, position",
            { rs, _ -> rs.getObject(1, UUID::class.java) to rs.getObject(2, UUID::class.java) }, *ids.toTypedArray(),
        ).groupBy({ it.first }, { it.second })
    }

    /**
     * Serialized per exercise by a row lock. A caller that cannot write the exercise (another gym's, or a global one for
     * a gym role) gets no row from the locking read, which is refused here instead of silently doing nothing.
     */
    override fun replace(exerciseId: UUID, gallery: ExerciseGallery) {
        if (jdbc.queryForList("select 1 from exercise where id = ? for update", exerciseId).isEmpty()) {
            throw PermissionDeniedDataAccessException("the exercise $exerciseId does not exist or cannot be written by the caller", IllegalStateException("not writable"))
        }
        jdbc.update("delete from exercise_image where exercise_id = ?", exerciseId)
        gallery.mediaIds.zip(gallery.positions()).forEach { (mediaId, position) ->
            jdbc.update("insert into exercise_image (exercise_id, position, media_id) values (?, ?, ?)", exerciseId, position, mediaId)
        }
    }
}
