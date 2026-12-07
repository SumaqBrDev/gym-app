package com.stratai.gym.saas.training.adapter.out.persistence

import com.stratai.gym.saas.shared.UserId
import com.stratai.gym.saas.training.application.ProgressCounts
import com.stratai.gym.saas.training.application.ProgressReadModel
import com.stratai.gym.saas.training.domain.Period
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.PreparedStatementSetter
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * Native SQL counts over `workout_session` and `exercise_log`; row level security keeps them inside the caller's gym. Both
 * counts group by `scheduled_date`, never `performed_on`, so a make-up counts for the day it fulfills. The unique keys of the
 * tables already make a (scheduled date, program exercise) pair appear once, so a repeated check-off cannot count twice.
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcProgressReadModel(private val jdbc: JdbcTemplate) : ProgressReadModel {

    override fun countsOfMany(programs: Map<UserId, UUID>, period: Period): Map<UserId, ProgressCounts> {
        if (programs.isEmpty()) return emptyMap()
        val entries = programs.entries.toList()
        return jdbc.query(
            "select p.member_id, " +
                "(select count(*) from exercise_log l " +
                "   join workout_session s on s.id = l.session_id " +
                "   join program_exercise e on e.id = l.program_exercise_id and e.removed_at is null " +
                "   join program_day d on d.id = e.program_day_id and d.removed_at is null " +
                "  where s.member_id = p.member_id and s.scheduled_date between ? and ? and d.program_id = p.program_id) as executed, " +
                "(select count(distinct s.scheduled_date) from workout_session s " +
                "   join program_day d on d.id = s.program_day_id and d.removed_at is null " +
                "  where s.member_id = p.member_id and s.scheduled_date between ? and ? and d.program_id = p.program_id " +
                "    and (s.attended or exists (select 1 from exercise_log l where l.session_id = s.id))) as attended " +
                "from unnest(?, ?) as p(member_id, program_id)",
            PreparedStatementSetter { ps ->
                ps.setObject(1, period.from)
                ps.setObject(2, period.to)
                ps.setObject(3, period.from)
                ps.setObject(4, period.to)
                ps.setArray(5, ps.connection.createArrayOf("uuid", entries.map { it.key.value }.toTypedArray()))
                ps.setArray(6, ps.connection.createArrayOf("uuid", entries.map { it.value }.toTypedArray()))
            },
            RowMapper { rs, _ -> UserId(rs.getObject("member_id", UUID::class.java)) to ProgressCounts(rs.getInt("executed"), rs.getInt("attended")) },
        ).toMap()
    }

    override fun countsOf(memberId: UserId, programId: UUID, period: Period): ProgressCounts = checkNotNull(
        jdbc.queryForObject(
            "select " +
                "(select count(*) from exercise_log l " +
                "   join workout_session s on s.id = l.session_id " +
                "   join program_exercise e on e.id = l.program_exercise_id and e.removed_at is null " +
                "   join program_day d on d.id = e.program_day_id and d.removed_at is null " +
                "  where s.member_id = ? and s.scheduled_date between ? and ? and d.program_id = ?) as executed, " +
                "(select count(distinct s.scheduled_date) from workout_session s " +
                "   join program_day d on d.id = s.program_day_id and d.removed_at is null " +
                "  where s.member_id = ? and s.scheduled_date between ? and ? and d.program_id = ? " +
                "    and (s.attended or exists (select 1 from exercise_log l where l.session_id = s.id))) as attended",
            { rs, _ -> ProgressCounts(rs.getInt("executed"), rs.getInt("attended")) },
            memberId.value, period.from, period.to, programId, memberId.value, period.from, period.to, programId,
        ),
    )
}
