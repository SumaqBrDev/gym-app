package com.stratai.gym.saas.training.adapter.`in`.web

import com.stratai.gym.saas.training.application.MemberProgress
import com.stratai.gym.saas.training.application.TrainerMember
import java.time.LocalDate
import java.util.UUID

/** Mirrors `ProgressPeriod`. */
data class ProgressPeriodResponse(val kind: String, val from: LocalDate, val to: LocalDate)

/** Mirrors `MemberProgress`; [percent] is null unless [state] is `OK`. */
data class MemberProgressResponse(
    val period: ProgressPeriodResponse,
    val programId: UUID?,
    val state: String,
    val planned: Int,
    val executed: Int,
    val percent: Int?,
    val plannedDays: Int,
    val attendedDays: Int,
)

/** Mirrors `TrainerMember`; [monthlyProgress] is null unless `include=monthlyProgress` was asked. */
data class TrainerMemberResponse(val memberId: UUID, val username: String, val displayName: String, val monthlyProgress: MemberProgressResponse?)

/** Mirrors `TrainerMemberList`. */
data class TrainerMemberListResponse(val items: List<TrainerMemberResponse>)

fun List<TrainerMember>.toResponse() = TrainerMemberListResponse(
    map { TrainerMemberResponse(it.memberId.value, it.username, it.displayName, it.monthlyProgress?.toResponse()) },
)

fun MemberProgress.toResponse() = MemberProgressResponse(
    ProgressPeriodResponse(period.kind.name, period.from, period.to), programId,
    progress.state.name, progress.planned, progress.executed, progress.percent, progress.plannedDays, progress.attendedDays,
)
