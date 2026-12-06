package com.stratai.gym.saas.training.adapter.`in`.web

import com.stratai.gym.saas.shared.UserId
import com.stratai.gym.saas.training.application.ListTrainerMembersUseCase
import com.stratai.gym.saas.training.application.ViewProgressUseCase
import com.stratai.gym.saas.training.domain.PeriodKind
import java.time.LocalDate
import java.util.UUID
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** Progress of a member (progress-metrics). The member comes from the path, the gym from the caller's tenant; the use case decides who may read. */
@RestController
class ProgressController(private val progress: ViewProgressUseCase, private val trainerMembers: ListTrainerMembersUseCase) {

    @GetMapping("/members/{id}/progress")
    fun progress(
        @PathVariable id: UUID,
        @RequestParam(defaultValue = "WEEK") period: PeriodKind,
        @RequestParam(required = false) date: LocalDate?,
    ): MemberProgressResponse {
        // A date at the edge of the calendar has no week or month to resolve, so the range is bounded before any lookup.
        if (date != null && date !in EARLIEST_DATE..LATEST_DATE) throw WorkoutRequestInvalid("The date must be between $EARLIEST_DATE and $LATEST_DATE")
        return progress.view(UserId(id), period, date).toResponse()
    }

    /** The caller's assigned members; `include` is either absent or exactly `monthlyProgress`. */
    @GetMapping("/trainer/members")
    fun trainerMembers(@RequestParam(required = false) include: String?): TrainerMemberListResponse {
        if (include != null && include != INCLUDE_MONTHLY_PROGRESS) throw WorkoutRequestInvalid("include can only be $INCLUDE_MONTHLY_PROGRESS")
        return trainerMembers.list(include != null).toResponse()
    }

    private companion object {
        const val INCLUDE_MONTHLY_PROGRESS = "monthlyProgress"
        val EARLIEST_DATE: LocalDate = LocalDate.of(2000, 1, 1)
        val LATEST_DATE: LocalDate = LocalDate.of(2100, 12, 31)
    }
}
