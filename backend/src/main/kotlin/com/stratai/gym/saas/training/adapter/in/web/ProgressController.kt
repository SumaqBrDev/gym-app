package com.stratai.gym.saas.training.adapter.`in`.web

import com.stratai.gym.saas.shared.UserId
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
class ProgressController(private val progress: ViewProgressUseCase) {

    @GetMapping("/members/{id}/progress")
    fun progress(
        @PathVariable id: UUID,
        @RequestParam(defaultValue = "WEEK") period: PeriodKind,
        @RequestParam(required = false) date: LocalDate?,
    ): MemberProgressResponse = progress.view(UserId(id), period, date).toResponse()
}
