package com.stratai.gym.saas.body.adapter.`in`.web

import com.stratai.gym.saas.body.application.BodyException
import com.stratai.gym.saas.body.application.UpdateBodyUseCase
import com.stratai.gym.saas.body.application.ViewBodyUseCase
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * Body data of a member (body-tracking). The member comes from the path, the gym from the caller's tenant; the use cases
 * decide who may read or write. It is sensitive personal data, so the responses are `no-store`.
 */
@RestController
class BodyController(private val view: ViewBodyUseCase, private val update: UpdateBodyUseCase) {

    @GetMapping("/members/{id}/body")
    fun body(@PathVariable id: UUID): ResponseEntity<MemberBodyResponse> = noStore(view.view(UserId(id)).toResponse())

    @PatchMapping("/members/{id}/body")
    fun updateBody(@PathVariable id: UUID, @RequestBody request: UpdateBodyRequest): ResponseEntity<MemberBodyResponse> {
        if (request.hasUnknownProperties()) throw BodyException.Invalid("The body can only have heightCm, startWeightKg, currentWeightKg, targetWeightKg and avatarMediaId")
        return noStore(update.update(UserId(id), request.toChange()).toResponse())
    }

    private fun <T : Any> noStore(body: T): ResponseEntity<T> = ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body)
}
