package com.stratai.gym.saas.media.adapter.out.persistence

import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.media.application.MediaRepository
import com.stratai.gym.saas.media.domain.MediaObject
import com.stratai.gym.saas.media.domain.MediaStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.UserId
import java.sql.ResultSet
import java.sql.Timestamp
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** Native SQL over `media_object`; row level security decides which objects the caller's tenant sees and writes. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcMediaRepository(private val jdbc: JdbcTemplate) : MediaRepository {

    override fun insert(media: MediaObject) {
        jdbc.update(
            "insert into media_object (id, gym_id, storage_key, purpose, content_type, size_bytes, status, owner_user_id, created_at) " +
                "values (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            media.id, media.gymId?.value, media.storageKey, media.purpose.name, media.contentType, media.sizeBytes,
            media.status.name, media.ownerUserId?.value, Timestamp.from(media.createdAt),
        )
    }

    override fun findById(id: UUID): MediaObject? =
        jdbc.query("select $COLUMNS from media_object where id = ?", { rs, _ -> rs.toMedia() }, id).firstOrNull()

    override fun markReady(id: UUID): Boolean =
        jdbc.update("update media_object set status = 'READY' where id = ? and status = 'PENDING'", id) == 1

    private fun ResultSet.toMedia() = MediaObject(
        id = getObject("id", UUID::class.java),
        gymId = getObject("gym_id", UUID::class.java)?.let(::GymId),
        storageKey = getString("storage_key"),
        purpose = MediaPurpose.valueOf(getString("purpose")),
        contentType = getString("content_type"),
        sizeBytes = getLong("size_bytes"),
        status = MediaStatus.valueOf(getString("status")),
        ownerUserId = getObject("owner_user_id", UUID::class.java)?.let(::UserId),
        createdAt = getTimestamp("created_at").toInstant(),
    )

    private companion object {
        const val COLUMNS = "id, gym_id, storage_key, purpose, content_type, size_bytes, status, owner_user_id, created_at"
    }
}
