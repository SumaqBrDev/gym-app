package com.stratai.gym.saas.training.adapter.out.persistence

import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.UserId
import com.stratai.gym.saas.training.application.DaySnapshot
import com.stratai.gym.saas.training.application.WorkoutRepository
import java.time.LocalDate
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * Native SQL over `workout_session` and `exercise_log`; row level security decides what the caller reaches. A session is
 * created by the first thing recorded for its day, and a session that holds nothing any more is deleted, so what exists
 * always says something happened. Logging is idempotent through the unique keys, not through a read before the write.
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcWorkoutRepository(private val jdbc: JdbcTemplate) : WorkoutRepository {

    override fun log(gymId: GymId, memberId: UserId, programId: UUID, programDayId: UUID, scheduledDate: LocalDate, performedOn: LocalDate, programExerciseId: UUID): LocalDate {
        val (sessionId, firstPerformedOn) = upsertSession(gymId, memberId, programId, programDayId, scheduledDate, performedOn, attended = false)
        jdbc.update(
            "insert into exercise_log (gym_id, session_id, program_exercise_id) values (?, ?, ?) on conflict (session_id, program_exercise_id) do nothing",
            gymId.value, sessionId, programExerciseId,
        )
        return firstPerformedOn
    }

    override fun unlog(memberId: UserId, scheduledDate: LocalDate, programExerciseId: UUID) {
        val session = lockSession(
            "select s.id from workout_session s join exercise_log l on l.session_id = s.id " +
                "where s.member_id = ? and s.scheduled_date = ? and l.program_exercise_id = ? for update of s",
            memberId.value, scheduledDate, programExerciseId,
        ) ?: return
        jdbc.update("delete from exercise_log where session_id = ? and program_exercise_id = ?", session, programExerciseId)
        deleteIfEmpty(session)
    }

    override fun setAttended(gymId: GymId, memberId: UserId, programId: UUID, programDayId: UUID, scheduledDate: LocalDate, performedOn: LocalDate, attended: Boolean) {
        if (attended) {
            upsertSession(gymId, memberId, programId, programDayId, scheduledDate, performedOn, attended = true)
            return
        }
        val session = lockSession(
            "select id from workout_session where member_id = ? and program_day_id = ? and scheduled_date = ? for update",
            memberId.value, programDayId, scheduledDate,
        ) ?: return
        jdbc.update("update workout_session set attended = false where id = ?", session)
        deleteIfEmpty(session)
    }

    override fun daysBetween(memberId: UserId, from: LocalDate, to: LocalDate): List<DaySnapshot> {
        class Row(val scheduledDate: LocalDate, val dayId: UUID, val performedOn: LocalDate, val attended: Boolean, val exerciseId: UUID?)
        val rows = jdbc.query(
            "select s.scheduled_date, s.program_day_id, s.performed_on, s.attended, l.program_exercise_id " +
                "from workout_session s left join exercise_log l on l.session_id = s.id " +
                "where s.member_id = ? and s.scheduled_date between ? and ? order by s.scheduled_date",
            { rs, _ ->
                Row(
                    rs.getObject("scheduled_date", LocalDate::class.java), rs.getObject("program_day_id", UUID::class.java),
                    rs.getObject("performed_on", LocalDate::class.java), rs.getBoolean("attended"), rs.getObject("program_exercise_id", UUID::class.java),
                )
            },
            memberId.value, from, to,
        )
        return rows.groupBy { it.scheduledDate to it.dayId }.map { (_, group) ->
            val first = group.first()
            DaySnapshot(first.scheduledDate, first.dayId, first.performedOn, first.attended, group.mapNotNull { it.exerciseId }.toSet())
        }
    }

    /** Creates the session of the day or finds it; the row is locked until the transaction ends, so a deletion of an emptied session waits for this write. */
    private fun upsertSession(gymId: GymId, memberId: UserId, programId: UUID, programDayId: UUID, scheduledDate: LocalDate, performedOn: LocalDate, attended: Boolean): Pair<UUID, LocalDate> =
        checkNotNull(
            jdbc.queryForObject(
                "insert into workout_session (gym_id, member_id, program_id, program_day_id, scheduled_date, performed_on, attended) values (?, ?, ?, ?, ?, ?, ?) " +
                    "on conflict (member_id, program_day_id, scheduled_date) do update set attended = workout_session.attended or excluded.attended " +
                    "returning id, performed_on",
                { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getObject("performed_on", LocalDate::class.java) },
                gymId.value, memberId.value, programId, programDayId, scheduledDate, performedOn, attended,
            ),
        )

    private fun lockSession(sql: String, vararg args: Any): UUID? = jdbc.query(sql, { rs, _ -> rs.getObject(1, UUID::class.java) }, *args).firstOrNull()

    /** Separate statement from the lock, so it sees what a write that held the lock committed. */
    private fun deleteIfEmpty(sessionId: UUID) {
        jdbc.update("delete from workout_session s where s.id = ? and not s.attended and not exists (select 1 from exercise_log l where l.session_id = s.id)", sessionId)
    }
}
