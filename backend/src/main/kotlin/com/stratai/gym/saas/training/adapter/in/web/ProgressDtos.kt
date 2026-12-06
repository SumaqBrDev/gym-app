package com.stratai.gym.saas.training.adapter.`in`.web

import com.stratai.gym.saas.training.application.MemberProgress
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

fun MemberProgress.toResponse() = MemberProgressResponse(
    ProgressPeriodResponse(period.kind.name, period.from, period.to), programId,
    progress.state.name, progress.planned, progress.executed, progress.percent, progress.plannedDays, progress.attendedDays,
)
