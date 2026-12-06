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

/** Native SQL adapter. `on conflict do nothing` makes the claim atomic when two requests race on one key. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcIdempotencyKeys(private val jdbc: JdbcTemplate) : IdempotencyKeys {

    override fun claim(gymId: GymId, key: String, fingerprint: String, userId: UserId): IdempotencyRecord? {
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
}
