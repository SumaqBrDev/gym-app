package com.stratai.gym.saas.media.adapter.out.persistence

import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.media.application.MediaRepository
import com.stratai.gym.saas.media.domain.MediaObject
import com.stratai.gym.saas.media.domain.MediaStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.UserId
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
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
            "insert into media_object (id, gym_id, storage_key, purpose, content_type, size_bytes, status, owner_user_id, created_at, upload_expires_at) " +
                "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            media.id, media.gymId?.value, media.storageKey, media.purpose.name, media.contentType, media.sizeBytes,
            media.status.name, media.ownerUserId?.value, Timestamp.from(media.createdAt), media.uploadExpiresAt?.let(Timestamp::from),
        )
    }

    override fun findById(id: UUID): MediaObject? =
        jdbc.query("select $COLUMNS from media_object where id = ?", { rs, _ -> rs.toMedia() }, id).firstOrNull()

    override fun findByIds(ids: Set<UUID>): List<MediaObject> =
        if (ids.isEmpty()) emptyList()
        else jdbc.query("select $COLUMNS from media_object where id in (${ids.joinToString { "?" }})", { rs, _ -> rs.toMedia() }, *ids.toTypedArray())

    override fun findByIdForUpdate(id: UUID): MediaObject? =
        jdbc.query("select $COLUMNS from media_object where id = ? for update", { rs, _ -> rs.toMedia() }, id).firstOrNull()

    override fun markReady(id: UUID, etag: String?): Boolean =
        jdbc.update("update media_object set status = 'READY', etag = ? where id = ? and status = 'PENDING'", etag, id) == 1

    override fun countLivePending(owner: UserId, now: Instant): Long = checkNotNull(
        jdbc.queryForObject(
            "select count(*) from media_object where owner_user_id = ? and status = 'PENDING' and upload_expires_at > ?",
            Long::class.java, owner.value, Timestamp.from(now),
        ),
    )

    override fun findStale(status: MediaStatus, cutoff: Instant, after: MediaObject?, limit: Int): List<MediaObject> {
        val keyset = if (after == null) "" else "and ($STALE_SINCE, id) > (?, ?)"
        val args = listOfNotNull<Any>(status.name, Timestamp.from(cutoff)) + listOfNotNull<Any>(after?.let { Timestamp.from(it.staleSince) }, after?.id) + limit
        return jdbc.query("select $COLUMNS from media_object where status = ? and $STALE_SINCE < ? $keyset order by $STALE_SINCE, id limit ?", { rs, _ -> rs.toMedia() }, *args.toTypedArray())
    }

    override fun deleteIfStale(id: UUID, status: MediaStatus, cutoff: Instant): Boolean =
        jdbc.update("delete from media_object where id = ? and status = ? and $STALE_SINCE < ?", id, status.name, Timestamp.from(cutoff)) == 1

    override fun deleteById(id: UUID): Boolean = jdbc.update("delete from media_object where id = ?", id) == 1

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
        etag = getString("etag"),
        uploadExpiresAt = getTimestamp("upload_expires_at")?.toInstant(),
    )

    private companion object {
        /** SQL twin of [MediaObject.staleSince]. */
        const val STALE_SINCE = "coalesce(upload_expires_at, created_at)"

        const val COLUMNS = "id, gym_id, storage_key, purpose, content_type, size_bytes, status, owner_user_id, created_at, etag, upload_expires_at"
    }
}
