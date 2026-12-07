package com.stratai.gym.saas.body.adapter.out.persistence

import com.stratai.gym.saas.body.application.ProgressPhoto
import com.stratai.gym.saas.body.application.ProgressPhotoRepository
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import java.math.BigDecimal
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** Native SQL over `progress_photo`; every statement names the caller's gym, and row level security backs it. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcProgressPhotoRepository(private val jdbc: JdbcTemplate) : ProgressPhotoRepository {

    override fun newest(memberId: UserId, limit: Int): List<ProgressPhoto> = jdbc.query(
        "select $COLUMNS from progress_photo where member_id = ? and gym_id = ? order by taken_at desc, id desc limit ?",
        { rs, _ -> rs.toPhoto() }, memberId.value, gym(), limit,
    )

    override fun isAttached(mediaId: UUID): Boolean =
        checkNotNull(jdbc.queryForObject("select exists (select 1 from progress_photo where media_id = ?)", Boolean::class.java, mediaId))

    override fun insert(memberId: UserId, mediaId: UUID, takenAt: Instant, weightKg: BigDecimal?): ProgressPhoto = checkNotNull(
        jdbc.queryForObject(
            "insert into progress_photo (gym_id, member_id, media_id, taken_at, weight_kg) values (?, ?, ?, ?, ?) returning $COLUMNS",
            { rs, _ -> rs.toPhoto() }, gym(), memberId.value, mediaId, Timestamp.from(takenAt), weightKg,
        ),
    )

    override fun delete(memberId: UserId, photoId: UUID): UUID? = jdbc.query(
        "delete from progress_photo where id = ? and member_id = ? and gym_id = ? returning media_id",
        { rs, _ -> rs.getObject(1, UUID::class.java) }, photoId, memberId.value, gym(),
    ).firstOrNull()

    private fun gym() = TenantContextHolder.require().gymId?.value

    private fun ResultSet.toPhoto() = ProgressPhoto(
        id = getObject("id", UUID::class.java),
        mediaId = getObject("media_id", UUID::class.java),
        takenAt = getTimestamp("taken_at").toInstant(),
        weightKg = getBigDecimal("weight_kg"),
    )

    private companion object {
        const val COLUMNS = "id, media_id, taken_at, weight_kg"
    }
}
