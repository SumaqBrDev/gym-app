package com.stratai.gym.saas.catalog.adapter.out.persistence

import com.stratai.gym.saas.catalog.api.ExerciseRef
import com.stratai.gym.saas.catalog.application.ExerciseException
import com.stratai.gym.saas.catalog.application.ExerciseFilter
import com.stratai.gym.saas.catalog.application.ExerciseRepository
import com.stratai.gym.saas.catalog.application.LocalizedExercise
import com.stratai.gym.saas.catalog.application.Page
import com.stratai.gym.saas.catalog.domain.Equipment
import com.stratai.gym.saas.catalog.domain.Exercise
import com.stratai.gym.saas.catalog.domain.ExerciseMediaType
import com.stratai.gym.saas.catalog.domain.ExerciseText
import com.stratai.gym.saas.catalog.domain.MuscleGroup
import com.stratai.gym.saas.shared.GymId
import java.sql.ResultSet
import java.util.UUID
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * Native SQL over `exercise` and `exercise_translation`. Platform roles resolve to no tenant in Hibernate, so these are
 * not JPA entities; row level security still decides what the caller sees and writes, and the superadmin, who passes it
 * as a privileged role, is kept to the global catalog by the explicit `gym_id` condition of every read.
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcExerciseRepository(private val jdbc: JdbcTemplate) : ExerciseRepository {

    override fun search(gymId: GymId?, language: String, filter: ExerciseFilter, limit: Int, offset: Int): Page<LocalizedExercise> {
        // Parameters in order of appearance: the language of the lateral join, then the visibility and the filters.
        val conditions = mutableListOf("e.archived_at is null", "(e.gym_id is null or e.gym_id = ?)")
        val args = mutableListOf<Any?>(gymId?.value)
        filter.muscleGroup?.let { conditions += "e.muscle_group = ?"; args += it.code }
        filter.equipment?.let { conditions += "e.equipment = ?"; args += it.code }
        filter.q?.trim()?.takeIf { it.isNotEmpty() }?.let { conditions += "position(lower(?) in lower(r.name)) > 0"; args += it }
        val from = "from exercise e cross join lateral ($RESOLVED_TEXT) r where ${conditions.joinToString(" and ")}"
        val total = checkNotNull(jdbc.queryForObject("select count(*) $from", Long::class.java, *(listOf<Any?>(language) + args).toTypedArray()))
        val items = jdbc.query(
            "select e.id, e.gym_id, e.muscle_group, e.equipment, e.media_id, e.media_type, r.name, r.description $from order by lower(r.name), e.id limit ? offset ?",
            { rs, _ -> rs.toLocalized() }, *(listOf<Any?>(language) + args + limit + offset).toTypedArray(),
        )
        return Page(items, total, limit, offset)
    }

    override fun findLocalized(id: UUID, gymId: GymId?, language: String): LocalizedExercise? = jdbc.query(
        "select e.id, e.gym_id, e.muscle_group, e.equipment, e.media_id, e.media_type, r.name, r.description " +
            "from exercise e cross join lateral ($RESOLVED_TEXT) r where e.id = ? and e.archived_at is null and (e.gym_id is null or e.gym_id = ?)",
        { rs, _ -> rs.toLocalized() }, language, id, gymId?.value,
    ).firstOrNull()

    override fun findById(id: UUID): Exercise? =
        jdbc.query("select $COLUMNS from exercise e where e.id = ?", { rs, _ -> rs.toExercise() }, id).firstOrNull()?.withTranslations()

    override fun listGlobal(limit: Int, offset: Int): Page<Exercise> {
        val total = checkNotNull(jdbc.queryForObject("select count(*) from exercise where gym_id is null", Long::class.java))
        val items = jdbc.query(
            "select $COLUMNS from exercise e where e.gym_id is null order by " +
                "(select t.name from exercise_translation t where t.exercise_id = e.id and t.locale = 'en'), e.id limit ? offset ?",
            { rs, _ -> rs.toExercise() }, limit, offset,
        )
        return Page(items.map { it.withTranslations() }, total, limit, offset)
    }

    override fun insert(exercise: Exercise) {
        linkingMedia {
            jdbc.update(
                "insert into exercise (id, gym_id, muscle_group, equipment, media_id, media_type) values (?, ?, ?, ?, ?, ?)",
                exercise.id, exercise.gymId?.value, exercise.muscleGroup.code, exercise.equipment.code, exercise.mediaId, exercise.mediaType?.name,
            )
        }
        upsertTranslations(exercise)
    }

    override fun update(exercise: Exercise) {
        linkingMedia {
            jdbc.update(
                "update exercise set muscle_group = ?, equipment = ?, media_id = ?, media_type = ?, version = version + 1 where id = ?",
                exercise.muscleGroup.code, exercise.equipment.code, exercise.mediaId, exercise.mediaType?.name, exercise.id,
            )
        }
        upsertTranslations(exercise)
    }

    override fun delete(id: UUID) {
        jdbc.update("delete from exercise where id = ?", id)
    }

    override fun refs(ids: Set<UUID>, gymId: GymId, language: String): List<ExerciseRef> = jdbc.query(
        "select e.id, e.archived_at is not null as archived, r.name from exercise e cross join lateral ($RESOLVED_TEXT) r " +
            "where e.id in (${ids.joinToString { "?" }}) and (e.gym_id is null or e.gym_id = ?)",
        { rs, _ -> ExerciseRef(rs.getObject("id", UUID::class.java), rs.getString("name"), rs.getBoolean("archived")) },
        *(listOf<Any?>(language) + ids + gymId.value).toTypedArray(),
    )

    override fun lock(id: UUID) {
        jdbc.queryForList("select 1 from exercise where id = ? for update", id)
    }

    override fun archive(id: UUID) {
        jdbc.update("update exercise set archived_at = now(), version = version + 1 where id = ? and archived_at is null", id)
    }

    /**
     * The media foreign key refuses a media the cleanup deleted after the use case checked it; that is a media that cannot
     * be used, like any other, not a server error.
     */
    private fun linkingMedia(write: () -> Unit) {
        try {
            write()
        } catch (e: DataIntegrityViolationException) {
            if (e.message?.contains("exercise_media_id_fkey") == true) {
                throw ExerciseException.Invalid("mediaId must be a completed exercise media of the same scope as the exercise")
            }
            throw e
        }
    }

    private fun upsertTranslations(exercise: Exercise) = exercise.translations.forEach { (locale, text) ->
        jdbc.update(
            "insert into exercise_translation (exercise_id, locale, name, description) values (?, ?, ?, ?) " +
                "on conflict (exercise_id, locale) do update set name = excluded.name, description = excluded.description",
            exercise.id, locale, text.name, text.description,
        )
    }

    private fun Exercise.withTranslations(): Exercise = copy(
        translations = jdbc.query(
            "select locale, name, description from exercise_translation where exercise_id = ?",
            { rs, _ -> rs.getString("locale") to ExerciseText(rs.getString("name"), rs.getString("description")) }, id,
        ).toMap(),
    )

    private fun ResultSet.toLocalized() = LocalizedExercise(
        id = getObject("id", UUID::class.java),
        gymId = getObject("gym_id", UUID::class.java)?.let(::GymId),
        name = getString("name"),
        description = getString("description"),
        muscleGroup = MuscleGroup.parse(getString("muscle_group")),
        equipment = Equipment.parse(getString("equipment")),
        mediaId = getObject("media_id", UUID::class.java),
        mediaType = getString("media_type")?.let(ExerciseMediaType::valueOf),
    )

    private fun ResultSet.toExercise() = Exercise(
        id = getObject("id", UUID::class.java),
        gymId = getObject("gym_id", UUID::class.java)?.let(::GymId),
        muscleGroup = MuscleGroup.parse(getString("muscle_group")),
        equipment = Equipment.parse(getString("equipment")),
        mediaId = getObject("media_id", UUID::class.java),
        mediaType = getString("media_type")?.let(ExerciseMediaType::valueOf),
        archived = getTimestamp("archived_at") != null,
        translations = emptyMap(),
    )

    private companion object {
        const val COLUMNS = "e.id, e.gym_id, e.muscle_group, e.equipment, e.media_id, e.media_type, e.archived_at"

        /** The text in the requested language (the one `?` of the join), else English, else the first language there is. */
        const val RESOLVED_TEXT = "select t.name, t.description from exercise_translation t where t.exercise_id = e.id " +
            "order by (t.locale = ?) desc, (t.locale = 'en') desc, t.locale limit 1"
    }
}
