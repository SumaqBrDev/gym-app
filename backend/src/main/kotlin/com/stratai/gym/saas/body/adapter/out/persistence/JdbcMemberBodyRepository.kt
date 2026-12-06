package com.stratai.gym.saas.body.adapter.out.persistence

import com.stratai.gym.saas.body.application.BodyChange
import com.stratai.gym.saas.body.application.MemberBody
import com.stratai.gym.saas.body.application.MemberBodyRepository
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import java.math.BigDecimal
import java.sql.ResultSet
import java.util.UUID
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** Native SQL over the body columns of `member_profile`; row level security decides what the caller reaches. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class JdbcMemberBodyRepository(private val jdbc: JdbcTemplate) : MemberBodyRepository {

    override fun find(memberId: UserId): MemberBody? =
        jdbc.query("select $COLUMNS from member_profile where user_id = ?", { rs, _ -> rs.toBody() }, memberId.value).firstOrNull()

    override fun update(memberId: UserId, change: BodyChange): MemberBody? = jdbc.query(
        "update member_profile set height_cm = coalesce(?, height_cm), start_weight_kg = coalesce(?, start_weight_kg), " +
            "current_weight_kg = coalesce(?, current_weight_kg), target_weight_kg = coalesce(?, target_weight_kg), " +
            "avatar_media_id = coalesce(?, avatar_media_id) where user_id = ? and gym_id = ? returning $COLUMNS",
        { rs, _ -> rs.toBody() },
        change.heightCm, change.startWeightKg, change.currentWeightKg, change.targetWeightKg, change.avatarMediaId, memberId.value,
        TenantContextHolder.require().gymId?.value,
    ).firstOrNull()

    private fun ResultSet.toBody() = MemberBody(
        decimal("height_cm"), decimal("start_weight_kg"), decimal("current_weight_kg"), decimal("target_weight_kg"),
        getObject("avatar_media_id", UUID::class.java),
    )

    private fun ResultSet.decimal(column: String): BigDecimal? = getBigDecimal(column)

    private companion object {
        const val COLUMNS = "height_cm, start_weight_kg, current_weight_kg, target_weight_kg, avatar_media_id"
    }
}
