package com.stratai.gym.saas.training.application

import com.stratai.gym.saas.shared.UserId
import com.stratai.gym.saas.training.domain.Period
import java.util.UUID

/** What a member recorded for one program over a period, attributed by scheduled date (progress-metrics: Executed count, Attendance metric). */
data class ProgressCounts(val executed: Int, val attendedDays: Int)

/** Outbound read port over the workout tables; every method joins the caller's transaction. */
interface ProgressReadModel {
    /**
     * The distinct exercises of [programId] that [memberId] logged for a scheduled date in [period], and the distinct scheduled
     * dates they attended, counting only what the program schedules now: logs of retired exercises and days stay out.
     */
    fun countsOf(memberId: UserId, programId: UUID, period: Period): ProgressCounts

    /** [countsOf] for every member of [programs] (member to the program they follow) in one query, whatever their number; a member with nothing recorded counts zero. */
    fun countsOfMany(programs: Map<UserId, UUID>, period: Period): Map<UserId, ProgressCounts>
}
