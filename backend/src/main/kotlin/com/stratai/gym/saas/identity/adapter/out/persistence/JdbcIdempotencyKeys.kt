package com.stratai.gym.saas.identity.adapter.out.persistence

import com.stratai.gym.saas.identity.application.IdempotencyKeys
import com.stratai.gym.saas.identity.application.IdempotencyRecord
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * Native SQL adapter. `on conflict do nothing` makes the claim atomic when two requests race on one key.
 *
 * Retention: a key is replay protection for a client that retries, so it only has to outlive the retries.
 * Every claim first purges the gym's keys older than [RETENTION_HOURS] hours, unless their user is still
 * PENDING or FAILED: that key is how the same request resumes the user, so it stays until the user settles.
 * Purging on claim needs no scheduler; keys of a gym that stops creating users simply wait for its next claim.
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcIdempotencyKeys(private val jdbc: JdbcTemplate) : IdempotencyKeys {

    override fun claim(gymId: GymId, key: String, fingerprint: String, userId: UserId): IdempotencyRecord? {
        jdbc.update(
            "delete from idempotency_key k where k.gym_id = ? and k.created_at < now() - make_interval(hours => ?) " +
                "and not exists (select 1 from app_user u where u.gym_id = k.gym_id and u.id = k.user_id " +
                "and u.status in ('PENDING', 'FAILED'))",
            gymId.value, RETENTION_HOURS,
        )
        val inserted = jdbc.update(
            "insert into idempotency_key (gym_id, key, fingerprint, user_id) values (?, ?, ?, ?) " +
                "on conflict (gym_id, key) do nothing",
            gymId.value, key, fingerprint, userId.value,
        )
        if (inserted == 1) return null
        return checkNotNull(
            jdbc.query(
                "select fingerprint, user_id from idempotency_key where gym_id = ? and key = ?",
                { rs, _ -> IdempotencyRecord(rs.getString("fingerprint"), UserId(rs.getObject("user_id", UUID::class.java))) },
                gymId.value, key,
            ).firstOrNull(),
        ) { "Idempotency key vanished between conflict and read" }
    }

    private companion object {
        const val RETENTION_HOURS = 24
    }
}
