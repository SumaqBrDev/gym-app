package com.stratai.gym.saas.programs.adapter.out.persistence

import com.stratai.gym.saas.catalog.api.ExerciseUsage
import com.stratai.gym.saas.programs.application.ProgramException
import com.stratai.gym.saas.programs.application.ProgramRepository
import com.stratai.gym.saas.programs.domain.Program
import com.stratai.gym.saas.programs.domain.ProgramDay
import com.stratai.gym.saas.programs.domain.ProgramExercise
import com.stratai.gym.saas.programs.domain.ProgramSource
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.UserId
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.util.UUID
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.PreparedStatementSetter
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * Native SQL over `program`, `program_day` and `program_exercise`; row level security decides what the caller reaches.
 * Days and exercises that an edit leaves out are retired (`removed_at`), a deleted program is archived (`archived_at`).
 * It is also the answer of this module to "does anything still use this catalog exercise".
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcProgramRepository(private val jdbc: JdbcTemplate) : ProgramRepository, ExerciseUsage {

    override fun listOfMember(memberId: UserId): List<Program> =
        withStructure(jdbc.query("select $COLUMNS from program where member_id = ? and archived_at is null order by created_at, id", { rs, _ -> rs.toProgram() }, memberId.value))

    override fun findById(id: UUID): Program? =
        withStructure(jdbc.query("select $COLUMNS from program where id = ? and archived_at is null", { rs, _ -> rs.toProgram() }, id)).firstOrNull()

    override fun findAll(ids: Collection<UUID>): List<Program> = withStructure(
        jdbc.query("select $COLUMNS from program where id = any (?) and archived_at is null", PreparedStatementSetter { ps -> ps.setUuids(1, ids.toList()) }, RowMapper { rs, _ -> rs.toProgram() }),
    )

    override fun countOfMember(memberId: UserId, source: ProgramSource): Int =
        checkNotNull(jdbc.queryForObject("select count(*) from program where member_id = ? and source = ? and archived_at is null", Int::class.java, memberId.value, source.name))

    override fun findByIdForUpdate(memberId: UserId, id: UUID): Program? =
        withStructure(jdbc.query("select $COLUMNS from program where id = ? and member_id = ? and archived_at is null for update", { rs, _ -> rs.toProgram() }, id, memberId.value)).firstOrNull()

    override fun insert(program: Program) {
        jdbc.update(
            "insert into program (id, gym_id, member_id, created_by, source, name, days_per_week) values (?, ?, ?, ?, ?, ?, ?)",
            program.id, program.gymId.value, program.memberId.value, program.createdBy?.value, program.source.name, program.name, program.daysPerWeek,
        )
        writeStructure(program)
    }

    override fun update(program: Program) {
        jdbc.update("update program set name = ?, days_per_week = ?, version = version + 1 where id = ?", program.name, program.daysPerWeek, program.id)
        writeStructure(program)
    }

    override fun archive(id: UUID) {
        jdbc.update("update program set archived_at = now(), version = version + 1 where id = ? and archived_at is null", id)
    }

    override fun used(exerciseId: UUID): Boolean =
        checkNotNull(jdbc.queryForObject("select exists (select 1 from program_exercise where exercise_id = ?)", Boolean::class.java, exerciseId))

    /** Retires what the program no longer has, then upserts what it has. */
    private fun writeStructure(program: Program) {
        val days = program.days
        val exercises = days.flatMap { it.exercises }
        jdbc.update(
            "update program_exercise set removed_at = now() where removed_at is null and id <> all (?) " +
                "and program_day_id in (select id from program_day where program_id = ?)",
            PreparedStatementSetter { ps ->
                ps.setUuids(1, exercises.map { it.id })
                ps.setObject(2, program.id)
            },
        )
        jdbc.update("update program_day set removed_at = now() where removed_at is null and program_id = ? and id <> all (?)", PreparedStatementSetter { ps ->
            ps.setObject(1, program.id)
            ps.setUuids(2, days.map { it.id })
        })
        jdbc.batchUpdate(
            "insert into program_day (id, gym_id, program_id, position, weekday, label) values (?, ?, ?, ?, ?, ?) " +
                "on conflict (id) do update set position = excluded.position, label = excluded.label",
            days.mapIndexed { index, day -> arrayOf<Any?>(day.id, program.gymId.value, program.id, index + 1, day.weekday, day.label) },
        )
        try {
            jdbc.batchUpdate(
                "insert into program_exercise (id, gym_id, program_day_id, exercise_id, sets, reps, position) values (?, ?, ?, ?, ?, ?, ?) " +
                    "on conflict (id) do update set sets = excluded.sets, reps = excluded.reps, position = excluded.position",
                days.flatMap { day ->
                    day.exercises.mapIndexed { index, e -> arrayOf<Any?>(e.id, program.gymId.value, day.id, e.exerciseId, e.sets, e.reps, index + 1) }
                },
            )
        } catch (e: DataIntegrityViolationException) {
            // The exercise was deleted by its gym after the use case found it; a retry shows it is gone.
            if (e.message?.contains("program_exercise_exercise_id_fkey") == true) throw ProgramException.Invalid("An exercise of the program no longer exists")
            throw e
        }
    }

    private fun PreparedStatement.setUuids(index: Int, ids: List<UUID>) = setArray(index, connection.createArrayOf("uuid", ids.toTypedArray()))

    /** Fills the days and exercises (the ones that were not retired) of [programs] with two queries, whatever their number. */
    private fun withStructure(programs: List<Program>): List<Program> {
        if (programs.isEmpty()) return programs
        val ids = programs.map { it.id }
        val dayRows = jdbc.query(
            "select id, program_id, weekday, label from program_day where program_id = any (?) and removed_at is null order by position",
            PreparedStatementSetter { ps -> ps.setUuids(1, ids) }, RowMapper { rs, _ -> DayRow(rs.getObject("id", UUID::class.java), rs.getObject("program_id", UUID::class.java), rs.getInt("weekday"), rs.getString("label")) },
        )
        val exercisesByDay = jdbc.query(
            "select id, program_day_id, exercise_id, sets, reps from program_exercise where program_day_id = any (?) and removed_at is null order by position",
            PreparedStatementSetter { ps -> ps.setUuids(1, dayRows.map { it.id }) },
            RowMapper { rs, _ -> rs.getObject("program_day_id", UUID::class.java) to ProgramExercise(rs.getObject("id", UUID::class.java), rs.getObject("exercise_id", UUID::class.java), rs.getInt("sets"), rs.getInt("reps")) },
        ).groupBy({ it.first }, { it.second })
        val daysByProgram = dayRows.groupBy({ it.programId }, { ProgramDay(it.id, it.weekday, it.label, exercisesByDay[it.id].orEmpty()) })
        return programs.map { it.copy(days = daysByProgram[it.id].orEmpty().sortedBy(ProgramDay::weekday)) }
    }

    private class DayRow(val id: UUID, val programId: UUID, val weekday: Int, val label: String)

    private fun ResultSet.toProgram() = Program(
        id = getObject("id", UUID::class.java),
        gymId = GymId(getObject("gym_id", UUID::class.java)),
        memberId = UserId(getObject("member_id", UUID::class.java)),
        createdBy = getObject("created_by", UUID::class.java)?.let(::UserId),
        source = ProgramSource.valueOf(getString("source")),
        name = getString("name"),
        daysPerWeek = getInt("days_per_week"),
        days = emptyList(),
    )

    private companion object {
        const val COLUMNS = "id, gym_id, member_id, created_by, source, name, days_per_week"
    }
}
